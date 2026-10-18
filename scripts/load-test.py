"""Measured HTTP/SQL benchmark with live progress and durable partial evidence."""
import argparse
import concurrent.futures
import json
import math
from pathlib import Path
import platform
import shutil
import subprocess
import time
import urllib.error
import stack_fixtures


def percentile(values, q):
    values = sorted(values)
    return values[min(len(values)-1, max(0, math.ceil(len(values)*q)-1))] if values else None


def compose(*args, timeout=180):
    return subprocess.run(['docker', 'compose', '-f', 'compose.yml', '-f', 'infra/compose.load.yml',
                           *args], check=True, text=True, capture_output=True, timeout=timeout).stdout


def sql(query):
    return compose('exec', '-T', '-e', 'PGOPTIONS=-c statement_timeout=10000 -c lock_timeout=3000',
                   'postgres', 'psql', '-v', 'ON_ERROR_STOP=1', '-U', 'dagrion', '-d', 'dagrion',
                   '-At', '-c', query, timeout=30).strip()


def save_report(path, report):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_suffix(path.suffix + '.tmp')
    temporary.write_text(json.dumps(report, indent=2) + '\n')
    temporary.replace(path)


class ProgressWatch:
    """Only completed HTTP successes or durable engine progress reset the timer."""
    def __init__(self, now, timeout):
        self.last_change = now
        self.timeout = timeout
        self.high_water = (0, 0, 0)

    def check(self, now, successful_submissions, terminal, completed):
        values = (successful_submissions, terminal, completed)
        if any(value > old for value, old in zip(values, self.high_water)):
            self.last_change = now
            self.high_water = tuple(max(value, old) for value, old in zip(values, self.high_water))
        if now - self.last_change >= self.timeout:
            raise RuntimeError(f'Stalled: no successful submissions, terminal workflows or completed tasks for {self.timeout}s')


def observe(project):
    return json.loads(sql(f"""select json_build_object(
      'runs_created',count(*),
      'runs_terminal',count(*) filter(where status<>'RUNNING'),
      'runs_succeeded',count(*) filter(where status='SUCCEEDED'),
      'runs_failed',count(*) filter(where status='FAILED'),
      'runs_cancelled',count(*) filter(where status='CANCELLED'),
      'tasks_completed',(select count(*) from task_run t join workflow_run r on r.id=t.run_id
        where r.project_id='{project}' and t.status='SUCCEEDED'))
      from workflow_run where project_id='{project}'"""))


def attempt_metrics(project):
    # All attempts, including retries. Never restrict this to current_attempt.
    return json.loads(sql(f"""select json_build_object(
      'attempts',count(*),
      'scheduling_samples',count(a.eligible_at),
      'missing_eligible',count(*) filter(where a.eligible_at is null),
      'negative_scheduling',count(*) filter(where a.dispatched_at<a.eligible_at),
      'claim_samples',count(a.started_at),
      'dispatch_to_claim_seconds',json_build_object(
        '0.5',percentile_cont(.5) within group(order by extract(epoch from a.started_at-a.dispatched_at)),
        '0.95',percentile_cont(.95) within group(order by extract(epoch from a.started_at-a.dispatched_at)),
        '0.99',percentile_cont(.99) within group(order by extract(epoch from a.started_at-a.dispatched_at))),
      'invalid_ordering',count(*) filter(where a.started_at<a.dispatched_at
        or a.finished_at<a.started_at or a.result_received_at<a.finished_at),
      'scheduling_latency_seconds',json_build_object(
        '0.5',percentile_cont(.5) within group(order by extract(epoch from a.dispatched_at-a.eligible_at)),
        '0.95',percentile_cont(.95) within group(order by extract(epoch from a.dispatched_at-a.eligible_at)),
        '0.99',percentile_cont(.99) within group(order by extract(epoch from a.dispatched_at-a.eligible_at))))
      from task_attempt a join task_run t on t.id=a.task_run_id
      join workflow_run r on r.id=t.run_id where r.project_id='{project}'"""))


def workflow_metrics(project):
    # Root-task backlog is not visible in ready-to-dispatch: readiness is stamped
    # during the scheduler visit. Measure the initial queue delay separately.
    return json.loads(sql(f"""with samples as (
      select r.id,r.created_at,r.finished_at,greatest(r.created_at,r.scheduled_at) as due_at,
        min(a.dispatched_at) as first_dispatch
      from workflow_run r left join task_run t on t.run_id=r.id
      left join task_attempt a on a.task_run_id=t.id
      where r.project_id='{project}' group by r.id)
      select json_build_object(
        'first_dispatch_samples',count(first_dispatch),
        'negative_first_dispatch',count(*) filter(where first_dispatch<due_at),
        'initial_scheduling_latency_seconds',json_build_object(
          '0.5',percentile_cont(.5) within group(order by extract(epoch from first_dispatch-due_at)),
          '0.95',percentile_cont(.95) within group(order by extract(epoch from first_dispatch-due_at)),
          '0.99',percentile_cont(.99) within group(order by extract(epoch from first_dispatch-due_at))))
      from samples"""))


