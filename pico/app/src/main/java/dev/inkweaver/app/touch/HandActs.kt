package dev.inkweaver.app.touch

import dev.inkweaver.app.form.Choice
import dev.inkweaver.app.form.ChoiceSignLayout
import dev.inkweaver.app.form.SignLayout
import dev.inkweaver.app.form.SignV
import dev.inkweaver.app.form.P3
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.hypot
import kotlin.math.abs
import kotlin.math.PI
import kotlin.math.atan2

/*
 * What the hands do to things. All places are in the metres the hands are measured in; times are monotonic milliseconds.
 */

/** True when [from] is within [radius] of [target], or the hand's ray passes as near by it. */
internal fun HandPose.reaches(target: P3, radius: Float, from: P3): Boolean {
    if ((from - target).length() <= radius) return true
    val ray = aim ?: return false
    val along = (target - ray.origin).dot(ray.direction)
    return along > 0f && (ray.origin + ray.direction * along - target).length() <= radius * AIM_SHARE
}

/**
 * One hand takes hold of one thing with one gesture. Only a gesture begun at the thing takes it: a pinch that drew a
 * line or did something else before takes nothing until the hand has opened again.
 */
internal class HandGrip(private val closed: (HandPose) -> Boolean) {
    private var side: HandSide? = null
    private var last: HandPose? = null
    private var closedAt = 0L
    /** Since when each hand has been open. A hand just found reads as open until its gesture has had time to show. */
    private val open = HashMap<HandSide, Long>()
    /** Since when the holding hand has been seen open. */
    private var openSeen = -1L

    /** The last [update] let go because a hand that is seen opened; a hand that was only lost did not. */
    var released = false
        private set

    val holding: Boolean get() = side != null

    /** The holding hand, or null. A hand that is lost or opens for less than [OPEN_MS] does not let go. */
    fun update(nowMs: Long, hands: Hands, reaches: (HandPose) -> Boolean): HandPose? {
        released = false
        side?.let { held ->
            val pose = hands[held]
            if (pose != null && closed(pose)) {
                closedAt = nowMs
                openSeen = -1L
                last = pose
                return pose
            }
            val seenOpen = pose?.tracked == true
            if (!seenOpen) openSeen = -1L else if (openSeen < 0L) openSeen = nowMs
            if (nowMs - closedAt <= LET_GO_MS || seenOpen && nowMs - openSeen < OPEN_MS) return pose ?: last
            released = seenOpen
            side = null
            last = null
        }
        for (each in HandSide.entries) {
            val pose = hands[each]
            if (pose == null) open -= each
            else if (!closed(pose)) open.getOrPut(each) { nowMs }
            else if (open.remove(each)?.let { nowMs - it >= OPEN_MS } == true && pose.tracked && reaches(pose)) {
                side = each
                last = pose
                closedAt = nowMs
                openSeen = -1L
                return pose
            }
        }
        return null
    }

    /** The thing is gone: nothing is held, and a hand has to be seen open anew. */
    fun drop() {
        side = null
        last = null
        released = false
        open.clear()
    }
}

/** Where a being is: a column of [radius] at [x], [z] up to [top], and its head where it has one. */
internal data class BeingSpace(val x: Float, val z: Float, val radius: Float, val top: Float, val head: P3? = null, val headRadius: Float = 0f) {
    fun near(p: P3, margin: Float): Boolean =
        head != null && (p - head).length() <= headRadius + margin ||
            hypot(p.x - x, p.z - z) <= radius + margin && p.y >= -margin && p.y <= top + margin

    companion object {
        /** From a span of x, z, radius and, where there is a head, its x, height, z and radius. */
        fun of(span: FloatArray): BeingSpace {
            val radius = span[2]
            if (span.size < 7) return BeingSpace(span[0], span[1], radius, radius * 2f)
            return BeingSpace(span[0], span[1], radius, span[4] + span[6], P3(span[3], span[4], span[5]), span[6])
        }
    }
}

