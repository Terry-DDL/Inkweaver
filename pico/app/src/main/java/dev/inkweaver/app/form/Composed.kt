package dev.inkweaver.app.form

import dev.inkweaver.app.paint.ItemMesh
import dev.inkweaver.app.paint.MountainMeshes
import dev.inkweaver.app.paint.PlacePlan
import dev.inkweaver.app.paint.SkyPlan
import dev.inkweaver.app.paint.TouchWorld
import dev.inkweaver.app.paint.WorldHabitat
import dev.inkweaver.app.paint.WorldKit
import dev.inkweaver.app.paint.placedItems
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Three ways of composing a place with depth, after the three distances of Chinese landscape painting (IW-46).
 * They are offered for the owner to choose from and are on only in the debug stage.
 */
enum class Composition(
    /** Where the landmark stands: degrees from the first line of sight and metres from the person. */
    val bearing: Float, val far: Float,
) {
    /** High distance: one tall landmark off the middle, two small companions, everything else air. */
    TALL_PEAK(-17f, 33f),
    /** Deep distance: sides that step inward, and a way between them to a far landmark. */
    DEEP_VALLEY(4f, 44f),
    /** Level distance: a wide open flat, one lone landmark far to the side. */
    OPEN_SHORE(24f, 27f),
    ;

    val landmarkX get() = sin(bearing * (PI / 180).toFloat()) * far
    /** The person starts at z = 7. */
    val landmarkZ get() = 7f - cos(bearing * (PI / 180).toFloat()) * far

    companion object {
        /** Deterministically chooses one composition from [seed]. */
        fun fromSeed(seed: Long): Composition = entries[(seed.ushr(16).xor(seed) and 0x7fff_ffffL).toInt() % entries.size]

        /** Parses `peak|valley|open` or full enum names; unknown or missing returns null. */
        fun parse(raw: String?): Composition? = when (raw?.trim()?.lowercase()) {
            "peak", "tall_peak" -> TALL_PEAK
            "valley", "deep_valley" -> DEEP_VALLEY
            "open", "open_shore" -> OPEN_SHORE
            else -> null
        }
    }
}

/**
 * Arranges a world in four layers as seen from the start: something large very near, cut by the edge of the view; the
 * open stage of the subject; one landmark in the middle distance; the far ridges behind. Places are given as a bearing
 * in degrees from the first line of sight (left is negative) and metres from the person.
 */
