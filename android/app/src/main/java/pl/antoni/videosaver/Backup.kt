package pl.antoni.videosaver

import com.fasterxml.jackson.databind.ObjectMapper

/** Kopia zapasowa ustawień i historii (JSON) — eksport/import w zakładce Więcej. */
object Backup {
    private val mapper = ObjectMapper()

    fun export(prefs: Prefs, history: List<HistoryEntry>): String {
        val root = linkedMapOf<String, Any?>(
            "app" to "VideoSaver",
            "backupVersion" to 1,
            "exportedAt" to System.currentTimeMillis(),
            "prefs" to prefs.snapshot().mapValues { (_, v) ->
                if (v is Set<*>) v.map { it.toString() } else v
            },
            "history" to history.map { e ->
                linkedMapOf<String, Any?>(
                    "title" to e.title, "url" to e.url, "platform" to e.platform,
                    "status" to e.status, "message" to e.message,
                    "createdAt" to e.createdAt, "format" to e.format, "height" to e.height
                )
            }
        )
        return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root)
    }

    /** Zwraca (ustawienia, historia) albo rzuca IllegalArgumentException po polsku. */
    fun parse(json: String): Pair<Map<String, Any?>, List<HistoryEntry>> {
        val root = try {
            mapper.readTree(json)
        } catch (e: Exception) {
            throw IllegalArgumentException("To nie jest prawidłowy plik kopii zapasowej VideoSaver.")
        }
        if (root.get("app")?.asText() != "VideoSaver") {
            throw IllegalArgumentException("To nie jest kopia zapasowa VideoSaver.")
        }
        val prefsNode = root.get("prefs")
        val prefs = mutableMapOf<String, Any?>()
        prefsNode?.fieldNames()?.forEachRemaining { key ->
            val node = prefsNode.get(key)
            prefs[key] = when {
                node.isBoolean -> node.asBoolean()
                node.isInt -> node.asInt()
                node.isLong -> node.asLong()
                node.isFloatingPointNumber -> node.asDouble().toFloat()
                node.isTextual -> node.asText()
                node.isArray -> node.map { it.asText() }
                else -> null
            }
        }
        val history = mutableListOf<HistoryEntry>()
        root.get("history")?.forEach { node ->
            history.add(HistoryEntry(
                id = 0,
                title = node.get("title")?.asText() ?: "",
                url = node.get("url")?.asText() ?: "",
                platform = node.get("platform")?.asText() ?: "",
                status = node.get("status")?.asText() ?: "OK",
                message = node.get("message")?.asText() ?: "",
                createdAt = node.get("createdAt")?.asLong() ?: System.currentTimeMillis(),
                format = node.get("format")?.asText() ?: "mp4",
                height = node.get("height")?.asInt() ?: 0
            ))
        }
        return prefs to history
    }
}
