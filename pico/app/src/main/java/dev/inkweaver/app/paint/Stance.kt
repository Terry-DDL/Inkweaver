package dev.inkweaver.app.paint

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The form a body takes toward a person (IW-59), laid over any posed skin in canonical `+x`-front space: the front
 * stands higher or lower than the back, the upper body leans, it makes itself wide, and the front of a long body turns
 * in a curve. A long body can also rear its front third and curl its rest toward the side it looks to (IW-62). Every move depends only on the place, smoothly, so nothing can tear and nothing goes into the ground.
 */
internal class Stance private constructor(
    private val back: Float, private val length: Float, private val ground: Float, private val height: Float, halfWidth: Float,
    /** Without legs the rear stays on the ground: what tips or rears moves the front third only. */
    private val legless: Boolean,
) {
    /** A short high body tips less, a wide one curves less: the skin is never strained by more than it can take. */
    private val tipShare = (TIP_ROOM * length / height.coerceAtLeast(0.05f)).coerceAtMost(1f)
    private val mostTurn = (CURVE_ROOM * length / halfWidth.coerceAtLeast(0.05f)).coerceAtMost(MAX_TURN)
    private val mostRise = minOf(RISE_OF_LENGTH * length, RISE_OF_HEIGHT * height)
    private val mostCurl = (CURL_ROOM * length / halfWidth.coerceAtLeast(0.05f)).coerceAtMost(MAX_CURL)
    private var rise = 0f
    private var curl = 0f
    private var tip = 0f
    private var lean = 0f
    private var spread = 0f
    /** The turn of the front, in radians of `atan2(z, x)`. */
    var turn = 0f; private set
    private var beat = 0f
    private var stretch = 0f
    private var closed = 0f

    val active: Boolean get() = abs(tip) + abs(lean) + abs(spread) + abs(turn) + abs(rise) + abs(curl) + abs(beat) + abs(stretch) + abs(closed) > 0.002f

    /**
     * The strokes of a body that does not wind (IW-194): [tail] lifts and lowers its rear third, as a whale's fluke
     * goes; [along] draws it out and gathers it, as what creeps without legs does. Each -1 to 1. [close] draws it in all
     * round, as a bell that pulses (IW-196), 0 to 1.
     */
    fun stroke(tail: Float, along: Float, close: Float = 0f) {
        closed = close * CLOSES
        beat = tail * BEAT * length
        stretch = along * STRETCH
    }

    fun reset() {
        tip = 0f; lean = 0f; spread = 0f; turn = 0f; rise = 0f; curl = 0f; beat = 0f; stretch = 0f; closed = 0f
    }

    fun update(dt: Float, tip: Float, lean: Float, spread: Float, turn: Float, rise: Float = 0f, curl: Float = 0f) {
        this.tip = tip * tipShare; this.lean = lean; this.spread = spread
        // Both come slowly; the curl goes over to the other side with the turn, never in a jump.
        val step = dt.coerceIn(0f, 0.05f)
        this.rise += (rise * mostRise - this.rise).coerceIn(-RISE_SPEED * step, RISE_SPEED * step)
        val bent = (this.turn / CURL_SIDE).coerceIn(-1f, 1f) * curl * mostCurl
        val swing = CURL_SPEED / length.coerceAtLeast(1f) * step
        this.curl += (bent - this.curl).coerceIn(-swing, swing)
        // The front end never sweeps faster than this.
        val most = TURN_SPEED / length.coerceAtLeast(1f) * dt.coerceIn(0f, 0.05f)
        this.turn += (eased(turn).coerceIn(-mostTurn, mostTurn) - this.turn).coerceIn(-most, most)
    }

    /** The face need not be dead on them: a few degrees less curve strains the skin much less. */
    private fun eased(want: Float) = want - want.coerceIn(-SHORT, SHORT)

    fun apply(positions: FloatArray) {
        var i = 0
        while (i < positions.size) {
            move(positions[i], positions[i + 1], positions[i + 2], positions, i)
            i += 3
        }
    }

    private val at = FloatArray(12)
    private val axes = FloatArray(9)

    /**
     * Moves details rigidly: each piece goes where its patch of the still unbent [skin] goes and turns with it, so it
     * keeps its shape and its distance to the skin.
     */
    fun carry(positions: FloatArray, skin: FloatArray, pieceOf: IntArray, anchors: List<PartRig.DetailAnchor>) {
        val frames = FloatArray(anchors.size * 15)
        for ((n, anchor) in anchors.withIndex()) {
            val s = anchor.skinVertex * 3
            val x = skin[s]; val y = skin[s + 1]; val z = skin[s + 2]
            move(x, y, z, at, 0)
            move(x + STEP, y, z, at, 3)
            move(x, y + STEP, z, at, 6)
            for (k in 0 until 3) { axes[k] = at[3 + k] - at[k]; axes[3 + k] = at[6 + k] - at[k] }
            unit(0)
            val along = axes[0] * axes[3] + axes[1] * axes[4] + axes[2] * axes[5]
            for (k in 0 until 3) axes[3 + k] -= along * axes[k]
            unit(3)
            axes[6] = axes[1] * axes[5] - axes[2] * axes[4]
            axes[7] = axes[2] * axes[3] - axes[0] * axes[5]
            axes[8] = axes[0] * axes[4] - axes[1] * axes[3]
            val o = n * 15
            frames[o] = x; frames[o + 1] = y; frames[o + 2] = z
            at.copyInto(frames, o + 3, 0, 3)
            axes.copyInto(frames, o + 6)
        }
        var i = 0
        while (i < positions.size) {
            val o = pieceOf[i / 3] * 15
            val x = positions[i] - frames[o]; val y = positions[i + 1] - frames[o + 1]; val z = positions[i + 2] - frames[o + 2]
            for (k in 0 until 3) positions[i + k] = frames[o + 3 + k] + frames[o + 6 + k] * x + frames[o + 9 + k] * y + frames[o + 12 + k] * z
            i += 3
        }
    }

    private fun unit(o: Int) {
        val l = sqrt(axes[o] * axes[o] + axes[o + 1] * axes[o + 1] + axes[o + 2] * axes[o + 2]).coerceAtLeast(1e-6f)
        for (k in 0 until 3) axes[o + k] /= l
    }

    /** Where the form takes one place. */
    private fun move(px: Float, py: Float, pz: Float, out: FloatArray, o: Int) {
        val u = (px - back) / length
        val up = (py - ground).coerceAtLeast(0f)
        var x = px + lean * up
        val front = smooth((u - FRONT_FROM) / (1f - FRONT_FROM))
        var y = py + up * tip * if (legless) front else 2f * smooth(u) - 1f
        var z = pz * (1f + spread)
        if (stretch != 0f) {
            // Longer it is flatter, gathered it is higher: it keeps its bulk, and what lies on the ground stays there.
            x += stretch * (px - back - length * PIVOT)
            y -= up * stretch * GATHERS
        }
        if (closed != 0f) {
            x -= closed * (px - back - length * PIVOT)
            z -= closed * pz
        }
        if (beat != 0f) {
            val aft = ((TAIL - u) / TAIL).coerceAtLeast(0f)
            y += beat * aft * aft
        }
        // The front third comes up like a neck, the head staying level so that the face is seen; feet stay down.
        val w = rise * if (legless) front else smooth((u - RISE_FROM) / (RISE_FULL - RISE_FROM))
        if (w != 0f) {
            y += w * smooth(up / (height * RISE_FEET))
            x -= w * RISE_DRAWS_BACK
        }
        // Evenly along the body: no place bends more than the rest. The curl brings the back end round to the side it looks.
        val v = u.coerceIn(0f, 1f)
        val a = turn * v - curl * (1f - v) * (1f - v)
        if (a != 0f) {
            val pivot = back + length * PIVOT
            val c = cos(a); val s = sin(a)
            val dx = x - pivot
            x = pivot + dx * c - z * s
            z = dx * s + z * c
        }
        out[o] = x; out[o + 1] = y; out[o + 2] = z
    }

    companion object {
        private const val PIVOT = 0.5f
        /** The rear third strokes, its end this far up and down for the length of the body. */
        private const val TAIL = 0.45f
        private const val BEAT = 0.12f
        private const val STRETCH = 0.1f
        private const val GATHERS = 0.6f
        private const val CLOSES = 0.1f
        private const val FRONT_FROM = 0.62f
        private const val STEP = 0.02f
        private const val RISE_FROM = 0.35f
        private const val RISE_FULL = 1f
        private const val RISE_FEET = 1f
        private const val RISE_DRAWS_BACK = 0.25f
        private const val RISE_OF_LENGTH = 0.12f
        private const val RISE_OF_HEIGHT = 0.4f
        private const val MAX_CURL = 0.6f
        private const val CURL_ROOM = 0.06f
        private const val RISE_SPEED = 0.5f
        private const val CURL_SPEED = 1.2f
        /** The curl is whole once the front is turned this far. */
        private const val CURL_SIDE = 0.4f
        private const val SHORT = 0.14f
        private const val MAX_TURN = 1.05f
        private const val TIP_ROOM = 1f
        private const val CURVE_ROOM = 0.33f
        private const val TURN_SPEED = 1.8f

        private fun smooth(v: Float): Float {
            val t = v.coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        fun of(meshes: List<FloatArray>, ground: Float, legless: Boolean): Stance? {
            var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
            var top = ground
            var wide = 0f
            var count = 0
            for (m in meshes) for (i in m.indices step 3) {
                lo = minOf(lo, m[i]); hi = maxOf(hi, m[i])
                top = maxOf(top, m[i + 1])
                wide += abs(m[i + 2]); count++
            }
            // Twice the mean distance from the middle is about the half width of the trunk, whatever sticks far out.
            return if (hi - lo < 0.05f) null else Stance(lo, hi - lo, ground, top - ground, 2f * wide / count, legless)
        }
    }
}
