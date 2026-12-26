package dev.inkweaver.app.touch

import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.FormMesh
import dev.inkweaver.app.paint.CreatureLife
import dev.inkweaver.app.paint.PaintLimits
import dev.inkweaver.app.paint.PartRig
import dev.inkweaver.app.paint.PreparedPartRig
import dev.inkweaver.app.paint.RigDrive
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/** What flies, of any shape: its body goes where its head went, and neither into the ground nor into the person. */
class FlightTest {
    /** A long or short, thick or thin being that says it flies; wings and legs or neither. */
    private fun flyer(rng: Random): FormDesign {
        fun f(a: Float, b: Float) = a + rng.nextFloat() * (b - a)
        val half = f(0.9f, 1.8f)
        val thick = f(0.1f, 0.24f)
        val y = f(0.5f, 1.2f)
        val spine = (0..6).joinToString(",") { i ->
            val u = i / 6f
            "[${-half + 2 * half * u},${y + f(-0.12f, 0.12f)},0,${thick * (0.45f + 0.55f * u)}]"
        }
        val parts = arrayListOf(
            """{"k":"limb","p":[$spine]}""",
            """{"k":"ball","c":[${half + thick},$y,0],"s":[${thick * 1.4f},${thick * 1.3f},${thick * 1.3f}]}""",
        )
        repeat(rng.nextInt(3)) { i ->
            val x = half * (0.5f - i)
            parts += """{"k":"limb","m":true,"move":"step","p":[[$x,$y,${thick * 0.6f},${thick * 0.4f}],[$x,0.07,${thick + 0.1f},0.07]]}"""
        }
        if (rng.nextBoolean()) parts += """{"k":"limb","m":true,"move":"flap","p":[[0,$y,$thick,0.1],[-0.2,${y + 0.3f},${thick + f(0.5f, 1.2f)},0.04]]}"""
        val json = """{"name":"flyer","kind":"creature","parts":[${parts.joinToString(",")}],""" +
            """"details":[{"k":"eye","c":[${half + thick * 2},${y + thick * 0.4f},${thick}],"r":${thick * 0.3f},"d":[0.6,0,0.8],"m":true,"color":"#302010"}],""" +
            """"world":{"ground":"grass"},"life":{"motion":{"carry":"float","wave":${f(0f, 0.8f)}},"can":{"fly":${f(0.6f, 1f)}},"stature":${f(0.5f, 7f)}}}"""
        return (DesignParser.parse(json) as DesignResult.Success).design
    }

    @Test
    fun theBodyFollowsTheHeadAndKeepsClear() {
        val seed = System.getenv("INKWEAVER_GATE_SEED")?.toIntOrNull() ?: MadeUpBeings.seed()
        val rng = Random(seed)
        repeat(6) { n -> watch("seed $seed flyer $n", flyer(rng)) }
    }

    private fun watch(name: String, d: FormDesign) {
        assertTrue(name, CreatureLife.flies(d))
        val built = FormEngine.build(d, 7L, PaintLimits.FORM)
        val meshes: List<FormMesh> = listOf(built.sculpture!!.mesh) + built.details.map { it.mesh }
        val skin = meshes[0]
        val front = BodyFront.angle(d)
        val rig = PartRig.create(d, groundY = skin.bounds.minY, frontAngle = front)!!
        val main = rig.bindSmooth(skin.positions, indices = skin.indices)
        val binds = meshes.indices.associateWith { if (it == 0) main else rig.bindDetailsByComponent(meshes[it].positions, meshes[it].indices, skinBind = main) }
        val drive = RigDrive(PreparedPartRig(rig, binds, shells = built.sculpture.shells), 0f, 0f)
        val life = CreatureLife(d, 1.5f, emptyList(), 1L, legCount = rig.legCount, frontAngle = front)

        // The tip of the tail: of what lies near the middle line, the farthest back.
        var tail = 0; var back = Float.MAX_VALUE
        for (i in skin.positions.indices step 3) {
            val along = skin.positions[i] * cos(front) + skin.positions[i + 2] * sin(front)
            val side = -skin.positions[i] * sin(front) + skin.positions[i + 2] * cos(front)
            if (kotlin.math.abs(side) < 0.15f && along < back) { back = along; tail = i }
        }

        val heads = ArrayList<FloatArray>()
        var hx = 0f; var hz = 7f
        var worstTail = 0f; var lowest = 9f; var closest = 9f; var looked = false; var highest = 0f
        var length = 0f
        for (frame in 1..1800) {
            val t = frame / 30f
            val f = life.flight
            // Stands, rushes at it, stands, walks away.
            if (f != null && t > 30f) {
                val to = if (t < 34f) 0.5f else if (t < 42f) null else 12f
                if (to != null) {
                    val dx = hx - f.x; val dz = hz - f.z
                    val k = hypot(dx, dz).coerceAtLeast(1e-3f)
                    val gx = f.x + dx / k * to - hx; val gz = f.z + dz / k * to - hz
                    val s = minOf(1f, (if (t < 34f) 2.5f else 1.2f) / 30f / hypot(gx, gz).coerceAtLeast(1e-4f))
                    hx += gx * s; hz += gz * s
                }
            }
            life.advance(t, floatArrayOf(hx, 1.6f, hz))
            drive.update(1f / 30f, life)
            val flight = life.flight ?: continue
            if (flight.way == dev.inkweaver.app.paint.Flight.Way.LOOK) looked = true
            highest = maxOf(highest, flight.y)
            length = (skin.bounds.maxX - skin.bounds.minX).coerceAtLeast(skin.bounds.maxZ - skin.bounds.minZ) * life.scaleMul
            val c = cos(life.yaw); val s = sin(life.yaw)
            val p = drive.pose[0]!!
            fun world(i: Int): FloatArray {
                val x = p[i] * life.scaleMul; val z = p[i + 2] * life.scaleMul
                return floatArrayOf(life.offsetX + x * c + z * s, life.offsetY + p[i + 1] * life.scaleMul, life.offsetZ - x * s + z * c)
            }
            for (i in p.indices step 33) {
                val w = world(i)
                lowest = minOf(lowest, w[1])
                if (w[1] < 1.7f) closest = minOf(closest, hypot(w[0] - hx, w[2] - hz))
            }
            heads += floatArrayOf(flight.x, flight.y, flight.z)
            // Once it flies freely round them, the tail is where the head has been.
            if (!looked && flight.way == dev.inkweaver.app.paint.Flight.Way.CIRCLE && heads.size > 150) {
                val w = world(tail)
                val off = heads.minOf { h -> hypot(hypot(h[0] - w[0], h[1] - w[1]), h[2] - w[2]) }
                worstTail = maxOf(worstTail, off / length)
            }
        }
        val said = "$name: length $length tail off the path $worstTail lowest $lowest closest $closest highest $highest"
        println(said)
        assertTrue("never took off, $said", highest > 2f)
        assertTrue("never came down to look, $said", looked)
        assertTrue("tail off the path, $said", worstTail < TAIL_OFF)
        assertTrue("into the ground, $said", lowest > -0.05f)
        assertTrue("into the person, $said", closest > 0.3f)
    }

    private companion object {
        /** Of its own length: the wave and the body's own shape about the spine. */
        const val TAIL_OFF = 0.2f
    }
}
