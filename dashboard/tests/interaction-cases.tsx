import React from 'react';
import {test} from 'node:test';
import assert from 'node:assert/strict';
import {act,create} from 'react-test-renderer';
import {Button,Form,FeedbackProvider,useToast} from '../src/components/Feedback';
import {CreateProject,ApiKeys} from '../src/components/Projects';
import {Definitions} from '../src/components/Definitions';
import {AccountSettings,ProjectSettings} from '../src/components/Settings';
import {Confirmation} from '../src/components/Confirm';
import {Auth} from '../src/components/Auth';
import {App} from '../src/App';
(globalThis as any).IS_REACT_ACT_ENVIRONMENT=true;
(globalThis as any).window={setTimeout:()=>0,setInterval:()=>0,clearInterval(){}};
(globalThis as any).location={hash:'',pathname:'/'};
(globalThis as any).history={replaceState(){}};
(globalThis as any).document={hidden:false};
const text=(n:any):string=>n.children.map((c:any)=>typeof c==='string'?c:text(c)).join('');
async function mount(view:any){let r:any;await act(async()=>{r=create(view)});return r;}
async function close(r:any){await act(async()=>r.unmount());}
const noop=async()=>{};
test('project name and API key label have independent state',async()=>{
 const r=await mount(<><CreateProject api={noop} created={noop}/><ApiKeys project="p" rows={[]} api={noop} refresh={noop} confirm={async()=>true}/></>);
 const inputs=r.root.findAllByType('input');await act(async()=>inputs[0].props.onChange({target:{value:'Compute'}}));await act(async()=>inputs[1].props.onChange({target:{value:'Service'}}));
 assert.equal(inputs[0].props.value,'Compute');assert.equal(inputs[1].props.value,'Service');await close(r);
});
test('pending action keeps page and unrelated controls available',async()=>{
 let finish:any;const pending=new Promise(resolve=>finish=resolve);const r=await mount(<><h2>Execution history</h2><Button pendingText="Publishing…" onClick={()=>pending}>Publish</Button><Button>Inspect</Button></>);
 let operation:any;await act(async()=>{operation=r.root.findAllByType('button')[0].props.onClick();});
 assert.equal(text(r.root.findAllByType('button')[0]),'Publishing…');assert.equal(r.root.findAllByType('button')[1].props.disabled,false);assert.equal(text(r.root.findByType('h2')),'Execution history');
 await act(async()=>{finish();await operation});await close(r);
});
test('pending form preserves draft and marks only its submit control',async()=>{
 let finish:any;const pending=new Promise(resolve=>finish=resolve);const r=await mount(<Form onSubmit={()=>pending}><input defaultValue="retained"/><Button pendingText="Creating…">Create</Button></Form>);
 let operation:any;await act(async()=>{operation=r.root.findByType('form').props.onSubmit({preventDefault(){}})});
 assert.equal(r.root.findByType('input').props.defaultValue,'retained');assert.equal(r.root.findByType('button').props['aria-busy'],true);assert.equal(text(r.root.findByType('button')),'Creating…');await act(async()=>{finish();await operation});await close(r);
});
test('failed action provides accessible feedback without removing content',async()=>{
 const r=await mount(<FeedbackProvider><p>Draft retained</p><Button onClick={async()=>{throw new Error('Unable to publish this version')}}>Publish</Button></FeedbackProvider>);
 await act(async()=>{await r.root.findAllByType('button')[0].props.onClick()});assert.match(text(r.root.findByProps({role:'alert'})),/Unable to publish/);assert.equal(text(r.root.findByType('p')),'Draft retained');await close(r);
});
test('auth is blank and password autocomplete follows the selected flow',async()=>{
 const original=globalThis.fetch;globalThis.fetch=async()=>new Response(JSON.stringify({email:false,google:false,github:false}),{status:200});
 const r=await mount(<Auth onAuthenticated={()=>{}}/>);let inputs=r.root.findAllByType('input');assert.ok(inputs.every((x:any)=>x.props.value===''));assert.equal(inputs[1].props.autoComplete,'current-password');
 await act(async()=>r.root.findAllByType('button').find((b:any)=>text(b)==='Create account').props.onClick());inputs=r.root.findAllByType('input');assert.equal(inputs.find((x:any)=>x.props.type==='password').props.autoComplete,'new-password');assert.equal(inputs.find((x:any)=>x.props.type==='password').props.minLength,10);await close(r);globalThis.fetch=original;
});
test('archived visibility preserves selection; archiving clears it and permits manual historical inspection',async()=>{
 let archived=false;const api=async(path:string,method='GET',body:any)=>{if(method==='PATCH'){archived=body.archived;return null;}if(path.includes('/definitions/'))return[{id:'old',version:1,archived_at:archived?'now':null},{id:'new',version:2,latest:true,archived_at:'past'}];return {tasks:[],dependencies:[]};};
 const r=await mount(<Definitions project="p" definitions={[{id:'d',name:'Pipeline'}]} schedules={[]} api={api} act={async f=>f()} refresh={noop} inspect={noop} confirm={async()=>true}/>);
 await act(async()=>{await r.root.findAllByType('button').find((b:any)=>text(b)==='Pipeline').props.onClick()});assert.equal(r.root.findByType('select').props.value,'');
 await act(async()=>{await r.root.findByType('select').props.onChange({target:{value:'old'}})});
 await act(async()=>r.root.findAllByType('input').find((x:any)=>x.props.type==='checkbox').props.onChange({target:{checked:true}}));assert.equal(r.root.findByType('select').props.value,'old');
 await act(async()=>{await r.root.findAllByType('button').find((b:any)=>text(b)==='Archive version').props.onClick()});assert.equal(r.root.findByType('select').props.value,'');
 await act(async()=>r.root.findByType('select').props.onChange({target:{value:'old'}}));
 assert.ok(r.root.findAllByType('button').some((b:any)=>text(b)==='Restore version'));assert.equal(r.root.findAllByType('button').some((b:any)=>text(b)==='Start run'),false);
 await act(async()=>r.root.findAllByType('button').find((b:any)=>text(b)==='Restore version').props.onClick());assert.equal(r.root.findByType('select').props.value,'old');await close(r);
});
test('workspace filters preserve project selection and do not unmount the route',async()=>{
 (globalThis as any).sessionStorage={getItem:()=> 'test-only',removeItem(){}};
 const original=globalThis.fetch;globalThis.fetch=async(input:any)=>new Response(JSON.stringify(String(input).includes('/projects?')?[{id:'a',name:'Active'},{id:'b',name:'Archived',archived_at:'past'}]:[]),{status:200});
 const r=await mount(<FeedbackProvider><App/></FeedbackProvider>);assert.equal(r.root.findAllByType('select')[0].props.value,'');
 await act(async()=>r.root.findAllByType('select')[0].props.onChange({target:{value:'a'}}));await act(async()=>r.root.findAllByType('input').find((x:any)=>x.props.type==='checkbox').props.onChange({target:{checked:true}}));assert.equal(r.root.findAllByType('select')[0].props.value,'a');assert.equal(r.root.findByProps({className:'workspace-content'}).type,'div');assert.ok(r.root.findAllByType('h2').some((x:any)=>text(x)==='Recent executions'));await close(r);globalThis.fetch=original;
});

