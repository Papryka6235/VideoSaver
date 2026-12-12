'use strict';
/* Pakowanie VideoSaver macOS (universal) na Linuksie:
   @electron/packager darwin arm64 + x64 -> @electron/universal -> jedna .app */
const path = require('path');
const fs = require('fs');
const packagerModule = require('@electron/packager');
const packager = packagerModule.packager || packagerModule.default || packagerModule;

const ROOT = path.join(__dirname, '..');
process.env.PATH = path.join(ROOT, 'tools', 'bin') + ':' + process.env.PATH; // llvm-lipo jako `lipo`

async function buildArch(arch) {
  const out = path.join(ROOT, 'dist', 'build-' + arch);
  fs.rmSync(out, { recursive: true, force: true });
  const paths = await packager({
    dir: ROOT,
    name: 'VideoSaver',
    platform: 'darwin',
    arch,
    out,
    overwrite: true,
    asar: true,
    prune: true,
    icon: path.join(ROOT, 'assets', 'icon.icns'),
    appBundleId: 'pl.antoni.videosaver.mac',
    appVersion: '1.0.1',
    buildVersion: '2',
    appCategoryType: 'public.app-category.entertainment',
    extraResource: [path.join(ROOT, 'staging', 'universal', 'bin')],
    ignore: [
      /^\/dist($|\/)/, /^\/bin($|\/)/, /^\/staging($|\/)/, /^\/tests($|\/)/,
      /^\/tools($|\/)/, /^\/node_modules($|\/)/, /^\/README\.md$/, /^\/NOTATKI.*\.md$/,
      /^\/\.git($|\/)/,
    ],
    osxSign: false,
    extendInfo: { LSMinimumSystemVersion: '10.15' },
  });
  return path.join(paths[0], 'VideoSaver.app');
}

(async () => {
  console.log('== packager darwin arm64 ==');
  const arm64App = await buildArch('arm64');
  console.log('== packager darwin x64 ==');
  const x64App = await buildArch('x64');
  const outApp = path.join(ROOT, 'dist', 'universal', 'VideoSaver.app');
  fs.rmSync(path.join(ROOT, 'dist', 'universal'), { recursive: true, force: true });
  fs.mkdirSync(path.join(ROOT, 'dist', 'universal'), { recursive: true });
  console.log('== makeUniversalApp ==');
  // @electron/universal odrzuca nie-darwin jedną bramką process.platform;
  // sama operacja (cp -R, lipo=llvm-lipo, asar, plist) działa na Linuksie.
  Object.defineProperty(process, 'platform', { value: 'darwin' });
  const { makeUniversalApp } = await import('@electron/universal');
  await makeUniversalApp({
    x64AppPath: x64App,
    arm64AppPath: arm64App,
    outAppPath: outApp,
    force: true,
    mergeASARs: true,
    // Binarki pomocnicze są identyczne w obu buildach (yt-dlp universal,
    // ffmpeg-arm64 + ffmpeg-x64 wybierane w runtime) — bez lipo.
    x64ArchFiles: '**/Contents/Resources/bin/*',
  });
  console.log('Universal app:', outApp);
})().catch(e => { console.error(e); process.exit(1); });