internal class Composer(
    private val b: WorldLayout.Builder,
    private val world: WorldPlan,
    private val way: Composition,
    private val plan: PlacePlan,
    private val cancel: CancelCheck,
) {
    val paths = ArrayList<WorldPath>()
    private val random = b.random
    private val sea = world.setting == Setting.UNDERWATER
    /** Mirrors the whole composition left/right, so no two places share one silhouette (IW-87). The plan's side. */
    private val sideBias: Float = plan.heavySide.also { random.next() } // One draw, so that the picks below stay what they were.
    private val mainTreePick: Int = (random.next() * 3f).toInt().coerceIn(0, 2)
    private val focalPick: Int = (random.next() * 3f).toInt().coerceIn(0, 2)

    private fun range(from: Float, to: Float) = from + (to - from) * random.next()

    fun fill() {
        cancel.check()
        val s = sideBias
        val jit = range(-6f, 6f)
        when (way) {
            Composition.TALL_PEAK -> {
                landmark(1f)
                companions(s * (29f + jit * 0.5f) to 30f, -s * 8f to 42f, share = 0.55f)
                near(s, scaleMul = range(1.1f, 1.38f))
                story(-s * (19f + abs(jit * 0.6f)), range(20f, 25f))
                way(floatArrayOf(-s * 5f, 7f, s * 4f, 14f, s * 10f, 22f, s * 16f, 28f))
                groups(s * 34f to 17f, -s * 30f to 24f, 120f to 16f)
            }
            Composition.DEEP_VALLEY -> {
                // Place the near framing tree before the valley walls so narrow storm valleys never squeeze it out (IW-69 Point 5).
                near(s, scaleMul = range(1.08f, 1.32f))
                // Under water the valley is a gorge: something dark stands on either hand.
                if (sea) near(-s, scaleMul = 1.1f)
                // Sides that step inward, each pair farther and larger than the one before.
                slope(s * 44f, 18f, 0.32f)
                slope(-s * 38f, 19f, 0.42f)
                slope(s * 26f, 28f, 0.52f)
                slope(-s * 23f, 35f, 0.62f)
                landmark(1.2f)
                story(-s * (16f + abs(jit * 0.5f)), range(20f, 25f))
                way(floatArrayOf(s * 6f, 7f, -s * 8f, 13f, s * 7f, 21f, -s * 5f, 29f, -s * 4f, 38f))
                groups(s * 46f to 20f, -s * 44f to 22f)
            }
            Composition.OPEN_SHORE -> {
                landmark(0.85f)
                companions(-s * 38f to 35f, -s * 15f to 42f, share = 0.45f)
                near(s, scaleMul = range(1.08f, 1.32f))
                if (sea) near(-s, scaleMul = 1.05f)
                story(-s * (22f + jit * 0.4f), range(21f, 26f))
                way(floatArrayOf(s * 8f, 7f, s * 2f, 14f, -s * 12f, 19f, -s * 22f, 24f))
                groups(s * 40f to 19f, s * 55f to 24f)
            }
        }
        if (sea) gardens()
        calmBehind()
        animals()
    }

    private fun abs(v: Float) = if (v < 0f) -v else v

    private fun x(bearing: Float, far: Float) = sin(bearing * RAD) * far
    private fun z(bearing: Float, far: Float) = VIEWER_Z - cos(bearing * RAD) * far

    private fun put(kind: WorldKind, x: Float, z: Float, scale: Float, yaw: Float = atan2(-x, -z), dark: Boolean = false): Boolean {
        if (b.items.size >= b.limit) return false
        var s = scale
        if (kind == WorldKind.MOUNTAIN) {
            val maxR = (hypot(x, z) - WorldLayout.RING_OUTER) / kind.reach
            if (maxR < 0.25f) return false
            if (s > maxR) s = maxR
        }
        val y = if (kind == WorldKind.ROCK) -0.1f * s else 0f
        val item = WorldItem(kind, x, y, z, yaw, s, dark = dark)
        val r = hypot(x, z)
        // Keep the subject and the viewer's walking ring completely clear.
        if (r - item.core < b.shadow.reach) return false
        val clearance = if (kind == WorldKind.MOUNTAIN) item.reach else item.core
        if (!kind.airborne && r + clearance > WorldLayout.RING_INNER && r - clearance < WorldLayout.RING_OUTER) return false
        // Never drop a composed piece on top of an existing item (especially the design's own placements).
        if (!b.fits(item)) return false
        b.items.add(item)
        return true
    }

    /**
     * What the design itself wants to see from afar, else a mountain. Under water each way has its own: a lone pillar on a
     * rise, a great arch at the end of the gorge, a sunken boat out on the flat.
     */
    private fun landmarkKind(): WorldKind {
        world.landmark?.takeIf { if (sea) it.marine || it == WorldKind.ROCK else !it.marine }?.let { return it }
        if (sea) return when (way) {
            Composition.TALL_PEAK -> WorldKind.SCHOLAR_ROCK
            Composition.DEEP_VALLEY -> WorldKind.REEF_ARCH
            Composition.OPEN_SHORE -> WorldKind.BOAT
        }
        return (world.place.map { it.kind } + world.scatter.map { it.kind }).firstOrNull { it in BUILDINGS } ?: WorldKind.MOUNTAIN
    }

    private fun size(kind: WorldKind) = when (kind) {
        WorldKind.MOUNTAIN -> 15f
        WorldKind.REEF_ARCH -> 3.6f
        WorldKind.SCHOLAR_ROCK -> 4.2f
        WorldKind.BOAT -> 3.2f
        else -> 2.4f
    }

    private fun landmark(big: Float) {
        val kind = landmarkKind()
        // Keep underwater arch/boat landmarks closer so they stay vivid through the water mist instead of disappearing.
        val far = when {
            sea && way == Composition.DEEP_VALLEY -> 27f
            sea && way == Composition.OPEN_SHORE -> 22f
            else -> way.far
        }
        val scale = size(kind) * if (sea && way == Composition.OPEN_SHORE) 1.25f else big
        // Where the design already stands something there, the landmark steps back or aside rather than being left out.
        for (back in floatArrayOf(0f, 4f, 8f)) for (aside in floatArrayOf(0f, 7f, -7f)) {
            val bearing = -sideBias * (way.bearing + aside)
            val lx = x(bearing, far + back)
            val lz = z(bearing, far + back)
            if (if (kind == WorldKind.BOAT) put(kind, lx, lz, scale, 1.1f) else put(kind, lx, lz, scale)) return
        }
    }

    private fun companions(one: Pair<Float, Float>, two: Pair<Float, Float>, share: Float) {
        val kind = if (sea) WorldKind.ROCK else WorldKind.MOUNTAIN
        val base = if (sea) 2.6f else 15f
        put(kind, x(one.first, one.second), z(one.first, one.second), base * share)
        put(kind, x(two.first, two.second), z(two.first, two.second), base * share * 0.7f)
    }

    private fun slope(bearing: Float, far: Float, share: Float) {
        val x = x(bearing, far); val z = z(bearing, far)
        if (sea) {
            put(WorldKind.ROCK, x, z, 4f * share + 1f, range(0f, TURN), dark = share < 0.4f)
            put(WorldKind.KELP, x * 1.06f, z - 1.5f, 1f + share, range(-0.5f, 0.5f))
        } else {
            put(WorldKind.MOUNTAIN, x, z, 16f * share, range(0f, TURN))
            put(WorldKind.ROCK, x * 0.86f, z + 1.6f, 1f + 2f * share, range(0f, TURN))
        }
    }

    /**
     * Something large and dark near the edge of the view, standing cleanly OUTSIDE the walking ring (so it is never
     * silently rejected by [RING_INNER]), with a stone and tuft at its foot (IW-64 Step 2).
     */
    private fun near(side: Float, scaleMul: Float = 1f) {
        val tall = when {
            sea -> WorldKind.KELP
            world.ground == Ground.SAND -> if (mainTreePick == 0) WorldKind.POPLAR else WorldKind.TAMARISK
            else -> when (mainTreePick) {
                0 -> WorldKind.PINE
                1 -> WorldKind.WILLOW
                else -> WorldKind.PLUM
            }
        }
        val size = (if (sea) 1.35f else 1.2f) * scaleMul
        // In DEEP_VALLEY (incl. storm), bring the framing pine slightly inward so it stays visible beside the narrow valley walls (IW-69 Point 5).
        val bearing = when {
            sea -> 33f
            way == Composition.DEEP_VALLEY -> 26f
            else -> 35f
        }
        // Place just outside RING_OUTER along the sightline edge so it frames the shot without blocking the subject.
        val minR = WorldLayout.RING_OUTER + tall.reach * size * 0.55f + 0.5f
        var far = 13.5f
        while (far < 24f && hypot(x(side * bearing, far), z(side * bearing, far)) - tall.core * size < WorldLayout.RING_OUTER + 0.4f) {
            far += 1f
        }
        if (hypot(x(side * bearing, far), z(side * bearing, far)) < minR) far += 1.5f
        val nx = x(side * bearing, far)
        val nz = z(side * bearing, far)
        if (!put(tall, nx, nz, size, range(-0.4f, 0.4f), dark = true)) {
            // Try a touch farther outward so a wide companion never leaves the edge completely bare.
            val fx = x(side * (bearing + 4f), far + 2.5f)
            val fz = z(side * (bearing + 4f), far + 2.5f)
            if (!put(tall, fx, fz, size * 0.9f, range(-0.4f, 0.4f), dark = true)) return
            put(WorldKind.ROCK, fx + side * 1.1f, fz + 0.4f, 0.85f, range(0f, TURN), dark = true)
            put(if (sea) WorldKind.SEAWEED else WorldKind.SILVER_GRASS, fx - side * 0.6f, fz + 0.9f, 1.0f, range(0f, TURN), dark = sea)
            return
        }
        put(WorldKind.ROCK, nx + side * 1.1f, nz + 0.4f, 0.85f, range(0f, TURN), dark = true)
        put(if (sea) WorldKind.SEAWEED else WorldKind.SILVER_GRASS, nx - side * 0.6f, nz + 0.9f, 1.0f, range(0f, TURN), dark = sea)
    }

    /** A quiet small vignette in the middle distance between the subject and the mountains (IW-64 Step 2). */
    private fun story(bearing: Float, far: Float) {
        val sx = x(bearing, far)
        val sz = z(bearing, far)
        if (sea) {
            // A small sea-arch or scholar rock paired with coral at the edge of the open sand stage.
            val feat = if (way == Composition.DEEP_VALLEY) WorldKind.SCHOLAR_ROCK else WorldKind.REEF_ARCH
            put(feat, sx, sz, if (feat == WorldKind.REEF_ARCH) 2.2f else 2.4f, range(-0.5f, 0.5f))
            put(WorldKind.CORAL, sx + 1.4f, sz + 0.8f, 1.25f, range(0f, TURN))
            put(WorldKind.SEA_FAN, sx - 1.3f, sz + 0.7f, 1.15f, range(0f, TURN))
            return
        }
        // On land, skip adding another building if the design already placed one nearby.
        val hasBuilding = b.items.any { it.kind in BUILDINGS && hypot(it.x - sx, it.z - sz) < 10f }
        if (!hasBuilding) {
            val focal = when {
                world.ground == Ground.SAND -> if (focalPick == 0) WorldKind.SPRING else WorldKind.BEACON
                focalPick == 0 -> WorldKind.PAVILION
                focalPick == 1 -> WorldKind.PAGODA
                else -> WorldKind.HOUSE
            }
            val fScale = when (focal) {
                WorldKind.SPRING -> 1.35f
                WorldKind.BEACON -> 1.0f
                WorldKind.PAGODA -> 0.85f
                else -> 0.78f
            }
            put(focal, sx, sz, fScale, atan2(-sx, -sz) * 0.4f)
        }
        val tree = if (world.ground == Ground.SAND) WorldKind.POPLAR else WorldKind.PINE
        put(tree, sx + (if (bearing > 0) 2.6f else -2.6f), sz - 1.2f, 0.95f, range(0f, TURN))
        put(if (world.ground == Ground.SAND) WorldKind.TAMARISK else WorldKind.PLUM, sx + (if (bearing > 0) -2.4f else 2.4f), sz + 0.9f, 0.85f, range(0f, TURN))
        put(WorldKind.ROCK, sx + (if (bearing > 0) 1.6f else -1.6f), sz + 1.6f, 0.8f, range(0f, TURN))
    }

    /** Clumped coral gardens on the sides of the open sand stage so underwater feels alive without filling the middle. */
    private fun gardens() {
        val spots = listOf(-26f to 15f, 24f to 18f, -15f to 23f)
        val palette = listOf(WorldKind.CORAL, WorldKind.PLATE_CORAL, WorldKind.SEA_FAN, WorldKind.STARFISH)
        for ((idx, spot) in spots.withIndex()) {
            cancel.check()
            val cx = x(spot.first, spot.second)
            val cz = z(spot.first, spot.second)
            put(WorldKind.ROCK, cx, cz, range(0.9f, 1.4f), range(0f, TURN))
            for (i in 0 until 6) {
                val a = i * 1.15f + idx
                val d = 1.0f + (i % 3) * 0.85f
                val k = palette[(i + idx) % palette.size]
                put(k, cx + cos(a) * d, cz + sin(a) * d, range(0.85f, 1.4f), range(0f, TURN))
            }
        }
    }

    /** A path for the eye, bending past the subject to the landmark, with a few low stones beside it. */
    private fun way(stops: FloatArray) {
        val points = ArrayList<Float>()
        for (i in 0 until stops.size / 2 - 1) {
            val ax = x(stops[i * 2], stops[i * 2 + 1]); val az = z(stops[i * 2], stops[i * 2 + 1])
            val bx = x(stops[i * 2 + 2], stops[i * 2 + 3]); val bz = z(stops[i * 2 + 2], stops[i * 2 + 3])
            val steps = (hypot(bx - ax, bz - az) / STEP).toInt().coerceAtLeast(1)
            for (s in 0 until steps) {
                val t = s.toFloat() / steps
                var px = ax + (bx - ax) * t; var pz = az + (bz - az) * t
                // Round the subject, not through it.
                val d = hypot(px, pz)
                val clear = b.shadow.reach + 1.2f
                if (d < clear) {
                    val k = clear / d.coerceAtLeast(0.1f)
                    px *= k; pz *= k
                }
                points.add(px); points.add(pz)
            }
        }
        paths.add(WorldPath(points.toFloatArray(), 1.3f))
        for (i in 6 until points.size / 2 step 7) {
            val side = if (i % 2 == 0) 1.3f else -1.4f
            put(WorldKind.ROCK, points[i * 2] + side, points[i * 2 + 1], range(0.2f, 0.45f), range(0f, TURN))
        }
    }

    /** Few kinds in big groups of very different sizes: the three the design asked for most. */
    private fun groups(vararg spots: Pair<Float, Float>) {
        val kinds = world.scatter.filter { !it.kind.airborne && !it.kind.schooling && it.kind != WorldKind.MOUNTAIN && it.kind !in BUILDINGS }
            .sortedByDescending { it.count }.map { it.kind }.take(spots.size)
            .ifEmpty { listOf(if (sea) WorldKind.CORAL else if (world.ground == Ground.SAND) WorldKind.TAMARISK else WorldKind.PINE) }
        for ((n, spot) in spots.withIndex()) {
            cancel.check()
            val kind = kinds[n % kinds.size]
            val cx = x(spot.first, spot.second); val cz = z(spot.first, spot.second)
            val count = if (kind.reach > 1.5f) 5 else 14
            for (i in 0 until count) {
                // One large in the middle, ever smaller outward.
                val scale = 1.5f - i * (1f / count)
                for (attempt in 0 until 8) {
                    val r = kind.core * (0.9f * i.coerceAtMost(6) + attempt * 0.5f) * range(0.7f, 1.1f)
                    val a = i * 2.4f + attempt
                    val item = WorldItem(kind, cx + cos(a) * r, 0f, cz + sin(a) * r, range(0f, TURN), scale)
                    if (hypot(item.x, item.z) - item.reach < WorldLayout.RING_OUTER) continue
                    if (b.fits(item)) { b.items.add(item); break }
                }
            }
        }
    }

    /** Behind the person it is quiet, not bare. */
    private fun calmBehind() {
        val low = if (sea) WorldKind.SEA_GRASS else if (world.ground == Ground.SAND) WorldKind.CAMEL_THORN else WorldKind.SILVER_GRASS
        for (bearing in floatArrayOf(148f, 172f, 205f)) for (i in 0 until 5) {
            val far = 7f + range(0f, 3f)
            val at = bearing + range(-9f, 9f)
            val item = WorldItem(low, x(at, far), 0f, z(at, far), range(0f, TURN), range(0.7f, 1.2f))
            if (b.fits(item)) b.items.add(item)
        }
    }

    private fun animals() {
        if (!sea) return
        b.school(WorldKind.SMALL_FISH, 7, 1)
        b.school(WorldKind.SMALL_FISH, 7, 2)
        b.school(WorldKind.STRIPED_FISH, 7, 3)
        b.school(WorldKind.KOI, 4, 4)
    }

    companion object {
        const val VIEWER_Z = 7f
        /** The thing in front: metres from the person, the degrees it likes and the most that are still in view. */
        const val NEAR = 6f
        const val STEP = 0.5f
        const val TURN = (2 * PI).toFloat()
        const val RAD = (PI / 180).toFloat()
        val BUILDINGS = setOf(WorldKind.PAGODA, WorldKind.PAVILION, WorldKind.HOUSE, WorldKind.GATE, WorldKind.HUT, WorldKind.BEACON, WorldKind.GROTTO)
    }
}

