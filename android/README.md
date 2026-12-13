# VideoSaver

Pobieranie filmów i muzyki z linków (YouTube, TikTok, Instagram, X, Facebook, Vimeo,
bezpośrednie pliki i inne platformy obsługiwane przez yt-dlp) do **prywatnej biblioteki
w aplikacji**. Pliki **nie trafiają automatycznie do galerii telefonu** — eksport do galerii
następuje wyłącznie na wyraźne działanie użytkownika.

![Ikona VideoSaver](assets/videosaver-icon.png)

## Funkcje

- **Ekran główny:** wklejanie linku (także ze schowka jednym dotknięciem), automatyczne
  rozpoznawanie platformy, podgląd przed pobraniem (miniatura, tytuł, czas, realne jakości),
  wybór formatu MP4/MP3 i jakości, import pliku z telefonu do biblioteki.
- **Udostępnianie do aplikacji:** link z YouTube/TikToka można udostępnić do VideoSaver
  i od razu zobaczyć podgląd.
- **Prywatna biblioteka (zakładka Pobrane):** miniatury, nazwa, data, czas trwania, rozmiar,
  format; wyszukiwarka; filtry Wszystkie/Filmy/Muzyka/Ostatnio pobrane; sortowanie
  (najnowsze/najstarsze/największe/alfabetycznie); zaznaczanie wielu plików; eksport do galerii
  (album VideoSaver) pojedynczo i wsadowo; udostępnianie, zmiana nazwy, usuwanie;
  łączna zajętość pamięci i wolne miejsce.
- **Odtwarzacz w aplikacji:** pełny ekran (obrót do poziomu), play/pauza, przewijanie,
  ±10 s, regulacja głośności i jasności, zapamiętywanie pozycji i wznawianie,
  automatyczne ukrywanie kontrolek, odtwarzanie audio z okładką.
- **Pobieranie:** kolejka zadań, postęp w procentach, prędkość, szacowany czas,
  anulowanie, powiadomienia z akcją Anuluj, praca w tle (foreground service),
  czytelne komunikaty błędów po polsku.
- **Playlisty (v1.1.0):** bez stałego przełącznika — zwykły link pobiera się od razu,
  a link z playlistą (np. YouTube `watch?v=...&list=...` albo `playlist?list=...`)
  pokazuje okienko „To jest playlista (N filmów)” z wyborem: tylko ten film,
  wybrane filmy z listy (checkboxy, miniatury, czasy) albo cała playlista.
  Filmy pobierają się po kolei wybranym formatem i jakością, błąd jednego nie
  zatrzymuje reszty, a na końcu jest podsumowanie w historii i powiadomieniu.
  Limit: maks. 200 filmów z jednej playlisty (przy dłuższej pobierze pierwsze 200).
- **Ikona aplikacji (v1.1.0):** w zakładce Więcej wybór koloru ikony na ekranie
  głównym — oryginalna różowo-czerwona, czarna, różowa, biała, niebieska,
  fioletowa, zielona i złota (ten sam design, activity-alias).
- **Więcej:** domyślna jakość i format, 3 motywy kolorystyczne, powiadomienia,
  tryb oszczędzania danych (maks. 480p), pobieranie tylko przez Wi-Fi,
  zarządzanie pamięcią, historia pobierania, aktualizacja silnika yt-dlp,
  pomoc, polityka prywatności, informacje o aplikacji.
- **Silnik:** yt-dlp przez bibliotekę youtubedl-android (ten sam silnik co w aplikacji Seal)
  + FFmpeg do scalania formatów i konwersji do MP3. Silnik aktualizuje się automatycznie
  przy pierwszym uruchomieniu i co 7 dni, można też zaktualizować ręcznie.

## Instalacja APK (Android)

1. Pobierz plik `videosaver.apk` na telefon.
2. Otwórz go z poziomu menedżera plików lub powiadomienia o pobraniu.
3. Jeśli Android zapyta o zgodę na instalowanie aplikacji z tego źródła, zezwól na nie
   dla używanej aplikacji (przeglądarki/menedżera plików) i wróć do instalacji.
4. Po instalacji uruchom VideoSaver i zezwól na powiadomienia (postęp pobierania).
5. Przy pierwszym uruchomieniu aplikacja przygotuje i zaktualizuje silnik pobierania —
   poczekaj, aż status na ekranie głównym pokaże „Silnik pobierania gotowy/aktualny”.

Wymagania: Android 8.0 (API 26) lub nowszy, procesor arm64 (np. Galaxy A25 5G).
APK ma ok. 54 MB, bo zawiera silnik yt-dlp z Pythonem i FFmpeg.

## Ograniczenia

- Filmy prywatne, z ograniczeniem wiekowym albo wymagające logowania na platformie
  nie pobiorą się — aplikacja nie omija zabezpieczeń ani ograniczeń platform.
- Platformy czasem zmieniają zabezpieczenia; wtedy pomaga aktualizacja silnika
  (zakładka Więcej → „Aktualizuj silnik pobierania”).
- Aplikacje pobierające z YouTube nie przechodzą polityki Google Play, dlatego
  VideoSaver jest dystrybuowany jako APK poza sklepem (jak Seal).
- Odtwarzacz używa systemowego MediaPlayer — nietypowe kodeki (np. niektóre MKV)
  mogą się nie odtwarzać w aplikacji, choć plik pobierze się poprawnie.

## Prawa autorskie

Pobieraj tylko własne materiały i takie, do których masz prawa. Szanuj prawa autorskie
oraz regulaminy platform. Aplikacja nie jest powiązana z YouTube, TikTokiem,
Instagramem ani innymi platformami.

## Licencja

VideoSaver jest udostępniany na licencji **GNU GPL-3.0** (plik `LICENSE`), tak jak
biblioteka youtubedl-android, z której korzysta. Kod źródłowy bibliotek:
<https://github.com/yausername/youtubedl-android>, <https://github.com/yt-dlp/yt-dlp>.
Aplikacja Seal była inspiracją architektury silnika; kod Seal nie był kopiowany.

## Zmiany

- **v1.1.0** — pobieranie playlist z wyborem filmów (bez przełącznika, limit 200,
  podsumowanie paczki) oraz wybór koloru ikony aplikacji w zakładce Więcej
  (8 wariantów, activity-alias).
- **v1.0.1** — kompaktowy ekran główny mieszczący się bez przewijania na
  Galaxy A25; naprawione niewidoczne pole linku i przycisk MP3 (błąd szerokości
  w wierszach poziomych), format MP4/MP3 obok siebie, kompaktowy podgląd.
- **v1.0** — pierwsza wersja: silnik yt-dlp, prywatna biblioteka, odtwarzacz,
  kolejka pobierania, eksport do galerii na żądanie.
