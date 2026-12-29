package dev.inkweaver.app.content

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.paint.PaperPlaceTones
import dev.inkweaver.app.paint.PreparedMeshData
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** A cell of ink_desk_things.png in pixels from its top left; the same list is in tools/art/desk_materials.py. */
internal enum class Cell(val left: Int, val top: Int, val wide: Int, val high: Int) {
    WHITE(0, 0, 64, 64),
    SPIRAL(0, 64, 256, 256),
    PAPER(256, 0, 256, 320),
    PORCELAIN(512, 0, 256, 320),
    INK(768, 0, 256, 320),
    STONE(0, 320, 512, 320),
    CELADON(512, 320, 512, 320),
    SILK(0, 640, 512, 64),
    EYE(512, 640, 128, 128),
    PETAL(640, 640, 128, 128);

    /** The place [s] across and [t] down the cell; a little inside, so that no neighbour shows through. */
    fun at(s: Float, t: Float): Vector2 {
        val x = left + 3f + s.coerceIn(0f, 1f) * (wide - 6f)
        val y = top + 3f + t.coerceIn(0f, 1f) * (high - 6f)
        return Vector2(x / ATLAS_PX, 1f - y / ATLAS_PX)
    }

    private companion object {
        const val ATLAS_PX = 1024f
    }
}

/**
 * Late afternoon through a paper window at the upper left: warm where it falls, cool where it does not, and slowly less
 * from the left of the desk to its right. Baked into the vertex colours, for the desk is drawn unlit.
 */
internal object DeskLight {
    private const val LX = -0.55f
    private const val LY = 0.72f
    private const val LZ = 0.42f

    private const val EXPOSURE = 0.84f

    fun falloff(x: Float): Float = 1.24f - 0.21f * (x.coerceIn(-1.1f, 1.1f) + 1.06f)

    /** Linear r, g, b of the light on a face that looks along [n] at [x] from the middle of the sheet. */
    fun on(nx: Float, ny: Float, nz: Float, x: Float): FloatArray {
        val sun = (nx * LX + ny * LY + nz * LZ).coerceAtLeast(0f)
        val k = falloff(x) * EXPOSURE
        return floatArrayOf((0.36f + 0.90f * sun) * k, (0.38f + 0.74f * sun) * k, (0.47f + 0.53f * sun) * k)
    }
}

/** A mesh put together from surfaces, each lit as it is added. */
internal class Craft {
    private val positions = ArrayList<Vector3>()
    private val uvs = ArrayList<Vector2>()
    private val colors = ArrayList<Color4>()
    private val indices = ArrayList<Int>()

    /**
     * A surface of [nu] by [nv] quads through [at]. It faces the side of (along i) x (along j). [wraps] says that the
     * last column is the first again, so that the light has no seam there.
     */
    fun loft(
        nu: Int, nv: Int, wraps: Boolean = false,
        at: (Int, Int) -> Vector3,
        uv: (Int, Int) -> Vector2,
        tint: (Int, Int) -> FloatArray = { _, _ -> WHITE },
        alpha: Float = 1f,
        x: Float = 0f,
        turned: Boolean = false,
    ) {
        val p = Array(nu + 1) { i -> Array(nv + 1) { j -> at(i, j) } }
        val base = positions.size
        for (i in 0..nu) for (j in 0..nv) {
            val left = if (i > 0) p[i - 1][j] else if (wraps) p[nu - 1][j] else p[i][j]
            val right = if (i < nu) p[i + 1][j] else if (wraps) p[1][j] else p[i][j]
            val low = p[i][maxOf(j - 1, 0)]
            val high = p[i][minOf(j + 1, nv)]
            val ax = right.x - left.x; val ay = right.y - left.y; val az = right.z - left.z
            val bx = high.x - low.x; val by = high.y - low.y; val bz = high.z - low.z
            var nx = ay * bz - az * by; var ny = az * bx - ax * bz; var nz = ax * by - ay * bx
            val long = sqrt(nx * nx + ny * ny + nz * nz)
            if (long < 1e-12f) { nx = 0f; ny = 1f; nz = 0f } else { nx /= long; ny /= long; nz /= long }
            // A turned thing lies along the desk: its own x points away and its own z to the right.
            val light = if (turned) DeskLight.on(nz, ny, -nx, x) else DeskLight.on(nx, ny, nz, x + p[i][j].x)
            val c = tint(i, j)
            positions += p[i][j]
            uvs += uv(i, j)
            colors += Color4(light[0] * c[0], light[1] * c[1], light[2] * c[2], alpha)
        }
        for (i in 0 until nu) for (j in 0 until nv) {
            val a = base + i * (nv + 1) + j
            val b = a + nv + 1
            indices += a; indices += b; indices += b + 1
            indices += a; indices += b + 1; indices += a + 1
        }
    }

