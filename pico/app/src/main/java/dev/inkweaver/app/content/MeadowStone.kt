package dev.inkweaver.app.content

import dev.inkweaver.app.form.P3
import dev.inkweaver.app.paint.Noise
import dev.inkweaver.app.paint.Painter
import dev.inkweaver.app.touch.Press
import dev.inkweaver.app.touch.cross
import dev.inkweaver.app.touch.dot
import dev.inkweaver.app.touch.minus
import dev.inkweaver.app.touch.plus
import dev.inkweaver.app.touch.times
import dev.inkweaver.app.touch.unit
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/*
 * The floating stone (IW-252, IW-317): what it looks like, where it is, and what is done with the brush on it. Metres;
 * the stone's own frame has the middle of its top at the origin, x to the person's right and z towards them.
 */

/** A small painted mesh: x, y, z and linear r, g, b, a per vertex. */
internal class StoneMesh(val positions: FloatArray, val colors: FloatArray, val indices: IntArray) {
    val triangles get() = indices.size / 3
}

/** What lies round the stone, and so what grows on it. */
internal enum class StoneLand { MEADOW, SAND, SEABED }

internal object StoneShapes {
    /** The flat top's half width and half depth, and how deep the rock goes under it, in the stone's own metres. */
    const val HALF_WIDE_M = 0.27f
    const val HALF_DEEP_M = 0.2f
    const val DEPTH_M = 0.34f
    /** The whole stone with what is on it is shown this much of its own size. */
    const val SIZE = 0.62f
    /** The pot, the seal and the scroll on it are this much larger than their meshes. */
    const val THINGS = 1.35f
    const val POT_HIGH_M = 0.11f
    private const val TAU = (2 * PI).toFloat()
    /** Height and width, as a share of the top's, from the rim down to the point. */
    private val UNDER = listOf(0f to 1f, -0.035f to 1.03f, -0.09f to 0.8f, -0.17f to 0.56f, -0.25f to 0.3f, -DEPTH_M to 0.02f)
    private const val SIDES = 28
    private const val BLADES = 110
    private val MIST = listOf(floatArrayOf(-0.16f, -0.2f, 0.14f, 0.24f), floatArrayOf(0.14f, -0.28f, 0.1f, 0.27f), floatArrayOf(0.02f, -0.36f, 0.05f, 0.2f))

    private class Build {
        val points = ArrayList<Float>()
        val colors = ArrayList<Float>()
        val faces = ArrayList<Int>()
        val count get() = points.size / 3
        fun point(x: Float, y: Float, z: Float, c: FloatArray, shade: Float = 1f, alpha: Float = 1f): Int {
            points.add(x); points.add(y); points.add(z)
            for (i in 0..2) colors.add(Painter.linear((c[i] * shade).coerceIn(0f, 1f)))
            colors.add(alpha)
            return count - 1
        }
        fun face(a: Int, b: Int, c: Int) { faces.add(a); faces.add(b); faces.add(c) }
        fun mesh() = StoneMesh(points.toFloatArray(), colors.toFloatArray(), faces.toIntArray())
    }

    private operator fun FloatArray.component4() = this[3]

    private fun mix(a: FloatArray, b: FloatArray, k: Float) = FloatArray(3) { Painter.mix(a[it], b[it], k.coerceIn(0f, 1f)) }

    /** How bright a face that looks along [n] is under [light]. */
    private fun lit(n: P3, light: FloatArray) = 0.7f + 0.42f * (n.x * light[0] + n.y * light[1] + n.z * light[2]).coerceAtLeast(0f) + 0.1f * n.y

    /** A ring of [sides] points, [rows] of them from the foot up; the last row closes at the middle. */
    private fun Build.turned(sides: Int, rows: List<Pair<Float, Float>>, at: (Float, Float, Float) -> P3, colour: (P3, P3, Int) -> Pair<FloatArray, Float>) {
        val places = rows.map { (y, r) -> List(sides) { at(TAU * it / sides, y, r) } }
        val base = count
        for ((row, ring) in places.withIndex()) for ((i, p) in ring.withIndex()) {
            val along = ring[(i + 1) % sides] - ring[(i + sides - 1) % sides]
            val up = places[minOf(row + 1, rows.lastIndex)][i] - places[maxOf(row - 1, 0)][i]
            val n = up.cross(along).unit() ?: P3(0f, 1f, 0f)
            val (c, shade) = colour(p, n, row)
            point(p.x, p.y, p.z, c, shade)
        }
        for (row in 0 until rows.lastIndex) for (i in 0 until sides) {
            val a = base + row * sides + i; val b = base + row * sides + (i + 1) % sides
            face(a, b + sides, a + sides); face(a, b, b + sides)
        }
    }

