import { timingSafeEqual } from 'node:crypto';
export function secretOk(req) {
  const given = req.headers['x-device-secret'];
  const expected = process.env.DEVICE_SECRET;
  if (!given || !expected) return false;
  const a = Buffer.from(String(given));
  const b = Buffer.from(String(expected));
  return a.length === b.length && timingSafeEqual(a, b);
}
export const VN_TIME = () => new Intl.DateTimeFormat('vi-VN', {
  timeZone: 'Asia/Ho_Chi_Minh', weekday: 'long', day: '2-digit', month: '2-digit',
  year: 'numeric', hour: '2-digit', minute: '2-digit', hour12: false,
}).format(new Date());
