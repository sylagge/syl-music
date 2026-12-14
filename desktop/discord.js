// "Escuchando …" on Discord, through the Discord app's local IPC socket (no extra libraries).
const net = require('net'), path = require('path'), os = require('os');
const CLIENT_ID = '1581848244760219700';
let sock = null, ready = false, enabled = true, last = null, timer = null, artCache = new Map(), nonce = 0, pending = null;

function pipePath(i) {
  if (process.platform === 'win32') return '\\\\?\\pipe\\discord-ipc-' + i;
  const dir = process.env.XDG_RUNTIME_DIR || process.env.TMPDIR || process.env.TMP || '/tmp';
  return path.join(dir, 'discord-ipc-' + i);
}
function frame(op, data) {
  const json = Buffer.from(JSON.stringify(data), 'utf8'), h = Buffer.alloc(8);
  h.writeInt32LE(op, 0); h.writeInt32LE(json.length, 4);
  return Buffer.concat([h, json]);
}
function tryConnect(i = 0) {
  if (!enabled || sock || i > 9) { if (i > 9) schedule(); return; }
  const s = net.createConnection(pipePath(i));
  let buf = Buffer.alloc(0);
  s.once('error', () => { s.destroy(); tryConnect(i + 1); });
  s.once('connect', () => {
    sock = s;
    s.on('error', () => {});
    s.write(frame(0, { v: 1, client_id: CLIENT_ID }));
    s.on('data', d => {
      buf = Buffer.concat([buf, d]);
      while (buf.length >= 8) {
        const len = buf.readInt32LE(4); if (buf.length < 8 + len) break;
        const op = buf.readInt32LE(0), msg = JSON.parse(buf.slice(8, 8 + len).toString('utf8')); buf = buf.slice(8 + len);
        if (op === 1 && msg.evt === 'READY') { ready = true; if (pending) send(pending); }
        if (op === 2) { s.destroy(); }
      }
    });
    s.on('close', () => { sock = null; ready = false; schedule(); });
  });
}
function schedule() { clearTimeout(timer); if (enabled) timer = setTimeout(() => tryConnect(0), 15000); }
function send(activity) {
  pending = activity;
  if (!sock || !ready) { if (!sock) tryConnect(0); return; }
  sock.write(frame(1, { cmd: 'SET_ACTIVITY', args: { pid: process.pid, activity: activity || undefined }, nonce: String(++nonce) }));
}

async function coverUrl(title, artist) {
  const k = (artist + '|' + title).toLowerCase();
  if (artCache.has(k)) return artCache.get(k);
  let u = null;
  try {
    const r = await fetch('https://itunes.apple.com/search?entity=song&limit=1&term=' + encodeURIComponent((artist ? artist + ' ' : '') + title), { signal: AbortSignal.timeout(6000) });
    const j = await r.json(), it = j.results && j.results[0];
    if (it && it.artworkUrl100) u = it.artworkUrl100.replace(/\/\d+x\d+bb\./, '/512x512bb.');
  } catch (e) {}
  artCache.set(k, u);
  return u;
}

const clip = (s, n = 120) => { s = String(s || '').trim(); if (s.length < 2) s = (s + '  ').slice(0, 2); return s.length > n ? s.slice(0, n - 1) + '…' : s; };
async function update(np) {
  if (!enabled) return;
  if (!np || !np.title || !np.playing) { if (last !== 'clear') { last = 'clear'; send(null); } return; }
  if (last === 'clear') last = null;
  const start = Date.now() - (np.pos || 0) * 1000, id = np.title + '|' + np.artist;
  // only resend on a new song, play/pause or a seek: Discord's timestamps keep the bar moving
  if (last && last.id === id && Math.abs(last.start - start) < 3000) return;
  last = { id, start };
  const art = await coverUrl(np.title, np.artist);
  const act = {
    type: 2, status_display_type: 2,
    details: clip(np.title), state: clip(np.artist || 'Música'),
    assets: { large_image: art || 'musica', large_text: clip(np.album || np.title), small_image: art ? 'musica' : undefined, small_text: art ? 'Música' : undefined },
    timestamps: np.dur ? { start, end: start + np.dur * 1000 } : { start },
    instance: false,
  };
  send(act);
}
function setEnabled(on) { enabled = !!on; if (!on) { clearTimeout(timer); if (sock) { try { send(null); } catch (e) {} sock.destroy(); sock = null; } last = null; } else tryConnect(0); }
module.exports = { update, setEnabled, connected: () => !!(sock && ready), init: on => { enabled = on !== false; if (enabled) tryConnect(0); } };
