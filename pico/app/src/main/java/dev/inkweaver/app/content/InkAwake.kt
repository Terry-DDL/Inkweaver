package dev.inkweaver.app.content

import android.graphics.Bitmap
import android.util.Log
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.PrimitiveType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.WorldTextures
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/** A stroke of the drawing in the sheet's metres from the sheet's middle (+x right, +y up), with its half width. */
internal class AwakeStroke(val x: FloatArray, val y: FloatArray, val r: FloatArray)

/** How far the way in and back has come, for the drawing that is awake. */
internal data class AwakeTime(
    val waySec: Float,
    /** Seconds since the world began to show; zero while the answer is awaited. */
    val revealSec: Float = 0f,
    /** Seconds since the seal was crushed; below zero on any other way. */
    val returnSec: Float = -1f,
    /** Goes to nothing on the short way back. */
    val returnFade: Float = 1f,
    val returning: Boolean = false,
)

/**
 * The drawing while the answer is awaited (IW-529): the person's own line fills with ink along the way it was drawn and
 * swims a few millimetres in the plane of its sheet, and three threads run out of it sideways and settle as far hills.
 * Times are seconds after the seal. Pure Kotlin; [InkAwakeSheet] shows it.
 */
internal object InkAwake {
    /** Until here the way in is as it was before; then this takes the drawing over. */
    const val FROM = 6.6f
    private const val TAKEN = 7.2f
    const val GLIDE_FROM = 6.8f
    const val GLIDE_TO = 14f
    const val NEARER = 1.4f
    /** Where the middle of the drawing comes to lie, under the middle of the sheet. */
    const val AIM_Y = -0.02f
    private const val FILL_FROM = 7f
    private const val FILL_SECONDS = 5f
    val BORN = floatArrayOf(11.8f, 15f, 18.4f)
    private const val RUN_SECONDS = 8.6f
    /** A thread ends this far beside the middle of the sheet. */
    const val FAR_END = 1.25f
    const val SWIM = 0.003f

    /** How much of the drawing this shows instead of the lines that float before it. */
    fun share(time: AwakeTime): Float =
        // A world that began to show before this took over leaves the way as it was.
        if (time.waySec - time.revealSec < FROM) 0f else smooth(FROM, TAKEN, time.waySec)

    /** How far the drawing has gone home to its place on the sheet. */
    fun home(time: AwakeTime): Float = when {
        time.returnSec >= 0f -> smooth(0f, 0.7f, time.returnSec)
        time.returning -> PaperProxyOverlay.settled(time.returnFade)
        else -> 0f
    }

    private fun backLeft(time: AwakeTime): Float = when {
        time.returnSec >= 0f -> 1f - smooth(0.3f, 0.9f, time.returnSec)
        time.returning -> time.returnFade
        else -> 1f
    }

    /** What is seen of the line, and of the threads, which go first when the world opens. */
    fun lineShown(time: AwakeTime): Float = share(time) * backLeft(time) * (1f - smooth(0.3f, 2.2f, time.revealSec))
    fun threadShown(time: AwakeTime): Float = share(time) * backLeft(time) * (1f - smooth(0.7f, 2.2f, time.revealSec))

    /** The colour the far parts take when the answer is there. */
    fun breath(time: AwakeTime): Float = smooth(0f, 0.8f, time.revealSec)

    /** How large the drawing is, [homeShare] of the way back to the sheet. */
    fun size(s: Float, homeShare: Float): Float {
        val k = smooth(GLIDE_FROM, GLIDE_TO, s)
        val floating = 1f + HeartLines.grown(still(s), 0f)
        return mix(mix(floating, NEARER, k), 1f, homeShare)
    }

    /** Where the drawing's middle lies, [middle] being its place on the sheet. */
    fun middle(middleX: Float, middleY: Float, s: Float, homeShare: Float): Pair<Float, Float> {
        val k = smooth(GLIDE_FROM, GLIDE_TO, s)
        val floating = middleY + HeartLines.risen(still(s), 0f)
        return mix(mix(middleX, 0f, k), middleX, homeShare) to mix(mix(floating, AIM_Y, k), middleY, homeShare)
    }

