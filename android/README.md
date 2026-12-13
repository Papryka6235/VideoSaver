# VideoSaver

Pobieranie filmów i muzyki z linków (YouTube, TikTok, Instagram, Facebook, X, Reddit,
Vimeo i inne platformy obsługiwane przez yt-dlp, także bezpośrednie pliki) do
**prywatnej biblioteki w aplikacji**. Pliki **nie trafiają automatycznie do galerii
telefonu** — eksport do galerii albo wybranego folderu następuje wyłącznie na wyraźne
działanie użytkownika. Cała aplikacja jest **darmowa**; jedyna reklama to mały banner
Start.io w zakładkach Biblioteka i Ustawienia (po zgodzie prywatności przy pierwszym
uruchomieniu).

![Ikona VideoSaver](assets/videosaver-icon.png)

## Funkcje (v1.2.2)

Nawigacja dolna — 5 zakładek: **Główna / Pobieranie / Biblioteka / Narzędzia /
Ustawienia**. Motyw ciemny (3 palety), jasny i systemowy, kolor przewodni do wyboru,
zaokrąglone karty, ekran główny kompaktowy bez przewijania. Od v1.2.1: profesjonalne
wyskakujące okienka w stylu aplikacji (gradientowy kafelek z ikoną, przyciski-pigułki,
listy wyboru jako karty, animacja wejścia) oraz kolorowe karty narzędzi i nagłówki
zakładek z gradientowymi ikonami. Od v1.2.2: pobieranie preferuje kodeki zgodne
z odtwarzaczem telefonu (H.264 + AAC), a plik w nieobsługiwanym kodeku (np. AV1)
zamiast czarnego ekranu pokazuje dialog z konwersją do MP4 (H.264).

- **Pobieranie:** rozpoznawanie platformy, podgląd przed pobraniem (miniatura, tytuł,
  długość, realne rozdzielczości i rozmiary), film MP4/MKV 360p–4K (zależnie od źródła),
  dźwięk MP3/M4A/OPUS/FLAC/WAV z jakością, playlisty (wybór: ten film / wybrane / cała,
  limit 200), wiele linków naraz, fragment filmu od–do, napisy z wyborem języka
  (osadzane albo osobny plik .srt, także automatyczne), metadane i okładka w plikach
  audio, rozdziały, SponsorBlock (oznaczanie/usuwanie segmentów), szablony nazw plików,
  równoległe fragmenty i limit prędkości, wykrywanie duplikatów, tryb incognito.
  Opcje nieobsługiwane przez źródło nie są pokazywane.
- **Wykrywanie linków:** udostępnianie do aplikacji, szybka karta „VideoSaver — szybkie
  pobieranie” z menu udostępniania (pobieranie wg domyślnych ustawień bez otwierania
  aplikacji), opcjonalne wykrywanie linku ze schowka przy otwartej aplikacji, widget
  „Wklej i pobierz” na ekran główny.
- **Menedżer pobierania (zakładka Pobieranie):** równoczesne pobrania (limit 1–3),
  kolejka z priorytetami i przesuwaniem (↑/↓), pauza/wznowienie pojedynczo i wszystkich
  (wznowienie dokańcza plik częściowy), anulowanie, automatyczne ponawianie błędów
  sieciowych (0–3 próby), prędkość/ETA/procent, powiadomienia z akcjami, historia
  z ponawianiem jednym tapnięciem, statystyki (łącznie pobrane dane, zajęte miejsce).
  Kolejka przetrwa zamknięcie aplikacji.
- **Harmonogram:** godzina rozpoczęcia, tylko Wi-Fi, tylko na ładowarce, dozwolone
  godziny (także przez północ), anulowanie zaplanowanych. Godzina jest orientacyjna —
  Android może opóźnić start, żeby oszczędzać baterię.
- **Biblioteka:** prywatna, eksport do galerii (album VideoSaver) albo wybranego folderu
  na żądanie, widok siatki i listy, miniatury, własne foldery/kolekcje (także ukryte),
  tagi, sortowanie (data/nazwa/rozmiar/długość), wyszukiwarka, filtry formatu,
  zaznaczanie wielu i masowe usuwanie/eksport, informacje o pliku, wykrywanie
  identycznych plików, przenoszenie między folderami, automatyczne porządkowanie
  (foldery wg platformy albo formatu).
