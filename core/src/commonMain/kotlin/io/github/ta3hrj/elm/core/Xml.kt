package io.github.ta3hrj.elm.core

import okio.BufferedSource
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.GzipSource
import okio.IOException
import okio.buffer

/** An XML file read from start to end, one piece at a time. */
interface XmlReader {
    enum class Event { START, END, TEXT, DONE }

    fun next(): Event

    /** The element of the last START or END. */
    val name: String
    val text: String

    /** Open elements; an element has the same depth at its START and its END. */
    val depth: Int
    fun attribute(name: String): String?
}

/**
 * A forgiving reader for guides, where the platform brings no pull parser (iOS). It knows elements, attributes,
 * CDATA and the standard entities; a DOCTYPE is skipped, so nothing a file declares is ever expanded or loaded.
 */
class SimpleXml(private val source: BufferedSource) : XmlReader {
    private val open = ArrayList<String>()
    private var attributes = ""

    /** ENDs still to report: elements closed together, or one that is empty (`<a/>`). */
    private var closing = 0

    /** The last event was an END: its element is taken off the stack at the next step. */
    private var ended = false

    override var name = ""
        private set
    override var text = ""
        private set
    override val depth: Int get() = open.size

    override fun next(): XmlReader.Event {
        if (ended) {
            open.removeAt(open.lastIndex)
            ended = false
        }
        if (closing > 0) return end()
        while (true) {
            val length = find(LESS)
            if (length < 0) {
                source.skip(source.buffer.size)
                return XmlReader.Event.DONE
            }
            if (length > 0) {
                text = unescape(read(length))
                return XmlReader.Event.TEXT
            }
            when {
                source.rangeEquals(0, COMMENT) -> skipPast(COMMENT_END)
                source.rangeEquals(0, CDATA) -> {
                    source.skip(CDATA.size.toLong())
                    val size = find(CDATA_END)
                    if (size < 0) throw IOException("CDATA without an end")
                    text = read(size)
                    source.skip(CDATA_END.size.toLong())
                    return XmlReader.Event.TEXT
                }
                source.rangeEquals(0, DECLARATION) -> skipDeclaration()
                source.rangeEquals(0, INSTRUCTION) -> skipPast(INSTRUCTION_END)
                else -> tag()?.let { return it }
            }
        }
    }

    override fun attribute(name: String): String? {
        var i = 0
        while (true) {
            val equals = attributes.indexOf('=', i)
            if (equals < 0) return null
            var start = equals + 1
            while (start < attributes.length && attributes[start].isWhitespace()) start++
            val quote = attributes.getOrNull(start) ?: return null
            if (quote != '"' && quote != '\'') {
                i = start
                continue
            }
            val stop = attributes.indexOf(quote, start + 1)
            if (stop < 0) return null
            if (attributes.substring(i, equals).trim() == name) return unescape(attributes.substring(start + 1, stop))
            i = stop + 1
        }
    }

    private fun tag(): XmlReader.Event? {
        // A ">" inside an attribute's quotes does not end the tag.
        val length = tagEnd()
        if (length < 0) throw IOException("a tag without an end")
        val content = read(length).substring(1)
        source.skip(1)
        if (content.startsWith("/")) {
            val at = open.lastIndexOf(content.substring(1).trim())
            // An end without a start is left out; one that closes several elements reports each.
            if (at < 0) return null
            closing = open.size - at
            return end()
        }
        val body = content.removeSuffix("/")
        name = body.takeWhile { !it.isWhitespace() }
        attributes = body.substring(name.length)
        if (open.size >= MAX_DEPTH) throw IOException("too many elements inside each other")
        open += name
        if (content.endsWith("/")) closing = 1
        return XmlReader.Event.START
    }

    private fun end(): XmlReader.Event {
        closing--
        ended = true
        name = open.last()
        return XmlReader.Event.END
    }

    private fun tagEnd(): Long {
        var quote = 0
        var checked = 0L
        var at = find(GREATER)
        while (at >= 0) {
            for (i in checked until at) quote = quoteAfter(quote, source.buffer[i].toInt())
            if (quote == 0) return at
            checked = at
            at = find(GREATER, at + 1)
        }
        return -1
    }

    /** The quote that is open after [c], or 0. */
    private fun quoteAfter(quote: Int, c: Int): Int = when {
        quote == 0 && (c == '"'.code || c == '\''.code) -> c
        c == quote -> 0
        else -> quote
    }

    /** Ends at the first ">" that is not in quotes, in a comment or between the brackets of a DOCTYPE. */
    private fun skipDeclaration() {
        source.skip(DECLARATION.size.toLong())
        var quote = 0
        var inside = false
        repeat(MAX_PIECE.toInt()) {
            if (!source.request(1)) return
            if (quote == 0 && source.buffer[0] == '<'.code.toByte() && source.rangeEquals(0, COMMENT)) {
                skipPast(COMMENT_END)
                return@repeat
            }
            val c = source.readByte().toInt()
            val before = quote
            quote = quoteAfter(quote, c)
            if (before == 0) when (c) {
                '['.code -> inside = true
                ']'.code -> inside = false
                '>'.code -> if (!inside) return
            }
        }
        throw IOException("a piece of the file is too long")
    }

    private fun skipPast(mark: ByteString) {
        val at = find(mark)
        source.skip(if (at >= 0) at + mark.size else source.buffer.size)
    }

    /** Where [mark] is, or -1 at the end of the file. A piece longer than [MAX_PIECE] is an error, not a full memory. */
    private fun find(mark: ByteString, from: Long = 0): Long {
        var searched = from
        while (true) {
            val at = source.buffer.indexOf(mark, searched)
            if (at >= 0) return at
            searched = maxOf(from, source.buffer.size - mark.size + 1)
            if (source.buffer.size > MAX_PIECE) throw IOException("a piece of the file is too long")
            if (!source.request(source.buffer.size + 1)) return -1
        }
    }

    private fun read(length: Long): String = decodeText(source.readByteArray(length))

    companion object {
        private const val MAX_PIECE = 1L shl 20
        private const val MAX_DEPTH = 100
        private val LESS = "<".encodeUtf8()
        private val GREATER = ">".encodeUtf8()
        private val COMMENT = "<!--".encodeUtf8()
        private val COMMENT_END = "-->".encodeUtf8()
        private val CDATA = "<![CDATA[".encodeUtf8()
        private val CDATA_END = "]]>".encodeUtf8()
        private val DECLARATION = "<!".encodeUtf8()
        private val INSTRUCTION = "<?".encodeUtf8()
        private val INSTRUCTION_END = "?>".encodeUtf8()
        private val entity = Regex("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-z]{2,4});")

        internal fun unescape(text: String): String = if ('&' !in text) text else entity.replace(text) { match ->
            when (val name = match.groupValues[1]) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                else -> {
                    val code = if (name.startsWith("#x", ignoreCase = true)) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
                    when (code) {
                        null, 0, in 0xD800..0xDFFF -> match.value
                        in 1..0xFFFF -> code.toChar().toString()
                        in 0x10000..0x10FFFF -> charArrayOf((0xD7C0 + (code shr 10)).toChar(), (0xDC00 + (code and 0x3FF)).toChar()).concatToString()
                        else -> match.value
                    }
                }
            }
        }

        /** Guides are often served as `.xml.gz` without saying so. */
        fun unzipped(source: BufferedSource): BufferedSource {
            val gzip = source.request(2) && source.buffer[0] == 0x1f.toByte() && source.buffer[1] == 0x8b.toByte()
            return if (gzip) GzipSource(source).buffer() else source
        }
    }
}
