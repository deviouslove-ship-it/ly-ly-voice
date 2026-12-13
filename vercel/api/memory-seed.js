import { secretOk } from './_auth.js';
import data from './_memory-data.js';

export default function handler(req, res) {
  if (req.method !== 'GET') return res.status(405).json({ error: 'method_not_allowed' });
  if (!process.env.DEVICE_SECRET) return res.status(503).json({ error: 'missing_config' });
  if (!secretOk(req)) return res.status(401).json({ error: 'unauthorized' });
  res.setHeader('Cache-Control', 'no-store');
  return res.status(200).json(data);
}
