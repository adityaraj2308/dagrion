import {test} from 'node:test';
import assert from 'node:assert/strict';
import {compactName,passwordError} from '../src/account.ts';
test('compact identity preserves stored names and safely falls back for legacy accounts',()=>{
 assert.equal(compactName('  Aditya Raj  ','mail@example.test'),'Aditya');
 assert.equal(compactName('李\u2003明','mail@example.test'),'李');
 assert.equal(compactName(null,'legacy@example.test'),'legacy@example.test');
 assert.equal(compactName(undefined,undefined),'Account');
});
test('password policy accepts ten characters and rejects short or oversized UTF-8 values',()=>{
 assert.ok(passwordError('a'.repeat(9)));assert.equal(passwordError('a'.repeat(10)),'');
 assert.equal(passwordError('a'.repeat(72)),'');assert.ok(passwordError('a'.repeat(73)));
 assert.ok(passwordError('界'.repeat(25)));assert.ok(passwordError('😀'.repeat(9)));
 assert.equal(passwordError('😀'.repeat(10)),'');
});
