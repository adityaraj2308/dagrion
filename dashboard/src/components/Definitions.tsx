import {useState} from 'react';
import {dateTime, type Row} from '../format';
import {Empty, Table} from './Common';

type Api = (path: string, method?: string, body?: unknown, extra?: Record<string, string>) => Promise<any>;
export const example = {tasks: ['ProcessPayment', 'ReserveInventory', 'GenerateInvoice', 'CreateShipment', 'SendNotification'].map((type, i, names) => ({key: type, type, dependsOn: i < 2 ? [] : i === 2 ? names.slice(0, 2) : [names[i - 1]], retry: {maxAttempts: 4, initialDelay: 1000, multiplier: 2, maxDelay: 10000}, timeoutSeconds: 180}))};
export const exampleInput = '{"orderId":"order-1001","failOnce":true,"delayMs":2000}';

export function Definitions({project, definitions, schedules, api, act, refresh, inspect}: {
  project: string; definitions: Row[]; schedules: Row[]; api: Api;
  act: (fn: () => Promise<void>) => Promise<void>; refresh: () => Promise<void>; inspect: (run: Row) => Promise<void>;
}) {
  const [name, setName] = useState('');
  const [definition, setDefinition] = useState('');
  const [versions, setVersions] = useState<Row[]>([]);
  const [version, setVersion] = useState('');
  const [spec, setSpec] = useState(JSON.stringify(example, null, 2));
  const [input, setInput] = useState(exampleInput);
  const [scheduledAt, setScheduledAt] = useState('');
  const [limit, setLimit] = useState(16);
  const [timeout, setTimeoutSeconds] = useState(3600);
  const [interval, setIntervalSeconds] = useState(3600);
  return <>
    <section><div className="section-heading"><div><h2>Workflow definitions</h2><p>Publish immutable DAG versions. Existing runs keep their original version.</p></div></div>
      <form className="actions" onSubmit={e => {e.preventDefault(); void act(async () => {await api(`/projects/${project}/definitions`, 'POST', {name}); setName(''); await refresh();});}}>
        <label>Definition name<input required maxLength={120} value={name} onChange={e => setName(e.target.value)} placeholder="e.g. Order fulfillment"/></label><button>Create definition</button>
      </form>
      <div className="definition-list">{definitions.map(d => <button className={definition === d.id ? '' : 'secondary'} aria-pressed={definition === d.id} key={d.id} onClick={() => void act(async () => {const values = await api(`/definitions/${d.id}/versions`); setDefinition(d.id); setVersions(values); setVersion(values[0]?.id || '');})}>{d.name}</button>)}</div>
      {!definitions.length && <Empty title="Define the work">Create a definition to publish task types, dependencies and retry policies.</Empty>}
    </section>
    {definition && <section><h2>Publish a version</h2><p>The editor begins with the example DAG; it does not load an existing version for editing.</p>
      <label>Task specification (JSON)<textarea rows={14} className="mono" spellCheck={false} value={spec} onChange={e => setSpec(e.target.value)}/></label>
      <button onClick={() => void act(async () => {const result = await api(`/definitions/${definition}/versions`, 'POST', JSON.parse(spec)); const values = await api(`/definitions/${definition}/versions`); setVersion(result.id); setVersions(values);})}>Publish immutable version</button>
      <hr/><h2>Start a workflow</h2>
      <form onSubmit={e => {e.preventDefault(); void act(async () => {const run = await api(`/projects/${project}/runs`, 'POST', {versionId: version, input: JSON.parse(input), scheduledAt: scheduledAt ? new Date(scheduledAt).toISOString() : null, maxConcurrency: limit, timeoutSeconds: timeout}, {'Idempotency-Key': crypto.randomUUID()}); await inspect(run);});}}>
        <label>Version<select required value={version} onChange={e => setVersion(e.target.value)}><option value="" disabled>Select a version</option>{versions.map(v => <option key={v.id} value={v.id}>Version {v.version}</option>)}</select></label>
        <label>Workflow input (JSON)<textarea rows={3} className="mono" spellCheck={false} value={input} onChange={e => setInput(e.target.value)}/></label>
        <div className="filters"><label>Start at (your local time; optional)<input type="datetime-local" value={scheduledAt} onChange={e => setScheduledAt(e.target.value)}/></label><label>Concurrency<input type="number" required min={1} max={1000} value={limit} onChange={e => setLimit(Number(e.target.value))}/></label><label>Timeout (seconds)<input type="number" required min={1} max={604800} value={timeout} onChange={e => setTimeoutSeconds(Number(e.target.value))}/></label></div><button disabled={!version}>Start run</button>
      </form>
      <hr/><h2>Recurring execution</h2><p>Uses the selected version and input, with default workflow timeout/concurrency. Missed intervals coalesce after an outage.</p>
      <form className="actions" onSubmit={e => {e.preventDefault(); void act(async () => {await api(`/projects/${project}/schedules`, 'POST', {versionId: version, input: JSON.parse(input), intervalSeconds: interval, firstFireAt: scheduledAt ? new Date(scheduledAt).toISOString() : new Date().toISOString()}); await refresh();});}}>
        <label>Interval (seconds)<input type="number" required min={10} max={31536000} value={interval} onChange={e => setIntervalSeconds(Number(e.target.value))}/></label><button disabled={!version}>Create schedule</button>
      </form>
    </section>}
    <section><h2>Project schedules</h2>{schedules.length ? <Table label="Recurring schedules"><thead><tr><th>Schedule</th><th>Next fire</th><th>Interval</th><th>State / action</th></tr></thead><tbody>{schedules.map(s => <tr key={s.id}><td className="mono" title={s.id}>{s.id.slice(0, 12)}</td><td>{dateTime(s.next_fire_at)}</td><td>{s.interval_seconds} s</td><td>{s.enabled ? <button className="danger" onClick={() => void act(async () => {await api(`/projects/${project}/schedules/${s.id}`, 'DELETE'); await refresh();})}>Disable</button> : 'Disabled'}</td></tr>)}</tbody></Table> : <Empty title="No recurring schedules">Choose a definition and version to schedule fixed-interval execution.</Empty>}</section>
  </>;
}
