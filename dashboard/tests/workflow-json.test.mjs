import test from 'node:test';
import assert from 'node:assert/strict';
import {objectJson, definitionJson, validation} from '../src/workflowJson.ts';
const task = (key, dependsOn = []) => ({key, type: 'TestTask', dependsOn, timeoutSeconds: 60, retry: {maxAttempts: 3, initialDelay: 100, maxDelay: 1000, multiplier: 2}});
test('input starts blank and rejects malformed/non-object JSON', () => {
  for (const value of ['', '{', 'null', '[]', '42']) assert.throws(() => objectJson(value));
  assert.deepEqual(objectJson('{}'), {});
});
test('valid parallel roots and dependent join accepted', () => {
  const tasks = [task('a'), task('b'), task('c', ['a', 'b'])];
  assert.deepEqual(definitionJson(JSON.stringify({tasks})).tasks, tasks);
});
test('cycles, unknown parents and duplicate keys rejected', () => {
  for (const tasks of [[task('a', ['b']), task('b', ['a'])], [task('a', ['missing'])], [task('a'), task('a')]]) assert.throws(() => definitionJson(JSON.stringify({tasks})));
});
test('retry bounds and timeout validated before submission', () => {
  const invalid = task('a'); invalid.retry.maxDelay = 1;
  assert.match(validation(JSON.stringify({tasks: [invalid]}), true), /retry/);
  assert.throws(() => definitionJson(JSON.stringify({tasks: [{...task('a'), timeoutSeconds: 0}]})));
});
