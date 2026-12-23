package dev.inkweaver.app.paint

import dev.inkweaver.app.form.CancelCheck
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The painted ground around the middle of the world, seen from above: [size] by [size] pixels over [width] by [width]
 * metres. The first pixel is at the smallest x and z, x grows along a row and z from row to row. Pixels are sRGB
 * 0xAARRGGBB, not premultiplied.
 */
class GroundPicture internal constructor(val size: Int, val width: Float, val color: IntArray, val ink: IntArray)

/** Paints with a brush on both versions of a [GroundPicture] at once. Positions and sizes are in metres. */
internal class GroundCanvas(private val size: Int, private val width: Float, private val paper: FloatArray, private val cancel: CancelCheck) {
    private val color = IntArray(size * size)
    private val ink = IntArray(size * size)
    private val per = size / width
    private var marks = 0

    /** Washes the whole sheet. [at] writes r, g, b, ink (0 paper, 1 black) for a place; it is asked on a coarse grid. */
    fun wash(at: (x: Float, z: Float, out: FloatArray) -> Unit) {
        val n = size / CELL
        val grid = FloatArray((n + 1) * (n + 1) * 4); val one = FloatArray(4)
        for (j in 0..n) {
            cancel.check()
            for (i in 0..n) { at(i * CELL / per - width / 2, j * CELL / per - width / 2, one); one.copyInto(grid, (j * (n + 1) + i) * 4) }
        }
        val row = FloatArray((n + 1) * 4)
        for (y in 0 until size) {
            if (y % 32 == 0) cancel.check()
            val j = y / CELL; val v = (y % CELL + 0.5f) / CELL; val a = j * (n + 1) * 4; val b = a + (n + 1) * 4
            for (k in row.indices) row[k] = grid[a + k] + (grid[b + k] - grid[a + k]) * v
            for (x in 0 until size) {
                val i = x / CELL * 4; val u = (x % CELL + 0.5f) / CELL
                // The fibres of the paper, so that no wash is flat.
                val grain = (hash(x, y) and 15) * 0.0022f - 0.0165f
                val dark = row[i + 3] + (row[i + 7] - row[i + 3]) * u + grain
                val p = y * size + x
                color[p] = pack(255, row[i] + (row[i + 4] - row[i]) * u + grain, row[i + 1] + (row[i + 5] - row[i + 1]) * u + grain, row[i + 2] + (row[i + 6] - row[i + 2]) * u + grain)
                ink[p] = pack(255, toned(0, dark), toned(1, dark), toned(2, dark))
            }
        }
    }

    /**
     * One stroke from ([x], [z]) toward [a], [long] metres, [wide] at its thickest. It swells and thins, bends by [bend] metres to
     * the side, and runs dry in streaks. [dark] is its tone in ink, [strength] how much it covers.
     */
    fun stroke(x: Float, z: Float, a: Float, long: Float, wide: Float, c: FloatArray, dark: Float, strength: Float, bend: Float = 0f) {
        val dx = cos(a); val dz = sin(a)
        val ex = x + dx * long; val ez = z + dz * long; val room = wide / 2 + kotlin.math.abs(bend) + 1.5f / per
        val streak = marks++
        if (streak % 256 == 0) cancel.check()
        each(min(x, ex) - room, min(z, ez) - room, max(x, ex) + room, max(z, ez) + room) { px, pz, p ->
            val qx = px - x; val qz = pz - z
            val t = (qx * dx + qz * dz) / long
            if (t > 0f && t < 1f) {
                val across = qz * dx - qx * dz - bend * 4 * t * (1 - t)
                // Full just after the start, then lifting off.
                val half = wide / 2 * SWELL[(t * (SWELL.size - 1)).toInt()]
                val cover = ((half - kotlin.math.abs(across)) * per + 0.5f).coerceIn(0f, 1f)
                if (cover > 0f) {
                    val dry = if (t > 0.45f && hash((across * per * 0.9f).toInt() + 64, streak) and 7 < 3) 0.35f else 1f
                    put(p, c, dark, cover * strength * dry)
                }
            }
        }
    }

