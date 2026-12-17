// Gives the page the same "Android" object as on the phone, plus desktop extras. Nothing else from Node.
'use strict';
const { contextBridge, ipcRenderer, webUtils } = require('electron');
const send = (c, o) => ipcRenderer.send('cmd', Object.assign({ cmd: c }, o || {}));

contextBridge.exposeInMainWorld('Android', {
  state: () => ipcRenderer.sendSync('state'),
  pairStart: () => send('pairStart'),
  pairStop: () => send('pairStop'),
  cancel: () => send('cancel'),
  check: peer => send('check', { peer: String(peer || '') }),
  forget: id => send('forget', { id: String(id) }),
  setTarget: id => send('setTarget', { id: String(id) }),
  clearRecent: () => send('clearRecent'),
  sendPaths: (json, peer) => { try { ipcRenderer.send('sendPaths', JSON.parse(json), peer); } catch (e) { } },
  pickFiles: peer => ipcRenderer.send('pickFiles', peer),
  openRecent: i => ipcRenderer.send('openRecent', i),
  openFolder: () => ipcRenderer.send('openFolder'),
  set: (k, v) => ipcRenderer.send('set', String(k), !!v),
  brand: () => '',
  appVersion: () => ipcRenderer.sendSync('version'),
  appInfo: () => ipcRenderer.sendSync('appInfo'),
  openUrl: u => ipcRenderer.send('openUrl', String(u))
});
contextBridge.exposeInMainWorld('BlueDropDesktop', {
  pathFor: f => { try { return webUtils.getPathForFile(f); } catch (e) { return ''; } }
});
contextBridge.exposeInMainWorld('BDEvents', {
  on: cb => ipcRenderer.on('bd', (e, x) => cb(x))
});