/**
 * How far the ground [item] stands on reaches toward ([dx], [dz]), at [share] of its kind's size. A drawn thing is
 * stretched along the world's axes to the drawn width and depth, so its foot is an ellipse, not a circle. A drawn
 * mountain's foot runs out thin over its outer part, where nothing is in the way.
 */
internal fun footToward(item: WorldItem, share: Float, dx: Float, dz: Float, margin: Float = 0f): Float {
    val solid = if (item.drawnScenery && item.kind == WorldKind.MOUNTAIN) share * THIN_FOOT else share
    val wide = solid * item.scale * item.widthScale + margin
    val deep = solid * item.scale * item.depthScale + margin
    if (wide == deep) return wide
    val length = hypot(dx, dz)
    if (length < 1e-4f) return minOf(wide, deep)
    return length / hypot(dx / wide, dz / deep)
}

/** The clear ground before the drawing. Close answers still live to either side. */
internal fun sceneryApproach(x: Float, z: Float, reach: Float): Boolean {
    val ahead = WorldLayout.VIEWER_Z - z
    return ahead + reach > 0f && ahead - reach < SCENERY_FOOT &&
        kotlin.math.abs(x) < SCENERY_FOOT * SCENERY_SLOPE + reach
}

internal fun sceneryPocket(x: Float, z: Float, reach: Float) =
    hypot(x - 0.7f, z - (WorldLayout.VIEWER_Z - 1f)) < 0.6f + reach

