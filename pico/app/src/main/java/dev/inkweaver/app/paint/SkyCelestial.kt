package dev.inkweaver.app.paint

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.SkyLight
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Procedural high-segment round sun/moon disc mesh (IW-32D), drawn on top of the sky dome and strictly behind ridges,
 * clouds, trees, and the subject. Replaces the pixelated disc baked into the equirectangular sky bitmap while preserving
 * the exact direction, colour, and mood — crisp at every viewing size with a subtly brushed rim and soft radial glow.
 */
object SkyCelestial {
    const val CELESTIAL_DIST = 132f
    const val DISC_ANGLE_RAD = 0.080f
    const val SEGMENTS = 96

    /** Radius of the painted evening sun in radians, so that the hills can leave it free. */
    const val EVENING_DISC = 0.060f

    /** Mood-specific sun/moon elevation so dawn, noon, and dusk feel unmistakably distinct (IW-78 3d). */
    fun sunDirFor(mood: Mood): FloatArray = when (mood) {
        Mood.DAWN -> normalize(0.62f, 0.24f, -0.74f)
        Mood.NOON -> normalize(0.36f, 0.62f, -0.69f)
        Mood.DUSK -> normalize(0.66f, 0.16f, -0.73f)
        else -> Painter.LIGHT
    }

    /** Cool pale silver-white moonlight (linear RGB, IW-80). */
    private val MOON = floatArrayOf(0.84f, 0.90f, 0.99f)
    private val MOON_GLOW = floatArrayOf(srgbToLinear(0.72f), srgbToLinear(0.80f), srgbToLinear(0.92f))
    private val SUN_CORE = floatArrayOf(srgbToLinear(1.00f), srgbToLinear(0.86f), srgbToLinear(0.58f))
    private val SUN_CORE_PALE = floatArrayOf(1f, srgbToLinear(0.97f), srgbToLinear(0.84f))
    private val SUN_GLOW = floatArrayOf(srgbToLinear(1.00f), srgbToLinear(0.76f), srgbToLinear(0.42f))

