package dev.inkweaver.app.touch

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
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

/**
 * Walks a [BodySpec] over the ground (IW-106). The body follows a goal no faster than its legs allow; every foot is
 * planted at a place in the world and stays there until it lifts and swings to the next one; the trunk takes its height
 * and tilt from the planted feet, the knees are solved from hip and foot. All bones are rigid. Ideas after Hecker et al.,
 * "Real-time Motion Retargeting to Highly Varied User-Created Morphologies" (2008); no code of it.
 */
class Walker(val spec: BodySpec) {
    private class Foot(val leg: BodySpec.Leg) {
        var x = 0f
        var z = 0f
        var lift = 0f
        var heading = 0f
        var swinging = false
        var fromX = 0f
        var fromZ = 0f
        var fromHeading = 0f
        var from = 0f
        /** Where the hip is over the body as posed last. */
        var hipX = leg.hip[0]
        var hipZ = leg.hip[2]
        var s = 0f
        // In walking the leg needs room to swing: how far the body sinks for it, how much of the drawn reach outward
        // the foot keeps, how far from under its hip it can then be, and how far it can go fore and aft.
        private val length = 0.985f * (leg.upper + leg.lower)
        private val high = (leg.hip[1] - leg.ankle[1]).coerceAtLeast(0f)
        private val room = min(0.92f * high, 0.9f * length)
        val sink = high - room
        val keep: Float
        val reach = sqrt(max(length * length - room * room, 0.04f * length * length))
        val stroke: Float
        /** How far out from under its hip the foot is at home in walking. */
        val rest: Float

        init {
            val ox = leg.ankle[0] - leg.hip[0]
            val oz = leg.ankle[2] - leg.hip[2]
            val out = hypot(ox, oz)
            val most = sqrt(max(0.84f * length * length - room * room, 0.01f * length * length))
            keep = if (out > most) most / out else 1f
            rest = out * keep
            stroke = (sqrt(max(reach * reach - (oz * keep) * (oz * keep), 0f)) - abs(ox * keep)).coerceAtLeast(0.12f * length)
        }

        /** Where the foot is at home: as drawn when it stands, drawn in as far as it needs when it walks. */
        fun homeX(w: Float) = leg.hip[0] + (leg.ankle[0] - leg.hip[0]) * (1f - w * (1f - keep))
        fun homeZ(w: Float) = leg.hip[2] + (leg.ankle[2] - leg.hip[2]) * (1f - w * (1f - keep))
    }

    private class Gait(val duty: Float, val offsets: FloatArray) {
        val standing: Int = (0 until 100).minOf { n -> offsets.count { frac(n / 100f + 0.001f - it) >= 1f - duty } }.coerceAtLeast(if (offsets.size > 1) 1 else 0)
    }

    /** Where the body is in the world and which way its front points, as `atan2(z, x)`. */
    var x = 0f; private set
    var z = 0f; private set
    var heading = 0f; private set
    var speed = 0f; private set
    private var turn = 0f
    private var turned = 0f
    private var waiting = false
    private var bending = 0f
    private var velX = 0f
    private var velZ = 0f
    private var started = false
    private var going = false
    private var phase = 0f
    /** 0 standing as drawn, 1 walking. */
    private var stepping = 0f
    /** The shortest stroke of any foot, in drawn units. */
    private val stroke get() = feet.minOfOrNull { it.stroke } ?: spec.legLength
    private var size = 1f
    private var pace = 0
    private var clock = 0f
    private var pose = Stand.UP
    private var poseAmount = 0f
    private var headTurn = 0f
    private var sway = 0f
    private var dyRear = 0f
    private var dyFront = 0f
    private var lagHeading = 0f
    private var lagRate = 0f
    private var lagUp = 0f
    private var lagUpRate = 0f

    private val feet = spec.legs.map { Foot(it) }
    private val gaits: List<Gait>

