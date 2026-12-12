'use strict';
// Czysta logika VideoSaver (bez Electrona) — testowana w tests/logic.test.js.

const PLATFORMS = [
  { id: 'youtube', label: 'YouTube', hosts: ['youtube.com', 'youtu.be', 'music.youtube.com', 'm.youtube.com'] },
  { id: 'tiktok', label: 'TikTok', hosts: ['tiktok.com', 'vm.tiktok.com', 'vt.tiktok.com'] },
  { id: 'instagram', label: 'Instagram', hosts: ['instagram.com'] },
  { id: 'x', label: 'X', hosts: ['x.com', 'twitter.com'] },
  { id: 'facebook', label: 'Facebook', hosts: ['facebook.com', 'fb.watch', 'm.facebook.com'] },
  { id: 'vimeo', label: 'Vimeo', hosts: ['vimeo.com', 'player.vimeo.com'] },
];

const DIRECT_EXTS = ['mp4', 'webm', 'mov', 'mkv', 'm4v', 'avi', 'mp3', 'm4a', 'aac', 'ogg', 'opus', 'wav', 'flac'];
const AUDIO_EXTS = ['mp3', 'm4a', 'aac', 'ogg', 'opus', 'wav', 'flac'];
const VIDEO_EXTS = ['mp4', 'webm', 'mov', 'mkv', 'm4v', 'avi', 'ts'];

