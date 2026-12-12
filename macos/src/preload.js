'use strict';
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('videosaver', {
  getState: () => ipcRenderer.invoke('state:get'),
  detect: url => ipcRenderer.invoke('platform:detect', url),
  readClipboard: () => ipcRenderer.invoke('clipboard:read'),
  addDownload: payload => ipcRenderer.invoke('download:add', payload),
  cancelDownload: id => ipcRenderer.invoke('download:cancel', id),
  updateEngine: () => ipcRenderer.invoke('engine:update'),
  setSettings: patch => ipcRenderer.invoke('settings:set', patch),
  rename: (id, title) => ipcRenderer.invoke('library:rename', { id, title }),
  deleteItems: ids => ipcRenderer.invoke('library:delete', ids),
  exportItems: ids => ipcRenderer.invoke('library:export', ids),
  exportAs: ids => ipcRenderer.invoke('library:exportAs', ids),
  reveal: id => ipcRenderer.invoke('library:reveal', id),
  openExternalPlayer: id => ipcRenderer.invoke('library:openExternal', id),
  savePosition: (id, position) => ipcRenderer.invoke('library:position', { id, position }),
  clearFailedHistory: () => ipcRenderer.invoke('history:clearFailed'),
  clearAll: () => ipcRenderer.invoke('storage:clearAll'),
  openExternal: url => ipcRenderer.invoke('open:external', url),
  onState: cb => ipcRenderer.on('state', (_e, state) => cb(state)),
  onNavigate: cb => ipcRenderer.on('navigate', (_e, page) => cb(page)),
});
