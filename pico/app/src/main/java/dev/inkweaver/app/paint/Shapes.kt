package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Curve
import dev.inkweaver.app.form.FormMesh
import dev.inkweaver.app.form.MeshBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** One solid part of an item. [line] scales its ink contour, and 0 leaves the contour out. A [clear] part shows mostly its rim. */
internal class Piece(val mesh: FormMesh, val pigment: Pigment, val brush: Brush, val line: Float, val clear: Boolean = false) {
    val triangles get() = mesh.triangleCount * if (line > 0) 2 else 1
}

/** Transparent sheets of one texture. [colors] holds sRGB r, g, b and alpha per vertex. */
internal class Sheets(val texture: PaintTexture, val positions: FloatArray, val uvs: FloatArray, val colors: FloatArray, val indices: IntArray)

/** An item at scale 1, standing on y = 0 at the origin. */
internal class ItemMesh(val pieces: List<Piece>, val sheets: List<Sheets>, val foliage: List<Foliage> = emptyList()) {
    val triangles = pieces.sumOf { it.triangles } + sheets.sumOf { it.indices.size / 3 } + foliage.sumOf { it.triangles }
}

/** Collects the parts of one item. [level] 0 is the finest, 3 the coarsest. */
internal class ItemBuilder(val level: Int) {
    private class Part(val buffer: MeshBuffer, val pigment: Pigment?, val brush: Brush, val line: Float, val clear: Boolean = false)
    private class SheetPart(val texture: PaintTexture) {
        val buffer = MeshBuffer()
        val uvs = ArrayList<Float>()
        val alpha = ArrayList<Float>()
    }

    private val parts = ArrayList<Part>()
    private val sheets = LinkedHashMap<PaintTexture, SheetPart>()
    private val leaves = ArrayList<Foliage>()

    fun <T> pick(vararg byLevel: T): T = byLevel[level.coerceAtMost(byLevel.size - 1)]

    /** Without a [pigment] the colours set on the buffer are used. */
    fun solid(pigment: Pigment? = null, dark: Float = 0f, shade: Float = 1f, line: Float = 1f, fill: MeshBuffer.() -> Unit) {
        val width = if (level == 3) 0f else line
        parts.add(Part(MeshBuffer().apply(fill), pigment, Brush(dark, shade, 1f), width))
    }

    /** Something seen through, such as a bubble. */
    fun clear(fill: MeshBuffer.() -> Unit) {
        parts.add(Part(MeshBuffer().apply(fill), null, Brush(shade = 0.4f, scenery = 1f), 0f, clear = true))
    }

    /** Petals, blades or brush lines that need no light of their own. */
    fun foliage(from: FoliageBuilder) { from.build()?.let { leaves.add(it) } }

    /** A ribbon of quads through [path] (x, y, z triples, bottom first), [width] wide along ([sx], 0, [sz]). */
    fun sheet(texture: PaintTexture, path: FloatArray, sx: Float, sz: Float, width: Float, low: FloatArray, high: FloatArray, alpha: Float = 1f) {
        val s = sheets.getOrPut(texture) { SheetPart(texture) }
        val n = path.size / 3
        val first = s.buffer.vertexCount
        for (i in 0 until n) {
            val v = i.toFloat() / (n - 1)
            s.buffer.color(Painter.mix(low[0], high[0], v), Painter.mix(low[1], high[1], v), Painter.mix(low[2], high[2], v))
            for (side in 0..1) {
                val w = (side - 0.5f) * width
                s.buffer.vertex(path[i * 3] + sx * w, path[i * 3 + 1], path[i * 3 + 2] + sz * w)
                s.uvs.add(side.toFloat()); s.uvs.add(v); s.alpha.add(alpha)
            }
            if (i > 0) {
                val a = first + i * 2
                s.buffer.triangle(a - 2, a - 1, a + 1)
                s.buffer.triangle(a - 2, a + 1, a)
            }
        }
    }

