package dev.inkweaver.app.paint

import dev.inkweaver.app.paint.FoliageBuilder.Companion.make
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Grasses, reeds and dry stalks at scale 1, standing on y = 0. Each is a few brush marks. */
internal object Grasses {
    /** Colours of a grass, foot to tip. */
    class Greens(val foot: FloatArray, val body: FloatArray, val tip: FloatArray, val line: FloatArray)

    val SUNNY = Greens(Painter.rgb(0x4f7f45), Painter.rgb(0x86ad50), Painter.rgb(0xe3d67c), Painter.rgb(0x2c6456))
    val SHADED = Greens(Painter.rgb(0x255a50), Painter.rgb(0x3f8262), Painter.rgb(0x86b483), Painter.rgb(0x1b4a5c))
    val DISTANT = Greens(Painter.rgb(0x5f8c5a), Painter.rgb(0x86aa68), Painter.rgb(0xb8c587), Painter.rgb(0x3f7668))
    val DRY = Greens(Painter.rgb(0x7d6b4c), Painter.rgb(0xa98d5a), Painter.rgb(0xd9bd85), Painter.rgb(0x4d4238))
    val STRAW = Greens(Painter.rgb(0x8a7b45), Painter.rgb(0xb3a05a), Painter.rgb(0xe2cf8c), Painter.rgb(0x5d6a45))
    val WATERSIDE = Greens(Painter.rgb(0x2f6b56), Painter.rgb(0x5f9460), Painter.rgb(0xcfc37a), Painter.rgb(0x1f4f56))

    /** Brush strokes on paper: strong marks among pale ones, none of them lighter than the wash of the ground. */
    private fun mark(d: Dice) = if (d.next() < 0.45f) d.range(0.75f, 0.98f) else d.range(0.42f, 0.6f)

    private fun FoliageBuilder.grass(d: Dice, g: Greens, blades: Int, curved: Int, spread: Float, low: Float, high: Float, lean: Float, width: Float) {
        for (i in 0 until blades) {
            val a = i * 2.4f + d.range(-0.5f, 0.5f)
            val r = spread * sqrt((i + 0.5f) / blades) * d.range(0.8f, 1f)
            // Tallest in the middle, so that a clump has a rounded crown.
            val h = Painter.mix(high, low, (r / max(spread, 1e-3f)) * d.range(0.55f, 1f))
            val line = i % 6 == 5
            val k = d.range(0f, 1f)
            blade(
                cos(a) * r, -0.02f, sin(a) * r, a + d.range(-0.9f, 0.9f), h, h * lean * d.range(0.5f, 1.4f), width * if (line) 0.5f else d.range(0.8f, 1.2f),
                if (line) g.line else g.foot, if (line) g.body else FoliageBuilder.blend(g.body, g.tip, k), mark(d), i < curved, d.range(0f, 3.14f),
            )
        }
    }

    /** Ankle-high grass, the only one where the viewer walks: a few small fans, because single blades look like splinters. */
    fun sward(g: Greens) = make(11) { d ->
        for (fan in 0 until 4) {
            val a = fan * 2.4f + d.range(-0.4f, 0.4f); val r = 0.3f * sqrt((fan + 0.5f) / 4)
            val x = cos(a) * r; val z = sin(a) * r; val strong = mark(d)
            for (i in 0 until 5) {
                val b = i * 1.257f + d.range(-0.4f, 0.4f); val h = d.range(0.055f, 0.112f)
                blade(x + cos(b) * 0.012f, -0.02f, z + sin(b) * 0.012f, b, h, h * d.range(0.35f, 0.9f), 0.012f, g.foot, FoliageBuilder.blend(g.body, g.tip, d.range(0f, 0.7f)), strong, false, b + 1.4f)
            }
        }
    }
    /**
     * A square of short grass, [tile] metres a side: [blades] thin opaque blades gathered in clumps that reach into each
     * other. Every blade bends with one wind, toward +x, so none stands as a fan or a cross. The first [bent] in every
     * ten have two triangles, the others one. The foot has the colour of the ground there.
     */
    fun carpet(tile: Float, blades: Int, width: Float, low: Float, high: Float, bent: Int) = make(59) { d ->
        val side = ceil(sqrt(blades / CLUMP.toFloat())).toInt()
        val step = tile / side
        val clumps = side * side
        for (n in 0 until clumps) {
            val x = -tile / 2 + (n % side + d.range(0f, 1f)) * step
            val z = -tile / 2 + (n / side + d.range(0f, 1f)) * step
            // A clump turns a little out of the wind. None is taller than the next: the tile repeats, and would show bands.
            val turn = d.range(-0.5f, 0.5f)
            val tip = FoliageBuilder.blend(if (d.next() < 0.7f) SUNNY.body else SHADED.body, PALE, d.range(0.3f, 0.65f))
            for (i in n * blades / clumps until (n + 1) * blades / clumps) {
                val r = step * 0.85f * sqrt(d.next()); val q = d.range(0f, 6.283f)
                // Every third blade lies low under the others, so that no floor shows from the side the wind blows to.
                val under = i % 3 == 0
                val h = Painter.mix(low, high, (0.62f + d.next() * 0.4f).coerceAtMost(1f))
                val a = if (under) turn + d.range(-1.2f, 1.2f) else turn + d.range(-0.9f, 0.9f)
                val w = width * d.range(0.9f, 1.08f); val strong = d.range(0.35f, 0.6f)
                val bx = x + cos(q) * r; val bz = z + sin(q) * r
                val up = if (under) h * 0.25f else h
                val lean = if (under) h * d.range(0.85f, 1f) else h * d.range(0.15f, 0.5f)
                // A standing blade turns its flat side any way, so that none of the four sides sees the meadow edge-on.
                val face = if (under) a else a + d.range(-1.1f, 1.1f)
                if (under || i % 10 >= bent) blade(bx, -0.005f, bz, a, up, lean, w, GROUND, tip, strong, false, face)
                else bentBlade(bx, bz, a, up, lean, w, face, tip, strong)
            }
        }
    }

