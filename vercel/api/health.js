export default function handler(req, res) {
  res.setHeader('Cache-Control', 'no-store');
  const configured = Boolean(process.env.GEMINI_API_KEY && process.env.DEVICE_SECRET);
  return res.status(200).json({ ok: true, service: 'ly-ly-voice', configured });
}
