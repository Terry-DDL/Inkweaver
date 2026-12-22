package dev.inkweaver.app.lookgate

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin 3D float vector used across mesh generation and CPU painting math.
 */
data class V3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: V3) = V3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: V3) = V3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = V3(x * s, y * s, z * s)
    fun dot(o: V3): Float = x * o.x + y * o.y + z * o.z
    fun cross(o: V3): V3 = V3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun lengthSq(): Float = x * x + y * y + z * z
    fun length(): Float = sqrt(lengthSq())
    fun normalized(): V3 {
        val len = length()
        return if (len > 1e-6f) V3(x / len, y / len, z / len) else V3(0f, 1f, 0f)
    }

    companion object {
        val ZERO = V3(0f, 0f, 0f)
        val UP = V3(0f, 1f, 0f)
    }
}

/**
 * Linear-ish RGB triplet matching the reference shader's color space conventions (`0..1`).
 */
data class Rgb(val r: Float, val g: Float, val b: Float) {
    operator fun plus(o: Rgb) = Rgb(r + o.r, g + o.g, b + o.b)
    operator fun times(s: Float) = Rgb(r * s, g * s, b * s)
    operator fun times(o: Rgb) = Rgb(r * o.r, g * o.g, b * o.b)
    fun clamped() = Rgb(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))

    fun toArgb(alpha: Int = 255): Int {
        val cr = (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
        val cg = (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
        val cb = (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
        val ca = alpha.coerceIn(0, 255)
        return (ca shl 24) or (cr shl 16) or (cg shl 8) or cb
    }

    fun toLinearApprox(): Rgb = Rgb(
        r = srgbToLinear(r.coerceIn(0f, 1f)),
        g = srgbToLinear(g.coerceIn(0f, 1f)),
        b = srgbToLinear(b.coerceIn(0f, 1f)),
    )

    companion object {
        fun fromHex(hex: Int): Rgb = Rgb(
            r = ((hex ushr 16) and 0xFF) / 255f,
            g = ((hex ushr 8) and 0xFF) / 255f,
            b = (hex and 0xFF) / 255f,
        )

        fun srgbToLinear(c: Float): Float =
            if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()

        fun linearToSrgb(c: Float): Float =
            if (c <= 0.0031308f) c * 12.92f else (1.055 * c.toDouble().pow(1.0 / 2.4) - 0.055).toFloat()
    }
}

/**
 * Exact Kotlin port of the reference shader's noise, stepped wash, mineral pigment,
 * scale pattern, cunfa stroke, and distance mist formulas (`web-reference.html`).
 */
object InkPaintMath {
    // MOODC.dawn (approved blue-green mineral landscape palette)
    val COLOR_PAPER: Rgb = Rgb.fromHex(0xF3DFC0) // warm silk
    val COLOR_TOP: Rgb = Rgb.fromHex(0xA9C4BD)   // celadon zenith
    val COLOR_SUN: Rgb = Rgb.fromHex(0xCF4A2C)   // cinnabar sun
    val COLOR_INK: Rgb = Rgb(0.085f, 0.075f, 0.070f)

    // MOOD.dawn (black ink on warm paper starting state for the bloom)
    val MONO_PAPER: Rgb = Rgb(0.914f, 0.886f, 0.822f) // #e9e2d2
    val MONO_TOP: Rgb = Rgb(0.720f, 0.700f, 0.650f)
    val MONO_SUN: Rgb = Rgb.fromHex(0x8D8578)         // muted wash disc in monochrome start

    // Key mineral pigments from web-reference.html
    val QILIN_MALACHITE: Rgb = Rgb.fromHex(0x2F7F73)
    val QILIN_ACCENT_CINNABAR: Rgb = Rgb.fromHex(0xB5402A)
    val FLAME_CINNABAR: Rgb = Rgb.fromHex(0xC8442A)
    val FLAME_ORANGE_TIP: Rgb = Rgb.fromHex(0xE06A32)
    val IVORY: Rgb = Rgb.fromHex(0xE9DFC6)
    val GOLD_EYE: Rgb = Rgb.fromHex(0xE0A030)
    val SUMI_INK: Rgb = Rgb.fromHex(0x1B1714)

    val ROCK_MALACHITE: Rgb = Rgb.fromHex(0x3F8C86)
    val ROCK_OCHRE: Rgb = Rgb.fromHex(0xCFA56A)
    val MOUNT_AZURITE: Rgb = Rgb.fromHex(0x1F6F93)
    val MOUNT_MALACHITE: Rgb = Rgb.fromHex(0x6AA57C)
    val TRUNK_UMBER: Rgb = Rgb.fromHex(0x6B4531)
    val WATER_TEAL: Rgb = Rgb(0.30f, 0.57f, 0.55f)
    val WATER_RIPPLE_INK: Rgb = Rgb(0.06f, 0.28f, 0.36f)
    val RIDGE_OCHRE: Rgb = Rgb(0.80f, 0.66f, 0.44f)
    val RIDGE_MALACHITE: Rgb = Rgb(0.36f, 0.62f, 0.47f)
    val RIDGE_AZURITE: Rgb = Rgb(0.10f, 0.36f, 0.53f)
    val RIDGE_INK: Rgb = Rgb(0.09f, 0.20f, 0.27f)
    val NEEDLE_DARK: Rgb = Rgb(0.06f, 0.25f, 0.24f)
    val NEEDLE_LIGHT: Rgb = Rgb(0.16f, 0.47f, 0.36f)
    val GOLD_CREST: Rgb = Rgb(0.80f, 0.63f, 0.32f)

    // Key painted light direction from inkMat (cl > 0.5)
    val KEY_LIGHT_DIR: V3 = V3(-0.45f, 0.85f, 0.50f).normalized()
    // Sun direction matching sky shader (line 167)
    val SUN_DIR: V3 = V3(0.50f, 0.34f, -0.80f).normalized()

    fun fract(x: Float): Float = x - floor(x)

    fun mix(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    fun mix(a: Rgb, b: Rgb, t: Float): Rgb {
        val k = t.coerceIn(0f, 1f)
        return Rgb(
            r = a.r + (b.r - a.r) * k,
            g = a.g + (b.g - a.g) * k,
            b = a.b + (b.b - a.b) * k,
        )
    }

    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val denom = edge1 - edge0
        if (abs(denom) < 1e-6f) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / denom).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun h3(x: Float, y: Float, z: Float): Float {
        val px = fract(x * 0.3183f + 0.1f) * 17f
        val py = fract(y * 0.3183f + 0.1f) * 17f
        val pz = fract(z * 0.3183f + 0.1f) * 17f
        return fract(px * py * pz * (px + py + pz))
    }

    fun n3(x: Float, y: Float, z: Float): Float {
        val ix = floor(x)
        val iy = floor(y)
        val iz = floor(z)
        var fx = x - ix
        var fy = y - iy
        var fz = z - iz
        fx = fx * fx * (3f - 2f * fx)
        fy = fy * fy * (3f - 2f * fy)
        fz = fz * fz * (3f - 2f * fz)

        val n000 = h3(ix, iy, iz)
        val n100 = h3(ix + 1f, iy, iz)
        val n010 = h3(ix, iy + 1f, iz)
        val n110 = h3(ix + 1f, iy + 1f, iz)
        val n001 = h3(ix, iy, iz + 1f)
        val n101 = h3(ix + 1f, iy, iz + 1f)
        val n011 = h3(ix, iy + 1f, iz + 1f)
        val n111 = h3(ix + 1f, iy + 1f, iz + 1f)

        val x00 = mix(n000, n100, fx)
        val x10 = mix(n010, n110, fx)
        val x01 = mix(n001, n101, fx)
        val x11 = mix(n011, n111, fx)
        return mix(mix(x00, x10, fy), mix(x01, x11, fy), fz)
    }

    fun fb(x: Float, y: Float, z: Float, octaves: Int = 5): Float {
        var px = x
        var py = y
        var pz = z
        var a = 0.5f
        var s = 0f
        for (i in 0 until octaves) {
            s += a * n3(px, py, pz)
            px = px * 2.03f + 7f
            py = py * 2.03f + 7f
            pz = pz * 2.03f + 7f
            a *= 0.5f
        }
        return s
    }

    /** Fast allocation-free 2D integer hash noise returning `[0, 1]`. */
    fun hash2i(ix: Int, iy: Int, seed: Int = 0): Float {
        var n = ix * 374761393 + iy * 668265263 + seed * 1442695041
        n = (n xor (n ushr 13)) * 1274126177
        return ((n xor (n ushr 16)) and 0x7FFFFFFF) * (1f / 2147483647f)
    }

    /** Fast smooth 2D value noise returning `[0, 1]`. */
    fun n2(x: Float, y: Float, seed: Int = 0): Float {
        val ix = floor(x).toInt()
        val iy = floor(y).toInt()
        var fx = x - ix
        var fy = y - iy
        fx = fx * fx * (3f - 2f * fx)
        fy = fy * fy * (3f - 2f * fy)
        val n00 = hash2i(ix, iy, seed)
        val n10 = hash2i(ix + 1, iy, seed)
        val n01 = hash2i(ix, iy + 1, seed)
        val n11 = hash2i(ix + 1, iy + 1, seed)
        val a = n00 + (n10 - n00) * fx
        val b = n01 + (n11 - n01) * fx
        return a + (b - a) * fy
    }

    /** Fast 2D FBM returning approximately `[0, 1]`. */
    fun fb2(x: Float, y: Float, octaves: Int = 3, seed: Int = 0): Float {
        var px = x
        var py = y
        var amp = 0.5f
        var sum = 0f
        var norm = 0f
        for (i in 0 until octaves) {
            sum += amp * n2(px, py, seed + i * 31)
            norm += amp
            px = px * 2.03f + 7.1f
            py = py * 2.03f + 3.7f
            amp *= 0.5f
        }
        return if (norm > 0f) sum / norm else 0f
    }

    fun seedN(x: Float, s: Float): Float {
        val f = floor(x)
        val u = x - f
        fun h(n: Float): Float = fract((sin(n * 127.1 + s * 311.7) * 43758.5).toFloat())
        val k = u * u * (3f - 2f * u)
        return mix(h(f), h(f + 1f), k)
    }

    /** Exact overlapping scale-arc pattern from `web-reference.html` line 91. */
    fun scalePattern(u: Float, v: Float): Float {
        val su = u * 2.4f
        val sv = v * 3.2f
        var d = 9f
        for (i in 0..1) {
            val shift = i * 0.5f
            val fx = fract(su + shift) - 0.5f
            val fy = fract(sv + shift) - 0.95f
            val dist = abs(hypot(fx, fy * 0.92f) - 0.52f)
            if (dist < d) d = dist
        }
        return smoothstep(0.09f, 0.02f, d)
    }

    /**
     * Exact port of `inkMat` `cl > 0.5` branch (lines 104-110).
     */
    fun shadeInkMatColor(
        localPos: V3,
        worldPos: V3,
        normal: V3,
        viewerPos: V3,
        col: Rgb,
        col2: Rgb = col,
        acc: Rgb = QILIN_ACCENT_CINNABAR,
        grad: Float = 0f,
        patternStrength: Float = 0f,
        pap: Rgb = COLOR_PAPER,
        mistNear: Float = 14f,
        mistFar: Float = 105f,
        mistStrength: Float = 0.88f,
        includeSilhouetteDarkening: Boolean = false,
    ): Rgb {
        var n = normal.normalized()
        val v = (viewerPos - worldPos).normalized()
        if (n.dot(v) < 0f) n = n * -1f

        val g = fb(localPos.x * 2.2f + 3f, localPos.y * 2.2f + 3f, localPos.z * 2.2f + 3f, 4)

        var base = if (grad > 0f) {
            mix(col2, col, smoothstep(0f, grad, localPos.y + (g - 0.5f) * 0.45f * grad))
        } else {
            col
        }

        if (patternStrength > 0f) {
            base = mix(base, (acc * 1.15f).clamped(), (patternStrength * 0.8f).coerceIn(0f, 1f))
        }

        val gr = n3(worldPos.x * 46f, worldPos.y * 46f, worldPos.z * 46f) * 0.55f +
            n3(worldPos.x * 19f, worldPos.y * 19f, worldPos.z * 19f) * 0.45f
        val grainMul = 0.88f + 0.24f * gr
        base = base * grainMul

        val q = n.dot(KEY_LIGHT_DIR) + (g - 0.5f) * 0.55f
        var s = smoothstep(-0.45f, 0.75f, q)
        s = mix(s, floor(s * 4f + 0.5f) / 4f, 0.35f)

        val shadowCol = Rgb(base.r * 0.46f, base.g * 0.50f, base.b * 0.60f)
        val litCol = Rgb(base.r * 1.12f + 0.05f, base.g * 1.08f + 0.035f, base.b * 0.98f)
        var c = mix(shadowCol, litCol, s)
        c = mix(c, pap, 0.10f * s)

        if (grad > 0f) {
            val invG = 1f / max(grad, 0.3f) * 0.55f
            val cs = smoothstep(
                0.60f,
                0.80f,
                n3(
                    (localPos.x * 9f + localPos.y * 5f) * invG,
                    localPos.y * 3.2f * invG,
                    localPos.z * 9f * invG,
                ),
            )
            c = mix(c, base * 0.42f, cs * 0.42f * (1f - s * 0.55f))
            c = mix(c, GOLD_CREST, smoothstep(0.72f, 0.95f, q) * 0.20f * gr)
        }

        if (includeSilhouetteDarkening) {
            val f = max(n.dot(v), 0f)
            val rim = smoothstep(0.30f, 0.04f, f) * (if (grad > 1f) 0f else 0.34f)
            val inkTint = mix(COLOR_INK, base * 0.22f, 0.35f)
            c = mix(c, inkTint, rim * 0.85f)
        }

        val d = (viewerPos - worldPos).length()
        c = mix(c, pap, smoothstep(mistNear, mistFar, d) * mistStrength)
        return c.clamped()
    }

    /**
     * Exact port of `inkMat` `cl <= 0.5` branch (lines 98-103) for the monochrome ink-on-paper start.
     */
    fun shadeInkMatMono(
        localPos: V3,
        worldPos: V3,
        normal: V3,
        viewerPos: V3,
        dark: Float = 0.05f,
        patternStrength: Float = 0f,
        pap: Rgb = MONO_PAPER,
        mistNear: Float = 14f,
        mistFar: Float = 105f,
    ): Rgb {
        var n = normal.normalized()
        val v = (viewerPos - worldPos).normalized()
        if (n.dot(v) < 0f) n = n * -1f

        val g = fb(localPos.x * 2.2f + 3f, localPos.y * 2.2f + 3f, localPos.z * 2.2f + 3f, 4)
        var li = n.dot(KEY_LIGHT_DIR) * 0.5f + 0.5f
        li = mix(li, max(n.dot(v), 0f), 0.34f)
        val rim = (1f - max(n.dot(v), 0f)).toDouble().pow(1.9).toFloat()

        var tone = smoothstep(0.98f, 0.30f, li + (g - 0.5f) * 0.62f) * 0.74f
        tone = mix(tone, floor(tone * 5f + 0.5f) / 5f, 0.35f) + rim * (0.5f + 0.5f * g)
        tone += smoothstep(0.62f, 0.90f, n3(localPos.x * 7f, localPos.y * 34f, localPos.z * 7f)) * 0.16f * (1f - li)
        tone = (tone + dark + patternStrength * 0.38f).coerceIn(0f, 1f)

        val lit = (pap * 1.03f).clamped()
        var c = mix(lit, COLOR_INK, tone)
        val d = (viewerPos - worldPos).length()
        c = mix(c, pap, smoothstep(mistNear, mistFar, d) * 0.88f)
        return c.clamped()
    }
}