    /** Rises first and then bows over: the middle stands above the straight line from foot to tip. */
    private fun FoliageBuilder.bentBlade(x: Float, z: Float, a: Float, h: Float, lean: Float, width: Float, face: Float, tip: FloatArray, ink: Float) {
        val sx = -sin(face) * width / 2; val sz = cos(face) * width / 2
        val dx = cos(a) * lean; val dz = sin(a) * lean
        val l = vertex(x - sx, -0.005f, z - sz, GROUND, ink); val r = vertex(x + sx, -0.005f, z + sz, GROUND, ink)
        val m = vertex(x + dx * 0.35f + sx, h * 0.75f, z + dz * 0.35f + sz, FoliageBuilder.blend(GROUND, tip, 0.65f), ink * 0.8f)
        val t = vertex(x + dx * 1.2f, h * 0.9f, z + dz * 1.2f, tip, ink * 0.5f)
        triangle(l, r, m); triangle(l, m, t)
    }

    /** The ground's own wash (GroundPainting). */
    private val GROUND = Painter.rgb(0x7f9e66)
    /** Lighter than the body of the grass and far less yellow than its sunny tip. */
    private val PALE = Painter.rgb(0xb2c482)
    /** Blades of one clump. */
    private const val CLUMP = 24

    fun tuft(g: Greens) = make(23) { d -> grass(d, g, 12, 4, 0.2f, 0.13f, 0.30f, 0.5f, 0.019f) }
    fun tall(g: Greens) = make(37) { d -> grass(d, g, 13, 8, 0.24f, 0.3f, 0.66f, 0.42f, 0.024f) }
    /**
     * Far tufts. On the meadow: narrow blades that bow over, of very different height, so that none is a tooth on the
     * skyline; six of two triangles each, as much as the twelve straight ones of the other grounds.
     */
    fun distant(g: Greens) = make(41) { d ->
        if (g !== DISTANT) { grass(d, g, 12, 0, 0.75f, 0.2f, 0.42f, 0.35f, 0.05f); return@make }
        for (i in 0 until 6) {
            val a = i * 2.4f + d.range(-0.5f, 0.5f); val r = 0.55f * sqrt((i + 0.5f) / 6)
            val x = cos(a) * r; val z = sin(a) * r
            val bend = d.range(-1.1f, 1.1f); val h = d.range(0.1f, 0.46f); val lean = h * d.range(0.3f, 0.8f)
            val face = d.range(0f, 3.14f); val sx = -sin(face) * 0.015f; val sz = cos(face) * 0.015f
            val dx = cos(bend) * lean; val dz = sin(bend) * lean
            val ink = mark(d)
            val l = vertex(x - sx, -0.02f, z - sz, g.foot, ink); val rr = vertex(x + sx, -0.02f, z + sz, g.foot, ink)
            val m = vertex(x + dx * 0.3f + sx * 0.7f, h * 0.8f, z + dz * 0.3f + sz * 0.7f, g.body, ink * 0.8f)
            val t = vertex(x + dx, h, z + dz, FoliageBuilder.blend(g.body, g.tip, d.range(0f, 0.6f)), ink * 0.5f)
            triangle(l, rr, m); triangle(l, m, t)
        }
    }

    /** Broad reed leaves around cattails. */
    fun reedBed() = make(131) { d ->
        grass(d, WATERSIDE, 12, 6, 0.3f, 0.7f, 1.35f, 0.26f, 0.034f)
        for (i in 0 until 3) {
            val a = i * 2.2f + 0.6f; val x = cos(a) * 0.16f; val z = sin(a) * 0.16f; val h = d.range(1.15f, 1.6f)
            stem(x, z, h, a, 0.08f, 0.016f)
            for (s in 0..1) {
                val b = a + s * 1.57f; val w = 0.026f; val c = Painter.rgb(0x8a5230); val e = Painter.rgb(0x5a3222)
                val q = IntArray(4) { n -> val e1 = if (n % 2 == 0) -w else w; vertex(x + cos(b) * e1, h - 0.24f + (n / 2) * 0.23f, z + sin(b) * e1, if (n < 2) e else c, 0.9f) }
                triangle(q[0], q[1], q[3]); triangle(q[0], q[3], q[2])
            }
        }
    }

    /** Sparse winter stalks, some with empty heads. */
    fun dryStems() = make(127) { d ->
        for (i in 0 until 6) {
            val a = i * 2.4f; val h = d.range(0.25f, 0.62f); val lean = h * d.range(0.15f, 0.5f)
            blade(cos(a) * 0.06f, -0.02f, sin(a) * 0.06f, a, h, lean, 0.011f, DRY.foot, DRY.body, 0.85f, true, a + 1.3f)
            if (i % 2 == 0) for (n in 0 until 3) blade(cos(a) * (0.06f + lean), h - 0.01f, sin(a) * (0.06f + lean), a + n * 2.1f, 0.045f, 0.03f, 0.018f, DRY.line, DRY.tip, 0.7f, false)
        }
    }
}
