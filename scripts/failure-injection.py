"""Reproducible local-only fault suite. Requires the Compose stack and Docker CLI."""

import stack_fixtures
import json
import os
import shutil
import subprocess
import time
import uuid


def compose(*args, input=None):
    return subprocess.run(
        ['docker', 'compose', *args],
        input=input,
        text=True,
        check=True,
        capture_output=True,
        timeout=90
    ).stdout


def sql(statement):
    return compose(
        'exec',
        '-T',
        'postgres',
        'psql',
        '-U',
        'dagrion',
        '-d',
        'dagrion',
        '-At',
        '-c',
        statement
    ).strip()


def kafka(value, topic='dagrion.results'):
    compose(
        'exec',
        '-T',
        'kafka',
        '/opt/kafka/bin/kafka-console-producer.sh',
        '--bootstrap-server',
        'kafka:9092',
        '--topic',
        topic,
        input=value + '\n'
    )


def consumed_results():
    output = compose(
        'exec',
        '-T',
        'kafka',
        '/opt/kafka/bin/kafka-consumer-groups.sh',
        '--bootstrap-server',
        'kafka:9092',
        '--describe',
        '--group',
        'dagrion-results-v1'
    )

    rows = [
        line.split()
        for line in output.splitlines()
        if 'dagrion.results' in line
    ]

    if not rows:
        return False

    for row in rows:
        try:
            topic_index = row.index('dagrion.results')

            current_offset = row[topic_index + 2]
            log_end_offset = row[topic_index + 3]
            lag = row[topic_index + 4]

            # Partition is fully consumed.
            if lag == '0':
                continue

            # Kafka can report "-" for an unused empty partition.
            # There is nothing waiting to be consumed in this case.
            if current_offset == '-' and log_end_offset == '0':
                continue

            return False

        except (ValueError, IndexError):
            return False

    return True


def main():
    if not shutil.which('docker'):
        raise SystemExit(
            'Docker unavailable: no failure-injection scenarios executed'
        )

    from verify_stack_ready import wait_ready

    wait_ready()

    project, version, _ = stack_fixtures.setup()

    run = stack_fixtures.start(project, version, delayMs=8000)

    def running_task():
        return next(
            (
                t
                for t in stack_fixtures.api('/runs/' + run)['tasks']
                if t['status'] == 'RUNNING'
            ),
            None
        )

    task = stack_fixtures.wait_for(
        running_task,
        label='running task'
    )

    attempt = stack_fixtures.api(
        '/tasks/' + task['id'] + '/attempts'
    )[-1]

    # Inject a duplicate dispatch from the durable envelope while ownership
    # is already RUNNING.
    envelope = sql(
        f"select payload from outbox "
        f"where message_key='{task['id']}' "
        f"order by id limit 1"
    )

    kafka(
        envelope,
        'dagrion.tasks.' + task['task_key']
    )

    kafka(
        envelope,
        'dagrion.tasks.' + task['task_key']
    )

    stack_fixtures.wait_for(
        lambda: stack_fixtures.api('/runs/' + run)['status'] == 'SUCCEEDED',
        label='duplicate dispatch success'
    )

    assert len(
        stack_fixtures.api('/tasks/' + task['id'] + '/attempts')
    ) == 1

    result = {
        'attemptId': attempt['id'],
        'workerId': attempt['worker_id'],
        'sessionId': attempt['session_id'],
        'success': True,
        'output': {
            'stale': True
        },
        'retryable': True,
        'error': ''
    }

    kafka(json.dumps(result))
    kafka(json.dumps(result))

    before = sql(
        'select count(*) from rejected_result'
    )

    kafka('{malformed')

    stack_fixtures.wait_for(
        lambda: int(
            sql('select count(*) from rejected_result')
        ) > int(before),
        label='malformed quarantine'
    )

    stack_fixtures.wait_for(
        consumed_results,
        label='duplicate result consumption'
    )

    assert not any(
        t.get('output', {}).get('stale')
        for t in stack_fixtures.api('/runs/' + run)['tasks']
    )

    print(
        'PASS duplicate dispatch/results, stale terminal completion, '
        'malformed quarantine',
        flush=True
    )

    # Scheduler downtime must retain due work.
    # No task needs an in-memory scheduler queue.
    compose(
        'stop',
        'scheduler'
    )

    try:
        waiting = stack_fixtures.start(
            project,
            version,
            delayMs=200
        )

        assert all(
            t['status'] == 'PENDING'
            for t in stack_fixtures.api('/runs/' + waiting)['tasks']
        )

    finally:
        compose(
            'start',
            'scheduler'
        )

    stack_fixtures.wait_for(
        lambda: stack_fixtures.api('/runs/' + waiting)['status'] == 'SUCCEEDED',
        label='scheduler recovery'
    )

    print(
        'PASS scheduler death/restart',
        flush=True
    )

    # Slow task exhausts a short per-attempt execution deadline.
    definition = stack_fixtures.api(
        f'/projects/{project}/definitions',
        {
            'name': 'timeout-' + str(uuid.uuid4())
        }
    )['id']

    timed = stack_fixtures.api(
        f'/definitions/{definition}/versions',
        {
            'tasks': [
                {
                    'key': 'slow',
                    'type': 'BenchmarkTask',
                    'dependsOn': [],
                    'timeoutSeconds': 1,
                    'retry': {
                        'maxAttempts': 2,
                        'initialDelay': 100,
                        'multiplier': 2,
                        'maxDelay': 500,
                        'jitter': 0
                    }
                }
            ]
        }
    )['id']

    timed_run = stack_fixtures.start(
        project,
        timed,
        delayMs=4000
    )

    stack_fixtures.wait_for(
        lambda: stack_fixtures.api('/runs/' + timed_run)['status'] == 'FAILED',
        label='task timeout budget'
    )

    timed_task = stack_fixtures.api(
        '/runs/' + timed_run
    )['tasks'][0]

    attempts = stack_fixtures.api(
        '/tasks/' + timed_task['id'] + '/attempts'
    )

    assert (
        len(attempts) == 2
        and all(
            a['status'] == 'TIMED_OUT'
            for a in attempts
        )
    )

    assert timed_task['status'] == 'DEAD_LETTERED'

    # Deliver the older attempt after the replacement has completed
    # its lifecycle.
    old = attempts[0]

    kafka(
        json.dumps(
            {
                'attemptId': old['id'],
                'workerId': old['worker_id'],
                'sessionId': old['session_id'],
                'success': True,
                'output': {
                    'tooLate': True
                },
                'retryable': True
            }
        )
    )

    stack_fixtures.wait_for(
        consumed_results,
        label='stale result consumption'
    )

    assert (
        stack_fixtures.api('/runs/' + timed_run)['status']
        == 'FAILED'
    )

    print(
        'PASS slow worker, timeout, exhaustion, stale ownership',
        flush=True
    )

    # Existing suite:
    # worker SIGKILL,
    # heartbeat expiration,
    # another worker recovery,
    # backend restart,
    # retry,
    # cancellation,
    # parallel roots,
    # dependency order.
    subprocess.run(
        [
            __import__('sys').executable,
            'scripts/verify-stack.py'
        ],
        check=True,
        timeout=900
    )

    print(
        'PASS full fault suite'
    )


if __name__ == '__main__':
    main()
