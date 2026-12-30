package io.github.ta3hrj.elm.core

import okio.IOException

/**
 * Measures how quickly the provider's server answers and how fast a channel downloads, to tell whether stalls come
 * from the connection and which buffer suits it.
 */
class ConnectionTest(private val http: HttpFetcher, private val userAgent: String) {
    /** [mbps]: megabits per second. */
    class Result(val answerMs: Long?, val mbps: Double?, val problem: String?)

    suspend fun run(serverUrl: String, streamUrl: String?): Result {
        val answer = try {
            val root = WebUrl.parse(serverUrl)?.withPath(listOf(""))?.toString() ?: throw IOException(tx("Geçersiz adres", "Invalid address"))
            (1..3).minOf { http.measure(root, userAgent, maxMs = 0, maxBytes = 0).answerMs }
        } catch (_: IOException) {
            null
        }
        if (streamUrl == null) return Result(answer, null, tx("Ölçülecek kanal yok.", "There is no channel to measure."))
        return try {
            Result(answer, speed(streamUrl), null)
        } catch (e: IOException) {
            Result(answer, null, tx("Hız ölçülemedi: ", "Could not measure the speed: ") + Redact.text(e.message.orEmpty()))
        }
    }

    /** Reads a channel for a few seconds; an HLS playlist is followed to its video. */
    private suspend fun speed(streamUrl: String): Double {
        var target = streamUrl
        repeat(3) {
            if (!target.substringBefore('?').lowercase().endsWith(".m3u8")) return@repeat
            val next = http.get(target, userAgent) { answer -> answer.lines().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("#") } }
                ?: throw IOException(tx("Yayın listesi boş", "The stream's playlist is empty"))
            target = follow(target, next)
        }
        val measured = http.measure(target, userAgent, MEASURE_MS, MAX_BYTES)
        if (measured.code !in 200..299) throw IOException("HTTP ${measured.code}")
        if (measured.bytes == 0L) throw IOException(tx("Yanıt boş", "The answer is empty"))
        return measured.bytes * 8 / 1000.0 / measured.readMs.coerceAtLeast(1)
    }

    companion object {
        /** The address [next] means inside the playlist at [base]. */
        internal fun follow(base: String, next: String): String = when {
            "://" in next -> next
            next.startsWith("/") -> base.substringBefore("://") + "://" + base.substringAfter("://").substringBefore('/') + next
            else -> base.substringBefore('?').substringBeforeLast('/') + "/" + next
        }

        private const val MEASURE_MS = 6_000L
        private const val MAX_BYTES = 40_000_000L

        fun advice(mbps: Double): String = when {
            mbps < 4 -> tx("Bağlantı HD için zayıf; takılma olabilir. Büyük tampon önerilir.", "The connection is weak for HD and may stall. A large buffer is recommended.")
            mbps < 10 -> tx("HD için yeterli, Full HD'de zaman zaman takılabilir. Büyük tampon yardımcı olur.", "Enough for HD; Full HD may stall now and then. A large buffer helps.")
            mbps < 25 -> tx("Full HD için iyi.", "Good for Full HD.")
            else -> tx("4K dahil her yayın için yeterli.", "Enough for every stream, 4K included.")
        }
    }
}
