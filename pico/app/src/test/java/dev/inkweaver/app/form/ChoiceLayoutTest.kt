package dev.inkweaver.app.form

import dev.inkweaver.app.TestSeed
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The held press and the way past what hangs before the signs (IW-556), from made-up places. */
class ChoiceLayoutTest {
    @get:Rule val seed = TestSeed

    private val up = SignV(0f, 1f, 0f)

    private fun Random.from(low: Float, high: Float) = low + nextFloat() * (high - low)

    private class Made(val layout: SignLayout, val follow: SignFollow, val eye: SignV)

    /** Signs opened over a thing, then seen after the visitor has walked. */
    private fun walked(random: Random): Made {
        val first = SignV(0f, random.from(1.2f, 1.8f), 0f)
        val top = SignV(random.from(-1f, 1f), random.from(0.2f, 2f), -random.from(1.5f, 5f))
        val words = listOf("Come closer", "Shine", "Shed petals").take(1 + random.nextInt(3))
        val layout = ChoiceSignLayout.places(words, top, random.from(0.1f, 0.8f), first, { it.length * 0.5f })
        val eye = first + SignV(random.from(-0.8f, 0.8f), 0f, random.from(-0.5f, 0.5f))
        val follow = SignFollow(first, top)
        follow.step(top, eye, 1f)
        return Made(layout, follow, eye)
    }

    /** A cover [near] of the way to the signs, somewhere on the sight to one of them. */
    private fun cover(random: Random, made: Made, near: Float): SignCover {
        val sign = made.layout.places[random.nextInt(made.layout.places.size)]
        val at = made.eye + (made.follow.toStage(sign.center) - made.eye) * near
        val off = SignV(random.from(-0.1f, 0.1f), random.from(-0.1f, 0.1f), 0f) * near
        return SignCover(at + off, random.from(0.1f, 0.3f) * near, random.from(0.1f, 0.25f) * near)
    }

    private fun shift(made: Made, cover: SignCover, was: SignShift = SignShift.NONE) =
        ChoiceSignClear.shift(made.layout, made.eye, made.follow.ahead, cover, was, made.follow::stage)

    /** Whether the line from the eye to [p] goes through the cover, an upright pane that faces the eye. */
    private fun hides(cover: SignCover, eye: SignV, p: SignV): Boolean {
        val n = signNorm(SignV(eye.x - cover.middle.x, 0f, eye.z - cover.middle.z))
        val line = p - eye
        val into = signDot(line, n)
        if (into > -1e-4f) return false
        val k = signDot(cover.middle - eye, n) / into
        if (k <= 0f || k >= 1f) return false
        val hit = eye + line * k - cover.middle
        return abs(signDot(hit, signNorm(signCross(up, n)))) < cover.halfWide && abs(hit.y) < cover.halfHigh
    }

    private fun hidden(made: Made, cover: SignCover) = made.layout.places.any { sign ->
        val area = sign.signArea()
        (0..8).any { i ->
            (0..8).any { j ->
                val built = sign.center + sign.right * (area.halfW * (i / 4f - 1f)) +
                    sign.up * (area.bottom + (area.top - area.bottom) * j / 8f)
                hides(cover, made.eye, made.follow.toStage(built))
            }
        }
    }

    @Test
    fun noSignLiesBehindTheCoverFromWhereTheVisitorStandsNow() {
        val random = Random(seed.value)
        var moved = 0
        var aside = 0
        repeat(600) {
            val made = walked(random)
            val cover = cover(random, made, random.from(0.15f, 0.7f))
            if (!hidden(made, cover)) return@repeat
            val by = shift(made, cover)
            made.follow.shift(by)
            moved++
            if (by.right != 0f) aside++
            assertFalse("sign behind the cover after $by, case $it", hidden(made, cover))
        }
        assertTrue("moved $moved", moved > 200)
        assertTrue("never to a side", aside > 0)
    }

    @Test
    fun aCoverBeyondTheSignsChangesNothing() {
        val random = Random(seed.value)
        repeat(300) {
            val made = walked(random)
            assertEquals(SignShift.NONE, shift(made, cover(random, made, random.from(1.3f, 2.5f))))
        }
    }

    /** A wide pane close to the signs and off to a side: parts of it are far while what covers a sign is near. */
    @Test
    fun aWidePaneIsMeasuredAlongTheSameLineAsTheSign() {
        val random = Random(seed.value)
        var moved = 0
        var behind = 0
        repeat(3000) {
            val made = walked(random)
            val places = made.layout.places
            val at = made.eye + (made.follow.toStage(places[random.nextInt(places.size)].center) - made.eye) * random.from(0.7f, 1.3f)
            val aside = signNorm(signCross(signNorm(at - made.eye), up)) * random.from(-2.5f, 2.5f)
            val off = aside.let { SignCover(at + it, signLen(it) * random.from(0.8f, 1.2f), random.from(0.1f, 0.4f)) }
            // The pane without an edge: where every line to a sign meets it beyond the sign, it hides nothing.
            val beyond = !hidden(made, SignCover(off.middle, 1000f, 1000f))
            if (beyond) {
                behind++
                assertEquals("moved for a pane behind, case $it", SignShift.NONE, shift(made, off))
            } else if (hidden(made, off)) {
                val by = shift(made, off)
                if (by == SignShift.NONE) assertTrue("sign left behind the pane, case $it", noWayOut(made, off))
                else {
                    made.follow.shift(by)
                    moved++
                    assertFalse("sign behind the pane after $by, case $it", hidden(made, off))
                }
            }
        }
        assertTrue("moved $moved, behind $behind", moved > 200 && behind > 200)
    }

    /** No turn up within the height, nor to either side within a quarter turn, frees every sign. */
    private fun noWayOut(made: Made, cover: SignCover): Boolean {
        val free = (1..90).any { i ->
            val a = Math.toRadians(i.toDouble()).toFloat()
            listOf(SignShift(a, 0f), SignShift(-a, 0f)).any { by ->
                made.follow.shift(by)
                !hidden(made, cover)
            }
        }
        made.follow.shift(SignShift.NONE)
        return !free
    }

    @Test
    fun aHeldSignStaysThroughASmallTurnAndIsLetGoByAClearOne() {
        val random = Random(seed.value)
        repeat(300) {
            val from = SignV(random.from(-0.3f, 0.3f), random.from(1f, 1.6f), random.from(-0.2f, 0.2f))
            val sign = SignV(random.from(-2f, 2f), random.from(0.5f, 2.5f), -random.from(1f, 5f))
            val aim = signNorm(sign - from)
            val hold = SignHold(from, aim, sign)
            val side = signNorm(signCross(aim, up))
            val other = signCross(side, aim)
            val round = random.from(0f, 6.3f)
            val way = side * cos(round) + other * sin(round)
            fun turned(degrees: Float): SignV {
                val a = Math.toRadians(degrees.toDouble()).toFloat()
                return aim * cos(a) + way * sin(a)
            }
            assertTrue(hold.stays(from, turned(random.from(0f, 4f))))
            assertFalse(hold.stays(from, turned(random.from(8f, 60f))))
            // The hand moved and still points at the same place.
            val moved = from + side * random.from(-0.2f, 0.2f)
            assertTrue(hold.stays(moved, signNorm(sign - moved)))
        }
    }
}
