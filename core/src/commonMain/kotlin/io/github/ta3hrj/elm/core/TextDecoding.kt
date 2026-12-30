package io.github.ta3hrj.elm.core

/** UTF-8, or Windows Turkish for old lists that are not valid UTF-8. */
internal fun decodeText(bytes: ByteArray): String = try {
    bytes.decodeToString(throwOnInvalidSequence = true)
} catch (_: CharacterCodingException) {
    val turkish = mapOf(0xD0 to 'Ğ', 0xDD to 'İ', 0xDE to 'Ş', 0xF0 to 'ğ', 0xFD to 'ı', 0xFE to 'ş')
    buildString(bytes.size) { for (b in bytes) (b.toInt() and 0xff).let { append(turkish[it] ?: it.toChar()) } }
}
