'use strict';
const api = window.videosaver;
const $ = sel => document.querySelector(sel);
const $$ = sel => [...document.querySelectorAll(sel)];

let state = null;
let currentFormat = 'mp4';
let filter = 'all';
let selected = new Set();
let lastClickedId = null;
let playerItem = null;
let currentPage = 'home';
let knownLibraryIds = null; // null = stan początkowy, nie liczymy jako nowe
let newDownloadCount = 0;

function formatBytes(b) {
  if (!Number.isFinite(b) || b < 0) return '—';
  if (b < 1024) return b + ' B';
  const u = ['KB', 'MB', 'GB', 'TB']; let v = b / 1024; let i = 0;
  while (v >= 1024 && i < u.length - 1) { v /= 1024; i += 1; }
  return (v >= 100 ? v.toFixed(0) : v.toFixed(1).replace(/\.0$/, '').replace('.', ',')) + ' ' + u[i];
}
function formatDuration(sec) {
  if (!Number.isFinite(sec) || sec < 0) return '—';
  const s = Math.round(sec); const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60); const r = s % 60;
  return (h ? h + ':' + String(m).padStart(2, '0') : m) + ':' + String(r).padStart(2, '0');
}
function esc(s) {
  return String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}
function fileUrl(p) { return 'file://' + p.split('/').map(encodeURIComponent).join('/'); }
let toastTimer = null;
function toast(msg) {
  const t = $('#toast'); t.textContent = msg; t.classList.remove('hidden');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => t.classList.add('hidden'), 4200);
}

// ---------- nawigacja ----------
function showPage(page) {
  currentPage = page;
  $$('.page').forEach(p => p.classList.toggle('active', p.id === 'page-' + page));
  $$('.nav-btn').forEach(b => b.classList.toggle('active', b.dataset.page === page));
  if (page === 'library') { newDownloadCount = 0; renderNewBadge(); }
}
function renderNewBadge() {
  const badge = $('#lib-new-badge');
  const btn = $('#nav-library');
  badge.textContent = newDownloadCount > 0 ? String(newDownloadCount) : '';
  badge.classList.toggle('hidden', newDownloadCount === 0);
  btn.classList.toggle('has-new', newDownloadCount > 0);
}
$$('.nav-btn').forEach(b => b.addEventListener('click', () => showPage(b.dataset.page)));
api.onNavigate(showPage);
$('#empty-go-home').addEventListener('click', () => showPage('home'));

// ---------- strona główna ----------
const PLATFORM_CHIPS = [['YT', 'YouTube'], ['TT', 'TikTok'], ['IG', 'Instagram'], ['X', 'X'], ['FB', 'Facebook'], ['VM', 'Vimeo']];
$('#platform-chips').innerHTML = PLATFORM_CHIPS
  .map(([a, n]) => `<span class="chip"><span class="dot">${a}</span>${n}</span>`).join('');

const QUALITY_OPTIONS = ['best', '2160', '1440', '1080', '720', '480', '360', '240'];
function qualityLabel(q) { return q === 'best' ? 'Najlepsza' : q + 'p'; }
function fillQuality(select, values, current) {
  select.innerHTML = values.map(q =>
    `<option value="${q}" ${String(q) === String(current) ? 'selected' : ''}>${qualityLabel(q)}</option>`).join('');
}
fillQuality($('#quality-select'), QUALITY_OPTIONS, 'best');
fillQuality($('#set-quality'), QUALITY_OPTIONS, 'best');

function setFormat(fmt) {
  currentFormat = fmt;
  $$('#format-seg .seg-btn').forEach(b => b.classList.toggle('active', b.dataset.format === fmt));
  $('#quality-select').disabled = fmt === 'mp3';
}
$$('#format-seg .seg-btn').forEach(b => b.addEventListener('click', () => setFormat(b.dataset.format)));

let detectTimer = null;
$('#url-input').addEventListener('input', () => {
  clearTimeout(detectTimer);
  detectTimer = setTimeout(async () => {
    const v = $('#url-input').value.trim();
    if (!v) { $('#detected').textContent = ''; return; }
    const d = await api.detect(v);
    $('#detected').textContent = d.url ? 'Rozpoznano: ' + d.label : 'To nie wygląda na poprawny link.';
  }, 250);
});
$('#url-input').addEventListener('keydown', e => {
  if (e.key === 'Enter') { e.preventDefault(); startDownload(); }
});
$('#paste-btn').addEventListener('click', async () => {
  const text = await api.readClipboard();
  if (text) { $('#url-input').value = text.trim(); $('#url-input').dispatchEvent(new Event('input')); }
  else toast('Schowek jest pusty.');
});

