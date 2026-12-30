package dev.inkweaver.app.form

import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** One brush stroke in the sign square, from -1 to 1, y up. Widths are start, middle and end. */
internal data class ChoiceStroke(
    val xy: FloatArray,
    val w0: Float,
    val w1: Float,
    val w2: Float,
)

/**
 * The thirty-five signs, copied as numbers from the stroke sheet.
 * The curve is the same Catmull-Rom the sheet uses, and the width runs the same way along it.
 */
internal object ChoiceStrokes {
    private val table: Map<String, List<ChoiceStroke>> = build()

    /** A word with no sign of its own is a call ("Meow", "Croak"): three rings of sound stand for any of them. */
    private val sound = listOf(
        ChoiceStroke(floatArrayOf(-0.45f, 0.2f, -0.28f, 0.0f, -0.45f, -0.2f), 0.08f, 0.14f, 0.08f),
        ChoiceStroke(floatArrayOf(-0.1f, 0.44f, 0.18f, 0.0f, -0.1f, -0.44f), 0.07f, 0.13f, 0.07f),
        ChoiceStroke(floatArrayOf(0.26f, 0.68f, 0.66f, 0.0f, 0.26f, -0.68f), 0.06f, 0.12f, 0.06f),
    )

    fun of(word: String): List<ChoiceStroke>? = table[word] ?: sound

    val words: Set<String> get() = table.keys

    /** Samples along [stroke], y up, in the same square as the points. */
    fun curve(stroke: ChoiceStroke, n: Int = SAMPLES): FloatArray {
        val p = stroke.xy
        val count = p.size / 2
        if (count == 2) {
            val out = FloatArray((n + 1) * 2)
            for (i in 0..n) {
                val t = i.toDouble() / n
                out[i * 2] = (p[0] + (p[2] - p[0]) * t).toFloat()
                out[i * 2 + 1] = (p[1] + (p[3] - p[1]) * t).toFloat()
            }
            return out
        }
        val xs = DoubleArray(count + 2)
        val ys = DoubleArray(count + 2)
        for (i in 0 until count) {
            xs[i + 1] = p[i * 2].toDouble()
            ys[i + 1] = p[i * 2 + 1].toDouble()
        }
        xs[0] = 2.0 * xs[1] - xs[2]
        ys[0] = 2.0 * ys[1] - ys[2]
        xs[count + 1] = 2.0 * xs[count] - xs[count - 1]
        ys[count + 1] = 2.0 * ys[count] - ys[count - 1]
        if (p[0] == p[(count - 1) * 2] && p[1] == p[(count - 1) * 2 + 1]) {
            xs[0] = xs[count - 1]
            ys[0] = ys[count - 1]
            xs[count + 1] = xs[2]
            ys[count + 1] = ys[2]
        }
        val out = FloatArray(((count - 1) * n + 1) * 2)
        var w = 0
        for (i in 1..count - 1) {
            val aX = xs[i - 1]; val bX = xs[i]; val cX = xs[i + 1]; val dX = xs[i + 2]
            val aY = ys[i - 1]; val bY = ys[i]; val cY = ys[i + 1]; val dY = ys[i + 2]
            for (j in 0 until n) {
                val t = j.toDouble() / n
                val t2 = t * t
                val t3 = t2 * t
                out[w++] = (0.5 * (2.0 * bX + (cX - aX) * t + (2.0 * aX - 5.0 * bX + 4.0 * cX - dX) * t2 + (3.0 * bX - aX - 3.0 * cX + dX) * t3)).toFloat()
                out[w++] = (0.5 * (2.0 * bY + (cY - aY) * t + (2.0 * aY - 5.0 * bY + 4.0 * cY - dY) * t2 + (3.0 * bY - aY - 3.0 * cY + dY) * t3)).toFloat()
            }
        }
        out[w++] = p[(count - 1) * 2]
        out[w] = p[(count - 1) * 2 + 1]
        return out
    }

    /** Width at [k] from 0 to 1, the same ease the sheet uses. */
    fun width(stroke: ChoiceStroke, k: Float): Float {
        val u = k.coerceIn(0f, 1f)
        return if (u < 0.5f) {
            stroke.w0 + (stroke.w1 - stroke.w0) * sin(min(u * 2f, 1f) * HALF_TURN)
        } else {
            stroke.w1 + (stroke.w2 - stroke.w1) * (1f - cos((u - 0.5f) * 2f * HALF_TURN))
        }
    }

    private const val SAMPLES = 22
    private const val HALF_TURN = (Math.PI / 2.0).toFloat()

