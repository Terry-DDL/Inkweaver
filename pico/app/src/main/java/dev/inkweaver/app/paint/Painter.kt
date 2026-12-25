package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** The water around the viewer, 0xRRGGBB in sRGB: overhead, at eye level and toward the seabed. */
class WaterColors(val above: Int, val level: Int, val below: Int) {
    private val high = Painter.rgb(above)
    private val middle = Painter.rgb(level)
    private val low = Painter.rgb(below)

    /**
     * Writes the sRGB colour seen in a direction whose unit vector has the height [up], -1 to 1. Everything painted
     * fades into exactly this colour, so the background must use it too.
     */
    fun at(up: Float, out: FloatArray = FloatArray(3)): FloatArray {
        val t = if (up >= 0) Painter.step(0f, 0.9f, up) else Painter.step(0f, 0.75f, -up)
        val end = if (up >= 0) high else low
        for (k in 0..2) out[k] = when (t) {
            0f -> middle[k]
            1f -> end[k]
            else -> Painter.mix(middle[k], end[k], t)
        }
        return out
    }
}

/**
 * Silk and sky colours of one mood, 0xRRGGBB in sRGB. Distance fades into [paper], so the sky at the
 * horizon and the far ground should use the same value.
 */
enum class MoodPalette(
    val paper: Int, val top: Int, val sun: Int, val inkPaper: Int,
    /** Multiplies the scenery, so that a night is not lit like noon. The sculpture keeps its full colour. */
    internal val tone: Int = 0xffffff,
    /** Set under water only. [paper] and [top] then repeat the colours at eye level and overhead. */
    val water: WaterColors? = null,
    /** The same water in the ink version: washes on paper. */
    val inkWater: WaterColors? = null,
) {
    DAWN(0xf3dfc0, 0xa9c4bd, 0xcf4a2c, 0xe9e2d2),
    NOON(0xefe6cb, 0x8dbcc0, 0xd9793a, 0xece7da),
    DUSK(0xf4c795, 0xa07f92, 0xcc3f26, 0xecd3b8),
    NIGHT(0x5a7393, 0x17284a, 0xf6eccb, 0x8c98ab, 0x8c9cc4),
    STORM(0xbfc2b6, 0x5f7276, 0xd9d9d0, 0xbfc0bb, 0xd2d8d8),
    SNOW(0xefeee6, 0xa9c4d2, 0xcf5a48, 0xeef0ef),

    // Under water, in the order of the moods above: deeper serene mineral blue-teal distance (IW-64 Step 8).
    SEA_DAWN(WaterColors(0xf0e8c6, 0x6ba6ab, 0x245a6b), WaterColors(0xf3eddf, 0xd9d6c8, 0x8f928c)),
    SEA_NOON(WaterColors(0xdcf0eb, 0x4ca6ba, 0x1a5674), WaterColors(0xf6f2e6, 0xdadbd0, 0x8b9492)),
    SEA_DUSK(WaterColors(0xeec090, 0x5c809a, 0x223860), WaterColors(0xf2ddc6, 0xd3c4b4, 0x857f82), 0xf0dcd4),
    SEA_NIGHT(WaterColors(0x5288ba, 0x1b376a, 0x0a1636), WaterColors(0xb9c4d2, 0x7f8ca2, 0x3a4560), 0x8ba4d0),
    SEA_STORM(WaterColors(0x9fb8b3, 0x466d7a, 0x1c3747), WaterColors(0xd4d5cc, 0xa9aca8, 0x5c6467), 0xc4d2d0),
    SEA_SNOW(WaterColors(0xe8f3f5, 0x7cb0c2, 0x396884), WaterColors(0xf8f9f7, 0xdce1e1, 0x98a4a9)),

    // The painted desert, in the same order. The sky is cooler and darker than the sand, so that both read apart.
    DESERT_DAWN(0xa9cac6, 0x6fa9b4, 0xcf4a2c, 0xe9e2d2),
    DESERT_NOON(0x9ccbd0, 0x3f8fae, 0xe08a3c, 0xece7da),
    DESERT_DUSK(0xcb9d9b, 0x5f6c98, 0xcc3f26, 0xecd3b8, 0xfaf0ee),
    DESERT_NIGHT(0x3f5c86, 0x14264a, 0xf6eccb, 0x8c98ab, 0x94a4cc),
    DESERT_STORM(0x9f927c, 0x7d7a72, 0xe6d9b4, 0xbfc0bb, 0xdcd8d0),
    DESERT_SNOW(0xa8c4d2, 0x8fb4c8, 0xcf5a48, 0xeef0ef),
    ;

    /** The painted desert. */
    internal val sand get() = name.startsWith("DESERT")

    constructor(water: WaterColors, ink: WaterColors, tone: Int = 0xffffff) :
        this(water.level, water.above, water.above, ink.level, tone, water, ink)

    companion object {
        fun of(mood: Mood, setting: Setting? = null, ground: Ground? = null) =
            entries[mood.ordinal + Mood.entries.size * if (setting == Setting.UNDERWATER) 1 else if (ground == Ground.SAND) 2 else 0]
    }
}