/** A hand that comes to the being touches it; while it goes on moving over it, it strokes. */
internal class HandPet {
    /** Where each hand at the being last touched it. */
    private val at = HashMap<HandSide, P3>()
    /** The hand that made the last touch [update] told. */
    var touchedBy: HandSide? = null
        private set

    /** A hand is at the being. */
    val touching: Boolean get() = at.isNotEmpty()

    /** Where it was just touched, or null. A pinching or calling hand does something else. */
    fun update(hands: Hands, being: BeingSpace?): P3? {
        if (being == null) {
            at.clear()
            return null
        }
        var touched: P3? = null
        for (side in HandSide.entries) {
            val pose = hands[side]
            val last = at[side]
            // A hand that is lost or gone away is at the being no more; a short dropout still has its pose.
            if (pose == null || last != null && !being.near(pose.palm, LEAVE_M)) {
                at -= side
                continue
            }
            val open = pose.tracked && !pose.pinch && !pose.palmUp && !pose.fist
            if (open && (if (last == null) being.near(pose.palm, ENTER_M) else (pose.palm - last).length() >= STROKE_STEP_M)) {
                at[side] = pose.palm
                touched = pose.palm
                touchedBy = side
            }
        }
        return touched
    }
}

/** What a tap of the system's pointer or pinch on the world is. */
internal enum class Tap { TOUCH, CALL }

/** What a press is for: a tap, a stroke of the being, or a line of the brush. */
internal enum class PressFor { TAP, STROKE, DRAW }

/** One press, from down to up: whatever claims it first owns it, and nothing else may act on it. */
internal class Press {
    var down = false
        private set
    private var owner: PressFor? = null
    /** The hand whose touch this press is; null for one from afar or from no hand. */
    private var by: HandSide? = null

    /** A new press [by] a touching hand. It owes nothing to what that hand did before it. */
    fun down(by: HandSide? = null) {
        down = true
        this.by = by
        owner = null
    }

    /** The owner stays until the next press: a tap is told after its press is up. */
    fun up() { down = false }

    /** True when this press is [by]'s. */
    fun claim(by: PressFor): Boolean {
        if (owner == null) owner = by
        return owner == by
    }

    /** [hand] touched the being: only its own press, while that is down, is the same act and has to be the stroke's. */
    fun stroke(hand: HandSide): Boolean = !down || by != hand || claim(PressFor.STROKE)
}

/** Only two taps on the being, one soon after the other, call it. What a tap does elsewhere is never held back. */
internal class TapRules(private val call: HandCall) {
    private var strokedMs = -ONE_ACT_MS
    fun tapped(onBeing: Boolean, nowMs: Long): Tap =
        if (!onBeing) Tap.TOUCH else if (call.tap(nowMs)) Tap.CALL else Tap.TOUCH

    /** True when a stroke at [nowMs] is due: a hand that goes on moving does not touch in every frame. */
    fun stroked(nowMs: Long): Boolean {
        if (nowMs - strokedMs < ONE_ACT_MS) return false
        strokedMs = nowMs
        return true
    }
}

/** An open palm held up calls; the call stays for a while after the hand has gone down. */
internal class HandCall {
    private var since = -1L
    private var until = -1L
    private var tapped = -1L

    /** True when this tap follows another closely: the two call, as a pointer has no palm to show. */
    fun tap(nowMs: Long): Boolean {
        val twice = tapped >= 0L && nowMs - tapped <= TWICE_MS
        tapped = if (twice) -1L else nowMs
        if (twice) call(nowMs)
        return twice
    }

    /** [eyes] is the height of the person's eyes: a palm that rests turned up lower down calls nobody. */
    fun update(nowMs: Long, hands: Hands, eyes: Float): Boolean {
        val up = HandSide.entries.any { side ->
            val pose = hands[side]
            pose != null && pose.palmUp && pose.palm.y >= eyes - BELOW_EYES_M
        }
        if (!up) since = -1L
        else {
            if (since < 0L) since = nowMs
            if (nowMs - since >= RAISED_MS) call(nowMs)
        }
        return nowMs < until
    }

