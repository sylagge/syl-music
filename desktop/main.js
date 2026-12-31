// Musyl for the computer — the same app as on the phone, in a desktop window.
// The page (app/index.html) talks to this process through the same "AndroidBridge"
// methods the Android app provides (see preload.js), so nearly all features work unchanged.
const { app, BrowserWindow, ipcMain, dialog, shell, clipboard, session, nativeImage } = require('electron');
const http = require('http'), crypto = require('crypto');
const path = require('path'), fs = require('fs'), os = require('os');
const { Readable } = require('stream');
const phone = require('./phone');
const discord = require('./discord');
const remote = require('./remote');


const AUD = /\.(mp3|flac|m4a|aac|ogg|oga|opus|wav|aif|aiff|wma)$/i;
const MIME = { mp3: 'audio/mpeg', flac: 'audio/flac', m4a: 'audio/mp4', aac: 'audio/aac', ogg: 'audio/ogg', oga: 'audio/ogg', opus: 'audio/ogg', wav: 'audio/wav', aif: 'audio/aiff', aiff: 'audio/aiff', wma: 'audio/x-ms-wma' };
const LYRIC_HOSTS = ['lrclib.net', 'music.163.com', 'api.lyrics.ovh', 'itunes.apple.com', 'raw.githubusercontent.com', 'api-lyrics.simpmusic.org', 'api.lrcmux.dev', 'api.deezer.com', 'es.wikipedia.org'];
const VERSION = require('./package.json').version;
const RAW = (!app.isPackaged && process.env.MUSYL_RAW) || 'https://raw.githubusercontent.com/sylagge/syl-music/main/';
const newer = (a, b) => { const x = String(a).split('.').map(Number), y = String(b).split('.').map(Number); for (let i = 0; i < 3; i++) { if ((x[i] || 0) !== (y[i] || 0)) return (x[i] || 0) > (y[i] || 0); } return false; };
// the app used to be called "Música": keep using the same folder so playlists, favorites and settings stay
app.setName('Musyl');
app.setPath('userData', process.env.MUSYL_DATA || path.join(app.getPath('appData'), 'Música'));

const RM = () => ({ js, cfg, save: saveCfg, art: artFor });
let win = null, listenWin = null, cfg = null, cache = {}, byId = new Map(), scanning = false, rescanAgain = false;
const UD = () => app.getPath('userData');
const cfgPath = () => path.join(UD(), 'config.json');
const cachePath = () => path.join(UD(), 'library-cache.json');
const coverDir = () => path.join(UD(), 'covers');

function loadCfg() {
  try { cfg = JSON.parse(fs.readFileSync(cfgPath(), 'utf8')); } catch (e) { cfg = {}; }
  const music = app.getPath('music');
  if (!Array.isArray(cfg.folders)) cfg.folders = [music];
  if (!cfg.dl) cfg.dl = path.join(music, 'Música del celular');
  try { cache = JSON.parse(fs.readFileSync(cachePath(), 'utf8')); } catch (e) { cache = {}; }
}
const saveCfg = () => { try { fs.writeFileSync(cfgPath(), JSON.stringify(cfg, null, 1)); } catch (e) {} };

function js(code) { if (win && !win.isDestroyed()) win.webContents.executeJavaScript(code).catch(() => {}); }
const hash = s => { let h = 2166136261; for (let i = 0; i < s.length; i++) { h ^= s.charCodeAt(i); h = Math.imul(h, 16777619); } return ((h >>> 0) % 2147483646) + 1; };

async function walk(dir, out, depth = 0) {
  if (depth > 14) return;
  let ents; try { ents = await fs.promises.readdir(dir, { withFileTypes: true }); } catch (e) { return; }
  for (const e of ents) {
    if (e.name.startsWith('.') || e.name === '$RECYCLE.BIN') continue;
    const p = path.join(dir, e.name);
    if (e.isDirectory()) await walk(p, out, depth + 1);
    else if (AUD.test(e.name)) out.push(p);
  }
}

