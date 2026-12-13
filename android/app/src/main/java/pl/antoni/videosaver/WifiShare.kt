package pl.antoni.videosaver

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors

/**
 * Udostępnianie biblioteki przez Wi-Fi: mały serwer HTTP w sieci lokalnej.
 *
 * Działa wyłącznie po jawnym włączeniu (start) i tylko do stop() albo śmierci
 * procesu aplikacji. Adres zawiera losowy kod dostępu, np.
 * http://192.168.1.23:8765/K7QX2M/ — bez kodu serwer nie pokazuje listy plików.
 * Serwowane są tylko pliki z prywatnej biblioteki (Store.allMedia) pobierane
 * po id wpisu; ścieżki z URL nigdy nie trafiają wprost do systemu plików,
 * a kanoniczna ścieżka pliku musi leżeć w katalogu biblioteki (ochrona przed
 * path traversal). Połączenie jest nieszyfrowane (HTTP) — kod chroni przed
 * przypadkowym wejściem z sieci lokalnej, nie przed podsłuchem w tej sieci.
 *
 * Kod QR celowo pominięty (brak biblioteki QR w projekcie): UI pokazuje link
 * i kod do skopiowania/przepisania.
 */
object WifiShare {
    const val DEFAULT_PORT = 8765
    private const val CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789" // bez 0/O, 1/I/L
    private const val CODE_LENGTH = 6

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var acceptThread: Thread? = null
    @Volatile private var appContext: Context? = null

    /** Losowy kod dostępu bieżącej sesji udostępniania (null, gdy wyłączone). */
    @Volatile var accessCode: String? = null
        private set

    @Volatile private var boundPort: Int = 0

    val isRunning: Boolean get() = serverSocket?.let { !it.isClosed } == true

    /**
     * Włącza serwer. Zwraca adres do udostępnienia albo null, gdy nie udało się
     * wykryć adresu IP w sieci lokalnej (serwer mimo to działa — adres można
     * odczytać później przez shareUrl(), np. po połączeniu z Wi-Fi).
     * Ponowne wywołanie przy działającym serwerze zwraca bieżący adres.
     */
    @Synchronized
    fun start(context: Context, port: Int = DEFAULT_PORT): String? {
        appContext = context.applicationContext
        if (isRunning) return shareUrl()
        accessCode = generateCode()
        val socket = try {
            ServerSocket(port, 16)
        } catch (e: Exception) {
            // port zajęty — system przydzieli wolny, adres pokaże shareUrl()
            runCatching { ServerSocket(0, 16) }.getOrNull()
        } ?: run {
            accessCode = null
            return null
        }
        serverSocket = socket
        boundPort = socket.localPort
        acceptThread = Thread({ acceptLoop(socket) }, "VideoSaver-WifiShare").apply {
            isDaemon = true
            start()
        }
        return shareUrl()
    }

