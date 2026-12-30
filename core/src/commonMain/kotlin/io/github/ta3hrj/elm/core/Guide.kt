package io.github.ta3hrj.elm.core

/** A guide in memory: programmes by guide channel, found for a stream through its link. */
class Guide private constructor(
    private val links: Map<String, String>,
    private val byKey: Map<String, List<EpgProgramme>>,
) {
    val linkedChannels: Int get() = links.size
    val programmeCount: Int get() = byKey.values.sumOf { it.size }

    fun programmes(streamUrl: String): List<EpgProgramme> = links[streamUrl]?.let { byKey[it] }.orEmpty()

    /** The programme on air at [at], if any. */
    fun now(streamUrl: String, at: Long): EpgProgramme? {
        val list = programmes(streamUrl)
        val i = indexAt(list, at)
        return list.getOrNull(i)?.takeIf { it.start <= at && at < it.stop }
    }

    /** The first programme that starts after [at]. */
    fun next(streamUrl: String, at: Long): EpgProgramme? = programmes(streamUrl).firstOrNull { it.start > at }

    /** Guide channels of this guide with their programme count, for matching a channel by hand. */
    fun keys(): Map<String, Int> = byKey.mapValues { it.value.size }

    /** What is on now on the guide channel [key]. */
    fun nowByKey(key: String, at: Long): EpgProgramme? = byKey[key]?.let { list ->
        list.getOrNull(indexAt(list, at))?.takeIf { it.start <= at && at < it.stop }
    }

    /** The guide channel a stream is linked to, if any. */
    fun keyOf(streamUrl: String): String? = links[streamUrl]

    /** The same guide with links chosen by hand ([manual]: stream → guide channel; empty = none) over the automatic ones. */
    fun withLinks(manual: Map<String, String>): Guide {
        if (manual.isEmpty()) return this
        val next = links.toMutableMap()
        for ((url, key) in manual) if (key.isEmpty()) next.remove(url) else next[url] = key
        return Guide(next, byKey)
    }

    /** The same guide with every time moved by [ms] (a guide in another time zone). */
    fun shifted(ms: Long): Guide =
        if (ms == 0L) this else Guide(links, byKey.mapValues { (_, list) -> list.map { it.copy(start = it.start + ms, stop = it.stop + ms) } })

    /**
     * Programmes of [streams] whose title contains [query] (case and Turkish letters ignored) that end after
     * [from], soonest first: the stream address with each. [check] is called now and then and may throw to stop.
     */
    fun search(streams: List<String>, query: String, from: Long, limit: Int = 100, check: () -> Unit = {}): List<Pair<String, EpgProgramme>> {
        val q = SearchText.normalize(query)
        if (q.isEmpty()) return emptyList()
        return streams.asSequence()
            .onEach { check() }
            .flatMap { url -> programmes(url).asSequence().filter { it.stop > from && SearchText.normalize(it.title).contains(q) }.map { url to it } }
            .sortedBy { it.second.start }
            .take(limit)
            .toList()
    }

    /** Index of the last programme starting at or before [at] (binary search on the sorted list). */
    private fun indexAt(list: List<EpgProgramme>, at: Long): Int {
        var lo = 0
        var hi = list.lastIndex
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (list[mid].start <= at) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return found
    }

    companion object {
        val EMPTY = Guide(emptyMap(), emptyMap())

        fun of(links: Map<String, String>, programmes: List<EpgProgramme>): Guide =
            Guide(links.toMap(), programmes.groupBy { it.channelKey }.mapValues { (_, list) -> list.sortedBy { it.start } })
    }
}
