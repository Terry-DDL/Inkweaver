package dev.inkweaver.app.touch

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/** How a body that stands on legs holds itself. */
enum class Stand { UP, SIT, LIE, CROUCH, REAR }

/**
 * The bones of a body that stands on legs (IW-106), in its own space: `+x` is forward, `y` is up, drawn units.
 * [trunk] holds x, y, z of the joints along the trunk from the pelvis to the chest. Bones are numbered: the trunk
 * pieces, then neck and head, then upper leg, lower leg and foot of every leg, then every piece of every chain.
 */
class BodySpec(
    val trunk: FloatArray,
    /** x, y, z of the middle of the head, or null when it has none. */
    val head: FloatArray?,
    val legs: List<Leg>,
    val chains: List<Chain>,
    /** The point of the body that stands over its place in the world. */
    val pivotX: Float,
    val pivotZ: Float,
    /** How steeply the trunk may rise toward its front before what trails behind goes into the ground. */
    val rearSlope: Float = Float.MAX_VALUE,
    val heads: List<Head> = if (head == null) emptyList()
        else listOf(Head(head, trunk.copyOfRange(trunk.size - 3, trunk.size), trunk.size / 3 - 2)),
    /** The height of the ground under the drawn body. */
    val ground: Float = 0f,
    /** The lowest skin of the trunk between the legs as drawn, or NaN when nothing is known of the skin. */
    val belly: Float = Float.NaN,
) {
    /** [root] is the point where this neck joins its trunk piece. */
    class Head(val center: FloatArray, val root: FloatArray, val trunkPiece: Int)

    /** [trunkPiece] carries the hip. [pole] is the way the knee bends. */
    class Leg(val trunkPiece: Int, val hip: FloatArray, val knee: FloatArray, val ankle: FloatArray, val pole: FloatArray) {
        var upper = distance(hip, knee)
            private set
        val lower = distance(knee, ankle)
        internal val usable get() = upper.isFinite() && lower.isFinite() &&
            upper >= MIN_SEGMENT && lower >= MIN_SEGMENT && pole.all(Float::isFinite)

        /** Moves the point the leg turns about to where its shell's round head is (IW-116). */
        fun turnAbout(x: Float, y: Float, z: Float) {
            val newUpper = distance(floatArrayOf(x, y, z), knee)
            if (!newUpper.isFinite() || newUpper < MIN_SEGMENT) return
            hip[0] = x; hip[1] = y; hip[2] = z
            upper = newUpper
        }
    }

    /** What hangs or sticks out: [joints] holds x, y, z of each joint; it turns with the bone [parent]. */
    class Chain(val parent: Int, val joints: FloatArray) {
        val pieces get() = joints.size / 3 - 1
    }

    val trunkPieces = trunk.size / 3 - 1
    val neckBone = trunkPieces
    val headBone = trunkPieces + 1
    val firstLegBone = trunkPieces + 2 * heads.size
    val firstChainBone = firstLegBone + 3 * legs.size
    val boneCount = firstChainBone + chains.sumOf { it.pieces }

    /** The length of a leg, the measure of every speed and step. */
    /** How far the foot of a leg was drawn over the ground, beyond the thickness of a paw. */
    internal fun footGap(l: Leg) = (l.ankle[1] - ground - PAW * (l.upper + l.lower)).coerceAtLeast(0f)

    val legLength = if (legs.isEmpty()) 0.05f else legs.map { it.upper + it.lower }.average().toFloat().coerceAtLeast(0.05f)
    internal val canWalk get() = legs.isNotEmpty() && legs.all { it.usable } && legLength.isFinite() &&
        pivotX.isFinite() && pivotZ.isFinite() && trunk.all(Float::isFinite)

    companion object {
        internal const val MIN_SEGMENT = 0.001f
        /** How high over the ground an ankle may be drawn and still stand on it, in leg lengths. */
        private const val PAW = 0.2f

        fun distance(a: FloatArray, b: FloatArray) = sqrt((a[0] - b[0]).pow(2) + (a[1] - b[1]).pow(2) + (a[2] - b[2]).pow(2))
    }
}

/** A value that goes to where it is wanted as a critically damped spring does; exact for any length of frame. */
internal class Eased(var at: Float = 0f) {
    internal var rate = 0f

    fun to(want: Float, quick: Float, dt: Float): Float {
        val e = exp(-quick * dt)
        val d = at - want
        val b = rate + quick * d
        at = want + (d + b * dt) * e
        rate = (rate - quick * b * dt) * e
        return at
    }

    fun set(v: Float) { at = v; rate = 0f }
}

