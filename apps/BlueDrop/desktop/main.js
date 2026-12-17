// BlueDrop for Windows: the same page as the Android app (www/index.html) + BlueDropHelper.exe,
// which does the Bluetooth work (RFCOMM server, sending, pairing). They talk over stdin/stdout, one JSON per line.
'use strict';
const { app, BrowserWindow, protocol, net, ipcMain, shell, Menu, Tray, Notification, dialog, session, powerSaveBlocker, nativeImage } = require('electron');
const path = require('path');
const fs = require('fs');
const { spawn } = require('child_process');
const { pathToFileURL } = require('url');

const WWW = path.join(__dirname, 'www');
const REPO = 'coitodragon/Bluedrop';
protocol.registerSchemesAsPrivileged([
  { scheme: 'bluedrop', privileges: { standard: true, secure: true, supportFetchAPI: true } }
]);

if (!app.requestSingleInstanceLock()) { app.quit(); process.exit(0); }
app.setAppUserModelId('com.coito.bluedrop');

let win = null, tray = null, helper = null, quitting = false, restarts = 0;
let hstate = { hasBt: true, listening: false, devices: [], recent: [], pair: null, busy: null, target: '' };
let helperDown = false;
let blocker = -1;

/* ---------- settings of the PC app ---------- */
const SET_FILE = () => path.join(app.getPath('userData'), 'desktop.json');
let settings = { noSleep: false, autostart: true, firstRun: true };
function loadSettings() { try { Object.assign(settings, JSON.parse(fs.readFileSync(SET_FILE(), 'utf8'))); } catch (e) { } }
function saveSettings() { try { fs.writeFileSync(SET_FILE(), JSON.stringify(settings)); } catch (e) { } }
function applyAutostart() {
  const exe = process.env.PORTABLE_EXECUTABLE_FILE || process.execPath;
  if (!app.isPackaged) return;
  app.setLoginItemSettings({ openAtLogin: !!settings.autostart, path: exe, args: ['--hidden'] });
}
function applyPower() {
  const want = !!settings.noSleep || !!hstate.busy;
  if (want && blocker < 0) blocker = powerSaveBlocker.start('prevent-app-suspension');
  if (!want && blocker >= 0) { powerSaveBlocker.stop(blocker); blocker = -1; }
}

function downloadsDir() { return path.join(app.getPath('downloads'), 'BlueDrop'); }

/* ---------- helper process ---------- */
function helperPath() {
  return app.isPackaged ? path.join(process.resourcesPath, 'helper', 'BlueDropHelper.exe') : path.join(__dirname, 'helper-bin', 'BlueDropHelper.exe');
}
function startHelper() {
  const exe = helperPath();
  if (!fs.existsSync(exe)) { helperDown = true; sendState(); return; }
  helper = spawn(exe, ['--data', app.getPath('userData'), '--downloads', downloadsDir()], { windowsHide: true, stdio: ['pipe', 'pipe', 'ignore'] });
  helperDown = false;
  let buf = '';
  helper.stdout.setEncoding('utf8');
  helper.stdout.on('data', d => {
    buf += d;
    let i;
    while ((i = buf.indexOf('\n')) >= 0) {
      const line = buf.slice(0, i).trim(); buf = buf.slice(i + 1);
      if (!line) continue;
      try { onHelper(JSON.parse(line)); } catch (e) { }
    }
  });
  helper.on('exit', () => {
    helper = null;
    if (quitting) return;
    hstate.busy = null; hstate.listening = false;
    if (restarts++ < 5) setTimeout(startHelper, 3000); else { helperDown = true; sendState(); }
  });
  helper.on('error', () => { helperDown = true; sendState(); });
}
function cmd(o) { if (helper && helper.stdin.writable) helper.stdin.write(JSON.stringify(o) + '\n'); }

function onHelper(e) {
  if (e.t === 'state' && e.state) { hstate = e.state; restarts = 0; applyPower(); updateTray(); toPage({ t: 'state' }); return; }
  if (e.t === 'progress') { hstate.busy = e.busy; applyPower(); toPage(e); return; }
  if (e.t === 'received') { lastReceived = e.path; return; }
  if (e.t === 'done') {
    if (e.dir === 'in' && e.count > 0 && (!win || !win.isVisible() || !win.isFocused())) {
      notify(e.count === 1 ? 'Получен файл' : 'Получено файлов: ' + e.count, 'От «' + (e.peer || 'телефон') + '» · Загрузки\\BlueDrop', lastReceived);
    }
  }
  if (e.t === 'pair' && e.ok && win) { win.show(); }
  toPage(e);
}
let lastReceived = '';

function notify(title, body, file) {
  if (!Notification.isSupported()) return;
  const n = new Notification({ title, body, icon: path.join(__dirname, 'icon.png') });
  n.on('click', () => { if (file) shell.showItemInFolder(file); else shell.openPath(downloadsDir()); });
  n.show();
}

function fullState() {
  return Object.assign({}, hstate, { platform: 'windows', noSleep: !!settings.noSleep, autostart: !!settings.autostart, helperDown });
}
function toPage(e) { if (win && !win.isDestroyed()) win.webContents.send('bd', e); }
function sendState() { toPage({ t: 'state' }); }

