package dev.inkweaver.app.content

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.touch.BeingSpace
import dev.inkweaver.app.touch.HandCall
import dev.inkweaver.app.touch.HandEntity
import dev.inkweaver.app.touch.HandGrip
import dev.inkweaver.app.touch.HandModel
import dev.inkweaver.app.touch.HandPet
import dev.inkweaver.app.touch.HandPose
import dev.inkweaver.app.touch.HandRay
import dev.inkweaver.app.touch.HandSide
import dev.inkweaver.app.touch.HandSource
import dev.inkweaver.app.touch.Hands
import dev.inkweaver.app.touch.length
import dev.inkweaver.app.touch.minus
import dev.inkweaver.app.touch.plus
import dev.inkweaver.app.touch.reaches
import dev.inkweaver.app.touch.unit

/** What the hands find before them in one frame, in the metres they are measured in; null is not there. */
internal class HandScene(
    val eyes: P3,
    val redSeal: P3? = null,
    val jadeSeal: P3? = null,
    val being: BeingSpace? = null,
    /** Where the line now being drawn ends. */
    val pen: P3? = null,
    /** Where a seal is that a pointer holds or has sent off. */
    val pointerSeal: P3? = null,
)

/** The hands of the stage: the tracked ones, or the one a pointer leads, and what they hold. [frame] once per frame. */
internal class HandStage(context: Context) : AutoCloseable {
    private val source = activityOf(context)?.let(::HandSource)
    private val entity = HandEntity()
    val root get() = entity.root
    private val pinch = HandGrip { it.pinch }
    private val fist = HandGrip { it.fist }
    private val pet = HandPet()
    private val call = HandCall()
    private var tracked = false

    /** The red seal is in this hand, at its pinch. */
    var sealAt: P3? = null
        private set
    /** True in the one frame in which the hand let the red seal go. */
    var sealLetGo = false
        private set
    var jadeHeld = false
        private set
    /** A hand is close to the jade seal: it should stay where it is. */
    var jadeNear = false
        private set
    /** Where a hand has just touched the being. */
    var petted: P3? = null
        private set
    var calling = false
        private set
    private var sealLetGoMs = -1_000L
    private var pettedMs = -1_000L
    /** What a pointer's hand shows for a moment: a stroke of the being, or a palm held up. */
    private var shownAt: P3? = null
    private var shownUp = false
    private var shownUntil = 0L

    fun resume() { source?.start() }
    fun pause() { source?.close() }

    /** The system's pinch on the seal is the same pinch that took it: it does not act a second time. */
    fun sealTaken(nowMs: Long) = pinch.holding || nowMs - sealLetGoMs < ONE_ACT_MS

    /** A plain tap on the being: false when a hand has just stroked it, so that one act is not two. */
    fun tapped(at: P3, nowMs: Long): Boolean {
        if (nowMs - pettedMs < ONE_ACT_MS) return false
        pettedMs = nowMs
        show(at, false, nowMs + STROKE_MS)
        return true
    }

    /** A pointer held on the world calls the being, as a palm held up does. */
    fun calledAt(at: P3, nowMs: Long) {
        call.call(nowMs)
        show(at, true, nowMs + CALL_SHOWN_MS)
    }

    private fun show(at: P3, up: Boolean, until: Long) {
        shownAt = at
        shownUp = up
        shownUntil = until
    }

    fun frame(nowMs: Long, scene: HandScene) {
        val live = source?.frame(nowMs) ?: Hands()
        val seen = live.left != null || live.right != null
        if (seen != tracked) {
            tracked = seen
            Log.i(TAG, "hands tracked=$seen")
        }

        val red = scene.redSeal
        val had = sealAt != null
        sealAt = if (red == null) { pinch.drop(); null } else {
            pinch.update(nowMs, live) { it.reaches(red, SEAL_REACH_M, it.pinchPoint) }?.pinchPoint
        }
        sealLetGo = had && sealAt == null && red != null
        if (had && sealAt == null) sealLetGoMs = nowMs
        if (!had && sealAt != null) Log.i(TAG, "hand took the seal")

        val jade = scene.jadeSeal
        val held = jadeHeld
        jadeHeld = if (jade == null) { fist.drop(); false } else {
            fist.update(nowMs, live) { it.reaches(jade, JADE_REACH_M, it.palm) } != null
        }
        if (jadeHeld && !held) Log.i(TAG, "hand closed on the jade seal")
        jadeNear = jade != null && HandSide.entries.any { side -> live[side]?.let { (it.palm - jade).length() < JADE_REACH_M * 2f } == true }

        petted = pet.update(live, scene.being)?.takeIf { nowMs - pettedMs >= ONE_ACT_MS }
        if (petted != null) pettedMs = nowMs
        if (scene.being == null) call.reset()
        calling = scene.being != null && call.update(nowMs, live, scene.eyes.y)

        // The led hand: the pen first, then a seal, then what was last done in the world.
        val at = scene.pen ?: scene.pointerSeal ?: shownAt?.takeIf { nowMs < shownUntil && scene.being != null }
        val up = scene.pen == null && scene.pointerSeal == null && shownUp
        var led = if (seen || at == null) null else leading(scene.eyes, at, pressed = !up, up = up)
        if (led != null && scene.pen != null) {
            val shift = scene.pen - HandModel.brushTip(led)
            led = led.copy(joints = led.joints.map { it + shift })
        }
        val brush = if (scene.pen == null) null else when {
            led != null -> led.side
            live.left?.pinch == true && live.right?.pinch != true -> HandSide.LEFT
            else -> HandSide.RIGHT
        }
        entity.frame(live, led, brush)
    }

    private fun leading(eyes: P3, at: P3, pressed: Boolean, up: Boolean): HandPose? {
        val way = at - eyes
        return HandPose.fromPointer(HandRay(eyes, way.unit() ?: return null), way.length(), pressed, turnedUp = up)
    }

    override fun close() {
        source?.close()
        entity.close()
    }

    private companion object {
        const val TAG = "InkweaverHands"
        /** A seal is 5.5 cm wide; a finger finds it within a little more. */
        const val SEAL_REACH_M = 0.09f
        const val JADE_REACH_M = 0.14f
        const val ONE_ACT_MS = 800L
        const val STROKE_MS = 700L
        const val CALL_SHOWN_MS = 2_000L

        fun activityOf(context: Context): Activity? =
            generateSequence(context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()
    }
}
