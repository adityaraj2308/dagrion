export function objectJson(text: string): Record<string, any> {
  if (!text.trim()) throw new Error('Enter a JSON object. Use {} when no input is required.');
  const value = JSON.parse(text);
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error('Expected a JSON object.');
  return value;
}
export function definitionJson(text: string) {
  const value = objectJson(text);
  if (!Array.isArray(value.tasks) || !value.tasks.length || value.tasks.length > 200) throw new Error('Provide 1–200 tasks in a tasks array.');
  const keys = new Set<string>();
  for (const task of value.tasks) {
    if (!task || !/^[A-Za-z0-9_-]{1,80}$/.test(task.key || '') || !/^[A-Za-z0-9_-]{1,80}$/.test(task.type || '')) throw new Error('Every task needs a key and type using 1–80 letters, digits, underscores or hyphens.');
    if (keys.has(task.key)) throw new Error(`Duplicate task key: ${task.key}`); keys.add(task.key);
    if (!Array.isArray(task.dependsOn) || new Set(task.dependsOn).size !== task.dependsOn.length) throw new Error(`${task.key}: dependsOn must be an array without duplicates.`);
    const r = task.retry;
    if (!r || !Number.isInteger(r.maxAttempts) || r.maxAttempts < 1 || r.maxAttempts > 20 || !Number.isInteger(r.initialDelay) || r.initialDelay < 100 || r.initialDelay > 86400000 || !Number.isInteger(r.maxDelay) || r.maxDelay < r.initialDelay || r.maxDelay > 86400000 || !Number.isFinite(r.multiplier) || r.multiplier < 1 || r.multiplier > 100 || r.jitter != null && (!Number.isFinite(r.jitter) || r.jitter < 0 || r.jitter > 1)) throw new Error(`${task.key}: invalid retry policy.`);
    if (!Number.isInteger(task.timeoutSeconds) || task.timeoutSeconds < 1 || task.timeoutSeconds > 3600) throw new Error(`${task.key}: timeoutSeconds must be 1–3600.`);
    if (task.priority != null && (!Number.isInteger(task.priority) || Math.abs(task.priority) > 100)) throw new Error(`${task.key}: priority must be -100–100.`);
    if (task.delayMs != null && (!Number.isInteger(task.delayMs) || task.delayMs < 0 || task.delayMs > 86400000)) throw new Error(`${task.key}: delayMs must be 0–86400000.`);
  }
  const done = new Set<string>();
  while (done.size < keys.size) {
    const before = done.size;
    for (const task of value.tasks) {
      if (task.dependsOn.some((key: string) => !keys.has(key))) throw new Error(`${task.key}: unknown dependency.`);
      if (task.dependsOn.every((key: string) => done.has(key))) done.add(task.key);
    }
    if (done.size === before) throw new Error('The dependency graph contains a cycle.');
  }
  return value;
}
export function validation(text: string, definition = false): string {
  try {definition ? definitionJson(text) : objectJson(text); return '';} catch (error) {return error instanceof Error ? error.message : 'Invalid JSON';}
}
