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
import kotlin.math.atan2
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
 * The drawing while the answer is awaited (IW-529, IW-570): the person's own line fills with ink along the way it was
 * drawn and slow waves run along it in the plane of its sheet, and up to three threads run out of it and lead to hills.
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
    /** Thread and hill of the far right, of the left and of the near ground below. */
    val BORN = floatArrayOf(8f, 10.5f, 13f)
    private const val RUN_SECONDS = 2.2f
    /** A mountain runs out this far beside the middle of the sheet, inside ninety degrees of the view. */
    const val FAR_END = 1.22f
    /** How far a wave carries the line to each side, along each of the two ways of the sheet. */
    const val WAVE = 0f
    /** By this share the line swells and thins as a wave passes. */
    const val SWELL = 0.33f
    private const val WAVE_FROM = 7f
    private const val WAVE_WHOLE = 9f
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

    /** How much of the waves and the swelling there is. */
    fun alive(s: Float): Float = smooth(WAVE_FROM, WAVE_WHOLE, s)

    /**
     * Two trains of slow waves in the plane of the sheet: one runs up the sheet and moves ink sideways, one runs across
     * and moves it up and down, so that a line of any direction carries waves along itself. A place alone decides, so
     * what touches stays together. Lengths about 20 cm, about three seconds each, never in step.
     */
    fun waveX(x: Float, y: Float, s: Float): Float =
        WAVE * alive(s) * sin(TURN * (y / 0.21f - s / 3.4f) + 0.7f * sin(6f * x - 4f * y + 0.23f * s))

    fun waveY(x: Float, y: Float, s: Float): Float =
        WAVE * alive(s) * sin(TURN * (x / 0.19f - s / 2.9f) + 0.7f * sin(3f * x + 6f * y - 0.31f * s) + 2.1f)

    /** The factor of the line's width where a wave passes. */
    fun swell(x: Float, y: Float, s: Float): Float =
        1f + SWELL * alive(s) * sin(TURN * ((0.8f * x + 0.6f * y) / 0.2f - s / 3.1f) + 1.3f)

    private const val TURN = (2.0 * PI).toFloat()

    /** How full of ink the line is at [along] metres of the [whole] way it was drawn. */
    fun filled(along: Float, whole: Float, s: Float): Float =
        smooth(0f, 0.1f, (s - FILL_FROM) / FILL_SECONDS * (whole + 0.1f) - along)

    /** How far thread [i] has run, 0 to 1. */
    fun run(i: Int, s: Float): Float {
        val p = ((s - BORN[i]) / RUN_SECONDS).coerceIn(0f, 1f)
        return 1f - (1f - p) * (1f - p)
    }

    /**
     * The place a thread runs out of: point [point] of stroke [stroke], for a dot moved to its rim by ([ox], [oy]).
     * [thread] says which hill it leads to and [side] which way it runs.
     */
    class Source(val stroke: Int, val point: Int, val side: Float, val thread: Int = 0, val ox: Float = 0f, val oy: Float = 0f)

    /**
     * Where the threads begin: the outermost place up to the right, then the outermost to the left and then the lowest,
     * each at least a third of the drawing away from those before. Found by position alone, so whatever is drawn has
     * them; a drawing with only two such places has two threads.
     */
    fun sources(strokes: List<AwakeStroke>): List<Source> {
        class Place(val stroke: Int, val point: Int, val x: Float, val y: Float, val ox: Float, val oy: Float)
        val places = ArrayList<Place>()
        for ((s, stroke) in strokes.withIndex()) {
            for (p in stroke.x.indices) places += Place(s, p, stroke.x[p], stroke.y[p], 0f, 0f)
            // A dot or a very short stroke has too few ends: its rim to the right, to the left and below too.
            if (AwakeShape.lengthOf(stroke) < 0.05f) {
                val r = 0.8f * stroke.r[0]
                for ((ox, oy) in listOf(r to 0f, -r to 0f, 0f to -r)) places += Place(s, 0, stroke.x[0] + ox, stroke.y[0] + oy, ox, oy)
            }
        }
        if (places.isEmpty()) return emptyList()
        val x0 = places.minOf { it.x }; val x1 = places.maxOf { it.x }
        val y0 = places.minOf { it.y }; val y1 = places.maxOf { it.y }
        val midX = (x0 + x1) * 0.5f; val midY = (y0 + y1) * 0.5f
        val apart = maxOf(x1 - x0, y1 - y0) / 3f
        val taken = ArrayList<Place>()
        val found = ArrayList<Source>()
        for (thread in 0..2) {
            var best: Place? = null
            var most = -Float.MAX_VALUE
            for (place in places) {
                if (taken.any { hypot(it.x - place.x, it.y - place.y) < apart }) continue
                val score = when (thread) {
                    0 -> place.x + 0.6f * place.y
                    1 -> -place.x - 0.3f * abs(place.y - midY)
                    else -> -place.y - 0.2f * abs(place.x - midX)
                }
                if (score > most) { most = score; best = place }
            }
            val it = best ?: continue
            taken += it
            val side = when (thread) { 0 -> 1f; 1 -> -1f; else -> if (it.x < midX) -1f else 1f }
            found += Source(it.stroke, it.point, side, thread, it.ox, it.oy)
        }
        return found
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

    fun put(i: Int, x: Float, y: Float, u: Float, v: Float, rgb: FloatArray, alpha: Float, z: Float = 0f) {
        positions[i * 3] = x; positions[i * 3 + 1] = y; positions[i * 3 + 2] = z
        uvs[i * 2] = u; uvs[i * 2 + 1] = v
        colors[i * 4] = rgb[0]; colors[i * 4 + 1] = rgb[1]; colors[i * 4 + 2] = rgb[2]; colors[i * 4 + 3] = alpha
    }
}

/**
 * The line, the threads and the hills of one drawing as triangles, in metres from the middle of the sheet. Line and
 * threads have z zero: the ink never leaves the plane. Only the farther ridges of the hills lie behind it. A hill is one
 * line that its thread goes on drawing, ridge after ridge.
 */
internal class AwakeShape(drawing: List<AwakeStroke>) {
    /** How finely the line is made: how many corners its round ends and dots have. */
    private class Fineness(val cap: Int, val drop: Int)

    /** The strokes cut into even short pieces, so many that the line keeps within its share of the triangles. */
    val strokes: List<AwakeStroke>
    private val alongStart: FloatArray
    private val whole: Float
    private val midX: Float
    private val midY: Float
    private val leftmost: Float
    private val rightmost: Float
    val sources: List<InkAwake.Source>
    /** Of each place what never changes: how far along its stroke it lies, and how full it can become. */
    private val along: Array<FloatArray>
    private val body: Array<FloatArray>
    private val reaches: Array<IntArray>
    private val flipped: Array<BooleanArray>
    /** The places of each stroke where it turns so sharply that only a round dab keeps it whole. */
    private val corners: Array<IntArray>
    /** Of a small thing that moves as one: the place whose wave all of it takes; null where each point has its own. */
    private val anchors: Array<FloatArray?>
    private val waveX: Array<FloatArray>
    private val waveY: Array<FloatArray>
    private var meanX = 0f
    private var meanY = 0f
    private val fineness: Fineness
    val line: AwakeBuffer
    /** The three threads, [THREAD_POINTS] each, and behind them in the buffer the hills. */
    val threads: AwakeBuffer
    private val ridges: List<Ridge>
    /** What the brush goes on painting, in the order it does; behind the ridges in [threads]. */
    val painting: List<PaintStroke>
    private val paintFirst: Int
    private val paintDrawn: FloatArray
    private val paintChanged: BooleanArray
    private var paintLook = 0f
    /**
     * Whether every stroke is in the mesh, within its triangles and without cutting a curve too coarse. If not, the mesh
     * stays empty and the floating lines go on showing the whole drawing.
     */
    val fits: Boolean
    /** Which threads and then which hills the buffer holds as born. */
    private val grown = BooleanArray(6)
    /** Which threads and then which hills the last [write] changed: only their part of the buffer has to be taken over. */
    val changed = BooleanArray(6)
    private val ridgeX = Array(RIDGES) { FloatArray(RIDGE_COLUMNS) }
    private val ridgeY = Array(RIDGES) { FloatArray(RIDGE_COLUMNS) }
    private val ridgeTall = FloatArray(RIDGES)
    private val ridgeFoot = FloatArray(RIDGES)