/**
 * Walks a [BodySpec] over the ground (IW-106). The body follows a goal no faster than its legs allow; every foot is
 * planted at a place in the world and stays there until it lifts and swings to the next one; the trunk takes its height,
 * tilt and sway from the feet that carry it, the knees are solved from hip and foot. All bones are rigid. Ideas after
 * Hecker et al., "Real-time Motion Retargeting to Highly Varied User-Created Morphologies" (2008); no code of it.
 */
/** How fast legs fold, in the swings a leg of its length makes in a second. */
private const val TUCK = 1.5f

class Walker(val spec: BodySpec) {
    private val canWalk = spec.canWalk
    /** [rise] is how much higher its hip stands once the body has got up from a folded pose; [side] its way out from the middle. */
    internal class Foot(val leg: BodySpec.Leg, val rise: Float, val gap: Float, private val grow: Float = 1f) {
        /** How far the body has got up, 0 as drawn to 1. */
        var up = 0f
        /** How far the foot has come in under the hip, 0 as drawn to 1: it does so before the body rises. */
        var gathered = 0f
        var x = 0f
        var z = 0f
        var lift = 0f
        var pitch = 0f
        var heading = 0f
        var swinging = false
        var fromX = 0f
        var fromZ = 0f
        var fromHeading = 0f
        /** Where it will come down. */
        var toX = 0f
        var toZ = 0f
        /** How far the swing is, 0 to 1. */
        var s = 0f
        /** The way its knee turns out of the ground. */
        var side = 1f
        /** How far it is turned so. */
        val knee = Eased()
        /** How long it has stood, in cycles. */
        var stood = 1f
        /** How much of the body it carries, 0 to 1: it takes the weight after it lands and gives it away before it lifts. */
        var load = 1f
        /** Where the hip is over the body as posed last. */
        var hipX = leg.hip[0]
        var hipZ = leg.hip[2]
        /** How far over the ground the leg can be from under its hip at the height the body walks at. */
        var free = 0f

        // A walking leg needs room to reach fore and aft, so the body stands a little lower over it than drawn.
        val length = (leg.upper + leg.lower) * grow
        /** How much longer than drawn its bones are now. */
        val stretched get() = 1f + (grow - 1f) * up
        private val drawnHigh = (leg.hip[1] - leg.ankle[1]).coerceAtLeast(0f)
        internal val high = drawnHigh + rise + gap
        internal val room = min(high, 0.885f * length)
        private val walkSink = high - room
        /** In a run it goes lower still, to reach farther. */
        private val runRoom = min(high, 0.81f * length)
        private val runSink = high - runRoom
        private val walkReach = reachAt(room)
        private val runReach = reachAt(runRoom)
        private val keep: Float
        private val walkStroke: Float
        private val runStroke: Float
        /** How far the body is from a walk to a run. */
        var run = 0f
        /** How much lower than drawn the hip is held. */
        val sink get() = Gait.mix(walkSink, runSink, run)
        /** How far over the ground it can be from under its hip at that height. */
        val reach get() = Gait.mix(walkReach, runReach, run)
        /** How far it goes to the front and to the back of its place. */
        val stroke get() = Gait.mix(walkStroke, runStroke, run)
        /** How it stood turned over its toe when it lifted. */
        var fromPitch = 0f
        private fun reachAt(room: Float) = sqrt(max(STRAIGHT * STRAIGHT * length * length - room * room, 0.04f * length * length))

        init {
            val ox = leg.ankle[0] - leg.hip[0]
            val oz = leg.ankle[2] - leg.hip[2]
            // A foot drawn far out leaves no room to step: it stands nearer, at most at 0.6 of its reach.
            keep = min(1f, 0.6f * walkReach / hypot(ox, oz).coerceAtLeast(1e-4f))
            walkStroke = sqrt(walkReach * walkReach - (oz * keep) * (oz * keep)) - abs(ox * keep)
            runStroke = sqrt(runReach * runReach - (oz * keep) * (oz * keep)) - abs(ox * keep)
        }

        // A folded leg has its foot far out; on its feet it has it under the hip.
        private val folded = (rise / (0.2f * length).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
        private fun under(out: Float) = out * Gait.mix(1f, keep * (1f - 0.7f * folded), gathered)
        val homeX get() = leg.hip[0] + under(leg.ankle[0] - leg.hip[0])
        val homeZ get() = leg.hip[2] + under(leg.ankle[2] - leg.hip[2])
    }

