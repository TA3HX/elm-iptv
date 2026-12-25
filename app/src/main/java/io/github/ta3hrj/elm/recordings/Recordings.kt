package io.github.ta3hrj.elm.recordings

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.StatFs
import io.github.ta3hrj.elm.AppContainer
import io.github.ta3hrj.elm.R
import io.github.ta3hrj.elm.container
import io.github.ta3hrj.elm.core.StreamRecorder
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.data.AppDatabase
import io.github.ta3hrj.elm.data.RecordingDao
import io.github.ta3hrj.elm.data.RecordingEntity
import io.github.ta3hrj.elm.data.RecordingStatus
import io.github.ta3hrj.elm.reminders.Reminders
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Schedules and manages recordings. Each recording is limited to [MAX_MINUTES] minutes and is
 * written by [RecordingService] to the storage volume with the most free space.
 */
class Recordings(private val context: Context, db: AppDatabase) {
    private val dao = db.recordings()
    private val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun observeAll(): Flow<List<RecordingEntity>> = dao.observeAll()

    suspend fun get(id: Long) = dao.get(id)

    /**
     * Schedules a recording; [start] in the past means "now". Returns null with a reason if it cannot.
     */
    suspend fun schedule(
        playlistId: Long,
        channelName: String,
        title: String,
        streamUrl: String,
        userAgent: String,
        start: Long,
        stop: Long,
    ): Pair<RecordingEntity?, String?> {
        val now = System.currentTimeMillis()
        val begin = maxOf(start, now)
        val end = minOf(stop, begin + MAX_MINUTES * 60_000L)
        if (end <= begin) return null to tx("Bu program bitmiş.", "This programme has ended.")
        dao.overlapping(streamUrl, begin, end)?.let { return null to tx("Bu kanal için bu saatlerde zaten bir kayıt var.", "A recording of this channel already covers that time.") }
        val recording = RecordingEntity(
            playlistId = playlistId,
            channelName = channelName,
            title = title,
            streamUrl = streamUrl,
            userAgent = userAgent,
            start = begin,
            stop = end,
            status = RecordingStatus.SCHEDULED,
        )
        val id = dao.insert(recording)
        val saved = recording.copy(id = id)
        if (begin > now + 5_000 || !RecordingService.start(context, id)) setAlarm(saved)
        return saved to null
    }

    /** No scheduled or running recording covers that time on the channel. */
    suspend fun isFree(streamUrl: String, start: Long, stop: Long): Boolean = dao.overlapping(streamUrl, start, stop) == null

    /** Cancels a scheduled recording or stops a running one (the part recorded so far is kept). */
    suspend fun cancel(id: Long) {
        val recording = dao.get(id) ?: return
        when (recording.status) {
            RecordingStatus.SCHEDULED -> {
                alarms.cancel(pendingIntent(id))
                dao.update(recording.copy(status = RecordingStatus.CANCELLED))
            }
            RecordingStatus.RECORDING -> RecordingService.stop(id)
        }
    }

    suspend fun delete(id: Long) {
        val recording = dao.get(id) ?: return
        if (recording.status == RecordingStatus.SCHEDULED) alarms.cancel(pendingIntent(id))
        if (recording.status == RecordingStatus.RECORDING) RecordingService.stop(id)
        recording.filePath?.let { runCatching { File(it).delete() } }
        dao.delete(id)
    }

    /**
     * Puts alarms back after a reboot/update; recordings interrupted by a restart are marked failed. One that
     * should be running already also goes through an alarm: Android 15 does not let a boot receiver start it.
     */
    suspend fun rescheduleAll() {
        val now = System.currentTimeMillis()
        for (recording in dao.active()) {
            when {
                recording.status == RecordingStatus.RECORDING && !RecordingService.isRunning(recording.id) ->
                    // Read again: it may have finished normally since the list was read.
                    dao.get(recording.id)?.takeIf { it.status == RecordingStatus.RECORDING }?.let {
                        dao.update(it.copy(status = if (it.sizeBytes > 0) RecordingStatus.DONE else RecordingStatus.FAILED,
                            error = tx("Kayıt cihaz yeniden başlatılınca kesildi.", "The recording stopped when the device restarted.")))
                    }
                recording.status == RecordingStatus.SCHEDULED && recording.stop <= now ->
                    dao.update(recording.copy(status = RecordingStatus.FAILED, error = tx("Kayıt zamanı cihaz kapalıyken geçti.", "The recording time passed while the device was off.")))
                recording.status == RecordingStatus.SCHEDULED && recording.start <= now ->
                    if (!RecordingService.isRunning(recording.id) && (exactAllowed() || !RecordingService.start(context, recording.id))) {
                        setAlarm(recording.copy(start = now + LATE_START_MS))
                    }
                recording.status == RecordingStatus.SCHEDULED -> setAlarm(recording)
            }
        }
    }

