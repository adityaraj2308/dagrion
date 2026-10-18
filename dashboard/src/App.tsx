import {useCallback, useEffect, useRef, useState} from 'react';
import {Metrics} from './Metrics';
import {Badge, Empty, Table} from './components/Common';
import {RunList} from './components/RunList';
import {RunDetail} from './components/RunDetail';
import {Definitions} from './components/Definitions';
import {dateTime, type Row} from './format';
import {Auth} from './components/Auth';
import {AccountSettings, ProjectSettings} from './components/Settings';
import {useConfirm} from './components/Confirm';

const pages = ['Overview', 'Workflow Definitions', 'Workflow Runs', 'Workers', 'Dead Letter Tasks', 'Metrics', 'Projects / API Keys'];
import {Button, useToast, message, StaleResponse, Brand} from './components/Feedback';
import {compactName} from './account';
import {ProjectSwitcher} from './components/ProjectSwitcher';
import {CreateProject, ApiKeys} from './components/Projects';

export function App() {
  const [token, setToken] = useState(() => location.hash ? '' : sessionStorage.getItem('dagrion-token') || '');
  const {confirm, modal} = useConfirm();
  const [navOpen, setNavOpen] = useState(false), [includeArchived, setIncludeArchived] = useState(false), [search, setSearch] = useState(''), [projectSearch, setProjectSearch] = useState('');
  const [account,setAccount]=useState<Row|null>(null);
  const tokenRef=useRef(token);tokenRef.current=token;
  const [error, setError] = useState('');
  const notify = useToast();
  const [loading, setLoading] = useState(true);
  const [projectsLoaded, setProjectsLoaded] = useState(false);
  const [lastUpdated, setLastUpdated] = useState<Date | null>(null);
  const [page, setPage] = useState('Overview');
  const [projects, setProjects] = useState<Row[]>([]), [project, setProject] = useState('');
  const [rows, setRows] = useState<Row[]>([]), [runs, setRuns] = useState<Row[]>([]), [schedules, setSchedules] = useState<Row[]>([]);
  const [run, setRun] = useState<Row | null>(null), [selected, setSelected] = useState<Row | null>(null), [attempts, setAttempts] = useState<Row[]>([]);

  const routeEpoch=useRef(0);
  const selectionRequest=useRef(0);
  const currentDetails=useRef('');currentDetails.current=`${run?.id || ''}:${selected?.id || ''}`;
  const projectSnapshot=useRef(projects);projectSnapshot.current=projects;
  const context = useRef('');
  context.current = `${token}:${project}:${page}:${routeEpoch.current}`;
  const heading = useRef<HTMLHeadingElement>(null);

  const signOut = useCallback(() => {
    sessionStorage.removeItem('dagrion-token');
    setToken(''); setAccount(null); setProjects([]); setProject(''); setRuns([]); setRows([]);
    setRun(null); setSelected(null); setAttempts([]); setError('');
    setPage('Overview'); setLastUpdated(null); setProjectsLoaded(false);
  }, []);

  const api = useCallback(async (path: string, method = 'GET', body?: unknown, extra: Record<string, string> = {}) => {
    const accountRequest=path.startsWith('/auth/')||path==='/account';
    const scope = accountRequest?tokenRef.current:context.current;
    const response = await fetch('/api' + path, {method, signal: AbortSignal.timeout(15000), headers: {'Content-Type': 'application/json', ...(token ? {Authorization: 'Bearer ' + token} : {}), ...extra}, body: body === undefined ? undefined : JSON.stringify(body)});
    const text = await response.text();
    if (scope !== (accountRequest?tokenRef.current:context.current)) throw new StaleResponse();
    if (!response.ok) {
      if (response.status === 401 && token) signOut();
      const messages: Record<number, string> = {401: 'Sign in again; credentials were rejected or the session expired.', 403: 'You do not have permission for this operation.', 404: 'This resource is unavailable.', 409: 'The request conflicts with existing data.', 429: 'Too many requests. Wait a minute and try again.'};
      let detail = '';
      try {detail = JSON.parse(text).error || '';} catch { /* Do not expose proxy HTML. */ }
      throw new Error(detail || messages[response.status] || `Request failed (${response.status}).`);
    }
    if(method !== 'GET') {
      const archived=(body as {archived?: boolean})?.archived;
      let label=path==='/auth/logout-others'?'Other sessions signed out':path==='/auth/me'?'Profile updated':path==='/auth/resend-verification'?'Verification requested':path.endsWith('/definitions')?'Definition created':path.endsWith('/schedules')?(method==='DELETE'?'Schedule disabled':'Schedule created'):method==='DELETE'&&/^\/projects\/[^/]+$/.test(path)?'Project deleted':path==='/auth/change-password'?'Password changed. Other sessions were signed out.':path.endsWith('/validate')?'Workflow validated':path.endsWith('/versions')?'Version published':path.startsWith('/versions/')?(method==='DELETE'?'Version deleted':archived?'Version archived':'Version restored'):path.startsWith('/definitions/')?(method==='DELETE'?'Definition deleted':'Definition updated'):path.endsWith('/cancel')?'Workflow cancelled':path.endsWith('/runs')||path.endsWith('/retry')?'Workflow started':path.includes('/keys')?(method==='DELETE'?'API key revoked':'API key created'):path==='/projects'?'Project created':method==='DELETE'?'Resource deleted':path.startsWith('/projects/')?(archived?'Project archived':'Project updated'):path.includes('logout')?'Signed out':'Changes saved';
      if(method==='PATCH' && /^\/projects\/[^/]+$/.test(path) && !archived) label=projectSnapshot.current.find(p=>path==='/projects/'+p.id)?.archived_at?'Project restored':'Project renamed';
      notify(label);
    }
    return text ? JSON.parse(text) : null;
  }, [token, signOut, notify]);

  async function act(fn: () => Promise<void>) {
    setError('');
    try {await fn();} catch (failure) {
      if (!(failure instanceof StaleResponse)) {setError(message(failure)); notify(message(failure), 'error');}
    }
  }

  const loadAccount=useCallback(async()=>{const value=await api('/auth/me');setAccount(value);},[api]);
  useEffect(()=>{if(token)void loadAccount().catch(failure=>{if(!(failure instanceof StaleResponse))setError(message(failure));});},[token,loadAccount]);
  const loadProjects = useCallback(async () => {
    const values = await api('/projects?includeArchived=true');
    const previous=projectSnapshot.current;
    setProjects(values); setProjectsLoaded(true);
    setProject(current => {const next=values.find((value:Row)=>value.id===current);
      return next && !(next.archived_at && !previous.find(p=>p.id===current)?.archived_at) ? current : '';});
  }, [api]);

  const refresh = useCallback(async () => {
    if (page === 'Account Settings' || (!project && page !== 'Workers')) {setLoading(false); return;}
    const paths = page === 'Workflow Definitions' ? [`/projects/${project}/definitions`, `/projects/${project}/schedules`]
      : page === 'Workers' ? ['/workers'] : page === 'Dead Letter Tasks' ? [`/projects/${project}/dead-letters`]
      : page === 'Projects / API Keys' ? [`/projects/${project}/keys`] : [];
    const detailsScope=currentDetails.current;
    const [currentRuns, values, detail, history] = await Promise.all([
      project && ['Overview','Workflow Runs','Workflow Run Detail'].includes(page) ? api(`/projects/${project}/runs`) : Promise.resolve([]),
      Promise.all(paths.map(path => api(path))),
      run?.id ? api(`/runs/${run.id}`) : Promise.resolve(null),
      selected?.id ? api(`/tasks/${selected.id}/attempts`) : Promise.resolve([]),
    ]);
    if(detailsScope!==currentDetails.current)return;
    setRuns(currentRuns); setRows(values[0] || []); setSchedules(values[1] || []);
    if (detail) {setRun(detail); setSelected(selected ? detail.tasks.find((task: Row) => task.id === selected.id) || null : null); setAttempts(history);}
    setLastUpdated(new Date()); setLoading(false);
  }, [api, project, page, run?.id, selected?.id]);

  useEffect(() => {
    if (!token) return;
    void loadProjects().catch(failure => {if (!(failure instanceof StaleResponse)) {setError(message(failure)); setLoading(false);}});
  }, [token, loadProjects]);
  useEffect(() => {
    if (!token || page === 'Account Settings') return;
    let active = true, inFlight = false;
    const update = async () => {
      if (!active || inFlight) return;
      inFlight = true;
      try {await refresh();} catch (failure) {if (active && !(failure instanceof StaleResponse)) {setError(message(failure)); setLoading(false);}} finally {inFlight = false;}
    };
    void update();
    const timer = window.setInterval(() => {if (!document.hidden) void update();}, 2500);
    return () => {active = false; window.clearInterval(timer);};
  }, [token, refresh]);
  useEffect(() => {heading.current?.focus();}, [page]);

  function navigate(next: string) {
    routeEpoch.current++; selectionRequest.current++;
    setLoading(true); setNavOpen(false); setSearch(''); setPage(next); setRows([]); setRun(null); setSelected(null); setAttempts([]); setError(''); setLastUpdated(null);
  }
  async function inspect(value: Row) {
    const request=++selectionRequest.current;
    const detail = await api(`/runs/${value.id}`);
    if(request!==selectionRequest.current)return;
    setRun(detail); setSelected(null); setAttempts([]); setPage('Workflow Run Detail');
  }
  async function selectTask(task: Row) {
    const request=++selectionRequest.current;
    const history = await api(`/tasks/${task.id}/attempts`); if(request!==selectionRequest.current)return; setSelected(task); setAttempts(history);
  }
  if (!token) return <Auth onAuthenticated={value => {sessionStorage.setItem('dagrion-token', value); setToken(value);}}/>;

  return <div className="layout">
    {modal}<Button className="mobile-nav secondary" aria-expanded={navOpen} aria-controls="main-navigation" onClick={() => setNavOpen(!navOpen)}>☰ Navigation</Button><a className="skip-link" href="#content">Skip to content</a>
    <aside id="main-navigation" className={navOpen ? 'nav-open' : ''}><Brand/><small className="nav-label">CONTROL PLANE</small>
      <nav aria-label="Main navigation">{pages.map((item, i) => <Button key={item} aria-current={page === item || item === 'Workflow Runs' && page === 'Workflow Run Detail' ? 'page' : undefined} className={page === item || item === 'Workflow Runs' && page === 'Workflow Run Detail' ? 'active' : ''} onClick={() => navigate(item)}><span aria-hidden="true">{['◫', '◇', '↗', '◎', '⚑', '▥', '⚙', '○'][i]}</span>{item}</Button>)}</nav>
      <div className="aside-bottom account-footer"><div className="account-identity"><span className="avatar" aria-hidden="true">{compactName(account?.full_name,account?.email).slice(0,1).toUpperCase()}</span><div><strong>{compactName(account?.full_name,account?.email)}</strong><small title={account?.email}>{account?.email||'Signed in'}</small></div></div><div className="account-actions"><Button className="link" onClick={()=>navigate('Account Settings')}>Account settings</Button><Button className="link" onClick={() => act(async () => {await api('/auth/logout', 'POST', {}); signOut();})}>Log out</Button></div></div>
    </aside>
    <main id="content"><header><div><small className="eyebrow">{page==='Account Settings'?'ACCOUNT':page==='Workers'?'PLATFORM FLEET':projects.find(item => item.id === project)?.name || 'WORKSPACE'}</small><h1 ref={heading} tabIndex={-1}>{page}</h1><p className="sync-status">{page==='Account Settings'?'Manage your identity, security and active sessions.':loading ? 'Loading observations…' : lastUpdated ? `Last refreshed ${lastUpdated.toLocaleTimeString()}` : 'Choose or create a project'}</p></div>{!['Account Settings','Workers'].includes(page)&&<ProjectSwitcher projects={projects} value={project} search={projectSearch} includeArchived={includeArchived} onSearch={setProjectSearch} onArchived={value=>{setIncludeArchived(value);if(!value&&projects.find(p=>p.id===project)?.archived_at)setProject('');}} onChange={value=>{setProject(value);setRuns([]);navigate(page==='Workflow Run Detail'?'Workflow Runs':page);}}/>}</header>
      {error && <div className="error" role="alert"><p>{error}</p><small>A failed write response may be ambiguous. Check existing runs before repeating a launch.</small><div className="actions"><Button className="secondary" onClick={() => act(async () => {await loadProjects(); await refresh();})}>Retry read</Button><Button className="link" onClick={() => setError('')}>Dismiss</Button></div></div>}
      <div className="workspace-content" key={`${page}:${['Account Settings','Workers'].includes(page)?'account':project}`}>
        {!['Account Settings','Workers'].includes(page) && project && projects.find(item=>item.id===project)?.archived_at && <div className="archive-banner"><Badge state="ARCHIVED"/><span>ARCHIVED PROJECT · Read-only. Historical data remains available. Restore the project to make changes.</span><Button className="secondary" onClick={()=>navigate('Projects / API Keys')}>Project settings</Button></div>}
        {((!projects.length && page === 'Overview') || page === 'Projects / API Keys') && projectsLoaded && <CreateProject api={api} created={async id=>{await loadProjects();setProject(id);}}/>}
        {!project && projects.length > 0 && !['Workers','Account Settings'].includes(page) && <section><Empty title="Select a project">Use the workspace selector to inspect executions and manage definitions.</Empty></section>}
        {project && page === 'Overview' && <><div className="stats">{[['Recent runs', runs.length], ['In progress', runs.filter(item => item.status === 'RUNNING').length], ['Succeeded', runs.filter(item => item.status === 'SUCCEEDED').length], ['Failed', runs.filter(item => item.status === 'FAILED').length]].map(([label, value]) => <section key={label}><small>{label}</small><strong>{loading ? '—' : value}</strong><span>Within latest 100 runs</span></section>)}</div><section className="hero"><small className="eyebrow">WORKFLOW DEVELOPMENT</small><h2>From task graph to execution history</h2><p>Publish a workflow version with task types the platform workers implement. Supply JSON input and start a run when you are ready.</p><Button onClick={() => navigate('Workflow Definitions')}>Manage workflow definitions →</Button></section></>}
        {(!projectsLoaded) && <div className="loading" role="status">Fetching the latest database observations…</div>}
        {project && ['Overview', 'Workflow Runs'].includes(page) && <RunList key={`runs:${project}`} runs={runs} inspect={value => act(() => inspect(value))}/>}
        {page === 'Workflow Run Detail' && run && <RunDetail archived={!!projects.find(p=>p.id===project)?.archived_at} run={run} selected={selected} attempts={attempts} select={task => act(() => selectTask(task))} cancel={async () => {if (await confirm('Cancel this workflow? In-flight external effects cannot be undone.')) await act(async () => {await api(`/runs/${run.id}/cancel`, 'POST', {}); await refresh();});}} replay={async () => {if (await confirm('Replay all tasks with new effect keys? Previously successful effects may run again.')) await act(async () => {await inspect(await api(`/runs/${run.id}/retry`, 'POST', {}, {'Idempotency-Key': crypto.randomUUID()}));});}}/>}
        {project && page === 'Workflow Definitions' && <Definitions archived={!!projects.find(p=>p.id===project)?.archived_at} key={`definitions:${project}`} project={project} definitions={rows} schedules={schedules} api={api} act={act} refresh={refresh} inspect={inspect} confirm={confirm}/>}
        {page === 'Workers' && <section><h2>Workers observed on your tasks</h2><label>Search workers, status or capabilities<input type="search" value={search} onChange={e => setSearch(e.target.value)}/></label><p>Only workers that have executed tasks in your projects appear here. Heartbeats run approximately every 3 seconds; stale workers are marked offline after 30 seconds on the next sweep. Registration does not prove Kafka partition assignment.</p>{rows.length && !rows.some(worker => (worker.id + worker.status + worker.supported_types).toLowerCase().includes(search.toLowerCase())) ? <Empty title="No matching workers">Try another worker ID, state or capability.</Empty> : rows.length ? <Table label="Worker fleet"><thead><tr><th>Worker</th><th>Reported state</th><th>Last heartbeat</th><th>Capabilities</th></tr></thead><tbody>{rows.filter(worker => (worker.id + worker.status + worker.supported_types).toLowerCase().includes(search.toLowerCase())).map(worker => <tr key={worker.id}><td className="mono">{worker.id}</td><td><Badge state={worker.status}/></td><td>{dateTime(worker.last_heartbeat)}</td><td><div className="chips">{(Array.isArray(worker.supported_types) ? worker.supported_types : []).map((type: string) => <span key={type}>{type}</span>)}</div></td></tr>)}</tbody></Table> : <Empty title="No workers observed for your account">Ask the installation operator which task types are available, then start a run. Worker credentials are never issued to user accounts.</Empty>}</section>}
        {project && page === 'Dead Letter Tasks' && <section><h2>Tasks requiring attention</h2><label>Search tasks or errors<input type="search" value={search} onChange={e => setSearch(e.target.value)}/></label><p>Retry budget exhausted or failure marked non-retryable. Inspect the cause before replaying the entire workflow.</p>{rows.length && !rows.some(task => (task.task_key + task.error).toLowerCase().includes(search.toLowerCase())) ? <Empty title="No matching tasks">Try another task name or error.</Empty> : rows.length ? rows.filter(task => (task.task_key + task.error).toLowerCase().includes(search.toLowerCase())).map(task => <article className="dead" key={task.id}><div className="section-heading"><h3>{task.task_key}</h3><Badge state={task.status}/></div><p>{task.error || 'No error detail recorded'}</p><p>{task.execution_count} executions · {task.attempt_count} dispatch attempts · {dateTime(task.finished_at)}</p><Button className="link" onClick={() => act(() => inspect({id: task.run_id}))}>Inspect workflow →</Button></article>) : <Empty title="No dead-lettered tasks">No tasks requiring recovery appear in the latest project results.</Empty>}</section>}
        {project && page === 'Metrics' && <Metrics key={`metrics:${project}`} project={project} api={api}/>}
        {project && page === 'Projects / API Keys' && <ApiKeys archived={!!projects.find(p=>p.id===project)?.archived_at} key={`keys:${project}`} project={project} rows={rows} api={api} refresh={refresh} confirm={confirm}/>}
        {page === 'Account Settings' && <AccountSettings onProfileUpdated={loadAccount} api={api} act={act} signOut={signOut} confirm={confirm}/>}
        {page === 'Projects / API Keys' && projects.find(item => item.id === project) && <ProjectSettings key={`settings:${project}`} project={projects.find(item => item.id === project)!} api={api} act={act} refresh={loadProjects} confirm={confirm}/>}
      </div>
      <footer>PostgreSQL is the source of truth <span>·</span> At-least-once execution <span>·</span> Times shown in your local timezone</footer>
    </main>
  </div>;
}

