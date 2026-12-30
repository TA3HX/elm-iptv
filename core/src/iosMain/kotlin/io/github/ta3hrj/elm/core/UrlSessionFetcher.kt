package io.github.ta3hrj.elm.core

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.okio.decodeBufferedSourceToSequence
import okio.BufferedSource
import okio.FileSystem
import okio.IOException
import okio.SYSTEM
import okio.buffer
import okio.use
import platform.Foundation.NSFileManager
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUUID
import platform.Foundation.dataUsingEncoding
import platform.Foundation.downloadTaskWithRequest
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue

/**
 * Web requests through iOS. An answer is written to a temporary file and read from there piece by piece, so a list
 * of tens of thousands of channels is never in memory as a whole; one that grows too large is stopped on its way.
 */
class UrlSessionFetcher : HttpFetcher {
    /** Keeps nothing on the phone: addresses hold logins, and the usual session would store them in its cache. */
    private val session = NSURLSession.sessionWithConfiguration(NSURLSessionConfiguration.ephemeralSessionConfiguration)

    override suspend fun <T> get(url: String, userAgent: String, read: (HttpAnswer) -> T): T =
        fetch(request(url, mapOf("User-Agent" to userAgent)), MAX_LIST_BYTES) { code, source -> read(Answer(code, source)) }

    override suspend fun <T> download(url: String, userAgent: String, read: (code: Int, source: BufferedSource) -> T): T =
        fetch(request(url, mapOf("User-Agent" to userAgent)), MAX_GUIDE_BYTES, read)

    override suspend fun send(request: HttpRequest, maxBytes: Long): Pair<Int, String> {
        val sent = request(request.url, request.headers).apply {
            request.json?.let {
                setHTTPMethod("POST")
                setValue("application/json", forHTTPHeaderField = "Content-Type")
                @Suppress("CAST_NEVER_SUCCEEDS")
                setHTTPBody((it as NSString).dataUsingEncoding(NSUTF8StringEncoding))
            }
        }
        return fetch(sent, maxBytes) { code, source -> code to decodeText(source.readByteArray()) }
    }

    override suspend fun measure(url: String, userAgent: String, maxMs: Long, maxBytes: Long): Measured {
        val ended = CompletableDeferred<String?>()
        val task = session.downloadTaskWithRequest(request(url, mapOf("User-Agent" to userAgent))) { _, _, error -> ended.complete(error?.localizedDescription) }
        val asked = TimeSource.Monotonic.markNow()
        task.resume()
        try {
            while (task.response == null) {
                if (ended.isCompleted) throw IOException(ended.await() ?: tx("Yanıt yok", "No answer"))
                delay(5)
            }
            val answerMs = asked.elapsedNow().inWholeMilliseconds
            val answered = TimeSource.Monotonic.markNow()
            while (!ended.isCompleted && task.countOfBytesReceived < maxBytes && answered.elapsedNow().inWholeMilliseconds < maxMs) delay(20)
            val code = (task.response as? NSHTTPURLResponse)?.statusCode?.toInt() ?: 0
            return Measured(code, answerMs, task.countOfBytesReceived, answered.elapsedNow().inWholeMilliseconds)
        } finally {
            task.cancel()
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    private suspend fun <T> fetch(request: NSMutableURLRequest, maxBytes: Long, read: (code: Int, source: BufferedSource) -> T): T {
        val file = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "elm-download-${NSUUID().UUIDString}"
        val done = CompletableDeferred<Int>()
        val task = session.downloadTaskWithRequest(request) { place, response, error ->
            val http = response as? NSHTTPURLResponse
            // iOS deletes its own file when this block ends.
            val moved = place != null && NSFileManager.defaultManager.moveItemAtURL(place, NSURL.fileURLWithPath(file.toString()), null)
            if (error != null || http == null || !moved) {
                done.completeExceptionally(IOException(error?.localizedDescription ?: tx("Yanıt yok", "No answer")))
            } else if (!done.complete(http.statusCode.toInt())) {
                // Nobody waits any more.
                FileSystem.SYSTEM.delete(file, mustExist = false)
            }
        }
        try {
            task.resume()
            var code: Int? = null
            // Looked at while it arrives: not every server says beforehand how much it sends.
            while (code == null) {
                code = withTimeoutOrNull(CHECK_EVERY_MS) { done.await() }
                if (task.countOfBytesReceived > maxBytes) throw IOException(tx("Yanıt çok büyük", "The answer is too large"))
            }
            val answered = code
            return withContext(Dispatchers.IO) { FileSystem.SYSTEM.source(file).buffer().use { read(answered, it) } }
        } finally {
            done.cancel()
            task.cancel()
            FileSystem.SYSTEM.delete(file, mustExist = false)
        }
    }

    private fun request(url: String, headers: Map<String, String>): NSMutableURLRequest {
        val address = NSURL.URLWithString(url) ?: throw IOException(tx("Geçersiz adres", "Invalid address"))
        return NSMutableURLRequest.requestWithURL(address).apply {
            headers.forEach { (name, value) -> setValue(value, forHTTPHeaderField = name) }
            setTimeoutInterval(30.0)
        }
    }

    private class Answer(override val code: Int, private val source: BufferedSource) : HttpAnswer {
        override fun text(): String {
            if (source.request(MAX_TEXT_BYTES + 1)) throw IOException(tx("Yanıt çok büyük", "The answer is too large"))
            return decodeText(source.readByteArray())
        }

        override fun lines(): Sequence<String> = sequence {
            while (!source.exhausted()) {
                val end = source.indexOf('\n'.code.toByte())
                val line = decodeText(if (end < 0) source.readByteArray() else source.readByteArray(end))
                if (end >= 0) source.skip(1)
                yield(line.removeSuffix("\r"))
            }
        }

        @OptIn(ExperimentalSerializationApi::class)
        override fun jsonArray(): Sequence<JsonElement>? {
            // Some servers put a byte-order mark or empty lines before the list.
            while (source.request(1) && source.buffer[0].toInt() and 0xff in skipped) source.skip(1)
            if (!source.request(1) || source.buffer[0] != '['.code.toByte()) return null
            return json.decodeBufferedSourceToSequence(source, JsonElement.serializer(), DecodeSequenceMode.ARRAY_WRAPPED)
        }
    }

    private companion object {
        const val MAX_LIST_BYTES = 300_000_000L
        const val MAX_GUIDE_BYTES = 500_000_000L
        const val MAX_TEXT_BYTES = 50_000_000L
        const val CHECK_EVERY_MS = 100L
        val json = Json { isLenient = true }
        val skipped = setOf(' '.code, '\n'.code, '\r'.code, '\t'.code, 0xEF, 0xBB, 0xBF)
    }
}
