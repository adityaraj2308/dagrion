#!/usr/bin/env python3
"""Create an isolated user/project, publish the order DAG, submit it twice safely."""
import json, os, time, uuid, urllib.request, urllib.error
BASE=os.environ.get('DAGRION_URL','http://localhost:8080')
TOKEN=''
def api(path,body=None,headers=None,method=None):
    data=None if body is None else json.dumps(body).encode()
    req=urllib.request.Request(BASE+'/api'+path,data=data,method=method,headers={'Content-Type':'application/json',**({'Authorization':'Bearer '+TOKEN} if TOKEN else {}),**(headers or {})})
    with urllib.request.urlopen(req,timeout=10) as r:
        content=r.read()
        return json.loads(content) if content else None

def wait_for(fn,timeout=180,label='condition'):
    end=time.monotonic()+timeout
    while time.monotonic()<end:
        value=fn()
        if value:return value
        time.sleep(1)
    raise AssertionError('Timed out: '+label)

def setup():
    global TOKEN
    suffix=str(uuid.uuid4())
    credentials={'email':f'demo-{suffix}@example.test','password':str(uuid.uuid4())+'-Demo!'}
    TOKEN=api('/auth/register',credentials)['token']
    project=api('/projects',{'name':'E-commerce demo'})['id']
    definition=api(f'/projects/{project}/definitions',{'name':'Order fulfillment'})['id']
    names=['ProcessPayment','ReserveInventory','GenerateInvoice','CreateShipment','SendNotification']
    tasks=[{'key':name,'type':name,'dependsOn':[] if i<2 else names[:2] if i==2 else [names[i-1]],'retry':{'maxAttempts':4,'initialDelay':1000,'multiplier':2,'maxDelay':10000},'timeoutSeconds':180} for i,name in enumerate(names)]
    version=api(f'/definitions/{definition}/versions',{'tasks':tasks})['id']
    return project,version,credentials

def start(project,version,**inputs):
    request={'versionId':version,'input':{'orderId':'order-'+str(uuid.uuid4()),**inputs}}
    headers={'Idempotency-Key':str(uuid.uuid4())}
    first=api(f'/projects/{project}/runs',request,headers)['id']
    second=api(f'/projects/{project}/runs',request,headers)['id']
    assert first==second,'Duplicate submission created another run'
    print('Idempotent run:',first,flush=True)
    return first

def main():
    project,version,credentials=setup()
    run=start(project,version,failOnce=True,delayMs=3000)
    print('Dashboard: http://localhost:3000')
    print('Isolated demo login:',json.dumps(credentials))
    last=None
    def done():
        nonlocal last
        r=api('/runs/'+run)
        summary=[(t['task_key'],t['status'],t['attempt_count']) for t in r['tasks']]
        if summary!=last:print(json.dumps(summary),flush=True);last=summary
        if r['status']=='FAILED':raise AssertionError('Workflow failed')
        return r if r['status']=='SUCCEEDED' else None
    wait_for(done,label='demo success')
    print('Workflow succeeded')
if __name__=='__main__':main()
