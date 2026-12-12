# VideoSaver na macOS — prywatna biblioteka filmów

Wersja tylko dla Antoniego, poza App Store. Jedna **uniwersalna** paczka działa
i na Macach z procesorem Intel, i na Apple Silicon (M1/M2/M3/M4) — nie musisz
sprawdzać, jaki masz czip.

## Wymagania

- **macOS 10.15 Catalina lub nowszy** (Intel albo Apple Silicon).
- Przykład: MacBook Pro 2013 z Cataliną 10.15 albo Big Sur 11 — działa.
- Starsze systemy (Mojave 10.14 i niżej) nie zadziałają — trzeba zaktualizować macOS.
- Uwaga: na Apple Silicon scalanie filmów i ekstrakcja MP3 (ffmpeg) wymagają
  macOS 12 Monterey lub nowszego; na Intelu pełna funkcja działa już na Catalinie.

## Instalacja (krok po kroku)

1. Pobierz plik **`VideoSaver-mac-universal.zip`** (ok. 250 MB).
2. Kliknij go dwukrotnie, żeby rozpakować — powstanie **VideoSaver.app**.
3. Przeciągnij **VideoSaver.app** do folderu **Aplikacje**.
4. Pierwsze uruchomienie: kliknij aplikację **prawym przyciskiem myszy**
   (albo z klawiszem Control) i wybierz **„Otwórz”**, a potem potwierdź „Otwórz”.
   To normalne dla aplikacji spoza App Store — macOS pyta tylko raz.
   - Jeśli macOS nadal blokuje: **Ustawienia systemowe → Prywatność i ochrona**
     → na dole przy komunikacie o VideoSaver kliknij **„Otwórz mimo to”**.
   - Ostateczność (Terminal): `xattr -dr com.apple.quarantine /Applications/VideoSaver.app`
5. Gotowe. Przy kolejnych uruchomieniach otwierasz normalnie, np. z Launchpada.

## Jak używać

1. Skopiuj link do filmu (YouTube, TikTok, Instagram, X, Facebook, Vimeo
   albo bezpośredni link do pliku MP4/MP3).
2. Wklej go na stronie głównej (Cmd+V), przeciągnij na okno albo kliknij „Wklej”.
3. Wybierz **MP4** albo **MP3** i jakość z listy, a potem kliknij **„Pobierz”**
   (albo naciśnij Enter). Po pobraniu zakładka **Pobrane** w pasku bocznym
   podświetli się z liczbą nowych plików — podświetlenie znika po wejściu w nią.
4. Film zapisze się **tylko w prywatnej bibliotece aplikacji** — nie pojawi się
   w Zdjęciach, Filmach ani Pobranych.
5. W zakładce **Pobrane** możesz odtwarzać, wyszukiwać, zaznaczać wiele plików
   (Cmd/Shift-klik) i eksportować je do folderu **Filmy/VideoSaver**
   (muzyka: **Muzyka/VideoSaver**) albo w dowolne miejsce przez „Eksportuj jako…”.

Silnik pobierania (yt-dlp) aktualizuje się sam w tle; ręcznie zrobisz to
w zakładce **Więcej → Aktualizuj silnik pobierania**.

## Ważne

- Pobieraj tylko własne materiały i takie, do których masz prawa.
  Szanuj prawa autorskie i regulaminy platform.
- Filmy prywatne, z ograniczeniem wiekowym i wymagające zalogowania
  nie pobiorą się — VideoSaver nie omija zabezpieczeń platform.
- Aplikacja nie ma konta ani analityki; wszystko dzieje się lokalnie na Twoim Macu.
