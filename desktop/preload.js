// Gives the page the same "AndroidBridge" the phone app has, backed by the desktop process.
const { contextBridge, ipcRenderer } = require('electron');
const S = (n, ...a) => ipcRenderer.sendSync('sync', n, a);
const A = (n, ...a) => ipcRenderer.send('async', n, a);
contextBridge.exposeInMainWorld('MusicaPC', { platform: process.platform });
contextBridge.exposeInMainWorld('AndroidBridge', {
  requestLibrary: () => A('requestLibrary'), ready: () => A('ready'), nowPlaying: (...a) => A('nowPlaying', ...a),
  httpGet: (id, url) => A('httpGet', id, url), saveCover: (id, url) => A('saveCover', id, url), deleteCover: id => A('deleteCover', id),
  output: () => JSON.stringify({ type: 'speaker', name: 'Esta computadora' }), showOutputSwitcher: () => {}, insets: () => '32,0', pcMini: on => A('pcMini', on),
  trackInfo: id => S('trackInfo', id), deviceInfo: () => S('deviceInfo'), appVersion: () => S('appVersion'), crashLog: () => '',
  saveBackup: (j, n) => A('saveFile', j, n, 'application/json', 'backup'), openBackup: () => A('openFile', 'backup'),
  saveFile: (t, n, m, k) => A('saveFile', t, n, m, k), openFile: k => A('openFile', k),
  fileBegin: (n, m) => A('fileBegin', n, m), fileChunk: b => A('fileChunk', b), fileEnd: () => A('fileEnd'), shareFile: () => {},
  shareText: t => A('copy', t), checkUpdate: m => A('checkUpdate', m), downloadUpdate: () => A('applyUpdate'),
  deleteSongs: ids => A('deleteSongs', ids), lyricLine: () => {},
  pcFolders: () => S('pcFolders'), pcAddFolder: () => A('pcAddFolder'), pcRemoveFolder: p => A('pcRemoveFolder', p), pcOpen: p => A('openPath', p),
  pcScanPhones: () => A('pcScanPhones'), pcConnect: (ip, port, pin) => A('pcConnect', ip, port, pin), pcDownload: j => A('pcDownload', j), pcCancel: () => A('pcCancel'), pcListen: (ip, port, pin) => A('pcListen', ip, port, pin), pcDiscord: on => A('pcDiscord', on), pcDiscordState: () => S('pcDiscordState'),
  rmInfo: () => S('rmInfo'), rmStart: () => A('rmStart'), rmStop: () => A('rmStop'), rmRenew: () => A('rmRenew'), rmHello: j => A('rmHello', j), rmPush: (s, to) => A('rmPush', s, to),
});