    /** The floating lines' own breathing dies away while this takes them over: then the drawing lies still. */
    private fun still(s: Float): Float {
        // The clock of the breathing runs slower and slower from [STILL_FROM] on, and stands at [STILL_TO].
        if (s <= STILL_FROM) return s
        val p = ((s - STILL_FROM) / (STILL_TO - STILL_FROM)).coerceAtMost(1f)
        return STILL_FROM + (STILL_TO - STILL_FROM) * (p - p * p * 0.5f)
    }

    private const val STILL_FROM = 7.4f
    private const val STILL_TO = 9.5f

    /** The currents in the sheet's own water: they move ink a few millimetres and never the drawing as a whole. */
    fun swimX(x: Float, y: Float, s: Float): Float = SWIM * smooth(9f, 15f, s) *
        (0.62f * sin(41f * y + 17f * x) * sin(0.62f * s) + 0.5f * sin(57f * x - 33f * y + 1.7f) * sin(0.93f * s + 0.4f))

    fun swimY(x: Float, y: Float, s: Float): Float = SWIM * smooth(9f, 15f, s) *
        (0.62f * sin(37f * x - 19f * y + 0.8f) * cos(0.55f * s) + 0.5f * sin(29f * x + 61f * y + 2.6f) * cos(0.84f * s + 1.5f))

    /** How full of ink the line is at [along] metres of the [whole] way it was drawn. */
    fun filled(along: Float, whole: Float, s: Float): Float =
        smooth(0f, 0.1f, (s - FILL_FROM) / FILL_SECONDS * (whole + 0.1f) - along)

    /** How far thread [i] has run, 0 to 1. */
    fun run(i: Int, s: Float): Float {
        val p = ((s - BORN[i]) / RUN_SECONDS).coerceIn(0f, 1f)
        return 1f - (1f - p) * (1f - p)
    }

    /** A point of the line that a thread runs out of. */
    class Source(val stroke: Int, val point: Int, val side: Float)

    /**
     * Where the threads begin: an outermost point of the line high on the right, one at middle height on the left and
     * one low on the right. Found by position alone, so whatever is drawn has them.
     */
    fun sources(strokes: List<AwakeStroke>): List<Source> {
        var low = Float.MAX_VALUE; var high = -Float.MAX_VALUE
        for (stroke in strokes) for (v in stroke.y) { low = minOf(low, v); high = maxOf(high, v) }
        if (low > high) return emptyList()
        return List(3) { i ->
            val side = if (i == 1) -1f else 1f
            val wanted = low + (high - low) * floatArrayOf(5f / 6f, 0.5f, 1f / 6f)[i]
            var best: Source? = null
            var most = -Float.MAX_VALUE
            for ((s, stroke) in strokes.withIndex()) for (p in stroke.x.indices) {
                val score = side * stroke.x[p] - 1.5f * abs(stroke.y[p] - wanted)
                if (score > most) { most = score; best = Source(s, p, side) }
            }
            best!!
        }
    }

    fun mix(a: Float, b: Float, k: Float): Float = a + (b - a) * k

    fun smooth(from: Float, to: Float, x: Float): Float {
        val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}

/** One mesh's points, rewritten in place in each frame. */
internal class AwakeBuffer(val vertices: Int, val indices: IntArray) {
    val positions = FloatArray(vertices * 3)
    val uvs = FloatArray(vertices * 2)
    val colors = FloatArray(vertices * 4)
    val triangles: Int get() = indices.size / 3

    fun put(i: Int, x: Float, y: Float, u: Float, v: Float, rgb: FloatArray, alpha: Float) {
        positions[i * 3] = x; positions[i * 3 + 1] = y; positions[i * 3 + 2] = 0f
        uvs[i * 2] = u; uvs[i * 2 + 1] = v
        colors[i * 4] = rgb[0]; colors[i * 4 + 1] = rgb[1]; colors[i * 4 + 2] = rgb[2]; colors[i * 4 + 3] = alpha
    }
}

/**
 * The line and the three threads of one drawing as triangles, in metres from the middle of the sheet. Every point has
 * z zero: the ink never leaves the plane.
 */
internal class AwakeShape(drawing: List<AwakeStroke>) {
    /** The strokes cut into even short pieces, so many that the line keeps within its share of the triangles. */
    val strokes: List<AwakeStroke>
    private val alongStart: FloatArray
    private val whole: Float
    private val midX: Float
    private val midY: Float
    val sources: List<InkAwake.Source>
    val line: AwakeBuffer
    val threads: AwakeBuffer

