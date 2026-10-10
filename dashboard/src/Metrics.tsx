import {useEffect, useState} from 'react';
import {Table} from './components/Common';
import {milliseconds} from './format';

type Values = Record<string, number | null>;
type Props = {project: string; api: (path: string) => Promise<Values>};
const labels: Record<string, string> = {workflows_started: 'Workflows created', workflows_succeeded: 'Workflows succeeded', workflows_failed: 'Workflows failed', tasks_dispatched: 'Attempts dispatched', tasks_completed: 'Attempts succeeded', tasks_failed: 'Attempts failed', retries: 'Execution retries', dead_letters: 'Dead-lettered tasks', lease_expirations: 'Timed-out attempts'};
export function Metrics({project, api}: Props) {
  const [data, setData] = useState<Values | null>(null);
  const [error, setError] = useState('');
  const [updated, setUpdated] = useState<Date | null>(null);
  useEffect(() => {
    let active = true, inFlight = false;
    const update = async () => {
      if (inFlight) return;
      inFlight = true;
      try {const values = await api(`/projects/${project}/metrics`); if (active) {setData(values); setError(''); setUpdated(new Date());}}
      catch (failure) {if (active) setError(String(failure));}
      finally {inFlight = false;}
    };
    void update();
    const timer = window.setInterval(() => {if (!document.hidden) void update();}, 30000);
    return () => {active = false; window.clearInterval(timer);};
  }, [project, api]);
  return <>
    <section><h2>Execution observations</h2><p>Project-scoped database aggregates across retained history, refreshed every 30 seconds. These are deployment observations, not the published benchmark. Attempt counts include retries.</p><small>{updated ? `Observed at ${updated.toLocaleTimeString()}` : 'Waiting for the first snapshot'}</small></section>
    {error && <p className="error" role="alert">{error} {data ? 'Previous observation retained; it may be stale.' : 'Metrics are unavailable.'}</p>}
    {!data && !error && <p className="loading" role="status">Loading metrics…</p>}
    {data && <><div className="stats">{Object.entries(labels).map(([key, label]) => <section key={key}><small>{label}</small><strong>{data[key]?.toLocaleString() ?? '—'}</strong><span>Retained project history</span></section>)}</div>
      <section><h2>Attempt latency distribution</h2><Table label="Observed latency percentiles"><thead><tr><th>Interval</th><th>Samples</th><th>p50</th><th>p95</th><th>p99</th><th>Negative samples</th></tr></thead><tbody>{['scheduling', 'queue', 'execution'].map(stage => <tr key={stage}><th scope="row">{stage === 'scheduling' ? 'Eligible → dispatch' : stage === 'queue' ? 'Dispatch → claim' : 'Claim → terminal'}</th><td>{data[`${stage}_samples`]?.toLocaleString() ?? '—'}</td>{['0.5', '0.95', '0.99'].map(q => <td className="mono" key={q}>{milliseconds(data[`${stage}_${q}`])}</td>)}<td>{data[`${stage}_negative_samples`]?.toLocaleString() ?? '—'}</td></tr>)}</tbody></Table><p>No samples is distinct from a measured zero. Negative historical observations remain visible. Claim-to-terminal includes result transport and processing; it is not handler-only execution time. Initial scheduler backlog is measured separately by the benchmark harness.</p>
      {['scheduling', 'queue', 'execution'].some(stage => (data[`${stage}_negative_samples`] ?? 0) > 0) && <p className="error" role="alert">Timestamp anomalies exist in retained history. Do not use these aggregates as a valid benchmark; investigate the affected records and clock history.</p>}</section>
    </>}
  </>;
}
