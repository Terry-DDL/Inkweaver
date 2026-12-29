package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The viewer may walk all the way round, so the world is painted for the middle of that ring. */
private val CENTER = floatArrayOf(0f, 1.6f, 0f)

/** Items closer than this belong to the near layer. */
private const val NEAR = 17f

/** Warm black, a little lighter than pure ink so that it sits in the picture. */
private val LINE = floatArrayOf(0.10f, 0.10f, 0.11f)

internal fun contour(
    painter: Painter, out: BatchBuffer, positions: FloatArray, normals: FloatArray, indices: IntArray, viewer: FloatArray, width: Float,
    field: dev.inkweaver.app.form.SculptField? = null, isDetail: Boolean = false,
) {
    val c = Contours.of(positions, normals, indices, viewer, width, field = field, isDetail = isDetail, light = painter.light)
    out.addPlain(c.positions, null, c.indices, painter.line(c.positions, LINE, viewer, c.lit))
}

/** Batches by texture and layer, in drawing order. */
internal class Batches {
    /** [open] shapes are opaque and seen from both sides. [sways] keeps weeds apart from what stands still. */
    private data class Key(val texture: PaintTexture, val layer: PaintLayer, val clear: Boolean, val open: Boolean, val sways: Boolean, val smoothSkin: Boolean)

    private val all = LinkedHashMap<Key, BatchBuffer>()
    private val groundLights = LinkedHashMap<PaintLayer, BatchBuffer>()

    /** Terrain light is drawn with the scenery and stays outside every item's vertex range. */
    fun groundLight(layer: PaintLayer): BatchBuffer = groundLights.getOrPut(layer) {
        BatchBuffer(PaintTexture.GRAIN, layer, transparent = true, twoSided = true)
    }

    fun of(texture: PaintTexture, layer: PaintLayer, clear: Boolean = false, open: Boolean = false, sways: Boolean = false, smoothSkin: Boolean = false) =
        all.getOrPut(Key(texture, layer, clear, open, sways, smoothSkin)) {
            val sheet = texture == PaintTexture.NEEDLES || texture == PaintTexture.WILLOW || texture == PaintTexture.MIST
            BatchBuffer(texture, layer, sheet || clear, sheet || open, sways, smoothSkin)
        }

    /** How many vertices each buffer holds now, to find later what one item added. */
    fun counts(except: BatchBuffer? = null): Map<BatchBuffer, Int> =
        all.values.filterNot { it === except }.associateWith { it.vertexCount }

    /** Solid things first, then leaves and mist from the far layer to the near one. [built] learns which batch came of which buffer. */
    fun build(built: MutableMap<BatchBuffer, PaintedBatch>? = null): List<PaintedBatch> = (all.values + groundLights.values)
        .sortedWith(compareBy({ it.transparent }, { if (it.transparent) -it.layer.ordinal else it.layer.ordinal }, { it.texture.ordinal }))
        .mapNotNull { buffer -> buffer.build()?.also { built?.put(buffer, it) } }
}

private val SAND_PEAK = Pigment.Gradient(0xe8cf9c, 0xb07f68, 0.6f)
private val SAND_LINE = Pigment.Flat(0x8a5f48)
private val DRAWN_GREEN_FOOT = 0.12f
private val GRASS_FOOT = Painter.rgb(0x76985e)
private val SNOW_FOOT = Painter.rgb(0xeef4fa)

/** Factors in linear light for something dark and near; blue stays longest, as under water. */
private val DEEP = floatArrayOf(0.16f, 0.24f, 0.32f)

