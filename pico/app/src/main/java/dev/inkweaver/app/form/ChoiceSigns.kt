package dev.inkweaver.app.form

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.ecs.resource.TextureResource
import dev.inkweaver.app.paint.EnvironmentOrder
import dev.inkweaver.app.paint.InkPiece
import dev.inkweaver.app.paint.InkShape
import dev.inkweaver.app.paint.WorldTextures
import java.util.Collections
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** A point in the same space as the hand and the eye. */
internal data class SignV(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: SignV) = SignV(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: SignV) = SignV(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = SignV(x * s, y * s, z * s)
    fun toVector() = Vector3(x, y, z)
}

internal fun signDot(a: SignV, b: SignV) = a.x * b.x + a.y * b.y + a.z * b.z
internal fun signCross(a: SignV, b: SignV) = SignV(
    a.y * b.z - a.z * b.y,
    a.z * b.x - a.x * b.z,
    a.x * b.y - a.y * b.x,
)
internal fun signLen(a: SignV) = sqrt(signDot(a, a))
internal fun signNorm(a: SignV): SignV {
    val l = signLen(a)
    return if (l < 1e-8f) SignV(0f, 0f, 1f) else a * (1f / l)
}

/** Fade in a quarter of a second and out in four tenths, the only clock the signs keep. */
internal object ChoiceSignFade {
    const val IN_SEC = 0.25f
    const val OUT_SEC = 0.4f

    fun step(alpha: Float, hiding: Boolean, dt: Float): Float =
        if (hiding) (alpha - dt / OUT_SEC).coerceAtLeast(0f)
        else (alpha + dt / IN_SEC).coerceAtMost(1f)
}

/** Where one sign stands, turned toward the eye. Pure numbers, no scene. */
internal data class SignPlace(
    val word: String,
    val center: SignV,
    val right: SignV,
    val up: SignV,
    val normal: SignV,
    val glyphH: Float,
    val halfW: Float,
    val wordHalf: Float,
    val wordH: Float,
    val wordGap: Float,
)

internal data class SignLayout(
    val places: List<SignPlace>,
    /** The arc between the signs, one run of points for each stretch; it stops short of every sign. */
    val arc: List<List<SignV>>,
    val arcHalf: Float,
    val normal: SignV = SignV(0f, 0f, 1f),
)

/** Where a sign hears the hand and the click: its picture and word at the size they have when grown. */
internal class SignArea(val halfW: Float, val bottom: Float, val top: Float)

internal fun SignPlace.area(): SignArea {
    val k = ChoiceSignLayout.HOVER_SCALE
    return SignArea(halfW * k, -(glyphH * 0.5f + wordGap + wordH) * k, glyphH * 0.5f * k)
}

/** The order the signs stand in, left to right: the call to come is on the left, the others keep their places. */
internal fun signOrder(choices: List<Choice>): List<Choice> {
    val shown = choices.take(3).toMutableList()
    val come = shown.indexOfFirst { it.word == "Come closer" }
    if (come > 0) Collections.swap(shown, come, 0)
    return shown
}

/**
 * Up to three signs as in the approved picture: the outer two beside the crown [top], the middle one high between
 * them, a circle's arc through all three. A sign is about 4.5 degrees tall and its word's letters about 1.8,
 * whatever the distance. [halfWidth] is the thing's half width as the eye sees it, [perEm] how wide a word is in
 * its own letter heights. None at all when [words] is empty. More than three keeps the first three.
 *
 * A wide crown can fill the whole window. Those signs stay inside it and may cross the outline.
 */
internal object ChoiceSignLayout {
    const val SIGN_DEGREES = 4.5f
    const val WORD_DEGREES = 1.8f
    const val HOVER_SCALE = 1.2f
    private const val WORD_GAP_OF_WORD = 0.33f
    private const val PLANE_SLACK = 0.5f
    /* Measured on the approved picture, in sign heights and as parts of the half span. */
    private const val SPREAD = 4.8f
    private const val SPREAD_TWO = 4f
    private const val RISE_OF_SPREAD = 0.52f
    private const val LEAST_RISE = 0.35f
    private const val CLEAR = 1.15f
    private const val MARGIN = 0.2f
    private const val UP_DEGREES = 24f
    private const val SIDE_DEGREES = 28.5f
    private const val ARC_HALF = 0.014f
    private const val ARC_STEPS = 48

