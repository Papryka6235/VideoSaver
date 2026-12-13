# VideoSaver

![VideoSaver](assets/banner.svg)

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

- **Pobieranie z linków** — YouTube, TikTok, Instagram, X, Facebook, Vimeo, SoundCloud, bezpośrednie pliki i inne serwisy obsługiwane przez yt-dlp (ponad 1700). Wklejanie linku ze schowka jednym dotknięciem, automatyczne rozpoznawanie platformy, udostępnianie linku z innej aplikacji prosto do VideoSaver.
- **Podgląd przed pobraniem** — miniatura, tytuł, czas trwania i prawdziwe dostępne jakości filmu.
- **MP4 / MP3 i wybór jakości** — od 240p do najlepszej dostępnej, ekstrakcja dźwięku do MP3 przez FFmpeg.
- **Playlisty** — po wklejeniu linku z playlistą aplikacja pyta: **Cała playlista**, **Wybierz filmy** (lista z checkboxami) albo **Tylko ten film**. Filmy pobierają się po kolei do biblioteki, maks. 200 z jednej playlisty, błąd jednego filmu nie zatrzymuje reszty, na końcu jedno podsumowanie.
- **Prywatna biblioteka** — pobrane pliki siedzą wyłącznie w prywatnym folderze aplikacji, **poza galerią telefonu**. Miniatury, nazwa, data, czas, rozmiar i format każdego pliku.
- **Eksport do galerii** — pojedynczo i wsadowo, tylko na wyraźne działanie użytkownika (album VideoSaver). Do tego udostępnianie, zmiana nazwy i usuwanie plików.
- **Odtwarzacz w aplikacji** — pełny ekran, pauza/play, przewijanie, zapamiętywanie pozycji i wznawianie odtwarzania.
- **Kolejka pobierania** — kilka plików po kolei, postęp w procentach, prędkość, czas do końca, anulowanie, powiadomienia i praca w tle.
- **Import pliku z telefonu** — dodaj własny film lub muzykę do prywatnej biblioteki.
- **Wyszukiwarka, filtry i sortowanie** — Wszystkie / Filmy / Muzyka / Ostatnio pobrane; sortowanie po dacie, rozmiarze i alfabetycznie; zaznaczanie wielu plików.
- **Ikona aplikacji do wyboru** — 8 kolorów tego samego designu: oryginalna, czarna, różowa, biała, niebieska, fioletowa, zielona i złota (zakładka Więcej → Ikona aplikacji).
- **Motywy kolorystyczne** — różowo-czerwony, fioletowy i turkusowy.
- **Ustawienia** — domyślny format i jakość, pobieranie tylko przez Wi-Fi, oszczędzanie danych, powiadomienia, zarządzanie pamięcią (zajęte/wolne miejsce, czyszczenie nieudanych pobrań).
- **Historia pobrań** i **aktualizacja silnika** yt-dlp w aplikacji, gdy platforma coś zmieni.

![Ekran główny](assets/ekran-glowny.svg) ![Biblioteka Pobrane](assets/biblioteka.svg) ![Wybór playlisty](assets/playlista.svg) ![Kolory ikony](assets/ikony.svg)

## Ważne

Pobieraj wyłącznie własne materiały i takie, do których masz prawa. Szanuj prawa autorskie i regulaminy platform. Aplikacja nie omija zabezpieczeń ani DRM — filmy prywatne, wiekowe i wymagające logowania mogą się nie pobrać.

Aplikacji nie ma w Google Play (jak innych downloaderów opartych o yt-dlp, np. Seal) — dlatego instaluje się ją z pliku APK z tego repozytorium.

## Kod źródłowy

Kod aplikacji jest w folderze [`android/`](android/). Silnik pobierania: [youtubedl-android](https://github.com/yausername/youtubedl-android) (yt-dlp + FFmpeg), aktualizacja silnika w aplikacji.

## Licencje

VideoSaver: **GPL-3.0** (zob. [LICENSE](LICENSE)), zgodnie z licencją biblioteki youtubedl-android. Składniki: yt-dlp (Unlicense), FFmpeg (LGPL/GPL).