private const val SCENERY_FOOT = 5.5f
private val SCENERY_SLOPE = kotlin.math.tan(40f * (PI / 180).toFloat())
private val SCENERY_RISE = kotlin.math.tan(42f * (PI / 180).toFloat())
private const val EYE_HEIGHT = 1.6f
/** Where a crag's foot begins to run out into the ground, as a part of its radius (see Mountains). */
private const val THIN_FOOT = 0.76f
private val PEAK_VIEW_SLOPE = tan(25f * (PI / 180).toFloat())
/** As far to the side as anything drawn is moved, so that it stays in view. */
private val SIDE_SLOPE = tan(50f * (PI / 180).toFloat())
private const val FLYER_AHEAD = 3f
/** How far outside the outermost summit a tall thing stands, as a slope seen from the visitor. */
private const val SUMMIT_MARGIN = 0.15f

internal fun mountainSubject(items: List<WorldItem>): List<Int> {
    val tallest = items.maxByOrNull { it.kind.height * it.scale } ?: return emptyList()
    if (tallest.kind != WorldKind.MOUNTAIN || tallest.scale - EYE_HEIGHT < SCENERY_FOOT * SCENERY_RISE) {
        return emptyList()
    }
    return items.indices.filter { items[it].kind == WorldKind.MOUNTAIN }
}

internal fun inMountainForeground(item: WorldItem, peakDepth: Float): Boolean {
    if (peakDepth <= 0f) return false
    val depth = WorldLayout.VIEWER_Z - item.z
    return depth + item.reach > 0f && depth - item.reach < peakDepth &&
        abs(item.x) - item.reach < (depth + item.reach) * PEAK_VIEW_SLOPE
}

private fun mountainWidth(mesh: ItemMesh, height: Float): Float {
    var left = Float.POSITIVE_INFINITY
    var right = Float.NEGATIVE_INFINITY
    val waist = height / 2f
    for (piece in mesh.pieces) {
        val (points, triangles) = piece.mesh.let { it.positions to it.indices }
        for (t in triangles.indices) {
            val a = triangles[t] * 3
            val b = triangles[if (t % 3 == 2) t - 2 else t + 1] * 3
            val ay = points[a + 1]
            val by = points[b + 1]
            if ((ay < waist) == (by < waist)) continue
            val x = points[a] + (points[b] - points[a]) * ((waist - ay) / (by - ay))
            left = minOf(left, x)
            right = maxOf(right, x)
        }
    }
    return right - left
}

/** The painted outline in world axes before the group is positioned. */
private class SceneryExtent(
    val item: WorldItem, val outline: FloatArray, val peak: FloatArray,
    val waist: Float, val minimumWidthScale: Float, val cloudSize: Pair<Float, Float>?, val budgetedFront: Float,
    /** A peak's rock at every detail level: x, and the z nearest the viewer of the triangles that reach it. */
    val solid: FloatArray,
) {
    // Keep the height of landmarks whose scale invites the visitor to look up.
    val grand = peak[1] - EYE_HEIGHT >= SCENERY_FOOT * SCENERY_RISE
}