async function startDownload() {
  const url = $('#url-input').value.trim();
  if (!url) { toast('Najpierw wklej link.'); return; }
  const r = await api.addDownload({
    url, format: currentFormat, quality: $('#quality-select').value,
  });
  if (!r.ok) { toast(r.error); return; }
  toast('Dodano do kolejki pobierania.');
  $('#url-input').value = '';
  $('#detected').textContent = '';
}
$('#download-btn').addEventListener('click', startDownload);

// Przeciągnij-i-upuść: tylko link (pliki z dysku nie są importowane).
const dropCard = $('#drop-card');
['dragenter', 'dragover'].forEach(ev => document.addEventListener(ev, e => {
  e.preventDefault(); dropCard.classList.add('dragover');
}));
['dragleave', 'drop'].forEach(ev => document.addEventListener(ev, e => {
  e.preventDefault(); dropCard.classList.remove('dragover');
}));
document.addEventListener('drop', e => {
  if (e.dataTransfer.files && e.dataTransfer.files.length) {
    toast('Plików z dysku nie importujemy — wklej albo przeciągnij link do filmu.');
    return;
  }
  const text = e.dataTransfer.getData('text/uri-list') || e.dataTransfer.getData('text/plain');
  if (text) {
    showPage('home');
    $('#url-input').value = text.trim().split('\n')[0];
    $('#url-input').dispatchEvent(new Event('input'));
  }
});

// Cmd+V poza polem tekstowym wkleja link.
document.addEventListener('paste', e => {
  if (['INPUT', 'TEXTAREA', 'SELECT'].includes(document.activeElement.tagName)) return;
  const text = (e.clipboardData || window.clipboardData).getData('text');
  if (text && /https?:\/\//.test(text)) {
    showPage('home');
    $('#url-input').value = text.trim();
    $('#url-input').dispatchEvent(new Event('input'));
  }
});

// ---------- zadania ----------
function renderJobs() {
  const jobs = state.jobs || [];
  if (!jobs.length) {
    $('#jobs').innerHTML = '<p class="muted">Brak aktywnych pobierań. Kolejka działa w tle także po przełączeniu zakładki.</p>';
    return;
  }
  $('#jobs').innerHTML = jobs.map(j => {
    const statusLabel = { queued: 'W kolejce', downloading: 'Pobieranie…', done: 'Gotowe ✓', error: 'Błąd', cancelled: 'Anulowano' }[j.status] || j.status;
    const meta = [j.format.toUpperCase(), j.format === 'mp4' ? qualityLabel(j.quality) : null,
      j.speedBps ? formatBytes(j.speedBps) + '/s' : null,
      j.etaSec ? 'pozostało ok. ' + formatDuration(j.etaSec) : null].filter(Boolean).join(' • ');
    return `<div class="job">
      <div class="job-head"><span class="job-title">${esc(j.title)}</span>
      ${['queued', 'downloading'].includes(j.status)
        ? `<button class="btn small ghost" data-cancel="${j.id}">Anuluj</button>`
        : `<span class="muted">${statusLabel}</span>`}</div>
      <div class="job-meta">${statusLabel} • ${Math.round(j.percent || 0)}% ${meta ? '• ' + meta : ''}</div>
      ${j.error ? `<div class="job-error">${esc(j.error)}</div>` : ''}
      <div class="progress"><div style="width:${Math.min(100, j.percent || 0)}%"></div></div>
    </div>`;
  }).join('');
  $$('#jobs [data-cancel]').forEach(b => b.addEventListener('click', () => api.cancelDownload(b.dataset.cancel)));
}

// ---------- biblioteka ----------
$$('#filter-seg .seg-btn').forEach(b => b.addEventListener('click', () => {
  filter = b.dataset.filter;
  $$('#filter-seg .seg-btn').forEach(x => x.classList.toggle('active', x === b));
  renderLibrary();
}));
$('#search').addEventListener('input', renderLibrary);
$('#sort-select').addEventListener('change', async e => {
  await api.setSettings({ sort: e.target.value });
});