    /** A flat or soft patch of shadow: rings round a middle, each with its own alpha, their x axis [turn]ed towards +z. */
    fun rings(cx: Float, cz: Float, rx: Float, rz: Float, sizes: FloatArray, alphas: FloatArray, square: Float = 3f, turn: Float = 0f) {
        val dark = PaperPlaceTones.linear(0x040103)
        val base = positions.size
        for ((k, size) in sizes.withIndex()) for (i in 0 until SHADE_SEGS) {
            val a = i * TAU / SHADE_SEGS
            val px = power(cos(a), square) * rx * size
            val pz = power(sin(a), square) * rz * size
            positions += Vector3(cx + px * cos(turn) - pz * sin(turn), k * 0.00002f, cz + px * sin(turn) + pz * cos(turn))
            uvs += Cell.WHITE.at(0.5f, 0.5f)
            colors += Color4(dark[0], dark[1], dark[2], alphas[k])
        }
        for (k in 0 until sizes.size - 1) for (i in 0 until SHADE_SEGS) {
            val n = (i + 1) % SHADE_SEGS
            val a = base + k * SHADE_SEGS + i; val b = base + k * SHADE_SEGS + n
            val c = a + SHADE_SEGS; val d = b + SHADE_SEGS
            indices += a; indices += d; indices += c
            indices += a; indices += b; indices += d
        }
    }

    fun mesh(): PreparedMeshData {
        var rx = 0f; var ry = 0f; var rz = 0f
        for (p in positions) { rx = maxOf(rx, abs(p.x)); ry = maxOf(ry, abs(p.y)); rz = maxOf(rz, abs(p.z)) }
        return PreparedMeshData(
            MeshModel(positions = positions, triangleIndices = indices, normals = null, uv0 = uvs, colors = colors),
            BoundingBox(Vector3.ZERO, Vector3(rx, ry.coerceAtLeast(0.001f), rz)),
        )
    }

    companion object {
        val WHITE = floatArrayOf(1f, 1f, 1f)
        const val TAU = (2.0 * PI).toFloat()
        private const val SHADE_SEGS = 24

        /** cos or sin of a superellipse: [n] = 2 is round, more is squarer. */
        fun power(v: Float, n: Float): Float = if (v < 0f) -(-v).pow(2f / n) else v.pow(2f / n)

        fun tone(hex: Int, k: Float = 1f): FloatArray = PaperPlaceTones.linear(hex).let { floatArrayOf(it[0] * k, it[1] * k, it[2] * k) }
    }
}

/** The things of the desk. Each stands with its foot at y = 0, or lies where the desk has it. */
internal object DeskCraft {
    private val TAU = Craft.TAU

    /** Half the width, depth and the height of the things, for their shadows and places. */
    const val STONE_HALF_X = 0.068f
    const val STONE_HALF_Z = 0.048f
    const val STONE_HIGH = 0.020f
    const val BOWL_R = 0.039f
    const val TABLE_BACK = -0.15f
    const val TABLE_FRONT = 0.27f
    const val TABLE_THICK = 0.027f
    const val TRAY_BACK = -0.02f
    const val TRAY_FRONT = 0.156f
    const val TRAY_THICK = 0.022f
    const val RIM_HIGH = 0.0042f
    val TRAY_HALF_X = ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.535f

    /** The waxed shine, only where the light lies. */
    private fun shine(x: Float, z: Float): Float {
        fun spot(cx: Float, cz: Float, wx: Float, wz: Float) = exp(-((x - cx) / wx).pow(2) - ((z - cz) / wz).pow(2))
        return 1f + 0.62f * spot(-0.66f, 0.12f, 0.36f, 0.14f) + 0.30f * spot(-0.20f, 0.215f, 0.30f, 0.050f)
    }

