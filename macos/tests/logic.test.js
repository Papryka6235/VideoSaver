'use strict';
const assert = require('assert');
const L = require('../src/logic');
let ok = 0; let fail = 0;
function t(name, fn) {
  try { fn(); ok += 1; } catch (e) { fail += 1; console.log('FAIL', name, '-', e.message); }
}

t('youtube watch', () => assert.strictEqual(L.detectPlatform('https://www.youtube.com/watch?v=abc').id, 'youtube'));
t('youtu.be', () => assert.strictEqual(L.detectPlatform('https://youtu.be/abc').id, 'youtube'));
t('tiktok vm', () => assert.strictEqual(L.detectPlatform('https://vm.tiktok.com/ZM123/').id, 'tiktok'));
t('instagram reel', () => assert.strictEqual(L.detectPlatform('https://www.instagram.com/reel/XYZ/').id, 'instagram'));
t('x', () => assert.strictEqual(L.detectPlatform('https://x.com/user/status/1').id, 'x'));
t('facebook fb.watch', () => assert.strictEqual(L.detectPlatform('https://fb.watch/abc/').id, 'facebook'));
t('vimeo', () => assert.strictEqual(L.detectPlatform('https://vimeo.com/123').id, 'vimeo'));
t('direct mp4', () => assert.strictEqual(L.detectPlatform('https://example.com/a/b.mp4?x=1').id, 'direct'));
t('direct mp3', () => assert.strictEqual(L.detectPlatform('https://example.com/song.mp3').ext, 'mp3'));
t('other', () => assert.strictEqual(L.detectPlatform('https://example.com/page').id, 'other'));
t('invalid', () => assert.strictEqual(L.detectPlatform('nie link').id, 'unknown'));
t('url from shared text', () => assert.strictEqual(
  L.detectPlatform('Zobacz to https://youtu.be/abc123 super').id, 'youtube'));
t('ftp rejected', () => assert.strictEqual(L.parseUrl('ftp://example.com/x.mp4'), null));

t('sanitize slashes', () => assert.strictEqual(L.sanitizeFilename('a/b\\c:d'), 'a b c d'));
t('sanitize empty', () => assert.strictEqual(L.sanitizeFilename('   '), 'film'));
t('sanitize long', () => assert.ok(L.sanitizeFilename('x'.repeat(300)).length <= 140));
t('sanitize polish kept', () => assert.strictEqual(L.sanitizeFilename('Zażółć gęślą jaźń'), 'Zażółć gęślą jaźń'));
t('unique name', () => assert.strictEqual(L.uniqueName('film', 'mp4', ['film.mp4', 'film (2).mp4']), 'film (3).mp4'));
t('unique free', () => assert.strictEqual(L.uniqueName('film', 'mp3', []), 'film.mp3'));

t('selector best', () => assert.strictEqual(L.formatSelector('mp4', 'best', false),
  'bestvideo[ext=mp4]+bestaudio[ext=m4a]/best[ext=mp4]/best'));
t('selector 720', () => assert.ok(L.formatSelector('mp4', '720', false).includes('height<=720')));
t('selector datasaver cap', () => assert.ok(L.formatSelector('mp4', '1080', true).includes('height<=480')));
t('selector datasaver best', () => assert.ok(L.formatSelector('mp4', 'best', true).includes('height<=480')));
t('selector mp3', () => assert.strictEqual(L.formatSelector('mp3', '720', false), 'bestaudio/best'));

t('progress parse', () => {
  const p = L.parseProgressLine('[download]  42.3% of  10.50MiB at    2.34MiB/s ETA 00:03');
  assert.strictEqual(p.percent, 42.3);
  assert.ok(Math.abs(p.speedBps - 2.34 * 1024 * 1024) < 1);
  assert.strictEqual(p.etaSec, 3);
  assert.ok(Math.abs(p.totalBytes - 10.5 * 1024 * 1024) < 1);
});
t('progress 100', () => assert.strictEqual(
  L.parseProgressLine('[download] 100% of 10.50MiB in 00:00:04 at 2.50MiB/s').percent, 100));
t('progress eta hms', () => assert.strictEqual(
  L.parseProgressLine('[download]  1.0% of 1.00GiB at 100.00KiB/s ETA 01:02:03').etaSec, 3723));
t('progress non-download', () => assert.strictEqual(L.parseProgressLine('[info] coś'), null));

t('error private', () => assert.ok(L.friendlyError('ERROR: Private video').includes('prywatny')));
t('error age', () => assert.ok(L.friendlyError('Sign in to confirm your age').includes('wiekowe')));
t('error 403', () => assert.ok(L.friendlyError('HTTP Error 403: Forbidden').includes('403')));
t('error network', () => assert.ok(L.friendlyError('getaddrinfo ENOTFOUND').includes('połączeniem')));
t('error fallback', () => assert.ok(L.friendlyError('ERROR: coś dziwnego').includes('coś dziwnego')));

t('bytes', () => assert.strictEqual(L.formatBytes(1536), '1,5 KB'));
t('bytes MB', () => assert.strictEqual(L.formatBytes(54 * 1024 * 1024), '54 MB'));
t('duration', () => assert.strictEqual(L.formatDuration(3723), '1:02:03'));
t('duration short', () => assert.strictEqual(L.formatDuration(65), '1:05'));
t('duration invalid', () => assert.strictEqual(L.formatDuration(null), '—'));

const items = [
  { id: '1', title: 'Beta', kind: 'video', size: 300, addedAt: 1000, source: 'YouTube' },
  { id: '2', title: 'Alfa', kind: 'audio', size: 100, addedAt: Date.now(), source: 'TikTok' },
  { id: '3', title: 'Gamma', kind: 'video', size: 200, addedAt: 2000, source: 'Vimeo' },
];
t('filter video', () => assert.strictEqual(L.filterLibrary(items, 'video', '').length, 2));
t('filter audio', () => assert.strictEqual(L.filterLibrary(items, 'audio', '').length, 1));
t('filter recent', () => assert.strictEqual(L.filterLibrary(items, 'recent', '').length, 1));
t('filter query', () => assert.strictEqual(L.filterLibrary(items, 'all', 'alf').length, 1));
t('sort alpha', () => assert.strictEqual(L.sortLibrary(items, 'alpha')[0].title, 'Alfa'));
t('sort largest', () => assert.strictEqual(L.sortLibrary(items, 'largest')[0].size, 300));
t('sort oldest', () => assert.strictEqual(L.sortLibrary(items, 'oldest')[0].id, '1'));
t('sort newest', () => assert.strictEqual(L.sortLibrary(items, 'newest')[0].id, '2'));

t('version compare newer', () => assert.strictEqual(L.compareVersions('2026.12.06', '2026.01.01'), 1));
t('version compare equal', () => assert.strictEqual(L.compareVersions('2026.12.06', '2026.12.06'), 0));
t('version compare older', () => assert.strictEqual(L.compareVersions('2025.11.12', '2026.12.06'), -1));

t('new count none known', () => assert.strictEqual(L.newLibraryCount([], items), 3));
t('new count some known', () => assert.strictEqual(L.newLibraryCount(['1', '3'], items), 1));
t('new count all known', () => assert.strictEqual(L.newLibraryCount(['1', '2', '3'], items), 0));
t('new count empty library', () => assert.strictEqual(L.newLibraryCount(['1'], []), 0));

console.log(`\nTesty logiki: ${ok} OK / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
