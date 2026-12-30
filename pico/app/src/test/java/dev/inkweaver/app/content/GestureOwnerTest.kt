package dev.inkweaver.app.content

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.Choice
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.SignV
import dev.inkweaver.app.touch.HandCall
import dev.inkweaver.app.touch.HandRay
import dev.inkweaver.app.touch.HandSide
import dev.inkweaver.app.touch.Press
import dev.inkweaver.app.touch.PressFor
import dev.inkweaver.app.touch.Tap
import dev.inkweaver.app.touch.TapRules
import dev.inkweaver.app.touch.minus
import dev.inkweaver.app.touch.unit
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** One owner for every gesture (IW-560): each gesture after each other one does what it does alone. */
class GestureOwnerTest {
    @get:Rule val seed = TestSeed

    /**
     * What the stage keeps from one gesture to the next, spoken to in the order in which HomeStage speaks to it. The
     * pointer handlers themselves need a headset; the classes they ask are the real ones.
     */
    private class Stage(random: Random) {
        val press = Press()
        val signs = SignPress(press)
        val brush = BrushHold { step, _ -> heard += "line $step" }
        private val taps = TapRules(HandCall())
        private val crush = SealCrush()
        private val padHeld = booleanArrayOf(false)
        val heard = ArrayList<String>()
        private var nowMs = 10_000L

        private val spots = List(3) { SignV(it - 1f + random.nextFloat() * 0.2f, 1f + random.nextFloat(), -3f) }
        private val words = List(3) { "Sign ${random.nextInt(1000)} $it" }
        val under = random.nextInt(3)
        fun shown() = SignsShown(words.map { Choice(it, step = LifeStep(LifeAction.WAIT, secs = 1f)) }) { spots[it] }
        var out: SignsShown = shown()

        private fun aimAt(at: SignV) = P3(0f, 1.3f, 0f).let { eye -> HandRay(eye, (P3(at.x, at.y, at.z) - eye).unit()!!) }
        val onSign = aimAt(spots[under])
        val away = aimAt(SignV(spots[under].x + 3f, spots[under].y, -3f))

        fun down(on: PressOn, by: HandSide?, ray: HandRay) = signs.down(on, by, out, if (ray === onSign) under else -1, ray)
        fun release(on: PressOn, ray: HandRay) {
            signs.release(on, out, ray)?.let { heard += "take ${it.word}" }
        }
        /** The tap detector, told after the release; [pane] is the sign's pane that was hit, if one was. */
        fun tap(pane: Int?) {
            if (!press.claim(PressFor.TAP)) return
            if (pane != null) signs.tapped(pane, out)?.let { heard += "take ${it.word}" }
            else heard += if (taps.tapped(true, nowMs) == Tap.CALL) "call" else "tap"
        }
        fun stroke(by: HandSide?) {
            if (by != null) { if (press.stroke(by)) heard += "stroke" }
            else if (!signs.sign && press.claim(PressFor.STROKE)) heard += "stroke"
        }
        fun panelPad(what: () -> Unit) {
            down(PressOn.PANEL, null, away)
            if (!signs.sign) what()
            release(PressOn.PANEL, away)
        }
        fun pot() = panelPad { brush.tapPot(); heard += "brush ${brush.held}" }
        fun seal(holding: Boolean) {
            down(PressOn.PANEL, null, away)
            if (!signs.sign) { padHeld[0] = true; heard += "seal held" }
            if (holding) return
            padHeld[0] = false
            release(PressOn.PANEL, away)
        }
        /** Return, pause or a cancelled drag, as HomeStage's letGo does it. */
        fun letGo() {
            letGoOfHolds(brush, crush, padHeld, press, emptyList())
            signs.forget()
        }
        fun rest() { nowMs += 5_000L }
    }

    /** A gesture: [cut] is where it stands when its release never comes; [whole] is all of it. */
    private class Gesture(val name: String, val cut: Stage.(HandSide) -> Unit, val end: Stage.(HandSide) -> Unit) {
        fun whole(stage: Stage, hand: HandSide) { cut(stage, hand); end(stage, hand) }
    }

