const { sign, verify } = require('../lib/common');

module.exports = async (req, res) => {
  const { code = '', state = '' } = req.query;
  if (!verify(state, process.env.JWT_SECRET)) {
    res.statusCode = 400;
    return res.end('bad state');
  }
  const t = await (await fetch('https://oauth.yandex.ru/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({
      grant_type: 'authorization_code',
      code,
      client_id: process.env.YA_CLIENT_ID,
      client_secret: process.env.YA_CLIENT_SECRET,
    }),
  })).json();
  const info = await (await fetch('https://login.yandex.ru/info?format=json', {
    headers: { Authorization: 'OAuth ' + t.access_token },
  })).json();
  const allowed = (process.env.ALLOWED_YANDEX_LOGINS || '').split(',').map((x) => x.trim());
  if (!allowed.includes(info.login) && process.env.OPEN_SIGNUP !== '1') {
    res.statusCode = 403;
    return res.end('not allowed');
  }
  const token = sign({ sub: info.login }, process.env.JWT_SECRET, 7 * 86400);
  res.writeHead(302, { Location: 'phoneagent://auth?token=' + token });
  res.end();
};