function parseUrl(raw) {
  if (!raw || typeof raw !== 'string') return null;
  const text = raw.trim();
  // Wyciągnij pierwszy URL z wklejonego tekstu (np. z udostępniania).
  const match = text.match(/https?:\/\/[^\s<>"')]+/i);
  const candidate = match ? match[0] : text;
  try {
    const u = new URL(candidate);
    if (u.protocol !== 'http:' && u.protocol !== 'https:') return null;
    return u;
  } catch { return null; }
}

function extOf(pathname) {
  const m = String(pathname || '').toLowerCase().match(/\.([a-z0-9]{2,5})$/);
  return m ? m[1] : '';
}

function detectPlatform(raw) {
  const u = parseUrl(raw);
  if (!u) return { id: 'unknown', label: 'Nie rozpoznano', url: null };
  const host = u.hostname.toLowerCase().replace(/^www\./, '');
  for (const p of PLATFORMS) {
    if (p.hosts.some(h => host === h || host.endsWith('.' + h))) {
      return { id: p.id, label: p.label, url: u.toString() };
    }
  }
  const ext = extOf(u.pathname);
  if (DIRECT_EXTS.includes(ext)) return { id: 'direct', label: 'Bezpośredni plik', url: u.toString(), ext };
  return { id: 'other', label: 'Inna strona', url: u.toString() };
}

function isDirectFile(raw) { return detectPlatform(raw).id === 'direct'; }
function isAudioExt(ext) { return AUDIO_EXTS.includes(String(ext || '').toLowerCase()); }
function isVideoExt(ext) { return VIDEO_EXTS.includes(String(ext || '').toLowerCase()); }

function sanitizeFilename(name, fallback = 'film') {
  let s = String(name || '')
    .normalize('NFC')
    .replace(/[\/\\:*?"<>|\u0000-\u001f]/g, ' ')
    .replace(/\s+/g, ' ')
    .replace(/^\.+/, '')
    .trim();
  if (s.length > 140) s = s.slice(0, 140).trim();
  if (!s) s = fallback;
  return s;
}

function uniqueName(base, ext, taken) {
  const cleanExt = ext ? '.' + String(ext).replace(/^\./, '').toLowerCase() : '';
  let candidate = base + cleanExt;
  let i = 2;
  const set = new Set([...taken].map(x => String(x).toLowerCase()));
  while (set.has(candidate.toLowerCase())) {
    candidate = `${base} (${i})${cleanExt}`;
    i += 1;
  }
  return candidate;
}

// Selektor formatów yt-dlp — ten sam co w wersji Android.
function formatSelector(format, quality, dataSaver) {
  if (format === 'mp3') return 'bestaudio/best';
  let h = null;
  if (quality && quality !== 'best') {
    const n = parseInt(String(quality), 10);
    if (Number.isFinite(n) && n > 0) h = n;
  }
  if (dataSaver) h = h ? Math.min(h, 480) : 480;
  if (!h) return 'bestvideo[ext=mp4]+bestaudio[ext=m4a]/best[ext=mp4]/best';
  return `bestvideo[height<=${h}][ext=mp4]+bestaudio[ext=m4a]/best[height<=${h}][ext=mp4]/best[height<=${h}]/best`;
}

// Parsowanie linii postępu yt-dlp:
// [download]  42.3% of  10.50MiB at    2.34MiB/s ETA 00:03
// [download] 100% of 10.50MiB in 00:00:04 at 2.50MiB/s
function parseProgressLine(line) {
  if (!line || !line.includes('[download]')) return null;
  const pct = line.match(/(\d+(?:\.\d+)?)%/);
  if (!pct) return null;
  const speed = line.match(/at\s+([\d.]+)\s*(KiB|MiB|GiB|B)\/s/);
  const eta = line.match(/ETA\s+(\d+):(\d{2})(?::(\d{2}))?/);
  const size = line.match(/of\s+~?\s*([\d.]+)\s*(KiB|MiB|GiB|B)\b/);
  const toBytes = (v, unit) => {
    const mult = { B: 1, KiB: 1024, MiB: 1024 ** 2, GiB: 1024 ** 3 }[unit] || 1;
    return parseFloat(v) * mult;
  };
  return {
    percent: Math.min(100, parseFloat(pct[1])),
    speedBps: speed ? toBytes(speed[1], speed[2]) : null,
    etaSec: eta ? (eta[3] !== undefined
      ? parseInt(eta[1], 10) * 3600 + parseInt(eta[2], 10) * 60 + parseInt(eta[3], 10)
      : parseInt(eta[1], 10) * 60 + parseInt(eta[2], 10)) : null,
    totalBytes: size ? toBytes(size[1], size[2]) : null,
  };
}

function friendlyError(raw) {
  const s = String(raw || '');
  const low = s.toLowerCase();
  if (/private video|this video is private/.test(low)) return 'Ten film jest prywatny — nie da się go pobrać.';
  if (/sign in to confirm your age|age-restricted|inappropriate for some users/.test(low)) return 'Film ma ograniczenie wiekowe i wymaga zalogowania — VideoSaver nie omija takich zabezpieczeń.';
  if (/login required|please log in|sign in|cookies/.test(low)) return 'Platforma wymaga zalogowania dla tego materiału — VideoSaver nie loguje się na Twoje konto.';
  if (/video unavailable|not available|has been removed|404/.test(low)) return 'Materiał jest niedostępny (usunięty albo zły link).';
  if (/403|forbidden/.test(low)) return 'Platforma chwilowo blokuje pobieranie (403). Spróbuj zaktualizować silnik pobierania w zakładce Więcej.';
  if (/429|too many requests|rate.?limit/.test(low)) return 'Platforma ograniczyła liczbę zapytań (429). Odczekaj chwilę i spróbuj ponownie.';
  if (/getaddrinfo|enotfound|network|timed out|timeout|connection|econnreset|ssl/.test(low)) return 'Problem z połączeniem sieciowym. Sprawdź internet i spróbuj ponownie.';
  if (/unsupported url|no video formats|unable to extract/.test(low)) return 'Nie udało się znaleźć filmu pod tym linkiem. Sprawdź, czy link prowadzi bezpośrednio do materiału.';
  if (/ffmpeg/.test(low)) return 'Błąd przetwarzania pliku (ffmpeg). Spróbuj innej jakości albo formatu MP4.';
  const last = s.trim().split('\n').filter(Boolean).pop() || 'Nieznany błąd pobierania.';
  return 'Pobieranie nie powiodło się: ' + last.replace(/^ERROR:\s*/i, '').slice(0, 240);
}

function formatBytes(bytes) {
  if (!Number.isFinite(bytes) || bytes < 0) return '—';
  if (bytes < 1024) return `${bytes} B`;
  const units = ['KB', 'MB', 'GB', 'TB'];
  let v = bytes / 1024; let i = 0;
  while (v >= 1024 && i < units.length - 1) { v /= 1024; i += 1; }
  const num = v >= 100 ? v.toFixed(0) : v.toFixed(1).replace(/\.0$/, '').replace('.', ',');
  return `${num} ${units[i]}`;
}

function formatDuration(sec) {
  if (!Number.isFinite(sec) || sec < 0) return '—';
  const s = Math.round(sec);
  const h = Math.floor(s / 3600); const m = Math.floor((s % 3600) / 60); const r = s % 60;
  const mm = h > 0 ? String(m).padStart(2, '0') : String(m);
  return `${h > 0 ? h + ':' : ''}${mm}:${String(r).padStart(2, '0')}`;
}

function formatSpeed(bps) {
  if (!Number.isFinite(bps) || bps <= 0) return '';
  return formatBytes(bps) + '/s';
}

function formatEta(sec) {
  if (!Number.isFinite(sec) || sec < 0) return '';
  if (sec < 60) return `${Math.ceil(sec)} s`;
  return formatDuration(sec);
}

function filterLibrary(items, filter, query) {
  const q = String(query || '').trim().toLowerCase();
  let out = [...(items || [])];
  if (filter === 'video') out = out.filter(i => i.kind === 'video');
  else if (filter === 'audio') out = out.filter(i => i.kind === 'audio');
  else if (filter === 'recent') {
    const cutoff = Date.now() - 7 * 24 * 3600 * 1000;
    out = out.filter(i => i.addedAt >= cutoff);
  }
  if (q) out = out.filter(i => (i.title + ' ' + (i.source || '')).toLowerCase().includes(q));
  return out;
}

function sortLibrary(items, sort) {
  const out = [...(items || [])];
  switch (sort) {
    case 'oldest': out.sort((a, b) => a.addedAt - b.addedAt); break;
    case 'largest': out.sort((a, b) => (b.size || 0) - (a.size || 0)); break;
    case 'alpha': out.sort((a, b) => a.title.localeCompare(b.title, 'pl')); break;
    default: out.sort((a, b) => b.addedAt - a.addedAt);
  }
  return out;
}

// Ile pozycji biblioteki jest nowych względem znanych ID (podświetlenie „Pobrane").
function newLibraryCount(knownIds, items) {
  const known = new Set(knownIds || []);
  return (items || []).filter(i => i && i.id && !known.has(i.id)).length;
}

function compareVersions(a, b) {
  const pa = String(a || '').split(/[.\-]/).map(x => parseInt(x, 10) || 0);
  const pb = String(b || '').split(/[.\-]/).map(x => parseInt(x, 10) || 0);
  const len = Math.max(pa.length, pb.length);
  for (let i = 0; i < len; i += 1) {
    if ((pa[i] || 0) !== (pb[i] || 0)) return (pa[i] || 0) < (pb[i] || 0) ? -1 : 1;
  }
  return 0;
}

module.exports = {
  PLATFORMS, DIRECT_EXTS, AUDIO_EXTS, VIDEO_EXTS,
  parseUrl, extOf, detectPlatform, isDirectFile, isAudioExt, isVideoExt,
  sanitizeFilename, uniqueName, formatSelector, newLibraryCount,
  parseProgressLine, friendlyError, formatBytes, formatDuration,
  formatSpeed, formatEta, filterLibrary, sortLibrary, compareVersions,
};
