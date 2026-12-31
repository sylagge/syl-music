// The phone as a remote control: a small page served on the home network and one socket that stays open.
// Off until the person turns it on. Nothing is served without the secret key, except the empty page itself.
const http = require('http'), os = require('os'), fs = require('fs'), path = require('path'), crypto = require('crypto'), dgram = require('dgram');
const { WebSocketServer } = require('ws');
const { app, nativeImage } = require('electron');
let srv = null, wss = null, port = 0, key = '', artKey = '', pin = '', best = '', D = null, seq = 0, last = null, hello = null, beat = 0, starting = null;
const fails = new Map(), thumbs = new Map(), clients = new Map();
const newPin = () => String(crypto.randomInt(0, 1e6)).padStart(6, '0');
const eq = (a, b) => { const x = Buffer.from(String(a)), y = Buffer.from(String(b)); return x.length === y.length && crypto.timingSafeEqual(x, y); };
const setKey = k => { key = k; artKey = crypto.createHash('sha256').update('art' + k).digest('hex').slice(0, 24); };
const home = ip => /^(192\.168\.|10\.|172\.(1[6-9]|2\d|3[01])\.)/.test(ip);
const VIRTUAL = /vethernet|virtual|vmware|vbox|wsl|docker|hyper-v|tailscale|zerotier|hamachi|radmin|loopback|bluetooth|vpn|^tun|^tap/i;
function addresses() {
  const out = [], ni = os.networkInterfaces();
  for (const n in ni) for (const a of ni[n]) if ((a.family === 'IPv4' || a.family === 4) && !a.internal && home(a.address)) out.push({ ip: a.address, v: VIRTUAL.test(n) });
  if (!app.isPackaged && process.env.MUSYL_IP) out.push({ ip: process.env.MUSYL_IP, v: false });
  out.sort((a, b) => (b.ip === best) - (a.ip === best) || a.v - b.v);
  return out.map(a => a.ip);
}
// the address the computer uses to go out is the one on the home network; no data is sent
const findBest = () => new Promise(res => { const s = dgram.createSocket('udp4'); const end = () => { try { s.close(); } catch (e) {} res(); }; s.on('error', end); try { s.connect(53, '1.1.1.1', () => { try { const a = s.address().address; if (home(a)) best = a; } catch (e) {} end(); }); } catch (e) { end(); } });
const ready = () => [...clients.values()].filter(c => c.ok);
const put = (c, s) => { if (c.ws.readyState === 1 && c.ws.bufferedAmount < 1e6) c.ws.send(s); };
const count = () => D.js(`window.rmClients&&rmClients(${ready().length})`);