    init {
        val given = drawing.filter { it.x.isNotEmpty() }.take(MOST_STROKES)
        val length = given.sumOf { lengthOf(it).toDouble() }.toFloat()
        val step = maxOf(SEGMENT, length / (MOST_SEGMENTS - given.size).coerceAtLeast(1))
        strokes = given.map { cut(it, step) }
        alongStart = FloatArray(strokes.size)
        var run = 0f
        for ((i, s) in strokes.withIndex()) { alongStart[i] = run; run += lengthOf(s) }
        whole = run
        var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (s in strokes) for (i in s.x.indices) {
            x0 = minOf(x0, s.x[i]); x1 = maxOf(x1, s.x[i]); y0 = minOf(y0, s.y[i]); y1 = maxOf(y1, s.y[i])
        }
        midX = if (strokes.isEmpty()) 0f else (x0 + x1) * 0.5f
        midY = if (strokes.isEmpty()) 0f else (y0 + y1) * 0.5f
        sources = InkAwake.sources(strokes)
        line = lineBuffer()
        threads = threadBuffer(sources.size)
    }

    /** A stroke of n points is n-1 pieces and a round end at each side; a single point is a round drop. */
    private fun lineBuffer(): AwakeBuffer {
        var vertices = 0
        val indices = ArrayList<Int>()
        for (s in strokes) {
            val n = s.x.size
            if (n == 1) {
                for (k in 0 until DROP) { indices += vertices; indices += vertices + 1 + k; indices += vertices + 1 + (k + 1) % DROP }
                vertices += DROP + 1
                continue
            }
            // Two points on each side of each place, and one more place beyond each end for its round tip.
            val places = n + 2
            for (p in 0 until places - 1) {
                val a = vertices + p * 2
                indices += a; indices += a + 1; indices += a + 3
                indices += a; indices += a + 3; indices += a + 2
            }
            vertices += places * 2
        }
        return AwakeBuffer(vertices, indices.toIntArray())
    }

    private fun threadBuffer(count: Int): AwakeBuffer {
        val indices = ArrayList<Int>()
        for (t in 0 until count) for (c in 0 until COLUMNS - 1) for (row in 0 until ROWS - 1) {
            val a = t * COLUMNS * ROWS + c * ROWS + row
            indices += a; indices += a + 1; indices += a + ROWS + 1
            indices += a; indices += a + ROWS + 1; indices += a + ROWS
        }
        return AwakeBuffer(count * COLUMNS * ROWS, indices.toIntArray())
    }

    /** Writes both meshes as they are at [time]. */
    fun write(time: AwakeTime) {
        val s = time.waySec
        val home = InkAwake.home(time)
        val size = InkAwake.size(s, home)
        val (cx, cy) = InkAwake.middle(midX, midY, s, home)
        writeLine(time, s, size, cx, cy, 1f - home)
        writeThreads(time, s, size, cx, cy, 1f - home)
    }

    /** Half the width of the ink at place [p] of stroke [i], full of ink or not. */
    private fun radius(i: Int, p: Int, along: Float, ofStroke: Float, s: Float): Float {
        val stroke = strokes[i]
        val end = minOf(along, ofStroke - along).coerceAtLeast(0f)
        val uneven = 1f + 0.3f * sin(along * 19f + i * 2f) * sin(along * 8.7f + 1f) + 0.13f * sin(along * 48f + i)
        val fill = InkAwake.filled(alongStart[i] + along, whole, s)
        return stroke.r[p] * (1f + fill * (0.62f * uneven * (0.45f + 0.55f * InkAwake.smooth(0f, 0.03f, end)) - 0.12f))
    }

