package dev.inkweaver.app.paint

import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-66: the body keeps the paper's size until life begins, then walks out of the picture to its own size. */
class StatureTest {
    private val dt = 1f / 60f

    private fun design(life: String): FormDesign {
        val text = File("src/test/resources/ai/answer-cat.json").readText()
        val old = Regex("\"life\"\\s*:\\s*\\{")
        val with = if (old.containsMatchIn(text)) text.replaceFirst(old, "\"life\":{$life,") else "{\"life\":{$life}," + text.trim().removePrefix("{")
        return (DesignParser.parse(with) as DesignResult.Success).design
    }

    @Test
    fun theStatureIsReadWithinItsRange() {
        assertEquals(0.9f, design("\"stature\":0.9").life!!.stature!!, 1e-4f)
        assertEquals(9f, design("\"stature\":50").life!!.stature!!, 1e-4f)
        assertNull(design("\"stature\":\"tall\"").life!!.stature)
        assertNull(design("\"mood\":\"calm\"").life!!.stature)
    }

    @Test
    fun itWalksOutInOneMoveAndDoesSoAgainAfterReturn() {
        for (stature in floatArrayOf(0.5f, 2.6f, 7f)) {
            val life = CreatureLife(design("\"stature\":$stature"), 1.6f, emptyList(), 1L)
            life.measured(2f, 1f, 2f, 4f)
            var t = 0f
            val head = floatArrayOf(0f, 1.65f, 7f)
            fun run(secs: Float, each: () -> Unit = {}) { val end = t + secs; while (t < end) { t += dt; life.advance(t, head); each() } }
            repeat(2) {
                life.stands = false
                run(2f)
                assertEquals("on the paper it keeps the paper's size", 1f, life.scale, 0f)
                life.stands = true
                var x = life.offsetX; var z = life.offsetZ; var k = life.scale
                var most = 0f; var grew = 0f
                run(CreatureLife.WALK_SEC + 0.1f) {
                    most = maxOf(most, hypot(life.offsetX - x, life.offsetZ - z))
                    grew = maxOf(grew, abs(life.scale - k) / k)
                    x = life.offsetX; z = life.offsetZ; k = life.scale
                }
                assertEquals("$stature m", stature / 4f, life.scale, 0.01f)
                assertTrue("$stature m jumps $most m, $grew of its size", most < 0.12f && grew < 0.05f)
                val away = hypot(head[0] - life.offsetX, head[2] - life.offsetZ)
                assertTrue("$stature m stands $away m off", away > 1.7f && away < 9f)
                life.reset(); t = 0f
                assertEquals(1f, life.scale, 0f)
                assertEquals(0f, hypot(life.offsetX, life.offsetZ), 0f)
            }
        }
    }

    @Test
    fun whatHasNoLifeOrNoStatureStaysAsDrawn() {
        for (d in listOf(design("\"mood\":\"calm\""), design("\"stature\":0.5"))) {
            val alive = d.life!!.stature == null
            val life = CreatureLife(d.effectiveLife(), d.effectiveLife().effectiveMotion(d), 1.6f, emptyList(), 1L, alive = alive)
            var t = 0f
            repeat(600) { t += dt; life.advance(t, floatArrayOf(0f, 1.65f, 7f)) }
            assertEquals(1f, life.scale, 0f)
        }
    }

    @Test
    fun theFeetStepTheWayItGoes() {
        // Walking on into a body makes it give way backward or to the side.
        val life = CreatureLife(design("\"stature\":2"), 1.6f, emptyList(), 1L)
        life.measured(2f, 1f, 2f, 4f)
        var t = 0f; var z = 7f; var aside = 0f
        repeat(60 * 12) {
            t += dt
            if (t > 5f) z = maxOf(-1f, z - 1.2f * dt)
            val x0 = life.offsetX; val z0 = life.offsetZ
            life.advance(t, floatArrayOf(0f, 1.65f, z))
            assertTrue("${life.travel}", abs(life.travel) <= Math.PI.toFloat() / 2f + 1e-3f)
            if (hypot(life.offsetX - x0, life.offsetZ - z0) > 0.005f && t > 5f) aside = maxOf(aside, abs(life.travel))
        }
        assertTrue("never stepped aside: $aside", aside > 0.3f)
    }
}
