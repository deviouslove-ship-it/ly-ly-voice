import { secretOk, VN_TIME } from './_auth.js';
import { logUpstreamFailure, readJsonBody } from './_safe.js';

// Bộ não tầng hai/ba: Flash-Lite nghĩ thường ngày (500 lượt/ngày gói miễn phí),
// Hydrogen cho câu thật khó (20 lượt/ngày), kèm tìm kiếm Google khi cần tin mới.
const MODELS = { lite: 'gemini-3.5-flash-lite', hard: 'gemini-4-hydrogen' };

async function ask(model, question, search, timeoutMs) {
  const body = {
    contents: [{ role: 'user', parts: [{ text:
      `Bây giờ là ${VN_TIME()} (GMT+7, Việt Nam). Trả lời bằng tiếng Việt, `
      + `ngắn gọn rõ ràng để đọc thành tiếng, tối đa khoảng 180 từ trừ khi câu hỏi cần dài hơn. `
      + `Không bịa số liệu; không chắc thì nói rõ chưa chắc.\n\nCâu hỏi: ${question}` }] }],
    generationConfig: { maxOutputTokens: 1200 },
  };
  if (search) body.tools = [{ google_search: {} }];
  let res;
  try {
    res = await fetch(
      `https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent`,
      { method: 'POST',
        headers: { 'Content-Type': 'application/json', 'x-goog-api-key': process.env.GEMINI_API_KEY },
        body: JSON.stringify(body),
        signal: AbortSignal.timeout(timeoutMs) });
  } catch (e) {
    const err = new Error('upstream_unreachable');
    err.status = 0;
    err.detail = e instanceof Error ? e.message : 'upstream_unreachable';
    throw err;
  }
  const raw = await res.text();
  let data = {};
  if (raw) {
    try { data = JSON.parse(raw); }
    catch { data = { error: { message: raw.slice(0, 500) } }; }
  }
  if (!res.ok) {
    const err = new Error(`gemini_${res.status}`);
    err.status = res.status;
    err.detail = data.error ? data : raw;
    throw err;
  }
  const parts = data?.candidates?.[0]?.content?.parts || [];
  return parts.filter(p => p && !p.thought && typeof p.text === 'string')
    .map(p => p.text).join('').trim();
}

async function attempt(model, question, search, timeoutMs) {
  try {
    const text = await ask(model, question, search, timeoutMs);
    return { ok: true, text };
  } catch (e) {
    logUpstreamFailure('think', e.status || 0, e.detail || '');
    return { ok: false, status: e.status || 0 };
  }
}

export default async function handler(req, res) {
  res.setHeader('Cache-Control', 'no-store');
  if (req.method !== 'POST') return res.status(405).json({ error: 'method_not_allowed' });
  if (!process.env.GEMINI_API_KEY || !process.env.DEVICE_SECRET) {
    return res.status(503).json({ error: 'missing_config' });
  }
  if (!secretOk(req)) return res.status(401).json({ error: 'unauthorized' });
  const body = readJsonBody(req);
  const { question, hard, search } = body;
  if (!question || typeof question !== 'string') {
    return res.status(400).json({ error: 'missing_question' });
  }
  const q = question.slice(0, 4000);
  const wantHard = !!hard;
  const primary = wantHard ? MODELS.hard : MODELS.lite;
  const first = await attempt(primary, q, !!search, wantHard ? 15000 : 12000);
  if (first.ok && first.text) {
    return res.status(200).json({ ok: true, model: primary, text: first.text });
  }
  // Hydrogen lỗi bất kỳ status (404 model, 429, 503, timeout, …) hoặc trả text rỗng
  // thì hạ xuống Flash-Lite. Text rỗng sau đó là lỗi, để Ly Ly nói thay vì im.
  if (wantHard) {
    const second = await attempt(MODELS.lite, q, !!search, 12000);
    if (second.ok && second.text) {
      return res.status(200).json({
        ok: true, model: MODELS.lite, fallback: true, text: second.text,
      });
    }
    if (!first.ok && !second.ok) {
      return res.status(502).json({
        error: 'think_failed', status: second.status || first.status || 0,
      });
    }
    return res.status(200).json({ ok: false, error: 'empty_answer' });
  }
  if (!first.ok) {
    return res.status(502).json({ error: 'think_failed', status: first.status || 0 });
  }
  return res.status(200).json({ ok: false, error: 'empty_answer' });
}
