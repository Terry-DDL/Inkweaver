package dev.inkweaver.app.content

import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Quat
import dev.inkweaver.app.form.ChoiceSignLayout
import dev.inkweaver.app.form.SignLayout
import dev.inkweaver.app.form.SignV
import dev.inkweaver.app.form.signQuat
import dev.inkweaver.app.touch.SignTurn
import dev.inkweaver.app.touch.signUnder
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.Choice
import dev.inkweaver.app.form.ChoiceSigns
import dev.inkweaver.app.form.SignCover
import dev.inkweaver.app.form.SignHold
import dev.inkweaver.app.form.SignShift
import dev.inkweaver.app.form.ChoiceSignClear
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.SignFollow
import dev.inkweaver.app.form.ChoiceWordFont
import dev.inkweaver.app.form.signArea
import dev.inkweaver.app.form.toVector
import dev.inkweaver.app.form.signOrder
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.TouchColliders
import dev.inkweaver.app.touch.HandRest
import dev.inkweaver.app.touch.HandThing
import dev.inkweaver.app.touch.Press
import dev.inkweaver.app.touch.PressFor
import dev.inkweaver.app.touch.Seen
import dev.inkweaver.app.touch.SignRoom
import dev.inkweaver.app.touch.TouchKind
import dev.inkweaver.app.touch.TouchShape
import dev.inkweaver.app.touch.TouchTarget
import dev.inkweaver.app.touch.meets
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.geometry.PaperPoint
import dev.inkweaver.app.touch.BrushAt
import dev.inkweaver.app.touch.BrushFlight
import dev.inkweaver.app.touch.Follow
import dev.inkweaver.app.touch.LedShape
import dev.inkweaver.app.touch.Shape
import dev.inkweaver.app.touch.mix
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
import dev.inkweaver.app.touch.Tap
import dev.inkweaver.app.touch.TapRules
import dev.inkweaver.app.touch.cross
import dev.inkweaver.app.touch.dot
import dev.inkweaver.app.touch.fistReaches
import dev.inkweaver.app.touch.Hands
import dev.inkweaver.app.touch.length
import dev.inkweaver.app.touch.minus
import dev.inkweaver.app.touch.plus
import dev.inkweaver.app.touch.pointedAt
import dev.inkweaver.app.touch.times
import dev.inkweaver.app.touch.unit
import kotlin.math.exp

/** Which brush a hand may hold: the desk's, or the long one out of the stone's pot. */
internal enum class Brush { DESK, STONE }

/** What the hands find before them in one frame, in the metres they are measured in; null is not there. */
internal class HandScene(
    val eyes: P3,
    val redSeal: P3? = null,
    val jadeSeal: P3? = null,
    val being: BeingSpace? = null,
    /** Where the line now being drawn on paper ends. */
    val pen: P3? = null,
    /** How far along the pointer lies what it points at. */
    val far: (HandRay) -> Float = { 2f },
    /** The pointer's hand is open here; else it points. */
    val open: Boolean = true,
    /** The pointer's hand is taking a seal. */
    val takes: Boolean = false,
    /** The brush the hand should hold now. */
    val brush: Brush? = null,
    /** The hands are not wanted: they fade, and nothing is done with them. */
    val away: Boolean = false,
    /** Where each brush lies when no hand has it. */
    val deskBrush: BrushAt? = null,
    val stoneBrush: BrushAt? = null,
)

/** Where on the canvas, [widthPx] by [heightPx], the ink of the paper's point [x], [y] is seen: by the canvas's own mapping. */
internal fun inkSpot(x: Float, y: Float, widthPx: Float, heightPx: Float): PaperSpot {
    val at = FreeInkCanvasMetrics(widthPx, heightPx).paperToCanvas(PaperPoint(x, y))
    return PaperSpot(at.x / widthPx, at.y / heightPx)
}

/** How much of the hands is there: gone quickly, back softly. */
internal fun handShare(was: Float, away: Boolean, dt: Float): Float =
    (if (away) was - dt / HAND_GOES_S else was + dt / HAND_COMES_S).coerceIn(0f, 1f)

