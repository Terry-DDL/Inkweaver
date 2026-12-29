package dev.inkweaver.app.form

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.ecs.resource.TextureResource
import dev.inkweaver.app.paint.EnvironmentOrder
import dev.inkweaver.app.paint.InkPiece
import dev.inkweaver.app.paint.InkShape
import dev.inkweaver.app.paint.PaintedBatchRenderer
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
class ChoiceSigns(parent: Entity, private val order: DrawOrderGroup) {
    /** Everything of the signs hangs here, so that it is carried along as one. */
    internal val holder = Entity().apply { setName("ChoiceSigns") }.also { parent.addChild(it) }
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

    /** Something of the signs can still be seen. */
    val visible: Boolean get() = alpha > 0f

    /** Carries the signs to where their thing is now; no mesh is made anew. */
    internal fun carry(follow: SignFollow) {
        val q = follow.turn
        PaintedBatchRenderer.setTransform(holder, pos = follow.origin.toVector(), scale = Vector3(follow.scale, follow.scale, follow.scale))
        holder.components[TransformComponent::class.java]?.setQuaternion(Quat(q[0], q[1], q[2], q[3]))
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
            WorldTextures.uploadBitmap(bitmap, "inkweaver_choice_word_${serial++}", premultiplied = WORD_UPLOAD_PREMULTIPLIED)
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

    internal companion object {
        const val REST_DIM = 0.94f
        const val ARC_DIM = 0.85f
        /** A Canvas bitmap is already premultiplied; uploading it straight corrupts the soft shadow edge (IW-409). */
        const val WORD_UPLOAD_PREMULTIPLIED = true
    }
}

/**
 * The words: warm cream serif letters with a thin soft ink shadow close to the stroke, so they read at a glance
 * before cloud, bright sky, snow, dawn, dusk, grass and night alike, with the shadow lost in the dark at night.
 */
internal object ChoiceWordFont {
    private const val EM_PX = 96f
    /** Room on every side for the thin soft shadow to fade cleanly to nothing. */
    private const val PAD_PX = 32
    internal const val CREAM_RGB = 0xF5F1E4
    internal const val INK_RGB = 0x161311

    internal data class Pass(val width: Float, val blur: Float, val alpha: Int, val rgb: Int, val fillOnly: Boolean = false) {
        val argb: Int get() = ((alpha and 0xFF) shl 24) or (rgb and 0xFFFFFF)
    }

    /** Thin soft ink fall-off, a crisp hair of dark edge, then the cream letters on top. */
    internal val PASSES = listOf(
        Pass(width = 18f, blur = 11f, alpha = 110, rgb = INK_RGB),
        Pass(width = 13f, blur = 5f, alpha = 195, rgb = INK_RGB),
        Pass(width = 9f, blur = 1.2f, alpha = 248, rgb = INK_RGB),
        Pass(width = 0f, blur = 0f, alpha = 255, rgb = CREAM_RGB, fillOnly = true),
    )