    /** Finishes the item. Anything that would cross [reach] is drawn in toward the axis. */
    fun build(reach: Float): ItemMesh {
        val solids = parts.mapNotNull { p -> p.buffer.build(dropDegenerate = true)?.let { Triple(p, it, it.positions) } }
        val soft = sheets.values.mapNotNull { s -> s.buffer.build(dropDegenerate = false)?.let { s to it } }
        var far = 0f
        for (p in solids.map { it.third } + soft.map { it.second.positions } + leaves.map { it.positions }) {
            for (i in p.indices step 3) far = max(far, hypot(p[i], p[i + 2]))
        }
        val squeeze = if (far > reach * 0.97f) reach * 0.97f / far else 1f
        fun fit(p: FloatArray) { if (squeeze < 1f) for (i in p.indices) if (i % 3 != 1) p[i] *= squeeze }
        return ItemMesh(
            solids.map { (p, mesh, points) ->
                fit(points)
                Piece(mesh, p.pigment ?: Pigment.Each(mesh.colors), p.brush, p.line, p.clear)
            },
            soft.map { (s, mesh) ->
                fit(mesh.positions)
                val c = FloatArray(mesh.vertexCount * 4) { if (it % 4 < 3) mesh.colors[it / 4 * 3 + it % 4] else s.alpha[it / 4] }
                Sheets(s.texture, mesh.positions, s.uvs.toFloatArray(), c, mesh.indices)
            },
            leaves.onEach { fit(it.positions) },
        )
    }
}

// --- shapes, all closed and facing out ---

/** Tapered tube along a smooth curve through [control]. */
internal fun MeshBuffer.tube(control: FloatArray, steps: Int, sides: Int, radius: (Float) -> Float) {
    Curve.sample(control, steps)?.let { Curve.tube(this, it, sides, radius) }
}

/** Box with hard edges, turned by [yaw] around y and tilted by [roll] around its own z axis. */
internal fun MeshBuffer.box(
    x: Float, y: Float, z: Float, hx: Float, hy: Float, hz: Float, yaw: Float = 0f, roll: Float = 0f,
) {
    val cy = cos(yaw); val sy = sin(yaw); val cr = cos(roll); val sr = sin(roll)
    fun corner(a: Int, b: Int, c: Int): Int {
        val px = a * hx; val py = b * hy; val pz = c * hz
        val rx = px * cr - py * sr; val ry = px * sr + py * cr
        return vertex(x + rx * cy + pz * sy, y + ry, z - rx * sy + pz * cy)
    }
    fun face(a: IntArray, b: IntArray, c: IntArray, d: IntArray) {
        val i = corner(a[0], a[1], a[2]); val j = corner(b[0], b[1], b[2])
        val k = corner(c[0], c[1], c[2]); val l = corner(d[0], d[1], d[2])
        triangle(i, j, k); triangle(i, k, l)
    }
    fun p(a: Int, b: Int, c: Int) = intArrayOf(a, b, c)
    face(p(-1, -1, 1), p(1, -1, 1), p(1, 1, 1), p(-1, 1, 1))
    face(p(1, -1, -1), p(-1, -1, -1), p(-1, 1, -1), p(1, 1, -1))
    face(p(1, -1, 1), p(1, -1, -1), p(1, 1, -1), p(1, 1, 1))
    face(p(-1, -1, -1), p(-1, -1, 1), p(-1, 1, 1), p(-1, 1, -1))
    face(p(-1, 1, 1), p(1, 1, 1), p(1, 1, -1), p(-1, 1, -1))
    face(p(-1, -1, -1), p(1, -1, -1), p(1, -1, 1), p(-1, -1, 1))
}

/** Upright column with capped ends. */
internal fun MeshBuffer.column(x: Float, y0: Float, y1: Float, z: Float, r0: Float, r1: Float, sides: Int, turn: Float = 0f) {
    fun ring(y: Float, r: Float): Int {
        val first = vertexCount
        for (s in 0 until sides) {
            val a = turn + 2 * PI.toFloat() * s / sides
            vertex(x + cos(a) * r, y, z - sin(a) * r)
        }
        return first
    }
    val low = ring(y0, r0); val high = ring(y1, r1)
    val floor = ring(y0, r0); val roof = ring(y1, r1)
    for (s in 0 until sides) {
        val t = (s + 1) % sides
        triangle(low + s, low + t, high + t)
        triangle(low + s, high + t, high + s)
        if (s in 1 until sides - 1) {
            triangle(roof, roof + s, roof + t)
            triangle(floor, floor + t, floor + s)
        }
    }
}

