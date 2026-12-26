package app.storywire.player

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class CarArtworkProviderTest {
    @Test
    fun completeJacketFitsInsideTheDashboardAboveItsControls() {
        val cover = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        cover.eraseColor(Color.RED)
        val art = playerArtwork(cover)
        // The 410 x 700 card center-crops the art and overlays its bottom quarter.
        val left = (art.width - art.height * 410 / 700) / 2
        assertEquals(Color.TRANSPARENT, art.getPixel(left, art.height / 2))
        assertEquals(Color.TRANSPARENT, art.getPixel(art.width - left - 1, art.height / 2))
        assertEquals(Color.TRANSPARENT, art.getPixel(art.width / 2, art.height * 3 / 4))
        assertEquals(Color.RED, art.getPixel(art.width / 2, art.height / 2))
    }
}