    /** Wyłącza serwer i unieważnia kod dostępu. */
    @Synchronized
    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread = null
        accessCode = null
        boundPort = 0
    }

    /** Adres z kodem dostępu, np. http://192.168.1.23:8765/K7QX2M/ (null = wyłączone/brak IP). */
    fun shareUrl(): String? {
        val code = accessCode ?: return null
        if (!isRunning) return null
        val ip = localIpAddress() ?: return null
        return "http://$ip:$boundPort/$code/"
    }

    /** Port, na którym faktycznie słucha serwer (0, gdy wyłączony). */
    fun port(): Int = if (isRunning) boundPort else 0

    /**
     * Adres IPv4 telefonu w sieci lokalnej. Preferuje interfejs Wi-Fi (wlan*),
     * potem hotspot (ap*), potem inne adresy prywatne. null = brak sieci lokalnej.
     */
    fun localIpAddress(): String? {
        val candidates = mutableListOf<Pair<Int, String>>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val priority = when {
                    iface.name.startsWith("wlan") -> 0
                    iface.name.startsWith("ap") || iface.name.startsWith("swlan") -> 1
                    iface.name.startsWith("eth") -> 2
                    else -> 3
                }
                for (addr in iface.inetAddresses) {
                    if (addr !is Inet4Address || addr.isLoopbackAddress) continue
                    val host = addr.hostAddress ?: continue
                    if (host.startsWith("169.254.")) continue // link-local, bez DHCP
                    if (!addr.isSiteLocalAddress) continue
                    candidates.add(priority to host)
                }
            }
        }
        return candidates.minByOrNull { it.first }?.second
    }

    private fun generateCode(): String {
        val random = SecureRandom()
        return buildString(CODE_LENGTH) {
            repeat(CODE_LENGTH) { append(CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)]) }
        }
    }

    private fun acceptLoop(socket: ServerSocket) {
        val clients = Executors.newFixedThreadPool(4) { r ->
            Thread(r, "VideoSaver-WifiShare-klient").apply { isDaemon = true }
        }
        try {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (e: Exception) {
                    break // stop() zamknął gniazdo
                }
                clients.execute { runCatching { handleClient(client) } }
            }
        } finally {
            clients.shutdownNow()
        }
    }

    private fun handleClient(client: Socket) {
        client.use { sock ->
            sock.soTimeout = 30_000
            val input = BufferedInputStream(sock.getInputStream())
            val output = BufferedOutputStream(sock.getOutputStream())
            val header = readHeader(input) ?: return
            val lines = header.split("\r\n", "\n")
            val requestParts = lines.firstOrNull()?.split(' ') ?: return
            if (requestParts.size < 2) return
            val method = requestParts[0].uppercase()
            val rawPath = requestParts[1].substringBefore('?')
            val rangeHeader = lines.drop(1)
                .firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                ?.substringAfter(':')?.trim()
            if (method != "GET" && method != "HEAD") {
                sendText(output, 405, "Method Not Allowed", page("Niedozwolona metoda", "Ten serwer obsługuje tylko pobieranie plików."))
                return
            }
            val segments = rawPath.split('/').filter { it.isNotEmpty() }
            val code = accessCode
            if (code == null || segments.isEmpty() || !codesEqual(segments[0], code)) {
                sendText(output, 403, "Forbidden",
                    page("Brak dostępu", "Link jest niekompletny albo kod dostępu się zmienił. " +
                        "Przepisz cały adres pokazany w aplikacji VideoSaver na telefonie."))
                return
            }
            when {
                segments.size == 1 ->
                    sendText(output, 200, "OK", libraryPage(), headOnly = method == "HEAD")
                segments.size == 3 && segments[1] == "file" ->
                    serveFile(output, segments[2].toLongOrNull(), rangeHeader, headOnly = method == "HEAD")
                segments.size == 3 && segments[1] == "thumb" ->
                    serveThumb(output, segments[2].toLongOrNull(), headOnly = method == "HEAD")
                else ->
                    sendText(output, 404, "Not Found", page("Nie znaleziono", "Taka strona nie istnieje w bibliotece VideoSaver."))
            }
        }
    }

    /** Czyta nagłówek HTTP do pustej linii; limit 16 KB chroni przed zalewaniem. */
    private fun readHeader(input: BufferedInputStream): String? {
        val buf = StringBuilder()
        var last4 = ""
        while (buf.length < 16_384) {
            val b = input.read()
            if (b < 0) break
            buf.append(b.toChar())
            last4 = (last4 + b.toChar()).takeLast(4)
            if (last4 == "\r\n\r\n" || last4.endsWith("\n\n")) break
        }
        return buf.toString().takeIf { it.isNotBlank() }
    }

    private fun codesEqual(given: String, expected: String): Boolean =
        MessageDigest.isEqual(given.uppercase().toByteArray(), expected.toByteArray())

    private fun libraryItems(): List<MediaItem> {
        val ctx = appContext ?: return emptyList()
        val store = Store(ctx)
        return try {
            store.allMedia()
        } finally {
            runCatching { store.close() }
        }
    }

    /** Plik wpisu biblioteki, tylko jeśli kanonicznie leży w katalogu biblioteki. */
    private fun libraryFile(item: MediaItem): File? {
        val ctx = appContext ?: return null
        val store = Store(ctx)
        val mediaDir = try {
            store.mediaDir.canonicalFile
        } finally {
            runCatching { store.close() }
        }
        val file = runCatching { File(item.path).canonicalFile }.getOrNull() ?: return null
        if (!file.path.startsWith(mediaDir.path + File.separator)) return null
        return file.takeIf { it.isFile }
    }

    private fun serveFile(output: OutputStream, id: Long?, rangeHeader: String?, headOnly: Boolean) {
        val item = id?.let { wanted -> libraryItems().firstOrNull { it.id == wanted } }
        val file = item?.let { libraryFile(it) }
        if (item == null || file == null) {
            sendText(output, 404, "Not Found", page("Nie znaleziono pliku", "Ten plik nie ma już wpisu w bibliotece VideoSaver."))
            return
        }
        val length = file.length()
        var start = 0L
        var end = length - 1
        var partial = false
        if (rangeHeader != null && length > 0) {
            val parsed = parseRange(rangeHeader, length)
            if (parsed == null) {
                sendHeaders(output, 416, "Range Not Satisfiable", "text/plain; charset=utf-8", 0,
                    mapOf("Content-Range" to "bytes */$length"))
                return
            }
            start = parsed.first; end = parsed.second; partial = true
        }
        val count = if (length == 0L) 0 else end - start + 1
        val downloadName = downloadFileName(item)
        val headers = mutableMapOf(
            "Content-Disposition" to "attachment; filename=\"${asciiFallback(downloadName)}\"; " +
                "filename*=UTF-8''${urlEncode(downloadName)}",
            "Accept-Ranges" to "bytes"
        )
        if (partial) headers["Content-Range"] = "bytes $start-$end/$length"
        sendHeaders(
            output, if (partial) 206 else 200, if (partial) "Partial Content" else "OK",
            Logic.mimeFor(item.format), count, headers
        )
        if (headOnly || count == 0L) return
        FileInputStream(file).use { input ->
            var skipped = 0L
            while (skipped < start) {
                val n = input.skip(start - skipped)
                if (n <= 0) break
                skipped += n
            }
            val buffer = ByteArray(64 * 1024)
            var remaining = count
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (read <= 0) break
                output.write(buffer, 0, read)
                remaining -= read
            }
        }
        output.flush()
    }

    private fun serveThumb(output: OutputStream, id: Long?, headOnly: Boolean) {
        val ctx = appContext
        val item = id?.let { wanted -> libraryItems().firstOrNull { it.id == wanted } }
        val thumbPath = item?.thumbPath
        if (ctx == null || thumbPath == null) {
            sendText(output, 404, "Not Found", page("Brak miniatury", "Ten wpis nie ma miniatury."))
            return
        }
        val store = Store(ctx)
        val thumbsDir = try {
            store.thumbsDir.canonicalFile
        } finally {
            runCatching { store.close() }
        }
        val file = runCatching { File(thumbPath).canonicalFile }.getOrNull()
        if (file == null || !file.path.startsWith(thumbsDir.path + File.separator) || !file.isFile) {
            sendText(output, 404, "Not Found", page("Brak miniatury", "Ten wpis nie ma miniatury."))
            return
        }
        sendHeaders(output, 200, "OK", "image/jpeg", file.length(), emptyMap())
        if (headOnly) return
        FileInputStream(file).use { it.copyTo(output, 32 * 1024) }
        output.flush()
    }

    /** Pojedynczy zakres "bytes=start-end" / "bytes=start-" / "bytes=-suffix". */
    private fun parseRange(header: String, length: Long): Pair<Long, Long>? {
        val spec = header.trim().removePrefix("bytes=").substringBefore(',').trim()
        val dash = spec.indexOf('-')
        if (dash < 0) return null
        val startPart = spec.substring(0, dash).trim()
        val endPart = spec.substring(dash + 1).trim()
        return if (startPart.isEmpty()) {
            val suffix = endPart.toLongOrNull()?.takeIf { it > 0 } ?: return null
            maxOf(0L, length - suffix) to length - 1
        } else {
            val start = startPart.toLongOrNull() ?: return null
            if (start < 0 || start >= length) return null
            val end = if (endPart.isEmpty()) length - 1
                else minOf(endPart.toLongOrNull() ?: return null, length - 1)
            if (end < start) null else start to end
        }
    }

    private fun libraryPage(): String {
        val items = libraryItems()
        val code = accessCode.orEmpty()
        val rows = if (items.isEmpty()) {
            "<p class=\"empty\">Biblioteka jest pusta. Pobierz coś w aplikacji VideoSaver, " +
                "a potem odśwież tę stronę.</p>"
        } else {
            items.joinToString("\n") { item ->
                val meta = listOf(
                    item.platform,
                    Logic.formatSize(item.sizeBytes),
                    formatDuration(item.durationMs)
                ).filter { it.isNotBlank() }.joinToString(" • ")
                val thumb = if (item.thumbPath != null) {
                    "<img src=\"/$code/thumb/${item.id}\" alt=\"\">"
                } else {
                    "<div class=\"no-thumb\">${if (item.isAudio) "♪" else "▶"}</div>"
                }
                """
                <div class="item">
                  $thumb
                  <div class="info">
                    <div class="title">${escapeHtml(item.title)}</div>
                    <div class="meta">${escapeHtml(meta)}</div>
                  </div>
                  <a class="download" href="/$code/file/${item.id}">Pobierz</a>
                </div>
                """.trimIndent()
            }
        }
        return """
            <!DOCTYPE html>
            <html lang="pl">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>VideoSaver — biblioteka</title>
            <style>
              body { font-family: system-ui, sans-serif; margin: 0; background: #101418; color: #eef2f6; }
              header { padding: 20px 16px 8px; }
              h1 { font-size: 22px; margin: 0 0 4px; }
              .sub { color: #9fb0c0; font-size: 14px; }
              .item { display: flex; align-items: center; gap: 12px; padding: 12px 16px;
                      border-top: 1px solid #232c36; }
              .item img, .no-thumb { width: 72px; height: 44px; object-fit: cover; border-radius: 8px;
                      background: #1b232e; flex: 0 0 auto; }
              .no-thumb { display: flex; align-items: center; justify-content: center;
                      font-size: 20px; color: #9fb0c0; }
              .info { flex: 1; min-width: 0; }
              .title { font-weight: 600; overflow-wrap: anywhere; }
              .meta { color: #9fb0c0; font-size: 13px; margin-top: 2px; }
              .download { background: #2f81f7; color: #fff; text-decoration: none; font-weight: 600;
                      padding: 10px 14px; border-radius: 10px; flex: 0 0 auto; }
              .empty { padding: 16px; color: #9fb0c0; }
              footer { padding: 16px; color: #9fb0c0; font-size: 13px; }
            </style>
            </head>
            <body>
            <header>
              <h1>VideoSaver — prywatna biblioteka</h1>
              <div class="sub">Pliki z telefonu w sieci lokalnej. Liczba pozycji: ${items.size}.</div>
            </header>
            $rows
            <footer>Udostępnianie działa tylko, dopóki jest włączone w aplikacji VideoSaver na telefonie.</footer>
            </body>
            </html>
        """.trimIndent()
    }

    private fun page(title: String, text: String): String = """
        <!DOCTYPE html>
        <html lang="pl">
        <head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
        <title>VideoSaver — ${escapeHtml(title)}</title></head>
        <body style="font-family: system-ui, sans-serif; margin: 24px; background: #101418; color: #eef2f6;">
        <h1 style="font-size: 20px;">${escapeHtml(title)}</h1>
        <p>${escapeHtml(text)}</p>
        </body>
        </html>
    """.trimIndent()

    private fun sendText(output: OutputStream, code: Int, reason: String, html: String, headOnly: Boolean = false) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        sendHeaders(output, code, reason, "text/html; charset=utf-8", bytes.size.toLong(), emptyMap())
        if (!headOnly) output.write(bytes)
        output.flush()
    }

    private fun sendHeaders(
        output: OutputStream, code: Int, reason: String,
        contentType: String, contentLength: Long, extra: Map<String, String>
    ) {
        val head = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: $contentLength\r\n")
            append("Connection: close\r\n")
            append("Cache-Control: no-store\r\n")
            extra.forEach { (k, v) -> append("$k: $v\r\n") }
            append("\r\n")
        }
        output.write(head.toByteArray(Charsets.US_ASCII))
    }

    private fun downloadFileName(item: MediaItem): String {
        val base = Logic.sanitizeFileName(item.title).ifEmpty { item.fileName.substringBeforeLast('.') }
        val ext = item.fileName.substringAfterLast('.', item.format).lowercase()
        return if (ext.isEmpty()) base else "$base.$ext"
    }

    private fun asciiFallback(name: String): String =
        name.map { c -> if (c.code in 32..126 && c != '"' && c != '\\') c else '_' }.joinToString("")

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun escapeHtml(text: String): String = text
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&#39;")

    private fun formatDuration(durationMs: Long): String {
        if (durationMs <= 0) return ""
        val totalSec = durationMs / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
}
