package io.github.ta3hrj.elm.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeToSequence
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSource
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream

class OkHttpFetcher(val http: OkHttpClient) : HttpFetcher {
    override suspend fun <T> get(url: String, userAgent: String, read: (HttpAnswer) -> T): T = withContext(Dispatchers.IO) {
        val address = url.toHttpUrlOrNull() ?: throw IOException(tx("Geçersiz adres", "Invalid address"))
        val request = Request.Builder().url(address).header("User-Agent", userAgent).build()
        http.newCall(request).execute().use { read(Answer(it)) }
    }

    override suspend fun <T> download(url: String, userAgent: String, read: (code: Int, source: BufferedSource) -> T): T = withContext(Dispatchers.IO) {
        val address = url.toHttpUrlOrNull() ?: throw IOException(tx("Geçersiz adres", "Invalid address"))
        http.newCall(Request.Builder().url(address).header("User-Agent", userAgent).build()).execute().use { read(it.code, it.body!!.source()) }
    }

    override suspend fun send(request: HttpRequest, maxBytes: Long): Pair<Int, String> = runInterruptible(Dispatchers.IO) {
        val address = request.url.toHttpUrlOrNull() ?: throw IOException(tx("Geçersiz adres", "Invalid address"))
        val builder = Request.Builder().url(address)
        request.headers.forEach { (name, value) -> builder.header(name, value) }
        request.json?.let { builder.post(it.toRequestBody("application/json".toMediaType())) }
        http.newCall(builder.build()).execute().use { response ->
            val source = response.body!!.source()
            if (source.request(maxBytes + 1)) throw IOException("answer too large")
            response.code to source.buffer.readUtf8()
        }
    }

    override suspend fun measure(url: String, userAgent: String, maxMs: Long, maxBytes: Long): Measured = runInterruptible(Dispatchers.IO) {
        val address = url.toHttpUrlOrNull() ?: throw IOException(tx("Geçersiz adres", "Invalid address"))
        val asked = System.nanoTime()
        http.newCall(Request.Builder().url(address).header("User-Agent", userAgent).build()).execute().use { response ->
            val answered = System.nanoTime()
            val source = response.body!!.byteStream()
            val piece = ByteArray(64 * 1024)
            var bytes = 0L
            while (bytes < maxBytes && System.nanoTime() - answered < maxMs * 1_000_000) {
                val read = source.read(piece)
                if (read < 0) break
                bytes += read
            }
            Measured(response.code, (answered - asked) / 1_000_000, bytes, (System.nanoTime() - answered) / 1_000_000)
        }
    }

    private class Answer(private val response: Response) : HttpAnswer {
        override val code: Int get() = response.code

        override fun text(): String = response.body?.string().orEmpty()

        override fun lines(): Sequence<String> =
            response.body?.let { BufferedReader(it.charStream(), 64 * 1024).lineSequence() } ?: emptySequence()

        @OptIn(ExperimentalSerializationApi::class)
        override fun jsonArray(): Sequence<JsonElement>? {
            val input = BufferedInputStream(response.body?.byteStream() ?: return null, 64 * 1024)
            if (firstSignificantByte(input) != '['.code) return null
            return json.decodeToSequence(input, JsonElement.serializer(), DecodeSequenceMode.ARRAY_WRAPPED)
        }

        /** Skips whitespace and a byte-order mark; returns the next byte without consuming it (-1 at the end). */
        private fun firstSignificantByte(input: BufferedInputStream): Int {
            while (true) {
                input.mark(1)
                val c = input.read()
                if (c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code || c == 0xEF || c == 0xBB || c == 0xBF) continue
                input.reset()
                return c
            }
        }
    }

    private companion object {
        val json = Json { isLenient = true }
    }
}

fun XtreamClient(http: OkHttpClient, source: PlaylistSource.Xtream, userAgent: String): XtreamClient =
    XtreamClient(OkHttpFetcher(http), source, userAgent)

fun PlaylistLoader(http: OkHttpClient, defaultUserAgent: String): PlaylistLoader = PlaylistLoader(OkHttpFetcher(http), defaultUserAgent)

/**
 * Downloads a guide (XMLTV, optionally gzip-compressed) and hands the body stream to [read].
 * Blocking: call from a background thread.
 */
fun <T> PlaylistLoader.openGuide(url: String, userAgent: String, read: (InputStream) -> T): T {
    val httpUrl = url.trim().toHttpUrlOrNull() ?: throw PlaylistException(tx("Geçersiz rehber adresi: ", "Invalid guide address: ") + url)
    val request = Request.Builder().url(httpUrl).header("User-Agent", userAgent).build()
    try {
        (http as OkHttpFetcher).http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw PlaylistException(tx("Rehber indirilemedi: HTTP ", "Guide download failed: HTTP ") + response.code)
            val body = response.body ?: throw PlaylistException(tx("Rehber boş.", "The guide is empty."))
            return read(body.byteStream())
        }
    } catch (e: IOException) {
        throw PlaylistException(tx("Rehber indirilemedi: ", "Guide download failed: ") + (e.message ?: e.javaClass.simpleName), e)
    }
}
