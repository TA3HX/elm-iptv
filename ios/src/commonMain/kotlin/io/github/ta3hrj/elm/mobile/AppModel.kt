package io.github.ta3hrj.elm.mobile

import io.github.ta3hrj.elm.core.Resume
import kotlinx.coroutines.ensureActive
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.ta3hrj.elm.core.Camera
import io.github.ta3hrj.elm.core.Cameras
import io.github.ta3hrj.elm.core.Catchup
import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.EpgProgramme
import io.github.ta3hrj.elm.core.Episode
import io.github.ta3hrj.elm.core.Guide
import io.github.ta3hrj.elm.core.HttpFetcher
import io.github.ta3hrj.elm.core.Lang
import io.github.ta3hrj.elm.core.MovieInfo
import io.github.ta3hrj.elm.core.MultiView
import io.github.ta3hrj.elm.core.OnlineSubtitles
import io.github.ta3hrj.elm.core.OpenSubtitles
import io.github.ta3hrj.elm.core.PlaylistException
import io.github.ta3hrj.elm.core.Redact
import io.github.ta3hrj.elm.core.SeriesInfo
import io.github.ta3hrj.elm.core.StreamUrls
import io.github.ta3hrj.elm.core.SubtitleQuery
import io.github.ta3hrj.elm.core.VodItem
import io.github.ta3hrj.elm.core.VodKind
import io.github.ta3hrj.elm.core.dateParts
import io.github.ta3hrj.elm.core.tx
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What is on the player's screen. */
sealed interface Watching {
    val title: String

    /** [list] is what "next" and "previous" move through. */
    data class Live(val channel: Channel, val list: List<Channel>) : Watching {
        override val title get() = channel.name
    }

    /** A past programme from the channel's archive. */
    data class Archive(val channel: Channel, val programme: EpgProgramme) : Watching {
        override val title get() = programme.title
    }

    /** A film, or an [episode] with the ones that follow it. */
    data class Film(val item: VodItem, val episode: Episode? = null, val following: List<Episode> = emptyList(), val tmdbId: Int? = null) : Watching {
        override val title get() = if (episode == null) item.name else "${item.name} · ${episodeMark(episode)}"
    }

    data class Recording(val file: RecordingFile) : Watching {
        override val title get() = file.name.substringBeforeLast('.')
    }
}

fun episodeMark(e: Episode): String = tx("S${e.season} B${e.number}", "S${e.season} E${e.number}")

