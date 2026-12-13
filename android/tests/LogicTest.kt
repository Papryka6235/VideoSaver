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

    // selektory formatów (v1.2.2: domyślnie zgodność H.264 avc1 + AAC mp4a)
    check("mp4 najlepsza zgodna avc1+mp4a",
        Logic.mp4FormatSelector(0).startsWith("bv*[vcodec^=avc1]+ba[acodec^=mp4a]"))
    check("mp4 720 zgodna avc1 i height",
        Logic.mp4FormatSelector(720).startsWith("bv*[height<=720][vcodec^=avc1]+ba[acodec^=mp4a]"))
    check("mp4 zgodna fallback ext mp4 dopiero po avc1",
        Logic.mp4FormatSelector(1080).indexOf("vcodec^=avc1") <
            Logic.mp4FormatSelector(1080).indexOf("ext=mp4"))
    check("mp4 zgodna 2160 schodzi do avc1 bez limitu wysokości",
        Logic.mp4FormatSelector(2160).contains("/bv*[vcodec^=avc1]+ba[acodec^=mp4a]/"))
    check("mp4 zgodna ma ostateczny fallback /b",
        Logic.mp4FormatSelector(720).endsWith("/b"))
    check("mp4 bez zgodności stara kolejność",
        Logic.mp4FormatSelector(0, preferCompat = false)
            .startsWith("bestvideo[ext=mp4]+bestaudio[ext=m4a]"))
    check("mp4 720 bez zgodności height",
        Logic.mp4FormatSelector(720, preferCompat = false).contains("height<=720"))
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

    // edytor (darmowy): walidacja i argumenty ffmpeg
    val base = EditorSettings(durationMs = 60_000)
    check("edytor: brak zmian", !base.hasChanges && EditorLogic.validate(base) == null)
    check("edytor: przycięcie ok", EditorLogic.validate(base.copy(startMs = 5_000, endMs = 20_000)) == null)
    check("edytor: za krótki fragment", EditorLogic.validate(base.copy(startMs = 5_000, endMs = 5_300)) != null)
    check("edytor: koniec przed początkiem", EditorLogic.validate(base.copy(startMs = 20_000, endMs = 10_000)) != null)
    check("edytor: koniec poza filmem", EditorLogic.validate(base.copy(endMs = 61_000)) != null)
    check("edytor: zła prędkość", EditorLogic.validate(base.copy(speed = 3.0)) != null)
    check("edytor: zła głośność", EditorLogic.validate(base.copy(volumePercent = 250)) != null)
    check("edytor: mp3 bez dźwięku", EditorLogic.validate(base.copy(extractMp3 = true, hasAudio = false)) != null)

    val trimArgs = EditorLogic.buildArgs("/in.mp4", "/out.mp4", base.copy(startMs = 5_000, endMs = 20_000))
    check("ffmpeg: -ss przed -i", trimArgs.indexOf("-ss") in 0 until trimArgs.indexOf("-i") &&
        trimArgs[trimArgs.indexOf("-ss") + 1] == "5.000")
    check("ffmpeg: -t długość fragmentu przed -i", trimArgs[trimArgs.indexOf("-t") + 1] == "15.000" &&
        trimArgs.indexOf("-t") < trimArgs.indexOf("-i"))
    check("ffmpeg: kodek h264+aac", trimArgs.contains("libx264") && trimArgs.contains("aac"))
    check("ffmpeg: wyjście na końcu", trimArgs.last() == "/out.mp4")
    check("ffmpeg: postęp pipe", trimArgs.contains("-progress"))

    val speedArgs = EditorLogic.buildArgs("/in.mp4", "/out.mp4", base.copy(speed = 2.0))
    check("ffmpeg: prędkość wideo setpts", speedArgs.any { it.contains("setpts=PTS/2") })
    check("ffmpeg: prędkość audio atempo", speedArgs.any { it.contains("atempo=2") })
    val slowArgs = EditorLogic.buildArgs("/in.mp4", "/out.mp4", base.copy(speed = 0.5))
    check("ffmpeg: spowolnienie", slowArgs.any { it.contains("atempo=0.5") && it.contains("setpts=PTS/0.5") })

    val mp3Args = EditorLogic.buildArgs("/in.mp4", "/out.mp3", base.copy(extractMp3 = true))
    check("ffmpeg: mp3 bez wideo", mp3Args.contains("-vn") && mp3Args.contains("libmp3lame") && !mp3Args.contains("libx264"))
    check("edytor: format mp3", EditorLogic.outputFormat(base.copy(extractMp3 = true)) == "mp3")
    check("edytor: format mp4", EditorLogic.outputFormat(base) == "mp4")
    check("edytor: dopisek dźwięk", EditorLogic.outputSuffix(base.copy(extractMp3 = true)) == " (dźwięk)")
    check("edytor: dopisek przycięty", EditorLogic.outputSuffix(base.copy(startMs = 1_000)) == " (przycięty)")
    check("edytor: dopisek edytowany", EditorLogic.outputSuffix(base.copy(speed = 1.5)) == " (edytowany)")

    val compArgs = EditorLogic.buildArgs("/in.mp4", "/out.mp4", base.copy(compressHeight = 480))
    check("ffmpeg: kompresja scale+crf28", compArgs.any { it.contains("min(ih\\,480)") } &&
        compArgs[compArgs.indexOf("-crf") + 1] == "28")
    check("edytor: szacunek kompresji mniejszy",
        EditorLogic.estimateBytes(base.copy(compressHeight = 360)) <
        EditorLogic.estimateBytes(base.copy(compressHeight = 1080)))

    check("ffmpeg: obrót 90", EditorLogic.transposeFilter(90) == "transpose=1")
    check("ffmpeg: obrót 270", EditorLogic.transposeFilter(270) == "transpose=2")
    check("ffmpeg: obrót 180", EditorLogic.transposeFilter(180) == "hflip,vflip")
    check("ffmpeg: kadr 9:16", EditorLogic.cropFilter(CropRatio.R9_16)?.contains("9/16") == true)
    check("ffmpeg: kadr oryginał brak", EditorLogic.cropFilter(CropRatio.ORIGINAL) == null)
    val cropArgs = EditorLogic.buildArgs("/in.mp4", "/out.mp4", base.copy(crop = CropRatio.R1_1, rotateDeg = 90))
    check("ffmpeg: obrót+kadr w grafie", cropArgs.any { it.contains("transpose=1") && it.contains("crop=") })

    val muteArgs = EditorLogic.buildArgs("/in.mp4", "/out.mp4", base.copy(volumePercent = 0))
    check("ffmpeg: wyciszenie -an", muteArgs.contains("-an") && !muteArgs.contains("aac"))
    val volArgs = EditorLogic.buildArgs("/in.mp4", "/out.mp4", base.copy(volumePercent = 150))
    check("ffmpeg: głośność 150%", volArgs.any { it.contains("volume=1.5") })

    val noAudioArgs = EditorLogic.buildArgs("/in.mp4", "/out.mp4", base.copy(hasAudio = false))
    check("ffmpeg: brak ścieżki audio", noAudioArgs.contains("-an"))
    val audioOnlyArgs = EditorLogic.buildArgs("/in.mp3", "/out.mp3",
        base.copy(hasVideo = false, startMs = 2_000, endMs = 10_000))
    check("ffmpeg: samo audio do mp3", audioOnlyArgs.contains("-vn") && audioOnlyArgs.contains("libmp3lame"))

    check("edytor: czas wyjściowy przy 2x", base.copy(speed = 2.0).outputMs == 30_000L)
    check("postęp ffmpeg 50%", EditorLogic.parseProgressPercent("out_time_ms=15000000", 30_000) == 50)
    check("postęp ffmpeg clamp", EditorLogic.parseProgressPercent("out_time_us=999000000", 30_000) == 100)
    check("postęp ffmpeg śmieci", EditorLogic.parseProgressPercent("frame= 10", 30_000) == null)
    check("błąd ffmpeg po polsku", EditorLogic.friendlyFfmpegError("No space left on device").contains("miejsca"))


    // opcje pobierania v1.2.0: wiele linków, fragment, szablony, duplikaty, argumenty yt-dlp
    check("wiele linków", DownloadLogic.extractUrls(
        "zobacz https://youtu.be/aaa111 i https://www.tiktok.com/@x/video/123 oraz https://youtu.be/aaa111"
    ) == listOf("https://youtu.be/aaa111", "https://www.tiktok.com/@x/video/123"))
    check("wiele linków: jeden bez schematu", DownloadLogic.extractUrls("youtu.be/abc123") == listOf("https://youtu.be/abc123"))
    check("wiele linków: brak", DownloadLogic.extractUrls("sam tekst").isEmpty())
    check("czas 90", DownloadLogic.parseTimeInput("90") == 90L)
    check("czas 1:30", DownloadLogic.parseTimeInput("1:30") == 90L)
    check("czas 1:02:03", DownloadLogic.parseTimeInput("1:02:03") == 3723L)
    check("czas pusty", DownloadLogic.parseTimeInput("") == null)
    check("czas zły", DownloadLogic.parseTimeInput("1:99") == null && DownloadLogic.parseTimeInput("abc") == null)
    check("fragment walidacja ok", DownloadLogic.validateSection(30, 120) == null)
    check("fragment walidacja zła", DownloadLogic.validateSection(120, 30) != null)
    check("fragment arg", DownloadLogic.sectionArg(30, 120) == "*30-120")
    check("fragment arg otwarty", DownloadLogic.sectionArg(30, -1) == "*30-inf")
    check("fragment arg brak", DownloadLogic.sectionArg(-1, -1) == null)

    check("szablon tytuł", DownloadLogic.nameBase("title", "Film", "Autor", 3, "2026-12-13") == "Film")
    check("szablon autor", DownloadLogic.nameBase("author-title", "Film", "Autor", 0, "") == "Autor – Film")
    check("szablon numer", DownloadLogic.nameBase("playlist-number", "Film", null, 3, "") == "03 – Film")
    check("szablon data", DownloadLogic.nameBase("date-title", "Film", null, 0, "2026-12-13") == "2026-12-13 – Film")

    check("duplikat yt id", DownloadLogic.youtubeId("https://www.youtube.com/watch?v=abc123XYZ&list=PL1") == "abc123XYZ")
    check("duplikat ten sam materiał", DownloadLogic.sameMaterial(
        "https://youtu.be/abc123XYZ", "https://www.youtube.com/watch?v=abc123XYZ&list=PL9"))
    check("duplikat inny materiał", !DownloadLogic.sameMaterial(
        "https://youtu.be/abc123XYZ", "https://youtu.be/inny456ABC"))
    check("duplikat klucz format", DownloadLogic.duplicateKey("https://youtu.be/abc123XYZ", "mp4", 720) !=
        DownloadLogic.duplicateKey("https://youtu.be/abc123XYZ", "mp3", 0))

    val opts = DownloadOptions(subtitles = true, subtitleLangs = "PL, en,pl",
        sponsorBlockMode = 2, concurrentFragments = 4, rateLimitKbps = 512)
    val args = DownloadLogic.ytDlpOptionArgs(opts, "mp4", 30, 120)
    check("args napisy", args.contains("--write-subs") && args.contains("--write-auto-subs") &&
        args.contains("--embed-subs") && args[args.indexOf("--sub-langs") + 1] == "pl,en")
    check("args metadane/okładka/rozdziały", args.contains("--embed-metadata") &&
        args.contains("--embed-thumbnail") && args.contains("--embed-chapters"))
    check("args sponsorblock usuń", args[args.indexOf("--sponsorblock-remove") + 1].contains("sponsor"))
    check("args fragment", args[args.indexOf("--download-sections") + 1] == "*30-120" &&
        args.contains("--force-keyframes-at-cuts"))
    check("args fragmenty równoległe", args[args.indexOf("--concurrent-fragments") + 1] == "4")
    check("args limit prędkości", args[args.indexOf("--limit-rate") + 1] == "512K")
    val markArgs = DownloadLogic.ytDlpOptionArgs(opts.copy(sponsorBlockMode = 1), "mkv")
    check("args sponsorblock oznacz + mkv", markArgs.contains("--sponsorblock-mark") &&
        markArgs[markArgs.indexOf("--merge-output-format") + 1] == "mkv")
    val srtArgs = DownloadLogic.ytDlpOptionArgs(opts.copy(separateSrt = true, embedSubtitles = false), "mp4")
    check("args osobny srt bez embed", srtArgs.contains("--write-subs") && !srtArgs.contains("--embed-subs"))
    val flacArgs = DownloadLogic.ytDlpOptionArgs(DownloadOptions(), "flac")
    check("args flac bez jakości", flacArgs.contains("--extract-audio") &&
        flacArgs[flacArgs.indexOf("--audio-format") + 1] == "flac" && !flacArgs.contains("--audio-quality"))
    val opusArgs = DownloadLogic.ytDlpOptionArgs(DownloadOptions(audioQuality = "192K"), "opus")
    check("args opus jakość", opusArgs[opusArgs.indexOf("--audio-quality") + 1] == "192K")
    val wavArgs = DownloadLogic.ytDlpOptionArgs(DownloadOptions(), "wav")
    check("args wav bez okładki", !wavArgs.contains("--embed-thumbnail"))
    check("selektor mkv zgodny avc1+mp4a",
        DownloadLogic.videoSelector("mkv", 720)
            .startsWith("bv*[height<=720][vcodec^=avc1]+ba[acodec^=mp4a]"))
    check("selektor mkv bez zgodności najlepsza jakość",
        DownloadLogic.videoSelector("mkv", 720, preferCompat = false)
            .contains("bestvideo[height<=720]+bestaudio"))
    check("selektor mkv najlepsza zgodna",
        DownloadLogic.videoSelector("mkv", 0).startsWith("bv*[vcodec^=avc1]"))
    check("selektor mp4 zgodny avc1",
        DownloadLogic.videoSelector("mp4", 720).contains("vcodec^=avc1"))
    check("opcje domyślnie zgodność włączona", DownloadOptions().preferCompatCodecs)
    check("notka jakości 1080 brak", DownloadLogic.highQualityCodecNote(1080, true) == null)
    check("notka jakości 720 brak", DownloadLogic.highQualityCodecNote(720, false) == null)
    check("notka 2160 zgodność informuje o 1080p H.264",
        DownloadLogic.highQualityCodecNote(2160, true)?.contains("1080p H.264") == true)
    check("notka 1440 bez zgodności ostrzega o czarnym ekranie",
        DownloadLogic.highQualityCodecNote(1440, false)?.contains("czarny ekran") == true)
    check("notka najlepsza zgodność jest",
        DownloadLogic.highQualityCodecNote(0, true) != null)

    // kodeki v1.2.2: nazwy, czarny ekran, konwersja
    check("kodek avc = H.264", CodecLogic.friendlyName("video/avc") == "H.264")
    check("kodek av01 = AV1", CodecLogic.friendlyName("video/av01") == "AV1")
    check("kodek vp9", CodecLogic.friendlyName("video/x-vnd.on2.vp9") == "VP9")
    check("kodek hevc", CodecLogic.friendlyName("video/hevc").contains("H.265"))
    check("kodek mp4a = AAC", CodecLogic.friendlyName("audio/mp4a-latm") == "AAC")
    check("kodek opus", CodecLogic.friendlyName("audio/opus") == "Opus")
    check("kodek nieznany", CodecLogic.friendlyName(null) == "nieznany")
    check("czarny ekran AV1 tylko programowy dekoder",
        CodecLogic.likelyBlackScreen("video/av01", true, false, true))
    check("czarny ekran AV1 brak dekodera",
        CodecLogic.likelyBlackScreen("video/av01", true, false, false))
    check("AV1 ze sprzętowym dekoderem OK",
        !CodecLogic.likelyBlackScreen("video/av01", true, true, true))
    check("VP9 tylko programowy = ryzyko",
        CodecLogic.likelyBlackScreen("video/x-vnd.on2.vp9", true, false, true))
    check("VP9 sprzętowy OK",
        !CodecLogic.likelyBlackScreen("video/x-vnd.on2.vp9", true, true, true))
    check("H.264 programowy nie alarmuje",
        !CodecLogic.likelyBlackScreen("video/avc", true, false, true))
    check("brak ścieżki wideo nie alarmuje",
        !CodecLogic.likelyBlackScreen(null, false, null, null))
    check("tytuł konwersji", CodecLogic.convertedTitle("Beat It") == "Beat It (H.264)")
    check("tytuł konwersji bez dublowania",
        CodecLogic.convertedTitle("Beat It (H.264)") == "Beat It (H.264)")
    val convArgs = CodecLogic.convertArgs("/in.mp4", "/out.mp4", hasAudio = true)
    check("konwersja libx264+aac",
        convArgs.contains("libx264") && convArgs.contains("aac") &&
            convArgs.contains("yuv420p") && convArgs.last() == "/out.mp4")
    check("konwersja mapuje wideo i audio",
        convArgs.contains("0:v:0") && convArgs.contains("0:a:0"))
    val convNoAudio = CodecLogic.convertArgs("/in.mkv", "/out.mp4", hasAudio = false)
    check("konwersja bez dźwięku -an",
        convNoAudio.contains("-an") && !convNoAudio.contains("0:a:0"))
    check("języki napisów normalizacja", DownloadLogic.subtitleLangsArg(" PL,,EN ,pl") == "pl,en")
    check("napisy z JSON yt-dlp", Engine.parseSubtitleLangs(
        "{\"subtitles\":{\"en\":[],\"pl\":[]},\"automatic_captions\":{\"de\":[],\"en-orig\":[]}}"
    ) == listOf("pl", "en", "de"))
    check("napisy z pustego JSON", Engine.parseSubtitleLangs("{}").isEmpty())


    // biblioteka v1.2.0: tagi
    check("tagi normalizacja", LibraryLogic.normalizeTags("Muzyka, ulubione , #Muzyka,,") ==
        listOf("muzyka", "ulubione"))
    check("tagi wielowyrazowe i spacje", LibraryLogic.normalizeTags(" moje   filmy ,DZIECI") ==
        listOf("moje filmy", "dzieci"))
    check("tagi pusty tekst", LibraryLogic.normalizeTags("  , ,").isEmpty())
    check("tagi z listy z przecinkami", LibraryLogic.normalizeTags(listOf("A,b", "a", " C ")) ==
        listOf("a", "b", "c"))
    check("tagi limit liczby", LibraryLogic.normalizeTags((1..30).joinToString(",") { "t$it" }).size ==
        LibraryLogic.MAX_TAGS)
    check("tagi do stringa", LibraryLogic.tagsToString(listOf("Muzyka", "#Ulubione", "muzyka")) ==
        "muzyka,ulubione")
    check("tagi roundtrip", LibraryLogic.normalizeTags(
        LibraryLogic.tagsToString(listOf("Żółta łódź", "muzyka"))) == listOf("żółta łódź", "muzyka"))
    val tagged = listOf(
        item(11, "Jeden", false, 100, now).copy(tags = listOf("muzyka", "ulubione"), folderId = 5),
        item(12, "Dwa", false, 200, now).copy(tags = listOf("muzyka")),
        item(13, "Trzy", true, 300, now)
    )
    check("filtr po tagu", LibraryLogic.filterByTag(tagged, "Muzyka").map { it.id } == listOf(11L, 12L))
    check("filtr po tagu z #", LibraryLogic.filterByTag(tagged, "#ulubione").single().id == 11L)
    check("filtr po pustym tagu = wszystko", LibraryLogic.filterByTag(tagged, " ").size == 3)
    check("filtr po nieistniejącym tagu", LibraryLogic.filterByTag(tagged, "sport").isEmpty())
    check("wszystkie tagi alfabetycznie", LibraryLogic.allTags(tagged) == listOf("muzyka", "ulubione"))
    check("MediaItem domyślnie bez folderu i tagów",
        item(14, "Cztery", false, 1, now).folderId == null &&
        item(14, "Cztery", false, 1, now).tags.isEmpty())

    // biblioteka v1.2.0: duplikaty
    check("nazwa bazowa kopii", LibraryLogic.baseName("Film (2).mp4") == "film")
    check("nazwa bazowa wielkość liter", LibraryLogic.baseName("Mój Film.MP4") == "mój film")
    val dupItems = listOf(
        item(21, "Film", false, 1000, now),
        item(22, "Film", false, 1000, now).copy(fileName = "Film (2).mp4", path = "/x/Film (2).mp4"),
        item(23, "Film", false, 2000, now).copy(fileName = "Film (3).mp4", path = "/x/Film (3).mp4"),
        item(24, "Inny", false, 500, now).copy(sourceUrl = "https://youtu.be/abc"),
        item(25, "Inny ponownie", false, 700, now).copy(
            fileName = "Inny ponownie.mp4", sourceUrl = "https://youtu.be/abc"),
        item(26, "Inny mp3", true, 300, now).copy(
            fileName = "Inny mp3.mp3", sourceUrl = "https://youtu.be/abc"),
        item(27, "Pusty", false, 0, now),
        item(28, "Pusty", false, 0, now).copy(fileName = "Pusty (2).mp4", path = "/x/Pusty (2).mp4")
    )
    val dupGroups = LibraryLogic.groupDuplicates(dupItems)
    check("duplikaty: dwie grupy", dupGroups.size == 2)
    check("duplikaty: rozmiar+nazwa bazowa",
        dupGroups.any { g -> g.map { it.id }.toSet() == setOf(21L, 22L) })
    check("duplikaty: source_url+format, inny format osobno",
        dupGroups.any { g -> g.map { it.id }.toSet() == setOf(24L, 25L) })
    check("duplikaty: inny rozmiar i zerowy rozmiar bez grupy",
        dupGroups.flatten().none { it.id in setOf(23L, 26L, 27L, 28L) })
    check("duplikaty: pusta lista", LibraryLogic.groupDuplicates(emptyList()).isEmpty())
    check("duplikaty: brak duplikatów", LibraryLogic.groupDuplicates(tagged).isEmpty())
    val chained = listOf(
        item(31, "A", false, 100, now).copy(sourceUrl = "https://youtu.be/xyz"),
        item(32, "A", false, 100, now).copy(fileName = "A (2).mp4", path = "/x/A (2).mp4"),
        item(33, "B", false, 999, now).copy(sourceUrl = "https://youtu.be/xyz")
    )
    check("duplikaty: łączenie przechodnie",
        LibraryLogic.groupDuplicates(chained).single().map { it.id }.toSet() == setOf(31L, 32L, 33L))

    // biblioteka v1.2.0: automatyczne porządkowanie
    check("autoOrganize wył.", LibraryLogic.autoOrganizeFolderName(0, "YouTube", "mp4") == null)
    check("autoOrganize platforma", LibraryLogic.autoOrganizeFolderName(1, "YouTube", "mp4") == "YouTube")
    check("autoOrganize format", LibraryLogic.autoOrganizeFolderName(2, "YouTube", "mp4") == "MP4")
    check("autoOrganize brak platformy", LibraryLogic.autoOrganizeFolderName(1, " ", "mp4") == "Inne")
    check("autoOrganize zły tryb", LibraryLogic.autoOrganizeFolderName(7, "YouTube", "mp4") == null)

    // biblioteka v1.2.0: PIN (blokada lokalna, nie szyfrowanie)
    check("pin walidacja ok", LibraryLogic.isValidPin("1234") && LibraryLogic.isValidPin("12345678"))
    check("pin walidacja zła", !LibraryLogic.isValidPin("123") && !LibraryLogic.isValidPin("12a4") &&
        !LibraryLogic.isValidPin("123456789"))
    val pinHash = LibraryLogic.hashPin("1234")
    check("pin hash znany wektor SHA-256",
        pinHash == "4122651957e8650db5b8b641882320fd42b8a9ed9ceac8d677fe0f764f543c82")
    check("pin hash format hex 64", pinHash.length == 64 && pinHash.all { it in '0'..'9' || it in 'a'..'f' })
    check("pin weryfikacja ok", LibraryLogic.verifyPin("1234", pinHash))
    check("pin weryfikacja zły pin", !LibraryLogic.verifyPin("9999", pinHash))
    check("pin weryfikacja pusty hash", !LibraryLogic.verifyPin("1234", ""))
    check("pin inna sól inny hash", LibraryLogic.hashPin("1234", "inna-sol") != pinHash &&
        LibraryLogic.verifyPin("1234", LibraryLogic.hashPin("1234", "inna-sol"), "inna-sol"))

    println()
    println("WYNIK: $ok OK, $fail FAIL")
    if (fail > 0) kotlin.system.exitProcess(1)
}
