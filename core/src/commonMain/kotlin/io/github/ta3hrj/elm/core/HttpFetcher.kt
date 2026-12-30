package io.github.ta3hrj.elm.core

import kotlinx.serialization.json.JsonElement
import okio.BufferedSource

/** A server's answer while it is being read. */
interface HttpAnswer {
    val code: Int
    val ok: Boolean get() = code in 200..299

    /** The whole answer as text. */
    fun text(): String

    /** The answer line by line; read as it arrives where the platform allows. */
    fun lines(): Sequence<String>

    /**
     * The elements of a JSON array, one at a time, so a list of tens of thousands of films never sits in
     * memory as one big text plus its whole JSON tree. Null when the answer is something other than an array.
     */
    fun jsonArray(): Sequence<JsonElement>?
}

/** A small request to a service: a GET, or a POST when [json] is set. */
class HttpRequest(val url: String, val headers: Map<String, String>, val json: String? = null)

/** [answerMs]: until the server began to answer; [bytes] came in the [readMs] after that. */
class Measured(val code: Int, val answerMs: Long, val bytes: Long, val readMs: Long)

/** Web requests of the shared code: OkHttp on Android, Windows and Linux; NSURLSession on iOS. */
interface HttpFetcher {
    /**
     * Requests [url] and hands the answer to [read] on a background thread.
     * Connection problems are thrown as [okio.IOException].
     */
    suspend fun <T> get(url: String, userAgent: String, read: (HttpAnswer) -> T): T

    /**
     * Requests a file that can be very large, such as a guide, and hands its code and content to [read] on a
     * background thread; the file is never held in memory as a whole.
     */
    suspend fun <T> download(url: String, userAgent: String, read: (code: Int, source: BufferedSource) -> T): T

    /** Reads [url] for at most [maxMs] or [maxBytes] and throws the content away, to measure the connection. */
    suspend fun measure(url: String, userAgent: String, maxMs: Long, maxBytes: Long): Measured

    /** Sends [request]; an answer longer than [maxBytes] is an error. Returns its code and text. */
    suspend fun send(request: HttpRequest, maxBytes: Long): Pair<Int, String>
}
