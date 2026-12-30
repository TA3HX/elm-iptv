package io.github.ta3hrj.elm.core

/** What to do with the place where a film was stopped; the same on every device. */
enum class Resume {
    /** Remember this place. */
    KEEP,

    /** Seen to the end: the next time starts at the beginning. */
    FORGET,

    /** Hardly begun: whatever was remembered before stays. */
    IGNORE;

    companion object {
        private const val BEGUN_AFTER_MS = 30_000L
        private const val CREDITS_MS = 4 * 60_000L

        /** [duration] is 0 when nobody knows it; [ended] when the player reached the end. */
        fun of(position: Long, duration: Long, ended: Boolean = false): Resume = when {
            ended || (duration > 0 && isNearEnd(position, duration)) -> FORGET
            position < BEGUN_AFTER_MS -> IGNORE
            else -> KEEP
        }

        /** The credits: the last four minutes, or the last tenth of something short. */
        private fun isNearEnd(position: Long, duration: Long) = duration - position < minOf(CREDITS_MS, duration / 10)
    }
}
