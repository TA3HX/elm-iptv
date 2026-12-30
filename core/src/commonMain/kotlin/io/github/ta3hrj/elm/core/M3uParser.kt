package io.github.ta3hrj.elm.core

/**
 * Parser for extended M3U / M3U8 IPTV playlists.
 *
 * Supports `#EXTINF` attributes (tvg-id, tvg-name, tvg-logo, group-title, catchup-days),
 * `#EXTGRP`, `#EXTVLCOPT:http-user-agent=` and plain URL lines. Lines it does not know are ignored.
 */
object M3uParser {

    private val attributeRegex = Regex("""([A-Za-z0-9_-]+)\s*=\s*"([^"]*)"""")

    /** Channels plus the guide (XMLTV) addresses announced in the `#EXTM3U` header. */
    data class Result(val channels: List<Channel>, val epgUrls: List<String>)

    fun parsePlaylist(lines: Sequence<String>): Result {
        val channels = ArrayList<Channel>()
        val epgUrls = LinkedHashSet<String>()
        // Playlist-wide catch-up defaults from the #EXTM3U header.
        var defaultCatchup: String? = null
        var defaultCatchupSource: String? = null
        var defaultCatchupDays = 0
        var pendingInfo: ExtInf? = null
        var pendingGroup: String? = null
        var pendingUserAgent: String? = null

        for (rawLine in lines) {
            val line = rawLine.trim().removePrefix("﻿")
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTM3U", ignoreCase = true) -> {
                    val attributes = attributeRegex.findAll(line)
                        .associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    listOfNotNull(attributes["url-tvg"], attributes["x-tvg-url"], attributes["tvg-url"])
                        .flatMap { it.split(',', ' ') }
                        .map { it.trim() }
                        .filter { isStreamUrl(it) }
                        .forEach { epgUrls += it }
                    defaultCatchup = attributes["catchup"]?.trim()?.ifEmpty { null }
                    defaultCatchupSource = attributes["catchup-source"]?.trim()?.ifEmpty { null }
                    defaultCatchupDays = attributes["catchup-days"]?.trim()?.toIntOrNull() ?: 0
                }
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    pendingInfo = parseExtInf(line)
                    pendingGroup = null
                    pendingUserAgent = null
                }
                line.startsWith("#EXTGRP:", ignoreCase = true) ->
                    pendingGroup = line.substringAfter(':').trim().ifEmpty { null }
                line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                    val option = line.substringAfter(':')
                    if (option.startsWith("http-user-agent=", ignoreCase = true)) {
                        pendingUserAgent = option.substringAfter('=').trim().ifEmpty { null }
                    }
                }
                line.startsWith("#") -> Unit
                else -> {
                    val info = pendingInfo
                    if (isStreamUrl(line)) {
                        channels += Channel(
                            name = info?.name?.takeIf { it.isNotBlank() && "://" !in it } ?: nameFrom(line, channels.size + 1),
                            group = info?.attributes?.get("group-title")?.trim()?.ifEmpty { null }
                                ?: pendingGroup
                                ?: UNGROUPED,
                            streamUrl = line,
                            logo = info?.attributes?.get("tvg-logo")?.trim()?.ifEmpty { null },
                            epgId = info?.attributes?.get("tvg-id")?.trim()?.ifEmpty { null },
                            userAgent = pendingUserAgent,
                            catchupDays = info?.attributes?.get("catchup-days")?.trim()?.toIntOrNull()
                                ?: info?.attributes?.get("tvg-rec")?.trim()?.toIntOrNull()
                                ?: info?.attributes?.get("timeshift")?.trim()?.toIntOrNull()
                                ?: defaultCatchupDays,
                            catchupType = info?.attributes?.get("catchup")?.trim()?.ifEmpty { null }
                                ?: defaultCatchup,
                            catchupSource = info?.attributes?.get("catchup-source")?.trim()?.ifEmpty { null }
                                ?: defaultCatchupSource,
                            number = (info?.attributes?.get("tvg-chno") ?: info?.attributes?.get("channel-number"))
                                ?.trim()?.toIntOrNull()?.takeIf { it > 0 },
                        )
                    }
                    pendingInfo = null
                    pendingGroup = null
                    pendingUserAgent = null
                }
            }
        }
        return Result(channels, epgUrls.toList())
    }

    fun parse(text: String): List<Channel> = parsePlaylist(text.lineSequence()).channels

    /** Quick check used to reject HTML error pages served instead of a playlist. */
    fun looksLikeM3u(firstLine: String): Boolean =
        firstLine.trim().removePrefix("﻿").startsWith("#EXTM3U", ignoreCase = true)

    private data class ExtInf(val attributes: Map<String, String>, val name: String)

    private fun parseExtInf(line: String): ExtInf {
        val body = line.substringAfter(':', "")
        // The display name follows the first comma that is not inside a quoted attribute value.
        var inQuotes = false
        var commaIndex = -1
        for (i in body.indices) {
            when (body[i]) {
                '"' -> inQuotes = !inQuotes
                ',' -> if (!inQuotes) {
                    commaIndex = i
                    break
                }
            }
        }
        val header = if (commaIndex >= 0) body.substring(0, commaIndex) else body
        val name = if (commaIndex >= 0) body.substring(commaIndex + 1).trim() else ""
        val attributes = attributeRegex.findAll(header)
            .associate { it.groupValues[1].lowercase() to it.groupValues[2] }
        val displayName = name.ifEmpty { attributes["tvg-name"].orEmpty() }
        return ExtInf(attributes, displayName)
    }

    /**
     * A name for a channel the list does not name. The address can hold a login or a token, and names are shown,
     * shared and used for recordings: only a plain file name such as "news.ts" is taken from it.
     */
    private fun nameFrom(url: String, number: Int): String {
        val file = url.substringBefore('?').substringBefore('#').substringAfter("://").substringAfter('/', "").substringAfterLast('/')
        val name = file.substringBeforeLast('.', "")
        val plain = file.substringAfterLast('.').lowercase() in mediaFiles && plainName.matches(name) && name.lowercase() !in commonFiles
        return if (plain) name else tx("Kanal ", "Channel ") + number.toString().padStart(2, '0')
    }

    private val mediaFiles = setOf("ts", "m3u8", "mpd", "mp4", "mkv", "avi", "flv", "mp3", "aac")
    /** Words with at most a short number, so not an id, a user name with a password or a token. */
    private val plainName = Regex("""\p{L}{2,15}([ _-]\p{L}{1,15}){0,3}[ _-]?\d{0,2}""")
    private val commonFiles = setOf("index", "playlist", "stream", "live", "master", "video", "mono", "chunklist", "manifest", "hls")

    private val streamSchemes = setOf("http", "https", "rtmp", "rtmps", "rtsp", "rtp", "udp", "mms")

    private fun isStreamUrl(line: String): Boolean =
        line.substringBefore("://", "").lowercase() in streamSchemes
}
