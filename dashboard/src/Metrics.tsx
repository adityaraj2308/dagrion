import {useEffect, useState} from 'react';

type Props = {project: string; api: (path: string) => Promise<Record<string, number>>};
export function Metrics({project, api}: Props) {
  const [data, setData] = useState<Record<string, number>>({});
  const [error, setError] = useState('');
  useEffect(() => {
    let mounted = true;
    const update = async () => {
      try { const value = await api(`/projects/${project}/metrics`); if (mounted) {setData(value); setError('');} }
      catch (failure) { if (mounted) setError(String(failure)); }
    };
    void update();
    const timer = setInterval(() => void update(), 30000);
    return () => { mounted = false; clearInterval(timer); };
  }, [project]);
  return <>
    {error && <p className="error">{error}</p>}
    <section><h2>Execution metrics</h2><p>Project-scoped database observations, refreshed every 30 seconds. Counts and latency percentiles cover retained history. These are observations of your deployment, not published benchmarks.</p></section>
    <div className="stats">{Object.entries(data).filter(([key]) => !key.includes('_0.')).map(([key, value]) =>
      <section key={key}><small>{key.replaceAll('_', ' ')}</small><strong>{value.toLocaleString()}</strong></section>)}</div>
    <section><h2>Latency distribution</h2><table><thead><tr><th>Stage</th><th>p50</th><th>p95</th><th>p99</th></tr></thead><tbody>
      {['scheduling', 'queue', 'execution'].map(stage => <tr key={stage}><td>{stage}</td>{['0.5','0.95','0.99'].map(q => <td key={q}>{((data[`${stage}_${q}`] || 0) * 1000).toFixed(1)} ms</td>)}</tr>)}
    </tbody></table><p>Scheduling: eligible → dispatched. Queue: dispatched → claimed. Execution: claimed → terminal attempt. Missing samples display zero.</p></section>
  </>;
}
