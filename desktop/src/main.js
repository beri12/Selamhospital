'use strict';

/**
 * The Electron shell exists for three things that a browser cannot do on a
 * hospital workstation: drive a label printer directly, read a barcode scanner
 * that presents as a serial device, and keep working when the branch is cut off
 * from the internet by pointing at the local gateway.
 */

const { app, BrowserWindow, ipcMain, session } = require('electron');
const path = require('node:path');

const LOCAL_GATEWAY = process.env.SELAM_LOCAL_GATEWAY || 'https://localhost:8443';
const CLOUD_GATEWAY = process.env.SELAM_CLOUD_GATEWAY || 'https://app.selam.health';

let mainWindow = null;

function createWindow() {
  mainWindow = new BrowserWindow({
    width: 1440,
    height: 900,
    minWidth: 1100,
    title: 'Selam Workstation',
    backgroundColor: '#F2F6F7',
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true
    }
  });

  // The workstation only ever loads Selam origins. Anything else is refused.
  mainWindow.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
  mainWindow.webContents.on('will-navigate', (event, url) => {
    const allowed = [LOCAL_GATEWAY, CLOUD_GATEWAY].some((base) => url.startsWith(base));
    if (!allowed) {
      event.preventDefault();
    }
  });

  mainWindow.loadURL(preferredGateway());
}

/** Prefer the hospital gateway. It serves the same application and survives an outage. */
function preferredGateway() {
  return process.env.FACILITY_MODE === 'local' ? LOCAL_GATEWAY : CLOUD_GATEWAY;
}

app.whenReady().then(() => {
  session.defaultSession.setPermissionRequestHandler((_webContents, permission, callback) => {
    // A workstation needs none of these. Camera and microphone are for the
    // telemedicine build, which is a separate target.
    const denied = ['geolocation', 'notifications', 'media', 'midi'];
    callback(!denied.includes(permission));
  });

  createWindow();

  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) createWindow();
  });
});

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit();
});

ipcMain.handle('selam:print-label', async (_event, payload) => {
  // Hands the label to the system printer queue. The label layout itself is
  // produced by the printing service so that web and desktop print the same
  // thing.
  const { webContents } = mainWindow;
  return new Promise((resolve) => {
    webContents.print({ silent: true, printBackground: true, deviceName: payload.printer }, (ok, reason) =>
      resolve({ ok, reason })
    );
  });
});