internal fun composeScenery(
    items: List<WorldItem>, peaks: List<Int>, world: WorldPlan, land: Land, seed: Long, cancel: CancelCheck,
    mountainMeshes: MountainMeshes = MountainMeshes(),
): List<WorldItem> {
    if (items.isEmpty()) return items
    val habitat = when {
        world.setting == Setting.UNDERWATER -> WorldHabitat.SEA
        world.ground == Ground.SAND -> WorldHabitat.DESERT
        else -> WorldHabitat.LAND
    }
    val mountainScene = peaks.isNotEmpty()
    val extents = placedItems(items, seed).map { p ->
        cancel.check()
        val i = if (mountainScene && p.item.kind == WorldKind.MOUNTAIN) p.item.copy(yaw = 0f) else p.item
        val isPeak = mountainScene && i.kind == WorldKind.MOUNTAIN
        val measureLevel = if (isPeak) 0 else 1
        // Composition measures the mountain before the waterfall is painted on it.
        val mesh = if (i.kind == WorldKind.MOUNTAIN) mountainMeshes.mesh(p, measureLevel, habitat, waterfall = false)
            else WorldKit.build(i.kind, p.variant, measureLevel, p.seed, habitat, drawn = true)
        val c = cos(i.yaw) * i.scale
        val s = sin(i.yaw) * i.scale
        val solids = mesh.pieces.map { it.mesh.positions } +
            if (isPeak) emptyList() else mesh.foliage.map { it.positions }
        val parts = solids.ifEmpty { mesh.sheets.map { it.positions } }
        val outline = FloatArray(parts.sumOf { it.size / 3 * 2 })
        val peak = floatArrayOf(0f, i.y, 0f)
        var n = 0
        for (pos in parts) for (v in pos.indices step 3) {
            val x = pos[v] * c + pos[v + 2] * s
            val z = pos[v + 2] * c - pos[v] * s
            outline[n++] = x
            outline[n++] = z
            val y = i.y + pos[v + 1] * i.scale
            if (y > peak[1]) { peak[0] = x; peak[1] = y; peak[2] = z }
        }
        val waist = if (isPeak) mountainWidth(mesh, (peak[1] - i.y) / i.scale) * i.scale else 0f
        var budgetedFront = 0f
        var solid = FloatArray(0)
        val minimumWidthScale = if (isPeak) (0..WorldKit.COARSEST).maxOf { level ->
            cancel.check()
            val crag = mountainMeshes.mesh(p, level, habitat, waterfall = false)
            val points = crag.pieces.map { it.mesh.positions }
            budgetedFront = maxOf(budgetedFront, points.maxOf { vertices ->
                vertices.indices.step(3).maxOf { vertices[it + 2] * i.scale }
            })
            for (piece in crag.pieces) solid += solidPlan(piece.mesh.positions, piece.mesh.indices, i.scale)
            val high = points.maxOf { vertices -> vertices.indices.step(3).maxOf { vertices[it + 1] } }
            0.555f * high / mountainWidth(crag, high).coerceAtLeast(0.01f)
        } else 1f
        val cloudSize = if (mountainScene && i.kind == WorldKind.CLOUD) {
            val points = mesh.sheets.single().positions
            val xs = points.indices.step(3).map { points[it] }
            val ys = points.indices.step(3).map { points[it + 1] }
            (xs.max() - xs.min()) * i.scale to (ys.max() - ys.min()) * i.scale
        } else null
        SceneryExtent(i, outline, peak, waist, minimumWidthScale, cloudSize, budgetedFront, solid)
    }
    val mountains = peaks.map { extents[it] }
    val grounded = if (mountains.size > 1) mountains else extents.filterNot { it.item.kind.airborne }.ifEmpty { extents }
    val center = (grounded.minOf { it.item.x } + grounded.maxOf { it.item.x }) / 2f
    val nearest = grounded.maxOf { it.item.z }
    val main = mountains.ifEmpty { grounded }.maxBy { it.peak[1] }
    val span = nearest - grounded.minOf { it.item.z }
    var width = 1f
    var depth = minOf(1f, SCENERY_FOOT / span.coerceAtLeast(SCENERY_FOOT))
    var shiftX = 0f
    fun x(e: SceneryExtent) = (e.item.x - center) * width + shiftX
    fun ahead(e: SceneryExtent) = (nearest - e.item.z) * depth
    fun wideScale(e: SceneryExtent): Float {
        if (e !in mountains) return if (e.grand) width.coerceAtMost(1f) else 1f
        return maxOf(e.minimumWidthScale, width.coerceAtMost(1f))
    }

    fun deepScale(e: SceneryExtent) = when {
        e in mountains -> depth.coerceIn(0.65f, 1f)
        e.grand -> depth.coerceAtMost(1f)
        else -> 1f
    }

    fun frontOffset(foot: List<SceneryExtent>): Float {
        var front = Float.NEGATIVE_INFINITY
        for (e in foot) {
            val x = x(e); val ahead = ahead(e)
            val wide = wideScale(e); val deep = deepScale(e)
            for (v in e.outline.indices step 2) {
                val side = x + e.outline[v] * wide
                val approach = kotlin.math.sqrt((SCENERY_FOOT * SCENERY_FOOT - side * side).coerceAtLeast(0f))
                front = maxOf(front, maxOf(approach, 3f) - ahead + e.outline[v + 1] * deep)
            }
        }
        return front
    }

    // Each update uses the angles at the viewer, allowing nearer pieces to fill more of the view.
    repeat(14) {
        val front = frontOffset(grounded).coerceAtLeast(0f)
        var left = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var leftDepth = SCENERY_FOOT
        var rightDepth = SCENERY_FOOT
        for (e in grounded) {
            val x = x(e); val ahead = ahead(e) + front
            val wide = wideScale(e); val deep = deepScale(e)
            for (v in e.outline.indices step 2) {
                val z = ahead - e.outline[v + 1] * deep
                val bearing = (x + e.outline[v] * wide) / z
                if (bearing < left) { left = bearing; leftDepth = z }
                if (bearing > right) { right = bearing; rightDepth = z }
            }
        }
        shiftX -= 0.7f * (left + right) / (1f / leftDepth + 1f / rightDepth)
        if (grounded.size > 1 || main.grand) {
            val correction = 2f * SCENERY_SLOPE / (right - left).coerceAtLeast(0.05f)
            width = (width * kotlin.math.sqrt(correction)).coerceIn(0.04f, 4f)
        }
        if (main.grand) {
            val peakX = x(main) + main.peak[0] * wideScale(main)
            val peakDepth = ahead(main) + front - main.peak[2] * deepScale(main)
            val targetRange = (main.peak[1] - EYE_HEIGHT) / SCENERY_RISE
            depth = (depth * kotlin.math.sqrt(targetRange / hypot(peakX, peakDepth))).coerceIn(0.04f, 4f)
        }
    }
    val front = if (mountains.isEmpty()) frontOffset(grounded).coerceAtLeast(0f) else frontOffset(mountains)
    val arranged = extents.associateWith { e ->
        e.item.copy(x = x(e), z = WorldLayout.VIEWER_Z - ahead(e) - front,
            widthScale = wideScale(e), depthScale = deepScale(e))
    }.toMutableMap()
    if (mountains.size == 1) {
        val peak = mountains.single()
        arranged[peak] = frameSinglePeak(peak, arranged.getValue(peak), land)
    } else if (mountains.size > 1) {
        spaceSummits(mountains, arranged)
    }
    if (mountains.isNotEmpty()) stageMountainScenery(extents, mountains, land, arranged, cancel)
    return extents.map { arranged.getValue(it) }
}

private const val CLOUD_FACE_NEAR = 5f
private const val CLOUD_FACE_FAR = 5.8f

/** Forward shifts measured from the same opaque grain geometry that supplies a scenery touch target. */
private class CloudFaceLimits(val clear: Float, val preferred: Float, val reachable: Float) {
    val fits get() = reachable <= clear
}

