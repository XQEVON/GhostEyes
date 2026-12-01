const { sign } = require('../lib/common');

module.exports = (req, res) => {
  const base = process.env.BASE_URL || `https://${req.headers.host}`;
  const state = sign({}, process.env.JWT_SECRET, 600);
  const q = new URLSearchParams({
    response_type: 'code',
    client_id: process.env.YA_CLIENT_ID,
    redirect_uri: base + '/auth/callback',
    state,
  });
  res.writeHead(302, { Location: 'https://oauth.yandex.ru/authorize?' + q });
  res.end();
};
