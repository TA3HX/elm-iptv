package io.github.ta3hrj.elm.core

/**
 * The little the shared code needs from a web address: its server, its path parts, and building new
 * addresses with user names and passwords safely encoded (the same way OkHttp encodes them).
 */
class WebUrl private constructor(
    private val scheme: String,
    private val login: String,
    val host: String,
    private val port: Int?,
    /** Path parts, decoded; the last one is empty when the address ends with "/". */
    val segments: List<String>,
    private val query: List<Pair<String, String>> = emptyList(),
) {
    /** This address with one more path part; a trailing "/" is not doubled. */
    fun plus(segment: String): WebUrl {
        val base = if (segments.lastOrNull() == "") segments.dropLast(1) else segments
        return WebUrl(scheme, login, host, port, base + segment, query)
    }

    fun withQuery(name: String, value: String): WebUrl = WebUrl(scheme, login, host, port, segments, query + (name to value))

    val isHttps: Boolean get() = scheme == "https"

    /** The same address on another server. */
    fun withHost(host: String): WebUrl = WebUrl(scheme, login, host, port, segments, query)

    /** The same server with another path. */
    fun withPath(segments: List<String>): WebUrl = WebUrl(scheme, login, host, port, segments)

    override fun toString(): String = buildString {
        append(scheme).append("://")
        if (login.isNotEmpty()) append(login).append('@')
        append(host)
        if (port != null) append(':').append(port)
        append('/')
        append(segments.joinToString("/") { encode(it, PATH) })
        query.forEachIndexed { i, (name, value) ->
            append(if (i == 0) '?' else '&').append(encode(name, QUERY)).append('=').append(encode(value, QUERY))
        }
    }

    companion object {
        private const val PATH = " \"<>^`{}|/\\?#%"
        private const val QUERY = " !\"#$&'(),/:;<=>?@[]\\^`{|}~%+"
        private const val HEX = "0123456789ABCDEF"

        /** Only http and https addresses; the query and fragment are left out. Null when it is not one. */
        fun parse(text: String): WebUrl? {
            val trimmed = text.trim()
            val scheme = trimmed.substringBefore("://", "").lowercase()
            if (scheme != "http" && scheme != "https") return null
            val rest = trimmed.substringAfter("://").substringBefore('#').substringBefore('?')
            val authority = rest.takeWhile { it != '/' && it != '\\' }
            val login = authority.substringBeforeLast('@', "")
            val server = authority.substringAfterLast('@')
            val ipv6 = server.startsWith("[")
            val host = if (ipv6) server.substringBefore(']', "").ifEmpty { return null } + "]" else server.substringBefore(':')
            if (host.isEmpty() || host.any { it.isWhitespace() || it in "<>\"^`{}|%" }) return null
            val portText = if (ipv6) server.substringAfter(']').removePrefix(":") else server.substringAfter(':', "")
            val port = if (portText.isEmpty()) null else portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val default = if (scheme == "https") 443 else 80
            val path = rest.drop(authority.length).drop(1)
            return WebUrl(scheme, login, host.lowercase(), port?.takeIf { it != default }, path.split('/', '\\').map(::decode))
        }

        fun encode(text: String, unsafe: String = QUERY): String {
            if (text.all { it.code in 0x20..0x7e && it !in unsafe }) return text
            return buildString {
                for (byte in text.encodeToByteArray()) {
                    val b = byte.toInt() and 0xff
                    if (b in 0x20..0x7e && b.toChar() !in unsafe) append(b.toChar()) else append('%').append(HEX[b shr 4]).append(HEX[b and 15])
                }
            }
        }

        fun decode(text: String): String {
            if ('%' !in text) return text
            val bytes = text.encodeToByteArray()
            val out = ByteArray(bytes.size)
            var n = 0
            var i = 0
            while (i < bytes.size) {
                val hi = if (bytes[i] == '%'.code.toByte() && i + 2 < bytes.size) hex(bytes[i + 1]) else -1
                val lo = if (hi >= 0) hex(bytes[i + 2]) else -1
                if (lo >= 0) {
                    out[n++] = (hi * 16 + lo).toByte()
                    i += 3
                } else {
                    out[n++] = bytes[i++]
                }
            }
            return out.decodeToString(0, n)
        }

        private fun hex(b: Byte): Int = HEX.indexOf(b.toInt().toChar().uppercaseChar())
    }
}
