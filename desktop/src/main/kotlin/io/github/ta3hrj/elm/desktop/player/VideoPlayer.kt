package io.github.ta3hrj.elm.desktop.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import uk.co.caprica.vlcj.binding.lib.LibC
import uk.co.caprica.vlcj.binding.support.runtime.RuntimeUtil
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.factory.discovery.strategy.NativeDiscoveryStrategy
import uk.co.caprica.vlcj.player.base.MarqueePosition
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.component.EmbeddedMediaPlayerComponent
import uk.co.caprica.vlcj.player.component.InputEvents
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.io.File
import javax.swing.SwingUtilities

/** A track VLC offers (audio language, subtitle). */
data class Track(val id: Int, val name: String)

/** What the player is doing, for the controls. Written on the Swing thread, read by Compose. */
data class PlayerStatus(
    val playing: Boolean = false,
    val buffering: Float = 0f,
    val timeMs: Long = 0,
    val lengthMs: Long = 0,
    val error: String? = null,
    val volume: Int = 80,
    val muted: Boolean = false,
)

/**
 * Finds VLC on Linux in the library folders and the folders directly in them. vlcj's own search follows folder links
 * without end, so without VLC the app would hang on start instead of saying that VLC is missing.
 */
internal class LinuxVlc(private val folders: List<String> = FOLDERS) : NativeDiscoveryStrategy {
    override fun supported() = true

    override fun discover(): String? {
        val top = folders.map(::File)
        val below = top.asSequence().flatMap { it.listFiles(File::isDirectory).orEmpty().sorted() }
        return (top.asSequence() + below).firstOrNull { has(it, "libvlc.so") && has(it, "libvlccore.so") }?.absolutePath
    }

    private fun has(folder: File, library: String) = folder.list().orEmpty().any { it == library || it.startsWith("$library.") }

    override fun onFound(path: String) = true

    override fun onSetPluginPath(path: String): Boolean {
        val plugins = listOf("$path/plugins", "$path/vlc/plugins").firstOrNull { File(it).exists() } ?: return false
        return LibC.INSTANCE.setenv("VLC_PLUGIN_PATH", plugins, 1) == 0
    }

    private companion object {
        val FOLDERS = listOf("/usr/lib/x86_64-linux-gnu", "/usr/lib64", "/usr/local/lib64", "/usr/lib", "/usr/local/lib")
    }
}

/** VLC on this computer, found once. */
object Vlc {
    /** Whether VLC (libvlc 3) is installed. */
    val installed: Boolean by lazy {
        // VLC speaks UTF-8 (track names); Windows' own code page would garble it.
        if (System.getProperty("jna.encoding") == null) System.setProperty("jna.encoding", "UTF-8")
        runCatching { (if (RuntimeUtil.isNix()) NativeDiscovery(LinuxVlc()) else NativeDiscovery()).discover() }.getOrDefault(false)
    }

    /** VLC takes the look of subtitles only when it starts: a new look makes a new [factory] at the next stream. */
    var subtitleLook: List<String> = emptyList()

    private var made: MediaPlayerFactory? = null
    private var madeWith: List<String>? = null

    /** Null when no VLC is installed. */
    val factory: MediaPlayerFactory?
        get() {
            if (!installed) return null
            if (madeWith != subtitleLook) {
                // An older VLC may not know an option: then without them.
                made = make(subtitleLook) ?: made ?: make(emptyList())
                madeWith = subtitleLook
            }
            return made
        }

    private fun make(look: List<String>) = runCatching { MediaPlayerFactory(listOf("--no-video-title-show", "--quiet") + look) }.getOrNull()

    val version: String? by lazy { runCatching { factory?.application()?.version() }.getOrNull() }
}

/**
 * One VLC player inside a Swing component that Compose shows with SwingPanel. Mouse and keys on the video
 * reach the app (VLC's own handling is off), so the player is controlled the same way everywhere.
 */
