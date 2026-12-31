package dev.inkweaver.app.content

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.ChoiceWordFont
import dev.inkweaver.app.paint.EnvironmentOrder
import dev.inkweaver.app.paint.InkPiece
import dev.inkweaver.app.paint.InkShape
import dev.inkweaver.app.paint.Painter
import dev.inkweaver.app.paint.WorldTextures
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.touch.BeingSpace
import dev.inkweaver.app.touch.HandRay
import dev.inkweaver.app.touch.dot
import dev.inkweaver.app.touch.cross
import dev.inkweaver.app.touch.length
import dev.inkweaver.app.touch.minus
import dev.inkweaver.app.touch.plus
import dev.inkweaver.app.touch.times
import dev.inkweaver.app.touch.unit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** The one line that lies on the paper itself is drawn by the sheet; this says when. */
internal object SheetWords {
    var show by mutableStateOf(false)
}

/** How far the line is written, 0 to 1, [seconds] after it began. */
internal fun written(seconds: Float): Float = (seconds / WRITE_S).coerceIn(0f, 1f)

internal const val WRITE_S = 1.2f
internal const val WORD_FADE_SEC = 0.6f
private const val GO_S = WORD_FADE_SEC

/**
 * A line of the first visit that floats in the air: a small brush glyph over the words and a square of vermilion as the
 * full stop. It is written from left to right and goes as ink that thins out in water. One at a time.
 */
internal class GuideWords(parent: Entity, private val desk: DrawOrderGroup, private val world: DrawOrderGroup) : AutoCloseable {
    private val holder = Entity().apply { setName("GuideWords") }.also { parent.addChild(it) }
    private val sampler by lazy { WorldTextures.makeClampSampler() }
    private val pictures = HashMap<Pair<Step, Boolean>, Picture>()
    private var shown: Shown? = null
    /**
     * The line standing with ink on it. A line that is fading is not this, nor is the next one until the fade has
     * ended and it has been drawn for a frame (age 0 is still blank).
     */
    val standing: Step? get() = shown?.takeIf { it.gone == 0f && it.age > 0f }?.step
    private var serial = 0
    /** Where the line about the resting hand is drawn, with its thread: a hand there rests on the being. */
    var spot: GuideSpot? = null
        private set

    private class Picture(val texture: TextureResource, val width: Int, val height: Int)

    private class Shown(val step: Step, val at: P3, val strips: List<InkPiece>, var thread: InkPiece?) {
        var reach = P3(0f, 0f, 0f)
        var from = P3(0f, 0f, 0f)
        /** Which way the words face, half their size, and where the thread ended when it was last built. */
        var normal = P3(0f, 0f, 1f)
        var half = 0f to 0f
        var end = P3(0f, 0f, 0f)
        var age = 0f
        var gone = 0f
        var drift = P3(0f, 0f, 0f)
        var threadBase = P3(0f, 0f, 0f)
        /** The example of a line, running over the grass. */
        var dash: List<InkPiece> = emptyList()
    }
    private var dashRun = false

    /**
     * [step] is the line to be seen, or none. It stands at [at] and follows it; at the desk it is ink, with a thin line
     * down to [tip], in the world cream. The words about the resting hand have their thread in the world too, down to
     * [tip] on the being, where it ends in a dot. [eye] is the person's. [atOnce]: it makes way now, without fading.
     */
    fun frame(dt: Float, step: Step?, at: P3?, tip: P3?, eye: P3, inDesk: Boolean, atOnce: Boolean = false) {
        if (atOnce) {
            shown?.let(::drop)
            shown = null
            return
        }
        val old = shown
        if (old != null) {
            val stays = old.step == step && at != null
            if (stays) {
                old.age += dt
                old.gone = maxOf(0f, old.gone - dt / GO_S)
                old.drift = at!! - old.at
                if (old.step == Step.HAND && tip != null) follow(old, at, tip, eye)
            } else old.gone += dt / GO_S
            if (old.gone >= 1f) { drop(old); shown = null } else paint(old)
        }
        if (shown == null && step != null && at != null) shown = make(step, at, tip, eye, inDesk)?.also { paint(it) }
    }