    /** Twelve numbers a bone: a rotation by rows and a shift, so that a drawn point p goes to R p + t. */
    val bones = FloatArray(spec.boneCount * 12)
    /** Hip, knee and ankle of every leg as posed, for drawing and measuring. */
    val joints = FloatArray(spec.legs.size * 9)
    /** The trunk joints as posed. */
    val spine = FloatArray(spec.trunk.size)
    /** True for every leg whose foot stands. */
    fun planted(leg: Int) = !aloft && !feet[leg].swinging
    /** True while it is off the ground, in a jump or flight. */
    var aloft = false; private set
    fun footX(leg: Int) = feet[leg].x
    fun footZ(leg: Int) = feet[leg].z
    /** How many feet the gait of this moment asks to stand at least. */
    val mustStand: Int get() = gaits[pace].standing
    /** Times a planted foot was farther from its hip than the leg is long. */
    var overReached = 0; private set

    init {
        // Rows from back to front, left and right, whatever the number of legs.
        val byRow = feet.indices.sortedBy { spec.legs[it].hip[0] }
        val row = IntArray(feet.size)
        var rows = 0
        var last = Float.NaN
        for (i in byRow) {
            val at = spec.legs[i].hip[0]
            if (last.isNaN() || at - last > 0.35f * spec.legLength) { rows++; last = at }
            row[i] = rows - 1
        }
        val right = BooleanArray(feet.size) { spec.legs[it].ankle[2] - spec.pivotZ > 0f }
        fun gait(duty: Float, offset: (Int) -> Float) = Gait(duty, FloatArray(feet.size) { frac(offset(it) + if (right[it]) 0.5f else 0f) })
        gaits = when (rows) {
            // Two legs, or one row: they alternate.
            1 -> listOf(gait(0.64f) { 0f }, gait(0.55f) { 0f }, gait(0.4f) { 0f })
            // Lateral sequence, diagonal pairs, bound.
            2 -> listOf(
                gait(0.66f) { row[it] * 0.25f },
                gait(0.5f) { row[it] * 0.5f },
                gait(0.38f) { row[it] * 0.5f + if (right[it]) 0.6f else 0f },
            )
            // Three and more rows: a wave from the back.
            else -> listOf(0.7f, 0.6f, 0.55f).map { duty -> gait(duty) { row[it] * (1f - duty) } }
        }
        for (i in 0 until spec.boneCount) identity(i)
    }

    fun reset() {
        started = false; going = false; speed = 0f; turn = 0f; turned = 0f; waiting = false; bending = 0f; velX = 0f; velZ = 0f; phase = 0f; poseAmount = 0f
        pose = Stand.UP; stepping = 0f; sway = 0f; dyRear = 0f; dyFront = 0f; pace = 0; lagRate = 0f; lagUp = 0f; lagUpRate = 0f
        headTurn = 0f; overReached = 0
        for (f in feet) { f.swinging = false; f.lift = 0f }
    }

    private fun homeX(f: Foot, atX: Float, atH: Float) = atX + size * ((f.homeX(stepping) - spec.pivotX) * cos(atH) - (f.homeZ(stepping) - spec.pivotZ) * sin(atH))
    private fun homeZ(f: Foot, atZ: Float, atH: Float) = atZ + size * ((f.homeX(stepping) - spec.pivotX) * sin(atH) + (f.homeZ(stepping) - spec.pivotZ) * cos(atH))

    /** How far a standing foot is, over the ground, from under its hip, were the body there. */
    private fun off(f: Foot, atX: Float, atZ: Float, atH: Float): Float {
        val hx = atX + size * ((f.hipX - spec.pivotX) * cos(atH) - (f.hipZ - spec.pivotZ) * sin(atH))
        val hz = atZ + size * ((f.hipX - spec.pivotX) * sin(atH) + (f.hipZ - spec.pivotZ) * cos(atH))
        return hypot(f.x - hx, f.z - hz) / size
    }

