package io.github.ta3hrj.elm.desktop

import io.github.ta3hrj.elm.core.ConnectionTest
import io.github.ta3hrj.elm.core.Episode
import io.github.ta3hrj.elm.core.OkHttpFetcher
import io.github.ta3hrj.elm.core.StreamUrls
import io.github.ta3hrj.elm.core.XtreamAccount
import io.github.ta3hrj.elm.desktop.data.RecordRule
import io.github.ta3hrj.elm.desktop.data.VodFlag
import io.github.ta3hrj.elm.desktop.player.ExternalPlayer
import io.github.ta3hrj.elm.desktop.player.SubtitleLook
import io.github.ta3hrj.elm.desktop.player.Vlc
import io.github.ta3hrj.elm.core.Resume
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.ta3hrj.elm.core.AdultContent
import io.github.ta3hrj.elm.core.Catchup
import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.EpgProgramme
import io.github.ta3hrj.elm.core.Lang
import io.github.ta3hrj.elm.core.OnlineSubtitles
import io.github.ta3hrj.elm.core.OpenSubtitles
import io.github.ta3hrj.elm.core.SearchText
import io.github.ta3hrj.elm.core.SubtitleQuery
import io.github.ta3hrj.elm.core.VodItem
import io.github.ta3hrj.elm.core.VodKind
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.desktop.data.AppData
import io.github.ta3hrj.elm.desktop.data.Catalog
import io.github.ta3hrj.elm.desktop.data.DesktopSettings
import io.github.ta3hrj.elm.desktop.data.Guide
import io.github.ta3hrj.elm.desktop.data.PlaylistContent
import io.github.ta3hrj.elm.desktop.data.SavedPlaylist
import io.github.ta3hrj.elm.desktop.data.Storage
import io.github.ta3hrj.elm.desktop.data.Updates
import kotlinx.coroutines.CoroutineScope
import io.github.ta3hrj.elm.desktop.data.OwnList
import io.github.ta3hrj.elm.desktop.data.WatchItem
import io.github.ta3hrj.elm.desktop.data.Reminder
import io.github.ta3hrj.elm.desktop.data.Recording
import io.github.ta3hrj.elm.desktop.data.SchedulePlan
import io.github.ta3hrj.elm.core.StreamRecorder
import io.github.ta3hrj.elm.desktop.data.Profile
import io.github.ta3hrj.elm.desktop.data.Personal
import io.github.ta3hrj.elm.desktop.data.Pin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Screen { Live, Guide, Movies, Series, Search, Recordings, Playlists, Settings }

/** A list of channels the user picks from: a category, the favorites, the recently watched or all. */
sealed class ChannelGroup(val title: String) {
    class Favorites : ChannelGroup(tx("★ Favoriler", "★ Favorites"))
    class Recent : ChannelGroup(tx("Son izlenenler", "Recently watched"))
    class All : ChannelGroup(tx("Tüm kanallar", "All channels"))
    /** Channels whose past programmes can be watched. */
    class Archive : ChannelGroup(tx("Arşivi olanlar", "With an archive"))
    class Category(val name: String) : ChannelGroup(name)
    /** One of the user's own channel lists. */
    class Own(val name: String) : ChannelGroup("☰ $name")

    val key: String get() = when (this) {
        is Favorites -> "#fav"
        is Recent -> "#recent"
        is All -> "#all"
        is Archive -> "#archive"
        is Category -> name
        is Own -> "#list:$name"
    }
}

/** What the player screen shows: a live channel (with its list for zapping) or a film / episode / archive. */
data class PlayRequest(
    val title: String,
    val url: String,
    val userAgent: String,
    val live: Boolean,
    /** Live: the list to zap through and where the channel is in it. */
    val channels: List<Channel> = emptyList(),
    val index: Int = 0,
    /** Films and episodes: where to continue from, saved under [resumeKey]. */
    val resumeKey: String? = null,
    val startMs: Long = 0,
    val subtitle: String? = null,
    /** Films, episodes and archive: what to look for on OpenSubtitles.com, and the provider's id of the film. */
    val subtitleQuery: SubtitleQuery? = null,
    val databaseId: suspend () -> Int? = { null },
    /** Films and episodes: what "Continue" remembers. */
    val watched: WatchItem? = null,
    /** The episode after this one: its title, and what starts it. */
    val nextTitle: String? = null,
    val playNext: (() -> Unit)? = null,
)

/**
 * The desktop app's state: the user's data, the active playlist's content and guide, and what is loading.
 * Compose reads the fields directly; work runs on [scope] and writes them back.
 */