    /** The table top with its rounded, moulded front edge, worn a little lighter, in the metres of the sheet. */
    fun tableTop(): PreparedMeshData {
        val top = DeskLayout.TABLE_TOP
        val half = DeskLayout.TABLE_HALF_W
        // z, y below the top, and how light the wood is there: flat, rounded, groove, bead, under.
        val edge = ArrayList<FloatArray>()
        for (i in 0..10) edge += floatArrayOf(TABLE_BACK + (0.248f - TABLE_BACK) * i / 10f, 0f, 1f)
        edge += floatArrayOf(0.255f, -0.0007f, 1.5f)
        edge += floatArrayOf(0.262f, -0.003f, 1.9f)
        edge += floatArrayOf(0.267f, -0.0072f, 1.45f)
        edge += floatArrayOf(TABLE_FRONT, -0.0125f, 0.95f)
        edge += floatArrayOf(0.266f, -0.0148f, 0.35f)
        edge += floatArrayOf(0.269f, -0.0172f, 1.5f)
        edge += floatArrayOf(TABLE_FRONT, -0.0195f, 1.1f)
        edge += floatArrayOf(0.267f, -0.023f, 0.7f)
        edge += floatArrayOf(0.258f, -TABLE_THICK, 0.45f)
        return Craft().apply {
            val nu = 72
            fun xOf(i: Int) = half - 2f * half * i / nu
            loft(
                nu, edge.size - 1,
                at = { i, j -> Vector3(xOf(i), top + edge[j][1], edge[j][0]) },
                uv = { i, j -> Vector2((xOf(i) + half) / (2f * half), 1f - 0.9f * j / (edge.size - 1)) },
                tint = { i, j ->
                    val k = edge[j][2] * 0.66f
                    // The patch of sun is warmer than the wood round it.
                    val sun = if (edge[j][1] > -0.004f) shine(xOf(i), edge[j][0]) - 1f else 0f
                    floatArrayOf(k * (1f + 1.25f * sun), k * (1f + sun), k * (1f + 0.65f * sun))
                },
            )
        }.mesh()
    }

    /** The tray before the sheet: a tone darker, with a thin raised rim at its front and sides. */
    fun tray(): PreparedMeshData {
        val top = DeskLayout.LEDGE_TOP
        val x = TRAY_HALF_X
        val front = arrayOf(
            floatArrayOf(TRAY_BACK, 0f, 0.66f), floatArrayOf(0.04f, 0f, 0.68f), floatArrayOf(0.10f, 0f, 0.70f),
            floatArrayOf(0.146f, 0f, 0.66f), floatArrayOf(0.1475f, RIM_HIGH, 0.9f), floatArrayOf(0.1525f, RIM_HIGH, 2.0f),
            floatArrayOf(TRAY_FRONT, 0.001f, 1.3f), floatArrayOf(TRAY_FRONT + 0.001f, -TRAY_THICK * 0.55f, 0.8f),
            floatArrayOf(TRAY_FRONT - 0.003f, -TRAY_THICK, 0.45f),
        )
        return Craft().apply {
            val nu = 40
            fun xOf(i: Int) = x - 2f * x * i / nu
            loft(
                nu, front.size - 1,
                at = { i, j -> Vector3(xOf(i), top + front[j][1], front[j][0]) },
                uv = { i, j -> Vector2((xOf(i) + x) / (2f * x), 0.55f - 0.5f * j / (front.size - 1)) },
                tint = { i, j -> (0.72f * front[j][2] * if (front[j][1] >= 0f) 0.55f + 0.45f * shine(xOf(i), front[j][0]) else 1f).let { floatArrayOf(it, it, it) } },
            )
            for (side in listOf(-1f, 1f)) {
                // From the outer wall over the rim down to the floor of the tray, and the other way round at the left.
                val wall = arrayOf(
                    floatArrayOf(x + 0.001f, -TRAY_THICK, 0.45f), floatArrayOf(x + 0.001f, 0.001f, 0.9f), floatArrayOf(x - 0.002f, RIM_HIGH, 1.5f),
                    floatArrayOf(x - 0.007f, RIM_HIGH, 1.0f), floatArrayOf(x - 0.0085f, 0.0002f, 0.7f),
                )
                loft(
                    8, wall.size - 1,
                    at = { i, j ->
                        val along = if (side > 0f) 1f - i / 8f else i / 8f
                        Vector3(side * wall[j][0], top + wall[j][1], TRAY_BACK + (TRAY_FRONT - TRAY_BACK) * along)
                    },
                    uv = { i, j -> Vector2(i / 8f, 0.2f + 0.05f * j) },
                    tint = { _, j -> floatArrayOf(0.72f * wall[j][2], 0.72f * wall[j][2], 0.72f * wall[j][2]) },
                )
            }
        }.mesh()
    }

