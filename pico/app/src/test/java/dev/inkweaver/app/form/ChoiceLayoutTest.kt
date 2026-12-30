package dev.inkweaver.app.form

import dev.inkweaver.app.content.onPad
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The rock's places each have a pad of their own (IW-569). */
class ChoiceLayoutTest {
    private fun length(v: SignV) = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)

    @Test
    fun aPadStandsOnTheLineFromTheEyeToItsPlace() {
        repeat(500) { seed ->
            val random = Random(seed)
            fun spread(m: Float) = (random.nextFloat() - 0.5f) * 2f * m
            val middle = SignV(spread(2f), 1f + spread(0.3f), spread(2f))
            val eyes = middle + SignV(spread(0.6f), 0.2f + random.nextFloat() * 0.7f, 0.3f + random.nextFloat() * 0.6f)
            val place = middle + SignV(spread(0.12f), spread(0.12f), spread(0.08f))
            fun p(v: SignV) = P3(v.x, v.y, v.z)
            val (right, up) = onPad(p(place), p(middle), p(eyes))!!
            for (nearer in listOf(0f, 0.005f)) {
                val pad = padPoint(middle, eyes, right, up, nearer)
                // How far the pad's middle is off the line from the eye to the place.
                val line = place - eyes
                val to = pad - eyes
                val along = (to.x * line.x + to.y * line.y + to.z * line.z) / (length(line) * length(line))
                val off = length(to - line * along)
                assertTrue("seed $seed: $off m off", off < if (nearer == 0f) 1e-4f else 0.004f)
                if (nearer > 0f) assertTrue("seed $seed", length(eyes - pad) < length(eyes - padPoint(middle, eyes, right, up)))
            }
        }
    }
}
