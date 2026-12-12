# VideoSaver macOS v1.0.1 — notatki techniczne

Projekt: `macos/`, bundle id `pl.antoni.videosaver.mac`,
wersja 1.0.1 (build 2), aktualizacja v1.0.0 z tym samym bundle id — dane i biblioteka użytkownika zostają. Jedna uniwersalna paczka:
`dist/VideoSaver-mac-universal.zip` (VideoSaver.app, Intel x64 + Apple Silicon arm64).
Nic nie opublikowano; wersja tylko dla Antoniego, poza App Store.

## Decyzje

- **Electron 32.3.3** (przypięty) — ostatnia linia wspierająca macOS 10.15 Catalina
  (Electron 33+ wymaga Big Sur 11+). `@electron/packager` 18.4.4,
  `@electron/universal` 2.0.3.
- **LSMinimumSystemVersion = 10.15** w Info.plist (extendInfo w packagerze).
  Cel: starszy Mac Antoniego (np. MacBook Pro 2013: Early kończy na Catalina 10.15,
  Late na Big Sur 11) oraz nowszy Mac — ta sama paczka.
- **Universal**: packager darwin arm64 + x64, scalenie `makeUniversalApp`
  (mergeASARs). `@electron/universal` ma bramkę `process.platform !== 'darwin'`;
  na Linuksie obchodzimy ją podmianą `process.platform` po zbudowaniu obu
  architektur — sama operacja (cp -R, lipo, asar, plist) działa na Linuksie,
  `lipo` zapewnia `llvm-lipo-23` (symlink `tools/bin/lipo`).
- **Binarki pomocnicze** w `Contents/Resources/bin/`, identyczne w obu buildach
  (reguła `x64ArchFiles: '**/Contents/Resources/bin/*'` pomija lipo):
  - `yt-dlp_macos` 2026.12.06 — oficjalny universal (x86_64+arm64),
    LC_VERSION_MIN_MACOSX 10.13; dokumentacja yt-dlp: wymaga macOS 10.15+.
  - `ffmpeg-x64` (ffmpeg-static b6.1.1) — minos **10.13** ✓ Catalina.
  - `ffmpeg-arm64` (ffmpeg-static b6.1.1) — minos **12.0**. Sprawdzono też
    b6.0, b5.0.1 i martin-riedl.de — wszystkie arm64 mają minos 12.0.
    Apple Silicon i tak startuje od Big Sur 11; praktycznie: na Apple Silicon
    z macOS 11 aplikacja się uruchomi, ale scalanie MP4/ekstrakcja MP3 przez
    ffmpeg zadziała dopiero od Monterey 12. Na Intelu pełna funkcja od Cataliny.
  - Wybór ffmpeg w runtime po `process.arch`; yt-dlp dostaje `--ffmpeg-location`.
- **Aktualizacja silnika**: przycisk + auto-sprawdzenie przy starcie (wyłączalne);
  najnowszy `yt-dlp_macos` z wydań GitHub trafia do folderu danych aplikacji
  i ma pierwszeństwo przed bundled; wersja widoczna w UI.
- **Podpis**: ad-hoc przez rcodesign 0.29.0 (apple-codesign, binarka linux) —
  głęboki podpis całego bundle'a (helpery, frameworki, binarki pomocnicze);
  zweryfikowano `print-signature-info`: `CodeSignatureFlags(ADHOC)`,
  identifier `pl.antoni.videosaver.mac`, obie architektury. Bez certyfikatu
  Apple i bez notaryzacji, więc pierwsze uruchomienie wymaga prawy przycisk →
  „Otwórz” (instrukcja w README). Podpis ad-hoc jest konieczny, żeby aplikacja
  w ogóle ruszyła na Apple Silicon.
- **Bezpieczeństwo**: contextIsolation, brak nodeIntegration, sandbox,
  preload z białą listą IPC, spawn z tablicą argumentów (bez shella),
  sanityzacja nazw plików, walidacja URL, CSP w rendererze.
- **Dane**: `~/Library/Application Support/VideoSaver/` (userData):
  `library/` (pliki), `thumbs/`, `bin/` (zaktualizowany yt-dlp), `data.json`
  (atomowy zapis: ustawienia, biblioteka, historia, rozmiar okna).
  Nic nie trafia do Zdjęć/Filmów/Pobranych automatycznie; eksport tylko na
  kliknięcie (Filmy/VideoSaver, Muzyka/VideoSaver albo „Eksportuj jako…”).
  Usuwanie przez Kosz systemowy (`shell.trashItem`).