internal fun MeshBuffer.ball(
    x: Float, y: Float, z: Float, rx: Float, ry: Float, rz: Float, rings: Int, sides: Int, tint: ((Float) -> Unit)? = null,
) {
    tint?.invoke(1f)
    val top = vertex(x, y + ry, z)
    for (i in 1 until rings) {
        val a = PI.toFloat() * i / rings
        tint?.invoke(cos(a))
        for (s in 0 until sides) {
            val b = 2 * PI.toFloat() * s / sides
            vertex(x + sin(a) * cos(b) * rx, y + cos(a) * ry, z - sin(a) * sin(b) * rz)
        }
    }
    tint?.invoke(-1f)
    val bottom = vertex(x, y - ry, z)
    for (s in 0 until sides) {
        val t = (s + 1) % sides
        triangle(top, top + 1 + s, top + 1 + t)
        for (i in 1 until rings - 1) {
            val up = top + 1 + (i - 1) * sides
            triangle(up + s, up + sides + s, up + sides + t)
            triangle(up + s, up + sides + t, up + t)
        }
        triangle(bottom, bottom - sides + t, bottom - sides + s)
    }
}

/** Small round dot, for blossoms and knobs. */
internal fun MeshBuffer.dot(x: Float, y: Float, z: Float, r: Float, round: Boolean = false) =
    if (round) ball(x, y, z, r, r * 0.85f, r, 3, 6) else ball(x, y, z, r, r * 0.85f, r, 2, 5)

/**
 * Curved Song-style roof over a polygon with [corners] sweeping upturned corners.
 * Each tile flute reads as a crisp calligraphic brush line (deep ink furrow beside mineral azurite rib)
 * with course rhythm, sunlit upturned tips, warm eave trim, and deep shaded soffit beneath the eaves.
 */
internal fun MeshBuffer.roof(
    y: Float, r: Float, h: Float, corners: Int, stripes: Int, rows: Int,
    turn: Float = 0f, wide: Float = 1f, deep: Float = 1f, ridge: Float = 0f, lift: Float = 0.45f,
) {
    val sector = 2 * PI.toFloat() / corners
    val flat = cos(sector / 2)
    val count = corners * stripes
    fun cornerWeight(step: Int): Float {
        val a = step * 2 * PI.toFloat() / count
        val within = a - sector * (step / stripes) - sector / 2
        val k = flat / cos(within)
        return ((k - flat) / (1 - flat)).coerceIn(0f, 1f).pow(2.8f)
    }
    fun point(step: Int, u: Float, drop: Float): Int {
        val a = step * 2 * PI.toFloat() / count
        val within = a - sector * (step / stripes) - sector / 2
        val k = flat / cos(within)
        val corner = ((k - flat) / (1 - flat)).coerceIn(0f, 1f).pow(2.8f)
        val q = max(0.02f, u.pow(1.18f))
        val b = a + turn
        val px = cos(b) * r * q * k * wide
        val pz = -sin(b) * r * q * k * deep
        // Concave sweeping roof curve with gentle mid-eave dip and outer-third upturned flying corners.
        val x = px + sign(cos(b)) * ridge * (1 - u)
        val sag = 0.042f * (1f - corner) * u * u * h
        return vertex(x, y + h * (1 - u.pow(0.58f)) + corner * u.pow(2.85f) * h * lift - sag - drop, pz)
    }
    fun setRgbMix(aHex: Int, bHex: Int, t: Float) {
        val k = t.coerceIn(0f, 1f)
        color(
            Painter.mix(((aHex shr 16) and 255) / 255f, ((bHex shr 16) and 255) / 255f, k),
            Painter.mix(((aHex shr 8) and 255) / 255f, ((bHex shr 8) and 255) / 255f, k),
            Painter.mix((aHex and 255) / 255f, (bHex and 255) / 255f, k),
        )
    }
    fun tileBrushColor(strip: Int, step: Int, u: Float, rowIdx: Int, inkEdge: Boolean) {
        val cw = cornerWeight(step)
        val brush = (Noise.value(strip * 2.1f, u * 6.2f, corners.toFloat()) - 0.5f) * 0.24f
        val courseRipple = if (rows >= 2 && rowIdx % 2 == 1) -0.10f else 0.06f
        val eaveInk = Painter.step(0.78f, 1f, u) * 0.22f
        if (inkEdge) {
            // Crisp dark ink brush-line furrow running from ridge down to eave.
            val t = (0.14f + cw * 0.28f + brush * 0.65f + courseRipple * 0.6f - eaveInk * 0.7f).coerceIn(0f, 1f)
            setRgbMix(TILE_INK, TILE, t)
        } else {
            // Sunlit mineral azurite rib beside the ink line, lifting warmly on the flying eaves.
            val stripVar = if (strip % 2 == 0) 0.08f else -0.06f
            val t = (0.42f + cw * 0.44f + stripVar + brush + courseRipple - eaveInk - 0.10f * u).coerceIn(0f, 1f)
            setRgbMix(TILE_LIGHT, TILE_SUN, t)
        }
    }
    for (s in 0 until count) {
        val n = s + 1
        // Sawtooth brush-line flutes: every tile strip carries a dark ink furrow on one edge and a lit azurite crest on the other.
        tileBrushColor(s, s, 0f, 0, inkEdge = true); var a = point(s, 0f, 0f)
        tileBrushColor(s, n, 0f, 0, inkEdge = false); var b = point(n, 0f, 0f)
        for (i in 1..rows) {
            val u = i.toFloat() / rows
            tileBrushColor(s, s, u, i, inkEdge = true); val c = point(s, u, 0f)
            tileBrushColor(s, n, u, i, inkEdge = false); val d = point(n, u, 0f)
            triangle(a, c, d); triangle(a, d, b)
            a = c; b = d
        }
        val edge = h * 0.055f + 0.028f
        color(EAVE)
        val c = point(s, 1f, 0f); val d = point(n, 1f, 0f)
        color(EAVE_SHADE)
        val e = point(s, 1f, edge); val f = point(n, 1f, edge)
        triangle(c, e, f); triangle(c, f, d)
        // Deep shaded soffit underneath the overhanging eaves.
        color(SOFFIT)
        val g = point(s, 1f, edge); val i = point(n, 1f, edge)
        color(SOFFIT_DEEP)
        triangle(g, vertex(0f, y + h * 0.10f, 0f), i)
    }
}