    init {
        val given = drawing.filter { it.x.isNotEmpty() }
        var chosen = FINENESS.last()
        var step = Float.MAX_VALUE
        for (fine in FINENESS) {
            // A drop costs its rim; a line two triangles for each piece and its two round ends.
            var fixed = 0L
            var length = 0f
            for (stroke in given) {
                val long = lengthOf(stroke)
                if (isDrop(stroke, long)) fixed += fine.drop else { fixed += 2 * fine.cap + 2; length += long }
            }
            val spare = MOST_TRIANGLES - SCENE_TRIANGLES - fixed
            chosen = fine
            step = if (spare < 0L) Float.MAX_VALUE else if (length <= 0f) SEGMENT
                else if (spare == 0L) Float.MAX_VALUE else maxOf(SEGMENT, 2f * length / spare)
            if (step <= MOST_STEP) break
        }
        fineness = chosen
        fits = step <= MOST_STEP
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
        leftmost = if (strokes.isEmpty()) 0f else x0 - midX
        rightmost = if (strokes.isEmpty()) 0f else x1 - midX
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
        // Over how many places the way of the line is taken: wider, unless it turns back on itself there.
        reaches = Array(strokes.size) { i ->
            val stroke = strokes[i]
            IntArray(stroke.x.size) { p ->
                val before = (p - 2).coerceAtLeast(0); val after = (p + 2).coerceAtMost(stroke.x.size - 1)
                if (hypot(stroke.x[after] - stroke.x[before], stroke.y[after] - stroke.y[before]) > 0.008f) 2 else 1
            }
        }
        // Where a line turns back on itself the two sides do not change places.
        flipped = Array(strokes.size) { i ->
            val stroke = strokes[i]
            var lastX = 0f; var lastY = 0f
            BooleanArray(stroke.x.size) { p ->
                val before = (p - reaches[i][p]).coerceAtLeast(0); val after = (p + reaches[i][p]).coerceAtMost(stroke.x.size - 1)
                var nx = stroke.y[before] - stroke.y[after]; var ny = stroke.x[after] - stroke.x[before]
                val flip = nx * lastX + ny * lastY < 0f
                if (flip) { nx = -nx; ny = -ny }
                lastX = nx; lastY = ny
                flip
            }
        }
        anchors = smallThings(strokes)
        waveX = Array(strokes.size) { FloatArray(strokes[it].x.size) }
        waveY = Array(strokes.size) { FloatArray(strokes[it].x.size) }
        ridges = if (strokes.isEmpty()) emptyList() else ridges(java.util.Random((midX * 9973f + midY * 7919f + whole * 613f).toLong()))
        var spare = MOST_TRIANGLES - SCENE_TRIANGLES -
            strokes.sumOf { if (it.x.size == 1) fineness.drop else 2 * (it.x.size - 1) + 2 * fineness.cap }
        corners = Array(strokes.size) { i ->
            val stroke = strokes[i]
            val found = ArrayList<Int>()
            var p = 1
            while (p < stroke.x.size - 1 && spare >= fineness.drop) {
                val ax = stroke.x[p] - stroke.x[maxOf(0, p - 2)]; val ay = stroke.y[p] - stroke.y[maxOf(0, p - 2)]
                val bx = stroke.x[minOf(stroke.x.size - 1, p + 2)] - stroke.x[p]; val by = stroke.y[minOf(stroke.x.size - 1, p + 2)] - stroke.y[p]
                if (ax * bx + ay * by < SHARP * hypot(ax, ay) * hypot(bx, by)) { found += p; spare -= fineness.drop; p += 2 } else p++
            }
            found.toIntArray()
        }
        painting = if (strokes.isEmpty()) emptyList() else paintingOf()
        paintFirst = 3 * THREAD_POINTS + (if (strokes.isEmpty()) 0 else RIDGES_DRAWN) * RIDGE_POINTS
        paintDrawn = FloatArray(painting.size)
        paintChanged = BooleanArray(painting.size)
        line = lineBuffer()
        threads = sceneBuffer()
    }

    /** The painting is laid out once, round the mountains and threads as they stand when it begins. */
    private fun paintingOf(): List<PaintStroke> {
        val s = InkPainting.FROM
        val size = InkAwake.size(s, 0f)
        val (cx, cy) = InkAwake.middle(midX, midY, s, 0f)
        val born = ridges.indices.filter { k -> sources.any { it.thread == ridges[k].hill } }
        for (k in born) place(k, ridges[k], s, size, cx, cy, 1f, 0f)
        fun lineOf(k: Int) = PaintLine(ridges[k].hill, ridges[k].nth, ridgeX[k].copyOf(), ridgeY[k].copyOf(), ridgeFoot[k])
        val threadLines = sources.map { source ->
            val x0 = cx + (strokes[source.stroke].x[source.point] + source.ox - midX) * size
            val y0 = cy + (strokes[source.stroke].y[source.point] + source.oy - midY) * size
            val x1 = source.side * span(source.thread, size, cx).first
            val y1 = threadEnd(source.thread, size, cx, cy)
            PaintLine(3, 0, FloatArray(COLUMNS) { InkAwake.mix(x0, x1, it / (COLUMNS - 1f)) },
                FloatArray(COLUMNS) { InkAwake.mix(y0, y1, InkAwake.smooth(0f, 1f, it / (COLUMNS - 1f))) }, 9f)
        }
        var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (stroke in strokes) for (i in stroke.x.indices) {
            val x = cx + (stroke.x[i] - midX) * size; val y = cy + (stroke.y[i] - midY) * size
            // As broad as its ink will be.
            val r = stroke.r[i] * size * 2f
            x0 = minOf(x0, x - r); x1 = maxOf(x1, x + r); y0 = minOf(y0, y - r); y1 = maxOf(y1, y + r)
        }
        // The brush goes over to the painting when nothing more of ridges and near ground is to be seen growing: what
        // runs behind a mountain or fades at its end is not seen.
        born.forEach { grown[3 + ridges[it].hill] = true }
        var seenUntil = 0f
        for (k in born) {
            val ridge = ridges[k]
            if (ridge.nth > 1) continue
            val last = ridge.nth == (if (ridge.hill == 2) 0 else 1)
            for (c in RIDGE_COLUMNS - 1 downTo 0) {
                val q = c / (RIDGE_COLUMNS - 1f)
                val x = ridgeX[k][c]
                if (abs(x) > InkPainting.WIDE || ridgeY[k][c] - cover(k, x) <= 0.012f || (last && q > 0.93f)) continue
                seenUntil = maxOf(seenUntil, InkAwake.BORN[ridge.hill] + ridge.from + (ridge.to - ridge.from) * q)
                break
            }
        }
        born.forEach { grown[3 + ridges[it].hill] = false }
        return InkPainting(
            seenUntil.coerceIn(InkPainting.EARLIEST, InkPainting.FROM),
            floatArrayOf(x0, x1, y0, y1),
            born.filter { ridges[it].nth < 2 }.map { lineOf(it) } + threadLines,
            born.filter { ridges[it].nth == 2 }.map { lineOf(it) },
            java.util.Random((midX * 7723f + midY * 9311f + whole * 401f).toLong()),
        ).plan()
    }