async function readTags(p, st) {
  const key = p, c = cache[key];
  if (c && c.size === st.size && c.mtime === Math.round(st.mtimeMs)) return c.t;
  let t = {};
  try {
    const mm = require('music-metadata');
    const m = await mm.parseFile(p, { skipCovers: true, duration: false });
    const cm = m.common, f = m.format;
    t = { title: cm.title || '', artist: cm.artist || '', album: cm.album || '', albumArtist: cm.albumartist || '', no: (cm.track && cm.track.no) || 0, disc: (cm.disk && cm.disk.no) || 0,
      year: cm.year || 0, dur: f.duration || 0, rate: f.sampleRate || 0, bits: f.bitsPerSample || 0, bitrate: f.bitrate || 0, codec: f.codec || '', lossless: !!f.lossless };
  } catch (e) { t = {}; }
  cache[key] = { size: st.size, mtime: Math.round(st.mtimeMs), t };
  return t;
}

async function scan() {
  if (scanning) { rescanAgain = true; return; }
  scanning = true;
  try {
    const files = [];
    for (const d of new Set(cfg.folders)) await walk(d, files);
    const seen = new Set(), out = [];
    byId = new Map();
    let i = 0;
    const work = async () => {
      while (i < files.length) {
        const p = files[i++];
        if (seen.has(p)) continue;
        seen.add(p);
        let st; try { st = await fs.promises.stat(p); } catch (e) { continue; }
        const t = await readTags(p, st), id = hash(p), ext = path.extname(p).slice(1).toLowerCase();
        const root = cfg.folders.find(f => p.startsWith(f + path.sep)) || path.dirname(p);
        const rel = path.relative(path.dirname(root), path.dirname(p)).split(path.sep).join('/');
        const artist = t.artist || '', album = t.album || path.basename(path.dirname(p));
        byId.set(id, { p, t, mime: MIME[ext] || 'audio/mpeg', albumKey: hash((t.albumArtist || artist) + '|' + album) });
        out.push({ id, title: t.title || path.basename(p).replace(/\.[^.]+$/, ''), artist, album, albumArtist: t.albumArtist || '', albumId: hash((t.albumArtist || artist) + '|' + album) + '',
          track: (t.disc || 0) * 1000 + (t.no || 0), year: t.year || 0, duration: Math.round((t.dur || 0) * 1000), mime: MIME[ext] || 'audio/mpeg',
          folder: rel, file: path.basename(p), added: Math.floor((st.birthtimeMs || st.mtimeMs) / 1000), size: st.size });
      }
    };
    await Promise.all(Array.from({ length: 6 }, work));
    // albumId per track must point at a track that has the cover: use the first track of the album
    const firstOfAlbum = new Map();
    for (const t of out) { if (!firstOfAlbum.has(t.albumId)) firstOfAlbum.set(t.albumId, t.id); }
    for (const t of out) t.albumId = firstOfAlbum.get(t.albumId);
    try { fs.writeFileSync(cachePath(), JSON.stringify(cache)); } catch (e) {}
    js('window.nativeLibrary(' + JSON.stringify(out) + ')');
    if (!out.length) js("window.nativeError&&nativeError('No encontré canciones. Agrega la carpeta donde guardas tu música en Ajustes → Carpetas de música.')");
  } finally {
    scanning = false;
    if (rescanAgain) { rescanAgain = false; setTimeout(scan, 300); }
  }
}

