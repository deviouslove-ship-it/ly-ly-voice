import { describe, test } from 'node:test';
import assert from 'node:assert/strict';
import handler from './think.js';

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

function jsonResponse(status, body) {
  return {
    ok: status >= 200 && status < 300,
    status,
    text: async () => (typeof body === 'string' ? body : JSON.stringify(body)),
  };
}

function answer(text) {
  return jsonResponse(200, {
    candidates: [{ content: { parts: [{ text }] } }],
  });
}

describe('think', () => {
  test('falls back on any hard-model failure and treats empty text as an error', async () => {
    const savedKey = process.env.GEMINI_API_KEY;
    const savedSecret = process.env.DEVICE_SECRET;
    const savedFetch = globalThis.fetch;
    const savedError = console.error;
    const logs = [];
    const calls = [];
    const signals = [];
    process.env.GEMINI_API_KEY = API_KEY;
    process.env.DEVICE_SECRET = 'device-secret-test';
    console.error = (...args) => logs.push(args.join(' '));
    const queue = [];
    globalThis.fetch = async (url, init) => {
      calls.push(String(url));
      signals.push(init && init.signal);
      const next = queue.shift();
      if (!next) throw new Error('unexpected fetch');
      if (next.throw) throw next.throw;
      return next;
    };
    async function post(body) {
      const res = mockRes();
      await handler({
        method: 'POST',
        headers: { 'x-device-secret': 'device-secret-test' },
        body,
      }, res);
      return res;
    }

    try {
      queue.push(
        jsonResponse(404, { error: { message: `model missing ${API_KEY} ` + 'y'.repeat(300) } }),
        answer('trả lời ngắn'),
      );
      let res = await post('{"question":"mấy giờ?","hard":true}');
      assert.equal(res.statusCode, 200);
      assert.equal(res.payload.ok, true);
      assert.equal(res.payload.fallback, true);
      assert.equal(res.payload.model, 'gemini-3.5-flash-lite');
      assert.equal(res.payload.text, 'trả lời ngắn');
      assert.match(calls[0], /gemini-4-hydrogen/);
      assert.match(calls[1], /gemini-3.5-flash-lite/);
      assert.ok(signals[0] && typeof signals[0].aborted === 'boolean');
      assert.ok(signals[1] && typeof signals[1].aborted === 'boolean');
      const logged = logs.join('\n');
      assert.match(logged, /\[ly-ly\] think upstream status=404 message=/);
      assert.equal(logged.includes(API_KEY), false);
      assert.equal(logged.includes('x-goog-api-key'), false);
      assert.ok(logged.length < 400);

      queue.push(jsonResponse(200, {
        candidates: [{ content: { parts: [
          { thought: true, text: 'nội dung suy luận nội bộ' },
          { text: 'chỉ đọc câu trả lời' },
        ] } }],
      }));
      res = await post({ question: 'hỏi thử', hard: false });
      assert.equal(res.payload.text, 'chỉ đọc câu trả lời');

      calls.length = 0;
      logs.length = 0;
      queue.push(jsonResponse(400, { error: { message: 'bad request' } }), answer('từ lite'));
      res = await post({ question: 'khó', hard: true });
      assert.equal(res.payload.fallback, true);
      assert.equal(res.payload.text, 'từ lite');
      assert.match(logs.join('\n'), /status=400/);

      calls.length = 0;
      queue.push(answer(''), answer('lite cứu'));
      res = await post({ question: 'bị chặn', hard: true });
      assert.equal(calls.length, 2);
      assert.equal(res.payload.ok, true);
      assert.equal(res.payload.text, 'lite cứu');

      queue.push(answer('   '), answer(''));
      res = await post({ question: 'vẫn rỗng', hard: true });
      assert.equal(res.statusCode, 200);
      assert.deepEqual(res.payload, { ok: false, error: 'empty_answer' });

      calls.length = 0;
      queue.push(answer(''));
      res = await post({ question: 'thường', hard: false });
      assert.equal(calls.length, 1);
      assert.equal(res.payload.error, 'empty_answer');

      calls.length = 0;
      queue.push(
        jsonResponse(503, { error: { message: 'unavailable' } }),
        jsonResponse(429, { error: { message: 'quota' } }),
      );
      res = await post({ question: 'hỏng cả hai', hard: true });
      assert.equal(res.statusCode, 502);
      assert.equal(res.payload.error, 'think_failed');
      assert.equal(calls.length, 2);

      calls.length = 0;
      queue.push(jsonResponse(500, { error: { message: `key ${API_KEY}` } }));
      res = await post({ question: 'lite lỗi' });
      assert.equal(res.statusCode, 502);
      assert.equal(calls.length, 1);
      assert.equal(res.payload.error, 'think_failed');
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