/* ---------- IPC from the page ---------- */
ipcMain.on('state', e => { e.returnValue = JSON.stringify(fullState()); });
ipcMain.on('cmd', (e, o) => {
  if (!o || typeof o.cmd !== 'string') return;
  const allowed = ['pairStart', 'pairStop', 'cancel', 'check', 'forget', 'setTarget', 'clearRecent', 'state'];
  if (allowed.indexOf(o.cmd) < 0) return;
  cmd(o);
});
ipcMain.on('sendPaths', (e, paths, peer) => {
  if (!Array.isArray(paths)) return;
  const ok = paths.filter(p => typeof p === 'string' && p && fs.existsSync(p) && fs.statSync(p).isFile());
  if (!ok.length) { toPage({ t: 'error', code: 'nofiles' }); return; }
  cmd({ cmd: 'send', paths: ok, peer: String(peer || '') });
});
ipcMain.on('pickFiles', async (e, peer) => {
  const r = await dialog.showOpenDialog(win, { title: 'Отправить на телефон', properties: ['openFile', 'multiSelections'] });
  if (!r.canceled && r.filePaths.length) cmd({ cmd: 'send', paths: r.filePaths, peer: String(peer || '') });
});
ipcMain.on('openRecent', (e, i) => {
  const r = (hstate.recent || [])[i];
  if (!r || !r.path || !fs.existsSync(r.path)) { toPage({ t: 'error', code: 'open' }); return; }
  shell.showItemInFolder(r.path);
});
ipcMain.on('openFolder', () => { fs.mkdirSync(downloadsDir(), { recursive: true }); shell.openPath(downloadsDir()); });
ipcMain.on('set', (e, k, v) => {
  if (k !== 'noSleep' && k !== 'autostart') return;
  settings[k] = !!v; saveSettings();
  if (k === 'autostart') applyAutostart();
  applyPower(); sendState();
});
ipcMain.on('version', e => { e.returnValue = app.getVersion(); });
ipcMain.on('appInfo', e => {
  const v = app.getVersion();
  e.returnValue = JSON.stringify({ build: +(v.split('.').pop()) || 0, version: v, package: 'com.coito.bluedrop', repo: REPO, updates: false, channel: 'windows', android: 0 });
});
ipcMain.on('openUrl', (e, url) => { if (/^(https|mailto):/i.test(String(url))) shell.openExternal(String(url)); });

/* ---------- window + tray ---------- */
function createWindow(show) {
  win = new BrowserWindow({
    width: 1180, height: 820, minWidth: 420, minHeight: 560,
    title: 'BlueDrop', backgroundColor: '#F3F5FB', show: false,
    icon: path.join(__dirname, 'icon.png'),
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true, sandbox: true, nodeIntegration: false,
      spellcheck: false, devTools: !app.isPackaged
    }
  });
  win.once('ready-to-show', () => { if (show) win.show(); });
  win.on('close', ev => {
    if (quitting) return;
    ev.preventDefault();
    win.hide();
    if (settings.firstRun) {
      settings.firstRun = false; saveSettings();
      notify('BlueDrop работает в фоне', 'Значок у часов. Файлы с телефона продолжают приходить.');
    }
  });
  win.webContents.on('will-navigate', (e, url) => {
    if (!url.startsWith('bluedrop://app/')) { e.preventDefault(); if (/^(https|mailto):/.test(url)) shell.openExternal(url); }
  });
  win.webContents.setWindowOpenHandler(({ url }) => { if (/^(https|mailto):/.test(url)) shell.openExternal(url); return { action: 'deny' }; });
  win.loadURL('bluedrop://app/index.html');
}

function showWin() { if (!win) return; if (win.isMinimized()) win.restore(); win.show(); win.focus(); }

function updateTray() {
  if (!tray) return;
  const d = (hstate.devices || []).length;
  tray.setToolTip('BlueDrop · ' + (hstate.busy ? 'идёт передача' : hstate.listening ? (d ? 'готов принимать' : 'добавьте телефон') : 'Bluetooth недоступен'));
}

function createTray() {
  tray = new Tray(nativeImage.createFromPath(path.join(__dirname, 'icon.png')).resize({ width: 16, height: 16 }));
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: 'Открыть BlueDrop', click: showWin },
    { label: 'Папка с файлами', click: () => { fs.mkdirSync(downloadsDir(), { recursive: true }); shell.openPath(downloadsDir()); } },
    { type: 'separator' },
    { label: 'Выход', click: () => { quitting = true; app.quit(); } }
  ]));
  tray.on('click', showWin);
  updateTray();
}

app.on('second-instance', showWin);
app.on('before-quit', () => { quitting = true; cmd({ cmd: 'quit' }); });

app.whenReady().then(() => {
  loadSettings();
  if (settings.firstRun) applyAutostart();
  Menu.setApplicationMenu(null);
  session.defaultSession.setPermissionRequestHandler((wc, perm, cb) => cb(false));
  protocol.handle('bluedrop', req => {
    const u = new URL(req.url);
    const rel = decodeURIComponent(u.pathname).replace(/^\/+/, '') || 'index.html';
    const file = path.normalize(path.join(WWW, rel));
    if (u.hostname !== 'app' || !file.startsWith(WWW + path.sep) || !fs.existsSync(file)) return new Response('Not found', { status: 404 });
    return net.fetch(pathToFileURL(file).toString());
  });
  startHelper();
  createTray();
  createWindow(process.argv.indexOf('--hidden') < 0);
});

app.on('window-all-closed', e => { /* stays in the tray */ });