    fun call(nowMs: Long) { until = nowMs + STAY_MS }

    fun reset() {
        since = -1L
        until = -1L
        tapped = -1L
    }
}

private const val AIM_SHARE = 0.7f
internal const val LET_GO_MS = 200L
/** Longer than a gesture takes to be told (90 ms). */
private const val OPEN_MS = 150L
private const val ONE_ACT_MS = 800L
private const val ENTER_M = 0.1f
private const val LEAVE_M = 0.22f
private const val STROKE_STEP_M = 0.04f

/** Where a hand that points from afar points at about the being, or null: its ray passes within a metre of it. */
internal fun HandPose.pointedAt(being: BeingSpace): P3? {
    val ray = aim ?: return null
    if (!tracked || pinch || fist || palmUp || being.near(palm, LEAVE_M)) return null
    val along = (P3(being.x, being.top / 2f, being.z) - ray.origin).dot(ray.direction)
    if (along <= 0f) return null
    val p = ray.origin + ray.direction * along
    return p.takeIf { being.near(p, POINT_WIDE_M) }
}
private const val POINT_WIDE_M = 1f
private const val BELOW_EYES_M = 0.55f
internal const val RAISED_MS = 400L
internal const val TWICE_MS = 1_500L
internal const val STAY_MS = 8_000L

/**
 * A closed hand has the thing at [at]: it is there, or it is seen on it from [eyes], for the stone floats farther off
 * than an arm reaches.
 */
internal fun fistReaches(palm: P3, eyes: P3, at: P3, reach: Float): Boolean {
    if ((palm - at).length() <= reach) return true
    val sight = (palm - eyes).unit() ?: return false
    val along = (at - eyes).dot(sight)
    return along > 0f && (eyes + sight * along - at).length() <= reach * 0.7f
}

/**
 * The sheet as it is seen: its [middle] and the middles of its [right] and [top] edges, in the hands' metres. The
 * place may stand turned and tipped, so nothing here is taken as the stage's right, up or back.
 */
internal class SheetPlane(private val middle: P3, right: P3, top: P3) {
    private val across = (right - middle).unit() ?: P3(1f, 0f, 0f)
    private val up = (top - middle).unit() ?: P3(0f, 1f, 0f)
    private val halfWide = (right - middle).length()
    private val halfHigh = (top - middle).length()
    /** Out of the sheet, to the side it is read from. */
    private val front = across.cross(up)

    /** Where [ray] meets the sheet's plane from the front, or null. */
    fun meets(ray: HandRay): P3? {
        val into = ray.direction.dot(front)
        if (into > -0.05f) return null
        val along = (middle - ray.origin).dot(front) / into
        return (ray.origin + ray.direction * along).takeIf { along > 0f }
    }

    /** Whether [ray] is on the sheet, or no farther than [spare] past an edge. */
    fun under(ray: HandRay, spare: Float): Boolean {
        val from = (meets(ray) ?: return false) - middle
        return abs(from.dot(across)) <= halfWide + spare && abs(from.dot(up)) <= halfHigh + spare
    }
}

/** A brush somewhere: where it is held, the way from its handle to its hairs, and the width of the hand it fits. */
internal data class BrushAt(val center: P3, val axis: P3, val wide: Float) {
    val across: P3 get() = axis.cross(P3(0f, 0f, 1f)).unit() ?: P3(1f, 0f, 0f)
}

/**
 * The way of a brush between its home and a hand: it is never here one moment and there the next. Turning round on the
 * way it goes back from where it is. [share] is 0 at home and 1 in the hand.
 */
internal class BrushFlight {
    var share = 0f
        private set

    fun step(dtSec: Float, toHand: Boolean) {
        val by = dtSec.coerceAtLeast(0f) / SECONDS
        share = if (toHand) minOf(1f, share + by) else maxOf(0f, share - by)
    }

    fun home() { share = 0f }