    /** The being goes, and not always as its words do: the thread is drawn anew when its end has moved off. */
    private fun follow(line: Shown, at: P3, tip: P3, eye: P3) {
        val reach = tip - at
        if ((reach - line.reach).length() <= line.reach.length() * THREAD_SLACK) return
        val away = (eye - at).unit() ?: return
        line.thread?.let(::drop)
        line.thread = threadPiece(line.from + line.drift, tip, away, (eye - at).length() * WORLD_EM_PER_M, false)
        line.reach = reach
        line.end = tip
        // It is built where it is now.
        line.threadBase = line.drift
    }

    private fun threadPiece(start: P3, tip: P3, normal: P3, em: Float, inDesk: Boolean): InkPiece {
        val shape = thread(start, tip, normal, em * 0.03f)
        if (!inDesk) dot(shape, tip, normal, em * DOT_EM)
        return piece("guide_thread", shape, inDesk, null)
    }

    /** A small round dot of ink where the thread ends, facing as the words do. */
    private fun dot(shape: InkShape, middle: P3, normal: P3, radius: Float) {
        val right = P3(normal.z, 0f, -normal.x).unit() ?: return
        val up = normal.cross(right)
        val ink = linear(ChoiceWordFont.INK_RGB)
        val rim = (0..DOT_SIDES).map { i ->
            val a = i * 2f * PI.toFloat() / DOT_SIDES
            val p = middle + right * (cos(a) * radius) + up * (sin(a) * radius)
            shape.point(p.x, p.y, p.z, ink, 0.9f)
        }
        val centre = shape.point(middle.x, middle.y, middle.z, ink, 0.9f)
        rim.zipWithNext { a, b -> shape.quad(centre, a, b, centre) }
    }

    private fun paint(line: Shown) {
        val there = 1f - line.gone
        val spread = 1f + 0.08f * line.gone
        // It grows about its own middle and sinks a little as it goes.
        val at = line.drift + line.at * (1f - spread)
        val scale = Vector3(spread, spread, spread)
        val head = written(line.age) * (line.strips.size + SOFT)
        line.strips.forEachIndexed { i, strip ->
            strip.show(((head - i) / SOFT).coerceIn(0f, 1f) * there, Vector3(at.x, at.y - 0.012f * line.gone, at.z), scale)
        }
        // A short dash that runs along its way once: a piece is there while the dash passes it.
        val run = line.age / DASH_S * (1f + DASH_LONG)
        line.dash.forEachIndexed { i, piece ->
            val behind = run - (i + 0.5f) / line.dash.size
            val share = if (behind < 0f || behind > DASH_LONG) 0f else 1f - behind / DASH_LONG
            piece.show(minOf(1f, share * 2f) * there, Vector3(0f, 0f, 0f))
        }
        val moved = line.drift - line.threadBase
        line.thread?.show(written(line.age - WRITE_S * 0.5f) * there, Vector3(moved.x, moved.y, moved.z))
        if (line.step == Step.HAND && line.thread != null) spot = GuideSpot(
            line.at + line.drift, line.normal, line.half.first, line.half.second, line.from + line.drift, line.end + moved,
        )
    }

    private fun make(step: Step, at: P3, tip: P3?, eye: P3, inDesk: Boolean): Shown? {
        val picture = pictures[step to inDesk] ?: picture(step, inDesk)?.also { pictures[step to inDesk] = it } ?: return null
        val away = eye - at
        val normal = away.unit() ?: return null
        val right = P3(normal.z, 0f, -normal.x).unit() ?: return null
        val up = normal.cross(right)
        // The letters are as large to the eye far off as near.
        val em = (if (inDesk) DESK_EM_PER_M else WORLD_EM_PER_M) * away.length()
        val metres = em / EM_PX
        val wide = picture.width * metres
        val high = picture.height * metres
        val strips = (0 until STRIPS).map { i ->
            val shape = InkShape()
            val from = i / STRIPS.toFloat()
            val to = (i + 1) / STRIPS.toFloat()
            fun put(u: Float, v: Float) {
                val p = at + right * ((u - 0.5f) * wide) + up * ((v - 0.5f) * high)
                shape.point(p.x, p.y, p.z, WHITE, 1f)
                shape.uvs += Vector2(u, v)
            }
            put(from, 0f); put(to, 0f); put(to, 1f); put(from, 1f)
            shape.quad(0, 1, 2, 3)
            piece("guide_word_$i", shape, inDesk, picture.texture)
        }
        val start = at - up * (high * 0.5f - PAD_PX * metres * 0.5f)
        val thread = if (tip == null || !inDesk && step != Step.HAND) null else threadPiece(start, tip, normal, em, inDesk)
        val shown = Shown(step, at, strips, thread)
        shown.normal = normal
        shown.half = wide * 0.5f to high * 0.5f
        if (tip != null) { shown.reach = tip - at; shown.from = start; shown.end = tip }
        if (step == Step.PATH && tip != null && !dashRun) {
            dashRun = true
            shown.dash = dash(tip, right)
        }
        return shown
    }