/** Colour of a surface before light, 0xRRGGBB in sRGB. */
sealed class Pigment {
    class Flat(val color: Int) : Pigment()

    /** From [low] at y = 0 to [high] at [height], with an uneven edge. Also turns on brush strokes and gold crests. */
    class Gradient(val low: Int, val high: Int, val height: Float) : Pigment()

    /** One sRGB r, g, b per vertex. */
    class Each(val colors: FloatArray) : Pigment()

    /** Only light, for surfaces whose texture carries the pigment. Fully lit is 1. */
    data object Light : Pigment()
}

/** Linear r, g, b, a per vertex, in colour and as ink on paper. */
class Paint(val color: FloatArray, val ink: FloatArray)

/** Where the light comes from, and how far the wash may stray. */
class Brush(
    /** Ink tone added in the black version, -0.2 to 0.7. */
    val dark: Float = 0f,
    /** 1 for painted surfaces, 0 for things that glow and show their plain pigment. */
    val shade: Float = 1f,
    /** 1 for scenery, which takes the tone of the mood, 0 for the sculpture. */
    val scenery: Float = 0f,
    /** True for painted AI subject solids/details that preserve chroma (cinnabar red, dark ink) in shade (IW-72). */
    val subject: Boolean = false,
)

/**
 * Bakes the blue-green painting into vertices: an uneven stepped wash, cool shadows, brush strokes, gold on lit
 * crests, and warm mist with distance. The maths follows the prototype's shader, which works on
 * sRGB values; results are converted to linear at the end.
 */
class Painter(private val palette: MoodPalette, private val deep: Boolean = false) {
    private val paper = rgb(palette.paper)
    private val inkPaper = rgb(palette.inkPaper)
    private val tone = rgb(palette.tone)
    private val sea = palette.water != null
    private val moonRim = if (palette == MoodPalette.NIGHT || palette == MoodPalette.DESERT_NIGHT) MOON_RIM else RIM_TINT

    // Under water the light falls from the sunlit surface toward the far side; on land it matches SkyCelestial's sun.
    private val aim = if (sea) DOWN else LIGHT
    private val shadow = if (sea) floatArrayOf(0.38f, 0.52f, 0.62f) else SHADOW
    private val bright = if (sea) floatArrayOf(1.08f, 1.12f, 1.02f) else LIT
    private val warm = if (sea) floatArrayOf(0.01f, 0.035f, 0.03f) else WARM
    private val crest = if (sea) floatArrayOf(0.82f, 0.94f, 0.74f) else GOLD
    private val full = bright.max()

    /** How much of a thing is lost at a distance in metres. Water swallows it much sooner than air. */
    private fun mist(distance: Float) = when {
        sea -> step(5f, if (deep) 38f else 46f, distance) * 0.93f
        deep -> step(9f, 70f, distance) * 0.9f
        else -> step(14f, 105f, distance) * 0.88f
    }