    /** Where the body is in the world and which way its front points, as `atan2(z, x)`. */
    var x = 0f; internal set
    var z = 0f; internal set
    var heading = 0f; internal set
    var speed = 0f; internal set
    internal var turn = 0f
    internal var velX = 0f
    internal var velZ = 0f
    /** The velocity and the turn the feet aim by: a jolt of the body does not reach them. */
    internal val aimX = Eased()
    internal val aimZ = Eased()
    internal val aimTurn = Eased()
    /** How far it still goes: the last step does not pass the goal. */
    internal var toGo = 0f
    internal var toTurn = 0f
    internal var started = false
    internal var going = false
    internal var backing = false
    internal var phase = 0f
    /** Cycles a second of the legs. */
    internal var rate = 0f
    /** The gait asked for, and the one between the gaits it is in. */
    internal var gear = 0
    internal var pace = 0f
    internal var size = 1f
    internal var clock = 0f
    internal var pose = Stand.UP
    internal var poseAmount = 0f
    internal var headTurn = 0f
    /** 0 standing as drawn, 1 walking. */
    internal val stepping = Eased()
    internal val dyRear = Eased()
    internal val dyFront = Eased()
    internal val swayRear = Eased()
    internal val swayFront = Eased()
    internal val roll = Eased()
    internal val yawRear = Eased()
    internal val yawFront = Eased()
    internal val lean = Eased()
    internal val bend = Eased()
    internal val headUp = Array(spec.heads.size) { Eased() }
    /** How far the trunk comes down at once for a leg at its end. */
    internal var give = 0f
    /** How far its two ends come up for a leg that cannot fold more. */
    internal val rise = FloatArray(2)
    internal val giving = Eased()

    /**
     * Legs that do not reach out of their trunk (IW-196): how much longer each gets and how high that lifts the body, so
     * that under the belly is as much room as half the trunk is deep, as under a standing beast,
     * and half a leg at least.
     */
    private val grown: Pair<FloatArray, Float> = run {
        val none = FloatArray(spec.legs.size) { 1f } to 0f
        val clear = spec.belly - spec.ground
        if (!canWalk || !spec.belly.isFinite() || spec.legs.any(::sprawls)) return@run none
        // One that lies: folded, or flat on its belly. One that stands has its legs as drawn.
        val natural = spec.legs.map { standingRise(it) }
        if (natural.max() <= FOLDED * spec.legLength && clear >= LYING * spec.legLength) return@run none
        val spine = (0..spec.trunkPieces).map { spec.trunk[it * 3 + 1] }.average().toFloat()
        val half = max(0f, spine - spec.belly)
        if (clear + natural.min() >= max(spec.legLength * CLEAR, half)) return@run none
        val thinner = NARROW_UP * half
        fun high(l: BodySpec.Leg) = (l.hip[1] - l.ankle[1]).coerceAtLeast(0f) + spec.footGap(l)
        val grow = FloatArray(spec.legs.size) { 1f }
        var lift = 0f
        repeat(4) {
            val need = max(spec.legLength * grow.average().toFloat() * CLEAR, half) - clear - thinner
            for ((i, l) in spec.legs.withIndex()) grow[i] = ((high(l) + need) / (STAND * (l.upper + l.lower))).coerceIn(1f, MOST_GROWN)
            lift = max(0f, min(need, spec.legs.indices.minOf { STAND * (spec.legs[it].upper + spec.legs[it].lower) * grow[it] - high(spec.legs[it]) }))
        }
        grow to lift
    }
    internal val feet = spec.legs.mapIndexed { i, it -> Foot(it, max(standingRise(it), grown.second), spec.footGap(it), grown.first[i]) }
    /** How much narrower from below the trunk of one that stood up from lying is, 0 to 1. */
    internal val narrows = if (grown.second > 0f) 1f else 0f
    /** How much higher the rear and the front end stand once it is up: as far as the least folded leg of that end lets it. */
    internal val riseEnd = FloatArray(2).also { ends ->
        if (feet.isEmpty()) return@also
        val middle = 0.5f * (feet.minOf { it.leg.hip[0] } + feet.maxOf { it.leg.hip[0] })
        val rear = feet.filter { it.leg.hip[0] <= middle }.minOfOrNull { it.rise }
        val front = feet.filter { it.leg.hip[0] > middle }.minOfOrNull { it.rise }
        ends[0] = rear ?: front ?: 0f
        ends[1] = front ?: ends[0]
    }
    /** Whether it was drawn lying, sitting or crouched: then it gets up, and lies down again to rest. */
    val folds = max(riseEnd[0], riseEnd[1]) > FOLDED * spec.legLength
    /** How far it has got up, 0 as drawn to 1. */
    var risen = if (folds) 0f else 1f
        private set
    private var still = 0f
    init { for (f in feet) { f.up = risen; f.gathered = risen } }
    /** How high the body has come, 0 as drawn to 1: the feet come in first, then it rises. */
    internal val stood get() = smooth((risen - FEET_FIRST) / (1f - FEET_FIRST))

