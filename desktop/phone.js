// Finds the phone on the local network, reads its library and downloads songs from it.
const http = require('http'), os = require('os'), fs = require('fs'), path = require('path');
const PORTS = [8765, 8766, 8767];
let conn = null, cancelled = false, curReq = null;

function get(ip, port, p, timeout = 1500) {
  return new Promise((res, rej) => {
    const r = http.get({ host: ip, port, path: p, timeout }, rs => {
      const b = []; rs.on('data', d => b.push(d)); rs.on('end', () => res({ code: rs.statusCode, body: Buffer.concat(b).toString('utf8') }));
    });
    r.on('timeout', () => r.destroy(new Error('timeout'))); r.on('error', rej);
  });
}

function subnets() {
  const out = [];
  for (const list of Object.values(os.networkInterfaces())) for (const a of list || []) {
    if (a.family !== 'IPv4' && a.family !== 4) continue;
    if (a.internal || !/^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(a.address)) continue;
    out.push({ me: a.address, base: a.address.split('.').slice(0, 3).join('.') });
  }
  if (process.env.MUSICA_TEST_NET) out.push({ me: 'test', base: process.env.MUSICA_TEST_NET });
  return out;
}

async function find() {
  const nets = subnets(), targets = [];
  for (const n of nets) for (let i = 1; i < 255; i++) { const ip = n.base + '.' + i; if (ip !== n.me || process.env.MUSICA_SCAN_SELF) for (const port of PORTS) targets.push([ip, port]); }
  const found = [], seen = new Set();
  let k = 0;
  const work = async () => {
    while (k < targets.length) {
      const [ip, port] = targets[k++];
      if (seen.has(ip)) continue;
      try { const r = await get(ip, port, '/ping', 900); const j = JSON.parse(r.body); if (j.app === 'Musica' && !seen.has(ip)) { seen.add(ip); found.push({ ip, port, name: j.name || 'Teléfono' }); } } catch (e) {}
    }
  };
  await Promise.all(Array.from({ length: 96 }, work));
  return { phones: found, nets: nets.map(n => n.me) };
}

async function connect(ip, port, pin) {
  try {
    const r = await get(ip, +port, '/library?k=' + encodeURIComponent(pin), 15000);
    if (r.code === 403) return { ok: false, err: 'El código no es correcto. Revisa los 6 números en el teléfono.' };
    if (r.code === 429) return { ok: false, err: 'Demasiados intentos. Espera un minuto.' };
    if (r.code !== 200) return { ok: false, err: 'El teléfono respondió con un error (' + r.code + ').' };
    conn = { ip, port: +port, pin };
    return { ok: true, ip, port: +port, list: JSON.parse(r.body) };
  } catch (e) { return { ok: false, err: 'No pude conectar con el teléfono. ¿Sigue abierta la pantalla “Escuchar juntos”?' }; }
}

const clean = s => String(s || '').replace(/[<>:"/\\|?*\x00-\x1f]+/g, ' ').replace(/\s+/g, ' ').trim().replace(/[. ]+$/, '').slice(0, 120);

function fetchTo(id, dest, onBytes) {
  return new Promise((res, rej) => {
    const tmp = dest + '.part', f = fs.createWriteStream(tmp);
    curReq = http.get({ host: conn.ip, port: conn.port, path: '/file/' + id + '?k=' + encodeURIComponent(conn.pin), timeout: 30000 }, rs => {
      if (rs.statusCode !== 200) { rs.resume(); f.close(); fs.rmSync(tmp, { force: true }); return rej(new Error('HTTP ' + rs.statusCode)); }
      const total = +rs.headers['content-length'] || 0; let got = 0;
      rs.on('data', d => { got += d.length; onBytes(got, total); });
      rs.pipe(f);
      f.on('finish', () => { f.close(() => { if (total && got < total) { fs.rmSync(tmp, { force: true }); return rej(new Error('incompleta')); } fs.renameSync(tmp, dest); res(got); }); });
    });
    curReq.on('timeout', () => curReq.destroy(new Error('timeout')));
    curReq.on('error', e => { f.close(); fs.rmSync(tmp, { force: true }); rej(e); });
  });
}

async function download(list, dir, progress) {
  cancelled = false;
  let ok = 0, fail = 0, last = 0;
  for (let i = 0; i < list.length && !cancelled; i++) {
    const t = list[i], sub = path.join(dir, clean(t.artist) || 'Varios artistas');
    fs.mkdirSync(sub, { recursive: true });
    let name = clean(t.file) || clean(t.title) + '.mp3', dest = path.join(sub, name), n = 2;
    while (fs.existsSync(dest)) { const e = path.extname(name); dest = path.join(sub, path.basename(name, e) + ' (' + n++ + ')' + e); }
    try {
      await fetchTo(t.id, dest, (got, total) => { const now = Date.now(); if (now - last > 250) { last = now; progress({ i: i + 1, n: list.length, title: t.title, pct: total ? Math.round(got / total * 100) : 0 }); } });
      ok++;
    } catch (e) { if (cancelled) break; fail++; }
    progress({ i: i + 1, n: list.length, title: t.title, pct: 100 });
  }
  return { ok, fail, cancelled, dir };
}

function cancel() { cancelled = true; try { curReq && curReq.destroy(); } catch (e) {} }

module.exports = { find, connect, download, cancel };
