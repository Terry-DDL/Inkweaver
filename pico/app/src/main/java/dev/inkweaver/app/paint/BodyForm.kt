package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.Box
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Posture
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The other forms of a living body (IW-50). An axis runs from the tail to the front of whatever was drawn; each of its
 * pieces has a slope and a heading that follow the wanted form on a spring, the head first and the tail last. The pieces
 * keep their lengths and the skin is carried by place along the axis, so nothing can tear.
 */
internal class BodyForm private constructor(
    private val minX: Float,
    private val maxX: Float,
    private val axisY: Float,
    private val groundY: Float,
    private val front: Float,
    /** How long the body is for its height, 0 to 1. */
    private val long: Float,
    /** It lies on the ground with its whole length: only its front third comes up. */
    private val legless: Boolean,
    /** How far the masses of the body reach from the axis, up or down, and to a side. */
    high: Float,
    wide: Float,
) {
    class Binding(val segment: IntArray, val along: FloatArray)

    private val piece = (maxX - minX) / PIECES
    /** A thick body bends less from piece to piece, so that its skin neither tears outside nor folds inside. */
    private val mostSlopeStep = FOLD * piece / high.coerceAtLeast(0.05f)
    private val mostHeadingStep = FOLD * piece / wide.coerceAtLeast(0.05f)
    private val up = FloatArray(PIECES)
    private val side = FloatArray(PIECES)
    /** Joint 0 is the tail end. */
    private val rest = FloatArray(JOINTS) { if (front > 0f) minX + it * piece else maxX - it * piece }
    val joints = FloatArray(JOINTS * 3)
    private val turns = FloatArray(JOINTS * 4)
    private val slope = FloatArray(PIECES)
    private val slopeVel = FloatArray(PIECES)
    private val heading = FloatArray(PIECES)
    private val headingVel = FloatArray(PIECES)
    private val wantSlope = FloatArray(PIECES)
    private val wantHeading = FloatArray(PIECES)
    private val segTurn = FloatArray(PIECES * 4)
    private val limb = FloatArray(3)
    private val limbVel = FloatArray(3)
    private var last = Posture.DRAWN

    /** Wings, fins and tail: -1 folded, +1 spread. */
    val open: Float get() = limb[0]
    val tuck: Float get() = limb[1]
    val splay: Float get() = limb[2]
    /** How far the body is curled up, 0 to 1. */
    var curled = 0f; private set
    /** True while the form differs from the drawing. */
    var active = false; private set

    init { reset() }

    fun reset() {
        slope.fill(0f); slopeVel.fill(0f); heading.fill(0f); headingVel.fill(0f)
        limb.fill(0f); limbVel.fill(0f)
        last = Posture.DRAWN; curled = 0f; active = false
        lay()
    }

    /** [peer] lowers the front on top of whatever form it has, for a body that stands over the person. */
    fun update(dt: Float, posture: Posture, amount: Float, altitude: Float, peer: Float = 0f) {
        if (dt <= 0f) return
        val step = dt.coerceAtMost(0.05f)
        val a = amount.coerceIn(0f, 1f)
        aim(posture, a)
        if (peer > 0f) for (i in 0 until PIECES) wantSlope[i] -= PEER * peer * smooth(((i + 0.5f) / PIECES - 0.45f) / 0.35f)
        if (posture != last) {
            last = posture
            // Gathering: a little the other way before it rises.
            for (i in 0 until PIECES) {
                slopeVel[i] -= GATHER * (wantSlope[i] - slope[i])
                headingVel[i] -= GATHER * 0.5f * (wantHeading[i] - heading[i])
            }
        }
        var most = 0f
        for (i in 0 until PIECES) {
            // The head leads and the rest follows.
            val behind = 1f - (i + 0.5f) / PIECES
            val w = QUICK / (1f + 1.8f * behind)
            slopeVel[i] += (w * w * (wantSlope[i] - slope[i]) - 2f * DAMP * w * slopeVel[i]) * step
            headingVel[i] += (w * w * (wantHeading[i] - heading[i]) - 2f * DAMP * w * headingVel[i]) * step
            slope[i] += slopeVel[i] * step
            heading[i] += headingVel[i] * step
            most = maxOf(most, abs(slope[i]), abs(heading[i]))
        }
        val open = when (posture) {
            Posture.SPREAD -> a
            Posture.REAR -> 0.6f * a
            Posture.STRETCH -> -0.4f * a
            Posture.COIL, Posture.FLAT -> -0.8f * a
            Posture.DRAWN -> 0f
        }
        for (k in 0..2) {
            val want = when (k) {
                0 -> open
                1 -> (altitude / 0.5f).coerceIn(0f, 1f)
                else -> if (posture == Posture.FLAT) a else 0f
            }
            limbVel[k] += (LIMB * LIMB * (want - limb[k]) - 2f * DAMP * LIMB * limbVel[k]) * step
            limb[k] += limbVel[k] * step
            most = maxOf(most, abs(limb[k]))
        }
        curled += ((if (posture == Posture.COIL) a else 0f) - curled) * (step * 2f).coerceAtMost(1f)
        active = peer > 0f || most > SETTLED || posture != Posture.DRAWN && a > 0f
        lay()
    }

    /** The slope and heading of every piece in the wanted form. */
    private fun aim(posture: Posture, a: Float) {
        for (i in 0 until PIECES) {
            val s = (i + 0.5f) / PIECES
            val fore = smooth((s - 0.4f) / 0.35f)
            val aft = smooth((0.4f - s) / 0.35f)
            var up = 0f
            var side = 0f
            when (posture) {
                Posture.REAR -> up = 0.95f * fore
                Posture.SPREAD -> up = 0.35f * fore - 0.4f * aft
                Posture.STRETCH -> up = -0.22f * fore - 0.1f * aft
                Posture.FLAT -> up = -0.35f * fore
                Posture.COIL -> {
                    side = (1.1f + 1.9f * long) * (s - ANCHOR.toFloat() / PIECES)
                    up = 0.22f * smooth((s - 0.75f) / 0.25f)
                }
                Posture.DRAWN -> Unit
            }
            wantSlope[i] = up * a
            wantHeading[i] = side * a
        }
    }

    /** Puts the joints from the slopes and headings, keeping every piece at its length. */
    private fun lay() {
        // How far an end may sink before it meets the ground.
        val room = asin(((axisY - groundY) * 0.7f / ((maxX - minX) * 0.5f).coerceAtLeast(0.05f)).coerceIn(0f, 0.9f))
        for (i in 0 until PIECES) {
            up[i] = if (i >= ANCHOR) slope[i].coerceIn(-room, MAX_SLOPE) else slope[i].coerceIn(-MAX_SLOPE, room)
            side[i] = heading[i]
        }
        if (legless) for (i in 0 until FRONT) up[i] = 0f
        ease(up, mostSlopeStep)
        if (legless) for (i in 0 until FRONT) up[i] = 0f
        ease(side, mostHeadingStep)
        for (i in 0 until PIECES) {
            // Turn about the body's side by the slope, then about the upright by the heading.
            val cz = cos(front * up[i] * 0.5f); val sz = sin(front * up[i] * 0.5f)
            val cy = cos(side[i] * 0.5f); val sy = sin(side[i] * 0.5f)
            val o = i * 4
            segTurn[o] = cy * cz; segTurn[o + 1] = sy * sz; segTurn[o + 2] = sy * cz; segTurn[o + 3] = cy * sz
        }
        joints[ANCHOR * 3] = rest[ANCHOR]; joints[ANCHOR * 3 + 1] = axisY; joints[ANCHOR * 3 + 2] = 0f
        for (i in ANCHOR until PIECES) put(i, i, i + 1, 1f)
        for (i in ANCHOR - 1 downTo 0) put(i, i + 1, i, -1f)
        for (j in 0 until JOINTS) {
            val a = maxOf(0, j - 1) * 4; val b = minOf(PIECES - 1, j) * 4
            val sgn = if (segTurn[a] * segTurn[b] + segTurn[a + 1] * segTurn[b + 1] + segTurn[a + 2] * segTurn[b + 2] + segTurn[a + 3] * segTurn[b + 3] < 0f) -1f else 1f
            var w = segTurn[a] + segTurn[b] * sgn; var x = segTurn[a + 1] + segTurn[b + 1] * sgn
            var y = segTurn[a + 2] + segTurn[b + 2] * sgn; var z = segTurn[a + 3] + segTurn[b + 3] * sgn
            val n = sqrt(w * w + x * x + y * y + z * z).coerceAtLeast(1e-6f)
            w /= n; x /= n; y /= n; z /= n
            turns[j * 4] = w; turns[j * 4 + 1] = x; turns[j * 4 + 2] = y; turns[j * 4 + 3] = z
        }
    }

    /** Keeps each piece within [most] of its neighbour, going out from the anchor to both ends. */
    private fun ease(angles: FloatArray, most: Float) {
        for (i in ANCHOR + 1 until PIECES) angles[i] = angles[i].coerceIn(angles[i - 1] - most, angles[i - 1] + most)
        for (i in ANCHOR - 1 downTo 0) angles[i] = angles[i].coerceIn(angles[i + 1] - most, angles[i + 1] + most)
    }

    private fun put(seg: Int, from: Int, to: Int, dir: Float) {
        val o = seg * 4
        val w = segTurn[o]; val x = segTurn[o + 1]; val y = segTurn[o + 2]; val z = segTurn[o + 3]
        // The rest piece lies along x.
        val v = front * piece * dir
        joints[to * 3] = joints[from * 3] + v * (1f - 2f * (y * y + z * z))
        joints[to * 3 + 1] = joints[from * 3 + 1] + v * 2f * (x * y + w * z)
        joints[to * 3 + 2] = joints[from * 3 + 2] + v * 2f * (x * z - w * y)
    }

    fun bind(positions: FloatArray): Binding {
        val n = positions.size / 3
        val segment = IntArray(n)
        val along = FloatArray(n)
        for (v in 0 until n) {
            val u = ((positions[v * 3] - rest[0]) * front / piece).coerceIn(0f, PIECES.toFloat())
            segment[v] = u.toInt().coerceAtMost(PIECES - 1)
            along[v] = u - segment[v]
        }
        return Binding(segment, along)
    }

    fun apply(binding: Binding, positions: FloatArray) {
        for (v in binding.segment.indices) {
            val o = v * 3
            val x = positions[o]; val y = positions[o + 1]; val z = positions[o + 2]
            val t = binding.along[v]
            var sx = 0f; var sy = 0f; var sz = 0f
            for (end in 0..1) {
                val j = binding.segment[v] + end
                val share = if (end == 0) 1f - t else t
                val vx = x - rest[j]; val vy = y - axisY
                val q = j * 4
                val w = turns[q]; val qx = turns[q + 1]; val qy = turns[q + 2]; val qz = turns[q + 3]
                val cx = qy * z - qz * vy + w * vx
                val cy = qz * vx - qx * z + w * vy
                val cz = qx * vy - qy * vx + w * z
                sx += share * (joints[j * 3] + vx + 2f * (qy * cz - qz * cy))
                sy += share * (joints[j * 3 + 1] + vy + 2f * (qz * cx - qx * cz))
                sz += share * (joints[j * 3 + 2] + z + 2f * (qx * cy - qy * cx))
            }
            positions[o] = sx; positions[o + 1] = maxOf(sy, minOf(y, groundY)); positions[o + 2] = sz
        }
    }

    companion object {
        const val PIECES = 8
        const val JOINTS = PIECES + 1
        private const val ANCHOR = 3
        /** The first of the pieces that a legless body raises. */
        private const val FRONT = 5
        private const val QUICK = 3.6f
        private const val DAMP = 0.85f
        private const val LIMB = 4.2f
        private const val GATHER = 0.35f
        private const val MAX_SLOPE = 1.2f
        private const val SETTLED = 0.004f
        private const val PEER = 0.7f
        /** The skin farthest from the axis stretches by about this share at most: the 1.6 times it may be drawn out. */
        private const val FOLD = 0.6f

        private fun smooth(v: Float): Float {
            val t = v.coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        fun create(design: FormDesign, front: Float, groundY: Float, long: Boolean): BodyForm? =
            createCanonical(design, dev.inkweaver.app.form.BodyFrame(if (front >= 0f) 0f else Math.PI.toFloat()), groundY, long)

        /** Builds in canonical `+x`-front space using [frame] (IW-56). */
        fun createCanonical(design: FormDesign, frame: dev.inkweaver.app.form.BodyFrame, groundY: Float, long: Boolean): BodyForm? {
            var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
            // Only the masses make a body thick: a leg or a feeler may reach far and still bend with it.
            var massLow = Float.MAX_VALUE; var massHigh = -Float.MAX_VALUE
            var wide = 0f; var limbRadius = 0f
            fun mass(y0: Float, y1: Float, side: Float) {
                massLow = minOf(massLow, y0); massHigh = maxOf(massHigh, y1); wide = maxOf(wide, side)
            }
            fun take(x0: Float, x1: Float, y0: Float, y1: Float) {
                minX = minOf(minX, x0); maxX = maxOf(maxX, x1); minY = minOf(minY, y0); maxY = maxOf(maxY, y1)
            }
            for (p in design.parts) {
                val sides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
                when (p) {
                    is Limb -> for (sz in sides) for (i in p.nodes.indices step 4) {
                        val r = p.nodes[i + 3]
                        val cx = frame.toCanonX(p.nodes[i], p.nodes[i + 2] * sz)
                        take(cx - r, cx + r, p.nodes[i + 1] - r, p.nodes[i + 1] + r)
                        limbRadius = maxOf(limbRadius, r)
                    }
                    is Ball -> if (!p.cut) for (sz in sides) {
                        val r = maxOf(p.radii.x, p.radii.z)
                        val cx = frame.toCanonX(p.center.x, p.center.z * sz)
                        take(cx - r, cx + r, p.center.y - p.radii.y, p.center.y + p.radii.y)
                        mass(p.center.y - p.radii.y, p.center.y + p.radii.y, abs(frame.toCanonZ(p.center.x, p.center.z * sz)) + r)
                    }
                    is Box -> for (sz in sides) {
                        val r = maxOf(p.half.x, p.half.z)
                        val cx = frame.toCanonX(p.center.x, p.center.z * sz)
                        take(cx - r, cx + r, p.center.y - p.half.y, p.center.y + p.half.y)
                        mass(p.center.y - p.half.y, p.center.y + p.half.y, abs(frame.toCanonZ(p.center.x, p.center.z * sz)) + r)
                    }
                }
            }
            if (maxX - minX < 0.05f) return null
            val ratio = (maxX - minX) / (maxY - minY).coerceAtLeast(0.05f)
            val length = if (long) 1f else ((ratio - 1.5f) / 2f).coerceIn(0f, 1f)
            val axis = (minY + maxY) * 0.5f
            val high = maxOf(limbRadius, massHigh - axis, axis - massLow)
            val legless = !CreatureLife.flies(design) && PartRig.walkingLegs(design).isEmpty()
            return BodyForm(minX, maxX, axis, minOf(groundY, minY), 1f, length, legless, high, maxOf(limbRadius, wide))
        }
    }
}
