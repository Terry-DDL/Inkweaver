package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFrame
import dev.inkweaver.app.form.Box
import dev.inkweaver.app.form.Curl
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.Fan
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Line
import dev.inkweaver.app.form.Orb
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.Part
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.Spike
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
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
) {
    /**
     * [head] is each vertex's share of the head turn, [share] its weight on every piece of the chain, [level] its share
     * in the levelling of every head.
     */
    class Binding(val head: FloatArray, val share: FloatArray, val level: Array<FloatArray>)

    /** Where the eyes are and how large the head is, and the lowest points of the head and of everything. */
    class Face(val eyeX: Float, val eyeY: Float, val size: Float, val headLow: Float, val low: Float)

    /** Where one head sits on its body (canonical space), how soft its neck is and how far that bends, in radians. */
    private class Neck(
        val head: List<Capsule>, val x: Float, val y: Float, val z: Float, val width: Float, val most: Float, val reach: Float,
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
    /** The flight whose path the body follows, height and all (IW-130); null on the ground. */
    var air: CreatureLife? = null
    private val climb = FloatArray(pieces)
    private val here = FloatArray(3)
    private val there = FloatArray(3)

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
        for (n in necks) { n.tiltX = 0f; n.tiltZ = 0f }
        for (q in held) { q.fill(0f); q[0] = 1f }
        restChain.copyInto(chain)
    }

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
        if (head.isNotEmpty()) {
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
        nextHeading.copyInto(heading)
        bent = heading.any { abs(it) > 0.001f }
    }

    /** Each piece takes the direction of the flown path where it is: the body goes where the head went. */
    private fun wind(dt: Float, path: CreatureLife, scale: Float) {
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
        lay()
        next.copyInto(chain)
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
            far = max(far, hypot(next[o + 3] - chain[o + 3], next[o + 5] - chain[o + 5]))
        }
        return far + swung
    }

    /** Each head's turn as found last, to start the next search from. */
    private val held = Array(necks.size) { floatArrayOf(1f, 0f, 0f, 0f) }

    /**
     * What sits on a head goes with the head as one, whatever bent, raised or curled the body: clay and details alike,
     * both sides of a pair. Each head is put back to its shape at rest (`basePos`), turned and moved as its posed skin
     * (`outPos`, canonical) is on the whole; the neck passes over. No head goes into the ground.
     */
    fun hold(binds: Collection<PartRig.SkinBinding>, ground: Float) {
        for (k in necks.indices) {
            val from = DoubleArray(3); val to = DoubleArray(3)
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
            val m = DoubleArray(9)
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

    /** The turn nearest to [m] (rows first), found by steps from [q] (Müller and others, 2016). */
    private fun turnOf(m: DoubleArray, q: FloatArray): DoubleArray {
        var w = q[0].toDouble(); var x = q[1].toDouble(); var y = q[2].toDouble(); var z = q[3].toDouble()
        val r = DoubleArray(9)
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
            for (i in 0 until pieces) {
                val a = i * 3
                val ux = restChain[a + 3] - restChain[a]; val uy = restChain[a + 4] - restChain[a + 1]; val uz = restChain[a + 5] - restChain[a + 2]
                val px = x - restChain[a]; val py = y - restChain[a + 1]; val pz = z - restChain[a + 2]
                val len = ux * ux + uy * uy + uz * uz
                val t = if (len < 1e-8f) 0f else ((px * ux + py * uy + pz * uz) / len).coerceIn(0f, 1f)
                val qx = px - ux * t; val qy = py - uy * t; val qz = pz - uz * t
                // Smooth everywhere, and nearly all on the nearest pieces.
                val q = 1f / (qx * qx + qy * qy + qz * qz + SOFT * SOFT)
                share[v * pieces + i] = q * q * q
                total += q * q * q
            }
            for (i in 0 until pieces) share[v * pieces + i] /= total
        }
        return Binding(turn, share, level)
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
            if (bent) {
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
        /** How far off a head solid still counts as lying on it. */
        private const val ON_HEAD = 0.03f
        /** The soft neck is this many head radii wide. */
        private const val NECK = 1f
        private const val LONG = 4f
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
            var head = headSolids(solids, solids.groupBy { it.of }.values, eyes)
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
            val groups = CapsuleGroups(solids)
            var parts = headSolids(solids, groups.byPart.values, face)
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
                val neck = neck(design, frame, solids, groups, parts)
                pivotX = neck.x; pivotZ = neck.z; width = neck.width; most = neck.most; reach = neck.reach
                head += neck.head
                necks += neck
            } else {
                // No one head: each eye that sits on a part of its own marks one, and parts that two share are one.
                val heads = ArrayList<List<Capsule>>()
                for (e in eyes) {
                    var own = headSolids(solids, groups.byPart.values, listOf(e))
                    if (own.isEmpty() || buriedShare(own, solids) > MAX_BURIED) continue
                    for (other in heads.filter { o -> o.any { it in own } }) { own = (own + other).distinct(); heads.remove(other) }
                    heads += own
                }
                for (own in heads) necks += neck(design, frame, solids, groups, own)
            }
            val sunk = eyes.any { e -> necks.none { n -> n.head.any { it.distance(e.x, e.y, e.z) < 0.08f } } }
            if (necks.isEmpty() && chain.isEmpty() && !sunk) return null
            val room = if (sunk) NECK_JOINT / 2 else Float.MAX_VALUE
            return BodyBend(frame, head, pivotX, pivotZ, width, most, reach, chain, stiff, girth, thick, necks, room)
        }

        /** The neck under the head made of [parts]: it turns about the place where the head meets the body. */
        private fun neck(design: FormDesign, frame: BodyFrame, solids: List<Capsule>, groups: CapsuleGroups, parts: List<Capsule>): Neck {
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
            val whole = parts + grownFrom(parts, solids, groups)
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
        private fun headSolids(solids: List<Capsule>, groups: Collection<List<Capsule>>, eyes: List<P3>): List<Capsule> {
            if (solids.size < 2) return emptyList()
            // The trunk is the largest solid. A lump with the eyes on it that a whole part outweighs is a head on a long
            // body, however much larger it is than each single piece of that body.
            val biggest = solids.maxBy { it.volume }
            val heaviest = groups.maxBy { own -> own.sumOf { it.volume.toDouble() } }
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

        private class CapsuleGroups(solids: List<Capsule>) {
            val byPart = solids.groupBy { it.of }
            private val contacts = HashMap<Pair<Int, Int>, Int>()

            fun touches(a: Int, b: Int): Boolean {
                val lo = min(a, b)
                val hi = max(a, b)
                val directions = contacts.getOrPut(lo to hi) {
                    var found = 0
                    for (u in byPart.getValue(lo)) for (v in byPart.getValue(hi)) {
                        if (found and 1 == 0 && touch(u, v)) found = found or 1
                        if (found and 2 == 0 && touch(v, u)) found = found or 2
                        if (found == 3) return@getOrPut found
                    }
                    found
                }
                return directions and (if (a == lo) 1 else 2) != 0
            }
        }

        /**
         * The limbs and lumps that grow out of the head and end free of the rest: horns, ears, a muzzle, a knob on a
         * stalk, however many joints they have. A neck does not: one of its ends lies in the body.
         */
        private fun grownFrom(head: List<Capsule>, solids: List<Capsule>, groups: CapsuleGroups): List<Capsule> {
            val held = head.toHashSet()
            val largest = solids.filterNot { it in held }.maxByOrNull { it.volume }
            val candidates = groups.byPart.filterValues { group -> group.none { it in held || it === largest } }.keys.toMutableSet()
            val endContacts = candidates.associateWith { id ->
                val own = groups.byPart.getValue(id)
                listOf(own.first().a, own.last().b).map { end ->
                    solids.filter { it.of != id && it.distance(end.x, end.y, end.z) < ON_HEAD }
                }
            }
            val out = ArrayList<Capsule>()
            do {
                val more = candidates.filter { id ->
                    val ends = endContacts.getValue(id)
                    ends.any { at -> at.any { it in held } } && ends.none { at ->
                        at.none { it in held } && at.any { it.of !in candidates || !groups.touches(id, it.of) }
                    }
                }
                for (id in more) {
                    val own = groups.byPart.getValue(id)
                    held += own
                    out += own
                }
                candidates.removeAll(more.toSet())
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
        private fun longestChain(design: FormDesign, span: Float, frame: dev.inkweaver.app.form.BodyFrame, slender: Float): FloatArray {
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
            val out = FloatArray(JOINTS * 3)
            var seg = 0
            var before = 0f
            for (j in 0 until JOINTS) {
                val want = length * j / (JOINTS - 1)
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
