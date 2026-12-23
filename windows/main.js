// 슬라임 어드벤처 - Windows 데스크톱 앱 (Electron)
// 게임은 https://slime.akma.work 에서 불러와요. (로그인/저장 API 와 같은 주소여야 하고, 게임 업데이트가 즉시 반영돼요)
const { app, BrowserWindow, Menu, dialog, shell, ipcMain, powerSaveBlocker } = require('electron');
const path = require('path');
const https = require('https');

const HOME = 'https://slime.akma.work/';
const HOST = 'slime.akma.work';
const UPDATE_JSON = 'https://raw.githubusercontent.com/hij-devel/slime-adventure/main/windows/latest.json';

// ---- 쾌적한 실행을 위한 Chromium 설정 (GPU 가속 최대한 사용) ----
app.commandLine.appendSwitch('ignore-gpu-blocklist');
app.commandLine.appendSwitch('enable-gpu-rasterization');
app.commandLine.appendSwitch('enable-zero-copy');
app.commandLine.appendSwitch('use-angle', 'd3d11');
app.commandLine.appendSwitch('force_high_performance_gpu'); // 노트북/내장+외장 그래픽이면 외장 GPU 우선
app.commandLine.appendSwitch('disable-renderer-backgrounding');
app.commandLine.appendSwitch('autoplay-policy', 'no-user-gesture-required');

if (!app.requestSingleInstanceLock()) { app.quit(); }

let win = null;
let blockerId = null;

function createWindow() {
  win = new BrowserWindow({
    width: 1280, height: 760, minWidth: 800, minHeight: 500,
    show: false, backgroundColor: '#2a1f3d', autoHideMenuBar: true,
    title: '슬라임 어드벤처',
    icon: path.join(__dirname, 'build', 'icon.ico'),
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true, nodeIntegration: false, sandbox: true,
      backgroundThrottling: false,
    },
  });
  Menu.setApplicationMenu(null);
  win.webContents.setUserAgent(win.webContents.getUserAgent() + ' SlimeAdventureApp/win-' + app.getVersion());
  win.once('ready-to-show', () => { win.maximize(); win.show(); });

  // 게임 도메인 밖의 링크는 기본 브라우저로
  win.webContents.setWindowOpenHandler(({ url }) => { openExternalSafe(url); return { action: 'deny' }; });
  win.webContents.on('will-navigate', (e, url) => {
    try { if (new URL(url).host !== HOST && !url.startsWith('file://')) { e.preventDefault(); openExternalSafe(url); } } catch (_) {}
  });
  win.webContents.on('did-fail-load', (_e, code, _d, url, isMain) => {
    if (isMain && code !== -3) win.loadFile(path.join(__dirname, 'offline.html'));
  });
  win.webContents.on('before-input-event', (e, input) => {
    if (input.type !== 'keyDown') return;
    if (input.key === 'F11') { win.setFullScreen(!win.isFullScreen()); e.preventDefault(); }
    else if (input.key === 'F5') { win.loadURL(HOME); e.preventDefault(); }
    else if (input.key === 'F12' && input.control && input.shift) { win.webContents.toggleDevTools(); e.preventDefault(); }
  });
  win.on('closed', () => { win = null; });
  win.loadURL(HOME);
}

function openExternalSafe(url) {
  try { const u = new URL(url); if (u.protocol === 'https:' || u.protocol === 'http:') shell.openExternal(u.href); } catch (_) {}
}

function newer(a, b) { // a > b ?
  const pa = String(a).split('.').map(Number), pb = String(b).split('.').map(Number);
  for (let i = 0; i < 3; i++) { if ((pa[i] || 0) !== (pb[i] || 0)) return (pa[i] || 0) > (pb[i] || 0); }
  return false;
}

function checkUpdate() {
  https.get(UPDATE_JSON + '?t=' + Date.now(), { timeout: 8000 }, (res) => {
    if (res.statusCode !== 200) { res.resume(); return; }
    let body = '';
    res.setEncoding('utf8');
    res.on('data', (c) => { body += c; });
    res.on('end', () => {
      try {
        const j = JSON.parse(body);
        if (!j.version || !newer(j.version, app.getVersion()) || !win) return;
        dialog.showMessageBox(win, {
          type: 'info', title: '새 버전이 있어요', buttons: ['다운로드', '나중에'], defaultId: 0, cancelId: 1,
          message: '슬라임 어드벤처 앱 v' + j.version + ' 이(가) 나왔어요.',
          detail: (j.notes ? j.notes + '\n\n' : '') + '다운로드한 설치 파일을 실행하면 기존 앱 위에 업데이트돼요. (게임 내용은 항상 자동으로 최신이에요)',
        }).then((r) => { if (r.response === 0 && /^https:\/\//.test(j.url || '')) shell.openExternal(j.url); });
      } catch (_) {}
    });
  }).on('error', () => {}).on('timeout', function () { this.destroy(); });
}

app.on('second-instance', () => { if (win) { if (win.isMinimized()) win.restore(); win.focus(); } });
app.whenReady().then(() => {
  blockerId = powerSaveBlocker.start('prevent-display-sleep');
  createWindow();
  setTimeout(checkUpdate, 3000);
});
app.on('window-all-closed', () => app.quit());
ipcMain.on('slime-exit', () => app.quit());
