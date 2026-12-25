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
}/** A value that goes to where it is wanted as a critically damped spring does; exact for any length of frame. */
private class Eased(var at: Float = 0f) {
    private var rate = 0f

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
    private class Foot(val leg: BodySpec.Leg) {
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
        private val high = (leg.hip[1] - leg.ankle[1]).coerceAtLeast(0f)
        private val room = min(high, 0.885f * length)
        val sink = high - room
        /** How far over the ground it can be from under its hip at that height. */
        val reach = sqrt(max(STRAIGHT * STRAIGHT * length * length - room * room, 0.04f * length * length))
        private val keep: Float
        /** How far it goes to the front and to the back of its place. */
        val stroke: Float

        init {
            val ox = leg.ankle[0] - leg.hip[0]
            val oz = leg.ankle[2] - leg.hip[2]
            // A foot drawn far out leaves no room to step: it stands nearer, at most at 0.6 of its reach.
            keep = min(1f, 0.6f * reach / hypot(ox, oz).coerceAtLeast(1e-4f))
            stroke = sqrt(reach * reach - (oz * keep) * (oz * keep)) - abs(ox * keep)
        }

        val homeX = leg.hip[0] + (leg.ankle[0] - leg.hip[0]) * keep
        val homeZ = leg.hip[2] + (leg.ankle[2] - leg.hip[2]) * keep
    }

    /** Where the body is in the world and which way its front points, as `atan2(z, x)`. */
    var x = 0f; private set
    var z = 0f; private set
    var heading = 0f; private set
    var speed = 0f; private set
    private var turn = 0f
    private var velX = 0f
    private var velZ = 0f
    /** The velocity and the turn the feet aim by: a jolt of the body does not reach them. */
    private val aimX = Eased()
    private val aimZ = Eased()
    private val aimTurn = Eased()
    /** How far it still goes: the last step does not pass the goal. */
    private var toGo = 0f
    private var toTurn = 0f
    private var started = false
    private var going = false
    private var backing = false
    private var phase = 0f
    /** Cycles a second of the legs. */
    private var rate = 0f
    /** The gait asked for, and the one between the gaits it is in. */
    private var gear = 0
    private var pace = 0f
    private var size = 1f
    private var clock = 0f
    private var pose = Stand.UP
    private var poseAmount = 0f
    private var headTurn = 0f
    /** 0 standing as drawn, 1 walking. */
    private val stepping = Eased()
    private val dyRear = Eased()
    private val dyFront = Eased()
    private val swayRear = Eased()
    private val swayFront = Eased()
    private val roll = Eased()
    private val yawRear = Eased()
    private val yawFront = Eased()
    private val lean = Eased()
    private val bend = Eased()
    private val headUp = Eased()
    /** How far the trunk comes down at once for a leg at its end. */
    private var give = 0f
    /** How far its two ends come up for a leg that cannot fold more. */
    private val rise = FloatArray(2)
    private val giving = Eased()
    private var lagHeading = 0f
    private var lagRate = 0f
    private var lagUp = 0f
    private var lagUpRate = 0f

    private val feet = spec.legs.map { Foot(it) }
    private val gait = Gait(spec.legs, spec.pivotZ, spec.legLength)
    /** The shortest stroke of any foot, in drawn units. */
    private val stroke = feet.minOfOrNull { it.stroke } ?: spec.legLength
    /** How far the farthest foot is from the middle: turning is walking for it. */
    private val round = feet.maxOfOrNull { hypot(it.homeX - spec.pivotX, it.homeZ - spec.pivotZ) } ?: 0f

    /** Twelve numbers a bone: a rotation by rows and a shift, so that a drawn point p goes to R p + t. */
    val bones = FloatArray(spec.boneCount * 12)
    /** Hip, knee and ankle of every leg as posed, for drawing and measuring. */
    val joints = FloatArray(spec.legs.size * 9)
    /** The trunk joints as posed. */
    val spine = FloatArray(spec.trunk.size)
    /** True for every leg whose foot stands. */
    fun planted(leg: Int) = !feet[leg].swinging && !raised(feet[leg])
    /** Whether a foot hangs from the body: in the air, or in front of one that rears. */
    private fun raised(f: Foot) = hanging || (pose == Stand.REAR && poseAmount > 0f && f.leg.hip[0] > 0.5f * (spec.trunk[0] + spec.trunk[spec.trunk.size - 3]))
    private var hanging = false
    fun footX(leg: Int) = feet[leg].x
    fun footZ(leg: Int) = feet[leg].z
    /** How many feet the gait of this moment asks to stand at least. */
    val mustStand: Int get() = if (hanging || pose == Stand.REAR) 0 else owed
    private var owed = 0
    /** Times a planted foot was farther from its hip than the leg is long. */
    var overReached = 0; private set

    init {
        for (i in 0 until spec.boneCount) identity(i)
    }

    fun reset() {
        started = false; going = false; backing = false; speed = 0f; turn = 0f; velX = 0f; velZ = 0f; phase = 0f; rate = 0f
        gear = 0; pace = 0f; pose = Stand.UP; poseAmount = 0f; headTurn = 0f; overReached = 0
        for (e in listOf(stepping, dyRear, dyFront, swayRear, swayFront, roll, yawRear, yawFront, lean, bend, headUp, aimX, aimZ, aimTurn, giving)) e.set(0f)
        lagRate = 0f; lagUp = 0f; lagUpRate = 0f
        for (f in feet) { f.swinging = false; f.lift = 0f; f.pitch = 0f; f.load = 1f; f.knee.set(0f) }
    }

    private fun worldX(px: Float, pz: Float, atX: Float, atH: Float) = atX + size * ((px - spec.pivotX) * cos(atH) - (pz - spec.pivotZ) * sin(atH))
    private fun worldZ(px: Float, pz: Float, atZ: Float, atH: Float) = atZ + size * ((px - spec.pivotX) * sin(atH) + (pz - spec.pivotZ) * cos(atH))

    /** How far a standing foot is, over the ground, from under its hip, were the body there. */
    private fun off(f: Foot, atX: Float, atZ: Float, atH: Float) =
        hypot(f.x - worldX(f.hipX, f.hipZ, atX, atH), f.z - worldZ(f.hipX, f.hipZ, atZ, atH)) / size