    /**
     * The small floating rock: grass on its flat top, which lies at height 0, rock that narrows to a point under it,
     * and tufts that stand and hang round the rim.
     */
    fun stone(land: StoneLand, light: FloatArray = Painter.LIGHT): StoneMesh {
        val b = Build()
        val rock = Painter.rgb(if (land == StoneLand.SAND) 0x8d7457 else if (land == StoneLand.SEABED) 0x3f6670 else 0x55697a)
        val deep = Painter.rgb(if (land == StoneLand.SAND) 0x4d3d2c else 0x24303f)
        val low = Painter.rgb(if (land == StoneLand.SAND) 0xb39a5c else if (land == StoneLand.SEABED) 0x2c6a58 else 0x4d8a2c)
        val tip = Painter.rgb(if (land == StoneLand.SAND) 0xe2cd8a else if (land == StoneLand.SEABED) 0x74b08a else 0xa9d34f)

        fun rim(a: Float) = 0.93f + 0.16f * Noise.value(cos(a) * 3f + 7f, 0.3f, sin(a) * 3f)
        val rings = UNDER.mapIndexed { row, (y, r) ->
            List(SIDES) {
                val a = TAU * it / SIDES
                val rough = if (row == 0) 1f else 0.68f + 0.64f * Noise.value(cos(a) * 3.5f, row * 2.3f, sin(a) * 3.5f)
                val wide = r * rim(a) * rough
                val high = if (row == 0) y else y * (0.85f + 0.3f * Noise.value(sin(a) * 5f, row * 1.7f, cos(a) * 5f))
                P3(cos(a) * wide * HALF_WIDE_M, high, -sin(a) * wide * HALF_DEEP_M)
            }
        }
        // Every face of the rock has its own colour, so that its edges are sharp.
        fun facet(p: P3, q: P3, r: P3) {
            val n = (q - p).cross(r - p).unit() ?: P3(0f, -1f, 0f)
            val m = (p + q + r) * (1f / 3f)
            val colour = mix(rock, deep, -m.y / DEPTH_M + 0.7f * (Noise.value(m.x * 19f, m.y * 23f, m.z * 19f) - 0.5f))
            val shade = lit(n, light)
            b.face(b.point(p.x, p.y, p.z, colour, shade), b.point(q.x, q.y, q.z, colour, shade), b.point(r.x, r.y, r.z, colour, shade))
        }
        for (row in 0 until rings.lastIndex) for (i in 0 until SIDES) {
            val j = (i + 1) % SIDES
            facet(rings[row][i], rings[row + 1][i], rings[row + 1][j])
            facet(rings[row][i], rings[row + 1][j], rings[row][j])
        }
        // The top, brighter in its middle.
        val middle = b.point(0f, 0f, 0f, mix(low, tip, 0.55f))
        val edge = rings[0].mapIndexed { i, p -> b.point(p.x, p.y, p.z, mix(low, tip, 0.4f * Noise.value(i * 0.9f, 0f, 2f))) }
        for (i in 0 until SIDES) b.face(middle, edge[i], edge[(i + 1) % SIDES])

        for (i in 0 until BLADES) {
            fun dice(k: Int) = Noise.value(i * 7.31f + k * 3.17f, k * 1.93f, i * 0.57f)
            val a = TAU * (i + dice(1)) / BLADES
            val out = P3(cos(a), 0f, -sin(a))
            val wide = rim(a) * (0.93f + 0.07f * dice(2))
            val foot = P3(cos(a) * wide * HALF_WIDE_M, -0.004f, -sin(a) * wide * HALF_DEEP_M)
            // Every third one hangs over the edge; in front they are short and hide nothing.
            val hangs = i % 3 == 0
            val high = if (hangs) -(0.04f + 0.07f * dice(3)) else (0.02f + 0.05f * dice(3)) * (if (out.z > 0.4f) 0.45f else 1f)
            val side = P3(-out.z, 0f, out.x) * (0.006f + 0.005f * dice(4))
            val end = foot + out * (0.012f + 0.03f * dice(5)) + P3(0f, high, 0f)
            val at = listOf(foot - side, foot + side, end).mapIndexed { n, p -> b.point(p.x, p.y, p.z, if (n < 2) low else tip) }
            b.face(at[0], at[1], at[2]); b.face(at[0], at[2], at[1])
        }
        return b.mesh()
    }