    fun places(words: List<String>, top: SignV, halfWidth: Float, eye: SignV, perEm: (String) -> Float): SignLayout {
        val shown = words.take(3).filter { it.isNotEmpty() }
        if (shown.isEmpty() || halfWidth.isNaN()) return SignLayout(emptyList(), emptyList(), 0f, SignV(0f, 0f, 1f))
        val look = lookOf(top, eye)
        val h = (look.reach / pull()).coerceAtLeast(0.08f)
        val n = shown.size
        // A sign off the middle is farther from the eye than the plane, and so larger: the room for it is
        // measured with the farthest one.
        var far = h
        var g = 0f
        var halves = FloatArray(n)
        var stack = 0f
        var xs = FloatArray(n)
        var ys = FloatArray(n)
        var span = 0f
        var yOuter = 0f
        var rise = 0f
        repeat(3) {
            g = sized(far, SIGN_DEGREES)
            val em = sized(far, WORD_DEGREES)
            halves = FloatArray(n) { max(g, em * perEm(shown[it])) * 0.5f }
            stack = g * 0.5f + em * (WORD_GAP_OF_WORD + 1f)
            // The sign plane is nearer than the crown, so the crown is taken as the eye sees it on that plane.
            val depth = if (look.reach < 1e-3f) 1f else (h / look.reach).coerceIn(0.05f, 1f)
            val crown = maxOf(top.y, eye.y + (top.y - eye.y) * depth)
            val width = halfWidth.coerceAtLeast(0f) * depth
            val highest = eye.y + h * tanDeg(UP_DEGREES) - g * 0.5f
            val above = crown + stack + g * MARGIN
            val maxX = (h * tanDeg(SIDE_DEGREES) - halves.max()).coerceAtLeast(0f)
            val outer = if (n == 3) max(halves[0], halves[2]) else halves.max()
            val beside = width + outer + g * MARGIN
            if (n == 1) {
                val clears = above <= highest
                xs = floatArrayOf(if (clears) 0f else minOf(beside, maxX))
                ys = floatArrayOf(if (clears) above else minOf(top.y, highest))
            } else {
                val usual = minOf((if (n == 3) SPREAD else SPREAD_TWO) * g, maxX)
                val full = usual * RISE_OF_SPREAD * if (n == 3) 1f else 0.6f
                // Of two or three only the picture of a sign has to clear the thing; its word may reach over a corner.
                val apart = width + g * (0.5f + MARGIN)
                if (apart <= maxX) {
                    span = maxOf(usual, apart)
                    yOuter = minOf(top.y, highest - if (n == 3) full else 0f)
                    rise = full
                } else {
                    span = usual
                    yOuter = minOf(above, highest - if (n == 3) full * LEAST_RISE else 0f)
                    rise = if (n == 3) minOf(full, highest - yOuter) else full
                }
                if (n == 3) rise = (minOf(highest, maxOf(yOuter + rise, above + g * MARGIN)) - yOuter).coerceAtLeast(0f)
                xs = if (n == 3) floatArrayOf(-span, 0f, span) else floatArrayOf(-span, span)
                ys = FloatArray(n) { if (n == 3 && it == 1) yOuter + rise else yOuter }
            }
            far = (0 until n).maxOf { signLen(at(look, eye, h, xs[it], ys[it]) - eye) }.coerceAtLeast(h)
        }
        val places = shown.mapIndexed { i, word ->
            val center = at(look, eye, h, xs[i], ys[i])
            val d = signLen(center - eye).coerceAtLeast(0.08f)
            val glyph = sized(d, SIGN_DEGREES)
            val letters = sized(d, WORD_DEGREES)
            val wide = letters * perEm(word)
            val turned = frameOf(signNorm(eye - center))
            SignPlace(
                word = word,
                center = center,
                right = turned.right,
                up = turned.up,
                normal = turned.normal,
                glyphH = glyph,
                halfW = max(glyph, wide) * 0.5f,
                wordHalf = wide * 0.5f,
                wordH = letters,
                wordGap = letters * WORD_GAP_OF_WORD,
            )
        }
        val arc = if (n < 2 || span < 1e-4f || rise < 1e-4f) emptyList() else {
            // The circle through the two ends and the top; y is measured from the ends.
            val centre = (rise * rise - span * span) / (2f * rise)
            val radius = rise - centre
            val reach = asin((span / radius).coerceIn(0f, 1f)).let { if (centre > 0f) PI.toFloat() - it else it }
            val stops = if (n == 3) floatArrayOf(-reach, 0f, reach) else floatArrayOf(-reach, reach)
            (0 until stops.size - 1).map { part ->
                (0..ARC_STEPS).mapNotNull { s ->
                    val a = stops[part] + (stops[part + 1] - stops[part]) * s / ARC_STEPS
                    val x = radius * sin(a)
                    val y = yOuter + centre + radius * cos(a)
                    val free = (0 until n).none { i ->
                        val dx = x - xs[i]
                        val dy = y - ys[i]
                        hypot(dx, dy) < CLEAR * g ||
                            (kotlin.math.abs(dx) < halves[i] + g * 0.3f && dy < g * 0.8f && dy > -(stack + g * 0.3f))
                    }
                    if (free) at(look, eye, h, x, y) else null
                }
            }.filter { it.size >= 2 }
        }
        val mid = places[places.size / 2]
        return SignLayout(places, arc, mid.glyphH * ARC_HALF, signNorm(eye - mid.center))
    }