    /**
     * One frame toward the goal. [k] is the size of the body in the world, [urgent] 0 for calm, 1 to hurry, 2 to flee
     * or chase. [headYaw] turns the head in the body's space, [ground] is the height of the drawn ground, [stones]
     * are places no foot is set on. With [aloft] the feet hang from the body.
     */
    fun step(
        dt: Float, goalX: Float, goalZ: Float, goalHeading: Float, k: Float, urgent: Int = 0,
        stand: Stand = Stand.UP, headYaw: Float = 0f, aloft: Boolean = false,
        ground: (Float, Float) -> Float = FLAT, stones: List<Obstacle> = emptyList(),
    ) {
        if (!started || hypot(goalX - x, goalZ - z) > 6f) {
            started = true; x = goalX; z = goalZ; heading = goalHeading; size = k; lagHeading = heading; speed = 0f
            for (f in feet) { f.swinging = false; f.lift = 0f; f.x = homeX(f, x, heading); f.z = homeZ(f, z, heading); f.heading = heading }
        }
        if (k != size) {
            // The size changes only with the change of worlds: everything keeps its place about the body.
            val s = k / size
            for (f in feet) { f.x = x + (f.x - x) * s; f.z = z + (f.z - z) * s; f.fromX = x + (f.fromX - x) * s; f.fromZ = z + (f.fromZ - z) * s }
            size = k
        }
        val h = dt.coerceIn(0f, 0.05f)
        clock += h
        val leg = spec.legLength * size
        val natural = sqrt(G * leg)
        follow(h, goalX, goalZ, goalHeading, leg, natural, urgent, stand, aloft, stones)

        // Pose words come and go over a moment; to go anywhere it stands up first.
        val want = if (going || aloft) Stand.UP else stand
        if (want != pose && poseAmount < 0.02f) pose = want
        val to = if (want == pose && pose != Stand.UP) 1f else 0f
        poseAmount += (to - poseAmount).coerceIn(-1.2f * h, 1.2f * h)

        this.aloft = aloft
        steps(h, leg, natural, aloft, ground, stones)
        headTurn += (wrap(headYaw - headTurn)).coerceIn(-2.5f * h, 2.5f * h)
        build(h, leg, ground, aloft)
    }

    /** The body goes toward the goal as fast as its legs allow, calmly, and turns by stepping round. */
    private fun follow(dt: Float, goalX: Float, goalZ: Float, goalHeading: Float, leg: Float, natural: Float, urgent: Int, stand: Stand, aloft: Boolean, stones: List<Obstacle>) {
        val dx = goalX - x
        val dz = goalZ - z
        val d = hypot(dx, dz)
        if (d > (if (stand == Stand.UP) 0.7f else 2f) * leg) going = true
        if (d < 0.12f * leg) going = false
        val length = max(abs(spec.trunk[spec.trunk.size - 3] - spec.trunk[0]), spec.legLength) * size
        val way = atan2(dz, dx)
        // Near behind it, it steps backward rather than turning round.
        val backing = going && d < 1.5f * length && abs(wrap(way - goalHeading)) > 2.1f
        val face = if (going && !backing && d > 1.2f * leg) way else goalHeading
        // No faster than the stroke of the shortest leg and a calm beat allow; legs hurry only when something presses.
        val step = 2f * stroke * size / 0.66f
        val beat = sqrt(G / leg)
        val cruise = when {
            urgent >= 2 -> min(1.6f * natural, 1.6f * step * beat)
            urgent == 1 -> min(1.0f * natural, 1.0f * step * beat)
            d > 8f * leg -> min(0.8f * natural, 0.7f * step * beat)
            else -> min(0.36f * natural, 0.45f * step * beat)
        }
        val err = wrap(face - heading)
        val mostTurn = (0.9f * natural / length).coerceIn(0.5f, 2.6f)
        val wantTurn = (err * 3f).coerceIn(-mostTurn, mostTurn)
        turn += (wantTurn - turn).coerceIn(-5f * dt, 5f * dt)
        var wanted = if (going) min(cruise, max(d * 1.4f, 0.14f * natural)) else 0f
        if (going && !backing && d > 1.2f * leg) wanted *= cos(min(abs(err), (PI / 2).toFloat())).coerceAtLeast(0f)
        if (backing) wanted = min(wanted, 0.3f * natural)
        val most = max(cruise, 0.36f * natural) / 0.5f * dt
        speed += (wanted - speed).coerceIn(-most * 1.5f, most)
        // Far from the goal it walks the way its nose points and curves in; near it, straight there.
        val dir = if (going && !backing && d > 1.2f * leg) heading else way
        val nx = x + speed * cos(dir) * dt
        val nz = z + speed * sin(dir) * dt
        val nh = wrap(heading + turn * dt)
        // The body does not run away from a foot that still stands.
        var share = 1f
        if (!aloft) for (f in feet) if (!f.swinging) {
            val before = off(f, x, z, heading)
            val after = off(f, nx, nz, nh)
            // Some legs stand far out already; what counts is how much room is left to them.
            val free = max(0.85f * f.reach, f.rest + 0.5f * (f.reach - f.rest))
            val end = max(f.reach, f.rest + 0.1f * f.reach)
            if (after > free && after > before) share = min(share, ((end - after) / (end - free)).coerceIn(0f, 1f))
        }
        waiting = share < 0.5f
        velX = if (dt > 0f) share * (nx - x) / dt else 0f
        velZ = if (dt > 0f) share * (nz - z) / dt else 0f
        x += share * (nx - x)
        z += share * (nz - z)
        turned = if (dt > 0f) share * wrap(nh - heading) / dt else 0f
        heading = wrap(heading + share * wrap(nh - heading))
    }

