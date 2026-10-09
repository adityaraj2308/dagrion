"""Equivalent HTTP load harness; reports observations only, never precomputed scores."""
import argparse
import concurrent.futures
import json
import math
import os
from pathlib import Path
import shutil
import subprocess
import time
import uuid
import urllib.error
import demo


def percentile(values, q):
    values = sorted(values)
    return values[min(len(values)-1, max(0, math.ceil(len(values)*q)-1))] if values else None


def compose(*args):
    return subprocess.run(['docker','compose','-f','compose.yml','-f','infra/compose.load.yml',*args],check=True,text=True,capture_output=True,timeout=180).stdout


def sql(query):
    return compose('exec','-T','postgres','psql','-U','dagrion','-d','dagrion','-At','-c',query).strip()


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--workflows',type=int,default=10000)
    parser.add_argument('--tasks',type=int,default=10)
    parser.add_argument('--workers',type=int,choices=[1,5,20],default=1)
    parser.add_argument('--submitters',type=int,default=16)
    parser.add_argument('--timeout',type=int,default=86400)
    parser.add_argument('--output',default='benchmark-results/latest.json')
    args=parser.parse_args()
    if not shutil.which('docker'):raise SystemExit('Docker unavailable: no load test executed')
    if not 1<=args.tasks<=200 or args.workflows<1 or args.submitters<1 or not 1<=args.timeout<=604800:raise SystemExit('Invalid workload size')
    from verify_stack_ready import wait_ready
    wait_ready()
    project,_,_=demo.setup()
    definition=demo.api(f'/projects/{project}/definitions',{'name':'benchmark'})['id']
    version=demo.api(f'/definitions/{definition}/versions',{'tasks':[
        {'key':f't{i}','type':'BenchmarkTask','dependsOn':[],'timeoutSeconds':120,
         'retry':{'maxAttempts':3,'initialDelay':100,'multiplier':2,'maxDelay':1000,'jitter':0.2}}
        for i in range(args.tasks)]})['id']
    latencies=[]; failures=[]; started=time.monotonic()
    def submit(i):
        before=time.monotonic()
        try:
            demo.api(f'/projects/{project}/runs',{'versionId':version,'input':{'delayMs':0},'timeoutSeconds':args.timeout,'maxConcurrency':100},
                     {'Idempotency-Key':f'load-{i}'})
            return time.monotonic()-before,None
        except (urllib.error.URLError,TimeoutError) as error:
            return time.monotonic()-before,str(error)
    try:
        compose('up','-d','backend')
        def ready():
            try:
                with demo.urllib.request.urlopen(demo.BASE+'/actuator/health',timeout=3) as response:
                    return response.status==200
            except (OSError,urllib.error.URLError):
                return False
        demo.wait_for(ready,timeout=180,label='benchmark backend readiness')
        compose('stop','worker','worker-2')
        compose('--profile','load','up','-d','--scale',f'load-worker={args.workers}','load-worker')
        def fleet_ready():
            return int(sql("select count(*) from worker where id like 'java-%' and status='ONLINE' and last_heartbeat>clock_timestamp()-interval '10 seconds'")) == args.workers
        demo.wait_for(fleet_ready, timeout=120, label='requested load-worker fleet')
        actual_workers = int(sql("select count(*) from worker where id like 'java-%' and status='ONLINE' and last_heartbeat>clock_timestamp()-interval '10 seconds'"))
        started = time.monotonic()
        with concurrent.futures.ThreadPoolExecutor(max_workers=args.submitters) as pool:
            for duration,error in pool.map(submit,range(args.workflows)):
                latencies.append(duration)
                if error:failures.append(error)
        submission_elapsed=time.monotonic()-started
        deadline=started+args.timeout
        terminal=False
        while time.monotonic()<deadline:
            remaining=int(sql(f"select count(*) from workflow_run where project_id='{project}' and status='RUNNING'"))
            if remaining==0:terminal=True;break
            time.sleep(5)
        elapsed=time.monotonic()-started
        # Use SQL for final evidence to avoid JWT expiry and the API's 100-row listing limit.
        query=f"""select json_build_object(
         'runs_created',(select count(*) from workflow_run where project_id='{project}'),
         'runs_succeeded',(select count(*) from workflow_run where project_id='{project}' and status='SUCCEEDED'),
         'runs_failed',(select count(*) from workflow_run where project_id='{project}' and status='FAILED'),
         'tasks_completed',count(*) filter(where t.status='SUCCEEDED'),
         'scheduling_p50',percentile_cont(.5) within group(order by extract(epoch from a.dispatched_at-a.eligible_at)),
         'scheduling_p95',percentile_cont(.95) within group(order by extract(epoch from a.dispatched_at-a.eligible_at)),
         'scheduling_p99',percentile_cont(.99) within group(order by extract(epoch from a.dispatched_at-a.eligible_at)))
         from task_run t join workflow_run r on r.id=t.run_id left join task_attempt a on a.id=t.current_attempt where r.project_id='{project}'"""
        observed=json.loads(sql(query))
        report={'configuration':vars(args),'observed_workers_at_start':actual_workers,'complete':terminal,'elapsed_seconds':elapsed,'submission_seconds':submission_elapsed,
                'submission_requests_per_second':args.workflows/submission_elapsed,'submission_error_rate':len(failures)/args.workflows,
                'submission_latency_seconds':{str(q):percentile(latencies,q) for q in [.5,.95,.99]},
                'task_completions_per_second':observed['tasks_completed']/elapsed,'observed':observed,
                'errors_sample':failures[:10],'recovery_time_seconds':None,
                'recovery_note':'Measured separately by scripts/verify-stack.py; no crash was injected into this throughput run.'}
        Path(args.output).parent.mkdir(parents=True, exist_ok=True)
        Path(args.output).write_text(json.dumps(report,indent=2)+'\n')
        print(json.dumps(report,indent=2))
        if failures or not terminal or observed['runs_failed']:raise SystemExit(1)
    finally:
        compose('--profile','load','stop','load-worker')
        compose('start','worker','worker-2')
        subprocess.run(['docker','compose','up','-d','backend'],check=True,timeout=180)

if __name__=='__main__':main()