    private fun writeLine(time: AwakeTime, s: Float, size: Float, cx: Float, cy: Float, away: Float) {
        var v = 0
        // At the end the whole line runs out sideways after the three.
        val spread = InkAwake.smooth(0.2f, 2.4f, time.revealSec) * 2.2f
        val color = FloatArray(3)
        for ((i, stroke) in strokes.withIndex()) {
            val n = stroke.x.size
            val ofStroke = lengthOf(stroke)
            fun px(p: Int): Float = cx + (stroke.x[p] - midX) * size
            fun py(p: Int): Float = cy + (stroke.y[p] - midY) * size
            fun put(x: Float, y: Float, u: Float, across: Float, alpha: Float) {
                val wx = x + InkAwake.swimX(x, y, s) * away
                val wy = y + InkAwake.swimY(x, y, s) * away
                line.put(v++, wx + (wx - cx) * spread, wy, u, across, color, alpha)
            }
            fun tone(p: Int) {
                // Grey where the brush was wet and black where it rested.
                val wet = 0.5f + 0.5f * sin(stroke.x[p] * 23f + stroke.y[p] * 31f + 0.33f * s)
                for (k in 0..2) color[k] = INK[k] + (WET[k] - INK[k]) * wet * InkAwake.smooth(8f, 14.5f, s)
            }
            if (n == 1) {
                tone(0)
                val r = radius(i, 0, 0f, 0f, s) * size / CORE
                val x = px(0); val y = py(0)
                put(x, y, 0.5f, 0.5f, DARK)
                for (k in 0 until DROP) {
                    val a = 2f * PI.toFloat() * k / DROP
                    put(x + cos(a) * r, y + sin(a) * r, 0.5f + 0.2f * cos(a), 0.02f + 0.96f * (k % 2), DARK)
                }
                continue
            }
            var along = 0f
            var nx = 0f; var ny = 1f
            for (place in 0 until n + 2) {
                val p = (place - 1).coerceIn(0, n - 1)
                if (place in 2..n) along += hypot(stroke.x[p] - stroke.x[p - 1], stroke.y[p] - stroke.y[p - 1])
                val before = (p - 1).coerceAtLeast(0); val after = (p + 1).coerceAtMost(n - 1)
                var tx = stroke.x[after] - stroke.x[before]; var ty = stroke.y[after] - stroke.y[before]
                val long = hypot(tx, ty)
                if (long > 1e-6f) { tx /= long; ty /= long; nx = -ty; ny = tx } else { tx = ny; ty = -nx }
                val r = radius(i, p, along, ofStroke, s) * size / CORE
                val tip = if (place == 0) -1f else if (place == n + 1) 1f else 0f
                val half = if (tip == 0f) r else r * 0.45f
                val x = px(p) + tx * tip * r * 0.7f; val y = py(p) + ty * tip * r * 0.7f
                val u = mirrored((alongStart[i] + along + tip * r) / TEXTURE_METRES)
                tone(p)
                put(x + nx * half, y + ny * half, u, 0f, DARK)
                put(x - nx * half, y - ny * half, u, 1f, DARK)
            }
        }
    }

    private fun writeThreads(time: AwakeTime, s: Float, size: Float, cx: Float, cy: Float, away: Float) {
        val breath = InkAwake.breath(time)
        // Home again, or as the world opens, they draw back into the line or go out beyond it.
        val drawnBack = if (time.returnSec >= 0f) 1f - InkAwake.smooth(0f, 0.8f, time.returnSec) else time.returnFade
        val color = FloatArray(3)
        for ((t, source) in sources.withIndex()) {
            val stroke = strokes[source.stroke]
            val ofStroke = lengthOf(stroke)
            var along = 0f
            for (p in 1..source.point) along += hypot(stroke.x[p] - stroke.x[p - 1], stroke.y[p] - stroke.y[p - 1])
            val root = radius(source.stroke, source.point, along, ofStroke, s) * size
            val x0 = cx + (stroke.x[source.point] - midX) * size
            val y0 = cy + (stroke.y[source.point] - midY) * size
            val side = source.side
            val long = (InkAwake.FAR_END - side * x0).coerceAtLeast(0.5f)
            val head = long * InkAwake.run(t, s) * drawnBack
            val age = s - InkAwake.BORN[t]
            for (c in 0 until COLUMNS) {
                val u = minOf(long * (c / (COLUMNS - 1f)).pow(1.5f), head)
                val x = x0 + side * u
                val rest = InkAwake.smooth(2.6f, 8.6f, age - u / long * 2.2f) * InkAwake.smooth(0f, 0.2f, u)
                val here = InkAwake.smooth(0f, 0.2f, head - u)
                val wave = (0.016f * sin(u * 14f - s * 0.33f + t * 2f + side) + 0.007f * sin(u * 30f - s * 0.5f + t)) *
                    InkAwake.smooth(0f, 0.2f, u)
                val ridge = y0 + (HILL_BASE[t] + HILL_HIGH[t] * ridge(t, x)) * InkAwake.smooth(0f, 0.3f, u)
                val y = InkAwake.mix(y0 + wave, ridge, rest)
                // The stroke's own width at the line, a hair's breadth a hand further, then a veil.
                val thin = InkAwake.mix(root, 0.0016f, InkAwake.smooth(0f, 0.09f, u))
                val veil = (0.006f + 0.026f * InkAwake.smooth(0.05f, 0.35f, u) * (0.4f + 0.6f * sin(u * 7f - s * 0.12f + t).pow(2))) *
                    InkAwake.smooth(0.04f, 0.25f, u) * here
                val hang = InkAwake.mix(veil, HILL_DEEP[t], rest) * here
                val solid = 1f - InkAwake.smooth(0.01f, 0.14f, u)
                val far = InkAwake.smooth(0.05f, 0.4f, u)
                for (k in 0..2) color[k] = InkAwake.mix(INK[k], TINT[t][k], breath * far)
                val left = here * (1f - 0.55f * InkAwake.smooth(0.65f * long, long, u))
                val top = thin / CORE
                for (row in 0 until ROWS) {
                    val dy = InkAwake.mix(TOP_Y[row] * top + BELOW[row] * -hang, TOP_HILL[row] - hang * BELOW[row], rest)
                    val dense = InkAwake.mix(InkAwake.mix(VEIL[row], HILL[row], rest), DARK, solid)
                    val across = InkAwake.mix(InkAwake.mix(0.5f, HILL_ACROSS[row], rest), ACROSS[row], solid)
                    val wx = x + InkAwake.swimX(x, y + dy, s) * away
                    val wy = y + dy + InkAwake.swimY(x, y + dy, s) * away
                    threads.put(t * COLUMNS * ROWS + c * ROWS + row, wx, wy, mirrored((u + t * 0.31f) / TEXTURE_METRES), across, color, dense * left)
                }
            }
        }
    }