/** Closed skin over [count] rings. The first and the last ring are single points. Angles run as in [ball]. */
internal fun MeshBuffer.lathe(count: Int, sides: Int, tint: (Int, Int) -> Unit, at: (Int, Float) -> FloatArray) {
    fun put(n: Int, s: Int) = at(n, 2 * PI.toFloat() * s / sides).let { tint(n, s); vertex(it[0], it[1], it[2]) }
    val top = put(0, 0)
    for (n in 1 until count - 1) for (s in 0 until sides) put(n, s)
    val bottom = put(count - 1, 0)
    for (s in 0 until sides) {
        val t = (s + 1) % sides
        triangle(top, top + 1 + s, top + 1 + t)
        for (n in 1 until count - 2) {
            val up = top + 1 + (n - 1) * sides
            triangle(up + s, up + sides + s, up + sides + t); triangle(up + s, up + sides + t, up + t)
        }
        triangle(bottom, bottom - sides + t, bottom - sides + s)
    }
}

/** A round thing turned around the axis through ([x], [z]). [profile] holds radius and height from the top down. */
internal fun MeshBuffer.turned(x: Float, z: Float, sides: Int, profile: FloatArray, tint: (Int, Int) -> Unit = { _, _ -> }) =
    lathe(profile.size / 2, sides, tint) { n, a -> floatArrayOf(x + cos(a) * profile[n * 2], profile[n * 2 + 1], z - sin(a) * profile[n * 2]) }

/** Lumps and hollows of worn stone on every vertex from [first] on. */
internal fun MeshBuffer.roughen(first: Int, fine: Float, deep: Float) {
    val p = positions.data
    for (k in first * 3 until vertexCount * 3 step 3) {
        val x = p[k] * fine; val y = p[k + 1] * fine; val z = p[k + 2] * fine
        p[k] += (Noise.value(x, y, z) - 0.5f) * deep; p[k + 1] += (Noise.value(x + 7, y, z) - 0.5f) * deep * 0.4f; p[k + 2] += (Noise.value(x, y + 7, z) - 0.5f) * deep
    }
}

private fun sign(v: Float) = if (v > 1e-4f) 1f else if (v < -1e-4f) -1f else 0f

internal const val TILE_INK = 0x152a3d
internal const val TILE = 0x2c5270
internal const val TILE_LIGHT = 0x5288a2
internal const val TILE_SUN = 0x7cb0c2
internal const val EAVE = 0xdcc07c
internal const val EAVE_SHADE = 0x6b522c
internal const val SOFFIT = 0x3b1c17
internal const val SOFFIT_DEEP = 0x1a0d0e
internal const val TIMBER = 0xc4472e
internal const val PLASTER = 0xeaddc4
internal const val STONE = 0xd2c5aa
internal const val BARK = 0x6b4531
internal const val GOLD = 0xc9973c