    /** Index of the sign under [at], or -1. Left to right, the order of the words. */
    fun resting(layout: SignLayout, at: SignV?): Int {
        if (at == null || layout.places.isEmpty()) return -1
        var best = -1
        var bestDist = Float.MAX_VALUE
        for (i in layout.places.indices) {
            val sign = layout.places[i]
            val rel = at - sign.center
            val offPlane = kotlin.math.abs(signDot(rel, sign.normal))
            val reach = PLANE_SLACK * max(sign.halfW * 2f, sign.glyphH + sign.wordGap + sign.wordH)
            if (offPlane > reach) continue
            val x = signDot(rel, sign.right)
            val y = signDot(rel, sign.up)
            val area = sign.area()
            if (kotlin.math.abs(x) <= area.halfW && y <= area.top && y >= area.bottom) {
                val dist = x * x + y * y
                if (dist < bestDist) {
                    bestDist = dist
                    best = i
                }
            }
        }
        return best
    }

    private fun tanHalf(degrees: Float): Float = kotlin.math.tan(degrees * 0.5f * PI.toFloat() / 180f).toFloat()

    private fun tanDeg(degrees: Float): Float = kotlin.math.tan(degrees * PI.toFloat() / 180f).toFloat()

    private fun sized(distance: Float, degrees: Float) = 2f * distance * tanHalf(degrees)

    private fun pull() = 1f + 2f * tanHalf(SIGN_DEGREES)

    private data class Frame(val right: SignV, val up: SignV, val normal: SignV)

    private fun frameOf(normal: SignV): Frame {
        val n = signNorm(normal)
        var right = signCross(SignV(0f, 1f, 0f), n)
        if (signLen(right) < 1e-4f) right = SignV(1f, 0f, 0f)
        right = signNorm(right)
        val up = signNorm(signCross(n, right))
        return Frame(right, up, n)
    }

    private data class Look(val ahead: SignV, val right: SignV, val reach: Float)

    private fun lookOf(top: SignV, eye: SignV): Look {
        val flat = SignV(top.x - eye.x, 0f, top.z - eye.z)
        val reach = signLen(flat)
        val ahead = if (reach < 1e-4f) SignV(0f, 0f, 1f) else flat * (1f / reach)
        var right = signCross(ahead, SignV(0f, 1f, 0f))
        if (signLen(right) < 1e-4f) right = SignV(1f, 0f, 0f)
        right = signNorm(right)
        return Look(ahead, right, reach.coerceAtLeast(0.05f))
    }

    private fun at(look: Look, eye: SignV, h: Float, x: Float, y: Float) =
        eye + look.ahead * h + look.right * x + SignV(0f, y - eye.y, 0f)
}

/** x, y, z, w. Columns of the matrix are right, up and the normal toward the eye. */
internal fun signQuat(right: SignV, up: SignV, normal: SignV): FloatArray {
    val m00 = right.x; val m01 = up.x; val m02 = normal.x
    val m10 = right.y; val m11 = up.y; val m12 = normal.y
    val m20 = right.z; val m21 = up.z; val m22 = normal.z
    val trace = m00 + m11 + m22
    val x: Float; val y: Float; val z: Float; val w: Float
    if (trace > 0f) {
        val s = sqrt(trace + 1f) * 2f
        w = 0.25f * s
        x = (m21 - m12) / s
        y = (m02 - m20) / s
        z = (m10 - m01) / s
    } else if (m00 > m11 && m00 > m22) {
        val s = sqrt(1f + m00 - m11 - m22) * 2f
        w = (m21 - m12) / s
        x = 0.25f * s
        y = (m01 + m10) / s
        z = (m02 + m20) / s
    } else if (m11 > m22) {
        val s = sqrt(1f + m11 - m00 - m22) * 2f
        w = (m02 - m20) / s
        x = (m01 + m10) / s
        y = 0.25f * s
        z = (m12 + m21) / s
    } else {
        val s = sqrt(1f + m22 - m00 - m11) * 2f
        w = (m10 - m01) / s
        x = (m02 + m20) / s
        y = (m12 + m21) / s
        z = 0.25f * s
    }
    val l = sqrt(x * x + y * y + z * z + w * w)
    return if (l < 1e-8f) floatArrayOf(0f, 0f, 0f, 1f) else floatArrayOf(x / l, y / l, z / l, w / l)
}

