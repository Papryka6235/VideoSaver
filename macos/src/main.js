'use strict';
const { app, BrowserWindow, ipcMain, dialog, shell, Notification, Menu, clipboard, nativeImage } = require('electron');
const path = require('path');
const fs = require('fs');
const fsp = require('fs/promises');
const https = require('https');
const http = require('http');
const { spawn } = require('child_process');
const { randomUUID } = require('crypto');
const logic = require('./logic');

const APP_NAME = 'VideoSaver';
const BUNDLED_YTDLP_VERSION = '2026.12.06';
let win = null;
let data = null; // { settings, library: [], history: [] }
let engine = { version: BUNDLED_YTDLP_VERSION, source: 'bundled', status: 'gotowy', updating: false };
const jobs = new Map(); // id -> job
let queueRunning = false;

const DEFAULT_SETTINGS = {
  defaultFormat: 'mp4', defaultQuality: 'best', dataSaver: false,
  notifications: true, autoUpdateEngine: true, sort: 'newest',
};

// ---------- ścieżki ----------
function userDir() { return app.getPath('userData'); }
function libraryDir() { return path.join(userDir(), 'library'); }
function thumbsDir() { return path.join(userDir(), 'thumbs'); }
function binUserDir() { return path.join(userDir(), 'bin'); }
function dataFile() { return path.join(userDir(), 'data.json'); }

function bundledBinDir() {
  if (app.isPackaged) return path.join(process.resourcesPath, 'bin');
  return path.join(__dirname, '..', 'staging', 'universal', 'bin');
}
function ffmpegPath() {
  const arch = process.arch === 'arm64' ? 'arm64' : 'x64';
  return path.join(bundledBinDir(), `ffmpeg-${arch}`);
}
function ytdlpPath() {
  const user = path.join(binUserDir(), 'yt-dlp_macos');
  if (fs.existsSync(user)) return user;
  return path.join(bundledBinDir(), 'yt-dlp_macos');
}

// ---------- dane ----------
function loadData() {
  try {
    const raw = fs.readFileSync(dataFile(), 'utf8');
    const parsed = JSON.parse(raw);
    data = {
      settings: { ...DEFAULT_SETTINGS, ...(parsed.settings || {}) },
      library: Array.isArray(parsed.library) ? parsed.library : [],
      history: Array.isArray(parsed.history) ? parsed.history : [],
      windowBounds: parsed.windowBounds || null,
    };
  } catch {
    data = { settings: { ...DEFAULT_SETTINGS }, library: [], history: [], windowBounds: null };
  }
  // Usuń wpisy, których pliki zniknęły z dysku.
  data.library = data.library.filter(item => fs.existsSync(item.file));
}
let saveTimer = null;
function saveData() {
  clearTimeout(saveTimer);
  saveTimer = setTimeout(() => {
    try {
      fs.mkdirSync(userDir(), { recursive: true });
      const tmp = dataFile() + '.tmp';
      fs.writeFileSync(tmp, JSON.stringify(data, null, 2));
      fs.renameSync(tmp, dataFile());
    } catch (e) { console.error('saveData', e); }
  }, 150);
}
function saveDataNow() {
  try {
    const tmp = dataFile() + '.tmp';
    fs.writeFileSync(tmp, JSON.stringify(data, null, 2));
    fs.renameSync(tmp, dataFile());
  } catch (e) { console.error('saveDataNow', e); }
}

function pushState() {
  if (win && !win.isDestroyed()) win.webContents.send('state', publicState());
}
function publicState() {
  const totalSize = data.library.reduce((a, i) => a + (i.size || 0), 0);
  let freeBytes = null;
  try {
    const st = fs.statfsSync(userDir());
    freeBytes = st.bavail * st.bsize;
  } catch { /* starszy Node */ }
  return {
    settings: data.settings,
    library: data.library.map(i => ({ ...i, thumbPath: i.thumb ? path.join(thumbsDir(), i.thumb) : null })),
    history: data.history.slice(0, 100),
    jobs: [...jobs.values()].map(j => ({
      id: j.id, title: j.title, url: j.url, format: j.format, quality: j.quality,
      status: j.status, percent: j.percent, speedBps: j.speedBps, etaSec: j.etaSec,
      error: j.error || null,
    })),
    engine: { ...engine },
    storage: { totalSize, freeBytes, count: data.library.length },
    versions: { app: app.getVersion(), electron: process.versions.electron, arch: process.arch },
  };
}

