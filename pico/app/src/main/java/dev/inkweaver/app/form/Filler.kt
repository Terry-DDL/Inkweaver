package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Makes a world full wherever the viewer looks: set pieces all the way round, a frame beside the first view, plants of
 * middle height at the foot of everything, and small animals. It runs after the design's own items and uses only
 * places that are still free, so it never moves or replaces one of them.
 */
internal class Filler(private val b: WorldLayout.Builder, private val world: WorldPlan, private val cancel: CancelCheck) {
    val paths = ArrayList<WorldPath>()
    private val random = b.random
    private val sea = world.setting == Setting.UNDERWATER
    private val plants = Plants.of(world)
    /** The next group of the frame, the beds and the nooks. */
    private var number = FRAME + 2

    fun fill() {
        frame()
        nearBelt()
        pieces()
        if (plants.dunes) dunes()
        if (plants.beds > 0) beds()
        gaps()
        company()
        life()
    }

    /**
     * IW-38 R1: curated 3D clumps with height and shape at 2.5..6 m on the left, right, and behind the person
     * (who stands at (0, 1.6, 7.0) facing -z). Leaves free lawn/sand between groups and keeps the view to the subject open.
     */
    private fun nearBelt() {
        val pieceNum = number++
        fun place(kind: WorldKind, x: Float, z: Float, scale: Float, y: Float = 0f, yaw: Float = range(0f, TURN)) {
            if (b.items.size < b.limit) b.items.add(WorldItem(kind, x, y, z, yaw, scale, pieceNum))
        }
        if (sea) {
            // Left reef clump (~3.8 m left-front, outside forward sight cone to carp and near school)
            place(WorldKind.ROCK, -3.35f, 5.45f, 0.56f, y = -0.04f, yaw = 0.4f)
            place(WorldKind.STARFISH, -3.28f, 5.38f, 1.10f, y = 0.24f, yaw = 0.9f)
            place(WorldKind.CORAL, -3.75f, 5.05f, 1.15f)
            place(WorldKind.SEA_FAN, -2.95f, 4.95f, 1.18f, yaw = 0.55f)
            place(WorldKind.PLATE_CORAL, -3.55f, 5.95f, 0.95f)
            place(WorldKind.KELP, -4.45f, 4.95f, 0.96f, yaw = 0.2f)

            // Right reef clump with giant clam (~3.8 m right-front)
            place(WorldKind.GIANT_CLAM, 3.05f, 5.35f, 1.22f, yaw = -2.2f)
            place(WorldKind.ROCK, 3.70f, 5.55f, 0.48f, y = -0.04f, yaw = 1.7f)
            place(WorldKind.STARFISH, 3.66f, 5.46f, 1.05f, y = 0.20f, yaw = -0.4f)
            place(WorldKind.CORAL, 3.95f, 4.95f, 1.12f)
            place(WorldKind.SEA_FAN, 3.15f, 4.80f, 1.20f, yaw = -0.6f)
            place(WorldKind.TUBE_SPONGE, 3.45f, 6.00f, 1.05f)
            place(WorldKind.KELP, 4.55f, 4.90f, 0.98f, yaw = -0.15f)

            // Behind-left reef clump (~4.3 m behind person)
            place(WorldKind.GIANT_CLAM, -2.25f, 10.35f, 1.15f, yaw = 0.6f)
            place(WorldKind.ROCK, -2.95f, 10.65f, 0.58f, y = -0.04f, yaw = 2.1f)
            place(WorldKind.STARFISH, -2.86f, 10.56f, 1.08f, y = 0.25f, yaw = 1.3f)
            place(WorldKind.CORAL, -2.55f, 11.15f, 1.20f)
            place(WorldKind.SEA_FAN, -1.85f, 10.85f, 1.15f, yaw = 0.3f)
            place(WorldKind.KELP, -3.55f, 10.20f, 1.02f, yaw = 0.1f)

            // Behind-right reef clump (~4.6 m behind person, free sand between behind clumps)
            place(WorldKind.PLATE_CORAL, 2.35f, 10.55f, 1.12f)
            place(WorldKind.ROCK, 2.95f, 10.95f, 0.54f, y = -0.04f, yaw = -1.1f)
            place(WorldKind.STARFISH, 2.86f, 10.88f, 1.05f, y = 0.23f, yaw = 0.5f)
            place(WorldKind.CORAL, 2.15f, 11.30f, 1.18f)
            place(WorldKind.SEA_FAN, 3.35f, 10.35f, 1.22f, yaw = -0.5f)
            place(WorldKind.TUBE_SPONGE, 2.55f, 10.10f, 1.15f)
            place(WorldKind.KELP, 3.90f, 10.75f, 1.00f, yaw = -0.2f)
            return
        }
        if (world.ground != Ground.GRASS) return
        // Meadow left cluster: scholar's rock + ferns, peony & azalea at hip height, leaning plum branch framing left edge
        place(WorldKind.SCHOLAR_ROCK, -3.55f, 5.15f, 1.05f, yaw = 0.7f)
        place(WorldKind.FERN, -3.05f, 5.55f, 1.12f)
        place(WorldKind.FERN, -3.95f, 5.65f, 0.95f)
        place(WorldKind.PEONY, -2.85f, 4.95f, 1.20f)
        place(WorldKind.AZALEA, -4.15f, 4.75f, 1.12f)
        place(WorldKind.SILVER_GRASS, -3.25f, 4.45f, 1.15f)
        place(WorldKind.PLUM, -5.25f, 4.10f, 0.92f, yaw = 0.35f)

        // Meadow right cluster: hip-height azalea & peony bushes, mossy stone, ferns, tall silver grass
        place(WorldKind.AZALEA, 3.45f, 5.10f, 1.18f)
        place(WorldKind.PEONY, 2.95f, 5.45f, 1.15f)
        place(WorldKind.ROCK, 3.85f, 5.65f, 0.44f, y = -0.04f)
        place(WorldKind.FERN, 3.40f, 5.85f, 1.05f)
        place(WorldKind.SILVER_GRASS, 4.15f, 4.95f, 1.22f)
        place(WorldKind.SILVER_GRASS, 3.65f, 4.45f, 1.05f)

        // Meadow behind-left cluster (~4.5 m behind person)
        place(WorldKind.SCHOLAR_ROCK, -2.55f, 10.75f, 0.98f, yaw = -0.8f)
        place(WorldKind.FERN, -2.05f, 10.35f, 1.08f)
        place(WorldKind.FERN, -3.05f, 10.25f, 0.95f)
        place(WorldKind.PEONY, -1.75f, 10.95f, 1.22f)
        place(WorldKind.SILVER_GRASS, -3.25f, 11.10f, 1.18f)

        // Meadow behind-right cluster (~4.7 m behind person, free lawn in between)
        place(WorldKind.AZALEA, 2.65f, 10.85f, 1.20f)
        place(WorldKind.PEONY, 2.15f, 10.45f, 1.12f)
        place(WorldKind.FERN, 3.15f, 10.45f, 1.02f)
        place(WorldKind.SILVER_GRASS, 3.35f, 11.20f, 1.22f)
        place(WorldKind.SILVER_GRASS, 2.30f, 11.45f, 1.08f)
    }

