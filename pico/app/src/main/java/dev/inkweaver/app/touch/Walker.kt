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
) {
    /** [trunkPiece] carries the hip. [pole] is the way the knee bends. */
    class Leg(val trunkPiece: Int, val hip: FloatArray, val knee: FloatArray, val ankle: FloatArray, val pole: FloatArray) {
        val upper = distance(hip, knee)
        val lower = distance(knee, ankle)
    }

    /** What hangs or sticks out: [joints] holds x, y, z of each joint; it turns with the bone [parent]. */
    class Chain(val parent: Int, val joints: FloatArray) {
        val pieces get() = joints.size / 3 - 1
    }

    val trunkPieces = trunk.size / 3 - 1
    val neckBone = trunkPieces
    val headBone = trunkPieces + 1
    val firstLegBone = trunkPieces + 2
    val firstChainBone = firstLegBone + 3 * legs.size
    val boneCount = firstChainBone + chains.sumOf { it.pieces }

    /** The length of a leg, the measure of every speed and step. */
    val legLength = legs.map { it.upper + it.lower }.average().toFloat().coerceAtLeast(0.05f)

    companion object {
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
class Walker(val spec: BodySpec) {
    internal class Foot(val leg: BodySpec.Leg) {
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
        val length = leg.upper + leg.lower
        internal val high = (leg.hip[1] - leg.ankle[1]).coerceAtLeast(0f)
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

        val homeX = leg.hip[0] + (leg.ankle[0] - leg.hip[0]) * keep
        val homeZ = leg.hip[2] + (leg.ankle[2] - leg.hip[2]) * keep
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
    internal val headUp = Eased()
    /** How far the trunk comes down at once for a leg at its end. */
    internal var give = 0f
    /** How far its two ends come up for a leg that cannot fold more. */
    internal val rise = FloatArray(2)
    internal val giving = Eased()
    internal var lagHeading = 0f
    internal var lagRate = 0f
    internal var lagUp = 0f
    internal var lagUpRate = 0f

    internal val feet = spec.legs.map { Foot(it) }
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
    fun planted(leg: Int) = !feet[leg].swinging && !raised(feet[leg])
    /** Whether a foot hangs from the body: in the air, or in front of one that rears. */
    internal fun raised(f: Foot) = hanging || (pose == Stand.REAR && poseAmount > 0f && f.leg.hip[0] > 0.5f * (spec.trunk[0] + spec.trunk[spec.trunk.size - 3]))
    internal var hanging = false
    fun footX(leg: Int) = feet[leg].x
    fun footZ(leg: Int) = feet[leg].z
    /** How many feet the gait of this moment asks to stand at least. */
    val mustStand: Int get() = if (hanging || pose == Stand.REAR) 0 else owed
    internal var owed = 0
    /** Times a planted foot was farther from its hip than the leg is long. */
    var overReached = 0; internal set

    init {
        for (i in 0 until spec.boneCount) identity(i)
    }

    fun reset() {
        started = false; going = false; backing = false; speed = 0f; turn = 0f; velX = 0f; velZ = 0f; phase = 0f; rate = 0f
        gear = 0; pace = 0f; pose = Stand.UP; poseAmount = 0f; headTurn = 0f; overReached = 0
        for (e in listOf(stepping, dyRear, dyFront, swayRear, swayFront, roll, yawRear, yawFront, lean, bend, headUp, aimX, aimZ, aimTurn, giving)) e.set(0f)
        lagRate = 0f; lagUp = 0f; lagUpRate = 0f
        running = 0f; hop = 0f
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
    fun step(
        dt: Float, goalX: Float, goalZ: Float, goalHeading: Float, k: Float, urgent: Int = 0,
        stand: Stand = Stand.UP, headYaw: Float = 0f, aloft: Boolean = false,
        ground: (Float, Float) -> Float = FLAT, stones: List<Obstacle> = emptyList(),
        /** It is getting out of somebody's way and keeps its face to them. */
        retreat: Boolean = false,
        /** Whether its middle may go to a place in the world. */
        may: (Float, Float) -> Boolean = ANYWHERE,
    ) {
        // Farther than any walk: it was put somewhere else.
        if (!started || hypot(goalX - x, goalZ - z) > max(6f, 60f * spec.legLength * k)) {
            started = true; x = goalX; z = goalZ; heading = goalHeading; size = k; lagHeading = heading; velX = 0f; velZ = 0f; turn = 0f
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
        hanging = aloft
        clock += h
        val leg = spec.legLength * size
        // A long frame is walked in short ones, so that a dropped picture changes nothing.
        val parts = ceil(h / 0.012f).toInt().coerceAtLeast(1)
        repeat(parts) {
            follow(h / parts, goalX, goalZ, goalHeading, leg, urgent, stand, aloft, retreat, may)
            steps(h / parts, leg, aloft, urgent >= 2 && going, stones)
        }

        // Pose words come and go over a moment; to go anywhere it stands up first.
        val want = if (aloft || (going && !(retreat && stand == Stand.CROUCH))) Stand.UP else stand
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
        val r = turned(bone, px, py, pz)
        val o = bone * 12
        r[0] += bones[o + 9]; r[1] += bones[o + 10]; r[2] += bones[o + 11]
        return r
    }

    internal val from = FloatArray(9)
    internal val to = FloatArray(9)

    internal companion object {
        const val G = 9.81f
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