function visibleItems() {
  const q = $('#search').value.trim().toLowerCase();
  let items = [...state.library];
  if (filter === 'video') items = items.filter(i => i.kind === 'video');
  else if (filter === 'audio') items = items.filter(i => i.kind === 'audio');
  else if (filter === 'recent') items = items.filter(i => i.addedAt >= Date.now() - 7 * 864e5);
  if (q) items = items.filter(i => (i.title + ' ' + (i.source || '')).toLowerCase().includes(q));
  const sort = state.settings.sort || 'newest';
  if (sort === 'oldest') items.sort((a, b) => a.addedAt - b.addedAt);
  else if (sort === 'largest') items.sort((a, b) => b.size - a.size);
  else if (sort === 'alpha') items.sort((a, b) => a.title.localeCompare(b.title, 'pl'));
  else items.sort((a, b) => b.addedAt - a.addedAt);
  return items;
}

function renderLibrary() {
  if (!state) return;
  const items = visibleItems();
  $('#lib-count').textContent = state.library.length || '';
  $('#lib-summary').textContent = state.library.length
    ? `${state.library.length} plików • ${formatBytes(state.storage.totalSize)} w prywatnej bibliotece` : '';
  $('#library-empty').classList.toggle('hidden', state.library.length > 0);
  $('#library-grid').innerHTML = items.map(item => {
    const date = new Date(item.addedAt).toLocaleDateString('pl-PL');
    const meta = [item.ext.toUpperCase(), formatBytes(item.size),
      item.duration ? formatDuration(item.duration) : null, date, item.source].filter(Boolean).join(' • ');
    const thumb = item.thumbPath
      ? `<img class="lib-thumb" src="${fileUrl(item.thumbPath)}" alt="">`
      : `<div class="lib-thumb-placeholder">${item.kind === 'audio' ? '♪' : '▶'}</div>`;
    return `<div class="lib-card ${selected.has(item.id) ? 'selected' : ''}" data-id="${item.id}">
      <div class="lib-check">${selected.has(item.id) ? '✓' : ''}</div>
      ${thumb}
      <div class="lib-body">
        <div class="lib-title">${esc(item.title)}</div>
        <div class="lib-meta">${esc(meta)}${item.exportedTo ? '<br>Wyeksportowano ✓' : ''}</div>
        <div class="lib-actions">
          <button class="btn" data-act="play">▶ Odtwórz</button>
          <button class="btn" data-act="export">Eksportuj</button>
          <button class="btn" data-act="rename">Nazwa</button>
          <button class="btn" data-act="reveal">Finder</button>
          <button class="btn" data-act="delete">Usuń</button>
        </div>
      </div>
    </div>`;
  }).join('');
  $$('#library-grid .lib-card').forEach(card => {
    const id = card.dataset.id;
    card.addEventListener('click', e => {
      if (e.target.closest('[data-act]')) return;
      const itemsNow = visibleItems();
      if (e.shiftKey && lastClickedId) {
        const a = itemsNow.findIndex(i => i.id === lastClickedId);
        const b = itemsNow.findIndex(i => i.id === id);
        if (a >= 0 && b >= 0) {
          itemsNow.slice(Math.min(a, b), Math.max(a, b) + 1).forEach(i => selected.add(i.id));
        }
      } else if (e.metaKey || e.ctrlKey || selected.size > 0) {
        selected.has(id) ? selected.delete(id) : selected.add(id);
      } else {
        selected = new Set([id]);
      }
      lastClickedId = id;
      renderLibrary();
    });
    card.addEventListener('dblclick', e => {
      if (!e.target.closest('[data-act]')) openPlayer(id);
    });
    card.querySelectorAll('[data-act]').forEach(btn => btn.addEventListener('click', async () => {
      const act = btn.dataset.act;
      const item = state.library.find(i => i.id === id);
      if (act === 'play') openPlayer(id);
      else if (act === 'export') toast((await api.exportItems([id])).message);
      else if (act === 'reveal') api.reveal(id);
      else if (act === 'delete') { const r = await api.deleteItems([id]); selected.delete(id); toast(r.message); }
      else if (act === 'rename') {
        const name = prompt('Nowa nazwa:', item.title);
        if (name && name.trim()) toast((await api.rename(id, name.trim())).message);
      }
    }));
  });
  const bar = $('#selection-bar');
  bar.classList.toggle('hidden', selected.size === 0);
  $('#selection-info').textContent = `Zaznaczono: ${selected.size}`;
}
$('#sel-clear').addEventListener('click', () => { selected.clear(); renderLibrary(); });
$('#sel-export').addEventListener('click', async () => toast((await api.exportItems([...selected])).message));
$('#sel-export-as').addEventListener('click', async () => toast((await api.exportAs([...selected])).message));
$('#sel-delete').addEventListener('click', async () => {
  const r = await api.deleteItems([...selected]);
  if (r.ok) selected.clear();
  toast(r.message);
});

