package dev.inkweaver.app.paint

import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import dev.inkweaver.app.R
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.SkyLight
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.roundToInt

class PaintedSkyBitmapTest {
    @Test
    fun rotatedPanoramasStoreOnlyOriginalResolutionRows() {
        val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
        val panoramas = mapOf(
            SkyPanorama.DAWN to R.drawable.sky_dawn,
            SkyPanorama.NOON to R.drawable.sky_noon,
            SkyPanorama.DUSK to R.drawable.sky_dusk,
            SkyPanorama.NIGHT to R.drawable.sky_night,
        )
        for ((panorama, id) in panoramas) {
            val source = BitmapFactory.decodeResource(resources, id)
            val toward = panorama.direction(panorama.azimuth - 0.73f)
            val key = SkyKey.of(MoodPalette.of(Mood.DAWN), SkyLight.SUN, toward, panorama)
            val bitmap = checkNotNull(WorldTextures.decodeSky(resources, key))
            try {
                assertEquals(source.width, bitmap.width)
                assertEquals(source.height, bitmap.height)
                val w = source.width
                val shift = Math.floorMod((panorama.offsetU(toward) * w).roundToInt(), w)
                val original = IntArray(w)
                val actual = IntArray(w)
                for (y in listOf(0, source.height / 2, source.height - 1)) {
                    source.getPixels(original, 0, w, 0, y, w, 1)
                    bitmap.getPixels(actual, 0, w, 0, y, w, 1)
                    assertArrayEquals(IntArray(w) { original[Math.floorMod(it - shift, w)] }, actual)
                }
            } finally {
                bitmap.recycle()
                source.recycle()
            }
        }
    }
}
