package io.github.ta3hrj.elm.core

/**
 * Builds catch-up (archive) addresses for past programmes.
 *
 * Supported `catchup` types, following the conventions used by IPTV players such as Kodi's
 * IPTV Simple Client:
 * - `xc`: Xtream Codes `/timeshift/user/pass/minutes/YYYY-MM-DD:HH-MM/id.ts`
 * - `default`: `catchup-source` is a full URL template
 * - `append`: `catchup-source` is appended to the live stream URL
 * - `shift` / `timeshift`: `?utc=START&lutc=NOW` is appended
 * - `flussonic` (`fs`, `flussonic-hls`, `flussonic-ts`): Flussonic archive paths
 *
 * Templates may use `{utc}`/`{start}`, `{utcend}`/`{end}`, `{lutc}`/`{now}`/`{timestamp}`, `{duration}`
 * (seconds), `{duration:60}` (seconds divided by 60), `{offset}` (seconds since start), and the local
 * start time parts `{Y}` `{m}` `{d}` `{H}` `{M}` `{S}`; the `${name}` spelling works as well.
 */
object Catchup {
    const val TYPE_XTREAM = CATCHUP_XTREAM
    private const val DEFAULT_DAYS_WHEN_UNSPECIFIED = 5

    /** Days of archive a channel offers; a declared catch-up type without a day count means a few days. */
    fun availableDays(catchupDays: Int, catchupType: String?): Int = when {
        catchupDays > 0 -> catchupDays
        !catchupType.isNullOrBlank() -> DEFAULT_DAYS_WHEN_UNSPECIFIED
        else -> 0
    }

    /** Whether a programme that started at [start] can still be watched from the archive at [now]. */
    fun isAvailable(catchupDays: Int, catchupType: String?, start: Long, now: Long): Boolean {
        val days = availableDays(catchupDays, catchupType)
        return days > 0 && start < now && start >= now - days * 86_400_000L
    }

    /**
     * @param timezone the server's time zone for Xtream links; null uses the device time zone.
     * @return the archive URL, or null if the channel has no usable catch-up configuration.
     */
    fun archiveUrl(
        streamUrl: String,
        catchupType: String?,
        catchupSource: String?,
        start: Long,
        stop: Long,
        now: Long = currentTimeMillis(),
        timezone: String? = null,
    ): String? {
        val type = catchupType?.trim()?.lowercase().orEmpty()
        val source = catchupSource?.trim().orEmpty()
        return when (type) {
            TYPE_XTREAM, "xtream" -> xtreamFromLiveUrl(streamUrl, start, stop, timezone)
            "append" -> if (source.isEmpty()) null else streamUrl + fill(source, start, stop, now)
            "shift", "timeshift" -> streamUrl + (if ('?' in streamUrl) "&" else "?") +
                fill("utc={utc}&lutc={lutc}", start, stop, now)
            "flussonic", "flussonic-hls", "flussonic-ts", "fs" -> flussonic(streamUrl, type, start, stop)
            "default", "" -> when {
                source.startsWith("http://", true) || source.startsWith("https://", true) -> fill(source, start, stop, now)
                source.isNotEmpty() -> streamUrl + fill(source, start, stop, now)
                else -> null
            }
            else -> if (source.isNotEmpty()) fill(source, start, stop, now) else null
        }
    }

    fun xtreamTimeshiftUrl(
        baseUrl: String,
        username: String,
        password: String,
        streamId: String,
        start: Long,
        durationMinutes: Int,
        timezone: String?,
    ): String {
        val base = WebUrl.parse(baseUrl) ?: throw PlaylistException(tx("Geçersiz sunucu adresi.", "Invalid server address."))
        val t = dateParts(start, timezone)
        val time = "${t.year.pad(4)}-${t.month.pad()}-${t.day.pad()}:${t.hour.pad()}-${t.minute.pad()}"
        return listOf("timeshift", username, password, durationMinutes.toString(), time, "$streamId.ts").fold(base, WebUrl::plus).toString()
    }

    /** Turns `http://host/live/user/pass/123.ts` (or `/user/pass/123`) into its timeshift address. */
    private fun xtreamFromLiveUrl(streamUrl: String, start: Long, stop: Long, timezone: String?): String? {
        val url = WebUrl.parse(streamUrl) ?: return null
        val segments = url.segments.filter { it.isNotEmpty() }.toMutableList()
        if (segments.firstOrNull() == "live") segments.removeAt(0)
        if (segments.size < 3) return null
        val (user, pass, file) = segments.takeLast(3)
        val streamId = file.substringBefore('.')
        val prefix = url.withPath(segments.dropLast(3) + "")
        return xtreamTimeshiftUrl(prefix.toString(), user, pass, streamId, start, durationMinutes(start, stop), timezone) + query(streamUrl)
    }

    private fun flussonic(streamUrl: String, type: String, start: Long, stop: Long): String? {
        val url = WebUrl.parse(streamUrl) ?: return null
        val startSec = start / 1000
        val duration = (stop - start) / 1000
        val segments = url.segments.filter { it.isNotEmpty() }
        if (segments.isEmpty()) return null
        val last = segments.last()
        val channelPath = if (last.contains('.') || last == "mpegts") segments.dropLast(1) else segments
        val hls = type == "flussonic-hls" || (type != "flussonic-ts" && last.endsWith(".m3u8"))
        val file = if (hls) {
            val name = last.substringBefore('.').takeIf { last.endsWith(".m3u8") } ?: "index"
            "$name-$startSec-$duration.m3u8"
        } else {
            "timeshift_abs-$startSec.ts"
        }
        return url.withPath(channelPath + file).toString() + query(streamUrl)
    }

    /** The "?…" part of the live address: it can hold the token the archive needs as well. */
    private fun query(url: String): String = url.substringBefore('#').substringAfter('?', "").let { if (it.isEmpty()) "" else "?$it" }

    /** Minutes to request: the programme length plus a little slack at the end. */
    fun durationMinutes(start: Long, stop: Long): Int = (((stop - start) / 60_000) + 5).toInt().coerceAtLeast(1)

    private val placeholder = Regex("""\$?\{([a-zA-Z]+)(?::(-?\d+))?\}""")

    private fun fill(template: String, start: Long, stop: Long, now: Long): String =
        placeholder.replace(template) { match ->
            val name = match.groupValues[1]
            val divisor = match.groupValues[2].toLongOrNull()?.takeIf { it > 0 } ?: 1L
            val value: String? = when (name.lowercase()) {
                "utc", "start", "startutc" -> (start / 1000).toString()
                "utcend", "end", "endutc", "stop" -> (stop / 1000).toString()
                "lutc", "now", "timestamp" -> (now / 1000).toString()
                "duration" -> ((stop - start) / 1000 / divisor).toString()
                "offset" -> ((now - start) / 1000 / divisor).toString()
                else -> null
            } ?: when (name) {
                "Y" -> dateParts(start).year.pad(4)
                "m" -> dateParts(start).month.pad()
                "d" -> dateParts(start).day.pad()
                "H" -> dateParts(start).hour.pad()
                "M" -> dateParts(start).minute.pad()
                "S" -> dateParts(start).second.pad()
                else -> null
            }
            value ?: match.value
        }
}
