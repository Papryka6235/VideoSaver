package pl.antoni.videosaver

/** Warianty kolorystyczne ikony aplikacji (ten sam design, inne kolory). Czysta logika — testowana na JVM. */

data class IconVariant(
    val id: String,
    val label: String,
    /** Nazwa komponentu activity-alias w manifeście (bez pakietu). */
    val alias: String,
    val background: Int,
    val circle: Int,
    val play: Int,
    val arrow: Int
)

object IconVariants {
    val all: List<IconVariant> = listOf(
        IconVariant("original", "Oryginalna", ".IconOriginal",
            0xFF0B0B10.toInt(), 0xFF1C1C27.toInt(), 0xFFFF2E63.toInt(), 0xFFFFFFFF.toInt()),
        IconVariant("black", "Czarna", ".IconBlack",
            0xFF000000.toInt(), 0xFF1A1A1A.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt()),
        IconVariant("pink", "Różowa", ".IconPink",
            0xFFFFD6E8.toInt(), 0xFFFFB3D1.toInt(), 0xFFFF5FA2.toInt(), 0xFFFFFFFF.toInt()),
        IconVariant("white", "Biała", ".IconWhite",
            0xFFFFFFFF.toInt(), 0xFFE8E8EE.toInt(), 0xFF1C1C27.toInt(), 0xFFFFFFFF.toInt()),
        IconVariant("blue", "Niebieska", ".IconBlue",
            0xFF0B1E3A.toInt(), 0xFF12305E.toInt(), 0xFF2E9BFF.toInt(), 0xFFFFFFFF.toInt()),
        IconVariant("violet", "Fioletowa", ".IconViolet",
            0xFF1D1033.toInt(), 0xFF2E1A52.toInt(), 0xFF8B5CF6.toInt(), 0xFFFFFFFF.toInt()),
        IconVariant("green", "Zielona", ".IconGreen",
            0xFF07231A.toInt(), 0xFF0E3A2A.toInt(), 0xFF22C55E.toInt(), 0xFFFFFFFF.toInt()),
        IconVariant("gold", "Złota", ".IconGold",
            0xFF2A1E05.toInt(), 0xFF453207.toInt(), 0xFFF5B301.toInt(), 0xFF3A2A00.toInt())
    )

    fun byId(id: String?): IconVariant = all.firstOrNull { it.id == id } ?: all.first()

    /** Dokładnie jeden alias włączony: wybrany. Zwraca alias -> włączony. */
    fun enabledStates(selectedId: String?): Map<String, Boolean> {
        val selected = byId(selectedId)
        return all.associate { it.alias to (it.id == selected.id) }
    }
}