    /**
     * Small strokes, alone or touching only one another and small together, move as one: eyes, dots, little signs. What
     * touches a larger line takes each place's own wave, so that it stays joined to it.
     */
    private fun smallThings(all: List<AwakeStroke>): Array<FloatArray?> {
        val box = Array(all.size) { i ->
            val s = all[i]
            var r = 0f
            for (v in s.r) r = maxOf(r, v)
            floatArrayOf(s.x.min() - r, s.y.min() - r, s.x.max() + r, s.y.max() + r)
        }
        fun small(b: FloatArray): Boolean = maxOf(b[2] - b[0], b[3] - b[1]) <= SMALL
        fun touch(i: Int, j: Int): Boolean {
            if (box[i][0] > box[j][2] || box[j][0] > box[i][2] || box[i][1] > box[j][3] || box[j][1] > box[i][3]) return false
            val a = all[i]; val b = all[j]
            return reachesInto(a, b) || reachesInto(b, a)
        }
        val root = IntArray(all.size) { it }
        fun find(i: Int): Int { var k = i; while (root[k] != k) { root[k] = root[root[k]]; k = root[k] }; return k }
        val little = all.indices.filter { small(box[it]) }
        for ((n, i) in little.withIndex()) for (j in little.subList(n + 1, little.size)) if (touch(i, j)) root[find(j)] = find(i)
        val together = HashMap<Int, FloatArray>()
        for (i in little) {
            val b = together.getOrPut(find(i)) { box[i].copyOf() }
            b[0] = minOf(b[0], box[i][0]); b[1] = minOf(b[1], box[i][1]); b[2] = maxOf(b[2], box[i][2]); b[3] = maxOf(b[3], box[i][3])
        }
        val held = HashSet<Int>()
        for (j in all.indices) if (!small(box[j])) for (i in little) if (find(i) !in held && touch(i, j)) held += find(i)
        return Array(all.size) { i ->
            val of = if (small(box[i])) find(i) else -1
            val b = if (of in held) null else together[of]
            if (b == null || !small(b)) null else floatArrayOf((b[0] + b[2]) * 0.5f, (b[1] + b[3]) * 0.5f)
        }
    }

    /** Whether a point of [a] lies in the ink of [b], also between two of its points. */
    private fun reachesInto(a: AwakeStroke, b: AwakeStroke): Boolean {
        for (p in a.x.indices) for (q in b.x.indices) {
            val next = minOf(q + 1, b.x.size - 1)
            val dx = b.x[next] - b.x[q]; val dy = b.y[next] - b.y[q]
            val long = dx * dx + dy * dy
            val k = if (long > 1e-10f) (((a.x[p] - b.x[q]) * dx + (a.y[p] - b.y[q]) * dy) / long).coerceIn(0f, 1f) else 0f
            if (hypot(a.x[p] - b.x[q] - k * dx, a.y[p] - b.y[q] - k * dy) <= a.r[p] + InkAwake.mix(b.r[q], b.r[next], k)) return true
        }
        return false
    }

    /** A stroke of n points is n-1 pieces and a round end at each side; a single point is a round drop. */
    private fun lineBuffer(): AwakeBuffer {
        var vertices = 0
        val indices = ArrayList<Int>()
        fun fan(corners: Int, closed: Boolean) {
            val rim = if (closed) corners else corners + 1
            for (k in 0 until corners) { indices += vertices; indices += vertices + 1 + k; indices += vertices + 1 + (k + 1) % rim }
            vertices += rim + 1
        }
        for ((i, s) in strokes.withIndex()) {
            val n = s.x.size
            if (n == 1) { fan(fineness.drop, true); continue }
            for (p in 0 until n - 1) {
                val a = vertices + p * 2
                indices += a; indices += a + 1; indices += a + 3
                indices += a; indices += a + 3; indices += a + 2
            }
            vertices += n * 2
            fan(fineness.cap, false)
            fan(fineness.cap, false)
            repeat(corners[i].size) { fan(fineness.drop, true) }
        }
        return AwakeBuffer(vertices, indices.toIntArray())
    }

    /** The hills first in the triangles, the farthest ridge before the nearer ones, then the threads over them. */
    private fun sceneBuffer(): AwakeBuffer {
        if (strokes.isEmpty()) return AwakeBuffer(0, IntArray(0))
        val indices = ArrayList<Int>()
        /** Quads between [rows] rows from [upper] on, of columns that have [per] points each. */
        fun sheet(first: Int, columns: Int, per: Int, rows: Int, upper: Int) {
            for (c in 0 until columns - 1) for (row in upper until upper + rows - 1) {
                val a = first + c * per + row
                indices += a; indices += a + 1; indices += a + per + 1
                indices += a; indices += a + per + 1; indices += a + per
            }
        }
        for (k in (0 until RIDGES_DRAWN).reversed()) {
            val first = 3 * THREAD_POINTS + k * RIDGE_POINTS
            // Its veil, then its line over it.
            sheet(first, RIDGE_COLUMNS, RIDGE_ROWS, 2, 2)
            sheet(first, RIDGE_COLUMNS, RIDGE_ROWS, 2, 0)
        }
        for (k in painting.indices) sheet(paintFirst + k * PAINT_POINTS, PaintStroke.POINTS, 2, 2, 0)
        for (t in 0 until 3) sheet(t * THREAD_POINTS, COLUMNS, ROWS, ROWS, 0)
        return AwakeBuffer(paintFirst + painting.size * PAINT_POINTS, indices.toIntArray())
    }

    /**
     * Ridge [nth] of hill [hill]: 0 the mountain itself, then those behind it. The brush draws it [from] to [to]
     * seconds after the hill's thread has left. It begins [inner] of the mountain's width further out than the mountain,
     * its ends lie [level] of the mountain's height above the foot and its summits up to [high] of it above that.
     */
    private class Ridge(
        val hill: Int, val nth: Int, val outline: FloatArray, val level: Float, val high: Float, val inner: Float,
        val from: Float, val to: Float,
    )