test('archived key form blocks submission and restore enables it',async()=>{
 let writes=0;const api=async()=>{writes++;return {key:'test-only'}};
 const view=(archived:boolean)=><ApiKeys archived={archived} project="p" rows={[]} api={api} refresh={noop} confirm={async()=>true}/>;
 const r=await mount(view(true));await act(async()=>r.root.findByType('input').props.onChange({target:{value:'Application'}}));
 assert.equal(r.root.findByType('button').props.disabled,true);assert.equal(r.root.findByType('fieldset').props.disabled,true);
 await act(async()=>r.root.findByType('form').props.onSubmit({preventDefault(){}}));assert.equal(writes,0);
 await act(async()=>r.update(view(false)));assert.equal(r.root.findByType('button').props.disabled,false);
 await act(async()=>r.root.findByType('form').props.onSubmit({preventDefault(){}}));assert.equal(writes,1);await close(r);
});

test('archived definitions keep history accessible and disable creation until restore',async()=>{
 const spec={tasks:[{key:'hash',type:'Sha256Text',dependsOn:[],retry:{maxAttempts:3,initialDelay:100,multiplier:2,maxDelay:1000,jitter:0},timeoutSeconds:30}]};
 const api=async(path:string)=>path.includes('/definitions/')?[{id:'v',version:1,latest:true}]:{tasks:[],dependencies:[]};
 const view=(archived:boolean)=><Definitions archived={archived} project="p" definitions={[{id:'d',name:'Pipeline'}]} schedules={[]} api={api} act={async f=>f()} refresh={noop} inspect={noop} confirm={async()=>true}/>;
 const r=await mount(view(true));
 await act(async()=>r.root.findAllByType('button').find((b:any)=>text(b)==='Pipeline').props.onClick());
 await act(async()=>r.root.findByType('select').props.onChange({target:{value:'v'}}));
 await act(async()=>r.root.findAllByType('textarea')[0].props.onChange({target:{value:JSON.stringify(spec)}}));
 await act(async()=>r.root.findAllByType('textarea')[1].props.onChange({target:{value:'{}'}}));
 const labels=['Create definition','Validate with server','Publish version','Start run','Create schedule','Archive version'];
 for(const label of labels)assert.equal(r.root.findAllByType('button').find((b:any)=>text(b)===label).props.disabled,true,label);
 assert.equal(r.root.findByType('select').props.value,'v');
 await act(async()=>r.update(view(false)));
 for(const label of labels)assert.equal(r.root.findAllByType('button').find((b:any)=>text(b)===label).props.disabled,false,label);
 assert.equal(r.root.findByType('select').props.value,'v');await close(r);
});


