package pl.antoni.videosaver

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration

/** Ustawienia interfejsu i prywatności (motyw, akcent, schowek, eksport). */
class UiPrefs(context: Context) {
    private val p: SharedPreferences =
        context.getSharedPreferences("videosaver", Context.MODE_PRIVATE)

    /** 0 ciemny (palety), 1 jasny, 2 systemowy. */
    var themeMode: Int
        get() = p.getInt("themeMode", 0)
        set(v) = p.edit().putInt("themeMode", v).apply()

    /** Indeks koloru przewodniego z ACCENTS (-1 = kolor palety). */
    var accentIndex: Int
        get() = p.getInt("accentIndex", -1)
        set(v) = p.edit().putInt("accentIndex", v).apply()

    /** Wykrywanie linków ze schowka (tylko przy otwartej aplikacji). */
    var clipboardDetect: Boolean
        get() = p.getBoolean("clipboardDetect", false)
        set(v) = p.edit().putBoolean("clipboardDetect", v).apply()

    /** Folder eksportu wybrany przez użytkownika (SAF tree URI), pusty = galeria. */
    var exportTreeUri: String
        get() = p.getString("exportTreeUri", "") ?: ""
        set(v) = p.edit().putString("exportTreeUri", v).apply()

    /** Widok biblioteki: 0 lista, 1 siatka. */
    var libraryGrid: Boolean
        get() = p.getBoolean("libraryGrid", false)
        set(v) = p.edit().putBoolean("libraryGrid", v).apply()

    companion object {
        /** Kolory przewodnie do wyboru: nazwa -> (akcent, akcent2). */
        val ACCENTS: List<Pair<String, Pair<Int, Int>>> = listOf(
            "Różowo-czerwony" to (0xFFFF2E63.toInt() to 0xFFFF6B35.toInt()),
            "Fioletowy" to (0xFF8B5CF6.toInt() to 0xFFEC4899.toInt()),
            "Turkusowy" to (0xFF00C2A8.toInt() to 0xFF38BDF8.toInt()),
            "Niebieski" to (0xFF2563EB.toInt() to 0xFF06B6D4.toInt()),
            "Zielony" to (0xFF16A34A.toInt() to 0xFF84CC16.toInt()),
            "Pomarańczowy" to (0xFFF97316.toInt() to 0xFFFACC15.toInt()),
            "Złoty" to (0xFFD97706.toInt() to 0xFFF59E0B.toInt()),
            "Różowy" to (0xFFEC4899.toInt() to 0xFFF9A8D4.toInt())
        )

        val LIGHT_PALETTE = Palette(
            0xFFF6F6F9.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0xFFE2E2EA.toInt(),
            0xFFFF2E63.toInt(), 0xFFFF6B35.toInt(), 0xFF16161F.toInt(), 0xFF5C5C6E.toInt(),
            "Jasny"
        )

        /** Efektywna paleta wg trybu motywu, palety ciemnej i koloru przewodniego. */
        fun effectivePalette(context: Context, prefs: Prefs, ui: UiPrefs): Palette {
            val night = (context.resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            var pal = when (ui.themeMode) {
                1 -> LIGHT_PALETTE
                2 -> if (night) PALETTES[prefs.theme.coerceIn(0, PALETTES.lastIndex)] else LIGHT_PALETTE
                else -> PALETTES[prefs.theme.coerceIn(0, PALETTES.lastIndex)]
            }
            val accent = ACCENTS.getOrNull(ui.accentIndex)
            if (accent != null) {
                pal = pal.copy(accent = accent.second.first, accent2 = accent.second.second)
            }
            return pal
        }
    }
}