    /**
     * @param positions world coordinates, used for distance.
     * @param local the same vertices in the item's own coordinates, so a wash stays put when an item moves.
     */
    fun paint(
        positions: FloatArray, normals: FloatArray, pigment: Pigment, viewer: FloatArray,
        local: FloatArray = positions, brush: Brush = Brush(),
    ): Paint {
        require(positions.size == normals.size && positions.size == local.size && positions.size % 3 == 0)
        val count = positions.size / 3
        val color = FloatArray(count * 4)
        val ink = FloatArray(count * 4)
        val low = if (pigment is Pigment.Gradient) rgb(pigment.low) else null
        val high = when (pigment) {
            is Pigment.Flat -> rgb(pigment.color)
            is Pigment.Gradient -> rgb(pigment.high)
            is Pigment.Each -> FloatArray(3)
            Pigment.Light -> floatArrayOf(1f, 1f, 1f)
        }
        val grade = if (pigment is Pigment.Gradient) pigment.height else 0f
        val c = FloatArray(3)
        val b = FloatArray(3)
        for (i in 0 until count) {
            val o = i * 3
            val x = local[o]; val y = local[o + 1]; val z = local[o + 2]
            val nx = normals[o]; val ny = normals[o + 1]; val nz = normals[o + 2]
            val g = Noise.cloud(x * 2.2f + 3, y * 2.2f + 3, z * 2.2f + 3)
            val facing = nx * aim[0] + ny * aim[1] + nz * aim[2]
            val dx = viewer[0] - positions[o]; val dy = viewer[1] - positions[o + 1]; val dz = viewer[2] - positions[o + 2]
            val distance = sqrt(dx * dx + dy * dy + dz * dz)
            val invDist = 1f / max(distance, 1e-6f)
            val front = abs(nx * dx + ny * dy + nz * dz) * invDist
            // Alignment of the view ray (viewer -> vertex) with the sun direction: bright warm air toward the sun, cool away.
            val sunAlign = (-dx * aim[0] - dy * aim[1] - dz * aim[2]) * invDist
            val sunGlow = step(0.10f, 0.96f, sunAlign)
            val mist = mist(distance)
            // Things fade into the water behind them, which is lighter above and darker below.
            palette.water?.at(-dy * invDist, paper)
            palette.inkWater?.at(-dy * invDist, inkPaper)
            val depth = if (sea) mix(0.78f, 1.08f, step(-0.5f, 5f, positions[o + 1])) else 1f

            // Pigment.
            if (pigment is Pigment.Each) for (k in 0..2) b[k] = pigment.colors[o + k]
            else {
                val t = if (low != null) step(0f, grade, y + (g - 0.5f) * 0.45f * grade) else 1f
                for (k in 0..2) b[k] = if (low != null) mix(low[k], high[k], t) else high[k]
            }

            // Colour: one clear key light turned to the side-back so the subject's face catches warm light,
            // with luminous cool blue-green shade (>= 70% brightness, never grey/black) and a strong golden rim.
            val skyBounce = if (sea) 0f else max(ny, 0f) * 0.14f
            val q = facing + skyBounce + (g - 0.5f) * if (sea) 0.55f else 0.38f
            var s = if (sea) step(-0.45f, 0.75f, q) else step(-0.30f, 0.62f, q)
            s = mix(s, floor(s * 4 + 0.5f) / 4, 0.35f)
            // Strong warm rim light along glancing edges facing the sun.
            val edge = (1f - front).coerceIn(0f, 1f)
            val rimCurve = edge * sqrt(edge)
            val rim = rimCurve * step(-0.20f, 0.45f, facing) * if (sea) 0.34f else 0.78f
            if (pigment === Pigment.Light) {
                // Keep baked-atlas lighting near-neutral in hue so cinnabar reds and dark pigments never turn muddy brown in shade (IW-72).
                val sh = if (sea) SEA_SKIN_SHADOW else SKIN_SHADOW
                val lt = if (sea) SEA_SKIN_LIT else SKIN_LIT
                for (k in 0..2) c[k] = min(mix(sh[k], lt[k], s) + rim * moonRim[k] * 0.72f, 1f) * min(depth, 1f)
            } else {
                val keepChroma: Float
                val darkLift: Float
                if (brush.subject && !sea) {
                    val hi = max(b[0], max(b[1], b[2]))
                    val lo = min(b[0], min(b[1], b[2]))
                    val sat = if (hi > 1e-4f) (hi - lo) / hi else 0f
                    val warmRed = ((b[0] - max(b[1], b[2])) / max(hi, 1e-4f)).coerceIn(0f, 1f)
                    keepChroma = max(sat * 0.65f, warmRed * 0.95f).coerceIn(0f, 1f)
                    darkLift = step(0.42f, 0.14f, hi)
                } else {
                    keepChroma = 0f
                    darkLift = 0f
                }
                for (k in 0..2) {
                    b[k] *= mix(1f, tone[k], brush.scenery * brush.shade)
                    val lit = b[k] * bright[k] + warm[k] * (1f - darkLift * 0.65f)
                    val coolShade = b[k] * shadow[k]
                    val shaded = if (keepChroma > 1e-4f || darkLift > 1e-4f) {
                        val floorShade = b[k] * (0.68f + 0.16f * darkLift)
                        val beerShade = b[k].coerceAtLeast(1e-4f).pow(1.38f) * 0.92f
                        val pureShade = max(floorShade, beerShade)
                        mix(coolShade, pureShade, max(keepChroma, darkLift * 0.75f))
                    } else coolShade
                    c[k] = mix(mix(shaded, lit, s), paper[k], (if (sea) 0.10f else 0.06f) * s) * depth
                    c[k] = mix(c[k], min(c[k] * 0.45f + moonRim[k] * (0.55f + 0.45f * b[k]), 1f), rim)
                    c[k] = mix(b[k], c[k], brush.shade)
                }
                if (grade > 0f) {
                    val f = 0.55f / max(grade, 0.3f)
                    val stroke = step(0.56f, 0.78f, Noise.value((x * 9 + y * 5) * f, y * 3.2f * f, z * 9 * f))
                    val gold = step(0.58f, 0.90f, q) * 0.24f
                    for (k in 0..2) {
                        // Crisp ink texture strokes stay readable across both sunlit and cool azurite/malachite shade.
                        c[k] = mix(c[k], b[k] * 0.42f, stroke * 0.52f * (1 - s * 0.35f))
                        c[k] = mix(c[k], crest[k], gold)
                    }
                }
                val airScale = if (deep && !sea) BLUE_AIR else COOL_AIR
                for (k in 0..2) {
                    val air = if (sea) paper[k] else mix(paper[k] * airScale[k], min(paper[k] * SUN_AIR[k], 1f), sunGlow)
                    c[k] = mix(c[k], air, mist)
                }
            }
            for (k in 0..2) color[i * 4 + k] = linear(c[k])
            color[i * 4 + 3] = 1f

            // Ink: tone only, darker where the surface turns from the light and from the viewer.
            val light = mix(facing * 0.5f + 0.5f, front, 0.34f)
            var tone = step(0.98f, 0.3f, light + (g - 0.5f) * 0.4f) * 0.74f
            tone = mix(tone, floor(tone * 5 + 0.5f) / 5, 0.35f) + (1 - front) * (1 - front) * (0.3f + 0.3f * g)
            // The black version keeps a hint of how dark each pigment is, so a roof still reads against a wall.
            if (pigment !== Pigment.Light) tone += (0.55f - luma(b)) * 0.55f
            tone = (tone + brush.dark).coerceIn(0f, 1f)
            for (k in 0..2) ink[i * 4 + k] = linear(mix(mix(inkPaper[k], INK[k], tone), inkPaper[k], mist))
            ink[i * 4 + 3] = 1f
        }
        return Paint(color, ink)
    }