test('password change clears fields without signing out the current browser',async()=>{
 let signedOut=0;const calls:string[]=[];const api=async(path:string)=>{calls.push(path);return {email:'account@example.test',email_verified:true}};
 const r=await mount(<AccountSettings api={api} act={async f=>f()} signOut={()=>signedOut++} confirm={async()=>true}/>);
 const inputs=r.root.findAllByType('input').filter((x:any)=>x.props.type==='password');await act(async()=>inputs[0].props.onChange({target:{value:'current-password'}}));await act(async()=>inputs[1].props.onChange({target:{value:'different-password'}}));
 await act(async()=>r.root.findAllByType('form')[1].props.onSubmit({preventDefault(){}}));assert.equal(signedOut,0);assert.ok(calls.includes('/auth/change-password'));assert.ok(r.root.findAllByType('input').filter((x:any)=>x.props.type==='password').every((x:any)=>x.props.value===''));
 await act(async()=>r.root.findAllByType('button').find((b:any)=>text(b)==='Log out all sessions').props.onClick());assert.equal(signedOut,1);await close(r);
});

test('API key route owns exactly one panel across polling, projects and navigation',async()=>{
 const timers=new Map<number,()=>unknown>();let next=0;const originalWindow=globalThis.window,originalFetch=globalThis.fetch;
 (globalThis as any).window={...originalWindow,setInterval:(fn:()=>unknown)=>{timers.set(++next,fn);return next},clearInterval:(id:number)=>timers.delete(id)};
 (globalThis as any).sessionStorage={getItem:()=> 'test-only',removeItem(){}};
 globalThis.fetch=async(input:any)=>new Response(JSON.stringify(String(input).includes('/projects?')?[{id:'a',name:'Alpha'},{id:'b',name:'Beta',archived_at:'past'}]:String(input).endsWith('/auth/me')?{email:'test@example.test',full_name:'Test Person',email_verified:true}:[]),{status:200});
 const errors:unknown[][]=[];const originalError=console.error;console.error=(...args)=>{if(String(args[0]).includes('react-test-renderer'))return;errors.push(args)};
 let r:any;
 try{
  r=await mount(<FeedbackProvider><App/></FeedbackProvider>);
  const navigate=async(label:string)=>act(async()=>{await r.root.findAllByType('button').find((b:any)=>label==='Account Settings'?text(b)==='Account settings':text(b).endsWith(label)).props.onClick()});
  const count=()=>r.root.findAllByType('h2').filter((h:any)=>text(h)==='Application API keys').length;
  for(const project of ['a','b','a']){
   await navigate('Projects / API Keys');await act(async()=>r.root.findAllByType('select')[0].props.onChange({target:{value:project}}));
   for(let cycle=0;cycle<4;cycle++){await act(async()=>{for(const tick of [...timers.values()])await tick();await Promise.resolve()});assert.equal(count(),1);}
   for(const route of ['Overview','Workflow Definitions','Workflow Runs','Workers','Metrics','Dead Letter Tasks','Account Settings']){await navigate(route);await act(async()=>{for(const tick of [...timers.values()])await tick()});assert.equal(count(),0,route);}
  }
  assert.equal(errors.filter(args=>String(args[0]).includes('same key')).length,0,'Sibling identities must be unique');
 }finally{if(r)await close(r);console.error=originalError;globalThis.fetch=originalFetch;(globalThis as any).window=originalWindow;}
 assert.equal(timers.size,0,'Unmount clears polling timers');
});