/** Moves one item to its place, paints it and adds it to the batches of its layer. */
internal class Placer(
    val p: Placed,
    val painter: Painter,
    val palette: MoodPalette,
    val out: Batches,
    composed: Boolean = false,
    private val land: Land = Land.FLAT,
) {
    private val layer = if (p.distance < NEAR && p.item.kind != WorldKind.MOUNTAIN) PaintLayer.NEAR else PaintLayer.MIDDLE
    /** A drawn cloud flattened into a bank beside a peak. */
    private val bank = p.item.kind == WorldKind.CLOUD && p.item.drawnScenery && p.item.heightScale < 1f
    // A drawn cloud bank lies across the entry view. Other wisps face the middle of the ring.
    private val yaw = when {
        p.item.kind != WorldKind.CLOUD -> p.item.yaw
        bank -> 0f
        else -> atan2(-p.item.x, -p.item.z)
    }
    private val sways = !p.item.drawnScenery && WorldKit.sways(p.item.kind)
    private val sandy = (p.item.kind == WorldKind.MOUNTAIN || p.item.kind == WorldKind.ROCK) && palette.sand && composed
    private val grassMountainFoot = p.item.kind == WorldKind.MOUNTAIN && !palette.sand && palette.water == null && palette != MoodPalette.SNOW
    private val snowMountainFoot = p.item.kind == WorldKind.MOUNTAIN && palette == MoodPalette.SNOW
    private val viewer = if (p.item.drawnScenery) NearOutline.visitor else CENTER
    private val c = cos(yaw)
    private val s = sin(yaw)
    /** Extend the buried base under terraces and wide landforms when their footprint crosses a slope. */
    private val skirtFloor = when {
        land.flat || p.item.adrift -> Float.POSITIVE_INFINITY
        p.item.kind in WorldLayout.TERRACED ->
            min(WorldLayout.around(p.item, land).min(), land.lowest(p.item.x, p.item.z, WorldLayout.footing(p.item))) - 0.12f * p.item.scale
        // Drawn peaks already have their foot placed by the scenery layout, where touch samples it.
        p.item.kind == WorldKind.MOUNTAIN && !p.item.drawnScenery ->
            land.lowest(p.item.x, p.item.z, 0.5f * p.item.core) - 0.02f * p.item.scale
        else -> Float.POSITIVE_INFINITY
    }

    fun add(mesh: ItemMesh, nearOutline: ((PaintedBatch) -> Unit)? = null) {
        val paperLight = Buildings.lighting(p.item.kind, palette, p.variant, ::place)
        val warm = nearOutline?.let { NearOutline.buffer(layer, sways) }
        val paintedLines = warm != null && mesh.pieces.any { it.line > 0f && !it.clear }
        for (piece in mesh.pieces) {
            val m = piece.mesh
            val positions = place(m.positions)
            val normals = FloatArray(m.normals.size)
            for (i in normals.indices step 3) {
                val nx = (m.normals[i] * c + m.normals[i + 2] * s) / p.item.widthScale
                val ny = m.normals[i + 1] / p.item.heightScale
                val nz = (m.normals[i + 2] * c - m.normals[i] * s) / p.item.depthScale
                val length = if (p.item.drawnScenery) kotlin.math.sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f) else 1f
                normals[i] = nx / length
                normals[i + 1] = ny / length
                normals[i + 2] = nz / length
            }
            // Shifted sideways, so that two copies of one variant are not washed alike.
            val local = FloatArray(positions.size) { m.positions[it] + if (it % 3 == 1) 0f else p.offset }
            // In a composed desert the mountains are of its sand; on green meadows let the ground colour run into their foot (IW-64 PM #5).
            val pigment = when {
                sandy -> if (piece.pigment is Pigment.Gradient || piece.pigment is Pigment.Each) SAND_PEAK else SAND_LINE
                (grassMountainFoot || snowMountainFoot) && piece.pigment is Pigment.Each -> {
                    val footRgb = if (snowMountainFoot) SNOW_FOOT else GRASS_FOOT
                    val src = piece.pigment.colors
                    val blended = FloatArray(src.size)
                    for (i in src.indices step 3) {
                        val h = m.positions[i + 1]
                        // A drawn peak keeps a pale foot above the green of the ground.
                        val t = Painter.step(0.02f, if (p.item.drawnScenery) DRAWN_GREEN_FOOT else 0.28f, h)
                        val k = 1f - t
                        blended[i] = Painter.mix(src[i], footRgb[0], k * 0.85f)
                        blended[i + 1] = Painter.mix(src[i + 1], footRgb[1], k * 0.85f)
                        blended[i + 2] = Painter.mix(src[i + 2], footRgb[2], k * 0.85f)
                    }
                    Pigment.Each(blended)
                }
                else -> piece.pigment
            }
            val paint = paperLight?.paint(painter, piece, pigment, positions, normals, viewer, local)
                ?: painter.paint(positions, normals, pigment, viewer, local, piece.brush)
            if (p.item.dark) deepen(paint)
            if (piece.clear) rim(positions, normals, paint, CENTER)
            out.of(PaintTexture.GRAIN, layer, piece.clear, open = piece.open, sways = sways).addMetric(positions, normals, m.indices, paint)
            if (warm != null && !piece.clear && (piece.line > 0f || !paintedLines)) {
                val view = if (paintedLines) viewer else NearOutline.visitor
                NearOutline.add(warm, painter, positions, normals, m.indices, view, piece.line * p.line)
            }
            if (piece.line > 0) contour(painter, out.of(PaintTexture.SOLID, layer, sways = sways), positions, normals, m.indices, CENTER, piece.line * p.line)
        }
        paperLight?.ground(out, layer, land)
        if (warm != null) warm.build()?.let { nearOutline?.invoke(it) }
        val sea = palette.water != null
        val seaLight = if (sea) Painter.refractSeaLight(painter.light) else painter.light
        for (leaf in mesh.foliage) {
            val positions = place(leaf.positions)
            val (litColors, litInks) = when {
                p.item.kind == WorldKind.CAMPFIRE -> leaf.colors to leaf.inks
                sea -> Underwater.shadeFoliageByLight(leaf.colors, leaf.inks, positions, p.item.x, p.item.y, p.item.z, seaLight)
                else -> StandingBrush.shadeFoliageByLight(
                    leaf.colors, leaf.inks, positions,
                    p.item.x, p.item.y, p.item.z, painter.light, sea = false,
                )
            }
            val paint = painter.plain(litColors, litInks, air = painter.air(positions, CENTER))
            if (p.item.dark) deepen(paint)
            out.of(PaintTexture.GRAIN, layer, open = true, sways = sways).addPlain(positions, leaf.uvs(positions), leaf.indices, paint)
        }
        for (sheet in mesh.sheets) {
            val positions = place(sheet.positions)
            val mist = sheet.texture == PaintTexture.MIST
            val fade = Painter.step(12f, 80f, max(p.distance, 1f)) * 0.75f
            val paper = Painter.rgb(palette.paper)
            val tone = Painter.rgb(palette.tone)
            val blank = Painter.rgb(palette.inkPaper)
            val litSheet = if (mist) sheet.colors else StandingBrush.shadeSheetByLight(
                sheet.colors, positions, p.item.x, p.item.y, p.item.z, painter.light, sea,
            )
            val color = FloatArray(litSheet.size)
            val ink = FloatArray(litSheet.size)
            for (i in color.indices) {
                val k = i % 4
                if (k == 3) {
                    val alpha = if (bank) litSheet[i] * 0.68f else litSheet[i]
                    color[i] = alpha
                    ink[i] = alpha
                    continue
                }
                val base = if (mist) Painter.mix(paper[k], 1f, 0.6f) else litSheet[i] * tone[k]
                color[i] = Painter.linear(Painter.mix(base, paper[k], fade))
                ink[i] = Painter.linear(Painter.mix(if (mist) Painter.mix(blank[k], 1f, 0.35f) else Painter.INK[k], blank[k], fade))
            }
            out.of(sheet.texture, layer).addPlain(positions, sheet.uvs, sheet.indices, Paint(color, ink))
        }
    }

    private fun deepen(paint: Paint) {
        for (i in paint.color.indices) if (i % 4 != 3) paint.color[i] *= DEEP[i % 4]
    }

    private fun place(v: FloatArray): FloatArray {
        val out = FloatArray(v.size)
        val k = p.item.scale
        val foot = if (p.item.kind == WorldKind.MOUNTAIN) 0f else -0.01f
        for (i in v.indices step 3) {
            out[i] = (v[i] * c + v[i + 2] * s) * k * p.item.widthScale + p.item.x
            val localY = v[i + 1] * p.item.heightScale
            out[i + 1] = if (localY < foot) min(localY * k + p.item.y, skirtFloor) else localY * k + p.item.y
            out[i + 2] = (v[i + 2] * c - v[i] * s) * k * p.item.depthScale + p.item.z
        }
        return out
    }
}

/** Clear in the middle, a pale line around it and a glint on top, seen from [viewer]. */
internal fun rim(positions: FloatArray, normals: FloatArray, paint: Paint, viewer: FloatArray) {
    for (i in positions.indices step 3) {
        val dx = viewer[0] - positions[i]; val dy = viewer[1] - positions[i + 1]; val dz = viewer[2] - positions[i + 2]
        val front = abs(normals[i] * dx + normals[i + 1] * dy + normals[i + 2] * dz) / max(length(dx, dy, dz), 1e-6f)
        val alpha = 0.10f + 0.65f * (1 - front) * (1 - front) + 0.25f * Painter.step(0.7f, 1f, normals[i + 1])
        paint.color[i / 3 * 4 + 3] = alpha
        paint.ink[i / 3 * 4 + 3] = alpha
    }
}
