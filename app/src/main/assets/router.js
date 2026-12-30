const http = require('http'), path = require('path'), fs = require('fs');
const root = process.argv[2];
http.createServer((req, res) => {
  const [, name = '', ...rest] = req.url.split('?')[0].split('/');
  const file = path.join(root, name, 'index.js');
  if (!/^[\w-]+$/.test(name) || !fs.existsSync(file)) { res.statusCode = 404; return res.end('No Node project here'); }
  try {
    const q = req.url.indexOf('?');
    req.url = '/' + rest.join('/') + (q < 0 ? '' : req.url.slice(q));
    console.log(req.method, name, req.url);
    require(file)(req, res);
  } catch (e) { console.error(e.stack); res.statusCode = 500; res.end('Error, see logs'); }
}).listen(process.env.PORT, '127.0.0.1', () => console.log('Listening'));
