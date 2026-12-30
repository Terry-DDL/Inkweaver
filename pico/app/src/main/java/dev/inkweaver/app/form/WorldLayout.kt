package dev.inkweaver.app.form

import dev.inkweaver.app.paint.HouseCraft
import dev.inkweaver.app.paint.MountainMeshes
import dev.inkweaver.app.paint.PlacePlan
import dev.inkweaver.app.paint.SkyPanorama
import dev.inkweaver.app.paint.SkyPlan
import dev.inkweaver.app.paint.WorldKit
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** One thing in the world, in metres. [yaw] is radians around y. Cranes, butterflies and fish circle the y axis. */
data class WorldItem(
    val kind: WorldKind,
    val x: Float, val y: Float, val z: Float,
    val yaw: Float,
    val scale: Float,
    /** Items with the same number above 0 belong to one set piece and may touch or stand on each other. */
    val piece: Int = 0,
    /** Painted deep and dark, to stand in front of everything else (IW-53). */
    val dark: Boolean = false,
    /** The order in which this visitor-side answer introduces itself. Unset for its support and for scenery. */
    val nearAnswer: Int? = null,
    /** A still, named placement in the drawing when there is no sculpture. */
    val drawnScenery: Boolean = false,
    val widthScale: Float = 1f,
    val depthScale: Float = 1f,
    val heightScale: Float = 1f,
    val waterfall: Boolean = false,
    /** A drawn thing too large for a summit: it stands beyond the rim, its foot down in the sea of cloud. */
    val adrift: Boolean = false,
    /** Which member of its family a house is; -1 where chance decides. */
    val member: Int = -1,
) {
    val reach: Float get() = kind.reach * scale * max(widthScale, depthScale)
    val core: Float get() = kind.core * scale * max(widthScale, depthScale)
}

/** A trodden path. [points] holds x and z in metres, about 0.35 m apart, from the subject outward. */
class WorldPath(val points: FloatArray, val width: Float)