function notify(title, body) {
  if (!data.settings.notifications) return;
  try {
    if (Notification.isSupported()) new Notification({ title, body }).show();
  } catch { /* brak zgody systemowej */ }
}

// ---------- procesy ----------
function runCapture(cmd, args, opts = {}) {
  return new Promise((resolve, reject) => {
    const child = spawn(cmd, args, { shell: false, ...opts });
    let out = ''; let err = '';
    const timer = opts.timeoutMs ? setTimeout(() => { child.kill('SIGKILL'); }, opts.timeoutMs) : null;
    child.stdout.on('data', d => { out += d; });
    child.stderr.on('data', d => { err += d; });
    child.on('error', e => { if (timer) clearTimeout(timer); reject(e); });
    child.on('close', code => {
      if (timer) clearTimeout(timer);
      resolve({ code, out, err });
    });
  });
}

async function engineVersion() {
  try {
    const r = await runCapture(ytdlpPath(), ['--version'], { timeoutMs: 20000 });
    const v = r.out.trim().split('\n')[0];
    if (v) {
      engine.version = v;
      engine.source = fs.existsSync(path.join(binUserDir(), 'yt-dlp_macos')) ? 'user' : 'bundled';
    }
  } catch { /* zostaje wersja bundled */ }
  pushState();
  return engine.version;
}

function downloadToFile(url, dest, onProgress, signal) {
  return new Promise((resolve, reject) => {
    const doGet = (current, redirects) => {
      const lib = current.startsWith('https:') ? https : http;
      const req = lib.get(current, { headers: { 'User-Agent': 'VideoSaver/1.0.1' } }, res => {
        if ([301, 302, 303, 307, 308].includes(res.statusCode) && res.headers.location && redirects < 8) {
          res.resume();
          doGet(new URL(res.headers.location, current).toString(), redirects + 1);
          return;
        }
        if (res.statusCode !== 200) { res.resume(); reject(new Error('HTTP ' + res.statusCode)); return; }
        const total = parseInt(res.headers['content-length'] || '0', 10) || null;
        let done = 0; const started = Date.now();
        const ws = fs.createWriteStream(dest);
        res.on('data', chunk => {
          done += chunk.length;
          if (onProgress) {
            const elapsed = (Date.now() - started) / 1000;
            onProgress({
              percent: total ? Math.min(100, done / total * 100) : null,
              speedBps: elapsed > 0.3 ? done / elapsed : null,
              etaSec: total && elapsed > 0.3 ? (total - done) / (done / elapsed) : null,
              totalBytes: total, doneBytes: done,
            });
          }
        });
        res.pipe(ws);
        ws.on('finish', () => ws.close(() => resolve({ size: done })));
        ws.on('error', reject);
        res.on('error', reject);
      });
      req.on('error', reject);
      if (signal) {
        if (signal.aborted) req.destroy(new Error('anulowano'));
        signal.addEventListener('abort', () => req.destroy(new Error('anulowano')), { once: true });
      }
    };
    doGet(url, 0);
  });
}

async function updateEngine(manual) {
  if (engine.updating) return { ok: false, message: 'Aktualizacja silnika już trwa.' };
  engine.updating = true; engine.status = 'sprawdzam aktualizacje…'; pushState();
  try {
    const api = await new Promise((resolve, reject) => {
      https.get('https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest',
        { headers: { 'User-Agent': 'VideoSaver/1.0.1', Accept: 'application/vnd.github+json' } }, res => {
          let body = '';
          res.on('data', d => { body += d; });
          res.on('end', () => {
            if (res.statusCode !== 200) reject(new Error('GitHub HTTP ' + res.statusCode));
            else { try { resolve(JSON.parse(body)); } catch (e) { reject(e); } }
          });
        }).on('error', reject);
    });
    const latest = String(api.tag_name || '').replace(/^v/, '');
    const asset = (api.assets || []).find(a => a.name === 'yt-dlp_macos');
    if (!latest || !asset) throw new Error('Brak wydania yt-dlp dla macOS.');
    if (logic.compareVersions(latest, engine.version) <= 0) {
      engine.status = 'aktualny';
      return { ok: true, message: `Silnik pobierania jest aktualny (${engine.version}).` };
    }
    engine.status = `pobieram silnik ${latest}…`; pushState();
    await fsp.mkdir(binUserDir(), { recursive: true });
    const tmp = path.join(binUserDir(), 'yt-dlp_macos.tmp');
    await downloadToFile(asset.browser_download_url, tmp);
    await fsp.chmod(tmp, 0o755);
    const check = await runCapture(tmp, ['--version'], { timeoutMs: 30000 });
    if (check.code !== 0 || !check.out.trim()) throw new Error('Pobrany silnik nie uruchamia się poprawnie.');
    await fsp.rename(tmp, path.join(binUserDir(), 'yt-dlp_macos'));
    engine.version = check.out.trim().split('\n')[0];
    engine.source = 'user'; engine.status = 'aktualny';
    return { ok: true, message: `Zaktualizowano silnik pobierania do ${engine.version}.` };
  } catch (e) {
    engine.status = 'gotowy';
    const msg = 'Nie udało się zaktualizować silnika: ' + logic.friendlyError(e.message);
    if (manual) return { ok: false, message: msg };
    return { ok: false, message: msg };
  } finally {
    engine.updating = false; pushState();
  }
}

