import {Button} from './Feedback';
import {useState} from 'react';
import {Badge, Empty, Table} from './Common';
import {dateTime, duration, filterRuns, type Row} from '../format';

export function RunList({runs, inspect}: {runs: Row[]; inspect: (run: Row) => unknown}) {
  const [query, setQuery] = useState('');
  const [status, setStatus] = useState('');
  const visible = filterRuns(runs, query, status);
  return <section>
    <div className="section-heading"><div><h2>Recent executions</h2><p>Latest 100 runs · refreshes every 2.5 seconds</p></div><span className="count">{visible.length} shown</span></div>
    <div className="filters">
      <label>Find a run<input type="search" placeholder="Search run ID" value={query} onChange={e => setQuery(e.target.value)}/></label>
      <label>State<select value={status} onChange={e => setStatus(e.target.value)}><option value="">All states</option>{['RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED'].map(s => <option key={s}>{s}</option>)}</select></label>
    </div>
    {visible.length ? <Table label="Workflow executions"><thead><tr><th>Workflow run</th><th>State</th><th>Created</th><th>Elapsed to finish</th><th><span className="sr-only">Actions</span></th></tr></thead><tbody>
      {visible.map(run => <tr key={run.id}><td><span className="mono" title={run.id}>{run.id.slice(0, 12)}</span><small className="block">Version {run.version_id?.slice(0, 8)}</small></td><td><Badge state={run.status}/></td><td>{dateTime(run.created_at)}</td><td className="mono">{duration(run.created_at, run.finished_at)}</td><td><Button className="link" aria-label={`Inspect run ${run.id}`} onClick={() => inspect(run)}>Inspect →</Button></td></tr>)}
    </tbody></Table> : <Empty title={runs.length ? 'No matching runs' : 'No executions yet'}>{runs.length ? 'Filters apply to the latest 100 runs. Try another ID or state.' : 'Publish a definition, select task types supported by the operator-managed fleet and start a run.'}</Empty>}
  </section>;
}
