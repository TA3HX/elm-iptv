package io.github.ta3hrj.elm.mobile

import okio.Buffer
import okio.Source
import okio.buffer
import io.github.ta3hrj.elm.core.Catchup
import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.EpgChannelRef
import io.github.ta3hrj.elm.core.EpgProgramme
import io.github.ta3hrj.elm.core.Episode
import io.github.ta3hrj.elm.core.Guide
import io.github.ta3hrj.elm.core.GuideReader
import io.github.ta3hrj.elm.core.HttpFetcher
import io.github.ta3hrj.elm.core.PlaylistException
import io.github.ta3hrj.elm.core.PlaylistLoader
import io.github.ta3hrj.elm.core.PlaylistParts
import io.github.ta3hrj.elm.core.SeriesInfo
import io.github.ta3hrj.elm.core.SimpleXml
import io.github.ta3hrj.elm.core.VodItem
import io.github.ta3hrj.elm.core.VodKind
import io.github.ta3hrj.elm.core.XtreamAccount
import io.github.ta3hrj.elm.core.XtreamClient
import io.github.ta3hrj.elm.core.tx
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import okio.IOException
import kotlin.coroutines.coroutineContext

/** What a playlist holds, as kept on the phone, so the list is there at once when the app opens. */
@Serializable
data class Content(
    val live: List<Channel>,
    val epgUrls: List<String> = emptyList(),
    /** The Xtream server's time zone; archive times are given in it. */
    val timezone: String? = null,
    /** M3U only: films, series and the episodes by series (an Xtream server is asked for them when they are opened). */
    val movies: List<VodItem> = emptyList(),
    val series: List<VodItem> = emptyList(),
    val episodes: Map<String, List<Episode>> = emptyMap(),
)

@Serializable
private data class KeptGuide(
    val at: Long,
    val links: Map<String, String>,
    val programmes: List<EpgProgramme>,
    /** Where it is from: another address must not show this guide as its own. */
    val urls: List<String> = emptyList(),
    /** Its channels, id → name, for matching one by hand, and the matches it was read with. */
    val sources: Map<String, String> = emptyMap(),
    val manual: Map<String, String> = emptyMap(),
)

/** [sources]: the guide's own channels, id → name. */
class LoadedGuide(val guide: Guide, val sources: Map<String, String>) {
    companion object {
        val EMPTY = LoadedGuide(Guide.EMPTY, emptyMap())
    }
}

/** Asks [check] before every piece and ends a file that unpacks to more than any guide has. */
private class Watched(private val from: Source, private val check: () -> Unit) : Source by from {
    private var left = MAX_UNPACKED_BYTES

    override fun read(sink: Buffer, byteCount: Long): Long {
        check()
        return from.read(sink, byteCount).also { if (it > 0) left -= it; if (left < 0) throw IOException("the guide is too large") }
    }

    private companion object {
        const val MAX_UNPACKED_BYTES = 2_000_000_000L
    }
}