    /** An oval dab, [long] by [wide] metres, turned to [a]. [soft] is the share of the radius over which it fades. */
    fun dab(x: Float, z: Float, a: Float, long: Float, wide: Float, c: FloatArray, dark: Float, strength: Float, soft: Float = 0f) {
        val dx = cos(a); val dz = sin(a); val room = max(long, wide) / 2 + 1 / per
        if (marks++ % 256 == 0) cancel.check()
        val edge = max(soft, 2 / (per * min(long, wide)))
        each(x - room, z - room, x + room, z + room) { px, pz, p ->
            val u = ((px - x) * dx + (pz - z) * dz) / (long / 2); val v = ((pz - z) * dx - (px - x) * dz) / (wide / 2)
            val r = u * u + v * v
            if (r < 1.2f) { val cover = ((1 - kotlin.math.sqrt(r)) / edge + if (soft > 0) 0f else 0.5f).coerceIn(0f, 1f); if (cover > 0f) put(p, c, dark, cover * strength) }
        }
    }

    /** Fades the edge to nothing. [share] says how much of the paint stays at a place. */
    fun finish(share: (x: Float, z: Float) -> Float): GroundPicture {
        for (y in 0 until size) {
            if (y % 32 == 0) cancel.check()
            for (x in 0 until size) {
                val k = share((x + 0.5f) / per - width / 2, (y + 0.5f) / per - width / 2)
                if (k >= 1f) continue
                val p = y * size + x
                color[p] = faded(color[p], k); ink[p] = faded(ink[p], k)
            }
        }
        return GroundPicture(size, width, color, ink)
    }

    private fun faded(c: Int, k: Float) = (((c ushr 24) * k + 0.5f).toInt() shl 24) or (c and 0xffffff)

    private inline fun each(x0: Float, z0: Float, x1: Float, z1: Float, use: (Float, Float, Int) -> Unit) {
        val left = max(0, ((x0 + width / 2) * per).toInt()); val right = min(size - 1, ((x1 + width / 2) * per).toInt())
        for (y in max(0, ((z0 + width / 2) * per).toInt())..min(size - 1, ((z1 + width / 2) * per).toInt())) {
            val pz = (y + 0.5f) / per - width / 2
            for (x in left..right) use((x + 0.5f) / per - width / 2, pz, y * size + x)
        }
    }

    private fun toned(k: Int, dark: Float) = paper[k] + (Painter.INK[k] - paper[k]) * dark

    private fun put(p: Int, c: FloatArray, dark: Float, k: Float) {
        color[p] = over(color[p], c[0], c[1], c[2], k)
        ink[p] = over(ink[p], toned(0, dark), toned(1, dark), toned(2, dark), k)
    }

    /** Paint over what is there. An empty pixel takes the full colour, so that no edge turns dark. */
    private fun over(old: Int, r: Float, g: Float, b: Float, k: Float): Int {
        val a = (old ushr 24) / 255f; val now = a + k * (1 - a)
        if (now <= 0f) return old
        val w = k / now
        fun mix(shift: Int, c: Float) = (old shr shift and 255) / 255f * (1 - w) + c * w
        return pack((now * 255 + 0.5f).toInt(), mix(16, r), mix(8, g), mix(0, b))
    }

    private companion object {
        const val CELL = 8
        val SWELL = FloatArray(33) { (it / 32f).let { t -> sin(PI.toFloat() * kotlin.math.sqrt(t * 0.98f + 0.01f)).coerceAtLeast(0.06f) } }

        fun hash(x: Int, y: Int): Int { val n = (x * 374761393 + y * 668265263).let { (it xor (it ushr 13)) * 1274126177 }; return n xor (n ushr 16) }

        fun pack(a: Int, r: Float, g: Float, b: Float): Int {
            fun c(v: Float) = (v * 255 + 0.5f).toInt().coerceIn(0, 255)
            return a shl 24 or (c(r) shl 16) or (c(g) shl 8) or c(b)
        }
    }
}
