package pl.antoni.videosaver

import java.security.MessageDigest
import java.util.Locale

/**
 * Czysta logika biblioteki (foldery, tagi, duplikaty, PIN, automatyczne
 * porządkowanie) — bez Androida, testowana na JVM w tests/LogicTest.kt.
 * Warstwa SQLite jest w Store.kt i korzysta z funkcji z tego pliku.
 */

/** Folder/kolekcja w bibliotece. [hidden] = folder ukryty (np. za PIN-em). */
data class LibraryFolder(
    val id: Long,
    val name: String,
    val hidden: Boolean = false,
    val createdAt: Long = 0L,
    /** Liczba plików w folderze (uzupełniana przez Store.allFolders). */
    val itemCount: Int = 0
)

/** Statystyki biblioteki do ekranu „Więcej"/podsumowania pamięci. */
data class LibraryStats(
    val totalFiles: Int,
    val totalBytes: Long,
    val videoCount: Int,
    val audioCount: Int,
    /** Wolne miejsce na partycji z biblioteką (bajty). */
    val freeBytes: Long
)

object LibraryLogic {

    // ------------------------------------------------------------------ tagi

    /** Maksymalna liczba tagów jednego pliku i długość pojedynczego tagu. */
    const val MAX_TAGS = 20
    const val MAX_TAG_LENGTH = 40

    /**
     * Normalizuje tagi wpisane jako tekst rozdzielony przecinkami
     * (np. „Muzyka, ulubione , #Muzyka" -> ["muzyka", "ulubione"]):
     * przycinanie, małe litery, usuwanie wiodącego „#", zwijanie białych
     * znaków, bez duplikatów i pustych wpisów, kolejność pierwszego wystąpienia.
     * Tag może zawierać spacje („moje filmy"), ale nie przecinek.
     */
    fun normalizeTags(input: String): List<String> =
        input.split(',')
            .map { normalizeTag(it) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_TAGS)

    /** Normalizuje listę tagów (każdy element może zawierać przecinki). */
    fun normalizeTags(tags: List<String>): List<String> =
        normalizeTags(tags.joinToString(","))

    /** Pojedynczy tag po normalizacji (pusty string = tag do odrzucenia). */
    fun normalizeTag(tag: String): String =
        tag.trim().trimStart('#').trim()
            .replace(Regex("""\s+"""), " ")
            .lowercase(Locale.ROOT)
            .take(MAX_TAG_LENGTH)
            .trim()

    /** Tagi do zapisu w kolumnie media.tags (lista po przecinku, bez spacji). */
    fun tagsToString(tags: List<String>): String =
        normalizeTags(tags).joinToString(",")

    /**
     * Pliki oznaczone danym tagiem (porównanie po normalizacji, więc
     * wielkość liter i „#" nie mają znaczenia). Pusty tag = wszystkie pliki.
     */
    fun filterByTag(items: List<MediaItem>, tag: String): List<MediaItem> {
        val wanted = normalizeTag(tag)
        if (wanted.isEmpty()) return items
        return items.filter { item -> item.tags.any { normalizeTag(it) == wanted } }
    }

    /** Wszystkie tagi użyte w bibliotece, alfabetycznie (do chipów w UI). */
    fun allTags(items: List<MediaItem>): List<String> =
        items.flatMap { it.tags }
            .map { normalizeTag(it) }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()

    // ------------------------------------------------------------- duplikaty

    /**
     * Nazwa bazowa pliku do wykrywania duplikatów: bez rozszerzenia,
     * małymi literami i bez dopisku kopii „ (2)", „ (3)" nadawanego przy
     * pobraniu pliku o tej samej nazwie (np. „Film (2).mp4" -> „film").
     */
    fun baseName(fileName: String): String {
        var base = fileName.trim().substringAfterLast('/').substringAfterLast('\\')
        val dot = base.lastIndexOf('.')
        if (dot > 0) base = base.substring(0, dot)
        base = base.replace(Regex("""\s*\(\d+\)\s*$"""), "")
        return base.trim().replace(Regex("""\s+"""), " ").lowercase(Locale.ROOT)
    }