/** Downloads playlists, films and guides, and keeps them as files. */
class Library(
    private val files: Files,
    private val http: HttpFetcher,
    private val userAgent: String,
    private val background: CoroutineDispatcher,
    private val now: () -> Long,
) {
    class Downloaded(val content: Content, val expiresAt: Long?)

    private val loader = PlaylistLoader(http, userAgent)

    /** One file at a time, so a slow write can never end after a newer one. */
    private val writing = Mutex()

    suspend fun kept(p: SavedPlaylist): Content? = read(contentFile(p.id), Content.serializer())

    /** @throws PlaylistException with what to tell the user */
    suspend fun download(p: SavedPlaylist): Downloaded {
        val loaded = loader.load(p.source())
        val content = when {
            p.isCameras -> return Downloaded(Content(loaded.channels), null)
            p.isXtream -> Content(loaded.channels, loaded.epgUrls, loaded.account?.serverTimezone)
            else -> withContext(background) {
                PlaylistParts.of(loaded.channels).let { Content(it.live, loaded.epgUrls, null, it.movies, it.series, it.episodes) }
            }
        }
        return Downloaded(content, loaded.account?.expiresAt)
    }

    suspend fun keep(id: Long, content: Content) = write(contentFile(id), Content.serializer(), content)

    suspend fun forget(id: Long) = withContext(background) {
        writing.withLock { (listOf(contentFile(id), guideFile(id)) + VodKind.entries.map { vodFile(id, it) }).forEach(files::delete) }
    }

    /** Films or series: those of the M3U list, or the server's (kept until [refresh]). */
    suspend fun vod(p: SavedPlaylist, content: Content, kind: VodKind, refresh: Boolean): List<VodItem> {
        if (!p.isXtream) return if (kind == VodKind.MOVIE) content.movies else content.series
        val file = vodFile(p.id, kind)
        val serializer = ListSerializer(VodItem.serializer())
        if (!refresh) read(file, serializer)?.let { return it }
        val items = online { if (kind == VodKind.MOVIE) xtream(p).movies() else xtream(p).series() }
        write(file, serializer, items)
        return items
    }

    suspend fun movieInfo(p: SavedPlaylist, item: VodItem) = if (p.isXtream) online { xtream(p).movieInfo(item.providerId) } else null

    suspend fun seriesInfo(p: SavedPlaylist, content: Content, item: VodItem): SeriesInfo {
        if (p.isXtream) return online { xtream(p).seriesInfo(item.providerId) }
        val seasons = content.episodes[item.providerId].orEmpty().groupBy { it.season }.entries.sortedBy { it.key }
        return SeriesInfo(null, null, item.category, null, null, item.poster, null, seasons.associate { (season, list) -> season to list.sortedBy { it.number } })
    }

    fun vodUrl(p: SavedPlaylist, item: VodItem, episode: Episode?): String = when {
        !p.isXtream -> episode?.id ?: item.providerId
        episode != null -> xtream(p).episodeUrl(episode.id, episode.containerExtension)
        else -> xtream(p).movieUrl(item.providerId, item.containerExtension)
    }

    /**
     * The guide from [pastDays][Catchup.availableDays] ago to two days ahead; downloaded when the kept one is old or was
     * read with other matches than [manual].
     */
    suspend fun guide(p: SavedPlaylist, content: Content, refresh: Boolean, manual: Map<String, String> = emptyMap()): LoadedGuide {
        val typed = p.guideUrl.split(',', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        val urls = typed.ifEmpty { content.epgUrls }
        if (urls.isEmpty() || content.live.isEmpty()) return LoadedGuide.EMPTY
        val shift = p.guideShiftMinutes * 60_000L
        val kept = read(guideFile(p.id), KeptGuide.serializer())?.takeIf { it.urls == urls }
        if (kept != null && !refresh && kept.manual == manual && now() - kept.at in 0..GUIDE_MAX_AGE_MS) return kept.guide(shift)
        val pastDays = content.live.maxOf { Catchup.availableDays(it.catchupDays, it.catchupType) }.coerceIn(1, 7)
        val channels = content.live.map { EpgChannelRef(it.streamUrl, it.name, it.epgId) }
        val links = LinkedHashMap<String, String>()
        val sources = LinkedHashMap<String, String>()
        val programmes = ArrayList<EpgProgramme>()
        var problem: PlaylistException? = null
        val context = coroutineContext
        for (url in urls) {
            context.ensureActive()
            try {
                val result = online {
                    http.download(url, p.userAgent?.ifBlank { null } ?: userAgent) { code, source ->
                        if (code !in 200..299) throw PlaylistException(tx("Yayın akışı indirilemedi: HTTP ", "Guide download failed: HTTP ") + code)
                        GuideReader(maxProgrammes = GuideReader.MAX_PROGRAMMES - programmes.size).import(
                            SimpleXml(Watched(SimpleXml.unzipped(source)) { context.ensureActive() }.buffer()), channels, now() - pastDays * DAY_MS, now() + 2 * DAY_MS, alreadyLinked = links.keys, manual = manual,
                        )
                    }
                }
                result.links.forEach { links[it.streamUrl] = it.epgKey }
                programmes += result.programmes
                result.sourceChannels.forEach { sources[it.id] = it.name }
            } catch (e: PlaylistException) {
                problem = e
            }
        }
        // An old guide is better than none.
        if (links.isEmpty() && problem != null) return kept?.guide(shift, manual) ?: throw problem
        val fresh = KeptGuide(now(), links, programmes, urls, sources, manual)
        write(guideFile(p.id), KeptGuide.serializer(), fresh)
        return fresh.guide(shift)
    }

    private suspend fun KeptGuide.guide(shift: Long, chosen: Map<String, String> = emptyMap()): LoadedGuide =
        withContext(background) { LoadedGuide(Guide.of(links, programmes).withLinks(chosen).shifted(shift), sources) }

    /** Asked again each time: how many connections are in use changes. */
    suspend fun account(p: SavedPlaylist): XtreamAccount = online { xtream(p).account() }

    private fun xtream(p: SavedPlaylist) = XtreamClient(http, p.xtream(), loader.userAgentFor(p.source()))

    private suspend fun <T> online(block: suspend () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw PlaylistException(tx("Bağlantı kurulamadı: ", "Could not connect: ") + (e.message ?: e::class.simpleName), e)
    }

    suspend fun <T> read(name: String, serializer: KSerializer<T>): T? = withContext(background) {
        runCatching { files.read(name)?.let { json.decodeFromString(serializer, it) } }.getOrNull()
    }

    /** Not kept when the phone is full; it is downloaded again next time. */
    private suspend fun <T> write(name: String, serializer: KSerializer<T>, value: T) = withContext(background) {
        writing.withLock { runCatching { files.write(name, json.encodeToString(serializer, value), replaceable = true) } }
        Unit
    }

    companion object {
        const val DAY_MS = 86_400_000L
        const val GUIDE_MAX_AGE_MS = 12 * 3_600_000L

        fun contentFile(id: Long) = "content-$id.json"
        private fun guideFile(id: Long) = "guide-$id.json"
        private fun vodFile(id: Long, kind: VodKind) = "${kind.name.lowercase()}-$id.json"
    }
}
