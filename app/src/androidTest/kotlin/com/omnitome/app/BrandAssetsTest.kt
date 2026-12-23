package com.omnitome.app

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrandAssetsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun Drawable.render(size: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        setBounds(0, 0, size, size)
        draw(Canvas(bitmap))
        return bitmap
    }

    @Test
    fun launcherKeepsBookAndRibbonInsideTheAdaptiveSafeCircle() {
        for (mode in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
            val themed = context.createConfigurationContext(Configuration().apply { uiMode = mode })
            val launcher = requireNotNull(themed.getDrawable(R.mipmap.ic_launcher))
            val background = themed.getColor(R.color.omni_canvas)
            val mark = requireNotNull(themed.getDrawable(R.drawable.omnitome_mark)).render(100)
            assertEquals(0, Color.alpha(mark.getPixel(50, 38)))
            assertEquals(themed.getColor(R.color.omni_ink), mark.getPixel(50, 84))
            assertTrue(mark.getPixel(11, 22) != mark.getPixel(11, 66))
            assertEquals(background, launcher.render(108).getPixel(54, 54))
            if (Build.VERSION.SDK_INT >= 26) {
                val adaptive = launcher as AdaptiveIconDrawable
                checkSafeZone(requireNotNull(adaptive.foreground))
                if (Build.VERSION.SDK_INT >= 33) checkSafeZone(requireNotNull(adaptive.monochrome))
            }
        }
    }

    private fun checkSafeZone(drawable: Drawable) {
        val image = drawable.render(432)
        var ink = 0
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                if (Color.alpha(image.getPixel(x, y)) < 128) continue
                ink++
                val dx = x - 215.5
                val dy = y - 215.5
                if (dx * dx + dy * dy > 132 * 132) {
                    throw AssertionError("Artwork outside the 66 dp safe circle at ($x, $y)")
                }
            }
        }
        assertTrue(ink > 10000)
    }

    @Test
    fun notificationHasATransparentCenterAndVisibleSilhouette() {
        val glyph = requireNotNull(context.getDrawable(com.omnitome.playback.R.drawable.ic_stat_omnitome))
        for (size in listOf(24, 48)) {
            val image = glyph.render(size)
            assertEquals(0, Color.alpha(image.getPixel(0, 0)))
            assertEquals(0, Color.alpha(image.getPixel(size / 2, size / 2)))
            assertTrue(Color.alpha(image.getPixel(size / 2, size / 12)) > 0)
        }
    }
}