    private fun exactAllowed() = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()

    private fun setAlarm(recording: RecordingEntity) {
        val intent = pendingIntent(recording.id)
        if (exactAllowed()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, recording.start, intent)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, recording.start, intent)
        }
    }

    private fun pendingIntent(id: Long): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_BASE + id.toInt(),
        Intent(context, RecordingAlarmReceiver::class.java).putExtra(EXTRA_ID, id),
        PendingIntent.FLAG_UPDATE_CURRENT or Reminders.immutable(),
    )

    /** Storage folders for recordings (internal and removable/USB), the one with most free space first. */
    fun storageDirs(): List<File> =
        context.getExternalFilesDirs(Environment.DIRECTORY_MOVIES).filterNotNull()
            .map { File(it, "ELM IPTV") }
            .ifEmpty { listOf(File(context.filesDir, "recordings")) }
            .sortedByDescending { freeBytes(it) }

    fun freeBytes(dir: File): Long = runCatching {
        dir.mkdirs()
        StatFs(dir.path).availableBytes
    }.getOrElse { 0L }

    companion object {
        const val MAX_MINUTES = 180
        /** Guide times are rarely exact: start a minute early, stop two minutes late. */
        const val START_MARGIN_MS = 60_000L
        const val END_MARGIN_MS = 2 * 60_000L
        val DURATION_CHOICES = listOf(15, 30, 60, 90, 120, 180)
        const val EXTRA_ID = "recording_id"
        private const val REQUEST_BASE = 1_000_000
        private const val LATE_START_MS = 2_000L
    }
}

class RecordingAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(Recordings.EXTRA_ID, -1)
        if (id >= 0 && !RecordingService.start(context, id)) RecordingService.askToStart(context, id)
    }
}