    /** Lifts, swings and sets down the feet. */
    private fun steps(dt: Float, leg: Float, natural: Float, aloft: Boolean, ground: (Float, Float) -> Float, stones: List<Obstacle>) {
        if (aloft) {
            for (f in feet) { f.swinging = false; f.x = homeX(f, x, heading); f.z = homeZ(f, z, heading); f.heading = heading; f.lift = 0f }
            return
        }
        val v = max(hypot(velX, velZ), if (going) speed else 0f)
        val relative = v / natural
        // Walk, trot, run, each with room before it goes back.
        val wish = when {
            relative > 1.3f || (pace == 2 && relative > 1.1f) -> 2
            relative > 0.55f || (pace >= 1 && relative > 0.42f) -> 1
            else -> 0
        }
        if (feet.count { !it.swinging } >= gaits[wish].standing) pace = wish
        val gait = gaits[pace]
        val froude = v * v / (G * leg)
        val longest = 1.8f * stroke * size / gait.duty
        val stride = (2.3f * leg * froude.pow(0.3f)).coerceIn(min(0.35f * leg, longest), longest)
        stepping += ((if (going || feet.any { it.swinging }) 1f else 0f) - stepping).coerceIn(-1.5f * dt, 2.5f * dt)
        var away = false
        for (f in feet) if (!f.swinging && (hypot(homeX(f, x, heading) - f.x, homeZ(f, z, heading) - f.z) > 0.12f * leg)) away = true
        val swinging = feet.any { it.swinging }
        val slowest = 0.17f * sqrt(G / leg)
        var rate = v / stride
        if (away || swinging || going) rate = max(rate, slowest)
        phase = frac(phase + rate * dt)
        val swingShare = 1f - gait.duty
        for ((i, f) in feet.withIndex()) {
            if (!f.swinging) {
                val w = frac(phase - gait.offsets[i])
                val off = hypot(homeX(f, x, heading) - f.x, homeZ(f, z, heading) - f.z)
                // A foot left behind out of reach lifts as soon as the others can carry, whatever the beat says.
                val stretched = off(f, x, z, heading) > max(1.05f * f.reach, f.rest + 0.2f * f.reach) || (waiting && off > 0.03f * leg)
                val due = stretched || (w < swingShare * 0.6f && rate > 0f && (off > 0.1f * leg || v > 0.05f * natural))
                if (due && feet.count { !it.swinging } - 1 >= gait.standing) {
                    f.swinging = true
                    f.fromX = f.x; f.fromZ = f.z; f.fromHeading = f.heading
                    f.from = if (w < 0.6f * swingShare) w / swingShare else 0f
                    f.s = f.from
                }
            }
            if (!f.swinging) continue
            f.s += min(max(rate, slowest) * dt / swingShare, 0.2f)
            val cycle = 1f / max(rate, slowest)
            val remain = (1f - f.s).coerceAtLeast(0f) * swingShare * cycle
            // It comes down ahead of its hip, so that the body passes over it half way through its stand.
            val ahead = remain + 0.5f * gait.duty * cycle
            val atH = wrap(heading + turn * ahead)
            var tx = homeX(f, x + velX * ahead, atH)
            var tz = homeZ(f, z + velZ * ahead, atH)
            for (o in stones) {
                val r = o.radius + 0.05f * leg
                val d = hypot(tx - o.x, tz - o.z)
                if (d < r && r < 2f * leg) { val push = r / d.coerceAtLeast(1e-3f); tx = o.x + (tx - o.x) * push; tz = o.z + (tz - o.z) * push }
            }
            val p = ((f.s - f.from) / (1f - f.from).coerceAtLeast(0.05f)).coerceIn(0f, 1f)
            val e = p * p * (3f - 2f * p)
            // Never farther from its hip than the leg reaches, wherever the body was thought to be by now.
            val hx = x + size * ((f.hipX - spec.pivotX) * cos(heading) - (f.hipZ - spec.pivotZ) * sin(heading))
            val hz = z + size * ((f.hipX - spec.pivotX) * sin(heading) + (f.hipZ - spec.pivotZ) * cos(heading))
            val far = hypot(tx - hx, tz - hz)
            val most = (0.92f + 0.6f * remain) * f.reach * size
            if (far > most) { tx = hx + (tx - hx) * most / far; tz = hz + (tz - hz) * most / far }
            f.x = f.fromX + (tx - f.fromX) * e
            f.z = f.fromZ + (tz - f.fromZ) * e
            f.heading = wrap(f.fromHeading + wrap(atH - f.fromHeading) * e)
            f.lift = 0.16f * leg * sin(PI.toFloat() * p)
            if (f.s >= 1f) { f.swinging = false; f.lift = 0f }
        }
    }