    /** On its arc between [home] and [hand], turned evenly from the one lie into the other. */
    fun at(home: BrushAt, hand: BrushAt): BrushAt {
        val k = share * share * (3f - 2f * share)
        val c = home.axis.dot(hand.axis).coerceIn(-1f, 1f)
        val side = (hand.axis - home.axis * c).unit() ?: home.across
        val turn = acos(c) * k
        val center = mix(home.center, hand.center, k) + P3(0f, ARC_M * sin(k * PI.toFloat()), 0f)
        return BrushAt(center, home.axis * cos(turn) + side * sin(turn), home.wide + (hand.wide - home.wide) * k)
    }

    companion object {
        const val SECONDS = 0.5f
        const val ARC_M = 0.12f
    }
}

/**
 * Follows the pointer: within a tenth of a second it is there, and what only trembles by less than [STILL_M] does not
 * move it.
 */
internal class Follow {
    var at: P3? = null
        private set

    fun to(target: P3, dtSec: Float): P3 {
        val old = at ?: return target.also { at = it }
        val away = target - old
        val far = away.length()
        if (far <= STILL_M) return old
        val share = (1f - exp(-dtSec / TAU_S)) * ((far - STILL_M) / far).coerceAtLeast(0.5f)
        return (old + away * share).also { at = it }
    }

    companion object {
        const val STILL_M = 0.0015f
        const val TAU_S = 0.03f
    }
}

/** The shapes the pointer's hand takes. [pinched] ones lie with the pinch on the pointer, the others with the forefinger's tip. */
internal enum class Shape(val bend: () -> HandShape, val pinched: Boolean = false) {
    POINT({ HandShape.POINT }), OPEN({ HandShape.OPEN }), PINCH({ HandShape.PINCH }, pinched = true),
    PALM_UP({ HandShape.PALM_UP }), BRUSH({ HandShape.BRUSH }, pinched = true);

    /** The joints about the point that lies on the pointer, made once. */
    val joints: List<P3> by lazy {
        val points = bend().joints()
        val anchor = if (pinched) mix(points[HandJoint.THUMB_TIP.ordinal], points[HandJoint.INDEX_TIP.ordinal], 0.5f) else points[HandJoint.INDEX_TIP.ordinal]
        points.map { it - anchor }
    }
}

/** The pointer's hand on its way from one shape into the next: there in about [BLEND_S] seconds, never at once. */
internal class LedShape {
    private val weights = FloatArray(Shape.entries.size).also { it[Shape.OPEN.ordinal] = 1f }

    fun weight(shape: Shape) = weights[shape.ordinal]

    fun step(wanted: Shape, dtSec: Float) {
        val share = 1f - exp(-dtSec / (BLEND_S / 3f))
        for (i in weights.indices) weights[i] += ((if (i == wanted.ordinal) 1f else 0f) - weights[i]) * share
    }

    fun reset() {
        weights.fill(0f)
        weights[Shape.OPEN.ordinal] = 1f
    }

    /** The right hand in this shape at [at], reaching along [way]; a calling palm turns up about that line. */
    fun pose(at: P3, way: P3): HandPose? {
        val forward = way.unit() ?: return null
        val level = forward.cross(UP).unit() ?: P3(1f, 0f, 0f)
        val top = level.cross(forward)
        val turn = PI.toFloat() * weight(Shape.PALM_UP)
        val across = level * cos(turn) + top * sin(turn)
        val normal = top * cos(turn) - level * sin(turn)
        val points = List(HandJoint.entries.size) { joint ->
            var x = 0f
            var y = 0f
            var z = 0f
            for (shape in Shape.entries) {
                val w = weights[shape.ordinal]
                if (w < 0.001f) continue
                val p = shape.joints[joint]
                x += w * p.x
                y += w * p.y
                z += w * p.z
            }
            at + across * x + normal * y + forward * z
        }
        val frame = handFrame(HandSide.RIGHT, points) ?: return null
        return HandPose(HandSide.RIGHT, points, frame.normal, tracked = false)
    }

    companion object {
        const val BLEND_S = 0.15f
    }
}

