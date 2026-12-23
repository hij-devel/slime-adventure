const { contextBridge, ipcRenderer } = require('electron');
// 게임의 "게임 종료" 버튼이 호출해요
contextBridge.exposeInMainWorld('SlimeApp', { exit: () => ipcRenderer.send('slime-exit'), platform: 'windows' });