    private fun sign(on: PressOn) = Gesture("sign by ray on $on", { down(on, null, onSign) }, { release(on, onSign); tap(null) })

    private val gestures = listOf(
        sign(PressOn.WORLD),
        sign(PressOn.PANEL),
        Gesture("sign slid away from", { down(PressOn.WORLD, null, onSign) }, { release(PressOn.WORLD, away) }),
        Gesture("sign by hand", { down(PressOn.WORLD, it, onSign) }, { release(PressOn.WORLD, away); tap(under) }),
        Gesture("touch by hand", { down(PressOn.WORLD, it, away) }, { release(PressOn.WORLD, away); tap(null) }),
        Gesture("tap by ray", { down(PressOn.WORLD, null, away) }, { release(PressOn.WORLD, away); tap(null) }),
        Gesture("double tap", { down(PressOn.WORLD, null, away) }, {
            release(PressOn.WORLD, away); tap(null)
            down(PressOn.WORLD, null, away); release(PressOn.WORLD, away); tap(null)
        }),
        Gesture("stroke by hand", { down(PressOn.WORLD, it, away); stroke(it) }, { release(PressOn.WORLD, away); tap(null) }),
        Gesture("stroke by ray", { down(PressOn.WORLD, null, away); stroke(null) }, { release(PressOn.WORLD, away); tap(null) }),
        Gesture("brush pot", { pot() }, { pot() }),
        Gesture("path with the brush", {
            pot(); down(PressOn.WORLD, null, away)
            if (press.claim(PressFor.DRAW)) { brush.press(P3(0f, 0f, -1f)); brush.drag(P3(1f, 0f, -1f)) }
        }, { brush.release(); release(PressOn.WORLD, away); tap(null); pot() }),
        Gesture("hold on the jade seal", { seal(holding = true) }, { release(PressOn.PANEL, away) }),
    )

    @Test
    fun everyGestureAfterEveryOtherDoesWhatItDoesAlone() {
        val made = seed.value
        fun stage() = Stage(Random(made))
        for (hand in HandSide.entries) for (second in gestures) {
            val alone = stage().also { second.whole(it, hand) }.heard
            for (first in gestures) for (other in HandSide.entries) for (between in listOf("ended", "cancelled midway", "ended, then Return")) {
                val stage = stage()
                if (between == "cancelled midway") first.cut(stage, other) else first.whole(stage, other)
                if (between != "ended") stage.letGo()
                stage.rest()
                stage.out = stage.shown()
                stage.heard.clear()
                second.whole(stage, hand)
                assertEquals("${second.name} by $hand after ${first.name} by $other, $between", alone, stage.heard)
            }
        }
    }

    @Test
    fun eachGestureAloneDoesSomethingExceptTheOneSlidAway() {
        for (gesture in gestures) {
            val heard = Stage(Random(seed.value)).also { gesture.whole(it, HandSide.RIGHT) }.heard
            assertEquals(gesture.name, gesture.name == "sign slid away from", heard.isEmpty())
        }
    }

    @Test
    fun theChoiceThatWasSeenAtThePressIsTakenAndNoOther() {
        val choices = MutableList(3) { Choice("Before $it", step = LifeStep(LifeAction.WAIT, secs = 1f)) }
        val stage = Stage(Random(seed.value))
        val shown = SignsShown(choices, stage.out.at)
        stage.out = shown
        stage.down(PressOn.WORLD, null, stage.onSign)
        choices[stage.under] = Choice("After", step = LifeStep(LifeAction.WAIT, secs = 1f))
        assertEquals("Before ${stage.under}", stage.signs.release(PressOn.WORLD, shown, stage.onSign)?.word)

        // Other signs have come in the meantime: nothing is taken, by the release or by the tap.
        stage.down(PressOn.WORLD, null, stage.onSign)
        stage.out = stage.shown()
        assertNull(stage.signs.release(PressOn.WORLD, stage.out, stage.onSign))
        stage.down(PressOn.WORLD, HandSide.LEFT, stage.away)
        stage.out = stage.shown()
        assertNull(stage.signs.tapped(stage.under, stage.out))
    }
}