    /** A faint stroke of ink lying at [middle], in pieces from the person's left to their right. */
    private fun dash(middle: P3, right: P3): List<InkPiece> {
        val near = P3(-right.z, 0f, right.x)
        val ink = linear(ChoiceWordFont.INK_RGB)
        fun at(t: Float) = middle + right * ((t - 0.5f) * DASH_WAY_M) + near * (0.12f * sin(t * PI.toFloat()))
        return (0 until DASH_PIECES).map { i ->
            val shape = InkShape()
            val a = at(i / DASH_PIECES.toFloat())
            val b = at((i + 1) / DASH_PIECES.toFloat())
            // Fine at both ends, as a stroke of the brush is.
            fun side(t: Float) = near * (DASH_HALF_M * (0.15f + 0.85f * sin(t * PI.toFloat())))
            val wide = side(i / DASH_PIECES.toFloat())
            val next = side((i + 1) / DASH_PIECES.toFloat())
            for (p in listOf(a + wide, b + next, b - next, a - wide)) shape.point(p.x, p.y, p.z, ink, DASH_ALPHA)
            shape.quad(0, 1, 2, 3)
            piece("guide_dash_$i", shape, false, null)
        }
    }

    /** A thin line of ink, sagging a little, finer at its end. */
    private fun thread(from: P3, to: P3, normal: P3, half: Float): InkShape {
        val shape = InkShape()
        val bend = bend(from, to)
        val ink = linear(ChoiceWordFont.INK_RGB)
        val rows = (0..THREAD_STEPS).map { i ->
            val t = i / THREAD_STEPS.toFloat()
            val p = sag(from, to, t)
            val along = (bend - from) * (1 - t) + (to - bend) * t
            val side = (normal.cross(along).unit() ?: P3(1f, 0f, 0f)) * (half * (1f - 0.5f * t))
            val a = p + side
            val b = p - side
            shape.point(a.x, a.y, a.z, ink, 0.85f) to shape.point(b.x, b.y, b.z, ink, 0.85f)
        }
        rows.zipWithNext { a, b -> shape.quad(a.first, a.second, b.second, b.first) }
        return shape
    }

    private fun piece(name: String, shape: InkShape, inDesk: Boolean, picture: TextureResource?) = InkPiece(
        name, shape, if (inDesk) desk else world, if (inDesk) DESK_ORDER else EnvironmentOrder.MAKING + 3, holder,
        picture, picture?.let { sampler }, onTop = true,
    )

    private fun picture(step: Step, inked: Boolean): Picture? = try {
        val bitmap = lineBitmap(step, inked)
        val texture = WorldTextures.uploadBitmap(bitmap, "inkweaver_guide_word_${serial++}", premultiplied = true)
        Picture(texture, bitmap.width, bitmap.height)
    } catch (_: RuntimeException) {
        null
    }

    private fun drop(piece: InkPiece) {
        piece.release()
        piece.entity.destroy(false)
    }

    private fun drop(line: Shown) {
        if (line.step == Step.HAND) spot = null
        (line.strips + line.dash + listOfNotNull(line.thread)).forEach(::drop)
    }

    override fun close() {
        shown?.let(::drop)
        shown = null
        pictures.values.forEach { it.texture.close() }
        pictures.clear()
        holder.destroy(true)
    }