    /** A flat board facing the person: what backs the open sheet. */
    fun backing(halfX: Float, halfY: Float): PreparedMeshData = Craft().apply {
        loft(
            8, 4,
            at = { i, j -> Vector3(-halfX + 2f * halfX * i / 8, -halfY + 2f * halfY * j / 4, 0f) },
            uv = { i, j -> Vector2(i / 8f, j / 4f) },
            tint = { _, _ -> floatArrayOf(0.55f, 0.55f, 0.55f) },
        )
    }.mesh()

    /** A square leg, from y = -[half] to [half]. */
    fun leg(halfSide: Float, half: Float, x: Float): PreparedMeshData = Craft().apply {
        loft(
            16, 1, wraps = true,
            at = { i, j ->
                val a = -i * TAU / 16
                Vector3(Craft.power(cos(a), 6f) * halfSide, if (j == 0) -half else half, Craft.power(sin(a), 6f) * halfSide)
            },
            uv = { i, j -> Vector2(j * 0.8f, i / 16f * 0.5f) },
            x = x,
        )
    }.mesh()

    /**
     * A roll of raw paper along x, as long and as thick as [DeskLayout] has it: the lap of its last turn, spiral ends, a
     * flat silk cord with a small knot and two tails. A finished one has a red cord and a slip with the seal; a [loose]
     * one has its last turn lifted a little.
     */
    fun roll(sealed: Boolean, atX: Float, loose: Boolean = false): PreparedMeshData = Craft().apply {
        val half = DeskLayout.ROD_HALF_M
        val r = DeskLayout.ROLL_R
        val n = 22
        val lapAt = 0.9f
        fun radius(i: Int) = r * (0.91f + 0.08f * i / n)
        fun angle(i: Int) = lapAt + i * TAU / n
        fun ring(x: Float, radius: Float, a: Float) = Vector3(x, cos(a) * radius, sin(a) * radius)
        val along = floatArrayOf(-0.985f, -0.965f, -0.6f, -0.2f, 0.2f, 0.6f, 0.965f, 0.985f)
        fun swell(j: Int) = if (j == 0 || j == along.lastIndex) 0.93f else 1f
        loft(
            n, along.size - 1,
            at = { i, j -> ring(along[j] * half, radius(i) * swell(j), angle(i)) },
            uv = { i, j -> Cell.PAPER.at((along[j] + 1f) * 0.5f, i.toFloat() / n) },
            tint = { i, j ->
                // Paper that has lain about is nowhere quite one tone, and browner towards its ends.
                val age = if (j <= 1 || j >= along.size - 2) 0.84f else 0.96f + 0.06f * sin(i * 1.9f + j * 2.7f)
                val k = if (i >= n - 1) age * 0.9f else age
                floatArrayOf(k, k * 0.985f, k * 0.955f)
            },
            x = atX, turned = true,
        )
        // The step where the last turn ends.
        loft(
            1, along.size - 1,
            at = { i, j -> ring(along[j] * half, (if (i == 0) radius(n) else radius(0)) * swell(j), angle(0)) },
            uv = { i, j -> Cell.PAPER.at((along[j] + 1f) * 0.5f, i * 0.04f) },
            tint = { _, _ -> floatArrayOf(0.62f, 0.56f, 0.48f) },
            x = atX, turned = true,
        )
        for (end in listOf(-1f, 1f)) {
            loft(
                n, 2, wraps = false,
                at = { i, j ->
                    val a = if (end > 0f) angle(n) - i * TAU / n else angle(0) + i * TAU / n
                    val step = if (end > 0f) n - i else i
                    val share = j * 0.5f
                    Vector3(end * half * (0.985f + 0.012f * (1f - share)), cos(a) * radius(step) * 0.93f * share, sin(a) * radius(step) * 0.93f * share)
                },
                uv = { i, j ->
                    val a = i * TAU / n
                    Cell.SPIRAL.at(0.5f + 0.5f * cos(a) * j * 0.5f, 0.5f + 0.5f * sin(a) * j * 0.5f)
                },
                // The ends stand in the window light more than a face turned to the person would.
                tint = { _, _ -> floatArrayOf(1.12f, 1.08f, 1.02f) },
                x = atX, turned = true,
            )
        }
        val cord = Craft.tone(if (sealed) 0xc04a33 else 0x7d9a82)
        val wide = half * 0.036f
        val cordAt = -half * 0.46f
        loft(
            n, 2,
            at = { i, j -> ring(cordAt + (j - 1) * wide, r * (if (j == 1) 1.045f else 1.01f), angle(i)) },
            uv = { i, j -> Cell.SILK.at(i.toFloat() / n, j * 0.5f) },
            tint = { _, _ -> cord },
            x = atX, turned = true,
        )
        // The knot on the upper side and its two tails down the side one sees.
        val knotAt = 0.45f
        loft(
            8, 4, wraps = true,
            at = { i, j ->
                val a = i * TAU / 8
                val b = -PI.toFloat() / 2 + j * PI.toFloat() / 4
                val c = ring(cordAt, r * 1.07f, knotAt)
                Vector3(c.x + cos(b) * cos(a) * wide * 1.15f, c.y + sin(b) * 0.0030f, c.z - cos(b) * sin(a) * 0.0042f)
            },
            uv = { i, j -> Cell.SILK.at(i / 8f * 0.2f, j / 4f) },
            tint = { _, _ -> floatArrayOf(cord[0] * 1.25f, cord[1] * 1.25f, cord[2] * 1.25f) },
            x = atX, turned = true,
        )
        for ((t, reach) in listOf(-1f to 1.75f, 1f to 1.45f)) {
            loft(
                1, 6,
                at = { i, j ->
                    val s = j / 6f
                    val x = cordAt + t * (wide * 0.3f + half * 0.09f * s) + (0.5f - i) * wide * (0.45f + 0.35f * s)
                    ring(x, r * (1.085f - 0.03f * s), knotAt + reach * s)
                },
                uv = { i, j -> Cell.SILK.at(j / 6f * 0.4f, i.toFloat()) },
                tint = { _, _ -> cord },
                x = atX, turned = true,
            )
        }
        if (sealed) loft(
            3, 3,
            at = { i, j -> ring(half * (0.19f - 0.15f * i / 3f), r * 1.035f, -0.45f + 0.9f * j / 3f) },
            uv = { _, _ -> Cell.WHITE.at(0.5f, 0.5f) },
            tint = { _, _ -> Craft.tone(0xc23d2b) },
            x = atX, turned = true,
        )
        if (loose) {
            // The free edge of the last turn, standing off a little.
            loft(
                4, 6,
                at = { i, j ->
                    val s = j / 6f
                    val x = half * (0.96f - 1.92f * i / 4f)
                    ring(x, radius(0) * (1f + 0.24f * s * s * (1f - 0.14f * i)), angle(0) - 0.3f + 1.1f * s)
                },
                uv = { i, j -> Cell.PAPER.at(i / 4f, j / 6f * 0.3f) },
                tint = { _, _ -> floatArrayOf(1.08f, 1.06f, 1.02f) },
                x = atX, turned = true,
            )
        }
    }.mesh()

