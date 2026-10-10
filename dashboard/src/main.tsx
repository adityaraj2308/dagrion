import React, {useCallback, useEffect, useRef, useState} from 'react';
import {createRoot} from 'react-dom/client';
import './style.css';
import {Metrics} from './Metrics';
import {Badge, Empty, Table} from './components/Common';
import {RunList} from './components/RunList';
import {RunDetail} from './components/RunDetail';
import {Definitions, example, exampleInput} from './components/Definitions';
import {dateTime, type Row} from './format';

const pages = ['Overview', 'Workflow Definitions', 'Workflow Runs', 'Workers', 'Dead Letter Tasks', 'Metrics', 'Projects / API Keys'];
class StaleResponse extends Error {}

function App() {
  const [token, setToken] = useState(() => sessionStorage.getItem('dagrion-token') || '');
  const [email, setEmail] = useState(''), [password, setPassword] = useState('');
  const [error, setError] = useState(''), [notice, setNotice] = useState('');
  const [busy, setBusy] = useState(false), [loading, setLoading] = useState(true);
  const [projectsLoaded, setProjectsLoaded] = useState(false);
  const [lastUpdated, setLastUpdated] = useState<Date | null>(null);
  const [page, setPage] = useState('Overview');
  const [projects, setProjects] = useState<Row[]>([]), [project, setProject] = useState('');
  const [rows, setRows] = useState<Row[]>([]), [runs, setRuns] = useState<Row[]>([]), [schedules, setSchedules] = useState<Row[]>([]);
  const [run, setRun] = useState<Row | null>(null), [selected, setSelected] = useState<Row | null>(null), [attempts, setAttempts] = useState<Row[]>([]);
  const [name, setName] = useState(''), [input, setInput] = useState(exampleInput);
  const actionLock = useRef(false);
  const context = useRef('');
  context.current = `${token}:${project}:${page}`;
  const heading = useRef<HTMLHeadingElement>(null);

  const signOut = useCallback(() => {
    sessionStorage.removeItem('dagrion-token');
    setToken(''); setPassword(''); setProjects([]); setProject(''); setRuns([]); setRows([]);
    setRun(null); setSelected(null); setAttempts([]); setNotice(''); setError(''); setName(''); setInput(exampleInput);
    setPage('Overview'); setLastUpdated(null); setProjectsLoaded(false);
  }, []);

  const api = useCallback(async (path: string, method = 'GET', body?: unknown, extra: Record<string, string> = {}) => {
    const scope = context.current;
    const response = await fetch('/api' + path, {method, signal: AbortSignal.timeout(15000), headers: {'Content-Type': 'application/json', ...(token ? {Authorization: 'Bearer ' + token} : {}), ...extra}, body: body === undefined ? undefined : JSON.stringify(body)});
    const text = await response.text();
    if (scope !== context.current) throw new StaleResponse();
    if (!response.ok) {
      if (response.status === 401 && token) signOut();
      const messages: Record<number, string> = {401: 'Sign in again; credentials were rejected or the session expired.', 403: 'You do not have permission for this operation.', 404: 'This resource is unavailable.', 409: 'The request conflicts with existing data.', 429: 'Too many requests. Wait a minute and try again.'};
      let detail = '';
      try {detail = JSON.parse(text).error || '';} catch { /* Do not expose proxy HTML. */ }
      throw new Error(messages[response.status] || detail || `Request failed (${response.status}).`);
    }
    return text ? JSON.parse(text) : null;
  }, [token, signOut]);

  async function act(fn: () => Promise<void>) {
    if (actionLock.current) return;
    actionLock.current = true; setBusy(true); setError('');
    try {await fn();} catch (failure) {
      if (!(failure instanceof StaleResponse)) setError(failure instanceof Error ? failure.message : 'Request failed.');
    } finally {actionLock.current = false; setBusy(false);}
  }

  const loadProjects = useCallback(async () => {
    const values = await api('/projects'); setProjects(values); setProjectsLoaded(true);
    setProject(current => current || values[0]?.id || '');
  }, [api]);

  const refresh = useCallback(async () => {
    if (!project && page !== 'Workers') {setLoading(false); return;}
    const paths = page === 'Workflow Definitions' ? [`/projects/${project}/definitions`, `/projects/${project}/schedules`]
      : page === 'Workers' ? ['/workers'] : page === 'Dead Letter Tasks' ? [`/projects/${project}/dead-letters`]
      : page === 'Projects / API Keys' ? [`/projects/${project}/keys`] : [];
    const [currentRuns, values, detail, history] = await Promise.all([
      project ? api(`/projects/${project}/runs`) : Promise.resolve([]),
      Promise.all(paths.map(path => api(path))),
      run?.id ? api(`/runs/${run.id}`) : Promise.resolve(null),
      selected?.id ? api(`/tasks/${selected.id}/attempts`) : Promise.resolve([]),
    ]);
    setRuns(currentRuns); setRows(values[0] || []); setSchedules(values[1] || []);
    if (detail) {setRun(detail); setSelected(selected ? detail.tasks.find((task: Row) => task.id === selected.id) || null : null); setAttempts(history);}
    setLastUpdated(new Date()); setLoading(false);
  }, [api, project, page, run?.id, selected?.id]);

  useEffect(() => {
    if (!token) return;
    void loadProjects().catch(failure => {if (!(failure instanceof StaleResponse)) {setError(String(failure)); setLoading(false);}});
  }, [token, loadProjects]);
  useEffect(() => {
    if (!token) return;
    let active = true, inFlight = false;
    setLoading(true);
    const update = async () => {
      if (inFlight) return;
      inFlight = true;
      try {await refresh();} catch (failure) {if (active && !(failure instanceof StaleResponse)) {setError(String(failure)); setLoading(false);}} finally {inFlight = false;}
    };
    void update();
    const timer = window.setInterval(() => {if (!document.hidden) void update();}, 2500);
    return () => {active = false; window.clearInterval(timer);};
  }, [token, refresh]);
  useEffect(() => {heading.current?.focus();}, [page]);

  function navigate(next: string) {
    setPage(next); setRows([]); setRun(null); setSelected(null); setAttempts([]); setNotice(''); setError(''); setLastUpdated(null);
  }
  async function inspect(value: Row) {
    const detail = await api(`/runs/${value.id}`);
    setRun(detail); setSelected(null); setAttempts([]); setPage('Workflow Run Detail');
  }
  async function selectTask(task: Row) {
    const history = await api(`/tasks/${task.id}/attempts`); setSelected(task); setAttempts(history);
  }
  async function auth(register: boolean) {
    const result = await api('/auth/' + (register ? 'register' : 'login'), 'POST', {email, password});
    setPassword(''); sessionStorage.setItem('dagrion-token', result.token); setToken(result.token);
  }

  if (!token) return <main className="login">
    <div className="brand"><b aria-hidden="true">◈</b> DAGRION</div><small className="eyebrow">WORKFLOW CONTROL PLANE</small>
    <h1>Every task.<br/>A durable record.</h1><p>Inspect workflow dependencies, worker ownership and recovery from one execution console.</p>
    <form onSubmit={e => {e.preventDefault(); const register = (e.nativeEvent as SubmitEvent).submitter?.getAttribute('value') === 'register'; void act(() => auth(register));}}>
      <fieldset disabled={busy}><label>Email<input type="email" autoComplete="username" value={email} onChange={e => setEmail(e.target.value)} required/></label><label>Password <small>12–72 characters</small><input type="password" autoComplete="current-password" minLength={12} maxLength={72} value={password} onChange={e => setPassword(e.target.value)} required/></label><div className="actions"><button type="submit" value="login">Sign in</button><button type="submit" value="register" className="secondary">Create account</button></div></fieldset>
    </form>{busy && <p role="status">Authenticating…</p>}{error && <p className="error" role="alert">{error}</p>}<div className="login-note">PostgreSQL durable state <span>·</span> Kafka transport<br/>At-least-once execution · Idempotent effects belong to your application</div>
  </main>;

  return <div className="layout">
    <a className="skip-link" href="#content">Skip to content</a>
    <aside><div className="brand"><b aria-hidden="true">◈</b> DAGRION</div><small className="nav-label">CONTROL PLANE</small>
      <nav aria-label="Main navigation">{pages.map((item, i) => <button key={item} aria-current={page === item || item === 'Workflow Runs' && page === 'Workflow Run Detail' ? 'page' : undefined} className={page === item || item === 'Workflow Runs' && page === 'Workflow Run Detail' ? 'active' : ''} onClick={() => navigate(item)}><span aria-hidden="true">{['◫', '◇', '↗', '◎', '⚑', '▥', '⚙'][i]}</span>{item}</button>)}</nav>
      <div className="aside-bottom"><strong>Execution console</strong><small>Inspect · Diagnose · Recover</small><button className="secondary" onClick={signOut}>Sign out</button></div>
    </aside>
    <main id="content"><header><div><small className="eyebrow">{projects.find(item => item.id === project)?.name || 'WORKSPACE'}</small><h1 ref={heading} tabIndex={-1}>{page}</h1><p className="sync-status">{loading ? 'Loading observations…' : lastUpdated ? `Last refreshed ${lastUpdated.toLocaleTimeString()}` : 'Choose or create a project'}</p></div><label className="project-picker">Current project<select value={project} onChange={e => {setProject(e.target.value); setRuns([]); navigate(page === 'Workflow Run Detail' ? 'Workflow Runs' : page);}}><option value="">Select project</option>{projects.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}</select></label></header>
      {error && <div className="error" role="alert"><p>{error}</p><small>A failed write response may be ambiguous. Check existing runs before repeating a launch.</small><div className="actions"><button className="secondary" onClick={() => void act(async () => {await loadProjects(); await refresh();})}>Retry read</button><button className="link" onClick={() => setError('')}>Dismiss</button></div></div>}
      {notice && <div className="notice" role="status"><p>Copy this key now. It will not be shown again.</p><pre>{notice}</pre><button className="secondary" onClick={() => setNotice('')}>Hide key</button></div>}
      {busy && <p className="busy" role="status">Processing request…</p>}
      <fieldset className="workspace-content" disabled={busy} aria-busy={busy || loading}>
        {(!projects.length || page === 'Projects / API Keys') && projectsLoaded && !loading && <section><h2>Create a project</h2><p>Group definitions, executions and application credentials within a project.</p><form className="actions" onSubmit={e => {e.preventDefault(); void act(async () => {const value = await api('/projects', 'POST', {name}); await loadProjects(); setProject(value.id); setName('');});}}><label>Project name<input required maxLength={120} placeholder="e.g. Data pipelines" value={name} onChange={e => setName(e.target.value)}/></label><button>Create project</button></form></section>}
        {!project && projects.length > 0 && page !== 'Workers' && <section><Empty title="Select a project">Use the workspace selector to inspect executions and manage definitions.</Empty></section>}
        {project && page === 'Overview' && <><div className="stats">{[['Recent runs', runs.length], ['In progress', runs.filter(item => item.status === 'RUNNING').length], ['Succeeded', runs.filter(item => item.status === 'SUCCEEDED').length], ['Failed', runs.filter(item => item.status === 'FAILED').length]].map(([label, value]) => <section key={label}><small>{label}</small><strong>{loading ? '—' : value}</strong><span>Within latest 100 runs</span></section>)}</div><section className="hero"><div><small className="eyebrow">EXAMPLE WORKFLOW</small><h2>See dependency-aware execution.</h2><p>Payment and inventory run in parallel. Invoice, shipment and notification follow. The default input triggers one simulated payment failure to demonstrate retry recovery.</p></div><details><summary>Configure example input</summary><label>Workflow input (JSON)<textarea className="mono" rows={4} value={input} onChange={e => setInput(e.target.value)}/></label></details><button onClick={() => void act(async () => {const definition = await api(`/projects/${project}/definitions`, 'POST', {name: 'E-commerce ' + new Date().toISOString()}); const version = await api(`/definitions/${definition.id}/versions`, 'POST', example); await inspect(await api(`/projects/${project}/runs`, 'POST', {versionId: version.id, input: JSON.parse(input)}, {'Idempotency-Key': crypto.randomUUID()}));})}>Launch example workflow →</button></section></>}
        {(loading || !projectsLoaded) && <div className="loading" role="status">Fetching the latest database observations…</div>}
        {project && !loading && ['Overview', 'Workflow Runs'].includes(page) && <RunList key={project} runs={runs} inspect={value => void act(() => inspect(value))}/>}
        {page === 'Workflow Run Detail' && run && <RunDetail run={run} selected={selected} attempts={attempts} select={task => void act(() => selectTask(task))} cancel={() => {if (window.confirm('Cancel this workflow? In-flight external effects cannot be undone.')) void act(async () => {await api(`/runs/${run.id}/cancel`, 'POST', {}); await refresh();});}} replay={() => {if (window.confirm('Replay all tasks with new effect keys? Previously successful effects may run again.')) void act(async () => {await inspect(await api(`/runs/${run.id}/retry`, 'POST', {}, {'Idempotency-Key': crypto.randomUUID()}));});}}/>}
        {project && page === 'Workflow Definitions' && !loading && <Definitions key={project} project={project} definitions={rows} schedules={schedules} api={api} act={act} refresh={refresh} inspect={inspect}/>}
        {page === 'Workers' && !loading && <section><h2>Registered worker fleet</h2><p>Global fleet visible to signed-in users. Heartbeats run approximately every 3 seconds; stale workers are marked offline after 30 seconds on the next sweep. Registration does not prove Kafka partition assignment.</p>{rows.length ? <Table label="Worker fleet"><thead><tr><th>Worker</th><th>Reported state</th><th>Last heartbeat</th><th>Capabilities</th></tr></thead><tbody>{rows.map(worker => <tr key={worker.id}><td className="mono">{worker.id}</td><td><Badge state={worker.status}/></td><td>{dateTime(worker.last_heartbeat)}</td><td><div className="chips">{(Array.isArray(worker.supported_types) ? worker.supported_types : []).map((type: string) => <span key={type}>{type}</span>)}</div></td></tr>)}</tbody></Table> : <Empty title="No workers registered">Start a Java or Python worker with the configured fleet credentials.</Empty>}</section>}
        {project && page === 'Dead Letter Tasks' && !loading && <section><h2>Tasks requiring attention</h2><p>Retry budget exhausted or failure marked non-retryable. Inspect the cause before replaying the entire workflow.</p>{rows.length ? rows.map(task => <article className="dead" key={task.id}><div className="section-heading"><h3>{task.task_key}</h3><Badge state={task.status}/></div><p>{task.error || 'No error detail recorded'}</p><button className="link" onClick={() => void act(() => inspect({id: task.run_id}))}>Inspect workflow →</button></article>) : <Empty title="No dead-lettered tasks">No tasks requiring recovery appear in the latest project results.</Empty>}</section>}
        {project && page === 'Metrics' && <Metrics key={project} project={project} api={api}/>}
        {project && page === 'Projects / API Keys' && !loading && <section><h2>Application API keys</h2><p>Project-scoped credentials. Only hashes are stored; a new key is shown once.</p><form className="actions" onSubmit={e => {e.preventDefault(); void act(async () => {const key = await api(`/projects/${project}/keys`, 'POST', {name}); setNotice(key.key); setName(''); await refresh();});}}><label>Key name<input required maxLength={120} value={name} onChange={e => setName(e.target.value)} placeholder="e.g. Local SDK client"/></label><button>Generate API key</button></form>{rows.length ? <Table label="Application keys"><thead><tr><th>Name</th><th>Created</th><th>State</th><th>Action</th></tr></thead><tbody>{rows.map(key => <tr key={key.id}><td>{key.name}</td><td>{dateTime(key.created_at)}</td><td>{key.revoked_at ? 'Revoked' : 'Active'}</td><td>{!key.revoked_at && <button className="danger" onClick={() => {if (window.confirm(`Revoke ${key.name}? Clients using this key will lose access.`)) void act(async () => {await api(`/projects/${project}/keys/${key.id}`, 'DELETE'); await refresh();});}}>Revoke</button>}</td></tr>)}</tbody></Table> : <Empty title="No application keys">Create a key when an application needs access to this project.</Empty>}</section>}
      </fieldset>
      <footer>PostgreSQL is the source of truth <span>·</span> At-least-once execution <span>·</span> Times shown in your local timezone</footer>
    </main>
  </div>;
}

createRoot(document.getElementById('root')!).render(<React.StrictMode><App/></React.StrictMode>);
