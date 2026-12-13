# VideoSaver

VideoSaver to aplikacja na Androida do pobierania filmów i muzyki z linków (m.in. YouTube, TikTok, Instagram) do **prywatnej biblioteki w aplikacji**. Pobrane pliki nie trafiają do galerii telefonu — do galerii eksportujesz je dopiero wtedy, gdy sam tak zdecydujesz.

## ⬇️ Jak pobrać aplikację

### **[Pobierz VideoSaver na Androida (videosaver.apk)](https://github.com/Papryka6235/VideoSaver/releases/latest/download/videosaver.apk)**

Instalacja krok po kroku:

1. Kliknij link powyżej i pobierz plik `videosaver.apk` na telefon.
2. Otwórz pobrany plik (w powiadomieniu o pobraniu albo w folderze Pobrane).
3. Jeśli telefon zapyta o zgodę na instalowanie aplikacji z przeglądarki, zezwól na to — aplikacja nie jest w Google Play, instaluje się bezpośrednio z pliku APK.
4. Kliknij **Zainstaluj**, a po zakończeniu **Otwórz**.
5. Przy pierwszym uruchomieniu silnik pobierania (yt-dlp) przygotuje się sam — poczekaj, aż status silnika pokaże gotowość.
6. Wklej link do filmu, wybierz MP4 albo MP3 i kliknij **Pobierz**.

Aktualizacje instaluje się tak samo — nowszy plik APK nadpisuje aplikację, a biblioteka i ustawienia zostają.

## Funkcje

- **Pobieranie z linków** — YouTube i ponad 1700 serwisów obsługiwanych przez yt-dlp (m.in. TikTok, Instagram, X), rozpoznawanie platformy i podgląd przed pobraniem.
- **Playlisty** — po wklejeniu linku z playlistą aplikacja pyta: cała playlista, wybrane filmy z listy albo tylko ten jeden film. Filmy pobierają się po kolei do biblioteki (maks. 200 z jednej playlisty).
- **MP4 / MP3 i jakość** — wybór formatu i rozdzielczości, ekstrakcja dźwięku do MP3.
- **Prywatna biblioteka** — pobrane pliki siedzą wyłącznie w prywatnym folderze aplikacji, poza galerią. Eksport do galerii pojedynczo i wsadowo tylko na wyraźne działanie użytkownika.
- **Odtwarzacz w aplikacji** — pełny ekran, przewijanie, zapamiętywanie pozycji.
- **Kolejka pobierania** — postęp, prędkość, czas do końca, anulowanie, powiadomienia, praca w tle.
- **Ikona aplikacji do wyboru** — 8 kolorów tego samego designu (oryginalna, czarna, różowa, biała, niebieska, fioletowa, zielona, złota) w zakładce Więcej.
- Import plików z telefonu, wyszukiwarka i filtry biblioteki, sortowanie, historia pobrań, motywy, tryb tylko Wi-Fi.

## Ważne

Pobieraj wyłącznie własne materiały i takie, do których masz prawa. Szanuj prawa autorskie i regulaminy platform. Aplikacja nie omija zabezpieczeń ani DRM — filmy prywatne, wiekowe i wymagające logowania mogą się nie pobrać.

Aplikacji nie ma w Google Play (jak innych downloaderów opartych o yt-dlp, np. Seal) — dlatego instaluje się ją z pliku APK z tego repozytorium.

## Kod źródłowy

Kod aplikacji jest w folderze [`android/`](android/). Silnik pobierania: [youtubedl-android](https://github.com/yausername/youtubedl-android) (yt-dlp + FFmpeg), aktualizacja silnika w aplikacji.

## Licencje

VideoSaver: **GPL-3.0** (zob. [LICENSE](LICENSE)), zgodnie z licencją biblioteki youtubedl-android. Składniki: yt-dlp (Unlicense), FFmpeg (LGPL/GPL).
