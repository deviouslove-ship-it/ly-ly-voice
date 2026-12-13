import { timingSafeEqual } from 'node:crypto';
import data from './_reminders-data.js';

// Lịch nhắc quản lý tập trung trên Vercel: anh dặn Bei Bei, Bei Bei sửa
// reminders-data.js rồi deploy, máy M21 tự đồng bộ mỗi 15 phút.
function secretMatches(given, expected) {
  if (!given || !expected) return false;
  const a = Buffer.from(String(given));
  const b = Buffer.from(String(expected));
  return a.length === b.length && timingSafeEqual(a, b);
}

export default function handler(req, res) {
  if (req.method !== 'GET') {
    res.status(405).json({ error: 'method_not_allowed' });
    return;
  }
  if (!process.env.DEVICE_SECRET) {
    res.status(503).json({ error: 'missing_config', missing: ['DEVICE_SECRET'] });
    return;
  }
  if (!secretMatches(req.headers['x-device-secret'], process.env.DEVICE_SECRET)) {
    res.status(401).json({ error: 'unauthorized' });
    return;
  }
  res.setHeader('Cache-Control', 'no-store');
  res.status(200).json(data);
}
