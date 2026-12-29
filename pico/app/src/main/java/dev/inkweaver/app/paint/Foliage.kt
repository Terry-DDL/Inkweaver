package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FloatList
import dev.inkweaver.app.form.IntList
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/** Thin opaque shapes seen from both sides, with their light already in [colors] (sRGB) and [inks] (0 paper, 1 black). */
internal class Foliage(
    val positions: FloatArray, val colors: FloatArray, val inks: FloatArray, val indices: IntArray,
    private val meadow: Boolean = false,
) {
    val triangles get() = indices.size / 3
    val height = (1 until positions.size step 3).maxOf { positions[it] }
    val reach = (positions.indices step 3).maxOf { hypot(positions[it], positions[it + 2]) }

    /** Texture coordinates in metres, for the grain. */
    fun uvs(at: FloatArray = positions) = FloatArray(at.size / 3 * 2) { if (it % 2 == 0) at[it / 2 * 3] + at[it / 2 * 3 + 2] else at[it / 2 * 3 + 1] }

    fun asMeadow() = Foliage(positions, colors, inks, indices, meadow = true)

    /** The shape on its own around its origin, for instanced copies. [haze] mixes in the colour of the air. */
    fun batch(painter: Painter, haze: Float, toned: Boolean = true): PaintedBatch {
        val out = BatchBuffer(PaintTexture.GRAIN, PaintLayer.NEAR, twoSided = true)
        val (litColors, litInks) = if (toned) {
            StandingBrush.shadeFoliageByLight(colors, inks, positions, 0f, 0f, 0f, painter.light, sea = false)
        } else {
            colors to inks
        }
        val meadowLight = if (meadow) painter.meadowLight else null
        val colour = if (meadowLight == null) litColors else litColors.copyOf().also { tinted ->
            for (i in tinted.indices step 3) {
                // The existing blue-green shade and yellow-green tip pigments carry their exposure.
                val exposure = Painter.step(0.03f, 0.19f, litColors[i] - litColors[i + 2])
                for (k in 0..2) tinted[i + k] *= meadowLight.gain(k, exposure)
                meadowLight.warm(tinted, i, exposure, 0.75f)
            }
        }
        out.addPlain(positions, uvs(), indices, painter.plain(colour, litInks, toned) { haze })
        return checkNotNull(out.build())
    }
}

/** Collects blades, petals and brush lines. */
internal class FoliageBuilder {
    private val positions = FloatList(); private val colors = FloatList(); private val inks = FloatList(); private val indices = IntList()
    val triangles get() = indices.size / 3

    fun vertex(x: Float, y: Float, z: Float, c: FloatArray, ink: Float, gain: Float = 1f): Int {
        positions.add(x); positions.add(y); positions.add(z)
        for (k in 0..2) colors.add((c[k] * gain).coerceIn(0f, 1f))
        inks.add(ink.coerceIn(0f, 1f))
        return inks.size - 1
    }

    fun triangle(a: Int, b: Int, c: Int) { indices.add(a); indices.add(b); indices.add(c) }

    fun build(): Foliage? = if (indices.size == 0) null else
        Foliage(positions.data.copyOf(positions.size), colors.data.copyOf(colors.size), inks.data.copyOf(inks.size), indices.data.copyOf(indices.size))

    /** A blade from ([x], [y], [z]) that leans toward [a]. One triangle, or three when it is [curved]. */
    fun blade(
        x: Float, y: Float, z: Float, a: Float, h: Float, lean: Float, width: Float,
        foot: FloatArray, tip: FloatArray, ink: Float, curved: Boolean, face: Float = a,
    ) {
        val sx = -sin(face) * width / 2; val sz = cos(face) * width / 2
        val dx = cos(a) * lean; val dz = sin(a) * lean
        val l = vertex(x - sx, y, z - sz, foot, ink); val r = vertex(x + sx, y, z + sz, foot, ink)
        if (!curved) {
            triangle(l, r, vertex(x + dx, y + h, z + dz, tip, ink * 0.55f))
            return
        }
        val m = blend(foot, tip, 0.5f)
        val ml = vertex(x + dx * 0.3f - sx * 0.85f, y + h * 0.6f, z + dz * 0.3f - sz * 0.85f, m, ink * 0.85f)
        val mr = vertex(x + dx * 0.3f + sx * 0.85f, y + h * 0.6f, z + dz * 0.3f + sz * 0.85f, m, ink * 0.85f)
        val t = vertex(x + dx, y + h, z + dz, tip, ink * 0.45f)
        triangle(l, r, mr); triangle(l, mr, ml); triangle(ml, mr, t)
    }