    private fun range(from: Float, to: Float) = from + (to - from) * random.next()

    private fun <T> shuffled(from: List<T>): List<T> = from.map { it to random.next() }.sortedBy { it.second }.map { it.first }

    // --- set pieces ---

    private fun pieces() {
        val all = SetPieces.of(world)
        val slots = ArrayList<Float>()
        val start = range(0f, TURN / SLOTS)
        // The first piece takes the free side of the first view, opposite the old tree, and the rest go all the way round.
        val best = shuffled(HERO.toList()).sortedBy { a -> if (abs(a) < 0.62f) 0 else 1 }.map(::seen)
        for (n in 0 until SLOTS) slots.add(start + (n + range(-0.22f, 0.22f)) * TURN / SLOTS)
        for ((n, piece) in (all.take(1) + shuffled(all.drop(1))).withIndex()) {
            if (n == 0 && plants.hero.any { size -> best.any { put(piece, it, 1, 0.05f, size) } }) continue
            val free = shuffled(slots).sortedByDescending(::openness)
            // A crowded design leaves small places only.
            val taken = (listOf(SIZE, SMALL) + plants.hero).distinct().firstNotNullOfOrNull { size -> free.firstOrNull { put(piece, it, n + 1, TURN / SLOTS * 0.45f, size) } }
            taken?.let(slots::remove)
        }
    }

    /** How far the nearest set piece is from direction [a], in radians. */
    private fun openness(a: Float) = b.items.filter { it.piece > 0 }.minOfOrNull { turn(atan2(it.z, it.x) - a) } ?: TURN

