package io.github.ta3hrj.elm.core

import kotlinx.serialization.json.JsonElement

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

/** Web requests of the shared code: OkHttp on Android, Windows and Linux; NSURLSession on iOS. */
interface HttpFetcher {
    /**
     * Requests [url] and hands the answer to [read] on a background thread.
     * Connection problems are thrown as [okio.IOException].
     */
    suspend fun <T> get(url: String, userAgent: String, read: (HttpAnswer) -> T): T
}
