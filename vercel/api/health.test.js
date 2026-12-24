import { test } from 'node:test';
import assert from 'node:assert/strict';
import handler from './health.js';

test('health identifies the story release without disclosing configuration secrets', () => {
  const headers = new Map();
  let code, body;
  handler({}, {
    setHeader(name, value) { headers.set(name.toLowerCase(), value); },
    status(status) { code = status; return this; },
    json(value) { body = value; return value; },
  });
  assert.equal(headers.get('cache-control'), 'no-store');
  assert.equal(headers.get('x-lyly-release'), 'personal-story-20261224');
  assert.equal(code, 200);
  assert.equal(body.ok, true);
  assert.equal(body.service, 'ly-ly-voice');
  assert.equal(typeof body.configured, 'boolean');
  assert.deepEqual(Object.keys(body).sort(), ['configured', 'ok', 'service']);
});