    /** A little mist under the rock: soft flat clouds that are nothing at their rims. */
    fun mist(): StoneMesh {
        val b = Build()
        val white = Painter.rgb(0xf4f7fa)
        val sides = 20
        for (cloud in MIST) {
            val (x, y, z, wide) = cloud
            val middle = b.point(x, y, z, white, alpha = 0.5f)
            val rim = List(sides) { val a = TAU * it / sides; b.point(x + cos(a) * wide, y + sin(a) * wide * 0.28f, z - sin(a) * wide * 0.3f, white, alpha = 0f) }
            for (i in 0 until sides) b.face(middle, rim[i], rim[(i + 1) % sides])
        }
        return b.mesh()
    }

    /** The celadon pot: open, with a dark inside; its foot at the origin. */
    fun pot(light: FloatArray = Painter.LIGHT): StoneMesh {
        val b = Build()
        val glaze = Painter.rgb(0x8fc4ab)
        val inside = Painter.rgb(0x2f5246)
        val rows = listOf(
            0f to 0.001f, 0f to 0.03f, 0.012f to 0.04f, 0.05f to 0.043f, 0.085f to 0.035f, 0.1f to 0.034f,
            POT_HIGH_M to 0.04f, POT_HIGH_M to 0.033f, 0.05f to 0.033f, 0.012f to 0.028f, 0.012f to 0.001f,
        )
        b.turned(16, rows, at = { a, y, r -> P3(cos(a) * r, y, -sin(a) * r) }) { p, n, row ->
            if (row >= 8) inside to 1f else mix(glaze, inside, (0.05f - p.y) * 6f) to lit(n, light) + 0.06f
        }
        return b.mesh()
    }
}

/**
 * The stone floats in the lower right of the view. It goes where the head turns, late and damped, and is never stiff:
 * [step] once a frame with the head, then [x], [y], [z] is the middle of its top and [yawDeg] turns its front to the
 * person.
 */
internal class StoneFloat {
    var x = 0f
        private set
    var y = 0f
        private set
    var z = 0f
        private set
    var yawDeg = 0f
        private set
    private var yaw = 0f
    private var pitch = 0f
    private var yawSpeed = 0f
    private var pitchSpeed = 0f
    private var eye: P3? = null
    private var time = 0f

    fun step(head: HeadView, dtSec: Float) {
        val dt = dtSec.coerceIn(0f, 0.1f)
        time += dt
        // Looking straight up or down the head has no way it looks to: the yaw stays.
        val level = hypot(head.fx, head.fz)
        val wantYaw = if (level > 0.2f) atan2(head.fx, head.fz) else yaw
        val wantPitch = atan2(head.fy, level).coerceIn(-MOST_PITCH, MOST_PITCH)
        val at = P3(head.x, head.y, head.z)
        val was = eye
        if (was == null) {
            yaw = wantYaw
            pitch = wantPitch
            eye = at
        } else {
            val turn = atan2(sin(wantYaw - yaw), cos(wantYaw - yaw))
            // A spring that is damped just enough not to swing.
            val k = 2f / LATE_S
            yawSpeed += (k * k * turn - 2f * k * yawSpeed) * dt
            pitchSpeed += (k * k * (wantPitch - pitch) - 2f * k * pitchSpeed) * dt
            yaw += yawSpeed * dt
            pitch += pitchSpeed * dt
            eye = was + (at - was) * (1f - exp(-dt / WALK_S))
        }
        val from = eye!!
        val ahead = P3(sin(yaw) * cos(pitch), sin(pitch), cos(yaw) * cos(pitch))
        val right = P3(-cos(yaw), 0f, sin(yaw))
        val up = right.cross(ahead)
        val place = from + ahead * AHEAD_M + right * ASIDE_M - up * BELOW_M
        x = place.x
        y = place.y + BOB_M * sin(time * BOB_RATE)
        z = place.z
        yawDeg = atan2(from.x - x, from.z - z) / RAD
    }

    /** [p] of the stone's own frame, in stage metres. */
    fun at(p: P3): P3 {
        val a = yawDeg * RAD
        val s = StoneShapes.SIZE
        return P3(x + (p.x * cos(a) + p.z * sin(a)) * s, y + p.y * s, z + (p.z * cos(a) - p.x * sin(a)) * s)
    }

    companion object {
        private const val RAD = (PI / 180.0).toFloat()
        /** About 1.1 m from the eyes. */
        const val AHEAD_M = 0.95f
        const val ASIDE_M = 0.46f
        const val BELOW_M = 0.38f
        private const val MOST_PITCH = 1.0f
        private const val LATE_S = 0.45f
        private const val WALK_S = 0.15f
        private const val BOB_M = 0.008f
        private const val BOB_RATE = 1.6f
    }
}