    /** A knee drawn over the hip and out to the side, as a spider's; one over the hip fore and aft is a sitting leg. */
    private fun sprawls(l: BodySpec.Leg) = l.knee[1] > l.hip[1] &&
        max(abs(l.knee[2] - spec.pivotZ), abs(l.ankle[2] - spec.pivotZ)) - abs(l.hip[2] - spec.pivotZ) > SPRAWL * (l.upper + l.lower)

    /**
     * How much higher the hip of a leg can stand than drawn. A leg that reaches out to the side or whose knee is drawn
     * over its hip, as a spider's, stands so; any other opens until it is as straight as a walking leg.
     */
    private fun standingRise(l: BodySpec.Leg): Float {
        if (sprawls(l)) return 0f
        val length = l.upper + l.lower
        val out = max(0f, abs(l.ankle[2] - spec.pivotZ) - abs(l.hip[2] - spec.pivotZ))
        val stand = sqrt(max(0f, (STAND * length).pow(2) - out * out))
        return max(0f, stand - (l.hip[1] - l.ankle[1]) - spec.footGap(l))
    }

    /** It gets up after the first sight and to go anywhere; having stood about for a while it lies down as drawn. */
    private fun rising(h: Float, far: Boolean, stand: Stand, aloft: Boolean, hurry: Boolean) {
        if (!folds) return
        val busy = going || far || aloft || hurry
        still = if (busy) 0f else still + h
        val rest = !aloft && !hurry && leapSec < 0f && (clock < FIRST_SIGHT ||
            !going && !far && (stand == Stand.LIE || stand == Stand.SIT || still % (AWAKE + ASLEEP) > AWAKE))
        val step = h / (if (narrows > 0f) SLOW_RISE_SEC else RISE_SEC) * if (hurry) 2.5f else 1f
        risen = (risen + if (rest) -step else step).coerceIn(0f, 1f)
        for (f in feet) {
            val was = f.gathered
            f.up = stood
            f.gathered = smooth(risen / FEET_FIRST)
            // Coming in or going out, a foot is drawn over the ground, a little off it, not stepped.
            if (f.gathered != was) {
                f.x = worldX(f.homeX, f.homeZ, x, heading); f.z = worldZ(f.homeX, f.homeZ, z, heading); f.heading = heading
                f.swinging = false; f.pitch = 0f
                f.lift = 4f * f.gathered * (1f - f.gathered) * DRAWN_IN_LIFT * f.length * size
            }
        }
    }

    /** Whether it gets about in leaps (IW-196), two or three in a row. */
    var leaps = false
    /** Seconds into the leap it is making, or negative. */
    internal var leapSec = -1f
    private var leapsLeft = 0
    private var leapWait = 0f
    private var series = 0
    private var leapWay = 0f
    private var leapFar = 0f
    /** How far from where it is wanted its leaps have left it. */
    private var offX = 0f
    private var offZ = 0f
    /** The body from end to end, the measure of a leap: it goes about one far and half one high. */
    private val bodyLength = max(spec.trunk[spec.trunk.size - 3] - spec.trunk[0], spec.legLength)
    /** As long as a fall from that height takes, and never so short that nobody sees it. */
    private val flightSec get() = max(LEAST_FLIGHT, 2f * sqrt(2f * LEAP_HIGH * bodyLength * size / G))
    /** How far through the air it is, 0 to 1; negative with its feet down. */
    internal val flight get() = if (leapSec < GATHER_SEC || leapSec >= GATHER_SEC + flightSec) -1f else (leapSec - GATHER_SEC) / flightSec
    /** How far through its landing it is, 0 to 1; negative otherwise. */
    internal val landing get() = if (leapSec < GATHER_SEC + flightSec) -1f else min(1f, (leapSec - GATHER_SEC - flightSec) / LAND_SEC)
    /** What a leap does to the trunk just now: how high over the ground, how low it crouches, how much higher its front, how long. */
    internal var air = 0f
    internal var crouched = 0f
    internal var tilted = 0f
    internal var drawnOut = 1f