    private fun ridges(dice: java.util.Random): List<Ridge> {
        fun random(from: Float, to: Float) = from + (to - from) * dice.nextFloat()
        /** A summit at [at] of the way out, its two flanks unequal, round or sharp. */
        class Summit(val at: Float, val tall: Float, val before: Float, val after: Float, val power: Float)
        fun outline(hill: Int): FloatArray {
            val round = dice.nextBoolean()
            fun power(sharp: Boolean) = if (sharp) random(1.05f, 1.25f) else random(1.8f, 2.2f)
            val summits = if (hill == 2) {
                val at = random(0.2f, 0.4f)
                listOf(
                    Summit(at, 1f, random(0.2f, 0.3f), random(0.25f, 0.35f), 2f),
                    Summit(at + random(0.35f, 0.45f), random(0.5f, 0.75f), random(0.15f, 0.25f), random(0.2f, 0.3f), 2f),
                )
            } else {
                // The main summit leans, with one lower shoulder on one side and a long run-out to the foot.
                val at = random(0.26f, 0.4f)
                val lean = if (dice.nextBoolean()) 1f else -1f
                val beside = (at + lean * random(0.17f, 0.24f)).coerceAtLeast(0.12f)
                listOf(
                    Summit(at, 1f, random(0.13f, 0.19f), random(0.2f, 0.3f), power(!round)),
                    Summit(beside, random(0.45f, 0.65f), random(0.08f, 0.13f), random(0.1f, 0.18f), power(round)),
                )
            }
            val turn = dice.nextFloat() * 6f
            return FloatArray(RIDGE_COLUMNS) { c ->
                val q = c / (RIDGE_COLUMNS - 1f)
                var h = 0f
                for (k in summits) h = maxOf(h, k.tall * exp(-(abs(q - k.at) / if (q < k.at) k.before else k.after).pow(k.power)))
                h += 0.018f * sin(q * 31f + turn) * sin(q * 13f + turn) + 0.008f * sin(q * 67f + 2f * turn)
                // Every ridge begins and ends at its level.
                h.coerceIn(0f, 1f) * InkAwake.smooth(0f, 0.14f, q) * InkAwake.smooth(0f, 0.3f, 1f - q)
            }
        }
        val all = (0..2).flatMap { hill ->
            if (hill == 2) listOf(Ridge(hill, 0, outline(hill), 0f, 1f, 0f, NEAR_TIMES[0], NEAR_TIMES[1]))
            else List(3) { n -> Ridge(hill, n, outline(hill), LEVEL[n], RISE[n], INNER[n], FAR_TIMES[2 * n], FAR_TIMES[2 * n + 1]) }
        }
        return all.sortedBy { it.nth == 2 }
    }

    /** Where hill [hill] begins near the drawing and ends far from it, along the way it is drawn; [size] is the drawing's. */
    private fun span(hill: Int, size: Float, cx: Float): Pair<Float, Float> {
        val source = sources.firstOrNull { it.thread == hill }
        val side = source?.side ?: if (hill == 1) -1f else 1f
        val root = source?.let { side * (cx + (strokes[it.stroke].x[it.point] + it.ox - midX) * size) }
        if (hill == 2) return side * ((root ?: 0f) + 0.35f).coerceAtMost(0.75f) to side * NEAR_END
        // Clear of the drawing, as far as that leaves a hill its width.
        val edge = if (hill == 0) rightmost * size else -leftmost * size
        val start = maxOf(edge + 0.02f, (root ?: 0f) + 0.1f).coerceIn(0.32f, 0.56f)
            .coerceAtLeast((root ?: 0f) + 0.04f).coerceAtMost(InkAwake.FAR_END - 0.5f)
        return side * start to side * InkAwake.FAR_END
    }

    /**
     * The height at which the thread of [hill] ends and its first ridge begins: the hill's foot, or so far towards it as
     * the thread's way allows without a step. The ridge goes the rest of the way.
     */
    private fun threadEnd(hill: Int, size: Float, cx: Float, cy: Float): Float {
        val source = sources.firstOrNull { it.thread == hill } ?: return HILL_FOOT[hill]
        val y0 = cy + (strokes[source.stroke].y[source.point] + source.oy - midY) * size
        val x0 = cx + (strokes[source.stroke].x[source.point] + source.ox - midX) * size
        val long = (source.side * (span(hill, size, cx).first - x0)).coerceAtLeast(0.05f)
        return HILL_FOOT[hill].coerceIn(y0 - STEEPEST * long, y0 + STEEPEST * long)
    }

    /** How tall the mountain of [hill] is at [s], [wide] being its width: broad before it is high. It grows slowly. */
    private fun height(hill: Int, wide: Float, s: Float): Float =
        (if (hill == 2) HILL_HIGH[2] else minOf(HILL_HIGH[hill], abs(wide) / BROAD)) *
            // It stands still once the painting goes on over it.
            (1f + 0.06f * (1f - exp(-(minOf(s, InkPainting.FROM) - 18f).coerceAtLeast(0f) / 25f)))

    /** How far the brush has come along [ridge] at [s], 0 to 1. */
    private fun penned(ridge: Ridge, s: Float): Float =
        ((s - InkAwake.BORN[ridge.hill] - ridge.from) / (ridge.to - ridge.from)).coerceIn(0f, 1f)

    /** The hill that point [v] of [threads] belongs to; below zero for a thread, [PAINTED] for the painting. */
    fun hillOf(v: Int): Int = if (v < 3 * THREAD_POINTS) -1 else if (v >= paintFirst) PAINTED else ridges[(v - 3 * THREAD_POINTS) / RIDGE_POINTS].hill

    /** The stroke of [painting] that point [v] of [threads] belongs to, or below zero. */
    fun strokeOf(v: Int): Int = if (v < paintFirst) -1 else (v - paintFirst) / PAINT_POINTS

    /** Whether point [v] of [threads] was changed by the last [write]. */
    fun changedAt(v: Int): Boolean = when (val hill = hillOf(v)) {
        PAINTED -> paintChanged[strokeOf(v)]
        -1 -> changed[v / THREAD_POINTS]
        else -> changed[3 + hill]
    }

    /** Writes both meshes as they are at [time]. */
    fun write(time: AwakeTime) {
        val s = time.waySec
        val home = InkAwake.home(time)
        val size = InkAwake.size(s, home)
        val (cx, cy) = InkAwake.middle(midX, midY, s, home)
        wave(s, size, cx, cy, 1f - home)
        writeLine(time, s, size, cx, cy, home)
        writeScene(time, s, size, cx, cy, 1f - home)
    }

    /**
     * The waves at every point of the line, and their mean over all of it, which is taken off again: the line moves
     * everywhere and the drawing as a whole nowhere.
     */
    private fun wave(s: Float, size: Float, cx: Float, cy: Float, away: Float) {
        var sumX = 0f; var sumY = 0f; var count = 0
        for ((i, stroke) in strokes.withIndex()) {
            val anchor = anchors[i]
            for (p in stroke.x.indices) {
                val x = cx + ((anchor?.get(0) ?: stroke.x[p]) - midX) * size
                val y = cy + ((anchor?.get(1) ?: stroke.y[p]) - midY) * size
                val dx = InkAwake.waveX(x, y, s) * away; val dy = InkAwake.waveY(x, y, s) * away
                waveX[i][p] = dx; waveY[i][p] = dy
                sumX += dx; sumY += dy; count++
            }
        }
        meanX = if (count == 0) 0f else sumX / count
        meanY = if (count == 0) 0f else sumY / count
        for (i in strokes.indices) for (p in waveX[i].indices) { waveX[i][p] -= meanX; waveY[i][p] -= meanY }
    }