    /** The outline of hill [t] across the sheet, 0 to 1: a peaked far one, a softer middle one, a low broad near one. */
    private fun ridge(t: Int, x: Float): Float {
        val p = HILL_WIDE[t]
        val a = 0.5f + 0.5f * sin(x * p + t * 2.1f)
        val b = 0.5f + 0.5f * sin(x * p * 2.3f + 1.3f + t)
        val c = 0.5f + 0.5f * sin(x * p * 5.1f + 4f * t)
        return if (t == 0) 0.55f * a * a + 0.35f * b * b + 0.1f * c else 0.6f * a + 0.3f * b + 0.1f * c
    }

    private fun mirrored(along: Float): Float {
        val m = abs(along) % 2f
        return if (m <= 1f) m else 2f - m
    }

    companion object {
        /** So much of a ribbon's half width is full ink; outside it lie the fibres and the halo. */
        const val CORE = 0.62f
        private const val SEGMENT = 0.007f
        private const val MOST_SEGMENTS = 3500
        private const val MOST_STROKES = 600
        private const val DROP = 10
        const val COLUMNS = 56
        private const val ROWS = 5
        private const val TEXTURE_METRES = 0.16f
        private const val DARK = 0.95f

        /** Linear colours: pine soot ink, its wet grey, and what the far parts take when the answer is there. */
        private val INK = floatArrayOf(0.006f, 0.005f, 0.004f)
        private val WET = floatArrayOf(0.028f, 0.023f, 0.019f)
        private val TINT = arrayOf(floatArrayOf(0.13f, 0.21f, 0.23f), floatArrayOf(0.08f, 0.19f, 0.16f), floatArrayOf(0.06f, 0.155f, 0.10f))

        private val TOP_Y = floatArrayOf(1f, 0.5f, 0f, -0.5f, -1f)
        private val TOP_HILL = floatArrayOf(0.004f, 0f, 0f, 0f, 0f)
        private val BELOW = floatArrayOf(0f, 0f, 0.08f, 0.45f, 1f)
        private val VEIL = floatArrayOf(0f, 0.55f, 0.25f, 0.14f, 0f)
        private val HILL = floatArrayOf(0f, 0.62f, 0.34f, 0.16f, 0f)
        private val ACROSS = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        private val HILL_ACROSS = floatArrayOf(0.16f, 0.36f, 0.5f, 0.5f, 0.5f)
        private val HILL_BASE = floatArrayOf(0.025f, 0.012f, -0.085f)
        private val HILL_HIGH = floatArrayOf(0.12f, 0.065f, 0.03f)
        private val HILL_DEEP = floatArrayOf(0.1f, 0.13f, 0.12f)
        private val HILL_WIDE = floatArrayOf(9f, 7f, 4.5f)

        fun lengthOf(s: AwakeStroke): Float {
            var sum = 0f
            for (i in 1 until s.x.size) sum += hypot(s.x[i] - s.x[i - 1], s.y[i] - s.y[i - 1])
            return sum
        }

        /** The same stroke with a place at least every [step] metres and no more than that needs. */
        fun cut(s: AwakeStroke, step: Float): AwakeStroke {
            val length = lengthOf(s)
            val pieces = ceil(length / step).toInt()
            if (s.x.size < 2 || pieces < 1 || length < step * 0.5f) {
                return AwakeStroke(floatArrayOf(s.x[0]), floatArrayOf(s.y[0]), floatArrayOf(s.r[0]))
            }
            val x = FloatArray(pieces + 1); val y = FloatArray(pieces + 1); val r = FloatArray(pieces + 1)
            var i = 1; var passed = 0f
            var seg = hypot(s.x[1] - s.x[0], s.y[1] - s.y[0])
            for (p in 0..pieces) {
                val at = length * p / pieces
                while (i < s.x.size - 1 && passed + seg < at) {
                    passed += seg; i++
                    seg = hypot(s.x[i] - s.x[i - 1], s.y[i] - s.y[i - 1])
                }
                val k = if (seg > 1e-6f) ((at - passed) / seg).coerceIn(0f, 1f) else 0f
                x[p] = InkAwake.mix(s.x[i - 1], s.x[i], k)
                y[p] = InkAwake.mix(s.y[i - 1], s.y[i], k)
                r[p] = InkAwake.mix(s.r[i - 1], s.r[i], k)
            }
            return AwakeStroke(x, y, r)
        }
    }
}

/**
 * Shows [InkAwake] before the sheet: one mesh for the line and one for the threads, rewritten in place in each frame
 * in which they are seen (as InkWayMesh does), with a brush's fibrous cross section as their picture.
 */
internal class InkAwakeSheet(private val sampler: MaterialTextureSampler, private val order: DrawOrderGroup) {
    val holder = Entity().apply { setName("InkAwake") }

