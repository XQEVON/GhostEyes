const crypto = require('crypto');

const b64u = (x) => Buffer.from(x).toString('base64url');
const mac = (secret, data) => crypto.createHmac('sha256', secret).update(data).digest('base64url');

function sign(payload, secret, ttlSec) {
  const h = b64u(JSON.stringify({ alg: 'HS256', typ: 'JWT' }));
  const p = b64u(JSON.stringify({ ...payload, exp: Math.floor(Date.now() / 1000) + ttlSec }));
  return `${h}.${p}.${mac(secret, h + '.' + p)}`;
}

function verify(token, secret) {
  const [h, p, s] = String(token || '').split('.');
  if (!h || !p || !s || !secret) return null;
  const expect = mac(secret, h + '.' + p);
  if (s.length !== expect.length || !crypto.timingSafeEqual(Buffer.from(s), Buffer.from(expect))) return null;
  try {
    const d = JSON.parse(Buffer.from(p, 'base64url').toString());
    return d.exp > Date.now() / 1000 ? d : null;
  } catch (e) {
    return null;
  }
}

module.exports = { sign, verify };
