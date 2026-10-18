import {Button, Copy, JsonBlock} from './Feedback';
import {useId} from 'react';
import {Badge, Empty, Table} from './Common';
import {dateTime, duration, type Row} from '../format';

function Graph({run, select, selected}: {run: Row; select: (task: Row) => void; selected: string | undefined}) {
  const marker = useId().replaceAll(':', '');
  const tasks: Row[] = run.tasks || [];
  const dependencies: Row[] = run.dependencies || [];
  const levels: Record<string, number> = {};
  for (let i = 0; i < tasks.length; i++) {
    for (const task of tasks) {
      const parents = dependencies.filter(d => d.task_key === task.task_key);
      if (parents.every(d => levels[d.depends_on] !== undefined)) {
        levels[task.task_key] = parents.length ? Math.max(...parents.map(d => levels[d.depends_on])) + 1 : 0;
      }
    }
  }
  const counts: Record<number, number> = {};
  const positions: Record<string, {x: number; y: number}> = {};
  tasks.forEach(task => {
    const level = levels[task.task_key] || 0;
    const row = counts[level] || 0;
    counts[level] = row + 1;
    positions[task.task_key] = {x: 16 + level * 230, y: 20 + row * 100};
  });
  const width = Math.max(700, (Math.max(0, ...Object.values(levels)) + 1) * 230);
  const height = Math.max(200, ...Object.values(counts).map(count => count * 100 + 20));
  return <div className="graph" role="region" aria-label="Scrollable dependency graph" tabIndex={0}>
    <svg width={width} height={height} role="group" aria-label="Task dependencies. Each task can be opened with Enter or Space.">
      <defs><marker id={marker} markerWidth="8" markerHeight="8" refX="7" refY="4" orient="auto"><path d="M0,0 L8,4 L0,8" fill="currentColor"/></marker></defs>
      {dependencies.map((d, i) => {
        const a = positions[d.depends_on], b = positions[d.task_key];
        return a && b ? <path key={i} d={`M${a.x + 190},${a.y + 34} C${a.x + 215},${a.y + 34} ${b.x - 25},${b.y + 34} ${b.x},${b.y + 34}`} fill="none" stroke="currentColor" markerEnd={`url(#${marker})`}/> : null;
      })}
      {tasks.map(task => {
        const position = positions[task.task_key];
        return <g key={task.id} className={`graph-task ${task.status}`} role="button" tabIndex={0} aria-pressed={selected === task.id} aria-label={`${task.task_key}, ${task.status}, inspect attempts`} onClick={() => select(task)} onKeyDown={e => {if (e.key === 'Enter' || e.key === ' ') {e.preventDefault(); select(task);}}} transform={`translate(${position.x},${position.y})`}>
          <title>{task.task_key}</title><rect width="190" height="68" rx="8"/><text x="12" y="27">{task.task_key.length > 23 ? task.task_key.slice(0, 22) + '…' : task.task_key}</text><text className="graph-state" x="12" y="49">{task.status.replaceAll('_', ' ')} · #{task.attempt_count}</text>
        </g>;
      })}
    </svg>
  </div>;
}