    /** Half the width of the ink at place [p] of stroke [i], full of ink or not, before it swells. */
    private fun radius(i: Int, p: Int, s: Float, home: Float): Float = strokes[i].r[p] *
        (InkAwake.mix(0.9f, 1f, home) + InkAwake.filled(alongStart[i] + along[i][p], whole, s) * body[i][p] * (1f - home))

    /** Half the width of the ink as it is drawn: [radius] in the drawing's size, swollen by the wave that passes. */
    private fun drawn(i: Int, p: Int, s: Float, home: Float, size: Float, cx: Float, cy: Float): Float {
        val anchor = anchors[i]
        val x = cx + ((anchor?.get(0) ?: strokes[i].x[p]) - midX) * size
        val y = cy + ((anchor?.get(1) ?: strokes[i].y[p]) - midY) * size
        return radius(i, p, s, home) * size * InkAwake.mix(InkAwake.swell(x, y, s), 1f, home)
    }

    /** At the end the whole line runs out sideways after the three. */
    private fun spread(time: AwakeTime): Float =
        InkAwake.smooth(0.2f, 2.4f, time.revealSec) * 2.2f * (1f - InkAwake.home(time))

    private fun writeLine(time: AwakeTime, s: Float, size: Float, cx: Float, cy: Float, home: Float) {
        var v = 0
        val spread = spread(time)
        val color = FloatArray(3)
        for ((i, stroke) in strokes.withIndex()) {
            val n = stroke.x.size
            fun px(p: Int): Float = cx + (stroke.x[p] - midX) * size + waveX[i][p]
            fun py(p: Int): Float = cy + (stroke.y[p] - midY) * size + waveY[i][p]
            fun put(x: Float, y: Float, u: Float, across: Float, alpha: Float) {
                line.put(v++, x + (x - cx) * spread, y, u, across, color, alpha)
            }
            fun tone(p: Int) {
                // Grey where the brush was wet and black where it rested.
                val wet = 0.5f + 0.5f * sin(stroke.x[p] * 23f + stroke.y[p] * 31f + 0.33f * s)
                for (k in 0..2) color[k] = INK[k] + (WET[k] - INK[k]) * wet * InkAwake.smooth(8f, 14.5f, s)
            }
            fun u(p: Int): Float = mirrored((alongStart[i] + along[i][p]) / TEXTURE_METRES)
            fun half(p: Int): Float = drawn(i, p, s, home, size, cx, cy) / CORE
            /** A round end or a whole drop: [turn] radians of rim from [start] on. */
            fun fan(p: Int, r: Float, start: Float, turn: Float, corners: Int, rim: Int) {
                val x = px(p); val y = py(p); val at = u(p)
                put(x, y, at, 0.5f, DARK)
                for (k in 0 until rim) {
                    val a = start + turn * k / corners
                    put(x + cos(a) * r, y + sin(a) * r, at, 0f, DARK)
                }
            }
            if (n == 1) {
                tone(0)
                fan(0, half(0), 0f, TURN, fineness.drop, fineness.drop)
                continue
            }
            for (p in 0 until n) {
                tone(p)
                normal(i, p)
                val turn = if (flipped[i][p]) -1f else 1f
                val nx = -tangentY * turn; val ny = tangentX * turn
                val half = half(p)
                put(px(p) + nx * half, py(p) + ny * half, u(p), 0f, DARK)
                put(px(p) - nx * half, py(p) - ny * half, u(p), 1f, DARK)
            }
            // The round ends: half a circle from one side to the other, around the outer side.
            for (end in 0..1) {
                val p = if (end == 0) 0 else n - 1
                tone(p)
                normal(i, p)
                val outX = if (end == 0) -tangentX else tangentX
                val outY = if (end == 0) -tangentY else tangentY
                fan(p, half(p), atan2(outY, outX) - 0.5f * PI.toFloat(), PI.toFloat(), fineness.cap, fineness.cap + 1)
            }
            for (p in corners[i]) {
                tone(p)
                fan(p, JOIN * half(p), 0f, TURN, fineness.drop, fineness.drop)
            }
        }
    }

    private var tangentX = 1f
    private var tangentY = 0f

    /** The way the line runs at place [p] of stroke [i] as drawn, into [tangentX] and [tangentY]. */
    private fun normal(i: Int, p: Int) {
        val stroke = strokes[i]
        val reach = reaches[i][p]
        val before = (p - reach).coerceAtLeast(0); val after = (p + reach).coerceAtMost(stroke.x.size - 1)
        val x = stroke.x[after] + waveX[i][after] - stroke.x[before] - waveX[i][before]
        val y = stroke.y[after] + waveY[i][after] - stroke.y[before] - waveY[i][before]
        val long = hypot(x, y)
        if (long > 1e-6f) { tangentX = x / long; tangentY = y / long } else { tangentX = 1f; tangentY = 0f }
    }

    private fun writeScene(time: AwakeTime, s: Float, size: Float, cx: Float, cy: Float, away: Float) {
        if (strokes.isEmpty()) return
        val breath = InkAwake.breath(time)
        // Home again, or as the world opens, they draw back into the line or go out beyond it.
        val drawnBack = if (time.returnSec >= 0f) 1f - InkAwake.smooth(0f, InkAwake.HOME, time.returnSec) else time.returnFade
        val spread = spread(time)
        val color = FloatArray(3)
        for (part in 0 until 6) {
            // Nothing is written for a thread or hill that is not born; one written before is emptied once.
            val t = part % 3
            val born = s >= InkAwake.BORN[t] && sources.any { it.thread == t }
            changed[part] = born || grown[part]
            if (!born && grown[part]) {
                if (part < 3) empty(t * THREAD_POINTS, THREAD_POINTS)
                else for ((k, ridge) in ridges.withIndex()) if (ridge.hill == t && ridge.nth < 2) empty(3 * THREAD_POINTS + k * RIDGE_POINTS, RIDGE_POINTS)
            }
            grown[part] = born
        }
        // Every ridge's place first: what stands nearer covers what is behind it.
        for ((k, ridge) in ridges.withIndex()) if (grown[3 + ridge.hill]) place(k, ridge, s, size, cx, cy, away, spread)
        for ((k, ridge) in ridges.withIndex()) {
            if (ridge.nth < 2 && grown[3 + ridge.hill]) writeRidge(k, ridge, s, breath * 0.9f, drawnBack, color)
        }
        writePainting(time, breath * 0.9f, drawnBack.coerceIn(0f, 1f), color)
        for (source in sources) if (grown[source.thread]) writeThread(source, s, size, cx, cy, away, breath, drawnBack, spread, color)
    }

