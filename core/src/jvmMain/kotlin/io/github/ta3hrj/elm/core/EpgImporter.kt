package io.github.ta3hrj.elm.core

import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream

/** Reads guides with the platform's own XML parser (see [GuideReader]). */
class EpgImporter(private val newParser: () -> XmlPullParser, maxProgrammes: Int = GuideReader.MAX_PROGRAMMES, maxDescriptionLength: Int = 300) {
    private val reader = GuideReader(maxProgrammes, maxDescriptionLength)

    fun import(
        input: InputStream,
        channels: List<EpgChannelRef>,
        windowStart: Long,
        windowEnd: Long,
        alreadyLinked: Set<String> = emptySet(),
        manual: Map<String, String> = emptyMap(),
    ): EpgImportResult {
        val parser = newParser()
        runCatching { parser.setFeature("http://xmlpull.org/v1/doc/features.html#relaxed", true) }
        parser.setInput(decompressIfNeeded(input), null)
        return reader.import(PullReader(parser), channels, windowStart, windowEnd, alreadyLinked, manual)
    }

    private class PullReader(private val parser: XmlPullParser) : XmlReader {
        override fun next(): XmlReader.Event {
            while (true) {
                return when (parser.next()) {
                    XmlPullParser.START_TAG -> XmlReader.Event.START
                    XmlPullParser.END_TAG -> XmlReader.Event.END
                    XmlPullParser.TEXT, XmlPullParser.CDSECT -> XmlReader.Event.TEXT
                    XmlPullParser.END_DOCUMENT -> XmlReader.Event.DONE
                    else -> continue
                }
            }
        }

        override val name: String get() = parser.name
        override val text: String get() = parser.text
        override val depth: Int get() = parser.depth
        override fun attribute(name: String): String? = parser.getAttributeValue(null, name)
    }

    companion object {
        /** Guides are often served as `.xml.gz` without a Content-Encoding header. */
        fun decompressIfNeeded(input: InputStream): InputStream {
            val buffered = if (input is BufferedInputStream) input else BufferedInputStream(input, 64 * 1024)
            buffered.mark(2)
            val b1 = buffered.read()
            val b2 = buffered.read()
            buffered.reset()
            return if (b1 == 0x1f && b2 == 0x8b) BufferedInputStream(GZIPInputStream(buffered, 64 * 1024), 64 * 1024) else buffered
        }
    }
}
