# VideoSaver v1.0 — notatki techniczne

Data: 2026-12-12. Pakiet `pl.antoni.videosaver`, versionName 1.0, versionCode 1,
minSdk 26, targetSdk 36, tylko arm64-v8a (Galaxy A25 5G Antoniego).

## Decyzje techniczne

### Zamiana frameworków z briefu na natywne odpowiedniki (uczciwie)
Brief prosił o Jetpack Compose / Room / Media3 (ExoPlayer) / WorkManager.
W środowisku budowy Muse **Gradle daemon nie działa** (jak przy ReflexX, AmazonDealz,
DealHunterze), więc APK buduje się ręcznie: aapt2 → kotlinc → d8 → zipalign → apksigner.
Zależności Compose/Room/Media3/WorkManager to dziesiątki AAR-ów z zasobami i manifest
mergerem — ręczne składanie ich bez Gradle jest kruche. Dlatego funkcjonalnie równoważne
natywne odpowiedniki:

| Brief | v1.0 | Uwagi |
|---|---|---|
| Jetpack Compose | natywne widoki Kotlin (UI programowe) | ten sam ciemny motyw, akcent różowo-czerwony, zaokrąglenia, animacje przejść |
| Room | SQLite (SQLiteOpenHelper) | tabele `media`, `history` |
| Media3/ExoPlayer | VideoView/MediaPlayer | pełny ekran, przewijanie, głośność/jasność, wznawianie pozycji |
| WorkManager | foreground Service (`dataSync`) | kolejka sekwencyjna, powiadomienie z postępem i Anuluj, wake lock |
| FileProvider (AndroidX) | własny ContentProvider `ShareProvider` | udostępnia tylko pliki z prywatnej biblioteki, tylko po akcji użytkownika |

Pliki Gradle (`settings.gradle`, `build.gradle`, `app/build.gradle`) są w projekcie —
w Android Studio projekt zbuduje się normalnie (te same zależności silnika).

### Silnik pobierania
- **youtubedl-android 0.18.1** (`library` + `ffmpeg` + `common`) z Maven Central —
  ta sama biblioteka co w Seal; w środku yt-dlp **2025.11.12** (zipapp w `res/raw/ytdlp`),
  Python i FFmpeg jako biblioteki natywne. Do APK trafia tylko `arm64-v8a`.
- Skanowanie klas biblioteki pokazało brak referencji do AndroidX (mimo zależności
  w POM) — w APK są tylko faktycznie potrzebne JAR-y: Jackson (databind/core/annotations),
  commons-io, commons-compress, kotlin-stdlib. Dzięki temu APK to ok. 54 MB zamiast
  ponad 190 MB z wszystkimi ABI.
- Manifest: `extractNativeLibs="true"` (wymóg biblioteki), INTERNET,
  ACCESS_NETWORK_STATE, POST_NOTIFICATIONS, FOREGROUND_SERVICE(_DATA_SYNC), WAKE_LOCK.
- Inicjalizacja YoutubeDL + FFmpeg w tle przy starcie; status silnika widoczny na
  ekranie głównym i w zakładce Więcej. Automatyczna aktualizacja yt-dlp (kanał nightly)
  przy pierwszym uruchomieniu i co 7 dni + przycisk ręcznej aktualizacji.
  Błąd inicjalizacji/aktualizacji nie crashuje aplikacji — biblioteka, odtwarzacz
  i import działają dalej.
- Podgląd: `YoutubeDL.getInfo(url)` (tytuł, miniatura, czas, autor, realne wysokości
  formatów). Bezpośrednie linki do plików: podgląd z nagłówków HTTP (HEAD) i pobieranie
  własnym silnikiem HTTP (postęp/prędkość/ETA/anulowanie) — ścieżka pewna i fallback.
- MP4: selektor `bestvideo[height<=H][ext=mp4]+bestaudio[ext=m4a]/best[height<=H][ext=mp4]/…`
  + `--merge-output-format mp4`; MP3: `bestaudio/best` + `--extract-audio --audio-format mp3
  --audio-quality 0`. Zawsze `--no-playlist`. Wyjście do prywatnego folderu z sanityzowaną,
  unikalną nazwą pliku.