    /** Only the stroke in work is written; its tip is wet, darker and fuller, and runs on. */
    private fun writePainting(time: AwakeTime, tinted: Float, shown: Float, color: FloatArray) {
        val answered = maxOf(time.answerSec, time.revealSec)
        // A change of the answer's colour or of the way home touches every stroke that is there.
        val look = tinted * 7f + shown
        val restyled = look != paintLook
        paintLook = look
        for ((k, stroke) in painting.withIndex()) {
            val pen = stroke.drawn(time.waySec, answered)
            paintChanged[k] = pen != paintDrawn[k] || (restyled && pen > 0f)
            if (!paintChanged[k]) continue
            paintDrawn[k] = pen
            val first = paintFirst + k * PAINT_POINTS
            val length = stroke.length
            var low = 0
            var nx = 0f; var ny = 1f
            for (c in 0 until PaintStroke.POINTS) {
                val q = minOf(c / (PaintStroke.POINTS - 1f), pen)
                val at = q * (PaintStroke.POINTS - 1)
                low = at.toInt().coerceAtMost(PaintStroke.POINTS - 2)
                val x = InkAwake.mix(stroke.x[low], stroke.x[low + 1], at - low)
                val y = InkAwake.mix(stroke.y[low], stroke.y[low + 1], at - low)
                val tx = stroke.x[low + 1] - stroke.x[low]; val ty = stroke.y[low + 1] - stroke.y[low]
                val long = hypot(tx, ty)
                if (long > 1e-6f) { nx = -ty / long; ny = tx / long }
                val wet = if (pen >= 1f || pen <= 0f) 0f else 1f - InkAwake.smooth(0.01f, 0.07f, (pen - q) * length)
                val body = stroke.half * (0.45f + 0.55f * InkAwake.smooth(0f, 0.2f, minOf(q, 1f - q)))
                val half = InkAwake.mix(body, maxOf(WET_HALF, stroke.half * 1.5f), wet) / CORE
                val alpha = if (pen <= 0f) 0f else InkAwake.mix(stroke.strength, DARK, wet) * shown
                for (i in 0..2) color[i] = InkAwake.mix(INK[i], TINT[1][i], tinted)
                val u = mirrored((q * length + k * 0.37f) / TEXTURE_METRES)
                threads.put(first + c * 2, x + nx * half, y + ny * half, u, 0f, color, alpha)
                threads.put(first + c * 2 + 1, x - nx * half, y - ny * half, u, 1f, color, alpha)
            }
        }
    }

    private fun empty(first: Int, count: Int) {
        for (v in first until first + count) threads.colors[v * 4 + 3] = 0f
    }

    /** The paler and finer of ridge [n], 0 the nearest; before the nearest one, the end of its thread. */
    private fun halfOf(n: Int): Float = if (n < 0) 0.0035f else LINE_HALF[n]
    private fun strengthOf(n: Int): Float = if (n < 0) 0.75f else LINE_STRONG[n]

    /** How far the thread of [source] is drawn aside at its end while the line runs out; its mountain begins there. */
    private fun pulledAt(x0: Float, rootX: Float, cx: Float, spread: Float, u: Float): Float {
        val pulled = (x0 + rootX - cx) * spread
        return pulled * (1f - InkAwake.smooth(0f, maxOf(0.3f, 2f * abs(pulled)), u))
    }

    /** Where ridge [k] lies at [s], the whole of it, drawn or not. */
    private fun place(k: Int, ridge: Ridge, s: Float, size: Float, cx: Float, cy: Float, away: Float, spread: Float) {
        val t = ridge.hill
        val (near, far) = span(t, size, cx)
        val wide = far - near
        val tall = height(t, wide, s)
        val source = sources.first { it.thread == t }
        // A mountain stands where its thread arrives, so that no stair leads down to it; the near ground stays below.
        val foot = if (t == 2) HILL_FOOT[t] else threadEnd(t, size, cx, cy).coerceAtMost(HIGHEST_FOOT)
        val from: Float; val to: Float; val before: Float; var joined = 0f
        if (ridge.nth == 0) {
            from = near
            // The near ground goes on across the bottom to the other side.
            to = if (t == 2) -source.side * NEAR_END else far
            before = (threadEnd(t, size, cx, cy) - foot) / tall
            val x0 = cx + (strokes[source.stroke].x[source.point] + source.ox * (1f - InkAwake.smooth(0f, 0.2f, spread)) - midX) * size
            joined = pulledAt(x0, waveX[source.stroke][source.point], cx, spread, (source.side * (near - x0)).coerceAtLeast(0.05f))
        } else {
            // Behind: it begins further out and reaches further.
            from = far - source.side * (if (ridge.nth == 2) 0.12f else -0.04f)
            to = near + wide * ridge.inner
            before = ridge.level
        }
        for (c in 0 until RIDGE_COLUMNS) {
            val q = c / (RIDGE_COLUMNS - 1f)
            // Outlines run from the drawing outwards, the brush behind a mountain comes back inwards.
            val up = ridge.outline[if (ridge.nth == 0) c else RIDGE_COLUMNS - 1 - c]
            val x = InkAwake.mix(from, to, q)
            val base = foot + tall *
                (InkAwake.mix(before, ridge.level, InkAwake.smooth(0f, if (t == 2) 0.45f else 0.3f, q)) + ridge.high * up)
            ridgeX[k][c] = x + joined * (1f - InkAwake.smooth(0f, 0.25f, q))
            // It floats a little on the same water as the line.
            ridgeY[k][c] = base + 0.45f * InkAwake.waveY(x, base, s) * away
        }
        ridgeTall[k] = tall
        ridgeFoot[k] = foot
    }

    /** The height of the highest ridge that stands before ridge [k] at [x]: below it lies that mountain's body. */
    private fun cover(k: Int, x: Float): Float {
        val ridge = ridges[k]
        var top = -Float.MAX_VALUE
        for ((n, other) in ridges.withIndex()) {
            val nearer = (other.hill == ridge.hill && other.nth < ridge.nth) || (other.hill == 2 && ridge.hill != 2)
            if (!nearer || !grown[3 + other.hill]) continue
            val xs = ridgeX[n]; val ys = ridgeY[n]
            for (c in 0 until RIDGE_COLUMNS - 1) {
                val a = xs[c]; val b = xs[c + 1]
                if ((x - a) * (x - b) > 0f) continue
                val y = if (abs(b - a) < 1e-6f) maxOf(ys[c], ys[c + 1]) else InkAwake.mix(ys[c], ys[c + 1], (x - a) / (b - a))
                top = maxOf(top, y)
            }
        }
        return top
    }