internal fun approachCloudScenery(
    items: List<WorldItem>, offshore: List<Int>, land: Land, seed: Long, cancel: CancelCheck,
    mountainMeshes: MountainMeshes = MountainMeshes(),
): List<WorldItem> {
    if (offshore.isEmpty()) return items
    val approach = items.none { !it.adrift && SkyPlan.grounded(it) }
    val placements = placedItems(items, seed)
    val meshes = offshore.filter { approach || items[it].waterfall }.associateWith { i ->
        val p = placements[i]
        (0..WorldKit.COARSEST).map { level ->
            cancel.check()
            if (p.item.kind == WorldKind.MOUNTAIN) mountainMeshes.mesh(p, level, WorldHabitat.LAND)
            else WorldKit.build(p.item.kind, p.variant, level, p.seed, WorldHabitat.LAND, drawn = true, waterfall = p.item.waterfall)
        }
    }
    val posed = items.toMutableList()
    if (approach) {
        var side = 0f
        fun atDepth(item: WorldItem, depth: Float) = item.copy(
            x = item.x + side,
            z = WorldLayout.VIEWER_Z + (item.z - WorldLayout.VIEWER_Z) * depth,
            depthScale = item.depthScale * depth,
        )
        fun limits(depth: Float): CloudFaceLimits {
            val faces = meshes.map { (i, levels) -> cloudFaceLimits(atDepth(items[i], depth), levels, land) }
            return CloudFaceLimits(faces.minOf { it.clear }, faces.minOf { it.preferred }, faces.minOf { it.reachable })
        }
        var depth = 1f
        var face = limits(depth)
        if (!face.fits && !limits(0f).fits) {
            // A wide drawing can leave both sides outside reach. Centre the closest placement that offers a face.
            for (i in offshore.sortedBy { abs(items[it].x) }) {
                cancel.check()
                side = -items[i].x
                if (limits(0f).fits) break
                side = 0f
            }
            face = limits(depth)
        }
        // A long skirt can reach the rim while the face is still too far away. Keep as much drawn depth as fits.
        if (!face.fits) {
            var tooDeep = depth
            var fits = 0f
            repeat(8) {
                cancel.check()
                val choice = (tooDeep + fits) / 2f
                val candidate = limits(choice)
                if (candidate.fits) {
                    fits = choice
                    face = candidate
                } else tooDeep = choice
            }
            if (fits > 0f) depth = fits
        }
        val shift = maxOf(face.preferred, face.reachable).coerceAtMost(face.clear)
        if (shift.isFinite()) for (i in offshore) {
            val item = atDepth(items[i], depth)
            posed[i] = SkyPlan.clearSummitRim(item.copy(z = item.z + shift), land)
        }
    }
    for ((i, levels) in meshes) {
        val item = posed[i]
        if (item.kind != WorldKind.MOUNTAIN || !item.waterfall) continue
        // The waterfall is painted on local +z. Account for the stretch applied after rotation.
        val toward = atan2(-item.x / item.widthScale, (WorldLayout.VIEWER_Z - item.z) / item.depthScale)
        val facing = item.copy(yaw = toward)
        val turned = cloudFaceLimits(facing, levels, land)
        if (0f in turned.reachable..turned.clear) posed[i] = facing
    }
    return posed
}

private fun cloudFaceLimits(item: WorldItem, meshes: List<ItemMesh>, land: Land): CloudFaceLimits {
    val c = cos(item.yaw)
    val s = sin(item.yaw)
    val middle = (CLOUD_FACE_NEAR + CLOUD_FACE_FAR) / 2f
    var clear = Float.POSITIVE_INFINITY
    var preferred = Float.POSITIVE_INFINITY
    var reachable = Float.NEGATIVE_INFINITY
    for (mesh in meshes) {
        var levelReach = Float.POSITIVE_INFINITY
        val points = mesh.pieces.filterNot { it.clear }.map { it.mesh.positions } + mesh.foliage.map { it.positions }
        for (positions in points) for (v in positions.indices step 3) {
            val x = (positions[v] * c + positions[v + 2] * s) * item.scale * item.widthScale + item.x
            val y = positions[v + 1] * item.heightScale * item.scale + item.y
            val z = (positions[v + 2] * c - positions[v] * s) * item.scale * item.depthScale + item.z
            val ahead = WorldLayout.VIEWER_Z - z
            // Keep the skirt past the nominal rim, even where it is too low to offer a touch face.
            clear = minOf(clear, ahead - sqrt((land.level * land.level - x * x).coerceAtLeast(0f)))
            if (y < TouchWorld.FACE_LOW) continue
            val dy = y - SkyPlan.VIEWER_Y
            val across = x * x + dy * dy
            // Solve x² + dy² + (ahead - shift)² = range² on the forward side of the visitor.
            if (across < CLOUD_FACE_NEAR * CLOUD_FACE_NEAR) clear = minOf(clear, ahead - sqrt(CLOUD_FACE_NEAR * CLOUD_FACE_NEAR - across))
            if (across < middle * middle) preferred = minOf(preferred, ahead - sqrt(middle * middle - across))
            if (across < CLOUD_FACE_FAR * CLOUD_FACE_FAR) {
                val depth = sqrt(CLOUD_FACE_FAR * CLOUD_FACE_FAR - across)
                if (depth >= TouchWorld.FACE_AHEAD) levelReach = minOf(levelReach, ahead - depth)
            }
        }
        // The triangle budget can choose any level. Every level needs a face in range.
        reachable = maxOf(reachable, levelReach)
    }
    return CloudFaceLimits(clear, preferred, reachable)
}

private fun solidPlan(positions: FloatArray, indices: IntArray, scale: Float): FloatArray {
    val near = FloatArray(positions.size / 3) { positions[it * 3 + 2] }
    for (i in indices.indices step 3) {
        val z = maxOf(positions[indices[i] * 3 + 2], positions[indices[i + 1] * 3 + 2], positions[indices[i + 2] * 3 + 2])
        for (k in i until i + 3) near[indices[k]] = maxOf(near[indices[k]], z)
    }
    return FloatArray(near.size * 2) { (if (it % 2 == 0) positions[it / 2 * 3] else near[it / 2]) * scale }
}

/** Centre the summit while keeping the first slope within reach. */
private fun frameSinglePeak(e: SceneryExtent, item: WorldItem, land: Land): WorldItem {
    val target = ((e.peak[1] - EYE_HEIGHT) / SCENERY_RISE).coerceAtLeast(SCENERY_FOOT)
    val x = -e.peak[0] * item.widthScale
    fun approachArc(v: Int): Float {
        val side = x + e.outline[v] * item.widthScale
        if (abs(side) >= SCENERY_FOOT) return Float.NEGATIVE_INFINITY
        return kotlin.math.sqrt(SCENERY_FOOT * SCENERY_FOOT - side * side)
    }

    var depthScale = 2.2f
    for (v in e.outline.indices step 2) {
        val forwardFromSummit = e.outline[v + 1] - e.peak[2]
        if (forwardFromSummit <= 0f) continue
        depthScale = minOf(depthScale, (target - approachArc(v)) / forwardFromSummit)
    }
    depthScale = depthScale.coerceAtLeast(0.2f)
    val front = e.outline.indices.step(2).maxOf { v -> approachArc(v) + e.outline[v + 1] * depthScale }
    val placed = item.copy(x = x, z = WorldLayout.VIEWER_Z - front, depthScale = depthScale)
    // The near foot reaches the level entrance. A dip under the far skirt must not bury that face.
    val dipped = WorldLayout.stand(placed, land).y - placed.y
    return placed.copy(y = placed.y - minOf(0f, dipped))
}

