package dev.inkweaver.app.form

import dev.inkweaver.app.TestSeed
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-125: something carries every body. Measured on the skin of beings nobody drew. */
class CarriedTest {
    @get:org.junit.Rule val seedSaid = TestSeed


    private val seed = System.getenv("INKWEAVER_GATE_SEED")?.toIntOrNull() ?: (TestSeed.value % 1_000_000L).toInt()

    /** A long trunk, a neck and a head toward +x, and legs set anywhere under it, often far behind. */
    private fun being(seed: Int, legs: Int): FormDesign {
        val rng = Random(seed)
        fun f(a: Float, b: Float) = a + rng.nextFloat() * (b - a)
        val half = f(0.45f, 0.95f)
        val r = f(0.22f, 0.36f)
        val high = if (legs == 0) r + f(0f, 0.3f) else f(0.7f, 1.2f)
        val y = if (legs == 0) high else high + r * 0.5f
        val head = r * f(0.8f, 1.15f)
        val hx = half + head * f(0.7f, 1.4f)
        val hy = y + f(0.3f, 0.8f)
        fun limb(vararg n: Float, mirror: Boolean = false, move: PartMove? = null) = Limb(n, 0.08f, mirror, move)
        val parts = arrayListOf<Part>(
            limb(-half, y, 0f, r * f(0.75f, 1f), 0f, y + if (legs == 0) f(0f, 0.2f) else 0f, 0f, r, half, y, 0f, r * f(0.8f, 1f)),
            limb(half, y, 0f, head * 0.6f, hx, hy, 0f, head * 0.55f),
            Ball(P3(hx, hy, 0f), P3(head, head, head), false, 0.08f, false),
        )
        if (rng.nextBoolean()) parts += limb(-half, y, 0f, r * 0.4f, -half - f(0.3f, 0.8f), y + f(-0.1f, 0.2f), 0f, r * 0.2f, move = PartMove.WAG)
        val rows = (legs + 1) / 2
        // Where the legs stand: a share of the trunk, anywhere along it.
        val from = f(-0.85f, 0.1f) * half
        val span = if (rows <= 1) 0f else max(f(0.2f, 1f) * (half * 0.8f - from), 0.24f * (rows - 1))
        val thick = f(0.05f, 0.09f)
        var placed = 0
        for (row in 0 until rows) {
            val x = from + if (rows == 1) 0f else span * row / (rows - 1)
            val pair = placed + 2 <= legs
            placed += if (pair) 2 else 1
            val z = if (pair) r * 0.7f else 0f
            parts += limb(x, high, z, thick * 1.5f, x, high * 0.52f, z, thick * 1.2f, x, thick, z, thick, mirror = pair, move = PartMove.STEP)
        }
        val eye = Eye(P3(hx + head * 0.75f, hy + head * 0.15f, head * 0.45f), head * 0.17f, P3(1f, 0f, 0f), 0x201810, true)
        return FormDesign("made $seed", "", DesignKind.CREATURE, null, Skin(SkinPattern.NONE, 0x8e6b54, 0x8e6b54, 0.5f), parts, listOf(eye),
            WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND))
    }

    private fun built(d: FormDesign) = FormEngine.build(d, 3L, FormLimits(sculptureTriangles = 14_000)).sculpture!!.mesh

    /** Faults of what carries the body, in words; empty when it is carried. */
    private fun fault(d: FormDesign, legs: Int): String? {
        val mesh = built(d)
        val p = mesh.positions
        val low = mesh.bounds.minY
        val tall = mesh.bounds.maxY - low
        fun verts() = (p.indices step 3).map { floatArrayOf(p[it], p[it + 1], p[it + 2]) }
        if (legs == 0) {
            val trunk = d.parts[0] as Limb
            val rear = trunk.nodes[0]; val front = trunk.nodes[trunk.nodes.size - 4]
            val flat = verts().filter { it[1] < low + 0.012f }
            // The rear three fifths lie on the ground everywhere.
            val bare = (0 until 6).count { k ->
                val a = rear + (front - rear) * 0.1f * k
                flat.none { it[0] >= a && it[0] < a + (front - rear) * 0.1f }
            }
            return if (bare == 0) null else "belly off the ground in $bare of 6 lengths"
        }
        val feet = verts().filter { it[1] < low + max(0.03f, 0.03f * tall) }
        // The middle of the whole volume, from the closed skin: where the weight of the being really lies.
        var x = 0f; var z = 0f; var all = 0f
        val at = mesh.indices
        for (t in at.indices step 3) {
            val (a, b, c) = Array(3) { val v = at[t + it].toInt() * 3; floatArrayOf(p[v], p[v + 1] - low, p[v + 2]) }
            val cone = a[0] * (b[1] * c[2] - b[2] * c[1]) + a[1] * (b[2] * c[0] - b[0] * c[2]) + a[2] * (b[0] * c[1] - b[1] * c[0])
            x += cone * (a[0] + b[0] + c[0]) / 4f
            z += cone * (a[2] + b[2] + c[2]) / 4f
            all += cone
        }
        x /= all; z /= all
        val x0 = feet.minOf { it[0] }; val x1 = feet.maxOf { it[0] }
        val z0 = feet.minOf { it[2] }; val z1 = feet.maxOf { it[2] }
        val off = max(max(x0 - x, x - x1), max(z0 - z, z - z1))
        return if (off <= 0f) null else "weight $off beyond the feet (x $x in $x0..$x1, z $z in $z0..$z1)"
    }

    @Test
    fun weightLiesOverTheFeetOrTheBelly() {
        val faults = (0..12).mapNotNull { legs ->
            val own = seed + legs * 101
            fault(Anatomy.stand(being(own, legs)), legs)?.let { "$legs legs, seed $own: $it" }
        }
        assertTrue("run seed $seed: $faults", faults.isEmpty())
    }

    @Test
    fun manyLegsStandOutBentAndThickerAbove() {
        for (legs in intArrayOf(6, 8, 10, 12)) {
            val d = being(seed + legs, legs)
            val ctx = OrganicContext.of(d.parts, 1f, 0f, d.details.filterIsInstance<Eye>(), details = d.details)
            for (leg in d.parts.filterIsInstance<Limb>().filter { it.mirror && it.move == PartMove.STEP }) {
                val c = StandingLeg.of(leg, leg.nodes, ctx, 0f).chain
                assertTrue("seed $seed, $legs legs: a straight peg", c != null)
                val hipZ = c!![2]; val footZ = c[c.size - 2]; val height = c[1] - c[c.size - 3]
                val knee = max(c[6] - (hipZ + (footZ - hipZ) * 0.34f), c[10] - (hipZ + (footZ - hipZ) * 0.62f))
                assertTrue("seed $seed, $legs legs: knee out $knee of $height", knee > 0.1f * height)
                assertTrue("seed $seed, $legs legs: not thicker above", c[3] > c[11] && c[7] > c[c.size - 5])
            }
        }
    }
}
