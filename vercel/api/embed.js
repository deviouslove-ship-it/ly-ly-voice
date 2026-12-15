import { secretOk } from './_auth.js';
import { logUpstreamFailure, readJsonBody } from './_safe.js';

// Vector trí nhớ: tính một lần lúc ghi/hỏi, lưu tại máy M21.
export default async function handler(req, res) {
  res.setHeader('Cache-Control', 'no-store');
  if (req.method !== 'POST') return res.status(405).json({ error: 'method_not_allowed' });
  if (!process.env.GEMINI_API_KEY || !process.env.DEVICE_SECRET) {
    return res.status(503).json({ error: 'missing_config' });
  }
  if (!secretOk(req)) return res.status(401).json({ error: 'unauthorized' });
  const { text } = readJsonBody(req);
  if (!text || typeof text !== 'string') return res.status(400).json({ error: 'missing_text' });
  let r;
  try {
    r = await fetch(
      'https://generativelanguage.googleapis.com/v1beta/models/gemini-embedding-2:embedContent',
      { method: 'POST',
        headers: { 'Content-Type': 'application/json', 'x-goog-api-key': process.env.GEMINI_API_KEY },
        body: JSON.stringify({
          content: { parts: [{ text: text.slice(0, 2000) }] },
          outputDimensionality: 768,
        }),
        signal: AbortSignal.timeout(8000) });
  } catch (e) {
    logUpstreamFailure('embed', 0, e instanceof Error ? e.message : '');
    return res.status(502).json({ error: 'embed_failed' });
  }
  const raw = await r.text();
  if (!r.ok) {
    logUpstreamFailure('embed', r.status, raw);
    return res.status(502).json({ error: 'embed_failed', status: r.status });
  }
  let data;
  try {
    data = raw ? JSON.parse(raw) : {};
  } catch {
    logUpstreamFailure('embed', r.status, 'invalid json');
    return res.status(502).json({ error: 'embed_failed', status: r.status });
  }
  const values = data?.embedding?.values || [];
  return res.status(200).json({ ok: true, values });
}