    /** One frame of leaping; false when it walks or stands. */
    private fun leap(h: Float, goalX: Float, goalZ: Float, may: (Float, Float) -> Boolean, can: Boolean): Boolean {
        if (leapSec < 0f) {
            if (!can) { leapsLeft = 0; return false }
            leapWait -= h
            val dx = goalX - x
            val dz = goalZ - z
            val away = hypot(dx, dz)
            val one = bodyLength * size
            if (leapsLeft == 0) {
                if (leapWait > 0f && away + hypot(offX, offZ) < 1.5f * one) return false
                leapsLeft = if (series++ % 2 == 0) 3 else 2
            }
            // Back to where it is wanted when it is off, else straight on.
            val back = hypot(goalX - offX - x, goalZ - offZ - z)
            val home = back > 0.6f * one
            leapWay = if (home) atan2(goalZ - offZ - z, goalX - offX - x) else heading
            leapFar = if (home) min(one, back) else one
            if (!may(x + leapFar * cos(leapWay), z + leapFar * sin(leapWay))) leapFar = 0f
            leapSec = 0f
        }
        val before = flight
        leapSec += h
        val s = flight
        val high = bodyLength * LEAP_HIGH
        // Crouching and tipping together take no more than half of what the lowest hip stands high.
        val stands = feet.minOf { it.room }
        val tip = min(bodyLength * LEAP_TIP, stands * LEAP_TIP_MOST)
        val dip = stands * LEAP_DIP
        air = 0f; crouched = 0f; tilted = 0f; drawnOut = 1f
        if (leapSec < GATHER_SEC) {
            val u = leapSec / GATHER_SEC
            crouched = dip * sin(HALF * u)
            tilted = tip * u * u
        } else if (s >= 0f) {
            air = 4f * high * s * (1f - s)
            crouched = dip * (1f - smooth(4f * s))
            tilted = tip * cos((PI * s).toFloat())
            drawnOut = 1f + LEAP_STRETCH * sin((PI * s).toFloat())
            // It turns in the air: planted feet would be wrung.
            heading += wrap(leapWay - heading) * min(1f, h / (flightSec * (1f - s) + h))
            val go = leapFar / flightSec * h
            x += go * cos(leapWay); z += go * sin(leapWay)
        } else {
            val v = landing
            crouched = dip * sin((PI * v).toFloat())
            tilted = -tip * (1f - v)
            drawnOut = 1f - 0.5f * LEAP_STRETCH * sin((PI * v).toFloat())
        }
        speed = if (s >= 0f) leapFar / flightSec else 0f
        velX = 0f; velZ = 0f; turn = 0f; going = false
        // In the air and at the moment it comes down its feet go with it.
        if (s >= 0f || before >= 0f) for (f in feet) {
            f.x = worldX(f.homeX, f.homeZ, x, heading); f.z = worldZ(f.homeX, f.homeZ, z, heading); f.heading = heading
            f.swinging = false; f.lift = 0f; f.pitch = 0f; f.load = 1f
        }
        if (leapSec >= GATHER_SEC + flightSec + LAND_SEC) {
            leapSec = -1f; crouched = 0f; tilted = 0f; drawnOut = 1f
            offX = x - goalX + offX; offZ = z - goalZ + offZ
            if (--leapsLeft == 0) leapWait = LEAP_GAP
        }
        return true
    }

    internal val legHeight = if (feet.isEmpty()) 0.02f else
        spec.legs.map { it.hip[1] - it.ankle[1] }.average().toFloat().coerceAtLeast(0.02f)
    internal val gait = Gait(spec.legs, spec.pivotZ, spec.legLength, abs(spec.trunk[spec.trunk.size - 3] - spec.trunk[0]))
    /** 0 walking, 1 at a full run; stays 0 for a build that cannot. */
    internal var running = 0f
    /** How high it flies at this moment, in drawn units. */
    internal var hop = 0f
    /** The shortest stroke of any foot, in drawn units. */
    internal val stroke get() = feet.minOfOrNull { it.stroke } ?: spec.legLength
    /** How far the farthest foot is from the middle: turning is walking for it. */
    internal val round = feet.maxOfOrNull { hypot(it.homeX - spec.pivotX, it.homeZ - spec.pivotZ) } ?: 0f

