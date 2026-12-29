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

/**
 * One solid part of an item. [line] scales its ink contour, and 0 leaves the contour out.
 * A [clear] part shows mostly its rim. An [open] part is two-sided and lit.
 * [litPaper] marks paper that transmits light from an internal lamp.
 */
internal class Piece(
    val mesh: FormMesh,
    val pigment: Pigment,
    val brush: Brush,
    val line: Float,
    val clear: Boolean = false,
    val open: Boolean = false,
    val litPaper: Boolean = false,
) {
    val triangles get() = mesh.triangleCount * if (line > 0) 2 else 1
}

/** Transparent sheets of one texture. [colors] holds sRGB r, g, b and alpha per vertex. */
internal class Sheets(val texture: PaintTexture, val positions: FloatArray, val uvs: FloatArray, val colors: FloatArray, val indices: IntArray)

/** An item at scale 1, standing on y = 0 at the origin. */
internal class ItemMesh(val pieces: List<Piece>, val sheets: List<Sheets>, val foliage: List<Foliage> = emptyList()) {
    val triangles = pieces.sumOf { it.triangles } + sheets.sumOf { it.indices.size / 3 } + foliage.sumOf { it.triangles }
}

/** Growth may stand this much above the height of its kind, as a factor. */
internal const val MOST_GROWTH = 1.25f

/** Collects the parts of one item. [level] 0 is the finest, 3 the coarsest. */
internal class ItemBuilder(val level: Int) {
    private class Part(
        val buffer: MeshBuffer,
        val pigment: Pigment?,
        val brush: Brush,
        val line: Float,
        val clear: Boolean = false,
        val open: Boolean = false,
        val litPaper: Boolean = false,
    )
    private class SheetPart(val texture: PaintTexture) {
        val buffer = MeshBuffer()
        val uvs = ArrayList<Float>()
        val alpha = ArrayList<Float>()
    }

    private val parts = ArrayList<Part>()
    private val sheets = LinkedHashMap<PaintTexture, SheetPart>()
    private val leaves = ArrayList<Foliage>()

    private val grownParts = HashSet<Int>()
    private val grownLeaves = HashSet<Int>()

    /** What [fill] adds grows on the thing. It never makes the thing much taller than the layout knows it to be. */
    fun growth(fill: () -> Unit) {
        val part = parts.size
        val leaf = leaves.size
        fill()
        grownParts.addAll(part until parts.size)
        grownLeaves.addAll(leaf until leaves.size)
    }

    /**
     * Draws the growth down so that its top is no higher than the bare thing, or [MOST_GROWTH] times [height] where the
     * bare thing is lower than that. What is well below that stays as it is.
     */
    private fun trim(height: Float, solids: List<Pair<Int, FloatArray>>) {
        if (height <= 0f) return
        var bare = 0f
        var top = 0f
        fun look(p: FloatArray, grown: Boolean) {
            for (i in 1 until p.size step 3) if (grown) top = max(top, p[i]) else bare = max(bare, p[i])
        }
        for ((n, p) in solids) look(p, n in grownParts)
        leaves.forEachIndexed { n, l -> look(l.positions, n in grownLeaves) }
        val most = max(bare, height * MOST_GROWTH)
        if (top <= most) return
        val knee = most * 0.75f
        fun draw(p: FloatArray) {
            for (i in 1 until p.size step 3) if (p[i] > knee) p[i] = knee + (p[i] - knee) * (most - knee) / (top - knee)
        }
        for ((n, p) in solids) if (n in grownParts) draw(p)
        for (n in grownLeaves) draw(leaves[n].positions)
    }

    fun <T> pick(vararg byLevel: T): T = byLevel[level.coerceAtMost(byLevel.size - 1)]

    /** Without a [pigment] the colours set on the buffer are used. */
    fun solid(
        pigment: Pigment? = null, dark: Float = 0f, shade: Float = 1f, line: Float = 1f,
        litPaper: Boolean = false, fill: MeshBuffer.() -> Unit,
    ) {
        val width = if (level == 3) 0f else line
        parts.add(Part(MeshBuffer().apply(fill), pigment, Brush(dark, shade, 1f), width, litPaper = litPaper))
    }

    /** Something seen through, such as a bubble. */
    fun clear(fill: MeshBuffer.() -> Unit) {
        parts.add(Part(MeshBuffer().apply(fill), null, Brush(shade = 0.4f, scenery = 1f), 0f, clear = true))
    }