- Postęp z callbacku `execute(request, processId, callback)` (procent, ETA, prędkość
  parsowana z linii logu); anulowanie przez `destroyProcessById`. Błędy mapowane na
  czytelne komunikaty po polsku (prywatny/wiekowy/logowanie/403/sieć/…).

### Prywatna biblioteka (priorytet briefu)
- Pliki: `filesDir/videos`, miniatury `filesDir/thumbs`, metadane SQLite.
  Nic nie trafia do galerii automatycznie; eksport tylko na żądanie przez MediaStore
  (`Movies/VideoSaver`, `Music/VideoSaver`, `IS_PENDING` na API 29+), pojedynczo i wsadowo.
- Udostępnianie przez własny provider (grant URI), zmiana nazwy (plik + baza),
  usuwanie z potwierdzeniem, sortowanie/filtry/wyszukiwarka, rozmiar pliku,
  łączna zajętość i wolne miejsce (StatFs).
- Import z telefonu przez SAF (`ACTION_OPEN_DOCUMENT`, wiele plików) — kopia do biblioteki,
  oryginał nietknięty, miniatura i czas z `MediaMetadataRetriever`.

### Interfejs
- Ciemny motyw czarny/grafit, akcent `#FF2E63 → #FF6B35`, zaokrąglone karty i przyciski,
  dolna nawigacja Strona główna / Pobrane / Więcej z równymi ikonami i bezpiecznym
  marginesem nad paskiem systemowym (insets). 3 motywy (różowo-czerwony, fioletowy,
  turkusowy) zapisywane w ustawieniach.
- Ikona adaptacyjna: ciemne tło, różowy znak play z białą strzałką pobierania
  (wektor + podgląd `assets/videosaver-icon.png`).
- Udostępnianie linku do aplikacji: `ACTION_SEND text/plain` → podgląd od razu.
- Ustawienia: domyślna jakość/format, powiadomienia, oszczędzanie danych (cap 480p),
  tylko Wi-Fi (realnie sprawdzane przed pobraniem), lokalizacja zapisu (informacja
  o prywatnym folderze + eksporcie), zarządzanie pamięcią, historia (sukcesy/błędy,
  czyszczenie nieudanych i całej), pomoc, polityka prywatności, o aplikacji (GPL-3.0).

## Weryfikacja przed dostawą (co naprawdę sprawdzono)
- **Testy logiki na JVM: 66 OK / 0 FAIL** (`tests/LogicTest.kt`): rozpoznawanie platform,
  wyciąganie URL, sanityzacja i unikalność nazw, formatowanie rozmiaru/czasu/ETA,
  selektory formatów yt-dlp, cap jakości, dostępne wysokości, parsowanie prędkości
  z logu, filtrowanie/sortowanie, komunikaty błędów, MIME.
- **Silnik na hoście:** binarka yt-dlp z AAR (2025.11.12) uruchomiona pod Pythonem hosta;
  na lokalnym serwerze HTTP z wygenerowaną próbką MP4 zweryfikowano dokładnie te same
  selektory co w aplikacji: pobranie MP4 (720p selector + merge) oraz ekstrakcję MP3
  przez FFmpeg. Format linii postępu zgodny z parserem prędkości.
- **APK:** podpis v2+v3 (`apksigner verify` OK), `aapt2 dump badging`
  (pakiet/wersja/min/target), zawartość APK (dex, `lib/arm64-v8a/*`, `res/raw/ytdlp`),
  manifest (`extractNativeLibs=true`, typ serwisu, provider). Własny keystore
  `build-manual/videosaver.keystore` (hasła w `signing.properties`, poza README) —
  zachowany do aktualizacji. `build-manual/build.sh` odtwarzalny (pobiera brakujące
  zależności z Maven Central).
- **NIE zweryfikowano bez telefonu:** pierwsze prawdziwe pobranie z YouTube/TikToka/
  Instagrama (inicjalizacja Pythona/FFmpeg na urządzeniu, ewentualne blokady platform,
  PO token YouTube), wygląd UI na ekranie A25, odtwarzacz, eksport do galerii,
  powiadomienia. To sprawdza Antoni wg listy poniżej — nie twierdzimy, że pobieranie
  z platform działa, dopóki nie przejdzie testu na telefonie.

