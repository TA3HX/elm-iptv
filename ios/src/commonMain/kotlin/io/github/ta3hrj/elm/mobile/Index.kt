package io.github.ta3hrj.elm.mobile

import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.SearchText
import io.github.ta3hrj.elm.core.VodItem
import io.github.ta3hrj.elm.core.VodOrder
import io.github.ta3hrj.elm.core.sortedVod

/** [locked]: known by name only until the PIN is entered. */
data class Group<T>(val name: String, val items: List<T>, val locked: Boolean = false)

/** Channels, films or series, ready for the lists and for searching. Built once, off the main thread. */
class Index<T> private constructor(
    /** What can be opened now, without locked categories. */
    val all: List<T>,
    val groups: List<Group<T>>,
    private val byId: Map<String, T>,
    private val searchKeys: List<String>,
) {
    fun find(ids: List<String>): List<T> = ids.mapNotNull { byId[it] }

    /** Entries whose names contain every word of [query], those starting with it first. A number finds its channel. */
    fun search(query: String): List<T> {
        val text = SearchText.normalize(query).trim()
        if (text.isEmpty()) return emptyList()
        val words = text.split(' ')
        val hits = all.indices.filter { i -> words.all { it in searchKeys[i] } }
        val (first, rest) = hits.partition { searchKeys[it].startsWith(text) }
        val numbered = text.toIntOrNull()?.let { number -> all.filter { (it as? Channel)?.number == number } }.orEmpty()
        return (numbered + (first + rest).map { all[it] }).distinct()
    }

    companion object {
        private val EMPTY = Index<Nothing>(emptyList(), emptyList(), emptyMap(), emptyList())

        @Suppress("UNCHECKED_CAST")
        fun <T> empty(): Index<T> = EMPTY as Index<T>

        fun channels(list: List<Channel>, rules: Rules, order: ListOrder = ListOrder.PLAYLIST, groupOrder: ListOrder = ListOrder.PLAYLIST) =
            of(list, rules, { it.streamUrl }, { it.group }, { it.name }, groupOrder == ListOrder.NAME) { entries ->
                when (order) {
                    ListOrder.PLAYLIST -> entries
                    ListOrder.NAME -> entries.sortedBy { it.key }
                    // Channels without a number go after the numbered ones, in list order.
                    ListOrder.NUMBER -> entries.sortedBy { it.item.number ?: Int.MAX_VALUE }
                }
            }

        fun vod(list: List<VodItem>, rules: Rules, order: VodOrder = VodOrder.PLAYLIST) =
            of(list.sortedVod(order), rules, { it.providerId }, { it.category }, { it.name }, groupsByName = false) { it }

        private class Entry<T>(val item: T, val key: String)

        private fun <T> of(
            list: List<T>, rules: Rules, id: (T) -> String, group: (T) -> String, name: (T) -> String,
            groupsByName: Boolean, sort: (List<Entry<T>>) -> List<Entry<T>>,
        ): Index<T> {
            val shows = HashMap<String, Boolean>()
            val locks = HashMap<String, Boolean>()
            val shown = list.filter { id(it) !in rules.hidden && shows.getOrPut(group(it)) { rules.shows(group(it)) } }
            // The same entry twice would be the same row twice.
            val open = sort(shown.filterNot { locks.getOrPut(group(it)) { rules.locked(group(it)) } }.distinctBy(id).map { Entry(it, SearchText.normalize(name(it))) })
            val items = open.groupBy({ group(it.item) }, { it.item })
            val names = shown.map(group).distinct().let { names -> if (groupsByName) names.sortedBy { SearchText.normalize(it) } else names }
            val all = open.map { it.item }
            return Index(
                all = all,
                groups = names.map { Group(it, items[it].orEmpty(), locked = locks[it] == true) },
                byId = all.associateBy(id),
                searchKeys = open.map { it.key },
            )
        }
    }
}