/** Spread the summits in the picture, where near skirts would otherwise use the entire width budget. */
private fun spaceSummits(mountains: List<SceneryExtent>, arranged: MutableMap<SceneryExtent, WorldItem>) {
    val ordered = mountains.sortedBy { it.item.x }
    val middle = ordered.lastIndex / 2
    val center = ordered[middle]
    val centerItem = arranged.getValue(center)
    val centerDepth = WorldLayout.VIEWER_Z - centerItem.z - center.peak[2] * centerItem.depthScale
    val centerHeight = center.peak[1] - center.item.y

    fun peakDepth(e: SceneryExtent, item: WorldItem): Float {
        val drawnDepth = WorldLayout.VIEWER_Z - item.z - e.peak[2] * item.depthScale
        val height = e.peak[1] - e.item.y
        val minimum = centerDepth * kotlin.math.sqrt((height / centerHeight).coerceAtMost(1f))
        val recession = center.item.z - e.item.z
        return maxOf(drawnDepth, minimum, centerDepth + recession)
    }
    val depths = ordered.map { peakDepth(it, arranged.getValue(it)) }
    val slopes = ordered.mapIndexed { i, e ->
        val item = arranged.getValue(e)
        (item.x + e.peak[0] * item.widthScale) / depths[i]
    }.toMutableList()
    val halfWidths = ordered.mapIndexed { i, e ->
        e.waist * arranged.getValue(e).widthScale / (2f * depths[i])
    }
    for (i in middle + 1..ordered.lastIndex) {
        slopes[i] = maxOf(slopes[i], slopes[i - 1] + halfWidths[i - 1] + halfWidths[i])
    }
    for (i in middle - 1 downTo 0) {
        slopes[i] = minOf(slopes[i], slopes[i + 1] - halfWidths[i + 1] - halfWidths[i])
    }
    val axis = (slopes[middle] + slopes[ordered.size / 2]) / 2f
    for ((i, e) in ordered.withIndex()) {
        val item = arranged.getValue(e)
        val slope = slopes[i] - axis
        val x = slope * depths[i] - e.peak[0] * item.widthScale
        val z = WorldLayout.VIEWER_Z - depths[i] - e.peak[2] * item.depthScale
        val rayLength = hypot(slope, 1f)
        var retreat = 0f
        for (v in e.outline.indices step 2) {
            val side = x + e.outline[v] * item.widthScale
            val forward = WorldLayout.VIEWER_Z - z - e.outline[v + 1] * item.depthScale
            val across = (side - slope * forward) / rayLength
            val along = (side * slope + forward) / rayLength
            val arc = kotlin.math.sqrt((SCENERY_FOOT * SCENERY_FOOT - across * across).coerceAtLeast(0f))
            retreat = maxOf(retreat, (arc - along) / rayLength, 3f - forward)
        }
        arranged[e] = item.copy(x = x + slope * retreat, z = z - retreat)
    }
}

private fun stageMountainScenery(
    extents: List<SceneryExtent>, mountains: List<SceneryExtent>, land: Land,
    arranged: MutableMap<SceneryExtent, WorldItem>, cancel: CancelCheck,
) {
    val main = mountains.maxBy { it.peak[1] }
    val summit = WorldLayout.stand(arranged.getValue(main), land)
    val peakRange = hypot(summit.x + main.peak[0] * summit.widthScale,
        WorldLayout.VIEWER_Z - summit.z - main.peak[2] * summit.depthScale)
    val summitY = main.peak[1] + summit.y - main.item.y
    val lowSlope = tan(atan((summitY - EYE_HEIGHT).coerceAtLeast(0.5f) / peakRange) / 3f)

    // The rows end at the solid rock of the near peaks; the thin foot that runs out before it is free to stand on.
    val foot = mountains.minOf {
        val m = arranged.getValue(it)
        WorldLayout.VIEWER_Z - m.z - it.budgetedFront * THIN_FOOT * m.depthScale
    }.coerceAtLeast(SCENERY_FOOT)
    val summits = mountains.map {
        val m = arranged.getValue(it)
        (m.x + it.peak[0] * m.widthScale) / (WorldLayout.VIEWER_Z - m.z - it.peak[2] * m.depthScale)
    }

    val rocks = mountains.map { arranged.getValue(it) to it.solid }

    val props = extents.filter { !it.item.kind.airborne && it !in mountains }
        .sortedBy { abs(arranged.getValue(it).x) }
    val placed = ArrayList<WorldItem>()
    val axis = (mountains.minOf { it.item.x } + mountains.maxOf { it.item.x }) / 2f
    for (e in props) {
        cancel.check()
        val item = arranged.getValue(e)
        val side = when {
            e.item.x < axis -> -1f
            e.item.x > axis -> 1f
            placed.count { it.x < 0f } < placed.count { it.x > 0f } -> -1f
            else -> 1f
        }
        val moved = stagePeakProp(e, item.copy(widthScale = 1f, depthScale = 1f), side, foot, lowSlope, summits,
            rocks, placed, land, cancel)
        placed.add(moved)
        arranged[e] = moved
    }

    for (e in extents) {
        cancel.check()
        if (!e.item.kind.airborne || e.item.kind == WorldKind.CLOUD) continue
        val item = arranged.getValue(e)
        val depth = maxOf(WorldLayout.VIEWER_Z - item.z, abs(item.x) / SIDE_SLOPE, FLYER_AHEAD + item.reach)
        arranged[e] = item.copy(z = WorldLayout.VIEWER_Z - depth)
    }

    // x, y, width and height of the cloud banks already laid
    val banks = ArrayList<FloatArray>()
    // Summits from left to right as the visitor sees them: x, z, and half the drawn width at the waist.
    val tops = mountains.map {
        val m = arranged.getValue(it)
        floatArrayOf(m.x + it.peak[0] * m.widthScale, m.z + it.peak[2] * m.depthScale, it.waist * m.widthScale / 2f)
    }
    val order = mountains.indices.sortedBy { tops[it][0] / (WorldLayout.VIEWER_Z - tops[it][1]) }
    for (e in extents) {
        cancel.check()
        val (cloudWidth, cloudHeight) = e.cloudSize ?: continue
        val host = mountains.indices.minBy { abs(e.item.x - mountains[it].item.x) }
        val peak = arranged.getValue(mountains[host])
        val waist = (mountains[host].peak[1] - peak.y) / 2f
        val widthRatio = minOf(1f, 2f * waist / cloudWidth)
        // Mist never lies on a face. It stands in a gap between two peaks, as deep as the farther one, so that the
        // rock hides where it runs into them; beside a lone peak, behind its front.
        val side = if (e.item.x < mountains[host].item.x) -1f else 1f
        val gap = order.zipWithNext().minByOrNull { (a, b) ->
            abs(e.item.x - (mountains[a].item.x + mountains[b].item.x) / 2f)
        }
        val x: Float
        val z: Float
        if (gap != null) {
            val (a, b) = gap
            x = (tops[a][0] + tops[b][0]) / 2f
            z = minOf(tops[a][1], tops[b][1])
        } else {
            x = tops[host][0] + side * tops[host][2]
            z = tops[host][1]
        }
        val width = cloudWidth * widthRatio
        val heightScale = minOf(1f, width / (5f * cloudHeight))
        val height = cloudHeight * heightScale
        // Two banks never lie in one place: a further one goes a step above the waist, the next one below it.
        val level = WorldLayout.stand(peak, land).y + waist
        var y = level
        var step = 0
        while (banks.any { abs(it[0] - x) < (it[2] + width) / 4f && abs(it[1] - y) < minOf(it[3], height) / 2f }) {
            step++
            y = level + (step + 1) / 2 * height * 0.6f * if (step % 2 == 1) 1f else -1f
        }
        banks.add(floatArrayOf(x, y, width, height))
        arranged[e] = e.item.copy(
            x = x,
            y = y,
            z = z,
            widthScale = widthRatio,
            depthScale = widthRatio,
            heightScale = heightScale,
        )
    }
}