    /** Twelve numbers a bone: a rotation by rows and a shift, so that a drawn point p goes to R p + t. */
    val bones = FloatArray(spec.boneCount * 12)
    /** Hip, knee and ankle of every leg as posed, for drawing and measuring. */
    val joints = FloatArray(spec.legs.size * 9)
    /** The trunk joints as posed. */
    val spine = FloatArray(spec.trunk.size)
    /** True for every leg whose foot stands. */
    fun planted(leg: Int) = !feet[leg].swinging && !raised(feet[leg]) && flight < 0f
    /** Whether a foot hangs from the body: in the air, or in front of one that rears. */
    internal fun raised(f: Foot) = hanging || (pose == Stand.REAR && poseAmount > 0f && f.leg.hip[0] > 0.5f * (spec.trunk[0] + spec.trunk[spec.trunk.size - 3]))
    internal var hanging = false
    /** 0 with the feet down, 1 tucked in the air: a leap folds and unfolds the legs, it does not switch them. */
    internal var tucked = 0f
    /** How much of the whole fold happens in [h] seconds. */
    internal fun foldIn(h: Float) = TUCK * sqrt(G / (spec.legLength * size)) * h
    /** How low the trunk stood when the feet last did. */
    internal var stoodLow = 0f
    fun footX(leg: Int) = feet[leg].x
    fun footZ(leg: Int) = feet[leg].z
    /** How many feet the gait of this moment asks to stand at least. */
    val mustStand: Int get() = if (hanging || flight >= 0f || pose == Stand.REAR) 0 else owed
    internal var owed = 0
    /** Times a planted foot was farther from its hip than the leg is long. */
    var overReached = 0; internal set

    init {
        for (i in 0 until spec.boneCount) identity(i)
    }

    fun reset() {
        started = false; going = false; backing = false; speed = 0f; turn = 0f; velX = 0f; velZ = 0f; phase = 0f; rate = 0f
        gear = 0; pace = 0f; pose = Stand.UP; poseAmount = 0f; tucked = 0f; headTurn = 0f; overReached = 0
        for (e in listOf(stepping, dyRear, dyFront, swayRear, swayFront, roll, yawRear, yawFront, lean, bend, aimX, aimZ, aimTurn, giving)) e.set(0f)
        for (spring in headUp) spring.set(0f)
        risen = if (folds) 0f else 1f; still = 0f; clock = 0f
        for (f in feet) { f.up = risen; f.gathered = risen }
        running = 0f; hop = 0f
        leapSec = -1f; leapsLeft = 0; leapWait = 0f; series = 0; offX = 0f; offZ = 0f; air = 0f; crouched = 0f; tilted = 0f; drawnOut = 1f
        for (f in feet) { f.run = 0f; f.fromPitch = 0f; f.swinging = false; f.lift = 0f; f.pitch = 0f; f.load = 1f; f.knee.set(0f) }
    }

    internal fun worldX(px: Float, pz: Float, atX: Float, atH: Float) = atX + size * ((px - spec.pivotX) * cos(atH) - (pz - spec.pivotZ) * sin(atH))
    internal fun worldZ(px: Float, pz: Float, atZ: Float, atH: Float) = atZ + size * ((px - spec.pivotX) * sin(atH) + (pz - spec.pivotZ) * cos(atH))

    /** How far a standing foot is, over the ground, from under its hip, were the body there. */
    internal fun off(f: Foot, atX: Float, atZ: Float, atH: Float) =
        hypot(f.x - worldX(f.hipX, f.hipZ, atX, atH), f.z - worldZ(f.hipX, f.hipZ, atZ, atH)) / size

    /** How far a foot is from its place under the body. */
    internal fun astray(f: Foot) = hypot(worldX(f.homeX, f.homeZ, x, heading) - f.x, worldZ(f.homeX, f.homeZ, z, heading) - f.z) / size