    /** Builds the soft glowing celestial disc and wide atmospheric halo facing the origin. Null when [light] is NONE. */
    fun buildDisc(
        mood: Mood,
        light: SkyLight,
        palette: MoodPalette,
        inkOnly: Boolean,
        segments: Int = SEGMENTS,
        dir: FloatArray = sunDirFor(mood),
        paintedColor: Int? = null,
    ): PreparedMeshData? {
        if (light == SkyLight.NONE) return null
        val moon = light == SkyLight.MOON
        val base = when {
            paintedColor != null && !inkOnly -> rgb(paintedColor)
            moon -> MOON
            inkOnly -> rgb(inkSunColor(mood))
            else -> rgb(palette.sun)
        }
        // Keep the cinnabar red sun as the vivid accent of the painting while softening its edge into warm glow (IW-64 PM #1).
        val coreRgb = when {
            // Light warm gold inside an orange edge, so the disc stands out of the sky around it.
            paintedColor != null && !inkOnly && !moon && mood == Mood.DUSK -> floatArrayOf(SUN_CORE_PALE[0], SUN_CORE_PALE[1], SUN_CORE_PALE[2])
            moon || inkOnly || paintedColor != null -> base
            else -> floatArrayOf(
                base[0] * 0.88f + SUN_CORE[0] * 0.12f,
                base[1] * 0.88f + SUN_CORE[1] * 0.12f,
                base[2] * 0.88f + SUN_CORE[2] * 0.12f,
            )
        }
        // The evening disc is one clear light to its edge; only the edge itself is the painted gold.
        val midRgb = if (paintedColor != null && !inkOnly && !moon && mood == Mood.DUSK) coreRgb else base
        val glowRgb = when {
            moon && inkOnly -> rgb(inkTopColor(mood)).let { floatArrayOf(it[0] * 0.85f, it[1] * 0.85f, it[2] * 0.85f) }
            moon -> MOON_GLOW
            inkOnly -> base
            else -> floatArrayOf(
                base[0] * 0.58f + SUN_GLOW[0] * 0.42f,
                base[1] * 0.58f + SUN_GLOW[1] * 0.42f,
                base[2] * 0.58f + SUN_GLOW[2] * 0.42f,
            )
        }

        val evening = paintedColor != null && !inkOnly && !moon && mood == Mood.DUSK
        val cx = dir[0] * CELESTIAL_DIST
        val cy = dir[1] * CELESTIAL_DIST
        val cz = dir[2] * CELESTIAL_DIST

        // Orthonormal tangent basis perpendicular to dir, facing back toward origin.
        val right = normalize(dir[2], 0f, -dir[0])
        val up = cross(dir, right)

        val baseDiscR = CELESTIAL_DIST * sin(DISC_ANGLE_RAD)
        // A 27 px radius in a 1080 px, 90 degree perspective view subtends atan(27/540).
        // The evening sun is where the eye goes first: a larger clear disc with a small glow.
        val discR = if (evening) CELESTIAL_DIST * EVENING_DISC
            else if (paintedColor != null && !inkOnly && !moon) CELESTIAL_DIST * 0.05f
            else if (moon) baseDiscR * 0.82f else baseDiscR * 0.88f
        val lowPaintedSun = paintedColor != null && !inkOnly && !moon && (mood == Mood.DAWN || mood == Mood.DUSK)
        // The corona reaches above the ridgeline when the low disc is behind it.
        val glowR = discR * when {
            evening -> 3.6f
            lowPaintedSun -> 4.8f
            moon -> 1.55f
            else -> 1.95f
        }
        val coreAlpha = if (inkOnly) 0.86f else if (moon) 0.96f else 0.98f
        val glowAlpha = when {
            evening -> 0.32f
            lowPaintedSun -> 0.23f
            moon -> 0.08f
            else -> 0.16f
        }

        val positions = ArrayList<Vector3>(1 + segments * 4)
        val colors = ArrayList<Color4>(1 + segments * 4)
        val indices = ArrayList<Int>(segments * 21)

        fun pt(u: Float, v: Float) = Vector3(
            cx + right[0] * u + up[0] * v,
            cy + right[1] * u + up[1] * v,
            cz + right[2] * u + up[2] * v,
        )

        fun brushJitter(a: Float): Float =
            1f + 0.010f * sin(a * 5f + 0.7f) + 0.006f * cos(a * 11f - 1.2f) + 0.004f * sin(a * 19f + 2.1f)

        // Vertex 0: luminous cinnabar centre.
        positions += pt(0f, 0f)
        colors += Color4(coreRgb[0], coreRgb[1], coreRgb[2], coreAlpha)

        // Rings carry the disc body, brushed edge, inner corona, and transparent outer edge.
        val ringStart = 1
        for (i in 0 until segments) {
            val a = i.toFloat() / segments * (2f * PI.toFloat())
            val ca = cos(a); val sa = sin(a)
            val j = brushJitter(a)
            val r0 = discR * (if (moon) 0.84f else 0.82f) * j
            val r1 = discR * (if (moon) 1.00f else 1.00f) * j
            val r2 = discR * (if (moon) 1.14f else 1.18f) * j
            val r3 = glowR

            positions += pt(ca * r0, sa * r0); colors += Color4(midRgb[0], midRgb[1], midRgb[2], coreAlpha * (if (moon) 0.98f else 0.96f))
            positions += pt(ca * r1, sa * r1); colors += Color4(base[0], base[1], base[2], coreAlpha * (if (moon) 0.82f else 0.86f))
            positions += pt(ca * r2, sa * r2); colors += Color4(glowRgb[0], glowRgb[1], glowRgb[2], glowAlpha)
            positions += pt(ca * r3, sa * r3); colors += Color4(glowRgb[0], glowRgb[1], glowRgb[2], 0f)
        }

        for (i in 0 until segments) {
            val next = (i + 1) % segments
            val i0 = ringStart + i * 4
            val n0 = ringStart + next * 4
            // Core fan
            indices += 0; indices += i0; indices += n0
            // 3 concentric annular strips (brushed rim, feather, outer glow)
            for (r in 0 until 3) {
                val a = i0 + r; val b = n0 + r; val c = i0 + r + 1; val d = n0 + r + 1
                indices += a; indices += c; indices += b
                indices += b; indices += c; indices += d
            }
        }

        val half = glowR + 2f
        return PreparedMeshData(
            model = MeshModel(positions = positions, triangleIndices = indices, normals = null, uv0 = null, colors = colors),
            bounds = BoundingBox(Vector3(cx, cy, cz), Vector3(half, half, half)),
        )
    }

    private fun srgbToLinear(c: Float): Float =
        if (c <= 0.04045f) c / 12.92f else Math.pow(((c + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()

    private fun rgb(hex: Int) = floatArrayOf(
        srgbToLinear(((hex shr 16) and 0xFF) / 255f),
        srgbToLinear(((hex shr 8) and 0xFF) / 255f),
        srgbToLinear((hex and 0xFF) / 255f),
    )

    private fun inkTopColor(mood: Mood): Int = when (mood) {
        Mood.DAWN -> 0x4A453F; Mood.NOON -> 0x3F4349; Mood.DUSK -> 0x3A3430
        Mood.NIGHT -> 0x1D2229; Mood.STORM -> 0x242A30; Mood.SNOW -> 0x4A4F57
    }

    private fun inkSunColor(mood: Mood): Int = when (mood) {
        Mood.DAWN -> 0xD2C4B0; Mood.NOON -> 0xE5DDD0; Mood.DUSK -> 0xC8B098
        Mood.NIGHT -> 0xEFECE2; Mood.STORM -> 0xB8B6B0; Mood.SNOW -> 0xE8E6E0
    }

    private fun normalize(x: Float, y: Float, z: Float): FloatArray {
        val l = sqrt(x * x + y * y + z * z).coerceAtLeast(1e-6f)
        return floatArrayOf(x / l, y / l, z / l)
    }

    private fun cross(a: FloatArray, b: FloatArray) = normalize(
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0],
    )
}
