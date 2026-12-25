package io.github.ta3hrj.elm.recordings

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.ta3hrj.elm.data.AppDatabase
import io.github.ta3hrj.elm.data.RecordingEntity
import io.github.ta3hrj.elm.data.RecordingStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager

/** Starting planned recordings where Android limits background work. */
@RunWith(RobolectricTestRunner::class)
class RecordingsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val alarms = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private lateinit var db: AppDatabase

    /** Android 12+ answers like this when the app may not start a foreground service. */
    private val refusing = object : ContextWrapper(app) {
        override fun startForegroundService(service: Intent): ComponentName? = throw IllegalStateException("not allowed")
    }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private fun insert(status: String, start: Long, stop: Long, bytes: Long = 0) = runBlocking {
        db.recordings().insert(
            RecordingEntity(
                playlistId = 1, channelName = "Kanal", title = "Program", streamUrl = "http://h/1.ts", userAgent = "UA",
                start = start, stop = stop, status = status, sizeBytes = bytes,
            ),
        )
    }

    @Test
    fun overdueRecordingGoesThroughAnExactAlarm() = runBlocking {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val now = System.currentTimeMillis()
        insert(RecordingStatus.SCHEDULED, now - 60_000, now + 3_600_000)
        Recordings(app, db).rescheduleAll()
        val alarm = shadowOf(alarms).nextScheduledAlarm
        assertNotNull(alarm)
        assertTrue(alarm!!.triggerAtMs in now..now + 60_000)
        assertNull("not started from here", shadowOf(app).nextStartedService)
    }

    @Test
    fun withoutExactAlarmsItStartsDirectly() = runBlocking {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val now = System.currentTimeMillis()
        val id = insert(RecordingStatus.SCHEDULED, now - 60_000, now + 3_600_000)
        Recordings(app, db).rescheduleAll()
        assertEquals(id, shadowOf(app).nextStartedService.getLongExtra(Recordings.EXTRA_ID, -1))
    }

    @Test
    fun refusedStartKeepsTheRestOfThePlan() = runBlocking {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val now = System.currentTimeMillis()
        insert(RecordingStatus.SCHEDULED, now - 60_000, now + 3_600_000)
        insert(RecordingStatus.SCHEDULED, now + 7_200_000, now + 9_000_000)
        Recordings(refusing, db).rescheduleAll()
        assertEquals(2, shadowOf(alarms).scheduledAlarms.size)
    }

    @Test
    fun refusedAlarmAsksInsteadOfCrashing() {
        RecordingAlarmReceiver().onReceive(refusing, Intent().putExtra(Recordings.EXTRA_ID, 7L))
        val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val asked = shadowOf(manager).getNotification(RecordingService.ASK_TAG, 7)
        assertNotNull(asked)
        val start = shadowOf(asked.contentIntent)
        assertTrue(start.isForegroundService)
        assertEquals(7L, start.savedIntent.getLongExtra(Recordings.EXTRA_ID, -1))
    }

    @Test
    fun interruptedRecordingIsClosed() = runBlocking {
        val now = System.currentTimeMillis()
        val kept = insert(RecordingStatus.RECORDING, now - 60_000, now + 60_000, bytes = 10)
        val empty = insert(RecordingStatus.RECORDING, now - 60_000, now + 60_000)
        Recordings(app, db).rescheduleAll()
        assertEquals(RecordingStatus.DONE, db.recordings().get(kept)!!.status)
        assertEquals(RecordingStatus.FAILED, db.recordings().get(empty)!!.status)
    }
}