    /** A carved Duan stone, purple grey with a green eye: a rounded hollow with wet ink and a low cloud at its rim. */
    fun inkstone(atX: Float): PreparedMeshData = Craft().apply {
        val n = 40
        val high = STONE_HIGH
        val hx = -0.008f
        val hz = 0.004f
        fun hollow(a: Float, k: Float, y: Float) = Vector3(hx + cos(a) * 0.039f * k, y, hz + sin(a) * 0.031f * k)
        // An outline that is not quite regular, as a split stone has it.
        fun outline(a: Float, k: Float, y: Float): Vector3 {
            val rough = 1f + 0.022f * sin(a * 3f + 1f) + 0.012f * sin(a * 7f)
            return Vector3(Craft.power(cos(a), 4.2f) * STONE_HALF_X * k * rough, y, Craft.power(sin(a), 4.2f) * STONE_HALF_Z * k * rough)
        }
        val rings: List<(Float) -> Vector3> = listOf(
            { a -> hollow(a, 0f, high - 0.0085f) },
            { a -> hollow(a, 0.55f, high - 0.0082f) },
            { a -> hollow(a, 0.82f, high - 0.0062f) },
            { a -> hollow(a, 0.96f, high - 0.0018f) },
            { a -> hollow(a, 1.04f, high + 0.0012f) },
            { a -> hollow(a, 1.13f, high + 0.0002f) },
            { a -> outline(a, 0.93f, high) },
            { a -> outline(a, 0.985f, high - 0.0018f) },
            { a -> outline(a, 1f, high - 0.006f) },
            { a -> outline(a, 0.985f, high * 0.3f) },
            { a -> outline(a, 0.95f, 0f) },
        )
        loft(
            n, rings.size - 1, wraps = true,
            at = { i, j -> rings[j](i * TAU / n) },
            uv = { i, j ->
                val p = rings[j](i * TAU / n)
                Cell.STONE.at(0.5f + p.x / (STONE_HALF_X * 2.1f), 0.5f + p.z / (STONE_HALF_Z * 2.1f) + (high - p.y) * 4f)
            },
            tint = { _, j -> (if (j <= 3) 0.62f else if (j == 4) 1.45f else 1.05f).let { floatArrayOf(it, it, it) } },
            x = atX,
        )
        // The wet ink, with one soft light on it.
        val wet = high - 0.0052f
        loft(
            n, 6, wraps = true,
            at = { i, j -> hollow(i * TAU / n, 0.86f * j / 6f, wet) },
            uv = { _, _ -> Cell.WHITE.at(0.5f, 0.5f) },
            tint = { i, j ->
                val p = hollow(i * TAU / n, 0.86f * j / 6f, wet)
                val glow = exp(-((p.x - hx + 0.013f) / 0.010f).pow(2) - ((p.z - hz + 0.007f) / 0.0055f).pow(2))
                floatArrayOf(0.004f + 0.20f * glow, 0.004f + 0.22f * glow, 0.006f + 0.27f * glow)
            },
            x = atX,
        )
        // The eye of the stone.
        loft(
            16, 1, wraps = true,
            at = { i, j -> Vector3(0.047f + cos(i * TAU / 16) * 0.0105f * j, high + 0.0004f, 0.024f + sin(i * TAU / 16) * 0.0092f * j) },
            uv = { i, j -> Cell.EYE.at(0.5f + 0.5f * cos(i * TAU / 16) * j, 0.5f + 0.5f * sin(i * TAU / 16) * j) },
            x = atX,
        )
        // A low cloud carved into the back rim: two curls and the drift between them.
        curl(-0.040f, -0.034f, 0.0125f, 1f, high, atX)
        curl(-0.016f, -0.040f, 0.0085f, -1f, high, atX)
        curl(0.040f, -0.033f, 0.0105f, -1f, high, atX)
        tube(List(14) { val s = it / 13f; Vector3(-0.030f + 0.062f * s, high, -0.0405f + 0.0035f * sin(s * 3f * PI.toFloat())) }, 0.0022f, Cell.STONE, 1.3f, atX)
    }.mesh()