/** Everything behind the screens. Call from the main thread. */
class AppModel(
    private val files: Files,
    http: HttpFetcher,
    val engine: VideoEngine,
    val device: Device,
    cipher: BackupCipher,
    internal val scope: CoroutineScope,
    private val background: CoroutineDispatcher = Dispatchers.Default,
    subtitleKey: String = "",
    /** More players, for several channels at once. */
    internal val newEngine: () -> VideoEngine = { engine },
    /** Where the newest version is announced; empty never asks. */
    internal val updateUrl: String = "",
    val now: () -> Long,
) {
    internal val http = http
    internal val library = Library(files, http, USER_AGENT, background, now)
    private val backup = Backup(cipher)
    private val writing = Mutex()
    private var loading: Job? = null
    private var guideJob: Job? = null
    private val vodJobs = HashMap<VodKind, Job>()

    val subtitleService = OnlineSubtitles(
        subtitleKey.ifEmpty { null }?.let { OpenSubtitles(http, it, "ELMIPTV v$APP_VERSION") }, KeptSubtitles(files, background), SubtitleAccount(files),
    )

    var data by mutableStateOf(load())
        private set
    private var content by mutableStateOf(Content(emptyList()))
    var index by mutableStateOf(Index.empty<Channel>())
        private set
    private var loadedGuide by mutableStateOf(LoadedGuide.EMPTY)
    val guide: Guide get() = loadedGuide.guide

    /** The guide's own channels, id → name, for matching one by hand. */
    val guideSources: Map<String, String> get() = loadedGuide.sources
    val problems = Problems(files, now)

    /** Films and series; missing until their screen asks for them. */
    val vod = mutableStateMapOf<VodKind, Index<VodItem>>()
    val vodProblem = mutableStateMapOf<VodKind, String>()
    private val vodItems = HashMap<VodKind, List<VodItem>>()

    /** What is being done right now, for the progress line. */
    var busy by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    var watching by mutableStateOf<Watching?>(null)
        private set
    var subtitles by mutableStateOf<FilmSubtitles?>(null)
        private set
    var recording by mutableStateOf(false)
        private set

    /** How long and how large the running recording is. */
    var recordedMs by mutableStateOf(0L)
        private set
    var recordedBytes by mutableStateOf(0L)
        private set
    var recordings by mutableStateOf(emptyList<RecordingFile>())
        private set

    val playback = Playback(engine, scope)
    val guard = Guard(scope, now, { data.settings.idleHours * 3_600_000L }) {
        stopWatching()
        closeMulti()
    }

    /** The PIN was entered (or there is none), so locked things may be shown. */
    var unlocked by mutableStateOf(!Pin.isSet(data.settings))
        internal set

    /** Something waits for the PIN and is done when it is entered. */
    var pinRequest by mutableStateOf<(() -> Unit)?>(null)
    var choosingProfile by mutableStateOf(data.settings.askProfileOnStart && data.profiles.isNotEmpty())
        internal set

    /** A newer version, unless it was put off. */
    var newVersion by mutableStateOf<String?>(null)
        internal set
    var multi by mutableStateOf<MultiView?>(null)
        internal set
    internal val players = HashMap<Int, PanePlayer>()

    val profile: Profile get() = data.profile

    internal fun categoriesOf(scope: String): List<String> = when (scope) {
        Scopes.MOVIE -> vodItems[VodKind.MOVIE].orEmpty().map { it.category }
        Scopes.SERIES -> vodItems[VodKind.SERIES].orEmpty().map { it.category }
        else -> content.live.map { it.group }
    }

    /** Of the stream on the screen. */
    internal val address: String? get() = playback.address

    /** What belongs to the active profile. */
    internal val me: Personal get() = data.personal(profile.id)

    internal fun updateMe(change: (Personal) -> Personal) {
        val id = profile.id
        update { it.withPersonal(id, change(it.personal(id))) }
    }

    val playlist: SavedPlaylist? get() = data.playlists.firstOrNull { it.id == data.settings.activePlaylistId } ?: data.playlists.firstOrNull()

    init {
        applyLanguage()
        engine.setFill(data.settings.fillScreen)
        engine.setBuffer(bufferMs)
        playback.onPlaying = ::onPlaying
        playback.onEnded = ::onEnded
        playback.onFailed = {
            stopRecording()
            problems.add("Playing failed: ${watching?.let { it::class.simpleName }.orEmpty()} ${watching?.title.orEmpty()}")
        }
        engine.onRecorded = ::onRecorded
        if (data.reminders.any { it.stop < now() }) update { d -> d.copy(reminders = d.reminders.filter { it.stop >= now() }) }
        openPlaylist()
    }

    // Playlists

    /** Downloads a new playlist and keeps it only when that works; returns what went wrong, or null. */
    suspend fun addPlaylist(draft: SavedPlaylist): String? {
        return try {
            val loaded = library.download(draft)
            finish {
                val saved = draft.copy(id = data.nextId())
                library.keep(saved.id, loaded.content)
                val fresh = saved.copy(updatedAt = now(), expiresAt = loaded.expiresAt)
                update { it.copy(playlists = it.playlists + fresh, settings = it.settings.copy(activePlaylistId = fresh.id)) }
                clear()
                show(loaded.content)
                loadGuide(refresh = false)
            }
            null
        } catch (e: PlaylistException) {
            Redact.text(e.message.orEmpty())
        }
    }

    /** Changes a playlist's address or login; as when adding, only when the new one opens. */
    suspend fun editPlaylist(changed: SavedPlaylist): String? {
        return try {
            val loaded = library.download(changed)
            finish {
                library.forget(changed.id)
                library.keep(changed.id, loaded.content)
                val fresh = changed.copy(updatedAt = now(), expiresAt = loaded.expiresAt)
                update { d -> d.copy(playlists = d.playlists.map { if (it.id == fresh.id) fresh else it }) }
                if (fresh.id == playlist?.id) {
                    clear()
                    show(loaded.content)
                    loadGuide(refresh = false)
                }
            }
            null
        } catch (e: PlaylistException) {
            Redact.text(e.message.orEmpty())
        }
    }

    /**
     * Does [work] to its end even when the screen that asked for it goes: the first playlist closes the welcome
     * screen as soon as it is kept, before its channels are shown.
     */
    private suspend fun finish(work: suspend () -> Unit) = scope.async { work() }.await()

    fun selectPlaylist(id: Long) {
        if (id == playlist?.id) return
        update { it.copy(settings = it.settings.copy(activePlaylistId = id)) }
        openPlaylist()
    }

    fun removePlaylist(id: Long) {
        val active = playlist?.id == id
        data.reminders.filter { it.playlistId == id }.forEach { device.forgetReminder(it.id) }
        update { it.without(id) }
        // Work for this list ends first, so it cannot write its files again.
        if (active) openPlaylist()
        scope.launch { library.forget(id) }
    }

    fun setGuide(id: Long, address: String, shiftMinutes: Int) {
        // A guide from another address must not stay on the screen as if it were the new one.
        if (id == playlist?.id && playlist?.guideUrl != address.trim()) loadedGuide = LoadedGuide.EMPTY
        update { d -> d.copy(playlists = d.playlists.map { if (it.id == id) it.copy(guideUrl = address.trim(), guideShiftMinutes = shiftMinutes) else it }) }
        if (id == playlist?.id) loadGuide(refresh = true)
    }

    /** Adds a camera to the camera list, which is made with the first one; returns what is wrong with the address, or null. */
    fun addCamera(name: String, url: String): String? {
        Cameras.problem(url)?.let { return it }
        val list = data.playlists.firstOrNull { it.isCameras }
        val id = list?.id ?: data.nextId()
        val text = Cameras.toText(Cameras.add(cameras(), name, url))
        update { d ->
            val lists = if (list == null) d.playlists + SavedPlaylist(id, Cameras.group(), SavedPlaylist.TYPE_CAMERAS, url = text)
            else d.playlists.map { if (it.id == id) it.copy(url = text) else it }
            d.copy(playlists = lists, settings = d.settings.copy(activePlaylistId = id))
        }
        openPlaylist()
        return null
    }

    fun cameras(): List<Camera> = data.playlists.firstOrNull { it.isCameras }?.let { Cameras.fromText(it.url) }.orEmpty()

    fun removeCamera(camera: Camera) {
        val list = data.playlists.firstOrNull { it.isCameras } ?: return
        val left = cameras() - camera
        if (left.isEmpty()) return removePlaylist(list.id)
        update { d -> d.copy(playlists = d.playlists.map { if (it.id == list.id) it.copy(url = Cameras.toText(left)) else it }) }
        if (playlist?.id == list.id) openPlaylist()
    }

    /** Ends the work for the list that was open and takes it off the screen. */
    private fun clear() {
        loading?.cancel()
        guideJob?.cancel()
        vodJobs.values.forEach { it.cancel() }
        vod.clear()
        vodItems.clear()
        vodProblem.clear()
        busy = null
        content = Content(emptyList())
        arranged++
        index = Index.empty()
        loadedGuide = LoadedGuide.EMPTY
    }

    /** Shows the kept list at once and downloads a new one when it is old. */
    private fun openPlaylist() {
        clear()
        val p = playlist ?: return
        loading = scope.launch {
            if (p.isCameras) {
                runCatching { show(library.download(p).content) }
                return@launch
            }
            busy = tx("Kanallar açılıyor…", "Opening the channels…")
            val kept = library.kept(p)
            if (kept != null) show(kept)
            busy = null
            if (kept == null || isOld(p)) download(p) else loadGuide(refresh = false)
        }
    }

    private fun isOld(p: SavedPlaylist): Boolean = data.settings.autoRefreshHours.let { it > 0 && now() - p.updatedAt > it * 3_600_000L }

    fun refresh() {
        val p = playlist ?: return
        if (p.isCameras) return
        loading?.cancel()
        loading = scope.launch { download(p, all = true) }
    }

    private suspend fun download(p: SavedPlaylist, all: Boolean = false) {
        busy = tx("Liste güncelleniyor…", "Updating the playlist…")
        try {
            val loaded = library.download(p)
            library.keep(p.id, loaded.content)
            update { d -> d.copy(playlists = d.playlists.map { if (it.id == p.id) it.copy(updatedAt = now(), expiresAt = loaded.expiresAt) else it }) }
            show(loaded.content)
            // Films that were opened are asked for again; the others when they are opened.
            vod.keys.toList().forEach { loadVod(it, refresh = true) }
        } catch (e: PlaylistException) {
            tell(e)
        }
        busy = null
        loadGuide(refresh = all)
    }

    private fun tell(e: PlaylistException) {
        message = Redact.text(e.message.orEmpty())
        problems.add(e.message.orEmpty())
    }

    private suspend fun show(next: Content) {
        content = next
        arrange()
    }

    /** Counts the arrangements: only the newest is shown. */
    private var arranged = 0

    /** Puts the lists together again, after their content or what may be seen has changed. */
    private suspend fun arrange() {
        val mine = ++arranged
        val d = data
        val id = playlist?.id ?: return
        val live = content.live
        val items = vodItems.toMap()
        val open = unlocked
        val (channels, films) = withContext(background) {
            Index.channels(live, Rules(d, id, Scopes.LIVE, open), d.settings.channelOrder, d.settings.groupOrder) to items.mapValues { (kind, list) -> arrangeVod(d, id, kind, list, open) }
        }
        if (mine != arranged) return
        index = channels
        vod.putAll(films)
        if (live.isNotEmpty()) onReady()
    }

    private fun arrangeVod(d: MobileData, id: Long, kind: VodKind, list: List<VodItem>, open: Boolean) = Index.vod(list, Rules(d, id, Scopes.of(kind), open), d.settings.vodOrder)

    /** [hide]: what is on the screen may not be seen any longer, not even for a moment. */
    internal fun rearrange(hide: Boolean = false) {
        if (hide) {
            index = Index.empty()
            vod.clear()
        }
        scope.launch { arrange() }
    }

    /** What to open as soon as the channels are there. */
    internal var waiting: Long? = null
    private var starting = true

    private fun onReady() {
        if (choosingProfile) return
        val reminder = waiting
        waiting = null
        val first = starting
        starting = false
        if (reminder != null) openReminder(reminder)
        else if (first && data.settings.resumeLastChannel && watching == null) recent().firstOrNull()?.let { watch(it, index.all) }
    }

    /** After the profile was chosen at the start. */
    internal fun ready() {
        if (index.all.isNotEmpty()) onReady()
    }

    /** Searches the lists and the guide away from the screen's thread; [block] calls what it is given to stop early. */
    suspend fun <R> search(block: (check: () -> Unit) -> R): R = withContext(background) {
        val context = coroutineContext
        block { context.ensureActive() }
    }

    internal fun loadGuide(refresh: Boolean) {
        val p = playlist ?: return
        if (p.isCameras) return
        val c = content
        guideJob?.cancel()
        guideJob = scope.launch {
            try {
                loadedGuide = library.guide(p, c, refresh, data.guideLinks[p.id].orEmpty())
            } catch (e: PlaylistException) {
                // Many providers have no guide; only an asked-for one is worth a message.
                if (refresh) tell(e)
            }
        }
    }

    // Films and series

    fun loadVod(kind: VodKind, refresh: Boolean = false) {
        val p = playlist ?: return
        if (p.isCameras || (!refresh && (kind in vod || vodJobs[kind]?.isActive == true))) return
        vodProblem.remove(kind)
        vodJobs[kind]?.cancel()
        // Waits for the playlist itself: an M3U list holds its own films.
        val before = loading
        vodJobs[kind] = scope.launch {
            if (!refresh) before?.join()
            try {
                val items = library.vod(p, content, kind, refresh)
                vodItems[kind] = items
                arrange()
            } catch (e: PlaylistException) {
                vodProblem[kind] = Redact.text(e.message.orEmpty())
                problems.add(e.message.orEmpty())
            }
        }
    }

    /** Null when the server has nothing to tell; the film still plays. */
    suspend fun movieInfo(item: VodItem): MovieInfo? = try {
        playlist?.let { library.movieInfo(it, item) }
    } catch (_: PlaylistException) {
        null
    }

    /** @throws PlaylistException when the episodes could not be read */
    suspend fun seriesInfo(item: VodItem): SeriesInfo? = playlist?.let { library.seriesInfo(it, content, item) }

    private fun VodItem.watchItem() = WatchItem(if (kind == VodKind.MOVIE) "movie" else "series", providerId)

    fun isKept(item: VodItem): Boolean = item.watchItem() in me.watchlist[playlist?.id].orEmpty()

    fun toggleKept(item: VodItem) {
        val id = playlist?.id ?: return
        val w = item.watchItem()
        updateMe {
            val old = it.watchlist[id].orEmpty()
            it.copy(watchlist = it.watchlist + (id to if (w in old) old - w else listOf(w) + old))
        }
    }

    /** Watch later, of one kind. */
    fun kept(kind: VodKind): List<VodItem> {
        val name = if (kind == VodKind.MOVIE) "movie" else "series"
        return vod[kind]?.find(me.watchlist[playlist?.id].orEmpty().filter { it.kind == name }.map { it.providerId }).orEmpty()
    }

    /** Begun and not finished, without what this profile may not see now. */
    fun begun(kind: VodKind): List<Progress> {
        val id = playlist?.id ?: return emptyList()
        val begun = me.progress[id].orEmpty().filter { it.item.kind == kind }
        if (begun.isEmpty()) return begun
        val rules = Rules(data, id, Scopes.of(kind), unlocked)
        return begun.filter { rules.shows(it.item.category) && !rules.locked(it.item.category) }
    }

    fun progressOf(item: VodItem, episode: Episode?): Progress? = me.progress[playlist?.id].orEmpty().firstOrNull { it.item.same(item) && it.episode?.id == episode?.id }

    private fun VodItem.same(other: VodItem) = kind == other.kind && providerId == other.providerId

    fun forgetProgress(p: Progress) {
        val id = playlist?.id ?: return
        updateMe { it.copy(progress = it.progress + (id to it.progress[id].orEmpty() - p)) }
    }

    // Favorites and recently watched

    fun favorites(): List<Channel> = index.find(me.favorites[playlist?.id].orEmpty())
    fun recent(): List<Channel> = index.find(me.recent[playlist?.id].orEmpty())
    fun isFavorite(channel: Channel): Boolean = channel.streamUrl in me.favorites[playlist?.id].orEmpty()

    fun toggleFavorite(channel: Channel) {
        val id = playlist?.id ?: return
        updateMe {
            val old = it.favorites[id].orEmpty()
            it.copy(favorites = it.favorites + (id to if (channel.streamUrl in old) old - channel.streamUrl else old + channel.streamUrl))
        }
    }

    // Watching

    /** The channel watched before the one on screen. */
    var previous by mutableStateOf<Watching.Live?>(null)
        private set

    fun watch(channel: Channel, list: List<Channel>) {
        closeMulti()
        (watching as? Watching.Live)?.takeIf { it.channel.streamUrl != channel.streamUrl }?.let { previous = it }
        leave()
        watching = Watching.Live(channel, list)
        guard.touch()
        playback.open(channel.streamUrl, userAgent(channel))
        noteRecent(channel)
    }

    internal fun noteRecent(channel: Channel) {
        val id = playlist?.id ?: return
        updateMe { it.copy(recent = it.recent + (id to (listOf(channel.streamUrl) + (it.recent[id].orEmpty() - channel.streamUrl)).take(RECENT_MAX))) }
    }

    /** The next (+1) or previous (−1) channel; goes round at the ends. */
    fun zap(step: Int) {
        val w = watching as? Watching.Live ?: return
        val at = w.list.indexOfFirst { it.streamUrl == w.channel.streamUrl }
        if (at < 0 || w.list.size < 2) return
        watch(w.list[(at + step).mod(w.list.size)], w.list)
    }

    fun canReplay(channel: Channel, programme: EpgProgramme): Boolean =
        programme.stop <= now() && Catchup.isAvailable(channel.catchupDays, channel.catchupType, programme.start, now())

    /** The programme on air, when the channel's archive has its beginning. */
    fun fromStart(channel: Channel): EpgProgramme? =
        guide.now(channel.streamUrl, now())?.takeIf { Catchup.isAvailable(channel.catchupDays, channel.catchupType, it.start, now()) }

    private var pausedAt = 0L

    /** A live channel goes on at the live moment; after a longer pause from its archive, when it has one. */
    fun togglePause() {
        val live = watching as? Watching.Live
        val state = playback.state
        if (live != null && state == Playback.State.PLAYING) pausedAt = now()
        if (live != null && state == Playback.State.PAUSED && pausedAt > 0 && now() - pausedAt > ARCHIVE_AFTER_MS) {
            val from = pausedAt
            pausedAt = 0
            if (Catchup.isAvailable(live.channel.catchupDays, live.channel.catchupType, from, now())) {
                val on = guide.now(live.channel.streamUrl, from)
                return watchArchive(live.channel, EpgProgramme(on?.channelKey.orEmpty(), from, maxOf(on?.stop ?: 0, now() + 3_600_000L), on?.title ?: live.channel.name, null))
            }
        }
        playback.togglePause()
    }

    fun watchArchive(channel: Channel, programme: EpgProgramme) {
        val url = Catchup.archiveUrl(channel.streamUrl, channel.catchupType, channel.catchupSource, programme.start, programme.stop, now(), content.timezone)
        if (url == null) {
            message = tx("Bu kanalın arşivi açılamıyor.", "This channel's archive cannot be opened.")
            return
        }
        leave()
        watching = Watching.Archive(channel, programme)
        guard.touch()
        playback.open(url, userAgent(channel), film = true, length = programme.stop - programme.start)
    }

    /** Goes on where it was left, unless [fromStart]. */
    fun watchFilm(film: Watching.Film, fromStart: Boolean = false) {
        val p = playlist ?: return
        leave()
        watching = film
        guard.touch()
        val name = SubtitleQuery.parse(film.item.name)
        val query = if (film.episode == null) name.copy(year = name.year ?: film.item.year?.take(4)?.toIntOrNull(), tmdbId = film.tmdbId)
        else name.copy(year = null, season = film.episode.season, episode = film.episode.number, tmdbId = film.tmdbId)
        val key = "${p.id}|${film.item.kind}|${film.item.providerId}|${film.episode?.id.orEmpty()}"
        subtitles = FilmSubtitles(subtitleService, engine, key, query, data.settings.subtitleLanguage, scope, background)
        val start = if (fromStart) 0 else progressOf(film.item, film.episode)?.position ?: 0
        playback.open(library.vodUrl(p, film.item, film.episode), p.userAgent?.ifBlank { null } ?: USER_AGENT, film = true, startMs = start)
        saving = scope.launch {
            while (true) {
                delay(SAVE_EVERY_MS)
                saveProgress()
            }
        }
    }

    fun nextEpisode(): Watching.Film? {
        val film = watching as? Watching.Film ?: return null
        val next = film.following.firstOrNull() ?: return null
        return film.copy(episode = next, following = film.following.drop(1))
    }

    fun watchRecording(file: RecordingFile) {
        leave()
        watching = Watching.Recording(file)
        guard.touch()
        playback.open(file.url, USER_AGENT, film = true)
    }

    fun stopWatching() {
        leave()
        guard.end()
        watching = null
        playback.close()
    }

    fun background() {
        saveProgress()
        stopRecording()
        playback.background()
        players.values.forEach { it.playback.background() }
        leftAt = now()
    }

    private var leftAt = 0L

    fun foreground() {
        // Whoever takes the phone later has to know the PIN again.
        if (leftAt > 0 && now() - leftAt > LOCK_AFTER_MS) lockNow()
        playback.foreground()
        players.values.forEach { it.playback.foreground() }
        if (watching == null && multi == null) refreshIfOld()
        checkVersion()
    }

    private fun refreshIfOld() {
        val p = playlist?.takeUnless { it.isCameras } ?: return
        if (loading?.isActive != true && isOld(p)) loading = scope.launch { download(p) }
    }

    private var saving: Job? = null

    /** Ends what belongs to the stream on screen, before another one or none. */
    private fun leave() {
        saveProgress()
        stopRecording()
        saving?.cancel()
        subtitles?.close()
        subtitles = null
        cancelNext()
        pausedAt = 0
        if (speed != 1f) {
            speed = 1f
            engine.setRate(1f)
        }
    }

    /** Films, archive and recordings only. */
    var speed by mutableStateOf(1f)
        private set

    fun changeSpeed(rate: Float) {
        speed = rate
        engine.setRate(rate)
    }

    fun setAudioDelay(ms: Int) {
        setSettings { it.copy(audioDelayMs = ms.coerceIn(-AUDIO_DELAY_MAX_MS, AUDIO_DELAY_MAX_MS)) }
        engine.setAudioDelay(data.settings.audioDelayMs)
    }

    private fun onPlaying() {
        subtitles?.onPlaying()
        // VLC forgets both with every stream.
        if (speed != 1f) engine.setRate(speed)
        if (data.settings.audioDelayMs != 0) engine.setAudioDelay(data.settings.audioDelayMs)
        // The stream was opened again: the recording goes on in a new file.
        if (recording) record()
    }

    private fun onEnded() {
        saveProgress()
        val next = nextEpisode() ?: return
        countdown = scope.launch {
            upNext = next
            for (seconds in NEXT_AFTER_S downTo 1) {
                upNextIn = seconds
                delay(1_000)
            }
            watchFilm(next, fromStart = true)
        }
    }

    private var countdown: Job? = null

    /** The episode that starts by itself in [upNextIn] seconds. */
    var upNext by mutableStateOf<Watching.Film?>(null)
        private set
    var upNextIn by mutableStateOf(0)
        private set

    fun cancelNext() {
        countdown?.cancel()
        upNext = null
    }

    private fun saveProgress() {
        val film = watching as? Watching.Film ?: return
        val id = playlist?.id ?: return
        val position = playback.position
        val duration = playback.duration
        val what = Resume.of(position, duration, ended = playback.finished)
        val old = me.progress[id].orEmpty()
        val entry = old.firstOrNull { it.item.same(film.item) && it.episode?.id == film.episode?.id }
        if (what == Resume.IGNORE || (what == Resume.KEEP && entry?.position == position) || (what == Resume.FORGET && entry == null)) return
        // One entry per series: the episode watched last.
        val others = old.filterNot { it.item.same(film.item) }
        val next = if (what == Resume.FORGET) others else (listOf(Progress(film.item, film.episode, position, duration)) + others).take(PROGRESS_MAX)
        updateMe { it.copy(progress = it.progress + (id to next)) }
    }

    internal fun userAgent(channel: Channel): String = channel.userAgent ?: playlist?.userAgent?.ifBlank { null } ?: USER_AGENT

    // Recording: only while the channel is watched, because iOS stops apps in the background

    val canRecord: Boolean get() = RECORDING && (watching as? Watching.Live)?.let { StreamUrls.isHttp(it.channel.streamUrl) } == true

    fun toggleRecording() {
        if (recording) return stopRecording()
        if (!canRecord || playback.state != Playback.State.PLAYING) return
        recording = true
        recordedMs = 0
        recordedBytes = 0
        earlierBytes = 0
        val began = now()
        record()
        recordingClock = scope.launch {
            var silentMs = 0L
            while (true) {
                delay(1_000)
                recordedMs = now() - began
                // During a break there is nothing to write.
                if (playback.state != Playback.State.PLAYING) continue
                val written = engine.recordedBytes()
                recordedBytes = earlierBytes + written
                silentMs = if (written > 0) 0 else silentMs + 1_000
                if (silentMs >= RECORDING_SILENT_MS) stopRecording()
            }
        }
    }

    private var recordingClock: Job? = null

    /** Files whose end has not been reported yet, and those of this recording that were kept. */
    private var openParts = 0
    private var keptParts = 0
    private var earlierBytes = 0L

    private fun record() {
        val live = watching as? Watching.Live ?: return
        val t = dateParts(now())
        val stamp = listOf(t.year, t.month, t.day).joinToString("-") { two(it) } + " " + listOf(t.hour, t.minute, t.second).joinToString(".") { two(it) }
        val name = live.channel.name.map { if (it.isLetterOrDigit() || it in " -+()") it else '_' }.joinToString("").trim().take(60)
        earlierBytes = recordedBytes
        if (engine.startRecording("$name $stamp")) openParts++ else stopRecording()
    }

    private fun stopRecording() {
        if (!recording) return
        recording = false
        recordingClock?.cancel()
        engine.stopRecording()
        reportRecording()
    }

    private fun onRecorded(kept: Boolean) {
        openParts--
        if (kept) keptParts++
        reportRecording()
    }

    /** Says "saved" only when a file is really there. */
    private fun reportRecording() {
        if (recording || openParts > 0) return
        message = if (keptParts > 0) tx("Kayıt kaydedildi: Ayarlar → Kayıtlar.", "Recording saved: Settings → Recordings.")
        else tx("Kayıt yapılamadı: dosyaya hiçbir şey yazılmadı.", "Nothing was recorded: no file was written.")
        keptParts = 0
    }

    fun readRecordings() {
        recordings = device.recordings().sortedByDescending { it.name.takeLast(STAMP_LENGTH) }
    }

    fun deleteRecording(file: RecordingFile) {
        device.deleteRecording(file.name)
        readRecordings()
    }

    // Backup

    /** Offers the backup file; an empty [password] leaves it readable. */
    suspend fun saveBackup(password: String) {
        val snapshot = data
        try {
            val text = withContext(background) { backup.build(snapshot, now(), password) }
            val t = dateParts(now())
            device.shareText("elm-iptv-${t.year}-${two(t.month)}-${two(t.day)}.json", text)
        } catch (e: PlaylistException) {
            message = e.message
        }
    }

    /** @throws BackupPasswordNeeded when the file asks for a password and [password] is empty */
    suspend fun restoreBackup(text: String, password: String) {
        try {
            val before = data
            val restored = withContext(background) { backup.restore(text, before, password) }
            update { restored.data }
            applyLanguage()
            unlocked = !Pin.isSet(data.settings)
            engine.setBuffer(bufferMs)
            if (before.playlists.isEmpty()) openPlaylist() else {
                rearrange(hide = true)
                loadGuide(refresh = false)
            }
            message = tx("Yedek yüklendi. Eklenen liste: ${restored.added}.", "Backup restored. Playlists added: ${restored.added}.")
        } catch (e: PlaylistException) {
            message = e.message
        }
    }

    // Settings

    fun setLanguage(code: String) {
        update { it.copy(settings = it.settings.copy(language = code)) }
        applyLanguage()
    }

    /** Changes that show at once by themselves; what changes the lists is in Organize.kt. */
    fun setSettings(change: (MobileSettings) -> MobileSettings) {
        update { it.copy(settings = change(it.settings)) }
        engine.setBuffer(bufferMs)
    }

    fun setSubtitleLanguage(code: String) = setSettings { it.copy(subtitleLanguage = code) }

    fun setFillScreen(fill: Boolean) {
        setSettings { it.copy(fillScreen = fill) }
        engine.setFill(fill)
    }

    internal val bufferMs: Int get() = when (data.settings.bufferSize) { 0 -> 600; 2 -> 5_000; else -> 1_500 }

    private fun applyLanguage() = Lang.apply(
        when (data.settings.language) {
            "tr" -> Lang.Choice.TURKISH
            "en" -> Lang.Choice.ENGLISH
            else -> Lang.Choice.SYSTEM
        },
    )

    private fun load(): MobileData {
        val text = files.read(DATA_FILE) ?: return MobileData()
        return runCatching { json.decodeFromString(MobileData.serializer(), text) }.getOrElse {
            // A damaged file is kept beside the new one instead of being lost.
            runCatching { files.write("broken-$DATA_FILE", text) }
            MobileData()
        }
    }

    internal fun update(change: (MobileData) -> MobileData) {
        data = change(data)
        scope.launch(background) {
            // The newest state each time, so a slow write can never put back an older one.
            writing.withLock {
                runCatching { files.write(DATA_FILE, json.encodeToString(MobileData.serializer(), data)) }
                    .onFailure { scope.launch { message = tx("Kaydedilemedi. Telefonda yer kalmamış olabilir.", "Could not save. The phone may be full.") } }
            }
        }
    }

    companion object {
        /** What the player sends too: some providers refuse names they do not know. */
        const val USER_AGENT = "VLC/3.0.21 LibVLC/3.0.21"
        const val DATA_FILE = "elm-iptv.json"
        const val RECENT_MAX = 30
        const val AUDIO_DELAY_MAX_MS = 500
        val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
        const val NEXT_AFTER_S = 10

        /** A shorter pause goes on at the live moment. */
        private const val ARCHIVE_AFTER_MS = 20_000L
        internal const val LOCK_AFTER_MS = 5 * 60_000L

        /** Off in an App Store build: Apple does not allow saving streams without the owner's permission. */
        const val RECORDING = !APP_STORE
        private const val PROGRESS_MAX = 50
        private const val SAVE_EVERY_MS = 10_000L

        /** A recording that has written nothing after this time has failed. */
        private const val RECORDING_SILENT_MS = 10_000L

        /** "2026-12-30 21.05.00.ts" at the end of a recording's name. */
        private const val STAMP_LENGTH = 22

        internal fun two(n: Int) = n.toString().padStart(2, '0')
    }
}
