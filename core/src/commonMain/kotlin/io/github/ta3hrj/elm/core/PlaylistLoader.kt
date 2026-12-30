package io.github.ta3hrj.elm.core

import okio.IOException

/** Channels of a downloaded playlist, plus account details for Xtream sources. */
data class LoadedPlaylist(
    val channels: List<Channel>,
    val account: XtreamAccount? = null,
    /** Guide (XMLTV) addresses the source announces: M3U `url-tvg`, or Xtream's `xmltv.php`. */
    val epgUrls: List<String> = emptyList(),
)

/** Downloads a playlist from any supported source and returns its channels. */
class PlaylistLoader(
    internal val http: HttpFetcher,
    private val defaultUserAgent: String,
) {
    suspend fun load(source: PlaylistSource): LoadedPlaylist = try {
        when (source) {
            is PlaylistSource.M3u -> loadM3u(source).let { LoadedPlaylist(it.channels, epgUrls = it.epgUrls) }
            is PlaylistSource.Cameras -> LoadedPlaylist(M3uParser.parse(source.text))
            is PlaylistSource.Xtream -> XtreamClient(http, source, userAgentFor(source)).run {
                val account = account()
                val channels = liveChannels()
                if (channels.isEmpty()) throw PlaylistException(tx("Hesapta canlı kanal bulunamadı.", "No live channels found in the account."))
                LoadedPlaylist(channels, account, listOf(xmltvUrl()))
            }
        }
    } catch (e: PlaylistException) {
        throw e
    } catch (e: IOException) {
        throw PlaylistException(tx("Bağlantı kurulamadı: ", "Could not connect: ") + (e.message ?: e::class.simpleName), e)
    }

    fun userAgentFor(source: PlaylistSource): String = source.userAgent?.ifBlank { null } ?: defaultUserAgent

    private suspend fun loadM3u(source: PlaylistSource.M3u): M3uParser.Result {
        val url = source.url.trim().let { if (it.contains("://")) it else "http://$it" }
        if (WebUrl.parse(url) == null) throw PlaylistException(tx("Geçersiz M3U adresi.", "Invalid M3U address."))
        return http.get(url, userAgentFor(source)) { answer ->
            if (!answer.ok) throw PlaylistException(tx("Liste indirilemedi: HTTP ", "Playlist download failed: HTTP ") + answer.code)
            val lines = answer.lines().iterator()
            val head = ArrayList<String>()
            while (lines.hasNext() && (head.isEmpty() || head.last().isBlank())) head += lines.next()
            if (head.lastOrNull().orEmpty().trimStart().startsWith("<")) {
                throw PlaylistException(tx("Adres bir M3U listesi yerine web sayfası döndürdü.", "The address returned a web page instead of an M3U playlist."))
            }
            val result = M3uParser.parsePlaylist(head.asSequence() + lines.asSequence())
            if (result.channels.isEmpty()) throw PlaylistException(tx("Listede oynatılabilir kanal bulunamadı.", "No playable channels in the playlist."))
            result
        }
    }
}