// ---------- kolejka pobierania ----------
function addHistory(entry) {
  data.history.unshift({ id: randomUUID(), at: Date.now(), ...entry });
  data.history = data.history.slice(0, 200);
  saveData();
}

function enqueue(rawUrl, format, quality) {
  const det = logic.detectPlatform(rawUrl);
  if (!det.url) return { ok: false, error: 'To nie wygląda na poprawny link.' };
  const job = {
    id: randomUUID(), url: det.url, platform: det.label, platformId: det.id,
    title: det.label, format: format === 'mp3' ? 'mp3' : 'mp4',
    quality: quality || data.settings.defaultQuality,
    status: 'queued', percent: 0, speedBps: null, etaSec: null,
    error: null, child: null, abort: null, cancelled: false,
  };
  jobs.set(job.id, job);
  pushState();
  processQueue();
  return { ok: true, id: job.id };
}

async function processQueue() {
  if (queueRunning) return;
  queueRunning = true;
  try {
    for (;;) {
      const job = [...jobs.values()].find(j => j.status === 'queued');
      if (!job) break;
      await runJob(job);
    }
  } finally {
    queueRunning = false;
    pushState();
  }
}

function jobUpdate(job, patch) { Object.assign(job, patch); pushState(); }

async function runJob(job) {
  jobUpdate(job, { status: 'downloading', percent: 0 });
  const tmpDir = path.join(libraryDir(), '.tmp-' + job.id);
  try {
    await fsp.mkdir(tmpDir, { recursive: true });
    let resultFile; let thumbFile = null; let meta = {};
    if (job.platformId === 'direct') {
      const ext = logic.extOf(new URL(job.url).pathname) || 'mp4';
      const base = logic.sanitizeFilename(decodeURIComponent(new URL(job.url).pathname.split('/').pop() || 'plik').replace(/\.[^.]+$/, ''));
      job.title = base;
      const dest = path.join(tmpDir, base + '.' + ext);
      job.abort = new AbortController();
      await downloadToFile(job.url, dest, p => {
        jobUpdate(job, { percent: p.percent ?? job.percent, speedBps: p.speedBps, etaSec: p.etaSec });
      }, job.abort.signal);
      resultFile = dest;
      meta = { title: base, duration: null };
      if (job.format === 'mp3' && !logic.isAudioExt(ext)) {
        resultFile = await extractMp3(job, dest, tmpDir, base);
      }
    } else {
      const out = await runYtdlpDownload(job, tmpDir);
      resultFile = out.file; thumbFile = out.thumb; meta = out.meta;
    }
    if (job.cancelled) throw new Error('anulowano');
    const item = await finalizeToLibrary(job, resultFile, thumbFile, meta);
    jobUpdate(job, { status: 'done', percent: 100, speedBps: null, etaSec: null });
    addHistory({ title: item.title, url: job.url, status: 'done', format: job.format });
    notify('Pobrano do VideoSaver', item.title);
    setTimeout(() => { jobs.delete(job.id); pushState(); }, 6000);
  } catch (e) {
    const cancelled = job.cancelled || /anulowano/.test(String(e.message));
    const message = cancelled ? 'Anulowano pobieranie.' : logic.friendlyError(e.message);
    jobUpdate(job, { status: cancelled ? 'cancelled' : 'error', error: message, speedBps: null, etaSec: null });
    addHistory({ title: job.title, url: job.url, status: cancelled ? 'cancelled' : 'error', format: job.format, error: message });
    if (!cancelled) notify('Pobieranie nie powiodło się', message);
    setTimeout(() => { jobs.delete(job.id); pushState(); }, cancelled ? 3000 : 12000);
  } finally {
    fsp.rm(tmpDir, { recursive: true, force: true }).catch(() => {});
    pushState();
  }
}

