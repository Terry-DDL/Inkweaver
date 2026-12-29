package dev.inkweaver.app.paint

import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.FormMesh
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/** The middle of the ring that the viewer walks. */
private const val RING = 7f

/** One mesh of the sculpture and how it is painted. */
internal class Solid(
    val mesh: FormMesh,
    val texture: PaintTexture,
    val pigment: Pigment,
    val brush: Brush,
    val line: Float,
    val detail: Boolean = false,
    val eyes: Boolean = false,
    val eyeParts: List<dev.inkweaver.app.form.EyePart> = emptyList(),
    val translucency: FloatArray? = null,
    val smoothSkin: Boolean = false,
    val mouthParts: List<dev.inkweaver.app.form.MouthPart> = emptyList(),
)

internal class Placed(
    val item: WorldItem,
    val variant: Int,
    val offset: Float,
    val seed: Long = variant.toLong() * 9973L + item.kind.ordinal * 131L + 7L,
    val seedBucket: Int = variant,
) {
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

/** Shared variant and geometry seeds for layout measurements and painting. */
internal fun placedItems(items: List<WorldItem>, seed: Long): List<Placed> {
    val dice = Dice(seed * 7 + 3)
    return items.mapIndexed { idx, it ->
        val roll = (dice.next() * WorldKit.variants(it.kind)).toInt()
        // The village deals the houses of one world their members, so that no two are alike.
        val v = if (it.member >= 0) it.member % WorldKit.variants(it.kind) else roll
        val off = dice.range(0f, 40f)
        val unique = it.kind == WorldKind.MOUNTAIN || it.kind == WorldKind.REEF_ARCH || it.kind == WorldKind.SCHOLAR_ROCK
        val bucket = if (unique) idx else v
        val itemSeed = seed * 1009L + bucket * 97L + it.kind.ordinal * 31L + v
        Placed(it, v, off, itemSeed, bucket)
    }
}

/**
 * Chooses how fine each item is, so that everything stays within [limit] triangles. Distant items lose detail first,
 * the old tree last, and nothing is left out. With [snowy], items also carry snow.
 */
internal class DetailBudget(
    solids: List<Solid>,
    items: List<WorldItem>,
    private val seed: Long,
    limit: Int,
    private val snowy: Boolean,
    cancel: CancelCheck,
    contourTriangles: IntArray = IntArray(solids.size) { i -> if (solids[i].line > 0) solids[i].mesh.triangleCount else 0 },
    private val habitat: WorldHabitat = WorldHabitat.LAND,
    private val mountainMeshes: MountainMeshes = MountainMeshes(),
) {
    private val meshes = HashMap<Long, ItemMesh>()
    var ridgeDetail = 1f
        private set
    private val bare = HashSet<Solid>()
    val items: List<Placed>

    init {
        this.items = placedItems(items, seed)
            // Farthest first, which is also the order in which transparent leaves must be drawn.
            .sortedByDescending { it.distance }
        var used = solids.indices.sumOf { i -> solids[i].mesh.triangleCount + contourTriangles[i] } + this.items.sumOf(::cost)
        fun over() = used + Ridges.TRIANGLES * ridgeDetail > limit
        val order = this.items.sortedBy { it.item.kind == WorldKind.OLD_TREE }
        for (target in 1..WorldKit.COARSEST) for (p in order) {
            if (!over()) break
            if (p.level >= target) continue
            cancel.check()
            used -= cost(p)
            p.level = target
            used += cost(p)
        }
        if (over()) ridgeDetail = 0.5f
        // Only an oversized sculpture gets here. Details lose their contours first, then the body.
        for (i in solids.indices.sortedBy { solids[it].texture == PaintTexture.SKIN }) if (over() && contourTriangles[i] > 0) {
            used -= contourTriangles[i]
            bare.add(solids[i])
        }
        // One mesh serves all moving items of a kind, so they take the coarsest level, which keeps the budget.
        for ((_, group) in this.items.filter { WorldKit.moves(it.item.kind) }.groupBy { it.item.kind }) {
            val level = group.maxOf { it.level }
            for (p in group) p.level = level
        }
    }

    fun contours(s: Solid) = s !in bare

    private fun cost(p: Placed) = mesh(p).triangles * if (p.item.drawnScenery) 1 else WorldKit.copies(p.item).size

    fun mesh(p: Placed): ItemMesh = meshes.getOrPut(
        p.item.kind.ordinal * 1_000_000L + p.seedBucket * 100L + p.variant * 10L + p.level +
            if (p.item.drawnScenery) 5L else 0L,
    ) {
        val mesh = if (p.item.drawnScenery && p.item.kind == WorldKind.MOUNTAIN) mountainMeshes.mesh(p, p.level, habitat)
            else WorldKit.build(p.item.kind, p.variant, p.level, p.seed, habitat, p.item.drawnScenery, p.item.waterfall)
        if (snowy && p.level < WorldKit.COARSEST) Snow.cover(p.item.kind, mesh) else mesh
    }
}