    private inner class Piece(private val buffer: AwakeBuffer, name: String, at: Int, picture: TextureResource) {
        private val mesh: MeshResource = create(buffer, name)
        private val material: UnlitMaterial =
            PaintedBatchRenderer.makeMaterial(picture, sampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f)
        private val entity: Entity = ModelEntity(mesh, material).apply {
            setName("inkweaver_$name")
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(order, at)
            components[ModelComponent::class.java]?.isVisible = false
        }.also {
            val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
            PaintedBatchRenderer.setTransform(it, pos = Vector3(c.x, c.y, c.z + LIFT))
            holder.addChild(it)
        }
        private var opacity = 0f

        fun show(alpha: Float) {
            val a = if (alpha < 0.004f) 0f else alpha.coerceAtMost(1f)
            if ((a > 0f) != (opacity > 0f)) entity.components[ModelComponent::class.java]?.isVisible = a > 0f
            if (a != opacity) material.setOpacity(a)
            opacity = a
            if (a <= 0f) return
            mesh.updateRawMeshVertexBuffer(0) { it.asFloatBuffer().put(buffer.positions); true }
            mesh.updateRawMeshVertexBuffer(1) { it.asFloatBuffer().put(buffer.uvs); true }
            mesh.updateRawMeshVertexBuffer(2) { it.asFloatBuffer().put(buffer.colors); true }
        }

        fun close() {
            entity.destroy(true)
            material.close()
            mesh.close()
        }
    }

    private var shape: AwakeShape? = null
    private var line: Piece? = null
    private var threads: Piece? = null
    private var picture: TextureResource? = null

    val ready: Boolean get() = line != null

    /** Makes the meshes of this drawing, unseen. A drawing that cannot be shown leaves the floating lines as they are. */
    fun take(drawing: List<AwakeStroke>) {
        drop()
        if (drawing.all { it.x.isEmpty() }) return
        try {
            val brush = picture ?: WorldTextures.uploadBitmap(brushPicture(), "inkweaver_awake_brush", premultiplied = false)
                .also { picture = it }
            val made = AwakeShape(drawing)
            made.write(AwakeTime(InkAwake.FROM))
            threads = Piece(made.threads, "awake_threads", THREAD_ORDER, brush)
            line = Piece(made.line, "awake_line", LINE_ORDER, brush)
            shape = made
        } catch (failure: Exception) {
            drop()
            Log.w("InkAwake", "Could not upload the waking ink", failure)
        }
    }