class VideoPlayer(
    factory: MediaPlayerFactory,
    private val onAction: (PlayerAction) -> Unit,
    private val onFinished: () -> Unit,
    private val onFailed: () -> Unit,
    /** Any key or mouse use on the video (for "Are you still there?"). */
    private val onInput: () -> Unit = {},
    /** A click on the video. */
    private val onClick: () -> Unit = {},
    /** A number key. */
    private val onDigit: (Int) -> Unit = {},
) {
    /** Applied to every stream when it starts playing (VLC resets them per stream). */
    var audioDelayMs: Int = 0
        set(value) {
            field = value
            runCatching { player.audio().setDelay(value * 1000L) }
        }
    var rate: Float = 1f
        set(value) {
            field = value
            runCatching { player.controls().setRate(value) }
        }
    var pictureMode: PictureMode = PictureMode.FIT
        set(value) {
            field = value
            applyPicture()
        }

    var status by mutableStateOf(PlayerStatus())
        private set

    val component: EmbeddedMediaPlayerComponent = object : EmbeddedMediaPlayerComponent(factory, null, null, InputEvents.DISABLE_NATIVE, null) {
        override fun playing(mediaPlayer: MediaPlayer) = ui {
            status = status.copy(playing = true, error = null, buffering = 100f)
            audioDelayMs = audioDelayMs
            if (rate != 1f) rate = rate
            applyPicture()
        }
        override fun paused(mediaPlayer: MediaPlayer) = ui { status = status.copy(playing = false) }
        override fun stopped(mediaPlayer: MediaPlayer) = ui { status = status.copy(playing = false) }
        override fun buffering(mediaPlayer: MediaPlayer, newCache: Float) = ui { status = status.copy(buffering = newCache) }
        override fun timeChanged(mediaPlayer: MediaPlayer, newTime: Long) = ui { status = status.copy(timeMs = newTime) }
        override fun lengthChanged(mediaPlayer: MediaPlayer, newLength: Long) = ui { status = status.copy(lengthMs = newLength) }
        override fun finished(mediaPlayer: MediaPlayer) = ui { onFinished() }
        override fun error(mediaPlayer: MediaPlayer) = ui {
            status = status.copy(playing = false, error = io.github.ta3hrj.elm.core.tx("Yayın açılamadı.", "The stream could not be opened."))
            onFailed()
        }

        override fun mouseClicked(e: MouseEvent) {
            onInput()
            onClick()
            if (e.clickCount == 2) onAction(PlayerAction.TOGGLE_FULLSCREEN)
        }

        override fun mouseMoved(e: MouseEvent) = onInput()

        override fun mouseWheelMoved(e: MouseWheelEvent) {
            onInput()
            onAction(if (e.wheelRotation < 0) PlayerAction.VOLUME_UP else PlayerAction.VOLUME_DOWN)
        }

        override fun keyPressed(e: KeyEvent) {
            onInput()
            PlayerKeys.digit(e.keyCode)?.let(onDigit) ?: PlayerKeys.action(e.keyCode, e.modifiersEx)?.let(onAction)
        }
    }.also { c ->
        // Fill and stretch follow the window's shape.
        c.addComponentListener(object : java.awt.event.ComponentAdapter() {
            override fun componentResized(e: java.awt.event.ComponentEvent) = applyPicture()
        })
    }

    private fun applyPicture() {
        val w = component.width
        val h = component.height
        runCatching {
            val video = player.video()
            when (pictureMode) {
                PictureMode.FIT -> { video.setCropGeometry(null); video.setAspectRatio(null) }
                PictureMode.FILL -> { video.setAspectRatio(null); if (w > 0 && h > 0) video.setCropGeometry("$w:$h") }
                PictureMode.STRETCH -> { video.setCropGeometry(null); if (w > 0 && h > 0) video.setAspectRatio("$w:$h") }
            }
        }
    }

    /** Writes [text] on the picture for a few seconds; the only place left for it in full screen. */
    fun show(text: String) {
        runCatching {
            player.marquee().run {
                setText(text)
                setPosition(MarqueePosition.TOP_LEFT)
                setLocation(32, 24)
                setSize((component.height / 22).coerceIn(18, 60))
                setTimeout(3_000)
                enable(true)
            }
        }
    }

    fun pause() = player.controls().setPause(true)

    private val player get() = component.mediaPlayer()

    fun play(url: String, options: Array<String>) {
        status = status.copy(error = null, timeMs = 0, lengthMs = 0, buffering = 0f)
        player.media().play(url, *options)
        component.videoSurfaceComponent().requestFocusInWindow()
    }

    fun togglePause() {
        if (player.status().isPlaying) player.controls().setPause(true) else player.controls().play()
    }

    fun stop() = player.controls().stop()

    fun seekBy(deltaMs: Long) {
        if (player.status().isSeekable) player.controls().skipTime(deltaMs)
    }

    fun seekTo(ms: Long) {
        if (player.status().isSeekable) player.controls().setTime(ms.coerceAtLeast(0))
    }

    fun setVolume(volume: Int) {
        val v = volume.coerceIn(0, 150)
        player.audio().setVolume(v)
        status = status.copy(volume = v)
    }

    fun setMuted(muted: Boolean) {
        runCatching { player.audio().setMute(muted) }
        status = status.copy(muted = muted)
    }

    fun toggleMute() {
        val muted = !status.muted
        player.audio().setMute(muted)
        status = status.copy(muted = muted)
    }

    fun audioTracks(): List<Track> = player.audio().trackDescriptions().map { Track(it.id(), it.description()) }
    fun audioTrack(): Int = player.audio().track()
    fun setAudioTrack(id: Int) { player.audio().setTrack(id) }

    fun subtitleTracks(): List<Track> = player.subpictures().trackDescriptions().map { Track(it.id(), it.description()) }
    fun subtitleTrack(): Int = player.subpictures().track()
    fun setSubtitleTrack(id: Int) { player.subpictures().setTrack(id) }

    /** Adds a subtitle file to the running stream; VLC gives it a track of its own a moment later. */
    fun addSubtitleFile(file: java.io.File) { player.subpictures().setSubTitleFile(file) }
    /** Positive shows the lines later. */
    fun setSubtitleDelay(ms: Long) { player.subpictures().setDelay(ms * 1000) }

    /** Pictures per second, 0 when VLC does not know (yet). */
    fun frameRate(): Float = runCatching {
        player.media().info().videoTracks().firstOrNull()?.let { it.frameRate().toFloat() / it.frameRateBase() }
    }.getOrNull()?.takeIf { it.isFinite() } ?: 0f

    fun timeMs(): Long = player.status().time()

    fun release() {
        runCatching { player.controls().stop() }
        component.release()
    }

    private fun ui(block: () -> Unit) = SwingUtilities.invokeLater(block)
}
