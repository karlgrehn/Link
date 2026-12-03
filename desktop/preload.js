const { contextBridge, ipcRenderer } = require('electron');
contextBridge.exposeInMainWorld('TEILEN_BASE', process.env.TEILEN_BASE || 'https://br-rapid-wildflower-bgysk6mq-teilen.compute.c-9.eu-central-1.aws.neon.tech');
contextBridge.exposeInMainWorld('teilenDesktop', {
  received: (text) => ipcRenderer.send('received', text),
  sent: () => ipcRenderer.send('sent'),
  live: () => ipcRenderer.send('live'),
  dictated: (text) => ipcRenderer.send('dictated', text),
  getSettings: () => ipcRenderer.invoke('settings:get'),
  setSettings: (p) => ipcRenderer.invoke('settings:set', p),
  auth: (op, args) => ipcRenderer.invoke('auth:' + op, args),
});