export function RunDetail({run, selected, attempts, select, cancel, replay, archived=false}: {
  archived?: boolean; run: Row; selected: Row | null; attempts: Row[]; select: (task: Row) => unknown; cancel: () => unknown; replay: () => unknown;
}) {
  const tasks: Row[] = run.tasks || [];
  const completed = tasks.filter(task => task.status === 'SUCCEEDED').length;
  return <>
    <section>
      <div className="section-heading"><div><small className="eyebrow">WORKFLOW EXECUTION</small><h2 className="run-id mono" title={run.id}>{run.id.slice(0,12)}<Copy value={run.id} label="Copy run ID"/></h2></div><Badge state={run.status}/></div>
      <div className="facts"><span>Version<b className="mono" title={run.version_id}>{run.version_id?.slice(0,12)}</b></span><span>Created<b>{dateTime(run.created_at)}</b></span><span>Finished<b>{dateTime(run.finished_at)}</b></span><span>Duration<b>{duration(run.created_at,run.finished_at)}</b></span><span>Tasks succeeded<b>{completed} / {tasks.length}</b></span><span>Concurrency limit<b>{run.max_concurrency}</b></span><span>Scheduled<b>{dateTime(run.scheduled_at)}</b></span><span>Deadline<b>{dateTime(run.deadline)}</b></span></div>
      <progress max={Math.max(1, tasks.length)} value={completed} aria-label={`${completed} of ${tasks.length} tasks succeeded`}/>
      <div className="actions">{run.status === 'RUNNING' && <Button className="danger" disabled={archived} onClick={cancel}>Cancel workflow</Button>}{['FAILED', 'CANCELLED'].includes(run.status) && <><Button className="secondary" disabled={archived} onClick={replay}>Replay entire workflow</Button><small>New run and effect keys. Successful external effects may execute again.</small></>}</div>
      <details><summary>Workflow input</summary><JsonBlock value={run.input} label="Workflow input"/></details><h3 className="subheading">Dependency graph</h3><p>Arrows require successful parent tasks. Select a node or a task row to inspect execution history.</p>
      <Graph run={run} selected={selected?.id} select={select}/>
      <Table label="Workflow tasks"><thead><tr><th>Task</th><th>State</th><th>Executions</th><th>Retries</th><th><span className="sr-only">Inspect</span></th></tr></thead><tbody>{tasks.map(task => <tr key={task.id} className={selected?.id === task.id ? 'selected-row' : ''}><td>{task.task_key}</td><td><Badge state={task.status}/></td><td>{task.execution_count}</td><td>{Math.max(0, (task.execution_count || 0) - 1)}</td><td><Button className="link" aria-label={`Inspect ${task.task_key}`} onClick={() => select(task)}>Attempts →</Button></td></tr>)}</tbody></Table>
    </section>
    {selected ? <section aria-labelledby="task-heading">
      <div className="section-heading"><div><small className="eyebrow">TASK HISTORY</small><h2 id="task-heading">{selected.task_key}</h2></div><Badge state={selected.status}/></div>
      {selected.error && <p className="error">{selected.error}</p>}
      {attempts.length ? <ol className="timeline">{attempts.map(attempt => <li key={attempt.id}>
        <div className="section-heading"><h3>Attempt {attempt.number}</h3><Badge state={attempt.status}/></div>
        <p className="mono">{attempt.worker_id || 'Waiting for a worker'} · {attempt.id}</p>
        <dl className="timeline-dates"><div><dt>Dispatched</dt><dd>{dateTime(attempt.dispatched_at)}</dd></div><div><dt>Claim accepted</dt><dd>{dateTime(attempt.started_at)}</dd></div><div><dt>Terminal event</dt><dd>{dateTime(attempt.finished_at)}</dd></div><div><dt>Result accepted</dt><dd>{dateTime(attempt.result_received_at)}</dd></div></dl>
        <p>Claim-to-terminal: <span className="mono">{duration(attempt.started_at, attempt.finished_at)}</span><small className="block">Session: {attempt.session_id || 'Unclaimed'}. This interval includes result transport and processing.</small></p>
        <details><summary>Attempt output</summary><JsonBlock value={attempt.output} label="Attempt output"/></details>{attempt.failure_kind && <p className="error">{attempt.failure_kind}{attempt.error ? `: ${attempt.error}` : ''}</p>}
      </li>)}</ol> : <Empty title="No dispatch attempts">This task is waiting for dependencies, its due time, or workflow capacity.</Empty>}
      <div className="payload-grid"><details><summary>Dependency outputs</summary><JsonBlock label="Dependency outputs" value={Object.fromEntries((run.dependencies || []).filter((d: Row) => d.task_key === selected.task_key).map((d: Row) => [d.depends_on, tasks.find(t => t.task_key === d.depends_on)?.output]))}/></details><details><summary>Task output</summary><JsonBlock value={selected.output} label="Task output"/></details></div>
    </section> : <section><Empty title="Inspect a task">Choose any task to see attempts, worker ownership, timestamps and outputs.</Empty></section>}
  </>;
}
