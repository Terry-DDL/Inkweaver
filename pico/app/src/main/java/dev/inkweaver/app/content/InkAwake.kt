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
import kotlin.math.exp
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
    /** Seconds since the AI's answer came; zero while there is none. */
    val answerSec: Float = 0f,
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
    /** By this time after the seal is crushed the drawing is home, and the sheet's own lines take it. */
    const val HOME = 0.7f

    /** How much of the drawing this shows instead of the lines that float before it. */
    fun share(time: AwakeTime): Float =
        // A world that began to show before this took over leaves the way as it was.
        if (time.waySec - time.revealSec < FROM) 0f else smooth(FROM, TAKEN, time.waySec)

    /** How far the drawing has gone home to its place on the sheet. */
    fun home(time: AwakeTime): Float = when {
        time.returnSec >= 0f -> smooth(0f, HOME, time.returnSec)
        time.returning -> PaperProxyOverlay.settled(time.returnFade)
        else -> 0f
    }

    /** The line before the world opens over it or anything is taken back. */
    private fun held(time: AwakeTime): Float = share(time) * (1f - smooth(0.3f, 2.2f, time.revealSec))

    /** Whether the drawing that is seen is this one, and not the lines that float before the sheet. */
    fun woken(time: AwakeTime): Boolean = held(time) > 0.004f

    /** What is seen of the line: by the seal it is whole until it is home and then gone, so that only one draws it. */
    fun lineShown(time: AwakeTime): Float = when {
        // Crushed while it was only partly there, between the two renderers or under the opening world: it comes up
        // whole on its way, and never by a step.
        time.returnSec >= 0f -> if (!woken(time) || time.returnSec >= HOME) 0f
            else mix(held(time), 1f, smooth(0f, WHOLE_BY, time.returnSec))
        time.returning -> held(time) * time.returnFade
        else -> held(time)
    }

    /**
     * What is left of the floating lines beside this one after the seal is crushed: as much as at that moment until
     * this one is whole, so that the drawing is never fainter than it was.
     */
    fun floatingBack(time: AwakeTime): Float =
        if (time.returnSec < 0f || !woken(time)) 0f else (1f - share(time)) * (1f - smooth(WHOLE_BY, FLOATING_GONE, time.returnSec))

    private const val WHOLE_BY = 0.2f
    private const val FLOATING_GONE = 0.35f

    /** The threads go first when the world opens, and are gone by the time the line is home. */
    fun threadShown(time: AwakeTime): Float = share(time) * (1f - smooth(0.7f, 2.2f, time.revealSec)) * when {
        time.returnSec >= 0f -> 1f - smooth(0.3f, HOME, time.returnSec)
        time.returning -> time.returnFade
        else -> 1f
    }

    /**
     * How strong the sheet's own lines are on the way back by the seal. [held]: this drawing was seen at the seal; the
     * lines then take it over where it has come home, else they fade in as they float back.
     */
    fun linesBack(back: Float, held: Boolean): Float =
        (if (held) { if (back < HOME) 0f else 1f } else smooth(HOME, 1.7f, back)) * (1f - smooth(2.6f, 2.8f, back))

    /** The colour the far parts take when the answer is there. */
    fun breath(time: AwakeTime): Float = smooth(0f, 1.5f, maxOf(time.answerSec, time.revealSec))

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
    /** Of each place what never changes: how far along its stroke it lies, and how full it can become. */
    private val along: Array<FloatArray>
    private val body: Array<FloatArray>
    val line: AwakeBuffer
    val threads: AwakeBuffer
    /**
     * Whether every stroke is in the mesh, within its triangles and without cutting a curve too coarse. If not, the mesh
     * stays empty and the floating lines go on showing the whole drawing.
     */
    val fits: Boolean
    /** Which threads the buffer holds as born. */
    private val grown = BooleanArray(3)
    /** Which threads the last [write] changed: only their part of the buffer has to be taken over. */
    val changed = BooleanArray(3)

    init {
        val given = drawing.filter { it.x.isNotEmpty() }
        // A drop costs its rim; a line two triangles for each piece and four for its two ends. No stroke is left out.
        var fixed = 0L
        var length = 0f
        for (stroke in given) {
            val long = lengthOf(stroke)
            if (isDrop(stroke, long)) fixed += DROP else { fixed += 6; length += long }
        }
        val spare = MOST_TRIANGLES - THREAD_TRIANGLES - fixed
        val step = if (length <= 0f) SEGMENT else if (spare <= 0L) Float.MAX_VALUE else maxOf(SEGMENT, 2f * length / spare)
        fits = spare >= 0L && step <= MOST_STEP
        strokes = if (fits) given.map { cut(it, step) } else emptyList()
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
        along = Array(strokes.size) { i ->
            val stroke = strokes[i]
            val at = FloatArray(stroke.x.size)
            for (p in 1 until at.size) at[p] = at[p - 1] + hypot(stroke.x[p] - stroke.x[p - 1], stroke.y[p] - stroke.y[p - 1])
            at
        }
        body = Array(strokes.size) { i ->
            val long = along[i].last()
            FloatArray(along[i].size) { p ->
                val a = along[i][p]
                val end = minOf(a, long - a).coerceAtLeast(0f)
                val uneven = 1f + 0.3f * sin(a * 19f + i * 2f) * sin(a * 8.7f + 1f) + 0.13f * sin(a * 48f + i)
                0.28f * uneven * (0.45f + 0.55f * InkAwake.smooth(0f, 0.03f, end)) - 0.1f
            }
        }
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
        writeLine(time, s, size, cx, cy, home)
        writeThreads(time, s, size, cx, cy, 1f - home)
    }

    /** Half the width of the ink at place [p] of stroke [i], full of ink or not. */
    private fun radius(i: Int, p: Int, s: Float, home: Float = 0f): Float = strokes[i].r[p] *
        (InkAwake.mix(0.9f, 1f, home) + InkAwake.filled(alongStart[i] + along[i][p], whole, s) * body[i][p] * (1f - home))

    /** At the end the whole line runs out sideways after the three. */
    private fun spread(time: AwakeTime): Float =
        InkAwake.smooth(0.2f, 2.4f, time.revealSec) * 2.2f * (1f - InkAwake.home(time))

    private fun writeLine(time: AwakeTime, s: Float, size: Float, cx: Float, cy: Float, home: Float) {
        var v = 0
        val away = 1f - home
        val spread = spread(time)
        val color = FloatArray(3)
        for ((i, stroke) in strokes.withIndex()) {
            val n = stroke.x.size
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
                val r = radius(i, 0, s, home) * size / CORE
                val x = px(0); val y = py(0)
                put(x, y, 0.5f, 0.5f, DARK)
                for (k in 0 until DROP) {
                    val a = 2f * PI.toFloat() * k / DROP
                    put(x + cos(a) * r, y + sin(a) * r, 0.5f + 0.2f * cos(a), 0f, DARK)
                }
                continue
            }
            var nx = 0f; var ny = 1f
            for (place in 0 until n + 2) {
                val p = (place - 1).coerceIn(0, n - 1)
                val before = (p - 2).coerceAtLeast(0); val after = (p + 2).coerceAtMost(n - 1)
                var tx = stroke.x[after] - stroke.x[before]; var ty = stroke.y[after] - stroke.y[before]
                val long = hypot(tx, ty)
                if (long > 1e-6f) { tx /= long; ty /= long; nx = -ty; ny = tx } else { tx = ny; ty = -nx }
                val r = radius(i, p, s, home) * size / CORE
                val tip = if (place == 0) -1f else if (place == n + 1) 1f else 0f
                val half = if (tip == 0f) r else r * 0.45f
                val x = px(p) + tx * tip * r * 0.7f; val y = py(p) + ty * tip * r * 0.7f
                val u = mirrored((alongStart[i] + along[i][p] + tip * r) / TEXTURE_METRES)
                tone(p)
                put(x + nx * half, y + ny * half, u, 0f, DARK)
                put(x - nx * half, y - ny * half, u, 1f, DARK)
            }
        }
    }

    private fun writeThreads(time: AwakeTime, s: Float, size: Float, cx: Float, cy: Float, away: Float) {
        val breath = InkAwake.breath(time)
        // Home again, or as the world opens, they draw back into the line or go out beyond it.
        val drawnBack = if (time.returnSec >= 0f) 1f - InkAwake.smooth(0f, InkAwake.HOME, time.returnSec) else time.returnFade
        val spread = spread(time)
        val color = FloatArray(3)
        for ((t, source) in sources.withIndex()) {
            // Nothing is written for a thread that is not born; one written before is emptied once.
            val born = s >= InkAwake.BORN[t]
            changed[t] = born || grown[t]
            if (!born && grown[t]) {
                val first = t * COLUMNS * ROWS
                for (v in first until first + COLUMNS * ROWS) threads.colors[v * 4 + 3] = 0f
            }
            grown[t] = born
            if (!born) continue
            val stroke = strokes[source.stroke]
            val root = radius(source.stroke, source.point, s) * size
            val x0 = cx + (stroke.x[source.point] - midX) * size
            val y0 = cy + (stroke.y[source.point] - midY) * size
            val side = source.side
            val long = (InkAwake.FAR_END - side * x0).coerceAtLeast(0.5f)
            val head = long * InkAwake.run(t, s) * drawnBack
            val age = s - InkAwake.BORN[t]
            // The line runs out sideways and takes the root with it; further out the thread follows less and less, over
            // so long a way that it never doubles back.
            val pulled = (x0 + InkAwake.swimX(x0, y0, s) * away - cx) * spread
            val follow = maxOf(0.3f, 2f * abs(pulled))
            for (c in 0 until COLUMNS) {
                val u = minOf(long * (c / (COLUMNS - 1f)).pow(1.5f), head)
                val x = x0 + side * u
                val rest = InkAwake.smooth(2.6f, 8.6f, age - u / long * 2.2f) * InkAwake.smooth(0.1f, 0.3f, u)
                val here = InkAwake.smooth(0f, 0.2f, head - u)
                // One stroke that leaves inside the line's width and draws in to a hair in a hollow curve, as a brush
                // lifts; only further out does it widen into a veil.
                val half = (HAIR + (0.85f * root - HAIR).coerceAtLeast(0f) * exp(-u / TAPER)) / CORE
                val open = InkAwake.smooth(0.13f, 0.36f, u)
                val wave = (0.016f * sin(u * 14f - s * 0.33f + t * 2f + side) + 0.007f * sin(u * 30f - s * 0.5f + t)) *
                    InkAwake.smooth(0f, 0.2f, u)
                // The hill: one or two summits on a level foot, its place a little another for every drawing.
                val top = HILL_HIGH[t] * summits(t, u + 0.04f * sin(x0 * 37f + y0 * 23f + t))
                // The deeper a hill lies under its thread, the longer the way down to it: never a step.
                val ridge = y0 + HILL_BASE[t] * InkAwake.smooth(0.02f, 0.02f + maxOf(0.28f, DESCENT * abs(HILL_BASE[t])), u) +
                    top * InkAwake.smooth(0.02f, 0.3f, u)
                val y = InkAwake.mix(y0 + wave, ridge, rest)
                val veil = (0.008f + 0.026f * (0.4f + 0.6f * sin(u * 7f - s * 0.12f + t).pow(2))) * here
                val hang = InkAwake.mix(veil, HILL_DEEP[t] + top, rest) * open * here
                // Black only where it leaves the line, pale grey far out.
                val black = 1f - InkAwake.smooth(0.02f, 0.2f, u)
                // The brush's fibres only while it is a stroke: stretched over a hill they would be teeth.
                val stroke = 1f - InkAwake.smooth(0.08f, 0.15f, u)
                val far = InkAwake.smooth(0.05f, 0.4f, u)
                for (k in 0..2) color[k] = InkAwake.mix(INK[k], TINT[t][k], breath * far)
                val left = here * (1f - 0.55f * InkAwake.smooth(0.65f * long, long, u))
                for (row in 0 until ROWS) {
                    val dy = TOP_Y[row] * half - hang * BELOW[row]
                    val pale = InkAwake.mix(VEIL[row], HILL[row] * HILL_STRENGTH[t], rest)
                    // Across the stroke it is as dense as ink; the veil below it is never black.
                    val dense = if (row == 0 || row == ROWS - 1) pale * (1f - black) else InkAwake.mix(pale, DARK, black)
                    val across = InkAwake.mix(InkAwake.mix(HILL_ACROSS[row], 0.5f, 1f - rest), ACROSS[row], stroke)
                    val wx = x + InkAwake.swimX(x, y + dy, s) * away + pulled * (1f - InkAwake.smooth(0f, follow, u))
                    val wy = y + dy + InkAwake.swimY(x, y + dy, s) * away
                    threads.put(t * COLUMNS * ROWS + c * ROWS + row, wx, wy, mirrored((u + t * 0.31f) / TEXTURE_METRES), across, color, dense * left)
                }
            }
        }
    }

    /** The outline of hill [t] at [u] metres out, 0 to 1: far peaks, a middle mountain, a low broad bank near by. */
    private fun summits(t: Int, u: Float): Float {
        fun summit(at: Float, wide: Float): Float = exp(-(abs(u - at) / wide).pow(1.4f))
        val rough = 0.035f * sin(u * 47f + t) + 0.025f * sin(u * 83f + 2f * t)
        val shape = when (t) {
            0 -> summit(0.36f, 0.1f) + 0.55f * summit(0.6f, 0.09f)
            1 -> summit(0.44f, 0.14f) + 0.45f * summit(0.22f, 0.07f)
            else -> summit(0.55f, 0.3f)
        }
        return (shape + rough * InkAwake.smooth(0.05f, 0.25f, u)).coerceIn(0f, 1.1f)
    }

    private fun mirrored(along: Float): Float {
        val m = abs(along) % 2f
        return if (m <= 1f) m else 2f - m
    }

    companion object {
        /** So much of a ribbon's half width is full ink; outside it lie the fibres and the halo. */
        const val CORE = 0.62f
        private const val SEGMENT = 0.007f
        /** A line is not cut into longer pieces than this: a curve would show its corners. */
        private const val MOST_STEP = 0.03f
        private const val MOST_TRIANGLES = 12_000
        private const val DROP = 10
        const val COLUMNS = 56
        private const val ROWS = 5
        private const val THREAD_TRIANGLES = 3 * (COLUMNS - 1) * (ROWS - 1) * 2
        private const val TAPER = 0.025f
        private const val DESCENT = 4f
        private const val TEXTURE_METRES = 0.16f
        private const val DARK = 0.99f

        /** Linear colours: pine soot ink, its wet grey, and what the far parts take when the answer is there. */
        private val INK = floatArrayOf(0.003f, 0.0025f, 0.002f)
        private val WET = floatArrayOf(0.012f, 0.01f, 0.008f)
        private val TINT = arrayOf(floatArrayOf(0.13f, 0.21f, 0.23f), floatArrayOf(0.08f, 0.19f, 0.16f), floatArrayOf(0.06f, 0.155f, 0.10f))

        private val TOP_Y = floatArrayOf(1f, 0.5f, 0f, -0.5f, -1f)
        private val BELOW = floatArrayOf(0f, 0f, 0.14f, 0.5f, 1f)
        private val VEIL = floatArrayOf(0f, 0.36f, 0.18f, 0.09f, 0f)
        private val HILL = floatArrayOf(0f, 0.62f, 0.38f, 0.18f, 0f)
        private val ACROSS = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        private val HILL_ACROSS = floatArrayOf(0.16f, 0.36f, 0.5f, 0.5f, 0.5f)
        private val HILL_BASE = floatArrayOf(0.02f, 0.008f, -0.14f)
        private val HILL_HIGH = floatArrayOf(0.15f, 0.11f, 0.05f)
        private val HILL_DEEP = floatArrayOf(0.07f, 0.08f, 0.14f)
        private val HILL_STRENGTH = floatArrayOf(0.8f, 0.92f, 1.1f)
        private const val HAIR = 0.0009f

        fun lengthOf(s: AwakeStroke): Float {
            var sum = 0f
            for (i in 1 until s.x.size) sum += hypot(s.x[i] - s.x[i - 1], s.y[i] - s.y[i - 1])
            return sum
        }

        /** A tap, or a stroke too short to be seen as a line: a round drop. */
        private fun isDrop(s: AwakeStroke, length: Float): Boolean = s.x.size < 2 || length < SEGMENT * 0.5f

        /** The same stroke with a place at least every [step] metres and no more than that needs. */
        fun cut(s: AwakeStroke, step: Float): AwakeStroke {
            val length = lengthOf(s)
            val pieces = ceil(length / step).toInt().coerceAtLeast(1)
            if (isDrop(s, length)) {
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
 * Shows [InkAwake] before the sheet as one mesh, the threads first and the line over them, with a brush's fibrous cross
 * section as its picture. Every upload of a buffer costs about two milliseconds, however small it is: so all of a
 * point lies in one buffer, and it is written once, in every second frame. The ink moves some millimetres in a second,
 * and no eye misses the other frame.
 */
internal class InkAwakeSheet(private val sampler: MaterialTextureSampler, private val order: DrawOrderGroup) {
    val holder = Entity().apply { setName("InkAwake") }

    private var shape: AwakeShape? = null
    private var points = FloatArray(0)
    private var mesh: MeshResource? = null
    private var material: UnlitMaterial? = null
    private var entity: Entity? = null
    private var picture: TextureResource? = null
    private var shown = false
    private var frame = 0

    val ready: Boolean get() = entity != null

    /** Makes the mesh of this drawing, unseen. A drawing that cannot be shown leaves the floating lines as they are. */
    fun take(drawing: List<AwakeStroke>) {
        drop()
        if (drawing.all { it.x.isEmpty() }) return
        try {
            val brush = picture ?: WorldTextures.uploadBitmap(brushPicture(), "inkweaver_awake_brush", premultiplied = false)
                .also { picture = it }
            val made = AwakeShape(drawing)
            if (!made.fits) return
            made.write(AwakeTime(InkAwake.FROM))
            points = FloatArray((made.threads.vertices + made.line.vertices) * FLOATS)
            gather(made, 1f, 1f)
            val indices = made.threads.indices + IntArray(made.line.indices.size) { made.line.indices[it] + made.threads.vertices }
            val resource = create(indices).also { mesh = it }
            val paint = PaintedBatchRenderer.makeMaterial(brush, sampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 1f)
                .also { material = it }
            entity = ModelEntity(resource, paint).apply {
                setName("inkweaver_awake")
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(order, ORDER)
                components[ModelComponent::class.java]?.isVisible = false
            }.also {
                val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
                PaintedBatchRenderer.setTransform(it, pos = Vector3(c.x, c.y, c.z + LIFT))
                holder.addChild(it)
            }
            shape = made
        } catch (failure: Exception) {
            drop()
            Log.w("InkAwake", "Could not upload the waking ink", failure)
        }
    }

    /** [time] null: nothing of it is seen. */
    fun show(time: AwakeTime?) {
        val made = shape ?: return
        val ofLine = time?.let { InkAwake.lineShown(it) } ?: 0f
        val ofThreads = time?.let { InkAwake.threadShown(it) } ?: 0f
        val seen = ofLine > 0.004f || ofThreads > 0.004f
        val appears = seen && !shown
        if (seen != shown) entity?.components?.get(ModelComponent::class.java)?.isVisible = seen
        shown = seen
        if (!seen || time == null || (!appears && frame++ % 2 != 0)) return
        made.write(time)
        gather(made, ofLine, ofThreads)
        mesh?.updateRawMeshVertexBuffer(0) { it.asFloatBuffer().put(points); true }
    }

    /** Position, picture place and colour of every point side by side, each mesh as strong as it is seen. */
    private fun gather(made: AwakeShape, ofLine: Float, ofThreads: Float) {
        var at = 0
        for (part in 0..1) {
            val buffer = if (part == 0) made.threads else made.line
            val strength = if (part == 0) ofThreads else ofLine
            for (v in 0 until buffer.vertices) {
                // A thread's points lie together; what did not change stays as it is in the buffer.
                if (part == 0 && !made.changed[v / (buffer.vertices / made.changed.size)]) { at += FLOATS; continue }
                points[at++] = buffer.positions[v * 3]; points[at++] = buffer.positions[v * 3 + 1]; points[at++] = buffer.positions[v * 3 + 2]
                points[at++] = buffer.uvs[v * 2]; points[at++] = buffer.uvs[v * 2 + 1]
                points[at++] = buffer.colors[v * 4]; points[at++] = buffer.colors[v * 4 + 1]; points[at++] = buffer.colors[v * 4 + 2]
                points[at++] = buffer.colors[v * 4 + 3] * strength
            }
        }
    }

    private fun create(indices: IntArray): MeshResource {
        val description = RawMeshDescriptorBuilder().use { builder ->
            builder
                .streamLayout(RawMeshStreamLayout(bufferSlot = 0, stride = FLOATS * 4))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, streamLayoutIndex = 0))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0, MeshVertexAttributeType.FLOAT2, streamLayoutIndex = 0, recordByteOffset = 12))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.FLOAT4, streamLayoutIndex = 0, recordByteOffset = 20))
                .vertexCount(points.size / FLOATS)
                .indexCount(indices.size)
                .indexType(MeshIndexSizeType.UNSIGNED_SHORT)
                .isDynamic(true)
                // As far as a line may run out, so that the bounds never have to follow it.
                .boundingBox(BoundingBox(Vector3.ZERO, Vector3(REACH, REACH, 0.05f)))
                .addSubMesh(0, indices.size, 0, "main", PrimitiveType.TRIANGLES)
                .build()
        }
        return description.use { d ->
            RawMesh.create(d).use { raw ->
                check(raw.populateVertexBuffer(0) { it.asFloatBuffer().put(points); true })
                check(raw.populateIndicesBuffer { out ->
                    val shorts = out.asShortBuffer()
                    for (i in indices.indices) shorts.put(i, indices[i].toShort())
                    true
                })
                MeshResource.createWithRawMesh(raw, "inkweaver_awake")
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
            val edge = AwakeShape.CORE + 0.07f * e[0][x] + 0.05f * e[1][x] + 0.02f * e[2][x]
            val core = (1f - InkAwake.smooth(edge - 0.14f, edge + 0.12f, d)) * (0.98f + 0.02f * dice.nextFloat())
            val halo = 0.28f * (1f - InkAwake.smooth(edge - 0.05f, 0.98f, d))
            val cover = 1f - (1f - core) * (1f - halo)
            pixels[y * wide + x] = ((cover * 255f).toInt() shl 24) or 0xFFFFFF
        }
        return Bitmap.createBitmap(pixels, wide, high, Bitmap.Config.ARGB_8888).apply { isPremultiplied = false }
    }

    private fun drop() {
        entity?.destroy(true); entity = null
        material?.close(); material = null
        mesh?.close(); mesh = null
        shape = null
        shown = false
    }

    fun release() {
        drop()
        picture?.close()
        picture = null
    }

    private companion object {
        const val FLOATS = 9
        const val LIFT = 0.004f
        const val REACH = 6f
        const val ORDER = 122
    }
}
