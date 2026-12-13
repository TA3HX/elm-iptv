package io.github.ta3hrj.elm.player

import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CameraErrorsTest {
    private fun rtspError(message: String) = PlaybackException(
        "Source error",
        java.io.IOException(message, RtspMediaSource.RtspPlaybackException(message)),
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
    )

    @Test
    fun readsTheStatusOfARefusedRtspRequest() {
        assertEquals(401, rtspStatusIn("OPTIONS 401"))
        assertEquals(404, rtspStatusIn("DESCRIBE 404"))
        assertNull(rtspStatusIn("Connection reset"))
        assertNull(rtspStatusIn(null))
    }

    @Test
    fun aRefusedCameraLoginIsNotANetworkProblemAndIsNotRetried() {
        val error = rtspError("OPTIONS 401")
        assertEquals(401, rtspStatus(error))
        assertTrue(cameraRefused(error))
        assertFalse(isNetworkProblem(error))
        assertTrue(cameraProblem(401).contains("401"))
    }

    @Test
    fun aCameraServerErrorIsStillRetried() {
        val error = rtspError("PLAY 503")
        assertFalse(cameraRefused(error))
        assertTrue(isNetworkProblem(error))
    }
}