## Znane ograniczenia
- Filmy prywatne, wiekowe, wymagające logowania/cookies — nie pobiorą się
  (świadomie, bez omijania zabezpieczeń). Komunikat w aplikacji mówi to wprost.
- YouTube czasem wymaga PO tokena / blokuje część formatów; aktualizacja silnika
  (nightly) zwykle pomaga, ale nie gwarantuje działania każdej platformy zawsze.
- Brak publikacji w Google Play (polityka sklepu dla downloaderów) — dystrybucja APK.
- Odtwarzacz MediaPlayer: nietypowe kodeki/kontenery (część MKV/AV1) mogą się nie
  odtwarzać w aplikacji mimo poprawnego pobrania.
- Tylko arm64-v8a (świadomie, mniejszy APK); na telefonach 32-bitowych nie zadziała.
- Lokalizacja zapisu jest stała (prywatny folder aplikacji) — to wymóg priorytetu
  briefu; „wybór lokalizacji” realizuje eksport do galerii.

## Lista testów dla Antoniego (Galaxy A25 5G)
1. Instalacja APK (zgoda na instalację z tego źródła), ikona na ekranie głównym.
2. Pierwsze uruchomienie: zgoda na powiadomienia; status silnika zmienia się na
   „gotowy/aktualny” (pierwsza aktualizacja yt-dlp może potrwać kilkanaście sekund).
3. Link z YouTube: „Sprawdź link” (podgląd + jakości), potem „Pobierz” MP4 720p —
   postęp %, prędkość, ETA; po zakończeniu plik w zakładce Pobrane.
4. Ten sam lub inny link jako MP3 — plik audio z okładką w bibliotece.
5. Link z TikToka (i ewentualnie Instagrama) — podgląd i pobranie.
6. Bezpośredni link do pliku MP4 — podgląd z rozmiarem i pobranie.
7. Anulowanie w trakcie pobierania (przycisk w aplikacji i akcja w powiadomieniu);
   brak pliku .part w bibliotece, wpis „anulowano” w historii.
8. Zamknięcie aplikacji podczas pobierania — pobieranie trwa w tle, powiadomienie
   o zakończeniu.
9. Biblioteka po restarcie telefonu/aplikacji — pliki i miniatury na miejscu;
   **przed eksportem pliku nie ma w galerii**.
10. „Zapisz w galerii” pojedynczo i wsadowo (przytrzymaj karty) — album VideoSaver
    w galerii; udostępnianie pliku; zmiana nazwy; usuwanie.
11. Odtwarzacz: play/pauza, przewijanie, ±10 s, głośność, jasność, pełny ekran,
    wyjście w połowie i wznowienie od zapamiętanej pozycji; MP3 z okładką.
12. Udostępnij link z aplikacji YouTube do VideoSaver — podgląd pojawia się od razu.
13. Import pliku z telefonu; wyszukiwarka, filtry, sortowanie; motyw w ustawieniach;
    tryb „tylko Wi-Fi” przy wyłączonym Wi-Fi pokazuje czytelny błąd.

## v1.0.1 (2026-12-12, po zrzutach Antoniego z Galaxy A25)

Uwaga Antoniego: „Za dużo pustego miejsca zostawiasz, najlepiej jakby wszystko
bez przewijania w dół na głównej się zmieściło”. Na zrzutach v1.0 działała
(silnik zaktualizowany do 2026.12.10.232943, platforma rozpoznana: YouTube),
ale karta linku i karta formatu były ogromne, pole linku niewidoczne,
a przycisku MP3 nie było widać.

**Przyczyna (nie kosmetyka):** pomocnicza funkcja `lp()` domyślnie ustawiała
szerokość `MATCH_PARENT`. W poziomych wierszach przycisk „Wklej” wypychał pole
linku do zerowej szerokości (długi URL zawijał się w niewidocznym polu
i rozciągał kartę w pionie), a chip MP3 był wypychany poza ekran i jego
zawijany tekst rozciągał kartę „Format”. Poprawka: `lpWrap()`/`lpWeight()`
dla dzieci wierszy poziomych (ekran główny, filtry biblioteki, podgląd,
pobierania) + ostrzeżenie w komentarzu przy `lp()`.

