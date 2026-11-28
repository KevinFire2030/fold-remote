const http = require('http');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const {execFile} = require('child_process');

const {adb, serial} = require('./relay-config');
const port = Number(process.env.PORT || 8765);
const token = process.env.FOLD_REMOTE_TOKEN;
if (!token || token.length < 24) throw Error('Set FOLD_REMOTE_TOKEN to a random secret of at least 24 characters.');
const allowedKeys = new Set(['BACK', 'HOME', 'APP_SWITCH', 'WAKEUP', 'POWER', 'ENTER', 'DEL']);
function run(args, maxBuffer = 16 * 1024 * 1024) {
  return new Promise((resolve, reject) => execFile(adb, ['-s', serial, ...args], {encoding: 'buffer', timeout: 12000, maxBuffer, windowsHide: true}, (err, out) => err ? reject(err) : resolve(out)));
}
function send(res, status, body, type = 'application/json') { res.writeHead(status, {'Content-Type': type, 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff'}); res.end(body); }
function auth(req) { const a = Buffer.from(req.headers['x-remote-token'] || ''); const b = Buffer.from(token); return a.length === b.length && crypto.timingSafeEqual(a, b); }
function validOrigin(req) { if (!req.headers.origin) return true; try { return new URL(req.headers.origin).host === req.headers.host; } catch { return false; } }
let capturePromise = null, dimensions = null;
const server = http.createServer(async (req, res) => {
  try {
    if (!validOrigin(req)) return send(res, 403, '{"error":"origin"}');
    if (req.method === 'GET' && req.url === '/fold-remote.apk') {
      const apk = path.join(__dirname, 'android', 'app', 'build', 'outputs', 'apk', 'debug', 'app-debug.apk');
      if (!fs.existsSync(apk)) return send(res, 404, '{"error":"APK unavailable"}');
      res.writeHead(200, {'Content-Type': 'application/vnd.android.package-archive', 'Content-Disposition': 'attachment; filename="fold-remote.apk"', 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff'}); return fs.createReadStream(apk).pipe(res);
    }
    if (req.method === 'GET' && ['/', '/app.js', '/viewer.js', '/style.css'].includes(req.url)) {
      const name = req.url === '/' ? 'index.html' : req.url.slice(1);
      return send(res, 200, fs.readFileSync(path.join(__dirname, 'public', name)), name.endsWith('.html') ? 'text/html; charset=utf-8' : name.endsWith('.css') ? 'text/css; charset=utf-8' : 'text/javascript; charset=utf-8');
    }
    if (!auth(req)) return send(res, 401, '{"error":"인증 실패"}');
    if (req.method === 'GET' && req.url === '/api/frame') {
      if (!capturePromise) capturePromise = run(['exec-out', 'screencap', '-p']).then(output => { const start = output.indexOf(Buffer.from('89504e470d0a1a0a', 'hex')); if (start < 0 || output.length - start < 24) throw Error('Invalid screenshot'); const frame = output.subarray(start); dimensions = [frame.readUInt32BE(16), frame.readUInt32BE(20)]; return frame; }).finally(() => { capturePromise = null; });
      return send(res, 200, await capturePromise, 'image/png');
    }
    if (req.method === 'POST' && req.url === '/api/input') {
      let body = ''; for await (const part of req) { body += part; if (body.length > 1024) throw Error('Request too large'); }
      const data = JSON.parse(body);
      if (data.type === 'key' && allowedKeys.has(data.key)) await run(['shell', 'input', 'keyevent', data.key]);
      else if (data.type === 'gesture' && [data.x1, data.y1, data.x2, data.y2].every(x => Number.isInteger(x) && x >= 0 && x <= 10000) && Number.isInteger(data.ms) && data.ms >= 0 && data.ms <= 3000) {
        if (!dimensions) throw Error('Display size unavailable');
        const [w, h] = dimensions; const xy = (v, max) => Math.min(max - 1, Math.round(v * max / 10000));
        const coords = [xy(data.x1,w), xy(data.y1,h), xy(data.x2,w), xy(data.y2,h)].map(String);
        await run(['shell', 'input', 'swipe', ...coords, String(Math.max(50, data.ms))]);
      } else return send(res, 400, '{"error":"invalid input"}');
      return send(res, 200, '{"ok":true}');
    }
    return send(res, 404, '{"error":"not found"}');
  } catch (e) { console.error(e.message); if (!res.headersSent) send(res, 500, '{"error":"기기 연결을 확인하세요"}'); }
});
require('./scrcpy-stream')(server);
server.listen(port, '127.0.0.1', () => console.log(`Fold Remote: http://127.0.0.1:${port} (device ${serial})`));