/** A thing the hand may rest on: the eight corners of its box, what it can do, and how one of those is done. */
internal class HandThing(
    val key: Any, val corners: List<P3>, val choices: List<Choice>, val play: (Choice) -> Unit,
    /** It goes about by itself: past [SignTurn.REACH_M] it is out of reach. What only stands keeps its signs from afar. */
    val being: Boolean = false,
    /** Whether what was last chosen for it still runs. */
    val busy: () -> Boolean = { false },
    val hold: ((Boolean) -> Unit)? = null,
) {
    /** The same thing with its corners told in other metres. */
    fun at(corners: List<P3>) = HandThing(key, corners, choices, play, being, busy, hold)
}

/** The corners of a box at rest, made [scale] times as large, turned by [yaw] and put at [x], [y], [z]. */
internal fun corners(
    minX: Float, minY: Float, minZ: Float, maxX: Float, maxY: Float, maxZ: Float,
    x: Float = 0f, y: Float = 0f, z: Float = 0f, yaw: Float = 0f, scale: Float = 1f,
): List<P3> {
    val c = cos(yaw); val s = sin(yaw)
    return List(8) { i ->
        val px = if (i and 1 == 0) minX else maxX
        val py = if (i and 2 == 0) minY else maxY
        val pz = if (i and 4 == 0) minZ else maxZ
        P3(x + (px * c + pz * s) * scale, y + py * scale, z + (pz * c - px * s) * scale)
    }
}

/** A thing as the eye sees it: [top] the middle of it at its highest, [halfWidth] half of how wide it looks. */
internal class Seen(val top: P3, val bottom: Float, val halfWidth: Float) {
    /** The same to the eye, but no farther off than [far]: there its signs hang, before the hills and the mist. */
    fun within(eye: P3, far: Float): Seen {
        val away = (top - eye).length()
        if (away <= far) return this
        val k = far / away
        return Seen(eye + (top - eye) * k, eye.y + (bottom - eye.y) * k, halfWidth * k)
    }

    companion object {
        fun of(corners: List<P3>, eye: P3): Seen {
            val top = corners.maxOf { it.y }
            val mid = P3((corners.minOf { it.x } + corners.maxOf { it.x }) / 2f, top, (corners.minOf { it.z } + corners.maxOf { it.z }) / 2f)
            val right = P3(eye.z - mid.z, 0f, mid.x - eye.x).unit() ?: P3(1f, 0f, 0f)
            return Seen(mid, corners.minOf { it.y }, corners.maxOf { abs((it - mid).dot(right)) })
        }
    }
}

/** How far along [ray] it meets the upright shape of [seen]; null where it passes by. */
internal fun HandRay.meets(seen: Seen): Float? {
    val along = (P3(seen.top.x, (seen.top.y + seen.bottom) / 2f, seen.top.z) - origin).dot(direction)
    if (along <= 0f) return null
    val p = origin + direction * along
    return along.takeIf { hypot(p.x - seen.top.x, p.z - seen.top.z) <= seen.halfWidth && p.y >= seen.bottom && p.y <= seen.top.y }
}

/** The sign of [layout] that [ray] goes through, or -1. */
internal fun HandRay.signUnder(layout: SignLayout): Int = layout.places.indices.firstOrNull { i ->
    val sign = layout.places[i]
    val normal = sign.normal.p3()
    val into = direction.dot(normal)
    val along = if (into > -0.05f) 0f else (sign.center.p3() - origin).dot(normal) / into
    val at = origin + direction * along
    along > 0f && ChoiceSignLayout.resting(layout, SignV(at.x, at.y, at.z)) == i
} ?: -1

private fun SignV.p3() = P3(x, y, z)

/** The part of the view that a thing and its signs take, in angles from [eye]: in it the signs stay out. */
internal class SignRoom(private val eye: P3, seen: Seen, private val layout: SignLayout) {
    private val ahead = P3(seen.top.x - eye.x, 0f, seen.top.z - eye.z).unit() ?: P3(0f, 0f, -1f)
    private val right = P3(-ahead.z, 0f, ahead.x)
    private val far = (seen.top - eye).length()
    private val across: ClosedFloatingPointRange<Float>
    private val up: ClosedFloatingPointRange<Float>

