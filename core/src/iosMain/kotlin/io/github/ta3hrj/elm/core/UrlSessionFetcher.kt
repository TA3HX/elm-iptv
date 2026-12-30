package io.github.ta3hrj.elm.core

import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.okio.decodeBufferedSourceToSequence
import okio.Buffer
import okio.BufferedSource
import okio.FileSystem
import okio.IOException
import okio.SYSTEM
import okio.buffer
import okio.use
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUUID
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.dataUsingEncoding
import platform.Foundation.downloadTaskWithRequest
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import platform.posix.memcpy

/** Web requests through iOS; answers are downloaded whole, then read. */
class UrlSessionFetcher : HttpFetcher {
    /** Keeps nothing on the phone: addresses hold logins, and the usual session would store them in its cache. */
    private val session = NSURLSession.sessionWithConfiguration(NSURLSessionConfiguration.ephemeralSessionConfiguration)

    override suspend fun <T> get(url: String, userAgent: String, read: (HttpAnswer) -> T): T {
        val answer = load(request(url, mapOf("User-Agent" to userAgent)))
        return withContext(Dispatchers.IO) { read(answer) }
    }

    override suspend fun send(request: HttpRequest, maxBytes: Long): Pair<Int, String> {
        val answer = load(request(request.url, request.headers).apply {
            request.json?.let {
                setHTTPMethod("POST")
                setValue("application/json", forHTTPHeaderField = "Content-Type")
                @Suppress("CAST_NEVER_SUCCEEDS")
                setHTTPBody((it as NSString).dataUsingEncoding(NSUTF8StringEncoding))
            }
        })
        if (answer.bytes.size > maxBytes) throw IOException("answer too large")
        return answer.code to answer.text()
    }

    @OptIn(ExperimentalForeignApi::class)
    override suspend fun <T> download(url: String, userAgent: String, read: (code: Int, source: BufferedSource) -> T): T {
        val request = request(url, mapOf("User-Agent" to userAgent))
        val file = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "elm-download-${NSUUID().UUIDString}"
        try {
            val code = suspendCancellableCoroutine<Int> { continuation ->
                val task = session.downloadTaskWithRequest(request) { place, response, error ->
                    val http = response as? NSHTTPURLResponse
                    // iOS deletes its own file when this block ends.
                    val moved = place != null && NSFileManager.defaultManager.moveItemAtURL(place, NSURL.fileURLWithPath(file.toString()), null)
                    if (error != null || http == null || !moved) {
                        continuation.resumeWithException(IOException(error?.localizedDescription ?: tx("Yanıt yok", "No answer")))
                    } else {
                        continuation.resume(http.statusCode.toInt())
                    }
                }
                continuation.invokeOnCancellation { task.cancel() }
                task.resume()
            }
            return withContext(Dispatchers.IO) { FileSystem.SYSTEM.source(file).buffer().use { read(code, it) } }
        } finally {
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

    private suspend fun load(request: NSURLRequest): Answer = suspendCancellableCoroutine { continuation ->
        val task = session.dataTaskWithRequest(request) { data, response, error ->
            val http = response as? NSHTTPURLResponse
            if (error != null || http == null) {
                continuation.resumeWithException(IOException(error?.localizedDescription ?: tx("Yanıt yok", "No answer")))
            } else {
                continuation.resume(Answer(http.statusCode.toInt(), data?.toByteArray() ?: ByteArray(0)))
            }
        }
        continuation.invokeOnCancellation { task.cancel() }
        task.resume()
    }

    private class Answer(override val code: Int, val bytes: ByteArray) : HttpAnswer {
        override fun text(): String = decodeText(bytes)

        override fun lines(): Sequence<String> = text().lineSequence()

        @OptIn(ExperimentalSerializationApi::class)
        override fun jsonArray(): Sequence<JsonElement>? {
            // Some servers put a byte-order mark or empty lines before the list.
            val start = bytes.indexOfFirst { it.toInt() and 0xff !in skipped }
            if (start < 0 || bytes[start] != '['.code.toByte()) return null
            val source = Buffer().write(bytes, start, bytes.size - start)
            return json.decodeBufferedSourceToSequence(source, JsonElement.serializer(), DecodeSequenceMode.ARRAY_WRAPPED)
        }
    }

    private companion object {
        val json = Json { isLenient = true }
        val skipped = setOf(' '.code, '\n'.code, '\r'.code, '\t'.code, 0xEF, 0xBB, 0xBF)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    val out = ByteArray(size)
    if (size > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}
