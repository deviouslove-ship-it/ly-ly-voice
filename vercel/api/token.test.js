import test from 'node:test';
import assert from 'node:assert/strict';
import { buildSetup, cleanResumeHandle } from './token.js';

test('resume handle accepts a safe token and rejects junk', () => {
  assert.equal(cleanResumeHandle('abc_DEF-123.+=/~'), 'abc_DEF-123.+=/~');
  assert.equal(cleanResumeHandle(''), '');
  assert.equal(cleanResumeHandle('short'), '');
  assert.equal(cleanResumeHandle('bad handle with spaces!!'), '');
  assert.equal(cleanResumeHandle(12), '');
  assert.equal(cleanResumeHandle('a'.repeat(513)), '');
});

test('setup without a resume handle stays compatible with the old client', () => {
  const setup = buildSetup('Callirrhoe', '');
  assert.deepEqual(setup.sessionResumption, {});
  assert.equal(setup.generationConfig.responseModalities[0], 'AUDIO');
  const names = setup.tools[0].functionDeclarations.map((fn) => fn.name);
  assert.ok(names.includes('current_time'));
  assert.ok(names.includes('create_reminder'));
  const clock = setup.tools[0].functionDeclarations.find((fn) => fn.name === 'current_time');
  assert.equal(clock.parameters.type, 'OBJECT');
  assert.deepEqual(clock.parameters.properties, {});
});

test('a safe resume handle is the only extra field on session resumption', () => {
  const handle = 'abc_DEF-123.+=/~';
  const setup = buildSetup('Callirrhoe', handle);
  assert.deepEqual(setup.sessionResumption, { handle });
});
