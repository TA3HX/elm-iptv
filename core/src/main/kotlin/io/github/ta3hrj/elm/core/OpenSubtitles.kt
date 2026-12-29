package io.github.ta3hrj.elm.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import kotlin.math.abs

/** One subtitle file on OpenSubtitles.com. */
data class OnlineSubtitle(
    val fileId: Long,
    val language: String,
    /** The release it was made for, e.g. "The.Matrix.1999.1080p.BluRay". */
    val release: String,
    /** The film or episode it belongs to, e.g. "1999 - The Matrix". */
    val feature: String,
    val downloads: Int,
    val fps: Float,
    val hearingImpaired: Boolean,
    val machineTranslated: Boolean,
    val foreignPartsOnly: Boolean,
    internal val title: String = "",
    internal val year: Int? = null,
)

class SubtitleException(val reason: Reason, message: String, cause: Throwable? = null) : Exception(message, cause) {
    enum class Reason { QUOTA, LOGIN, NETWORK, OTHER }
}

/** Search and download on OpenSubtitles.com. Works without an account; a login only raises the daily download limit. */
class OpenSubtitles(
    http: OkHttpClient,
    private val apiKey: String,
    private val userAgent: String,
    private val api: HttpUrl = "https://api.opensubtitles.com/api/v1/".toHttpUrl(),
) {
    /** [host] is where the service wants this user's further requests. */
    data class Session(val token: String, val host: String?, val dailyDownloads: Int?)

    class Download(val text: String, val remaining: Int?)

    private val client = http.newBuilder().callTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build()

    /**
     * Subtitles in [language], best first. The database id is exact; a name can miss because of the
     * provider's spelling or year, so each step that finds nothing is followed by a looser one.
     */
    suspend fun search(query: SubtitleQuery, language: String, videoFps: Float = 0f): List<OnlineSubtitle> {
        val steps = listOfNotNull(
            query.tmdbId?.let { mapOf((if (query.isEpisode) "parent_tmdb_id" else "tmdb_id") to it.toString()) },
            query.year?.takeIf { !query.isEpisode }?.let { mapOf("query" to query.name.lowercase(), "year" to it.toString()) },
            mapOf("query" to query.name.lowercase()),
        )
        for (step in steps) {
            val byId = "query" !in step
            val params = step + if (query.isEpisode) {
                mapOf("season_number" to query.season.toString(), "episode_number" to query.episode.toString())
            } else {
                emptyMap()
            }
            // Sorted, lower-case parameters: the service answers anything else with a redirect.
            val url = api.newBuilder().addPathSegment("subtitles").apply {
                (params + ("languages" to language.lowercase())).toSortedMap().forEach { (k, v) -> addQueryParameter(k, v) }
            }.build()
            val found = parseResults(call(Request.Builder().url(url)))
            if (found.isNotEmpty()) return rank(found, query, byId, videoFps)
        }
        return emptyList()
    }

    suspend fun login(user: String, password: String): Session {
        val body = JsonObject(mapOf("username" to JsonPrimitive(user), "password" to JsonPrimitive(password)))
        val root = call(Request.Builder().url(api.newBuilder().addPathSegment("login").build()).post(body.toBody()))
        val token = root.text("token") ?: throw SubtitleException(SubtitleException.Reason.LOGIN, wrongLogin())
        return Session(token, root.text("base_url"), (root["user"] as? JsonObject)?.text("allowed_downloads")?.toIntOrNull())
    }

    /** Fetches the file as UTF-8 text. Counts against the daily limit of the account, or of the device without one. */
    suspend fun download(fileId: Long, session: Session? = null): Download {
        val body = JsonObject(mapOf("file_id" to JsonPrimitive(fileId), "sub_format" to JsonPrimitive("srt")))
        val request = Request.Builder().url(baseFor(session).newBuilder().addPathSegment("download").build()).post(body.toBody())
        session?.let { request.header("Authorization", "Bearer ${it.token}") }
        val root = call(request)
        val link = root.text("link")?.toHttpUrlOrNull()?.takeIf { it.isHttps || it.host == api.host }
            ?: throw SubtitleException(SubtitleException.Reason.OTHER, tx("Altyazı indirilemedi.", "Could not download the subtitles."))
        // The file needs neither the key nor the login.
        val (code, text) = send(Request.Builder().url(link).header("User-Agent", userAgent).build())
        if (code != 200) throw SubtitleException(SubtitleException.Reason.OTHER, tx("Altyazı indirilemedi (HTTP $code).", "Could not download the subtitles (HTTP $code)."))
        return Download(text, root.text("remaining")?.toIntOrNull())
    }

    /** The host comes from the service's answer: the login is only ever sent on to its own servers. */
    private fun baseFor(session: Session?): HttpUrl {
        val host = session?.host?.lowercase() ?: return api
        if (!host.endsWith(".opensubtitles.com")) return api
        return runCatching { api.newBuilder().host(host).build() }.getOrNull() ?: api
    }

    private suspend fun call(request: Request.Builder): JsonObject {
        val built = request.header("Api-Key", apiKey).header("User-Agent", userAgent).header("Accept", "application/json").build()
        var (code, text) = send(built)
        if (code == 429) {
            // One request per second for some calls.
            delay(1_200)
            send(built).let { code = it.first; text = it.second }
        }
        val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
        if (code in 200..299 && root != null) return root
        throw when (code) {
            406 -> {
                val reset = root?.text("reset_time_utc")
                SubtitleException(SubtitleException.Reason.QUOTA, tx("Bugünkü altyazı indirme hakkı doldu.", "Today's subtitle downloads are used up.") + resetNote(reset))
            }
            401 -> SubtitleException(SubtitleException.Reason.LOGIN, wrongLogin())
            429 -> SubtitleException(SubtitleException.Reason.OTHER, tx("OpenSubtitles şu anda çok yoğun, biraz sonra yeniden deneyin.", "OpenSubtitles is busy, try again in a moment."))
            else -> SubtitleException(SubtitleException.Reason.OTHER, tx("OpenSubtitles yanıt vermedi (HTTP $code).", "OpenSubtitles did not answer (HTTP $code)."))
        }
    }

    private suspend fun send(request: Request): Pair<Int, String> = try {
        runInterruptible(Dispatchers.IO) {
            client.newCall(request).execute().use { response ->
                val source = response.body!!.source()
                if (source.request(MAX_BYTES + 1)) throw IOException("answer too large")
                response.code to source.buffer.readUtf8()
            }
        }
    } catch (e: IOException) {
        throw SubtitleException(SubtitleException.Reason.NETWORK, tx("OpenSubtitles'a ulaşılamadı.", "Could not reach OpenSubtitles."), e)
    }

    private fun parseResults(root: JsonObject): List<OnlineSubtitle> = (root["data"] as? JsonArray).orEmpty().mapNotNull { element ->
        val a = (element as? JsonObject)?.get("attributes") as? JsonObject ?: return@mapNotNull null
        // Several files are one part per CD; they do not fit a film in one piece.
        val file = (a["files"] as? JsonArray)?.singleOrNull() as? JsonObject ?: return@mapNotNull null
        val feature = a["feature_details"] as? JsonObject
        OnlineSubtitle(
            fileId = file.text("file_id")?.toLongOrNull() ?: return@mapNotNull null,
            language = a.text("language").orEmpty(),
            release = a.text("release") ?: file.text("file_name") ?: "—",
            feature = feature?.text("movie_name").orEmpty(),
            downloads = a.text("download_count")?.toIntOrNull() ?: 0,
            fps = a.text("fps")?.toFloatOrNull() ?: 0f,
            hearingImpaired = a.text("hearing_impaired") == "true",
            machineTranslated = a.text("machine_translated") == "true" || a.text("ai_translated") == "true",
            // Not every uploader sets the mark, but the name usually says it.
            foreignPartsOnly = a.text("foreign_parts_only") == "true" || a.text("release").orEmpty().contains("forced", ignoreCase = true),
            title = (feature?.text("parent_title") ?: feature?.text("title")).orEmpty(),
            year = feature?.text("year")?.toIntOrNull(),
        )
    }

    companion object {
        private const val MAX_BYTES = 4L * 1024 * 1024
        private val JSON = "application/json".toMediaType()

        private fun wrongLogin() = tx("OpenSubtitles kullanıcı adı veya parolası yanlış.", "Wrong OpenSubtitles user name or password.")

        private fun resetNote(utc: String?): String {
            val time = utc?.let { Regex("""T(\d{2}):(\d{2})""").find(it) } ?: return ""
            return " " + tx("Yenilenme: ${time.groupValues[1]}:${time.groupValues[2]} UTC.", "Resets at ${time.groupValues[1]}:${time.groupValues[2]} UTC.")
        }

        internal fun rank(list: List<OnlineSubtitle>, query: SubtitleQuery, byId: Boolean, videoFps: Float): List<OnlineSubtitle> {
            val wanted = SearchText.normalize(query.name)
            return list.distinctBy { it.fileId }.sortedWith(
                compareByDescending<OnlineSubtitle> { byId || SearchText.normalize(it.title) == wanted }
                    .thenBy { it.machineTranslated }
                    .thenBy { it.foreignPartsOnly }
                    // Made for another picture rate it drifts further off by the minute, which no delay can fix.
                    .thenBy { !byId && query.year != null && it.year != null && abs(it.year - query.year) > 1 }
                    .thenBy { it.fps > 0 && videoFps > 0 && abs(it.fps - videoFps) > 0.1f }
                    .thenByDescending { it.downloads },
            )
        }

        private fun JsonObject.toBody() = toString().toRequestBody(JSON)
        private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }
}