    private fun Craft.curl(cx: Float, cz: Float, size: Float, hand: Float, y: Float, atX: Float) =
        tube(
            List(22) {
                val s = it / 21f
                val a = hand * s * 3.4f * PI.toFloat() + if (hand > 0f) PI.toFloat() else 0f
                val r = size * (1f - 0.78f * s)
                Vector3(cx + cos(a) * r, y + 0.0004f + 0.0012f * s, cz + sin(a) * r * 0.72f)
            },
            0.0024f, Cell.STONE, 1.35f, atX,
        )

    /** A round cord along [path] that thins towards both ends. */
    private fun Craft.tube(path: List<Vector3>, radius: Float, cell: Cell, light: Float, atX: Float) {
        val around = 6
        loft(
            around, path.size - 1, wraps = true,
            at = { i, j ->
                val a = path[maxOf(j - 1, 0)]
                val b = path[minOf(j + 1, path.lastIndex)]
                var tx = b.x - a.x; var tz = b.z - a.z
                val long = sqrt(tx * tx + tz * tz).coerceAtLeast(1e-6f)
                tx /= long; tz /= long
                val turn = i * TAU / around
                val s = j.toFloat() / path.lastIndex
                val r = radius * (0.35f + 0.65f * sin(PI.toFloat() * (0.08f + 0.84f * s)))
                // Up, then (along x up) to the side.
                Vector3(path[j].x - tz * sin(turn) * r, path[j].y + cos(turn) * r, path[j].z + tx * sin(turn) * r)
            },
            uv = { i, j -> cell.at(j.toFloat() / path.lastIndex * 0.4f, i.toFloat() / around * 0.2f) },
            tint = { _, _ -> floatArrayOf(light, light, light) },
            x = atX,
        )
    }