/** What the person should do next; only it glows. */
internal enum class Next { RED_SEAL, BRUSH, JADE_SEAL, PAPER }

/** What [nextThing] goes by. */
internal data class Doing(
    val inWorld: Boolean,
    /** The desk's sheet lies open, or the world has arrived. */
    val ready: Boolean,
    val strokes: Int = 0,
    val marked: Boolean = false,
    /** The sheet bears the seal of a visit: it is finished. */
    val finished: Boolean = false,
    /** Since the last stroke ended. */
    val restSec: Float = 0f,
    val brushHeld: Boolean = false,
    val brushUsed: Boolean = false,
    val worldSec: Float = 0f,
    val busy: Boolean = false,
)

internal fun nextThing(d: Doing): Next? = when {
    !d.ready || d.busy -> null
    d.inWorld -> when {
        d.brushUsed -> Next.JADE_SEAL
        d.brushHeld -> null
        d.worldSec < BRUSH_GLOWS_SEC -> Next.BRUSH
        else -> Next.JADE_SEAL
    }
    d.finished -> Next.PAPER
    d.strokes > 0 && !d.marked && d.restSec >= REST_SEC -> Next.RED_SEAL
    else -> null
}

internal const val REST_SEC = 2f
internal const val BRUSH_GLOWS_SEC = 40f

/** What a drag says to the line on the ground. */
internal enum class LineStep { BEGIN, MOVE, END }

/**
 * The brush stands in its pot until it is taken, and stays in the hand until it is given back; only in the hand does a
 * drag draw. Once the brush has left the hand that drag is over for good.
 */
internal class BrushHold(private val line: (LineStep, P3?) -> Unit) {
    var held = false
        private set
    /** A drag has the brush, whether or not it has found ground yet. */
    var dragged = false
        private set
    /** That drag has begun a line. */
    var drawing = false
        private set
    /** Where the line last was. */
    var tip: P3? = null
        private set

    /** A tap on the pot: the brush comes out, or goes back. */
    fun tapPot() {
        if (dragged) return
        if (held) drop() else held = true
    }

    /** Out of the hand without a word to the line: what is unfinished is nobody's way. */
    fun drop() {
        dragged = false
        drawing = false
        held = false
        tip = null
    }

    /** A drag goes down, over the ground [at] or over none. */
    fun press(at: P3?) {
        if (!held || dragged) return
        dragged = true
        drag(at)
    }

    /** The line begins at the first place that answers. A move of a drag that does not have the brush says nothing. */
    fun drag(at: P3?) {
        if (!dragged || at == null) return
        tip = at
        val step = if (drawing) LineStep.MOVE else LineStep.BEGIN
        drawing = true
        line(step, at)
    }

    fun release() {
        if (!dragged) return
        dragged = false
        if (!drawing) return
        drawing = false
        line(LineStep.END, tip)
    }
}

/**
 * The jade seal is taken while the brush is out: the brush goes back first, then the seal can be crushed. True when it
 * was sent back now.
 */
internal fun brushBackFirst(sealTaken: Boolean, brush: BrushHold): Boolean {
    if (!sealTaken || !brush.held) return false
    brush.tapPot()
    return !brush.held
}

/**
 * Lets go of everything that is held, without acting on any of it: the line, the brush, the jade seal, the pads and the
 * press. A broken seal stays broken.
 */
internal fun letGoOfHolds(brush: BrushHold, crush: SealCrush, padHeld: BooleanArray, press: Press, seals: List<SealPress>) {
    brush.drop()
    if (crush.burst < 0f) crush.mend()
    padHeld.fill(false)
    press.up()
    seals.forEach { it.pointed = false }
}

/**
 * Where [p] is seen on a flat pad at [middle] that faces [eyes]: metres to the right of its middle and up, along the line
 * of sight. Null when the pad is seen edge on.
 */
internal fun onPad(p: P3, middle: P3, eyes: P3): Pair<Float, Float>? {
    val n = (eyes - middle).unit() ?: return null
    val right = P3(n.z, 0f, -n.x).unit() ?: return null
    val up = n.cross(right)
    val ray = p - eyes
    val towards = ray.dot(n)
    if (towards >= -1e-3f) return null
    val d = eyes + ray * ((middle - eyes).dot(n) / towards) - middle
    return d.dot(right) to d.dot(up)
}