internal fun signRotate(q: FloatArray, v: SignV): SignV {
    val qx = q[0]; val qy = q[1]; val qz = q[2]; val qw = q[3]
    val tx = 2f * (qy * v.z - qz * v.y)
    val ty = 2f * (qz * v.x - qx * v.z)
    val tz = 2f * (qx * v.y - qy * v.x)
    return SignV(
        v.x + qw * tx + (qy * tz - qz * ty),
        v.y + qw * ty + (qz * tx - qx * tz),
        v.z + qw * tz + (qx * ty - qy * tx),
    )
}

/**
 * The signs in the air. It never takes the hand itself: the stage calls [resting] with the point,
 * and [advance] with the time. It knows nothing of the home or the hand stages.
 */
class ChoiceSigns(parent: Entity) {
    private val holder = Entity().apply { setName("ChoiceSigns") }.also { parent.addChild(it) }
    private val order = DrawOrderGroup.create()
    private val sampler by lazy { WorldTextures.makeClampSampler() }
    private val glyphs = ArrayList<InkPiece>()
    private val labels = ArrayList<InkPiece?>()
    private val textures = ArrayList<TextureResource>()
    private var arc: InkPiece? = null
    private var layout = SignLayout(emptyList(), emptyList(), 0f)
    private var alpha = 0f
    private var hiding = true
    private var hover = -1
    private var serial = 0

    internal fun show(next: SignLayout) {
        if (next.places.isEmpty()) {
            hide()
            return
        }
        layout = next
        rebuild()
        hiding = false
        hover = -1
        apply()
    }

    /** The sign the hand rests on, left to right, or -1. */
    fun resting(at: Vector3?): Int {
        if (alpha <= 0f) return -1
        val hit = ChoiceSignLayout.resting(layout, at?.let { SignV(it.x, it.y, it.z) })
        if (hit != hover) {
            hover = hit
            apply()
        }
        return hit
    }

    fun hide() {
        hiding = true
    }

    /** Moves the fade. In takes [ChoiceSignFade.IN_SEC], out takes [ChoiceSignFade.OUT_SEC]. */
    fun advance(dt: Float) {
        val next = ChoiceSignFade.step(alpha, hiding, dt)
        if (next == alpha) return
        alpha = next
        apply()
    }

    fun release() {
        clearMeshes()
        holder.destroy(true)
    }

    private fun rebuild() {
        clearMeshes()
        layout.places.forEachIndexed { index, place ->
            glyphs += InkPiece("choice_sign_$index", signGlyph(place), order, EnvironmentOrder.MAKING + 2, holder)
            labelOf(place)?.let { labels += it }
        }
        if (layout.arc.isNotEmpty()) {
            arc = InkPiece("choice_arc", signArc(layout), order, EnvironmentOrder.MAKING + 1, holder)
        }
    }

    private fun labelOf(place: SignPlace): InkPiece? {
        val bitmap = try {
            ChoiceWordFont.bitmap(place.word)
        } catch (_: Throwable) {
            null
        } ?: return null
        val width = bitmap.width
        val height = bitmap.height
        val texture = try {
            WorldTextures.uploadBitmap(bitmap, "inkweaver_choice_word_${serial++}")
        } catch (_: Throwable) {
            null
        } ?: return null
        textures += texture
        return InkPiece("choice_word_${place.word}", signWord(place, width, height), order, EnvironmentOrder.MAKING + 3, holder, texture, sampler)
    }

    private fun apply() {
        val fade = alpha
        layout.places.forEachIndexed { i, place ->
            val on = i == hover && hover >= 0
            val scale = if (on) ChoiceSignLayout.HOVER_SCALE else 1f
            val shown = fade * if (on) 1f else REST_DIM
            // The points are already in place, so a sign grows about its own middle by moving the origin.
            val from = (place.center * (1f - scale)).toVector()
            glyphs.getOrNull(i)?.show(shown, from, Vector3(scale, scale, scale))
            labels.getOrNull(i)?.show(shown, from, Vector3(scale, scale, scale))
        }
        arc?.show(fade * ARC_DIM)
    }