async function extractMp3(job, srcFile, tmpDir, base) {
  const dest = path.join(tmpDir, base + '.mp3');
  jobUpdate(job, { percent: 99, speedBps: null, etaSec: null });
  const r = await runCapture(ffmpegPath(),
    ['-y', '-i', srcFile, '-vn', '-codec:a', 'libmp3lame', '-q:a', '0', dest],
    { timeoutMs: 30 * 60 * 1000 });
  if (r.code !== 0) throw new Error('ffmpeg: ' + r.err.slice(-400));
  await fsp.rm(srcFile, { force: true });
  return dest;
}

function runYtdlpDownload(job, tmpDir) {
  return new Promise((resolve, reject) => {
    const selector = logic.formatSelector(job.format, job.quality, data.settings.dataSaver);
    const args = [
      '--no-playlist', '--newline', '--no-warnings', '--progress',
      '--ffmpeg-location', ffmpegPath(),
      '-f', selector,
      '--write-thumbnail',
      '-o', path.join(tmpDir, '%(title).140B [%(id)s].%(ext)s'),
    ];
    if (job.format === 'mp3') args.push('--extract-audio', '--audio-format', 'mp3', '--audio-quality', '0');
    else args.push('--merge-output-format', 'mp4');
    args.push(job.url);
    const child = spawn(ytdlpPath(), args, { shell: false });
    job.child = child;
    let err = ''; let buffer = '';
    const onData = chunk => {
      buffer += chunk.toString();
      const lines = buffer.split(/\r?\n/);
      buffer = lines.pop() || '';
      for (const line of lines) {
        const p = logic.parseProgressLine(line);
        if (p) jobUpdate(job, { percent: p.percent, speedBps: p.speedBps, etaSec: p.etaSec });
        const dest = line.match(/\[download\] Destination: (.+)$/);
        if (dest) {
          const name = path.basename(dest[1]).replace(/\.[^.]+$/, '');
          if (name) job.title = name;
        }
      }
    };
    child.stdout.on('data', onData);
    child.stderr.on('data', d => { err += d; onData(d); });
    child.on('error', reject);
    child.on('close', async code => {
      job.child = null;
      if (job.cancelled) return reject(new Error('anulowano'));
      if (code !== 0) return reject(new Error(err || ('yt-dlp zakończył się kodem ' + code)));
      try {
        const files = await fsp.readdir(tmpDir);
        const media = files.filter(f => !f.endsWith('.part') &&
          (logic.isVideoExt(logic.extOf(f)) || logic.isAudioExt(logic.extOf(f))));
        if (!media.length) return reject(new Error('Pobieranie zakończyło się bez pliku wynikowego.'));
        // Największy plik medialny = wynik (po scaleniu/ekstrakcji).
        let best = null; let bestSize = -1;
        for (const f of media) {
          const st = await fsp.stat(path.join(tmpDir, f));
          if (st.size > bestSize) { bestSize = st.size; best = f; }
        }
        const thumb = files.find(f => ['jpg', 'jpeg', 'png', 'webp'].includes(logic.extOf(f)));
        const title = best.replace(/\.[^.]+$/, '').replace(/\s*\[[^\]]+\]$/, '');
        resolve({
          file: path.join(tmpDir, best),
          thumb: thumb ? path.join(tmpDir, thumb) : null,
          meta: { title },
        });
      } catch (e) { reject(e); }
    });
  });
}

async function probeDuration(file) {
  try {
    const r = await runCapture(ffmpegPath(), ['-i', file], { timeoutMs: 30000 });
    const m = (r.err || '').match(/Duration:\s*(\d+):(\d{2}):(\d{2}(?:\.\d+)?)/);
    if (m) return parseInt(m[1], 10) * 3600 + parseInt(m[2], 10) * 60 + parseFloat(m[3]);
  } catch { /* brak metadanych */ }
  return null;
}

