import { secretOk, VN_TIME } from './_auth.js';

// Bộ não tầng hai/ba: Flash-Lite nghĩ thường ngày (500 lượt/ngày gói miễn phí),
// Hydrogen cho câu thật khó (20 lượt/ngày), kèm tìm kiếm Google khi cần tin mới.
const MODELS = { lite: 'gemini-3.5-flash-lite', hard: 'gemini-4-hydrogen' };

async function ask(model, question, search) {
  const body = {
    contents: [{ role: 'user', parts: [{ text:
      `Bây giờ là ${VN_TIME()} (GMT+7, Việt Nam). Trả lời bằng tiếng Việt, `
      + `ngắn gọn rõ ràng để đọc thành tiếng, tối đa khoảng 180 từ trừ khi câu hỏi cần dài hơn. `
      + `Không bịa số liệu; không chắc thì nói rõ chưa chắc.\n\nCâu hỏi: ${question}` }] }],
    generationConfig: { maxOutputTokens: 1200 },
  };
  if (search) body.tools = [{ google_search: {} }];
  const res = await fetch(
    `https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent`,
    { method: 'POST',
      headers: { 'Content-Type': 'application/json', 'x-goog-api-key': process.env.GEMINI_API_KEY },
      body: JSON.stringify(body) });
  if (!res.ok) {
    const err = new Error(`gemini_${res.status}`);
    err.status = res.status;
    throw err;
  }
  const data = await res.json();
  const parts = data?.candidates?.[0]?.content?.parts || [];
  return parts.map(p => p.text || '').join('').trim();
}

export default async function handler(req, res) {
  res.setHeader('Cache-Control', 'no-store');
  if (req.method !== 'POST') return res.status(405).json({ error: 'method_not_allowed' });
  if (!process.env.GEMINI_API_KEY || !process.env.DEVICE_SECRET) {
    return res.status(503).json({ error: 'missing_config' });
  }
  if (!secretOk(req)) return res.status(401).json({ error: 'unauthorized' });
  const { question, hard, search } = req.body || {};
  if (!question || typeof question !== 'string') {
    return res.status(400).json({ error: 'missing_question' });
  }
  try {
    const model = hard ? MODELS.hard : MODELS.lite;
    try {
      const text = await ask(model, question.slice(0, 4000), !!search);
      return res.status(200).json({ ok: true, model, text });
    } catch (e) {
      // Hết quota Hydrogen (429) thì hạ xuống Flash-Lite, không treo.
      if (hard && (e.status === 429 || e.status === 503)) {
        const text = await ask(MODELS.lite, question.slice(0, 4000), !!search);
        return res.status(200).json({ ok: true, model: MODELS.lite, fallback: true, text });
      }
      throw e;
    }
  } catch (e) {
    return res.status(502).json({ error: 'think_failed', status: e.status || 0 });
  }
}
