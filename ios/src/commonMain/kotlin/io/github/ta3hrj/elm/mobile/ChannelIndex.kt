package io.github.ta3hrj.elm.mobile

import io.github.ta3hrj.elm.core.AdultContent
import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.M3uVod
import io.github.ta3hrj.elm.core.SearchText

data class Group(val name: String, val channels: List<Channel>)

/** The live channels of a playlist, ready for the lists and for searching. Built once, off the main thread. */
class ChannelIndex private constructor(
    val all: List<Channel>,
    val groups: List<Group>,
    /** Films and episodes in the playlist, which this version does not show yet. */
    val filmCount: Int,
    private val byUrl: Map<String, Channel>,
    private val searchKeys: List<String>,
) {
    fun find(urls: List<String>): List<Channel> = urls.mapNotNull { byUrl[it] }

    /** Channels whose names contain every word of [query], those starting with it first. */
    fun search(query: String): List<Channel> {
        val text = SearchText.normalize(query).trim()
        if (text.isEmpty()) return emptyList()
        val words = text.split(' ')
        val hits = all.indices.filter { i -> words.all { it in searchKeys[i] } }
        val (first, rest) = hits.partition { searchKeys[it].startsWith(text) }
        return (first + rest).map { all[it] }
    }

    companion object {
        val EMPTY = ChannelIndex(emptyList(), emptyList(), 0, emptyMap(), emptyList())

        fun of(channels: List<Channel>, hideAdult: Boolean): ChannelIndex {
            val adult = HashMap<String, Boolean>()
            val live = ArrayList<Channel>(channels.size)
            var films = 0
            for (c in channels) {
                if (M3uVod.classify(c) != M3uVod.Kind.LIVE) films++
                else if (!hideAdult || !adult.getOrPut(c.group) { AdultContent.isAdultCategory(c.group) }) live += c
            }
            // The same address twice would be the same row twice.
            val unique = live.distinctBy { it.streamUrl }
            return ChannelIndex(
                all = unique,
                groups = unique.groupBy { it.group }.map { (name, list) -> Group(name, list) },
                filmCount = films,
                byUrl = unique.associateBy { it.streamUrl },
                searchKeys = unique.map { SearchText.normalize(it.name) },
            )
        }
    }
}