// ---------- covers ----------
const artCache = new Map();
async function artFor(id) {
  if (artCache.has(id)) return artCache.get(id);
  const e = byId.get(id); let r = null;
  if (!e) return null;
  const custom = path.join(coverDir(), e.albumKey + '.jpg');
  try { if (fs.existsSync(custom)) r = { data: fs.readFileSync(custom), mime: 'image/jpeg' }; } catch (er) {}
  if (!r) try {
    const m = await require('music-metadata').parseFile(e.p, { duration: false });
    const pic = m.common.picture && m.common.picture[0];
    if (pic) r = { data: pic.data, mime: pic.format || 'image/jpeg' };
  } catch (er) {}
  if (!r) for (const n of ['cover.jpg', 'folder.jpg', 'front.jpg', 'Cover.jpg', 'Folder.jpg', 'cover.png', 'AlbumArt.jpg']) {
    const f = path.join(path.dirname(e.p), n);
    if (fs.existsSync(f)) { r = { data: fs.readFileSync(f), mime: n.endsWith('png') ? 'image/png' : 'image/jpeg' }; break; }
  }
  if (artCache.size > 300) artCache.delete(artCache.keys().next().value);
  artCache.set(id, r);
  return r;
}

// ---------- local server (only this PC can reach it; every request needs the session cookie) ----------
const TOKEN = crypto.randomBytes(18).toString('hex');
let PORT = 0;
function sendFile(res, req, p, mime) {
  let size; try { size = fs.statSync(p).size; } catch (e) { res.writeHead(404); return res.end(); }
  const m = /bytes=(\d*)-(\d*)/.exec(req.headers.range || '');
  let start = 0, end = size - 1, code = 200;
  if (m) {
    code = 206;
    if (m[1] === '' && m[2] !== '') start = Math.max(0, size - +m[2]);
    else { start = +m[1] || 0; if (m[2] !== '') end = Math.min(+m[2], size - 1); }
    if (start > end || start >= size) { res.writeHead(416, { 'Content-Range': `bytes */${size}` }); return res.end(); }
  }
  const h = { 'Content-Type': mime, 'Content-Length': end - start + 1, 'Accept-Ranges': 'bytes', 'Cache-Control': 'no-store' };
  if (code === 206) h['Content-Range'] = `bytes ${start}-${end}/${size}`;
  res.writeHead(code, h);
  if (req.method === 'HEAD') return res.end();
  fs.createReadStream(p, { start, end }).on('error', () => res.destroy()).pipe(res);
}
function startServer() {
  return new Promise(resolve => {
    const srv = http.createServer(async (req, res) => {
      try {
        const ck = /(?:^|;\s*)mk=([a-f0-9]+)/.exec(req.headers.cookie || '');
        if (!ck || ck[1] !== TOKEN) { res.writeHead(403); return res.end(); }
        const p = decodeURIComponent(new URL(req.url, 'http://x').pathname);
        let m;
        if (p === '/' || p === '/index.html') { res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' }); return res.end(ota.page()); }
        if ((m = /^\/media\/(\d+)/.exec(p))) { const e = byId.get(+m[1]); if (!e) { res.writeHead(404); return res.end(); } return sendFile(res, req, e.p, e.mime); }
        if ((m = /^\/art\/(\d+)/.exec(p))) { const r = await artFor(+m[1]); if (!r) { res.writeHead(404); return res.end(); } res.writeHead(200, { 'Content-Type': r.mime, 'Cache-Control': 'max-age=3600' }); return res.end(r.data); }
        res.writeHead(404); res.end();
      } catch (e) { try { res.writeHead(500); res.end(); } catch (er) {} }
    });
    // a fixed port keeps the app's saved data (playlists, favorites, settings) between runs
    const ports = [47391, 47392, 47393, 47394, 0];
    const tryNext = () => { const port = ports.shift(); srv.once('error', tryNext); srv.listen(port, '127.0.0.1', () => { PORT = srv.address().port; resolve(); }); };
    tryNext();
  });
}

// ---------- updates: the screens alone (light) or the whole program. Both must carry the signature of the project's key ----------
const KEY = fs.readFileSync(path.join(__dirname, 'key.pem'), 'utf8');
const signed = (text, sig) => { try { return crypto.createVerify('RSA-SHA256').update(text).verify(KEY, sig, 'base64'); } catch (e) { return false; } };
const ota = {
  dir: () => path.join(UD(), 'ota'), file: () => path.join(UD(), 'ota', 'index.html'), st: () => (cfg && cfg.ota) || {},
  version() { const o = this.st(); return o.v && newer(o.v, VERSION) && fs.existsSync(this.file()) ? o.v : null; },
  // counts starts that never reach ready(): after two, the version inside the program comes back
  page() {
    if (this.version()) {
      const o = cfg.ota; o.tries = (o.tries || 0) + 1;
      if (o.tries <= 2) { saveCfg(); try { return fs.readFileSync(this.file()); } catch (e) {} }
      cfg.ota = { bad: o.v }; saveCfg();
    }
    return fs.readFileSync(path.join(__dirname, 'app', 'index.html'));
  },
  ready() { if (cfg.ota && cfg.ota.tries) { cfg.ota.tries = 0; saveCfg(); } },
};
let offer = null, updBusy = false;
async function grab(url, size, max, prefix) {
  const r = await fetch(url, { cache: 'no-store' }); if (!r.ok) throw new Error('HTTP ' + r.status);
  const parts = []; let n = 0, last = -1;
  for await (const b of Readable.fromWeb(r.body)) { parts.push(b); n += b.length; if (n > max) throw new Error('tamaño'); const p = size ? Math.min(100, Math.floor(n * 100 / size)) : 0; if (p !== last) { last = p; js('window.nativeUpdateProgress&&nativeUpdateProgress(' + p + ')'); } }
  const d = Buffer.concat(parts); return { d, sha: crypto.createHash('sha256').update(d).digest('hex') };
}
async function applyUpdate() {
  if (!offer || updBusy) return; updBusy = true;
  try {
    const o = offer;
    if (!o.url.startsWith(RAW) && !o.url.startsWith('https://github.com/sylagge/syl-music/')) throw new Error('origen');
    if (o.kind === 'web') {
      const { d, sha } = await grab(o.url, o.size, 8e6);
      if (sha !== o.sha256) throw new Error('archivo incompleto');
      if (!signed(`musyl-web\n${o.version}\n${o.min}\n${sha}`, o.sig)) throw new Error('firma');
      fs.mkdirSync(ota.dir(), { recursive: true }); const t = path.join(ota.dir(), 'new.html');
      fs.writeFileSync(t, d); fs.renameSync(t, ota.file()); cfg.ota = { v: o.version, tries: 0 }; saveCfg(); offer = null;
      js("window.nativeUpdateState&&nativeUpdateState('web')"); setTimeout(() => win && win.webContents.reload(), 900);
    } else {
      const { d, sha } = await grab(o.url, o.size, 2e8);
      if (sha !== o.sha256) throw new Error('archivo incompleto');
      if (!signed(`musyl-pc\n${o.version}\n${sha}`, o.sig)) throw new Error('firma');
      const old = process.env.PORTABLE_EXECUTABLE_FILE, dir = process.env.PORTABLE_EXECUTABLE_DIR || app.getPath('downloads');
      let f = path.join(dir, `Musyl-PC-${o.version}.exe`); try { fs.writeFileSync(f, d); } catch (e) { f = path.join(app.getPath('downloads'), `Musyl-PC-${o.version}.exe`); fs.writeFileSync(f, d); }
      if (old && old !== f) { cfg.oldExe = old; saveCfg(); }
      js("window.nativeUpdateState&&nativeUpdateState('web')");
      if (process.platform !== 'win32') { shell.showItemInFolder(f); return; }
      setTimeout(() => { const env = { ...process.env }; for (const k of Object.keys(env)) if (/^PORTABLE_EXECUTABLE/.test(k)) delete env[k]; app.releaseSingleInstanceLock(); require('child_process').spawn(f, [], { detached: true, stdio: 'ignore', env }).unref(); app.quit(); }, 900);
    }
  } catch (e) { js(`window.nativeUpdateError&&nativeUpdateError(${JSON.stringify('No se pudo actualizar (' + e.message + '). Inténtalo de nuevo.')})`); } finally { updBusy = false; }
}
// after a full update, the previous .exe goes to the recycle bin
function cleanOld() { const p = cfg.oldExe; if (!p) return; setTimeout(() => { if (p === process.env.PORTABLE_EXECUTABLE_FILE || !/(Musyl|Musica)-PC-[\d.]+\.exe$/i.test(p)) { delete cfg.oldExe; saveCfg(); return; } if (!fs.existsSync(p)) { delete cfg.oldExe; saveCfg(); return; } shell.trashItem(p).then(() => { delete cfg.oldExe; saveCfg(); }).catch(() => {}); }, 9000); }

// ---------- taskbar buttons and the small always-on-top player ----------
const GL = {}; { const g = require('./glyphs.json'); for (const k in g) GL[k] = g[k]; }
let thumbs = null;
function setThumbs(playing) {
  if (process.platform !== 'win32' || !win || thumbs === playing) return; thumbs = playing;
  const im = k => nativeImage.createFromDataURL(GL[k]), cmd = c => () => js(`window.nativeCommand&&nativeCommand('${c}')`);
  try { win.setThumbarButtons([{ tooltip: 'Anterior', icon: im('prev'), click: cmd('prev') }, { tooltip: playing ? 'Pausar' : 'Reproducir', icon: im(playing ? 'pause' : 'play'), click: cmd(playing ? 'pause' : 'play') }, { tooltip: 'Siguiente', icon: im('next'), click: cmd('next') }]); } catch (e) {}
}
let big = null;
function mini(on) {
  if (!win || !!big === !!on) return;
  if (on) {
    big = { b: win.getNormalBounds(), max: win.isMaximized() }; if (big.max) win.unmaximize();
    const a = require('electron').screen.getDisplayMatching(win.getBounds()).workArea, w = 380, h = 640;
    win.setAlwaysOnTop(true, 'floating'); win.setBounds({ x: a.x + a.width - w - 18, y: a.y + a.height - h - 18, width: w, height: h });
  } else { win.setAlwaysOnTop(false); win.setBounds(big.b); if (big.max) win.maximize(); big = null; }
  js(`window.pcMiniOn&&pcMiniOn(${!!on})`);
}

// ---------- bridge: calls that return a value ----------
const sync = {
  rmInfo: () => JSON.stringify(remote.info()),
  trackInfo(id) { const e = byId.get(+id); if (!e) return '{}'; return JSON.stringify({ rate: e.t.rate || 0, bits: e.t.bits || 0, bitrate: e.t.bitrate || 0, mime: e.mime }); },
  deviceInfo() { return JSON.stringify({ model: os.hostname(), manufacturer: 'PC', android: 'Windows ' + os.release(), sdk: 0, webview: process.versions.chrome, app: ota.version() || VERSION }); },
  appVersion() { return ota.version() || VERSION; },
  pcFolders() { return JSON.stringify({ folders: cfg.folders, dl: cfg.dl }); },
  pcDiscordState() { return JSON.stringify({ on: cfg.discord !== false, connected: discord.connected() }); },
};

// ---------- bridge: fire-and-forget calls ----------
let fileOut = null;
const calls = {
  requestLibrary: () => scan(),
  nowPlaying(title, artist, album, playing, id, dur, pos) {
    if (win) win.setTitle(title ? `${title}${artist ? ' — ' + artist : ''} · Musyl` : 'Musyl');
    setThumbs(!!playing);
    discord.update({ title, artist, album, playing: !!playing, dur: (+dur || 0) / 1000, pos: (+pos || 0) / 1000 });
  },
  pcDiscord(on) { cfg.discord = !!on; saveCfg(); discord.setEnabled(!!on); },
  async httpGet(id, url) {
    let code = 0, body = '';
    try {
      const h = new URL(url).hostname;
      if (!LYRIC_HOSTS.some(x => h === x || h.endsWith('.' + x))) throw new Error('host');
      const r = await fetch(url, { headers: { 'User-Agent': 'Musyl-PC/' + VERSION, ...(h.endsWith('163.com') ? { Referer: 'https://music.163.com/' } : {}) }, signal: AbortSignal.timeout(15000) });
      code = r.status; body = await r.text();
    } catch (e) { code = 0; }
    js(`window.nativeHttp&&nativeHttp(${JSON.stringify(id)},${code},${JSON.stringify(body)})`);
  },
  async saveCover(albumId, url) {
    let ok = false;
    try {
      const e = byId.get(+albumId); const r = await fetch(url, { signal: AbortSignal.timeout(20000) });
      if (e && r.ok) { fs.mkdirSync(coverDir(), { recursive: true }); fs.writeFileSync(path.join(coverDir(), e.albumKey + '.jpg'), Buffer.from(await r.arrayBuffer())); artCache.clear(); ok = true; }
    } catch (er) {}
    js(`window.nativeCover&&nativeCover(${JSON.stringify(String(albumId))},${ok})`);
  },
  deleteCover(albumId) { const e = byId.get(+albumId); if (e) { try { fs.unlinkSync(path.join(coverDir(), e.albumKey + '.jpg')); } catch (er) {} artCache.clear(); } },
  async saveFile(text, name, mime, kind) {
    const ext = path.extname(name).slice(1) || 'txt';
    const r = await dialog.showSaveDialog(win, { defaultPath: path.join(app.getPath('documents'), name), filters: [{ name: ext.toUpperCase(), extensions: [ext] }] });
    let ok = false;
    if (!r.canceled && r.filePath) { try { fs.writeFileSync(r.filePath, text, 'utf8'); ok = true; } catch (e) {} }
    if (kind === 'backup') js(`window.nativeBackupSaved&&nativeBackupSaved(${ok})`); else js(`window.nativeFileSaved&&nativeFileSaved(${JSON.stringify(kind)},${ok})`);
  },
  async openFile(kind) {
    const filters = kind === 'm3u' ? [{ name: 'Listas', extensions: ['m3u', 'm3u8'] }] : [{ name: 'Copia de seguridad', extensions: ['json'] }];
    const r = await dialog.showOpenDialog(win, { properties: ['openFile'], filters });
    if (r.canceled || !r.filePaths[0]) return;
    const txt = fs.readFileSync(r.filePaths[0], 'utf8');
    if (kind === 'backup') js(`window.nativeRestore&&nativeRestore(${JSON.stringify(txt)})`);
    else js(`window.nativeFileOpened&&nativeFileOpened(${JSON.stringify(kind)},${JSON.stringify(txt)},${JSON.stringify(path.basename(r.filePaths[0]))})`);
  },
  fileBegin(name, mime) {
    const dir = path.join(/^video/.test(mime) ? app.getPath('videos') : app.getPath('pictures'), 'Música');
    fs.mkdirSync(dir, { recursive: true });
    fileOut = { p: path.join(dir, name), parts: [] };
  },
  fileChunk(b64) { if (fileOut) fileOut.parts.push(Buffer.from(b64, 'base64')); },
  fileEnd() {
    if (!fileOut) return;
    try { fs.writeFileSync(fileOut.p, Buffer.concat(fileOut.parts)); shell.showItemInFolder(fileOut.p); js("window.toast&&toast('Guardado')"); } catch (e) {}
    fileOut = null;
  },
  copy(t) { clipboard.writeText(String(t)); },
  openExternal(u) { if (/^https:\/\//.test(u)) shell.openExternal(u); },
  openPath(p) { shell.openPath(p); },
  ready() { ota.ready(); },
  pcMini(on) { mini(!!on); },
  applyUpdate() { applyUpdate(); },
  async checkUpdate(manual) {
    try {
      const r = await fetch(RAW + 'update.json?t=' + Date.now(), { cache: 'no-store', signal: AbortSignal.timeout(15000) });
      const j = await r.json(), pc = j.pc, w = j.web, now = ota.version() || VERSION; offer = null;
      const full = u => /^https:/.test(u) ? u : RAW + u;
      if (pc && pc.sig && newer(pc.version, VERSION)) offer = { kind: 'pc', version: pc.version, notes: pc.notes || '', url: full(pc.url), size: pc.size || 0, sha256: pc.sha256, sig: pc.sig };
      else if (w && w.pcMin && !newer(w.pcMin, VERSION) && newer(w.version, now) && ota.st().bad !== w.version) offer = { kind: 'web', version: w.version, notes: j.notes || '', url: full(w.url), size: w.size || 0, min: w.min, sha256: w.sha256, sig: w.sig };
      if (offer) js(`window.nativeUpdate&&nativeUpdate(${JSON.stringify({ version: offer.version, notes: offer.notes, url: offer.url, size: offer.size, kind: offer.kind, current: now })},${!!manual})`);
      else if (manual) js('window.nativeUpdate&&nativeUpdate(null,true)');
    } catch (e) { if (manual) js("window.nativeUpdateError&&nativeUpdateError('No pude revisar si hay actualizaciones.')"); }
  },
  async deleteSongs(ids) {
    const list = String(ids).split(',').map(x => byId.get(+x)).filter(Boolean);
    const r = await dialog.showMessageBox(win, { type: 'warning', buttons: ['Mover a la papelera', 'Cancelar'], defaultId: 1, cancelId: 1, message: `¿Mover ${list.length === 1 ? 'esta canción' : list.length + ' canciones'} a la papelera?`, detail: list.slice(0, 6).map(e => path.basename(e.p)).join('\n') });
    let ok = false;
    if (r.response === 0) { ok = true; for (const e of list) { try { await shell.trashItem(e.p); } catch (er) { ok = false; } } }
    js(`window.nativeDeleted&&nativeDeleted(${ok},${JSON.stringify(String(ids))})`);
  },
  async pcAddFolder() {
    const r = await dialog.showOpenDialog(win, { properties: ['openDirectory', 'multiSelections'], title: 'Elige carpetas con música' });
    if (r.canceled) return;
    for (const f of r.filePaths) if (!cfg.folders.includes(f)) cfg.folders.push(f);
    saveCfg(); js('window.pcFoldersChanged&&pcFoldersChanged()'); scan();
  },
  pcRemoveFolder(p) { cfg.folders = cfg.folders.filter(f => f !== p); saveCfg(); js('window.pcFoldersChanged&&pcFoldersChanged()'); scan(); },
  async pcScanPhones() { const list = await phone.find(); js(`window.pcPhones&&pcPhones(${JSON.stringify(list)})`); },
  async pcConnect(ip, port, pin) { const r = await phone.connect(ip, port, pin); js(`window.pcPhoneLib&&pcPhoneLib(${JSON.stringify(r)})`); },
  async pcDownload(json) {
    if (!cfg.folders.some(f => cfg.dl === f || cfg.dl.startsWith(f + path.sep))) { cfg.folders.push(cfg.dl); saveCfg(); }
    const r = await phone.download(JSON.parse(json), cfg.dl, p => js(`window.pcDl&&pcDl(${JSON.stringify(p)})`));
    js(`window.pcDlDone&&pcDlDone(${JSON.stringify(r)})`);
    scan();
  },
  pcCancel() { phone.cancel(); },
  async rmStart() { const ok = await remote.start(RM()); cfg.remote = ok; saveCfg(); js(`window.rmReady&&rmReady(${ok})`); },
  rmStop() { remote.stop(); cfg.remote = false; saveCfg(); js('window.rmReady&&rmReady(true)'); },
  rmRenew() { remote.renew(); js('window.rmReady&&rmReady(true)'); },
  rmHello(j) { remote.hello(JSON.parse(j)); if (cfg.remote) remote.start(RM()).then(ok => js(`window.rmReady&&rmReady(${ok})`)); },
  rmPush(s, to) { remote.push(String(s), to); },
  pcListen(ip, port, pin) {
    // the phone's own "Escuchar juntos" page, in its own window, started automatically
    js("window.nativeCommand&&nativeCommand('pause')");
    if (listenWin && !listenWin.isDestroyed()) { listenWin.focus(); return; }
    listenWin = new BrowserWindow({ width: 460, height: 820, minWidth: 360, minHeight: 560, backgroundColor: '#000000', title: 'Escuchar juntos · Musyl', autoHideMenuBar: true, icon: path.join(__dirname, 'icon.png'),
      webPreferences: { contextIsolation: true, nodeIntegration: false, autoplayPolicy: 'no-user-gesture-required', backgroundThrottling: false } });
    listenWin.setMenuBarVisibility(false);
    listenWin.webContents.on('did-finish-load', () => listenWin.webContents.executeJavaScript("setTimeout(()=>{const g=document.getElementById('go');g&&g.click()},500)").catch(() => {}));
    listenWin.webContents.on('did-fail-load', () => js("window.pcListenFail&&pcListenFail()"));
    listenWin.on('closed', () => { listenWin = null; js("window.pcListenClosed&&pcListenClosed()"); });
    listenWin.loadURL(`http://${ip}:${+port}/?k=${encodeURIComponent(pin)}`);
  },
};

ipcMain.on('sync', (e, name, args) => { try { e.returnValue = sync[name] ? sync[name](...args) : ''; } catch (er) { e.returnValue = ''; } });
ipcMain.on('async', (e, name, args) => { try { calls[name] && calls[name](...args); } catch (er) {} });

function createWindow() {
  win = new BrowserWindow({
    width: 1280, height: 840, minWidth: 360, minHeight: 560, ...(cfg.win || {}),
    titleBarStyle: 'hidden', titleBarOverlay: { color: '#00000000', symbolColor: '#ffffff', height: 32 }, backgroundColor: '#000000', title: 'Musyl', autoHideMenuBar: true,
    icon: path.join(__dirname, 'icon.png'),
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, nodeIntegration: false, sandbox: false, autoplayPolicy: 'no-user-gesture-required', backgroundThrottling: false },
  });
  win.setMenuBarVisibility(false);
  if (cfg.winMax) win.maximize();
  win.on('close', () => { if (big) { cfg.win = big.b; cfg.winMax = big.max; } else { cfg.win = win.getNormalBounds(); cfg.winMax = win.isMaximized(); } delete cfg.win.x; delete cfg.win.y; saveCfg(); });
  win.webContents.setWindowOpenHandler(({ url }) => { if (/^https?:\/\//.test(url)) shell.openExternal(url); return { action: 'deny' }; });
  win.webContents.on('will-navigate', (e, url) => { if (!url.startsWith(`http://127.0.0.1:${PORT}/`)) { e.preventDefault(); if (/^https?:\/\//.test(url)) shell.openExternal(url); } });
  win.loadURL(`http://127.0.0.1:${PORT}/index.html`);
}

if (!app.requestSingleInstanceLock()) app.quit();
else {
  app.on('second-instance', () => { if (win) { if (win.isMinimized()) win.restore(); win.focus(); } });
  app.whenReady().then(async () => {
    app.setAppUserModelId('com.musicalocal.pc');
    loadCfg(); cleanOld();
    await startServer();
    discord.init(cfg.discord !== false);
    await session.defaultSession.cookies.set({ url: `http://127.0.0.1:${PORT}`, name: 'mk', value: TOKEN, httpOnly: true, sameSite: 'strict' });
    createWindow();
  });
  app.on('window-all-closed', () => app.quit());
}
