import {test} from 'node:test';
import assert from 'node:assert/strict';
import {dateTime, duration, milliseconds, filterRuns} from '../src/format.ts';

test('missing latency differs from zero and anomalies remain visible', () => {
  assert.equal(milliseconds(null), 'No samples');
  assert.equal(milliseconds(undefined), 'No samples');
  assert.equal(milliseconds(0), '0.00 ms');
  assert.equal(milliseconds(-.00838), '-8.38 ms');
});
test('duration requires both stored endpoints', () => {
  assert.equal(duration('2026-10-10T00:00:00Z', null), '—');
  assert.equal(duration('2026-10-10T00:00:00Z', '2026-10-10T00:00:01.500Z'), '1.50 s');
  assert.equal(duration('invalid', 'invalid'), '—');
});
test('date formatter tolerates absent or invalid data', () => {
  assert.equal(dateTime(null), '—');
  assert.equal(dateTime('invalid'), 'Invalid timestamp');
});
test('filters combine case-insensitive IDs and exact states without mutation', () => {
  const runs = [{id: 'ABC-123', status: 'RUNNING'}, {id: 'ABC-456', status: 'FAILED'}];
  assert.deepEqual(filterRuns(runs, ' abc ', 'FAILED'), [runs[1]]);
  assert.equal(filterRuns(runs, '', '').length, 2);
  assert.equal(runs.length, 2);
});
