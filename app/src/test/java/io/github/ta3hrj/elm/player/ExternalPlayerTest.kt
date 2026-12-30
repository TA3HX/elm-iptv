package io.github.ta3hrj.elm.player

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ExternalPlayerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Suppress("DEPRECATION")
    private fun install(name: String, label: String, vararg urls: String) {
        for (url in urls) {
            shadowOf(context.packageManager).addResolveInfoForIntent(
                Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*"),
                ResolveInfo().apply {
                    nonLocalizedLabel = label
                    activityInfo = ActivityInfo().apply {
                        packageName = name
                        this.name = "$name.Player"
                        applicationInfo = ApplicationInfo().apply { packageName = name }
                    }
                },
            )
        }
    }

    @Test
    fun opensOnlyTheChosenPlayer() {
        val url = "http://host/film.mkv"
        install("org.vlc", "VLC", PROBE, url)
        install("com.mx", "MX Player", PROBE, url)
        assertEquals(listOf("MX Player", "VLC"), ExternalPlayer.installed(context).map { it.label })
        val intent = ExternalPlayer.intent(context, url, "Film", "UA", 90_000, "org.vlc")!!
        assertEquals("org.vlc", intent.component!!.packageName)
        assertEquals(90_000, intent.getIntExtra("position", 0))
        // Uninstalled since: the app plays it itself instead of asking.
        assertNull(ExternalPlayer.intent(context, url, "Film", "UA", 0, "gone"))
    }

    private companion object {
        const val PROBE = "http://localhost/video.mp4"
    }
}
