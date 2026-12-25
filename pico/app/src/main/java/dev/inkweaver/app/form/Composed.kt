package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Three ways of composing a place with depth, after the three distances of Chinese landscape painting (IW-46).
 * They are offered for the owner to choose from and are on only in the debug stage.
 */
enum class Composition {
    /** High distance: one tall landmark off the middle, two small companions, everything else air. */
    TALL_PEAK,
    /** Deep distance: sides that step inward, and a way between them to a far landmark. */
    DEEP_VALLEY,
    /** Level distance: a wide open flat, one lone landmark far to the side. */
    OPEN_SHORE,
    ;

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
    private val cancel: CancelCheck,
) {
    val paths = ArrayList<WorldPath>()
    private val random = b.random
    private val sea = world.setting == Setting.UNDERWATER

    private fun range(from: Float, to: Float) = from + (to - from) * random.next()

    fun fill() {
        cancel.check()
        when (way) {
            Composition.TALL_PEAK -> {
                landmark(-17f, 33f, 1f)
                companions(-31f to 30f, -6f to 40f, share = 0.5f)
                near(48f)
                way(floatArrayOf(5f, 7f, -4f, 14f, -10f, 22f, -16f, 28f))
                groups(-34f to 17f, 30f to 24f, 120f to 16f)
            }
            Composition.DEEP_VALLEY -> {
                // Sides that step inward, each pair farther and larger than the one before.
                slope(-38f, 13f, 0.3f)
                slope(36f, 18f, 0.38f)
                slope(-24f, 25f, 0.5f)
                slope(22f, 34f, 0.6f)
                landmark(3f, 48f, 1.15f)
                near(-50f)
                way(floatArrayOf(-6f, 7f, 8f, 13f, -7f, 21f, 5f, 30f, 3f, 40f))
                groups(-46f to 20f, 44f to 22f)
            }
            Composition.OPEN_SHORE -> {
                landmark(27f, 29f, 0.75f)
                companions(36f to 33f, 18f to 38f, share = 0.4f)
                near(-47f)
                way(floatArrayOf(-8f, 7f, -2f, 14f, 12f, 19f, 24f, 25f))
                groups(-40f to 19f, -55f to 24f)
            }
        }
        calmBehind()
        animals()
    }

    private fun x(bearing: Float, far: Float) = sin(bearing * RAD) * far
    private fun z(bearing: Float, far: Float) = VIEWER_Z - cos(bearing * RAD) * far

    private fun put(kind: WorldKind, x: Float, z: Float, scale: Float, yaw: Float = atan2(-x, -z)) {
        if (b.items.size >= b.limit) return
        val y = if (kind == WorldKind.ROCK) -0.1f * scale else 0f
        val item = WorldItem(kind, x, y, z, yaw, scale)
        // Nothing into the subject.
        if (hypot(x, z) - item.core < b.shadow.reach) return
        b.items.add(item)
    }

    /** What the design itself wants to see from afar, else a mountain, or a great arch of reef under water. */
    private fun landmarkKind(): WorldKind =
        world.landmark?.takeIf { if (sea) it.marine || it == WorldKind.ROCK else !it.marine }
            ?: (world.place.map { it.kind } + world.scatter.map { it.kind }).firstOrNull { it in BUILDINGS && !sea }
            ?: if (sea) WorldKind.REEF_ARCH else WorldKind.MOUNTAIN

    private fun size(kind: WorldKind) = when (kind) {
        WorldKind.MOUNTAIN -> 15f
        WorldKind.REEF_ARCH -> 3.6f
        else -> 2.4f
    }

    private fun landmark(bearing: Float, far: Float, big: Float) {
        val kind = landmarkKind()
        put(kind, x(bearing, far), z(bearing, far), size(kind) * big)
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
            put(WorldKind.ROCK, x, z, 4f * share + 1f, range(0f, TURN))
            put(WorldKind.KELP, x * 1.06f, z - 1.5f, 1f + share, range(-0.5f, 0.5f))
        } else {
            put(WorldKind.MOUNTAIN, x, z, 16f * share, range(0f, TURN))
            put(WorldKind.ROCK, x * 0.86f, z + 1.6f, 1f + 2f * share, range(0f, TURN))
        }
    }

    /** Something large and close on one side, so large that the edge of the view cuts it. */
    private fun near(bearing: Float) {
        val x = x(bearing, NEAR); val z = z(bearing, NEAR)
        val out = if (bearing < 0f) -1f else 1f
        put(WorldKind.ROCK, x, z, 1.15f, range(0f, TURN))
        put(if (sea) WorldKind.KELP else WorldKind.PINE, x + out * 1.3f, z - 0.4f, if (sea) 1.7f else 1.25f, range(-0.4f, 0.4f))
        put(if (sea) WorldKind.SEAWEED else WorldKind.SILVER_GRASS, x - out * 0.8f, z + 0.7f, 1.2f, range(0f, TURN))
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
        if (sea) {
            b.school(WorldKind.STRIPED_FISH, 7, 1)
            b.school(WorldKind.KOI, 4, 3)
            return
        }
        for (s in world.scatter) if (s.kind == WorldKind.CRANE || s.kind == WorldKind.BUTTERFLY) repeat(minOf(s.count, 6)) { b.flyer(s.kind) }
    }

    private companion object {
        const val VIEWER_Z = 7f
        const val NEAR = 4.6f
        const val STEP = 0.5f
        const val TURN = (2 * PI).toFloat()
        const val RAD = (PI / 180).toFloat()
        val BUILDINGS = setOf(WorldKind.PAGODA, WorldKind.PAVILION, WorldKind.HOUSE, WorldKind.GATE, WorldKind.HUT, WorldKind.BEACON, WorldKind.GROTTO)
    }
}
