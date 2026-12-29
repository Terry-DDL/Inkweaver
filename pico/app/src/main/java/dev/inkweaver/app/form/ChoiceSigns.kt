package dev.inkweaver.app.form

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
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
import dev.inkweaver.app.paint.WorldTextures
import kotlin.math.PI
import kotlin.math.max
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
    val arc: List<SignV>,
    val arcHalf: Float,
    val normal: SignV = SignV(0f, 0f, 1f),
)

/**
 * Up to three signs clear of [top]. A sign is about 4.5 degrees tall and its word about 2,
 * whatever the distance. [halfWidth] is the thing's half width as the eye sees it.
 * None at all when [words] is empty. More than three keeps the first three.
 *
 * A wide crown can fill the whole 30 degree window. Those signs stay inside the window
 * and may cross the outline. There is no nearer place that is also outside that silhouette.
 */
internal object ChoiceSignLayout {
    const val SIGN_DEGREES = 4.5f
    const val WORD_DEGREES = 2f
    const val HOVER_SCALE = 1.2f
    private const val WORD_GAP_OF_WORD = 0.28f
    private const val HAND_MARGIN_OF_GLYPH = 0.15f
    private const val PLANE_SLACK = 0.5f

    fun places(words: List<String>, top: SignV, halfWidth: Float, eye: SignV): SignLayout {
        val shown = words.take(3).filter { it.isNotEmpty() }
        if (shown.isEmpty() || halfWidth.isNaN()) return SignLayout(emptyList(), emptyList(), 0f, SignV(0f, 0f, 1f))
        val width = halfWidth.coerceAtLeast(0f)
        val look = lookOf(top, eye)
        val h = (look.reach / pull()).coerceAtLeast(0.08f)
        val n = shown.size
        val ratios = FloatArray(n) { wordWidthOverHeight(shown[it]) }
        val glyph = FloatArray(n) { sized(h, SIGN_DEGREES) }
        val wordH = FloatArray(n) { sized(h, WORD_DEGREES) }
        val gap = FloatArray(n) { wordH[it] * WORD_GAP_OF_WORD }
        var rowX = FloatArray(n)
        var rowY = FloatArray(n)
        var halfSpan = 0f
        var yOuter = top.y
        var bow = 0f
        repeat(4) {
            val box = FloatArray(n) { max(glyph[it] * 0.5f, wordH[it] * ratios[it] * 0.5f) }
            val row = rowOf(n, box, glyph, wordH, gap, width, h, look.reach, top.y, eye.y)
            rowX = row.x
            rowY = row.y
            halfSpan = row.halfSpan
            yOuter = row.yOuter
            bow = row.bow
            for (i in 0 until n) {
                val d = signLen(at(look, eye, h, rowX[i], rowY[i]) - eye).coerceAtLeast(0.08f)
                glyph[i] = sized(d, SIGN_DEGREES)
                wordH[i] = sized(d, WORD_DEGREES)
                gap[i] = wordH[i] * WORD_GAP_OF_WORD
            }
        }
        val box = FloatArray(n) { max(glyph[it] * 0.5f, wordH[it] * ratios[it] * 0.5f) }
        val row = rowOf(n, box, glyph, wordH, gap, width, h, look.reach, top.y, eye.y)
        rowX = row.x
        rowY = row.y
        halfSpan = row.halfSpan
        yOuter = row.yOuter
        bow = row.bow
        for (pass in 0 until 4) {
            var moved = false
            for (i in 0 until n) {
                val center = at(look, eye, h, rowX[i], rowY[i])
                val d = signLen(center - eye).coerceAtLeast(0.08f)
                val g = sized(d, SIGN_DEGREES)
                val w = sized(d, WORD_DEGREES)
                val half = max(g * 0.5f, w * ratios[i] * 0.5f)
                val turned = frameOf(signNorm(eye - center))
                val peak = peak(
                    center,
                    turned,
                    half,
                    g * 0.5f,
                    -(g * 0.5f + w * WORD_GAP_OF_WORD + w),
                    eye,
                    look,
                )
                if (peak.up > 24.6f) {
                    rowY[i] -= h * tanDeg(peak.up - 24.2f)
                    moved = true
                }
                val limit = h * tanDeg(29f)
                val reach = kotlin.math.abs(rowX[i]) + half
                if (peak.side > 29.5f && reach > limit && kotlin.math.abs(rowX[i]) > 1e-4f) {
                    rowX[i] *= ((limit - half).coerceAtLeast(0f) / kotlin.math.abs(rowX[i]))
                    moved = true
                }
            }
            if (!moved) break
        }
        spread(n, rowX, rowY, ratios, look, eye, h)
        if (n >= 2) {
            yOuter = if (n == 3) minOf(rowY[0], rowY[2]) else minOf(rowY[0], rowY[1])
            val crest = if (n == 3) rowY[1] else yOuter + bow
            bow = (crest - yOuter).coerceAtLeast(0f)
            halfSpan = maxOf(kotlin.math.abs(rowX[0]), kotlin.math.abs(rowX[n - 1])).coerceAtLeast(1e-4f)
        }
        val places = shown.mapIndexed { i, word ->
            val center = at(look, eye, h, rowX[i], rowY[i])
            val d = signLen(center - eye).coerceAtLeast(0.08f)
            val g = sized(d, SIGN_DEGREES)
            val w = sized(d, WORD_DEGREES)
            val turned = frameOf(signNorm(eye - center))
            SignPlace(
                word = word,
                center = center,
                right = turned.right,
                up = turned.up,
                normal = turned.normal,
                glyphH = g,
                halfW = max(g, w * ratios[i]) * 0.5f,
                wordHalf = w * ratios[i] * 0.5f,
                wordH = w,
                wordGap = w * WORD_GAP_OF_WORD,
            )
        }
        val arc = if (places.size < 2 || halfSpan < 1e-4f) emptyList() else {
            List(24) { s ->
                val t = s / 23f
                val x = -halfSpan + 2f * halfSpan * t
                val q = x / halfSpan
                at(look, eye, h, x, yOuter + bow * (1f - q * q))
            }
        }
        val mid = places[places.size / 2].center
        return SignLayout(places, arc, places[places.size / 2].glyphH * 0.05f, signNorm(eye - mid))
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
            val margin = HAND_MARGIN_OF_GLYPH * sign.glyphH
            val bottom = -(sign.glyphH * 0.5f + sign.wordGap + sign.wordH)
            val top = sign.glyphH * 0.5f
            if (kotlin.math.abs(x) <= sign.halfW + margin && y <= top + margin && y >= bottom - margin) {
                val dist = x * x + y * y
                if (dist < bestDist) {
                    bestDist = dist
                    best = i
                }
            }
        }
        return best
    }

    /** Width of the quiet serif line divided by its height. Ratios follow the inscription measure. */
    fun wordWidthOverHeight(word: String): Float {
        var units = 0f
        for (c in word) units += charRatio(c) * WIDTH_SAFETY
        if (units <= 0f) return 0f
        return units / CAP_OF_FONT * QUAD_SLACK
    }

    private fun charRatio(c: Char): Float = when {
        c == ' ' -> 0.28f
        c in "WMQG@%" -> 0.84f
        c.isUpperCase() || c.isDigit() -> 0.68f
        c in "ilIjtfr1.,:;'!|()- " -> 0.32f
        else -> 0.50f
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

    private data class Row(
        val x: FloatArray,
        val y: FloatArray,
        val halfSpan: Float,
        val yOuter: Float,
        val bow: Float,
    )

    private data class Peak(val up: Float, val side: Float)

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

    /** Push neighbors apart in the shared view until their quads miss, staying inside the window. */
    private fun spread(
        n: Int,
        rowX: FloatArray,
        rowY: FloatArray,
        ratios: FloatArray,
        look: Look,
        eye: SignV,
        h: Float,
    ) {
        if (n < 2) return
        val cap = eye.y + h * tanDeg(22.2f)
        val edge = h * tanDeg(29f)
        for (pass in 0 until 6) {
            val centers = Array(n) { at(look, eye, h, rowX[it], rowY[it]) }
            var sum = SignV(0f, 0f, 0f)
            for (c in centers) sum += c
            val centroid = sum * (1f / n)
            val view = signNorm(centroid - eye)
            var right = signCross(SignV(0f, 1f, 0f), view)
            if (signLen(right) < 1e-4f) right = SignV(1f, 0f, 0f)
            right = signNorm(right)
            val up = signNorm(signCross(view, right))
            val minU = FloatArray(n) { Float.MAX_VALUE }
            val maxU = FloatArray(n) { -Float.MAX_VALUE }
            val minV = FloatArray(n) { Float.MAX_VALUE }
            val maxV = FloatArray(n) { -Float.MAX_VALUE }
            for (i in 0 until n) {
                val d = signLen(centers[i] - eye).coerceAtLeast(0.08f)
                val g = sized(d, SIGN_DEGREES)
                val w = sized(d, WORD_DEGREES)
                val half = max(g, w * ratios[i]) * 0.5f
                val bot = -(g * 0.5f + w * WORD_GAP_OF_WORD + w)
                val turned = frameOf(signNorm(eye - centers[i]))
                for (x in floatArrayOf(-half, half)) {
                    for (y in floatArrayOf(bot, g * 0.5f)) {
                        val rel = centers[i] + turned.right * x + turned.up * y - eye
                        val depth = signDot(rel, view).coerceAtLeast(1e-3f)
                        val flat = rel - view * signDot(rel, view)
                        val u = signDot(flat, right) / depth
                        val v = signDot(flat, up) / depth
                        if (u < minU[i]) minU[i] = u
                        if (u > maxU[i]) maxU[i] = u
                        if (v < minV[i]) minV[i] = v
                        if (v > maxV[i]) maxV[i] = v
                    }
                }
            }
            var moved = false
            for (i in 0 until n) {
                for (j in i + 1 until n) {
                    val overlapU = minOf(maxU[i], maxU[j]) - maxOf(minU[i], minU[j])
                    val overlapV = minOf(maxV[i], maxV[j]) - maxOf(minV[i], minV[j])
                    if (overlapU <= 0.003f || overlapV <= 0.003f) continue
                    val pushX = (overlapU + 0.006f) * h
                    val pushY = (overlapV + 0.006f) * h
                    val outer = if (kotlin.math.abs(rowX[i]) >= kotlin.math.abs(rowX[j])) i else j
                    val higher = if (rowY[i] >= rowY[j]) i else j
                    val canSlide = kotlin.math.abs(rowX[outer]) > 1e-3f &&
                        kotlin.math.abs(rowX[outer]) + pushX < edge
                    if (overlapU <= overlapV && canSlide) {
                        val sign = if (rowX[outer] >= 0f) 1f else -1f
                        rowX[outer] += sign * pushX
                    } else if (rowY[higher] + pushY <= cap + 1e-3f) {
                        rowY[higher] += pushY
                    } else if (canSlide) {
                        val sign = if (rowX[outer] >= 0f) 1f else -1f
                        rowX[outer] += sign * pushX
                    }
                    moved = true
                }
            }
            if (!moved) break
        }
    }

    /** Outers at the crown and clear of it, or the whole row above it when the sides are full. */
    private fun rowOf(
        n: Int,
        box: FloatArray,
        glyph: FloatArray,
        wordH: FloatArray,
        gap: FloatArray,
        width: Float,
        h: Float,
        reach: Float,
        topY: Float,
        eyeY: Float,
    ): Row {
        val glyphRef = glyph.max()
        val gapM = max(0.22f * glyphRef, 0.02f * h)
        val outerBox = if (n == 1) box[0] else max(box[0], box[n - 1])
        val cap = FloatArray(n) { eyeY + h * tanDeg(22.2f) }
        fun stack(i: Int) = glyph[i] * 0.5f + gap[i] + wordH[i]
        // The sign plane is nearer than the crown, so a word that sits on top.y still
        // crosses the crown in the picture when the crown is below the eye.
        val depth = if (reach < 1e-3f) 1f else (h / reach).coerceIn(0.05f, 1f)
        val crown = maxOf(topY, eyeY + (topY - eyeY) * depth)
        val yAbove = FloatArray(n) { minOf(crown + stack(it) + 0.08f * glyph[it], cap[it]) }
        val ySide = FloatArray(n) { minOf(topY, cap[it]) }
        val spanSign = width + 1.5f * glyphRef
        val spanAngle = h * tanDeg(12f)
        val spanClear = width + outerBox
        val spanNeigh = when (n) {
            2 -> (box[0] + box[1] + gapM) * 0.5f
            3 -> max(box[0], box[2]) + box[1] + gapM
            else -> 0f
        }
        val maxEdge = h * tanDeg(29f)
        val maxHs = (maxEdge - outerBox).coerceAtLeast(0f)
        val middleClears = n < 3 || yAbove[1] >= crown + stack(1) - 1e-3f
        val besideFits = n == 1 || (spanClear <= maxHs + 1e-3f && spanNeigh <= maxHs + 1e-3f)
        if (n == 1) {
            val aboveOk = yAbove[0] >= crown + stack(0) - 1e-3f && box[0] <= maxEdge
            if (aboveOk) return Row(floatArrayOf(0f), yAbove, 0f, yAbove[0], 0f)
            val want = maxOf(spanClear, spanSign, spanAngle)
            val x = if (want <= maxHs) want else maxHs
            return Row(floatArrayOf(x), floatArrayOf(ySide[0]), kotlin.math.abs(x), ySide[0], 0f)
        }
        if (besideFits && middleClears) {
            val hs = minOf(maxOf(spanSign, spanAngle, spanClear, spanNeigh), maxHs)
            if (n == 2) {
                val y = floatArrayOf(ySide[0], ySide[1])
                val yO = minOf(y[0], y[1])
                val bowRoom = minOf(cap[0], cap[1]) - yO
                val b = minOf(glyphRef * 0.45f, bowRoom.coerceAtLeast(0f))
                return Row(floatArrayOf(-hs, hs), y, hs, yO, b)
            }
            val y = floatArrayOf(ySide[0], 0f, ySide[2])
            y[1] = minOf(cap[1], maxOf(yAbove[1], maxOf(y[0], y[2]) + glyphRef * 0.45f))
            val yO = minOf(y[0], y[2])
            return Row(floatArrayOf(-hs, 0f, hs), y, hs, yO, (y[1] - yO).coerceAtLeast(0f))
        }
        val aboveOk = (0 until n).all { yAbove[it] >= crown + stack(it) - 1e-3f }
        if (n == 2) {
            val hs = minOf(maxOf(spanNeigh, spanAngle), maxHs)
            val y = FloatArray(2) { if (aboveOk) yAbove[it] else minOf(ySide[it], cap[it]) }
            val yO = minOf(y[0], y[1])
            val bowRoom = minOf(cap[0], cap[1]) - yO
            val b = if (aboveOk) minOf(glyphRef * 0.25f, bowRoom.coerceAtLeast(0f)) else 0f
            return Row(floatArrayOf(-hs, hs), y, hs.coerceAtLeast(1e-4f), yO, b)
        }
        val y = FloatArray(3)
        val hs = if (aboveOk) {
            y[0] = yAbove[0]
            y[2] = yAbove[2]
            y[1] = minOf(cap[1], yAbove[1] + glyphRef * 0.25f)
            minOf(maxOf(spanNeigh, spanAngle), maxHs)
        } else if (spanClear <= maxHs) {
            y[0] = ySide[0]
            y[2] = ySide[2]
            y[1] = minOf(cap[1], maxOf(ySide[1], yAbove[1]))
            minOf(maxOf(spanClear, spanNeigh, spanAngle), maxHs)
        } else {
            val packed = minOf(maxOf(spanNeigh, h * tanDeg(8f)), maxHs)
            y[0] = minOf(cap[0], eyeY + h * tanDeg(18f))
            y[2] = minOf(cap[2], y[0])
            y[1] = minOf(cap[1], y[0] + glyphRef * 0.2f)
            packed
        }
        val yO = minOf(y[0], y[2])
        return Row(floatArrayOf(-hs, 0f, hs), y, hs.coerceAtLeast(1e-4f), yO, (y[1] - yO).coerceAtLeast(0f))
    }

    private fun peak(
        center: SignV,
        turned: Frame,
        halfW: Float,
        top: Float,
        bottom: Float,
        eye: SignV,
        look: Look,
    ): Peak {
        var up = -90f
        var side = 0f
        for (x in floatArrayOf(-halfW, halfW)) {
            for (y in floatArrayOf(bottom, top)) {
                val rel = center + turned.right * x + turned.up * y - eye
                val forward = signDot(rel, look.ahead).coerceAtLeast(1e-4f)
                val lateral = kotlin.math.abs(signDot(rel, look.right))
                val sideDeg = kotlin.math.atan2(lateral, forward) * 180f / PI.toFloat()
                val worldH = sqrt(rel.x * rel.x + rel.z * rel.z).coerceAtLeast(1e-4f)
                val upDeg = kotlin.math.atan2(rel.y, worldH) * 180f / PI.toFloat()
                if (upDeg > up) up = upDeg
                if (sideDeg > side) side = sideDeg
            }
        }
        return Peak(up, side)
    }

    private const val WIDTH_SAFETY = 1.04f
    private const val CAP_OF_FONT = 0.70f
    private const val QUAD_SLACK = 1.12f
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

    fun show(choices: List<Choice>, top: Vector3, halfWidth: Float, eye: Vector3) {
        val words = choices.take(3).map { it.word }
        val next = ChoiceSignLayout.places(
            words,
            SignV(top.x, top.y, top.z),
            halfWidth,
            SignV(eye.x, eye.y, eye.z),
        )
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
        if (next == alpha && next > 0f) return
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
            glyphs += InkPiece(
                "choice_sign_$index",
                glyphShape(place.word, place.glyphH),
                order,
                EnvironmentOrder.MAKING + 2,
                holder,
            )
            labelOf(place.word, place)?.let { labels += it }
        }
        if (layout.arc.size >= 2) {
            arc = InkPiece(
                "choice_arc",
                arcShape(layout.arc, layout.arcHalf, layout.normal),
                order,
                EnvironmentOrder.MAKING + 1,
                holder,
            )
        }
    }

    private fun labelOf(word: String, place: SignPlace): InkPiece? {
        val bitmap = try {
            wordBitmap(word)
        } catch (_: Throwable) {
            null
        } ?: return null
        val texture = try {
            WorldTextures.uploadBitmap(bitmap, "inkweaver_choice_word_${serial++}")
        } catch (_: Throwable) {
            null
        } ?: return null
        textures += texture
        val shape = InkShape()
        val hw = place.wordHalf.coerceAtLeast(place.wordH * 0.2f)
        val top = -(place.glyphH * 0.5f + place.wordGap)
        val bot = top - place.wordH
        val z = place.glyphH * 0.02f
        fun put(x: Float, y: Float, u: Float, v: Float) {
            shape.point(x, y, z, WHITE, 1f)
            shape.uvs += Vector2(u, v)
        }
        put(-hw, bot, 0f, 0f)
        put(hw, bot, 1f, 0f)
        put(hw, top, 1f, 1f)
        put(-hw, top, 0f, 1f)
        shape.quad(0, 1, 2, 3)
        return InkPiece("choice_word_$word", shape, order, EnvironmentOrder.MAKING + 3, holder, texture, sampler)
    }

    private fun apply() {
        val fade = alpha
        layout.places.forEachIndexed { i, place ->
            val on = i == hover && hover >= 0
            val scale = if (on) ChoiceSignLayout.HOVER_SCALE else 1f
            val bright = if (on) 1f else REST_DIM
            val shown = fade * bright
            glyphs.getOrNull(i)?.let { piece ->
                piece.show(shown, place.center.toVector(), Vector3(scale, scale, scale))
                turn(piece, place)
            }
            labels.getOrNull(i)?.let { piece ->
                piece.show(shown, place.center.toVector(), Vector3(scale, scale, scale))
                turn(piece, place)
            }
        }
        arc?.show(fade * ARC_DIM)
    }

    private fun turn(piece: InkPiece, place: SignPlace) {
        val q = signQuat(place.right, place.up, place.normal)
        piece.entity.components[TransformComponent::class.java]?.setQuaternion(Quat(q[0], q[1], q[2], q[3]))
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
        val WHITE = floatArrayOf(1f, 1f, 1f)
        val CORE = floatArrayOf(1f, 244f / 255f, 214f / 255f)
        val GLOW = floatArrayOf(1f, 214f / 255f, 130f / 255f)
        val ARC = floatArrayOf(230f / 255f, 220f / 255f, 190f / 255f)
        const val BRUSH = 0.62f
        const val GLOW_WIDTH = 2.4f
        const val REST_DIM = 0.78f
        const val ARC_DIM = 0.9f

        fun wordBitmap(word: String): Bitmap {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(238, 238, 232)
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
                textSize = 96f
            }
            val measured = paint.measureText(word).coerceAtLeast(8f)
            val width = (measured * 1.08f).toInt().coerceAtLeast(8)
            val height = 128
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val y = height * 0.5f - (paint.ascent() + paint.descent()) * 0.5f
            canvas.drawText(word, width * 0.5f, y, paint)
            return bitmap
        }

        fun glyphShape(word: String, glyphH: Float): InkShape {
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

        fun arcShape(samples: List<SignV>, half: Float, normal: SignV): InkShape {
            val shape = InkShape()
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
            return shape
        }

        fun nearly(ax: Float, ay: Float, bx: Float, by: Float) =
            (ax - bx) * (ax - bx) + (ay - by) * (ay - by) < 1e-8f
    }
}