private fun stagePeakProp(
    extent: SceneryExtent, item: WorldItem, side: Float, foot: Float, lowSlope: Float,
    summits: List<Float>, rocks: List<Pair<WorldItem, FloatArray>>, placed: List<WorldItem>, land: Land,
    cancel: CancelCheck,
): WorldItem {
    val preferred = (WorldLayout.VIEWER_Z - item.z).coerceIn(minOf(item.reach + 3f, foot), foot)
    // A building stands clear of the rock with its whole outline. Trees and stones may lean on it, as they grow.
    val building = item.kind in Composer.BUILDINGS
    val west = if (building) extent.outline.indices.step(2).minOf { extent.outline[it] } else -item.core
    val east = if (building) extent.outline.indices.step(2).maxOf { extent.outline[it] } else item.core
    val behind = if (building) -extent.outline.indices.step(2).minOf { extent.outline[it + 1] } else 0f
    fun slot(depth: Float, flank: Float, clearSummits: Boolean): WorldItem? {
        val z = WorldLayout.VIEWER_Z - depth
        val last = depth * SIDE_SLOPE
        fun edge(slope: Float) = extent.outline.indices.step(2).maxOf {
            (depth - extent.outline[it + 1]) * slope - flank * extent.outline[it]
        }
        val approach = extent.outline.indices.step(2).maxOf {
            val ahead = depth - extent.outline[it + 1]
            if (abs(ahead) >= SCENERY_FOOT) Float.NEGATIVE_INFINITY
            else kotlin.math.sqrt(SCENERY_FOOT * SCENERY_FOOT - ahead * ahead) - flank * extent.outline[it]
        }
        // Allow for a different foliage silhouette at the renderer's detail level.
        val generousEdge = depth * PEAK_VIEW_SLOPE + item.reach * hypot(1f, PEAK_VIEW_SLOPE)
        val first = maxOf(edge(PEAK_VIEW_SLOPE), minOf(last, generousEdge), approach)
        if (first > last) return null
        // How far each rock reaches to the left and to the right, as far out as this thing does. It is not round,
        // and a coarser one can be wider. Up to the foot only a building has to mind it.
        val taken = if (!building && depth <= foot) emptyList() else rocks.mapNotNull { (m, solid) ->
            var left = Float.POSITIVE_INFINITY
            var right = Float.NEGATIVE_INFINITY
            for (i in solid.indices step 2) {
                val ahead = WorldLayout.VIEWER_Z - m.z - solid[i + 1] * m.depthScale * THIN_FOOT
                if (building && ahead > depth + behind) continue
                val x = m.x + solid[i] * m.widthScale * THIN_FOOT
                left = minOf(left, x)
                right = maxOf(right, x)
            }
            if (left > right) null else left..right
        }
        val wanted = abs(item.x).coerceIn(first, last)
        val gaps = placed.mapNotNull {
            val dz = abs(z - it.z)
            val separation = item.core + it.core + 0.01f
            if (dz >= separation) null else {
                val dx = kotlin.math.sqrt(separation * separation - dz * dz)
                (flank * it.x - dx) to (flank * it.x + dx)
            }
        }
        val summitSlope = summits.maxOf { flank * it }
        val outer = edge(summitSlope.coerceAtLeast(PEAK_VIEW_SLOPE))
        val margin = edge((summitSlope + SUMMIT_MARGIN).coerceAtLeast(PEAK_VIEW_SLOPE))
        fun tall(x: Float): Boolean {
            val moved = item.copy(x = flank * x, z = z)
            val top = extent.peak[1] + WorldLayout.stand(moved, land).y - extent.item.y
            return top - EYE_HEIGHT > (hypot(x, depth) - item.reach) * lowSlope
        }
        val target = if (tall(wanted)) margin.coerceIn(first, last).coerceAtLeast(wanted) else wanted
        val beside = if (!building) emptyList() else
            taken.flatMap { listOf(flank * (it.start - east - 0.01f), flank * (it.endInclusive - west + 0.01f)) }
        val candidates = listOf(target, wanted, first, last, margin, outer) + beside +
            gaps.flatMap { listOf(it.first, it.second) }
        for (x in candidates.sortedBy { abs(it - target) }) {
            if (x !in first..last || gaps.any { (left, right) -> x > left && x < right }) continue
            if (clearSummits && x < outer && tall(x)) continue
            // A thing stands beside the rock, never in it.
            if (taken.any { flank * x + east > it.start && flank * x + west < it.endInclusive }) continue
            return item.copy(x = flank * x, z = z)
        }
        return null
    }

    // Start with the drawn side and depth, then try the other side and nearby rows.
    val shallow = SCENERY_FOOT / hypot(1f, SIDE_SLOPE)
    val depths = listOf(preferred) + (0..12).map { shallow + (foot - shallow) * it / 12f }
        .sortedBy { abs(it - preferred) }
    for (clearSummits in listOf(true, false)) for (depth in depths) {
        cancel.check()
        val moved = slot(depth, side, clearSummits) ?: slot(depth, -side, clearSummits)
        if (moved != null) return moved
    }

    // A full foreground: rows farther out, at its own size. Each is wider than the last, so a free place always comes.
    var depth = foot
    while (true) {
        cancel.check()
        depth += maxOf(item.core, 0.5f)
        val moved = slot(depth, side, false) ?: slot(depth, -side, false)
        if (moved != null) return moved
    }
}