    private fun clearMeshes() {
        glyphs.forEach {
            it.release()
            it.entity.destroy(false)
        }
        labels.forEach { piece ->
            piece?.release()
            piece?.entity?.destroy(false)
        }
        glyphs.clear()
        labels.clear()
        arc?.let {
            it.release()
            it.entity.destroy(false)
        }
        arc = null
        textures.forEach { runCatching { it.close() } }
        textures.clear()
    }

    private companion object {
        const val REST_DIM = 0.82f
        const val ARC_DIM = 0.85f
    }
}

/** The font of the words; its own measure says how wide a word is. */
internal object ChoiceWordFont {
    private const val EM_PX = 96f
    private const val PAD_PX = 8
    private val paint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = Color.rgb(238, 238, 232)
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SERIF, 300, false)
            textSize = EM_PX
        }
    }

    fun widthPerEm(word: String): Float = paint.measureText(word) / EM_PX

    fun bitmap(word: String): Bitmap {
        val width = ceil(paint.measureText(word)).toInt().coerceAtLeast(8) + 2 * PAD_PX
        val height = (EM_PX * HEIGHT_PER_EM).toInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val y = height * 0.5f - (paint.ascent() + paint.descent()) * 0.5f
        Canvas(bitmap).drawText(word, width * 0.5f, y, paint)
        return bitmap
    }

    const val HEIGHT_PER_EM = 4f / 3f
}

/*
 * What is shown. Every point is given where it is seen, not about the sign's own middle: the engine sorts
 * see-through meshes by their boxes, which are centred on the origin, and a box away from it was painted over.
 */
internal fun signGlyph(place: SignPlace): InkShape = SignInk.glyph(place.word, place.glyphH).standing(place)

/** The word's picture, [width] by [height] pixels, with its letters as wide as they are tall in it. */
internal fun signWord(place: SignPlace, width: Int, height: Int): InkShape {
    val shape = InkShape()
    val high = place.wordH * ChoiceWordFont.HEIGHT_PER_EM
    val half = high * width / height * 0.5f
    val middle = -(place.glyphH * 0.5f + place.wordGap + place.wordH * 0.5f)
    fun put(x: Float, y: Float, u: Float, v: Float) {
        shape.point(x, y, place.glyphH * 0.02f, SignInk.WHITE, 1f)
        shape.uvs += Vector2(u, v)
    }
    put(-half, middle - high * 0.5f, 0f, 0f)
    put(half, middle - high * 0.5f, 1f, 0f)
    put(half, middle + high * 0.5f, 1f, 1f)
    put(-half, middle + high * 0.5f, 0f, 1f)
    shape.quad(0, 1, 2, 3)
    return shape.standing(place)
}

internal fun signArc(layout: SignLayout): InkShape {
    val shape = InkShape()
    for (run in layout.arc) SignInk.line(shape, run, layout.arcHalf, layout.normal)
    return shape
}

private fun InkShape.standing(place: SignPlace): InkShape {
    for (i in positions.indices) {
        val p = positions[i]
        positions[i] = (place.center + place.right * p.x + place.up * p.y + place.normal * p.z).toVector()
    }
    return this
}

private object SignInk {
        val WHITE = floatArrayOf(1f, 1f, 1f)
        private val CORE = floatArrayOf(1f, 244f / 255f, 214f / 255f)
        private val GLOW = floatArrayOf(1f, 214f / 255f, 130f / 255f)
        private val ARC = floatArrayOf(230f / 255f, 220f / 255f, 190f / 255f)
        private const val BRUSH = 0.62f
        private const val GLOW_WIDTH = 2.4f

        fun glyph(word: String, glyphH: Float): InkShape {
            val shape = InkShape()
            val half = glyphH * 0.5f
            val strokes = ChoiceStrokes.of(word).orEmpty()
            for (stroke in strokes) ribbon(shape, stroke, half, GLOW, 0.42f, 0f, GLOW_WIDTH)
            for (stroke in strokes) ribbon(shape, stroke, half, CORE, 1f, glyphH * 0.004f, 1f)
            if (shape.positions.isEmpty()) shape.point(0f, 0f, 0f, CORE, 0f)
            return shape
        }

