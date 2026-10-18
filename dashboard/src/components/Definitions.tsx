import {Button, Form, JsonBlock} from './Feedback';
import {useRef, useState} from 'react';
import {dateTime, type Row} from '../format';
import {Empty, Table} from './Common';
import type {Api} from './Settings';
import type {Confirm} from './Confirm';
import {objectJson, definitionJson, validation} from '../workflowJson';
function Preview({spec}: {spec: Row}) {
  const tasks: Row[] = spec.tasks || [];
  return <div className="dag-preview" aria-label="Dependency preview">{tasks.map(task => <article key={task.key}><strong>{task.key}</strong><small>{task.type}</small><span>{task.dependsOn?.length ? 'After: ' + task.dependsOn.join(', ') : 'Root task · can start independently'}</span></article>)}</div>;
}
export function Definitions({project, definitions, schedules, api, act, refresh, inspect, confirm, archived=false}: {
  archived?: boolean; project: string; definitions: Row[]; schedules: Row[]; api: Api; confirm: Confirm;
  act: (fn: () => Promise<void>) => Promise<void>; refresh: () => Promise<void>; inspect: (run: Row) => Promise<void>;
}) {
  const requestSequence=useRef(0);
  const [name, setName] = useState(''), [search, setSearch] = useState('');
  const [definition, setDefinition] = useState('');
  const [editing,setEditing]=useState(false),[editName,setEditName]=useState('');
  const [versions, setVersions] = useState<Row[]>([]), [version, setVersion] = useState('');
  const [published, setPublished] = useState<Row | null>(null);
  const [includeArchived, setIncludeArchived] = useState(false);
  const [spec, setSpec] = useState(''), [input, setInput] = useState('');
  const [scheduledAt, setScheduledAt] = useState('');
  const [limit, setLimit] = useState(16), [timeout, setTimeoutSeconds] = useState(3600), [interval, setIntervalSeconds] = useState(3600);
  const [notice, setNotice] = useState('');
  const specError = validation(spec, true), inputError = validation(input);
  async function loadVersion(id: string) {
    const sequence=++requestSequence.current;
    if (!id) {setVersion('');setPublished(null);return;}
    const value = await api(`/versions/${id}`);
    if(sequence!==requestSequence.current)return;
    setVersion(id);
    setPublished({tasks: value.tasks.map((t: Row) => ({key: t.task_key, type: t.type, dependsOn: value.dependencies.filter((d: Row) => d.task_key === t.task_key).map((d: Row) => d.depends_on), retry: {maxAttempts: t.max_attempts, initialDelay: t.initial_delay_ms, multiplier: t.multiplier, maxDelay: t.max_delay_ms, jitter: t.jitter}, timeoutSeconds: t.timeout_seconds, priority: t.priority, delayMs: t.delay_ms}))});
  }
  async function load(id: string, _archived = includeArchived, selected = version) {
    const values = await api(`/definitions/${id}/versions?includeArchived=true`);
    setVersions(values); await loadVersion(values.some((v:Row)=>v.id===selected)?selected:'');
  }
  const chosen = versions.find(v => v.id === version);
  return <>
    <section><h2>Workflow definitions</h2><p>Create a definition, publish an immutable DAG, select task types supported by the operator-managed fleet, then submit input.</p>
      <Form disabled={archived} className="actions" onSubmit={async e => {e.preventDefault(); await act(async () => {const value = await api(`/projects/${project}/definitions`, 'POST', {name}); setName(''); setDefinition(value.id); setVersions([]); setVersion(''); setPublished(null); setSpec(''); await refresh();});}}><label>Definition name<input required maxLength={120} value={name} onChange={e => setName(e.target.value)}/></label><Button pendingText="Creating…" disabled={archived}>Create definition</Button></Form>
      <label>Search definitions<input type="search" value={search} onChange={e => setSearch(e.target.value)}/></label>
      <div className="definition-list">{definitions.filter(d => d.name.toLowerCase().includes(search.toLowerCase())).map(d => <Button className={definition === d.id ? '' : 'secondary'} aria-pressed={definition === d.id} key={d.id} onClick={() => act(async () => {if(spec && !await confirm('Discard the unpublished draft and switch definitions?'))return; setDefinition(d.id);setEditing(false); setSpec(''); setNotice(''); await load(d.id, true, '');})}>{d.name}</Button>)}</div>
      {!definitions.length && <Empty title="Create your first definition">Define a workflow as a DAG of tasks, then publish an immutable version before running it.</Empty>}
    </section>
    {definition && <>
      <section><div className="section-heading"><div><small className="eyebrow">DEFINITION</small><h2>{definitions.find(d=>d.id===definition)?.name}</h2></div><Button className="secondary compact" disabled={archived} onClick={()=>{setEditName(definitions.find(d=>d.id===definition)?.name||'');setEditing(true);}}>Edit definition</Button></div>
        {editing&&<Form className="actions" disabled={archived} onSubmit={async()=>{await api(`/definitions/${definition}`,'PATCH',{name:editName.trim()});await refresh();setEditing(false);}}><label>Definition name<input required maxLength={120} value={editName} onChange={e=>setEditName(e.target.value)}/></label><Button disabled={!editName.trim()} pendingText="Saving…">Save definition</Button><Button type="button" className="link" onClick={()=>setEditing(false)}>Cancel edit</Button></Form>}
        <div className="resource-actions"><Button className="danger compact" disabled={archived||versions.length>0} onClick={async()=>{if(await confirm('Delete workflow definition? Permanently delete this definition. This action cannot be undone.','DELETE')){await api(`/definitions/${definition}`,'DELETE',{confirmation:'DELETE'});setDefinition('');setSpec('');setVersions([]);setVersion('');setPublished(null);await refresh();}}}>Delete definition permanently</Button>{versions.length>0&&<small>Definitions with published versions cannot be deleted. Remove unused versions first; archive versions with history.</small>}</div>
      </section>
      <section><h2>New version draft</h2><p>This blank editor is a new draft. Publishing creates a separate immutable version. Required fields: tasks, key, type, dependsOn, retry and timeoutSeconds. See the worker integration guide for the contract.</p>
        <label>Task specification (JSON)<textarea rows={14} className="mono" spellCheck={false} value={spec} onChange={e => {setSpec(e.target.value); setNotice('');}} aria-describedby="spec-validation"/></label>
        <p id="spec-validation" className={spec && specError ? 'error' : ''}>{spec ? specError || 'Local validation passed. Server validation applies on publish.' : 'Enter your task specification to begin.'}</p>
        <div className="actions"><Button className="secondary" disabled={archived || !spec.trim()} onClick={() => {try{setSpec(JSON.stringify(JSON.parse(spec), null, 2));}catch{throw new Error("Unable to format: correct the JSON syntax first.");}}}>Format JSON</Button><Button className="secondary" disabled={archived || !!specError} onClick={() => act(async () => {await api(`/definitions/${definition}/validate`, 'POST', definitionJson(spec)); setNotice('Server validation passed.');})}>Validate with server</Button><Button pendingText="Publishing…" disabled={archived || !!specError} onClick={async () => {if (await confirm('Publish this draft as a new immutable version? Published task definitions cannot be edited.')) await act(async () => {const result = await api(`/definitions/${definition}/versions`, 'POST', definitionJson(spec)); await load(definition, includeArchived, result.id); setSpec(''); setNotice('Version published.');});}}>Publish version</Button></div>
        {!specError && <Preview spec={definitionJson(spec)}/>} {notice && <p role="status">{notice}</p>}
      </section>
      <section><h2>Published versions</h2><label className="checkbox"><input type="checkbox" checked={includeArchived} onChange={e => {const checked = e.target.checked; setIncludeArchived(checked);if(!checked&&chosen?.archived_at)void loadVersion('');}}/>Include archived versions</label>
        {versions.length ? <><label>Inspect version<select value={version} onChange={e => void act(() => loadVersion(e.target.value))}><option value="">Select a version</option>{versions.filter(v=>includeArchived || !v.archived_at).map(v => <option key={v.id} value={v.id}>Version {v.version}{v.latest ? ' · Latest' : ''}{v.archived_at ? ' · Archived' : ''}</option>)}</select></label><p>{chosen ? 'Version ' + chosen.version : 'Select a published version to inspect it'} {chosen?.latest && <span className="badge SUCCEEDED">Latest</span>}{chosen && <> · Published {dateTime(chosen.created_at)}</>}</p>
          {published && <><Preview spec={published}/><details><summary>View immutable JSON</summary><JsonBlock value={published} label="Immutable definition"/></details></>}
          <div className="resource-actions actions"><Button className="secondary" disabled={archived||!published} onClick={async()=>{if(spec&&!await confirm('Replace the unpublished draft with a copy of this version?'))return;setSpec(JSON.stringify(published,null,2));setNotice('Copied to a new draft. The published version is unchanged.');}}>Edit as new draft</Button><Button className="secondary" disabled={archived || !version} onClick={async () => {if (await confirm(chosen?.archived_at ? 'Restore this version to the default list?' : 'Hide this version from the default list? Historical runs and schedules keep their original definition.')) await act(async () => {await api(`/versions/${version}`, 'PATCH', {archived: !chosen?.archived_at}); await load(definition, true, chosen?.archived_at?version:'');});}}>{chosen?.archived_at ? 'Restore version' : 'Archive version'}</Button>{chosen?.can_delete&&<Button className="danger" disabled={archived} onClick={async()=>{if(await confirm('Delete version? Permanently delete this unused version. This action cannot be undone.','DELETE')){await api(`/versions/${version}`,'DELETE',{confirmation:'DELETE'});await load(definition,includeArchived,'');}}}>Delete version permanently</Button>}</div>{chosen&&!chosen.can_delete&&<p className="field-help">Versions referenced by runs or schedules cannot be deleted. Archive to hide them from the active list.</p>}</> : <Empty title="No published versions">Publish your first draft or include archived versions.</Empty>}
      </section>
      {version && !chosen?.archived_at && <section><h2>Start workflow · version {chosen?.version}</h2><p>Provide your own JSON object. Use an empty object if your handlers require no input.</p>
        <label>Workflow input (JSON)<textarea rows={5} className="mono" spellCheck={false} value={input} onChange={e => setInput(e.target.value)} aria-describedby="input-validation"/></label><p id="input-validation" className={input && inputError ? 'error' : ''}>{input ? inputError || 'Valid JSON object' : 'Input is required.'}</p><Button className="secondary" disabled={!!inputError} onClick={() => setInput(JSON.stringify(objectJson(input), null, 2))}>Format JSON</Button>
        <Form disabled={archived} onSubmit={async e => {e.preventDefault(); await act(async () => {const run = await api(`/projects/${project}/runs`, 'POST', {versionId: version, input: objectJson(input), scheduledAt: scheduledAt ? new Date(scheduledAt).toISOString() : null, maxConcurrency: limit, timeoutSeconds: timeout}, {'Idempotency-Key': crypto.randomUUID()}); await inspect(run);});}}>
          <div className="filters"><label>Start at (local time; optional)<input type="datetime-local" value={scheduledAt} onChange={e => setScheduledAt(e.target.value)}/></label><label>Concurrency<input type="number" required min={1} max={1000} value={limit} onChange={e => setLimit(Number(e.target.value))}/></label><label>Timeout (seconds)<input type="number" required min={1} max={604800} value={timeout} onChange={e => setTimeoutSeconds(Number(e.target.value))}/></label></div><Button pendingText="Starting…" disabled={archived || !!inputError}>Start run</Button>
        </Form><hr/><h3>Recurring execution</h3><p>Uses the selected immutable version and input. Missed intervals coalesce after an outage.</p><Form disabled={archived} className="actions" onSubmit={async e => {e.preventDefault(); await act(async () => {await api(`/projects/${project}/schedules`, 'POST', {versionId: version, input: objectJson(input), intervalSeconds: interval, firstFireAt: scheduledAt ? new Date(scheduledAt).toISOString() : new Date().toISOString()}); await refresh(); setNotice('Schedule created.');});}}><label>Interval (seconds)<input type="number" required min={10} max={31536000} value={interval} onChange={e => setIntervalSeconds(Number(e.target.value))}/></label><Button pendingText="Creating…" disabled={archived || !!inputError}>Create schedule</Button></Form>
      </section>}
    </>}
    <section><h2>Project schedules</h2>{schedules.length ? <Table label="Recurring schedules"><thead><tr><th>Schedule</th><th>Next fire</th><th>Interval</th><th>State / action</th></tr></thead><tbody>{schedules.map(s => <tr key={s.id}><td className="mono">{s.id.slice(0, 12)}</td><td>{dateTime(s.next_fire_at)}</td><td>{s.interval_seconds} s</td><td>{s.enabled ? <Button disabled={archived} className="danger" onClick={async () => {if (await confirm('Disable this recurring schedule? Existing runs continue.')) await act(async () => {await api(`/projects/${project}/schedules/${s.id}`, 'DELETE'); await refresh();});}}>Disable</Button> : 'Disabled'}</td></tr>)}</tbody></Table> : <Empty title="No recurring schedules">Choose a definition and published version to schedule execution.</Empty>}</section>
  </>;
}