- **Odtwarzacz:** wideo na pełnym ekranie, gesty głośności/jasności, podwójne stuknięcie
  ±10 s, prędkość 0,5–2×, wznawianie pozycji, napisy z pliku .srt/.vtt przy filmie,
  auto-obracanie, Picture-in-Picture; audio w tle ze sterowaniem z powiadomienia
  i ekranu blokady (MediaSession), kolejka utworów, powtarzanie i losowe, prędkość.
- **Narzędzia (darmowe, na telefonie przez FFmpeg):** edytor — przycinanie z podglądem
  fragmentu i klatkami początku/końca, prędkość, wyciągnięcie MP3, kompresja
  z szacowanym rozmiarem, obrót 90° i kadrowanie 16:9/9:16/1:1, głośność/wyciszenie;
  konwerter MP4/MKV/MP3/M4A/OPUS/FLAC/WAV; miniatura z wybranej klatki zapisywana
  w galerii; napisy — pobieranie, import i eksport SRT/VTT; udostępnianie plików przez
  Wi-Fi w sieci domowej (lokalny serwer z kodem w linku, tylko po włączeniu);
  import/eksport list linków. Edycja zapisuje kopię do biblioteki, oryginał zostaje.
- **Prywatność:** bez rejestracji i konta, pliki nie wychodzą na serwery, blokada PIN
  i odblokowanie biometrią, ukrywanie folderów, usuwanie historii, czyszczenie pamięci
  podręcznej, kopia zapasowa ustawień i historii (eksport/import JSON; PIN nie trafia
  do kopii).
- **Ikona aplikacji:** 8 kolorów tego samego designu do wyboru w Ustawieniach
  (oryginalna, czarna, różowa, biała, niebieska, fioletowa, zielona, złota).
- **Reklamy:** jedyna reklama to banner Start.io (App ID 211364845) w zakładkach
  Biblioteka i Ustawienia, widoczny dopiero po załadowaniu, z odstępem od nawigacji.
  Bez rewarded, interstitiali, native, Premium i subskrypcji. Ekran zgody przy pierwszym
  uruchomieniu i ustawienie „Prywatność reklam” w Ustawieniach.
- **Silnik:** yt-dlp przez bibliotekę youtubedl-android (ten sam silnik co w aplikacji
  Seal) + FFmpeg. Aktualizacja silnika automatycznie i ręcznie w Ustawieniach.

## Instalacja APK (Android)

1. Pobierz plik `videosaver.apk` na telefon.
2. Otwórz go z poziomu menedżera plików lub powiadomienia o pobraniu.
3. Jeśli Android zapyta o zgodę na instalowanie aplikacji z tego źródła, zezwól na nie
   dla używanej aplikacji (przeglądarki/menedżera plików) i wróć do instalacji.
4. Po instalacji uruchom VideoSaver i zezwól na powiadomienia (postęp pobierania).
5. Przy pierwszym uruchomieniu aplikacja przygotuje i zaktualizuje silnik pobierania —
   poczekaj, aż status na ekranie głównym pokaże „Silnik pobierania gotowy/aktualny”.

Wymagania: Android 8.0 (API 26) lub nowszy, procesor arm64 (np. Galaxy A25 5G).
APK ma ok. 56 MB, bo zawiera silnik yt-dlp z Pythonem i FFmpeg.
Aktualizacja z v1.1.0 zachowuje bibliotekę, historię i ustawienia (ten sam pakiet
i certyfikat, migracja bazy).

## Ograniczenia

- Filmy prywatne, z ograniczeniem wiekowym albo wymagające logowania na platformie
  nie pobiorą się — aplikacja nie omija zabezpieczeń ani ograniczeń platform
  (brak cookies/logowania, własnych komend yt-dlp i terminala — świadomie).
- Platformy czasem zmieniają zabezpieczenia; wtedy pomaga aktualizacja silnika
  (Ustawienia → „Aktualizuj silnik pobierania”).