        fun ribbon(shape: InkShape, stroke: ChoiceStroke, half: Float, rgb: FloatArray, alpha: Float, z: Float, widthScale: Float) {
            val samples = ChoiceStrokes.curve(stroke)
            val count = samples.size / 2
            if (count < 2) return
            val closed = nearly(samples[0], samples[1], samples[count * 2 - 2], samples[count * 2 - 1])
            val left = IntArray(count)
            val right = IntArray(count)
            for (i in 0 until count) {
                val prev = if (i == 0) if (closed) count - 2 else 0 else i - 1
                val next = if (i == count - 1) if (closed) 1 else count - 1 else i + 1
                var tx = samples[next * 2] - samples[prev * 2]
                var ty = samples[next * 2 + 1] - samples[prev * 2 + 1]
                val tl = sqrt(tx * tx + ty * ty)
                if (tl < 1e-6f) {
                    tx = 1f; ty = 0f
                } else {
                    tx /= tl; ty /= tl
                }
                val k = if (count == 1) 0f else i / (count - 1f)
                val reach = BRUSH * ChoiceStrokes.width(stroke, k) * widthScale * half
                val nx = -ty * reach
                val ny = tx * reach
                val x = samples[i * 2] * half
                val y = samples[i * 2 + 1] * half
                left[i] = shape.point(x + nx, y + ny, z, rgb, alpha)
                right[i] = shape.point(x - nx, y - ny, z, rgb, alpha)
            }
            for (i in 0 until count - 1) {
                shape.quad(left[i], right[i], right[i + 1], left[i + 1])
            }
            if (!closed) cap(shape, samples, count, z, rgb, alpha, half, stroke, widthScale)
        }

        fun cap(
            shape: InkShape,
            samples: FloatArray,
            count: Int,
            z: Float,
            rgb: FloatArray,
            alpha: Float,
            half: Float,
            stroke: ChoiceStroke,
            widthScale: Float,
        ) {
            fan(shape, samples, 0, 1, z, rgb, alpha, half, ChoiceStrokes.width(stroke, 0f) * widthScale)
            fan(shape, samples, count - 1, count - 2, z, rgb, alpha, half, ChoiceStrokes.width(stroke, 1f) * widthScale)
        }

        fun fan(
            shape: InkShape,
            samples: FloatArray,
            at: Int,
            toward: Int,
            z: Float,
            rgb: FloatArray,
            alpha: Float,
            half: Float,
            width: Float,
        ) {
            val x = samples[at * 2] * half
            val y = samples[at * 2 + 1] * half
            var tx = samples[at * 2] - samples[toward * 2]
            var ty = samples[at * 2 + 1] - samples[toward * 2 + 1]
            val tl = sqrt(tx * tx + ty * ty)
            if (tl < 1e-6f) return
            tx /= tl; ty /= tl
            val reach = BRUSH * width * half
            val centre = shape.point(x, y, z, rgb, alpha)
            val steps = 4
            var prev = -1
            for (s in 0..steps) {
                val a = PI.toFloat() * s / steps
                val cs = kotlin.math.cos(a)
                val sn = kotlin.math.sin(a)
                val px = x + (tx * cs - ty * sn) * reach
                val py = y + (tx * sn + ty * cs) * reach
                val id = shape.point(px, py, z, rgb, alpha)
                if (prev >= 0) shape.tri(centre, prev, id)
                prev = id
            }
        }

        fun line(shape: InkShape, samples: List<SignV>, half: Float, normal: SignV) {
            val n = signNorm(normal)
            val ids = ArrayList<Int>(samples.size * 2)
            for (i in samples.indices) {
                val prev = samples[(i - 1).coerceAtLeast(0)]
                val next = samples[(i + 1).coerceAtMost(samples.lastIndex)]
                val tangent = signNorm(next - prev)
                val side = signNorm(signCross(n, tangent)) * half
                val a = samples[i]
                ids += shape.point(a.x + side.x, a.y + side.y, a.z + side.z, ARC, 0.85f)
                ids += shape.point(a.x - side.x, a.y - side.y, a.z - side.z, ARC, 0.85f)
            }
            for (i in 0 until samples.size - 1) {
                val l = i * 2
                shape.quad(ids[l], ids[l + 1], ids[l + 3], ids[l + 2])
            }
        }

        fun nearly(ax: Float, ay: Float, bx: Float, by: Float) =
            (ax - bx) * (ax - bx) + (ay - by) * (ay - by) < 1e-8f
}