async function finalizeToLibrary(job, srcFile, thumbFile, meta) {
  await fsp.mkdir(libraryDir(), { recursive: true });
  await fsp.mkdir(thumbsDir(), { recursive: true });
  const ext = logic.extOf(srcFile) || (job.format === 'mp3' ? 'mp3' : 'mp4');
  const title = logic.sanitizeFilename(meta.title || job.title || 'film');
  const taken = await fsp.readdir(libraryDir()).catch(() => []);
  const fileName = logic.uniqueName(title, ext, taken);
  const dest = path.join(libraryDir(), fileName);
  await fsp.rename(srcFile, dest).catch(async () => { await fsp.copyFile(srcFile, dest); });
  const st = await fsp.stat(dest);
  const id = randomUUID();
  let thumbName = null;
  if (thumbFile && fs.existsSync(thumbFile)) {
    thumbName = id + '.' + (logic.extOf(thumbFile) || 'jpg');
    await fsp.copyFile(thumbFile, path.join(thumbsDir(), thumbName)).catch(() => { thumbName = null; });
  } else if (logic.isVideoExt(ext)) {
    thumbName = await makeThumb(dest, id);
  }
  const item = {
    id, title, file: dest, fileName, ext,
    kind: logic.isAudioExt(ext) ? 'audio' : 'video',
    size: st.size, duration: await probeDuration(dest),
    addedAt: Date.now(), source: job.platform,
    sourceUrl: job.url || null, thumb: thumbName, position: 0, exportedTo: null,
  };
  data.library.unshift(item);
  saveData(); pushState();
  return item;
}

async function makeThumb(file, id) {
  const name = id + '.jpg';
  const dest = path.join(thumbsDir(), name);
  const r = await runCapture(ffmpegPath(),
    ['-y', '-ss', '1', '-i', file, '-frames:v', '1', '-vf', 'scale=480:-2', dest],
    { timeoutMs: 60000 }).catch(() => null);
  return r && r.code === 0 && fs.existsSync(dest) ? name : null;
}

// ---------- biblioteka: operacje ----------
function findItem(id) { return data.library.find(i => i.id === id); }

async function exportItems(ids, chooseFolder) {
  const items = ids.map(findItem).filter(Boolean);
  if (!items.length) return { ok: false, message: 'Nic nie zaznaczono.' };
  let targetDir = null;
  if (chooseFolder) {
    const r = await dialog.showOpenDialog(win, {
      title: 'Wybierz folder eksportu', properties: ['openDirectory', 'createDirectory'],
    });
    if (r.canceled || !r.filePaths[0]) return { ok: false, message: 'Anulowano eksport.' };
    targetDir = r.filePaths[0];
  }
  let done = 0; let lastDest = null;
  for (const item of items) {
    const dir = targetDir || path.join(
      app.getPath(item.kind === 'audio' ? 'music' : 'videos'), 'VideoSaver');
    await fsp.mkdir(dir, { recursive: true });
    const taken = await fsp.readdir(dir).catch(() => []);
    const name = logic.uniqueName(logic.sanitizeFilename(item.title), item.ext, taken);
    const dest = path.join(dir, name);
    await fsp.copyFile(item.file, dest);
    item.exportedTo = dest; lastDest = dest; done += 1;
  }
  saveData(); pushState();
  return { ok: true, message: `Wyeksportowano ${done} ${done === 1 ? 'plik' : 'plików'}.`, dest: lastDest };
}

