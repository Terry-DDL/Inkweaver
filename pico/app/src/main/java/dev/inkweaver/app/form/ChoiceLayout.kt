package dev.inkweaver.app.form

import java.util.Collections
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** A point in the same space as the hand and the eye. */
internal data class SignV(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: SignV) = SignV(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: SignV) = SignV(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = SignV(x * s, y * s, z * s)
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

/** Something near the eye that no sign should stand behind: its middle and how far it reaches sideways and up. */
internal data class SignCover(val middle: SignV, val halfWide: Float, val halfHigh: Float)

/** Where a sign hears the hand and the click: its picture and word at the size they have when grown. */
internal class SignArea(val halfW: Float, val bottom: Float, val top: Float)

internal fun SignPlace.signArea(): SignArea {
    val k = ChoiceSignLayout.HOVER_SCALE
    return SignArea(halfW * k, -(glyphH * 0.5f + wordGap + wordH) * k, glyphH * 0.5f * k)
}

/**
 * A sign held from the press to the release (IW-556): where the ray aimed when it pressed. It stays the sign's while the
 * ray still aims there, give or take the size of a sign.
 */
internal class SignHold(origin: SignV, direction: SignV, sign: SignV) {
    private val aimed = origin + signNorm(direction) * signLen(sign - origin)

    fun stays(origin: SignV, direction: SignV): Boolean =
        signDot(signNorm(aimed - origin), signNorm(direction)) >= cos(SLIP_DEGREES * PI.toFloat() / 180f)

    companion object {
        const val SLIP_DEGREES = ChoiceSignLayout.SIGN_DEGREES * ChoiceSignLayout.HOVER_SCALE
    }
}

/** How far the signs are turned about the eye from their usual place: to the right and up, in radians. */
internal data class SignShift(val right: Float, val up: Float) {
    companion object {
        val NONE = SignShift(0f, 0f)
    }
}

/**
 * Where the signs have to go so that none lies behind a cover, as the eye sees both now (IW-556): up while there is
 * height, else to a side, all of them together. A cover beyond the signs counts for nothing.
 */
internal object ChoiceSignClear {
    const val MOST_UP_DEGREES = 34f
    private const val SPARE = 0.01f
    /** The way taken is kept while it is not much longer than the shortest, so that the signs do not go to and fro. */
    private const val KEEP = 1.6f
    /** So many steps across a sign and up it, where it is asked what is before it. */
    private const val GRID = 8

    private class Box(val left: Float, val right: Float, val low: Float, val high: Float)

    /** A flat thing through [at], seen from the eye: how far off the ray [way] meets it; null where it does not. */
    private class Flat(val at: SignV, val normal: SignV) {
        fun far(eye: SignV, way: SignV): Float? {
            val into = signDot(way, normal)
            if (abs(into) < 1e-5f) return null
            return (signDot(at - eye, normal) / into).takeIf { it > 0f }
        }
    }

    /** [stage] says where a point of [layout] stands when the signs are turned so; [ahead] is the way to their thing. */
    fun shift(
        layout: SignLayout, eye: SignV, ahead: SignV, cover: SignCover?, was: SignShift, stage: (SignV, SignShift) -> SignV,
    ): SignShift {
        if (cover == null || layout.places.isEmpty()) return SignShift.NONE
        val forward = signNorm(SignV(ahead.x, 0f, ahead.z))
        val side = signNorm(signCross(forward, SignV(0f, 1f, 0f)))
        fun box(points: List<SignV>): Box {
            var left = Float.MAX_VALUE; var right = -Float.MAX_VALUE; var low = Float.MAX_VALUE; var high = -Float.MAX_VALUE
            for (p in points) {
                val v = p - eye
                val f = signDot(v, forward)
                val s = signDot(v, side)
                val az = atan2(s, f)
                val el = atan2(v.y, hypot(f, s))
                left = minOf(left, az); right = maxOf(right, az); low = minOf(low, el); high = maxOf(high, el)
            }
            return Box(left, right, low, high)
        }
        val across = signNorm(signCross(signNorm(cover.middle - eye), SignV(0f, 1f, 0f))) * cover.halfWide
        val tall = SignV(0f, cover.halfHigh, 0f)
        // With the middles of the edges: seen from the eye the top one stands higher than its corners.
        val hide = box(listOf(-1f, 0f, 1f).flatMap { x -> listOf(-1f, 1f).map { y -> cover.middle + across * x + tall * y } })
        val pane = Flat(cover.middle, signNorm(signCross(across, tall)))
        fun boxes(by: SignShift) = layout.places.map { sign ->
            val area = sign.signArea()
            box(listOf(-area.halfW, 0f, area.halfW).flatMap { x ->
                listOf(area.bottom, area.top).map { y -> stage(sign.center + sign.right * x + sign.up * y, by) }
            })
        }
        /* Whether the line from the eye to [p] meets the cover before it gets there. */
        fun before(p: SignV): Boolean {
            val v = p - eye
            val f = signDot(v, forward)
            val s = signDot(v, side)
            val az = atan2(s, f)
            val el = atan2(v.y, hypot(f, s))
            if (az <= hide.left - SPARE || az >= hide.right + SPARE || el <= hide.low - SPARE || el >= hide.high + SPARE) return false
            val cross = pane.far(eye, signNorm(v)) ?: return false
            return cross < signLen(v)
        }
        /* The signs that the cover is before, somewhere on them. */
        fun hidden(by: SignShift) = boxes(by).filterIndexed { i, it ->
            val sign = layout.places[i]
            val area = sign.signArea()
            // Only what is seen to overlap is gone over point by point.
            it.left < hide.right && it.right > hide.left && it.low < hide.high && it.high > hide.low && (0..GRID).any { x ->
                (0..GRID).any { y ->
                    val built = sign.center + sign.right * (area.halfW * (2f * x / GRID - 1f)) +
                        sign.up * (area.bottom + (area.top - area.bottom) * y / GRID)
                    before(stage(built, by))
                }
            }
        }
        if (hidden(SignShift.NONE).isEmpty()) return SignShift.NONE

        /* One way out: its angle grown until no sign is left behind the cover; null where that way does not lead out. */
        fun way(turned: (Float) -> SignShift, need: (Box) -> Float): Pair<SignShift, Float>? {
            var angle = 0f
            repeat(6) {
                val still = hidden(turned(angle))
                if (still.isEmpty()) return turned(angle) to angle
                angle += still.maxOf(need) + SPARE
            }
            return null
        }
        val up = way({ SignShift(0f, it) }, { hide.high - it.low })
            ?.takeIf { (by, _) -> boxes(by).all { it.high <= MOST_UP_DEGREES * PI.toFloat() / 180f } }
        val right = way({ SignShift(it, 0f) }, { hide.right - it.left })
        val left = way({ SignShift(-it, 0f) }, { it.right - hide.left })
        // Height first; a side only where the height is not enough.
        val best = up ?: listOfNotNull(left, right).minByOrNull { it.second } ?: return was
        val kept = when {
            was.right > 0f -> right
            was.right < 0f -> left
            else -> null
        }
        return if (kept != null && kept.second <= best.second * KEEP) kept.first else best.first
    }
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
            val area = sign.signArea()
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
 * Keeps a layout with the thing it was made for. The layout is never made again: it is carried, about the eye, from
 * where the thing's top was ([anchor0] seen from [eye0]) to where it is. So every sign keeps its size to the eye and
 * stays turned to it. "Built" is where the layout was made, "stage" where it is seen now.
 */
internal class SignFollow(private val eye0: SignV, private val anchor0: SignV) {
    private var at = anchor0
    private var eye = eye0
    private val back0 = heading(anchor0 - eye0).let { floatArrayOf(-it[0], -it[1], -it[2], it[3]) }

    private var base = floatArrayOf(0f, 0f, 0f, 1f)
    /** How far the signs are turned away from their usual place. */
    var shift = SignShift.NONE
        private set
    /** The way to the thing. */
    val ahead: SignV get() = at - eye

    /** How the built picture is turned (x, y, z, w) and how large it is made. */
    var turn = floatArrayOf(0f, 0f, 0f, 1f)
        private set
    var scale = 1f
        private set
    /** Where the built picture's origin stands. */
    var origin = SignV(0f, 0f, 0f)
        private set

    /** [anchor] is the thing's top now. Soft, and never more than [MOST_BEHIND_M] behind it. */
    fun step(anchor: SignV, eyeNow: SignV, dt: Float) {
        at += (anchor - at) * (1f - exp(-dt.coerceAtLeast(0f) / SOFT_SEC))
        val behind = anchor - at
        val far = signLen(behind)
        if (far > MOST_BEHIND_M) at = anchor - behind * (MOST_BEHIND_M / far)
        eye = eyeNow
        base = times(heading(at - eye), back0)
        scale = (signLen(at - eye) / signLen(anchor0 - eye0).coerceAtLeast(1e-3f)).coerceAtLeast(1e-3f)
        shift(shift)
    }

    fun shift(by: SignShift) {
        shift = by
        turn = turned(by)
        origin = toStage(SignV(0f, 0f, 0f))
    }

    /** Where [built] would stand with the signs turned [by]. */
    fun stage(built: SignV, by: SignShift): SignV = eye + signRotate(turned(by), built - eye0) * scale

    private fun turned(by: SignShift): FloatArray {
        if (by == SignShift.NONE) return base
        val flat = signNorm(SignV(ahead.x, 0f, ahead.z))
        val side = signNorm(signCross(flat, SignV(0f, 1f, 0f)))
        val s = sin(by.up / 2f)
        val raise = floatArrayOf(side.x * s, side.y * s, side.z * s, cos(by.up / 2f))
        val swing = floatArrayOf(0f, sin(-by.right / 2f), 0f, cos(by.right / 2f))
        return times(swing, times(raise, base))
    }

    fun toStage(built: SignV): SignV = eye + signRotate(turn, built - eye0) * scale

    fun toBuilt(stage: SignV): SignV = eye0 + turnedBack(stage - eye) * (1f / scale)

    /** A direction of the stage as the built picture has it. */
    fun turnedBack(direction: SignV): SignV = signRotate(floatArrayOf(-turn[0], -turn[1], -turn[2], turn[3]), direction)

    private fun heading(to: SignV): FloatArray {
        val ahead = signNorm(to)
        var right = signCross(SignV(0f, 1f, 0f), ahead)
        right = if (signLen(right) < 1e-4f) SignV(1f, 0f, 0f) else signNorm(right)
        return signQuat(right, signNorm(signCross(ahead, right)), ahead)
    }

    /** [b] first, then [a]. */
    private fun times(a: FloatArray, b: FloatArray) = floatArrayOf(
        a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1],
        a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
        a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3],
        a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2],
    )

    companion object {
        const val MOST_BEHIND_M = 0.04f
        const val SOFT_SEC = 0.04f
    }
}
