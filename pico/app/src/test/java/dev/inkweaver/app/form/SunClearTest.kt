package dev.inkweaver.app.form

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.paint.SkyCelestial
import dev.inkweaver.app.paint.SkyPlan
import dev.inkweaver.app.paint.WorldKit
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-213: from where the person stands no tree and no house is before the sun or moon, measured on the built meshes. */
class SunClearTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    @Test
    fun noTreeAndNoRoofBeforeTheSun() {
        val seed = TestSeed.value
        val random = Random(seed)
        val tall = (SkyPlan.TREES + SkyPlan.BUILDINGS).filter { it != WorldKind.OLD_TREE }
        var seen = 0
        repeat(40) { n ->
            val kinds = tall.shuffled(random).take(4)
            val scatter = kinds.joinToString(",") { """{"k":"${it.name.lowercase()}","n":${random.nextInt(3, 14)}}""" }
            val mood = listOf("dawn", "noon", "dusk", "night")[n % 4]
            val light = if (mood == "night") "moon" else "sun"
            val d = parsed("""{"parts":[{"k":"ball","c":[0,1,0],"s":[0.5,0.5,0.5]}],"world":{"setting":"land","mood":"$mood","ground":"grass","light":"$light","scatter":[$scatter]}}""")
            val world = WorldLayout.of(d, random.nextLong())
            val ray = SkyPlan.sunRayFromViewer(world.plan.lightDir)
            for (item in world.items.filter { it.kind in SkyPlan.TREES || it.kind in SkyPlan.BUILDINGS }) {
                seen++
                val mesh = WorldKit.build(item.kind, random.nextInt(WorldKit.variants(item.kind)), 0)
                val all = mesh.pieces.map { it.mesh.positions } + mesh.foliage.map { it.positions } + mesh.sheets.map { it.positions }
                val c = cos(item.yaw); val s = sin(item.yaw); val k = item.scale
                for (p in all) for (i in p.indices step 3) {
                    val dx = (p[i] * c + p[i + 2] * s) * k + item.x - SkyPlan.VIEWER_X
                    val dy = p[i + 1] * k + item.y - SkyPlan.VIEWER_Y
                    val dz = (p[i + 2] * c - p[i] * s) * k + item.z - SkyPlan.VIEWER_Z
                    val len = sqrt(dx * dx + dy * dy + dz * dz)
                    val off = acos(((dx * ray[0] + dy * ray[1] + dz * ray[2]) / len).coerceIn(-1f, 1f))
                    assertTrue("seed $seed world $n: $item before the sun", off > SkyCelestial.DISC_ANGLE_RAD)
                }
            }
        }
        assertTrue("seed $seed: only $seen", seen > 100)
    }
}