    private fun writeRidge(k: Int, ridge: Ridge, s: Float, tinted: Float, drawnBack: Float, color: FloatArray) {
        val t = ridge.hill
        val n = ridge.nth
        val first = 3 * THREAD_POINTS + k * RIDGE_POINTS
        val xs = ridgeX[k]; val ys = ridgeY[k]
        val tall = ridgeTall[k]
        val foot = ridgeFoot[k]
        val pen = penned(ridge, s) * drawnBack
        val step = abs(xs[RIDGE_COLUMNS - 1] - xs[0]) / (RIDGE_COLUMNS - 1)
        var nx = 0f; var ny = 1f
        for (c in 0 until RIDGE_COLUMNS) {
            val q = minOf(c / (RIDGE_COLUMNS - 1f), pen)
            val at = q * (RIDGE_COLUMNS - 1)
            val low = at.toInt().coerceAtMost(RIDGE_COLUMNS - 2)
            val x = InkAwake.mix(xs[low], xs[low + 1], at - low)
            val y = InkAwake.mix(ys[low], ys[low + 1], at - low)
            // The line's two sides, across the way it runs, the first of them above.
            val a = (low - 1).coerceAtLeast(0); val b = (low + 2).coerceAtMost(RIDGE_COLUMNS - 1)
            val way = if (xs[b] >= xs[a]) 1f else -1f
            val tx = (xs[b] - xs[a]) * way; val ty = (ys[b] - ys[a]) * way
            val long = hypot(tx, ty)
            if (long > 1e-5f) { nx = -ty / long; ny = tx / long }
            val turned = InkAwake.smooth(0f, 0.15f, q)
            // Light falls from the upper left: thick where a flank is in shadow, a hair where the light lies on it.
            val shade = InkAwake.smooth(-0.45f, 0.35f, -ty / maxOf(abs(tx), 1e-4f))
            val broad = InkAwake.mix(1f, 0.35f + 1.05f * shade, turned) * (1f + 0.18f * sin(q * 23f + n * 2f + t))
            // Where the light is strongest the dry brush breaks off.
            val dry = InkAwake.smooth(0.25f, 0.6f, sin(q * 43f + n * 3f + t) * sin(q * 17f + 2f * t)) * (1f - shade) * turned
            // The brush's tip narrows where it is at work.
            val tip = if (pen >= 1f) 1f else 0.3f + 0.7f * InkAwake.smooth(0f, 0.08f, pen - q)
            val half = InkAwake.mix(halfOf(n - 1), halfOf(n), turned) * broad * tip / CORE
            // Mist drifts at the feet and leaves bare paper.
            val low0 = 1f - InkAwake.smooth(0.08f, 0.4f, (y - foot) / tall)
            val drift = InkAwake.smooth(0.3f, 0.85f, 0.5f + 0.5f * sin(x * 8f - minOf(s, InkPainting.FROM) * 0.5f + t * 2f + n))
            val clear = 1f - 0.9f * low0 * drift * InkAwake.smooth(17f, 24f, minOf(s, InkPainting.FROM)) *
                (if (n == 0) InkAwake.smooth(0.1f, 0.3f, q) else 1f) * (if (t == 2) 0.5f else 1f)
            // The last ridge's end dies away.
            val last = n == (if (t == 2) 0 else 2)
            val top = maxOf(cover(k, x - step), cover(k, x), cover(k, x + step))
            val open = InkAwake.smooth(0.004f, 0.016f, y - top)
            val there = if (pen <= 0f) 0f else InkAwake.mix(strengthOf(n - 1), strengthOf(n), turned) *
                (if (last) InkAwake.smooth(0f, 0.15f, 1f - q) else 1f) * clear * open
            // The veil hangs from the ridge to the middle of the mountain, and never into a nearer one.
            // Where the mountain's line begins it comes in softly, without an upright edge.
            val inside = InkAwake.smooth(0f, 0.3f, q)
            // Nor has it an upright edge where the brush is or where the ridge ends.
            val soft = inside * InkAwake.smooth(0f, 0.25f, 1f - q) * (if (pen >= 1f) 1f else InkAwake.smooth(0f, 0.2f, pen - q))
            val veil = maxOf(y - (0.012f + 0.5f * (y - foot).coerceAtLeast(0f)) * inside, minOf(y, top))
            // Seen from where the person sits it lies just where it would on the sheet; only the two eyes part the ridges.
            val depth = DEPTH_EACH * InkAwake.mix((n - 1).coerceAtLeast(0).toFloat(), n.toFloat(), turned)
            val farther = 1f + depth / SEEN_FROM
            val u = mirrored((q * abs(xs[RIDGE_COLUMNS - 1] - xs[0]) + t + n * 0.37f) / TEXTURE_METRES)
            fun put(row: Int, wide: Float, high: Float, across: Float, alpha: Float) {
                threads.put(first + c * RIDGE_ROWS + row, wide * farther, EYE_Y + (high - EYE_Y) * farther, u, across, color, alpha, -depth)
            }
            for (i in 0..2) color[i] = InkAwake.mix(INK[i], TINT[t][i], tinted)
            put(0, x + nx * half, y + ny * half, 0f, there * (1f - 0.8f * dry))
            put(1, x - nx * half, y - ny * half, 1f, there * (1f - 0.8f * dry))
            for (i in 0..2) color[i] = InkAwake.mix(HAZE[i], TINT[t][i], tinted)
            put(2, x, y, 0.5f, VEIL * there * soft)
            put(3, x, veil, 0.5f, 0f)
        }
    }

    private val pathX = FloatArray(COLUMNS)
    private val pathY = FloatArray(COLUMNS)

    private fun writeThread(
        source: InkAwake.Source, s: Float, size: Float, cx: Float, cy: Float, away: Float, breath: Float,
        drawnBack: Float, spread: Float, color: FloatArray,
    ) {
        val t = source.thread
        val stroke = strokes[source.stroke]
        val root = drawn(source.stroke, source.point, s, 1f - away, size, cx, cy) / CORE
        // A dot's thread leaves from its rim; as the line runs out at the end it goes back to the middle.
        val x0 = cx + (stroke.x[source.point] + source.ox * (1f - InkAwake.smooth(0f, 0.2f, spread)) - midX) * size
        val y0 = cy + (stroke.y[source.point] + source.oy - midY) * size
        val side = source.side
        // To where its hill begins; the longer the way down or up to it, the longer the thread takes it: never a step.
        val y1 = threadEnd(t, size, cx, cy)
        val begins = side * span(t, size, cx).first
        val long = (begins - side * x0).coerceAtLeast(0.05f)
        val head = InkAwake.run(t, s) * drawnBack
        val rootX = waveX[source.stroke][source.point]; val rootY = waveY[source.stroke][source.point]
        // The line runs out sideways and takes the root with it; further out the thread follows less and less.
        // A short thread, too, has left the root's wave behind where its mountain begins.
        val reach = minOf(0.2f, long)
        for (c in 0 until COLUMNS) {
            val w = minOf(c / (COLUMNS - 1f), head)
            val u = long * w
            val x = x0 + side * u
            val calm = 0.008f * sin(u * 14f - minOf(s, InkPainting.FROM) * 1.7f + t * 2f + side) * InkAwake.smooth(0f, 0.2f, u) * (1f - InkAwake.smooth(0.7f, 1f, w))
            val y = InkAwake.mix(y0, y1, InkAwake.smooth(0f, 1f, w)) + calm
            // At the root it moves as the line does there; further on as the water where it is, at its end as its ridge.
            val own = InkAwake.smooth(0f, reach, u)
            val end = InkAwake.smooth(0.7f, 1f, w)
            val dx = InkAwake.mix(rootX, (InkAwake.waveX(x, y, s) * away - meanX) * (1f - end), own)
            val dy = InkAwake.mix(rootY, InkAwake.mix(InkAwake.waveY(x, y, s) * away - meanY, 0.45f * InkAwake.waveY(x, y1, s) * away, end), own)
            pathX[c] = x + dx + pulledAt(x0, rootX, cx, spread, u)
            pathY[c] = y + dy
        }
        var nx = 0f; var ny = 1f
        for (c in 0 until COLUMNS) {
            val w = minOf(c / (COLUMNS - 1f), head)
            val u = long * w
            val before = (c - 1).coerceAtLeast(0); val after = (c + 1).coerceAtMost(COLUMNS - 1)
            val tx = (pathX[after] - pathX[before]) * side; val ty = (pathY[after] - pathY[before]) * side
            val l = hypot(tx, ty)
            if (l > 1e-5f) { nx = -ty / l; ny = tx / l }
            // It leaves inside the line's own width and draws in to a hair, as a brush lifts; no step and no wedge. Before
            // the hill the brush is pressed down again.
            val taper = 1f - InkAwake.smooth(0f, TAPER, u)
            val press = InkAwake.smooth(0.75f, 1f, w) * InkAwake.smooth(0.16f, 0.3f, u)
            val half = InkAwake.mix(HAIR, maxOf(HAIR, 0.72f * root), taper * taper) + (halfOf(-1) / CORE - HAIR) * press
            val black = 1f - InkAwake.smooth(0.05f, 0.3f, u)
            val alpha = InkAwake.mix(strengthOf(-1), DARK, black)
            for (k in 0..2) color[k] = InkAwake.mix(INK[k], TINT[t][k], breath * InkAwake.smooth(0.05f, 0.4f, u))
            for (row in 0 until ROWS) {
                val off = TOP[row] * half
                threads.put(
                    t * THREAD_POINTS + c * ROWS + row, pathX[c] + nx * off, pathY[c] + ny * off,
                    mirrored((u + t * 0.31f) / TEXTURE_METRES), ACROSS[row], color, if (head > 0f) alpha * drawnBack.coerceIn(0f, 1f) else 0f,
                )
            }
        }
    }

