package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FormMesh
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Soft stains just above the ground under trees, rocks and houses, and a crisp softly-feathered projected
 * silhouette shadow of the subject (legs, torso, head, tail, antlers) cast away from [light] (IW-64 PM #3).
 */
internal object ContactShadows {
    /** Above the painted ground, which lies at -0.02 (and near-ground at -0.015). */
    private const val LIFT = 0.025f
    private const val FARTHEST = 34f
    private const val SPREAD = 3
    private const val FAINT = 0.04f
    private const val CAST_STEPS = 8
    private const val CAST_STEP_CELLS = 1.7f
    private const val PROJ_CELL = 0.07f
    private const val MAX_GRID = 128
    private val SHADOW_INK = FloatArray(3) { Painter.linear(Painter.INK[it]) }

    /** Paints a feathered patch using world XZ for both the terrain samples and the grain UVs. */
    fun addPatch(
        buffer: BatchBuffer, land: Land, at: FloatArray, indices: IntArray, rgb: FloatArray,
        inkRgb: FloatArray = SHADOW_INK, inkOpacity: Float = 0.6f, lift: Float = LIFT,
        opacity: (Int, Float, Float, Float) -> Float,
    ) {
        val size = at.size / 2
        val positions = FloatArray(size * 3)
        val color = FloatArray(size * 4)
        val ink = FloatArray(size * 4)
        for (i in 0 until size) {
            val x = at[i * 2]; val z = at[i * 2 + 1]
            val y = land.height(x, z)
            positions[i * 3] = x; positions[i * 3 + 1] = y + lift; positions[i * 3 + 2] = z
            val offset = i * 4
            rgb.copyInto(color, offset)
            inkRgb.copyInto(ink, offset)
            val alpha = if (land.onTop(x, z)) opacity(i, x, y, z) else 0f
            color[offset + 3] = alpha
            ink[offset + 3] = alpha * inkOpacity
        }
        buffer.addPlain(positions, at, indices, Paint(color, ink))
    }

    /** The world's contact shadows, split so a living subject's own shadow can follow it (IW-30C). */
    class Result(val items: PaintedBatch?, val subject: PaintedBatch?)

    /**
     * The item shadows and, separately, the subject's own shadow. When [meshes] is supplied, the subject shadow
     * is rasterized from the sculpture's actual projected outline along [light] (zero overlap darkening)
     * with a soft painterly ink-wash edge.
     */
    fun of(
        foot: Footprint, items: List<WorldItem>, ground: Ground, palette: MoodPalette, splitSubject: Boolean = false,
        /** Further subjects that never leave their place (IW-43). */
        still: Footprint? = null,
        land: Land = Land.FLAT,
        meshes: List<FormMesh> = emptyList(),
        light: FloatArray = Painter.LIGHT,
        longCast: Boolean = false,
    ): Result {
        val itemStains = Stains(ground, palette, land, longCast)
        val nearby = items.filter { hypot(it.x, it.z) < FARTHEST }
        if (longCast) castItems(itemStains, nearby, light) else for (i in nearby) spot(itemStains, i, light)
        still?.let { body(itemStains, it, light) }
        if (!splitSubject) {
            if (meshes.isNotEmpty()) projectedBody(itemStains, foot, meshes, light, longCast) else body(itemStains, foot, light)
            return Result(itemStains.buffer.build(), null)
        }
        val bodyStains = Stains(ground, palette, land, longCast)
        if (meshes.isNotEmpty()) projectedBody(bodyStains, foot, meshes, light, longCast) else body(bodyStains, foot, light)
        return Result(itemStains.buffer.build(), bodyStains.buffer.build())
    }

    /** The batch and its one deep, cool colour. Only alpha varies. */
    private class Stains(ground: Ground, palette: MoodPalette, private val land: Land, longCast: Boolean) {
        /** A long evening shadow keeps its shape to its far end. */
        val farFade = if (WorldLight.isDusk(palette)) 0.70f else 0.42f

        val buffer = BatchBuffer(PaintTexture.GRAIN, PaintLayer.NEAR, transparent = true, twoSided = true)
        private val dark = when (ground) {
            Ground.SNOW -> 0x4b6d96
            Ground.SAND -> 0x5d4228
            Ground.WATER -> 0x143840
            Ground.CLOUD -> 0x5b7294
            else -> if (longCast && WorldLight.isDusk(palette)) 0x222a5c else if (longCast) 0x244747 else 0x223824
        }.let { c -> Painter.rgb(c).let { base -> Painter.rgb(palette.tone).let { tone -> FloatArray(3) { Painter.linear(base[it] * tone[it]) } } } }

        /** [at] holds x and z per vertex. */
        fun add(at: FloatArray, alpha: FloatArray, indices: IntArray) {
            addPatch(buffer, land, at, indices, dark) { i, _, _, _ -> alpha[i] }
        }
    }

    /** Projects the silhouette along the light onto a bounded grid. */
    private fun projectedBody(out: Stains, foot: Footprint, meshes: List<FormMesh>, l: FloatArray, longCast: Boolean) {
        val sy = max(l[1], if (longCast) 0.12f else 0.68f)
        val kx = -l[0] / sy
        val kz = -l[2] / sy

        var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        for (m in meshes) {
            val p = m.positions
            for (i in p.indices step 3) {
                val y = max(p[i + 1], 0f)
                val px = p[i] + kx * y
                val pz = p[i + 2] + kz * y
                if (px < minX) minX = px; if (px > maxX) maxX = px
                if (pz < minZ) minZ = pz; if (pz > maxZ) maxZ = pz
            }
        }
        if (!minX.isFinite() || maxX <= minX || maxZ <= minZ) { body(out, foot, l); return }
        val spanRaw = max(maxX - minX, maxZ - minZ)
        val pad = (spanRaw * 0.08f).coerceIn(0.08f, 0.28f)
        minX -= pad; minZ -= pad; maxX += pad; maxZ += pad
        val span = max(maxX - minX, maxZ - minZ)
        // Adaptive grid cell follows true body size so small creatures (0.6-1.1 m) keep crisp legs and ears.
        val cell = (span / 68f).coerceIn(0.018f, PROJ_CELL).coerceAtLeast(span / (MAX_GRID - 2))
        val w = ceil((maxX - minX) / cell).toInt().coerceIn(4, MAX_GRID)
        val h = ceil((maxZ - minZ) / cell).toInt().coerceIn(4, MAX_GRID)
        val mask = FloatArray(w * h)

        fun triFill(x0: Float, z0: Float, x1: Float, z1: Float, x2: Float, z2: Float) {
            val denom = (z1 - z2) * (x0 - x2) + (x2 - x1) * (z0 - z2)
            if (kotlin.math.abs(denom) < 1e-6f) return
            val inv = 1f / denom
            val gx0 = floor((min(x0, min(x1, x2)) - minX) / cell).toInt().coerceIn(0, w - 1)
            val gx1 = ceil((max(x0, max(x1, x2)) - minX) / cell).toInt().coerceIn(0, w - 1)
            val gz0 = floor((min(z0, min(z1, z2)) - minZ) / cell).toInt().coerceIn(0, h - 1)
            val gz1 = ceil((max(z0, max(z1, z2)) - minZ) / cell).toInt().coerceIn(0, h - 1)
            for (gz in gz0..gz1) {
                val cz = minZ + (gz + 0.5f) * cell
                val row = gz * w
                for (gx in gx0..gx1) {
                    if (mask[row + gx] >= 1f) continue
                    val cx = minX + (gx + 0.5f) * cell
                    val a = ((z1 - z2) * (cx - x2) + (x2 - x1) * (cz - z2)) * inv
                    val b = ((z2 - z0) * (cx - x2) + (x0 - x2) * (cz - z2)) * inv
                    val c = 1f - a - b
                    if (a >= -0.02f && b >= -0.02f && c >= -0.02f) mask[row + gx] = 1f
                }
            }
        }

        for (m in meshes) {
            val p = m.positions; val idx = m.indices
            for (t in idx.indices step 3) {
                val i0 = idx[t] * 3; val i1 = idx[t + 1] * 3; val i2 = idx[t + 2] * 3
                val y0 = max(p[i0 + 1], 0f); val y1 = max(p[i1 + 1], 0f); val y2 = max(p[i2 + 1], 0f)
                triFill(
                    p[i0] + kx * y0, p[i0 + 2] + kz * y0,
                    p[i1] + kx * y1, p[i1 + 2] + kz * y1,
                    p[i2] + kx * y2, p[i2 + 2] + kz * y2,
                )
            }
        }
        // Soft painterly separable blur (1 pass horizontal + 1 pass vertical) keeps silhouette sharp yet brushed.
        val tmp = FloatArray(w * h)
        val soft = FloatArray(w * h)
        for (z in 0 until h) {
            val row = z * w
            for (x in 0 until w) {
                val l0 = mask[row + max(x - 1, 0)]
                val c0 = mask[row + x]
                val r0 = mask[row + min(x + 1, w - 1)]
                tmp[row + x] = l0 * 0.25f + c0 * 0.50f + r0 * 0.25f
            }
        }
        for (z in 0 until h) {
            val row = z * w
            val up = max(z - 1, 0) * w
            val dn = min(z + 1, h - 1) * w
            for (x in 0 until w) {
                soft[row + x] = tmp[up + x] * 0.25f + tmp[row + x] * 0.50f + tmp[dn + x] * 0.25f
            }
        }
        // Anchor a strong contact pool directly under each foot and compute footprint centre for distance softening.
        var footCx = 0f; var footCz = 0f
        if (foot.cells.isNotEmpty()) {
            for (fc in foot.cells) {
                footCx += (fc.column + 0.5f) * Footprint.SIZE
                footCz += (fc.row + 0.5f) * Footprint.SIZE
            }
            footCx /= foot.cells.size
            footCz /= foot.cells.size
        }
        for (fc in foot.cells) {
            val fx = (fc.column + 0.5f) * Footprint.SIZE
            val fz = (fc.row + 0.5f) * Footprint.SIZE
            val gx = floor((fx - minX) / cell).toInt()
            val gz = floor((fz - minZ) / cell).toInt()
            for (dz in -2..2) for (dx in -2..2) {
                val nx = gx + dx; val nz = gz + dz
                if (nx in 0 until w && nz in 0 until h) {
                    val add = 0.94f * exp(-(dx * dx + dz * dz) / 1.8f) * fc.closeness
                    soft[nz * w + nx] = if (longCast) max(soft[nz * w + nx], add) else min(1.35f, soft[nz * w + nx] + add)
                }
            }
        }
        // Dark and narrow right under the feet, soft further out, fading to zero at the grid edge.
        val slot = IntArray(soft.size) { -1 }
        val at = ArrayList<Float>(); val alpha = ArrayList<Float>(); val indices = ArrayList<Int>()
        fun corner(v: Int): Int {
            if (slot[v] < 0) {
                slot[v] = alpha.size
                val gx = v % w; val gz = v / w
                val px = minX + (gx + 0.5f) * cell
                val pz = minZ + (gz + 0.5f) * cell
                val dist = if (foot.cells.isEmpty()) 0f else hypot(px - footCx, pz - footCz)
                val distFade = if (longCast) {
                    val t = (dist / spanRaw).coerceIn(0f, 1f)
                    Painter.mix(1f, out.farFade, t)
                } else exp(-dist * 0.42f).coerceIn(0.22f, 1.0f)
                val edge = min(min(gx, w - 1 - gx), min(gz, h - 1 - gz))
                val borderFade = (edge / 2f).coerceIn(0f, 1f)
                at.add(px); at.add(pz)
                val opacity = if (longCast) Painter.mix(
                    Painter.step(0.04f, 0.96f, soft[v]), soft[v], (dist / spanRaw).coerceIn(0f, 1f),
                ) else soft[v]
                alpha.add((opacity * 0.80f * distFade * borderFade).coerceIn(0f, 0.84f))
            }
            return slot[v]
        }
        for (r in 0 until h - 1) for (c in 0 until w - 1) {
            val a = r * w + c; val b = a + 1; val e = a + w; val f = e + 1
            if (max(max(soft[a], soft[b]), max(soft[e], soft[f])) < FAINT) continue
            for (v in intArrayOf(a, e, b, b, e, f)) indices.add(corner(v))
        }
        if (indices.isEmpty()) { body(out, foot, l); return }
        out.add(at.toFloatArray(), alpha.toFloatArray(), indices.toIntArray())
    }

    /** Darkest at the feet, with a long soft projected shadow cast away from [light]. */
    private fun body(out: Stains, foot: Footprint, light: FloatArray) {
        if (foot.cells.isEmpty()) return
        val (sx, sz) = Painter.shadowDir(light)
        val castPad = (CAST_STEPS * CAST_STEP_CELLS).toInt() + 2
        val left = foot.cells.minOf { it.column } - SPREAD - castPad
        val near = foot.cells.minOf { it.row } - SPREAD - castPad
        val wide = foot.cells.maxOf { it.column } + SPREAD + castPad + 2 - left
        val deep = foot.cells.maxOf { it.row } + SPREAD + castPad + 2 - near
        val soft = FloatArray(wide * deep)
        for (c in foot.cells) {
            // Grounded contact pool right under the feet.
            for (i in -SPREAD..SPREAD) for (j in -SPREAD..SPREAD) {
                val col = c.column + i - left
                val row = c.row + j - near
                if (col in 0 until wide && row in 0 until deep) {
                    soft[row * wide + col] += exp(-(i * i + j * j) / 5.5f) * c.closeness
                }
            }
            // Long soft cast shadow sweeping away from the sun across the ground.
            for (step in 1..CAST_STEPS) {
                val offC = (sx * step * CAST_STEP_CELLS).toInt()
                val offR = (sz * step * CAST_STEP_CELLS).toInt()
                val fall = 0.85f * exp(-step * 0.24f) * c.closeness
                for (i in -2..2) for (j in -2..2) {
                    val col = c.column + offC + i - left
                    val row = c.row + offR + j - near
                    if (col in 0 until wide && row in 0 until deep) {
                        soft[row * wide + col] += exp(-(i * i + j * j) / 4.2f) * fall
                    }
                }
            }
        }
        val slot = IntArray(soft.size) { -1 }
        val at = ArrayList<Float>(); val alpha = ArrayList<Float>(); val indices = ArrayList<Int>()
        fun corner(v: Int): Int {
            if (slot[v] < 0) {
                slot[v] = alpha.size
                at.add((v % wide + left + 0.5f) * Footprint.SIZE); at.add((v / wide + near + 0.5f) * Footprint.SIZE)
                alpha.add(0.68f * (1 - exp(-max(soft[v] - FAINT, 0f) * 0.95f)))
            }
            return slot[v]
        }
        for (r in 0 until deep - 1) for (c in 0 until wide - 1) {
            val a = r * wide + c; val b = a + 1; val e = a + wide; val f = e + 1
            if (max(max(soft[a], soft[b]), max(soft[e], soft[f])) < FAINT) continue
            for (v in intArrayOf(a, e, b, b, e, f)) indices.add(corner(v))
        }
        out.add(at.toFloatArray(), alpha.toFloatArray(), indices.toIntArray())
    }

    /** One ground mesh for fixed casters, taking the maximum opacity at every shared sample. */
    private fun castItems(out: Stains, items: List<WorldItem>, light: FloatArray) {
        val (sx, sz) = Painter.shadowDir(light)
        val slope = hypot(light[0], light[2]) / max(light[1], 0.12f)
        // Ink and colour both draw during bloom. Bound the union mesh before it enters the world budget.
        val maxCells = 4_000
        fun raster(cell: Float): HashMap<Pair<Int, Int>, Float> {
            val samples = HashMap<Pair<Int, Int>, Float>()
            for (item in items) {
                val r = radius(item.kind) * item.scale
                if (r <= 0f) continue
                val (bx, bz) = OldTree.foot(item)
                val length = item.kind.height * item.scale * slope
                val endX = bx + sx * length
                val endZ = bz + sz * length
                val pad = r * 1.25f
                for (iz in floor((min(bz, endZ) - pad) / cell).toInt()..ceil((max(bz, endZ) + pad) / cell).toInt()) {
                    val dz = iz * cell - bz
                    for (ix in floor((min(bx, endX) - pad) / cell).toInt()..ceil((max(bx, endX) + pad) / cell).toInt()) {
                        val dx = ix * cell - bx
                        val along = dx * sx + dz * sz
                        val t = (along / max(length, cell)).coerceIn(0f, 1f)
                        val across = dx * sz - dz * sx
                        val d = hypot(across, along - along.coerceIn(0f, length)) / r
                        val opacity = Painter.mix(0.63f, 0.22f, t) * (1f - Painter.step(Painter.mix(0.69f, 0.14f, t), 1.2f, d))
                        if (opacity > FAINT) {
                            val key = ix to iz
                            samples[key] = max(samples[key] ?: 0f, opacity)
                        }
                    }
                }
            }
            return samples
        }
        var cell = 0.36f
        var samples: HashMap<Pair<Int, Int>, Float>
        val cells = HashSet<Pair<Int, Int>>()
        while (true) {
            samples = raster(cell)
            cells.clear()
            for ((x, z) in samples.keys) {
                cells.add(x to z); cells.add(x - 1 to z); cells.add(x to z - 1); cells.add(x - 1 to z - 1)
            }
            if (cells.size <= maxCells) break
            // Coarsen by the square root of the excess area, allowing for cells around the edges.
            cell *= max(1.15f, kotlin.math.sqrt(cells.size.toFloat() / maxCells))
        }
        val slots = HashMap<Pair<Int, Int>, Int>()
        val at = ArrayList<Float>()
        val alpha = ArrayList<Float>()
        fun vertex(x: Int, z: Int): Int = slots.getOrPut(x to z) {
            at.add(x * cell); at.add(z * cell)
            alpha.add(samples[x to z] ?: 0f)
            alpha.lastIndex
        }
        val indices = ArrayList<Int>()
        for ((x, z) in cells) {
            val a = vertex(x, z); val b = vertex(x + 1, z)
            val c = vertex(x, z + 1); val d = vertex(x + 1, z + 1)
            indices.addAll(listOf(a, c, b, b, c, d))
        }
        if (indices.isNotEmpty()) out.add(at.toFloatArray(), alpha.toFloatArray(), indices.toIntArray())
    }

    private const val SIDES = 12
    private val RINGS = floatArrayOf(0.38f, 0.72f, 1f)
    private val FADE = floatArrayOf(0.50f, 0.22f, 0f)

    /** How far the stain of a kind reaches at scale 1, or 0 for things that cast none. */
    private fun radius(kind: WorldKind) = when (kind) {
        WorldKind.ROCK -> 1.75f
        WorldKind.OLD_TREE -> 2.3f
        WorldKind.PINE, WorldKind.WILLOW, WorldKind.PLUM -> 1.15f
        WorldKind.POPLAR -> 1.5f
        WorldKind.BAMBOO -> 1.4f
        WorldKind.PAVILION, WorldKind.HOUSE, WorldKind.PAGODA, WorldKind.BEACON, WorldKind.GROTTO, WorldKind.CAMEL, WorldKind.CART -> kind.core * 1.15f
        WorldKind.HUT, WorldKind.SCHOLAR_ROCK, WorldKind.STONE_LANTERN, WorldKind.WOODPILE, WorldKind.LOW_TABLE, WorldKind.JAR,
        WorldKind.CUSHION, WorldKind.PEONY, WorldKind.AZALEA, WorldKind.FERN, WorldKind.BERRY_SHRUB,
        WorldKind.TAMARISK, WorldKind.BUNDLE, WorldKind.CAMPFIRE -> kind.core * 1.5f
        else -> 0f
    }

    private fun spot(out: Stains, item: WorldItem, light: FloatArray) {
        val r = radius(item.kind) * item.scale
        if (r == 0f) return
        val (sx, sz) = Painter.shadowDir(light)
        val tall = when (item.kind) {
            WorldKind.OLD_TREE, WorldKind.PINE, WorldKind.WILLOW, WorldKind.PLUM, WorldKind.POPLAR,
            WorldKind.BAMBOO, WorldKind.PAGODA, WorldKind.BEACON, WorldKind.SCHOLAR_ROCK -> 2.35f
            WorldKind.PAVILION, WorldKind.HOUSE, WorldKind.GROTTO, WorldKind.HUT, WorldKind.CAMEL -> 1.95f
            else -> 1.55f
        }
        val acrossX = -sz
        val acrossZ = sx
        val (bx, bz) = OldTree.foot(item)
        // Offset the pool slightly away from the sun so the base stays anchored and the tail sweeps forward-left.
        val cx = bx + sx * r * (tall - 1f) * 0.45f
        val cz = bz + sz * r * (tall - 1f) * 0.45f
        val at = FloatArray((1 + SIDES * RINGS.size) * 2)
        val alpha = FloatArray(at.size / 2) { if (it == 0) 0.62f else FADE[(it - 1) / SIDES] }
        val indices = ArrayList<Int>()
        at[0] = cx; at[1] = cz
        for (ring in RINGS.indices) for (s in 0 until SIDES) {
            val a = 2 * PI.toFloat() * s / SIDES
            val wobble = 1f + 0.08f * sin(a * 3 + item.yaw)
            val along = cos(a) * r * RINGS[ring] * tall * wobble
            val wide = sin(a) * r * RINGS[ring] * 0.85f * wobble
            val v = 1 + ring * SIDES + s
            at[v * 2] = cx + sx * along + acrossX * wide
            at[v * 2 + 1] = cz + sz * along + acrossZ * wide
            val t = (s + 1) % SIDES
            if (ring == 0) indices.addAll(listOf(0, 1 + t, 1 + s))
            else (v - s).let { o -> val i = o - SIDES; indices.addAll(listOf(i + s, o + t, o + s, i + s, i + t, o + t)) }
        }
        out.add(at, alpha, indices.toIntArray())
    }
}