    private fun lineBitmap(step: Step, inked: Boolean): Bitmap {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = AppFont.face
            textSize = EM_PX
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        val text = paint.measureText(step.words)
        val width = (text + STOP_GAP_PX + STOP_PX + 2 * PAD_PX).toInt()
        val height = (2 * PAD_PX + GLYPH_PX + EM_PX * 1.3f).toInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val baseline = PAD_PX + GLYPH_PX + EM_PX * 0.95f
        val glyph = Path()
        for (stroke in glyph(step)) {
            for (i in stroke.indices step 2) {
                val x = width * 0.5f + stroke[i] * GLYPH_PX * 0.45f
                val y = PAD_PX + GLYPH_PX * 0.5f - stroke[i + 1] * GLYPH_PX * 0.45f
                if (i == 0) glyph.moveTo(x, y) else glyph.lineTo(x, y)
            }
        }
        val stopAt = PAD_PX + text + STOP_GAP_PX
        fun draw(brush: Paint, grow: Float) {
            canvas.drawText(step.words, PAD_PX.toFloat(), baseline, brush)
            canvas.drawPath(glyph, Paint(brush).apply { style = Paint.Style.STROKE; strokeWidth = GLYPH_STROKE_PX + grow })
        }
        if (inked) {
            paint.color = OPAQUE or ChoiceWordFont.INK_RGB
            draw(paint, 0f)
        } else {
            for (pass in ChoiceWordFont.PASSES) {
                val brush = Paint(paint).apply {
                    color = pass.argb
                    style = if (pass.fillOnly) Paint.Style.FILL else Paint.Style.FILL_AND_STROKE
                    strokeWidth = pass.width
                    maskFilter = if (pass.blur > 0f) BlurMaskFilter(pass.blur, BlurMaskFilter.Blur.NORMAL) else null
                }
                draw(brush, pass.width)
            }
        }
        paint.color = OPAQUE or VERMILION_RGB
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(stopAt, baseline - STOP_PX, stopAt + STOP_PX, baseline, 3f, 3f, paint)
        return bitmap
    }

    /** A few brush strokes in a square from -1 to 1, y up. */
    private fun glyph(step: Step): List<FloatArray> = when (step) {
        // Down onto something.
        Step.DRAW, Step.SEAL -> listOf(
            floatArrayOf(0f, 1f, 0f, -0.2f), floatArrayOf(-0.45f, 0.25f, 0f, -0.2f, 0.45f, 0.25f),
            floatArrayOf(-0.9f, -0.62f, -0.4f, -0.78f, 0.4f, -0.78f, 0.9f, -0.62f),
        )
        // An open hand seen from the back: four fingers, the thumb and the palm.
        Step.HAND -> listOf(
            floatArrayOf(-0.55f, 0.05f, -0.62f, 0.8f), floatArrayOf(-0.1f, 0.1f, -0.1f, 1.05f),
            floatArrayOf(0.35f, 0.1f, 0.38f, 0.92f), floatArrayOf(0.78f, -0.05f, 0.9f, 0.6f),
            floatArrayOf(-0.6f, -0.6f, -0.95f, -0.35f, -1.2f, 0.05f),
            floatArrayOf(-0.55f, 0.05f, -0.6f, -0.6f, -0.3f, -1f, 0.45f, -1f, 0.75f, -0.55f, 0.78f, -0.05f),
        )
        // A drop of water.
        Step.UNDO -> listOf(
            floatArrayOf(0f, 1f, -0.55f, 0f, -0.55f, -0.45f, 0f, -0.8f, 0.55f, -0.45f, 0.55f, 0f, 0f, 1f),
        )
        // A way.
        Step.BRUSH, Step.PATH, Step.FOLLOW, Step.BLOOM -> listOf(floatArrayOf(-1.3f, -0.5f, -0.8f, 0.2f, -0.3f, 0.3f, 0.2f, -0.2f, 0.7f, -0.3f, 1.3f, 0.5f))
        // Back again.
        Step.HOME, Step.PUT_BACK -> listOf(
            floatArrayOf(0.8f, 0.55f, 0.1f, 0.75f, -0.5f, 0.45f, -0.6f, -0.1f, -0.45f, -0.6f),
            floatArrayOf(-0.95f, -0.2f, -0.45f, -0.6f, -0.1f, -0.1f),
        )
        // A rolled sheet, taken up.
        Step.SCROLL, Step.STORY -> listOf(
            floatArrayOf(-0.8f, -0.7f, 0.8f, -0.7f), floatArrayOf(0f, -0.35f, 0f, 0.9f), floatArrayOf(-0.45f, 0.45f, 0f, 0.9f, 0.45f, 0.45f),
        )
    }