private const val HAND_GOES_S = 0.4f
private const val HAND_COMES_S = 1f

/** The hands of the stage: the tracked ones, or the one a pointer leads, and what they hold. [frame] once per frame. */
internal class HandStage(context: Context) : AutoCloseable {
    private val source = activityOf(context)?.let(::HandSource)
    private val entity = HandEntity()
    val root get() = entity.root
    private val pinch = HandGrip { it.pinch }
    private val fist = HandGrip { it.fist }
    private val pet = HandPet()
    private val call = HandCall()
    private val taps = TapRules(call)
    private var tracked = false
    private var being: BeingSpace? = null
    private var wasCalling = false

    /** The red seal is in this hand, at its pinch. */
    var sealAt: P3? = null
        private set
    /** True in the one frame in which the hand let the red seal go. */
    var sealLetGo = false
        private set
    var jadeHeld = false
        private set
    /** Where a hand has just touched the being. */
    var petted: P3? = null
        private set
    /** True in the one frame in which a call begins. */
    var calling = false
        private set
    /** Where a tracked hand points at about the being. */
    var pointed: P3? = null
        private set
    private var sealLetGoMs = -1_000L
    private var share = 1f
    private var away = false
    /** The pointer's hand is turned palm up until then: it calls. */
    private var upUntil = 0L
    private val flight = BrushFlight()
    private val lead = PointerLead()
    private var lastMs = 0L
    private var lastRay: HandRay? = null
    /** Where the person now points: a tracked hand's ray, else the pointer's. */
    var ray: HandRay? = null
        private set
    private var dozing = true
    private var homeSeen: BrushAt? = null

    /** The brush that is out of its home, or on its way. */
    var out: Brush = Brush.DESK
        private set
    /** No brush is out of its home. */
    val brushHome: Boolean get() = flight.share == 0f

    /** Where the pointer's ray goes, or last went: a controller that dozes off takes the hand nowhere. */
    fun aim(): HandRay? {
        val now = source?.pointer()
        if ((now == null) != dozing) {
            dozing = now == null
            Log.i(TAG, "pointer found=${!dozing}")
        }
        if (now != null) lastRay = now
        return lastRay
    }

    fun resume() { source?.start() }
    fun pause() {
        source?.close()
        letGo()
    }

    /**
     * Whatever is held is let go of without acting, and every gesture has to be begun anew. A brush that is out is at
     * home at once, or with [flying] flies there as the person sees it.
     */
    fun letGo(flying: Boolean = false) {
        pinch.drop()
        fist.drop()
        call.reset()
        sealAt = null
        sealLetGo = false
        jadeHeld = false
        petted = null
        pointed = null
        calling = false
        upUntil = 0L
        if (!flying) flight.home()
        lead.drop()
    }

    /** The hand that touched the being at [petted]. */
    val pettedBy: HandSide? get() = pet.touchedBy

    /** The system's pinch on the seal is the same pinch that took it: it does not act a second time. */
    fun sealTaken(nowMs: Long) = pinch.holding || nowMs - sealLetGoMs < ONE_ACT_MS

    /**
     * A tap of the system's pointer or pinch on the world: true when it is a touch. A second one on the being soon after
     * calls it, as a palm held up does, and is not a touch.
     */
    fun tapped(at: P3, nowMs: Long): Boolean {
        if (away) return false
        val onBeing = being?.near(at, TAP_MARGIN_M) == true
        val twice = taps.tapped(onBeing, nowMs) == Tap.CALL
        if (twice) {
            Log.i(TAG, "tapped twice: call")
            wasCalling = false
        }
        if (twice) upUntil = nowMs + CALL_SHOWN_MS
        return !twice
    }

