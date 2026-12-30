package io.github.ta3hrj.elm.mobile

import io.github.ta3hrj.elm.core.AdultContent
import io.github.ta3hrj.elm.core.VodKind
import io.github.ta3hrj.elm.core.tx
import kotlinx.serialization.Serializable
import okio.ByteString.Companion.encodeUtf8
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * A profile besides the main one: its own favorites, lists, history, watch later and progress. A kids profile
 * never sees locked or adult categories and, when categories were chosen, only those (null = every category).
 */
@Serializable
data class Profile(
    val id: Long,
    val name: String,
    val color: Int = DEFAULT_COLOR,
    val kids: Boolean = false,
    val allowedLive: List<String>? = null,
    val allowedMovies: List<String>? = null,
    val allowedSeries: List<String>? = null,
) {
    val displayName: String get() = name.ifBlank { tx("Ana profil", "Main profile") }

    fun allowed(scope: String): List<String>? = when (scope) {
        Scopes.MOVIE -> allowedMovies
        Scopes.SERIES -> allowedSeries
        else -> allowedLive
    }

    companion object {
        const val MAIN_ID = 1L
        const val DEFAULT_COLOR = -11557889 // 0xFF4FA3FF, as in the other versions
        val MAIN = Profile(MAIN_ID, "")
        val COLORS = listOf(DEFAULT_COLOR, 0xFFFF8A65.toInt(), 0xFF81C784.toInt(), 0xFFBA68C8.toInt(), 0xFFFFD54F.toInt(), 0xFF4DD0E1.toInt())
    }
}

/** One of the user's own channel lists. */
@Serializable
data class OwnList(val name: String, val channels: List<String>)

/** What belongs to one profile, by playlist id. The main profile keeps these at the top of [MobileData]. */
@Serializable
data class Personal(
    val favorites: Map<Long, List<String>> = emptyMap(),
    val recent: Map<Long, List<String>> = emptyMap(),
    val watchlist: Map<Long, List<WatchItem>> = emptyMap(),
    val progress: Map<Long, List<Progress>> = emptyMap(),
    val lists: Map<Long, List<OwnList>> = emptyMap(),
) {
    fun without(id: Long) = Personal(favorites - id, recent - id, watchlist - id, progress - id, lists - id)
}

/** The kinds of categories, named as in backups. */
object Scopes {
    const val LIVE = "live"
    const val MOVIE = "movie"
    const val SERIES = "series"

    fun of(kind: VodKind) = if (kind == VodKind.MOVIE) MOVIE else SERIES
}

/** A category that is hidden or opens only with the PIN (the same fields as in backups). */
@Serializable
data class GroupFlag(val scope: String, val name: String, val locked: Boolean = false, val hidden: Boolean = false)

/** What the active profile may see of one kind, and what waits for the PIN. */
class Rules(data: MobileData, playlist: Long, private val scope: String, private val unlocked: Boolean) {
    private val settings = data.settings
    private val profile = data.profile
    private val flags = data.flagsOf(playlist).filter { it.scope == scope }.associateBy { it.name }
    private val allowed = if (profile.kids) profile.allowed(scope)?.toSet() else null
    private val pin = Pin.isSet(settings)

    /** The list's own entries the user hid. */
    val hidden: Set<String> = if (scope == Scopes.LIVE) data.hiddenChannels[playlist].orEmpty().keys else emptySet()

    /** Opens with the PIN: locked by hand, or adult while adult categories are locked. */
    private fun needsPin(group: String) = pin && (flags[group]?.locked == true || (settings.adultLock && AdultContent.isAdultCategory(group)))

    fun shows(group: String): Boolean = flags[group]?.hidden != true &&
        !((settings.hideAdult || profile.kids) && AdultContent.isAdultCategory(group)) &&
        (!profile.kids || ((allowed == null || group in allowed) && !needsPin(group)))

    /** Shown by name only until the PIN is entered. */
    fun locked(group: String): Boolean = !unlocked && needsPin(group)
}

/**
 * The parental PIN, the same as in the other versions: a salted SHA-256 hash only, and after [FREE_ATTEMPTS] wrong
 * PINs every try waits, from 30 seconds doubling to 15 minutes (the wait survives a restart).
 */
object Pin {
    const val LENGTH = 4
    const val FREE_ATTEMPTS = 5
    const val FIRST_WAIT_MS = 30_000L
    const val MAX_WAIT_MS = 15 * 60_000L

    fun isSet(s: MobileSettings) = s.pinHash.isNotEmpty()

    fun hash(salt: String, pin: String): String = "$salt:$pin".encodeUtf8().sha256().hex()

    @OptIn(ExperimentalUuidApi::class)
    fun set(s: MobileSettings, pin: String): MobileSettings {
        val salt = Uuid.random().toHexString()
        return s.copy(pinSalt = salt, pinHash = hash(salt, pin), pinFails = 0, pinLockedUntil = 0)
    }

    fun clear(s: MobileSettings) = s.copy(pinSalt = "", pinHash = "", pinFails = 0, pinLockedUntil = 0)

    fun waitMs(s: MobileSettings, now: Long): Long = (s.pinLockedUntil - now).coerceAtLeast(0)

    class Check(val ok: Boolean, val settings: MobileSettings)

    /** While a wait runs every PIN counts as wrong. */
    fun check(s: MobileSettings, pin: String, now: Long): Check {
        if (!isSet(s)) return Check(true, s)
        if (waitMs(s, now) > 0) return Check(false, s)
        if (hash(s.pinSalt, pin) == s.pinHash) return Check(true, s.copy(pinFails = 0, pinLockedUntil = 0))
        val fails = s.pinFails + 1
        val until = if (fails >= FREE_ATTEMPTS) now + (FIRST_WAIT_MS shl (fails - FREE_ATTEMPTS).coerceAtMost(5)).coerceAtMost(MAX_WAIT_MS) else s.pinLockedUntil
        return Check(false, s.copy(pinFails = fails, pinLockedUntil = until))
    }
}