    private fun mirrored(along: Float): Float {
        val m = abs(along) % 2f
        return if (m <= 1f) m else 2f - m
    }

    companion object {
        /** So much of a ribbon's half width is full ink; around that the edge creeps. */
        const val CORE = 0.62f
        private const val SEGMENT = 0.007f
        /** A line is not cut into longer pieces than this: a curve would show its corners. */
        private const val MOST_STEP = 0.03f
        private const val MOST_TRIANGLES = 16_000
        private val FINENESS = arrayOf(Fineness(6, 12), Fineness(3, 8), Fineness(2, 8))
        const val COLUMNS = 56
        private const val ROWS = 5
        const val THREAD_POINTS = COLUMNS * ROWS
        private const val RIDGE_COLUMNS = 96
        /** Two mountains with two ridges behind each, and the near ground. */
        private const val RIDGES = 7
        /** The farthest two are only the pattern of the far range that the painting draws. */
        private const val RIDGES_DRAWN = 5
        private const val PAINT_POINTS = PaintStroke.POINTS * 2
        const val PAINTED = 3
        private const val WET_HALF = 0.0055f
        /** Two along the ridge's line and two down its veil. */
        private const val RIDGE_ROWS = 4
        private const val RIDGE_POINTS = RIDGE_COLUMNS * RIDGE_ROWS
        private const val SCENE_TRIANGLES = 3 * (COLUMNS - 1) * (ROWS - 1) * 2 + RIDGES * (RIDGE_COLUMNS - 1) * 4
        /** A small thing that moves as one is no wider than this on the sheet. */
        private const val SMALL = 0.05f
        private const val TAPER = 0.16f
        /** A line that turns by more than some fifty degrees turns sharply. */
        private const val SHARP = 0.6f
        /** The dab there is a little smaller than the line, which is narrower in its turn. */
        private const val JOIN = 0.82f
        private const val TEXTURE_METRES = 0.16f
        private const val DARK = 0.99f
        private const val TURN = (2.0 * PI).toFloat()
        /** The person's eye, seen from the sheet's middle: so high above it and so far before it. */
        private val EYE_Y = ContractToWorldTransform.REFERENCE_EYE_WORLD.y - ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.y
        private val SEEN_FROM = ContractToWorldTransform.REFERENCE_EYE_WORLD.z - ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.z

        /** Linear colours: pine soot ink, its wet grey, and what the far parts take when the answer is there. */
        private val INK = floatArrayOf(0.003f, 0.0025f, 0.002f)
        private val WET = floatArrayOf(0.012f, 0.01f, 0.008f)
        private val TINT = arrayOf(floatArrayOf(0.13f, 0.21f, 0.23f), floatArrayOf(0.08f, 0.19f, 0.16f), floatArrayOf(0.06f, 0.155f, 0.10f))

        private val TOP = floatArrayOf(1f, 0.5f, 0f, -0.5f, -1f)
        private val ACROSS = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)

        /** Of the far hill, the middle one and the near ground: foot, and the height of the mountain. */
        private val HILL_FOOT = floatArrayOf(-0.16f, -0.27f, -0.66f)
        private val HILL_HIGH = floatArrayOf(0.36f, 0.33f, 0.12f)
        /** A mountain is so many times as wide as it is high. */
        private const val BROAD = 3f
        private const val HIGHEST_FOOT = 0.12f
        /** Of a mountain and the two ridges behind it: where the ends lie, how high the summits, how far in, when drawn. */
        private val LEVEL = floatArrayOf(0f, 0.5f, 1f)
        private val RISE = floatArrayOf(1f, 0.68f, 0.5f)
        private val INNER = floatArrayOf(0f, 0.2f, 0.3f)
        private val FAR_TIMES = floatArrayOf(2.2f, 5.5f, 5.5f, 9f, 14f, 30f)
        private val NEAR_TIMES = floatArrayOf(2.2f, 7f)
        private const val NEAR_END = 0.9f
        /** A thread falls or rises no more than so much of its way. */
        private const val STEEPEST = 0.4f
        /** Farther ridges are finer and paler. */
        private val LINE_HALF = floatArrayOf(0.0062f, 0.004f, 0.0028f)
        private val LINE_STRONG = floatArrayOf(0.95f, 0.55f, 0.36f)
        /** The light veil under a ridge's line, of the line's strength. */
        private const val VEIL = 0.48f
        /** The veil before the answer's colour: a light blue-green grey. */
        private val HAZE = floatArrayOf(0.07f, 0.1f, 0.1f)
        private const val DEPTH_EACH = 0.04f
        private const val HAIR = 0.0022f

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
    private var threadStrength = -1f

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
        val restrength = ofThreads != threadStrength
        threadStrength = ofThreads
        for (part in 0..1) {
            val buffer = if (part == 0) made.threads else made.line
            val strength = if (part == 0) ofThreads else ofLine
            for (v in 0 until buffer.vertices) {
                // A thread's and a hill's points lie together; what did not change stays as it is in the buffer.
                if (part == 0 && !made.changedAt(v) && !(restrength && made.hillOf(v) == AwakeShape.PAINTED)) { at += FLOATS; continue }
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
                .boundingBox(BoundingBox(Vector3.ZERO, Vector3(REACH, REACH, 0.4f)))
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
     * A brush line's cross section, white with its own cover: full in the middle, with an edge that has crept along the
     * fibres, smoothly and without teeth, and nothing outside it.
     */
    private fun brushPicture(): Bitmap {
        val wide = 512
        val high = 64
        val dice = java.util.Random(529)
        fun noise(every: Int): FloatArray {
            val knots = FloatArray(wide / every + 2) { dice.nextFloat() * 2f - 1f }
            return FloatArray(wide) { x -> InkAwake.mix(knots[x / every], knots[x / every + 1], InkAwake.smooth(0f, every.toFloat(), (x % every).toFloat())) }
        }
        val edges = Array(2) { arrayOf(noise(47), noise(19)) }
        val pixels = IntArray(wide * high)
        for (x in 0 until wide) for (y in 0 until high) {
            val across = (y + 0.5f) / high * 2f - 1f
            val e = edges[if (across < 0f) 0 else 1]
            val edge = AwakeShape.CORE + 0.06f * e[0][x] + 0.025f * e[1][x]
            val cover = (1f - InkAwake.smooth(edge - 0.1f, edge + 0.1f, abs(across))) * (0.98f + 0.02f * dice.nextFloat())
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
        threadStrength = -1f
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