    fun frame(nowMs: Long, scene: HandScene) {
        val dt = if (lastMs == 0L) 0f else ((nowMs - lastMs) / 1000f).coerceIn(0f, 0.1f)
        lastMs = nowMs
        away = scene.away
        share = handShare(share, away, dt)
        entity.root.there(share)
        val live = source?.frame(nowMs) ?: Hands()
        // What was last drawn stays as it is while it fades.
        if (away) {
            letGo()
            wasCalling = false
            ray = null
            return
        }
        ray = (live.right?.aim ?: live.left?.aim) ?: aim()
        val seen = live.left != null || live.right != null
        if (seen != tracked) {
            tracked = seen
            Log.i(TAG, "hands tracked=$seen")
        }

        val red = scene.redSeal
        val had = sealAt != null
        sealAt = if (red == null) { pinch.drop(); null } else {
            // The fingers have to be at it: a pinch in the air, far from it, takes nothing.
            pinch.update(nowMs, live) { (it.pinchPoint - red).length() <= SEAL_REACH_M }?.pinchPoint
        }
        // Only a hand that is seen to open presses; one that is lost leaves the seal where it was.
        sealLetGo = had && sealAt == null && pinch.released
        if (had && sealAt == null) sealLetGoMs = nowMs
        if (!had && sealAt != null) Log.i(TAG, "hand took the seal")

        val jade = scene.jadeSeal
        val held = jadeHeld
        jadeHeld = if (jade == null) { fist.drop(); false } else {
            // The palm has to be at it, or in front of it as the person sees them.
            fist.update(nowMs, live) { fistReaches(it.palm, scene.eyes, jade, JADE_REACH_M) } != null
        }
        if (jadeHeld && !held) Log.i(TAG, "hand closed on the jade seal")

        being = scene.being
        petted = pet.update(live, scene.being.takeIf { brushHome })?.takeIf { taps.stroked(nowMs) }
        pointed = scene.being?.let { being -> HandSide.entries.firstNotNullOfOrNull { live[it]?.pointedAt(being) } }
        if (scene.being == null || out == Brush.STONE && !brushHome) call.reset()
        val called = scene.being != null && brushHome && call.update(nowMs, live, scene.eyes.y)
        calling = called && !wasCalling
        wasCalling = called

        // A brush that is out goes home before another one comes.
        if (brushHome) scene.brush?.let { out = it }
        val home = if (out == Brush.DESK) scene.deskBrush else scene.stoneBrush
        if (home != null) homeSeen = home
        flight.step(dt, scene.brush == out)

        // The led hand is large enough as it is: either brush goes with it at the desk brush's measure.
        val long = if (!seen || out == Brush.DESK) DESK_BRUSH else LONG_BRUSH
        val drawn = if (seen) null else lead.step(scene, aim(), nowMs < upUntil, dt, long, out, flight.share)
        val led = drawn?.pose
        val holder = led ?: live.right?.takeIf { it.tracked || live.left == null } ?: live.left
        val inAir = if (brushHome || holder == null) null else {
            val inHand = drawn?.brush ?: brushIn(holder, long)
            flight.at(homeSeen ?: inHand, inHand)
        }
        entity.frame(live, led, inAir, scene.eyes)
    }

    /** A tracked hand's brush, held where the fingers pinch it. */
    private fun brushIn(holder: HandPose, long: Float): BrushAt {
        val tip = HandModel.brushTip(holder, long) - holder.pinchPoint
        return BrushAt(holder.pinchPoint, tip.unit()!!, tip.length() / HandModel.BRUSH_TIP)
    }

    /** The pose the stage draws for the pointer, and the brush in that hand. */
    internal class Drawn(val pose: HandPose, val brush: BrushAt)

    /**
     * The hand the pointer leads. The stage draws [step]; a test can ask the same question without a scene.
     */
    internal class PointerLead {
        private val follow = Follow()
        private val ledShape = LedShape()
        private var ledSize = LED_SIZE

        fun drop() { ledShape.reset() }

        /** The desk brush in the led hand: the length the stage uses while a pointer is drawing. */
        fun desk(scene: HandScene, ray: HandRay?, up: Boolean, dt: Float, share: Float): Drawn? =
            step(scene, ray, up, dt, DESK_BRUSH, Brush.DESK, share)

