package io.github.ta3hrj.elm.core

/** The same on every device, so a backup made on one can be read on the others. */
object BackupLimits {
    /** Backups are far smaller; anything larger is not one. */
    const val MAX_BYTES = 10 * 1024 * 1024

    /** A made-up file must not keep a device busy for hours. */
    private const val MAX_ITERATIONS = 5_000_000

    fun tooLarge() = PlaylistException(tx("Dosya bir yedek olamayacak kadar büyük.", "The file is too large to be a backup."))

    /** @throws PlaylistException when no backup would be made with [iterations] */
    fun checkIterations(iterations: Int): Int =
        if (iterations in 1..MAX_ITERATIONS) iterations else throw PlaylistException(tx("Yedek dosyası bozuk.", "The backup file is damaged."))
}
