package dev.inkweaver.app.form

import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldLayoutTest {
    private fun check(label: String, w: WorldLayout, meshes: List<FormMesh> = emptyList()) {
        for ((n, i) in w.items.withIndex()) {
            assertTrue("$label $i", listOf(i.x, i.y, i.z, i.yaw, i.scale).all { it.isFinite() } && i.scale > 0)
            val r = hypot(i.x, i.z)
            assertTrue("$label ring $i", r + i.reach <= WorldLayout.RING_INNER || r - i.reach >= WorldLayout.RING_OUTER)
            for (m in w.items.drop(n + 1)) assertTrue("$label $i overlaps $m", !overlaps(i, m))
            for (mesh in meshes) for (v in mesh.positions.indices step 3) {
                val d = hypot(mesh.positions[v] - i.x, mesh.positions[v + 2] - i.z)
                assertTrue("$label $i touches the sculpture", d >= i.reach - 0.01f)
            }
        }
    }

    @Test
    fun fixturesKeepTheRingAndSculptureClear() {
        for (name in FIXTURES) {
            val d = design(name)
            for (seed in longArrayOf(0, 7, -5, Long.MAX_VALUE)) {
                val built = FormEngine.build(d, seed, FormLimits(sculptureTriangles = 4000))
                check("$name $seed", built.world, built.details.map { it.mesh } + listOfNotNull(built.sculpture?.mesh))
                val asked = d.world.place.size + d.world.scatter.sumOf { it.count }
                assertEquals("$name $seed", asked, built.world.items.size + built.world.dropped)
                assertTrue("$name $seed dropped ${built.world.dropped} of $asked", built.world.dropped <= asked / 10)
            }
        }
    }

    @Test
    fun reachCoversTheBuiltSculpture() {
        val random = java.util.Random(6)
        fun r(from: Float, to: Float) = from + (to - from) * random.nextFloat()
        val world = """"world":{"place":[{"k":"rock","x":3,"z":0,"s":0.2},{"k":"rock","x":0,"z":4,"s":0.2}],""" +
            """"scatter":[{"k":"lotus","n":60},{"k":"reed","n":60},{"k":"butterfly","n":10},{"k":"pine","n":20}]}"""
        repeat(24) { n ->
            val parts = if (n % 2 == 0) {
                List(16) { """{"k":"ball","m":1,"b":0.8,"c":[${r(-2.5f, 2.5f)},1.5,${r(0f, 2.5f)}],"s":[0.8,0.6,0.8]}""" }
            } else {
                List(12) { """{"k":"limb","b":0.1,"p":[[${r(-14f, 14f)},${r(0f, 9f)},${r(-14f, 14f)},0.015],[${r(-14f, 14f)},${r(0f, 9f)},${r(-14f, 14f)},0.015]]}""" }
            }
            val fan = """{"k":"fan","m":1,"o":[0,1,1],"tips":[[3,2,2],[-3,1,2]],"w":1}"""
            val built = FormEngine.build(parsed("""{"parts":$parts,"details":[$fan],$world}"""), n.toLong())
            val meshes = built.details.map { it.mesh } + built.sculpture!!.mesh
            check("reach $n", built.world, meshes)
            for (m in meshes) for (v in m.positions.indices step 3) {
                assertTrue("reach $n", hypot(m.positions[v], m.positions[v + 2]) <= built.world.sculptureReach)
            }
        }
    }

    @Test
    fun sameInputSameLayout() {
        val d = design("land")
        assertEquals(WorldLayout.of(d, 42).items, WorldLayout.of(d, 42).items)
        assertNotEquals(WorldLayout.of(d, 42).items, WorldLayout.of(d, 43).items)
    }

    @Test
    fun placedItemsStayNearWhereTheyWereAsked() {
        val d = design("land")
        val w = WorldLayout.of(d, 1)
        assertTrue(w.items.size > d.world.place.size)
        d.world.place.forEachIndexed { n, p ->
            val i = w.items[n]
            assertEquals(p.kind, i.kind)
            assertTrue("$i moved from ${p.x}, ${p.z}", hypot(i.x - p.x, i.z - p.z) <= 6.5f)
            assertTrue("$i changed side", p.x * i.x > 0 || kotlin.math.abs(p.x) < 1)
        }
    }

    @Test
    fun hostileWorldsAreBounded() {
        val place = List(500) { """{"k":"mountain","x":0,"z":0,"s":1e9}""" }.joinToString(",")
        val scatter = List(50) { """{"k":"reed","n":9e9}""" }.joinToString(",")
        val w = WorldLayout.of(parsed("""{"parts":[{"k":"ball","c":[0,1,0],"s":[6,6,6]}],"world":{"place":[$place],"scatter":[$scatter]}}"""), 3)
        check("hostile", w)
        assertTrue(w.items.size <= FormLimits().worldItems)
        assertTrue(w.dropped > 0)
    }

    @Test
    fun butterfliesAvoidWideSculptures() {
        for (size in listOf(1, 5)) {
            val d = parsed("""{"parts":[{"k":"ball","c":[0,1,0],"s":[$size,1,1]}],"world":{"scatter":[{"k":"butterfly","n":10}]}}""")
            val w = WorldLayout.of(d, 3)
            assertEquals(10, w.items.size)
            check("size $size", w)
            assertTrue(w.items.all { hypot(it.x, it.z) > w.sculptureReach })
        }
    }
}