        fun step(scene: HandScene, ray: HandRay?, up: Boolean, dt: Float, long: Float, out: Brush, share: Float): Drawn? {
            val pose = place(scene, ray, up, dt, long, out, share) ?: return null
            val tip = HandModel.brushTip(pose, long) - pose.pinchPoint
            // The led hand's shaft lies a little deep in its grip, along the line of sight, so that the thumb is seen over it.
            val deep = (pose.pinchPoint - scene.eyes).unit()!! * (GRIP_DEEP_M * ledSize)
            return Drawn(pose, BrushAt(pose.pinchPoint + deep, tip.unit()!!, tip.length() / HandModel.BRUSH_TIP))
        }

        /**
         * Always there while there is a pointer, its forefinger's tip, or the brush's hairs, where the pointer is seen to lie.
         */
        private fun place(scene: HandScene, ray: HandRay?, up: Boolean, dt: Float, long: Float, out: Brush, share: Float): HandPose? {
            val eyes = scene.eyes
            val target = scene.pen ?: ray?.let { it.origin + it.direction * scene.far(it) } ?: return null
            val line = target - eyes
            val sight = line.unit() ?: return null
            // Before the thing along the line of sight.
            val tip = follow.to(eyes + sight * minOf(HAND_M, line.length() - LIFT_M).coerceAtLeast(0.3f), dt)
            val view = (tip - eyes).unit() ?: return null
            val right = P3(-view.z, 0f, view.x).unit() ?: return null
            // It reaches in from the lower right, so that it is seen from the side and not down its own sleeve.
            val way = (view * 0.6f - right * 0.7f + P3(0f, 0.4f, 0f)).unit() ?: return null
            ledShape.step(
                when {
                    up -> Shape.PALM_UP
                    share >= 0.5f -> Shape.BRUSH
                    scene.takes -> Shape.PINCH
                    scene.open -> Shape.OPEN
                    else -> Shape.POINT
                },
                dt,
            )
            val grip = ledShape.weight(Shape.BRUSH)
            val idle = ledShape.pose(tip, way) ?: return null
            if (grip < 0.001f) return sized(idle, eyes, tip, 1f)
            // With the brush the hand is turned and moved so that the hairs, not a finger, lie on the pointer.
            val held = holding(idle, eyes)
            val shift = tip - HandModel.brushTip(held, long)
            val led = idle.copy(
                joints = idle.joints.indices.map { mix(idle.joints[it], held.joints[it] + shift, grip) },
                palmNormal = mix(idle.palmNormal, held.palmNormal, grip).unit() ?: held.palmNormal,
            )
            // At the desk the hairs go out along the sight to just before the point. They stay the same size on the screen.
            val reach = if (out != Brush.DESK) 1f else (line.length() - HAIR_BEFORE_M) / (tip - eyes).length()
            val grown = sized(led, eyes, tip, 1f + (reach.coerceAtLeast(1f) - 1f) * grip)
            return if (out == Brush.DESK) hairsBefore(grown, eyes, long) else grown
        }

        /**
         * The grip draws the shaft a little deep, which carries the hairs off the sight line. Move the whole hand
         * until the rendered hairs are back where the joints put them, the shaft still just as deep in the hand.
         * A few steps, because moving the pinch turns that depth a little.
         */
        private fun hairsBefore(pose: HandPose, eyes: P3, long: Float): HandPose {
            val goal = HandModel.brushTip(pose, long)
            var parked = pose
            repeat(4) {
                val nominal = HandModel.brushTip(parked, long)
                val away = (parked.pinchPoint - eyes).unit() ?: return parked
                val rendered = nominal + away * (GRIP_DEEP_M * ledSize)
                val shift = goal - rendered
                if (shift.length() <= 0.0002f) return parked
                parked = parked.copy(joints = parked.joints.map { it + shift })
            }
            return parked
        }

        /**
         * The led hand made [LED_SIZE] times as large about [tip], which lies on the pointer, and then taken [farther] times
         * as far from the eyes, larger by as much: it looks the same from there.
         */
        private fun sized(hand: HandPose, eyes: P3, tip: P3, farther: Float): HandPose {
            ledSize = LED_SIZE * farther
            return hand.copy(joints = hand.joints.map { eyes + (tip + (it - tip) * LED_SIZE - eyes) * farther })
        }