    /** The direction from the middle of a place that is [a] radians beside the first line of sight. */
    private fun seen(a: Float): Float {
        val along = HOME * cos(a) + sqrt(FAR * FAR - HOME * HOME * sin(a) * sin(a))
        return atan2(HOME - cos(a) * along, sin(a) * along)
    }

    /** Tries places around direction [angle], the nearest first, and adds the whole piece or nothing. */
    private fun put(piece: SetPiece, angle: Float, number: Int, swing: Float, size: Float = SIZE): Boolean {
        cancel.check()
        val from = 9f + range(0f, 1.6f)
        for (n in 0 until PLACES) {
            val a = angle + range(-swing, swing); val r = from + n * (NEAR_EDGE - from) / PLACES
            val parts = parts(piece, cos(a) * r, sin(a) * r, number, size)
            if (b.items.size + parts.size > b.limit || !parts.all(b::fits)) continue
            b.items.addAll(parts)
            if (piece.path && paths.size < MOST_PATHS) path(a, parts.minOf { hypot(it.x, it.z) - it.core })
            return true
        }
        return false
    }

    private fun parts(piece: SetPiece, x: Float, z: Float, number: Int, size: Float): List<WorldItem> {
        val facing = atan2(-x, -z); val c = cos(facing); val s = sin(facing)
        return piece.props.map { p ->
            // The current bends all weeds the same way, whichever way the piece faces.
            val yaw = if (p.kind.combed) p.turn else facing + p.turn
            WorldItem(p.kind, x + (p.x * c + p.z * s) * size, p.y * size, z + (p.z * c - p.x * s) * size, yaw, p.scale * size, number)
        }
    }

    /** Winds from the subject's side across the ring to the foot of a set piece at distance [end]. */
    private fun path(a: Float, end: Float) {
        val start = max(b.shadow.reach + 0.8f, 4.2f)
        if (start > WorldLayout.RING_INNER) return
        val steps = ((end - start) / PATH_STEP).toInt()
        val bend = if (random.next() < 0.5f) -1f else 1f
        paths.add(
            WorldPath(
                FloatArray((steps + 1) * 2) { i ->
                    val t = (i / 2).toFloat() / steps
                    val r = start + (end - start) * t; val q = a + bend * (0.09f * sin(t * TURN * 0.9f) + 0.16f * (1 - t) * (1 - t))
                    if (i % 2 == 0) cos(q) * r else sin(q) * r
                },
                PATH_WIDTH,
            ),
        )
    }

    // --- the frame of the first view ---

    /** A low rock with flowers on each side, close to the viewer and beside the line of sight. */
    private fun frame() {
        for (side in floatArrayOf(-1f, 1f)) {
            val number = FRAME + side.toInt()
            search@ for (degrees in intArrayOf(40, 44, 48, 36, 52, 57, 62)) for (r in floatArrayOf(4.75f, 4.55f, 4.35f)) {
                val a = side * degrees * TURN / 360
                val sin = sin(a); val inner = r * r - HOME * HOME * sin * sin
                if (inner < 0) continue
                // Where the line of sight first meets the circle of radius r.
                val along = HOME * cos(a) - sqrt(inner)
                val x = sin * along; val z = HOME - cos(a) * along
                val parts = plants.frame.map { p -> WorldItem(p.kind, x + p.x * side, if (p.kind == WorldKind.ROCK) -0.03f else 0f, z + p.z, if (p.kind.combed) p.turn else side * p.turn, p.scale, number) }
                if (parts.any { hides(it) || !b.fits(it) }) continue
                b.items.addAll(parts)
                break@search
            }
        }
    }

    /** Whether something near stands between the first viewpoint and the subject. */
    private fun hides(item: WorldItem): Boolean {
        val far = hypot(item.x, HOME - item.z)
        return abs(atan2(item.x, HOME - item.z)) - asin(min(1f, item.reach / far)) < asin(min(1f, b.shadow.reach / HOME))
    }

    // --- everything between ---

    /** Two rings of dunes behind the set pieces, low ones in front and tall ones far away. */
    private fun dunes() {
        val start = range(0f, TURN)
        for (n in 0 until DUNES) {
            cancel.check()
            val far = n % 2 == 1
            for (attempt in 0 until 12) {
                val a = start + (n + range(-0.3f, 0.3f)) * TURN / DUNES + attempt * 0.03f
                val scale = if (far) range(4.6f, 6.4f) else range(2.4f, 3.6f)
                val r = DUNES_FROM + WorldKind.DUNE.reach * scale * range(1f, 1.25f); val x = cos(a) * r; val z = sin(a) * r
                val item = WorldItem(WorldKind.DUNE, x, 0f, z, atan2(-x, -z) + range(-0.35f, 0.35f), scale)
                if (b.fits(item)) { b.items.add(item); break }
            }
        }
    }