    private fun linear(rgb: Int) = Painter.rgb(rgb).let { c -> FloatArray(3) { Painter.linear(c[it]) } }

    private companion object {
        const val EM_PX = 96f
        const val PAD_PX = 32
        const val GLYPH_PX = 84
        const val GLYPH_STROKE_PX = 9f
        const val STOP_PX = 17f
        const val STOP_GAP_PX = 20f
        const val VERMILION_RGB = 0xB23A26
        const val OPAQUE = 0xFF shl 24
        /** The em of the letters at one metre: about 2 degrees at the desk, 3 in the open. */
        const val DESK_EM_PER_M = 0.036f
        const val WORLD_EM_PER_M = 0.052f
        const val STRIPS = 24
        const val SOFT = 3f
        const val THREAD_STEPS = 16
        /** The thread is drawn anew when its end has moved by this share of its length. */
        const val THREAD_SLACK = 0.08f
        const val DOT_EM = 0.14f
        const val DOT_SIDES = 12
        const val DASH_PIECES = 20
        const val DASH_S = 2.4f
        const val DASH_LONG = 0.35f
        const val DASH_WAY_M = 1.1f
        const val DASH_HALF_M = 0.075f
        const val DASH_ALPHA = 0.7f
        const val DESK_ORDER = 101
        val WHITE = floatArrayOf(1f, 1f, 1f)
    }
}

private fun bend(from: P3, to: P3) = (from + to) * 0.5f - P3(0f, (to - from).length() * 0.18f, 0f)

/** The place at [t], 0 to 1, on the thread that hangs from [from] to [to]. */
internal fun sag(from: P3, to: P3, t: Float): P3 = from * ((1 - t) * (1 - t)) + bend(from, to) * (2 * t * (1 - t)) + to * (t * t)

/**
 * A line as it is drawn: words about [at] that face along [normal], [halfWide] by [halfHigh], and the thread that hangs
 * from [from] down to the dot at [tip].
 */
internal data class GuideSpot(val at: P3, val normal: P3, val halfWide: Float, val halfHigh: Float, val from: P3, val tip: P3) {
    /** Whether [ray] rests on the words, the thread or the dot. */
    fun under(ray: HandRay): Boolean {
        val towards = ray.direction.unit() ?: return false
        val facing = towards.dot(normal)
        if (facing < -0.1f) {
            val off = ray.origin + towards * ((at - ray.origin).dot(normal) / facing) - at
            val right = P3(normal.z, 0f, -normal.x).unit()
            if (right != null && abs(off.dot(right)) <= halfWide && abs(off.dot(normal.cross(right))) <= halfHigh) return true
        }
        // Near the thread or the dot, as the hand sees them.
        return (0..SAMPLES).any { i ->
            val to = (sag(from, tip, i / SAMPLES.toFloat()) - ray.origin).unit()
            to != null && towards.dot(to) >= NEAR
        }
    }

    private companion object {
        const val SAMPLES = 24
        /** The cosine of about 3 degrees. */
        const val NEAR = 0.9986f
    }
}

/** How far before the person the words about the ground stand, how high, and how high its grass is. */
private const val PATH_FAR_M = 2.4f
internal const val PATH_WORDS_M = 0.35f
internal const val GRASS_M = 0.12f
/** The words about the ground are no steeper under the eyes than this drop for each metre away. */
internal const val LOOK_DOWN = 0.55f
/** The example runs so much farther off than the words, so that it is seen over them. */
internal const val DASH_BEYOND_M = 0.9f
private const val PATH_ASIDE = 0.5f
/** A being this far off has its feet above the words as they are seen. */
private const val BELOW_FEET_M = 3.2f

/** These stand beside the person and are said a little nearer to where they look. */
internal val NUDGED = setOf(Step.BRUSH, Step.PUT_BACK, Step.FOLLOW, Step.STORY, Step.HOME)

/**
 * A place (x, z) [beyond] farther than the words about the ground, before [eye], who looks along [fx], [fz]. A far being
 * is seen above it; where the [being] stands near in that line it is turned to a side, so that nothing lies over it.
 */