        /**
         * The hand with the brush: a little smaller, and turned about its pinch so that the brush hangs across the view,
         * hair down, where all its length is seen and not end on.
         */
        private fun holding(hand: HandPose, eyes: P3): HandPose {
            val grip = hand.pinchPoint
            val small = hand.copy(joints = hand.joints.map { grip + (it - grip) * BRUSH_HAND })
            val view = (grip - eyes).unit() ?: return small
            val right = P3(-view.z, 0f, view.x).unit() ?: return small
            val from = (HandModel.brushTip(small) - small.pinchPoint).unit() ?: return small
            val to = (view * 0.25f - right * 0.4f - P3(0f, 0.88f, 0f)).unit() ?: return small
            // The turn that takes the one direction into the other (Rodrigues).
            val about = from.cross(to)
            val c = from.dot(to)
            if (c < -0.99f) return small
            val pivot = small.pinchPoint
            fun turned(v: P3) = v * c + about.cross(v) + about * (about.dot(v) / (1f + c))
            val hung = small.copy(joints = small.joints.map { pivot + turned(it - pivot) }, palmNormal = turned(small.palmNormal))
            return HandModel.fingersOver(hung, eyes)
        }
    }

    override fun close() {
        source?.close()
        entity.close()
    }

    private companion object {
        const val TAG = "InkweaverHands"
        /** A seal is 5.5 cm wide; a finger finds it within a little more. */
        const val SEAL_REACH_M = 0.09f
        const val LIFT_M = 0.12f
        /** The rendered hairs sit this far before the point, on the line of sight, while the desk brush draws. */
        const val HAIR_BEFORE_M = 0.0025f
        /** The led hand and its brush, as large on the screen as in the approved picture; a tracked hand is as it is. */
        const val LED_SIZE = 1.7f
        /** The led hand is no farther from the eyes than this. */
        const val HAND_M = 0.72f
        const val DESK_BRUSH = 1.7f
        const val JADE_REACH_M = 0.14f
        const val ONE_ACT_MS = 800L
        const val TAP_MARGIN_M = 0.25f
        /** By the hand's width: about 0.4 m of brush in the led hand. */
        const val LONG_BRUSH = 2.8f
        const val BRUSH_HAND = 0.8f
        const val GRIP_DEEP_M = 0.014f
        const val CALL_SHOWN_MS = 2_000L

        fun activityOf(context: Context): Activity? =
            generateSequence(context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()
    }
}

/** Which stream of pointer events a press came by. */
internal enum class PressOn { WORLD, PANEL }

/** The signs as they are shown: the choices written on them, and where each hangs now. */
internal class SignsShown(val choices: List<Choice>, val at: (Int) -> SignV)

/**
 * What the press that is down has to do with the signs (IW-560). [press] alone says whose the press is; this keeps what
 * was seen as it went down. Every press begins here, so nothing of the one before is left.
 */
internal class SignPress(val press: Press) {
    /** The signs out at the press; [choice] and [hold] where the ray rested on one of them. */
    private class Seen(val of: SignsShown, val choice: Choice?, val hold: SignHold?)
    private var seen: Seen? = null
    private var on = PressOn.WORLD

    /** The press is a sign's, until the next press begins: nothing else may answer it. */
    val sign: Boolean get() = press.isFor(PressFor.SIGN)
    /** A sign is held down. */
    val holding: Boolean get() = press.down && seen?.choice != null

    /**
     * A press begins [on] one stream, [by] a touching hand or from afar, with [shown] out and the ray on its sign
     * [under]. The newest press is the one: what a second stream held is dropped, not taken.
     */
    fun down(on: PressOn, by: HandSide?, shown: SignsShown?, under: Int, ray: HandRay?) {
        press.down(by)
        this.on = on
        // A touching hand has no ray to hold a sign with: its tap tells the pane, see [tapped].
        val choice = if (by == null && ray != null) shown?.choices?.getOrNull(under) else null
        seen = shown?.let { Seen(it, choice, choice?.let { _ -> SignHold(ray!!.origin.sign(), ray.direction.sign(), it.at(under)) }) }
        if (choice != null) press.claim(PressFor.SIGN)
    }

