package pl.antoni.videosaver

var ok = 0
var fail = 0

fun check(name: String, cond: Boolean) {
    if (cond) { ok++; println("OK   $name") } else { fail++; println("FAIL $name") }
}

fun item(id: Long, title: String, audio: Boolean, size: Long, created: Long) =
    MediaItem(id, title, "$title.mp4", "/x/$title.mp4", null, "YouTube", null,
        if (audio) "mp3" else "mp4", 60_000, size, created, 0, audio)

fun main() {
    // rozpoznawanie platformy
    check("youtube watch", Logic.detectPlatform("https://www.youtube.com/watch?v=abc") == Platform.YOUTUBE)
    check("youtu.be", Logic.detectPlatform("https://youtu.be/abc") == Platform.YOUTUBE)
    check("youtube shorts", Logic.detectPlatform("https://youtube.com/shorts/xyz") == Platform.YOUTUBE)
    check("tiktok", Logic.detectPlatform("https://www.tiktok.com/@user/video/123") == Platform.TIKTOK)
    check("tiktok vm", Logic.detectPlatform("https://vm.tiktok.com/ZMabc/") == Platform.TIKTOK)
    check("instagram reel", Logic.detectPlatform("https://www.instagram.com/reel/ABC/") == Platform.INSTAGRAM)
    check("x", Logic.detectPlatform("https://x.com/user/status/1") == Platform.X)
    check("twitter", Logic.detectPlatform("https://twitter.com/user/status/1") == Platform.X)
    check("facebook", Logic.detectPlatform("https://www.facebook.com/watch/?v=1") == Platform.FACEBOOK)
    check("fb.watch", Logic.detectPlatform("https://fb.watch/abc/") == Platform.FACEBOOK)
    check("vimeo", Logic.detectPlatform("https://vimeo.com/12345") == Platform.VIMEO)
    check("direct mp4", Logic.detectPlatform("https://example.com/film.mp4") == Platform.DIRECT)
    check("direct mp3 z query", Logic.detectPlatform("https://example.com/a/b.mp3?token=1") == Platform.DIRECT)
    check("inna platforma", Logic.detectPlatform("https://www.dailymotion.com/video/x1") == Platform.OTHER)
    check("pusty link", Logic.detectPlatform("") == Platform.UNKNOWN)
    check("śmieci", Logic.detectPlatform("to nie jest link") == Platform.UNKNOWN)
    check("bez schematu youtube", Logic.detectPlatform("youtube.com/watch?v=abc") == Platform.YOUTUBE)

    // wyciąganie URL z udostępnionego tekstu
    check("extract z tekstu", Logic.extractUrl("Zobacz ten film https://youtu.be/abc123 jest super") == "https://youtu.be/abc123")
    check("extract bez url", Logic.extractUrl("sam tekst") == null)
    check("normalize bez schematu", Logic.normalizeUrl("youtu.be/abc") == "https://youtu.be/abc")
    check("normalize śmieci", Logic.normalizeUrl("hej") == null)

    // sanityzacja nazw
    check("sanitize znaki specjalne", Logic.sanitizeFileName("Film: test/2026? *nowy*") == "Film test 2026 nowy")
    check("sanitize polskie znaki", Logic.sanitizeFileName("Żółta łódź gęślą jaźń") == "Żółta łódź gęślą jaźń")
    check("sanitize pusty", Logic.sanitizeFileName("///") == "VideoSaver")
    check("sanitize długi", Logic.sanitizeFileName("a".repeat(200)).length <= 80)
    check("sanitize kropki", !Logic.sanitizeFileName("...ukryty").startsWith("."))
    check("unique nazwa", Logic.uniqueFileName("Film", "mp4", setOf("Film.mp4")) == "Film (2).mp4")
    check("unique nazwa 3", Logic.uniqueFileName("Film", "mp4", setOf("Film.mp4", "Film (2).mp4")) == "Film (3).mp4")
    check("unique wolna", Logic.uniqueFileName("Film", "mp3", setOf("Film.mp4")) == "Film.mp3")

    // formatowanie
    check("rozmiar B", Logic.formatSize(500) == "500 B")
    check("rozmiar MB", Logic.formatSize(5L * 1024 * 1024).contains("MB"))
    check("rozmiar GB", Logic.formatSize(2L * 1024 * 1024 * 1024).contains("GB"))
    check("czas mm:ss", Logic.formatDuration(125_000) == "2:05")
    check("czas h:mm:ss", Logic.formatDuration(3_725_000) == "1:02:05")
    check("czas zero", Logic.formatDuration(0) == "—")
    check("eta minuty", Logic.formatEta(125).contains("2 min"))

    // selektory formatów
    check("mp4 najlepsza", Logic.mp4FormatSelector(0).contains("bestvideo[ext=mp4]"))
    check("mp4 720", Logic.mp4FormatSelector(720).contains("height<=720"))
    check("mp3 selector", Logic.mp3FormatSelector() == "bestaudio/best")
    check("oszczędzanie danych cap", Logic.effectiveHeight(1080, true) == 480)
    check("oszczędzanie danych najlepsza", Logic.effectiveHeight(0, true) == 480)
    check("oszczędzanie danych 360 zostaje", Logic.effectiveHeight(360, true) == 360)
    check("bez oszczędzania", Logic.effectiveHeight(1080, false) == 1080)
    check("dostępne wysokości", Logic.availableHeights(listOf(720, 1080, 720, 360, 0, 99999)) == listOf(1080, 720, 360))

    // parsowanie prędkości z logu yt-dlp
    val speed = Logic.parseSpeedBytesPerSec("[download]  45.2% of 10.00MiB at 2.50MiB/s ETA 00:03")
    check("prędkość MiB/s", speed != null && speed in 2_600_000..2_650_000)
    check("prędkość brak", Logic.parseSpeedBytesPerSec("[download] 10%") == null)
    check("format prędkości", Logic.formatSpeed(1024L * 1024).endsWith("/s"))

    // filtrowanie i sortowanie
    val now = 1_000_000_000_000L
    val items = listOf(
        item(1, "Alfa film", false, 100, now - 1000),
        item(2, "Beta piosenka", true, 300, now - 2000),
        item(3, "Gamma stary", false, 200, now - 30L * 24 * 3600 * 1000)
    )
    check("filtr wszystkie", Logic.filterItems(items, LibraryFilter.ALL, "", now).size == 3)
    check("filtr filmy", Logic.filterItems(items, LibraryFilter.VIDEO, "", now).size == 2)
    check("filtr muzyka", Logic.filterItems(items, LibraryFilter.AUDIO, "", now).size == 1)
    check("filtr ostatnie", Logic.filterItems(items, LibraryFilter.RECENT, "", now).size == 2)
    check("szukanie", Logic.filterItems(items, LibraryFilter.ALL, "beta", now).single().id == 2L)
    check("sort najnowsze", Logic.sortItems(items, LibrarySort.NEWEST).first().id == 1L)
    check("sort najstarsze", Logic.sortItems(items, LibrarySort.OLDEST).first().id == 3L)
    check("sort największe", Logic.sortItems(items, LibrarySort.LARGEST).first().id == 2L)
    check("sort alfabetycznie", Logic.sortItems(items, LibrarySort.ALPHABETICAL).first().title == "Alfa film")

    // komunikaty błędów
    check("błąd prywatny", Logic.friendlyError("ERROR: Private video. Sign in").contains("prywatny"))
    check("błąd wiekowy", Logic.friendlyError("Sign in to confirm your age").contains("wiekowe"))
    check("błąd 403", Logic.friendlyError("HTTP Error 403: Forbidden").contains("403"))
    check("błąd sieci", Logic.friendlyError("Unable to resolve host").contains("internet"))
    check("błąd anulowano", Logic.friendlyError("canceled").contains("anulowane"))
    check("błąd pusty", Logic.friendlyError(null).isNotBlank())

    // mime / audio
    check("mime mp4", Logic.mimeFor("mp4") == "video/mp4")
    check("mime mp3", Logic.mimeFor("mp3") == "audio/mpeg")
    check("isAudio mp3", Logic.isAudioFormat("mp3"))
    check("isAudio mp4 false", !Logic.isAudioFormat("mp4"))

    // playlisty: wykrywanie linku
    check("playlista watch+list", PlaylistLogic.looksLikePlaylist("https://www.youtube.com/watch?v=abc&list=PL123"))
    check("playlista czysta", PlaylistLogic.looksLikePlaylist("https://www.youtube.com/playlist?list=PL123"))
    check("playlista youtu.be+list", PlaylistLogic.looksLikePlaylist("https://youtu.be/abc?list=PL123"))
    check("zwykły film nie playlista", !PlaylistLogic.looksLikePlaylist("https://www.youtube.com/watch?v=abc"))
    check("shorts nie playlista", !PlaylistLogic.looksLikePlaylist("https://youtube.com/shorts/xyz"))
    check("direct nie playlista", !PlaylistLogic.looksLikePlaylist("https://example.com/film.mp4?list=1"))
    check("soundcloud sets", PlaylistLogic.looksLikePlaylist("https://soundcloud.com/user/sets/mix"))
    check("hasSingle watch+list", PlaylistLogic.hasSingleVideo("https://www.youtube.com/watch?v=abc&list=PL123"))
    check("hasSingle czysta playlista false", !PlaylistLogic.hasSingleVideo("https://www.youtube.com/playlist?list=PL123"))
    check("hasSingle youtu.be+list", PlaylistLogic.hasSingleVideo("https://youtu.be/abc?list=PL123"))

    // playlisty: parsowanie JSON z yt-dlp --flat-playlist (próbka)
    val sampleJson = """
        {"_type":"playlist","title":"Moja playlista \u017c\u00f3\u0142ta","playlist_count":3,"entries":[
          {"_type":"url","id":"aaa111","title":"Pierwszy film","url":"https://www.youtube.com/watch?v=aaa111","duration":125,
           "thumbnails":[{"url":"https://i.ytimg.com/vi/aaa111/default.jpg"}]},
          {"_type":"url","id":"bbb222","title":"Drugi \"film\"","duration":3725.0},
          {"_type":"url","id":"ccc333","title":"Trzeci","webpage_url":"https://www.youtube.com/watch?v=ccc333","thumbnail":"https://i.ytimg.com/vi/ccc333/hq.jpg"}
        ]}
    """.trimIndent()
    val parsed = PlaylistLogic.parsePlaylistJson(sampleJson, Platform.YOUTUBE)
    check("parsowanie playlisty: tytuł", parsed?.title == "Moja playlista żółta")
    check("parsowanie playlisty: 3 pozycje", parsed?.entries?.size == 3)
    check("parsowanie playlisty: total", parsed?.totalCount == 3 && parsed.truncated == false)
    check("parsowanie playlisty: czas", parsed?.entries?.first()?.durationMs == 125_000L)
    check("parsowanie playlisty: miniatura", parsed?.entries?.first()?.thumbnailUrl?.contains("aaa111") == true)
    check("parsowanie playlisty: url z id", parsed?.entries?.get(1)?.url == "https://www.youtube.com/watch?v=bbb222")
    check("parsowanie playlisty: cudzysłów w tytule", parsed?.entries?.get(1)?.title == "Drugi \"film\"")
    check("parsowanie: pojedynczy film to nie playlista",
        PlaylistLogic.parsePlaylistJson("{\"_type\":\"video\",\"title\":\"Film\"}", Platform.YOUTUBE) == null)
    check("parsowanie: śmieci", PlaylistLogic.parsePlaylistJson("to nie json", Platform.YOUTUBE) == null)
    check("parsowanie: pusty", PlaylistLogic.parsePlaylistJson("", Platform.YOUTUBE) == null)

    // playlisty: limit 200
    val bigEntries = (1..250).joinToString(",") { i ->
        "{\"_type\":\"url\",\"id\":\"id$i\",\"title\":\"Film $i\",\"url\":\"https://www.youtube.com/watch?v=id$i\"}"
    }
    val big = PlaylistLogic.parsePlaylistJson(
        "{\"_type\":\"playlist\",\"title\":\"Duża\",\"playlist_count\":250,\"entries\":[$bigEntries]}",
        Platform.YOUTUBE
    )
    check("limit: pierwsze 200", big?.entries?.size == PlaylistLogic.MAX_ENTRIES)
    check("limit: truncated", big?.truncated == true && big.totalCount == 250)
    check("limit: kolejność zachowana", big?.entries?.last()?.title == "Film 200")

    // paczka playlisty: podsumowanie wyników
    val tracker = BatchTracker()
    tracker.register("b1", "Playlista", "https://youtube.com/playlist?list=PL1", "YouTube", 3)
    check("paczka: brak podsumowania w trakcie", tracker.record("b1", "OK") == null)
    check("paczka: błąd nie kończy paczki", tracker.record("b1", "BLAD") == null)
    val summary = tracker.record("b1", "ANULOWANO")
    check("paczka: podsumowanie na końcu", summary != null && summary.downloaded == 1 &&
        summary.failed == 1 && summary.cancelled == 1 && summary.total == 3)
    check("paczka: komunikat", summary?.message()?.contains("pobrano 1 z 3") == true)
    check("paczka: pojedyncze pobranie bez paczki", tracker.record(null, "OK") == null)

    // ikony aplikacji: warianty i dokładnie jeden aktywny alias
    check("ikony: 8 wariantów", IconVariants.all.size == 8)
    check("ikony: unikalne id", IconVariants.all.map { it.id }.distinct().size == 8)
    check("ikony: unikalne aliasy", IconVariants.all.map { it.alias }.distinct().size == 8)
    check("ikony: domyślna oryginalna", IconVariants.byId(null).id == "original" &&
        IconVariants.byId("nie-ma-takiej").id == "original")
    check("ikony: czarna i różowa istnieją",
        IconVariants.byId("black").label == "Czarna" && IconVariants.byId("pink").label == "Różowa")
    IconVariants.all.forEach { variant ->
        val states = IconVariants.enabledStates(variant.id)
        check("ikony: jeden aktywny alias dla ${variant.id}",
            states.values.count { it } == 1 && states[variant.alias] == true)
    }

    println()
    println("WYNIK: $ok OK, $fail FAIL")
    if (fail > 0) kotlin.system.exitProcess(1)
}