// ---------- odtwarzacz ----------
function openPlayer(id) {
  const item = state.library.find(i => i.id === id);
  if (!item) return;
  playerItem = item;
  $('#player-overlay').classList.remove('hidden');
  $('#player-title').textContent = item.title;
  $('#player-error').classList.add('hidden');
  const video = $('#player-video'); const audio = $('#player-audio'); const cover = $('#player-cover');
  video.pause(); audio.pause();
  video.removeAttribute('src'); audio.removeAttribute('src');
  const media = item.kind === 'audio' ? audio : video;
  video.classList.toggle('hidden', item.kind === 'audio');
  audio.classList.toggle('hidden', item.kind !== 'audio');
  cover.classList.toggle('hidden', !(item.kind === 'audio' && item.thumbPath));
  if (item.thumbPath) cover.src = fileUrl(item.thumbPath);
  media.src = fileUrl(item.file);
  media.playbackRate = parseFloat($('#player-speed').value);
  media.addEventListener('loadedmetadata', () => {
    if (item.position > 5 && item.position < media.duration - 5) media.currentTime = item.position;
  }, { once: true });
  media.addEventListener('error', () => $('#player-error').classList.remove('hidden'), { once: true });
  media.play().catch(() => {});
}
function closePlayer() {
  const media = playerItem && playerItem.kind === 'audio' ? $('#player-audio') : $('#player-video');
  if (playerItem && media.currentTime) api.savePosition(playerItem.id, media.currentTime);
  media.pause(); media.removeAttribute('src'); media.load();
  $('#player-overlay').classList.add('hidden');
  playerItem = null;
}
$('#player-close').addEventListener('click', closePlayer);
$('#player-external').addEventListener('click', async () => {
  if (playerItem) toast((await api.openExternalPlayer(playerItem.id)).message);
});
$('#player-speed').addEventListener('change', e => {
  const rate = parseFloat(e.target.value);
  $('#player-video').playbackRate = rate;
  $('#player-audio').playbackRate = rate;
});
setInterval(() => {
  if (!playerItem) return;
  const media = playerItem.kind === 'audio' ? $('#player-audio') : $('#player-video');
  if (!media.paused && media.currentTime) api.savePosition(playerItem.id, media.currentTime);
}, 5000);
document.addEventListener('keydown', e => {
  if (e.key === 'Escape' && playerItem) closePlayer();
  if (e.code === 'Space' && playerItem &&
      !['INPUT', 'SELECT', 'TEXTAREA', 'BUTTON'].includes(document.activeElement.tagName)) {
    e.preventDefault();
    const media = playerItem.kind === 'audio' ? $('#player-audio') : $('#player-video');
    media.paused ? media.play() : media.pause();
  }
});

// ---------- więcej / ustawienia ----------
function bindSetting(id, key, isCheck) {
  $(id).addEventListener('change', async e => {
    await api.setSettings({ [key]: isCheck ? e.target.checked : e.target.value });
    if (key === 'defaultFormat') setFormat(e.target.value);
    toast('Zapisano ustawienie.');
  });
}
bindSetting('#set-format', 'defaultFormat');
bindSetting('#set-quality', 'defaultQuality');
bindSetting('#set-datasaver', 'dataSaver', true);
bindSetting('#set-notifications', 'notifications', true);
bindSetting('#set-autoupdate', 'autoUpdateEngine', true);
$('#engine-update-btn').addEventListener('click', async e => {
  e.target.disabled = true; e.target.textContent = 'Aktualizuję…';
  const r = await api.updateEngine();
  toast(r.message);
  e.target.disabled = false; e.target.textContent = 'Aktualizuj silnik pobierania';
});
$('#clear-failed-btn').addEventListener('click', async () => toast((await api.clearFailedHistory()).message));
$('#clear-all-btn').addEventListener('click', async () => toast((await api.clearAll()).message));