def is_success(args, report):
    observed = report.get('observed', {})
    metrics = report.get('attempt_metrics', {})
    return (report['submitted'] == args.workflows and report['submission_errors'] == 0
            and observed.get('runs_created') == args.workflows
            and observed.get('runs_succeeded') == args.workflows
            and observed.get('tasks_completed') == args.workflows * args.tasks
            and metrics.get('scheduling_samples', 0) >= args.workflows * args.tasks
            and metrics.get('missing_eligible') == 0
            and metrics.get('negative_scheduling') == 0
            and metrics.get('invalid_ordering') == 0
            and report.get('workflow_metrics', {}).get('negative_first_dispatch') == 0
            and report.get('workflow_metrics', {}).get('first_dispatch_samples') == args.workflows)


def diagnostics(project):
    return json.loads(sql(f"""select json_build_object(
      'task_states',(select json_object_agg(status,n) from (select t.status,count(*) n
        from task_run t join workflow_run r on r.id=t.run_id where r.project_id='{project}' group by t.status) s),
      'attempt_states',(select json_object_agg(status,n) from (select a.status,count(*) n
        from task_attempt a join task_run t on t.id=a.task_run_id join workflow_run r on r.id=t.run_id
        where r.project_id='{project}' group by a.status) s),
      'project_queue',(select count(*) from schedule_queue q join workflow_run r on r.id=q.run_id where r.project_id='{project}'),
      'global_unsent_outbox',(select count(*) from outbox where sent_at is null),
      'database_activity',(select json_agg(s) from (select state,wait_event_type,wait_event,count(*)
        from pg_stat_activity where datname=current_database() group by 1,2,3) s))"""))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--workflows', type=int, default=1000)
    parser.add_argument('--tasks', type=int, default=10)
    parser.add_argument('--workers', type=int, choices=[1, 5, 20], default=1)
    parser.add_argument('--submitters', type=int, default=16)
    parser.add_argument('--timeout', type=int, default=3600)
    parser.add_argument('--stall-timeout', type=int, default=300)
    parser.add_argument('--progress-interval', type=int, default=10)
    parser.add_argument('--output', default='benchmark-results/latest.json')
    args = parser.parse_args()
    if not (1 <= args.tasks <= 200 and args.workflows > 0 and args.submitters > 0
            and 1 <= args.timeout <= 604800 and args.stall_timeout > 0 and args.progress_interval > 0):
        parser.error('Invalid workload size or interval')
    report = {'configuration': vars(args), 'complete': False, 'phase': 'setup',
              'submitted': 0, 'submission_errors': 0, 'errors_sample': [],
              'runner': {'platform': platform.platform(), 'python': platform.python_version()},
              'recovery_time_seconds': None, 'recovery_note': 'No failure injected in this run.'}
    save_report(args.output, report)
    print(json.dumps(report), flush=True)
    project = None
    changed_stack = False
    started = None
    latencies = []
    try:
        if not shutil.which('docker'):
            raise RuntimeError('Docker unavailable: no load test executed')
        changed_stack = True
        compose('up', '-d', 'backend', 'scheduler')
        from verify_stack_ready import wait_ready
        wait_ready()
        project, _, _ = stack_fixtures.setup()
        report['project_id'] = project
        definition = stack_fixtures.api(f'/projects/{project}/definitions', {'name': 'benchmark'})['id']
        version = stack_fixtures.api(f'/definitions/{definition}/versions', {'tasks': [
            {'key': f't{i}', 'type': 'BenchmarkTask', 'dependsOn': [], 'timeoutSeconds': 120,
             'retry': {'maxAttempts': 3, 'initialDelay': 100, 'multiplier': 2, 'maxDelay': 1000, 'jitter': 0.2}}
            for i in range(args.tasks)]})['id']
        compose('stop', 'worker', 'worker-2')
        compose('--profile', 'load', 'up', '-d', '--scale', f'load-worker={args.workers}', 'load-worker')
        fleet_query = "select count(*) from worker where id like 'java-%' and status='ONLINE' and last_heartbeat>clock_timestamp()-interval '10 seconds'"
        stack_fixtures.wait_for(lambda: int(sql(fleet_query)) == args.workers, timeout=120, label='requested load-worker fleet')
        report['observed_workers_at_start'] = int(sql(fleet_query))
        started = time.monotonic()
        watch = ProgressWatch(started, args.stall_timeout)
        report['phase'] = 'running'
        report['requests_started'] = 0

        def submit(i):
            before = time.monotonic()
            try:
                stack_fixtures.api(f'/projects/{project}/runs',
                         {'versionId': version, 'input': {'delayMs': 0},
                          'timeoutSeconds': args.timeout, 'maxConcurrency': 100},
                         {'Idempotency-Key': f'load-{i}'})
                return time.monotonic() - before, None
            except Exception as error:
                return time.monotonic() - before, str(error)

        pending = set()
        next_submission = 0
        next_progress = started
        with concurrent.futures.ThreadPoolExecutor(max_workers=args.submitters) as pool:
            try:
                while True:
                    while next_submission < args.workflows and len(pending) < args.submitters * 2:
                        pending.add(pool.submit(submit, next_submission))
                        next_submission += 1
                        report['requests_started'] = next_submission
                    if pending:
                        done, pending = concurrent.futures.wait(pending, timeout=1,
                            return_when=concurrent.futures.FIRST_COMPLETED)
                        for future in done:
                            duration, error = future.result()
                            latencies.append(duration)
                            report['submitted'] += 1
                            if error:
                                report['submission_errors'] += 1
                                if len(report['errors_sample']) < 10:
                                    report['errors_sample'].append(error)
                        if not pending and next_submission == args.workflows:
                            report['submission_seconds'] = time.monotonic() - started
                    else:
                        time.sleep(min(1, args.progress_interval))
                    now = time.monotonic()
                    if now >= next_progress:
                        observed = observe(project)
                        report['observed'] = observed
                        report['elapsed_seconds'] = time.monotonic() - started
                        elapsed = report['elapsed_seconds']
                        report['task_completions_per_second'] = observed['tasks_completed'] / elapsed
                        report['workflow_completions_per_second'] = observed['runs_succeeded'] / elapsed
                        save_report(args.output, report)
                        print(f"submitted={report['submitted']}/{args.workflows} errors={report['submission_errors']} "
                              f"terminal={observed['runs_terminal']}/{args.workflows} "
                              f"tasks={observed['tasks_completed']}/{args.workflows * args.tasks} "
                              f"elapsed={elapsed:.1f}s workflows/s={report['workflow_completions_per_second']:.2f} "
                              f"tasks/s={report['task_completions_per_second']:.2f}", flush=True)
                        watch.check(time.monotonic(), report['submitted'] - report['submission_errors'],
                                    observed['runs_terminal'], observed['tasks_completed'])
                        if not pending and next_submission == args.workflows and observed['runs_terminal'] == observed['runs_created']:
                            break
                        next_progress = time.monotonic() + args.progress_interval
                    if time.monotonic() - started >= args.timeout:
                        raise TimeoutError(f'Benchmark exceeded {args.timeout}s')
            finally:
                for future in pending:
                    future.cancel()
                # Persist before executor shutdown or cleanup can delay termination.
                save_report(args.output, report)
        report['attempt_metrics'] = attempt_metrics(project)
        report['workflow_metrics'] = workflow_metrics(project)
        report['complete'] = is_success(args, report)
        if not report['complete']:
            raise RuntimeError('Incomplete workload, submission errors, or invalid timestamp samples; inspect JSON')
        report['phase'] = 'complete'
    except Exception as error:
        report['phase'] = 'failed'
        report['failure'] = f'{type(error).__name__}: {error}'
        print(report['failure'], flush=True)
    finally:
        if started is not None and not report['complete']:
            report['elapsed_seconds'] = time.monotonic() - started
        report['submission_latency_seconds'] = {str(q): percentile(latencies, q) for q in [.5, .95, .99]}
        report['submission_error_rate'] = report['submission_errors'] / report['submitted'] if report['submitted'] else None
        if report.get('submission_seconds'):
            report['submission_requests_per_second'] = report['submitted'] / report['submission_seconds']
        save_report(args.output, report)
        if project:
            try:
                report['diagnostics'] = diagnostics(project)
                report['attempt_metrics'] = attempt_metrics(project)
                report['workflow_metrics'] = workflow_metrics(project)
                if not report['complete']:
                    report['observed'] = observe(project)
                    report['elapsed_seconds'] = time.monotonic() - started if started else None
                    if report['elapsed_seconds']:
                        report['task_completions_per_second'] = report['observed']['tasks_completed'] / report['elapsed_seconds']
                        report['workflow_completions_per_second'] = report['observed']['runs_succeeded'] / report['elapsed_seconds']
            except Exception as error:
                report['diagnostics_error'] = str(error)
        save_report(args.output, report)
        if changed_stack:
            for command in [('docker', 'compose', '-f', 'compose.yml', '-f', 'infra/compose.load.yml', '--profile', 'load', 'stop', 'load-worker'),
                            ('docker', 'compose', 'up', '-d', 'backend', 'scheduler', 'worker', 'worker-2')]:
                try:
                    subprocess.run(command, check=True, capture_output=True, text=True, timeout=180)
                except Exception as error:
                    report.setdefault('cleanup_errors', []).append(str(error))
        save_report(args.output, report)
        print(json.dumps(report, indent=2), flush=True)
    if not report['complete']:
        raise SystemExit(1)


if __name__ == '__main__':
    main()
