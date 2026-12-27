package dev.inkweaver.app.touch

import dev.inkweaver.app.form.ActKind
import dev.inkweaver.app.form.ActRule
import dev.inkweaver.app.form.ActWhen
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.LifeParser
import dev.inkweaver.app.form.Nature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class ThingAirTest {
    private val dt = 1f / 60f
    private val nobody = Float.NaN

    private fun light(heed: Float = 0f) = ThingAir(width = 1.2f, height = 1.8f, bottom = 0f, mass = 2f, heed = heed)
    private fun heavy() = ThingAir(width = 3f, height = 2.5f, bottom = 0f, mass = 4000f)

    /** Walks from [from] to [to] at [speed] metres a second, past the side of the thing at [z]; gives the most tip seen. */
    private fun pass(t: ThingAir, speed: Float, z: Float = 1f, from: Float = -3f, to: Float = 3f): Float {
        var most = 0f
        var x = from
        while (x < to) {
            x += speed * dt
            t.update(dt, x, z)
            most = maxOf(most, hypot(t.pitchDeg, t.rollDeg))
        }
        return most
    }

    private fun stand(t: ThingAir, secs: Float, x: Float, z: Float, each: () -> Unit = {}) {
        repeat((secs / dt).toInt()) { t.update(dt, x, z); each() }
    }

    @Test
    fun `what is light gives way and what is heavy hardly does`() {
        val a = pass(light(), 1.6f)
        val b = pass(heavy(), 1.6f, z = 2f)
        assertTrue("light $a", a > 3f)
        assertEquals(0f, b, 0.01f)
    }

    @Test
    fun `a rush tips it more than a walk and the swing dies out to a real rest`() {
        val walk = pass(light(), 0.7f)
        val t = light()
        val rush = pass(t, 2.2f)
        assertTrue("walk $walk rush $rush", rush > 2f * walk)
        stand(t, 30f, 6f, 1f)
        assertTrue(t.atRest)
        assertEquals(0f, t.pitchDeg, 0f)
        assertEquals(0f, t.rollDeg, 0f)
        assertEquals(0f, hypot(t.x, t.z), 0f)
    }

    @Test
    fun `standing near or creeping does not stir it`() {
        val t = light()
        stand(t, 10f, 0.2f, 0.9f) { assertEquals(0f, hypot(t.pitchDeg, t.rollDeg), 0f) }
        assertEquals(0f, pass(t, 0.25f), 0f)
    }

    @Test
    fun `a very light one is carried a little way and comes back without a jump`() {
        val t = ThingAir(width = 1f, height = 1f, bottom = 0.5f, mass = 0.4f)
        var far = 0f
        var x = -3f
        var last = floatArrayOf(0f, 0f, 0f)
        repeat((14f / dt).toInt()) {
            if (x < 3f) x += 2f * dt
            t.update(dt, x, 0.8f)
            assertTrue(abs(t.x - last[0]) < 0.05f && abs(t.y - last[1]) < 0.05f && abs(t.z - last[2]) < 0.05f)
            last = floatArrayOf(t.x, t.y, t.z)
            far = maxOf(far, hypot(t.x, t.z))
        }
        assertTrue("far $far", far > 0.3f && far <= 0.81f)
        assertEquals(0f, hypot(t.x, t.z), 0f)
        assertEquals(0f, t.y, 0f)
    }

    @Test
    fun `a jump of tracking and nobody at all move nothing`() {
        val t = light()
        stand(t, 1f, 5f, 0f)
        stand(t, 1f, 0.5f, 0.5f) { assertTrue(t.atRest) }
        stand(t, 5f, nobody, nobody) { assertTrue(t.atRest) }
    }

    @Test
    fun `heed leans toward the person or away while they go round`() {
        for (heed in floatArrayOf(1f, -1f)) {
            val t = light(heed)
            stand(t, 6f, 1.2f, 1.2f)
            // Its top leans toward them in z, or away.
            assertTrue("lean ${t.pitchDeg}", t.pitchDeg * heed > 1f)
            var a = 0.785f
            var lastPitch = t.pitchDeg
            var lastRoll = t.rollDeg
            repeat((30f / dt).toInt()) {
                a += 0.3f * dt
                t.update(dt, 1.7f * sin(a), 1.7f * cos(a))
                assertTrue(hypot(t.pitchDeg - lastPitch, t.rollDeg - lastRoll) < 1f)
                lastPitch = t.pitchDeg
                lastRoll = t.rollDeg
            }
            stand(t, 10f, 8f, 8f)
            assertEquals(0f, hypot(t.pitchDeg, t.rollDeg), 0.1f)
        }
        val still = light()
        stand(still, 6f, 1.2f, 1.2f)
        assertEquals(0f, hypot(still.pitchDeg, still.rollDeg), 0f)
    }

    @Test
    fun `heed is read, kept within one and nothing when left out`() {
        fun heed(life: Map<String, Any>) = LifeParser.parse(life, DesignKind.OBJECT, Nature.STILL)?.heed
        assertEquals(1f, heed(mapOf("heed" to 3))!!, 0f)
        assertEquals(-0.5f, heed(mapOf("heed" to -0.5))!!, 0f)
        assertEquals(0f, heed(mapOf("mood" to "quiet", "size" to 0.2))?: 0f, 0f)
    }

    @Test
    fun `left alone it now and then does one thing`() {
        val t = light()
        var times = 0
        stand(t, 120f, nobody, nobody) { if (t.pastime) times++ }
        assertTrue("times $times", times in 3..6)
        stand(t, 120f, 0.5f, 1f) { assertFalse(t.pastime) }
    }

    @Test
    fun `a pastime is one of its own near or timed rules, one at a time`() {
        val fired = ArrayList<ActKind>()
        val p = ActPlayer(
            listOf(
                ActRule(ActWhen.TOUCH, ActKind.SWELL, amount = 0.2f),
                ActRule(ActWhen.NEAR, ActKind.TURN, amount = 80f),
                ActRule(ActWhen.TIME, ActKind.BEND, amount = 30f, delay = 1000f),
            ),
        ) { fired += it.kind }
        assertTrue(p.pastime())
        assertFalse(p.pastime())
        repeat(300) { p.advance(dt) }
        assertTrue(p.pastime())
        assertEquals(listOf(ActKind.TURN, ActKind.BEND), fired)
    }
}
