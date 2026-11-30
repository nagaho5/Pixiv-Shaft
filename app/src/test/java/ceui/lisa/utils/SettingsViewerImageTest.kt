package ceui.lisa.utils

import ceui.lisa.activities.Shaft
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 35], application = SettingsViewerImageTest.TestApplication::class)
class SettingsViewerImageTest {
    class TestApplication : Shaft() {
        override fun onCreate() = Unit
    }

    @Test
    fun `viewer image defaults match fork preferences`() {
        val settings = Settings()
        assertEquals(Settings.VIEWER_IMAGE_DISPLAY_FIT, settings.getViewerImageDisplayMode())
        assertEquals(10, settings.getViewerImagePreloadAhead())
        assertEquals(5, settings.getViewerImagePreloadConcurrency())
    }

    @Test
    fun `viewer image ranges clamp at public boundaries`() {
        val settings = Settings()

        settings.setViewerImagePreloadAhead(-3)
        assertEquals(Settings.VIEWER_IMAGE_PRELOAD_AHEAD_MIN, settings.getViewerImagePreloadAhead())
        settings.setViewerImagePreloadAhead(999)
        assertEquals(Settings.VIEWER_IMAGE_PRELOAD_AHEAD_MAX, settings.getViewerImagePreloadAhead())

        settings.setViewerImagePreloadConcurrency(-3)
        assertEquals(Settings.VIEWER_IMAGE_PRELOAD_CONCURRENCY_MIN, settings.getViewerImagePreloadConcurrency())
        settings.setViewerImagePreloadConcurrency(999)
        assertEquals(Settings.VIEWER_IMAGE_PRELOAD_CONCURRENCY_MAX, settings.getViewerImagePreloadConcurrency())
    }

    @Test
    fun `viewer display mode constants match dialog order`() {
        assertEquals(0, Settings.VIEWER_IMAGE_DISPLAY_FIT)
        assertEquals(1, Settings.VIEWER_IMAGE_DISPLAY_LONG_READ)
    }
}