internal fun beforeThem(eye: P3, fx: Float, fz: Float, being: Pair<Float, Float>?, beyond: Float = 0f): Pair<Float, Float> {
    var bearing = atan2(fx, fz)
    if (being != null && hypot(being.first - eye.x, being.second - eye.z) < BELOW_FEET_M) {
        val to = atan2(being.first - eye.x, being.second - eye.z)
        val off = turn(bearing - to)
        if (abs(off) < PATH_ASIDE) bearing = to + if (off < 0f) -PATH_ASIDE else PATH_ASIDE
    }
    val far = PATH_FAR_M + beyond
    return eye.x + sin(bearing) * far to eye.z + cos(bearing) * far
}

/**
 * [pulled], the place of a line that was drawn nearer to where the person looks, but no nearer to the being than the
 * two are wide, and never farther from it than [own], where the line belongs.
 */
internal fun clearOf(eye: P3, own: P3, pulled: P3, being: BeingSpace?, step: Step): P3 {
    if (being == null) return pulled
    val to = atan2(being.x - eye.x, being.z - eye.z)
    val side = turn(atan2(own.x - eye.x, own.z - eye.z) - to)
    val off = turn(atan2(pulled.x - eye.x, pulled.z - eye.z) - to)
    // Half the line as it is seen: its letters are as large far off as near.
    val words = step.words.length * HALF_LETTER
    val apart = atan2(being.radius, hypot(being.x - eye.x, being.z - eye.z)) + words
    if (off * side >= 0f && abs(off) >= apart) return pulled
    val bearing = to + (if (side < 0f) -1f else 1f) * minOf(apart, abs(side))
    val far = hypot(pulled.x - eye.x, pulled.z - eye.z)
    return P3(eye.x + sin(bearing) * far, pulled.y, eye.z + cos(bearing) * far)
}

/** The words over a being stand so far over its top, for each metre away: their lower edge clears it. */
private const val OVER_TOP = 0.065f
/** The line about the resting hand stands clear above, with room for its thread: half its height and as much again. */
private const val OVER_TOP_THREAD = 0.15f
/** Higher than this rise for each metre away, a place over a being is out of sight. */
private const val LOOK_UP = 0.4f

/**
 * Where the words about a being stand: over its [top], which is where it is seen to end. Where that is too high to be
 * seen they stand beside it, level with the eyes, on the side the person looks to ([fx], [fz]).
 */
internal fun overBeing(eye: P3, being: BeingSpace, top: Float, step: Step, fx: Float, fz: Float): P3 {
    val far = hypot(being.x - eye.x, being.z - eye.z)
    val y = maxOf(top, being.top) + (if (step == Step.HAND) OVER_TOP_THREAD else OVER_TOP) * far
    if (y - eye.y <= LOOK_UP * far) return P3(being.x, y, being.z)
    val to = atan2(being.x - eye.x, being.z - eye.z)
    val apart = atan2(being.radius, far) + step.words.length * HALF_LETTER
    val bearing = to + if (turn(atan2(fx, fz) - to) < 0f) -apart else apart
    return P3(eye.x + sin(bearing) * far, eye.y, eye.z + cos(bearing) * far)
}

/** Half a view of 90 degrees, less a small margin. */
private const val VIEW_EDGE = 0.75f
private const val HALF_DESK_LETTER = 0.0085f
private const val HALF_DESK_STOP = 0.03f

/**
 * [place], the place of a line at the desk, turned towards [middle] (the sheet's) until the whole line stands inside a
 * view of 90 degrees at the sheet. Its height and distance stay.
 */
internal fun inView(eye: P3, middle: P3, place: P3, step: Step): P3 {
    val ahead = atan2(middle.x - eye.x, middle.z - eye.z)
    val off = turn(atan2(place.x - eye.x, place.z - eye.z) - ahead)
    val most = VIEW_EDGE - step.words.length * HALF_DESK_LETTER - HALF_DESK_STOP
    if (abs(off) <= most) return place
    val bearing = ahead + if (off < 0f) -most else most
    val far = hypot(place.x - eye.x, place.z - eye.z)
    return P3(eye.x + sin(bearing) * far, place.y, eye.z + cos(bearing) * far)
}

private const val HALF_LETTER = 0.0115f
private fun turn(angle: Float) = atan2(sin(angle), cos(angle))
