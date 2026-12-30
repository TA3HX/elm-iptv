package io.github.ta3hrj.elm.core

import okio.buffer
import okio.source
import java.io.InputStream

/** The text of a backup; reading stops at the size no backup has. */
fun InputStream.readBackupText(): String {
    val source = source().buffer()
    if (source.request(BackupLimits.MAX_BYTES + 1L)) throw BackupLimits.tooLarge()
    return source.buffer.readUtf8()
}