- Harmonogram: Android może opóźnić start pobierania i odmówić startu w tle;
  wtedy aplikacja pokazuje powiadomienie z przyciskiem „Pobierz teraz”.
- Udostępnianie przez Wi-Fi działa w sieci domowej po HTTP z kodem w linku (bez
  szyfrowania) i tylko dopóki aplikacja działa; link pokazuje się do skopiowania
  (bez kodu QR — brak biblioteki QR w aplikacji).
- Napisy w odtwarzaczu pochodzą z pliku .srt/.vtt przy filmie; napisy osadzone
  w kontenerze nie są wyświetlane.
- Synchronizacji chmurowej nie ma (brak serwera i konta) — zamiast niej jest kopia
  zapasowa ustawień/historii do pliku JSON oraz import/eksport list linków.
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

- **v1.2.2** — naprawa czarnego ekranu w odtwarzaczu (dźwięk grał, obrazu nie
  było): YouTube serwuje część filmów w AV1/VP9 także w kontenerze MP4, a telefon
  bez sprzętowego dekodera takiego kodeka (np. Galaxy A25 i AV1) nie pokaże obrazu.
  Pobieranie domyślnie preferuje teraz H.264 (avc1) + AAC (mp4a) dla MP4 i MKV
  (ustawienie „Preferuj zgodność odtwarzania (H.264)” w Ustawieniach → Pobieranie;
  powyżej 1080p oznacza to zwykle 1080p zamiast 1440p/4K w VP9/AV1, o czym
  aplikacja informuje przy wyborze jakości). Odtwarzacz wykrywa nieobsługiwany
  kodek i pokazuje dialog „Ten plik ma kodek, którego telefon nie odtwarza”
  z opcjami konwersji do MP4 (H.264) przez wbudowany ffmpeg (kopia do biblioteki,
  oryginał zostaje) oraz ponownego pobrania w zgodnym formacie. Konwersja jest też
  w menu pliku, a Szczegóły pliku pokazują kodek wideo/dźwięku i zgodność
  odtwarzania na tym telefonie.
- **v1.2.1** — poprawka wyglądu po teście na Galaxy A25: wszystkie wyskakujące
  okienka w nowym, profesjonalnym stylu aplikacji (zamiast szarych dialogów
  Androida), kolorowe karty w zakładce Narzędzia, gradientowe nagłówki zakładek,
  aktywna zakładka dolnej nawigacji jako gradientowa pigułka, kolorowe znaczki
  platform. Funkcje bez zmian.
- **v1.2.0** — „giga wersja”: 5 zakładek (Główna/Pobieranie/Biblioteka/Narzędzia/
  Ustawienia), motyw jasny/systemowy i kolor przewodni; menedżer pobierania
  (równoczesne 1–3, priorytety, pauza/wznowienie, auto-ponawianie, trwała kolejka)
  i harmonogram; biblioteka z folderami/kolekcjami, tagami, siatką, ukrywaniem
  i wykrywaniem identycznych plików; odtwarzacz z PiP, napisami, gestami, audio w tle
  z MediaSession i kolejką; darmowe narzędzia (edytor, konwerter, miniatury, napisy
  SRT/VTT, udostępnianie Wi-Fi, listy linków); PIN/biometria; widget; napisy z językiem,
  SponsorBlock, metadane/okładka, rozdziały, szablony nazw, fragment od–do, duplikaty,
  incognito, kopia zapasowa; jedyna reklama: banner Start.io (App ID 211364845)
  w Bibliotece i Ustawieniach. Wszystko darmowe, bez Premium.
- **v1.1.0** — pobieranie playlist z wyborem filmów (bez przełącznika, limit 200,
  podsumowanie paczki) oraz wybór koloru ikony aplikacji (8 wariantów, activity-alias).
- **v1.0.1** — kompaktowy ekran główny mieszczący się bez przewijania na Galaxy A25.
- **v1.0** — pierwsza wersja: silnik yt-dlp, prywatna biblioteka, odtwarzacz,
  kolejka pobierania, eksport do galerii na żądanie.