/** Foreground service that writes running recordings to disk. */
class RecordingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getLongExtra(Recordings.EXTRA_ID, -1) ?: -1
        try {
            goForeground(tx("Kayıt hazırlanıyor…", "Preparing recording…"))
        } catch (e: IllegalStateException) {
            // Android 12+: not allowed at this moment (started from the background, or the daily limit is used up).
            if (id >= 0 && !jobs.containsKey(id)) askToStart(this, id)
            if (jobs.isEmpty()) stopSelf()
            return START_NOT_STICKY
        }
        if (id >= 0) {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(ASK_TAG, id.toInt())
            if (!jobs.containsKey(id)) begin(id)
        }
        if (jobs.isEmpty()) stopSelfSafely()
        return START_NOT_STICKY
    }

    /** Android 15+ allows this kind of service six hours a day in the background; it must stop at once then. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        timedOut += jobs.keys
        cancelled += jobs.keys
        stopSelfSafely()
    }

    private fun begin(id: Long) {
        val container = applicationContext.container
        val dao = container.database.recordings()
        // Registered before it runs, and always taken off the list again, whatever goes wrong in between.
        val job = container.appScope.launch(start = CoroutineStart.LAZY) {
            try {
                write(id, container, dao)
            } finally {
                finish(id)
            }
        }
        jobs[id] = job
        job.start()
    }

    private suspend fun write(id: Long, container: AppContainer, dao: RecordingDao) {
        val recording = dao.get(id)
        if (recording == null || recording.status != RecordingStatus.SCHEDULED) return
        val dir = container.recordings.storageDirs().first().apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date(recording.start))
        val file = File(dir, "${safeName(recording.channelName)}_${safeName(recording.title)}_$stamp.ts")
        var current = recording.copy(status = RecordingStatus.RECORDING, filePath = file.path)
        dao.update(current)
        updateNotification()
        val result = withContext(Dispatchers.IO) {
            try {
                FileOutputStream(file).buffered(256 * 1024).use { out ->
                    var lastSaved = 0L
                    StreamRecorder(container.http).record(
                        url = recording.streamUrl,
                        userAgent = recording.userAgent,
                        out = out,
                        until = recording.stop,
                        isCancelled = { id in cancelled },
                        onProgress = { bytes ->
                            if (bytes - lastSaved > 8 * 1024 * 1024) {
                                lastSaved = bytes
                                current = current.copy(sizeBytes = bytes)
                                // In order: a late update must not turn a finished recording back into a running one.
                                runBlocking { dao.update(current) }
                            }
                        },
                    )
                }
            } catch (e: IOException) {
                // The storage is full or was removed.
                StreamRecorder.Result(file.length(), StreamRecorder.writeFailedMessage())
            } catch (e: IllegalArgumentException) {
                // Not a usable address.
                StreamRecorder.Result(file.length(), e.message)
            }
        }
        val size = file.length()
        dao.update(
            current.copy(
                status = if (size > 0) RecordingStatus.DONE else RecordingStatus.FAILED,
                sizeBytes = size,
                stop = if (id in cancelled) System.currentTimeMillis() else recording.stop,
                error = if (id in timedOut) {
                    tx("Android'in arka plan süresi dolduğu için kayıt durduruldu.", "Stopped: Android's background time limit was reached.")
                } else result.error ?: if (size == 0L) tx("Yayından veri alınamadı.", "No data received from the stream.") else null,
            ),
        )
        if (size == 0L) file.delete()
    }

    private fun finish(id: Long) {
        jobs.remove(id)
        cancelled -= id
        timedOut -= id
        if (jobs.isEmpty()) stopSelfSafely() else updateNotification()
    }

    private fun stopSelfSafely() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
        stopSelf()
    }

    private fun updateNotification() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, notification(tx("Kaydediliyor: ${jobs.size} kayıt", "Recording: ${jobs.size}")))
    }

    private fun goForeground(text: String) {
        val notification = notification(text)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun notification(text: String): Notification =
        builder(this, CHANNEL_ID, NotificationManager.IMPORTANCE_LOW).setContentText(text).setOngoing(true).build()

    private val unsafeChars = Regex("[^\\p{L}\\p{N}._ -]")
    private fun safeName(text: String) = text.replace(unsafeChars, "").trim().take(40).ifEmpty { "recording" }

    companion object {
        private const val CHANNEL_ID = "recordings"
        private const val NOTIFICATION_ID = 4711
        private const val ASK_CHANNEL_ID = "recordings_ask"
        const val ASK_TAG = "recording_ask"
        private val jobs = ConcurrentHashMap<Long, Job>()
        private val cancelled: MutableSet<Long> = Collections.newSetFromMap(ConcurrentHashMap<Long, Boolean>())
        private val timedOut: MutableSet<Long> = Collections.newSetFromMap(ConcurrentHashMap<Long, Boolean>())

        fun isRunning(id: Long) = jobs.containsKey(id)

        /** A recording is being written: previews must not open a second connection that could cost it its stream. */
        fun anyRunning() = jobs.isNotEmpty()

        private fun intent(context: Context, id: Long) =
            Intent(context, RecordingService::class.java).putExtra(Recordings.EXTRA_ID, id)

        /** False when Android does not allow it now (Android 12+: from the background without an exact alarm). */
        fun start(context: Context, id: Long): Boolean = try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent(context, id)) else context.startService(intent(context, id))
            true
        } catch (e: IllegalStateException) {
            false
        }

        /** Ends a running recording; the part written so far is kept. */
        fun stop(id: Long) {
            if (isRunning(id)) cancelled += id
        }

        /** A recording that may not start by itself: tapping the notification starts it, as does opening the app. */
        fun askToStart(context: Context, id: Long) {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or Reminders.immutable()
            val start = if (Build.VERSION.SDK_INT >= 26) {
                PendingIntent.getForegroundService(context, id.toInt(), intent(context, id), flags)
            } else {
                PendingIntent.getService(context, id.toInt(), intent(context, id), flags)
            }
            val notification = builder(context, ASK_CHANNEL_ID, NotificationManager.IMPORTANCE_HIGH)
                .setContentText(tx("Planlı kayıt başlayamadı. Başlatmak için dokunun.", "A planned recording could not start. Tap to start it."))
                .setContentIntent(start)
                .setAutoCancel(true)
                .build()
            (context.getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(ASK_TAG, id.toInt(), notification)
        }

        private fun builder(context: Context, channel: String, importance: Int): Notification.Builder {
            val builder = if (Build.VERSION.SDK_INT >= 26) {
                val name = if (channel == ASK_CHANNEL_ID) tx("Başlayamayan kayıtlar", "Recordings that could not start") else tx("Kayıtlar", "Recordings")
                (context.getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                    .createNotificationChannel(NotificationChannel(channel, name, importance))
                Notification.Builder(context, channel)
            } else {
                @Suppress("DEPRECATION") Notification.Builder(context)
            }
            return builder.setSmallIcon(R.drawable.ic_stat_reminder).setContentTitle("ELM IPTV")
        }
    }
}
