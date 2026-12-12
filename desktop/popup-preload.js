const { contextBridge, ipcRenderer } = require('electron');
contextBridge.exposeInMainWorld('teilenPopup', {
  onText: (cb) => ipcRenderer.on('popup:text', (_e, text) => cb(text)),
  trash: () => ipcRenderer.send('popup:trash'),
});
