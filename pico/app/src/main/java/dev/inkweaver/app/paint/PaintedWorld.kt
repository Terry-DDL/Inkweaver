package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Bounds
import dev.inkweaver.app.form.BuiltForm
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormLimits
import dev.inkweaver.app.form.FormMesh
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.InflatedDrawing
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Scatter
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Settings
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.WorldPlan
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

class PaintLimits(
    /**
     * Whole picture, counting every copy of a moving item. Only a sculpture that nearly fills this by itself
     * can exceed it, so build the form with [FORM].
     */
    val triangles: Int = 120_000,
) {
    init { require(triangles >= 20_000) }

    companion object {
        /** Pass these to the form engine, so that sculpture, contour, details and ridges leave room for the world. */
        val FORM = FormLimits(sculptureTriangles = 18_000, detailTriangles = 10_000)
    }
}

/** One mesh around its own origin, shown once at each of [items]: turn by yaw around y, scale, then move to x, y, z. */
class PaintedMover(val kind: WorldKind, val batch: PaintedBatch, val items: List<WorldItem>)

/** The finished picture. Draw transparent batches in list order. Sky and ground are not included. */
class PaintedWorld private constructor(
    val mood: Mood, val ground: Ground, val light: SkyLight, val palette: MoodPalette,
    val batches: List<PaintedBatch>, val movers: List<PaintedMover>,
    /** Null when the design named none. The water colours of an underwater world are in [palette]. */
    val setting: Setting?,
) {
    val triangles get() = batches.sumOf { it.triangles } + movers.sumOf { it.batch.triangles * it.items.size }

    /** Meshes to upload. Moving items share one mesh per kind. */
    val batchCount get() = batches.size + movers.size

    companion object {
        /** Where the viewer stands at first. */
        private val HOME = floatArrayOf(0f, 1.6f, 7f)

        /** The viewer may walk all the way round, so the world is painted for the middle of that ring. */
        private val CENTER = floatArrayOf(0f, 1.6f, 0f)

        /** The same input always gives the same picture. */
        fun of(
            built: BuiltForm, skin: Skin, seed: Long,
            limits: PaintLimits = PaintLimits(), cancel: CancelCheck = CancelCheck.NEVER,
        ): PaintedWorld {
            val solids = ArrayList<Solid>()
            built.sculpture?.let { solids.add(Solid(it.mesh, PaintTexture.SKIN, Pigment.Light, Brush(skin.dark), 1f)) }
            for (d in built.details) {
                solids.add(Solid(d.mesh, PaintTexture.GRAIN, Pigment.Each(d.mesh.colors), Brush(shade = if (d.eyes) 0.25f else 1f), 0.8f))
            }
            return assemble(solids, built.world, seed, limits, cancel)
        }

        /**
         * The person's own drawing in warm ivory with ink marks. Needs no design. A [setting] gives it a quiet world of
         * that kind, and lifts it off the seabed or the clouds. Without one it stands above a lake at dawn.
         */
        fun of(
            drawing: InflatedDrawing, seed: Long,
            limits: PaintLimits = PaintLimits(), cancel: CancelCheck = CancelCheck.NEVER, setting: Setting? = null,
        ): PaintedWorld {
            val meshes = listOfNotNull(drawing.body, drawing.marks).let { m -> Settings.lift(m, setting).let { d -> if (d == 0f) m else m.map { it.raised(d) } } }
            val body = drawing.body?.let { meshes.first() }
            val marks = drawing.marks?.let { meshes.last() }
            val solids = listOfNotNull(
                body?.let { Solid(it, PaintTexture.GRAIN, Pigment.Flat(0xe9dbc0), Brush(), 1f) },
                marks?.let { Solid(it, PaintTexture.GRAIN, Pigment.Flat(0x2a2220), Brush(0.4f), 0f) },
            )
            return assemble(solids, WorldLayout.of(quiet(setting), seed, meshes, cancel = cancel), seed, limits, cancel)
        }

        /** The world around a drawing that has no design. */
        private fun quiet(setting: Setting?): FormDesign {
            fun of(mood: Mood, ground: Ground, light: SkyLight, vararg scatter: Pair<WorldKind, Int>) = FormDesign(
                "", "", DesignKind.ABSTRACT, null, Skin(SkinPattern.NONE, 0xefe4cf, 0x2a2220, 0f), emptyList(), emptyList(),
                WorldPlan(mood, ground, Ridge.PEAKS, light, scatter.map { Scatter(it.first, it.second) }, emptyList(), setting),
            )
            return when (setting) {
                null, Setting.WATER -> of(
                    Mood.DAWN, Ground.WATER, SkyLight.SUN, WorldKind.PINE to 6, WorldKind.ROCK to 8, WorldKind.REED to 26,
                    WorldKind.LOTUS to 12, WorldKind.CRANE to 5, WorldKind.CLOUD to 7,
                )
                Setting.LAND -> of(
                    Mood.DAWN, Ground.GRASS, SkyLight.SUN, WorldKind.PINE to 7, WorldKind.PLUM to 4, WorldKind.ROCK to 9,
                    WorldKind.REED to 20, WorldKind.BUTTERFLY to 6, WorldKind.CLOUD to 7,
                )
                Setting.AIR -> of(
                    Mood.DAWN, Ground.CLOUD, SkyLight.SUN, WorldKind.CLOUD to 16, WorldKind.CRANE to 9, WorldKind.PINE to 4, WorldKind.ROCK to 4,
                )
                Setting.UNDERWATER -> of(
                    Mood.NOON, Ground.SAND, SkyLight.NONE, WorldKind.KELP to 20, WorldKind.ROCK to 9, WorldKind.CORAL to 9,
                    WorldKind.SEA_FAN to 6, WorldKind.PLATE_CORAL to 6, WorldKind.SEA_GRASS to 40, WorldKind.STARFISH to 5,
                    WorldKind.SMALL_FISH to 24, WorldKind.JELLYFISH to 3, WorldKind.BUBBLES to 6,
                )
            }
        }

        private fun FormMesh.raised(d: Float) = FormMesh(
            FloatArray(positions.size) { if (it % 3 == 1) positions[it] + d else positions[it] }, normals, colors, indices,
            Bounds(bounds.minX, bounds.minY + d, bounds.minZ, bounds.maxX, bounds.maxY + d, bounds.maxZ),
        )

        private fun assemble(solids: List<Solid>, world: WorldLayout, seed: Long, limits: PaintLimits, cancel: CancelCheck): PaintedWorld {
            cancel.check()
            val palette = MoodPalette.of(world.mood, world.setting)
            val painter = Painter(palette)
            val plan = Budget(solids, world.items, seed, limits, cancel)
            val out = Batches()

            for (s in solids) {
                cancel.check()
                val m = s.mesh
                val paint = painter.paint(m.positions, m.normals, s.pigment, HOME, brush = s.brush)
                out.of(s.texture, PaintLayer.SCULPTURE).addMetric(m.positions, m.normals, m.indices, paint)
                if (s.line > 0 && plan.contours(s)) {
                    contour(painter, out.of(PaintTexture.SOLID, PaintLayer.SCULPTURE), m.positions, m.normals, m.indices, HOME, s.line)
                }
            }
            for (p in plan.items) if (!WorldKit.moves(p.item.kind)) {
                cancel.check()
                Placer(p, painter, palette, out).add(plan.mesh(p))
            }
            val ridges = Ridges.build(world.ridge, palette, seed, plan.ridgeDetail, cancel)
            val movers = plan.items.filter { WorldKit.moves(it.item.kind) }.groupBy { it.item.kind }.map { (kind, group) ->
                cancel.check()
                val b = BatchBuffer(PaintTexture.GRAIN, PaintLayer.MIDDLE, twoSided = kind != WorldKind.LANTERN)
                for (piece in plan.mesh(group.first()).pieces) {
                    val m = piece.mesh
                    // Far enough to be out of the mist, because the same mesh serves near and far copies.
                    b.addMetric(m.positions, m.normals, m.indices, painter.paint(m.positions, m.normals, piece.pigment, HOME, brush = piece.brush))
                }
                PaintedMover(kind, b.build()!!, group.map { it.item })
            }
            return PaintedWorld(world.mood, world.ground, world.light, palette, ridges + out.build(), movers, world.setting)
        }

        /** One item on its own, standing at x = [x]. */
        internal fun item(kind: WorldKind, variant: Int, level: Int, scale: Float = 1f, x: Float = 0f, palette: MoodPalette = MoodPalette.DAWN): List<PaintedBatch> {
            val out = Batches()
            val placed = Placed(WorldItem(kind, x, 0f, 0f, 0f, scale), variant, 0f)
            Placer(placed, Painter(palette), palette, out).add(WorldKit.build(kind, variant, level))
            return out.build()
        }

        private fun contour(
            painter: Painter, out: BatchBuffer, positions: FloatArray, normals: FloatArray, indices: IntArray, viewer: FloatArray, width: Float,
        ) {
            val c = Contours.of(positions, normals, indices, viewer, width)
            out.addPlain(c.positions, null, c.indices, painter.line(c.positions, LINE, viewer))
        }

        /** Warm black, a little lighter than pure ink so that it sits in the picture. */
        private val LINE = floatArrayOf(0.10f, 0.10f, 0.11f)
    }

    private class Solid(val mesh: FormMesh, val texture: PaintTexture, val pigment: Pigment, val brush: Brush, val line: Float)

    private class Placed(val item: WorldItem, val variant: Int, val offset: Float) {
        val distance = hypot(item.x, item.z)
        /** The closest the viewer can come while walking the ring. */
        val nearest = abs(distance - RING)

        /** Lines are drawn for a distance between the closest and the farthest view of this item. */
        val line = sqrt(max(nearest, 2.5f) * (distance + RING)) / max(distance, 1f)
        var level = when {
            item.kind == WorldKind.MOUNTAIN -> 0
            // Water hides fine detail early, which leaves more for the plants beside the viewer.
            item.kind.marine -> if (nearest < 6.5f) 0 else if (nearest < 11f) 1 else 2
            nearest < 13f -> 0
            nearest < 22f -> 1
            else -> 2
        }
    }

    /** Chooses how fine each item is. Distant items lose detail first, and nothing is left out. */
    private class Budget(solids: List<Solid>, items: List<WorldItem>, seed: Long, limits: PaintLimits, cancel: CancelCheck) {
        private val meshes = HashMap<Int, ItemMesh>()
        var ridgeDetail = 1f
            private set
        private val bare = HashSet<Solid>()
        val items: List<Placed>

        init {
            val dice = Dice(seed * 7 + 3)
            this.items = items.map { Placed(it, (dice.next() * WorldKit.variants(it.kind)).toInt(), dice.range(0f, 40f)) }
                // Farthest first, which is also the order in which transparent leaves must be drawn.
                .sortedByDescending { it.distance }
            var used = solids.sumOf { it.mesh.triangleCount * if (it.line > 0) 2 else 1 } + this.items.sumOf { mesh(it).triangles }
            fun over() = used + Ridges.TRIANGLES * ridgeDetail > limits.triangles
            for (target in 1..WorldKit.COARSEST) for (p in this.items) {
                if (!over()) break
                if (p.level >= target) continue
                cancel.check()
                used -= mesh(p).triangles
                p.level = target
                used += mesh(p).triangles
            }
            if (over()) ridgeDetail = 0.5f
            // Only an oversized sculpture gets here. Details lose their contours first, then the body.
            for (s in solids.sortedBy { it.texture == PaintTexture.SKIN }) if (over() && s.line > 0) {
                used -= s.mesh.triangleCount
                bare.add(s)
            }
            // One mesh serves all moving items of a kind, so they take the coarsest level, which keeps the budget.
            for ((_, group) in this.items.filter { WorldKit.moves(it.item.kind) }.groupBy { it.item.kind }) {
                val level = group.maxOf { it.level }
                for (p in group) p.level = level
            }
        }

        fun contours(s: Solid) = s !in bare

        fun mesh(p: Placed): ItemMesh = meshes.getOrPut(p.item.kind.ordinal * 100 + p.variant * 10 + p.level) { WorldKit.build(p.item.kind, p.variant, p.level) }
    }

    /** Batches by texture and layer, in drawing order. */
    private class Batches {
        private val all = LinkedHashMap<Triple<PaintTexture, PaintLayer, Boolean>, BatchBuffer>()

        fun of(texture: PaintTexture, layer: PaintLayer, clear: Boolean = false) = all.getOrPut(Triple(texture, layer, clear)) {
            val sheet = texture == PaintTexture.NEEDLES || texture == PaintTexture.WILLOW || texture == PaintTexture.MIST
            BatchBuffer(texture, layer, sheet || clear, sheet)
        }

        /** Solid things first, then leaves and mist from the far layer to the near one. */
        fun build(): List<PaintedBatch> = all.values
            .sortedWith(compareBy({ it.transparent }, { if (it.transparent) -it.layer.ordinal else it.layer.ordinal }, { it.texture.ordinal }))
            .mapNotNull { it.build() }
    }

    /** Moves one item to its place, paints it and adds it to the batches of its layer. */
    private class Placer(val p: Placed, val painter: Painter, val palette: MoodPalette, val out: Batches) {
        private val layer = if (p.distance < NEAR && p.item.kind != WorldKind.MOUNTAIN) PaintLayer.NEAR else PaintLayer.MIDDLE
        // Mist wisps are flat, so they face the middle of the ring.
        private val yaw = if (p.item.kind == WorldKind.CLOUD) atan2(-p.item.x, -p.item.z) else p.item.yaw
        private val c = cos(yaw)
        private val s = sin(yaw)

        fun add(mesh: ItemMesh) {
            for (piece in mesh.pieces) {
                val m = piece.mesh
                val positions = place(m.positions)
                val normals = FloatArray(m.normals.size)
                for (i in normals.indices step 3) {
                    normals[i] = m.normals[i] * c + m.normals[i + 2] * s
                    normals[i + 1] = m.normals[i + 1]
                    normals[i + 2] = m.normals[i + 2] * c - m.normals[i] * s
                }
                // Shifted sideways, so that two copies of one variant are not washed alike.
                val local = FloatArray(positions.size) { m.positions[it] + if (it % 3 == 1) 0f else p.offset }
                val paint = painter.paint(positions, normals, piece.pigment, CENTER, local, piece.brush)
                if (piece.clear) rim(positions, normals, paint)
                out.of(PaintTexture.GRAIN, layer, piece.clear).addMetric(positions, normals, m.indices, paint)
                if (piece.line > 0) contour(painter, out.of(PaintTexture.SOLID, layer), positions, normals, m.indices, CENTER, piece.line * p.line)
            }
            for (sheet in mesh.sheets) {
                val positions = place(sheet.positions)
                val mist = sheet.texture == PaintTexture.MIST
                val fade = Painter.step(12f, 80f, max(p.distance, 1f)) * 0.75f
                val paper = Painter.rgb(palette.paper)
                val tone = Painter.rgb(palette.tone)
                val blank = Painter.rgb(palette.inkPaper)
                val color = FloatArray(sheet.colors.size)
                val ink = FloatArray(sheet.colors.size)
                for (i in color.indices) {
                    val k = i % 4
                    if (k == 3) { color[i] = sheet.colors[i]; ink[i] = sheet.colors[i]; continue }
                    val base = if (mist) Painter.mix(paper[k], 1f, 0.6f) else sheet.colors[i] * tone[k]
                    color[i] = Painter.linear(Painter.mix(base, paper[k], fade))
                    ink[i] = Painter.linear(Painter.mix(if (mist) Painter.mix(blank[k], 1f, 0.35f) else Painter.INK[k], blank[k], fade))
                }
                out.of(sheet.texture, layer).addPlain(positions, sheet.uvs, sheet.indices, Paint(color, ink))
            }
        }

        /** Clear in the middle, a pale line around it and a glint on top, seen from the middle of the ring. */
        private fun rim(positions: FloatArray, normals: FloatArray, paint: Paint) {
            for (i in positions.indices step 3) {
                val dx = -positions[i]; val dy = 1.6f - positions[i + 1]; val dz = -positions[i + 2]
                val front = abs(normals[i] * dx + normals[i + 1] * dy + normals[i + 2] * dz) / max(length(dx, dy, dz), 1e-6f)
                val alpha = 0.10f + 0.65f * (1 - front) * (1 - front) + 0.25f * Painter.step(0.7f, 1f, normals[i + 1])
                paint.color[i / 3 * 4 + 3] = alpha
                paint.ink[i / 3 * 4 + 3] = alpha
            }
        }

        private fun place(v: FloatArray): FloatArray {
            val out = FloatArray(v.size)
            val k = p.item.scale
            for (i in v.indices step 3) {
                out[i] = (v[i] * c + v[i + 2] * s) * k + p.item.x
                out[i + 1] = v[i + 1] * k + p.item.y
                out[i + 2] = (v[i + 2] * c - v[i] * s) * k + p.item.z
            }
            return out
        }
    }
}

private const val RING = 7f
private const val NEAR = 17f
