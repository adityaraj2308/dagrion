#!/usr/bin/env python3
"""Destructive only to this local verification stack: stops a worker and restarts the API."""
import stack_fixtures, subprocess, time, json, urllib.request, urllib.error, shutil
from datetime import datetime

def compose(*args):
    subprocess.run(['docker','compose',*args],check=True,timeout=90)

def ready():
    try:
        with urllib.request.urlopen(stack_fixtures.BASE+'/actuator/health',timeout=3) as r:return r.status==200
    except (OSError,urllib.error.URLError):return False

def attempts(task):return stack_fixtures.api('/tasks/'+task['id']+'/attempts')
def task(run,key):return next(t for t in stack_fixtures.api('/runs/'+run)['tasks'] if t['task_key']==key)

def main():
    if not shutil.which("docker"):
        raise SystemExit("Docker is required for full-stack verification; no runtime checks performed")
    from verify_stack_ready import wait_ready
    wait_ready()
    project,version,_=stack_fixtures.setup()
    run=stack_fixtures.start(project,version,failOnce=True,delayMs=4000)
    done=stack_fixtures.wait_for(lambda: (r if (r:=stack_fixtures.api('/runs/'+run))['status']=='SUCCEEDED' else None),label='retry workflow completion')
    assert len(attempts(task(run,'TestRootA')))==2
    all_attempts={t['task_key']:attempts(t) for t in done['tasks']}
    roots = [all_attempts[k][0] for k in ('TestRootA', 'TestRootB')]
    instant = lambda value: datetime.fromisoformat(value.replace('Z', '+00:00'))
    assert max(instant(a['started_at']) for a in roots) < min(instant(a['finished_at']) for a in roots), 'Root attempts did not overlap'
    for dep in done['dependencies']:
        end=datetime.fromisoformat(all_attempts[dep['depends_on']][-1]['finished_at'].replace('Z','+00:00'))
        start=datetime.fromisoformat(all_attempts[dep['task_key']][0]['started_at'].replace('Z','+00:00'))
        assert start>=end,'Dependency started before parent completed'
    print('PASS parallelism, dependency order, retry, duplicate submission',flush=True)
    crash=stack_fixtures.start(project,version,delayMs=20000)
    running=stack_fixtures.wait_for(lambda: (t if (t:=task(crash,'TestRootA'))['status']=='RUNNING' else None),label='task to kill')
    old=attempts(running)[-1]
    victim=old['worker_id'];service={'worker-01':'worker','worker-02':'worker-2'}[victim]
    try:
        recovery_started=time.monotonic()
        compose('stop','-t','0',service)
        def recovered():
            a=attempts(task(crash,'TestRootA'))
            return a if len(a)>1 and a[0]['status']=='TIMED_OUT' and a[-1]['worker_id'] not in [None,victim] else None
        stack_fixtures.wait_for(recovered,timeout=120,label='lease expiration and another worker claim')
        print(json.dumps({'worker_recovery_seconds':time.monotonic()-recovery_started,'runId':crash}),flush=True)
        stack_fixtures.wait_for(lambda:any(w['id']==victim and w['status']=='OFFLINE' for w in stack_fixtures.api('/workers')),timeout=80,label='heartbeat expiration')
        before=stack_fixtures.api('/runs/'+crash)
        compose('restart','backend');stack_fixtures.wait_for(ready,timeout=120,label='backend restart')
        after=stack_fixtures.api('/runs/'+crash)
        assert before['id']==after['id'] and before['created_at']==after['created_at']
        stack_fixtures.wait_for(lambda:stack_fixtures.api('/runs/'+crash)['status']=='SUCCEEDED',timeout=240,label='recovered workflow completion')
        print('PASS worker crash, heartbeat expiration, lease recovery, restart persistence, completion',flush=True)
    finally:compose('start',service)
    cancelled=stack_fixtures.start(project,version,delayMs=20000)
    stack_fixtures.api('/runs/'+cancelled+'/cancel',{})
    assert stack_fixtures.api('/runs/'+cancelled)['status']=='CANCELLED'
    dead=stack_fixtures.start(project,version,delayMs=200,alwaysFail=True)
    stack_fixtures.wait_for(lambda:stack_fixtures.api('/runs/'+dead)['status']=='FAILED',label='dead-letter exhaustion')
    assert task(dead,'TestRootA')['status']=='DEAD_LETTERED'
    print('PASS cancellation and dead-letter state')
if __name__=='__main__':main()