class AppState(
    private val storage: Storage,
    val catalog: Catalog,
    private val scope: CoroutineScope,
    /** Null: this build does not look for new versions. */
    val updates: Updates? = null,
    private val openSubtitles: OpenSubtitles? = null,
) {
    /** Not available in builds without a key for OpenSubtitles.com. */
    val subtitles = OnlineSubtitles(openSubtitles, storage.subtitleDir, storage.subtitleAccount)
    val subtitleFiles: java.io.File get() = java.io.File(storage.cacheDir, "subtitles")

    var data by mutableStateOf(storage.load())
        private set
    var screen by mutableStateOf(Screen.Live)
    var content by mutableStateOf<PlaylistContent?>(null)
        internal set
    var guide by mutableStateOf(Guide.EMPTY)
        private set
    /** The guide as downloaded: [guide] is this with the hand-made matches and the time shift. */
    private var baseGuide = Guide.EMPTY
    var movies by mutableStateOf<List<VodItem>?>(null)
        private set
    var series by mutableStateOf<List<VodItem>?>(null)
        private set
    /** What is loading now (shown in the status bar), or null. */
    var busy by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    var playing by mutableStateOf<PlayRequest?>(null)

    /** Several channels at once (shown instead of the screens while set; the player still goes on top). */
    var multiview by mutableStateOf<MultiView?>(null)

    /** Opens the multi-view with [channel] in a new window (or just opens it when it is full). */
    fun addToMultiView(channel: Channel) {
        multiview = (multiview ?: MultiView()).add(channel)
        noteRecent(channel)
    }
    /** A newer version on the update server that the user has not put off ("Later"), or null. */
    var newVersion by mutableStateOf<String?>(null)
        private set
    var checkingUpdates by mutableStateOf(false)
        private set
    /** Locked categories may be shown: no PIN set, or it was entered since the app started (or last locked). */
    var unlocked by mutableStateOf(!Pin.isSet(data.settings))
        private set
    /** Something waits for the PIN: run when it is entered right (shown by the app as a dialog). */
    var pinRequest by mutableStateOf<(() -> Unit)?>(null)

    /** Runs [then] at once when nothing is locked, else after the PIN. */
    fun askPin(then: () -> Unit) {
        if (!Pin.isSet(settings) || unlocked) then() else pinRequest = then
    }

    /** Goes to [target], asking for the PIN first when the screen is protected. */
    fun navigate(target: Screen) {
        if (screenNeedsPin(target)) askPin { screen = target } else screen = target
    }

    /** Ask which profile now (the app just started and the setting says so). */
    var choosingProfile by mutableStateOf(data.settings.askProfileOnStart && data.profiles.isNotEmpty())

    /** A reminder that is showing now ("starts in a minute"), or null. */
    var dueReminder by mutableStateOf<Reminder?>(null)
        private set
    /** Bytes saved so far by running recordings (id → bytes), updated about once a second. */
    val recordingBytes = androidx.compose.runtime.mutableStateMapOf<Long, Long>()
    private val recordingStops = HashMap<Long, java.util.concurrent.atomic.AtomicBoolean>()

    private var loadJob: Job? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    private val saver = Dispatchers.IO.limitedParallelism(1)

    val settings: DesktopSettings get() = data.settings
    val playlist: SavedPlaylist?
        get() = data.playlists.firstOrNull { it.id == data.settings.activePlaylistId } ?: data.playlists.firstOrNull()

    init {
        applyLanguage(data.settings.language)
        applySubtitleLook()
    }

    private fun applySubtitleLook() {
        Vlc.subtitleLook = SubtitleLook.options(settings.subtitleSize, settings.subtitleColor, settings.subtitleBackground)
    }

    /** The last channel opens once, when the app has just started and its list is there. */
    private var resumePending = false

    private fun resumeLastChannel() {
        if (!resumePending || choosingProfile || content == null) return
        resumePending = false
        if (!settings.resumeLastChannel || playing != null || multiview != null) return
        channels(ChannelGroup.Recent()).firstOrNull()?.let { playChannel(it, channels(ChannelGroup.All())) }
    }

    /** Downloads the playlist again when it is older than the user allows; a failed try waits an hour. */
    private var autoRefreshedAt = 0L

    private fun refreshIfOld(now: Long) {
        val hours = settings.autoRefreshHours
        val c = content ?: return
        if (hours <= 0 || busy != null || playing != null || now - c.loadedAt < hours * HOUR_MS || now - autoRefreshedAt < HOUR_MS) return
        autoRefreshedAt = now
        playlist?.let { load(it, refresh = true) }
    }

    fun start() {
        resumePending = true
        playlist?.let { load(it, refresh = false) }
        val now = System.currentTimeMillis()
        update { d ->
            d.copy(
                reminders = SchedulePlan.freshReminders(d.reminders, now),
                recordings = SchedulePlan.afterRestart(d.recordings, now) { java.io.File(it).length() },
            )
        }
        scope.launch {
            while (true) {
                tickSchedule(System.currentTimeMillis())
                refreshIfOld(System.currentTimeMillis())
                delay(5_000)
            }
        }
        if (updates?.enabled == true) {
            scope.launch {
                // Once a day, also when the app stays open for days.
                while (true) {
                    if (Updates.due(settings, System.currentTimeMillis())) checkUpdates(manual = false)
                    delay(60 * 60 * 1000L)
                }
            }
        }
    }

    private fun update(transform: (AppData) -> AppData) {
        val next = transform(data)
        data = next
        scope.launch(saver) { runCatching { storage.save(next) }.onFailure { message = tx("Kaydedilemedi: ", "Could not save: ") + it.message } }
    }

    // ---- Playlists ----

    fun addOrUpdatePlaylist(p: SavedPlaylist) {
        val id = if (p.id == 0L) (data.playlists.maxOfOrNull { it.id } ?: 0L) + 1 else p.id
        val saved = p.copy(id = id)
        update { d ->
            val list = if (d.playlists.any { it.id == id }) d.playlists.map { if (it.id == id) saved else it } else d.playlists + saved
            d.copy(playlists = list, settings = d.settings.copy(activePlaylistId = id))
        }
        catalog.forget(saved)
        load(saved, refresh = true)
    }

    fun removePlaylist(p: SavedPlaylist) {
        catalog.forget(p)
        update { d ->
            d.copy(
                playlists = d.playlists.filter { it.id != p.id },
                favorites = d.favorites - p.id, recent = d.recent - p.id,
                hiddenChannels = d.hiddenChannels - p.id, hiddenGroups = d.hiddenGroups - p.id, lockedGroups = d.lockedGroups - p.id,
                lists = d.lists - p.id, watchlist = d.watchlist - p.id, guideLinks = d.guideLinks - p.id,
                profileData = d.profileData.mapValues { it.value.withoutPlaylist(p.id) },
                vodFlags = d.vodFlags - p.id, watching = d.watching - p.id, recordRules = d.recordRules.filter { it.playlistId != p.id },
            )
        }
        content = null
        guide = Guide.EMPTY
        playlist?.let { load(it, refresh = false) }
    }

    fun selectPlaylist(p: SavedPlaylist) {
        multiview = null
        update { it.copy(settings = it.settings.copy(activePlaylistId = p.id)) }
        load(p, refresh = false)
    }

    fun refresh() = playlist?.let { load(it, refresh = true) }

    private fun load(p: SavedPlaylist, refresh: Boolean) {
        loadJob?.cancel()
        movies = null
        series = null
        if (!refresh) {
            content = null
            guide = Guide.EMPTY
        }
        loadJob = scope.launch {
            try {
                busy = tx("Liste yükleniyor…", "Loading the playlist…")
                val c = catalog.content(p, refresh)
                content = c
                resumeLastChannel()
                busy = tx("Rehber yükleniyor…", "Loading the guide…")
                baseGuide = runCatching { catalog.guide(p, c, refresh) }.getOrElse {
                    message = tx("Rehber indirilemedi: ", "Guide download failed: ") + it.message
                    Guide.EMPTY
                }
                reloadGuide()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: e.javaClass.simpleName
            } finally {
                busy = null
            }
        }
    }

    fun loadVod(kind: VodKind, refresh: Boolean = false) {
        val p = playlist ?: return
        val c = content ?: return
        if (!refresh && (if (kind == VodKind.MOVIE) movies else series) != null) return
        scope.launch {
            busy = if (kind == VodKind.MOVIE) tx("Filmler yükleniyor…", "Loading films…") else tx("Diziler yükleniyor…", "Loading series…")
            try {
                val items = catalog.vod(p, kind, c, refresh)
                if (kind == VodKind.MOVIE) movies = items else series = items
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: e.javaClass.simpleName
                if (kind == VodKind.MOVIE) movies = emptyList() else series = emptyList()
            } finally {
                busy = null
            }
        }
    }

    // ---- Channels ----

    /**
     * Live channels this profile may have in its lists: hidden ones and (by the setting) adult categories are
     * left out; a kids profile never gets locked or adult categories and only the ones chosen for it.
     */
    private fun shownChannels(): List<Channel> {
        val live = content?.live.orEmpty()
        val p = playlist?.id ?: 0
        val base = visible(live, data.hiddenChannelsOf(p).toSet(), data.hiddenGroupsOf(p).toSet(), settings.hideAdult || profile.kids)
        if (!profile.kids) return base
        val allowed = profile.allowedLive?.toSet()
        return base.filter { !isGroupLocked(it.group) && (allowed == null || it.group in allowed) }
    }

    /** What can be watched now: [shownChannels] without locked categories until the PIN is entered. */
    fun visibleChannels(): List<Channel> {
        val shown = shownChannels()
        return if (unlocked) shown else shown.filter { !isGroupLocked(it.group) }
    }

    /** A category that opens only with the PIN: locked by hand, or adult while adult categories are locked. */
    fun isGroupLocked(name: String): Boolean =
        Pin.isSet(settings) && (name in data.lockedGroupsOf(playlist?.id ?: 0) || (settings.adultLock && AdultContent.isAdultCategory(name)))

    fun groups(): List<ChannelGroup> {
        val names = sortGroups(shownChannels().map { it.group }.distinct(), settings.groupSort)
        val own = ownLists().map { ChannelGroup.Own(it.name) }
        val archive = if (shownChannels().any(::hasArchive)) listOf(ChannelGroup.Archive()) else emptyList()
        return listOf(ChannelGroup.Favorites()) + own + listOf(ChannelGroup.Recent(), ChannelGroup.All()) + archive + names.map { ChannelGroup.Category(it) }
    }

    /** Categories and "All channels" in the chosen order; favorites and recent keep their own. */
    private fun sorted(channels: List<Channel>): List<Channel> = sortChannels(channels, settings.channelSort)

    // ---- Own channel lists ----

    fun ownLists(): List<OwnList> = me.listsOf(playlist?.id ?: 0)

    /** Adds [channel] to the list [name], making the list if there is none by that name. */
    fun addToList(name: String, channel: Channel) = editLists { lists ->
        val clean = name.trim().ifEmpty { return@editLists lists }
        if (lists.none { it.name == clean }) lists + OwnList(clean, listOf(channel.streamUrl))
        else lists.map { if (it.name == clean) it.copy(channels = (it.channels + channel.streamUrl).distinct()) else it }
    }

    fun removeFromList(name: String, channel: Channel) =
        editLists { lists -> lists.map { if (it.name == name) it.copy(channels = it.channels - channel.streamUrl) else it } }

    fun renameList(old: String, new: String) = editLists { lists ->
        val clean = new.trim()
        if (clean.isEmpty() || lists.any { it.name == clean }) lists else lists.map { if (it.name == old) it.copy(name = clean) else it }
    }

    fun deleteList(name: String) = editLists { lists -> lists.filter { it.name != name } }

    /** Moves [channel] one place up (-1) or down (+1) in the favorites or an own list ([listName] null = favorites). */
    fun moveInList(listName: String?, channel: Channel, step: Int) {
        val p = playlist?.id ?: return
        fun move(urls: List<String>): List<String> {
            val i = urls.indexOf(channel.streamUrl)
            val j = i + step
            if (i < 0 || j !in urls.indices) return urls
            return urls.toMutableList().also { java.util.Collections.swap(it, i, j) }
        }
        if (listName == null) updateMe { m -> m.copy(favorites = m.favorites + (p to move(m.favoritesOf(p)))) }
        else editLists { lists -> lists.map { if (it.name == listName) it.copy(channels = move(it.channels)) else it } }
    }

    private fun editLists(transform: (List<OwnList>) -> List<OwnList>) {
        val p = playlist?.id ?: return
        updateMe { m -> m.copy(lists = m.lists + (p to transform(m.listsOf(p)))) }
    }

    // ---- Watch later ----

    private fun VodItem.watchItem() = WatchItem(kind.scope, providerId)

    fun isWatchLater(item: VodItem) = item.watchItem() in me.watchlistOf(playlist?.id ?: 0)

    fun toggleWatchLater(item: VodItem) {
        val p = playlist?.id ?: return
        val w = item.watchItem()
        updateMe { m ->
            val list = m.watchlistOf(p)
            m.copy(watchlist = m.watchlist + (p to if (w in list) list - w else listOf(w) + list))
        }
    }

    /** Films or series of [items] on the watch-later list, newest first. */
    fun watchLater(items: List<VodItem>): List<VodItem> {
        val byId = items.associateBy { it.watchItem() }
        return me.watchlistOf(playlist?.id ?: 0).mapNotNull { byId[it] }
    }

    // ---- Guide matching by hand ----

    /** The guide channel [channel] is matched to by hand: a key, "" for "no guide", or null (automatic). */
    fun guideLinkOf(channel: Channel): String? = data.guideLinksOf(playlist?.id ?: 0)[channel.streamUrl]

    /** Matches [channel] to the guide channel [key] ("" = no guide, null = automatic again). */
    fun setGuideLink(channel: Channel, key: String?) {
        val p = playlist?.id ?: return
        update { d ->
            val links = d.guideLinksOf(p)
            d.copy(guideLinks = d.guideLinks + (p to if (key == null) links - channel.streamUrl else links + (channel.streamUrl to key)))
        }
        reloadGuide()
    }

    // ---- Profiles ----

    val profile: Profile get() = data.profiles.firstOrNull { it.id == settings.activeProfileId } ?: Profile.MAIN

    /** What belongs to the active profile. */
    private val me: Personal get() = data.personal(profile.id)

    private fun updateMe(transform: (Personal) -> Personal) {
        val id = profile.id
        update { d -> d.withPersonal(id, transform(d.personal(id))) }
    }

    fun profiles(): List<Profile> = listOf(Profile.MAIN) + data.profiles

    /** Leaving a kids profile for another one needs the PIN (when one is set and it was not entered). */
    fun needsPinToSwitch(target: Profile): Boolean = profile.kids && !target.kids && Pin.isSet(settings) && !unlocked

    fun switchProfile(target: Profile) {
        choosingProfile = false
        if (target.id == profile.id) return resumeLastChannel()
        update { d -> d.copy(settings = d.settings.copy(activeProfileId = target.id)) }
        // A kids profile starts locked again.
        if (target.kids) lockNow()
        if (screen == Screen.Settings || screen == Screen.Playlists) screen = Screen.Live
        message = tx("Profil: ", "Profile: ") + target.displayName
        resumeLastChannel()
    }

    fun saveProfile(p: Profile) {
        if (p.id == Profile.MAIN_ID) return
        update { d ->
            if (d.profiles.any { it.id == p.id }) d.copy(profiles = d.profiles.map { if (it.id == p.id) p else it })
            else d.copy(profiles = d.profiles + p.copy(id = maxOf(Profile.MAIN_ID, d.profiles.maxOfOrNull { it.id } ?: 0) + 1))
        }
    }

    /** Deletes a profile with its favorites, lists and history; the main profile takes over if it was active. */
    fun deleteProfile(p: Profile) {
        if (p.id == Profile.MAIN_ID) return
        update { d ->
            d.copy(
                profiles = d.profiles.filter { it.id != p.id },
                profileData = d.profileData - p.id,
                settings = if (d.settings.activeProfileId == p.id) d.settings.copy(activeProfileId = Profile.MAIN_ID) else d.settings,
            )
        }
    }

    // ---- Parental PIN ----

    /** Screens that need the PIN now: Settings and Playlists when protected (always in a kids profile). */
    fun screenNeedsPin(target: Screen): Boolean =
        Pin.isSet(settings) && !unlocked && (target == Screen.Settings || target == Screen.Playlists) && (settings.protectSettings || profile.kids)

    /** Checks the PIN; right opens locked things until [lockNow]. Returns null when right, else what to say. */
    fun enterPin(pin: String): String? {
        val now = System.currentTimeMillis()
        val waiting = Pin.waitMs(settings, now)
        if (waiting > 0) return tx("Çok fazla yanlış deneme. ${waiting / 1000 + 1} sn bekleyin.", "Too many wrong tries. Wait ${waiting / 1000 + 1} s.")
        val check = Pin.check(settings, pin, now)
        update { d -> d.copy(settings = check.settings) }
        if (check.ok) {
            unlocked = true
            return null
        }
        val wait = Pin.waitMs(check.settings, now)
        return if (wait > 0) tx("PIN yanlış. ${wait / 1000} sn bekleyin.", "Wrong PIN. Wait ${wait / 1000} s.") else tx("PIN yanlış.", "Wrong PIN.")
    }

    fun setPin(pin: String) {
        update { d -> d.copy(settings = Pin.set(d.settings, pin)) }
        unlocked = true
        message = tx("PIN kaydedildi.", "PIN saved.")
    }

    fun clearPin() {
        update { d -> d.copy(settings = Pin.clear(d.settings)) }
        unlocked = true
        message = tx("PIN kaldırıldı.", "PIN removed.")
    }

    /** Closes locked categories (and protected screens) again. */
    fun lockNow() {
        if (Pin.isSet(settings)) unlocked = false
    }

    fun lockGroup(name: String) = editLocked { it + name }
    fun unlockGroup(name: String) = editLocked { it - name }

    private fun editLocked(transform: (List<String>) -> List<String>) {
        val p = playlist?.id ?: return
        update { d -> d.copy(lockedGroups = d.lockedGroups + (p to transform(d.lockedGroupsOf(p)).distinct())) }
    }

    // ---- Reminders ----

    fun hasReminder(channel: Channel, p: EpgProgramme): Boolean =
        data.reminders.any { it.playlistId == playlist?.id && it.streamUrl == channel.streamUrl && it.start == p.start }

    fun toggleReminder(channel: Channel, p: EpgProgramme) {
        val id = playlist?.id ?: return
        val on = hasReminder(channel, p)
        update { d ->
            d.copy(
                reminders = if (on) d.reminders.filterNot { it.playlistId == id && it.streamUrl == channel.streamUrl && it.start == p.start }
                else (d.reminders + Reminder(id, channel.streamUrl, channel.name, p.title, p.start, p.stop)).sortedBy { it.start },
            )
        }
        message = if (on) tx("Hatırlatma kaldırıldı.", "Reminder removed.") else tx("Program başlamadan 1 dakika önce hatırlatılacak.", "You will be reminded a minute before it starts.")
    }

    fun removeReminder(r: Reminder) = update { d -> d.copy(reminders = d.reminders - r) }

    fun dismissReminder() {
        dueReminder = null
    }

    /** Opens the reminded channel (switching to its playlist when another one is open). */
    fun playReminder(r: Reminder) {
        dueReminder = null
        if (playlist?.id != r.playlistId) data.playlists.firstOrNull { it.id == r.playlistId }?.let { selectPlaylist(it) } ?: return
        val channel = content?.live?.firstOrNull { it.streamUrl == r.streamUrl } ?: Channel(r.channelName, "", r.streamUrl)
        playChannel(channel, listOf(channel))
    }

    private fun tickSchedule(now: Long) {
        SchedulePlan.dueReminders(data.reminders, now).lastOrNull()?.let { r ->
            update { d -> d.copy(reminders = d.reminders.filter { it.start - SchedulePlan.REMINDER_LEAD_MS > now }) }
            dueReminder = r
            runCatching { java.awt.Toolkit.getDefaultToolkit().beep() }
        }
        SchedulePlan.dueRecordings(data.recordings, now).forEach { beginRecording(it, now) }
    }

    // ---- Recordings ----

    fun recordingsDir(): java.io.File = settings.recordingsDir.ifBlank { null }?.let { java.io.File(it) } ?: SchedulePlan.defaultDir()

    /** The planned or running recording of this programme, if any. */
    fun recordingOf(channel: Channel, p: EpgProgramme): Recording? =
        data.recordings.firstOrNull { it.active && it.playlistId == playlist?.id && it.streamUrl == channel.streamUrl && it.start == p.start }

    fun recordProgramme(channel: Channel, p: EpgProgramme) = scheduleRecording(channel, p.title, p.start, p.stop)

    /** Records what is on now (until the programme ends, or an hour without guide data). */
    fun recordNow(channel: Channel) {
        val now = System.currentTimeMillis()
        val p = guide.now(channel.streamUrl, now)
        scheduleRecording(channel, p?.title ?: channel.name, now, p?.stop?.coerceAtLeast(now + 5 * 60_000L) ?: (now + SchedulePlan.NOW_MINUTES * 60_000L))
    }

    /** Recording downloads over HTTP: cameras (rtsp://) and other schemes only play. */
    fun canRecord(channel: Channel): Boolean = io.github.ta3hrj.elm.core.StreamUrls.isHttp(channel.streamUrl)

    private fun scheduleRecording(channel: Channel, title: String, start: Long, stop: Long) {
        val p = playlist ?: return
        if (!canRecord(channel)) {
            message = tx("Bu yayın kaydedilemez (yalnızca http yayınları kaydedilir).", "This stream can't be recorded (only http streams can).")
            return
        }
        val end = SchedulePlan.cappedStop(start, stop)
        if (SchedulePlan.overlaps(data.recordings, channel.streamUrl, start, end)) {
            message = tx("Bu kanalda o saatte zaten bir kayıt var.", "There is already a recording of this channel at that time.")
            return
        }
        addRecording(p, channel, title, start, end)
        message = if (start <= System.currentTimeMillis() + SchedulePlan.START_MARGIN_MS) tx("Kayıt başladı: ", "Recording started: ") + title
        else tx("Kayıt planlandı (uygulama o sırada açık olmalı): ", "Recording planned (the app must be open then): ") + title
        tickSchedule(System.currentTimeMillis())
    }

    // ---- Recording every episode ----

    private fun ruleOf(channel: Channel, title: String): RecordRule? =
        data.recordRules.firstOrNull { it.playlistId == playlist?.id && it.covers(channel.streamUrl, title) }

    fun recordsSeries(channel: Channel, p: EpgProgramme): Boolean = ruleOf(channel, p.title) != null

    /** Records every coming episode of [p]'s series on [channel], or stops doing so (planned ones stay). */
    fun toggleSeriesRecording(channel: Channel, p: EpgProgramme) {
        val id = playlist?.id ?: return
        val rule = ruleOf(channel, p.title)
        if (rule != null) return removeRule(rule)
        update { it.copy(recordRules = it.recordRules + RecordRule(id, channel.streamUrl, channel.name, p.title.trim())) }
        val planned = applyRules()
        message = tx("Bütün bölümler kaydedilecek; şimdi $planned kayıt planlandı.", "Every episode will be recorded; $planned planned now.")
    }

    fun removeRule(rule: RecordRule) {
        update { it.copy(recordRules = it.recordRules - rule) }
        message = tx("Dizi kaydı kaldırıldı; planlanmış kayıtlar durur.", "Series recording removed; recordings already planned stay.")
    }

    /** Plans the episodes the guide knows about; returns how many were added. */
    private fun applyRules(): Int {
        val p = playlist ?: return 0
        val now = System.currentTimeMillis()
        var planned = 0
        for (rule in data.recordRules.filter { it.playlistId == p.id }) {
            val channel = content?.live?.firstOrNull { it.streamUrl == rule.streamUrl } ?: continue
            for (e in SchedulePlan.newEpisodes(rule, guide.programmes(rule.streamUrl), data.recordings, now)) {
                addRecording(p, channel, e.title, e.start, SchedulePlan.cappedStop(e.start, e.stop))
                planned++
            }
        }
        return planned
    }

    private fun addRecording(p: SavedPlaylist, channel: Channel, title: String, start: Long, stop: Long) {
        val id = (data.recordings.maxOfOrNull { it.id } ?: 0L) + 1
        val r = Recording(id, p.id, channel.streamUrl, channel.name, title, start, stop, userAgent = catalog.userAgent(p, channel))
        update { d -> d.copy(recordings = d.recordings + r) }
    }

    private fun editRecording(id: Long, transform: (Recording) -> Recording) =
        update { d -> d.copy(recordings = d.recordings.map { if (it.id == id) transform(it) else it }) }

    private fun beginRecording(r: Recording, now: Long) {
        val dir = recordingsDir()
        val file = java.io.File(dir, SchedulePlan.fileName(r, now))
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        recordingStops[r.id] = stop
        editRecording(r.id) { it.copy(state = Recording.RECORDING, file = file.path) }
        recordingBytes[r.id] = 0
        scope.launch {
            var lastShown = 0L
            val result = withContext(Dispatchers.IO) {
                try {
                    dir.mkdirs()
                    java.io.FileOutputStream(file).buffered(256 * 1024).use { out ->
                        StreamRecorder(catalog.http).record(r.streamUrl, r.userAgent.ifBlank { Catalog.DEFAULT_USER_AGENT }, out, r.stop + SchedulePlan.END_MARGIN_MS, { stop.get() }) { bytes ->
                            val t = System.currentTimeMillis()
                            if (t - lastShown >= 1_000) {
                                lastShown = t
                                scope.launch { recordingBytes[r.id] = bytes }
                            }
                        }
                    }
                } catch (e: Exception) {
                    StreamRecorder.Result(file.length(), e.message ?: e.javaClass.simpleName)
                }
            }
            recordingStops.remove(r.id)
            recordingBytes.remove(r.id)
            val size = file.length()
            editRecording(r.id) {
                if (it.state == Recording.CANCELLED) it.copy(bytes = size)
                else it.copy(state = if (size > 0) Recording.DONE else Recording.FAILED, bytes = size, error = result.error)
            }
            if (size == 0L) runCatching { file.delete() }
        }
    }

    /** Stops a running recording (keeping what it saved) or cancels a planned one. */
    fun stopRecording(r: Recording) {
        val running = recordingStops[r.id]
        if (running != null) {
            running.set(true)
            editRecording(r.id) { it.copy(error = tx("Elle durduruldu.", "Stopped by hand.")) }
        } else if (r.state == Recording.SCHEDULED) {
            editRecording(r.id) { it.copy(state = Recording.CANCELLED) }
        }
    }

    /** Running recordings, for asking before the app closes. */
    fun runningRecordings(): Int = recordingStops.size

    fun stopAllRecordings() = recordingStops.values.forEach { it.set(true) }

    /** Removes a finished recording from the list, and its file when [withFile]. */
    fun deleteRecording(r: Recording, withFile: Boolean) {
        if (r.active) return
        if (withFile && r.file.isNotEmpty()) runCatching { java.io.File(r.file).delete() }
        update { d -> d.copy(recordings = d.recordings.filter { it.id != r.id }) }
    }

    fun playRecording(r: Recording) {
        val file = java.io.File(r.file)
        if (!file.isFile) {
            message = tx("Kayıt dosyası bulunamadı: ", "Recording file not found: ") + r.file
            return
        }
        playing = PlayRequest(title = r.title, url = file.absolutePath, userAgent = "", live = false, resumeKey = file.absolutePath, startMs = resumeOf(file.absolutePath) ?: 0)
    }

    fun openRecordingsFolder() {
        val dir = recordingsDir()
        dir.mkdirs()
        runCatching { java.awt.Desktop.getDesktop().open(dir) }.onFailure { message = dir.path }
    }

    // ---- Hiding ----

    fun hideChannel(channel: Channel) = editHidden(channels = { it + channel.streamUrl })
    fun showChannel(streamUrl: String) = editHidden(channels = { it - streamUrl })
    fun hideGroup(name: String) = editHidden(groups = { it + name })
    fun showGroup(name: String) = editHidden(groups = { it - name })

    /** Hidden channels of the active playlist that are still in it (name and address). */
    fun hiddenChannels(): List<Channel> {
        val hidden = data.hiddenChannelsOf(playlist?.id ?: 0).toSet()
        return content?.live.orEmpty().filter { it.streamUrl in hidden }
    }

    fun hiddenGroups(): List<String> = data.hiddenGroupsOf(playlist?.id ?: 0)

    private fun editHidden(channels: (List<String>) -> List<String> = { it }, groups: (List<String>) -> List<String> = { it }) {
        val p = playlist?.id ?: return
        update { d ->
            d.copy(
                hiddenChannels = d.hiddenChannels + (p to channels(d.hiddenChannelsOf(p)).distinct()),
                hiddenGroups = d.hiddenGroups + (p to groups(d.hiddenGroupsOf(p)).distinct()),
            )
        }
    }

    /** Programmes whose title contains [query] on the channels the user may see, from now on and still running. */
    fun searchProgrammes(query: String, now: Long): List<Pair<Channel, EpgProgramme>> {
        val channels = visibleChannels().associateBy { it.streamUrl }
        return guide.search(channels.keys.toList(), query, now).mapNotNull { (url, p) -> channels[url]?.let { it to p } }
    }

    fun channels(group: ChannelGroup, query: String = ""): List<Channel> {
        val visible = visibleChannels()
        val p = playlist?.id ?: 0
        val list = when (group) {
            is ChannelGroup.Favorites -> byUrl(visible, me.favoritesOf(p))
            is ChannelGroup.Recent -> byUrl(visible, me.recentOf(p))
            is ChannelGroup.All -> sorted(visible)
            is ChannelGroup.Archive -> sorted(visible.filter(::hasArchive))
            is ChannelGroup.Category -> if (!unlocked && isGroupLocked(group.name)) emptyList() else sorted(shownChannels().filter { it.group == group.name })
            is ChannelGroup.Own -> byUrl(visible, ownLists().firstOrNull { it.name == group.name }?.channels.orEmpty())
        }
        return filter(list, query) { it.name }
    }

    private fun byUrl(channels: List<Channel>, urls: List<String>): List<Channel> {
        val byUrl = channels.associateBy { it.streamUrl }
        return urls.mapNotNull { byUrl[it] }
    }

    private fun hasArchive(c: Channel) = Catchup.availableDays(c.catchupDays, c.catchupType) > 0

    fun isFavorite(channel: Channel) = channel.streamUrl in me.favoritesOf(playlist?.id ?: 0)

    fun toggleFavorite(channel: Channel) {
        val p = playlist?.id ?: return
        updateMe { m ->
            val list = m.favoritesOf(p)
            val next = if (channel.streamUrl in list) list - channel.streamUrl else list + channel.streamUrl
            m.copy(favorites = m.favorites + (p to next))
        }
    }

    fun playChannel(channel: Channel, list: List<Channel>) {
        val p = playlist ?: return
        val index = list.indexOfFirst { it.streamUrl == channel.streamUrl }.coerceAtLeast(0)
        noteRecent(channel)
        playing = PlayRequest(
            title = channel.name,
            url = channel.streamUrl,
            userAgent = catalog.userAgent(p, channel),
            live = true,
            channels = list.ifEmpty { listOf(channel) },
            index = index,
        )
    }

    fun noteRecent(channel: Channel) {
        val p = playlist?.id ?: return
        updateMe { m -> m.copy(recent = m.recent + (p to (listOf(channel.streamUrl) + (m.recentOf(p) - channel.streamUrl)).take(RECENT_MAX))) }
    }

    /** A past programme from the archive, when the channel has one and the programme is still in it. */
    fun archiveUrl(channel: Channel, programme: EpgProgramme, now: Long = System.currentTimeMillis()): String? {
        if (!Catchup.isAvailable(channel.catchupDays, channel.catchupType, programme.start, now)) return null
        return Catchup.archiveUrl(channel.streamUrl, channel.catchupType, channel.catchupSource, programme.start, programme.stop, now, content?.account?.serverTimezone)
    }

    /** What is on [channel] now, when its archive already has the beginning. */
    fun fromStart(channel: Channel): EpgProgramme? {
        val now = System.currentTimeMillis()
        return guide.now(channel.streamUrl, now)?.takeIf { archiveUrl(channel, it, now) != null }
    }

    /** The archive of [channel] from the moment it was paused, for going on after a longer pause. */
    fun archiveFrom(channel: Channel, pausedAt: Long, now: Long = System.currentTimeMillis()): EpgProgramme? {
        if (now - pausedAt < ARCHIVE_AFTER_MS) return null
        val on = guide.now(channel.streamUrl, pausedAt)
        return EpgProgramme(on?.channelKey.orEmpty(), pausedAt, maxOf(on?.stop ?: 0, now + HOUR_MS), on?.title ?: channel.name, null)
            .takeIf { archiveUrl(channel, it, now) != null }
    }

    fun playArchive(channel: Channel, programme: EpgProgramme) {
        val p = playlist ?: return
        val url = archiveUrl(channel, programme) ?: return
        playing = PlayRequest(title = programme.title, subtitle = channel.name, url = url, userAgent = catalog.userAgent(p, channel), live = false, subtitleQuery = SubtitleQuery.parse(programme.title))
    }

    // ---- Films and series ----

    fun playMovie(item: VodItem, fromStart: Boolean = false) {
        val p = playlist ?: return
        val url = catalog.movieUrl(p, item)
        playing = PlayRequest(title = item.name, url = url, userAgent = catalog.userAgent(p), live = false, resumeKey = url,
            startMs = if (fromStart) 0 else resumeOf(url) ?: 0,
            subtitleQuery = SubtitleQuery.of(item.name, item.year?.take(4)?.toIntOrNull()?.let { "Film · $it" }.orEmpty()),
            databaseId = { movieInfo(item)?.tmdbId },
            watched = item.watchItem(),
        )
    }

    /** [following]: the episodes after this one, in order. */
    fun playEpisode(series: VodItem, episode: Episode, following: List<Episode> = emptyList(), fromStart: Boolean = false) {
        val p = playlist ?: return
        val url = catalog.episodeUrl(p, episode)
        val next = following.firstOrNull()
        playing = PlayRequest(
            title = episode.title,
            subtitle = series.name + tx(" · Sezon ${episode.season}, Bölüm ${episode.number}", " · Season ${episode.season}, Episode ${episode.number}"),
            url = url,
            userAgent = catalog.userAgent(p),
            live = false,
            resumeKey = url,
            startMs = if (fromStart) 0 else resumeOf(url) ?: 0,
            subtitleQuery = SubtitleQuery.parse(series.name).copy(year = null, season = episode.season, episode = episode.number),
            databaseId = { runCatching { seriesInfo(series).tmdbId }.getOrNull() },
            watched = series.watchItem(),
            nextTitle = next?.let { tx("Sezon ${it.season}, Bölüm ${it.number}: ", "Season ${it.season}, Episode ${it.number}: ") + it.title },
            playNext = next?.let { { playEpisode(series, it, following.drop(1), fromStart = true) } },
        )
    }

    /**
     * Remembers where the film or episode of [request] stopped; near the end it counts as watched and starts from the
     * beginning next time. A series stays under "Continue" while it has another episode.
     */
    fun saveResume(request: PlayRequest, positionMs: Long, lengthMs: Long, ended: Boolean = false) {
        val key = request.resumeKey ?: return
        val what = Resume.of(positionMs, lengthMs, ended)
        if (what == Resume.IGNORE) return
        val p = playlist?.id
        updateMe { m ->
            val resume = if (what == Resume.FORGET) m.resume - key else m.resume - key + (key to positionMs)
            val item = request.watched
            val watching = if (p == null || item == null) m.watching else {
                val others = m.watching[p].orEmpty() - item
                m.watching + (p to if (what == Resume.FORGET && request.playNext == null) others else (listOf(item) + others).take(RECENT_MAX))
            }
            m.copy(resume = if (resume.size > RESUME_MAX) resume.entries.toList().takeLast(RESUME_MAX).associate { it.toPair() } else resume, watching = watching)
        }
    }

    /** Films or series of [items] that were begun, the last one first. */
    fun continueWatching(items: List<VodItem>): List<VodItem> {
        val byItem = items.associateBy { it.watchItem() }
        return me.watching[playlist?.id ?: 0].orEmpty().mapNotNull { byItem[it] }
    }

    fun stopWatching(item: VodItem) {
        val p = playlist?.id ?: return
        updateMe { m -> m.copy(watching = m.watching + (p to m.watching[p].orEmpty() - item.watchItem())) }
    }

    /** This profile's recently watched channels and film positions, in every playlist. */
    fun clearHistory() {
        updateMe { it.copy(recent = emptyMap(), watching = emptyMap(), resume = emptyMap()) }
        message = tx("İzleme geçmişi silindi.", "The watch history was deleted.")
    }

    /** Where this profile stopped the film or episode at [url], if it did. */
    fun resumeOf(url: String): Long? = me.resume[url]

    suspend fun seriesInfo(item: VodItem) = withContext(Dispatchers.IO) {
        catalog.seriesInfo(playlist ?: error("no playlist"), item, content ?: error("no content"))
    }

    suspend fun movieInfo(item: VodItem) = withContext(Dispatchers.IO) { playlist?.let { catalog.movieInfo(it, item) } }

    /** Categories of films or series this profile sees; locked ones too, except in a kids profile. */
    fun vodCategories(items: List<VodItem>): List<String> {
        val scope = items.firstOrNull()?.kind?.scope ?: return emptyList()
        val flags = data.vodFlagsOf(playlist?.id ?: 0).filter { it.scope == scope }
        val hidden = flags.filter { it.hidden }.map { it.name }.toSet()
        val shown = items.map { it.category }.distinct().filter { it !in hidden && !((settings.hideAdult || profile.kids) && AdultContent.isAdultCategory(it)) }
        if (!profile.kids) return shown
        val allowed = (if (scope == VodKind.SERIES.scope) profile.allowedSeries else profile.allowedMovies)?.toSet()
        return shown.filter { (allowed == null || it in allowed) && flags.none { f -> f.locked && f.name == it } }
    }

    /** Films or series that can be watched now: without locked categories until the PIN is entered. */
    fun allowedVod(items: List<VodItem>): List<VodItem> {
        val kind = items.firstOrNull()?.kind ?: return items
        val categories = vodCategories(items).filter { unlocked || !isVodLocked(kind, it) }.toSet()
        return items.filter { it.category in categories }
    }

    fun vodFlag(kind: VodKind, name: String): VodFlag =
        data.vodFlagsOf(playlist?.id ?: 0).firstOrNull { it.scope == kind.scope && it.name == name } ?: VodFlag(kind.scope, name)

    fun isVodLocked(kind: VodKind, name: String): Boolean =
        Pin.isSet(settings) && (vodFlag(kind, name).locked || (settings.adultLock && AdultContent.isAdultCategory(name)))

    fun setVodFlag(flag: VodFlag) {
        val p = playlist?.id ?: return
        update { it.withVodFlag(p, flag) }
    }

    fun hiddenVod(): List<VodFlag> = data.vodFlagsOf(playlist?.id ?: 0).filter { it.hidden }

    // ---- The provider ----

    suspend fun account(p: SavedPlaylist): XtreamAccount = withContext(Dispatchers.IO) { catalog.account(p) }

    /** How fast the active playlist's server answers and its first channel downloads. */
    suspend fun testConnection(): ConnectionTest.Result {
        val p = playlist ?: error("no playlist")
        val channel = visibleChannels().firstOrNull { StreamUrls.isHttp(it.streamUrl) }
        val server = (if (p.isXtream) p.server else p.url).takeIf { StreamUrls.isHttp(it) } ?: channel?.streamUrl.orEmpty()
        return ConnectionTest(OkHttpFetcher(catalog.http), catalog.userAgent(p, channel)).run(server, channel?.streamUrl)
    }

    /** The other player films and channels can be opened with: the user's choice, else this computer's VLC. */
    fun externalPlayer(): String? = settings.externalPlayer.ifBlank { null } ?: ExternalPlayer.vlc(WINDOWS)

    /** Opens a stream in the other player; false (and a message) when that did not work. */
    fun openExternally(url: String, userAgent: String): Boolean {
        val command = externalPlayer()?.let { ExternalPlayer.command(it, url, userAgent, WINDOWS) }
        val done = command != null && runCatching {
            ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        }.isSuccess
        if (!done) message = tx("Diğer oynatıcı açılamadı. Ayarlar'dan programı seçin.", "The other player could not be opened. Choose the program in Settings.")
        return done
    }

    // ---- New versions ----

    /** Asks the update server; [manual] (the Settings button) also says when there is nothing new. */
    fun checkUpdates(manual: Boolean) {
        val updates = updates?.takeIf { it.enabled && !checkingUpdates } ?: return
        checkingUpdates = true
        scope.launch {
            val result = updates.check()
            checkingUpdates = false
            val now = System.currentTimeMillis()
            if (result != Updates.Check.Unreachable) update { it.copy(settings = it.settings.copy(updateCheckedAt = now)) }
            when (result) {
                is Updates.Check.Newer ->
                    newVersion = result.version.takeIf { manual || Updates.show(settings, it, now) }
                Updates.Check.UpToDate -> {
                    newVersion = null
                    if (manual) message = tx("ELM IPTV güncel ($appVersion).", "ELM IPTV is up to date ($appVersion).")
                }
                Updates.Check.Unreachable ->
                    if (manual) message = tx("Güncelleme sunucusuna ulaşılamadı.", "Could not reach the update server.")
            }
        }
    }

    /** "Later": the notice goes away and this version is not shown again for a few days. */
    fun postponeUpdate() {
        val version = newVersion ?: return
        newVersion = null
        updateSettings { it.copy(updatePostponedVersion = version, updatePostponedAt = System.currentTimeMillis()) }
    }

    // ---- Backup ----

    /** Writes a backup (encrypted with [password] when one is given) in the TV app's format. */
    fun exportBackup(file: java.io.File, password: String?) {
        val snapshot = data
        scope.launch {
            runCatching {
                withContext(Dispatchers.Default) {
                    val plain = io.github.ta3hrj.elm.desktop.data.Backup.build(snapshot)
                    val text = if (password.isNullOrEmpty()) plain else io.github.ta3hrj.elm.desktop.data.BackupCrypto.encrypt(plain, password)
                    withContext(Dispatchers.IO) { file.writeText(text) }
                }
            }.onSuccess { message = tx("Yedek kaydedildi: ", "Backup saved: ") + file.path }
                .onFailure { message = tx("Yedek kaydedilemedi: ", "Could not save the backup: ") + it.message }
        }
    }

    /**
     * Adds what the backup has to what is here and returns a sentence saying what happened.
     * @throws io.github.ta3hrj.elm.desktop.data.BackupPasswordNeeded when the file needs its password
     */
    suspend fun restoreBackup(text: String, password: String?): String {
        val restored = withContext(Dispatchers.Default) { io.github.ta3hrj.elm.desktop.data.Backup.restore(text, data, password) }
        val before = playlist?.id
        update { restored.data }
        applyLanguage(settings.language)
        applySubtitleLook()
        val p = playlist
        if (p != null && (p.id != before || content == null)) load(p, refresh = false) else if (p != null) reloadGuide()
        return tx("Geri yüklendi: ${restored.added} yeni liste.", "Restored: ${restored.added} new playlists.")
    }

    /** The guide again, after guide matches changed (from the downloaded guide in memory). */
    fun reloadGuide() {
        val p = playlist ?: return
        guide = baseGuide.withLinks(data.guideLinksOf(p.id)).shifted(p.guideShiftMinutes * 60_000L)
        applyRules()
    }

    fun openErrorLog() {
        val file = storage.errorLog
        if (!file.isFile) {
            message = tx("Kayıtlı hata yok.", "No errors recorded.")
            return
        }
        runCatching { java.awt.Desktop.getDesktop().open(file) }.onFailure { message = file.path }
    }

    fun openReleasePage() {
        runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(Updates.RELEASES_URL)) }
            .onFailure { message = Updates.RELEASES_URL }
    }

    // ---- Settings ----

    fun updateSettings(transform: (DesktopSettings) -> DesktopSettings) {
        val before = settings
        update { it.copy(settings = transform(it.settings)) }
        if (before.language != settings.language) applyLanguage(settings.language)
        applySubtitleLook()
    }

    fun clearCaches() {
        catalogClear()
        message = tx("Önbellek temizlendi.", "Cache cleared.")
    }

    private fun catalogClear() {
        storage.clearCaches()
        refresh()
    }

    private fun applyLanguage(language: String) {
        Lang.apply(
            when (language) {
                "tr" -> Lang.Choice.TURKISH
                "en" -> Lang.Choice.ENGLISH
                else -> Lang.Choice.SYSTEM
            },
        )
    }

    companion object {
        const val RECENT_MAX = 30
        const val HOUR_MS = 3_600_000L

        /** A shorter pause goes on at the live moment. */
        const val ARCHIVE_AFTER_MS = 20_000L
        val WINDOWS = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

        /** The name of films and series in backups. */
        val VodKind.scope: String get() = if (this == VodKind.MOVIE) "movie" else "series"

        /** Names in alphabetical order, Turkish letters in their place. */
        val NAME_ORDER: Comparator<String> = java.text.Collator.getInstance(java.util.Locale.forLanguageTag("tr")).let { c ->
            Comparator { a, b -> c.compare(a, b) }
        }

        /** [live] without hidden channels, hidden categories and (when [hideAdult]) adult categories. */
        fun visible(live: List<Channel>, hiddenChannels: Set<String>, hiddenGroups: Set<String>, hideAdult: Boolean): List<Channel> =
            live.filter {
                it.streamUrl !in hiddenChannels && it.group !in hiddenGroups &&
                    !(hideAdult && AdultContent.isAdultCategory(it.group))
            }

        fun sortChannels(channels: List<Channel>, sort: String): List<Channel> = when (sort) {
            DesktopSettings.SORT_NAME -> channels.sortedWith(compareBy(NAME_ORDER) { it.name })
            // Channels without a number go after the numbered ones, in list order.
            DesktopSettings.SORT_NUMBER -> channels.sortedBy { it.number ?: Int.MAX_VALUE }
            else -> channels
        }

        fun sortGroups(names: List<String>, sort: String): List<String> =
            if (sort == DesktopSettings.SORT_NAME) names.sortedWith(NAME_ORDER) else names
        const val RESUME_MAX = 500

        /** Case- and accent-free search, the same as on the TV ("cocuk" finds "ÇOCUK"). */
        fun <T> filter(items: List<T>, query: String, name: (T) -> String): List<T> {
            val q = SearchText.normalize(query)
            if (q.isEmpty()) return items
            return items.filter { SearchText.normalize(name(it)).contains(q) }
        }
    }
}