    /** Drifts of one flower or grass, knee to hip high, all the way round. They leave the view of the set pieces open. */
    private fun beds() {
        val start = range(0f, TURN)
        for (n in 0 until plants.beds) {
            cancel.check()
            val kind = plants.kinds[n % plants.kinds.size]; val group = number++
            val a = start + n * TURN / plants.beds + range(-0.1f, 0.1f); val r = 9.6f + (n * 7 % 5) * 1.05f + range(0f, 0.5f)
            for (i in 0 until BED) {
                // A sunflower spiral, stretched around the middle of the world.
                val scale = range(1.05f, 1.6f) * if (i > BED / 2) 0.85f else 1f
                val q = kind.core * 1.75f * sqrt(i.toFloat()); val across = cos(i * 2.4f) * q * 1.6f; val out = sin(i * 2.4f) * q
                grow(WorldItem(kind, cos(a) * (r + out) - sin(a) * across, 0f, sin(a) * (r + out) + cos(a) * across, yaw(kind), scale, group))
            }
        }
    }

    private fun yaw(kind: WorldKind) = if (kind.combed) range(-0.5f, 0.5f) else range(0f, TURN)

    /** Adds a plant unless something is there, a path runs there, or it would hide a set piece. */
    private fun grow(item: WorldItem): Boolean = (!onPath(item) && !shades(item) && b.fits(item)).also { if (it) b.items.add(item) }

    /** Closes every direction in which nothing knee-high stands near. */
    private fun gaps() {
        for (tries in 0 until 24) {
            cancel.check()
            val (from, wide) = widest()
            if (wide < WIDEST) return
            val middle = from + wide / 2
            val nook = SetPiece("nook", false, plants.nook(random))
            if ((0 until 6).none { put(nook, middle, number, wide * 0.08f * it) }) {
                // Too little room for a group, so a single plant has to do.
                val one = plants.tall[tries % plants.tall.size]
                if ((0 until 12).none { n -> put(SetPiece("one", false, listOf(Prop(one, 0f, 0f, 1.1f))), middle, number, wide * 0.035f * n) }) return
            }
            number++
        }
    }

    /** The widest gap as seen from the middle: where it starts, and how many radians it covers. */
    private fun widest(): Pair<Float, Float> {
        val spans = b.items.filter { it.kind.height * it.scale >= TALL && !it.kind.airborne && hypot(it.x, it.z) in WorldLayout.RING_OUTER..WorldLayout.RING_OUTER + NEAR }
            .map { i -> val a = atan2(i.z, i.x); val half = i.core * 0.5f / hypot(i.x, i.z); a - half to a + half }.sortedBy { it.first }
        if (spans.isEmpty()) return 0f to TURN
        var end = spans.maxOf { it.second } - TURN
        var best = 0f to 0f
        for ((from, to) in spans) {
            if (from - end > best.second) best = end to from - end
            end = max(end, to)
        }
        return best
    }

    /** Thick groups of one plant at the foot of set pieces, trees and rocks. */
    private fun company() {
        val hosts = b.items.filter { !it.kind.airborne && it.kind.core >= 0.4f && it.kind !in plants.kinds && it.y < 0.1f && hypot(it.x, it.z) in WorldLayout.RING_OUTER..REACH && it.kind != WorldKind.MOUNTAIN }
        var left = plants.most
        for ((n, host) in shuffled(hosts).withIndex()) {
            cancel.check()
            val kind = plants.kinds[n % plants.kinds.size]
            val out = atan2(host.z, host.x)
            // Behind and beside the host. In front only something low, so that it hides nothing.
            repeat(plants.group) { k ->
                if (left == 0) return
                val front = k == plants.group - 1
                val what = if (front) plants.low else kind
                val scale = if (front) range(0.55f, 0.75f) else range(0.95f, 1.55f)
                for (attempt in 0 until 5) {
                    val a = out + (if (front) range(2.2f, 4.1f) else range(-1.9f, 1.9f))
                    val r = host.core + what.core * scale * range(1.0f, 2.2f) + attempt * 0.08f
                    if (grow(WorldItem(what, host.x + cos(a) * r, 0f, host.z + sin(a) * r, yaw(what), scale))) { left--; break }
                }
            }
        }
    }

