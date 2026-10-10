export type Row = Record<string, any>;

export function dateTime(value: unknown): string {
  if (!value) return '—';
  const date = new Date(String(value));
  return Number.isNaN(date.getTime()) ? 'Invalid timestamp' : date.toLocaleString();
}

export function duration(start: unknown, end: unknown): string {
  if (!start || !end) return '—';
  const seconds = (new Date(String(end)).getTime() - new Date(String(start)).getTime()) / 1000;
  return Number.isFinite(seconds) ? `${seconds.toFixed(2)} s` : '—';
}

export function milliseconds(value: number | null | undefined): string {
  return value == null || !Number.isFinite(value) ? 'No samples' : `${(value * 1000).toFixed(2)} ms`;
}

export function filterRuns(runs: Row[], query: string, status: string): Row[] {
  const search = query.trim().toLowerCase();
  return runs.filter(run => (!status || run.status === status) && String(run.id).toLowerCase().includes(search));
}
