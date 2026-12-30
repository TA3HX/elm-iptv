package io.github.ta3hrj.elm.core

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
import okio.IOException
import platform.Foundation.NSData
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.setValue
import platform.posix.memcpy
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Web requests through iOS; answers are downloaded whole, then read. */
class UrlSessionFetcher : HttpFetcher {
    override suspend fun <T> get(url: String, userAgent: String, read: (HttpAnswer) -> T): T {
        val address = NSURL.URLWithString(url) ?: throw IOException(tx("Geçersiz adres", "Invalid address"))
        val request = NSMutableURLRequest.requestWithURL(address).apply {
            setValue(userAgent, forHTTPHeaderField = "User-Agent")
            setTimeoutInterval(30.0)
        }
        val answer = suspendCancellableCoroutine<Answer> { continuation ->
            val task = NSURLSession.sharedSession.dataTaskWithRequest(request) { data, response, error ->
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
        return withContext(Dispatchers.IO) { read(answer) }
    }

    private class Answer(override val code: Int, private val bytes: ByteArray) : HttpAnswer {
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

/** UTF-8, or Windows Turkish for old lists that are not valid UTF-8. */
internal fun decodeText(bytes: ByteArray): String = try {
    bytes.decodeToString(throwOnInvalidSequence = true)
} catch (_: CharacterCodingException) {
    val turkish = mapOf(0xD0 to 'Ğ', 0xDD to 'İ', 0xDE to 'Ş', 0xF0 to 'ğ', 0xFD to 'ı', 0xFE to 'ş')
    buildString(bytes.size) { for (b in bytes) (b.toInt() and 0xff).let { append(turkish[it] ?: it.toChar()) } }
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    val out = ByteArray(size)
    if (size > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}
