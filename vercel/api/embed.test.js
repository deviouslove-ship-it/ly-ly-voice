import { describe, test } from 'node:test';
import assert from 'node:assert/strict';
import handler from './embed.js';

const API_KEY = 'AIzaSyTESTKEY0123456789abcd';

function mockRes() {
  return {
    statusCode: 0,
    payload: null,
    setHeader() {},
    status(code) { this.statusCode = code; return this; },
    json(body) { this.payload = body; return this; },
  };
}

describe('embed', () => {
  test('parses a string body and logs upstream failures without secrets', async () => {
    const savedKey = process.env.GEMINI_API_KEY;
    const savedSecret = process.env.DEVICE_SECRET;
    const savedFetch = globalThis.fetch;
    const savedError = console.error;
    const logs = [];
    process.env.GEMINI_API_KEY = API_KEY;
    process.env.DEVICE_SECRET = 'device-secret-test';
    console.error = (...args) => logs.push(args.join(' '));
    try {
      globalThis.fetch = async () => ({
        ok: true,
        status: 200,
        text: async () => JSON.stringify({ embedding: { values: [0.1, 0.2] } }),
      });
      const okRes = mockRes();
      await handler({
        method: 'POST',
        headers: { 'x-device-secret': 'device-secret-test' },
        body: '{"text":"nhớ đưa Kem đi học"}',
      }, okRes);
      assert.equal(okRes.statusCode, 200);
      assert.deepEqual(okRes.payload.values, [0.1, 0.2]);

      const bad = mockRes();
      await handler({
        method: 'POST',
        headers: { 'x-device-secret': 'device-secret-test' },
        body: 'not-json',
      }, bad);
      assert.equal(bad.statusCode, 400);
      assert.equal(bad.payload.error, 'missing_text');

      globalThis.fetch = async () => ({
        ok: false,
        status: 401,
        text: async () => JSON.stringify({
          error: { message: `unauthorized ${API_KEY}` },
        }),
      });
      const fail = mockRes();
      await handler({
        method: 'POST',
        headers: { 'x-device-secret': 'device-secret-test' },
        body: { text: 'xin chào' },
      }, fail);
      assert.equal(fail.statusCode, 502);
      assert.equal(fail.payload.error, 'embed_failed');
      assert.equal(fail.payload.status, 401);
      const line = logs.join('\n');
      assert.match(line, /\[ly-ly\] embed upstream status=401 message=/);
      assert.equal(line.includes(API_KEY), false);

      logs.length = 0;
      globalThis.fetch = async () => { throw new Error(`down ${API_KEY}`); };
      const down = mockRes();
      await handler({
        method: 'POST',
        headers: { 'x-device-secret': 'device-secret-test' },
        body: { text: 'xin chào' },
      }, down);
      assert.equal(down.payload.error, 'embed_failed');
      assert.match(logs.join('\n'), /\[ly-ly\] embed upstream status=0 /);
      assert.equal(logs.join('\n').includes(API_KEY), false);
    } finally {
      console.error = savedError;
      globalThis.fetch = savedFetch;
      if (savedKey === undefined) delete process.env.GEMINI_API_KEY;
      else process.env.GEMINI_API_KEY = savedKey;
      if (savedSecret === undefined) delete process.env.DEVICE_SECRET;
      else process.env.DEVICE_SECRET = savedSecret;
    }
  });
});