**Kompaktowy ekran główny** (ten sam styl, dolny pasek bez zmian):
nagłówek 42 dp, tytuł 20 sp maks. 2 linie, opis maks. 2 linie, chipy źródeł
33 dp, karta linku z polem 54 dp (maks. 2 linie, placeholder) i przyciskiem
„Wklej” 84×54 dp w tym samym wierszu, „Rozpoznano: …” w wierszu tytułu karty,
format jako segmented MP4/MP3 obok siebie (oba widoczne, wybrany w gradiencie),
jakość w jednym wierszu z etykietą, „Sprawdź link”/„Pobierz” 50 dp w wierszu,
import 44 dp, status silnika i zastrzeżenie po jednej linii.
Podgląd kompaktowy (miniatura 96×60 dp, tytuł maks. 2 linie); gdy pojawia się
podgląd albo aktywne pobieranie, wstęp (tytuł/opis/źródła) się zwija, więc
ekran nadal mieści się bez przewijania. ScrollView zostaje tylko jako
zabezpieczenie na mniejsze ekrany/klawiaturę. Przy okazji: kompaktowe wiersze
aktywnych pobrań (anulowanie jako chip), mniejsze paddingi kart i wierszy
ustawień; Pobrane/Więcej/odtwarzacz sprawdzone — nie miały rozciągniętych kart
(poza chipami filtrów, poprawionymi na `lpWrap()`).

**Budżet wysokości ekranu głównego (dp):** padding 24 + nagłówek 42 +
tytuł 58 + opis 37 + źródła 43 + karta linku 115 + format/jakość 127 +
akcje 60 + import 52 + status 26 + zastrzeżenie 19 ≈ **607 dp** przy
ok. 640–700 dp dostępnych na Galaxy A25 (1080×2340 minus pasek statusu,
dolny pasek aplikacji i pasek systemowy). Z podglądem: wstęp zwinięty
(−138 dp), podgląd +90 dp ⇒ ok. 559 dp.

versionName 1.0.1, versionCode 2, ten sam pakiet i keystore — aktualizacja
z zachowaniem danych i biblioteki. Testy logiki nadal 66 OK / 0 FAIL.
Do sprawdzenia przez Antoniego: cała główna bez przewijania, widoczne pole
linku i przycisk MP3, podgląd po „Sprawdź link”.


## v1.1.0 (2026-12-13) — playlisty i ikony

- **Playlisty bez przełącznika:** `PlaylistLogic.looksLikePlaylist()` wykrywa link
  z parametrem `list=` albo ścieżką playlist/sets/album/showcase. Zwykły film
  pobiera się od razu jak wcześniej. Link playlisty: `Engine.fetchPlaylist()`
  wykonuje yt-dlp `--flat-playlist --dump-single-json --playlist-end 201`
  (bez pobierania mediów), JSON parsuje czysty `PlaylistLogic.parsePlaylistJson()`
  z własnym mini-parserem JSON (`MiniJson`, testowany na JVM na próbce).
  Okienko „To jest playlista (N filmów)”: Tylko ten film (gdy link ma `v=`),
  Wybierz filmy (lista z checkboxami, miniaturami i czasami, zaznacz/odznacz
  wszystkie, licznik), Cała playlista. Limit 200 pozycji — dłuższa playlista
  pobiera pierwsze 200 z komunikatem. Link, który tylko wygląda na playlistę
  (silnik nie zwraca listy albo <2 pozycji), pobiera się normalnie jako jeden film.
  Błąd sprawdzania (np. brak internetu) przy linku z filmem oferuje
  „Pobierz tylko ten film”.
- **Paczka pobrań:** zadania playlisty mają `batchId`; `BatchTracker` liczy
  wyniki, błąd/anulowanie jednego filmu nie zatrzymuje kolejki, na końcu jedno
  podsumowanie w historii i powiadomieniu (bez powiadomień per plik).
  Kolejka >5 zadań pokazuje jedną kartę podsumowania z „Anuluj kolejkę”
  zamiast setek kart. Pojedyncze pozycje nadal pobierane z `--no-playlist`.
- **Ikony aplikacji:** 8 wariantów kolorystycznych tego samego designu
  (oryginalna, czarna, różowa, biała, niebieska, fioletowa, zielona, złota)
  jako adaptacyjne foreground/background (wektory generowane z tego samego
  kształtu) + `activity-alias` w manifeście, dokładnie jeden włączony naraz.
  Zmiana w Więcej → Ikona aplikacji: najpierw włączany nowy alias, potem
  wyłączane pozostałe (`DONT_KILL_APP`), wybór zapisany w `Prefs.iconVariant`.
  MainActivity nie ma już filtra LAUNCHER — wejście z launchera idzie przez aliasy.