    private fun part0(into: MutableMap<String, List<ChoiceStroke>>) {
        into["Come closer"] = listOf(
            ChoiceStroke(floatArrayOf(0.8f, 0.72f, 0.2f, 0.6f, -0.22f, 0.12f, -0.34f, -0.62f), 0.05f, 0.12f, 0.15f),
            ChoiceStroke(floatArrayOf(0.017f, -0.392f, -0.36f, -0.72f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.647f, -0.31f, -0.36f, -0.72f), 0.1f, 0.13f, 0.13f)
        )
        into["Pass by"] = listOf(
            ChoiceStroke(floatArrayOf(-0.9f, -0.1f, -0.35f, 0.32f, 0.25f, 0.34f, 0.78f, -0.02f), 0.05f, 0.12f, 0.14f),
            ChoiceStroke(floatArrayOf(0.797f, 0.255f, 0.86f, -0.1f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.501f, -0.075f, 0.86f, -0.1f), 0.1f, 0.13f, 0.13f)
        )
        into["Move away"] = listOf(
            ChoiceStroke(floatArrayOf(-0.72f, -0.66f, -0.45f, -0.05f, 0.05f, 0.38f, 0.62f, 0.6f), 0.15f, 0.12f, 0.05f),
            ChoiceStroke(floatArrayOf(0.414f, 0.759f, 0.76f, 0.66f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.58f, 0.348f, 0.76f, 0.66f), 0.1f, 0.13f, 0.13f)
        )
        into["Circle"] = listOf(
            ChoiceStroke(floatArrayOf(0.246f, 0.47f, 0.387f, 0.422f, 0.509f, 0.354f, 0.607f, 0.269f, 0.677f, 0.171f, 0.714f, 0.065f, 0.717f, -0.044f, 0.687f, -0.15f, 0.624f, -0.25f, 0.531f, -0.338f, 0.413f, -0.41f, 0.276f, -0.462f, 0.125f, -0.492f, -0.031f, -0.5f, -0.186f, -0.483f, -0.332f, -0.444f, -0.463f, -0.383f, -0.571f, -0.304f, -0.653f, -0.211f, -0.703f, -0.108f, -0.72f, -0.0f, -0.703f, 0.108f, -0.653f, 0.211f, -0.571f, 0.304f, -0.463f, 0.383f, -0.332f, 0.444f, -0.186f, 0.483f), 0.05f, 0.12f, 0.14f),
            ChoiceStroke(floatArrayOf(-0.066f, 0.649f, 0.24f, 0.5f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.021f, 0.24f, 0.24f, 0.5f), 0.1f, 0.13f, 0.13f)
        )
        into["Hide"] = listOf(
            ChoiceStroke(floatArrayOf(-0.62f, -0.1f, -0.611f, 0.008f, -0.583f, 0.112f, -0.537f, 0.21f, -0.475f, 0.299f, -0.399f, 0.375f, -0.31f, 0.437f, -0.212f, 0.483f, -0.108f, 0.511f, 0.0f, 0.52f, 0.108f, 0.511f, 0.212f, 0.483f, 0.31f, 0.437f, 0.399f, 0.375f, 0.475f, 0.299f, 0.537f, 0.21f, 0.583f, 0.112f, 0.611f, 0.008f, 0.62f, -0.1f), 0.13f, 0.15f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.85f, -0.14f, -0.3f, -0.2f, 0.3f, -0.2f, 0.85f, -0.14f), 0.05f, 0.11f, 0.05f),
            ChoiceStroke(floatArrayOf(-0.16f, 0.08f, -0.16f, 0.1f), 0.12f, 0.12f, 0.12f),
            ChoiceStroke(floatArrayOf(0.16f, 0.08f, 0.16f, 0.1f), 0.12f, 0.12f, 0.12f)
        )
    }

    private fun part1(into: MutableMap<String, List<ChoiceStroke>>) {
        into["Go home"] = listOf(
            ChoiceStroke(floatArrayOf(-0.85f, 0.02f, -0.4f, 0.42f, 0.0f, 0.78f), 0.05f, 0.12f, 0.13f),
            ChoiceStroke(floatArrayOf(0.0f, 0.78f, 0.4f, 0.42f, 0.85f, 0.02f), 0.13f, 0.12f, 0.05f),
            ChoiceStroke(floatArrayOf(-0.52f, 0.1f, -0.52f, -0.7f, 0.52f, -0.7f, 0.52f, 0.1f), 0.1f, 0.12f, 0.1f)
        )
        into["Fly"] = listOf(
            ChoiceStroke(floatArrayOf(0.0f, -0.12f, -0.24f, 0.4f, -0.6f, 0.5f, -0.95f, 0.12f), 0.15f, 0.12f, 0.05f),
            ChoiceStroke(floatArrayOf(0.0f, -0.12f, 0.24f, 0.4f, 0.6f, 0.5f, 0.95f, 0.12f), 0.15f, 0.12f, 0.05f)
        )
        into["Dive"] = listOf(
            ChoiceStroke(floatArrayOf(-0.75f, 0.55f, -0.2f, 0.66f, 0.2f, 0.2f, 0.26f, -0.36f), 0.05f, 0.12f, 0.14f),
            ChoiceStroke(floatArrayOf(0.482f, -0.169f, 0.27f, -0.46f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.039f, -0.184f, 0.27f, -0.46f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.85f, -0.72f, -0.779f, -0.685f, -0.708f, -0.659f, -0.637f, -0.65f, -0.567f, -0.659f, -0.496f, -0.685f, -0.425f, -0.72f, -0.354f, -0.755f, -0.283f, -0.781f, -0.213f, -0.79f, -0.142f, -0.781f, -0.071f, -0.755f, 0.0f, -0.72f, 0.071f, -0.685f, 0.142f, -0.659f, 0.213f, -0.65f, 0.283f, -0.659f, 0.354f, -0.685f, 0.425f, -0.72f, 0.496f, -0.755f, 0.567f, -0.781f, 0.637f, -0.79f, 0.708f, -0.781f, 0.779f, -0.755f, 0.85f, -0.72f), 0.05f, 0.09f, 0.05f)
        )
        into["Turn away"] = listOf(
            ChoiceStroke(floatArrayOf(0.29f, -0.552f, 0.387f, -0.482f, 0.467f, -0.394f, 0.528f, -0.291f, 0.566f, -0.178f, 0.58f, -0.059f, 0.57f, 0.06f, 0.535f, 0.174f, 0.478f, 0.279f, 0.4f, 0.37f, 0.306f, 0.443f, 0.198f, 0.495f, 0.083f, 0.524f, -0.037f, 0.529f, -0.155f, 0.509f, -0.266f, 0.466f, -0.366f, 0.4f, -0.45f, 0.316f, -0.516f, 0.216f, -0.559f, 0.105f, -0.579f, -0.013f, -0.574f, -0.133f, -0.545f, -0.248f), 0.05f, 0.12f, 0.14f),
            ChoiceStroke(floatArrayOf(-0.302f, -0.099f, -0.57f, -0.34f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.739f, -0.022f, -0.57f, -0.34f), 0.1f, 0.13f, 0.13f)
        )
        into["Crouch"] = listOf(
            ChoiceStroke(floatArrayOf(0.0f, 0.8f, 0.0f, 0.3f, 0.0f, -0.02f), 0.05f, 0.12f, 0.14f),
            ChoiceStroke(floatArrayOf(0.222f, 0.164f, 0.0f, -0.12f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.222f, 0.164f, 0.0f, -0.12f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.72f, -0.36f, -0.3f, -0.6f, 0.3f, -0.6f, 0.72f, -0.36f), 0.05f, 0.15f, 0.05f)
        )
    }

    private fun part2(into: MutableMap<String, List<ChoiceStroke>>) {
        into["Stretch"] = listOf(
            ChoiceStroke(floatArrayOf(0.0f, -0.62f, 0.0f, 0.62f), 0.12f, 0.1f, 0.12f),
            ChoiceStroke(floatArrayOf(-0.222f, 0.516f, 0.0f, 0.8f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.222f, 0.516f, 0.0f, 0.8f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.222f, -0.516f, 0.0f, -0.8f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.222f, -0.516f, 0.0f, -0.8f), 0.1f, 0.13f, 0.13f)
        )
        into["Hop"] = listOf(
            ChoiceStroke(floatArrayOf(-0.8f, -0.42f, -0.52f, 0.36f, -0.05f, 0.62f, 0.36f, 0.3f, 0.52f, -0.24f), 0.05f, 0.12f, 0.14f),
            ChoiceStroke(floatArrayOf(0.708f, -0.036f, 0.55f, -0.36f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.274f, -0.129f, 0.55f, -0.36f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.86f, -0.72f, 0.86f, -0.72f), 0.05f, 0.08f, 0.05f)
        )
        into["Shake"] = listOf(
            ChoiceStroke(floatArrayOf(-0.1f, 0.7f, 0.14f, 0.36f, -0.14f, 0.0f, 0.14f, -0.36f, -0.1f, -0.7f), 0.05f, 0.13f, 0.05f),
            ChoiceStroke(floatArrayOf(-0.52f, 0.46f, -0.66f, 0.0f, -0.52f, -0.46f), 0.05f, 0.1f, 0.05f),
            ChoiceStroke(floatArrayOf(0.52f, 0.46f, 0.66f, 0.0f, 0.52f, -0.46f), 0.05f, 0.1f, 0.05f)
        )
        into["Nod"] = listOf(
            ChoiceStroke(floatArrayOf(0.04f, 0.42f, 0.028f, 0.494f, -0.006f, 0.561f, -0.059f, 0.614f, -0.126f, 0.648f, -0.2f, 0.66f, -0.274f, 0.648f, -0.341f, 0.614f, -0.394f, 0.561f, -0.428f, 0.494f, -0.44f, 0.42f, -0.428f, 0.346f, -0.394f, 0.279f, -0.341f, 0.226f, -0.274f, 0.192f, -0.2f, 0.18f, -0.126f, 0.192f, -0.059f, 0.226f, -0.006f, 0.279f, 0.028f, 0.346f, 0.04f, 0.42f), 0.12f, 0.12f, 0.12f),
            ChoiceStroke(floatArrayOf(0.42f, 0.66f, 0.7f, 0.2f, 0.5f, -0.34f), 0.05f, 0.12f, 0.14f),
            ChoiceStroke(floatArrayOf(0.739f, -0.344f, 0.42f, -0.46f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.384f, -0.122f, 0.42f, -0.46f), 0.1f, 0.13f, 0.13f)
        )
        into["Sway"] = listOf(
            ChoiceStroke(floatArrayOf(-0.02f, -0.8f, -0.26f, -0.3f, 0.2f, 0.2f, -0.02f, 0.78f), 0.15f, 0.12f, 0.05f),
            ChoiceStroke(floatArrayOf(-0.78f, 0.5f, -0.55f, 0.68f, -0.32f, 0.74f), 0.05f, 0.09f, 0.05f),
            ChoiceStroke(floatArrayOf(0.78f, 0.5f, 0.55f, 0.68f, 0.32f, 0.74f), 0.05f, 0.09f, 0.05f)
        )
    }

    private fun part3(into: MutableMap<String, List<ChoiceStroke>>) {
        into["Spin"] = listOf(
            ChoiceStroke(floatArrayOf(0.18f, -0.1f, 0.3f, 0.16f, 0.12f, 0.42f, -0.24f, 0.44f, -0.56f, 0.14f, -0.56f, -0.32f, -0.2f, -0.68f, 0.34f, -0.66f, 0.72f, -0.28f, 0.82f, 0.12f), 0.05f, 0.12f, 0.18f)
        )
        into["Grow"] = listOf(
            ChoiceStroke(floatArrayOf(0.2f, 0.0f, 0.185f, 0.077f, 0.141f, 0.141f, 0.077f, 0.185f, 0.0f, 0.2f, -0.077f, 0.185f, -0.141f, 0.141f, -0.185f, 0.077f, -0.2f, 0.0f, -0.185f, -0.077f, -0.141f, -0.141f, -0.077f, -0.185f, -0.0f, -0.2f, 0.077f, -0.185f, 0.141f, -0.141f, 0.185f, -0.077f, 0.2f, -0.0f), 0.12f, 0.12f, 0.12f),
            ChoiceStroke(floatArrayOf(0.297f, 0.297f, 0.552f, 0.552f), 0.05f, 0.12f, 0.14f),
            ChoiceStroke(floatArrayOf(-0.297f, 0.297f, -0.552f, 0.552f), 0.05f, 0.12f, 0.14f),
            ChoiceStroke(floatArrayOf(-0.297f, -0.297f, -0.552f, -0.552f), 0.05f, 0.12f, 0.14f),
            ChoiceStroke(floatArrayOf(0.297f, -0.297f, 0.552f, -0.552f), 0.05f, 0.12f, 0.14f),
            ChoiceStroke(floatArrayOf(0.348f, 0.595f, 0.608f, 0.608f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.595f, 0.348f, 0.608f, 0.608f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.595f, 0.348f, -0.608f, 0.608f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.348f, 0.595f, -0.608f, 0.608f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.348f, -0.595f, -0.608f, -0.608f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.595f, -0.348f, -0.608f, -0.608f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.595f, -0.348f, 0.608f, -0.608f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.348f, -0.595f, 0.608f, -0.608f), 0.1f, 0.13f, 0.13f)
        )
        into["Shrink"] = listOf(
            ChoiceStroke(floatArrayOf(0.13f, 0.0f, 0.12f, 0.05f, 0.092f, 0.092f, 0.05f, 0.12f, 0.0f, 0.13f, -0.05f, 0.12f, -0.092f, 0.092f, -0.12f, 0.05f, -0.13f, 0.0f, -0.12f, -0.05f, -0.092f, -0.092f, -0.05f, -0.12f, -0.0f, -0.13f, 0.05f, -0.12f, 0.092f, -0.092f, 0.12f, -0.05f, 0.13f, -0.0f), 0.13f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.651f, 0.651f, 0.354f, 0.354f), 0.05f, 0.12f, 0.14f),
            ChoiceStroke(floatArrayOf(-0.651f, 0.651f, -0.354f, 0.354f), 0.05f, 0.12f, 0.14f),
            ChoiceStroke(floatArrayOf(-0.651f, -0.651f, -0.354f, -0.354f), 0.05f, 0.12f, 0.14f),
            ChoiceStroke(floatArrayOf(0.651f, -0.651f, 0.354f, -0.354f), 0.05f, 0.12f, 0.14f),
            ChoiceStroke(floatArrayOf(0.514f, 0.268f, 0.255f, 0.255f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.268f, 0.514f, 0.255f, 0.255f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.268f, 0.514f, -0.255f, 0.255f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.514f, 0.268f, -0.255f, 0.255f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.514f, -0.268f, -0.255f, -0.255f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.268f, -0.514f, -0.255f, -0.255f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.268f, -0.514f, 0.255f, -0.255f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.514f, -0.268f, 0.255f, -0.255f), 0.1f, 0.13f, 0.13f)
        )
        into["Lie down"] = listOf(
            ChoiceStroke(floatArrayOf(-0.86f, -0.3f, -0.5f, -0.02f, 0.0f, 0.04f, 0.5f, -0.06f, 0.86f, -0.34f), 0.09f, 0.17f, 0.09f),
            ChoiceStroke(floatArrayOf(-0.9f, -0.6f, 0.9f, -0.6f), 0.05f, 0.08f, 0.05f),
            ChoiceStroke(floatArrayOf(0.24f, 0.62f, 0.52f, 0.62f, 0.24f, 0.3f, 0.54f, 0.3f), 0.07f, 0.08f, 0.07f)
        )
        into["Rear up"] = listOf(
            ChoiceStroke(floatArrayOf(-0.72f, -0.52f, -0.12f, -0.4f, 0.2f, 0.02f, 0.26f, 0.52f), 0.17f, 0.15f, 0.12f),
            ChoiceStroke(floatArrayOf(0.026f, 0.389f, 0.27f, 0.68f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.493f, 0.373f, 0.27f, 0.68f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.86f, -0.78f, 0.6f, -0.78f), 0.05f, 0.08f, 0.05f)
        )
    }

    private fun part4(into: MutableMap<String, List<ChoiceStroke>>) {
        into["Coil"] = listOf(
            ChoiceStroke(floatArrayOf(0.02f, -0.12f, 0.052f, -0.126f, 0.086f, -0.123f, 0.121f, -0.111f, 0.154f, -0.088f, 0.181f, -0.056f, 0.199f, -0.016f, 0.208f, 0.03f, 0.204f, 0.079f, 0.187f, 0.128f, 0.156f, 0.173f, 0.114f, 0.21f, 0.062f, 0.236f, 0.002f, 0.249f, -0.062f, 0.247f, -0.125f, 0.228f, -0.184f, 0.192f, -0.233f, 0.141f, -0.27f, 0.078f, -0.29f, 0.005f, -0.291f, -0.074f, -0.273f, -0.152f, -0.234f, -0.226f, -0.177f, -0.29f, -0.103f, -0.338f, -0.018f, -0.368f, 0.075f, -0.376f, 0.169f, -0.36f, 0.259f, -0.321f, 0.338f, -0.259f, 0.401f, -0.177f, 0.442f, -0.081f, 0.459f, 0.026f, 0.449f, 0.135f, 0.412f, 0.241f, 0.347f, 0.337f, 0.26f, 0.416f, 0.154f, 0.471f, 0.035f, 0.5f, -0.09f, 0.498f, -0.213f, 0.465f, -0.327f, 0.401f, -0.422f, 0.31f, -0.494f, 0.196f, -0.536f, 0.065f, -0.545f, -0.074f, -0.519f, -0.214f, -0.458f, -0.345f, -0.366f, -0.46f, -0.246f, -0.549f, -0.105f, -0.607f, 0.047f, -0.629f, 0.204f, -0.613f, 0.353f, -0.558f, 0.487f, -0.467f, 0.595f, -0.343f, 0.671f, -0.195f, 0.709f, -0.03f, 0.706f, 0.142f, 0.659f, 0.309f, 0.572f, 0.463f, 0.84f, 0.86f), 0.05f, 0.12f, 0.17f)
        )
        into["Flatten"] = listOf(
            ChoiceStroke(floatArrayOf(0.0f, 0.8f, 0.0f, 0.2f), 0.05f, 0.12f, 0.14f),
            ChoiceStroke(floatArrayOf(0.209f, 0.348f, 0.0f, 0.08f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.209f, 0.348f, 0.0f, 0.08f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.92f, -0.42f, -0.3f, -0.36f, 0.3f, -0.36f, 0.92f, -0.42f), 0.05f, 0.2f, 0.05f)
        )
        into["Spread out"] = listOf(
            ChoiceStroke(floatArrayOf(0.0f, -0.7f, -0.405f, -0.1f, -0.9f, 0.2f), 0.15f, 0.12f, 0.05f),
            ChoiceStroke(floatArrayOf(0.0f, -0.7f, -0.234f, -0.1f, -0.52f, 0.66f), 0.15f, 0.12f, 0.05f),
            ChoiceStroke(floatArrayOf(0.0f, -0.7f, 0.0f, -0.1f, 0.0f, 0.84f), 0.15f, 0.12f, 0.05f),
            ChoiceStroke(floatArrayOf(0.0f, -0.7f, 0.234f, -0.1f, 0.52f, 0.66f), 0.15f, 0.12f, 0.05f),
            ChoiceStroke(floatArrayOf(0.0f, -0.7f, 0.405f, -0.1f, 0.9f, 0.2f), 0.15f, 0.12f, 0.05f)
        )
        into["Shine"] = listOf(
            ChoiceStroke(floatArrayOf(0.26f, 0.0f, 0.9f, 0.0f), 0.08f, 0.11f, 0.05f),
            ChoiceStroke(floatArrayOf(0.184f, 0.184f, 0.396f, 0.396f), 0.08f, 0.11f, 0.05f),
            ChoiceStroke(floatArrayOf(0.0f, 0.26f, 0.0f, 0.9f), 0.08f, 0.11f, 0.05f),
            ChoiceStroke(floatArrayOf(-0.184f, 0.184f, -0.396f, 0.396f), 0.08f, 0.11f, 0.05f),
            ChoiceStroke(floatArrayOf(-0.26f, 0.0f, -0.9f, 0.0f), 0.08f, 0.11f, 0.05f),
            ChoiceStroke(floatArrayOf(-0.184f, -0.184f, -0.396f, -0.396f), 0.08f, 0.11f, 0.05f),
            ChoiceStroke(floatArrayOf(-0.0f, -0.26f, -0.0f, -0.9f), 0.08f, 0.11f, 0.05f),
            ChoiceStroke(floatArrayOf(0.184f, -0.184f, 0.396f, -0.396f), 0.08f, 0.11f, 0.05f)
        )
        into["Shed petals"] = listOf(
            ChoiceStroke(floatArrayOf(-0.1f, 0.82f, 0.089f, 0.358f, 0.051f, 0.14f, -0.1f, 0.043f, -0.251f, 0.14f, -0.289f, 0.358f, -0.1f, 0.82f), 0.1f, 0.1f, 0.1f),
            ChoiceStroke(floatArrayOf(0.3f, 0.02f, 0.62f, -0.06f, 0.7f, -0.36f, 0.42f, -0.34f, 0.3f, 0.02f), 0.08f, 0.1f, 0.08f),
            ChoiceStroke(floatArrayOf(-0.62f, -0.3f, -0.32f, -0.38f, -0.2f, -0.7f, -0.52f, -0.62f, -0.62f, -0.3f), 0.08f, 0.1f, 0.08f)
        )
    }

    private fun part5(into: MutableMap<String, List<ChoiceStroke>>) {
        into["Ripple"] = listOf(
            ChoiceStroke(floatArrayOf(0.26f, -0.1f, 0.249f, -0.066f, 0.219f, -0.035f, 0.17f, -0.009f, 0.108f, 0.009f, 0.037f, 0.019f, -0.037f, 0.019f, -0.108f, 0.009f, -0.17f, -0.009f, -0.219f, -0.035f, -0.249f, -0.066f, -0.26f, -0.1f, -0.249f, -0.134f, -0.219f, -0.165f, -0.17f, -0.191f, -0.108f, -0.209f, -0.037f, -0.219f, 0.037f, -0.219f, 0.108f, -0.209f, 0.17f, -0.191f, 0.219f, -0.165f, 0.249f, -0.134f, 0.26f, -0.1f), 0.11f, 0.11f, 0.11f),
            ChoiceStroke(floatArrayOf(0.545f, -0.004f, 0.49f, 0.05f, 0.413f, 0.097f, 0.317f, 0.135f, 0.206f, 0.162f, 0.085f, 0.177f, -0.039f, 0.179f, -0.161f, 0.169f, -0.276f, 0.146f, -0.379f, 0.112f, -0.464f, 0.068f, -0.527f, 0.017f, -0.567f, -0.04f, -0.58f, -0.1f, -0.567f, -0.16f, -0.527f, -0.217f, -0.464f, -0.268f, -0.379f, -0.312f, -0.276f, -0.346f, -0.161f, -0.369f, -0.039f, -0.379f, 0.085f, -0.377f, 0.206f, -0.362f, 0.317f, -0.335f, 0.413f, -0.297f, 0.49f, -0.25f, 0.545f, -0.196f), 0.05f, 0.11f, 0.05f),
            ChoiceStroke(floatArrayOf(-0.865f, -0.257f, -0.791f, -0.335f, -0.691f, -0.404f, -0.566f, -0.462f, -0.422f, -0.509f, -0.264f, -0.541f, -0.096f, -0.557f, 0.075f, -0.558f, 0.243f, -0.544f, 0.403f, -0.513f, 0.549f, -0.469f, 0.676f, -0.412f, 0.78f, -0.344f, 0.857f, -0.267f, 0.904f, -0.185f, 0.92f, -0.1f, 0.904f, -0.015f, 0.857f, 0.067f, 0.78f, 0.144f, 0.676f, 0.212f, 0.549f, 0.269f, 0.403f, 0.313f, 0.243f, 0.344f, 0.075f, 0.358f, -0.096f, 0.357f, -0.264f, 0.341f, -0.422f, 0.309f, -0.566f, 0.262f, -0.691f, 0.204f, -0.791f, 0.135f, -0.865f, 0.057f), 0.05f, 0.1f, 0.05f)
        )
        into["Make mist"] = listOf(
            ChoiceStroke(floatArrayOf(-0.6f, 0.42f, -0.537f, 0.458f, -0.475f, 0.491f, -0.412f, 0.512f, -0.35f, 0.52f, -0.287f, 0.512f, -0.225f, 0.491f, -0.162f, 0.458f, -0.1f, 0.42f, -0.037f, 0.382f, 0.025f, 0.349f, 0.088f, 0.328f, 0.15f, 0.32f, 0.213f, 0.328f, 0.275f, 0.349f, 0.338f, 0.382f, 0.4f, 0.42f, 0.463f, 0.458f, 0.525f, 0.491f, 0.588f, 0.512f, 0.65f, 0.52f, 0.713f, 0.512f, 0.775f, 0.491f, 0.838f, 0.458f, 0.9f, 0.42f), 0.05f, 0.12f, 0.05f),
            ChoiceStroke(floatArrayOf(-0.9f, 0.104f, -0.833f, 0.118f, -0.767f, 0.118f, -0.7f, 0.102f, -0.633f, 0.074f, -0.567f, 0.038f, -0.5f, -0.001f, -0.433f, -0.037f, -0.367f, -0.064f, -0.3f, -0.078f, -0.233f, -0.078f, -0.167f, -0.062f, -0.1f, -0.034f, -0.033f, 0.002f, 0.033f, 0.041f, 0.1f, 0.077f, 0.167f, 0.104f, 0.233f, 0.118f, 0.3f, 0.118f, 0.367f, 0.102f, 0.433f, 0.074f, 0.5f, 0.038f, 0.567f, -0.001f, 0.633f, -0.037f, 0.7f, -0.064f), 0.05f, 0.13f, 0.05f),
            ChoiceStroke(floatArrayOf(-0.5f, -0.289f, -0.443f, -0.312f, -0.387f, -0.345f, -0.33f, -0.384f, -0.273f, -0.422f, -0.217f, -0.453f, -0.16f, -0.474f, -0.103f, -0.48f, -0.047f, -0.471f, 0.01f, -0.448f, 0.067f, -0.415f, 0.123f, -0.376f, 0.18f, -0.338f, 0.237f, -0.307f, 0.293f, -0.286f, 0.35f, -0.28f, 0.407f, -0.289f, 0.463f, -0.312f, 0.52f, -0.345f, 0.577f, -0.384f, 0.633f, -0.422f, 0.69f, -0.453f, 0.747f, -0.474f, 0.803f, -0.48f, 0.86f, -0.471f), 0.05f, 0.12f, 0.05f)
        )
        into["Blow bubbles"] = listOf(
            ChoiceStroke(floatArrayOf(-0.04f, 0.066f, -0.136f, 0.106f, -0.24f, 0.12f, -0.344f, 0.106f, -0.44f, 0.066f, -0.523f, 0.003f, -0.586f, -0.08f, -0.626f, -0.176f, -0.64f, -0.28f, -0.626f, -0.384f, -0.586f, -0.48f, -0.523f, -0.563f, -0.44f, -0.626f, -0.344f, -0.666f, -0.24f, -0.68f, -0.136f, -0.666f, -0.04f, -0.626f, 0.043f, -0.563f, 0.106f, -0.48f, 0.146f, -0.384f, 0.16f, -0.28f, 0.146f, -0.176f, 0.106f, -0.08f, 0.043f, 0.003f, -0.04f, 0.066f), 0.1f, 0.11f, 0.1f),
            ChoiceStroke(floatArrayOf(0.628f, 0.36f, 0.581f, 0.418f, 0.518f, 0.459f, 0.445f, 0.479f, 0.37f, 0.475f, 0.3f, 0.448f, 0.242f, 0.401f, 0.201f, 0.338f, 0.181f, 0.265f, 0.185f, 0.19f, 0.212f, 0.12f, 0.259f, 0.062f, 0.322f, 0.021f, 0.395f, 0.001f, 0.47f, 0.005f, 0.54f, 0.032f, 0.598f, 0.079f, 0.639f, 0.142f, 0.659f, 0.215f, 0.655f, 0.29f, 0.628f, 0.36f), 0.09f, 0.1f, 0.09f),
            ChoiceStroke(floatArrayOf(0.07f, 0.68f, 0.06f, 0.73f, 0.032f, 0.772f, -0.01f, 0.8f, -0.06f, 0.81f, -0.11f, 0.8f, -0.152f, 0.772f, -0.18f, 0.73f, -0.19f, 0.68f, -0.18f, 0.63f, -0.152f, 0.588f, -0.11f, 0.56f, -0.06f, 0.55f, -0.01f, 0.56f, 0.032f, 0.588f, 0.06f, 0.63f, 0.07f, 0.68f), 0.08f, 0.09f, 0.08f),
            ChoiceStroke(floatArrayOf(-0.315f, -0.073f, -0.35f, -0.089f, -0.381f, -0.111f, -0.409f, -0.139f, -0.431f, -0.17f, -0.447f, -0.205f, -0.457f, -0.242f), 0.05f, 0.07f, 0.05f)
        )
        into["Sparkle"] = listOf(
            ChoiceStroke(floatArrayOf(-0.2f, 0.6f, -0.2f, -0.1f, -0.2f, -0.8f), 0.03f, 0.1584f, 0.03f),
            ChoiceStroke(floatArrayOf(-0.69f, -0.1f, -0.2f, -0.1f, 0.29f, -0.1f), 0.03f, 0.1584f, 0.03f),
            ChoiceStroke(floatArrayOf(0.56f, 0.86f, 0.56f, 0.5f, 0.56f, 0.14f), 0.03f, 0.12032f, 0.03f),
            ChoiceStroke(floatArrayOf(0.308f, 0.5f, 0.56f, 0.5f, 0.812f, 0.5f), 0.03f, 0.12032f, 0.03f),
            ChoiceStroke(floatArrayOf(0.5f, -0.3f, 0.5f, -0.56f, 0.5f, -0.82f), 0.03f, 0.10912f, 0.03f),
            ChoiceStroke(floatArrayOf(0.318f, -0.56f, 0.5f, -0.56f, 0.682f, -0.56f), 0.03f, 0.10912f, 0.03f)
        )
        into["Turn"] = listOf(
            ChoiceStroke(floatArrayOf(-0.541f, -0.579f, -0.6f, -0.474f, -0.64f, -0.361f, -0.659f, -0.242f, -0.655f, -0.122f, -0.63f, -0.004f, -0.584f, 0.107f, -0.519f, 0.208f, -0.436f, 0.295f, -0.339f, 0.366f, -0.231f, 0.418f, -0.115f, 0.45f, 0.005f, 0.46f, 0.125f, 0.448f, 0.24f, 0.415f, 0.348f, 0.361f, 0.444f, 0.288f, 0.525f, 0.2f, 0.589f, 0.098f, 0.633f, -0.014f, 0.656f, -0.132f, 0.658f, -0.252f, 0.638f, -0.371f), 0.05f, 0.13f, 0.15f),
            ChoiceStroke(floatArrayOf(0.832f, -0.169f, 0.62f, -0.46f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.389f, -0.184f, 0.62f, -0.46f), 0.1f, 0.13f, 0.13f)
        )
    }

    private fun part6(into: MutableMap<String, List<ChoiceStroke>>) {
        into["Slide"] = listOf(
            ChoiceStroke(floatArrayOf(-0.8f, 0.0f, 0.62f, 0.0f), 0.05f, 0.12f, 0.13f),
            ChoiceStroke(floatArrayOf(0.521f, 0.234f, 0.82f, 0.0f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.521f, -0.234f, 0.82f, 0.0f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(-0.86f, 0.36f, -0.3f, 0.36f), 0.05f, 0.08f, 0.05f),
            ChoiceStroke(floatArrayOf(-0.7f, -0.36f, -0.2f, -0.36f), 0.05f, 0.08f, 0.05f)
        )
        into["Bend"] = listOf(
            ChoiceStroke(floatArrayOf(-0.5f, -0.8f, -0.46f, -0.1f, -0.1f, 0.44f, 0.6f, 0.58f), 0.17f, 0.13f, 0.05f),
            ChoiceStroke(floatArrayOf(0.1f, -0.66f, 0.4f, -0.4f, 0.52f, -0.02f), 0.05f, 0.1f, 0.11f),
            ChoiceStroke(floatArrayOf(0.339f, -0.095f, 0.54f, 0.1f), 0.1f, 0.13f, 0.13f),
            ChoiceStroke(floatArrayOf(0.68f, -0.142f, 0.54f, 0.1f), 0.1f, 0.13f, 0.13f)
        )
        into["Change color"] = listOf(
            ChoiceStroke(floatArrayOf(0.0f, 0.84f, 0.369f, -0.062f, 0.295f, -0.488f, 0.0f, -0.677f, -0.295f, -0.488f, -0.369f, -0.062f, 0.0f, 0.84f), 0.12f, 0.13f, 0.12f),
            ChoiceStroke(floatArrayOf(0.0f, -0.42f, 0.2f, -0.34f, 0.26f, -0.12f), 0.05f, 0.1f, 0.05f)
        )
        into["Drip"] = listOf(
            ChoiceStroke(floatArrayOf(-0.3f, 0.76f, -0.12f, 0.32f, -0.156f, 0.112f, -0.3f, 0.02f, -0.444f, 0.112f, -0.48f, 0.32f, -0.3f, 0.76f), 0.1f, 0.1f, 0.1f),
            ChoiceStroke(floatArrayOf(0.34f, 0.3f, 0.484f, -0.052f, 0.455f, -0.218f, 0.34f, -0.292f, 0.225f, -0.218f, 0.196f, -0.052f, 0.34f, 0.3f), 0.09f, 0.09f, 0.09f),
            ChoiceStroke(floatArrayOf(-0.2f, -0.32f, -0.092f, -0.584f, -0.114f, -0.709f, -0.2f, -0.764f, -0.286f, -0.709f, -0.308f, -0.584f, -0.2f, -0.32f), 0.08f, 0.08f, 0.08f)
        )
        into["Puff"] = listOf(
            ChoiceStroke(floatArrayOf(-0.702f, -0.203f, -0.718f, -0.137f, -0.719f, -0.07f, -0.704f, -0.004f, -0.676f, 0.056f, -0.635f, 0.109f, -0.583f, 0.152f, -0.523f, 0.182f, -0.457f, 0.198f, -0.39f, 0.199f, -0.324f, 0.184f, -0.264f, 0.156f, -0.211f, 0.115f, -0.168f, 0.063f, -0.138f, 0.003f), 0.05f, 0.12f, 0.12f),
            ChoiceStroke(floatArrayOf(-0.295f, 0.183f, -0.275f, 0.252f, -0.242f, 0.315f, -0.198f, 0.371f, -0.143f, 0.417f, -0.08f, 0.452f, -0.011f, 0.473f, 0.06f, 0.48f, 0.131f, 0.473f, 0.2f, 0.452f, 0.263f, 0.417f, 0.318f, 0.371f, 0.362f, 0.315f, 0.395f, 0.252f, 0.415f, 0.183f), 0.12f, 0.13f, 0.12f),
            ChoiceStroke(floatArrayOf(0.32f, 0.074f, 0.375f, 0.111f, 0.438f, 0.133f, 0.503f, 0.14f, 0.569f, 0.131f, 0.631f, 0.108f, 0.685f, 0.07f, 0.729f, 0.021f, 0.761f, -0.038f, 0.777f, -0.102f, 0.779f, -0.168f, 0.764f, -0.232f, 0.735f, -0.292f, 0.693f, -0.343f, 0.64f, -0.382f), 0.12f, 0.12f, 0.05f),
            ChoiceStroke(floatArrayOf(-0.7f, -0.42f, 0.0f, -0.5f, 0.62f, -0.42f), 0.05f, 0.1f, 0.05f)
        )
    }

    private fun build(): Map<String, List<ChoiceStroke>> {
        val into = HashMap<String, List<ChoiceStroke>>()
        part0(into)
        part1(into)
        part2(into)
        part3(into)
        part4(into)
        part5(into)
        part6(into)
        return into
    }
}
