#!/usr/bin/env python3
"""Explicit integration-test fixtures. Never imported by application startup."""
import json, os, re, time, uuid, urllib.request, urllib.error, urllib.parse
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

def verification_token(email):
    base=os.environ.get('DAGRION_TEST_MAILPIT_URL','http://127.0.0.1:8025').rstrip('/')
    query=urllib.parse.urlencode({'query':'to:'+email})
    with urllib.request.urlopen(base+'/api/v1/search?'+query,timeout=5) as response:
        messages=json.load(response).get('messages',[])
    for summary in messages:
        with urllib.request.urlopen(base+'/api/v1/message/'+urllib.parse.quote(summary['ID'],safe=''),timeout=5) as response:
            message=json.load(response)
        if not any(address.get('Address',address.get('Email','')).lower()==email.lower() for address in message.get('To',[])):
            continue
        match=re.search(r'#verify=([A-Za-z0-9_-]+)',message.get('Text',''))
        if match:return match.group(1)
    return None

def setup():
    global TOKEN
    suffix=str(uuid.uuid4())
    credentials={'email':f'test-{suffix}@example.test','password':str(uuid.uuid4())}
    api('/auth/register',{**credentials,'fullName':'Verification Account'})
    # Explicit test-only flow: consume an actual email delivered to local Mailpit.
    # No SQL verification bypass and no verification token printed or returned to callers.
    token=wait_for(lambda: verification_token(credentials['email']),timeout=30,label='verification email in local Mailpit')
    api('/auth/verify-email',{'token':token})
    TOKEN=api('/auth/login',credentials)['token']
    project=api('/projects',{'name':'Integration fixture'})['id']
    definition=api(f'/projects/{project}/definitions',{'name':'Dependency fixture'})['id']
    names=['TestRootA','TestRootB','TestJoin','TestFollowup','TestFinish']
    tasks=[{'key':name,'type':name,'dependsOn':[] if i<2 else names[:2] if i==2 else [names[i-1]],'retry':{'maxAttempts':4,'initialDelay':1000,'multiplier':2,'maxDelay':10000},'timeoutSeconds':180} for i,name in enumerate(names)]
    version=api(f'/definitions/{definition}/versions',{'tasks':tasks})['id']
    return project,version,credentials

def start(project,version,**inputs):
    request={'versionId':version,'input':{'testId':'test-'+str(uuid.uuid4()),**inputs}}
    headers={'Idempotency-Key':str(uuid.uuid4())}
    first=api(f'/projects/{project}/runs',request,headers)['id']
    second=api(f'/projects/{project}/runs',request,headers)['id']
    assert first==second,'Duplicate submission created another run'
    print('Idempotent run:',first,flush=True)
    return first