    /**
     * One frame toward the goal. [k] is the size of the body in the world, [urgent] 0 for calm, 1 to hurry, 2 to flee
     * or chase. [headYaw] turns the head in the body's space, [ground] is the height of the drawn ground, [stones]
     * are places no foot is set on. With [aloft] the feet hang from the body.
     */
    /** How much of its whole body goes with a gait of legs together, and of one in pairs (IW-194), 0 to 1. */
    var bounding = 0f
    var rocking = 0f
    /** A gesture on top of the pose: how much higher the front and the back stand, a sway, and the neck bent down. */
    var gestureFront = 0f
    var gestureRear = 0f
    var gestureSide = 0f
    var gestureHead = 0f
    fun step(
        dt: Float, goalX: Float, goalZ: Float, goalHeading: Float, k: Float, urgent: Int = 0,
        stand: Stand = Stand.UP, headYaw: Float = 0f, aloft: Boolean = false,
        ground: (Float, Float) -> Float = FLAT, stones: List<Obstacle> = emptyList(),
        /** It is getting out of somebody's way and keeps its face to them. */
        retreat: Boolean = false,
        /** Whether its middle may go to a place in the world. */
        may: (Float, Float) -> Boolean = ANYWHERE,
    ) {
        if (!canWalk || !dt.isFinite() || !goalHeading.isFinite() || !headYaw.isFinite() ||
            !goalX.isFinite() || !goalZ.isFinite() || !k.isFinite() || k <= 0f
        ) return
        val leg = spec.legLength * k
        val scaled = leg * k
        if (scaled <= 0f || !(G * scaled).isFinite() || !(G / scaled).isFinite() ||
            !(G * leg).isFinite() || !(G / leg).isFinite() || !(k / size).isFinite()
        ) return
        val goal = wrap(goalHeading)
        // Farther than any walk: it was put somewhere else.
        if (!started || hypot(goalX - x, goalZ - z) > max(6f, 60f * spec.legLength * k)) {
            started = true; offX = 0f; offZ = 0f; x = goalX; z = goalZ; heading = goal; size = k; velX = 0f; velZ = 0f; turn = 0f
            for (f in feet) { f.x = worldX(f.homeX, f.homeZ, x, heading); f.z = worldZ(f.homeX, f.homeZ, z, heading); f.heading = heading; f.swinging = false; f.lift = 0f; f.pitch = 0f }
        }
        if (k != size) {
            // The size changes only with the change of worlds: everything keeps its place about the body.
            val s = k / size
            for (f in feet) {
                f.x = x + (f.x - x) * s; f.z = z + (f.z - z) * s; f.fromX = x + (f.fromX - x) * s; f.fromZ = z + (f.fromZ - z) * s
                f.toX = x + (f.toX - x) * s; f.toZ = z + (f.toZ - z) * s
            }
            // Its motion too is the same in its own space.
            velX *= s; velZ *= s; speed *= s; aimX.set(aimX.at * s); aimZ.set(aimZ.at * s)
            size = k
        }
        val h = dt.coerceIn(0f, 0.05f)
        // A leg swings up or down in the time its length gives it.
        val fold = foldIn(h)
        tucked += ((if (aloft) 1f else 0f) - tucked).coerceIn(-fold, fold)
        hanging = tucked > 0f
        clock += h
        // Out of somebody's way it walks, to where it is wanted and nowhere else.
        if (retreat || aloft) { offX = 0f; offZ = 0f; leapSec = -1f; air = 0f; crouched = 0f; tilted = 0f; drawnOut = 1f }
        rising(h, hypot(goalX + offX - x, goalZ + offZ - z) > 0.6f * leg, stand, aloft, retreat)
        // Lying down it goes nowhere, and its drawn pose is its sitting and lying.
        val down = risen < 0.9f && !aloft && !retreat
        val asked = if (folds && (stand == Stand.SIT || stand == Stand.LIE)) Stand.UP else stand
        // A long frame is walked in short ones, so that a dropped picture changes nothing.
        val parts = ceil(h / 0.012f).toInt().coerceAtLeast(1)
        val free = leaps && !aloft && !retreat && !down && clock >= FIRST_LEAP && pose == Stand.UP && asked == Stand.UP
        repeat(parts) {
            if (leap(h / parts, goalX + offX, goalZ + offZ, may, free)) return@repeat
            follow(h / parts, if (down) x else goalX + offX, if (down) z else goalZ + offZ, if (down) heading else goal, leg, urgent, asked, aloft, retreat, may)
            steps(h / parts, leg, aloft, urgent >= 2 && going, stones)
        }

        // Pose words come and go over a moment; to go anywhere it stands up first.
        val want = if (aloft || (going && !(retreat && asked == Stand.CROUCH))) Stand.UP else asked
        if (want != pose && poseAmount < 0.02f) pose = want
        val to = if (want == pose && pose != Stand.UP) 1f else 0f
        poseAmount += (to - poseAmount).coerceIn(-1.2f * h, 1.2f * h)
        headTurn += (wrap(headYaw - headTurn)).coerceIn(-2.5f * h, 2.5f * h)
        build(h, leg, ground, aloft)
    }

    /** How long it takes to begin a step aside and to stop again at a brisk walk of [pace] m/s. */
    fun startAndStopSec(pace: Float): Float {
        val leg = spec.legLength * size
        return 2f * shortest(leg) + min(pace, BACK[1] * sqrt(G * leg)) / (G * 0.25f)
    }

    /** How long it takes to get [width] m aside at a brisk walk of [pace] m/s, from standing to standing. */
    fun clearSec(width: Float, pace: Float): Float {
        val leg = spec.legLength * size
        // A sideways step has to transfer the load between feet before taking the next stroke.
        val swing = 1f - gait.duty(1f, 1f)
        val sideways = minOf(pace, BACK[1] * sqrt(G * leg), cruise(width, leg, urgent = 1) * swing)
        return startAndStopSec(pace) + width / sideways.coerceAtLeast(0.1f)
    }