    /** The press [on] that stream ends. The sign's choice when it is taken: its signs still out, the ray not gone away. */
    fun release(on: PressOn, shown: SignsShown?, ray: HandRay?): Choice? {
        if (on != this.on) return null
        press.up()
        val s = seen ?: return null
        // No sign was pressed: what was seen waits for the tap, which is told after the release.
        val hold = s.hold ?: return null
        seen = null
        return s.choice.takeIf { s.of === shown && (ray == null || hold.stays(ray.origin.sign(), ray.direction.sign())) }
    }

    /** The tap of this press, on the pane of sign [pane]: that sign's choice, if its signs were out at the press. */
    fun tapped(pane: Int, shown: SignsShown?): Choice? {
        val s = seen?.takeIf { it.choice == null && it.of === shown } ?: return null
        seen = null
        return s.of.choices.getOrNull(pane)
    }

    /** The signs are gone: taken, put away, or the world with them. */
    fun forget() { seen = null }

    private fun P3.sign() = SignV(x, y, z)
}

/** A step that only waits, said again every [STILL_EVERY_MS], before it has run out, while the signs are out. */
internal val STILL = Choice("Wait", step = LifeStep(LifeAction.WAIT, secs = 1.5f))
internal const val STILL_EVERY_MS = 1_000L

/** The same ray where the signs were made, for they have been carried from there (IW-474). */
internal fun HandRay.built(follow: SignFollow): HandRay {
    val from = follow.toBuilt(SignV(origin.x, origin.y, origin.z))
    val to = follow.turnedBack(SignV(direction.x, direction.y, direction.z))
    return HandRay(P3(from.x, from.y, from.z), P3(to.x, to.y, to.z))
}

/**
 * The signs of what the thing under a resting hand can do (IW-344), and the unseen pane over it that hears the click.
 * They go along with the thing (IW-474). All places are the hands' own metres; [parent] is where those are drawn, and
 * [order] the world's, so that the signs are painted after all of it. [frame] once per frame.
 */
internal class RestChoose(parent: Entity, order: DrawOrderGroup, private val pressed: SignPress) : AutoCloseable {
    private val signs = ChoiceSigns(parent, order)
    /** One unseen pane to each sign, so that the thing itself is still clicked as before. They hang with the signs. */
    private val panes = TouchColliders.mount(signs.holder, List(3) { TouchTarget(TouchKind.ITEM, 0f, 0f, 0f, 0.5f, 0.5f, TouchShape.BOX) })
    private val turn = SignTurn()
    private var out: Out? = null
    /** The last signs that came: still carried until they have faded. */
    private var placed: Out? = null

    /** What is shown; [layout] and [room] stay as they were made, [follow] says where that is now. */
    private class Out(var thing: HandThing, val layout: SignLayout, val room: SignRoom, val follow: SignFollow) {
        /** The choices written on the signs, as they were when the signs came. */
        val shown = SignsShown(signOrder(thing.choices).take(layout.places.size)) { follow.toStage(layout.places[it].center) }
    }

    val showing: Boolean get() = out != null
    /** Signs are out or still fading: nothing else should stand where they are. */
    val onScreen: Boolean get() = out != null || signs.visible

    private var under = -1
    private var aim: HandRay? = null

    /** A press begins. The sign the ray rests on is held until the release. */
    fun press(on: PressOn, by: HandSide?) = pressed.down(on, by, out?.shown, under, aim)

    /** The press on [on] ends. True when its sign was taken. */
    fun release(on: PressOn): Boolean = take(pressed.release(on, out?.shown, aim), "press on $on")

    fun owns(entity: Entity?): Boolean = entity != null && entity in panes.entities

