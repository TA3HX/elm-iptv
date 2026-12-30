package io.github.ta3hrj.elm.mobile

import io.github.ta3hrj.elm.core.AdultContent
import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.SearchText
import io.github.ta3hrj.elm.core.VodItem

data class Group<T>(val name: String, val items: List<T>)

/** Channels, films or series, ready for the lists and for searching. Built once, off the main thread. */
class Index<T> private constructor(
    val all: List<T>,
    val groups: List<Group<T>>,
    private val byId: Map<String, T>,
    private val searchKeys: List<String>,
) {
    fun find(ids: List<String>): List<T> = ids.mapNotNull { byId[it] }

    /** Entries whose names contain every word of [query], those starting with it first. */
    fun search(query: String): List<T> {
        val text = SearchText.normalize(query).trim()
        if (text.isEmpty()) return emptyList()
        val words = text.split(' ')
        val hits = all.indices.filter { i -> words.all { it in searchKeys[i] } }
        val (first, rest) = hits.partition { searchKeys[it].startsWith(text) }
        return (first + rest).map { all[it] }
    }

    companion object {
        private val EMPTY = Index<Nothing>(emptyList(), emptyList(), emptyMap(), emptyList())

        @Suppress("UNCHECKED_CAST")
        fun <T> empty(): Index<T> = EMPTY as Index<T>

        fun channels(list: List<Channel>, hideAdult: Boolean) = of(list, hideAdult, { it.streamUrl }, { it.group }, { it.name })
        fun vod(list: List<VodItem>, hideAdult: Boolean) = of(list, hideAdult, { it.providerId }, { it.category }, { it.name })

        private fun <T> of(list: List<T>, hideAdult: Boolean, id: (T) -> String, group: (T) -> String, name: (T) -> String): Index<T> {
            val adult = HashMap<String, Boolean>()
            val shown = if (hideAdult) list.filterNot { entry -> adult.getOrPut(group(entry)) { AdultContent.isAdultCategory(group(entry)) } } else list
            // The same entry twice would be the same row twice.
            val unique = shown.distinctBy(id)
            return Index(
                all = unique,
                groups = unique.groupBy(group).map { (key, items) -> Group(key, items) },
                byId = unique.associateBy(id),
                searchKeys = unique.map { SearchText.normalize(name(it)) },
            )
        }
    }
}