    /**
     * Colours that already hold their light, such as petals and blades of grass: only the tone of the mood and the
     * [air] in front of each vertex, 0 to 1, are added. [inks] holds how dark each vertex is on paper.
     */
    internal fun plain(colors: FloatArray, inks: FloatArray, toned: Boolean = true, air: (Int) -> Float): Paint {
        val color = FloatArray(inks.size * 4)
        val ink = FloatArray(inks.size * 4)
        // [paint] and [line] leave the water colour of their last vertex behind. Low plants are seen near eye level.
        palette.water?.at(0f, paper)
        palette.inkWater?.at(0f, inkPaper)
        for (i in inks.indices) {
            val mist = air(i)
            for (k in 0..2) {
                color[i * 4 + k] = linear(mix(colors[i * 3 + k] * if (toned) tone[k] else 1f, paper[k], mist))
                ink[i * 4 + k] = linear(mix(mix(inkPaper[k] * PAPER, INK[k], inks[i]), inkPaper[k], mist))
            }
            color[i * 4 + 3] = 1f
            ink[i * 4 + 3] = 1f
        }
        return Paint(color, ink)
    }

    /** How much air lies between the [viewer] and a vertex of [positions]. */
    internal fun air(positions: FloatArray, viewer: FloatArray): (Int) -> Float = { i ->
        mist(length(viewer[0] - positions[i * 3], viewer[1] - positions[i * 3 + 1], viewer[2] - positions[i * 3 + 2]))
    }

