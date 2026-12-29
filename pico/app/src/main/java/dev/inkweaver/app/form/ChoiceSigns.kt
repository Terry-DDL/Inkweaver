package dev.inkweaver.app.form

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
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
import dev.inkweaver.app.paint.Painter
import dev.inkweaver.app.paint.WorldTextures
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal fun SignV.toVector() = Vector3(x, y, z)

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
            glyphs += InkPiece("choice_sign_$index", signGlyph(place), order, EnvironmentOrder.MAKING + 2, holder, onTop = true)
            labels += labelOf(place)
        }
        if (layout.arc.isNotEmpty()) {
            arc = InkPiece("choice_arc", signArc(layout), order, EnvironmentOrder.MAKING + 1, holder, onTop = true)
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
            WorldTextures.uploadBitmap(bitmap, "inkweaver_choice_word_${serial++}", premultiplied = false)
        } catch (_: Throwable) {
            null
        } ?: return null
        textures += texture
        return InkPiece("choice_word_${place.word}", signWord(place, width, height), order, EnvironmentOrder.MAKING + 3, holder, texture, sampler, onTop = true)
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
        const val REST_DIM = 0.94f
        const val ARC_DIM = 0.9f
    }
}

/**
 * The words: ink with a soft pale halo of its own shape, so that they read before a bright sky, a cloud, grass and the
 * night alike. The font's own measure says how wide a word is.
 */
internal object ChoiceWordFont {
    private const val EM_PX = 96f
    /** Room on every side for the halo to thin out to nothing. */
    private const val PAD_PX = 44
    private val paint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SERIF, 500, false)
            textSize = EM_PX
            style = Paint.Style.FILL_AND_STROKE
            strokeJoin = Paint.Join.ROUND
        }
    }

    /** The halo from wide and faint to close and nearly solid, then the ink: stroke width, blur and colour. */
    private val PASSES = listOf(
        Pass(34f, 16f, Color.argb(190, 246, 240, 226)),
        Pass(22f, 9f, Color.argb(225, 246, 240, 226)),
        Pass(11f, 4f, Color.argb(235, 248, 243, 230)),
        Pass(2.5f, 0f, Color.rgb(28, 24, 22)),
    )

    private class Pass(val width: Float, val blur: Float, val colour: Int)

    fun widthPerEm(word: String): Float = paint.measureText(word) / EM_PX

    fun bitmap(word: String): Bitmap {
        val width = ceil(paint.measureText(word)).toInt().coerceAtLeast(8) + 2 * PAD_PX
        val height = (EM_PX * HEIGHT_PER_EM).toInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val y = height * 0.5f - (paint.ascent() + paint.descent()) * 0.5f
        for (pass in PASSES) {
            val brush = Paint(paint).apply {
                color = pass.colour
                strokeWidth = pass.width
                maskFilter = if (pass.blur > 0f) BlurMaskFilter(pass.blur, BlurMaskFilter.Blur.NORMAL) else null
            }
            canvas.drawText(word, width * 0.5f, y, brush)
        }
        return bitmap
    }

    const val HEIGHT_PER_EM = 2f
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
        /* Cinnabar and ink on the pale of rice paper; vertex colours are linear. */
        private val CORE = linear(0xa32a1c)
        private val INK = linear(0x2a2420)
        private val PALE = linear(0xf6f0e2)
        private const val BRUSH = 0.62f
        private const val CORE_WIDTH = 1.25f
        /** The halo's layers, wide and faint first: how much wider than the stroke, and how solid. */
        private val HALO = listOf(4.6f to 0.22f, 3.4f to 0.38f, 2.4f to 0.75f)
        private const val ARC_HALO = 3.2f

        private fun linear(rgb: Int) = Painter.rgb(rgb).let { c -> FloatArray(3) { Painter.linear(c[it]) } }

        fun glyph(word: String, glyphH: Float): InkShape {
            val shape = InkShape()
            val half = glyphH * 0.5f
            val strokes = ChoiceStrokes.of(word).orEmpty()
            for ((wide, solid) in HALO) for (stroke in strokes) ribbon(shape, stroke, half, PALE, solid, 0f, wide)
            for (stroke in strokes) ribbon(shape, stroke, half, CORE, 1f, glyphH * 0.004f, CORE_WIDTH)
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
            band(shape, samples, half * ARC_HALO, normal, PALE, 0.5f)
            band(shape, samples, half * 0.8f, normal, INK, 0.85f)
        }

        private fun band(shape: InkShape, samples: List<SignV>, half: Float, normal: SignV, rgb: FloatArray, alpha: Float) {
            val n = signNorm(normal)
            val ids = ArrayList<Int>(samples.size * 2)
            for (i in samples.indices) {
                val prev = samples[(i - 1).coerceAtLeast(0)]
                val next = samples[(i + 1).coerceAtMost(samples.lastIndex)]
                val tangent = signNorm(next - prev)
                val side = signNorm(signCross(n, tangent)) * half
                val a = samples[i]
                ids += shape.point(a.x + side.x, a.y + side.y, a.z + side.z, rgb, alpha)
                ids += shape.point(a.x - side.x, a.y - side.y, a.z - side.z, rgb, alpha)
            }
            for (i in 0 until samples.size - 1) {
                val l = i * 2
                shape.quad(ids[l], ids[l + 1], ids[l + 3], ids[l + 2])
            }
        }

        fun nearly(ax: Float, ay: Float, bx: Float, by: Float) =
            (ax - bx) * (ax - bx) + (ay - by) * (ay - by) < 1e-8f
}