function registerIpc() {
  ipcMain.handle('state:get', () => publicState());
  ipcMain.handle('platform:detect', (_e, url) => logic.detectPlatform(url));
  ipcMain.handle('clipboard:read', () => clipboard.readText());
  ipcMain.handle('download:add', (_e, { url, format, quality }) => enqueue(url, format, quality));
  ipcMain.handle('download:cancel', (_e, id) => {
    const job = jobs.get(id);
    if (!job) return { ok: false };
    job.cancelled = true;
    if (job.child) { try { job.child.kill('SIGTERM'); } catch { /* już martwy */ } }
    if (job.abort) job.abort.abort();
    if (job.status === 'queued') {
      jobUpdate(job, { status: 'cancelled', error: 'Anulowano pobieranie.' });
      setTimeout(() => { jobs.delete(id); pushState(); }, 3000);
    }
    return { ok: true };
  });
  ipcMain.handle('engine:update', () => updateEngine(true));
  ipcMain.handle('settings:set', (_e, patch) => {
    data.settings = { ...data.settings, ...patch };
    saveData(); pushState();
    return data.settings;
  });
  ipcMain.handle('library:rename', async (_e, { id, title }) => {
    const item = findItem(id);
    if (!item) return { ok: false, message: 'Nie znaleziono pliku.' };
    const clean = logic.sanitizeFilename(title);
    const taken = (await fsp.readdir(libraryDir()).catch(() => [])).filter(f => f !== item.fileName);
    const newName = logic.uniqueName(clean, item.ext, taken);
    const newPath = path.join(libraryDir(), newName);
    await fsp.rename(item.file, newPath);
    item.title = clean; item.fileName = newName; item.file = newPath;
    saveData(); pushState();
    return { ok: true, message: 'Zmieniono nazwę.' };
  });
  ipcMain.handle('library:delete', async (_e, ids) => {
    const items = ids.map(findItem).filter(Boolean);
    if (!items.length) return { ok: false, message: 'Nic nie zaznaczono.' };
    const r = await dialog.showMessageBox(win, {
      type: 'warning', buttons: ['Usuń', 'Anuluj'], defaultId: 1, cancelId: 1,
      message: items.length === 1 ? `Usunąć „${items[0].title}”?` : `Usunąć ${items.length} plików?`,
      detail: 'Pliki trafią do Kosza systemowego (jeśli to możliwe) i znikną z biblioteki VideoSaver.',
    });
    if (r.response !== 0) return { ok: false, message: 'Anulowano usuwanie.' };
    for (const item of items) {
      try { await shell.trashItem(item.file); }
      catch { await fsp.rm(item.file, { force: true }).catch(() => {}); }
      if (item.thumb) await fsp.rm(path.join(thumbsDir(), item.thumb), { force: true }).catch(() => {});
    }
    const idSet = new Set(items.map(i => i.id));
    data.library = data.library.filter(i => !idSet.has(i.id));
    saveData(); pushState();
    return { ok: true, message: `Usunięto ${items.length} ${items.length === 1 ? 'plik' : 'plików'}.` };
  });
  ipcMain.handle('library:export', (_e, ids) => exportItems(ids, false));
  ipcMain.handle('library:exportAs', (_e, ids) => exportItems(ids, true));
  ipcMain.handle('library:reveal', (_e, id) => {
    const item = findItem(id);
    if (item && item.exportedTo && fs.existsSync(item.exportedTo)) shell.showItemInFolder(item.exportedTo);
    else if (item) shell.showItemInFolder(item.file);
    return { ok: true };
  });
  ipcMain.handle('library:openExternal', async (_e, id) => {
    const item = findItem(id);
    if (!item) return { ok: false, message: 'Nie znaleziono pliku.' };
    const err = await shell.openPath(item.file);
    return err ? { ok: false, message: err } : { ok: true, message: 'Otwarto w domyślnym odtwarzaczu.' };
  });
  ipcMain.handle('library:position', (_e, { id, position }) => {
    const item = findItem(id);
    if (item) { item.position = Math.max(0, position || 0); saveData(); }
    return { ok: true };
  });
  ipcMain.handle('history:clearFailed', () => {
    data.history = data.history.filter(h => h.status === 'done');
    saveData(); pushState();
    return { ok: true, message: 'Wyczyszczono nieudane pobrania z historii.' };
  });
  ipcMain.handle('storage:clearAll', async () => {
    const r = await dialog.showMessageBox(win, {
      type: 'warning', buttons: ['Usuń wszystko', 'Anuluj'], defaultId: 1, cancelId: 1,
      message: 'Usunąć całą prywatną bibliotekę?',
      detail: 'Wszystkie pliki z biblioteki VideoSaver trafią do Kosza. Wyeksportowane kopie zostaną.',
    });
    if (r.response !== 0) return { ok: false, message: 'Anulowano.' };
    for (const item of data.library) {
      try { await shell.trashItem(item.file); } catch { await fsp.rm(item.file, { force: true }).catch(() => {}); }
    }
    data.library = [];
    await fsp.rm(thumbsDir(), { recursive: true, force: true }).catch(() => {});
    saveData(); pushState();
    return { ok: true, message: 'Biblioteka została wyczyszczona.' };
  });
  ipcMain.handle('open:external', (_e, url) => {
    if (/^https:\/\//.test(String(url))) shell.openExternal(url);
    return { ok: true };
  });
}

// ---------- okno i menu ----------
function buildMenu() {
  const template = [
    {
      label: APP_NAME,
      submenu: [
        { label: 'O VideoSaver', click: () => win && win.webContents.send('navigate', 'more') },
        { type: 'separator' },
        { role: 'hide', label: 'Ukryj VideoSaver' },
        { role: 'hideOthers', label: 'Ukryj inne' },
        { role: 'unhide', label: 'Pokaż wszystkie' },
        { type: 'separator' },
        { role: 'quit', label: 'Zakończ VideoSaver' },
      ],
    },
    {
      label: 'Edycja',
      submenu: [
        { role: 'undo', label: 'Cofnij' }, { role: 'redo', label: 'Ponów' },
        { type: 'separator' },
        { role: 'cut', label: 'Wytnij' }, { role: 'copy', label: 'Kopiuj' },
        { role: 'paste', label: 'Wklej' }, { role: 'selectAll', label: 'Zaznacz wszystko' },
      ],
    },
    {
      label: 'Widok',
      submenu: [
        { label: 'Strona główna', accelerator: 'CmdOrCtrl+1', click: () => win && win.webContents.send('navigate', 'home') },
        { label: 'Pobrane', accelerator: 'CmdOrCtrl+2', click: () => win && win.webContents.send('navigate', 'library') },
        { label: 'Więcej', accelerator: 'CmdOrCtrl+3', click: () => win && win.webContents.send('navigate', 'more') },
        { type: 'separator' },
        { role: 'togglefullscreen', label: 'Pełny ekran' },
      ],
    },
    {
      label: 'Okno',
      submenu: [
        { role: 'minimize', label: 'Minimalizuj' },
        { role: 'zoom', label: 'Powiększ' },
        { role: 'close', label: 'Zamknij okno' },
      ],
    },
  ];
  Menu.setApplicationMenu(Menu.buildFromTemplate(template));
}

function createWindow() {
  win = new BrowserWindow({
    width: 1100, height: 720, minWidth: 860, minHeight: 600,
    title: APP_NAME, backgroundColor: '#0b0b10',
    icon: path.join(__dirname, '..', 'assets', 'icon-512.png'),
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true, nodeIntegration: false, sandbox: true,
    },
  });
  if (data.windowBounds && data.windowBounds.width >= 860 && data.windowBounds.height >= 600) {
    win.setBounds(data.windowBounds);
  }
  let boundsTimer = null;
  const saveBounds = () => {
    clearTimeout(boundsTimer);
    boundsTimer = setTimeout(() => {
      if (win && !win.isDestroyed() && !win.isFullScreen()) {
        data.windowBounds = win.getBounds();
        saveData();
      }
    }, 400);
  };
  win.on('resize', saveBounds);
  win.on('move', saveBounds);
  win.loadFile(path.join(__dirname, 'renderer', 'index.html'));
  win.on('closed', () => { win = null; });
  if (process.env.VIDEOSAVER_SMOKE === '1') {
    win.webContents.once('did-finish-load', () => {
      setTimeout(async () => {
        if (process.env.VIDEOSAVER_SHOT) {
          const img = await win.webContents.capturePage();
          fs.writeFileSync(process.env.VIDEOSAVER_SHOT, img.toPNG());
        }
        console.log('SMOKE_OK'); app.quit();
      }, 1500);
    });
  }
}

app.whenReady().then(async () => {
  await fsp.mkdir(libraryDir(), { recursive: true }).catch(() => {});
  await fsp.mkdir(thumbsDir(), { recursive: true }).catch(() => {});
  loadData();
  registerIpc();
  buildMenu();
  if (process.platform === 'darwin' && app.dock) {
    try { app.dock.setIcon(nativeImage.createFromPath(path.join(__dirname, '..', 'assets', 'icon-512.png'))); } catch { /* ikona z paczki */ }
  }
  createWindow();
  engineVersion().then(() => {
    if (data.settings.autoUpdateEngine) updateEngine(false);
  });
  app.on('activate', () => { if (BrowserWindow.getAllWindows().length === 0) createWindow(); });
});

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit();
});
app.on('before-quit', () => { saveDataNow(); });