    /** How long it takes to turn by [angle] rad on the spot when it hurries. */
    fun turnSec(angle: Float): Float = if (angle <= 0f) 0f else angle / mostTurn(spec.legLength * size, 1)

    /** How far the neck has turned the head off the body, against the way headings count. */
    val neckTurn: Float get() = headTurn

    /** Where a bone takes a drawn point. */
    fun move(bone: Int, px: Float, py: Float, pz: Float): FloatArray {
        val r = FloatArray(3)
        moveInto(bone, px, py, pz, r)
        return r
    }

    internal fun moveInto(bone: Int, px: Float, py: Float, pz: Float, r: FloatArray) {
        val o = bone * 12
        r[0] = bones[o] * px + bones[o + 1] * py + bones[o + 2] * pz + bones[o + 9]
        r[1] = bones[o + 3] * px + bones[o + 4] * py + bones[o + 5] * pz + bones[o + 10]
        r[2] = bones[o + 6] * px + bones[o + 7] * py + bones[o + 8] * pz + bones[o + 11]
    }

    internal val ankles = Array(feet.size) { FloatArray(3) }
    internal val low = FloatArray(2)
    internal val posedPoint = FloatArray(3)
    internal val from = FloatArray(9)
    internal val to = FloatArray(9)

    internal companion object {
        const val G = 9.81f
        /** The height over its foot a leg stands at, in its own length: what a walking leg needs to step. */
        private const val STAND = 0.885f
        /** A body rises by more than this share of a leg's length, or it was drawn standing. */
        private const val FOLDED = 0.08f
        /** The share of getting up in which the feet come in. */
        private const val FEET_FIRST = 0.4f
        private const val DRAWN_IN_LIFT = 0.08f
        /** Shares of a leg's length: how far out a sprawled leg's knee or foot is from its hip. */
        private const val SPRAWL = 0.25f
        /** Seconds it is seen as drawn, takes to get up, stands about before it rests, and rests. */
        private const val FIRST_SIGHT = 2f
        /** Seconds before the first leap, between two series, of crouching and of landing. */
        private const val FIRST_LEAP = 4f
        private const val LEAP_GAP = 3f
        private const val GATHER_SEC = 0.3f
        private const val LAND_SEC = 0.25f
        private const val LEAST_FLIGHT = 0.5f
        /** A leap's height and the tipping of its trunk in body lengths, its crouch and most tipping in hip heights, its stretch. */
        private const val LEAP_HIGH = 0.5f
        private const val LEAP_TIP = 0.25f
        private const val LEAP_TIP_MOST = 0.4f
        private const val LEAP_DIP = 0.3f
        private const val LEAP_STRETCH = 0.15f
        /** A belly lower than this share of a leg lies on the ground; its legs may then get this much longer. */
        private const val LYING = 0.25f
        private const val MOST_GROWN = 1.3f
        private const val CLEAR = 0.5f
        private const val SLOW_RISE_SEC = 2.5f
        /** How much of its depth under the spine a trunk loses on standing up. */
        const val NARROW_UP = 0.1f
        private const val RISE_SEC = 1.5f
        private const val AWAKE = 11f
        private const val ASLEEP = 7f
        /** Speeds backward as shares of sqrt(g leg): at ease, giving way, fleeing. */
        internal val BACK = floatArrayOf(0.2f, 0.5f, 0.6f)
        /** How far a heel comes up before the foot lifts, and the toe it turns over, in leg lengths. */
        const val ROLL = 0.35f
        const val TOE = 0.14f
        const val HALF = (PI / 2).toFloat()
        const val TURN = (2 * PI).toFloat()
        /** A living leg that carries never locks: it is straight at this share of its length. */
        const val STRAIGHT = 0.96f
        /** The share of its reach at which a standing foot holds the body back. */
        const val REACHED = 0.94f
        /** The slant (a sine) below which a leg counts as upright. */
        const val UPRIGHT = 0.12f
        /** A foot this near to its place, in leg lengths, stands well. */
        const val SETTLED = 0.08f
        val FLAT: (Float, Float) -> Float = { _, _ -> 0f }
        val ANYWHERE: (Float, Float) -> Boolean = { _, _ -> true }
        fun smooth(v: Float) = v.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
        fun wrap(a: Float): Float {
            val two = (2.0 * PI).toFloat()
            var r = a % two
            if (r > PI) r -= two
            if (r < -PI) r += two
            return r
        }
    }
}