    init {
        val points = ArrayList<P3>()
        for (side in listOf(-seen.halfWidth, seen.halfWidth)) {
            points += seen.top + right * side
            points += P3(seen.top.x, seen.bottom, seen.top.z) + right * side
        }
        for (sign in layout.places) for (side in listOf(-sign.halfW, sign.halfW)) {
            val middle = sign.center.p3() + sign.right.p3() * side
            points += middle + sign.up.p3() * (sign.glyphH / 2f)
            points += middle - sign.up.p3() * (sign.glyphH / 2f + sign.wordGap + sign.wordH)
        }
        val angles = points.map(::angles)
        across = angles.minOf { it.first }..angles.maxOf { it.first }
        up = angles.minOf { it.second }..angles.maxOf { it.second }
    }

    private fun angles(at: P3): Pair<Float, Float> {
        val v = at - eye
        val a = v.dot(ahead); val r = v.dot(right)
        return atan2(r, a) to atan2(v.y, hypot(a, r))
    }

    /** Whether the hand on [ray] is on the thing, on its signs or on the way between. */
    fun holds(ray: HandRay): Boolean {
        val (a, u) = angles(ray.origin + ray.direction * far)
        // A sign under the hand is grown and reaches a little past the room.
        return a in across && u in up || ray.signUnder(layout) >= 0
    }
}

/**
 * Which thing's signs are out. They come after the hand has rested [REST_MS] on a thing and go [LEAVE_MS] after it has
 * left the thing, its signs and the way between. One thing at a time.
 */
internal class HandRest {
    var shown: Any? = null
        private set
    private var on: Any? = null
    private var since = 0L
    private var leftAt: Long? = null
    /** Its sign was just clicked: no signs again before the hand has left it. */
    private var spent: Any? = null

    /**
     * [under] is the thing the ray is on. [among] says that it is on the shown thing's signs or the way to them: the way
     * may cross another thing. [blocked]: the brush or a seal is in the hand.
     */
    fun step(nowMs: Long, under: Any?, among: Boolean, blocked: Boolean, leaveMs: Long = LEAVE_MS): Any? {
        if (blocked) { clear(); return null }
        if (under != spent) spent = null
        val kept = shown != null && (among || under == shown)
        val resting = under.takeUnless { kept || it == spent }
        if (resting != on) { on = resting; since = nowMs }
        if (shown != null) {
            if (kept) leftAt = null
            else if (nowMs - (leftAt ?: nowMs.also { leftAt = it }) >= leaveMs) shown = null
        }
        // Another thing's signs wait until these have had their time to leave.
        if (shown == null && on != null && nowMs - since >= REST_MS) { shown = on; on = null; leftAt = null }
        return shown
    }

    /** A sign of the shown thing was clicked. */
    fun took() {
        spent = shown
        shown = null
        on = null
        leftAt = null
    }

    fun clear() {
        shown = null
        on = null
        leftAt = null
        spent = null
    }

    companion object {
        const val REST_MS = 500L
        const val LEAVE_MS = 800L
    }
}

/**
 * Whose signs are out and what may be asked of it (IW-479). Nothing gets signs while the act chosen from them still runs,
 * and no being out of reach. [HandRest] says how the hand brings them out and puts them away. [step] once per frame.
 */
internal class SignTurn {
    private val rest = HandRest()
    private val acting = HashSet<Any>()
    private var out: Any? = null
    private var waitAt = 0L
    private var waitUntil = 0L
    private class Hold(val thing: HandThing, var leftAt: Long = Long.MIN_VALUE)
    private val held = ArrayList<Hold>()

