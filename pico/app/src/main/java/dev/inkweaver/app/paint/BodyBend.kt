package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Anatomy
import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFrame
import dev.inkweaver.app.form.Box
import dev.inkweaver.app.form.Curl
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.Fan
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Line
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.Orb
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.Part
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Spike
import dev.inkweaver.app.form.SubjectMaterial
import dev.inkweaver.app.touch.TouchNumbers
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
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Two movements laid over the posed skin of any drawing (IW-45, IW-58): the head turns as one rigid piece with
 * everything on it, bending only at a soft neck, and the free length of a really long body follows its leader by
 * angle, each piece a little later than the one before. Where the whole body is tilted, every head that has a place of
 * its own turns back on its neck and stays level. Nothing remembers places. It reads only geometry.
 */
internal class BodyBend private constructor(
    private val frame: BodyFrame,
    /** The solids and details that turn with the head, in design space; empty when there is no separate head. */
    private val head: List<Capsule>,
    private val pivotX: Float, private val pivotZ: Float,
    private val neckWidth: Float,
    private val maxHeadYaw: Float,
    private val headReach: Float,
    /** The chain at rest, head first, (x, y, z) per joint; empty for a body that is not long. */
    val restChain: FloatArray,
    /** How many pieces behind the head never bend, because legs or wings carry them. */
    private val stiff: Int,
    /** How far the body reaches out from the chain. */
    private val girth: Float,
    /** The mean radius of the chain itself, without what stands out from it. */
    private val thick: Float,
    /** The heads that are carried level: one, or each of several that stand apart. */
    private val necks: List<Neck>,
    /**
     * How far the whole body may tip without meaning to, in radians. A face with no head of its own (sunk into the
     * trunk) cannot be turned back, so such a body tips no farther than a face may lean.
     */
    val room: Float,
    /** How far winding with its whole length belongs to this body, 0 to 1 (IW-191). */
    val winding: Float,
    /** Local skin radius along a free, soft ground spine, or null for other bodies. */
    private val groundProfile: FloatArray?,
) {
    /**
     * [head] is each vertex's share of the head turn, [share] its weight on every piece of the chain, [level] its share
     * in the levelling of every head.
     */
    class Binding(
        val head: FloatArray, val share: FloatArray, val level: Array<FloatArray>,
        val station: FloatArray?, val onBelly: BooleanArray?,
    )

    /** Where the eyes are and how large the head is, and the lowest points of the head and of everything. */
    class Face(val eyeX: Float, val eyeY: Float, val size: Float, val headLow: Float, val low: Float)

    /** Where one head sits on its body (canonical space), how soft its neck is and how far that bends, in radians. */
    private class Neck(
        val head: List<Capsule>, val x: Float, val y: Float, val z: Float, var width: Float, val most: Float, val reach: Float,
    ) {
        /** The tilt it has taken back so far, about the design's x and z axes. */
        var tiltX = 0f
        var tiltZ = 0f
    }

    /** A round-ended piece from [a] to [b]; a ball or box is one with equal ends and three radii. */
    private class Capsule(val a: P3, val b: P3, val rx: Float, val ry: Float, val rz: Float) {
        /** Which part of the drawing it is a piece of. */
        var of = 0

        /** Signed distance to the surface, near enough for ellipsoids. */
        fun distance(x: Float, y: Float, z: Float): Float {
            val ux = b.x - a.x; val uy = b.y - a.y; val uz = b.z - a.z
            val l = ux * ux + uy * uy + uz * uz
            val t = if (l < 1e-8f) 0f else (((x - a.x) * ux + (y - a.y) * uy + (z - a.z) * uz) / l).coerceIn(0f, 1f)
            val dx = x - a.x - ux * t; val dy = y - a.y - uy * t; val dz = z - a.z - uz * t
            val d = sqrt(dx * dx + dy * dy + dz * dz)
            if (rx == ry && ry == rz) return d - rx
            val k = sqrt(dx * dx / (rx * rx) + dy * dy / (ry * ry) + dz * dz / (rz * rz))
            return if (k < 1e-4f) -min(rx, min(ry, rz)) else d * (1f - 1f / k)
        }

        val volume: Float get() {
            val x = b.x - a.x; val y = b.y - a.y; val z = b.z - a.z
            return rx * ry * rz * 4.19f + 3.14f * rx * rz * sqrt(x * x + y * y + z * z)
        }
    }

    val joints: Int = restChain.size / 3
    private val pieces = maxOf(0, joints - 1)
    /** The chain as it is now, in the body's own space. */
    val chain: FloatArray = restChain.copyOf()
    /** A thick body bends less at each joint, so that its inner side never folds. */
    private val maxJoint = if (pieces == 0) 0f else
        min(MAX_JOINT, FOLD * hypot(hypot(restChain[3] - restChain[0], restChain[4] - restChain[1]), restChain[5] - restChain[2]) / girth)
    var headYaw = 0f; private set
    /** The angle of each piece against the piece before it, and the same summed from the head. */
    private val angle = FloatArray(pieces)
    private val before = FloatArray(pieces)
    private val heading = FloatArray(pieces)
    private val nextHeading = FloatArray(pieces)
    private var lastYaw = Float.NaN
    private var bent = false
    private val next = FloatArray(restChain.size)
    /** The chain as the following of turns and paths last laid it. */
    private val laid = restChain.copyOf()
    /** The flight whose path the body follows, height and all (IW-130); null on the ground. */
    var air: CreatureLife? = null
    private val climb = FloatArray(pieces)
    private val beforeClimb = FloatArray(pieces)
    private val here = FloatArray(3)
    private val there = FloatArray(3)

    /** True while a long body lives with its whole length (IW-187): [chain] is then its own loose shape, not the drawn one. */
    var winds = false; private set
    /** How much of its wave the winding has taken over just now, 0 to 1; the trunk's soft wave has the rest. */
    var taken = 0f; private set
    /** Seconds it has been living: it is seen as drawn first, then flows out of that shape. */
    private var lived = 0f
    private var beat = 0f
    private var stir = 0f
    private var lift = 0f
    private var roll = 0f
    private var gaze = 0f
    private var fallClock: FloatArray? = null
    private var aloft = 0f
    private val length = (0 until pieces).sumOf { pieceLength(it).toDouble() }.toFloat()
    private val drawnHeight = if (comesDown) spanOn(1) else 0f
    private val drawnWidth = if (comesDown) maxOf(spanOn(0), spanOn(2), 2f * thick) else 0f
    private val drawnTop = if (comesDown) (0..pieces).maxOf { restChain[it * 3 + 1] } else 0f
    private val drawnMiddleX = if (comesDown) middleOn(0) else 0f
    private val drawnMiddleZ = if (comesDown) middleOn(2) else 0f
    /** The way from head to tail as drawn, seen from above; a body drawn upright runs back from its front. */
    private val along = if (pieces == 0) 0f else {
        val dx = restChain[pieces * 3] - restChain[0]; val dz = restChain[pieces * 3 + 2] - restChain[2]
        if (hypot(dx, dz) < 0.3f * length) Math.PI.toFloat() else atan2(-dz, dx)
    }
    /** The pieces inside a head: they keep the direction they were drawn with. */
    private val inHead = BooleanArray(pieces) { i ->
        val o = i * 3
        val x = (restChain[o] + restChain[o + 3]) / 2; val y = (restChain[o + 1] + restChain[o + 4]) / 2
        val z = (restChain[o + 2] + restChain[o + 5]) / 2
        necks.any { n -> n.head.any { it.distance(frame.toDesignX(x, z), y, frame.toDesignZ(x, z)) < 0f } }
    }
    private val restFrames = FloatArray(pieces * 9).also { frames(restChain, along, it) }
    private val liveFrames = FloatArray(pieces * 9)
    /** Per piece the turn from the drawn shape to the living one, a 3 by 3 matrix. */
    private val turns = FloatArray(pieces * 9)

    private fun pieceLength(i: Int): Float {
        val o = i * 3
        return max(1e-4f, hypot(hypot(restChain[o + 3] - restChain[o], restChain[o + 4] - restChain[o + 1]), restChain[o + 5] - restChain[o + 2]))
    }

    private fun spanOn(axis: Int): Float =
        (0..pieces).maxOf { restChain[it * 3 + axis] } - (0..pieces).minOf { restChain[it * 3 + axis] }

    private fun middleOn(axis: Int): Float =
        0.5f * ((0..pieces).maxOf { restChain[it * 3 + axis] } + (0..pieces).minOf { restChain[it * 3 + axis] })

    /** For each piece of [of]: forward, across and up, carried down from the head so that nothing twists. */
    internal fun frames(of: FloatArray, way: Float, out: FloatArray) {
        var sx = sin(way); var sy = 0f; var sz = cos(way)
        var px = 0f; var py = 0f; var pz = 0f
        for (i in 0 until pieces) {
            val o = i * 3
            var fx = of[o + 3] - of[o]; var fy = of[o + 4] - of[o + 1]; var fz = of[o + 5] - of[o + 2]
            val l = max(1e-5f, sqrt(fx * fx + fy * fy + fz * fz))
            fx /= l; fy /= l; fz /= l
            val d = sx * fx + sy * fy + sz * fz
            val turn = 1f + px * fx + py * fy + pz * fz
            if (comesDown && i > 0 && turn > 1e-3f) {
                // Parallel transport along the shorter turn.
                val k = d / turn
                sx -= k * (px + fx); sy -= k * (py + fy); sz -= k * (pz + fz)
            } else if (comesDown && i == 0 && abs(d) > 0.999f) {
                // The reference side lies along the first link. Start with world up projected across it.
                sx = -fy * fx; sy = 1f - fy * fy; sz = -fy * fz
            } else {
                // At a reversal, turn about the carried side. Project it onto the new link's cross-section.
                sx -= d * fx; sy -= d * fy; sz -= d * fz
            }
            val n = max(1e-5f, sqrt(sx * sx + sy * sy + sz * sz))
            sx /= n; sy /= n; sz /= n
            val m = i * 9
            out[m] = fx; out[m + 1] = fy; out[m + 2] = fz
            out[m + 3] = sx; out[m + 4] = sy; out[m + 5] = sz
            out[m + 6] = fy * sz - fz * sy; out[m + 7] = fz * sx - fx * sz; out[m + 8] = fx * sy - fy * sx
            px = fx; py = fy; pz = fz
        }
    }

    /** Whether this body can live with its whole length: a long one whose chain nothing holds. */
    fun canWind(legs: Int, flying: Boolean): Boolean = winding > 0f && pieces > 2 && stiff == 0 && (legs == 0 || flying) && !tangled

    val comesDown: Boolean get() = groundProfile != null
    private var fallStretch = 1f
    private var fallPlanned = false
    private var fallTarget: FloatArray? = null
    private var fallContact = 1f
    private var fallTwist = FloatArray(if (comesDown) pieces * 2 else 0)
    private val fallDuration get() = GROUND_FLOW * fallStretch

    /** Share the rest geometry with the worker, with separate pose, neck and skin scratch space. */
    fun descentPreview() = BodyBend(
        frame, head, pivotX, pivotZ, neckWidth, maxHeadYaw, headReach, restChain, stiff, girth, thick,
        necks.map { Neck(it.head, it.x, it.y, it.z, it.width, it.most, it.reach) }, room, winding, groundProfile,
    )

    fun installDescent(preview: BodyBend) {
        fallClock = preview.fallClock
        fallTarget = preview.fallTarget
        fallTwist = preview.fallTwist
        fallContact = preview.fallContact
        fallStretch = preview.fallStretch
        fallPlanned = true
    }

    /** Sample the planted descent before playing it. The visitor plan uses the same clock as the live skin. */
    fun previewDescent(look: Float, sample: (Int) -> Unit) {
        val radii = groundProfile!!
        val clock = groundClock(0f, radii, true)
        fallClock = clock
        headYaw = 0f
        fallPlanned = true
        for (i in 0..DESCENT_SAMPLES) {
            val t = i.toFloat() / DESCENT_SAMPLES
            lived = GROUND_HOLD + t * GROUND_FLOW
            winds = i != 0
            bent = winds
            if (winds) {
                val time = poseTime(clock, t, true)
                layDescent(time)
                setSkinTurns()
            } else restChain.copyInto(chain)
            sample(i)
        }
        gaze = look.coerceIn(-MAX_HEAD_YAW, MAX_HEAD_YAW)
        turnSkin(layGround(GROUND_FLOW, 0f, 0f, radii, 1f))
        sample(DESCENT_SAMPLES + 1)
    }

    fun stretchDescent(factor: Float): Float {
        fallStretch = factor.coerceIn(1f, (GROUND_FLOW + 1.5f) / GROUND_FLOW)
        return fallStretch
    }

    private val skinFloor = FloatArray(if (comesDown) pieces * CONTACT_SAMPLES + 1 else 0)
    private val skinShift = FloatArray(skinFloor.size)
    private var contactStartsAt = 1f

    /** A line that folds back on itself over and over is a tangle and no spine: unrolled it would sprawl anywhere. */
    private val tangled = pieces > 0 && (0..2).sumOf { axis ->
        val across = spanOn(axis)
        (across * across).toDouble()
    } < (FOLDED * length).toDouble().pow(2)

    /**
     * Lays the whole body into its living shape, after [update]: a wave running from head to tail, the front rising in
     * one soft curve over more than half the length, curves when it coils. [wave] is how much it asks to wave and
     * [waves] how many waves lie on it, [upward] a wave up and down instead of across, [speed] in drawing units a second,
     * [rear] and [coil] how far it rears or coils just now. [canCreep], [canRear] and [canCoil] say what it is able to:
     * how strongly it winds when it goes, how high it comes up, and how much it lies in curves at rest. All 0 to 1.
     * No pose is held still: the wave goes on in every one. No curve is tighter than three times its thickness.
     */
    fun weave(
        dt: Float, wave: Float, waves: Float, upward: Boolean, speed: Float, rear: Float, coil: Float,
        canCreep: Float = 0.5f, canRear: Float = 0.5f, canCoil: Float = 0f, ground: Float = 0f, look: Float = 0f,
        firstSight: Boolean = false,
        openingTime: Float = -1f,
    ) {
        if (pieces < 3) return
        val step = dt.coerceIn(0f, 0.05f)
        lived = if (openingTime >= 0f) openingTime else lived + step
        if (groundProfile != null) {
            settle(step, speed, rear, coil, canCreep, canRear, canCoil, ground, groundProfile, look, firstSight)
            return
        }
        winds = true; bent = true; active = true
        val loose = winding * smooth((lived - AS_DRAWN_SEC) / FLOW_SEC)
        taken = loose
        val going = smooth(speed / (GOING * length))
        stir += (going - stir) * min(1f, 2f * step)
        // From the ground into the air and back over a moment.
        aloft += ((if (air != null) 1f else 0f) - aloft).coerceIn(-0.6f * step, 0.6f * step)
        // At rest it comes up and lies in curves of its own accord, more and less, never held.
        val idle = (1f - stir) * (0.65f + 0.35f * sin(IDLE_TURN * lived))
        val wantRear = max(rear.coerceIn(0f, 1f) * (0.5f + canRear), REST_REAR * canRear * idle)
        val wantCoil = max(coil.coerceIn(0f, 1f), REST_COIL * canCoil * idle)
        lift += (wantRear - lift).coerceIn(-step, step)
        roll += (wantCoil - roll).coerceIn(-0.6f * step, 0.6f * step)
        beat = (beat + step * (REST_HZ + (GOING_HZ - REST_HZ) * stir)) % 1f
        val tau = 2f * Math.PI.toFloat()
        // A thin body keeps a wider curve than its thickness asks for, or it looks broken; a sine of this many
        // waves may then swing this far.
        val radius = maxOf(
            BEND_RADIUS_LIVING * thick, girth / FOLD,
            (ROUND_OF_LENGTH + (AIR_ROUND - ROUND_OF_LENGTH) * aloft) * length,
        )
        val n = waves.coerceIn(0.6f, 2f - 0.9f * aloft)
        val most = min(MOST_SWAY, length / (tau * n * radius))
        val strength = wave.coerceIn(0f, 1f)
        var across = min(most, (0.3f + 0.3f * strength) * (1f + stir * (0.3f + canCreep.coerceIn(0f, 1f))))
        // A little up and down on the ground, too: breathing, and seen from the side.
        var high = min(0.5f * most, 0.1f + 0.1f * strength)
        if (upward) { high = across; across *= 0.25f }
        // In the air the flown path already sways it across; the large curves go up and down.
        across *= 1f - aloft
        high += (min(0.9f, most) - high) * aloft
        // The front rises as high as it was drawn, spread over the front of the body, and higher when it rears.
        var low = Float.MAX_VALUE
        var top = -Float.MAX_VALUE
        for (j in 0..pieces) {
            low = min(low, restChain[j * 3 + 1])
            if (j <= pieces / 2) top = max(top, restChain[j * 3 + 1])
        }
        val tall = (min(MOST_HIGH * length, top - low) + lift * REAR_OF_LENGTH * length).coerceAtLeast(0f)
        val front = FRONT_OF_LENGTH * length
        val rise = (1f - aloft) * minOf(MOST_PITCH, 2f * tall / front, front / (Math.PI.toFloat() * radius))
        val round = min(MOST_ROUND, length / radius)
        // The curve across, the curve up and down and the coil share one smallest radius: where they add up to
        // more, the joints stop at it one after another and the curve turns into a tight J.
        val turning = tau * n / length
        val vertical = high * turning + rise * Math.PI.toFloat() / front
        val level = sqrt(max(0f, 1f / (radius * radius) - vertical * vertical))
        across = min(across, max(LEAST_SWAY * most, (level - roll * (1f - aloft) * round / length) / turning))
        var climbing = 0f
        if (air != null) {
            for (i in 0 until pieces) climbing += atan2(climb[i], pieceLength(i))
            climbing /= pieces
        }

        var s = 0f
        var px = 0f; var py = 0f; var pz = 0f
        next[0] = 0f; next[1] = 0f; next[2] = 0f
        for (i in 0 until pieces) {
            val o = i * 3
            val len = pieceLength(i)
            val u = (s + len / 2) / length
            s += len
            val dx = (restChain[o + 3] - restChain[o]) / len; val dy = (restChain[o + 4] - restChain[o + 1]) / len
            val dz = (restChain[o + 5] - restChain[o + 2]) / len
            val flat = hypot(dx, dz)
            val turned = heading[i]
            val drawn = if (flat < 1e-4f) along else atan2(-dz, dx)
            val rx = flat * cos(drawn + turned); val rz = -flat * sin(drawn + turned)
            // The wave grows from a quiet head; the tail is never still.
            val grown = 0.25f + 0.75f * smooth(u / 0.35f)
            val at = tau * (n * u - beat)
            var yaw = along + turned + across * grown * sin(at) + roll * (1f - aloft) * round * (u - 0.35f)
            var pitch = climbing * aloft + high * grown * cos(at) -
                if (u < FRONT_OF_LENGTH) sin(Math.PI.toFloat() * u / FRONT_OF_LENGTH).let { rise * it * it } else 0f
            if (inHead[i]) { yaw = drawn + turned; pitch = atan2(dy, max(flat, 1e-4f)) }
            var ux = (1f - loose) * rx + loose * cos(pitch) * cos(yaw)
            var uy = (1f - loose) * dy + loose * sin(pitch)
            var uz = (1f - loose) * rz - loose * cos(pitch) * sin(yaw)
            val l = max(1e-5f, sqrt(ux * ux + uy * uy + uz * uz))
            ux /= l; uy /= l; uz /= l
            if (i > 0) {
                val o0 = o - 3
                val l0 = pieceLength(i - 1)
                val asDrawn = acos((((restChain[o0 + 3] - restChain[o0]) * dx + (restChain[o0 + 4] - restChain[o0 + 1]) * dy +
                    (restChain[o0 + 5] - restChain[o0 + 2]) * dz) / l0).coerceIn(-1f, 1f))
                val bound = max(asDrawn * (1f - loose), len / radius)
                val turn = acos((ux * px + uy * py + uz * pz).coerceIn(-1f, 1f))
                if (turn > bound && turn > 1e-3f) {
                    val a = sin(turn - bound) / sin(turn); val b = sin(bound) / sin(turn)
                    ux = a * px + b * ux; uy = a * py + b * uy; uz = a * pz + b * uz
                }
            }
            px = ux; py = uy; pz = uz
            next[o + 3] = next[o] + ux * len; next[o + 4] = next[o + 1] + uy * len; next[o + 5] = next[o + 2] + uz * len
        }
        // On the ground it stays where it was drawn: the same middle and lowest place. In the air the flight puts
        // the head somewhere, so the head stays where it was drawn and the rest winds behind it.
        var mx = 0f; var my = 0f; var mz = 0f
        var bottom = Float.MAX_VALUE
        for (j in 0..pieces) {
            mx += restChain[j * 3] - next[j * 3]; my += restChain[j * 3 + 1] - next[j * 3 + 1]; mz += restChain[j * 3 + 2] - next[j * 3 + 2]
            bottom = min(bottom, next[j * 3 + 1])
        }
        mx /= pieces + 1; mz /= pieces + 1
        my = (low - bottom) * (1f - aloft) + restChain[1] * aloft
        mx += (restChain[0] - mx) * aloft; mz += (restChain[2] - mz) * aloft
        for (j in 0..pieces) { chain[j * 3] = next[j * 3] + mx; chain[j * 3 + 1] = next[j * 3 + 1] + my; chain[j * 3 + 2] = next[j * 3 + 2] + mz }
        turnSkin(along + heading[0])
    }

    /** Lay the spine from its free end, preserving each link as its heading and elevation change. */
    private fun settle(
        dt: Float, speed: Float, rear: Float, coil: Float, canCreep: Float, canRear: Float, canCoil: Float,
        ground: Float, radii: FloatArray, look: Float, firstSight: Boolean,
    ) {
        val elapsed = lived - GROUND_HOLD
        taken = smooth(elapsed / GROUND_STAGGER)
        if (head.isNotEmpty()) {
            val want = look.coerceIn(-maxHeadYaw, maxHeadYaw) * (1f - taken)
            val most = min(MAX_HEAD_RATE, HEAD_SPEED / headReach) * dt
            headYaw += (want - headYaw).coerceIn(-most, most)
        }
        if (elapsed <= 0f) {
            winds = false; bent = false
            active = active || abs(headYaw) > 0.001f
            restChain.copyInto(chain)
            return
        }
        winds = true; bent = true; active = true
        val living = smooth((elapsed - fallDuration) / 0.5f)
        val going = living * smooth(speed / (GOING * length))
        stir += (going - stir) * min(1f, 2f * dt)
        // Give the original pose time to settle before the later gestures take over.
        val wantRear = living * rear.coerceIn(0f, 1f) * canRear
        val wantCoil = living * max(coil.coerceIn(0f, 1f), REST_COIL * canCoil * (1f - stir))
        lift += (wantRear - lift).coerceIn(-dt, dt)
        roll += (wantCoil - roll).coerceIn(-dt, dt)
        beat = (beat + dt * (GROUND_REST_HZ + GOING_HZ * 0.5f * stir) * living) % 1f
        val wantLook = living * look.coerceIn(-MAX_HEAD_YAW, MAX_HEAD_YAW) * (1f - stir)
        val gazeGap = wantLook - gaze
        gaze += if (firstSight) gazeGap * minOf(1f, 2f * dt) else gazeGap.coerceIn(-dt, dt)

        val clock = fallClock ?: groundClock(ground, radii, firstSight).also { fallClock = it }
        val time = poseTime(clock, (elapsed / fallDuration).coerceAtMost(1f), firstSight)
        val compact = if (firstSight) 1f else living
        if (firstSight && elapsed < fallDuration) {
            layDescent(time)
            setSkinTurns()
        } else turnSkin(layGround(time, canCreep, ground, radii, compact))
    }

    private fun poseTime(clock: FloatArray, time: Float, firstSight: Boolean): Float {
        val at = time * clock.last()
        val right = clock.binarySearch(at).let { if (it >= 0) it else -it - 1 }.coerceIn(1, clock.lastIndex)
        val left = right - 1
        val span = clock[right] - clock[left]
        val part = (at - clock[left]) / span
        // Match the speed on the two sides of each clock sample, using the adjacent intervals.
        val before = if (left == 0) span else clock[left] - clock[left - 1]
        val after = if (right == clock.lastIndex) span else clock[right + 1] - clock[right]
        val startRate = 2f * span / (before + span)
        val endRate = 2f * span / (span + after)
        val share = if (firstSight) {
            val rest = 1f - part
            part * part * (3f - 2f * part) + part * rest * (rest * startRate - part * endRate)
        } else part
        return GROUND_FLOW * (left + share) / clock.lastIndex
    }

    /** Redistribute the descent time by its fastest joint's travel, preserving the same path and finish time. */
    private fun groundClock(ground: Float, radii: FloatArray, firstSight: Boolean): FloatArray {
        val steps = 90
        val clock = FloatArray(steps + 1)
        if (firstSight) {
            val heading = layGround(GROUND_FLOW, 0f, ground, radii, 1f)
            fallContact = contactStartsAt
            fallTarget = chain.copyOf()
            frames(chain, heading, liveFrames)
            for (i in 0 until pieces) {
                val o = i * 3
                val startYaw = atan2(restChain[o + 2] - restChain[o + 5], restChain[o + 3] - restChain[o])
                val endYaw = atan2(chain[o + 2] - chain[o + 5], chain[o + 3] - chain[o])
                fallTwist[2 * i] = skinTwist(restFrames, i * 9, startYaw)
                fallTwist[2 * i + 1] = skinTwist(liveFrames, i * 9, endYaw)
            }
        }
        val last = restChain.copyOf()
        for (i in 1..steps) {
            val time = i * GROUND_FLOW / steps
            if (firstSight) layDescent(time) else layGround(time, 0f, ground, radii, 0f)
            var far = 0f
            for (o in chain.indices step 3) {
                val dx = chain[o] - last[o]; val dy = chain[o + 1] - last[o + 1]; val dz = chain[o + 2] - last[o + 2]
                val travel = hypot(hypot(dx, dy), dz)
                val swing = if (o == chain.lastIndex - 2) 0f else {
                    hypot(hypot(chain[o + 3] - last[o + 3] - dx, chain[o + 4] - last[o + 4] - dy),
                        chain[o + 5] - last[o + 5] - dz) / pieceLength(o / 3)
                }
                far = max(far, travel + radii[o / 3] * swing)
            }
            clock[i] = far
            chain.copyInto(last)
        }
        val minimum = max(1e-5f, clock.sum() / steps * 0.4f)
        for (i in 1..steps) clock[i] = clock[i - 1] + max(minimum, clock[i])
        return clock
    }

    /** Turn each link toward its laid tangent, keeping the drawn and laid spines as the endpoints. */
    private fun layDescent(time: Float) {
        val target = checkNotNull(fallTarget)
        val rest = 1f - TouchNumbers.ease(time / GROUND_FLOW)
        contactStartsAt = fallContact
        val tail = chain.size - 3
        for (a in 0..2) chain[tail + a] = target[tail + a] + rest * (restChain[tail + a] - target[tail + a])
        for (i in pieces - 1 downTo 0) {
            val o = i * 3
            val ax = restChain[o + 3] - restChain[o]
            val ay = restChain[o + 4] - restChain[o + 1]
            val az = restChain[o + 5] - restChain[o + 2]
            val bx = target[o + 3] - target[o]
            val by = target[o + 4] - target[o + 1]
            val bz = target[o + 5] - target[o + 2]
            val fromYaw = atan2(-az, ax)
            val toYaw = atan2(-bz, bx)
            val fromPitch = atan2(ay, hypot(ax, az))
            val toPitch = atan2(by, hypot(bx, bz))
            val high = maxOf(restChain[o + 1], restChain[o + 4]) - restChain[tail + 1]
            val delay = GROUND_STAGGER * (high / max(drawnHeight, thick)).coerceIn(0f, 1f)
            val phase = TouchNumbers.ease((time - delay) / (GROUND_FLOW - delay))
            val yaw = fromYaw + phase * CreatureLife.wrapAngle(toYaw - fromYaw)
            val pitch = fromPitch + phase * (toPitch - fromPitch)
            val len = pieceLength(i)
            val cy = cos(yaw); val sy = sin(yaw)
            val cp = cos(pitch); val sp = sin(pitch)
            val x = cp * cy; val y = sp; val z = -cp * sy
            chain[o] = chain[o + 3] - len * x
            chain[o + 1] = chain[o + 4] - len * y
            chain[o + 2] = chain[o + 5] - len * z

            // The yaw supplies a side even at vertical pitch. Blend the drawn and lying
            // rotations around the link's tangent without switching reference sides.
            val start = fallTwist[2 * i]
            val twist = start + phase * CreatureLife.wrapAngle(fallTwist[2 * i + 1] - start)
            val c = cos(twist); val s = sin(twist)
            val sx = sy * c + sp * cy * s
            val sideY = -cp * s
            val sz = cy * c - sp * sy * s
            val m = i * 9
            liveFrames[m] = x; liveFrames[m + 1] = y; liveFrames[m + 2] = z
            liveFrames[m + 3] = sx; liveFrames[m + 4] = sideY; liveFrames[m + 5] = sz
            liveFrames[m + 6] = y * sz - z * sideY
            liveFrames[m + 7] = z * sx - x * sz
            liveFrames[m + 8] = x * sideY - y * sx
        }
    }

    private fun skinTwist(basis: FloatArray, m: Int, yaw: Float): Float {
        val sy = sin(yaw); val cy = cos(yaw)
        val side = basis[m + 3] * sy + basis[m + 5] * cy
        val up = basis[m + 3] * basis[m + 1] * cy +
            basis[m + 4] * (basis[m + 2] * sy - basis[m] * cy) - basis[m + 5] * basis[m + 1] * sy
        return atan2(up, side)
    }

    private fun layGround(
        elapsed: Float, canCreep: Float, ground: Float, radii: FloatArray, compact: Float,
    ): Float {
        val settled = settlingProgress(elapsed / GROUND_FLOW, 0f)
        val tau = 2f * Math.PI.toFloat()
        val descentRadius = max(BEND_RADIUS_LIVING * thick, ROUND_OF_LENGTH * length)
        val restRadius = max(2.5f * thick, 0.055f * length)
        val radius = descentRadius + compact * (restRadius - descentRadius)
        // The neck is level at both ends, with opposite curvatures above and below its midpoint.
        val headRadius = max(thick, radii[0])
        val drawnRise = drawnHeight / 4f
        val restRise = min(drawnRise, headRadius * (1f + 0.5f * lift))
        val height = drawnRise + compact * (restRise - drawnRise)
        val neckRadius = max(4f * thick, 0.06f * length)
        val front = max(0.34f - 0.14f * compact, sqrt(6f * neckRadius * height) / length)
        contactStartsAt = front * pieces
        val descentWaves = (length / (Math.PI.toFloat() * sqrt(2f * descentRadius * drawnWidth))).coerceIn(1f, 2.4f)
        // Each full heading wave lays two opposite bends. The radius sets how much length each can use.
        val restWaves = (length / (9f * restRadius)).coerceIn(1.25f, 1.5f)
        val waves = descentWaves + compact * (restWaves - descentWaves)
        val descentSway = minOf(1.12f, Math.PI.toFloat() * descentWaves * drawnWidth / length,
            0.45f * length / (tau * descentWaves * descentRadius))
        val restSway = min(1.85f + 0.18f * roll + 0.12f * stir * canCreep, length / (4f * restWaves * restRadius))
        val tail = pieces * 3
        next[tail] = 0f
        next[tail + 1] = restChain[tail + 1] + settled * (ground + radii[pieces] - restChain[tail + 1])
        next[tail + 2] = 0f
        var s = length
        var frameHeading = along
        var forwardX = 0f
        var forwardY = 0f
        var forwardZ = 0f
        fun raised(u: Float) = height * smooth(1f - u / front)
        for (i in pieces - 1 downTo 0) {
            val o = i * 3
            val len = pieceLength(i)
            val end = s / length
            s -= len
            val start = s / length
            val u = (start + end) / 2f
            val high = (max(restChain[o + 1], restChain[o + 4]) - restChain[tail + 1]).coerceAtLeast(0f)
            val travel = (high / max(drawnHeight, thick)).coerceAtMost(1f)
            val delay = GROUND_STAGGER * travel
            val progress = settlingProgress((elapsed - delay) / (GROUND_FLOW - delay), travel)
            val dx = restChain[o + 3] - restChain[o]
            val dy = restChain[o + 4] - restChain[o + 1]
            val dz = restChain[o + 5] - restChain[o + 2]
            val across = hypot(dx, dz)
            // The neck faces forward while the rest of the spine lies in alternating bends.
            val wave = sin(tau * (waves * u - beat))
            val round = kotlin.math.asin(0.98f * wave) / kotlin.math.asin(0.98f)
            val sweep = wave * descentSway * (1f - compact) + round * restSway * compact
            val neck = smooth(u / front)
            val back = Math.PI.toFloat()
            val drawnYaw = if (across < len * 1e-4f) back else atan2(-dz, dx)
            val base = if (drawnYaw < 0f) -back else back
            val turn = (base - drawnYaw + neck * sweep + (1f - neck) * gaze) * progress
            val yaw = drawnYaw + turn
            if (i == 0) frameHeading += turn
            val wantedDy = radii[i + 1] - radii[i] + raised(end) - raised(start)
            val drawnPitch = atan2(dy, across)
            val wantedPitch = kotlin.math.asin((wantedDy / len).coerceIn(-0.92f, 0.92f))
            val pitch = drawnPitch + (wantedPitch - drawnPitch) * progress
            var ux = cos(pitch) * cos(yaw)
            var uy = sin(pitch)
            var uz = -cos(pitch) * sin(yaw)
            if (i + 1 < pieces) {
                val b = o + 3
                val other = pieceLength(i + 1)
                val dot = (dx * (restChain[b + 3] - restChain[b]) + dy * (restChain[b + 4] - restChain[b + 1]) +
                    dz * (restChain[b + 5] - restChain[b + 2])) / (len * other)
                val drawn = acos(dot.coerceIn(-1f, 1f))
                val bound = max(drawn * (1f - progress), (len + other) / (2f * radius))
                val alignment = (ux * forwardX + uy * forwardY + uz * forwardZ).coerceIn(-1f, 1f)
                if (acos(alignment) > bound) {
                    val sx = ux - alignment * forwardX
                    val sy = uy - alignment * forwardY
                    val sz = uz - alignment * forwardZ
                    val side = hypot(hypot(sx, sy), sz)
                    // Rotate in the plane of the two tangents. At a hairpin the plane is undefined.
                    val k = if (side > 1e-3f) sin(bound) / side else 0f
                    val a = if (side > 1e-3f) cos(bound) else 1f
                    ux = forwardX * a + sx * k
                    uy = forwardY * a + sy * k
                    uz = forwardZ * a + sz * k
                    // Leave the ground profile in charge of the settled height. A lateral bend at the
                    // shoulder should not drag the head or the underside away from the ground profile.
                    val horizontal = hypot(ux, uz)
                    uy += compact * (sin(pitch) - uy)
                    val flat = sqrt(max(0f, 1f - uy * uy))
                    ux = flat * if (horizontal > 1e-5f) ux / horizontal else cos(yaw)
                    uz = flat * if (horizontal > 1e-5f) uz / horizontal else -sin(yaw)
                }
            }
            forwardX = ux; forwardY = uy; forwardZ = uz
            next[o] = next[o + 3] - len * ux
            next[o + 1] = next[o + 4] - len * uy
            next[o + 2] = next[o + 5] - len * uz
        }
        var up = 0f
        var top = Float.NEGATIVE_INFINITY
        var left = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var near = Float.POSITIVE_INFINITY
        var far = Float.NEGATIVE_INFINITY
        for (j in 0..pieces) {
            val o = j * 3
            val drawnLow = restChain[o + 1] - radii[j]
            up = max(up, min(ground, drawnLow) - (next[o + 1] - radii[j]))
            top = max(top, next[o + 1])
            left = min(left, next[o]); right = max(right, next[o])
            near = min(near, next[o + 2]); far = max(far, next[o + 2])
        }
        // Set the chain on the floor as far as the drawn ceiling allows, without changing any link.
        up = min(up, drawnTop - top)
        val x = drawnMiddleX - 0.5f * (left + right)
        val z = drawnMiddleZ - 0.5f * (near + far)
        for (j in 0..pieces) {
            val o = j * 3
            chain[o] = next[o] + x
            chain[o + 1] = next[o + 1] + up
            chain[o + 2] = next[o + 2] + z
        }
        return frameHeading
    }

    /** Accelerate and brake at the ends without a speed peak in the middle of the fall. */
    private fun settlingProgress(value: Float, travel: Float): Float {
        val t = value.coerceIn(0f, 1f)
        val start = 0.12f + 0.10f * travel
        val end = 0.12f
        val distance = when {
            t < start -> t * t / (2f * start)
            t > 1f - end -> 1f - (start + end) / 2f - (1f - t) * (1f - t) / (2f * end)
            else -> t - start / 2f
        }
        return distance / (1f - (start + end) / 2f)
    }

    private fun turnSkin(way: Float) {
        frames(chain, way, liveFrames)
        setSkinTurns()
    }

    private fun setSkinTurns() {
        for (i in 0 until pieces) {
            val m = i * 9
            for (r in 0..2) for (c in 0..2) {
                turns[m + r * 3 + c] = liveFrames[m + r] * restFrames[m + c] + liveFrames[m + 3 + r] * restFrames[m + 3 + c] +
                    liveFrames[m + 6 + r] * restFrames[m + 6 + c]
            }
        }
    }

    /** The head end of the spine at rest. */
    fun noseInto(out: FloatArray) {
        if (pieces > 0) restChain.copyInto(out, 0, 0, 3)
    }

    /** True while the result differs from the pose it is laid over. */
    var active = false; private set

    fun reset() {
        headYaw = 0f; lastYaw = Float.NaN; bent = false; active = false
        angle.fill(0f); heading.fill(0f); climb.fill(0f)
        air = null
        winds = false; taken = 0f; lived = 0f; beat = 0f; stir = 0f; lift = 0f; roll = 0f; gaze = 0f; aloft = 0f
        fallClock = null
        fallPlanned = false; fallStretch = 1f; fallTarget = null
        laid.indices.forEach { laid[it] = restChain[it] }
        for (n in necks) { n.tiltX = 0f; n.tiltZ = 0f }
        for (q in held) { q.fill(0f); q[0] = 1f }
        restChain.copyInto(chain)
    }

    /** The body was put down elsewhere, turned as it may be: that is no turn for its length to trail behind. */
    fun placed() { lastYaw = Float.NaN }

    /**
     * The body is turned by [yaw] about the up axis. Where it stands and how fast it moves do not matter: a chain
     * that follows by angle works forward, backward and sideways. [trackScale] below 1 straightens it.
     * [tiltX] and [tiltZ] are how far the whole body is tipped about the design's axes without meaning it, in radians.
     */
    fun update(
        dt: Float, x: Float, z: Float, yaw: Float, speed: Float, turnHead: Float, trackScale: Float = 1f,
        tiltX: Float = 0f, tiltZ: Float = 0f,
    ) {
        val step = dt.coerceIn(0f, 0.05f)
        if (!comesDown && head.isNotEmpty()) {
            val want = turnHead.coerceIn(-maxHeadYaw, maxHeadYaw)
            val most = min(MAX_HEAD_RATE, HEAD_SPEED / headReach) * step
            headYaw += (want - headYaw).coerceIn(-most, most)
        }
        var levelled = false
        for (n in necks) {
            val far = hypot(tiltX, tiltZ)
            val keep = if (far > n.most) n.most / far else 1f
            val most = min(MAX_HEAD_RATE, HEAD_SPEED / n.reach) * step
            n.tiltX += (tiltX * keep - n.tiltX).coerceIn(-most, most)
            n.tiltZ += (tiltZ * keep - n.tiltZ).coerceIn(-most, most)
            if (abs(n.tiltX) + abs(n.tiltZ) > 0.001f) levelled = true
        }
        winds = false
        val flying = air
        if (flying != null && pieces > 0) wind(step, flying, trackScale.coerceIn(0f, 1f))
        else if (pieces > stiff + 1) follow(step, yaw, trackScale.coerceIn(0f, 1f))
        active = bent || levelled || abs(headYaw) > 0.001f
    }

    private fun follow(dt: Float, yaw: Float, scale: Float) {
        val turn = if (lastYaw.isNaN()) 0f else CreatureLife.wrapAngle(yaw - lastYaw)
        lastYaw = yaw
        angle.copyInto(before)
        // The first free piece stays where it was in the world; then each angle passes on to the piece behind.
        angle[stiff + 1] -= turn
        val pass = 1f - exp(-FOLLOW_RATE * dt)
        for (i in pieces - 1 downTo stiff + 1) {
            val moved = angle[i] * pass
            angle[i] -= moved
            if (i + 1 < pieces) angle[i + 1] += moved
        }
        val most = maxJoint * scale
        for (i in angle.indices) angle[i] = angle[i].coerceIn(-most, most)
        var far = lay()
        val allowed = CHAIN_SPEED * dt
        // Never faster than this, whatever the body did: take only that share of the change.
        if (far > allowed) {
            val k = if (far > 0f) allowed / far else 0f
            for (i in angle.indices) angle[i] = before[i] + (angle[i] - before[i]) * k
            far = lay()
        }
        next.copyInto(chain)
        next.copyInto(laid)
        nextHeading.copyInto(heading)
        bent = heading.any { abs(it) > 0.001f }
    }

    /** Each piece takes the direction of the flown path where it is: the body goes where the head went. */
    private fun wind(dt: Float, path: CreatureLife, scale: Float) {
        angle.copyInto(before)
        climb.copyInto(beforeClimb)
        val ease = 1f - exp(-FOLLOW_RATE * dt)
        var s = 0f
        var sum = 0f
        var wanted = 0f
        val most = max(maxJoint, AIR_JOINT) * scale
        path.behind(0f, here)
        for (i in 0 until pieces) {
            val o = i * 3
            val length = hypot(hypot(restChain[o + 3] - restChain[o], restChain[o + 4] - restChain[o + 1]), restChain[o + 5] - restChain[o + 2])
            s += length
            path.behind(s, there)
            val dx = there[0] - here[0]; val dz = there[2] - here[2]
            // Against a straight flight, so the shape it was drawn with stays.
            if (hypot(dx, dz) > length * 0.2f) wanted = CreatureLife.wrapAngle(Math.PI.toFloat() - atan2(dz, dx))
            val bend = CreatureLife.wrapAngle(wanted - sum).coerceIn(-most, most)
            angle[i] += (bend - angle[i]) * ease
            sum += angle[i]
            val rise = (there[1] - here[1]).coerceIn(-length * AIR_SLOPE, length * AIR_SLOPE)
            climb[i] += (rise - climb[i]) * ease
            there.copyInto(here)
        }
        oneCurve()
        val far = lay()
        val allowed = CHAIN_SPEED * dt
        // The path can change direction quickly, but the tail still has to turn through the intervening space.
        if (far > allowed) {
            val share = allowed / far
            for (i in angle.indices) {
                angle[i] = before[i] + (angle[i] - before[i]) * share
                climb[i] = beforeClimb[i] + (climb[i] - beforeClimb[i]) * share
            }
            lay()
        }
        next.copyInto(chain)
        next.copyInto(laid)
        nextHeading.copyInto(heading)
        bent = true
    }

    /**
     * A long body bends in one curve: in the air no piece turns against the one before it, up, down or sideways, more
     * than its thickness allows, unless it was drawn so. What is left of a turn passes on down the spine.
     */
    private fun oneCurve() {
        var sum = 0f
        var x = 0f; var y = 0f; var z = 0f
        var rx = 0f; var ry = 0f; var rz = 0f
        for (i in 0 until pieces) {
            val o = i * 3
            val dx = restChain[o + 3] - restChain[o]; val dy = restChain[o + 4] - restChain[o + 1]; val dz = restChain[o + 5] - restChain[o + 2]
            val flat = max(hypot(dx, dz), 1e-4f)
            val length = max(hypot(flat, dy), 1e-4f)
            val drawn = atan2(-dz, dx)
            val turned = (sum + angle[i]).coerceIn(-MAX_BEND, MAX_BEND)
            val up = atan2(dy + climb[i], flat)
            var ux = cos(up) * cos(drawn + turned); var uy = sin(up); var uz = -cos(up) * sin(drawn + turned)
            if (i > 0) {
                val asDrawn = acos(((dx * rx + dy * ry + dz * rz) / length).coerceIn(-1f, 1f))
                val most = max(asDrawn, min(AIR_JOINT, length / (BEND_RADIUS * thick)))
                val turn = acos((ux * x + uy * y + uz * z).coerceIn(-1f, 1f))
                if (turn > most && turn > 1e-4f) {
                    val a = sin(turn - most) / sin(turn); val b = sin(most) / sin(turn)
                    ux = a * x + b * ux; uy = a * y + b * uy; uz = a * z + b * uz
                    angle[i] = CreatureLife.wrapAngle(atan2(-uz, ux) - drawn - sum)
                    climb[i] = flat * uy / max(hypot(ux, uz), 0.2f) - dy
                }
            }
            sum = (sum + angle[i]).coerceIn(-MAX_BEND, MAX_BEND)
            x = ux; y = uy; z = uz
            rx = dx / length; ry = dy / length; rz = dz / length
        }
    }

    /** Puts the chain of the present angles into [next] and returns the farthest a joint moved. */
    private fun lay(): Float {
        restChain.copyInto(next, 0, 0, 3)
        var sum = 0f
        var far = 0f
        var swung = 0f
        for (i in 0 until pieces) {
            sum = (sum + angle[i]).coerceIn(-MAX_BEND, MAX_BEND)
            // What stands out from the chain moves with the turn of its piece.
            swung = max(swung, abs(sum - heading[i]) * girth)
            nextHeading[i] = sum
            val c = cos(sum); val s = sin(sum)
            val o = i * 3
            val dx = restChain[o + 3] - restChain[o]; val dz = restChain[o + 5] - restChain[o + 2]
            next[o + 3] = next[o] + dx * c + dz * s
            next[o + 4] = next[o + 1] + restChain[o + 4] - restChain[o + 1] + climb[i]
            next[o + 5] = next[o + 2] - dx * s + dz * c
            far = max(far, hypot(next[o + 3] - laid[o + 3], next[o + 5] - laid[o + 5]))
        }
        return far + swung
    }

    /** Each head's turn as found last, to start the next search from. */
    private val held = Array(necks.size) { floatArrayOf(1f, 0f, 0f, 0f) }
    private val headFrom = DoubleArray(3)
    private val headTo = DoubleArray(3)
    private val headFit = DoubleArray(9)
    private val headTurn = DoubleArray(9)
    private class HeadRelease(val points: FloatArray, val carried: FloatArray = FloatArray(points.size))
    private var carriedHeadPose = emptyArray<HeadRelease>()

    fun prepareHeadRelease(binds: Collection<PartRig.SkinBinding>) {
        if (comesDown && necks.isNotEmpty()) {
            carriedHeadPose = binds.filter { it.bend != null }.map { HeadRelease(it.outPos) }.toTypedArray()
        }
    }

    /**
     * What sits on a head goes with the head as one, whatever bent, raised or curled the body: clay and details alike,
     * both sides of a pair. Each head is put back to its shape at rest (`basePos`), turned and moved as its posed skin
     * (`outPos`, canonical) is on the whole; the neck passes over. No head goes into the ground.
     */
    fun hold(binds: Collection<PartRig.SkinBinding>, ground: Float) {
        if (comesDown && winds) {
            // Hand the skull to the first link over the same interval as the ground wave.
            val release = if (fallPlanned) TouchNumbers.ease((lived - GROUND_HOLD) / (GROUND_STAGGER * fallStretch)) else 1f
            if (release < 1f && carriedHeadPose.isNotEmpty()) {
                for (pose in carriedHeadPose) pose.points.copyInto(pose.carried)
                holdHead(binds, ground)
                for (pose in carriedHeadPose) {
                    val points = pose.points
                    val carried = pose.carried
                    for (o in points.indices) points[o] += release * (carried[o] - points[o])
                }
            }
            clampGroundHead(binds, ground)
        } else holdHead(binds, ground)
    }

    private fun holdHead(binds: Collection<PartRig.SkinBinding>, ground: Float) {
        for (k in necks.indices) {
            val from = headFrom.also { it.fill(0.0) }
            val to = headTo.also { it.fill(0.0) }
            var total = 0.0
            var lowest = Float.MAX_VALUE
            for (bind in binds) {
                val w = bind.bend?.takeIf { bind.skin == null }?.level?.get(k) ?: continue
                for (v in w.indices) {
                    if (w[v] < CORE) continue
                    total += 1.0
                    for (a in 0..2) { from[a] += bind.basePos[v * 3 + a].toDouble(); to[a] += bind.outPos[v * 3 + a].toDouble() }
                    lowest = min(lowest, bind.basePos[v * 3 + 1])
                }
            }
            if (total < 4.0) continue
            for (a in 0..2) { from[a] /= total; to[a] /= total }
            // How the posed head lies against the resting one, taken together.
            val m = headFit.also { it.fill(0.0) }
            for (bind in binds) {
                val w = bind.bend?.takeIf { bind.skin == null }?.level?.get(k) ?: continue
                for (v in w.indices) {
                    if (w[v] < CORE) continue
                    for (i in 0..2) for (j in 0..2) m[i * 3 + j] += (bind.outPos[v * 3 + i] - to[i]) * (bind.basePos[v * 3 + j] - from[j])
                }
            }
            val r = turnOf(m, held[k])
            var down = 0f
            val floor = min(ground, lowest)
            for (bind in binds) {
                val w = bind.bend?.takeIf { bind.skin == null }?.level?.get(k) ?: continue
                for (v in w.indices) {
                    if (w[v] < CORE) continue
                    val y = (to[1] + r[3] * (bind.basePos[v * 3] - from[0]) + r[4] * (bind.basePos[v * 3 + 1] - from[1]) +
                        r[5] * (bind.basePos[v * 3 + 2] - from[2])).toFloat()
                    down = max(down, floor - y)
                }
            }
            to[1] += down.toDouble()
            for (bind in binds) {
                val level = bind.bend?.level?.get(k) ?: continue
                // A detail goes by the place on the skin it sits on, so that the two never part.
                val skin = bind.skin
                val onSkin = skin?.bend?.level?.get(k)
                val piece = bind.pieceOf
                for (v in level.indices) {
                    val w = if (onSkin != null && piece != null) onSkin[bind.detailAnchors[piece[v]].skinVertex] else level[v]
                    if (w <= 0f) continue
                    val o = v * 3
                    val x = bind.basePos[o] - from[0]; val y = bind.basePos[o + 1] - from[1]; val z = bind.basePos[o + 2] - from[2]
                    for (i in 0..2) {
                        val there = (to[i] + r[i * 3] * x + r[i * 3 + 1] * y + r[i * 3 + 2] * z).toFloat()
                        bind.outPos[o + i] += w * (there - bind.outPos[o + i])
                    }
                }
            }
        }
    }

    /**
     * Fit the posed underside to the floor along the spine. Only the inner skin supplies support samples.
     * Every layer follows the same correction field, including the details carried by that skin.
     */
    fun plantBelly(
        binds: Collection<PartRig.SkinBinding>, floor: Float, sink: Float, slopeX: Float = 0f, slopeZ: Float = 0f,
        contactTime: Float = lived,
    ) {
        if (!comesDown) return
        fun floorAt(positions: FloatArray, o: Int) = floor + slopeX * positions[o] + slopeZ * positions[o + 2]
        skinFloor.fill(Float.POSITIVE_INFINITY)
        for (bind in binds) {
            if (bind.skin != null || bind.onSkin != null) continue
            val station = bind.bend?.station ?: continue
            val belly = bind.bend?.onBelly ?: continue
            for (v in station.indices) {
                if (!belly[v]) continue
                val j = Math.round(station[v] * CONTACT_SAMPLES)
                val o = v * 3
                skinFloor[j] = min(skinFloor[j], bind.outPos[o + 1] - floorAt(bind.outPos, o))
            }
        }
        // Stand the drawn pose on its skin during the opening, then take up contact along the body as it descends.
        val elapsed = lived - GROUND_HOLD
        val landing = smooth(elapsed / fallDuration)
        val opening = smooth(contactTime / GROUND_STAGGER)
        val first = skinFloor.indexOfFirst { it.isFinite() }
        if (first < 0) return
        val place = -max(0f, skinFloor.min()) * opening
        var left = first
        var right = first
        for (j in skinShift.indices) {
            if (j > right) {
                left = right
                do { right++ } while (right < skinFloor.lastIndex && !skinFloor[right].isFinite())
            }
            val low = if (j <= first || !skinFloor[right].isFinite()) skinFloor[left] else {
                skinFloor[left] + (skinFloor[right] - skinFloor[left]) * (j - left) / (right - left)
            }
            val neck = smooth(j.toFloat() / CONTACT_SAMPLES - contactStartsAt + 1f)
            // Take up shallow belly clearance while the drawn pose is held. Stations that are high off
            // the floor wait for the spine to carry them down, so they keep the drawn shape during the hold.
            val gap = max(0f, low + place)
            val early = 1f - smooth((gap - thick) / thick)
            val support = smooth((j.toFloat() / CONTACT_SAMPLES - pieces * 0.25f) / 2f)
            skinShift[j] = (place - gap * early * support * opening) * (1f - landing) - low * neck * landing
        }
        for (bind in binds) {
            val station = bind.bend?.station ?: continue
            val patch = bind.skin?.bend?.station
            val piece = bind.pieceOf
            for (v in station.indices) {
                val along = if (patch != null && piece != null) patch[bind.detailAnchors[piece[v]].skinVertex] else station[v]
                val s = along * CONTACT_SAMPLES
                val j = s.toInt().coerceAtMost(skinShift.lastIndex - 1)
                val o = v * 3 + 1
                val y = bind.outPos[o] + skinShift[j] + (s - j) * (skinShift[j + 1] - skinShift[j])
                val below = max(0f, floorAt(bind.outPos, o - 1) - y)
                // Fold submerged trim into a shallow layer. The curve has unit slope at contact.
                bind.outPos[o] = y + opening * (below - sink * below / (sink + below))
            }
        }
    }

    private fun clampGroundHead(binds: Collection<PartRig.SkinBinding>, ground: Float) {
        var lift = 0f
        for (bind in binds) {
            val level = bind.bend?.takeIf { bind.skin == null }?.level?.firstOrNull() ?: continue
            for (v in level.indices) {
                if (level[v] < CORE) continue
                val y = v * 3 + 1
                lift = max(lift, min(ground, bind.basePos[y]) - bind.outPos[y])
            }
        }
        if (lift <= 0f) return
        for (bind in binds) {
            val level = bind.bend?.level?.firstOrNull() ?: continue
            val onSkin = bind.skin?.bend?.level?.firstOrNull()
            val piece = bind.pieceOf
            for (v in level.indices) {
                val w = if (onSkin != null && piece != null) onSkin[bind.detailAnchors[piece[v]].skinVertex] else level[v]
                bind.outPos[v * 3 + 1] += smooth(w / CORE) * lift
            }
        }
    }

    /** The turn nearest to [m] (rows first), found by steps from [q] (Müller and others, 2016). */
    private fun turnOf(m: DoubleArray, q: FloatArray): DoubleArray {
        var w = q[0].toDouble(); var x = q[1].toDouble(); var y = q[2].toDouble(); var z = q[3].toDouble()
        val r = headTurn
        fun matrix() {
            r[0] = 1 - 2 * (y * y + z * z); r[1] = 2 * (x * y - w * z); r[2] = 2 * (x * z + w * y)
            r[3] = 2 * (x * y + w * z); r[4] = 1 - 2 * (x * x + z * z); r[5] = 2 * (y * z - w * x)
            r[6] = 2 * (x * z - w * y); r[7] = 2 * (y * z + w * x); r[8] = 1 - 2 * (x * x + y * y)
        }
        for (step in 0 until TURN_STEPS) {
            matrix()
            var ox = 0.0; var oy = 0.0; var oz = 0.0; var along = 0.0
            for (c in 0..2) {
                ox += r[3 + c] * m[6 + c] - r[6 + c] * m[3 + c]
                oy += r[6 + c] * m[c] - r[c] * m[6 + c]
                oz += r[c] * m[3 + c] - r[3 + c] * m[c]
                along += r[c] * m[c] + r[3 + c] * m[3 + c] + r[6 + c] * m[6 + c]
            }
            val scale = 1.0 / (kotlin.math.abs(along) + 1e-9)
            ox *= scale; oy *= scale; oz *= scale
            val a = kotlin.math.sqrt(ox * ox + oy * oy + oz * oz)
            if (a < 1e-7) break
            val s = kotlin.math.sin(a / 2) / a; val c = kotlin.math.cos(a / 2)
            val bx = ox * s; val by = oy * s; val bz = oz * s
            val nw = c * w - bx * x - by * y - bz * z
            val nx = c * x + bx * w + by * z - bz * y
            val ny = c * y - bx * z + by * w + bz * x
            val nz = c * z + bx * y - by * x + bz * w
            val n = kotlin.math.sqrt(nw * nw + nx * nx + ny * ny + nz * nz)
            w = nw / n; x = nx / n; y = ny / n; z = nz / n
        }
        matrix()
        q[0] = w.toFloat(); q[1] = x.toFloat(); q[2] = y.toFloat(); q[3] = z.toFloat()
        return r
    }

    /** [positions] are the places at rest, in canonical space. */
    fun bind(positions: FloatArray): Binding {
        val n = positions.size / 3
        val turn = FloatArray(n)
        val share = FloatArray(n * pieces)
        val level = Array(necks.size) { FloatArray(n) }
        val stations = if (comesDown) FloatArray(n) else null
        val belly = stations?.let { BooleanArray(n) }
        for (v in 0 until n) {
            val x = positions[v * 3]; val y = positions[v * 3 + 1]; val z = positions[v * 3 + 2]
            if (head.isNotEmpty()) {
                val dx = frame.toDesignX(x, z); val dz = frame.toDesignZ(x, z)
                var d = Float.MAX_VALUE
                for (c in head) d = min(d, c.distance(dx, y, dz))
                turn[v] = 1f - smooth((d - ON_HEAD) / neckWidth)
            }
            for ((k, neck) in necks.withIndex()) {
                val dx = frame.toDesignX(x, z); val dz = frame.toDesignZ(x, z)
                var d = Float.MAX_VALUE
                for (c in neck.head) d = min(d, c.distance(dx, y, dz))
                level[k][v] = 1f - smooth((d - ON_HEAD) / neck.width)
            }
            // Where the soft necks of two heads reach the same skin, the nearer head carries it, never both on top.
            if (necks.size > 1) {
                var squares = 0f
                for (k in necks.indices) squares += level[k][v] * level[k][v]
                if (squares > 0f) for (k in necks.indices) level[k][v] *= level[k][v] * level[k][v] / squares
            }
            var total = 0f
            var nearest = Float.POSITIVE_INFINITY
            var station = 0f
            for (i in 0 until pieces) {
                val a = i * 3
                val ux = restChain[a + 3] - restChain[a]; val uy = restChain[a + 4] - restChain[a + 1]; val uz = restChain[a + 5] - restChain[a + 2]
                val px = x - restChain[a]; val py = y - restChain[a + 1]; val pz = z - restChain[a + 2]
                val len = ux * ux + uy * uy + uz * uz
                val t = if (len < 1e-8f) 0f else ((px * ux + py * uy + pz * uz) / len).coerceIn(0f, 1f)
                val qx = px - ux * t; val qy = py - uy * t; val qz = pz - uz * t
                val distance = qx * qx + qy * qy + qz * qz
                if (comesDown && distance < nearest) {
                    nearest = distance
                    station = i + t
                }
                // Smooth everywhere, and nearly all on the nearest pieces.
                val q = 1f / (distance + SOFT * SOFT)
                share[v * pieces + i] = q * q * q
            }
            if (stations != null && belly != null && groundProfile != null) {
                stations[v] = station
                val j = station.toInt().coerceAtMost(pieces - 1)
                val radius = groundProfile[j] + (station - j) * (groundProfile[j + 1] - groundProfile[j])
                // Leave room for the blended skin at a joint, while rejecting spurs well outside the spine.
                val reach = 1.35f * radius
                belly[v] = nearest <= reach * reach && (level.firstOrNull()?.get(v) ?: 0f) < CORE
            }
            // A winding body opens up where it was drawn folded against itself: skin goes only with its own stretch
            // of the spine, never with another one that merely passes close by.
            var own = 0
            if (winding > 0f) for (i in 1 until pieces) if (share[v * pieces + i] > share[v * pieces + own]) own = i
            for (i in 0 until pieces) {
                if (comesDown) {
                    // Adjacent pieces meet at the same station even inside a fold where their skin distances differ.
                    share[v * pieces + i] = smooth(1.5f - abs(i + 0.5f - station))
                } else if (winding > 0f) {
                    share[v * pieces + i] *= smooth((OWN_STRETCH - abs(i - own)) / (OWN_STRETCH - 1f))
                }
                total += share[v * pieces + i]
            }
            for (i in 0 until pieces) share[v * pieces + i] /= total
            if (comesDown && level.isNotEmpty()) {
                // The first piece carries the skull through the descent. Ease its weight into the neck skin.
                val rigid = smooth(level[0][v] / CORE)
                for (i in 0 until pieces) share[v * pieces + i] *= 1f - rigid
                share[v * pieces] += rigid
            }
        }
        return Binding(turn, share, level, stations, belly)
    }

    /** Moves the places in [positions], which already carry the walking pose. */
    fun apply(binding: Binding, positions: FloatArray) {
        val c = FloatArray(pieces) { cos(heading[it]) }
        val s = FloatArray(pieces) { sin(heading[it]) }
        for (v in binding.head.indices) {
            val o = v * 3
            var x = positions[o]; var z = positions[o + 2]
            val w = binding.head[v]
            if (w > 0f && headYaw != 0f) {
                val hc = cos(headYaw * w); val hs = sin(headYaw * w)
                val dx = x - pivotX; val dz = z - pivotZ
                x = pivotX + dx * hc + dz * hs
                z = pivotZ - dx * hs + dz * hc
            }
            var y = positions[o + 1]
            for ((k, neck) in necks.withIndex()) {
                val u = binding.level[k][v]
                if (u <= 0f) continue
                // The design's x and z axes as they lie in canonical space; the turn is back, against the tilt.
                val ax = -u * (neck.tiltX * frame.toCanonX(1f, 0f) + neck.tiltZ * frame.toCanonX(0f, 1f))
                val az = -u * (neck.tiltX * frame.toCanonZ(1f, 0f) + neck.tiltZ * frame.toCanonZ(0f, 1f))
                val a = hypot(ax, az)
                if (a < 1e-5f) continue
                val nx = ax / a; val nz = az / a
                val c1 = cos(a); val s1 = sin(a)
                val dx = x - neck.x; val dy = y - neck.y; val dz = z - neck.z
                val along = (nx * dx + nz * dz) * (1f - c1)
                x = neck.x + dx * c1 - nz * dy * s1 + nx * along
                y = neck.y + dy * c1 + (nz * dx - nx * dz) * s1
                z = neck.z + dz * c1 + nx * dy * s1 + nz * along
            }
            if (winds) {
                var tx = 0f; var ty = 0f; var tz = 0f
                for (i in 0 until pieces) {
                    val k = binding.share[v * pieces + i]
                    if (k < 1e-5f) continue
                    val a = i * 3; val m = i * 9
                    val dx = x - restChain[a]; val dy = y - restChain[a + 1]; val dz = z - restChain[a + 2]
                    tx += k * (chain[a] + turns[m] * dx + turns[m + 1] * dy + turns[m + 2] * dz - x)
                    ty += k * (chain[a + 1] + turns[m + 3] * dx + turns[m + 4] * dy + turns[m + 5] * dz - y)
                    tz += k * (chain[a + 2] + turns[m + 6] * dx + turns[m + 7] * dy + turns[m + 8] * dz - z)
                }
                x += tx; y += ty; z += tz
                positions[o + 1] = y
            } else if (bent) {
                var sx = 0f; var sz = 0f; var sy = 0f
                for (i in 0 until pieces) {
                    val k = binding.share[v * pieces + i]
                    if (k < 1e-5f) continue
                    val a = i * 3
                    val dx = x - restChain[a]; val dz = z - restChain[a + 2]
                    sx += k * (chain[a] + dx * c[i] + dz * s[i] - x)
                    sz += k * (chain[a + 2] - dx * s[i] + dz * c[i] - z)
                    // Its height passes evenly from one joint to the next, so that the skin has no steps.
                    val ux = restChain[a + 3] - restChain[a]; val uy = restChain[a + 4] - restChain[a + 1]; val uz = restChain[a + 5] - restChain[a + 2]
                    val t = ((dx * ux + (y - restChain[a + 1]) * uy + dz * uz) / max(ux * ux + uy * uy + uz * uz, 1e-8f)).coerceIn(0f, 1f)
                    val low = chain[a + 1] - restChain[a + 1]
                    sy += k * (low + (chain[a + 4] - restChain[a + 4] - low) * t)
                }
                x += sx; z += sz
                positions[o + 1] += sy
            }
            positions[o] = x; positions[o + 1] = y; positions[o + 2] = z
        }
    }

    companion object {
        private const val JOINTS = 16
        /** A living body: seen as drawn this long, then this long to flow out of it. */
        private const val AS_DRAWN_SEC = 4f
        private const val FLOW_SEC = 3f
        const val GROUND_HOLD = 2f
        const val DESCENT_SAMPLES = 216
        const val DESCENT_HZ = 72f
        const val GROUND_FLOW = DESCENT_SAMPLES / DESCENT_HZ
        private const val GROUND_STAGGER = 0.35f
        private const val CONTACT_SAMPLES = 2
        private const val GROUND_REST_HZ = 0.035f
        /** In mean radii: three times its thickness. */
        private const val BEND_RADIUS_LIVING = 6f
        /** A circle reaches this share of its length across and a little more. */
        private const val FOLDED = 0.35f
        private const val ROUND_OF_LENGTH = 0.11f
        /** In the air its curves are large ones. */
        private const val AIR_ROUND = 0.25f
        private const val REST_REAR = 0.3f
        private const val REST_COIL = 0.4f
        /** Radians a second: how slowly its rest changes. */
        private const val IDLE_TURN = 0.45f
        private const val REST_HZ = 0.3f
        private const val GOING_HZ = 0.8f
        /** Its own lengths a second at which it creeps with all its strength. */
        private const val GOING = 0.15f
        private const val MOST_SWAY = 0.9f
        /** The share of its widest sway it keeps however high it rears or tight it coils: the wave never stops. */
        private const val LEAST_SWAY = 0.35f
        /** The front of the body over which it rises. */
        private const val FRONT_OF_LENGTH = 0.6f
        private const val MOST_HIGH = 0.3f
        private const val REAR_OF_LENGTH = 0.18f
        private const val MOST_PITCH = 1f
        /** The most a coil goes round, in radians. */
        private const val MOST_ROUND = 5.5f
        /** Skin with at least this share of a head belongs to it wholly. */
        private const val CORE = 0.9f
        private const val TURN_STEPS = 24
        private const val JOIN_GAP = 0.08f
        private const val MAX_HEAD_YAW = 0.7f
        private const val NECK_JOINT = 0.436f
        private const val MAX_HEAD_RATE = 1.6f
        /** The farthest the head's outermost point and a chain joint may travel, in metres a second. */
        private const val HEAD_SPEED = 1.1f
        private const val CHAIN_SPEED = 0.9f
        /** A flyer's joint may turn this much however thick it is, and climb this much of its length. */
        private const val AIR_JOINT = 0.16f
        private const val AIR_SLOPE = 0.7f
        /** In thicknesses: the tightest curve of a flying body; its inner side keeps four fifths of its length. */
        private const val BEND_RADIUS = 5f
        /** A spine so many times longer than thick follows its leader; in the air a stouter one winds as well. */
        private const val LONG_FOR_THICKNESS = 7f
        private const val LONG_IN_AIR = 4f
        /** About 20 degrees. */
        private const val MAX_JOINT = 0.35f
        private const val MAX_BEND = 1.6f
        /** The inner side of a bend keeps this much less than its length. */
        private const val FOLD = 0.4f
        private const val FOLLOW_RATE = 7f
        private const val SOFT = 0.12f
        /** Pieces along the spine this far from the nearest one have no part of a winding body's skin. */
        private const val OWN_STRETCH = 3f
        /** How far off a head solid still counts as lying on it. */
        private const val ON_HEAD = 0.03f
        /** The soft neck is this many head radii wide. */
        private const val NECK = 1f
        private const val LONG = 4f
        /** Times as long as thick: from the first it begins to wind, at the second wholly. */
        private const val LEAST_LONG = 3f
        private const val FULLY_LONG = 5f
        /** The share of the volume that lies along the chain, the same way. */
        private const val SOME_MASS = 0.6f
        private const val MOST_MASS = 0.75f
        /** A wing's reach for the body's length. */
        private const val SMALL_WING = 0.25f
        private const val LARGE_WING = 0.35f
        /** An eye this share of the length from the front end is not in the front head. */
        private const val SECOND_HEAD = 0.25f
        private const val MAX_HEAD_SHARE = 0.35f
        private const val MAX_LONG_HEAD_SHARE = 0.5f
        /** A face with no head of its own is about this share of the whole height. */
        private const val SUNK_FACE = 0.4f
        private const val MAX_BURIED = 0.5f

        private fun smooth(v: Float): Float {
            val t = v.coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        /** Null when the drawing has neither eyes nor anything long. [front] is +1 or -1 along x. */
        fun create(design: FormDesign, front: Float): BodyBend? =
            createCanonical(design, BodyFrame(if (front >= 0f) 0f else Math.PI.toFloat()))

        /** Null for what has no eyes. A face sunk into the body has no head of its own: a part of the body stands for it. */
        fun face(design: FormDesign, frame: BodyFrame): Face? {
            val solids = solids(design)
            val eyes = ArrayList<P3>()
            for (e in design.details.filterIsInstance<Eye>()) for (side in sides(e.mirror)) eyes += P3(e.center.x, e.center.y, e.center.z * side)
            if (solids.isEmpty() || eyes.isEmpty()) return null
            val low = solids.minOf { min(it.a.y, it.b.y) - it.ry }
            val eyeX = eyes.map { frame.toCanonX(it.x, it.z) }.average().toFloat()
            val eyeY = eyes.map { it.y }.average().toFloat()
            var head = headSolids(solids, eyes)
            if (buriedShare(head, solids) > MAX_BURIED) head = emptyList()
            val whole = solids.maxOf { max(it.a.y, it.b.y) + it.ry } - low
            if (head.isEmpty()) return Face(eyeX, eyeY, SUNK_FACE * whole, max(low, eyeY - SUNK_FACE * whole / 2), low)
            val bottom = head.minOf { min(it.a.y, it.b.y) - it.ry }
            val top = head.maxOf { max(it.a.y, it.b.y) + it.ry }
            var left = Float.MAX_VALUE; var right = -Float.MAX_VALUE
            for (c in head) for (p in arrayOf(c.a, c.b)) {
                val z = frame.toCanonZ(p.x, p.z)
                left = min(left, z - c.rz); right = max(right, z + c.rz)
            }
            return Face(eyeX, eyeY, max(top - bottom, right - left), bottom, low)
        }

        /** Builds in canonical `+x`-front space using [frame] (IW-56). */
        fun createCanonical(design: FormDesign, frame: BodyFrame): BodyBend? {
            val solids = solids(design)
            if (solids.isEmpty()) return null
            var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
            for (s in solids) for (p in arrayOf(s.a, s.b)) {
                val x = frame.toCanonX(p.x, p.z)
                val r = max(s.rx, s.rz)
                minX = min(minX, x - r); maxX = max(maxX, x + r)
                minY = min(minY, p.y - s.ry); maxY = max(maxY, p.y + s.ry)
            }
            val span = max(maxX - minX, maxY - minY)
            val flies = CreatureLife.flies(design)
            val freeGround = freeOnGround(design, flies)
            var chain = longestChain(design, span, frame, if (flies) LONG_IN_AIR else LONG_FOR_THICKNESS)
            val eyes = ArrayList<P3>()
            for (e in design.details.filterIsInstance<Eye>()) for (side in sides(e.mirror)) eyes += P3(e.center.x, e.center.y, e.center.z * side)
            if (eyes.isEmpty() && chain.isEmpty()) return null
            if (chain.isNotEmpty()) {
                // Head first: the end nearer the eyes, else the end toward the front.
                val last = chain.size - 3
                fun ahead(o: Int): Float {
                    if (eyes.isEmpty()) return -chain[o]
                    val x = frame.toDesignX(chain[o], chain[o + 2]); val z = frame.toDesignZ(chain[o], chain[o + 2])
                    return eyes.minOf { hypot(hypot(x - it.x, chain[o + 1] - it.y), z - it.z) }
                }
                if (ahead(last) < ahead(0)) chain = FloatArray(chain.size) { chain[last - it / 3 * 3 + it % 3] }
            }
            val face = if (eyes.isNotEmpty()) eyes else listOf(
                P3(frame.toDesignX(chain[0], chain[2]), chain[1], frame.toDesignZ(chain[0], chain[2])),
            )
            var parts = headSolids(solids, face)
            val buried = buriedShare(parts, solids)
            if (buried > MAX_BURIED) parts = emptyList()

            // Legs and wings carry the body up to the hindmost of them; only what is free behind them follows.
            var stiff = 0
            if (chain.isNotEmpty()) {
                for (p in carriers(design, span)) {
                    val x = frame.toCanonX(p.x, p.z); val z = frame.toCanonZ(p.x, p.z)
                    var best = Float.MAX_VALUE; var at = 0
                    for (j in 0 until chain.size / 3) {
                        val d = hypot(hypot(chain[j * 3] - x, chain[j * 3 + 1] - p.y), chain[j * 3 + 2] - z)
                        if (d < best) { best = d; at = j }
                    }
                    stiff = max(stiff, at)
                }
                // In the air nothing stands on them: the whole spine is free.
                if (flies) stiff = 0 else if (stiff > (chain.size / 3 - 1) / 3) chain = FloatArray(0)
            }

            var girth = 0.1f
            for (c in solids) for (p in arrayOf(c.a, c.b)) {
                val x = frame.toCanonX(p.x, p.z); val z = frame.toCanonZ(p.x, p.z)
                var near = Float.MAX_VALUE
                for (j in 0 until chain.size / 3) near = min(near, hypot(hypot(chain[j * 3] - x, chain[j * 3 + 1] - p.y), chain[j * 3 + 2] - z))
                if (chain.isNotEmpty()) girth = max(girth, near + max(c.rx, max(c.ry, c.rz)))
            }
            if (chain.isNotEmpty()) {
                var length = 0f
                for (j in 0 until chain.size / 3 - 1) length += hypot(hypot(chain[j * 3 + 3] - chain[j * 3], chain[j * 3 + 4] - chain[j * 3 + 1]), chain[j * 3 + 5] - chain[j * 3 + 2])
                if (length < LONG * girth && !flies) chain = FloatArray(0)
            }

            var pivotX = 0f; var pivotZ = 0f
            var width = 1f; var reach = 1f; var most = 0f
            val head = ArrayList<Capsule>()
            val necks = ArrayList<Neck>()
            var thick = 0.05f
            if (chain.isNotEmpty()) {
                // How far the nearest skin of a round part is from each joint of the chain.
                var total = 0f
                for (j in 0 until chain.size / 3) {
                    var most = 0f
                    for (c in solids) {
                        val x = frame.toDesignX(chain[j * 3], chain[j * 3 + 2]); val z = frame.toDesignZ(chain[j * 3], chain[j * 3 + 2])
                        most = max(most, -c.distance(x, chain[j * 3 + 1], z))
                    }
                    total += most
                }
                thick = max(thick, total / (chain.size / 3))
            }
            if (parts.isNotEmpty()) {
                val neck = neck(design, frame, solids, parts)
                pivotX = neck.x; pivotZ = neck.z; width = neck.width; most = neck.most; reach = neck.reach
                head += neck.head
                necks += neck
            } else {
                // No one head: each eye that sits on a part of its own marks one, and parts that two share are one.
                val heads = ArrayList<List<Capsule>>()
                for (e in eyes) {
                    var own = headSolids(solids, listOf(e))
                    if (own.isEmpty() || buriedShare(own, solids) > MAX_BURIED) continue
                    for (other in heads.filter { o -> o.any { it in own } }) { own = (own + other).distinct(); heads.remove(other) }
                    heads += own
                }
                for (own in heads) necks += neck(design, frame, solids, own)
            }
            val sunk = eyes.any { e -> necks.none { n -> n.head.any { it.distance(e.x, e.y, e.z) < 0.08f } } }
            if (necks.isEmpty() && chain.isEmpty() && !sunk) return null
            val room = if (sunk) NECK_JOINT / 2 else Float.MAX_VALUE
            // Judge the middle independently of either end so a raised head alone keeps its pose.
            // Also admit shallow arches. Planting the posed skin determines which stations need support.
            val raised = freeGround && chain.isNotEmpty() && run {
                val last = chain.size / 3 - 1
                val low = (0..last).minOf { chain[it * 3 + 1] }
                val middle = (last / 4..last * 3 / 4).maxOf { chain[it * 3 + 1] }
                middle - low > thick
            }
            val winding = if (chain.isEmpty() || necks.size > 1) 0f else winding(design, frame, chain, thick, solids, head, eyes, raised)
            if (raised && winding > 0f) {
                val finer = longestChain(design, span, frame, LONG_FOR_THICKNESS, freeGround = true)
                if (finer.size > chain.size) {
                    val last = finer.size - 3
                    chain = if (finer[0] == chain[0] && finer[1] == chain[1] && finer[2] == chain[2]) finer else
                        FloatArray(finer.size) { finer[last - it / 3 * 3 + it % 3] }
                }
            }
            val groundProfile = if (raised && winding > 0f) FloatArray(chain.size / 3) { j ->
                val o = j * 3
                val x = frame.toDesignX(chain[o], chain[o + 2])
                val z = frame.toDesignZ(chain[o], chain[o + 2])
                max(0f, solids.maxOf { -it.distance(x, chain[o + 1], z) })
            } else null
            // A winding ground body needs room for the rigid head to hand its turn back to the spine.
            if (winding > 0f && !flies) for (neck in necks) neck.width = max(neck.width, neck.reach)
            return BodyBend(frame, head, pivotX, pivotZ, width, most, reach, chain, stiff, girth, thick, necks, room, winding, groundProfile)
        }

        private fun freeOnGround(design: FormDesign, flies: Boolean): Boolean {
            // Settling changes the drawn pose, so require a supplied ground motion plan.
            val life = design.life ?: return false
            return !flies && CreatureLife.isAlive(design) && !CreatureLife.rigid(design) &&
                life.motion?.carry == MotionCarry.GROUND &&
                life.effectiveMaterial(design) == SubjectMaterial.SOFT &&
                design.world.setting != Setting.WATER && design.world.setting != Setting.UNDERWATER &&
                design.world.ground != Ground.WATER && (design.declaredLegs ?: 0) == 0 &&
                PartRig.walkingLegs(design).isEmpty() &&
                design.parts.none { it is Limb && (it.move == PartMove.STEP || it.move == PartMove.FLAP) } &&
                design.details.none { it is Fan && it.move == PartMove.FLAP }
        }

        /**
         * Winding belongs to a body whose own mass is long (IW-191): the chain several times longer than thick, most
         * of the volume on it and not in a shell, bell or second neck, no large pair of wings, and no eyes far from its
         * front, which would be a second head or a face on the body.
         */
        private fun winding(
            design: FormDesign, frame: BodyFrame, chain: FloatArray, thick: Float,
            solids: List<Capsule>, head: List<Capsule>, eyes: List<P3>, raised: Boolean,
        ): Float {
            var length = 0f
            for (j in 0 until chain.size / 3 - 1) length += hypot(hypot(chain[j * 3 + 3] - chain[j * 3], chain[j * 3 + 4] - chain[j * 3 + 1]), chain[j * 3 + 5] - chain[j * 3 + 2])
            fun from(p: P3, joint: Int): Float {
                val o = joint * 3
                return hypot(hypot(frame.toCanonX(p.x, p.z) - chain[o], p.y - chain[o + 1]), frame.toCanonZ(p.x, p.z) - chain[o + 2])
            }
            fun fromSpine(p: P3): Float {
                if (!raised) return (0 until chain.size / 3).minOf { from(p, it) }
                val x = frame.toCanonX(p.x, p.z)
                val z = frame.toCanonZ(p.x, p.z)
                return (0 until chain.size / 3 - 1).minOf { j ->
                    val o = j * 3
                    val dx = x - chain[o]; val dy = p.y - chain[o + 1]; val dz = z - chain[o + 2]
                    val ux = chain[o + 3] - chain[o]; val uy = chain[o + 4] - chain[o + 1]; val uz = chain[o + 5] - chain[o + 2]
                    val t = ((dx * ux + dy * uy + dz * uz) / max(1e-8f, ux * ux + uy * uy + uz * uz)).coerceIn(0f, 1f)
                    hypot(hypot(dx - ux * t, dy - uy * t), dz - uz * t)
                }
            }
            if (eyes.any { from(it, 0) > SECOND_HEAD * length }) return 0f
            var own = 0f
            var all = 0f
            for (c in solids) {
                if (c in head) continue
                val r = max(c.rx, max(c.ry, c.rz))
                val volume = c.volume
                all += volume
                // It lies along the chain and is not much thicker than it.
                val far = max(fromSpine(c.a), fromSpine(c.b))
                if (far < thick + 0.5f * r && r < 1.6f * thick) own += volume
            }
            var wing = 0f
            for (d in design.details) if (d is Fan && d.mirror && d.move == PartMove.FLAP) {
                for (t in d.tips) wing = max(wing, hypot(hypot(t.x - d.root.x, t.y - d.root.y), t.z - d.root.z))
            }
            for (p in design.parts) if (p is Limb && p.mirror && p.move == PartMove.FLAP) {
                val n = p.nodes; val e = n.size - 4
                wing = max(wing, hypot(hypot(n[e] - n[0], n[e + 1] - n[1]), n[e + 2] - n[2]))
            }
            val long = smooth((length / (2f * thick) - LEAST_LONG) / (FULLY_LONG - LEAST_LONG))
            val most = smooth((own / max(all, 1e-6f) - SOME_MASS) / (MOST_MASS - SOME_MASS))
            val winged = smooth((wing / length - SMALL_WING) / (LARGE_WING - SMALL_WING))
            return long * most * (1f - winged)
        }

        /** The neck under the head made of [parts]: it turns about the place where the head meets the body. */
        private fun neck(design: FormDesign, frame: BodyFrame, solids: List<Capsule>, parts: List<Capsule>): Neck {
            val volume = parts.sumOf { it.volume.toDouble() }.toFloat()
            var hx = 0f; var hy = 0f; var hz = 0f
            var bx = 0f; var by = 0f; var bz = 0f; var rest = 0f
            for (s in solids) {
                val v = s.volume
                val x = (s.a.x + s.b.x) / 2; val y = (s.a.y + s.b.y) / 2; val z = (s.a.z + s.b.z) / 2
                if (s in parts) { hx += x * v / volume; hy += y * v / volume; hz += z * v / volume }
                else { bx += x * v; by += y * v; bz += z * v; rest += v }
            }
            val radius = Math.cbrt((volume / 4.19f).toDouble()).toFloat()
            val ux = hx - bx / rest; val uy = hy - by / rest; val uz = hz - bz / rest
            val u = sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(1e-4f)
            val px = hx - ux / u * radius; val py = hy - uy / u * radius; val pz = hz - uz / u * radius
            val width = (NECK * radius).coerceAtLeast(0.15f)
            // A wide neck can take a wider turn than a short one.
            // Each joint of a neck turns about 25 degrees; a head without a neck has the one.
            val joints = design.parts.filterIsInstance<Limb>().maxOfOrNull { neckJoints(it, parts, solids) } ?: 0
            val most = min(min(MAX_HEAD_YAW, max(1, joints) * NECK_JOINT), width / (radius * 2.2f))
            val whole = parts + grownFrom(design, parts, solids)
            val head = whole + onHead(design, whole, solids.filter { it !in whole })
            val reach = head.maxOf { s ->
                maxOf(hypot(s.a.x - px, s.a.z - pz), hypot(s.b.x - px, s.b.z - pz)) + max(s.rx, s.rz)
            }.coerceAtLeast(0.2f)
            return Neck(head, frame.toCanonX(px, pz), py, frame.toCanonZ(px, pz), width, most, reach)
        }

        private fun sides(mirror: Boolean) = if (mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)

        private fun solids(design: FormDesign): List<Capsule> {
            var n = 0
            return design.parts.flatMap { p ->
                sides(p.mirror).flatMap { side -> n++; solids(listOf(p), side).onEach { it.of = n } }
            }
        }

        private fun solids(parts: List<Part>, side: Float): List<Capsule> {
            val out = ArrayList<Capsule>()
            for (p in parts) when (p) {
                is Limb -> for (i in 0 until p.nodes.size - 4 step 4) {
                    val n = p.nodes
                    val r = max(n[i + 3], n[i + 7]).coerceAtLeast(0.02f)
                    out += Capsule(P3(n[i], n[i + 1], n[i + 2] * side), P3(n[i + 4], n[i + 5], n[i + 6] * side), r, r, r)
                }
                is Ball -> if (!p.cut) {
                    val c = P3(p.center.x, p.center.y, p.center.z * side)
                    out += Capsule(c, c, p.radii.x, p.radii.y, p.radii.z)
                }
                is Box -> {
                    val c = P3(p.center.x, p.center.y, p.center.z * side)
                    out += Capsule(c, c, p.half.x, p.half.y, p.half.z)
                }
            }
            return out
        }

        /**
         * The solids that hold the eyes and the smaller ones standing on them. Empty when that is the body itself:
         * the largest solid, or more than half of everything.
         */
        private fun headSolids(solids: List<Capsule>, eyes: List<P3>): List<Capsule> {
            if (solids.size < 2) return emptyList()
            bigHead(solids, eyes)?.let { return it }
            // The trunk is the largest solid. A lump with the eyes on it that a whole part outweighs is a head on a long
            // body, however much larger it is than each single piece of that body.
            val biggest = solids.maxBy { it.volume }
            val heaviest = solids.groupBy { it.of }.values.maxBy { own -> own.sumOf { it.volume.toDouble() } }
            val long = biggest !in heaviest && eyes.any { biggest.distance(it.x, it.y, it.z) < 0.08f } &&
                heaviest.sumOf { it.volume.toDouble() } > biggest.volume
            val torso = if (long) heaviest else listOf(biggest)
            val found = LinkedHashSet<Capsule>()
            for (e in eyes) {
                val near = solids.filter { it.distance(e.x, e.y, e.z) < 0.08f }
                val small = near.filter { it !in torso }
                // An eye deep inside the torso alone belongs to no separate head. An eye lies on the surface of its
                // head: a piece it is sunk deep into (more body behind a chin) is not the one.
                small.minByOrNull { abs(it.distance(e.x, e.y, e.z)) }?.let { found += it }
            }
            if (found.isEmpty()) return emptyList()
            // Eyes apart on their own stalks are no one head: nothing could turn them as one piece.
            val joined = hashSetOf(found.first())
            do {
                val more = found.filter { a -> a !in joined && joined.any { b -> touch(a, b) } }
                joined += more
            } while (more.isNotEmpty())
            if (joined.size < found.size) return emptyList()
            val size = found.maxOf { it.volume }
            for (s in solids) {
                if (s in torso || s in found || s.volume > size * 0.6f) continue
            val mx = (s.a.x + s.b.x) / 2; val my = (s.a.y + s.b.y) / 2; val mz = (s.a.z + s.b.z) / 2
            val r = min(s.rx, min(s.ry, s.rz))
            val onMid = found.any { h -> h.distance(mx, my, mz) < r }
            val aOn = found.any { h -> h.distance(s.a.x, s.a.y, s.a.z) < 0.04f }
            val bOn = found.any { h -> h.distance(s.b.x, s.b.y, s.b.z) < 0.04f }
            fun off(p: P3) = torso.minOf { it.distance(p.x, p.y, p.z) }
            val onEndFree = (aOn && off(s.a) > 0.04f && off(s.b) > 0.15f) || (bOn && off(s.b) > 0.04f && off(s.a) > 0.15f)
            if (onMid || onEndFree) found += s
            }
            val all = solids.sumOf { it.volume.toDouble() }.toFloat()
            val most = all * if (long) MAX_LONG_HEAD_SHARE else MAX_HEAD_SHARE
            return if (found.sumOf { it.volume.toDouble() }.toFloat() > most) emptyList() else found.toList()
        }

        /**
         * The head of a being drawn with a head larger than its body: the largest solid when it bears all the eyes and
         * stands on a body of its own, with everything that sits on it above its chin. Null for any other, above all for
         * a face on a body whose own legs grow out of it. `Anatomy` goes by the same rule.
         */
        private fun bigHead(solids: List<Capsule>, eyes: List<P3>): List<Capsule>? {
            val skull = solids.maxBy { it.volume }
            if (eyes.isEmpty() || eyes.any { skull.distance(it.x, it.y, it.z) > Anatomy.ON_SKULL * min(skull.rx, skull.ry) }) return null
            val chin = min(skull.a.y, skull.b.y) - skull.ry
            val floor = solids.minOf { min(it.a.y, it.b.y) - it.ry }
            val crown = solids.maxOf { max(it.a.y, it.b.y) + it.ry }
            if (chin - floor < Anatomy.LEAST_BODY * (crown - floor)) return null
            val over = chin + 0.1f * skull.ry
            val head = linkedSetOf(skull)
            do {
                val more = solids.filter { s -> s !in head && min(s.a.y, s.b.y) > over && head.any { h ->
                    touch(h, s) || s.a === s.b && h.distance(s.a.x, s.a.y, s.a.z) < max(s.rx, max(s.ry, s.rz))
                } }
                head += more
            } while (more.isNotEmpty())
            val body = solids.filter { it !in head }
            // Something as wide as a body has to stand under it, and no leg may come out of the skull.
            if (body.none { max(it.a.y, it.b.y) < chin + 0.1f * skull.ry && it.a === it.b && it.volume > Anatomy.LEAST_TRUNK * skull.volume }) return null
            if (body.any { s -> s.a !== s.b && listOf(s.a to s.b, s.b to s.a).any { (top, low) -> low.y < chin - 0.3f * (chin - floor) && skull.distance(top.x, top.y, top.z) < 0f } }) return null
            return head.toList()
        }

        /** The joints of [p] if it is a neck: it runs from inside the head into the rest of the body. */
        private fun neckJoints(p: Limb, head: List<Capsule>, solids: List<Capsule>): Int {
            val n = p.nodes
            fun inside(list: List<Capsule>, i: Int) = list.any { it.distance(n[i], n[i + 1], n[i + 2]) < 0f }
            val rest = solids.filter { c -> c !in head && !(c.a.x == n[0] && c.a.y == n[1]) && !(c.b.x == n[n.size - 4] && c.b.y == n[n.size - 3]) }
            val a = 0; val b = n.size - 4
            val runs = (inside(head, a) && inside(rest, b)) || (inside(head, b) && inside(rest, a))
            return if (runs) n.size / 4 - 1 else 0
        }

        private fun touch(a: Capsule, b: Capsule): Boolean {
            val r = min(b.rx, min(b.ry, b.rz))
            return (0..4).any {
                val t = it / 4f
                a.distance(b.a.x + (b.b.x - b.a.x) * t, b.a.y + (b.b.y - b.a.y) * t, b.a.z + (b.b.z - b.a.z) * t) < r
            }
        }

        /** How much of the head's surface lies inside the rest of the body: high where there is no neck to bend. */
        private fun buriedShare(head: List<Capsule>, solids: List<Capsule>): Float {
            val rest = solids.filter { it !in head }
            var inside = 0
            var all = 0
            for (h in head) for (ix in -1..1) for (iy in -1..1) for (iz in -1..1) {
                val l = sqrt((ix * ix + iy * iy + iz * iz).toFloat())
                if (l == 0f) continue
                for (end in if (h.a === h.b) listOf(h.a) else listOf(h.a, h.b)) {
                    val x = end.x + ix / l * h.rx; val y = end.y + iy / l * h.ry; val z = end.z + iz / l * h.rz
                    if (head.any { it !== h && it.distance(x, y, z) < -0.02f }) continue
                    all++
                    if (rest.any { it.distance(x, y, z) < 0f }) inside++
                }
            }
            return if (all == 0) 1f else inside.toFloat() / all
        }

        /**
         * The limbs and lumps that grow out of the head and end free of the rest: horns, ears, a muzzle, a knob on a
         * stalk, however many joints they have. A neck does not: one of its ends lies in the body.
         */
        private fun grownFrom(design: FormDesign, head: List<Capsule>, solids: List<Capsule>): List<Capsule> {
            val biggest = solids.filter { it !in head }.maxByOrNull { it.volume }
            val groups = ArrayList<List<Capsule>>()
            for (p in design.parts) for (side in sides(p.mirror)) {
                val own = solids(listOf(p), side)
                if (own.isNotEmpty() && own.none { it in head || it === biggest }) groups += own
            }
            val held = ArrayList(head)
            val out = ArrayList<Capsule>()
            fun within(list: List<Capsule>, p: P3) = list.any { it.distance(p.x, p.y, p.z) < ON_HEAD }
            do {
                val more = groups.filter { own ->
                    val ends = listOf(own.first().a, own.last().b)
                    // Rooted on what is held, and no end of it in any other part.
                    val others = solids.filter { c -> c !in held && c !in own && groups.none { g -> c in g && g.any { s -> own.any { touch(it, s) } } } }
                    ends.any { within(held, it) } && ends.none { within(others, it) && !within(held, it) }
                }
                for (own in more) { held += own; out += own }
                groups.removeAll(more)
            } while (more.isNotEmpty())
            return out
        }

        /**
         * Every detail that stands on the head, so that it turns with it in one piece. What runs on from the head
         * along the rest of the body stays behind from where it is nearer to that than to the head.
         */
        private fun onHead(design: FormDesign, head: List<Capsule>, others: List<Capsule>): List<Capsule> {
            val out = ArrayList<Capsule>()
            for (d in design.details) for (side in sides(d.mirror)) {
                fun at(p: P3) = P3(p.x, p.y, p.z * side)
                fun near(list: List<Capsule>, p: P3) = list.minOf { it.distance(p.x, p.y, p.z * side) }
                fun on(p: P3) = near(head, p) < 0.08f
                fun own(p: P3) = on(p) || others.isEmpty() || near(head, p) < near(others, p)
                fun add(a: P3, b: P3, r: Float) { out += Capsule(at(a), at(b), r, r, r) }
                when (d) {
                    is Eye -> if (on(d.center)) add(d.center, d.center, d.radius)
                    is Orb -> if (on(d.center)) add(d.center, d.center, d.radius)
                    is Curl -> if (on(d.center)) add(d.center, d.center, d.radius)
                    is Spike -> if (on(d.base)) add(d.base, d.tip, d.radius)
                    is Line -> {
                        val points = if (on(d.points.first())) d.points else d.points.reversed()
                        if (on(points.first())) {
                            for (i in 0 until points.size - 1) {
                                if (!own(points[i + 1])) break
                                add(points[i], points[i + 1], d.radius)
                            }
                        }
                    }
                    is Fan -> if (on(d.root)) for (tip in d.tips) if (own(tip)) add(d.root, tip, d.width)
                }
            }
            return out
        }

        /**
         * Where the legs and wings are joined to the body: what is marked so, every limb of a pair, and every limb
         * that goes down to the ground from well above it.
         */
        private fun carriers(design: FormDesign, span: Float): List<P3> {
            val limbs = design.parts.filterIsInstance<Limb>()
            var ground = Float.MAX_VALUE
            for (p in limbs) for (i in p.nodes.indices step 4) ground = min(ground, p.nodes[i + 1] - p.nodes[i + 3])
            val out = ArrayList<P3>()
            for (p in limbs) {
                val n = p.nodes
                val last = n.size - 4
                val up = n[1] - n[last + 1]
                val leg = up > 0.3f && up > hypot(n[0] - n[last], n[2] - n[last + 2]) && n[last + 1] - n[last + 3] < ground + 0.12f
                val long = hypot(hypot(n[0] - n[last], up), n[2] - n[last + 2]) > 0.2f * span
                if (p.move == PartMove.STEP || p.move == PartMove.FLAP || leg || (p.mirror && long && p.move == null)) {
                    for (side in sides(p.mirror)) out += P3(n[0], n[1], n[2] * side)
                }
            }
            for (d in design.details) if (d is Fan && d.move == PartMove.FLAP) {
                for (side in sides(d.mirror)) out += P3(d.root.x, d.root.y, d.root.z * side)
            }
            return out
        }

        /**
         * The longest way through the joined limbs, resampled to equal pieces, when it is long for its thickness and
         * makes up most of the drawing; else empty. Legs, wings and mirrored limbs do not belong to a spine.
         */
        private fun longestChain(
            design: FormDesign, span: Float, frame: BodyFrame, slender: Float, freeGround: Boolean = false,
        ): FloatArray {
            val nodes = ArrayList<FloatArray>()
            val links = ArrayList<ArrayList<Int>>()
            val ends = ArrayList<Pair<Int, IntRange>>()
            fun link(a: Int, b: Int) { links[a] += b; links[b] += a }
            for (p in design.parts) {
                if (p !is Limb || p.mirror || p.move == PartMove.STEP || p.move == PartMove.FLAP) continue
                val start = nodes.size
                for (i in p.nodes.indices step 4) {
                    val cx = frame.toCanonX(p.nodes[i], p.nodes[i + 2])
                    val cz = frame.toCanonZ(p.nodes[i], p.nodes[i + 2])
                    nodes += floatArrayOf(cx, p.nodes[i + 1], cz, p.nodes[i + 3])
                    links += ArrayList<Int>()
                    if (i > 0) link(nodes.size - 2, nodes.size - 1)
                }
                if (nodes.size - start >= 2) {
                    ends += start to (start until nodes.size)
                    ends += (nodes.size - 1) to (start until nodes.size)
                }
            }
            if (nodes.size < 2) return FloatArray(0)
            fun gap(a: Int, b: Int) = hypot(hypot(nodes[a][0] - nodes[b][0], nodes[a][1] - nodes[b][1]), nodes[a][2] - nodes[b][2])
            for ((end, own) in ends) {
                val other = nodes.indices.filter { it !in own }.minByOrNull { gap(end, it) } ?: continue
                if (gap(end, other) <= nodes[end][3] + nodes[other][3] + JOIN_GAP && other !in links[end]) link(end, other)
            }
            val from = IntArray(nodes.size)
            val far = FloatArray(nodes.size)
            fun farthest(start: Int): Int {
                far.fill(Float.MAX_VALUE); from.fill(-1)
                far[start] = 0f
                val open = ArrayDeque(listOf(start))
                while (open.isNotEmpty()) {
                    val a = open.removeFirst()
                    for (b in links[a]) if (far[a] + gap(a, b) < far[b] - 1e-4f) {
                        far[b] = far[a] + gap(a, b); from[b] = a; open.addLast(b)
                    }
                }
                return nodes.indices.filter { far[it] < Float.MAX_VALUE }.maxByOrNull { far[it] } ?: start
            }
            var best: List<Int> = emptyList()
            var length = 0f
            val seen = HashSet<Int>()
            for (start in nodes.indices) {
                if (start in seen) continue
                val a = farthest(start)
                for (i in nodes.indices) if (far[i] < Float.MAX_VALUE) seen += i
                val b = farthest(a)
                if (far[b] <= length) continue
                length = far[b]
                best = generateSequence(b) { from[it].takeIf { p -> p >= 0 } }.toList()
            }
            val thick = if (best.isEmpty()) 0f else best.map { nodes[it][3] }.average().toFloat()
            if (length < 1.4f || length < slender * thick || length < (if (slender < LONG_FOR_THICKNESS) 0.6f else 0.8f) * span) return FloatArray(0)
            // On a body that unfolds, a chord across a drawn corner must stay within its own stretch of skin.
            val count = if (freeGround) (1 + ceil(length / (2f * thick)).toInt()).coerceIn(JOINTS, 48) else JOINTS
            val out = FloatArray(count * 3)
            var seg = 0
            var before = 0f
            for (j in 0 until count) {
                val want = length * j / (count - 1)
                while (seg < best.size - 2 && before + gap(best[seg], best[seg + 1]) < want) {
                    before += gap(best[seg], best[seg + 1]); seg++
                }
                val l = gap(best[seg], best[seg + 1])
                val t = if (l < 1e-5f) 0f else ((want - before) / l).coerceIn(0f, 1f)
                for (k in 0..2) out[j * 3 + k] = nodes[best[seg]][k] + (nodes[best[seg + 1]][k] - nodes[best[seg]][k]) * t
            }
            return out
        }
    }
}
