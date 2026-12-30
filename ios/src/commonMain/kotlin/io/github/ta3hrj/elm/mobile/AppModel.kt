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
    private val scope: CoroutineScope,
    private val background: CoroutineDispatcher = Dispatchers.Default,
    subtitleKey: String = "",
    val now: () -> Long,
) {
    private val library = Library(files, http, USER_AGENT, background, now)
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
    var guide by mutableStateOf(Guide.EMPTY)
        private set

    /** Films and series; missing until their screen asks for them. */
    val vod = mutableStateMapOf<VodKind, Index<VodItem>>()
    val vodProblem = mutableStateMapOf<VodKind, String>()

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

    val playlist: SavedPlaylist? get() = data.playlists.firstOrNull { it.id == data.settings.activePlaylistId } ?: data.playlists.firstOrNull()

    init {
        applyLanguage()
        engine.setFill(data.settings.fillScreen)
        playback.onPlaying = ::onPlaying
        playback.onEnded = ::onEnded
        playback.onFailed = ::stopRecording
        engine.onRecorded = ::onRecorded
        openPlaylist()
    }

    // Playlists

    /** Downloads a new playlist and keeps it only when that works; returns what went wrong, or null. */
    suspend fun addPlaylist(draft: SavedPlaylist): String? {
        return try {
            val loaded = library.download(draft)
            val saved = draft.copy(id = data.nextId())
            library.keep(saved.id, loaded.content)
            val fresh = saved.copy(updatedAt = now(), expiresAt = loaded.expiresAt)
            update { it.copy(playlists = it.playlists + fresh, settings = it.settings.copy(activePlaylistId = fresh.id)) }
            clear()
            show(loaded.content)
            loadGuide(refresh = false)
            null
        } catch (e: PlaylistException) {
            Redact.text(e.message.orEmpty())
        }
    }

    fun selectPlaylist(id: Long) {
        if (id == playlist?.id) return
        update { it.copy(settings = it.settings.copy(activePlaylistId = id)) }
        openPlaylist()
    }

    fun removePlaylist(id: Long) {
        val active = playlist?.id == id
        update { it.without(id) }
        // Work for this list ends first, so it cannot write its files again.
        if (active) openPlaylist()
        scope.launch { library.forget(id) }
    }

    fun setGuide(id: Long, address: String, shiftMinutes: Int) {
        // A guide from another address must not stay on the screen as if it were the new one.
        if (id == playlist?.id && playlist?.guideUrl != address.trim()) guide = Guide.EMPTY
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
        vodProblem.clear()
        busy = null
        content = Content(emptyList())
        index = Index.empty()
        guide = Guide.EMPTY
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
            if (kept == null || now() - p.updatedAt > REFRESH_AFTER_MS) download(p) else loadGuide(refresh = false)
        }
    }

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
            message = Redact.text(e.message.orEmpty())
        }
        busy = null
        loadGuide(refresh = all)
    }

    private suspend fun show(next: Content) {
        val hideAdult = data.settings.hideAdult
        val made = withContext(background) { Index.channels(next.live, hideAdult) }
        content = next
        index = made
    }

    /** Searches the lists and the guide away from the screen's thread; [block] calls what it is given to stop early. */
    suspend fun <R> search(block: (check: () -> Unit) -> R): R = withContext(background) {
        val context = coroutineContext
        block { context.ensureActive() }
    }

    private fun loadGuide(refresh: Boolean) {
        val p = playlist ?: return
        if (p.isCameras) return
        val c = content
        guideJob?.cancel()
        guideJob = scope.launch {
            try {
                guide = library.guide(p, c, refresh)
            } catch (e: PlaylistException) {
                // Many providers have no guide; only an asked-for one is worth a message.
                if (refresh) message = Redact.text(e.message.orEmpty())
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
                val hideAdult = data.settings.hideAdult
                vod[kind] = withContext(background) { Index.vod(items, hideAdult) }
            } catch (e: PlaylistException) {
                vodProblem[kind] = Redact.text(e.message.orEmpty())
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

    fun isKept(item: VodItem): Boolean = item.watchItem() in data.watchlist[playlist?.id].orEmpty()

    fun toggleKept(item: VodItem) {
        val id = playlist?.id ?: return
        val w = item.watchItem()
        update {
            val old = it.watchlist[id].orEmpty()
            it.copy(watchlist = it.watchlist + (id to if (w in old) old - w else listOf(w) + old))
        }
    }

    /** Watch later, of one kind. */
    fun kept(kind: VodKind): List<VodItem> {
        val name = if (kind == VodKind.MOVIE) "movie" else "series"
        return vod[kind]?.find(data.watchlist[playlist?.id].orEmpty().filter { it.kind == name }.map { it.providerId }).orEmpty()
    }

    fun begun(kind: VodKind): List<Progress> = data.progress[playlist?.id].orEmpty().filter { it.item.kind == kind }

    fun progressOf(item: VodItem, episode: Episode?): Progress? = data.progress[playlist?.id].orEmpty().firstOrNull { it.item.same(item) && it.episode?.id == episode?.id }

    private fun VodItem.same(other: VodItem) = kind == other.kind && providerId == other.providerId

    fun forgetProgress(p: Progress) {
        val id = playlist?.id ?: return
        update { it.copy(progress = it.progress + (id to it.progress[id].orEmpty() - p)) }
    }

    // Favorites and recently watched

    fun favorites(): List<Channel> = index.find(data.favorites[playlist?.id].orEmpty())
    fun recent(): List<Channel> = index.find(data.recent[playlist?.id].orEmpty())
    fun isFavorite(channel: Channel): Boolean = channel.streamUrl in data.favorites[playlist?.id].orEmpty()

    fun toggleFavorite(channel: Channel) {
        val id = playlist?.id ?: return
        update {
            val old = it.favorites[id].orEmpty()
            it.copy(favorites = it.favorites + (id to if (channel.streamUrl in old) old - channel.streamUrl else old + channel.streamUrl))
        }
    }

    // Watching

    fun watch(channel: Channel, list: List<Channel>) {
        leave()
        watching = Watching.Live(channel, list)
        playback.open(channel.streamUrl, userAgent(channel))
        val id = playlist?.id ?: return
        update {
            it.copy(recent = it.recent + (id to (listOf(channel.streamUrl) + (it.recent[id].orEmpty() - channel.streamUrl)).take(RECENT_MAX)))
        }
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

    fun watchArchive(channel: Channel, programme: EpgProgramme) {
        val url = Catchup.archiveUrl(channel.streamUrl, channel.catchupType, channel.catchupSource, programme.start, programme.stop, now(), content.timezone)
        if (url == null) {
            message = tx("Bu kanalın arşivi açılamıyor.", "This channel's archive cannot be opened.")
            return
        }
        leave()
        watching = Watching.Archive(channel, programme)
        playback.open(url, userAgent(channel), film = true, length = programme.stop - programme.start)
    }

    /** Goes on where it was left, unless [fromStart]. */
    fun watchFilm(film: Watching.Film, fromStart: Boolean = false) {
        val p = playlist ?: return
        leave()
        watching = film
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
        playback.open(file.url, USER_AGENT, film = true)
    }

    fun stopWatching() {
        leave()
        watching = null
        playback.close()
    }

    fun background() {
        saveProgress()
        stopRecording()
        playback.background()
    }

    fun foreground() = playback.foreground()

    private var saving: Job? = null

    /** Ends what belongs to the stream on screen, before another one or none. */
    private fun leave() {
        saveProgress()
        stopRecording()
        saving?.cancel()
        subtitles?.close()
        subtitles = null
    }

    private fun onPlaying() {
        subtitles?.onPlaying()
        // The stream was opened again: the recording goes on in a new file.
        if (recording) record()
    }

    private fun onEnded() {
        saveProgress()
        nextEpisode()?.let { watchFilm(it, fromStart = true) }
    }

    private fun saveProgress() {
        val film = watching as? Watching.Film ?: return
        val id = playlist?.id ?: return
        val position = playback.position
        val duration = playback.duration
        val what = Resume.of(position, duration, ended = playback.finished)
        val old = data.progress[id].orEmpty()
        val entry = old.firstOrNull { it.item.same(film.item) && it.episode?.id == film.episode?.id }
        if (what == Resume.IGNORE || (what == Resume.KEEP && entry?.position == position) || (what == Resume.FORGET && entry == null)) return
        // One entry per series: the episode watched last.
        val others = old.filterNot { it.item.same(film.item) }
        val next = if (what == Resume.FORGET) others else (listOf(Progress(film.item, film.episode, position, duration)) + others).take(PROGRESS_MAX)
        update { it.copy(progress = it.progress + (id to next)) }
    }

    private fun userAgent(channel: Channel): String = channel.userAgent ?: playlist?.userAgent?.ifBlank { null } ?: USER_AGENT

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
            if (before.playlists.isEmpty()) openPlaylist()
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

    fun setSubtitleLanguage(code: String) = update { it.copy(settings = it.settings.copy(subtitleLanguage = code)) }

    fun setHideAdult(hide: Boolean) {
        update { it.copy(settings = it.settings.copy(hideAdult = hide)) }
        openPlaylist()
    }

    fun setFillScreen(fill: Boolean) {
        update { it.copy(settings = it.settings.copy(fillScreen = fill)) }
        engine.setFill(fill)
    }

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

    private fun update(change: (MobileData) -> MobileData) {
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
        const val REFRESH_AFTER_MS = 12 * 3_600_000L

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