    /**
     * Grupy prawdopodobnie identycznych plików (tylko grupy > 1).
     * Dwa pliki trafiają do jednej grupy, gdy:
     *  - mają ten sam rozmiar (> 0) i tę samą nazwę bazową pliku, albo
     *  - mają ten sam niepusty source_url i ten sam format.
     * Powiązania łączą się przechodnio (A=B i B=C daje jedną grupę A,B,C).
     * Kolejność: wewnątrz grupy jak na wejściu, grupy malejąco po łącznym
     * rozmiarze (największe oszczędności miejsca na górze).
     */
    fun groupDuplicates(items: List<MediaItem>): List<List<MediaItem>> {
        if (items.size < 2) return emptyList()
        val parent = IntArray(items.size) { it }
        fun find(x: Int): Int {
            var root = x
            while (parent[root] != root) root = parent[root]
            var cur = x
            while (parent[cur] != root) { val next = parent[cur]; parent[cur] = root; cur = next }
            return root
        }
        fun union(a: Int, b: Int) {
            val ra = find(a); val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }
        fun linkBy(key: (MediaItem) -> String?) {
            val firstByKey = HashMap<String, Int>()
            items.forEachIndexed { index, item ->
                val k = key(item) ?: return@forEachIndexed
                val first = firstByKey[k]
                if (first == null) firstByKey[k] = index else union(first, index)
            }
        }
        // ten sam rozmiar i ta sama nazwa bazowa (rozmiar 0 pomijamy — brak danych)
        linkBy { item ->
            val base = baseName(item.fileName)
            if (item.sizeBytes > 0 && base.isNotEmpty()) "${item.sizeBytes}|$base" else null
        }
        // ten sam materiał źródłowy w tym samym formacie
        linkBy { item ->
            val url = item.sourceUrl?.trim().orEmpty()
            if (url.isNotEmpty()) "$url|${item.format.lowercase(Locale.ROOT)}" else null
        }
        return items.indices
            .groupBy { find(it) }
            .values
            .filter { it.size > 1 }
            .map { indices -> indices.map { items[it] } }
            .sortedWith(
                compareByDescending<List<MediaItem>> { group -> group.sumOf { it.sizeBytes } }
                    .thenBy { group -> group.first().id }
            )
    }

    // ---------------------------------------------- automatyczne porządkowanie

    /**
     * Nazwa folderu automatycznego porządkowania albo null, gdy wyłączone.
     * Tryby (Prefs.autoOrganize): 0 = wył., 1 = wg platformy (np. „YouTube"),
     * 2 = wg formatu (np. „MP4"). Brak danych daje folder „Inne".
     */
    fun autoOrganizeFolderName(mode: Int, platform: String, format: String): String? =
        when (mode) {
            1 -> platform.trim().replace(Regex("""\s+"""), " ").ifEmpty { "Inne" }
            2 -> format.trim().trimStart('.').uppercase(Locale.ROOT).ifEmpty { "INNE" }
            else -> null
        }

    // ------------------------------------------------------------------- PIN

    /**
     * Stała sól aplikacyjna do hasha PIN-u.
     *
     * Uczciwie: to wyłącznie lokalna blokada interfejsu (ukryte foldery /
     * wejście do aplikacji), a NIE szyfrowanie plików. Pliki w bibliotece
     * pozostają zapisane jawnie w prywatnym folderze aplikacji; osoba z
     * dostępem do danych aplikacji (np. odblokowany telefon, kopia zapasowa,
     * root) może je odczytać bez PIN-u, a krótki PIN da się też złamać
     * siłowo na samym hashu. Sól jest stała dla aplikacji, więc chroni tylko
     * przed gotowymi tablicami hashy, nie przed atakiem celowanym.
     */
    const val PIN_SALT = "videosaver-pin-v1"

    /** PIN poprawny formalnie: 4–8 cyfr. */
    fun isValidPin(pin: String): Boolean =
        pin.length in 4..8 && pin.all { it.isDigit() }

    /** SHA-256(sól + ":" + PIN) jako hex małymi literami (64 znaki). */
    fun hashPin(pin: String, salt: String = PIN_SALT): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$salt:$pin".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * Czy PIN pasuje do zapisanego hasha (Prefs.pinHash).
     * Pusty hash = PIN nieustawiony, więc zawsze false (UI sprawdza osobno,
     * czy blokada jest włączona). Porównanie w stałym czasie.
     */
    fun verifyPin(pin: String, expectedHash: String, salt: String = PIN_SALT): Boolean {
        if (expectedHash.isBlank()) return false
        val actual = hashPin(pin, salt).toByteArray(Charsets.UTF_8)
        val expected = expectedHash.trim().lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(actual, expected)
    }
}