    /** One plain colour, faded with distance. Used for contours. */
    fun line(positions: FloatArray, color: FloatArray, viewer: FloatArray): Paint {
        val count = positions.size / 3
        val out = FloatArray(count * 4)
        val ink = FloatArray(count * 4)
        for (i in 0 until count) {
            val dx = viewer[0] - positions[i * 3]; val dy = viewer[1] - positions[i * 3 + 1]; val dz = viewer[2] - positions[i * 3 + 2]
            val distance = sqrt(dx * dx + dy * dy + dz * dz)
            val mist = mist(distance)
            palette.water?.at(-dy / max(distance, 1e-6f), paper)
            palette.inkWater?.at(-dy / max(distance, 1e-6f), inkPaper)
            for (k in 0..2) {
                out[i * 4 + k] = linear(mix(color[k], paper[k], mist))
                ink[i * 4 + k] = linear(mix(INK[k], inkPaper[k], mist))
            }
            out[i * 4 + 3] = 1f
            ink[i * 4 + 3] = 1f
        }
        return Paint(out, ink)
    }

    companion object {
        /** One sun/moon direction per world, turned toward the right side so the subject's face catches warm light while keeping the full sun disc inside the view. */
        internal val LIGHT: FloatArray = run {
            val x = 0.55f; val y = 0.34f; val z = -0.76f
            val l = sqrt(x * x + y * y + z * z)
            floatArrayOf(x / l, y / l, z / l)
        }
        /** Horizontal direction shadows fall away from [LIGHT] (toward the viewer's left). */
        internal val SHADOW_DIR: FloatArray = run {
            val l = sqrt(LIGHT[0] * LIGHT[0] + LIGHT[2] * LIGHT[2]).coerceAtLeast(1e-6f)
            floatArrayOf(-LIGHT[0] / l, -LIGHT[2] / l)
        }
        private val DOWN: FloatArray = run {
            val x = 0.28f; val y = 0.92f; val z = 0.22f
            val l = sqrt(x * x + y * y + z * z)
            floatArrayOf(x / l, y / l, z / l)
        }
        /** The painted ground in ink is this much darker than the paper of the sky. */
        private const val PAPER = 0.97f
        /** The colour far things turn to away from the sun (blue-green shan shui air) and toward the sun (warm pale gold). */
        private val BLUE_AIR = floatArrayOf(0.88f, 0.95f, 1.03f)
        private val COOL_AIR = floatArrayOf(0.95f, 0.98f, 1.02f)
        private val SUN_AIR = floatArrayOf(1.08f, 1.04f, 1.00f)
        internal val INK = floatArrayOf(0.085f, 0.075f, 0.07f)
        private val SHADOW = floatArrayOf(0.64f, 0.76f, 0.90f)
        private val LIT = floatArrayOf(1.22f, 1.14f, 0.95f)
        private val SKIN_SHADOW = floatArrayOf(0.75f, 0.77f, 0.82f)
        private val SKIN_LIT = floatArrayOf(1.00f, 0.99f, 0.96f)
        private val SEA_SKIN_SHADOW = floatArrayOf(0.62f, 0.73f, 0.82f)
        private val SEA_SKIN_LIT = floatArrayOf(0.96f, 1.00f, 0.93f)
        private val WARM = floatArrayOf(0.06f, 0.035f, -0.01f)
        private val GOLD = floatArrayOf(0.92f, 0.74f, 0.40f)
        private val RIM_TINT = floatArrayOf(1.00f, 0.88f, 0.56f)
        private val MOON_RIM = floatArrayOf(0.76f, 0.88f, 1.00f)

        internal fun rgb(hex: Int) =
            floatArrayOf((hex shr 16 and 255) / 255f, (hex shr 8 and 255) / 255f, (hex and 255) / 255f)

        internal fun luma(c: FloatArray) = c[0] * 0.3f + c[1] * 0.59f + c[2] * 0.11f

        internal fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

        /** Smooth step that also accepts falling edges. */
        internal fun step(a: Float, b: Float, v: Float): Float {
            val t = ((v - a) / (b - a)).coerceIn(0f, 1f)
            return t * t * (3 - 2 * t)
        }

        /** sRGB to linear, clamped to 0..1. A table keeps this cheap for a whole scene. */
        internal fun linear(v: Float): Float {
            val f = min(max(v, 0f), 1f) * (LINEAR.size - 1)
            val i = min(f.toInt(), LINEAR.size - 2)
            return (LINEAR[i] + (LINEAR[i + 1] - LINEAR[i]) * (f - i)).coerceIn(0f, 1f)
        }

        private val LINEAR = FloatArray(1025) {
            val c = it / 1024.0
            (if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)).toFloat()
        }
    }
}