    private fun onPath(item: WorldItem) = paths.any { p -> (p.points.indices step 2).any { hypot(p.points[it] - item.x, p.points[it + 1] - item.z) < p.width / 2 + item.core } }

    /** Whether a plant would stand in front of a set piece as seen from the middle. */
    private fun shades(item: WorldItem): Boolean {
        if (item.kind == plants.low && item.scale < 0.8f) return false
        val r = hypot(item.x, item.z); val a = atan2(item.z, item.x)
        return b.items.any { it.piece in 1 until FRAME && it.kind != plants.low && hypot(it.x, it.z).let { far -> far > r && far - r < 4f && turn(atan2(it.z, it.x) - a) * r < it.core * 0.8f } }
    }

    // --- animals ---

    private fun life() {
        cancel.check()
        if (sea) {
            b.school(WorldKind.STRIPED_FISH, 7, 1)
            b.school(WorldKind.STRIPED_FISH, 5, 4)
            b.school(WorldKind.KOI, 4, 3)
            return
        }
        for (i in shuffled(b.items.filter { it.kind in PERCHES }).take(MOST_BIRDS)) perch(i)
        if (world.ground == Ground.CLOUD) return
        if (world.ground == Ground.GRASS) repeat(6) { b.flyer(WorldKind.BUTTERFLY) }
        if (world.ground == Ground.SNOW) return
        val wet = shuffled(b.items.filter { it.kind == WorldKind.POND || it.kind == WorldKind.SPRING || it.kind == WorldKind.LOTUS || it.kind == WorldKind.IRIS })
        for (i in wet.take(MOST_DRAGONFLIES)) {
            val item = WorldItem(WorldKind.DRAGONFLY, i.x + range(-0.5f, 0.5f), range(0.75f, 1.35f), i.z + range(-0.5f, 0.5f), range(0f, TURN), range(1.1f, 1.5f))
            if (b.fits(item)) b.items.add(item)
        }
    }

    private fun perch(on: WorldItem) {
        val item = WorldItem(WorldKind.SONGBIRD, on.x, on.y + PERCHES.getValue(on.kind) * on.scale, on.z, range(0f, TURN), range(1.1f, 1.4f))
        if (b.fits(item)) b.items.add(item)
    }

    companion object {
        private const val TURN = 2 * PI.toFloat()
        private const val HOME = 7f
        private const val FAR = 11.5f
        private const val SLOTS = 7
        /** Set pieces are a little larger than life, because they stand 10 to 20 m from the viewer. */
        internal const val SIZE = 1.18f
        internal const val SMALL = 0.85f
        internal const val TINY = 0.68f
        private const val PLACES = 40
        /** Farthest middle of a set piece. */
        private const val NEAR_EDGE = 14f
        /** Radians beside the first line of sight for the most important piece. */
        private val HERO = floatArrayOf(0.5f, 0.56f, 0.45f, -0.5f, -0.56f, 0.7f, -0.7f, 0.85f, -0.85f)
        /** Numbers from here on belong to the frame and the small groups between the set pieces. */
        internal const val FRAME = 100

        /** Something this high within this distance of the ring keeps a direction from being empty. */
        internal const val TALL = 0.5f
        internal const val NEAR = 7f
        /** Aimed at in radians. The promise is 25 degrees. */
        private const val WIDEST = 0.36f

        private const val REACH = 17f
        private const val BED = 8
        private const val DUNES = 18
        /** No dune comes closer to the middle, so none buries a set piece. */
        private const val DUNES_FROM = 16.5f

        private const val MOST_PATHS = 3
        private const val PATH_STEP = 0.52f
        private const val PATH_WIDTH = 0.8f

        private const val MOST_BIRDS = 6
        private const val MOST_DRAGONFLIES = 6
        /** Where a bird can sit: the height above the middle of the kind at scale 1. */
        internal val PERCHES = mapOf(WorldKind.STONE_LANTERN to 1.76f, WorldKind.HUT to 2.44f, WorldKind.GATE to 3.2f)

        private fun turn(a: Float): Float { val m = abs(a) % TURN; return min(m, TURN - m) }
    }
}