    /** The thing whose signs are to be out. [among] includes the way from it to its signs. */
    fun step(nowMs: Long, ray: HandRay?, eye: P3, things: List<HandThing>, among: Boolean, blocked: Boolean): HandThing? {
        acting.retainAll { key -> things.any { it.key == key && it.busy() } }
        var previous: HandThing? = null
        var under: HandThing? = null
        var signUnder: HandThing? = null
        var nearest = Float.POSITIVE_INFINITY
        var nearestSign = Float.POSITIVE_INFINITY
        for (i in things.indices) {
            val thing = things[i]
            if (thing.being && outOfReach(thing, eye)) continue
            val free = thing.key !in acting
            if (free && thing.key == out) previous = thing
            val hit = ray?.meets(Seen.of(thing.corners, eye)) ?: continue
            if (hit < nearest) { nearest = hit; under = thing }
            if (free && hit < nearestSign) { nearestSign = hit; signUnder = thing }
        }
        if (out != null && previous == null) rest.clear()
        val inRoom = !blocked && ray != null && among && previous != null
        updateHolds(nowMs, if (inRoom) previous else under, things)
        val key = rest.step(nowMs, signUnder?.key, inRoom, blocked,
            leaveMs = if (previous?.hold != null) HOLD_LEAVE_MS else HandRest.LEAVE_MS)
        val shown = if (key == previous?.key) previous else signUnder?.takeIf { it.key == key }
        if (shown?.hold != null) waitUntil = 0L
        else if (shown != null && shown.key != out) { waitAt = nowMs; waitUntil = nowMs + WAIT_FOR_MS }
        out = shown?.key
        return shown
    }

    private fun updateHolds(nowMs: Long, focus: HandThing?, things: List<HandThing>) {
        var newFocus = focus?.hold != null
        for (i in held.lastIndex downTo 0) {
            val entry = held[i]
            val key = entry.thing.key
            if (key == focus?.key) {
                entry.leftAt = Long.MIN_VALUE
                newFocus = false
            } else if (entry.leftAt == Long.MIN_VALUE) entry.leftAt = nowMs
            var present = false
            for (j in things.indices) if (things[j].key == key) { present = true; break }
            if (!present || entry.leftAt != Long.MIN_VALUE && nowMs - entry.leftAt >= HOLD_LEAVE_MS) {
                entry.thing.hold?.invoke(false)
                held.removeAt(i)
            } else entry.thing.hold?.invoke(key !in acting)
        }
        if (focus == null || !newFocus) return
        held += Hold(focus)
        focus.hold?.invoke(focus.key !in acting)
    }

    /** Whether to tell the thing with the signs to stand still now; after [WAIT_FOR_MS] it goes on living. */
    fun wait(nowMs: Long, everyMs: Long): Boolean {
        if (out == null || nowMs < waitAt || nowMs >= waitUntil) return false
        waitAt = nowMs + everyMs
        return true
    }

    /** A sign of [thing] was taken: it does that, and is left to it until it is over. */
    fun take(thing: HandThing, choice: Choice) {
        rest.took()
        out = null
        acting += thing.key
        thing.hold?.invoke(false)
        thing.play(choice)
    }

    fun clear() {
        rest.clear()
        out = null
        waitUntil = 0L
        for (i in held.indices) held[i].thing.hold?.invoke(false)
        held.clear()
    }

    private fun outOfReach(thing: HandThing, eye: P3): Boolean {
        // Along the ground and to its nearest side: a large one is not farther off for being large, whichever way it faces.
        return (0..3).minOf { i ->
            val a = thing.corners[FOOT[i]]; val b = thing.corners[FOOT[(i + 1) % 4]]
            val x = b.x - a.x; val z = b.z - a.z
            val k = (((eye.x - a.x) * x + (eye.z - a.z) * z) / (x * x + z * z).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
            hypot(a.x + x * k - eye.x, a.z + z * k - eye.z)
        } > REACH_M
    }

    companion object {
        /** Signs never hang farther than this; those of a thing farther off hang before it. */
        const val FAR_M = 6f
        /** A being this far off has gone away. Where it stands at first, and wherever a hand finds it nearby, it has signs. */
        const val REACH_M = 15f
        const val WAIT_FOR_MS = 12_000L
        private const val HOLD_LEAVE_MS = 1_000L
        private val FOOT = intArrayOf(0, 1, 5, 4)
    }
}
