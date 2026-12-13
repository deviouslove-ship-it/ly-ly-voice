// Đọc body và ghi log lỗi upstream mà không để lộ khóa.

const MESSAGE_LIMIT = 160;
const LANGUAGE_CODE = /^[a-z]{2,3}(-[A-Z]{2})?$/;

export function readJsonBody(req) {
  const body = req && req.body;
  if (body == null || body === '') return {};
  if (typeof body === 'string') {
    try {
      const parsed = JSON.parse(body);
      if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) return parsed;
    } catch {
      return {};
    }
    return {};
  }
  if (typeof body === 'object' && !Array.isArray(body)) return body;
  return {};
}

function redact(text) {
  let out = String(text ?? '');
  for (const secret of [process.env.GEMINI_API_KEY, process.env.DEVICE_SECRET]) {
    if (typeof secret === 'string' && secret.length >= 8) {
      out = out.split(secret).join('[redacted]');
    }
  }
  out = out
    .replace(/AIza[0-9A-Za-z\-_]{10,}/g, '[redacted]')
    .replace(
      /\b(api[_-]?key|x-goog-api-key|authorization|bearer|access[_-]?token)\b(\s*[:=]\s*)["']?[^\s"',}&]+/gi,
      '$1$2[redacted]',
    );
  return out.replace(/\s+/g, ' ').trim();
}

function clip(text, limit) {
  if (text.length <= limit) return text;
  return text.slice(0, limit) + '…';
}

/** Chỉ lấy message lỗi của Google, cắt ngắn và xóa khóa. Không đọc header. */
export function googleErrorMessage(detail) {
  let text = '';
  if (detail instanceof Error) text = detail.message || '';
  else if (typeof detail === 'string') text = detail;
  else if (detail && typeof detail === 'object') {
    const err = detail.error;
    if (typeof err === 'string') text = err;
    else if (err && typeof err.message === 'string') text = err.message;
    else if (typeof detail.message === 'string') text = detail.message;
  }
  text = String(text || '').trim();
  if ((text.startsWith('{') || text.startsWith('[')) && text.length <= 8000) {
    try {
      // Đã parse được thì không giữ nguyên tài liệu (có thể chứa khóa ở field khác).
      text = googleErrorMessage(JSON.parse(text));
    } catch {
      // Giữ nguyên chuỗi không phải JSON.
    }
  }
  return clip(redact(text), MESSAGE_LIMIT);
}

export function logUpstreamFailure(endpoint, status, detail) {
  const code = Number(status);
  const statusCode = Number.isFinite(code) ? code : 0;
  const message = googleErrorMessage(detail);
  console.error(`[ly-ly] ${endpoint} upstream status=${statusCode} message=${message}`);
}

export function isLiveLanguageCode(value) {
  return LANGUAGE_CODE.test(value);
}
