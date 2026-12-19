'use strict';

const { contextBridge, ipcRenderer } = require('electron');

/**
 * A deliberately small bridge. The web application gets printing and the
 * facility mode, and nothing else. Every addition here is a new way for a
 * compromised page to reach the operating system.
 */
contextBridge.exposeInMainWorld('selam', {
  printLabel: (payload) => ipcRenderer.invoke('selam:print-label', payload),
  facilityMode: process.env.FACILITY_MODE === 'local' ? 'local' : 'cloud',
  version: process.env.npm_package_version ?? '1.0.0'
});
