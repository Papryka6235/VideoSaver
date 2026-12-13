# VideoSaver

![VideoSaver](assets/banner.svg)

VideoSaver to aplikacja na Androida do pobierania filmów i muzyki z linków (m.in. YouTube, TikTok, Instagram, Facebook, X, Reddit, Vimeo i inne platformy obsługiwane przez yt-dlp) do **prywatnej biblioteki w aplikacji**. Pobrane pliki nie trafiają automatycznie do galerii telefonu — eksportujesz je tam dopiero wtedy, gdy sam tak zdecydujesz. W jednym miejscu masz downloader, menedżer pobierania, bibliotekę multimediów, odtwarzacz i darmowy edytor.

**Cała aplikacja jest darmowa** — bez Premium i subskrypcji. Jedyna reklama to mały banner w zakładkach Biblioteka i Ustawienia.

## ⬇️ Jak pobrać aplikację

### **[Pobierz VideoSaver na Androida (videosaver.apk)](https://github.com/Papryka6235/VideoSaver/releases/latest/download/videosaver.apk)**

Instalacja krok po kroku:

1. Kliknij link powyżej i pobierz plik `videosaver.apk` na telefon.
2. Otwórz pobrany plik (w powiadomieniu o pobraniu albo w folderze Pobrane).
3. Jeśli telefon zapyta o zgodę na instalowanie aplikacji z przeglądarki, zezwól na to — aplikacji nie ma w Google Play, instaluje się bezpośrednio z pliku APK.
4. Kliknij **Zainstaluj**, a po zakończeniu **Otwórz** i zezwól na powiadomienia (postęp pobierania).
5. Przy pierwszym uruchomieniu silnik pobierania (yt-dlp) przygotuje się sam — poczekaj, aż status na ekranie głównym pokaże „Silnik pobierania gotowy/aktualny”.
6. Wklej link do filmu, wybierz format i jakość i kliknij **Pobierz**.

Aktualizacje instaluje się tak samo — nowszy plik APK nadpisuje aplikację, a biblioteka, historia i ustawienia zostają. Wymagania: Android 8.0 lub nowszy, procesor arm64 (np. Galaxy A25 5G). APK ma ok. 56 MB, bo zawiera silnik yt-dlp z Pythonem i FFmpeg.

## Funkcje (v1.2.2)

Nawigacja dolna — 5 zakładek: **Główna / Pobieranie / Biblioteka / Narzędzia / Ustawienia**. Motyw ciemny, jasny i systemowy, kolor przewodni do wyboru, ekran główny kompaktowy bez przewijania. Od v1.2.1: profesjonalne wyskakujące okienka w stylu aplikacji (gradientowy kafelek z ikoną, przyciski-pigułki, animacja wejścia), kolorowe karty w zakładce Narzędzia, gradientowe nagłówki zakładek i aktywna zakładka dolnej nawigacji jako gradientowa pigułka. Od v1.2.2: naprawa czarnego ekranu w odtwarzaczu — pobieranie preferuje kodeki zgodne z telefonem (**H.264 + AAC**), a plik w nieobsługiwanym kodeku (np. AV1) pokazuje dialog z konwersją do MP4 (H.264) zamiast samego dźwięku bez obrazu.

