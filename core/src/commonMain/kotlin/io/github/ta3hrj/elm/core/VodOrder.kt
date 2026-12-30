package io.github.ta3hrj.elm.core

/** Order of films and series in a category; the names are also those in backups. */
enum class VodOrder { PLAYLIST, ADDED_NEW, ADDED_OLD, NAME, NAME_DESC, RATING, YEAR, YEAR_OLD }

/** Items without a rating, year or date go last. */
fun List<VodItem>.sortedVod(order: VodOrder): List<VodItem> {
    fun VodItem.yearNumber() = year?.take(4)?.toIntOrNull()
    fun byName() = map { it to SearchText.normalize(it.name) }
    return when (order) {
        VodOrder.PLAYLIST -> this
        VodOrder.NAME -> byName().sortedBy { it.second }.map { it.first }
        VodOrder.NAME_DESC -> byName().sortedByDescending { it.second }.map { it.first }
        VodOrder.RATING -> sortedByDescending { it.rating?.replace(',', '.')?.toDoubleOrNull() ?: -1.0 }
        VodOrder.YEAR -> sortedByDescending { it.yearNumber() ?: -1 }
        VodOrder.YEAR_OLD -> sortedBy { it.yearNumber() ?: Int.MAX_VALUE }
        VodOrder.ADDED_NEW -> sortedByDescending { it.added ?: Long.MIN_VALUE }
        VodOrder.ADDED_OLD -> sortedBy { it.added ?: Long.MAX_VALUE }
    }
}

fun VodOrder.label(): String = when (this) {
    VodOrder.PLAYLIST -> tx("Listedeki sıra", "Playlist order")
    VodOrder.ADDED_NEW -> tx("Yeni eklenen önce", "Newly added first")
    VodOrder.ADDED_OLD -> tx("Eski eklenen önce", "Oldest added first")
    VodOrder.NAME -> tx("Ada göre (A–Z)", "By name (A–Z)")
    VodOrder.NAME_DESC -> tx("Ada göre (Z–A)", "By name (Z–A)")
    VodOrder.RATING -> tx("Puana göre", "By rating")
    VodOrder.YEAR -> tx("Yeni yapım önce", "Newest year first")
    VodOrder.YEAR_OLD -> tx("Eski yapım önce", "Oldest year first")
}
