import test from 'node:test';
import assert from 'node:assert/strict';
import { cleanResumeHandle } from './token.js';

test('resume handle accepts a safe token and rejects junk', () => {
  assert.equal(cleanResumeHandle('abc_DEF-123.+=/~'), 'abc_DEF-123.+=/~');
  assert.equal(cleanResumeHandle(''), '');
  assert.equal(cleanResumeHandle('short'), '');
  assert.equal(cleanResumeHandle('bad handle with spaces!!'), '');
  assert.equal(cleanResumeHandle(12), '');
  assert.equal(cleanResumeHandle('a'.repeat(513)), '');
});
