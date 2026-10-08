#!/usr/bin/env python3
"""Destructive only to this local demo stack: stops a worker and restarts the API."""
import demo, subprocess, time, json, urllib.request, urllib.error, shutil
from datetime import datetime

def compose(*args):
    subprocess.run(['docker','compose',*args],check=True,timeout=90)

def ready():
    try:
        with urllib.request.urlopen(demo.BASE+'/actuator/health',timeout=3) as r:return r.status==200
    except (OSError,urllib.error.URLError):return False

def attempts(task):return demo.api('/tasks/'+task['id']+'/attempts')
def task(run,key):return next(t for t in demo.api('/runs/'+run)['tasks'] if t['task_key']==key)

def main():
    if not shutil.which("docker"):
        raise SystemExit("Docker is required for full-stack verification; no runtime checks performed")
    from verify_stack_ready import wait_ready
    wait_ready()
    project,version,_=demo.setup()
    run=demo.start(project,version,failOnce=True,delayMs=4000)
    done=demo.wait_for(lambda: (r if (r:=demo.api('/runs/'+run))['status']=='SUCCEEDED' else None),label='retry workflow completion')
    assert len(attempts(task(run,'ProcessPayment')))==2
    all_attempts={t['task_key']:attempts(t) for t in done['tasks']}
    roots = [all_attempts[k][0] for k in ('ProcessPayment', 'ReserveInventory')]
    instant = lambda value: datetime.fromisoformat(value.replace('Z', '+00:00'))
    assert max(instant(a['started_at']) for a in roots) < min(instant(a['finished_at']) for a in roots), 'Root attempts did not overlap'
    for dep in done['dependencies']:
        end=datetime.fromisoformat(all_attempts[dep['depends_on']][-1]['finished_at'].replace('Z','+00:00'))
        start=datetime.fromisoformat(all_attempts[dep['task_key']][0]['started_at'].replace('Z','+00:00'))
        assert start>=end,'Dependency started before parent completed'
    print('PASS parallelism, dependency order, retry, duplicate submission',flush=True)
    crash=demo.start(project,version,delayMs=20000)
    running=demo.wait_for(lambda: (t if (t:=task(crash,'ProcessPayment'))['status']=='RUNNING' else None),label='task to kill')
    old=attempts(running)[-1]
    victim=old['worker_id'];service={'worker-01':'worker','worker-02':'worker-2'}[victim]
    try:
        recovery_started=time.monotonic()
        compose('stop','-t','0',service)
        def recovered():
            a=attempts(task(crash,'ProcessPayment'))
            return a if len(a)>1 and a[0]['status']=='TIMED_OUT' and a[-1]['worker_id'] not in [None,victim] else None
        demo.wait_for(recovered,timeout=120,label='lease expiration and another worker claim')
        print(json.dumps({'worker_recovery_seconds':time.monotonic()-recovery_started,'runId':crash}),flush=True)
        demo.wait_for(lambda:any(w['id']==victim and w['status']=='OFFLINE' for w in demo.api('/workers')),timeout=80,label='heartbeat expiration')
        before=demo.api('/runs/'+crash)
        compose('restart','backend');demo.wait_for(ready,timeout=120,label='backend restart')
        after=demo.api('/runs/'+crash)
        assert before['id']==after['id'] and before['created_at']==after['created_at']
        demo.wait_for(lambda:demo.api('/runs/'+crash)['status']=='SUCCEEDED',timeout=240,label='recovered workflow completion')
        print('PASS worker crash, heartbeat expiration, lease recovery, restart persistence, completion',flush=True)
    finally:compose('start',service)
    cancelled=demo.start(project,version,delayMs=20000)
    demo.api('/runs/'+cancelled+'/cancel',{})
    assert demo.api('/runs/'+cancelled)['status']=='CANCELLED'
    dead=demo.start(project,version,delayMs=200,alwaysFail=True)
    demo.wait_for(lambda:demo.api('/runs/'+dead)['status']=='FAILED',label='dead-letter exhaustion')
    assert task(dead,'ProcessPayment')['status']=='DEAD_LETTERED'
    print('PASS cancellation and dead-letter state')
if __name__=='__main__':main()