- **Układ desktopowy, kompaktowy** (uwagi Antoniego: bez pustego miejsca,
  przeskalowane pod Maca): pasek boczny + treść; strona główna w dwóch
  kolumnach (lewa: link/platformy/format/jakość/akcje, prawa: pobierania +
  status silnika i ostatnio pobrane), poniżej 980 px jedna kolumna; biblioteka to
  gęsta siatka `auto-fill minmax(250px,1fr)` (dokłada kolumny przy szerszym
  oknie), miniatury 16:9; ustawienia w zwartych wierszach. Okno domyślne
  **1100×720** (mieści się na 1280×800 starszego MacBooka Pro 13"), minimum
  **860×600**, rozmiar/pozycja zapamiętywane między uruchomieniami.
  Ekran główny w całości bez przewijania przy domyślnym oknie (potwierdzone
  zrzutem smoke testu). Ikona .icns 16–1024 px z ikony Androida (512 px
  przeskalowana w górę do 1024), ostra na Retinie.
- Licencje: yt-dlp Unlicense; ffmpeg LGPL/GPL zależnie od komponentów buildu
  (ffmpeg-static, plik LICENSE w `bin/darwin-arm64.LICENSE`); Electron MIT.

## Zmiany v1.0.1 (uwagi Antoniego)

- **Usunięto podgląd przed pobraniem** (karta „Podgląd”, przycisk „Sprawdź
  link”, przepływ `yt-dlp -J` tylko do podglądu i realne jakości z podglądu).
  Jakość wybierana z gotowej listy (Najlepsza/2160/1440/1080/720/480/360/240),
  pobieranie od razu przyciskiem „Pobierz” albo Enterem. Miniatury pobranych
  plików w bibliotece zostają; silnik nadal zapisuje miniaturę przy pobieraniu.
- **Usunięto importowanie plików do biblioteki** (przycisk importu, import
  przez przeciągnięcie pliku na okno, powiązane IPC). Przeciąganie **linku**
  na okno zostaje; upuszczenie pliku pokazuje komunikat.
- **Podświetlenie zakładki „Pobrane”**: po zakończeniu pobierania, jeśli
  użytkownik nie jest na zakładce Pobrane, pozycja w pasku bocznym podświetla
  się na różowo-czerwono (subtelna pulsacja) z odznaką liczby nowych plików;
  licznik rośnie przy kilku pobraniach i znika po wejściu w Pobrane.
  Wykrywanie nowych pozycji: `newLibraryCount` w `src/logic.js` (testowane),
  stan początkowy biblioteki nie liczy się jako nowe.
- Prawa kolumna strony głównej: karta „Pobieranie” ze statusem silnika oraz
  „Ostatnio pobrane” (ostatnie 5 udanych pobrań z historii) — bez pustego pasa.

## Weryfikacja (Linux, bez Maca)

- Testy logiki: **53 OK / 0 FAIL** (`tests/logic.test.js`).
- `node --check` wszystkich plików JS.
- Selektory yt-dlp przetestowane na lokalnej próbce HTTP binarką yt-dlp
  2026.12.06 (Python) + host ffmpeg: pobranie MP4 i ekstrakcja MP3 przeszły.
- Smoke test GUI pod xvfb (Electron 32.3.3 linux): okno startuje, `SMOKE_OK`,
  zrzut ekranu głównego potwierdza układ dwukolumnowy bez przewijania
  (`assets/preview-home.png` — podgląd z Linuksa, nie z Maca).
- Paczka: główny wykonywalny i Electron Framework to Mach-O universal
  (x86_64+arm64, `file`), obie binarki ffmpeg + yt-dlp obecne w Resources/bin,
  Info.plist: nazwa/bundle id/wersja/LSMinimumSystemVersion 10.15/ikona,
  ZIP zachowuje 14 symlinków frameworków (`zip -ry`).
- Rozmiar: ZIP ok. 250 MB, rozpakowana aplikacja ok. 570 MB
  (universal Electron + dwa ffmpeg + yt-dlp). Duże, ale jedna paczka na oba czipy.

## Nie zweryfikowano bez Maca

Pierwsze uruchomienie na macOS (Gatekeeper, podpis ad-hoc w praktyce),
pierwsze prawdziwe pobranie z YouTube/TikToka/Instagrama, odtwarzacz,
powiadomienia systemowe, eksport do Filmy/Muzyka, zachowanie na Catalinie
na fizycznym MacBooku Pro 2013. Tego nie twierdzimy, że działa — sprawdzi Antoni.

## Ograniczenia

- macOS 10.15+ (Mojave i niżej: nie); Apple Silicon: pełny ffmpeg od macOS 12.
- Filmy prywatne/wiekowe/wymagające logowania nie pobiorą się; platformy mogą
  chwilowo blokować (403/429) — pomaga aktualizacja silnika.
- Wbudowany odtwarzacz (Chromium) może nie odtworzyć części MKV/AV1 —
  jest komunikat i „Otwórz w domyślnym odtwarzaczu”.
- Bez notaryzacji Apple: pierwsze otwarcie przez prawy przycisk → „Otwórz”.

## Budowa od zera

`bash tools/build.sh` (wymaga node_modules — na tym Linuksie `npm install`
jako root wywala się na chown w tar; obejście: instalacja w /tmp jako nobody
i skopiowanie node_modules; binarki w `bin/` i `staging/universal/bin/`,
rcodesign w `/tmp/rcodesign`, TMPDIR poza projektem).
