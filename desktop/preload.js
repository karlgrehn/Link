const { contextBridge, ipcRenderer } = require('electron');
contextBridge.exposeInMainWorld('TEILEN_BASE', process.env.TEILEN_BASE || 'https://br-rapid-wildflower-bgysk6mq-teilen.compute.c-9.eu-central-1.aws.neon.tech');
contextBridge.exposeInMainWorld('teilenDesktop', {
  received: () => ipcRenderer.send('received'),
  sent: () => ipcRenderer.send('sent'),
});