/** Repeatable value noise in 0..1. */
internal object Noise {
    private fun hash(x: Int, y: Int, z: Int): Float {
        var n = x * 374761393 + y * 668265263 + z * 1442695041
        n = (n xor (n ushr 13)) * 1274126177
        return ((n xor (n ushr 16)) and 0xffffff) / 16777216f
    }

    fun value(x: Float, y: Float, z: Float): Float {
        val i = floor(x).toInt(); val j = floor(y).toInt(); val k = floor(z).toInt()
        var u = x - i; var v = y - j; var w = z - k
        u = u * u * (3 - 2 * u); v = v * v * (3 - 2 * v); w = w * w * (3 - 2 * w)
        fun row(b: Int, c: Int): Float { val a = hash(i, b, c); return a + (hash(i + 1, b, c) - a) * u }
        val a = row(j, k); val b = row(j + 1, k)
        val c = row(j, k + 1); val d = row(j + 1, k + 1)
        val e = a + (b - a) * v
        return e + (c + (d - c) * v - e) * w
    }

    /** Four octaves, mostly between 0.2 and 0.8. */
    fun cloud(x: Float, y: Float, z: Float): Float {
        var a = 0.5f; var s = 0f
        var px = x; var py = y; var pz = z
        repeat(4) {
            s += a * value(px, py, pz)
            px = px * 2.03f + 7; py = py * 2.03f + 7; pz = pz * 2.03f + 7
            a *= 0.5f
        }
        return s / 0.9375f
    }

    /** Sharp creases at 1, as on rock ridges. */
    fun ridged(x: Float, y: Float, seed: Int, octaves: Int): Float {
        var a = 0.5f; var s = 0f; var total = 0f
        var px = x; var py = y
        for (o in 0 until octaves) {
            s += a * (1 - abs(2 * value(px, py, seed + o * 17.3f) - 1))
            total += a
            px = px * 2.07f + 3.1f; py = py * 2.07f + 5.7f
            a *= 0.5f
        }
        return s / total
    }
}

/** Small Lehmer generator, the same one the layout uses. */
internal class Dice(seed: Long) {
    private var state = 1 + Math.floorMod(seed, 2147483000L)

    fun next(): Float {
        state = state * 16807 % 2147483647
        return state.toFloat() / 2147483648f
    }

    fun range(a: Float, b: Float) = a + (b - a) * next()
    fun sign() = if (next() < 0.5f) -1f else 1f
}