    /** A used ink stick along z, its worn gold still on it, the near end ground away aslant. */
    fun inkStick(atX: Float): PreparedMeshData = Craft().apply {
        val n = 20
        // z, size of the section, how much the top is ground down.
        val rings = arrayOf(
            floatArrayOf(-0.036f, 0f, 0f), floatArrayOf(-0.036f, 0.82f, 0f), floatArrayOf(-0.034f, 1f, 0f), floatArrayOf(-0.012f, 1f, 0f),
            floatArrayOf(0.012f, 1f, 0f), floatArrayOf(0.022f, 1f, 0f), floatArrayOf(0.033f, 0.97f, 0.65f), floatArrayOf(0.034f, 0f, 0.65f),
        )
        loft(
            n, rings.size - 1, wraps = true,
            at = { i, j ->
                val a = i * TAU / n
                val y = 0.0058f + Craft.power(sin(a), 6f) * 0.0058f * rings[j][1]
                Vector3(Craft.power(cos(a), 5f) * 0.0115f * rings[j][1], minOf(y, 0.0116f * (1f - rings[j][2])), rings[j][0])
            },
            uv = { i, j -> Cell.INK.at(0.5f - 0.5f * Craft.power(cos(i * TAU / n), 5f), (rings[j][0] + 0.036f) / 0.070f) },
            tint = { _, j -> (if (j >= 6) 0.55f else 1.15f).let { floatArrayOf(it, it, it) } },
            x = atX,
        )
    }.mesh()

    /** Thin celadon with fine crackle, the glaze thick at the foot, water with a pale edge and one spot of light. */
    fun bowl(atX: Float): PreparedMeshData = Craft().apply {
        val n = 36
        // radius, height, tone: the foot's thick glaze, the wall, the pale lip and the inside down to the water.
        val wall = arrayOf(
            floatArrayOf(0.021f, 0f, 0.45f), floatArrayOf(0.0245f, 0.0015f, 0.5f), floatArrayOf(0.023f, 0.004f, 0.62f),
            floatArrayOf(0.030f, 0.0065f, 0.72f), floatArrayOf(0.0355f, 0.012f, 0.9f), floatArrayOf(0.0385f, 0.020f, 1.0f),
            floatArrayOf(BOWL_R, 0.028f, 1.08f), floatArrayOf(0.0387f, 0.0312f, 1.6f), floatArrayOf(0.0377f, 0.0318f, 1.75f),
            floatArrayOf(0.0366f, 0.031f, 1.35f), floatArrayOf(0.0355f, 0.027f, 0.85f), floatArrayOf(0.0345f, 0.0235f, 0.75f),
        )
        loft(
            n, wall.size - 1, wraps = true,
            at = { i, j -> val a = -i * TAU / n; Vector3(cos(a) * wall[j][0], wall[j][1], sin(a) * wall[j][0]) },
            uv = { i, j -> Cell.CELADON.at(i.toFloat() / n, 1f - wall[j][1] / 0.033f) },
            tint = { _, j -> floatArrayOf(wall[j][2], wall[j][2], wall[j][2]) },
            x = atX,
        )
        val level = 0.0255f
        val reach = floatArrayOf(0f, 0.35f, 0.62f, 0.86f, 0.945f, 1f)
        loft(
            n, reach.size - 1, wraps = true,
            at = { i, j -> val a = i * TAU / n; Vector3(cos(a) * 0.0349f * reach[j], level, sin(a) * 0.0349f * reach[j]) },
            uv = { _, _ -> Cell.WHITE.at(0.5f, 0.5f) },
            tint = { i, j ->
                val a = i * TAU / n
                val x = cos(a) * 0.0349f * reach[j]
                val z = sin(a) * 0.0349f * reach[j]
                val spot = exp(-((x + 0.012f) / 0.0075f).pow(2) - ((z + 0.010f) / 0.0045f).pow(2))
                val water = Craft.tone(if (j >= 4) 0xbdd9d2 else 0x5f8f92, if (j == 3) 1.2f else 1f)
                floatArrayOf(water[0] + 0.8f * spot, water[1] + 0.85f * spot, water[2] + 0.9f * spot)
            },
            x = atX,
        )
    }.mesh()

