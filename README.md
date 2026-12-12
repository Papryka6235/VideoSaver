# VideoSaver

Prywatna biblioteka pobranych filmów na **macOS** i **Androida**. Wklejasz link, wybierasz format (MP4/MP3) i jakość, a plik zapisuje się **tylko w aplikacji** — do galerii, folderu Filmy albo Muzyka trafia wyłącznie wtedy, gdy sam go wyeksportujesz.

Silnik pobierania: [yt-dlp](https://github.com/yt-dlp/yt-dlp) + [ffmpeg](https://ffmpeg.org/) (YouTube, TikTok, Instagram, X, Facebook, Vimeo i wiele innych serwisów obsługiwanych przez yt-dlp).

---

# ⬇️ Jak pobrać aplikację

## 🍎 Mac — pobierz tutaj

### [⬇️ Pobierz VideoSaver na Maca (ZIP)](https://github.com/Papryka6235/VideoSaver/releases/latest/download/VideoSaver-mac-universal.zip)

**Kroki, żeby aplikacja działała:**
1. Pobierz plik ZIP z linku powyżej.
2. Kliknij go dwukrotnie, żeby rozpakować — powstanie **VideoSaver.app**.
3. Przeciągnij **VideoSaver.app** do folderu **Aplikacje**.
4. Pierwsze otwarcie: kliknij aplikację **prawym przyciskiem** (albo z klawiszem Control) → **Otwórz** → jeszcze raz **Otwórz**. macOS pyta, bo aplikacja jest spoza App Store — to normalne, potem otwiera się już zwyczajnie.
5. Gdyby macOS dalej blokował: menu Apple  → **Ustawienia systemowe** → **Prywatność i ochrona** → na dole **Otwórz mimo to**.
6. Wymagany **macOS Catalina 10.15 lub nowszy**; działa na procesorach Intel i Apple Silicon (M1/M2/M3/M4) — jedna paczka na oba.
7. Wklej link do filmu, wybierz **MP4/MP3** i jakość, kliknij **Pobierz**. Gotowy plik znajdziesz w zakładce **Pobrane**.

## 📱 Android — pobierz tutaj

### [⬇️ Pobierz VideoSaver na Androida (APK)](https://github.com/Papryka6235/VideoSaver/releases/latest/download/videosaver.apk)

**Kroki, żeby aplikacja działała:**
1. Pobierz plik APK z linku powyżej na telefon.
2. Otwórz plik i zezwól na instalację z tego źródła, jeśli telefon o to poprosi.
3. Przy ostrzeżeniu Play Protect wybierz **„Zainstaluj mimo to”** — aplikacja jest spoza Google Play.
4. Otwórz aplikację i zezwól na powiadomienia, żeby widzieć postęp pobierania.
5. Wklej link do filmu, wybierz **MP4/MP3** i jakość, kliknij **Pobierz**. Wymagany Android 8.0 lub nowszy i procesor arm64 (większość współczesnych telefonów, np. Samsung Galaxy A25).

Wszystkie wydania: [github.com/Papryka6235/VideoSaver/releases](https://github.com/Papryka6235/VideoSaver/releases)

---

## Funkcje

### macOS (v1.0.1)
- Wklejanie linku ze schowka i przeciąganie linku na okno, rozpoznawanie platformy
- MP4 / MP3, wybór jakości, kolejka pobierania z postępem %, prędkością, ETA i anulowaniem
- Zakładka **Pobrane podświetla się** z liczbą nowych plików, gdy pobieranie się zakończy
- Prywatna biblioteka w folderze danych aplikacji — nic nie trafia automatycznie do Zdjęć, Filmów ani Pobranych
- Eksport pojedynczo i wsadowo do Filmy/Muzyka/VideoSaver, „Eksportuj jako…”, pokazywanie w Finderze
- Odtwarzacz z wznawianiem pozycji, wyszukiwarka, filtry, sortowanie, zaznaczanie wielu plików
- Aktualizacja silnika yt-dlp z poziomu aplikacji, powiadomienia, historia pobrań
- Układ desktopowy przeskalowany pod Maca (pasek boczny, dwie kolumny), działa od macOS Catalina

### Android (v1.0.1)
- Wklejanie linku, rozpoznawanie platformy, podgląd przed pobraniem, MP4 / MP3 i jakość
- Import plików z telefonu do biblioteki, udostępnianie linku z innych aplikacji do VideoSaver
- Prywatna biblioteka — pobrane pliki nie pojawiają się w galerii przed eksportem
- Eksport do galerii pojedynczo i wsadowo, odtwarzacz z wznawianiem pozycji
- Kolejka pobierania w tle z powiadomieniami, postępem i anulowaniem
- Wyszukiwarka, filtry, sortowanie, motywy, ustawienia jakości i oszczędzania danych

## Ważne

Pobieraj tylko własne materiały i takie, do których masz prawa. Szanuj prawa autorskie i regulaminy platform — aplikacja nie omija zabezpieczeń ani DRM, a filmy prywatne i wymagające logowania mogą się nie pobrać.

## Kod źródłowy

- `macos/` — aplikacja Electron (JavaScript), testy w `macos/tests/`
- `android/` — aplikacja Kotlin, testy w `android/tests/`

Binaria silnika (yt-dlp, ffmpeg) i gotowe paczki nie są w repozytorium — znajdziesz je w [Releases](https://github.com/Papryka6235/VideoSaver/releases).

## Licencje

- VideoSaver (kod w tym repozytorium): **GNU GPL-3.0** (plik `LICENSE`) — wersja Android korzysta z biblioteki youtubedl-android na licencji GPL-3.0.
- yt-dlp: Unlicense. ffmpeg: LGPL/GPL zależnie od komponentów buildu. Electron: MIT.
