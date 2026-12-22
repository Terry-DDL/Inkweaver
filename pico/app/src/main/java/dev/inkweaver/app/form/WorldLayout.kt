package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** One thing in the world, in metres. [yaw] is radians around y. Cranes and butterflies circle the y axis. */
data class WorldItem(
    val kind: WorldKind,
    val x: Float, val y: Float, val z: Float,
    val yaw: Float,
    val scale: Float,
) {
    val reach: Float get() = kind.reach * scale
    val core: Float get() = kind.core * scale
}

/** Where everything around the sculpture goes. Data only; the world kit supplies the meshes. */
class WorldLayout private constructor(
    val mood: Mood, val ground: Ground, val ridge: Ridge, val light: SkyLight,
    val items: List<WorldItem>,
    /** Requested items left out because no free place was found. */
    val dropped: Int,
    /** Horizontal distance from the centre that no point of the sculpture or its details exceeds. */
    val sculptureReach: Float,
) {
    companion object {
        /** The viewer walks between these radii. No item reaches into the ring. */
        const val RING_INNER = 5.5f
        const val RING_OUTER = 8.5f

        private const val VIEWER_Z = 7f
        private const val TRIES = 24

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
        ): WorldLayout {
            val shadow = Shadow(design)
            for (m in meshes) shadow.cover(m, cancel)
            val random = Random(seed)
            val b = Builder(shadow, random, limits.worldItems)
            val world = design.world
            for (p in world.place) {
                cancel.check()
                b.place(p)
            }
            var nth = 0
            for (s in world.scatter) repeat(s.count) {
                cancel.check()
                b.scatter(s.kind, nth++)
            }
            return WorldLayout(world.mood, world.ground, world.ridge, world.light, b.items, b.dropped, shadow.reach)
        }
    }

    private class Builder(val shadow: Shadow, val random: Random, val limit: Int) {
        val items = ArrayList<WorldItem>()
        var dropped = 0

        fun place(p: Placement) {
            if (p.kind == WorldKind.CRANE || p.kind == WorldKind.BUTTERFLY) return flyer(p.kind)
            val item = item(p.kind, p.x, p.z, p.scale)
            // Move the item by as little as possible, trying outward from the centre first.
            val outward = if (hypot(p.x, p.z) > 1e-3f) atan2(p.z, p.x) else (-PI / 2).toFloat()
            for (n in 0..140) {
                val distance = n * 0.5f
                for (turn in 0 until if (n == 0) 1 else 16) {
                    val a = outward + (PI / 8).toFloat() * (if (turn % 2 == 0) -(turn / 2) else turn / 2 + 1)
                    val moved = item.copy(x = p.x + cos(a) * distance, z = p.z + sin(a) * distance)
                    if (hypot(moved.x, moved.z) < 100f && fits(moved)) return add(moved)
                }
            }
            dropped++
        }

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
                WorldKind.ROCK -> -0.1f * scale
                else -> 0f
            }
            val yaw = when (kind) {
                WorldKind.HOUSE, WorldKind.PAVILION, WorldKind.BOAT, WorldKind.BRIDGE, WorldKind.PAGODA -> 0f
                else -> random.next() * 2 * PI.toFloat()
            }
            return WorldItem(kind, x, y, z, yaw, scale)
        }

        private fun flyer(kind: WorldKind) {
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
                val y = (if (crane) 10f else 1.5f) * (0.8f + random.next() * 0.6f)
                val item = WorldItem(kind, cos(a) * r, y, sin(a) * r, -a, if (crane) 0.9f else 1f)
                if (fits(item)) return add(item)
            }
            dropped++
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

        private fun fits(item: WorldItem): Boolean {
            if (items.size >= limit) return false
            val r = hypot(item.x, item.z)
            if (r + item.reach > RING_INNER && r - item.reach < RING_OUTER) return false
            if (r - item.reach < shadow.reach && shadow.distance(item.x, item.z) < item.reach) return false
            return items.none { overlaps(it, item) }
        }
    }

    /** Horizontal outline of parts and details as capsules, widened where a built mesh reaches past them. */
    private class Shadow(design: FormDesign) {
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

        private fun distance(i: Int, x: Float, z: Float): Float {
            val c = capsules.data
            val dx = c[i + 2] - c[i]; val dz = c[i + 3] - c[i + 1]
            val px = x - c[i]; val pz = z - c[i + 1]
            val h = ((px * dx + pz * dz) / max(dx * dx + dz * dz, 1e-9f)).coerceIn(0f, 1f)
            return hypot(px - dx * h, pz - dz * h) - c[i + 4]
        }
    }

    /** Small Lehmer generator, the same one the prototype uses. */
    private class Random(seed: Long) {
        private var state = 1 + Math.floorMod(seed, 2147483000L)

        fun next(): Float {
            state = state * 16807 % 2147483647
            return state.toFloat() / 2147483648f
        }
    }
}

/** Whether two items stand in the same place. Clouds and flyers only compete with each other. */
internal fun overlaps(a: WorldItem, b: WorldItem): Boolean {
    if (a.kind.airborne != b.kind.airborne) return false
    // Two mountains may share their low skirts, which makes a range.
    val share = if (a.kind == WorldKind.MOUNTAIN && b.kind == WorldKind.MOUNTAIN) 0.5f else 1f
    return hypot(a.x - b.x, a.z - b.z) < (a.core + b.core) * share
}