    /** Thin two-sided cloth, banner or feather blade lit by the world's sun direction (`PlacePlan`). */
    fun openSolid(pigment: Pigment? = null, dark: Float = 0f, shade: Float = 1f, fill: MeshBuffer.() -> Unit) {
        parts.add(Part(MeshBuffer().apply(fill), pigment, Brush(dark, shade, 1f), 0f, open = true))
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

    /**
     * Finishes the item. Anything that would cross [reach] is drawn in toward the axis, and growth that would stand far
     * above [height] is drawn down.
     */
    fun build(reach: Float, height: Float = 0f): ItemMesh {
        val built = parts.mapIndexedNotNull { n, p -> p.buffer.build(dropDegenerate = true)?.let { n to Triple(p, it, it.positions) } }
        trim(height, built.map { (n, t) -> n to t.third })
        val solids = built.map { it.second }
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
                Piece(mesh, p.pigment ?: Pigment.Each(mesh.colors), p.brush, p.line, p.clear, p.open, p.litPaper)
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

/**
 * Closed organic body lofted along local +z to -z with asymmetric dorsal ([ryUp]) and ventral ([ryDown]) radii.
 * Each row of [stations] is `(cx, cy, cz, rx, ryUp, ryDown)`; first and last stations collapse to nose and tail poles.
 */
internal fun MeshBuffer.loftAlongZ(
    stations: Array<FloatArray>,
    sides: Int,
    tint: (station: Int, up: Float, side: Float) -> Unit,
) {
    lathe(
        stations.size,
        sides,
        { n, s ->
            val a = 2 * PI.toFloat() * s / sides
            tint(n, sin(a), cos(a))
        },
    ) { n, a ->
        val st = stations[n]
        val sa = sin(a); val ca = cos(a)
        val ry = if (sa >= 0f) st[4] else st[5]
        floatArrayOf(st[0] + ca * st[3], st[1] + sa * ry, st[2])
    }
}

/**
 * Closed organic body lofted along local +x to -x (e.g. quadrupeds facing +x) with asymmetric dorsal/ventral radii.
 * Each row of [stations] is `(cx, cy, cz, rz, ryUp, ryDown)`; first and last stations collapse to front and rear poles.
 */
internal fun MeshBuffer.loftAlongX(
    stations: Array<FloatArray>,
    sides: Int,
    tint: (station: Int, up: Float, side: Float) -> Unit,
) {
    lathe(
        stations.size,
        sides,
        { n, s ->
            val a = 2 * PI.toFloat() * s / sides
            tint(n, cos(a), sin(a))
        },
    ) { n, a ->
        val st = stations[n]
        val ca = cos(a); val sa = sin(a)
        val ry = if (ca >= 0f) st[4] else st[5]
        floatArrayOf(st[0], st[1] + ca * ry, st[2] + sa * st[3])
    }
}

/** Closed tapered 3-sided spindle between two 3D points: minimal 6-triangle slender body or leg with positive volume. */
internal fun MeshBuffer.spindle(
    x0: Float, y0: Float, z0: Float,
    x1: Float, y1: Float, z1: Float,
    r: Float,
    midFrac: Float = 0.45f,
    sides: Int = 3,
) {
    val dx = x1 - x0; val dy = y1 - y0; val dz = z1 - z0
    val len = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-5f)
    val tx = dx / len; val ty = dy / len; val tz = dz / len
    var ux = if (kotlin.math.abs(ty) < 0.9f) 0f else 1f
    var uy = if (kotlin.math.abs(ty) < 0.9f) 1f else 0f
    var uz = 0f
    val dot = ux * tx + uy * ty + uz * tz
    ux -= tx * dot; uy -= ty * dot; uz -= tz * dot
    val ul = kotlin.math.sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(1e-5f)
    ux /= ul; uy /= ul; uz /= ul
    val vx = ty * uz - tz * uy; val vy = tz * ux - tx * uz; val vz = tx * uy - ty * ux
    val mx = x0 + dx * midFrac; val my = y0 + dy * midFrac; val mz = z0 + dz * midFrac
    val p0 = vertex(x0, y0, z0)
    val ring = vertexCount
    for (s in 0 until sides) {
        val a = 2 * PI.toFloat() * s / sides
        val c = cos(a) * r; val d = sin(a) * r
        vertex(mx + ux * c + vx * d, my + uy * c + vy * d, mz + uz * c + vz * d)
    }
    val p1 = vertex(x1, y1, z1)
    for (s in 0 until sides) {
        val t = (s + 1) % sides
        triangle(p0, ring + t, ring + s)
        triangle(p1, ring + s, ring + t)
    }
}

/**
 * Cambered, arch-bending wing or feather blade for [side] (`+1` right, `-1` left).
 * Span stations supply outward [x], arch height [y], leading edge [front], trailing edge [back],
 * and mid-chord [camber] lift. When [midTint] is provided, emits a 3-row curved airfoil; otherwise 2 rows.
 * Winding keeps normals pointing upward (`+y`) on both sides so `PlacePlan` sun light models the curved arch.
 */
internal fun MeshBuffer.curvedWing(
    side: Float,
    x: FloatArray,
    y: FloatArray,
    front: FloatArray,
    back: FloatArray,
    camber: FloatArray,
    frontTint: IntArray,
    backTint: IntArray,
    midTint: IntArray? = null,
    midRatio: Float = 0.42f,
    midDarkTint: IntArray? = null,
) {
    val count = x.size
    fun row(zOf: (Int) -> Float, dyOf: (Int) -> Float, tints: IntArray): Int {
        val first = vertexCount
        for (i in 0 until count) {
            color(tints[i.coerceAtMost(tints.size - 1)])
            vertex(x[i] * side, y[i] + dyOf(i), zOf(i))
        }
        return first
    }
    fun strip(a: Int, b: Int) {
        for (i in 0 until count - 1) {
            if (side > 0f) {
                triangle(a + i, a + i + 1, b + i + 1)
                triangle(a + i, b + i + 1, b + i)
            } else {
                triangle(a + i, b + i + 1, a + i + 1)
                triangle(a + i, b + i, b + i + 1)
            }
        }
    }
    if (midTint != null) {
        val rFront = row({ front[it] }, { 0f }, frontTint)
        val rMidTop = row({ front[it] + (back[it] - front[it]) * midRatio }, { camber[it] }, midTint)
        strip(rFront, rMidTop)
        val rMidBack = if (midDarkTint != null) {
            row({ front[it] + (back[it] - front[it]) * midRatio }, { camber[it] }, midDarkTint)
        } else rMidTop
        val rBack = row({ back[it] }, { 0f }, backTint)
        strip(rMidBack, rBack)
    } else {
        val rFront = row({ front[it] }, { camber[it] * 0.5f }, frontTint)
        val rBack = row({ back[it] }, { -camber[it] * 0.25f }, backTint)
        strip(rFront, rBack)
    }
}

/**
 * Smooth S-curved fluttering cloth or pennant strip along [rows] stations with optional forked swallowtail tip.
 * Built in a lit [ItemBuilder.openSolid] piece so `PlacePlan` sun direction naturally lights sunlit folds and troughs.
 */
internal fun MeshBuffer.ribbon(
    rows: Int,
    across: FloatArray,
    forkDepth: Float = 0f,
    point: (t: Float, u: Float) -> FloatArray,
    tint: (t: Float, col: Int) -> Int,
) {
    val cols = across.size
    val grid = Array(rows + 1) { IntArray(cols) }
    for (n in 0..rows) {
        val t = n.toFloat() / rows
        for (k in 0 until cols) {
            color(tint(t, k))
            val p = point(t, across[k])
            grid[n][k] = vertex(p[0], p[1], p[2])
        }
    }
    for (n in 0 until rows) {
        for (k in 0 until cols - 1) {
            triangle(grid[n][k], grid[n][k + 1], grid[n + 1][k + 1])
            triangle(grid[n][k], grid[n + 1][k + 1], grid[n + 1][k])
        }
    }
    if (forkDepth > 0f && cols >= 3) {
        val mid = cols / 2
        val tEnd = 1f + forkDepth
        color(tint(1f, 0))
        val tipL = point(tEnd, across[0] * 0.78f).let { vertex(it[0], it[1], it[2]) }
        color(tint(1f, cols - 1))
        val tipR = point(tEnd, across[cols - 1] * 0.78f).let { vertex(it[0], it[1], it[2]) }
        for (k in 0 until mid) triangle(grid[rows][k], grid[rows][k + 1], tipL)
        for (k in mid until cols - 1) triangle(grid[rows][k], grid[rows][k + 1], tipR)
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
