package io.github.ta3hrj.elm.mobile

import platform.Foundation.NSURLIsExcludedFromBackupKey
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitInteropInteractionMode
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import androidx.compose.ui.window.ComposeUIViewController
import io.github.ta3hrj.elm.core.BackupLimits
import io.github.ta3hrj.elm.core.UrlSessionFetcher
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.mobile.ui.App
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfURL
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToURL
import platform.UIKit.UIView
import platform.UIKit.UIViewController

/** For Swift, which sees this module but not the names of the shared one. */
val maxBackupBytes: Int = BackupLimits.MAX_BYTES.toInt()

/** VLC, written in Swift (ios/App/Sources/VlcPlayer.swift). */
interface NativePlayer {
    val view: UIView

    /** Called on the main thread with "playing", "ended" or "failed". */
    var onEvent: ((String) -> Unit)?

    fun open(url: String, userAgent: String, startMs: Long)
    fun close()
    fun setPaused(paused: Boolean)
    fun audioTracks(): List<Track>
    fun subtitleTracks(): List<Track>
    fun selectAudio(id: Int)
    fun selectSubtitle(id: Int)
    fun setFill(fill: Boolean)
    fun setRate(rate: Float)
    fun setAudioDelay(ms: Int)
    fun setMuted(muted: Boolean)
    fun setBuffer(ms: Int)
    fun position(): Long
    fun duration(): Long
    fun seek(ms: Long)
    fun startRecording(name: String): Boolean

    /** Called on the main thread once for every started recording: whether its file was really kept. */
    var onRecorded: ((Boolean) -> Unit)?
    fun recordedBytes(): Long
    fun stopRecording()
}

private class NativeEngine(private val native: NativePlayer) : VideoEngine {
    override var onEvent: (VideoEngine.Event) -> Unit = {}
    override var onRecorded: (Boolean) -> Unit = {}

    init {
        native.onRecorded = { onRecorded(it) }
        native.onEvent = { name ->
            when (name) {
                "playing" -> onEvent(VideoEngine.Event.PLAYING)
                "ended" -> onEvent(VideoEngine.Event.ENDED)
                "failed" -> onEvent(VideoEngine.Event.FAILED)
            }
        }
    }

    override fun open(url: String, userAgent: String, startMs: Long) = native.open(url, userAgent, startMs)
    override fun close() = native.close()
    override fun setPaused(paused: Boolean) = native.setPaused(paused)
    override fun audioTracks(): List<Track> = native.audioTracks()
    override fun subtitleTracks(): List<Track> = native.subtitleTracks()
    override fun selectAudio(id: Int) = native.selectAudio(id)
    override fun selectSubtitle(id: Int) = native.selectSubtitle(id)
    override fun setFill(fill: Boolean) = native.setFill(fill)
    override fun setRate(rate: Float) = native.setRate(rate)
    override fun setAudioDelay(ms: Int) = native.setAudioDelay(ms)
    override fun setMuted(muted: Boolean) = native.setMuted(muted)
    override fun setBuffer(ms: Int) = native.setBuffer(ms)
    override fun position(): Long = native.position()
    override fun duration(): Long = native.duration()
    override fun seek(ms: Long) = native.seek(ms)
    override fun startRecording(name: String): Boolean = native.startRecording(name)
    override fun recordedBytes(): Long = native.recordedBytes()
    override fun stopRecording() = native.stopRecording()

    @Composable
    override fun Surface(modifier: Modifier) {
        UIKitView(
            factory = { native.view },
            modifier = modifier,
            // Touches belong to the controls drawn over the picture.
            properties = UIKitInteropProperties(interactionMode = null, isNativeAccessibilityEnabled = false),
        )
    }
}

/** The app as Swift sees it. [newPlayer] makes the players for several channels at once. */
class ElmApp(player: NativePlayer, newPlayer: () -> NativePlayer, device: Device, cipher: BackupCipher) {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, e -> println("ELM: unexpected error ${e::class.simpleName}") },
    )
    private val model = AppModel(
        AppFiles(), UrlSessionFetcher(), NativeEngine(player), device, cipher, scope,
        subtitleKey = OPENSUBTITLES_KEY, newEngine = { NativeEngine(newPlayer()) }, updateUrl = UPDATE_URL, now = ::nowMillis,
    )

    /** [rotate] is called with true for landscape. */
    fun viewController(rotate: (Boolean) -> Unit): UIViewController = ComposeUIViewController { App(model, rotate) }

    fun background() = model.background()
    fun foreground() = model.foreground()

    /** The notification of a reminder was touched. */
    fun openReminder(id: Long) = model.openReminder(id)
}

private fun nowMillis(): Long = (platform.Foundation.NSDate().timeIntervalSince1970 * 1000).toLong()

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private class AppFiles : Files {
    private val folder: NSURL = NSFileManager.defaultManager
        .URLForDirectory(NSApplicationSupportDirectory, NSUserDomainMask, null, create = true, error = null)
        ?: error("No folder for the app's data")

    private fun file(name: String): NSURL = folder.URLByAppendingPathComponent(name)!!

    override fun read(name: String): String? = NSString.stringWithContentsOfURL(file(name), NSUTF8StringEncoding, null)

    override fun write(name: String, text: String, replaceable: Boolean) {
        @Suppress("CAST_NEVER_SUCCEEDS")
        val ok = (text as NSString).writeToURL(file(name), atomically = true, encoding = NSUTF8StringEncoding, error = null)
        if (!ok) throw okio.IOException(tx("Dosya yazılamadı", "Could not write the file"))
        // Written anew every time, so this has to be said again too.
        if (replaceable) file(name).setResourceValue(true, NSURLIsExcludedFromBackupKey, null)
    }

    override fun delete(name: String) {
        NSFileManager.defaultManager.removeItemAtURL(file(name), null)
    }
}