/** Where everything around the sculpture goes. Data only; the world kit supplies the meshes. */
class WorldLayout private constructor(
    val mood: Mood, val ground: Ground, val ridge: Ridge, val light: SkyLight,
    val items: List<WorldItem>,
    /** Requested items left out because no free place was found. */
    val dropped: Int,
    /** Horizontal distance from the centre that no point of the sculpture or its details exceeds. */
    val sculptureReach: Float,
    val setting: Setting?,
    /** Paths that lead to set pieces. They may cross the viewer's ring, because they are flat. */
    val paths: List<WorldPath>,
    /** So many of the first [items] come from the design, with the old tree. The rest fills the space between them. */
    val planned: Int,
    /** The spatial composition used to build this layout (IW-46/IW-54), or null for direct/landscape placement. */
    val composition: Composition? = null,
    /** How the ground rises and falls. Level unless the world is composed (IW-53). */
    val land: Land = Land.FLAT,
    /** Where the weight and the light of this place are. Made once, here, for everything that needs it (IW-88). */
    internal val plan: PlacePlan,
    mountainMeshes: MountainMeshes? = null,
) {
    private val measuredMountains = AtomicReference(mountainMeshes)

    /** Hand off the measured meshes so the finished layout need not retain them. */
    internal fun takeMountainMeshes(): MountainMeshes = measuredMountains.getAndSet(null) ?: MountainMeshes()

    companion object {
        /** The viewer walks between these radii. No item reaches into the ring. */
        const val RING_INNER = 5.5f
        const val RING_OUTER = 8.5f

        /** Viewer stands at (0, 1.6, 7.0) in world-local metres facing -z; the near school passes 1.5-3 m ahead (IW-37). */
        const val NEAR_SCHOOL_Z = 4.45f

        /** Unique yaw grouping marker so the near school is always split into its own touchable school target (IW-37). */
        const val NEAR_SCHOOL_YAW = 0.137f

        internal const val VIEWER_Z = 7f
        private const val TRIES = 24
        private const val GROVES = 9
        private const val INNER = 5

        /** Above the clouds a thing taller than a person twice over, or wider than this about its foot, is large. */
        private const val TALL = 3.3f
        private const val WIDE = 1.2f
        /** How deep a large thing's foot lies under the meadow, as a share of its height and within bounds. */
        private const val SUNK_SHARE = 0.2f
        private const val SUNK_LEAST = 0.8f
        private const val SUNK_MOST = 4f
        /** The size of one bank of cloud at a foot, how wide such a bank is, and how far round the foot they go to each side. */
        private const val BANK_LEAST = 0.3f
        private const val BANK_MOST = 0.9f
        private const val BANK_WIDE = 6f
        private const val BANK_ROUND = 1.9f
        /** The widest bearing from straight ahead, and the farthest, at which a large thing is set. */
        private const val AHEAD = 0.87f
        /** Degrees that a house is turned from the person, so that a gable or a side wall is seen. */
        internal const val TURN_LEAST = 15f
        internal const val TURN_MOST = 50f
        private const val VILLAGE_NEAR = 11f
        /** Metres from the person where the second house and all further ones stand; none farther. */
        private val VILLAGE_MIDDLE = 14f..17f
        private val VILLAGE_BACK = 20f..24f
        /** As near as the walking ring lets a house stand in the first view. */
        private const val VILLAGE_RING = 19f
        /** Degrees by which a house that the person drew may be turned: its place is never changed. */
        internal const val TURN_DRAWN = 15f
        /** The widest bearing at which a house of the village is set, so that all are in the first view. */
        internal const val VILLAGE_VIEW = 0.65f
        /** Where there is no room in [VILLAGE_VIEW], a house still in the first view. */
        private const val VILLAGE_EDGE = 0.74f
        /** The size of a house that has no room in the first view as it was asked. */
        private const val VILLAGE_SMALL = 0.65f
        /** Radians between two houses as the person sees them. */
        private const val APART = 0.14f
        /** Metres by which the third of three houses has to stand off the line of the other two. */
        internal const val ROW = 2f

        /** Whether [item] would make a row of three with two of [others]. */
        internal fun inRow(item: WorldItem, others: List<WorldItem>): Boolean = others.indices.any { i ->
            (i + 1 until others.size).any { j -> rowOf(item, others[i], others[j]) }
        }

        internal fun rowOf(a: WorldItem, b: WorldItem, c: WorldItem): Boolean {
            val twice = abs((b.x - a.x) * (c.z - a.z) - (b.z - a.z) * (c.x - a.x))
            val longest = max(hypot(b.x - a.x, b.z - a.z), max(hypot(c.x - a.x, c.z - a.z), hypot(c.x - b.x, c.z - b.z)))
            return twice < ROW * longest
        }
        private const val FARTHEST = 60f
        /** Metres of meadow left free between the person and a small thing. */
        private const val MEADOW_NEAR = 1f
        private const val TURNS = 36

        /** Degrees from the first line of sight, left first because the sun stands on the right. */
        private val TREE_ANGLES = intArrayOf(-33, -36, -39, -43, -47, -30, 40, 44, 48, 36, -54, 54, -62, 62, -75, 75, -95, 95)
        private const val TREE_SCALE = 1.3f
        private const val TREE_HALF_ANGLE = 0.24f

        /**
         * The same input always gives the same layout. Pass the built sculpture and details as [meshes]:
         * blending and coarse grids push them past the outline of the design, which is all that is known without them.
         */
        fun of(
            design: FormDesign,
            seed: Long,
            meshes: List<FormMesh> = emptyList(),
            limits: FormLimits = FormLimits(),
            cancel: CancelCheck = CancelCheck.NEVER,
            /** x, z, radius of the further subjects, which also have to stay clear. */
            others: List<FloatArray> = emptyList(),
            /** Optional explicit composition override; otherwise uses `design.world.space`, or seed choice except for landscapes. */
            composition: Composition? = null,
        ): WorldLayout {
            val shadow = Shadow(design)
            for (o in others) shadow.circle(o[0], o[1], o[2])
            for (m in meshes) shadow.cover(m, cancel)
            val random = Random(seed)
            val world = design.world
            val plan = PlacePlan.of(seed, world.mood, SkyPanorama.of(world.mood, world.light, world.setting))
            val b = Builder(shadow, random, limits.worldItems)
            // In a land world nothing tall may stand before the sun or moon (IW-213); SkyPlan does this for the clouds.
            // Nothing stands before the low sun, over water, sand and snow neither.
            if (world.setting != Setting.UNDERWATER && (world.setting == Setting.LAND || world.ground != Ground.GRASS) && world.light != SkyLight.NONE) b.sunRay = SkyPlan.sunRayFromViewer(plan.lightDir)
            val scenery = design.parts.isEmpty() && world.place.isNotEmpty()
            // Above the clouds the person stands on a summit.
            val summit = if (world.ground == Ground.CLOUD && world.setting != Setting.UNDERWATER) {
                Land(null, Land.RIM_AHEAD, seed = seed, summit = true)
            } else null
            b.summit = summit
            if (scenery && summit != null) b.drawnScenery(world, seed, cancel)
            val chosen = composition ?: world.space ?: if (design.kind == DesignKind.LANDSCAPE) null else Composition.fromSeed(seed)
            chosen?.let { way ->
                // The design's own placements and flyers stay; the rest is composed, without stock furniture.
                if (!scenery) for (p in world.place) b.place(p)
                val sea = world.setting == Setting.UNDERWATER
                // Water stays level.
                val land = summit ?: if (sea || world.ground == Ground.GRASS || world.ground == Ground.SNOW || world.ground == Ground.SAND) {
                    Land(way, max(Land.LEVEL, shadow.reach + 1f), sea, seed)
                } else Land.FLAT
                b.land = land
                if (scenery && summit == null) b.drawnScenery(world, seed, cancel)
                for (s in world.scatter) if (s.kind == WorldKind.CRANE || s.kind == WorldKind.BUTTERFLY) repeat(s.count) { b.flyer(s.kind) }
                val planned = b.items.size
                val composer = Composer(b, world, way, plan, cancel)
                composer.fill()
                b.village(seed, composer.paths, planned, cancel)
                b.nearAnswers(world, composer.paths, plan.heavySide)
                b.cloudFeet()
                // What the layout added beyond the summit is left out; nothing that was drawn is.
                val stays = staying(b.items, land)
                val items = b.items.filter { it in stays }
                val kept = b.items.take(planned).count { it in stays }
                return WorldLayout(world.mood, world.ground, world.ridge, world.light, standAll(items, land), b.dropped, shadow.reach, world.setting, composer.paths, kept, way, land, plan, b.mountainMeshes)
            }
            // Above the clouds the drawing already stands, placed before the composition was chosen.
            if (scenery) {
                if (summit == null) b.drawnScenery(world, seed, cancel)
            } else for (p in world.place) {
                cancel.check()
                b.place(p)
            }
            if (world.hasMeadow) b.oldTree()
            var nth = 0
            for (s in world.scatter) {
                if (s.kind == WorldKind.OLD_TREE) continue
                if (s.kind.marine || (world.setting == Setting.UNDERWATER && s.kind == WorldKind.ROCK)) {
                    b.reef(s.kind, s.count, cancel)
                    continue
                }
                repeat(s.count) {
                    cancel.check()
                    b.scatter(s.kind, nth++)
                }
            }
            // Last, so that nothing the design asked for is ever moved or left out for them.
            val planned = b.items.size
            summit?.let { b.land = it }
            val filler = Filler(b, world, cancel)
            filler.fill()
            b.village(seed, filler.paths, planned, cancel)
            b.nearAnswers(world, filler.paths, plan.heavySide)
            b.cloudFeet()
            val land = summit ?: Land.FLAT
            val stays = staying(b.items, land)
            val items = b.items.filter { it in stays }
            val kept = b.items.take(planned).count { it in stays }
            return WorldLayout(world.mood, world.ground, world.ridge, world.light, standAll(items, land), b.dropped, shadow.reach, world.setting, filler.paths, kept, land = land, plan = plan, mountainMeshes = b.mountainMeshes)
        }

        /**
         * Sets every item on the ground. What flies or swims keeps its height above it. A building on a slope stands on
         * a level terrace, and what rests on a thing, as a bird on a roof or a qin on its table, moves with that thing.
         */
        /** What has ground under it, on its own or through what it rests on. */
        private fun staying(items: List<WorldItem>, land: Land): Set<WorldItem> {
            val off = items.filterNot { SkyPlan.onSummit(it, land) }
            return items.filterTo(HashSet()) { item -> SkyPlan.onSummit(item, land) && off.none { restsOn(item, it) } }
        }

        internal fun standAll(items: List<WorldItem>, land: Land): List<WorldItem> {
            if (land.flat) return items
            val stood = arrayOfNulls<WorldItem>(items.size)
            fun settle(i: Int): WorldItem = stood[i] ?: run {
                val item = items[i]
                val under = items.indices.filter { it != i && restsOn(item, items[it]) }
                    .maxWithOrNull(compareBy<Int> { items[it].y }.thenByDescending { hypot(items[it].x - item.x, items[it].z - item.z) })
                val set = if (under == null) stand(item, land) else item.copy(y = item.y + settle(under).y - items[under].y)
                set.also { stood[i] = it }
            }
            return items.indices.map(::settle)
        }

        /** Whether [item] is on [host], both at the heights they have on level ground. */
        private fun restsOn(item: WorldItem, host: WorldItem): Boolean {
            val together = item.kind == WorldKind.SONGBIRD || (!item.kind.airborne && item.piece > 0 && item.piece == host.piece)
            if (!together || host.kind.airborne || hypot(item.x - host.x, item.z - host.z) >= host.core) return false
            // Strictly above level ground and above the host: ground-level neighbours stand on the slope themselves.
            return item.y > 0f && item.y > host.y
        }

        internal fun stand(item: WorldItem, land: Land): WorldItem {
            if (item.kind.airborne || item.adrift) return item
            val foot = if (land.summit) SkyPlan.foot(item) else footing(item)
            val y = item.y + land.lowest(item.x, item.z, foot)
            if (item.kind !in TERRACED) return item.copy(y = y)
            // The terrace lies near the highest ground under the building, but never far above where it would sink to.
            val top = max(land.height(item.x, item.z), around(item, land).max() - 0.10f * item.scale)
            return item.copy(y = max(top.coerceAtMost(y + 1.15f * item.scale), y))
        }

        /** How far out an item looks for the lowest ground. */
        internal fun footing(item: WorldItem) =
            if (item.kind == WorldKind.ROCK || item.kind == WorldKind.MOUNTAIN || item.kind.core >= 1f) item.reach else item.core

        /** The ground in the middle of a building and around its plinth. */
        internal fun around(item: WorldItem, land: Land): List<Float> {
            val rad = item.core * 0.72f
            return listOf(land.height(item.x, item.z)) + List(8) {
                val a = it * PI.toFloat() / 4f
                land.height(item.x + cos(a) * rad, item.z + sin(a) * rad)
            }
        }

        /** Standing buildings whose stone plinth adapts to sloping ground as a level terrace (IW-93b). */
        internal val TERRACED = setOf(
            WorldKind.PAVILION, WorldKind.HOUSE, WorldKind.PAGODA,
            WorldKind.HUT, WorldKind.GATE, WorldKind.STONE_LANTERN,
        )

        internal fun fromStart(x: Float, z: Float) = hypot(x, z - VIEWER_Z)
    }

    internal class Builder(val shadow: Shadow, val random: Random, val limit: Int) {
        val items = ArrayList<WorldItem>()
        var dropped = 0
        var sunRay: FloatArray? = null
        var land: Land = Land.FLAT
        private var mountainForeground = 0f
        var summit: Land? = null
        val mountainMeshes = MountainMeshes()

        /** True when the tree or house [item], standing on its ground, would be before the sun from where the person stands. */
        private fun hidesSun(item: WorldItem): Boolean {
            val ray = sunRay ?: return false
            if (item.kind !in SkyPlan.TREES && item.kind !in SkyPlan.BUILDINGS) return false
            val stood = item.copy(y = item.y + land.height(item.x, item.z))
            val (wide, low, high) = SkyPlan.envelope(stood)
            return SkyPlan.hitsSunCylinder(stood.x, stood.z, wide, low, high, ray)
        }

        fun drawnScenery(world: WorldPlan, seed: Long, cancel: CancelCheck) {
            val (moving, still) = world.place.take(limit).partition { WorldKit.moves(it.kind) }
            val drawn = still.map {
                item(it.kind, it.x, it.z, it.scale).copy(drawnScenery = true, waterfall = it.waterfall)
            }
            val top = summit
            if (top == null) {
                val peaks = mountainSubject(drawn)
                // Against a rock the composer must measure the exact building that will be painted.
                val measured = if (peaks.isEmpty()) drawn else dressDrawnHouses(drawn, seed)
                val posed = composeScenery(measured, peaks, world, land, seed, cancel, mountainMeshes)
                items.addAll(if (peaks.isEmpty()) dressDrawnHouses(posed, seed) else posed)
                mountainForeground = peaks.maxOfOrNull { VIEWER_Z - posed[it].z } ?: 0f
            } else {
                // Sunk before the scene is composed, so that a tall thing still stands as high before the person.
                val onSummit = dressDrawnHouses(drawn, seed).map { if (large(it)) sunk(it) else it }
                val composed = composeScenery(onSummit, emptyList(), world, top, seed, cancel, mountainMeshes)
                // The large ones first, so that the small ones look for room around them; the drawn order stays.
                items.addAll(composed.filter { it.adrift })
                val set = composed.map { item ->
                    if (item.adrift || !SkyPlan.grounded(item)) item else onMeadow(item, top).also { items.add(it) }
                }
                items.clear()
                items.addAll(approachCloudScenery(set, composed.indices.filter { composed[it].adrift }, top, seed, cancel, mountainMeshes))
            }
            for (p in moving) {
                cancel.check()
                place(p, drawn = true)
            }
            // Nothing but the drawing stands yet: what moves belongs to it too.
            items.replaceAll { it.copy(drawnScenery = true) }
            dropped += world.place.size - moving.size - still.size
        }

        private fun dressDrawnHouses(drawn: List<WorldItem>, seed: Long): List<WorldItem> {
            val houses = drawn.indices.filter { drawn[it].kind == WorldKind.HOUSE }
                .sortedBy { fromStart(drawn[it].x, drawn[it].z) }
            if (houses.isEmpty()) return drawn
            val dressed = drawn.toMutableList()
            val swap = Random(seed * 31 + 5).next() < 0.5f
            val turn = TURN_DRAWN * PI.toFloat() / 180f
            houses.forEachIndexed { rank, i ->
                val house = drawn[i]
                dressed[i] = house.copy(member = houseMember(rank, swap), yaw = if (rank % 2 == 0) turn else -turn)
            }
            return dressed
        }

        fun place(p: Placement, drawn: Boolean = false) {
            if (items.size >= limit) {
                dropped++
                return
            }
            val placed = item(p.kind, p.x, p.z, p.scale)
            when {
                p.kind == WorldKind.CRANE -> {
                    // Use the same flight band as flyer(), keeping the drawing's direction around the subject.
                    val angle = if (p.x == 0f && p.z == 0f) (-PI / 2).toFloat() else atan2(p.z, p.x)
                    val radius = hypot(p.x, p.z).coerceIn(18f, 32f)
                    add(placed.copy(x = cos(angle) * radius, z = sin(angle) * radius, yaw = -angle))
                }
                drawn && p.kind == WorldKind.BUTTERFLY -> add(placed)
                else -> {
                    val top = summit
                    if (top == null || !SkyPlan.grounded(placed)) place(placed)
                    else add(headed(if (large(placed)) beyond(sunk(placed), top) else onMeadow(placed, top)))
                }
            }
        }

        private fun place(item: WorldItem) {
            // Move the item by as little as possible, trying outward from the centre first.
            // A mountain also keeps out of the space inside the ring, however small it is, so its foot never touches the subject.
            val clear = if (item.kind == WorldKind.MOUNTAIN) max(RING_OUTER, shadow.reach) else 0f
            val outward = if (hypot(item.x, item.z) > 1e-3f) atan2(item.z, item.x) else (-PI / 2).toFloat()
            for (n in 0..140) {
                val distance = n * 0.5f
                for (turn in 0 until if (n == 0) 1 else 16) {
                    val a = outward + (PI / 8).toFloat() * (if (turn % 2 == 0) -(turn / 2) else turn / 2 + 1)
                    val moved = item.copy(x = item.x + cos(a) * distance, z = item.z + sin(a) * distance)
                    if (hypot(moved.x, moved.z).let { it < 100f && it - moved.reach >= clear } && fits(moved)) return add(headed(moved))
                }
            }
            dropped++
        }

        /** A tower, a mountain, or whatever would take up the meadow before the person. */
        private fun large(item: WorldItem) = SkyPlan.grounded(item) && (item.kind == WorldKind.MOUNTAIN ||
            item.kind.height * item.scale > TALL || SkyPlan.foot(item) > WIDE)

        private fun sunk(item: WorldItem): WorldItem {
            val high = if (item.kind == WorldKind.MOUNTAIN) item.scale else item.kind.height * item.scale
            return item.copy(y = item.y - (high * SUNK_SHARE).coerceIn(SUNK_LEAST, SUNK_MOST), adrift = true)
        }

        /** Before the person, past the rim and behind the sculpture, on the side where it was drawn. */
        private fun beyond(item: WorldItem, top: Land): WorldItem {
            val bearing = atan2(item.x, VIEWER_Z - item.z).coerceIn(-AHEAD, AHEAD)
            val wide = min(SkyPlan.foot(item), FARTHEST / 2)
            val rim = top.edge(atan2(-cos(bearing), sin(bearing)))
            val far = max(fromStart(item.x, item.z), max(rim + wide + 1f, VIEWER_Z + shadow.reach + wide))
                .coerceAtMost(FARTHEST)
            return item.copy(x = sin(bearing) * far, z = VIEWER_Z - cos(bearing) * far)
        }

        /**
         * A free place on the meadow, as near as may be to the direction in which the thing was drawn. When the meadow
         * is full, the thing stands beyond the rim instead: it is never left out.
         */
        private fun onMeadow(item: WorldItem, top: Land): WorldItem {
            val drawn = atan2(item.x, VIEWER_Z - item.z)
            val wide = SkyPlan.foot(item)
            for (step in 0..2 * TURNS) {
                val bearing = drawn + (PI.toFloat() / TURNS) * (if (step % 2 == 0) step / 2 else -(step + 1) / 2)
                var far = Land.BEHIND
                while (far >= wide + MEADOW_NEAR) {
                    val x = sin(bearing) * far
                    val z = VIEWER_Z - cos(bearing) * far
                    if (top.onTop(x, z, wide) && !sceneryPocket(x, z, wide) && (shadow.distance(x, z) >= wide) &&
                        items.none { !it.adrift && !it.kind.airborne && hypot(x - it.x, z - it.z) < wide + SkyPlan.foot(it) }
                    ) return item.copy(x = x, z = z)
                    far -= 0.25f
                }
            }
            return beyond(sunk(item), top)
        }

        /**
         * Banks of cloud about the foot of all that stands in the sea of cloud, round the side that the person sees and
         * as wide as the thing, so that it rises out of them wherever the eyes are.
         */
        fun cloudFeet() {
            val standing = items.filter { it.adrift && it.kind != WorldKind.CLOUD }
            for (item in standing) {
                val foot = min(SkyPlan.foot(item), fromStart(item.x, item.z) / 2f)
                val size = (foot / 6f).coerceIn(BANK_LEAST, BANK_MOST)
                val toward = atan2(-item.x, VIEWER_Z - item.z)
                val count = kotlin.math.ceil(foot * BANK_ROUND * 2f / (size * BANK_WIDE)).toInt().coerceIn(3, 10)
                for (row in 0..1) for (n in 0 until count) {
                    if (items.size >= limit) return
                    val a = toward + ((n + 0.5f * row + 0.25f) / count * 2f - 1f) * BANK_ROUND
                    val out = foot * 0.95f + size * (0.2f + 0.5f * row)
                    val y = item.y + size * (if (row == 0) 0.75f else 0.3f)
                    items.add(WorldItem(WorldKind.CLOUD, item.x + sin(a) * out, y, item.z + cos(a) * out, 0f, size, adrift = true))
                }
            }
        }

        /**
         * One old tree beside the subject as seen from the first viewpoint, leaning toward it. It comes after the placed
         * items, so it never moves them, and it prefers a spot that hides none of them.
         */
        fun oldTree() {
            val kind = WorldKind.OLD_TREE
            val r = RING_OUTER + kind.reach * TREE_SCALE + 0.05f
            fun at(degrees: Int): WorldItem {
                // Where the line of sight leaves the circle of radius r.
                val a = degrees * PI.toFloat() / 180
                val along = VIEWER_Z * cos(a) + sqrt(r * r - VIEWER_Z * VIEWER_Z * sin(a) * sin(a))
                val x = sin(a) * along; val z = VIEWER_Z - cos(a) * along
                // The crown points across the view and a little toward the viewer.
                val side = if (degrees < 0) 1f else -1f
                return WorldItem(kind, x, 0f, z, atan2(-(z * -0.35f / r + 0.25f), side), TREE_SCALE)
            }
            fun hides(tree: WorldItem) = items.any {
                val a = atan2(it.x, VIEWER_Z - it.z); val b = atan2(tree.x, VIEWER_Z - tree.z)
                hypot(it.x, VIEWER_Z - it.z) > hypot(tree.x, VIEWER_Z - tree.z) && kotlin.math.abs(a - b) < TREE_HALF_ANGLE
            }
            val free = TREE_ANGLES.map(::at).filter(::fits)
            (free.find { !hides(it) } ?: free.firstOrNull())?.let(::add)
        }

        /** A single fish follows the circle that the schools use. */
        private fun headed(item: WorldItem) = if (item.kind.schooling) item.copy(yaw = -atan2(item.z, item.x)) else item

        fun scatter(kind: WorldKind, nth: Int) {
            if (kind == WorldKind.CRANE || kind == WorldKind.BUTTERFLY) return flyer(kind)
            val scale = when (kind) {
                WorldKind.ROCK -> 0.5f + random.next() * 1.5f
                WorldKind.REED, WorldKind.LOTUS -> 0.9f + random.next() * 0.4f
                WorldKind.MOUNTAIN -> 8f + random.next() * 7f
                else -> 1f + random.next() * 0.8f
            }
            var near = 10f
            var far = 27f
            when (kind) {
                WorldKind.REED -> { near = 4.5f; far = 14f }
                WorldKind.LOTUS -> { near = 3.6f; far = 16f }
                WorldKind.ROCK -> { near = 9.5f; far = 24f }
                WorldKind.LANTERN -> { near = 8f; far = 28f }
                WorldKind.CLOUD -> { near = 24f; far = 60f }
                else -> Unit
            }
            if (near >= RING_INNER) {
                near = max(near, RING_OUTER + kind.reach * scale)
                far = max(far, near + 12f)
            }
            repeat(TRIES) { attempt ->
                // Golden-angle steps spread items evenly. When that direction is full, look all around.
                val swing = if (attempt < TRIES / 2) 0.9f else 2 * PI.toFloat()
                val a = nth * 2.399f + random.next() * swing
                val r = near + (far - near) * random.next().pow(0.7f)
                val item = item(kind, cos(a) * r, sin(a) * r, scale)
                if (fits(item)) return add(item)
            }
            dropped++
        }

        private fun item(kind: WorldKind, x: Float, z: Float, scale: Float): WorldItem {
            val y = when (kind) {
                WorldKind.CLOUD -> 2f + random.next() * 9f
                WorldKind.LANTERN -> 2.2f + random.next() * 5f
                WorldKind.CRANE, WorldKind.BUTTERFLY, WorldKind.DRAGONFLY -> flightHeight(kind)
                WorldKind.ROCK -> -0.1f * scale
                WorldKind.SMALL_FISH, WorldKind.STRIPED_FISH, WorldKind.KOI -> 1f + random.next() * 2.5f
                WorldKind.JELLYFISH -> 2.2f + random.next() * 3.8f
                else -> 0f
            }
            val yaw = when (kind) {
                WorldKind.HOUSE, WorldKind.PAVILION, WorldKind.BOAT, WorldKind.BRIDGE, WorldKind.PAGODA -> 0f
                // One current bends all weeds the same way.
                WorldKind.KELP, WorldKind.SEA_GRASS, WorldKind.SEAWEED -> (random.next() - 0.5f) * 1.1f
                else -> random.next() * 2 * PI.toFloat()
            }
            return WorldItem(kind, x, y, z, yaw, scale)
        }

        /** One clump of the reef. Between clumps there is open water. */
        private class Grove(val x: Float, val z: Float, val wide: Float)

        private val outer by lazy {
            val start = random.next() * 2 * PI.toFloat()
            List(GROVES) {
                val a = start + (it + (random.next() - 0.5f) * 0.5f) * 2 * PI.toFloat() / GROVES
                // Near and far by turns, which gives the view depth in every direction.
                val r = (if (it % 2 == 0) 12f else 18.5f) + random.next() * 2.5f
                Grove(cos(a) * r, sin(a) * r, if (it % 2 == 0) 2.8f else 4.2f)
            }
        }
        private val inner by lazy {
            val r = (shadow.reach + RING_INNER) / 2
            val start = random.next() * 2 * PI.toFloat()
            List(INNER) { (start + (it + random.next() * 0.4f) * 2 * PI.toFloat() / INNER).let { a -> Grove(cos(a) * r, sin(a) * r, 1f) } }
        }

        /** Everything under water: plants, corals and rocks in clumps, fish in schools, the rest around them. */
        fun reef(kind: WorldKind, count: Int, cancel: CancelCheck) {
            var left = count
            var school = 0
            var nth = 0
            while (left > 0) {
                cancel.check()
                if (kind.schooling) {
                    // Schools of different sizes, but never a single fish left over.
                    var size = 5 + (random.next() * 5).toInt()
                    if (left - size < 4) size = left
                    school(kind, size, school++)
                    left -= size
                    continue
                }
                if (kind == WorldKind.JELLYFISH) drift(kind, nth++) else grow(kind, nth++)
                left--
            }
        }

        private fun grow(kind: WorldKind, nth: Int) {
            // Low things also grow at the subject's feet, as long as there is room before the ring.
            val low = kind != WorldKind.KELP && kind != WorldKind.BUBBLES
            val close = low && nth % 3 == 2 && RING_INNER - shadow.reach > 1.2f
            val scale = when (kind) {
                WorldKind.KELP -> 0.8f + random.next() * 0.9f
                WorldKind.ROCK -> 0.45f + random.next() * 1.3f
                WorldKind.SEA_GRASS -> 0.8f + random.next() * 0.7f
                WorldKind.STARFISH -> 0.7f + random.next() * 0.5f
                else -> 0.7f + random.next() * 0.9f
            } * if (close && kind != WorldKind.STARFISH) 0.45f else 1f
            repeat(TRIES) { attempt ->
                val groves = if (close && attempt < TRIES / 2) inner else outer
                // Every kind starts at another clump, and a full clump passes its turn to the next.
                val g = groves[(nth / (if (close) 3 else 1) + kind.ordinal * 3 + attempt / 4) % groves.size]
                val a = random.next() * 2 * PI.toFloat()
                // Tall weeds stand in the heart of a clump, corals and grass around it.
                val spread = when (kind) { WorldKind.KELP -> 0.62f; WorldKind.SEA_GRASS, WorldKind.STARFISH -> 1.15f; else -> 0.95f }
                val r = g.wide * spread * sqrt(random.next()) * (1f + attempt * 0.03f)
                val item = item(kind, g.x + cos(a) * r, g.z + sin(a) * r, scale)
                if (fits(item)) return add(item)
            }
            dropped++
        }

        private fun drift(kind: WorldKind, nth: Int) {
            val scale = 0.7f + random.next() * 0.9f
            repeat(TRIES) {
                val a = nth * 2.399f + random.next() * 1.2f
                val r = RING_OUTER + 1.5f + random.next() * 12f
                val item = item(kind, cos(a) * r, sin(a) * r, scale)
                if (fits(item)) return add(item)
            }
            dropped++
        }

        /** Add the answers after the composition, so its placements and paths take precedence. */
        fun nearAnswers(world: WorldPlan, paths: List<WorldPath>, heavySide: Float) {
            val pieces = SetPieces.nearAnswers(world)
            val firstPiece = (items.maxOfOrNull { it.piece } ?: 0) + 1
            if (items.size + pieces.sumOf { it.size } > limit) return
            fun sites(slot: Int, side: Float, compact: Float): Sequence<List<WorldItem>> = sequence {
                val props = pieces[slot]
                // Start inside the first view, then look farther to the side if a path or the subject fills it.
                val guqin = props.any { it.kind == WorldKind.GUQIN }
                // The guqin stands well to the left and farther off: the stone is what is to be seen first.
                val preferred = if (guqin) 45 else if (slot == 0) 31 else 34
                val angles = if (items.any { it.drawnScenery }) (50..75).toList() else
                    (preferred..75 step 2).toList() + (preferred - 1 downTo 25).toList() + 75
                val near = listOf(2.1f, 2f, 2.2f) + (38 downTo 20).map { it * 0.05f }
                val distances = if (guqin) listOf(2.7f, 2.8f, 2.6f, 2.5f, 2.4f) + near else near
                for (degrees in angles) {
                    val a = degrees * PI.toFloat() / 180f
                    for (distance in distances) {
                        val x = side * sin(a) * distance
                        val z = VIEWER_Z - cos(a) * distance
                        val group = props.map { p ->
                            val yaw = if (p.kind.schooling) NEAR_SCHOOL_YAW else p.turn - side * a
                            val y = if (p.kind == WorldKind.GUQIN) p.y * compact else p.y
                            WorldItem(p.kind, x + side * p.x, y, z + p.z, yaw, p.scale * compact, firstPiece + slot, nearAnswer = slot.takeUnless { p.kind == WorldKind.LOW_TABLE })
                        }
                        // Include room for the modest movement of the school and the crane.
                        if (group.all { item ->
                            val padding = if (item.kind.schooling || item.kind == WorldKind.CRANE) 0.18f else 0f
                            val reach = item.reach + padding
                            fromStart(item.x, item.z) - reach >= 0.8f &&
                                shadow.leavesView(item.x, item.z, reach) &&
                                fits(item, inNearRing = true) &&
                                items.none { other -> !other.drawnScenery && !other.adrift && hypot(item.x - other.x, item.z - other.z) < reach + other.reach } &&
                                paths.none { path -> (path.points.indices step 2).any { i ->
                                    hypot(item.x - path.points[i], item.z - path.points[i + 1]) < item.core + padding + path.width / 2
                                } }
                        }) yield(group)
                    }
                }
            }
            // On a tightly curved path the same two shapes can fit with a smaller footprint.
            val scales = if (pieces.first().any { it.kind == WorldKind.GUQIN }) listOf(0.8f, 0.66f, 0.52f) else listOf(1f)
            // A guqin goes to the left hand, for the stone has the right one.
            val sides = if (pieces.first().any { it.kind == WorldKind.GUQIN }) listOf(-1f) else listOf(heavySide, -heavySide)
            for (compact in scales) for (side in sides) {
                val second = sites(1, -side, compact).firstOrNull() ?: continue
                val first = sites(0, side, compact).firstOrNull { group ->
                    group.none { a -> second.any { b -> hypot(a.x - b.x, a.z - b.z) < a.reach + b.reach } }
                } ?: continue
                items.addAll(first)
                items.addAll(second)
                return
            }
        }

        fun school(kind: WorldKind, size: Int, nth: Int) {
            val center = nth * 2.399f + 0.6f + random.next() * 0.8f
            val r = max(11.5f, shadow.reach + 2.5f) + random.next() * 8f
            // Some schools pass overhead.
            val y = (if (nth % 3 == 2) 4.5f else 1.4f) + random.next() * 3f
            val turn = if (random.next() < 0.5f) 0f else PI.toFloat()
            repeat(size) { n ->
                for (attempt in 0 until TRIES) {
                    val loose = 1 + attempt * 0.08f
                    // Longer than wide, and lower toward the tail of the school.
                    val along = (random.next() - 0.5f) * size * 0.5f * loose
                    val across = (random.next() - 0.5f) * 2.2f * loose
                    val high = y + (random.next() - 0.5f) * 1.7f + n * 0.02f
                    val a = center + along / r
                    val item = WorldItem(
                        kind, cos(a) * (r + across), max(high, 0.6f), sin(a) * (r + across),
                        -center + turn, 0.75f + random.next() * 0.65f,
                    )
                    if (fits(item)) { add(item); return@repeat }
                }
                dropped++
            }
        }

        fun flyer(kind: WorldKind) {
            val crane = kind == WorldKind.CRANE
            // Butterflies keep between the sculpture and the ring, or stay outside the ring if it is too wide.
            val near = when {
                crane -> 18f
                shadow.reach + 0.8f < RING_INNER -> max(2.3f, shadow.reach + 0.3f)
                else -> RING_OUTER + 0.3f
            }
            val far = if (crane) 32f else if (near < RING_INNER) RING_INNER - 0.2f else near + 3f
            repeat(TRIES) {
                val a = random.next() * 2 * PI.toFloat()
                val r = near + (far - near) * random.next()
                val y = flightHeight(kind)
                val item = WorldItem(kind, cos(a) * r, y, sin(a) * r, -a, if (crane) 0.9f else 1f)
                if (fits(item)) return add(item)
            }
            dropped++
        }

        private fun flightHeight(kind: WorldKind): Float {
            val height = when (kind) {
                WorldKind.CRANE -> 10f
                WorldKind.DRAGONFLY -> 1f
                else -> 1.5f
            }
            return height * (0.8f + random.next() * 0.6f)
        }

        /**
         * Makes a small village of the houses: each turned its own way, each another member of the family, and those
         * that stand for themselves set near, middle and far, never three in a row. The same world gives the same one.
         */
        fun village(seed: Long, paths: List<WorldPath>, planned: Int, cancel: CancelCheck) {
            val dice = Random(seed * 31 + 5)
            val houses = items.indices.filter { !items[it].drawnScenery &&
                (items[it].kind == WorldKind.HOUSE || items[it].kind == WorldKind.HUT && items[it].piece == 0) }
            if (houses.isEmpty()) return
            // What the person drew stands where it was drawn.
            val loose = houses.filter { items[it].piece == 0 && !items[it].adrift }
                .sortedBy { fromStart(items[it].x, items[it].z) }
            // Low stock dressing and rocks that nobody asked for give way to a house; a set of pieces goes or stays whole.
            val low = { it: WorldItem -> it.kind !in SkyPlan.BUILDINGS && it.kind !in SkyPlan.TREES && !it.drawnScenery &&
                    (it.kind == WorldKind.ROCK || it.kind == WorldKind.SCHOLAR_ROCK || it.kind.height * it.scale < 1.4f) }
            val dressing: MutableSet<WorldItem> = Collections.newSetFromMap(IdentityHashMap())
            items.drop(planned).filterTo(dressing) { item -> low(item) && (item.piece == 0 || items.all { it.piece != item.piece || low(it) }) }
            // One asked house beside drawn ones is staged too, so that it does not complete a row.
            val staged = loose.size > 1 || loose.isNotEmpty() && items.any { it.kind == WorldKind.HOUSE && it.drawnScenery }
            if (staged) stage(loose, dice, paths, dressing, cancel)

            // The nearest is always the long low one; the tall and the small one take the places behind it by chance.
            val drawnHouses = items.count { it.kind == WorldKind.HOUSE && it.drawnScenery }
            val looseSwap = dice.next() < 0.5f
            val swap = if (drawnHouses == 0) looseSwap else Random(seed * 31 + 5).next() < 0.5f
            houses.filter { items[it].kind == WorldKind.HOUSE }.sortedBy { fromStart(items[it].x, items[it].z) }
                .forEachIndexed { n, i ->
                    items[i] = items[i].copy(member = houseMember(drawnHouses + n, swap))
                }

            val start = dice.next()
            houses.forEachIndexed { n, i ->
                val house = items[i]
                val toViewer = atan2(-house.x, VIEWER_Z - house.z)
                // Golden steps keep the angles apart.
                val share = (start + n * 0.618034f) % 1f
                val off = (TURN_LEAST + (TURN_MOST - TURN_LEAST) * share) * PI.toFloat() / 180f
                // The door looks toward the path where there is one.
                var nearest = Float.MAX_VALUE
                var side = if (n % 2 == 0) 1f else -1f
                for (path in paths) for (k in path.points.indices step 2) {
                    val dx = path.points[k] - house.x; val dz = path.points[k + 1] - house.z
                    if (hypot(dx, dz) >= nearest) continue
                    nearest = hypot(dx, dz)
                    side = if (dx * cos(toViewer) - dz * sin(toViewer) >= 0f) 1f else -1f
                }
                items[i] = house.copy(yaw = toViewer + side * off)
            }
            if (loose.size > 1) {
                val nearest = loose.minBy { fromStart(items[it].x, items[it].z) }
                // Above the clouds the meadow is small: no tree is moved there.
                if (summit == null && abs(bearing(items[nearest])) <= 0.9f) frame(nearest, paths)
                mist(loose.maxBy { fromStart(items[it].x, items[it].z) })
            }
            // A house that was staged may stand where low dressing was: what it covers is left out.
            if (staged) {
                val built = loose.map { items[it] }
                val covered = dressing.filter { thing -> built.any { overlaps(it, thing) || inFront(thing, it) } }
                items.removeAll { item -> covered.any { it === item || item.piece > 0 && it.piece == item.piece } }
            }
        }

        private fun houseMember(rank: Int, swap: Boolean): Int {
            val shape = rank % HouseCraft.SHAPES
            val member = if (swap && shape > 0) HouseCraft.SHAPES - shape else shape
            return member + (rank % HouseCraft.VARIANTS / HouseCraft.SHAPES) * HouseCraft.SHAPES
        }

        private fun clearOfPaths(item: WorldItem, paths: List<WorldPath>) = paths.none { path ->
            (path.points.indices step 2).any { hypot(item.x - path.points[it], item.z - path.points[it + 1]) < item.core + path.width / 2 }
        }

        /**
         * A house that already stands in plain sight keeps its place. One that is out of view, hidden, behind another
         * house or third in a row is moved, to the side where it was and as near to its own bearing as the place allows.
         */
        private fun stage(loose: List<Int>, dice: Random, paths: List<WorldPath>, dressing: Set<WorldItem>, cancel: CancelCheck) {
            val set = items.filterTo(ArrayList()) { it.kind == WorldKind.HOUSE && it.drawnScenery }
            fun covers(a: WorldItem, b: WorldItem) =
                abs(bearing(a) - bearing(b)) < max(APART, 0.8f * (a.core / fromStart(a.x, a.z) + b.core / fromStart(b.x, b.z)))
            // Those that may stay are known first, so that the moved ones make way for them.
            val kept = loose.filter { i ->
                val house = items[i]
                // The last one also has to give the village its depth.
                val least = if (i == loose.last() && loose.size > 1) {
                    minOf(1.35f * fromStart(items[loose.first()].x, items[loose.first()].z), VILLAGE_BACK.start)
                } else 0f
                (abs(bearing(house)) <= VILLAGE_VIEW && fromStart(house.x, house.z) in least..VILLAGE_BACK.endInclusive &&
                        !hidden(house, dressing) && !inRow(house, set) && set.none { covers(house, it) }).also { if (it) set.add(house) }
            }
            loose.forEachIndexed { rank, i ->
                cancel.check()
                if (i in kept) return@forEachIndexed
                val house = items[i]
                val band = when {
                    rank == 0 -> VILLAGE_NEAR - 1f..VILLAGE_NEAR + 1f
                    rank < loose.lastIndex -> VILLAGE_MIDDLE
                    else -> VILLAGE_BACK
                }
                val wanted = band.start + (band.endInclusive - band.start) * dice.next()
                val own = atan2(house.x, VIEWER_Z - house.z)
                val buildings = items.filter { it !== house && it.kind in SkyPlan.BUILDINGS }
                fun free(it: WorldItem, apart: Boolean = true) = !inRow(it, set) &&
                    (!apart || set.none { other -> covers(it, other) }) && SkyPlan.onSummit(it, land) &&
                    fits(it, moved = house, giving = dressing) && clearOfPaths(it, paths) &&
                    buildings.none { other -> hypot(it.x - other.x, it.z - other.z) < it.core + other.core }
                // In the first view if it can be, anywhere round it if not. In each, its own distance first, then nearer;
                // farther only for want of room beside the walking ring, and never beyond the end of the village.
                val close = VILLAGE_NEAR - 1f
                val reaches = listOf(band, close..minOf(band.endInclusive, VILLAGE_MIDDLE.endInclusive), close..VILLAGE_RING, close..VILLAGE_BACK.endInclusive)
                fun places(view: Float, size: Float = 1f) = sequence {
                    fun offset(step: Int) = if (step % 2 == 0) step / 2 else -(step + 1) / 2
                    val angles = (0..(4 * view / 0.07f).toInt()).map { turn ->
                        (own.coerceIn(-view, view) + 0.07f * offset(turn)).coerceIn(-view, view)
                    }.distinct()
                    val tried = HashSet<Float>()
                    for (reach in reaches) {
                        val distances = (0..24).map { step ->
                            (wanted + 0.8f * offset(step)).coerceIn(reach.start, reach.endInclusive)
                        }.filter(tried::add)
                        if (distances.isEmpty()) continue
                        for (angle in angles) {
                            cancel.check()
                            val x = sin(angle)
                            val z = cos(angle)
                            for (far in distances) {
                                yield(house.copy(x = x * far, z = VIEWER_Z - z * far, scale = house.scale * size))
                            }
                        }
                    }
                }
                // A place in plain sight if there is one: rather a smaller house in the first view than a hidden one or none.
                val first = listOf(VILLAGE_VIEW to 1f, VILLAGE_EDGE to 1f, VILLAGE_VIEW to VILLAGE_SMALL, VILLAGE_EDGE to VILLAGE_SMALL)
                fun find(views: List<Pair<Float, Float>>, clear: Boolean) = views.firstNotNullOfOrNull { (view, size) ->
                    places(view, size).firstOrNull { free(it) && !(clear && hidden(it, dressing)) }
                }
                val round = listOf(0.9f to 1f, PI.toFloat() to 1f)
                val moved = find(first, clear = true) ?: find(first, clear = false) ?: find(round, clear = true) ?: find(round, clear = false)
                    ?: places(PI.toFloat()).firstOrNull { free(it, apart = false) } ?: house
                items[i] = moved
                set.add(moved)
                // What sits on the roof goes with its house.
                if (moved === house) return@forEachIndexed
                for (k in items.indices) {
                    val perched = items[k]
                    if (!perched.drawnScenery && perched.kind == WorldKind.SONGBIRD && house.kind in Filler.PERCHES &&
                        perched.x == house.x && perched.z == house.z && restsOn(perched, house)
                    ) {
                        val ratio = moved.scale / house.scale
                        items[k] = perched.copy(
                            x = moved.x,
                            y = moved.y + (perched.y - house.y) * ratio,
                            z = moved.z,
                        )
                    }
                }
            }
        }

        /** Whether something that stays stands between the person and [house]; what is [giving] is taken away. */
        private fun hidden(house: WorldItem, giving: Set<WorldItem>) = items.any { it !in giving && inFront(it, house) }

        /** Whether [thing], tall and no tree, stands between the person and the middle half of [house]. */
        private fun inFront(thing: WorldItem, house: WorldItem) =
            thing.kind != WorldKind.HOUSE && !thing.kind.airborne && thing.kind !in SkyPlan.TREES && thing.kind.height * thing.scale >= 1.4f &&
                fromStart(thing.x, thing.z) < fromStart(house.x, house.z) &&
                abs(bearing(thing) - bearing(house)) < thing.core / fromStart(thing.x, thing.z) + 0.5f * house.core / fromStart(house.x, house.z)

        private fun bearing(item: WorldItem) = atan2(item.x, VIEWER_Z - item.z)

        /** One tree of the world's own stands before the near house and cuts off its outer side. */
        private fun frame(near: Int, paths: List<WorldPath>) {
            val house = items[near]
            val own = items.indexOfFirst { it.kind in SkyPlan.TREES && it.kind != WorldKind.OLD_TREE && !it.drawnScenery && it.piece == 0 }
            val tree = if (own >= 0) items[own] else WorldItem(WorldKind.PINE, 0f, 0f, 0f, house.yaw, 0.9f)
            val far = fromStart(house.x, house.z)
            val outward = if (house.x >= 0f) 1f else -1f
            val moved = sequence {
                for (share in floatArrayOf(1.2f, 1.5f, 1.8f)) for (ahead in floatArrayOf(2f, 1f, 3f, 0f)) {
                    val a = bearing(house) + outward * share * house.core / far
                    val d = far - ahead
                    yield(tree.copy(x = sin(a) * d, z = VIEWER_Z - cos(a) * d))
                }
            }.firstOrNull {
                fits(it, moved = items.getOrNull(own)) && clearOfPaths(it, paths) && (summit?.onTop(it.x, it.z, SkyPlan.foot(it)) ?: true)
            } ?: return
            if (own >= 0) items[own] = moved else items.add(moved)
        }

        /** A little mist lies at the foot of the farthest house; its roof stays clear. */
        private fun mist(far: Int) {
            val house = items[far]
            if (items.size >= limit || fromStart(house.x, house.z) < VILLAGE_BACK.start - 1f) return
            val a = bearing(house)
            val d = fromStart(house.x, house.z) - house.core
            val x = sin(a) * d
            val z = VIEWER_Z - cos(a) * d
            // What flies keeps its height, so the mist is set on the ground of its own spot.
            val mist = WorldItem(WorldKind.CLOUD, x, land.height(x, z) + 0.2f, z, 0f, 0.35f)
            if (fits(mist)) items.add(mist)
        }

        private fun add(item: WorldItem) {
            val facing = atan2(-item.x * 0.4f, VIEWER_Z - item.z)
            items.add(
                when (item.kind) {
                    WorldKind.HOUSE, WorldKind.PAVILION -> item.copy(yaw = facing)
                    WorldKind.BOAT -> item.copy(yaw = facing * 0.2f + 0.4f)
                    else -> item
                },
            )
        }

        /** [moved] is the item that [item] is to replace: it is not in its own way. */
        fun fits(item: WorldItem, inNearRing: Boolean = false, moved: WorldItem? = null, giving: Set<WorldItem> = emptySet()): Boolean {
            if ((moved == null && items.size >= limit) || hidesSun(item)) return false
            if (items.firstOrNull()?.drawnScenery == true &&
                (sceneryPocket(item.x, item.z, item.reach) ||
                    !inNearRing && !item.kind.airborne && sceneryApproach(item.x, item.z, item.reach))) return false
            if (!inNearRing && !item.kind.airborne && inMountainForeground(item, mountainForeground)) return false
            val r = hypot(item.x, item.z)
            if (!inNearRing && r + item.reach > RING_INNER && r - item.reach < RING_OUTER) return false
            // A fish swims all the way round, so its whole circle must clear the subject.
            if (!inNearRing && item.kind.schooling && r - item.reach < shadow.reach) return false
            if (r - item.reach < shadow.reach && shadow.distance(item.x, item.z) < item.reach) return false
            return items.none { it !== moved && it !in giving && !(inNearRing && it.drawnScenery) && overlaps(it, item) }
        }
    }

    /** Horizontal outline of parts and details as capsules, widened where a built mesh reaches past them. */
    internal class Shadow(design: FormDesign) {
        private val capsules = FloatList(256)
        var reach = 0f
            private set

        init {
            for (p in design.parts) when (p) {
                is Limb -> for (i in 0 until max(1, p.nodes.size / 4 - 1)) {
                    val a = i * 4
                    val b = min(a + 4, p.nodes.size - 4)
                    add(p.nodes[a], p.nodes[a + 2], p.nodes[b], p.nodes[b + 2], max(p.nodes[a + 3], p.nodes[b + 3]) + p.blend / 4, p.mirror)
                }
                is Ball -> if (!p.cut) dot(p.center, max(p.radii.x, p.radii.z) + p.blend / 4, p.mirror)
                is Box -> dot(p.center, hypot(p.half.x, p.half.z) + p.blend / 4, p.mirror)
            }
            for (d in design.details) when (d) {
                is Eye -> dot(d.center, d.radius, d.mirror)
                is Orb -> dot(d.center, d.radius, d.mirror)
                is Curl -> dot(d.center, d.radius * 1.4f, d.mirror)
                is Spike -> line(d.base, d.tip, d.radius, d.mirror)
                // A curve can swing slightly outside the straight lines between its points.
                is Line -> for (i in 1 until d.points.size) {
                    val a = d.points[i - 1]; val b = d.points[i]
                    line(a, b, d.radius + hypot(b.x - a.x, b.z - a.z) * 0.2f, d.mirror)
                }
                is Fan -> for (t in d.tips) {
                    val dx = t.x - d.root.x; val dy = t.y - d.root.y; val dz = t.z - d.root.z
                    line(d.root, t, d.width / 2 + sqrt(dx * dx + dy * dy + dz * dz) * 0.13f, d.mirror)
                }
            }
        }

        fun circle(x: Float, z: Float, r: Float) = add(x, z, x, z, r, false)

        private fun dot(c: P3, r: Float, mirror: Boolean) = add(c.x, c.z, c.x, c.z, r, mirror)
        private fun line(a: P3, b: P3, r: Float, mirror: Boolean) = add(a.x, a.z, b.x, b.z, r, mirror)

        private fun add(ax: Float, az: Float, bx: Float, bz: Float, r: Float, mirror: Boolean) {
            reach = max(reach, max(hypot(ax, az), hypot(bx, bz)) + r)
            for (s in if (mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)) {
                capsules.add(ax); capsules.add(az * s); capsules.add(bx); capsules.add(bz * s); capsules.add(r)
            }
        }

        /** Widens the nearest capsule for every vertex that is still outside. */
        fun cover(mesh: FormMesh, cancel: CancelCheck) {
            val p = mesh.positions
            val c = capsules.data
            for (v in p.indices step 3) {
                if (v % 768 == 0) cancel.check()
                val x = p[v]; val z = p[v + 2]
                reach = max(reach, hypot(x, z))
                var nearest = 0
                var best = Float.MAX_VALUE
                for (i in 0 until capsules.size step 5) {
                    val d = distance(i, x, z)
                    if (d < best) { best = d; nearest = i }
                    if (d <= 0f) break
                }
                if (best > 0f) c[nearest + 4] += best
            }
        }

        /** Horizontal distance from a point to the sculpture, negative inside. */
        fun distance(x: Float, z: Float): Float {
            var best = Float.MAX_VALUE
            for (i in 0 until capsules.size step 5) best = min(best, distance(i, x, z))
            return best
        }

        /** Reject a footprint whose viewing wedge could cover any part of a subject capsule behind it. */
        fun leavesView(x: Float, z: Float, radius: Float): Boolean {
            if (distance(x, z) < radius) return false
            val depth = VIEWER_Z - z
            val length = hypot(x, depth)
            val a = atan2(x, depth)
            val half = asin((radius / length).coerceAtMost(1f))
            val left = a - half
            val right = a + half
            val c = capsules.data
            for (i in 0 until capsules.size step 5) {
                val ax = c[i]; val az = VIEWER_Z - c[i + 1]
                val bx = c[i + 2]; val bz = VIEWER_Z - c[i + 3]
                val r = c[i + 4]
                if (max(hypot(ax, az), hypot(bx, bz)) + r < length - radius) continue
                if (max(ax * cos(left) - az * sin(left), bx * cos(left) - bz * sin(left)) < -r) continue
                if (min(ax * cos(right) - az * sin(right), bx * cos(right) - bz * sin(right)) > r) continue
                if (max(ax * sin(a) + az * cos(a), bx * sin(a) + bz * cos(a)) < -r) continue
                return false
            }
            return true
        }

        private fun distance(i: Int, x: Float, z: Float): Float {
            val c = capsules.data
            val dx = c[i + 2] - c[i]; val dz = c[i + 3] - c[i + 1]
            val px = x - c[i]; val pz = z - c[i + 1]
            val h = ((px * dx + pz * dz) / max(dx * dx + dz * dz, 1e-9f)).coerceIn(0f, 1f)
            return hypot(px - dx * h, pz - dz * h) - c[i + 4]
        }
    }

    /** Small Lehmer generator, the same one the prototype uses. */
    internal class Random(seed: Long) {
        private var state = 1 + Math.floorMod(seed, 2147483000L)

        fun next(): Float {
            state = state * 16807 % 2147483647
            return state.toFloat() / 2147483648f
        }
    }
}

/** Whether two items stand in the same place. Clouds and flyers only compete with each other. */
internal fun overlaps(a: WorldItem, b: WorldItem): Boolean {
    // What stands in the cloud takes nothing from the floor.
    if (a.adrift != b.adrift) return false
    if (a.drawnScenery && b.drawnScenery || a.piece > 0 && a.piece == b.piece) return false
    if (a.kind.airborne != b.kind.airborne) return false
    // Two mountains may share their low skirts, which makes a range.
    val share = if (a.kind == WorldKind.MOUNTAIN && b.kind == WorldKind.MOUNTAIN) 0.5f else 1f
    val dx = b.x - a.x; val dz = b.z - a.z
    return hypot(dx, dz) < (footToward(a, a.kind.core, dx, dz) + footToward(b, b.kind.core, dx, dz)) * share
}