    fun frame(nowMs: Long, dt: Float, ray: HandRay?, eye: P3, things: List<HandThing>, blocked: Boolean, cover: SignCover? = null) {
        aim = ray
        placed?.let { p ->
            val thing = things.firstOrNull { it.key == p.thing.key } ?: return@let
            p.thing = thing
            p.follow.step(anchor(thing, eye).top.sign(), eye.sign(), dt)
            // Softly out from behind the cover; a held sign stays where it is.
            if (!pressed.holding) {
                val want = clear(p, eye, cover)
                val k = 1f - exp(-dt / CLEAR_SOFT_SEC)
                val now = p.follow.shift
                p.follow.shift(SignShift(now.right + (want.right - now.right) * k, now.up + (want.up - now.up) * k))
            }
            signs.carry(p.follow)
        }
        // While a sign is held its signs stay, wherever the ray slides.
        val among = pressed.holding || ray != null && out?.let { it.room.holds(ray.built(it.follow)) } == true
        val shown = turn.step(nowMs, ray, eye, things, among, blocked)
        val had = out
        if (shown == null) {
            if (had != null) away()
        } else if (had == null || had.thing.key != shown.key) {
            val seen = anchor(shown, eye)
            // The same numbers the signs are placed by.
            val words = signOrder(shown.choices).map { it.word }
            val layout = ChoiceSignLayout.places(words, seen.top.sign(), seen.halfWidth, eye.sign(), ChoiceWordFont::widthPerEm)
            val follow = SignFollow(eye.sign(), seen.top.sign())
            out = Out(shown, layout, SignRoom(eye, seen, layout), follow).also { placed = it }
            signs.show(layout)
            follow.shift(clear(checkNotNull(out), eye, cover))
            signs.carry(follow)
            layPanes(layout)
            Log.i(TAG, "signs ${words.joinToString()}")
        }
        val now = out
        // So that one can choose, it does not set out for somewhere else while its signs are new.
        if (now != null && turn.wait(nowMs, STILL_EVERY_MS)) now.thing.play(STILL)
        val on = if (ray == null || now == null) -1 else ray.built(now.follow).signUnder(now.layout)
        under = on
        signs.resting(if (on < 0) null else now?.layout?.places?.get(on)?.center?.toVector())
        signs.advance(dt)
        if (!onScreen) placed = null
    }

    /** A click on a pane whose press held no sign, as of a touching hand: the pane's sign is taken. */
    fun tap(entity: Entity?): Boolean {
        val pane = panes.entities.indexOf(entity)
        return pane >= 0 && take(pressed.tapped(pane, out?.shown), "tap on its pane")
    }

    private fun take(choice: Choice?, how: String): Boolean {
        val o = out ?: return false
        if (choice == null) return false
        Log.i(TAG, "sign taken: ${choice.word} ($how)")
        turn.take(o.thing, choice)
        away()
        return true
    }

    private fun clear(o: Out, eye: P3, cover: SignCover?) =
        ChoiceSignClear.shift(o.layout, eye.sign(), o.follow.ahead, cover, o.follow.shift, o.follow::stage)

    fun clear() {
        turn.clear()
        away()
    }

    private fun away() {
        out = null
        under = -1
        pressed.forget()
        signs.hide()
        panes.setEnabled(false)
    }

    private fun anchor(thing: HandThing, eye: P3) = Seen.of(thing.corners, eye).within(eye, SignTurn.FAR_M)

    private fun layPanes(layout: SignLayout) {
        for ((i, entity) in panes.entities.withIndex()) {
            val sign = layout.places.getOrNull(i)
            entity.enabled = sign != null
            if (sign == null) continue
            val area = sign.signArea()
            val q = signQuat(sign.right, sign.up, sign.normal)
            val middle = sign.center + sign.up * ((area.top + area.bottom) / 2f)
            PaintedBatchRenderer.setTransform(entity, pos = middle.toVector(), scale = Vector3(area.halfW * 2f, area.top - area.bottom, PANE_THICK_M))
            entity.components[TransformComponent::class.java]?.setQuaternion(Quat(q[0], q[1], q[2], q[3]))
        }
    }

    override fun close() {
        signs.release()
        panes.release()
    }

    private fun P3.vector() = Vector3(x, y, z)

    private fun P3.sign() = SignV(x, y, z)

    private companion object {
        const val TAG = "InkweaverHands"
        const val PANE_THICK_M = 0.02f
        const val CLEAR_SOFT_SEC = 0.2f
    }
}