    /** The heights of the brush rest along its ridge, from one end to the other: five peaks; the brush lies between two. */
    val PEAKS = arrayOf(
        -1f to 0.003f, -0.80f to 0.027f, -0.62f to 0.015f, -0.40f to 0.042f, -0.16f to 0.019f, 0f to 0.0186f,
        0.14f to 0.0192f, 0.33f to 0.039f, 0.48f to 0.018f, 0.64f to 0.030f, 0.76f to 0.010f, 0.88f to 0.016f, 1f to 0.003f,
    )
    const val REST_HALF_LONG = 0.050f
    /** The ridge is turned from the brush, so that the peaks are seen. */
    const val REST_TURN = 0.90f

    /** A small mountain of five peaks in white porcelain with a breath of blue. */
    fun brushRest(atX: Float): PreparedMeshData = Craft().apply {
        val across = 8
        val dx = cos(REST_TURN); val dz = sin(REST_TURN)
        loft(
            PEAKS.size - 1, across,
            at = { i, j ->
                val (s, high) = PEAKS[i]
                val a = PI.toFloat() * j / across
                val thick = 0.0115f * (1f - 0.35f * abs(s)) * Craft.power(cos(a), 2.6f)
                val y = high * Craft.power(sin(a), 2.6f)
                Vector3(dx * s * REST_HALF_LONG - dz * thick, y, dz * s * REST_HALF_LONG + dx * thick)
            },
            uv = { i, j ->
                val high = PEAKS[i].second * sin(PI.toFloat() * j / across)
                Cell.PORCELAIN.at(i.toFloat() / (PEAKS.size - 1), 1f - high / 0.043f)
            },
            tint = { _, _ -> floatArrayOf(1.06f, 1.06f, 1.08f) },
            x = atX,
        )
    }.mesh()

    /** One fallen plum petal, cupped, its foot towards the person. */
    fun petal(atX: Float): PreparedMeshData = Craft().apply {
        fun width(t: Float) = 0.0135f * sin(PI.toFloat() * (0.06f + 0.80f * t)).pow(0.8f) * (0.4f + 0.6f * minOf(1f, t * 2f))
        loft(
            8, 8,
            at = { i, j ->
                val s = i / 4f - 1f
                val t = j / 8f
                // A small notch in the tip.
                val notch = if (j == 8) 0.0035f * (1f - abs(s)).pow(2) else 0f
                val x = s * width(t); val z = 0.013f - 0.026f * t + notch
                val turn = 0.6f
                Vector3(x * cos(turn) + z * sin(turn), 0.0004f + 0.0050f * s * s * t + 0.0030f * t * t, -x * sin(turn) + z * cos(turn))
            },
            uv = { i, j -> Cell.PETAL.at(i / 8f, 1f - j / 8f) },
            tint = { _, _ -> floatArrayOf(1.05f, 1.02f, 1.02f) },
            x = atX,
        )
    }.mesh()

    /**
     * The soft shadow of a thing [halfX] by [halfZ] and [high]: dark and narrow at its foot, wide and pale farther off,
     * to the right and towards the person, away from the window. A thing that lies askew gives its [turn] here: its
     * foot turns with it, the window stays where it is.
     */
    fun shadow(halfX: Float, halfZ: Float, high: Float, square: Float = 3f, strength: Float = 1f, turn: Float = 0f): PreparedMeshData = Craft().apply {
        val dx = high * 1.1f + 0.006f
        val dz = high * 0.7f + 0.004f
        rings(
            dx, dz, halfX + high * 0.35f, halfZ + high * 0.25f,
            floatArrayOf(0f, 0.6f, 1.0f, 1.45f), floatArrayOf(0.60f * strength, 0.54f * strength, 0.30f * strength, 0f), square, turn,
        )
        rings(
            high * 0.10f + 0.001f, high * 0.08f + 0.001f, halfX, halfZ,
            floatArrayOf(0f, 0.9f, 1.1f, 1.35f), floatArrayOf(0.90f * strength, 0.88f * strength, 0.55f * strength, 0f), square, turn,
        )
    }.mesh()

    /** The shadow of the sheet on the tray, deepest under its edge and gone before the things' fronts. */
    fun sheetShadow(halfX: Float): PreparedMeshData = Craft().apply {
        rings(0.014f, 0.004f, halfX, 0.050f, floatArrayOf(0f, 0.55f, 0.85f, 1.15f), floatArrayOf(0.66f, 0.52f, 0.24f, 0f), 8f)
    }.mesh()
}