- Testy logiki: 107 OK / 0 FAIL (playlisty, limit, paczka, ikony).
  Prawdziwe pobranie playlisty i zmiana ikony w launcherze Samsunga
  do weryfikacji na Galaxy A25.

## v1.2.0 „giga wersja" (2026-12-13, versionCode 4)

Decyzje Antoniego: „Sam baner, a edytor i wszystko ma być za zero" + „zrób teraz
jedną giga wersję apki". Jedyna reklama: banner Start.io App ID **211364845**
w zakładkach Biblioteka i Ustawienia. Bez rewarded/interstitiali/native/Premium.

### Technologia (uczciwie)
Natywne widoki Kotlin + SQLite + foreground Service, budowa ręczna
(`build-manual/build.sh`, Gradle daemon nie działa w środowisku; pliki Gradle
zaktualizowane dla Android Studio). Odpowiedniki briefu: Compose → natywne
widoki programowe, Room → SQLiteOpenHelper z migracjami, WorkManager →
foreground Service + AlarmManager (niedokładne alarmy), Media3/ExoPlayer →
VideoView/MediaPlayer + MediaSession frameworkowa. Nie udajemy użycia
bibliotek, których nie ma w APK.

### Wdrożone
- 5 zakładek: Główna / Pobieranie / Biblioteka / Narzędzia / Ustawienia;
  motyw ciemny (3 palety)/jasny/systemowy, kolor przewodni (8), zaokrąglone
  karty, animacje przejść, ekran główny bez przewijania.
- Pobieranie: serwisy yt-dlp (YouTube/TikTok/Instagram/Facebook/X/Reddit/Vimeo…),
  MP4/MKV, MP3/M4A/OPUS/FLAC/WAV z jakością, 360p–4K wg źródła, playlisty,
  wiele linków, fragment od–do, napisy (język, auto, osadzane/osobny SRT),
  metadane/okładka, rozdziały, SponsorBlock, szablony nazw, równoległe fragmenty,
  limit prędkości, duplikaty/archiwum, incognito, podgląd z rozmiarem,
  folder eksportu (galeria albo SAF), szybka karta z udostępniania,
  wykrywanie schowka (opt-in, tylko przy otwartej aplikacji), widget.
- Menedżer: równoczesne 1–3 (domyślnie 1), kolejka z priorytetami i ↑/↓,
  pauza/wznowienie (yt-dlp `--continue`, pliki bezpośrednie Range), pauza/wznów
  wszystkich, auto-ponawianie błędów sieciowych 0–3 z backoffem, prędkość/ETA,
  powiadomienia z akcjami, historia z „Ponów", trwała kolejka JSON w prefs
  (poza incognito), statystyki.
- Harmonogram: godzina startu, tylko Wi-Fi, tylko ładowarka, dozwolone godziny
  (też przez północ), anulowanie zaplanowanych; alarmy niedokładne
  (`setAndAllowWhileIdle`), odmowa startu FGS w tle → powiadomienie
  „Pobierz teraz". Bez BOOT_COMPLETED (świadomie).
- Biblioteka: siatka/lista, foldery/kolekcje (+ukryte), tagi, sortowanie
  data/nazwa/rozmiar/długość, wyszukiwarka, filtry, zaznaczanie wielu,
  masowe usuwanie/eksport, informacje o pliku, identyczne pliki
  (rozmiar+nazwa bazowa albo URL+format), przenoszenie, auto-porządkowanie.
  Baza v2→v3: folders + media.folder_id/tags, migracja idempotentna,
  dane z v1.1.0 zachowane.
- Odtwarzacz: pełny ekran, gesty głośności/jasności, ±10 s podwójnym
  stuknięciem, prędkość, wznawianie, napisy .srt/.vtt przy filmie,
  auto-obracanie, PiP z akcją play/pauza; audio w tle (AudioPlayerService,
  MediaSession, powiadomienie/ekran blokady/słuchawki, kolejka, repeat/shuffle,
  prędkość, audio focus).