    /** [time] null: nothing of it is seen. */
    fun show(time: AwakeTime?) {
        val ofLine = time?.let { InkAwake.lineShown(it) } ?: 0f
        val ofThreads = time?.let { InkAwake.threadShown(it) } ?: 0f
        if (time != null && (ofLine > 0f || ofThreads > 0f)) shape?.write(time)
        line?.show(ofLine)
        threads?.show(ofThreads)
    }

    private fun create(buffer: AwakeBuffer, name: String): MeshResource {
        val description = RawMeshDescriptorBuilder().use { builder ->
            builder
                .streamLayout(RawMeshStreamLayout(bufferSlot = 0, stride = 12))
                .streamLayout(RawMeshStreamLayout(bufferSlot = 1, stride = 8))
                .streamLayout(RawMeshStreamLayout(bufferSlot = 2, stride = 16))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, streamLayoutIndex = 0))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0, MeshVertexAttributeType.FLOAT2, streamLayoutIndex = 1))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.FLOAT4, streamLayoutIndex = 2))
                .vertexCount(buffer.vertices)
                .indexCount(buffer.indices.size)
                .indexType(MeshIndexSizeType.UNSIGNED_SHORT)
                .isDynamic(true)
                // As far as a line may run out, so that the bounds never have to follow it.
                .boundingBox(BoundingBox(Vector3.ZERO, Vector3(REACH, REACH, 0.05f)))
                .addSubMesh(0, buffer.indices.size, 0, "main", PrimitiveType.TRIANGLES)
                .build()
        }
        return description.use { d ->
            RawMesh.create(d).use { raw ->
                check(raw.populateVertexBuffer(0) { it.asFloatBuffer().put(buffer.positions); true })
                check(raw.populateVertexBuffer(1) { it.asFloatBuffer().put(buffer.uvs); true })
                check(raw.populateVertexBuffer(2) { it.asFloatBuffer().put(buffer.colors); true })
                check(raw.populateIndicesBuffer { out ->
                    val shorts = out.asShortBuffer()
                    for (i in buffer.indices.indices) shorts.put(i, buffer.indices[i].toShort())
                    true
                })
                MeshResource.createWithRawMesh(raw, "inkweaver_$name")
            }
        }
    }

    /**
     * A brush line's cross section, white with its own cover: full in the middle, an edge that has crept along the
     * fibres, and a thin halo in the paper outside it.
     */
    private fun brushPicture(): Bitmap {
        val wide = 512
        val high = 64
        val dice = java.util.Random(529)
        fun noise(every: Int): FloatArray {
            val knots = FloatArray(wide / every + 2) { dice.nextFloat() * 2f - 1f }
            return FloatArray(wide) { x -> InkAwake.mix(knots[x / every], knots[x / every + 1], (x % every) / every.toFloat()) }
        }
        val edges = Array(2) { arrayOf(noise(29), noise(7), noise(3)) }
        val pixels = IntArray(wide * high)
        for (x in 0 until wide) for (y in 0 until high) {
            val across = (y + 0.5f) / high * 2f - 1f
            val d = abs(across)
            val e = edges[if (across < 0f) 0 else 1]
            val edge = AwakeShape.CORE + 0.09f * e[0][x] + 0.08f * e[1][x] + 0.07f * e[2][x]
            val core = (1f - InkAwake.smooth(edge - 0.1f, edge + 0.07f, d)) * (0.93f + 0.07f * dice.nextFloat())
            val halo = 0.28f * (1f - InkAwake.smooth(edge - 0.05f, 0.98f, d))
            val cover = 1f - (1f - core) * (1f - halo)
            pixels[y * wide + x] = ((cover * 255f).toInt() shl 24) or 0xFFFFFF
        }
        return Bitmap.createBitmap(pixels, wide, high, Bitmap.Config.ARGB_8888).apply { isPremultiplied = false }
    }

    private fun drop() {
        line?.close(); line = null
        threads?.close(); threads = null
        shape = null
    }

    fun release() {
        drop()
        picture?.close()
        picture = null
    }

    private companion object {
        const val LIFT = 0.004f
        const val REACH = 6f
        const val THREAD_ORDER = 118
        const val LINE_ORDER = 122
    }
}