test('account settings has no project context even with an archived project selected',async()=>{
 const original=globalThis.fetch;(globalThis as any).sessionStorage={getItem:()=> 'test-only',removeItem(){}};
 globalThis.fetch=async(input:any)=>new Response(JSON.stringify(String(input).includes('/projects?')?[{id:'a',name:'Archived',archived_at:'past'}]:String(input).endsWith('/auth/me')?{email:'legacy@example.test',full_name:null,email_verified:false}:[]),{status:200});
 const r=await mount(<FeedbackProvider><App/></FeedbackProvider>);
 await act(async()=>r.root.findAllByType('select')[0].props.onChange({target:{value:'a'}}));
 await act(async()=>r.root.findAllByType('button').find((b:any)=>text(b)==='Account settings').props.onClick());
 assert.equal(r.root.findAllByType('select').length,0);assert.equal(r.root.findAllByProps({className:'archive-banner'}).length,0);
 assert.equal(r.root.findAllByType('h2').some((h:any)=>text(h)==='Create a project'),false);assert.ok(text(r.root).includes('legacy@example.test'));
 await close(r);globalThis.fetch=original;
});

test('signup sends the complete trimmed name and keeps verification contextual',async()=>{
 const original=globalThis.fetch;let submitted:any;let authenticated='';
 globalThis.fetch=async(input:any,init:any)=>{if(String(input).endsWith('/register'))submitted=JSON.parse(init.body);return new Response(JSON.stringify(String(input).endsWith('/configuration')?{email:true}:{message:'We sent a verification link.'}),{status:200})};
 const r=await mount(<FeedbackProvider><Auth onAuthenticated={value=>authenticated=value}/></FeedbackProvider>);
 assert.equal(r.root.findAllByType('button').some((b:any)=>text(b)==='Verify email'),false);
 await act(async()=>r.root.findAllByType('button').find((b:any)=>text(b)==='Create account').props.onClick());
 const name=r.root.findByProps({autoComplete:'name'});assert.equal(name.props.required,true);assert.equal(name.props.value,'');
 await act(async()=>name.props.onChange({target:{value:'  Aditya Raj  '}}));
 await act(async()=>r.root.findByProps({type:'email'}).props.onChange({target:{value:'account@example.test'}}));
 await act(async()=>r.root.findByProps({autoComplete:'new-password'}).props.onChange({target:{value:'abcdefghij'}}));
 await act(async()=>{r.root.findByType('form').props.onSubmit({preventDefault(){}});await Promise.resolve()});
 assert.deepEqual(submitted,{fullName:'Aditya Raj',email:'account@example.test',password:'abcdefghij'});assert.equal(authenticated,'');assert.match(text(r.root),/Check your email/);
 await close(r);globalThis.fetch=original;
});

test('profile edit stores full name without losing the current account view',async()=>{
 let body:any;let refreshed=0;const api=async(path:string,method='GET',value:any)=>{if(method==='PATCH')body=value;return{email:'account@example.test',full_name:null,email_verified:true}};
 const r=await mount(<AccountSettings api={api} act={async f=>f()} signOut={()=>{throw new Error('Unexpected signout')}} confirm={async()=>true} onProfileUpdated={async()=>{refreshed++}}/>);
 await act(async()=>r.root.findByProps({autoComplete:'name'}).props.onChange({target:{value:'  Aditya Raj  '}}));
 await act(async()=>r.root.findAllByType('form')[0].props.onSubmit({preventDefault(){}}));assert.deepEqual(body,{fullName:'Aditya Raj'});assert.equal(refreshed,1);assert.equal(r.root.findByProps({autoComplete:'name'}).props.value,'Aditya Raj');await close(r);
});


test('permanent deletion requires DELETE with a specific dialog title and Escape support',async()=>{
 let closed:boolean|undefined;
 const r=await mount(<Confirmation message="Delete project? This action cannot be undone." expected="DELETE" close={value=>closed=value}/>);
 assert.equal(text(r.root.findByType('h2')),'Delete project?');const buttons=()=>r.root.findAllByType('button');assert.equal(text(buttons()[1]),'Delete project');assert.equal(buttons()[1].props.disabled,true);
 await act(async()=>r.root.findByType('input').props.onChange({target:{value:'Project name'}}));assert.equal(buttons()[1].props.disabled,true);
 await act(async()=>r.root.findByType('input').props.onChange({target:{value:'DELETE'}}));assert.equal(buttons()[1].props.disabled,false);
 await act(async()=>buttons()[1].props.onClick());assert.equal(closed,true);
 await act(async()=>r.root.findByType('dialog').props.onCancel({preventDefault(){}}));assert.equal(closed,false);await close(r);
});

test('success feedback is concise and duplicate notifications are coalesced',async()=>{
 const r=await mount(<FeedbackProvider><CopyFeedback/></FeedbackProvider>);
 await act(async()=>r.root.findAllByType('button')[0].props.onClick());
 await act(async()=>r.root.findAllByType('button')[0].props.onClick());
 assert.equal(r.root.findAllByProps({role:'status'}).length,1);assert.match(text(r.root.findByProps({role:'status'})),/Profile updated/);await close(r);
});
function CopyFeedback(){const notify=useToast();return <button onClick={()=>notify('Profile updated')}>Update</button>;}