- **Pobieranie z linków** — YouTube, TikTok, Instagram, Facebook, X, Reddit, Vimeo, SoundCloud, bezpośrednie pliki i inne serwisy obsługiwane przez yt-dlp. Rozpoznawanie platformy, podgląd przed pobraniem (miniatura, tytuł, długość, prawdziwe rozdzielczości i rozmiary), film **MP4/MKV 360p–4K** zależnie od źródła, dźwięk **MP3/M4A/OPUS/FLAC/WAV** z wyborem jakości. Opcje nieobsługiwane przez źródło nie są pokazywane.
- **Playlisty i wiele linków** — po wklejeniu linku z playlistą aplikacja pyta: **Cała playlista**, **Wybierz filmy** albo **Tylko ten film** (maks. 200 filmów). Wklejanie wielu linków naraz, pobieranie fragmentu filmu od–do, szybka karta pobierania z menu udostępniania i opcjonalne wykrywanie linku ze schowka.
- **Napisy, SponsorBlock i metadane** — napisy z wyborem języka osadzane w filmie albo jako osobny plik .srt (także automatyczne), wycinanie/oznaczanie segmentów sponsorowanych, metadane i okładka w plikach audio, rozdziały w filmach, szablony nazw plików, wykrywanie duplikatów, tryb incognito.
- **Menedżer pobierania** — równoczesne pobrania (limit 1–3), kolejka z priorytetami i przesuwaniem, pauza/wznowienie (dokańcza plik częściowy), anulowanie, automatyczne ponawianie błędów, prędkość/ETA/procent, powiadomienia z akcjami, historia z ponawianiem jednym tapnięciem, statystyki pobranych danych i zajętego miejsca, limit prędkości. Kolejka przetrwa zamknięcie aplikacji.
- **Harmonogram** — godzina rozpoczęcia, tylko Wi-Fi, tylko na ładowarce, dozwolone godziny pobierania, anulowanie zaplanowanych zadań.
- **Prywatna biblioteka** — pliki wyłącznie w folderze aplikacji, **poza galerią telefonu**; eksport do galerii albo wybranego folderu tylko na żądanie, pojedynczo i wsadowo. Widok siatki i listy, miniatury, własne foldery/kolekcje (także ukryte), tagi, sortowanie, wyszukiwarka, filtry formatu, zaznaczanie wielu, informacje o pliku, wykrywanie identycznych plików, przenoszenie między folderami, automatyczne porządkowanie, import pliku z telefonu.
- **Odtwarzacz** — wideo na pełnym ekranie, gesty głośności/jasności, podwójne stuknięcie ±10 s, prędkość 0,5–2×, wznawianie pozycji, napisy z pliku .srt/.vtt, auto-obracanie, **Picture-in-Picture**; audio w tle ze sterowaniem z powiadomienia i ekranu blokady, kolejka utworów, powtarzanie i odtwarzanie losowe. Wykrywa nieobsługiwany kodek wideo i proponuje konwersję do MP4 (H.264) albo ponowne pobranie w zgodnym formacie; szczegóły pliku pokazują kodeki i zgodność odtwarzania.
- **Narzędzia — darmowe, na telefonie** — edytor: przycinanie z podglądem fragmentu, prędkość, wyciągnięcie MP3, kompresja z szacowanym rozmiarem, obrót i kadrowanie 16:9/9:16/1:1, głośność/wyciszenie (zapis kopii, oryginał zostaje); konwerter MP4/MKV/MP3/M4A/OPUS/FLAC/WAV; miniatura z wybranej klatki; napisy — pobieranie, import i eksport SRT/VTT; udostępnianie plików przez Wi-Fi w sieci domowej; import/eksport list linków.
- **Prywatność** — bez rejestracji i konta, pliki nie wychodzą na serwery, blokada **PIN** i odblokowanie **biometrią**, ukrywanie folderów, usuwanie historii, czyszczenie pamięci podręcznej, kopia zapasowa ustawień i historii do pliku JSON.
- **Ikona aplikacji do wyboru** — 8 kolorów tego samego designu: oryginalna, czarna, różowa, biała, niebieska, fioletowa, zielona i złota (Ustawienia → Ikona aplikacji), żeby pasowała do obudowy i motywu telefonu.
- **Widget** „Wklej i pobierz” na ekran główny, **aktualizacja silnika** yt-dlp w aplikacji, ustawienia domyślnego formatu/jakości, tylko Wi-Fi, oszczędzania danych i powiadomień.
- **Reklamy** — jedyna reklama to mały banner Start.io w zakładkach Biblioteka i Ustawienia. Bez reklam pełnoekranowych, bez odblokowywania funkcji reklamą, bez Premium.

![Ekran główny](assets/ekran-glowny.svg) ![Pobieranie](assets/pobieranie.svg) ![Biblioteka](assets/biblioteka.svg) ![Dialog playlisty](assets/playlista.svg) ![Narzędzia](assets/narzedzia.svg) ![Ustawienia i ikony](assets/ustawienia.svg)

*Grafiki to makiety interfejsu odtworzone z rzeczywistego układu i kolorów aplikacji.*

## Ważne

Pobieraj wyłącznie własne materiały i takie, do których masz prawa. Szanuj prawa autorskie i regulaminy platform. Aplikacja nie omija zabezpieczeń ani DRM — filmy prywatne, z ograniczeniem wiekowym i wymagające logowania mogą się nie pobrać. Aplikacja nie jest powiązana z YouTube, TikTokiem, Instagramem ani innymi platformami.

Aplikacji nie ma w Google Play (jak innych downloaderów opartych o yt-dlp, np. Seal) — dlatego instaluje się ją z pliku APK z tego repozytorium.

## Kod źródłowy

Kod aplikacji jest w folderze [`android/`](android/). Silnik pobierania: [youtubedl-android](https://github.com/yausername/youtubedl-android) (yt-dlp + FFmpeg), aktualizacja silnika w aplikacji.

## Licencje

VideoSaver: **GPL-3.0** (zob. [LICENSE](LICENSE)), zgodnie z licencją biblioteki youtubedl-android. Składniki: yt-dlp (Unlicense), FFmpeg (LGPL/GPL).