async function art(req, res, u) {
  const m = /^\/art\/(\d+)$/.exec(u.pathname); if (!m || !eq(u.searchParams.get('k') || '', artKey)) { res.writeHead(404); return res.end(); }
  const s = u.searchParams.get('s') === '96' ? 96 : 640, id = m[1] + '|' + s + '|' + (u.searchParams.get('v') || '');
  let t = thumbs.get(id);
  if (!t) {
    const r = await D.art(+m[1]); if (!r) { res.writeHead(404); return res.end(); }
    t = r; const im = nativeImage.createFromBuffer(Buffer.from(r.data));
    if (!im.isEmpty()) { const z = im.getSize(), k = s / Math.min(z.width, z.height); t = { mime: 'image/jpeg', data: (k < 1 ? im.resize({ width: Math.round(z.width * k), quality: 'better' }) : im).toJPEG(s === 96 ? 80 : 86) }; }
    if (thumbs.size > 500) thumbs.delete(thumbs.keys().next().value); thumbs.set(id, t);
  }
  res.writeHead(200, { 'Content-Type': t.mime, 'Content-Length': t.data.length, 'Cache-Control': 'private, max-age=86400', 'X-Content-Type-Options': 'nosniff' }); res.end(t.data);
}
function web(req, res) {
  let u; try { u = new URL(req.url, 'http://x'); } catch (e) { res.writeHead(400); return res.end(); }
  if (req.method !== 'GET') { res.writeHead(405); return res.end(); }
  if (u.pathname === '/') { res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-cache', 'Referrer-Policy': 'no-referrer', 'X-Frame-Options': 'DENY', 'Content-Security-Policy': "default-src 'none'; img-src 'self' data:; style-src 'unsafe-inline'; script-src 'unsafe-inline'; font-src data:; connect-src 'self' ws:; base-uri 'none'; form-action 'none'" }); return res.end(fs.readFileSync(path.join(__dirname, 'remote.html'))); }
  if (u.pathname === '/icon.png') { res.writeHead(200, { 'Content-Type': 'image/png', 'Cache-Control': 'max-age=86400' }); return res.end(fs.readFileSync(path.join(__dirname, 'icon.png'))); }
  art(req, res, u).catch(() => { try { res.writeHead(500); res.end(); } catch (e) {} });
}
function join(c) { c.ok = true; put(c, JSON.stringify({ t: 'hi', art: artKey, name: os.hostname(), ...(hello || {}) })); if (last) put(c, last); count(); }
function auth(c, m) {
  const ip = c.ip, f = fails.get(ip) || { n: 0, at: 0 }; if (Date.now() - f.at > 6e5) f.n = 0;
  if (f.n >= 8) { put(c, '{"t":"no","wait":1}'); return c.ws.close(); }
  if (m.k && eq(m.k, key)) return join(c);
  if (m.pin && eq(m.pin, pin)) { fails.delete(ip); pin = newPin(); put(c, JSON.stringify({ t: 'key', k: key })); return join(c); }
  if (m.pin || m.k) { f.n++; f.at = Date.now(); fails.set(ip, f); if ([...fails.values()].reduce((a, x) => a + x.n, 0) % 20 === 0) { pin = newPin(); count(); } }
  put(c, '{"t":"no"}');
}
function open(ws, req) {
  const c = { id: ++seq, ws, ok: false, ip: req.socket.remoteAddress || '', live: true, pad: false }; if (clients.size >= 12) return ws.close(); clients.set(c.id, c);
  const slow = setTimeout(() => { if (!c.ok) ws.close(); }, 3e5);
  ws.on('pong', () => { c.live = true; }); ws.on('error', () => {});
  ws.on('message', d => {
    let m; try { m = JSON.parse(d); } catch (e) { return; } if (!m || typeof m !== 'object') return; c.live = true;
    if (!c.ok) return auth(c, m);
    if (m.c === 'ping') return put(c, '{"t":"pong"}');
    if (m.c === 'pad') c.pad = !!m.on;
    m.from = c.id; D.js(`window.rmCmd&&rmCmd(${JSON.stringify(m)})`);
  });
  ws.on('close', () => { clearTimeout(slow); clients.delete(c.id); if (c.pad) D.js("window.rmCmd&&rmCmd({c:'pad',on:false})"); if (c.ok) count(); });
}
const listen = p => new Promise(res => { const s = http.createServer(web); s.once('error', () => res(null)); s.listen(p, '0.0.0.0', () => res(s)); });
async function start(o) {
  if (srv) { D = o; await findBest(); count(); return true; } if (starting) return starting; D = o;
  starting = (async () => {
    if (!D.cfg.remoteKey) { D.cfg.remoteKey = crypto.randomBytes(16).toString('hex'); } setKey(D.cfg.remoteKey); pin = pin || newPin(); await findBest();
    for (const p of [D.cfg.remotePort, 47400, 47401, 47402, 47403, 0]) if (p !== undefined && (srv = await listen(p))) break;
    if (!srv) return false; port = srv.address().port; D.cfg.remotePort = port; D.save();
    wss = new WebSocketServer({ server: srv, maxPayload: 4096, perMessageDeflate: false, verifyClient: i => { try { return new URL(i.origin).host === i.req.headers.host; } catch (e) { return false; } } });
    wss.on('connection', open); wss.on('error', () => {});
    beat = setInterval(() => { for (const c of clients.values()) { if (!c.live) { c.ws.terminate(); continue; } c.live = false; try { c.ws.ping(); } catch (e) {} } }, 8000);
    return true;
  })();
  try { return await starting; } finally { starting = null; }
}
function stop() { clearInterval(beat); for (const c of clients.values()) c.ws.terminate(); clients.clear(); try { wss.close(); srv.close(); srv.closeAllConnections(); } catch (e) {} wss = srv = null; last = null; D && count(); }
// a new key throws out every phone that was paired
function renew() { D.cfg.remoteKey = crypto.randomBytes(16).toString('hex'); D.save(); setKey(D.cfg.remoteKey); pin = newPin(); for (const c of [...clients.values()]) { put(c, '{"t":"no","out":1}'); c.ws.close(); } }
function push(s, to) { if (to) { const c = clients.get(to); if (c && c.ok) put(c, s); return; } if (s.startsWith('{"t":"s"')) last = s; for (const c of ready()) put(c, s); }
const info = () => { const ips = srv ? addresses() : []; return { on: !!srv, port, pin, n: srv ? ready().length : 0, ips, key: srv ? key : '' }; };
module.exports = { start, stop, renew, push, info, hello: h => { hello = h; } };