    private val paint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = (0xFF shl 24) or CREAM_RGB
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SERIF, 450, false)
            textSize = EM_PX
            style = Paint.Style.FILL
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
    }

    fun widthPerEm(word: String): Float = paint.measureText(word) / EM_PX

    fun bitmap(word: String): Bitmap {
        val width = ceil(paint.measureText(word)).toInt().coerceAtLeast(8) + 2 * PAD_PX
        val height = (EM_PX * HEIGHT_PER_EM).toInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val y = height * 0.5f - (paint.ascent() + paint.descent()) * 0.5f
        for (pass in PASSES) {
            val brush = Paint(paint).apply {
                color = pass.argb
                style = if (pass.fillOnly) Paint.Style.FILL else Paint.Style.FILL_AND_STROKE
                strokeWidth = pass.width
                maskFilter = if (pass.blur > 0f) BlurMaskFilter(pass.blur, BlurMaskFilter.Blur.NORMAL) else null
            }
            canvas.drawText(word, width * 0.5f, y, brush)
        }
        return bitmap
    }

    const val HEIGHT_PER_EM = 1.75f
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
    for (run in layout.arc) SignInk.shadowLine(shape, run, layout.arcHalf, layout.normal)
    for (run in layout.arc) SignInk.creamLine(shape, run, layout.arcHalf, layout.normal)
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
        /* Original cream strokes and arc, backed by a thin soft ink shadow (vertex colours are linear). */
        private val CORE = floatArrayOf(1f, 244f / 255f, 214f / 255f)
        private val ARC = floatArrayOf(230f / 255f, 220f / 255f, 190f / 255f)
        private val SHADOW = linear(ChoiceWordFont.INK_RGB)
        private const val BRUSH = 0.62f
        /* Hair of dark edge close to the stroke, then a small soft fall-off to zero, as fractions of glyph height. */
        private const val EDGE_PAD = 0.022f
        private const val MID_PAD = 0.046f
        private const val OUT_PAD = 0.082f
        private const val SHADOW_EDGE_ALPHA = 0.90f
        private const val SHADOW_MID_ALPHA = 0.36f
        private const val ARC_ALPHA = 0.85f
        private const val ARC_EDGE = 1.9f
        private const val ARC_MID = 3.0f
        private const val ARC_OUT = 4.6f
        private const val ARC_EDGE_ALPHA = 0.82f
        private const val ARC_MID_ALPHA = 0.32f
        private const val CAP_STEPS = 6

        private fun linear(rgb: Int) = Painter.rgb(rgb).let { c -> FloatArray(3) { Painter.linear(c[it]) } }

        fun glyph(word: String, glyphH: Float): InkShape {
            val shape = InkShape()
            val half = glyphH * 0.5f
            val strokes = ChoiceStrokes.of(word).orEmpty()
            for (stroke in strokes) shadowRibbon(shape, stroke, half, glyphH)
            for (stroke in strokes) ribbon(shape, stroke, half, CORE, 1f, glyphH * 0.004f)
            if (shape.positions.isEmpty()) shape.point(0f, 0f, 0f, CORE, 0f)
            return shape
        }

        private fun shadowRibbon(shape: InkShape, stroke: ChoiceStroke, half: Float, glyphH: Float) {
            val samples = ChoiceStrokes.curve(stroke)
            val count = samples.size / 2
            if (count < 2) return
            val closed = nearly(samples[0], samples[1], samples[count * 2 - 2], samples[count * 2 - 1])
            val edgePad = EDGE_PAD * glyphH
            val midPad = MID_PAD * glyphH
            val outPad = OUT_PAD * glyphH
            val rows = Array(count) { IntArray(6) }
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
                val core = BRUSH * ChoiceStrokes.width(stroke, k) * half
                val rEdge = core + edgePad
                val rMid = core + midPad
                val rOut = core + outPad
                val nx = -ty
                val ny = tx
                val x = samples[i * 2] * half
                val y = samples[i * 2 + 1] * half
                val row = rows[i]
                row[0] = shape.point(x + nx * rOut, y + ny * rOut, 0f, SHADOW, 0f)
                row[1] = shape.point(x + nx * rMid, y + ny * rMid, 0f, SHADOW, SHADOW_MID_ALPHA)
                row[2] = shape.point(x + nx * rEdge, y + ny * rEdge, 0f, SHADOW, SHADOW_EDGE_ALPHA)
                row[3] = shape.point(x - nx * rEdge, y - ny * rEdge, 0f, SHADOW, SHADOW_EDGE_ALPHA)
                row[4] = shape.point(x - nx * rMid, y - ny * rMid, 0f, SHADOW, SHADOW_MID_ALPHA)
                row[5] = shape.point(x - nx * rOut, y - ny * rOut, 0f, SHADOW, 0f)
            }
            for (i in 0 until count - 1) {
                val a = rows[i]
                val b = rows[i + 1]
                for (c in 0 until 5) shape.quad(a[c], a[c + 1], b[c + 1], b[c])
            }
            if (!closed) {
                shadowFan(shape, samples, 0, 1, half, BRUSH * ChoiceStrokes.width(stroke, 0f) * half, edgePad, midPad, outPad)
                shadowFan(shape, samples, count - 1, count - 2, half, BRUSH * ChoiceStrokes.width(stroke, 1f) * half, edgePad, midPad, outPad)
            }
        }

        private fun shadowFan(
            shape: InkShape,
            samples: FloatArray,
            at: Int,
            toward: Int,
            half: Float,
            core: Float,
            edgePad: Float,
            midPad: Float,
            outPad: Float,
        ) {
            val x = samples[at * 2] * half
            val y = samples[at * 2 + 1] * half
            var tx = samples[at * 2] - samples[toward * 2]
            var ty = samples[at * 2 + 1] - samples[toward * 2 + 1]
            val tl = sqrt(tx * tx + ty * ty)
            if (tl < 1e-6f) return
            tx /= tl; ty /= tl
            val rEdge = core + edgePad
            val rMid = core + midPad
            val rOut = core + outPad
            val centre = shape.point(x, y, 0f, SHADOW, SHADOW_EDGE_ALPHA)
            val edgeIds = IntArray(CAP_STEPS + 1)
            val midIds = IntArray(CAP_STEPS + 1)
            val outIds = IntArray(CAP_STEPS + 1)
            for (s in 0..CAP_STEPS) {
                val a = (-PI * 0.5 + PI * s / CAP_STEPS).toFloat()
                val cs = cos(a)
                val sn = sin(a)
                val dx = tx * cs - ty * sn
                val dy = tx * sn + ty * cs
                edgeIds[s] = shape.point(x + dx * rEdge, y + dy * rEdge, 0f, SHADOW, SHADOW_EDGE_ALPHA)
                midIds[s] = shape.point(x + dx * rMid, y + dy * rMid, 0f, SHADOW, SHADOW_MID_ALPHA)
                outIds[s] = shape.point(x + dx * rOut, y + dy * rOut, 0f, SHADOW, 0f)
            }
            for (s in 0 until CAP_STEPS) {
                shape.tri(centre, edgeIds[s], edgeIds[s + 1])
                shape.quad(edgeIds[s], midIds[s], midIds[s + 1], edgeIds[s + 1])
                shape.quad(midIds[s], outIds[s], outIds[s + 1], midIds[s + 1])
            }
        }

        fun ribbon(shape: InkShape, stroke: ChoiceStroke, half: Float, rgb: FloatArray, alpha: Float, z: Float) {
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
                val reach = BRUSH * ChoiceStrokes.width(stroke, k) * half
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
            if (!closed) cap(shape, samples, count, z, rgb, alpha, half, stroke)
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
        ) {
            fan(shape, samples, 0, 1, z, rgb, alpha, half, ChoiceStrokes.width(stroke, 0f))
            fan(shape, samples, count - 1, count - 2, z, rgb, alpha, half, ChoiceStrokes.width(stroke, 1f))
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
            var prev = -1
            for (s in 0..CAP_STEPS) {
                val a = (-PI * 0.5 + PI * s / CAP_STEPS).toFloat()
                val cs = cos(a)
                val sn = sin(a)
                val px = x + (tx * cs - ty * sn) * reach
                val py = y + (tx * sn + ty * cs) * reach
                val id = shape.point(px, py, z, rgb, alpha)
                if (prev >= 0) shape.tri(centre, prev, id)
                prev = id
            }
        }

        fun shadowLine(shape: InkShape, samples: List<SignV>, half: Float, normal: SignV) {
            shadowBand(shape, samples, half, normal)
        }

        fun creamLine(shape: InkShape, samples: List<SignV>, half: Float, normal: SignV) {
            band(shape, samples, half, normal, ARC, ARC_ALPHA, lift = half * 0.25f)
        }

        private fun shadowBand(shape: InkShape, samples: List<SignV>, half: Float, normal: SignV) {
            if (samples.size < 2) return
            val n = signNorm(normal)
            val rows = Array(samples.size) { IntArray(6) }
            val rEdge = half * ARC_EDGE
            val rMid = half * ARC_MID
            val rOut = half * ARC_OUT
            for (i in samples.indices) {
                val prev = samples[(i - 1).coerceAtLeast(0)]
                val next = samples[(i + 1).coerceAtMost(samples.lastIndex)]
                val tangent = signNorm(next - prev)
                val side = signNorm(signCross(n, tangent))
                val a = samples[i]
                val row = rows[i]
                fun at(s: Float, alpha: Float) =
                    shape.point(a.x + side.x * s, a.y + side.y * s, a.z + side.z * s, SHADOW, alpha)
                row[0] = at(rOut, 0f)
                row[1] = at(rMid, ARC_MID_ALPHA)
                row[2] = at(rEdge, ARC_EDGE_ALPHA)
                row[3] = at(-rEdge, ARC_EDGE_ALPHA)
                row[4] = at(-rMid, ARC_MID_ALPHA)
                row[5] = at(-rOut, 0f)
            }
            for (i in 0 until samples.size - 1) {
                val a = rows[i]
                val b = rows[i + 1]
                for (c in 0 until 5) shape.quad(a[c], a[c + 1], b[c + 1], b[c])
            }
        }

        private fun band(shape: InkShape, samples: List<SignV>, half: Float, normal: SignV, rgb: FloatArray, alpha: Float, lift: Float = 0f) {
            val n = signNorm(normal)
            val off = n * lift
            val ids = ArrayList<Int>(samples.size * 2)
            for (i in samples.indices) {
                val prev = samples[(i - 1).coerceAtLeast(0)]
                val next = samples[(i + 1).coerceAtMost(samples.lastIndex)]
                val tangent = signNorm(next - prev)
                val side = signNorm(signCross(n, tangent)) * half
                val a = samples[i] + off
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
