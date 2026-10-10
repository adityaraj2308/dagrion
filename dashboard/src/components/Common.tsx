import type {ReactNode} from 'react';

export function Badge({state}: {state: string}) {
  return <span className={`badge ${state}`}><span aria-hidden="true" className="status-dot"/>{state.replaceAll('_', ' ')}</span>;
}

export function Empty({title, children}: {title: string; children: ReactNode}) {
  return <div className="empty"><span className="empty-mark" aria-hidden="true">◇</span><h3>{title}</h3><p>{children}</p></div>;
}

export function Table({children, label}: {children: ReactNode; label: string}) {
  return <div className="table-scroll" role="region" aria-label={label} tabIndex={0}><table>{children}</table></div>;
}