test('account and project deletion send DELETE rather than identity fields',async()=>{
 const confirmations:string[]=[];const writes:any[]=[];
 const confirm=async(_message:string,expected?:string)=>{confirmations.push(expected||'');return true};
 const api=async(path:string,method='GET',body:any)=>{if(method==='DELETE')writes.push({path,body});return {email:'owner@example.test',full_name:'Owner Name',email_verified:true}};
 const r=await mount(<><AccountSettings api={api} act={async f=>f()} signOut={()=>{}} confirm={confirm}/><ProjectSettings project={{id:'p',name:'Project name'}} api={api} act={async f=>f()} refresh={noop} confirm={confirm}/></>);
 for(const label of ['Delete account permanently','Delete project permanently'])await act(async()=>r.root.findAllByType('button').find((b:any)=>text(b)===label).props.onClick());
 assert.deepEqual(confirmations,['DELETE','DELETE']);assert.deepEqual(writes,[{path:'/account',body:{confirmation:'DELETE'}},{path:'/projects/p',body:{confirmation:'DELETE'}}]);await close(r);
});

test('verified account has no redundant resend control or permanent byte-limit helper',async()=>{
 const r=await mount(<AccountSettings api={async()=>({email:'verified@example.test',email_verified:true})} act={async f=>f()} signOut={()=>{}} confirm={async()=>true}/>);
 assert.ok(text(r.root).includes('VERIFIED'));assert.ok(!text(r.root).includes('Resend verification'));assert.ok(text(r.root).includes('Minimum 10 characters'));assert.ok(!text(r.root).includes('72 UTF-8'));await close(r);
});
test('unverified login stays outside the workspace and resend gives honest feedback',async()=>{
 const original=globalThis.fetch;let signedIn=false;let resends=0;
 globalThis.fetch=async(input:any)=>{const path=String(input);if(path.endsWith('/login'))return new Response(JSON.stringify({error:'Verify your email before logging in'}),{status:403});if(path.endsWith('/resend-verification')){resends++;return new Response(JSON.stringify({message:'If verification is needed and delivery succeeds, you will receive a link.'}));}return new Response(JSON.stringify({email:true}));};
 const r=await mount(<Auth onAuthenticated={()=>signedIn=true}/>);
 await act(async()=>r.root.findByProps({type:'email'}).props.onChange({target:{value:'owner@example.test'}}));
 await act(async()=>r.root.findByProps({autoComplete:'current-password'}).props.onChange({target:{value:'abcdefghij'}}));
 await act(async()=>{r.root.findByType('form').props.onSubmit({preventDefault(){}});await Promise.resolve()});
 assert.ok(text(r.root).includes('Check your email'));assert.equal(signedIn,false);
 await act(async()=>{r.root.findAllByType('button').find((b:any)=>text(b)==='Resend verification email').props.onClick();await Promise.resolve()});assert.equal(resends,1);assert.match(text(r.root),/If verification is needed/);
 await close(r);globalThis.fetch=original;
});
test('verification route auto-submits; success continues in this tab and invalid links offer resend',async()=>{
 const original=globalThis.fetch;let invalid=false;let signedIn=false;
 (globalThis as any).location.hash='#verify=test-only-token';
 globalThis.fetch=async(input:any)=>String(input).endsWith('/configuration')?new Response(JSON.stringify({email:true})):invalid?new Response(JSON.stringify({error:'Link is invalid or expired. Request a new link.'}),{status:400}):new Response('{}');
 for(const fails of [false,true]){invalid=fails;const r=await mount(<Auth onAuthenticated={()=>signedIn=true}/>);assert.equal(signedIn,false);assert.equal(r.root.findAllByType('form').length,0);assert.ok(!r.root.findAllByType('button').some((b:any)=>text(b)==='Verify email'));
  if(fails)assert.ok(text(r.root).includes('Request a new verification link'));else {assert.ok(text(r.root).includes('Email verified'));assert.ok(text(r.root).includes('Continue to Dagrion'));await act(async()=>r.root.findAllByType('button').find((b:any)=>text(b)==='Continue to Dagrion').props.onClick());assert.ok(r.root.findByProps({autoComplete:'current-password'}));}await close(r);}
 (globalThis as any).location.hash='';globalThis.fetch=original;
});
test('unconfigured mail disables signup and never claims a message was sent',async()=>{
 const original=globalThis.fetch;globalThis.fetch=async()=>new Response(JSON.stringify({email:false}));const r=await mount(<Auth onAuthenticated={()=>{throw Error('Unexpected login')}}/>);
 await act(async()=>r.root.findAllByType('button').find((b:any)=>text(b)==='Create account').props.onClick());assert.equal(r.root.findByProps({className:'auth-submit'}).props.disabled,true);assert.match(text(r.root),/Email delivery is not configured/);assert.ok(!text(r.root).includes('We sent'));await close(r);globalThis.fetch=original;
});
test('project archive clears working context; include archived only changes visibility',async()=>{
 const original=globalThis.fetch;let archived=false;(globalThis as any).sessionStorage={getItem:()=> 'test-only',removeItem(){}};
 globalThis.fetch=async(input:any,init:any)=>{const path=String(input);if(init?.method==='PATCH')archived=JSON.parse(init.body).archived;
 return new Response(JSON.stringify(path.includes('/projects?')?[{id:'p',name:'Owned',archived_at:archived?'now':null}]:path.endsWith('/auth/me')?{email:'test@example.test',email_verified:true}:[]));};
 const r=await mount(<FeedbackProvider><App/></FeedbackProvider>);const buttons=()=>r.root.findAllByType('button');
 assert.equal(buttons().filter((b:any)=>text(b).toLowerCase()==='account settings').length,1);
 await act(async()=>buttons().find((b:any)=>text(b).endsWith('Projects / API Keys')).props.onClick());await act(async()=>r.root.findByType('select').props.onChange({target:{value:'p'}}));
 async function mutate(label:string){let pending:any;await act(async()=>{pending=buttons().find((b:any)=>text(b)===label).props.onClick();});await act(async()=>{r.root.findByType('dialog').findAllByType('button').find((b:any)=>text(b)===(label==='Archive project'?'Archive':'Restore')).props.onClick();await pending;});}
 await mutate('Archive project');assert.equal(r.root.findByType('select').props.value,'');assert.equal(r.root.findByType('select').findAllByType('option').length,1);
 await act(async()=>r.root.findByProps({role:'switch'}).props.onChange({target:{checked:true}}));assert.equal(r.root.findByType('select').props.value,'');
 await act(async()=>r.root.findByType('select').props.onChange({target:{value:'p'}}));assert.equal(r.root.findAllByProps({className:'archive-banner'}).length,1);
 await mutate('Restore project');assert.equal(r.root.findByType('select').props.value,'p');assert.equal(r.root.findAllByProps({className:'archive-banner'}).length,0);await close(r);globalThis.fetch=original;
});
test('definition metadata edits and safe deletion require explicit confirmation',async()=>{
 const writes:any[]=[];const confirmations:string[]=[];
 const api=async(path:string,method='GET',body:any)=>{if(method!=='GET')writes.push({path,method,body});return [];};
 const r=await mount(<Definitions project="p" definitions={[{id:'d',name:'Pipeline'}]} schedules={[]} api={api} act={async f=>f()} refresh={noop} inspect={noop} confirm={async(_message,expected)=>{confirmations.push(expected||'');return true;}}/>);
 const button=(name:string)=>r.root.findAllByType('button').find((b:any)=>text(b)===name);
 await act(async()=>button('Pipeline').props.onClick());await act(async()=>button('Edit definition').props.onClick());
 const form=r.root.findAllByType('form').find((f:any)=>text(f).includes('Save definition'));
 await act(async()=>form.findByType('input').props.onChange({target:{value:'Renamed'}}));await act(async()=>form.props.onSubmit({preventDefault(){}}));await act(async()=>button('Delete definition permanently').props.onClick());
 assert.deepEqual(writes,[{path:'/definitions/d',method:'PATCH',body:{name:'Renamed'}},{path:'/definitions/d',method:'DELETE',body:{confirmation:'DELETE'}}]);assert.deepEqual(confirmations,['DELETE']);await close(r);
});
test('edit as new draft preserves immutable content; only unused versions offer deletion',async()=>{
 const published={tasks:[{task_key:'hash',type:'Sha256Text',max_attempts:3,initial_delay_ms:100,multiplier:2,max_delay_ms:1000,jitter:0,timeout_seconds:30,priority:0,delay_ms:0}],dependencies:[]};
 let removed=false;const writes:any[]=[];const confirmations:string[]=[];
 const api=async(path:string,method='GET',body:any)=>{if(method==='DELETE'){removed=true;writes.push({path,body});return null;}return path.includes('/definitions/')?removed?[]:[{id:'v',version:1,can_delete:true}]:published;};
 const r=await mount(<Definitions project="p" definitions={[{id:'d',name:'Pipeline'}]} schedules={[]} api={api} act={async f=>f()} refresh={noop} inspect={noop} confirm={async(_m,expected)=>{confirmations.push(expected||'');return true;}}/>);
 const button=(name:string)=>r.root.findAllByType('button').find((b:any)=>text(b)===name);
 await act(async()=>button('Pipeline').props.onClick());await act(async()=>r.root.findByType('select').props.onChange({target:{value:'v'}}));const before=text(r.root.findByType('pre'));
 await act(async()=>button('Edit as new draft').props.onClick());assert.ok(r.root.findAllByType('textarea')[0].props.value.includes('Sha256Text'));
 await act(async()=>r.root.findAllByType('textarea')[0].props.onChange({target:{value:'{}'}}));assert.equal(text(r.root.findByType('pre')),before);assert.equal(writes.length,0);
 await act(async()=>button('Delete version permanently').props.onClick());assert.deepEqual(confirmations,['DELETE']);assert.deepEqual(writes,[{path:'/versions/v',body:{confirmation:'DELETE'}}]);assert.equal(r.root.findAllByType('select').length,0);await close(r);
});