    /** How far a foot is from its place under the body. */
    private fun astray(f: Foot) = hypot(worldX(f.homeX, f.homeZ, x, heading) - f.x, worldZ(f.homeX, f.homeZ, z, heading) - f.z) / size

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
    ) {
        // Farther than any walk: it was put somewhere else.
        if (!started || hypot(goalX - x, goalZ - z) > max(6f, 60f * spec.legLength * k)) {
            started = true; x = goalX; z = goalZ; heading = goalHeading; size = k; lagHeading = heading; velX = 0f; velZ = 0f; turn = 0f
            // It begins as it was drawn and steps from there to where it can walk from.
            for (f in feet) {
                f.x = worldX(f.leg.ankle[0], f.leg.ankle[2], x, heading); f.z = worldZ(f.leg.ankle[0], f.leg.ankle[2], z, heading)
                f.heading = heading; f.swinging = false; f.lift = 0f; f.pitch = 0f
            }
        }
        if (k != size) {
            // The size changes only with the change of worlds: everything keeps its place about the body.
            val s = k / size
            for (f in feet) {
                f.x = x + (f.x - x) * s; f.z = z + (f.z - z) * s; f.fromX = x + (f.fromX - x) * s; f.fromZ = z + (f.fromZ - z) * s
                f.toX = x + (f.toX - x) * s; f.toZ = z + (f.toZ - z) * s
            }
            size = k
        }
        val h = dt.coerceIn(0f, 0.05f)
        hanging = aloft
        clock += h
        val leg = spec.legLength * size
        // A long frame is walked in short ones, so that a dropped picture changes nothing.
        val parts = ceil(h / 0.012f).toInt().coerceAtLeast(1)
        repeat(parts) {
            follow(h / parts, goalX, goalZ, goalHeading, leg, urgent, stand, aloft, retreat)
            steps(h / parts, leg, aloft, stones)
        }

        // Pose words come and go over a moment; to go anywhere it stands up first.
        val want = if (going || aloft) Stand.UP else stand
        if (want != pose && poseAmount < 0.02f) pose = want
        val to = if (want == pose && pose != Stand.UP) 1f else 0f
        poseAmount += (to - poseAmount).coerceIn(-1.2f * h, 1.2f * h)
        headTurn += (wrap(headYaw - headTurn)).coerceIn(-2.5f * h, 2.5f * h)
        build(h, leg, ground, aloft)
    }

    /** The shortest swing: no quicker than a leg of its length falls forward, or than an eye can follow. */
    private fun shortest(leg: Float) = max(0.8f * sqrt(leg / G), 0.09f)

    /** How long it takes to begin a step aside and to stop again at a brisk walk of [pace] m/s. */
    fun startAndStopSec(pace: Float): Float {
        val leg = spec.legLength * size
        return 2f * shortest(leg) + min(pace, BACK[1] * sqrt(G * leg)) / (G * 0.25f)
    }

    /** The speed for a way of [d]: calm for a short one, by the Froude number and by how fast these feet can step. */
    private fun cruise(d: Float, leg: Float, urgent: Int): Float {
        val natural = sqrt(G * leg)
        val gear = if (urgent >= 2) 2 else if (urgent == 1 || d > 12f * leg) 1 else 0
        // Walk at v*v/gL = 0.13, trot at 0.7, run at 2; no foot steps more often than 3, 4 or 5 times a second.
        val froude = floatArrayOf(0.36f, 0.85f, 1.4f)[gear] * natural
        val often = min(floatArrayOf(3f, 4f, 5f)[gear], floatArrayOf(0.38f, 0.5f, 0.62f)[gear] * sqrt(G / leg))
        val duty = gait.duty(gear.toFloat(), 1f)
        val beat = min(often, (1f - duty) / shortest(leg))
        return min(froude, beat * 1.5f * stroke * size / duty)
    }

    /** The body goes toward the goal as fast as its legs allow, calmly, and turns by stepping round. */
    private fun follow(dt: Float, goalX: Float, goalZ: Float, goalHeading: Float, leg: Float, urgent: Int, stand: Stand, aloft: Boolean, retreat: Boolean) {
        if (dt <= 0f) return
        val dx = goalX - x
        val dz = goalZ - z
        val d = hypot(dx, dz)
        val natural = sqrt(G * leg)
        if (d > (if (stand == Stand.UP || retreat) 0.6f else 2f) * leg) going = true
        if (d < 0.05f * leg) going = false
        val way = atan2(dz, dx)
        val length = max(abs(spec.trunk[spec.trunk.size - 3] - spec.trunk[0]), spec.legLength) * size
        // Near behind it, it steps backward rather than turning round.
        val behind = abs(wrap(way - goalHeading))
        backing = going && (retreat || d < 1.5f * length) && behind > (if (backing) 1.7f else 2.1f)
        // Far from the goal it walks the way its nose points and curves in; near it, straight there.
        val byNose = if (going && !backing && !retreat) ((d / leg - 0.8f) / 0.8f).coerceIn(0f, 1f) else 0f
        val face = if (byNose > 0f) goalHeading + wrap(way - goalHeading) * byNose else goalHeading
        var err = wrap(face - heading)
        // Right behind there is no better side: it goes on round the way it turns.
        if (abs(err) > 2.8f && err * turn < 0f) err += if (turn > 0f) TURN else -TURN
        val cruise = cruise(d, leg, urgent)
        // The farthest foot walks the turn no faster than it walks a way.
        val mostTurn = min(0.5f * cruise(0f, leg, urgent) / (round * size + 0.2f * leg), 2.6f)
        val quick = natural / leg
        val wantTurn = (err * 0.5f * quick).coerceIn(-mostTurn, mostTurn) * if (abs(err) < 0.02f && !going) 0f else 1f
        turn += ((wantTurn - turn) * quick * 1.5f).coerceIn(-0.8f * quick * mostTurn, 0.8f * quick * mostTurn) * dt
        // Speed is won and lost by the push of the legs, a share of the weight, whatever the size.
        val push = G * floatArrayOf(0.12f, 0.25f, 0.4f)[urgent.coerceIn(0, 2)]
        var wanted = if (going) min(cruise, sqrt(2f * 0.5f * push * d)) else 0f
        // Backing is slow, unless it has to get out of somebody's way.
        if (backing) wanted = min(wanted, BACK[urgent.coerceIn(0, 2)] * natural)
        wanted *= Gait.mix(1f, cos(min(abs(err), HALF)).let { it * it }, byNose)
        val dir = way + wrap(heading - way) * byNose
        val ax = (wanted * cos(dir) - velX) * 3f * quick
        val az = (wanted * sin(dir) - velZ) * 3f * quick
        val cap = min(1f, push / hypot(ax, az).coerceAtLeast(1e-6f))
        val wasX = velX
        val wasZ = velZ
        velX += ax * cap * dt
        velZ += az * cap * dt
        // The body does not run away from a foot that still stands: it slows as the leg comes to its end.
        if (!aloft) {
            var share = 1f
            val ease = 0.22f / quick
            for (f in feet) if (!f.swinging) {
                val now = off(f, x, z, heading)
                val away = (off(f, x + velX * dt, z + velZ * dt, heading + turn * dt) - now) / dt
                if (away > 0f) share = min(share, max(REACHED * f.free - now, 0f) / (ease * away))
            }
            // Even then it is braked, not nailed: the knee has a little left.
            share = max(share, 1f - 10f * quick * dt)
            velX *= share; velZ *= share; turn *= share
        }
        val won = (velX - wasX) * cos(heading) + (velZ - wasZ) * sin(heading)
        lean.to((won / dt / G).coerceIn(-0.3f, 0.3f), quick, dt)
        x += velX * dt
        z += velZ * dt
        heading = wrap(heading + turn * dt)
        speed = hypot(velX, velZ)
        toGo = d
        toTurn = abs(err)
        aimX.to(velX, 3f * quick, dt); aimZ.to(velZ, 3f * quick, dt); aimTurn.to(turn, 3f * quick, dt)
    }

    /** Lifts, swings and sets down the feet. */
    private fun steps(dt: Float, leg: Float, aloft: Boolean, stones: List<Obstacle>) {
        if (aloft) {
            for (f in feet) {
                f.swinging = false; f.lift = 0f; f.pitch = 0f; f.heading = heading; f.load = 1f
                f.x = worldX(f.homeX, f.homeZ, x, heading); f.z = worldZ(f.homeX, f.homeZ, z, heading)
            }
            return
        }
        val natural = sqrt(G * leg)
        val quick = natural / leg
        // What the feet have to walk, along the way and round the middle.
        val v = speed + 0.7f * abs(turn) * round * size
        val relative = speed / natural
        // Walk, trot, run, each with room before it goes back.
        gear = when {
            relative > 1.1f || (gear == 2 && relative > 0.95f) -> 2
            relative > 0.5f || (gear >= 1 && relative > 0.4f) -> 1
            else -> 0
        }
        // One gait flows into the next over about one cycle.
        pace += (gear - pace).coerceIn(-max(rate, 0.3f * quick) * dt, max(rate, 0.3f * quick) * dt)
        val duty = gait.duty(pace, relative / 0.36f)
        val swing = 1f - duty
        // Steps grow with speed as those of living beings do (Alexander: stride = 2.3 L Fr^0.3), as long as the leg allows.
        val stride = min(2.3f * leg * (v * v / (G * leg)).pow(0.3f), 1.5f * stroke * size / duty).coerceAtLeast(0.2f * leg)
        val moving = going || v > 0.02f * natural
        val astray = feet.any { !it.swinging && astray(it) > SETTLED * spec.legLength }
        val busy = moving || astray || feet.any { it.swinging }
        val slowest = 0.2f * quick
        val wantRate = if (busy) max(v / stride, slowest) else 0f
        if (busy && rate == 0f) start()
        rate = if (rate == 0f || !busy) wantRate else rate + (wantRate - rate) * min(1f, 4f * quick * dt)
        phase = Gait.frac(phase + rate * dt)
        stepping.to(if (busy) 1f else 0f, 2f * quick, dt)

        // A foot that lifted in the gait before still swings by its rule.
        val rule = gait.mustStand(pace)
        if (rule <= owed || feet.count { !it.swinging } >= rule) owed = rule
        for ((i, f) in feet.withIndex()) {
            val w = Gait.frac(phase - gait.offset(i, pace))
            if (!f.swinging) {
                val far = off(f, x, z, heading) > 0.8f * f.free
                val wants = astray(f) > SETTLED * spec.legLength || v > 0.05f * natural
                f.stood += rate * dt
                if (rate > 0f && wants && f.stood > 0.5f * duty && (w < 0.7f * swing || far) && mayLift(i)) {
                    f.swinging = true; f.s = 0f
                    owed = min(owed, gait.mustStand(pace))
                    f.fromX = f.x; f.fromZ = f.z; f.fromHeading = f.heading
                }
            }
            if (f.swinging) swing(f, dt, leg, duty, stones)
            // The weight goes over before a foot lifts and comes back after it lands.
            val stood = ((w - swing) / duty).coerceIn(0f, 1f)
            val carries = if (f.swinging) 0f else if (rate == 0f) 1f else smooth(stood / 0.2f) * smooth((1f - stood) / 0.2f)
            f.load += (carries - f.load) * min(1f, max(8f * rate, 2f * quick) * dt)
        }
    }

    /** At the first step the cycle goes to the foot whose turn comes next. */
    private fun start() {
        val next = feet.indices.minByOrNull { Gait.frac(gait.offset(it, pace) - phase) } ?: return
        phase = gait.offset(next, pace)
    }

    /** A foot lifts only when enough others stand, and below a run never together with the one across from it. */
    private fun mayLift(i: Int): Boolean {
        val across = gait.partner[i]
        if (across >= 0 && pace < 1.2f && feet[across].swinging) return false
        return feet.count { !it.swinging } - 1 >= gait.mustStand(pace)
    }

    private fun swing(f: Foot, dt: Float, leg: Float, duty: Float, stones: List<Obstacle>) {
        val beat = max(rate, 0.2f * sqrt(G / leg))
        val lasts = max((1f - duty) / beat, shortest(leg))
        val first = dt / lasts
        f.s = min(1f, f.s + first)
        // It comes down ahead of its hip, so that the body passes over it half way through its stand (Raibert);
        // before a goal no farther than the body will still go.
        val until = (1f - f.s) * lasts
        val half = 0.5f * duty / beat
        val v = max(speed, hypot(aimX.at, aimZ.at)).coerceAtLeast(1e-4f)
        fun turned(t: Float) = heading + (aimTurn.at * t).coerceIn(-toTurn, toTurn)
        fun homeX(t: Float) = worldX(f.homeX, f.homeZ, x + aimX.at * min(t, toGo / v), turned(t))
        fun homeZ(t: Float) = worldZ(f.homeX, f.homeZ, z + aimZ.at * min(t, toGo / v), turned(t))
        val atH = turned(until + half)
        val landX = homeX(until)
        val landZ = homeZ(until)
        // Never farther ahead than the leg reaches when it lands.
        val aheadX = homeX(until + half) - landX
        val aheadZ = homeZ(until + half) - landZ
        val most = min(1f, 0.9f * f.stroke * size / hypot(aheadX, aheadZ).coerceAtLeast(1e-5f))
        var tx = landX + aheadX * most
        var tz = landZ + aheadZ * most
        for (o in stones) {
            val r = o.radius + 0.05f * leg
            val d = hypot(tx - o.x, tz - o.z)
            if (d < r && r < 2f * leg) { val out = r / d.coerceAtLeast(1e-3f); tx = o.x + (tx - o.x) * out; tz = o.z + (tz - o.z) * out }
        }
        // Nor in a slow walk on the foot across from it: half as near as they stand at rest is near enough.
        val o = gait.partner[feet.indexOf(f)].let { if (it >= 0 && pace < 0.5f) feet[it] else null }
        if (o != null) {
            val r = min(0.5f * hypot(o.homeX - f.homeX, o.homeZ - f.homeZ), 0.25f * spec.legLength) * size
            val d = hypot(tx - o.x, tz - o.z)
            if (d < r) { val out = r / d.coerceAtLeast(0.1f * r); tx = o.x + (tx - o.x) * out; tz = o.z + (tz - o.z) * out }
        }
        // Whatever moved the place, the leg reaches it from where its hip will be.
        val hipX = worldX(f.leg.hip[0], f.leg.hip[2], x + aimX.at * until, turned(until))
        val hipZ = worldZ(f.leg.hip[0], f.leg.hip[2], z + aimZ.at * until, turned(until))
        val inside = min(1f, REACHED * f.reach * size / hypot(tx - hipX, tz - hipZ).coerceAtLeast(1e-5f))
        tx = hipX + (tx - hipX) * inside
        tz = hipZ + (tz - hipZ) * inside
        // A new goal turns a swinging foot aside; it does not throw it.
        val follow = if (f.s <= first) 1f else min(1f, 6f * sqrt(G / leg) * dt)
        f.toX += (tx - f.toX) * follow
        f.toZ += (tz - f.toZ) * follow
        // Along the ground the way of least jerk (Flash and Hogan), up quickly and softly down.
        val p = f.s
        val e = p * p * p * (10f - 15f * p + 6f * p * p)
        f.x = f.fromX + (f.toX - f.fromX) * e
        f.z = f.fromZ + (f.toZ - f.fromZ) * e
        f.heading = wrap(f.fromHeading + wrap(atH - f.fromHeading) * e)
        val q = p.pow(0.8f)
        val arc = 16f * q * q * (1f - q) * (1f - q)
        val far = (hypot(f.toX - f.fromX, f.toZ - f.fromZ) / leg).coerceAtMost(1f)
        f.lift = (0.06f + 0.12f * far) * leg * arc
        // The toe leaves last and the heel lands first; it never points lower than the foot is high.
        f.pitch = -arc * (0.06f + 0.12f * far) * 3f * cos(PI.toFloat() * min(1f, 1.15f * p))
        if (f.s >= 1f) { f.swinging = false; f.lift = 0f; f.pitch = 0f; f.stood = 0f }
    }

    /** Height, sideways shift, roll and yaw of the hips over a part of the trunk, from the feet that carry it. */
    private fun carry(dt: Float, quick: Float, leg: Float, ankles: Array<FloatArray>, aloft: Boolean) {
        val rows = gait.row.maxOrNull() ?: 0
        val moving = stepping.at
        val soft = Gait.mix(0.9f, -0.6f, smooth(pace)) // a walking body vaults over its legs, a trotting one sinks into them
        var balance = 0f
        var all = 0f
        val low = floatArrayOf(0f, 0f)
        for (end in 0..1) {
            var weight = 0.25f
            var up = 0f
            var side = 0f
            var ahead = 0f
            var sinks = 0f
            var ups = 0f
            var count = 0
            for ((i, f) in feet.withIndex()) {
                // With many rows the trunk is one beam over all of them; with two, each end stands on its own legs.
                if (rows == 1 && gait.row[i] != end) continue
                val a = ankles[i]
                val hip = f.leg.hip
                val right = hip[2] > spec.pivotZ + 1e-3f
                val left = hip[2] < spec.pivotZ - 1e-3f
                count++
                sinks = max(sinks, f.sink)
                ahead += (if (right) 1f else if (left) -1f else 0f) * (a[0] - f.homeX)
                val aside = hypot(a[0] - f.hipX, a[2] - f.hipZ)
                val rise = a[1] - f.lift / size - f.leg.ankle[1]
                ups += rise
                val home = hypot(f.homeX - hip[0], f.homeZ - hip[2])
                val middle = f.leg.hip[1] - f.leg.ankle[1] - f.sink
                val strut = middle * middle + home * home
                up += f.load * soft * (sqrt(max(strut - aside * aside, 0.1f * strut)) - middle)
                side += f.load * (a[2] - f.homeZ + 0.3f * (f.homeZ - spec.pivotZ))
                balance += f.load * (if (right) 1f else if (left) -1f else 0f)
                all += f.load
                weight += f.load
            }
            if (aloft || count == 0) { low[end] = 0f; continue }
            low[end] = ups / count - sinks * moving + moving * up / weight
            // The quicker the steps, the less time to lean over each of them.
            val shift = (moving * side / weight * (1f - 0.4f * pace)).coerceIn(-0.1f * leg, 0.1f * leg)
            val yaw = (0.25f * moving * ahead / count / leg).coerceIn(-0.12f, 0.12f)
            (if (end == 0) swayRear else swayFront).to(shift, 1.6f * quick, dt)
            (if (end == 0) yawRear else yawFront).to(yaw, 2f * quick, dt)
        }
        roll.to(if (all > 0f) 0.05f * moving * balance / max(all, 1f) else 0f, 2f * quick, dt)
        pose(low, dt, quick)
    }

    private fun pose(low: FloatArray, dt: Float, quick: Float) {
        val t = spec.trunk
        val height = spec.legs.map { it.hip[1] - it.ankle[1] }.average().toFloat().coerceAtLeast(0.02f)
        val long = abs(t[t.size - 3] - t[0])
        val amount = smooth(poseAmount)
        when (pose) {
            Stand.SIT -> low[0] -= min(0.65f * height, spec.rearSlope * long) * amount
            Stand.LIE -> for (e in 0..1) low[e] -= 0.7f * height * amount
            Stand.CROUCH -> for (e in 0..1) low[e] -= 0.35f * height * amount
            Stand.REAR -> low[1] += min(0.55f * max(long, height), spec.rearSlope * long) * amount
            Stand.UP -> {}
        }
        // A leg folds only so far: the posture ends there.
        for (f in feet) if (poseAmount > 0f && !raised(f)) {
            val least = lowest(f.leg, hypot(f.homeX - f.leg.hip[0], f.homeZ - f.leg.hip[2])) - (f.leg.hip[1] - f.leg.ankle[1]) + 0.08f * f.length
            val end = if (f.leg.hip[0] <= 0.5f * (t[0] + t[t.size - 3])) 0 else 1
            low[end] = max(low[end], min(least, 0f))
        }
        dyRear.to(low[0], 9f * quick, dt)
        dyFront.to(low[1], 9f * quick, dt)
    }

    /** Trunk, neck, head, legs and what hangs, from the feet. */
    private fun build(dt: Float, leg: Float, ground: (Float, Float) -> Float, aloft: Boolean) {
        val quick = sqrt(G / leg)
        // Where each foot is, in the body's own space.
        val c = cos(heading)
        val s = sin(heading)
        val ankles = Array(feet.size) { i ->
            val f = feet[i]
            val dx = (f.x - x) / size
            val dz = (f.z - z) / size
            floatArrayOf(dx * c + dz * s + spec.pivotX, f.leg.ankle[1] + (ground(f.x, f.z) + f.lift) / size, -dx * s + dz * c + spec.pivotZ)
        }
        carry(dt, quick, spec.legLength, ankles, aloft)
        bend.to((turn / quick * 0.5f).coerceIn(-0.35f, 0.35f), 1.5f * quick, dt)
        give = 0f
        rise.fill(0f)
        trunk()
        if (!aloft && pose != Stand.REAR) {
            // It begins to come down before a leg comes to its end, so that it never drops.
            val soon = 0.4f / quick
            val need = feet.indices.maxOfOrNull { tooHigh(feet[it], ankles[it], 0f) } ?: 0f
            val next = feet.indices.maxOfOrNull { tooHigh(feet[it], ankles[it], soon) } ?: 0f
            give = max(need, giving.to(next, 8f * quick, dt)).let { if (it < 1e-4f * spec.legLength) 0f else it }
            // Nor does it sink so low that a leg cannot fold enough.
            if (give > 0f) trunk()
            // What lifts one end moves the hips of the other a little: twice more is enough.
            else for (again in 0 until 3) if (rise(ankles)) trunk() else break
        }
        head(dt, quick)
        for ((i, f) in feet.withIndex()) legBones(i, f, ankles[i], aloft, ground, quick, dt)
        hanging(dt)
    }

    /**
     * How far the trunk must come down for a standing leg; softly from [STRAIGHT] on, so that no knee snaps straight.
     * [soon] is how many seconds it looks ahead.
     */
    private fun tooHigh(f: Foot, now: FloatArray, soon: Float): Float {
        // It comes and goes with the weight of the leg: none in the middle of the swing.
        val landing = soon > 0f && f.swinging && f.s > 0.5f
        val counts = if (landing) smooth(4f * f.s - 2f) else counts(f)
        if (counts == 0f) return 0f
        val hip = move(f.leg.trunkPiece, f.leg.hip[0], f.leg.hip[1], f.leg.hip[2])
        // Where the foot will be under the body then: the body goes on and turns, the foot stays.
        val c = cos(heading)
        val s = sin(heading)
        // Of a foot that comes down it asks where it will stand.
        val dx = (f.toX - x) / size
        val dz = (f.toZ - z) / size
        val ankle = if (landing) floatArrayOf(dx * c + dz * s + spec.pivotX, now[1] - f.lift / size, -dx * s + dz * c + spec.pivotZ) else now
        val backX = turn * (ankle[2] - spec.pivotZ) - (velX * c + velZ * s) / size
        val backZ = -turn * (ankle[0] - spec.pivotX) - (velZ * c - velX * s) / size
        val aside = hypot(ankle[0] + backX * soon - hip[0], ankle[2] + backZ * soon - hip[2])
        val up = hip[1] - ankle[1]
        val d = hypot(aside, up)
        if (d <= STRAIGHT * f.length) return 0f
        val long = soften(d, f.length)
        return counts * (up - sqrt(max(long * long - aside * aside, 0.1f * f.length * f.length))).coerceAtLeast(0f)
    }

    private fun rise(ankles: Array<FloatArray>): Boolean {
        val middle = 0.5f * (spec.trunk[0] + spec.trunk[spec.trunk.size - 3])
        val rows = gait.row.maxOrNull() ?: 0
        var rear = 0f
        var front = 0f
        for ((i, f) in feet.withIndex()) {
            val need = tooLow(f, ankles[i])
            if (rows == 0 || f.leg.hip[0] <= middle) rear = max(rear, need)
            if (rows == 0 || f.leg.hip[0] > middle) front = max(front, need)
        }
        rise[0] += rear
        rise[1] += front
        return rear > 0f || front > 0f
    }

    /** How far the trunk must come up for a leg that cannot fold that far, or not without its knee in the ground. */
    private fun tooLow(f: Foot, ankle: FloatArray): Float {
        if (raised(f)) return 0f
        val hip = move(f.leg.trunkPiece, f.leg.hip[0], f.leg.hip[1], f.leg.hip[2])
        val aside = hypot(ankle[0] - hip[0], ankle[2] - hip[2])
        return counts(f) * max(lowest(f.leg, aside) - (hip[1] - ankle[1]), 0f)
    }

    /** The least height of a hip over its ankle, [aside] of it: the bones fold no more, or the knee is on the ground. */
    private fun lowest(l: BodySpec.Leg, aside: Float): Float {
        fun fits(up: Float): Boolean {
            val d = hypot(aside, up)
            if (d < 1.03f * abs(l.upper - l.lower) || d < 1e-4f) return false
            val along = (l.upper * l.upper + d * d - l.lower * l.lower) / (2f * d)
            val out = sqrt(max(l.upper * l.upper - along * along, 0f))
            return l.ankle[1] + up - along * up / d + out * max(aside / d - UPRIGHT, 0f) >= kneeFloor(l)
        }
        var no = 0f
        var yes = 0.9f * (l.upper + l.lower)
        repeat(12) { val mid = 0.5f * (no + yes); if (fits(mid)) yes = mid else no = mid }
        return yes
    }

    private fun kneeFloor(l: BodySpec.Leg) = min(l.knee[1], 0.08f * spec.legLength)

    private fun counts(f: Foot) = if (f.swinging) smooth(abs(2f * f.s - 1f)) else 1f

    /** The length a leg takes when [d] is asked: all of it up to [STRAIGHT], then ever less, never the whole leg. */
    private fun soften(d: Float, length: Float): Float {
        val soft = STRAIGHT * length
        if (d <= soft) return d
        val left = (0.999f - STRAIGHT) * length
        return soft + left * (1f - exp(-(d - soft) / left))
    }

    /** The trunk joints: where they would be, then each piece at its own length from the one before. */
    private fun trunk() {
        val t = spec.trunk
        val n = spec.trunkPieces
        val rearX = t[0]
        val span = (t[n * 3] - rearX).let { if (abs(it) < 0.05f) 1f else it }
        val breath = 0.006f * spec.legLength * sin(2.1f * clock)
        var px = 0f
        var py = 0f
        var pz = 0f
        fun share(j: Int) = ((t[j * 3] - rearX) / span).coerceIn(0f, 1f)
        fun up(j: Int) = t[j * 3 + 1] + Gait.mix(dyRear.at + rise[0], dyFront.at + rise[1], share(j)) - give + if (j == n) breath else 0f
        fun aside(j: Int) = t[j * 3 + 2] + Gait.mix(swayRear.at, swayFront.at, share(j))
        for (j in 0..n) {
            if (j == 0) { px = t[0]; py = up(0); pz = aside(0) } else {
                val rx = t[j * 3] - t[j * 3 - 3]
                val ry = up(j) - up(j - 1)
                // In a turn the front points into it; the hips go with the leg that is ahead.
                val u = 0.5f * (share(j) + share(j - 1))
                val yaw = bend.at * (u - 0.5f) - Gait.mix(yawRear.at, yawFront.at, u)
                val rz = aside(j) - aside(j - 1) + rx * yaw
                // Who speeds up leans into it, as far as the trunk stands upright.
                val qx = rx + ry * 0.7f * lean.at
                val len = sqrt((t[j * 3] - t[j * 3 - 3]).pow(2) + (t[j * 3 + 1] - t[j * 3 - 2]).pow(2) + (t[j * 3 + 2] - t[j * 3 - 1]).pow(2))
                val l = sqrt(qx * qx + ry * ry + rz * rz).coerceAtLeast(1e-5f)
                px += qx / l * len; py += ry / l * len; pz += rz / l * len
            }
            spine[j * 3] = px; spine[j * 3 + 1] = py; spine[j * 3 + 2] = pz
        }
        for (j in 0 until n) {
            // Pelvis and shoulders turn and tilt against each other.
            val u = if (n < 2) 0f else j / (n - 1f)
            val a = roll.at * (1f - 1.6f * u)
            val yaw = Gait.mix(yawRear.at, if (gait.row.all { it == 0 }) -yawRear.at else yawFront.at, u)
            place(
                j, t, j * 3, spine, j * 3,
                t[j * 3 + 3] - t[j * 3], t[j * 3 + 4] - t[j * 3 + 1], t[j * 3 + 5] - t[j * 3 + 2], 0f, 0f, 1f,
                spine[j * 3 + 3] - spine[j * 3], spine[j * 3 + 4] - spine[j * 3 + 1], spine[j * 3 + 5] - spine[j * 3 + 2], yaw, sin(a), cos(a),
            )
        }
    }

    /** The head stays quiet in space while the body walks under it: the neck takes up what the chest does. */
    private fun head(dt: Float, quick: Float) {
        val head = spec.head ?: return
        val n = spec.trunkPieces * 3
        val chest = floatArrayOf(spec.trunk[n], spec.trunk[n + 1], spec.trunk[n + 2])
        val now = floatArrayOf(spine[n], spine[n + 1], spine[n + 2])
        headUp.to(now[1] - chest[1], quick, dt)
        var rx = head[0] - chest[0]
        var ry = head[1] + headUp.at - now[1]
        var rz = head[2] - chest[2] - 0.6f * (now[2] - chest[2])
        // It looks into the turn before the body goes there.
        val lead = bend.at * 0.8f
        val sx = rx * cos(lead) - rz * sin(lead)
        rz += rx * sin(lead); rx = sx
        val len = BodySpec.distance(head, chest)
        val l = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-5f)
        rx *= len / l; ry *= len / l; rz *= len / l
        place(spec.neckBone, chest, 0, now, 0, head[0] - chest[0], head[1] - chest[1], head[2] - chest[2], 0f, 0f, 1f, rx, ry, rz, 0f, 0f, 1f)
        val at = floatArrayOf(now[0] + rx, now[1] + ry, now[2] + rz)
        val a = -headTurn
        place(spec.headBone, head, 0, at, 0, 1f, 0f, 0f, 0f, 0f, 1f, cos(a), 0f, sin(a), -sin(a), 0f, cos(a))
    }

    /** What hangs comes after, on a soft spring; what hangs down beside the legs swings against them. */
    private fun hanging(dt: Float) {
        val moving = stepping.at
        lagRate += (90f * wrap(heading - lagHeading) - 14f * lagRate) * dt
        lagHeading = wrap(lagHeading + lagRate * dt)
        val high = (dyRear.at + dyFront.at) * 0.5f
        lagUpRate += (110f * (high - lagUp) - 14f * lagUpRate) * dt
        lagUp += lagUpRate * dt
        val swingSide = wrap(lagHeading - heading).coerceIn(-0.35f, 0.35f) + 0.05f * sin(1.7f * clock) - 0.8f * swayRear.at / spec.legLength
        val swingUp = ((lagUp - high) / spec.legLength).coerceIn(-0.25f, 0.25f)
        var bone = spec.firstChainBone
        for (chain in spec.chains) {
            val j = chain.joints
            val at = move(chain.parent, j[0], j[1], j[2])
            val fall = (j[1] - j[j.size - 2]) / BodySpec.distance(floatArrayOf(j[0], j[1], j[2]), j.copyOfRange(j.size - 3, j.size)).coerceAtLeast(1e-4f)
            val hangs = if (chain.parent < spec.neckBone) smooth((fall - 0.5f) * 3f) * moving else 0f
            val arm = 2.6f * hangs * (yawRear.at * sign(j[2] - spec.pivotZ)) * -1f
            for (p in 0 until chain.pieces) {
                val dx = j[p * 3 + 3] - j[p * 3]
                val dy = j[p * 3 + 4] - j[p * 3 + 1]
                val dz = j[p * 3 + 5] - j[p * 3 + 2]
                val share = (p + 1f) / chain.pieces
                val turned = turned(chain.parent, dx, dy, dz)
                val a = swingSide * share
                var rx = turned[0] * cos(a) - turned[2] * sin(a)
                var ry = turned[1]
                val rz = turned[0] * sin(a) + turned[2] * cos(a)
                val b = arm + if (arm > 0f) 0.5f * arm * p else 0f
                val fx = rx * cos(b) - ry * sin(b)
                ry = rx * sin(b) + ry * cos(b); rx = fx
                ry += swingUp * share * hypot(rx, rz)
                val scale = sqrt(dx * dx + dy * dy + dz * dz) / sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-5f)
                rx *= scale
                place(bone, j, p * 3, at, 0, dx, dy, dz, 0f, 0f, 1f, rx, ry * scale, rz * scale, 0f, 0f, 1f)
                at[0] += rx; at[1] += ry * scale; at[2] += rz * scale
                bone++
            }
        }
    }

    private fun legBones(i: Int, f: Foot, ankle: FloatArray, aloft: Boolean, ground: (Float, Float) -> Float, quick: Float, dt: Float) {
        val l = f.leg
        val hip = move(l.trunkPiece, l.hip[0], l.hip[1], l.hip[2])
        f.hipX = hip[0]; f.hipZ = hip[2]
        f.free = sqrt(max((STRAIGHT * f.length).pow(2) - (hip[1] + give - ankle[1]).pow(2), 0f))
        val target = ankle.copyOf()
        if (raised(f)) {
            val w = if (aloft) 1f else poseAmount
            val hang = floatArrayOf(hip[0] + (l.ankle[0] - l.hip[0]), hip[1] + 0.75f * (l.ankle[1] - l.hip[1]), hip[2] + (l.ankle[2] - l.hip[2]))
            for (k in 0 until 3) target[k] += (hang[k] - target[k]) * w
        }
        var ux = target[0] - hip[0]
        var uy = target[1] - hip[1]
        var uz = target[2] - hip[2]
        var d = sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(1e-5f)
        ux /= d; uy /= d; uz /= d
        val most = (l.upper + l.lower) * 0.9995f
        if (d > most * 1.002f && !f.swinging && !raised(f)) overReached++
        if (f.swinging) d = Gait.mix(soften(d, f.length), d, counts(f))
        d = d.coerceIn(abs(l.upper - l.lower) + 1e-4f, most)
        val cosA = ((l.upper * l.upper + d * d - l.lower * l.lower) / (2f * l.upper * d)).coerceIn(-1f, 1f)
        val along = l.upper * cosA
        val out = l.upper * sin(acos(cosA))
        // The knee bends the way it was drawn, and turns aside rather than go into the ground.
        val dot = l.pole[0] * ux + l.pole[1] * uy + l.pole[2] * uz
        var px = l.pole[0] - dot * ux
        var py = l.pole[1] - dot * uy
        var pz = l.pole[2] - dot * uz
        var pl = sqrt(px * px + py * py + pz * pz)
        if (pl < 1e-4f) { px = -uy; py = ux; pz = 0f; pl = hypot(px, py).coerceAtLeast(1e-5f) }
        px /= pl; py /= pl; pz /= pl
        val floor = kneeFloor(l) + ground(f.x, f.z) / size
        // The way across both, to turn the knee toward.
        var qx = uy * pz - uz * py
        var qy = uz * px - ux * pz
        var qz = ux * py - uy * px
        val need = (floor - hip[1] - uy * along) / out.coerceAtLeast(1e-5f)
        // It chooses the way to turn while the knee is free, and keeps it while the ground pushes.
        if (py >= need && qy != 0f && f.knee.at < 0.02f) f.side = sign(qy)
        qx *= f.side; qy *= f.side; qz *= f.side
        // Round a leg that stands upright the knee turns without rising: there it keeps its side.
        val slant = hypot(py, qy).coerceAtLeast(1e-5f)
        fun turnedFor(high: Float) = if (py >= high) 0f else
            (atan2(qy, py).let { if (it < 0f) it + TURN else it } - acos((high / slant).coerceIn(-1f, 1f))) * smooth(slant / UPRIGHT)
        // It begins to turn before it touches the ground, so that it does not flip.
        val a = max(turnedFor(need), f.knee.to(turnedFor(need + 0.35f * slant), 8f * quick, dt))
        val kx = hip[0] + ux * along + (px * cos(a) + qx * sin(a)) * out
        val ky = hip[1] + uy * along + (py * cos(a) + qy * sin(a)) * out
        val kz = hip[2] + uz * along + (pz * cos(a) + qz * sin(a)) * out
        val ax = hip[0] + ux * d
        val ay = hip[1] + uy * d
        val az = hip[2] + uz * d
        val o = i * 9
        joints[o] = hip[0]; joints[o + 1] = hip[1]; joints[o + 2] = hip[2]
        joints[o + 3] = kx; joints[o + 4] = ky; joints[o + 5] = kz
        joints[o + 6] = ax; joints[o + 7] = ay; joints[o + 8] = az
        val bone = spec.firstLegBone + i * 3
        val rest = cross(l.ankle[0] - l.hip[0], l.ankle[1] - l.hip[1], l.ankle[2] - l.hip[2], l.pole[0], l.pole[1], l.pole[2])
        val now = cross(ux, uy, uz, px * cos(a) + qx * sin(a), py * cos(a) + qy * sin(a), pz * cos(a) + qz * sin(a))
        val there = floatArrayOf(hip[0], hip[1], hip[2], kx, ky, kz)
        place(bone, l.hip, 0, there, 0, l.knee[0] - l.hip[0], l.knee[1] - l.hip[1], l.knee[2] - l.hip[2], rest[0], rest[1], rest[2], kx - hip[0], ky - hip[1], kz - hip[2], now[0], now[1], now[2])
        place(bone + 1, l.knee, 0, there, 3, l.ankle[0] - l.knee[0], l.ankle[1] - l.knee[1], l.ankle[2] - l.knee[2], rest[0], rest[1], rest[2], ax - kx, ay - ky, az - kz, now[0], now[1], now[2])
        // The foot stays level and keeps the way it was set down.
        val turned = if (aloft) 0f else wrap(f.heading - heading)
        val at = floatArrayOf(ax, ay, az)
        val tilt = if (aloft) 0f else f.pitch
        place(bone + 2, l.ankle, 0, at, 0, 1f, 0f, 0f, 0f, 0f, 1f, cos(turned) * cos(tilt), sin(tilt), sin(turned) * cos(tilt), -sin(turned), 0f, cos(turned))
    }

    private fun identity(bone: Int) {
        val o = bone * 12
        for (k in 0 until 12) bones[o + k] = 0f
        bones[o] = 1f; bones[o + 4] = 1f; bones[o + 8] = 1f
    }

    /** Where a bone takes a drawn point. */
    fun move(bone: Int, px: Float, py: Float, pz: Float): FloatArray {
        val r = turned(bone, px, py, pz)
        val o = bone * 12
        r[0] += bones[o + 9]; r[1] += bones[o + 10]; r[2] += bones[o + 11]
        return r
    }

    private fun turned(bone: Int, px: Float, py: Float, pz: Float): FloatArray {
        val o = bone * 12
        return floatArrayOf(
            bones[o] * px + bones[o + 1] * py + bones[o + 2] * pz,
            bones[o + 3] * px + bones[o + 4] * py + bones[o + 5] * pz,
            bones[o + 6] * px + bones[o + 7] * py + bones[o + 8] * pz,
        )
    }

    private val from = FloatArray(9)
    private val to = FloatArray(9)

    /** The rigid move of one bone: from its drawn origin, way and side to the posed ones. */
    private fun place(
        bone: Int, a: FloatArray, ao: Int, b: FloatArray, bo: Int,
        rx: Float, ry: Float, rz: Float, sx: Float, sy: Float, sz: Float,
        rx2: Float, ry2: Float, rz2: Float, sx2: Float, sy2: Float, sz2: Float,
    ) {
        axes(from, rx, ry, rz, sx, sy, sz)
        axes(to, rx2, ry2, rz2, sx2, sy2, sz2)
        val o = bone * 12
        for (i in 0 until 3) for (j in 0 until 3) bones[o + i * 3 + j] = to[i] * from[j] + to[3 + i] * from[3 + j] + to[6 + i] * from[6 + j]
        for (i in 0 until 3) bones[o + 9 + i] = b[bo + i] - (bones[o + i * 3] * a[ao] + bones[o + i * 3 + 1] * a[ao + 1] + bones[o + i * 3 + 2] * a[ao + 2])
    }

    private fun axes(out: FloatArray, x1: Float, y1: Float, z1: Float, sx: Float, sy: Float, sz: Float) {
        var l = sqrt(x1 * x1 + y1 * y1 + z1 * z1).coerceAtLeast(1e-6f)
        val ex = x1 / l
        val ey = y1 / l
        val ez = z1 / l
        var d = sx * ex + sy * ey + sz * ez
        var ax = sx - d * ex
        var ay = sy - d * ey
        var az = sz - d * ez
        l = sqrt(ax * ax + ay * ay + az * az)
        if (l < 1e-4f) {
            // A bone that points along its side: any way across will do, the same for drawn and posed.
            d = ey
            ax = -d * ex; ay = 1f - d * ey; az = -d * ez
            l = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(1e-6f)
        }
        out[0] = ex; out[1] = ey; out[2] = ez
        out[6] = ax / l; out[7] = ay / l; out[8] = az / l
        out[3] = out[7] * ez - out[8] * ey
        out[4] = out[8] * ex - out[6] * ez
        out[5] = out[6] * ey - out[7] * ex
    }

    private fun cross(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float) =
        floatArrayOf(ay * bz - az * by, az * bx - ax * bz, ax * by - ay * bx)

    private companion object {
        const val G = 9.81f
        /** Speeds backward as shares of sqrt(g leg): at ease, giving way, fleeing. */
        private val BACK = floatArrayOf(0.2f, 0.5f, 0.6f)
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