/** What grows between the set pieces on one ground. */
internal class Plants private constructor(
    val kinds: List<WorldKind>, val low: WorldKind, val tall: List<WorldKind>, val frame: List<Prop>,
    /** Drifts around the ring, and small plants at the foot of things: how many in all and how many together. */
    val beds: Int = 15, val most: Int = 90, val group: Int = 4,
    val dunes: Boolean = false,
    /** Sizes to try for the first set piece in the first view. All pieces may use them when there is no room for more. */
    val hero: List<Float> = listOf(Filler.SIZE),
) {
    /** A small group that closes a gap: a rock or a taller plant, with others leaning on it. */
    fun nook(random: WorldLayout.Random): List<Prop> {
        fun any(of: List<WorldKind>) = of[(random.next() * of.size).toInt()]
        val big = any(tall)
        val first = if (random.next() < 0.5f) back(random) else Prop(big, 0f, -0.3f, 1.3f)
        return listOf(first, Prop(big, 0.95f, -0.1f, 1.15f, 1f), Prop(any(kinds), -0.95f, 0.15f, 1.1f, 2f), Prop(low, 0.3f, 0.75f, 0.8f, 3f))
    }

    private fun back(random: WorldLayout.Random) = if (dunes) Prop(WorldKind.DUNE, 0f, -0.9f, 0.85f + random.next() * 0.3f, random.next() - 0.5f) else
        Prop(WorldKind.ROCK, 0f, -0.3f, 0.6f + random.next() * 0.4f, random.next() * 6f)

    companion object {
        private fun framed(a: WorldKind, b: WorldKind) = listOf(Prop(WorldKind.ROCK, 0.1f, 0f, 0.26f, 0.6f), Prop(a, -0.2f, 0.2f, 0.62f, 1f), Prop(b, 0.28f, -0.25f, 0.6f, 3f))

        fun of(world: WorldPlan): Plants {
            if (world.setting == Setting.UNDERWATER) return Plants(
                listOf(WorldKind.SEAWEED, WorldKind.CORAL, WorldKind.TUBE_SPONGE, WorldKind.SEAWEED, WorldKind.SEA_FAN), WorldKind.SEA_GRASS,
                listOf(WorldKind.SEAWEED, WorldKind.CORAL, WorldKind.TUBE_SPONGE), framed(WorldKind.CORAL, WorldKind.SEAWEED),
            )
            return when (world.ground) {
                Ground.GRASS -> Plants(
                    listOf(WorldKind.PEONY, WorldKind.FERN, WorldKind.AZALEA, WorldKind.IRIS, WorldKind.YOUNG_BAMBOO, WorldKind.SILVER_GRASS), WorldKind.FERN,
                    listOf(WorldKind.AZALEA, WorldKind.YOUNG_BAMBOO, WorldKind.SILVER_GRASS), framed(WorldKind.PEONY, WorldKind.IRIS),
                )
                // Few and well placed, with calm sand between them.
                Ground.SAND -> Plants(
                    listOf(WorldKind.TAMARISK, WorldKind.CAMEL_THORN, WorldKind.SILVER_GRASS), WorldKind.CAMEL_THORN, listOf(WorldKind.TAMARISK, WorldKind.SILVER_GRASS),
                    listOf(Prop(WorldKind.TAMARISK, 0f, 0f, 0.62f), Prop(WorldKind.CAMEL_THORN, 0.45f, 0.3f, 0.75f, 2f)), beds = 4, most = 26, group = 2, dunes = true, hero = listOf(Filler.SIZE, Filler.SMALL, Filler.TINY),
                )
                Ground.SNOW -> Plants(
                    listOf(WorldKind.BERRY_SHRUB, WorldKind.SILVER_GRASS, WorldKind.YOUNG_BAMBOO), WorldKind.BERRY_SHRUB,
                    listOf(WorldKind.BERRY_SHRUB, WorldKind.SILVER_GRASS, WorldKind.YOUNG_BAMBOO), framed(WorldKind.BERRY_SHRUB, WorldKind.BERRY_SHRUB),
                )
                Ground.WATER -> Plants(
                    listOf(WorldKind.IRIS, WorldKind.REED, WorldKind.LOTUS, WorldKind.SILVER_GRASS), WorldKind.LOTUS,
                    listOf(WorldKind.IRIS, WorldKind.SILVER_GRASS, WorldKind.REED), framed(WorldKind.IRIS, WorldKind.IRIS),
                )
                Ground.CLOUD -> Plants(
                    listOf(WorldKind.FERN, WorldKind.AZALEA), WorldKind.FERN, listOf(WorldKind.AZALEA, WorldKind.YOUNG_BAMBOO), framed(WorldKind.AZALEA, WorldKind.FERN), beds = 0,
                )
            }
        }
    }
}