test('new registration clears login credentials, names, visibility and stale feedback',async()=>{
 const original=globalThis.fetch;globalThis.fetch=async(input:any)=>new Response(JSON.stringify(String(input).endsWith('/configuration')?{email:true}:{error:'Invalid email or password'}),{status:String(input).endsWith('/configuration')?200:401});
 const r=await mount(<Auth onAuthenticated={()=>{}}/>);const button=(label:string)=>r.root.findAllByType('button').find((b:any)=>text(b)===label);
 await act(async()=>r.root.findByProps({type:'email'}).props.onChange({target:{value:'old@example.test'}}));
 await act(async()=>r.root.findByProps({autoComplete:'current-password'}).props.onChange({target:{value:'old-password'}}));
 await act(async()=>{r.root.findByType('form').props.onSubmit({preventDefault(){}});await Promise.resolve()});assert.match(text(r.root),/Invalid email/);
 await act(async()=>button('Create account').props.onClick());
 assert.ok(r.root.findAllByType('input').every((x:any)=>x.props.value===''));assert.equal(r.root.findAllByProps({role:'alert'}).length,0);
 await act(async()=>r.root.findByProps({autoComplete:'name'}).props.onChange({target:{value:'Previous Name'}}));await act(async()=>button('Show').props.onClick());
 await act(async()=>button('Back to login').props.onClick());await act(async()=>button('Create account').props.onClick());
 assert.ok(r.root.findAllByType('input').every((x:any)=>x.props.value===''));assert.equal(r.root.findByProps({autoComplete:'new-password'}).props.type,'password');await close(r);globalThis.fetch=original;
});
test('duplicate signup has deliberate copy without leaking generic resource terminology',async()=>{
 const original=globalThis.fetch;globalThis.fetch=async(input:any)=>new Response(JSON.stringify(String(input).endsWith('/configuration')?{email:true}:{error:'Resource conflicts with existing data'}),{status:String(input).endsWith('/configuration')?200:409});
 const r=await mount(<Auth onAuthenticated={()=>{}}/>);
 await act(async()=>r.root.findAllByType('button').find((b:any)=>text(b)==='Create account').props.onClick());
 for(const [selector,value] of [[{autoComplete:'name'},'Test Person'],[{type:'email'},'used@example.test'],[{autoComplete:'new-password'},'abcdefghij']] as const)await act(async()=>r.root.findByProps(selector).props.onChange({target:{value}}));
 await act(async()=>{r.root.findByType('form').props.onSubmit({preventDefault(){}});await Promise.resolve()});
 assert.match(text(r.root.findByProps({role:'alert'})),/An account with this email already exists\. Log in instead\./);assert.ok(!text(r.root).includes('Resource conflicts'));await close(r);globalThis.fetch=original;
});
test('verification auto-submit is single-request under StrictMode and shows shared-shell progress',async()=>{
 const original=globalThis.fetch;let finish:any;let calls=0;let token:any;
 (globalThis as any).location.hash='#verify=test-token';
 globalThis.fetch=async(input:any,init:any)=>{if(String(input).endsWith('/configuration'))return new Response(JSON.stringify({email:true}));calls++;token=JSON.parse(init.body).token;return new Promise(resolve=>finish=()=>resolve(new Response('{}')));};
 const r=await mount(<React.StrictMode><Auth onAuthenticated={()=>{throw Error('No implicit login')}}/></React.StrictMode>);
 assert.equal(calls,1);assert.equal(token,'test-token');assert.match(text(r.root.findByProps({role:'status'})),/Verifying/);assert.equal(r.root.findAllByType('form').length,0);assert.equal(r.root.findAllByProps({className:'auth-content'}).length,1);
 await act(async()=>{finish();await Promise.resolve()});assert.match(text(r.root),/Email verified/);assert.equal(calls,1);
 const oldOpen=(globalThis as any).window.open,oldAssign=(globalThis as any).location.assign;
 (globalThis as any).window.open=()=>{throw Error('Must not open a tab')};(globalThis as any).location.assign=()=>{throw Error('Continue should stay in the mounted auth flow')};
 await act(async()=>r.root.findAllByType('button').find((b:any)=>text(b)==='Continue to Dagrion').props.onClick());assert.ok(r.root.findByProps({autoComplete:'current-password'}));assert.equal(r.root.findAllByProps({target:'_blank'}).length,0);
 (globalThis as any).window.open=oldOpen;(globalThis as any).location.assign=oldAssign;await close(r);globalThis.fetch=original;(globalThis as any).location.hash='';
});
test('expired or used verification links render safe errors automatically',async()=>{
 const original=globalThis.fetch;
 for(const reason of ['This verification link has expired. Request a new link.','Link is invalid or expired. Request a new link.']){
  (globalThis as any).location.hash='#verify=expired-test-token';
  globalThis.fetch=async(input:any)=>new Response(JSON.stringify(String(input).endsWith('/configuration')?{email:true}:{error:reason}),{status:String(input).endsWith('/configuration')?200:400});
  const r=await mount(<Auth onAuthenticated={()=>{}}/>);assert.equal(text(r.root.findByProps({role:'alert'})),reason);assert.equal(r.root.findAllByType('form').length,0);assert.ok(text(r.root).includes('Request a new verification link'));assert.equal(r.root.findAllByProps({className:'auth-content'}).length,1);await close(r);
 }
 globalThis.fetch=original;(globalThis as any).location.hash='';
});
test('check-email retains only its intended email and Create another account starts blank',async()=>{
 const original=globalThis.fetch;globalThis.fetch=async(input:any)=>new Response(JSON.stringify(String(input).endsWith('/configuration')?{email:true}:{message:'If verification is needed, a link will be delivered.'}));
 const r=await mount(<Auth onAuthenticated={()=>{}}/>);const button=(label:string)=>r.root.findAllByType('button').find((b:any)=>text(b)===label);
 await act(async()=>button('Create account').props.onClick());
 for(const [selector,value] of [[{autoComplete:'name'},'Test Person'],[{type:'email'},'owner@example.test'],[{autoComplete:'new-password'},'abcdefghij']] as const)await act(async()=>r.root.findByProps(selector).props.onChange({target:{value}}));
 await act(async()=>{r.root.findByType('form').props.onSubmit({preventDefault(){}});await Promise.resolve()});assert.match(text(r.root),/owner@example.test/);
 await act(async()=>{button('Resend verification email').props.onClick();await Promise.resolve()});assert.equal(r.root.findByProps({role:'status'}).props.className,'notice auth-feedback');
 await act(async()=>button('Create another account').props.onClick());assert.ok(r.root.findAllByType('input').every((x:any)=>x.props.value===''));assert.equal(r.root.findAllByProps({role:'status'}).length,0);await close(r);globalThis.fetch=original;
});

test('auth illustration belongs only to login and signup without changing controls',async()=>{
 const original=globalThis.fetch;
 (globalThis as any).location={hash:'',pathname:'/'};
 globalThis.fetch=async()=>new Response(JSON.stringify({email:true}));
 const r=await mount(<Auth onAuthenticated={()=>{}}/>);
 const button=(label:string)=>r.root.findAllByType('button').find((b:any)=>text(b)===label);
 assert.equal(r.root.findAllByProps({className:'auth-visual'}).length,1);
 assert.equal(r.root.findByProps({className:'auth-dag'}).props['aria-hidden'],'true');
 assert.equal(r.root.findAllByProps({className:'auth-content'}).length,1);
 await act(async()=>button('Create account').props.onClick());
 assert.equal(r.root.findAllByProps({className:'auth-visual'}).length,1);
 assert.ok(r.root.findAllByType('input').every((n:any)=>n.props.value===''));
 await act(async()=>button('Back to login').props.onClick());
 await act(async()=>button('Forgot password?').props.onClick());
 assert.equal(r.root.findAllByProps({className:'auth-visual'}).length,0);
 assert.equal(r.root.findAllByProps({className:'auth-content'}).length,1);
 await close(r);globalThis.fetch=original;
});