    /** Trunk, neck, head, legs and what hangs, from the feet. */
    private fun build(dt: Float, leg: Float, ground: (Float, Float) -> Float, aloft: Boolean) {
        val c = cos(heading)
        val s = sin(heading)
        val t = spec.trunk
        val n = spec.trunkPieces
        val rearX = t[0]
        val frontX = t[n * 3]
        val span = (frontX - rearX).let { if (abs(it) < 0.05f) 1f else it }
        // Where each foot is, in the body's own space.
        val ankles = Array(feet.size) { i ->
            val f = feet[i]
            val dx = (f.x - x) / size
            val dz = (f.z - z) / size
            floatArrayOf(dx * c + dz * s + spec.pivotX, f.leg.ankle[1] + (ground(f.x, f.z) + f.lift) / size, -dx * s + dz * c + spec.pivotZ)
        }
        // The trunk sinks as far as the feet that carry it ask.
        var rear = 0f
        var front = 0f
        for ((i, f) in feet.withIndex()) {
            if (f.swinging || aloft) continue
            val hip = f.leg.hip
            val a = ankles[i]
            val long = 0.985f * (f.leg.upper + f.leg.lower)
            val aside = hypot(a[0] - f.hipX, a[2] - f.hipZ)
            val high = sqrt(max(long * long - aside * aside, 0.16f * long * long))
            val drop = min(0f, a[1] + high - hip[1])
            val u = ((hip[0] - rearX) / span).coerceIn(0f, 1f)
            if (u < 0.5f || n == 0) rear = min(rear, drop)
            if (u >= 0.5f) front = min(front, drop)
        }
        // One row, or too many for a tilt to serve them all: the trunk sinks level.
        val level = spec.trunkPieces > 2 || feet.all { it.leg.hip[0] - rearX < 0.5f * span } || feet.all { it.leg.hip[0] - rearX >= 0.5f * span }
        if (level) { rear = min(rear, front); front = rear }
        val sink = feet.maxOf { it.sink } * stepping
        rear = min(rear, -sink)
        front = min(front, -sink)
        val height = spec.legs.map { it.hip[1] - it.ankle[1] }.average().toFloat().coerceAtLeast(0.02f)
        val long = abs(frontX - rearX)
        when (pose) {
            Stand.SIT -> rear -= 0.65f * height * poseAmount
            Stand.LIE -> { rear -= 0.7f * height * poseAmount; front -= 0.7f * height * poseAmount }
            Stand.CROUCH -> { rear -= 0.35f * height * poseAmount; front -= 0.35f * height * poseAmount }
            Stand.REAR -> front += 0.55f * max(long, height) * poseAmount
            Stand.UP -> {}
        }
        // Bones of unequal length cannot fold closer than their difference: no sinking past that.
        var lowestRear = -1e9f
        var lowestFront = -1e9f
        for ((i, f) in feet.withIndex()) {
            if (f.swinging || aloft) continue
            val a = ankles[i]
            val least = abs(f.leg.upper - f.leg.lower) * 1.04f
            val aside = hypot(a[0] - f.hipX, a[2] - f.hipZ)
            val floor = a[1] + sqrt(max(least * least - aside * aside, 0f)) - f.leg.hip[1]
            val u = ((f.leg.hip[0] - rearX) / span).coerceIn(0f, 1f)
            if (level || u < 0.5f) lowestRear = max(lowestRear, floor)
            if (level || u >= 0.5f) lowestFront = max(lowestFront, floor)
        }
        rear = max(rear, min(lowestRear, 0f))
        front = max(front, min(lowestFront, 0f))
        // It gives way at once and comes up gently.
        dyRear += (rear - dyRear) * min(1f, (if (rear < dyRear) 40f else 8f) * dt)
        dyFront += (front - dyFront) * min(1f, (if (front < dyFront) 40f else 8f) * dt)
        val moving = (speed / (0.2f * sqrt(G * leg))).coerceIn(0f, 1f)
        val bob = -0.018f * spec.legLength * moving * (1f + cos(4f * PI.toFloat() * phase))
        // The weight goes over the legs that stand.
        var side = 0f
        for (f in feet) if (!f.swinging) side += if (f.leg.ankle[2] > spec.pivotZ) 1f else -1f
        val wantSway = if (feet.size == 0) 0f else 0.06f * spec.legLength * moving * (side / feet.size) * 2f
        sway += (wantSway - sway) * min(1f, 8f * dt)
        val breath = 0.006f * spec.legLength * sin(2.1f * clock)
        bending += ((turned * 0.22f).coerceIn(-0.3f, 0.3f) - bending).coerceIn(-0.8f * dt, 0.8f * dt)
        val bend = bending

        // The trunk joints: where they would be, then each piece at its own length from the one before.
        var px = 0f
        var py = 0f
        var pz = 0f
        for (j in 0..n) {
            val u = ((t[j * 3] - rearX) / span).coerceIn(0f, 1f)
            var wx = t[j * 3]
            val wy = t[j * 3 + 1] + dyRear + (dyFront - dyRear) * u + bob + if (j == n) breath else 0f
            val wz = t[j * 3 + 2] + sway
            if (j == 0) { px = wx; py = wy; pz = wz } else {
                val rx = wx - px
                val ry = wy - py
                // In a turn the front points into it.
                val rz = wz - pz + rx * bend * (u - 0.5f)
                val len = sqrt((t[j * 3] - t[j * 3 - 3]).pow(2) + (t[j * 3 + 1] - t[j * 3 - 2]).pow(2) + (t[j * 3 + 2] - t[j * 3 - 1]).pow(2))
                val l = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-5f)
                px += rx / l * len; py += ry / l * len; pz += rz / l * len
            }
            spine[j * 3] = px; spine[j * 3 + 1] = py; spine[j * 3 + 2] = pz
        }
        for (j in 0 until n) {
            // Pelvis and shoulders roll in turn.
            val roll = 0.05f * moving * sin(2f * PI.toFloat() * phase) * if (n < 2) 0f else 1f - 2f * j / (n - 1f)
            place(
                j, t, j * 3, spine, j * 3,
                t[j * 3 + 3] - t[j * 3], t[j * 3 + 4] - t[j * 3 + 1], t[j * 3 + 5] - t[j * 3 + 2], 0f, 0f, 1f,
                spine[j * 3 + 3] - spine[j * 3], spine[j * 3 + 4] - spine[j * 3 + 1], spine[j * 3 + 5] - spine[j * 3 + 2], 0f, sin(roll), cos(roll),
            )
        }