function renderMore() {
  const s = state.settings;
  $('#set-format').value = s.defaultFormat;
  $('#set-quality').value = s.defaultQuality;
  $('#set-datasaver').checked = !!s.dataSaver;
  $('#set-notifications').checked = !!s.notifications;
  $('#set-autoupdate').checked = !!s.autoUpdateEngine;
  $('#sort-select').value = s.sort || 'newest';
  $('#engine-version').textContent = `wersja ${state.engine.version} (${state.engine.status})  `;
  $('#storage-detail').textContent =
    `Prywatna biblioteka: ${state.storage.count} plików, ${formatBytes(state.storage.totalSize)}` +
    (state.storage.freeBytes ? ` • wolne miejsce na dysku: ${formatBytes(state.storage.freeBytes)}` : '');
  $('#history').innerHTML = state.history.length ? state.history.map(h => `
    <div class="history-row">
      <span>${esc(h.title)} <span class="muted small">${new Date(h.at).toLocaleString('pl-PL')}</span>
      ${h.error ? `<div class="job-error small">${esc(h.error)}</div>` : ''}</span>
      <span class="${h.status === 'done' ? 'hist-ok' : 'hist-err'}">${h.status === 'done' ? 'Pobrano ✓' : h.status === 'cancelled' ? 'Anulowano' : 'Błąd'}</span>
    </div>`).join('') : '<p class="muted">Brak historii pobierania.</p>';
  $('#about').innerHTML = `
    <p><strong>VideoSaver ${esc(state.versions.app)}</strong> — prywatna biblioteka filmów dla macOS (${state.versions.arch === 'arm64' ? 'Apple Silicon' : 'Intel'}, paczka uniwersalna). Wersja tylko do użytku osobistego, poza App Store.</p>
    <p>Silnik pobierania: yt-dlp ${esc(state.engine.version)} (licencja Unlicense) oraz ffmpeg (LGPL/GPL zależnie od komponentów buildu; binarka statyczna z projektu ffmpeg-static). Interfejs: Electron ${esc(state.versions.electron)} (MIT).</p>
    <p>VideoSaver nie jest powiązany z YouTube, TikTokiem, Instagramem ani innymi platformami. Pobieraj tylko materiały, do których masz prawa.</p>`;
}

// ---------- stan ----------
function renderRecent() {
  const done = (state.history || []).filter(h => h.status === 'done').slice(0, 5);
  $('#recent-downloads').innerHTML = done.length ? done.map(h => `
    <div class="history-row">
      <span>${esc(h.title)} <span class="muted small">${new Date(h.at).toLocaleString('pl-PL')}</span></span>
      <span class="hist-ok">✓</span>
    </div>`).join('')
    : '<p class="muted">Jeszcze nic tu nie ma — pobrane filmy pojawią się na tej liście i w zakładce Pobrane.</p>';
}
function render() {
  if (!state) return;
  const ids = state.library.map(i => i.id);
  if (knownLibraryIds === null) {
    knownLibraryIds = new Set(ids);
  } else {
    const fresh = ids.filter(id => !knownLibraryIds.has(id)).length;
    if (fresh > 0 && currentPage !== 'library') {
      newDownloadCount += fresh;
      renderNewBadge();
    }
    knownLibraryIds = new Set(ids);
  }
  $('#storage-info').textContent = `Biblioteka: ${state.storage.count} plików • ${formatBytes(state.storage.totalSize)}`;
  $('#engine-info').textContent = `Silnik yt-dlp ${state.engine.version} (${state.engine.status})`;
  $('#engine-status').textContent = `Silnik pobierania: yt-dlp ${state.engine.version} (${state.engine.status})`;
  renderJobs();
  renderRecent();
  renderLibrary();
  renderMore();
}
api.onState(s => { state = s; render(); });
api.getState().then(s => {
  state = s;
  setFormat(s.settings.defaultFormat || 'mp4');
  fillQuality($('#quality-select'), QUALITY_OPTIONS, s.settings.defaultQuality || 'best');
  render();
});