- Narzędzia: edytor (przycinanie z klatkami i podglądem fragmentu, prędkość,
  MP3, kompresja z szacowanym rozmiarem, obrót/kadr, głośność; kopia do
  biblioteki), konwerter MP4/MKV/MP3/M4A/OPUS/FLAC/WAV, miniatura z klatki
  do galerii, napisy (pobieranie/import/eksport SRT/VTT), Wi-Fi share
  (lokalny HTTP z kodem, tylko LAN, po włączeniu), listy linków import/eksport,
  kopia zapasowa JSON (bez PIN-u).
- Prywatność: PIN (SHA-256, blokada lokalna UI, nie szyfrowanie plików),
  biometria frameworkowa, ukrywanie folderów, usuwanie historii, czyszczenie
  cache, bez rejestracji.
- Banner Start.io SDK 5.5.2 jak w ZyskFlip/ReflexX: zgoda przy pierwszym
  uruchomieniu, „Prywatność reklam" w Ustawieniach, splash/return wyłączone,
  auto-init provider usunięty, banner widoczny dopiero po załadowaniu.

### Świadomie pominięte (z powodami, kandydaci na później)
- Synchronizacja chmurowa — brak serwera/konta; zastąpiona kopią zapasową
  pliku JSON i listami linków.
- Kod QR dla Wi-Fi share — brak biblioteki QR; pokazywany link z kodem
  do skopiowania.
- Cookies/logowanie, własne komendy yt-dlp, terminal, aria2c, teksty piosenek,
  DeArrow, obserwowanie kanałów — ryzyko/zakres (jak w pakiecie Seal/YTDLnis).
- Napisy osadzone w kontenerze w odtwarzaczu — tylko zewnętrzne .srt/.vtt.
- Dokładne alarmy harmonogramu — wymagałyby uprawnienia SCHEDULE_EXACT_ALARM;
  godzina startu orientacyjna.
- Kopia zapasowa nie obejmuje folderów/tagów/przypisań (tylko ustawienia
  i historia).

### Weryfikacja
- Testy logiki: patrz raport (moduły: edytor, opcje pobierania, biblioteka/PIN).
- ffmpeg na hoście: przycinanie, prędkość, MP3, kompresja, obrót/kadr,
  głośność, konwerter MKV/FLAC/WAV/OPUS/M4A — czasy i pliki poprawne.
  Uwaga: `-ss/-t` przed `-i`, inaczej psuje przycinanie+prędkość.
- yt-dlp na hoście niedostępny — argumenty opcji pokryte testami jednostkowymi
  budowania komendy; prawdziwe pobrania do weryfikacji na Galaxy A25.
- Prawdziwe reklamy Start.io mogą początkowo nie być serwowane nowej aplikacji.

## v1.2.1 poprawka wyglądu (2026-12-13, versionCode 5)

Po zrzutach Antoniego z Galaxy A25 (dialog playlisty 158 filmów, zakładka
Narzędzia) — wyłącznie wygląd, funkcje bez zmian:

- Nowy wspólny komponent `Dialogs.kt` (`VsDialog.Builder`, API zgodne
  z dotychczasowymi wywołaniami AlertDialog): karta zgodna z motywem
  (ciemny/jasny/systemowy + kolor przewodni), zaokrąglenia 26 dp, gradientowy
  kafelek z ikoną dobieraną do tematu, przyciski jako pełne pigułki jeden pod
  drugim (główna akcja gradientem akcentu, drugorzędne z ramką, „Anuluj"
  dyskretny), listy wyboru/pojedynczego i wielokrotnego wyboru jako karty,
  spinner w kafelku przy dialogach ładowania (np. „Sprawdzam playlistę…"),
  animacja wejścia (zoom + uniesienie + fade). Podmienione WSZYSTKIE dialogi:
  playlista i wybór filmów, potwierdzenia, PIN, błędy, menu plików, zgoda
  reklam, edytor, odtwarzacz.
- Zakładka Narzędzia: każda karta z własnym kolorem (Edytor różowy, Konwerter
  fioletowy, Miniatura pomarańczowa, Napisy turkusowe, Wi-Fi niebieskie, Listy
  linków zielone) — gradientowy kafelek z ikoną, subtelny gradient tła karty,
  przycisk w kolorze narzędzia, etykieta „ZA DARMO".
- Nagłówki zakładek Pobieranie/Biblioteka/Narzędzia/Ustawienia z gradientowymi
  kafelkami ikon; karty w całej aplikacji z subtelnym gradientem i cieniem;
  dolna nawigacja: aktywna zakładka jako gradientowa pigułka z białą ikoną;
  znaczki platform na Głównej w kolorach platform; chevrony ustawień
  w kolorowych kółkach.
- Weryfikacja: testy logiki 218 OK / 0 FAIL, apksigner v2+v3, ten sam
  certyfikat co v1.0–v1.2.0, badging vc5/1.2.1. Podglądy (makiety renderowane
  programowo, nie zrzuty z urządzenia): `assets/preview-v121/`.

## v1.2.2 zgodność kodeków (2026-12-13, versionCode 6)

Objaw zgłoszony przez Antoniego: teledysk „Beat It" z YouTube odtwarza się
na Galaxy A25 z czarnym ekranem, dźwięk działa.

Przyczyna: selektor MP4 filtrował tylko po kontenerze (`bestvideo[ext=mp4]`),
a YouTube serwuje część filmów w AV1/VP9 także w kontenerze MP4. Galaxy A25
(Exynos 1280) nie ma sprzętowego dekodera AV1, więc MediaPlayer gra sam
dźwięk. Sam programowy dekoder AV1 z AOSP w praktyce nie wystarcza
odtwarzaczowi przy rozdzielczościach z YouTube.

Naprawa:
- Selektory (`Logic.mp4FormatSelector`, `DownloadLogic.videoSelector` dla
  MKV) przy włączonej zgodności (nowe ustawienie „Preferuj zgodność
  odtwarzania (H.264)", `Prefs.preferCompatCodecs`, domyślnie ON) wybierają
  `bv*[vcodec^=avc1]+ba[acodec^=mp4a]` z fallbackami avc1 → ext=mp4/m4a →
  dowolny format. H.264 na YouTube zwykle kończy się na 1080p, więc przy
  1440p/4K zgodny selektor świadomie schodzi do najlepszego avc1, a UI
  pokazuje przy wyborze jakości uczciwą informację
  (`DownloadLogic.highQualityCodecNote`). Wyłączenie zgodności wraca do
  starych selektorów (najlepsza jakość bez względu na kodek).
- Nowy moduł `Compat.kt`: `CodecLogic` (czysta logika: nazwy kodeków,
  `likelyBlackScreen`, argumenty konwersji), `MediaProbe` (MediaExtractor +
  MediaCodecList — czy jest sprzętowy dekoder dla ścieżki wideo),
  `CompatConvert` (konwersja ffmpeg do MP4 libx264/AAC z postępem i
  anulowaniem; kopia do biblioteki z dopiskiem „ (H.264)", oryginał zostaje,
  folder/tagi/źródło zachowane).
- Odtwarzacz: przed startem probe kodeka; niezgodny → dialog „Ten plik ma
  kodek, którego telefon nie odtwarza" z opcjami „Konwertuj do MP4 (H.264)”
  (po konwersji odtwarza kopię) i „Pobierz ponownie w zgodnym formacie”
  (gdy znany link źródłowy; kolejka, MP4 do 1080p, force mimo duplikatu).
  Ten sam dialog przy braku obrazu po onPrepared (videoWidth=0) i przy
  błędzie odtwarzania wideo.
- Biblioteka: menu pliku ma „Konwertuj do MP4 (H.264)” dla filmów;
  Szczegóły pliku pokazują kodek wideo (z rozdzielczością), kodek dźwięku
  i zgodność odtwarzania na tym telefonie.
- Weryfikacja: testy logiki 250 OK / 0 FAIL (selektory avc1/aac, fallbacki,
  jakości, notka >1080p, nazwy kodeków, likelyBlackScreen, argumenty
  konwersji); konwersja na hoście na wygenerowanej próbce AV1+Opus
  (640×360, 4 s) dokładnie argumentami aplikacji → MP4 H.264+AAC 640×360,
  4,0 s, postęp -progress działa. yt-dlp na hoście niedostępny — selektory
  pokryte testami jednostkowymi; prawdziwe pobranie „Beat It” i konwersja
  starego pliku do weryfikacji na Galaxy A25.