        // The head stays quiet in space while the body walks under it.
        val chest = floatArrayOf(t[n * 3], t[n * 3 + 1], t[n * 3 + 2])
        val chestNow = floatArrayOf(spine[n * 3], spine[n * 3 + 1], spine[n * 3 + 2])
        val head = spec.head
        if (head != null) {
            val tx = head[0]
            val ty = head[1] + dyFront
            val tz = head[2]
            var rx = tx - chestNow[0]
            var ry = ty - chestNow[1]
            var rz = tz - chestNow[2]
            val len = BodySpec.distance(head, chest)
            val l = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-5f)
            rx *= len / l; ry *= len / l; rz *= len / l
            place(spec.neckBone, chest, 0, chestNow, 0, head[0] - chest[0], head[1] - chest[1], head[2] - chest[2], 0f, 0f, 1f, rx, ry, rz, 0f, 0f, 1f)
            val at = floatArrayOf(chestNow[0] + rx, chestNow[1] + ry, chestNow[2] + rz)
            val a = -headTurn
            place(spec.headBone, head, 0, at, 0, 1f, 0f, 0f, 0f, 0f, 1f, cos(a), 0f, sin(a), -sin(a), 0f, cos(a))
        }

        var high = 0f
        for ((i, f) in feet.withIndex()) legBones(i, f, ankles[i], aloft, ground)

        // What hangs comes after, on a soft spring.
        lagRate += (90f * wrap(heading - lagHeading) - 7f * lagRate) * dt
        lagHeading = wrap(lagHeading + lagRate * dt)
        high = (dyRear + dyFront) * 0.5f + bob
        lagUpRate += (110f * (high - lagUp) - 8f * lagUpRate) * dt
        lagUp += lagUpRate * dt
        val swingSide = wrap(lagHeading - heading).coerceIn(-0.35f, 0.35f) + 0.05f * sin(1.7f * clock) + 0.07f * moving * sin(2f * PI.toFloat() * phase)
        val swingUp = ((lagUp - high) / spec.legLength).coerceIn(-0.25f, 0.25f)
        var bone = spec.firstChainBone
        for (chain in spec.chains) {
            val j = chain.joints
            val at = move(chain.parent, j[0], j[1], j[2])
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
                ry += swingUp * share * hypot(rx, rz)
                val scale = sqrt(dx * dx + dy * dy + dz * dz) / sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-5f)
                rx *= scale
                place(bone, j, p * 3, at, 0, dx, dy, dz, 0f, 0f, 1f, rx, ry * scale, rz * scale, 0f, 0f, 1f)
                at[0] += rx; at[1] += ry * scale; at[2] += rz * scale
                // Nothing that hangs goes into the ground.
                at[1] = max(at[1], min(j[p * 3 + 4], 0.05f * spec.legLength))
                bone++
            }
        }
    }

    private fun legBones(i: Int, f: Foot, ankle: FloatArray, aloft: Boolean, ground: (Float, Float) -> Float) {
        val l = f.leg
        val hip = move(l.trunkPiece, l.hip[0], l.hip[1], l.hip[2])
        f.hipX = hip[0]; f.hipZ = hip[2]
        val target = ankle.copyOf()
        if (aloft || (pose == Stand.REAR && l.hip[0] > 0.5f * (spec.trunk[0] + spec.trunk[spec.trunk.size - 3]))) {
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
        if (d > most * 1.002f && !f.swinging && !aloft && pose == Stand.UP) overReached++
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
        val floor = min(l.knee[1], 0.08f * spec.legLength) + ground(f.x, f.z) / size
        var kx = 0f
        var ky = 0f
        var kz = 0f
        // The way across both, to turn the knee toward.
        var qx = uy * pz - uz * py
        var qy = uz * px - ux * pz
        var qz = ux * py - uy * px
        if (qy < 0f) { qx = -qx; qy = -qy; qz = -qz }
        var a = 0f
        while (true) {
            kx = hip[0] + ux * along + (px * cos(a) + qx * sin(a)) * out
            ky = hip[1] + uy * along + (py * cos(a) + qy * sin(a)) * out
            kz = hip[2] + uz * along + (pz * cos(a) + qz * sin(a)) * out
            if (ky >= floor || a > 1.5f) break
            a += 0.2f
        }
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
        place(bone + 2, l.ankle, 0, at, 0, 1f, 0f, 0f, 0f, 0f, 1f, cos(turned), 0f, sin(turned), -sin(turned), 0f, cos(turned))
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
        val FLAT: (Float, Float) -> Float = { _, _ -> 0f }
        fun frac(v: Float) = v - kotlin.math.floor(v)
        fun wrap(a: Float): Float {
            val two = (2.0 * PI).toFloat()
            var r = a % two
            if (r > PI) r -= two
            if (r < -PI) r += two
            return r
        }
    }
}