    /**
     * A flower of flat petals around ([x], [y], [z]) that faces ([nx], [ny], [nz]). [cup] lifts the petal tips.
     * A [full] petal has a rounded tip and two triangles, otherwise it is one wedge.
     */
    fun bloom(
        x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, r: Float, spin: Float, petals: Int,
        heart: FloatArray, rim: FloatArray, inkHeart: Float, inkRim: Float, wide: Float = 0.8f, cup: Float = 0.2f, full: Boolean = false,
    ) {
        val nl = max(length(nx, ny, nz), 1e-5f)
        val ax = nx / nl; val ay = ny / nl; val az = nz / nl
        // Any two directions across the flower's axis.
        var ux = if (abs(ay) < 0.9f) az else 1f; var uy = if (abs(ay) < 0.9f) 0f else -ax / ay; var uz = if (abs(ay) < 0.9f) -ax else 0f
        val ul = max(length(ux, uy, uz), 1e-5f)
        ux /= ul; uy /= ul; uz /= ul
        val vx = ay * uz - az * uy; val vy = az * ux - ax * uz; val vz = ax * uy - ay * ux
        val c = vertex(x, y, z, heart, inkHeart)
        fun rimAt(a: Float, q: Float, up: Float, ink: Float, gain: Float) = vertex(
            x + (ux * cos(a) + vx * sin(a)) * q + ax * up, y + (uy * cos(a) + vy * sin(a)) * q + ay * up,
            z + (uz * cos(a) + vz * sin(a)) * q + az * up, rim, ink, gain,
        )
        val half = PI.toFloat() / petals * wide
        for (i in 0 until petals) {
            val a = spin + 2 * PI.toFloat() * i / petals
            if (full) {
                val left = rimAt(a - half, r * 0.78f, r * cup * 0.7f, inkRim, 0.95f)
                val right = rimAt(a + half, r * 0.78f, r * cup * 0.7f, inkRim, 0.95f)
                val top = rimAt(a, r, r * cup, inkRim, 1.05f)
                triangle(c, left, top); triangle(c, top, right)
            } else {
                triangle(c, rimAt(a - half, r, r * cup, inkRim, 1f), rimAt(a + half, r, r * cup, inkRim, 0.96f))
            }
        }
    }

    /** One folded petal lying at ([x], [y], [z]) and pointing toward [a]. */
    fun petal(x: Float, y: Float, z: Float, a: Float, r: Float, tilt: Float, foot: FloatArray, tip: FloatArray) {
        val dx = cos(a) * r; val dz = sin(a) * r
        val p = vertex(x - dx, y, z - dz, foot, 0.55f); val q = vertex(x + dx, y + tilt, z + dz, tip, 0.15f)
        val l = vertex(x - dz * 0.6f, y + r * 0.25f, z + dx * 0.6f, tip, 0.12f); val s = vertex(x + dz * 0.6f, y + r * 0.25f, z - dx * 0.6f, tip, 0.12f)
        triangle(p, l, q); triangle(p, q, s)
    }

    /** A bare stalk that ends at ([x], [h], [z]) and starts [lean] behind it. */
    fun stem(x: Float, z: Float, h: Float, a: Float, lean: Float, w: Float = 0.009f) =
        blade(x - cos(a) * lean, -0.02f, z - sin(a) * lean, a, h + 0.02f, lean, w, STEM, STEM_TIP, 0.8f, false, a + 1.2f)

    companion object {
        val STEM = Painter.rgb(0x3d6f4a)
        val STEM_TIP = Painter.rgb(0x6f9a56)

        /** Builds a shape that is known to have triangles. */
        fun make(seed: Long, fill: FoliageBuilder.(Dice) -> Unit): Foliage = checkNotNull(FoliageBuilder().apply { fill(Dice(seed)) }.build())

        fun blend(a: FloatArray, b: FloatArray, t: Float) = FloatArray(3) { Painter.mix(a[it], b[it], t) }
    }
}
