package dev.inkweaver.app.touch

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.FormMesh
import dev.inkweaver.app.paint.CreatureLife
import dev.inkweaver.app.paint.Flight
import dev.inkweaver.app.paint.PaintLimits
import dev.inkweaver.app.paint.PartRig
import dev.inkweaver.app.paint.PreparedPartRig
import dev.inkweaver.app.paint.RigDrive
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/** What flies, of any shape: its body goes where its head went, and neither into the ground nor into the person. */
class FlightTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    @Test
    fun aFlyerSlowsIntoAHoverAndResumesItsRoute() {
        val rng = Random(seedSaid.value)
        val dt = 1f / 60f
        repeat(20) {
            val body = 0.4f + rng.nextFloat() * 3f
            val f = Flight(body).apply { start(0f, 2f, 0f, rng.nextFloat() * 6f) }
            repeat(120) { f.step(dt, false, 0f, 0f, 0f, 0f, 0f) }
            val moving = f.speed
            f.hover(dt)
            assertTrue("hover should start with gentle braking", f.speed in 0.01f..<moving)
            repeat(120) { f.hover(dt) }
            val x = f.x; val y = f.y; val z = f.z
            repeat(30) { f.hover(dt) }
            assertTrue("hover should stay in place", hypot(f.x - x, f.z - z) < 0.001f)
            assertTrue("hover should stay alive at the same height", kotlin.math.abs(f.y - y) in 0.001f..0.05f)
            repeat(60) { f.step(dt, false, 0f, 0f, 0f, 0f, 0f) }
            assertTrue("the flyer should resume its route", hypot(f.x - x, f.z - z) > 0.2f)
        }
    }

    @Test
    fun aFloatingThingShowsItsEdgeAndBackWithoutTurning() {
        val seed = MadeUpBeings.seed()
        val rng = Random(seed)
        repeat(12) {
            val width = 0.7f + rng.nextFloat() * 1.1f
            val height = 0.3f + rng.nextFloat() * 0.6f
            val depth = width / (5f + rng.nextFloat() * 8f)
            val stature = 1.4f + rng.nextFloat() * 1.8f
            val json = """{"kind":"abstract","parts":[{"k":"box","c":[0,1,0],"s":[$width,$height,$depth]}],
                "life":{"stature":$stature,"motion":{"carry":"float"},"can":{"fly":1}},"world":{"setting":"air"}}"""
            val design = (DesignParser.parse(json) as DesignResult.Success).design
            val life = CreatureLife(design, width, emptyList(), rng.nextLong(), frontAngle = BodyFront.angle(design))
            life.firstSeen = true
            val bearing = rng.nextFloat() * 2f * kotlin.math.PI.toFloat()
            val viewer = floatArrayOf(3f * sin(bearing), EYE, 3f * cos(bearing), -sin(bearing), -cos(bearing))
            life.advance(0f, viewer)
            life.advance(1f / 30f, viewer)
            val drawnYaw = life.yaw
            var edge = false
            var back = false
            for (frame in 2..1200) {
                val time = frame / 30f
                val angle = bearing + ((time - 10f) / 30f).coerceIn(0f, 1f) * 2f * kotlin.math.PI.toFloat()
                viewer[3] = -sin(angle); viewer[4] = -cos(angle)
                viewer[0] = life.offsetX - 3f * viewer[3]; viewer[2] = life.offsetZ - 3f * viewer[4]
                life.advance(time, viewer)
                if (time >= 10f) {
                    assertTrue("seed $seed never entered flight", life.isAirborne)
                    val yaw = CreatureLife.wrapAngle(life.yaw - drawnYaw)
                    assertTrue("seed $seed turned by $yaw at $time s", kotlin.math.abs(yaw) < 0.001f)
                    val projection = cos(angle - life.yaw)
                    edge = edge || kotlin.math.abs(projection) < 0.05f
                    back = back || projection < -0.95f
                }
            }
            assertTrue("seed $seed did not expose the edge and back", edge && back)
        }
    }

    @Test
    fun aFlyerFinishesItsVisitWithoutFollowingTheViewersTurn() {
        val rng = Random(MadeUpBeings.seed())
        repeat(8) {
            val a = rng.nextFloat() * 6.28f
            val px = 6f * cos(a); val pz = 6f * sin(a)
            val f = Flight(0.6f + rng.nextFloat() * 2f)
            val dt = 1f / 60f
            f.start(0f, 2f, 0f, a)
            for (frame in 0..(25 * 60)) {
                f.step(dt, true, px, EYE, pz, 0f, 0f, -cos(a), -sin(a))
                if (f.way == Flight.Way.LOOK) break
            }
            assertTrue("the flyer never came down to look", f.way == Flight.Way.LOOK)

            val startX = f.x; val startZ = f.z
            val look = atan2(startZ - pz, startX - px) + 1.2f
            repeat(48) { f.step(dt, true, px, EYE, pz, 0f, 0f, cos(look), sin(look)) }
            assertTrue("a turn of the viewer's head displaced the visit", f.way == Flight.Way.LOOK)
            assertTrue("the flyer followed the turn", hypot(f.x - startX, f.z - startZ) < 0.55f)

            val distance = hypot(px - startX, pz - startZ)
            var cruised = 0
            repeat(20 * 60) { frame ->
                val bearing = a + 6.28f * frame / (20 * 60)
                val x = startX + cos(bearing) * distance
                val z = startZ + sin(bearing) * distance
                val gaze = atan2(f.z - z, f.x - x)
                f.step(dt, true, x, EYE, z, 0f, 0f, cos(gaze), sin(gaze))
                if (f.way == Flight.Way.CIRCLE && f.speed > 0.4f) cruised++
            }
            assertTrue("the flyer kept visiting during the walk-round", cruised > 16 * 60)
        }
    }
    /** Kites and the like, broad and flat, which visit nobody: they stay before the person, not over their head. */
    @Test
    fun aBroadThingThatVisitsNobodyStaysInThePicture() {
        val seed = MadeUpBeings.seed()
        val rng = Random(seed)
        repeat(400) { n ->
            val long = 1f + rng.nextFloat() * 6f
            val tall = 0.1f + rng.nextFloat() * 0.8f
            val f = Flight(long)
            f.visits = false
            f.hang = tall * rng.nextFloat(); f.tall = tall; f.wide = long; f.floor = f.hang
            val home = rng.nextFloat() * 4f - 2f
            f.start(home, 1f, rng.nextFloat() * 3f, rng.nextFloat() * 6.28f)
            var worst = 0f; var at = ""
            repeat(40 * 60) { frame ->
                f.step(1f / 60f, true, 0f, EYE, 7f, home, 0f, 0f, -1f)
                if (frame > 6 * 60) {
                    val up = Math.toDegrees(atan2(f.y - EYE, hypot(f.x, f.z - 7f)).toDouble()).toFloat()
                    val aside = Math.toDegrees(atan2(f.x, 7f - f.z).toDouble()).toFloat()
                    val bad = maxOf(up, kotlin.math.abs(aside) - 15f)
                    if (bad > worst) { worst = bad; at = "t=${frame / 60} way=${f.way} up=$up aside=$aside x=${f.x} y=${f.y} z=${f.z} hang=${f.hang}" }
                }
            }
            assertTrue("seed $seed, $n: length $long left the picture, $worst degrees $at", worst < 32f)
        }
    }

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

    /** Up, down or sideways: the middle line of the skin never turns at one place as if it had a joint there. */
    @Test
    fun aLongBodyBendsInOneCurve() {
        val seed = System.getenv("INKWEAVER_GATE_SEED")?.toIntOrNull() ?: MadeUpBeings.seed()
        val rng = Random(seed)
        repeat(6) { n -> bends("seed $seed serpent $n", serpent(rng)) }
    }

    private fun serpent(rng: Random): FormDesign {
        fun f(a: Float, b: Float) = a + rng.nextFloat() * (b - a)
        val half = f(1.5f, 2.1f)
        val thick = f(0.1f, 0.22f)
        val spine = (0..6).joinToString(",") { i -> "[${-half + 2 * half * i / 6f},${1f + f(-0.05f, 0.05f)},0,${thick * (0.5f + 0.5f * i / 6f)}]" }
        val json = """{"name":"flyer","kind":"creature","parts":[{"k":"limb","p":[$spine]}],""" +
            """"details":[{"k":"eye","c":[$half,${1f + thick},$thick],"r":${thick * 0.3f},"d":[0.6,0,0.8],"m":true,"color":"#302010"}],""" +
            """"world":{"ground":"grass"},"life":{"motion":{"carry":"float","wave":0},"can":{"fly":1},"stature":${f(2f, 8f)}}}"""
        return (DesignParser.parse(json) as DesignResult.Success).design
    }

    private fun bends(name: String, d: FormDesign) {
        val built = FormEngine.build(d, 7L, PaintLimits.FORM)
        val skin = built.sculpture!!.mesh
        val front = BodyFront.angle(d)
        val rig = PartRig.create(d, groundY = skin.bounds.minY, frontAngle = front)!!
        val drive = RigDrive(PreparedPartRig(rig, mapOf(0 to rig.bindSmooth(skin.positions, indices = skin.indices)), shells = built.sculpture.shells), 0f, 0f)
        val life = CreatureLife(d, 1.5f, emptyList(), 1L, legCount = rig.legCount, frontAngle = front)
        // The skin in slices along the body, tail first.
        val along = FloatArray(skin.positions.size / 3) { skin.positions[it * 3] * cos(front) + skin.positions[it * 3 + 2] * sin(front) }
        val first = along.min(); val wide = (along.max() - first) / SLICES + 1e-4f
        fun turns(p: FloatArray): FloatArray {
            val c = Array(SLICES) { FloatArray(4) }
            for (v in along.indices) {
                val s = c[((along[v] - first) / wide).toInt()]
                for (k in 0..2) s[k] += p[v * 3 + k]
                s[3]++
            }
            for (s in c) for (k in 0..2) s[k] /= s[3]
            return FloatArray(SLICES - 2) { i ->
                val u = FloatArray(3) { c[i + 1][it] - c[i][it] }; val w = FloatArray(3) { c[i + 2][it] - c[i + 1][it] }
                val dot = u[0] * w[0] + u[1] * w[1] + u[2] * w[2]
                acos((dot / (length(u) * length(w))).coerceIn(-1f, 1f))
            }
        }
        val drawn = turns(skin.positions)
        var worst = 0f
        for (frame in 1..1800) {
            val t = frame / 30f
            life.advance(t, floatArrayOf(0f, 1.6f, 7f))
            drive.update(1f / 30f, life)
            if (life.flight == null || frame % 3 != 0) continue
            // The last slice before the head turns with the head.
            val now = turns(drive.pose[0]!!)
            for (i in 0 until now.size - 1) worst = maxOf(worst, now[i] - drawn[i])
        }
        println("$name: sharpest turn $worst")
        assertTrue("a kink of $worst, $name", worst < KINK)
    }

    private fun length(v: FloatArray) = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])

    @Test
    fun theStoredDragonFlies() {
        val text = java.io.File("src/test/resources/ai/answer-dragon.json").readText()
        assertTrue(CreatureLife.flies((DesignParser.parse(text) as DesignResult.Success).design))
    }

    /** Somebody stands still: the eyes come down to theirs, in front of them, and stay. */
    @Test
    fun itLooksSomebodyInTheEyes() {
        val seed = System.getenv("INKWEAVER_GATE_SEED")?.toIntOrNull() ?: MadeUpBeings.seed()
        val rng = Random(seed)
        repeat(6) { n -> meet("seed $seed flyer $n", flyer(rng)) }
        meet("dragon", (DesignParser.parse(java.io.File("src/test/resources/ai/answer-dragon.json").readText()) as DesignResult.Success).design)
    }

    private fun meet(name: String, d: FormDesign) {
        val built = FormEngine.build(d, 7L, PaintLimits.FORM)
        val skin = built.sculpture!!.mesh
        val front = BodyFront.angle(d)
        val rig = PartRig.create(d, groundY = skin.bounds.minY, frontAngle = front)!!
        val drive = RigDrive(PreparedPartRig(rig, mapOf(0 to rig.bindSmooth(skin.positions, indices = skin.indices)), shells = built.sculpture.shells), 0f, 0f)
        val life = CreatureLife(d, 1.5f, emptyList(), 1L, legCount = rig.legCount, frontAngle = front)
        // The skin where each eye is.
        val at = d.details.filterIsInstance<dev.inkweaver.app.form.Eye>().flatMap { e ->
            (if (e.mirror) listOf(1f, -1f) else listOf(1f)).map { side ->
                (0 until skin.positions.size / 3).minBy { v ->
                    val p = skin.positions
                    hypot(hypot(p[v * 3] - e.center.x, p[v * 3 + 1] - e.center.y), p[v * 3 + 2] - e.center.z * side)
                }
            }
        }
        var stayed = 0; var longest = 0; var came = 0f; var lowest = 9f; var closest = 99f
        var up = 0; var seen = 0; var all = 0
        for (frame in 1..2400) {
            val t = frame / 30f
            life.advance(t, floatArrayOf(0f, EYE, 7f))
            drive.update(1f / 30f, life)
            val f = life.flight ?: continue
            val p = drive.pose[0]!!
            val c = cos(life.yaw); val s = sin(life.yaw)
            fun world(v: Int): FloatArray {
                val x = p[v * 3] * life.scaleMul; val z = p[v * 3 + 2] * life.scaleMul
                return floatArrayOf(life.offsetX + x * c + z * s, life.offsetY + p[v * 3 + 1] * life.scaleMul, life.offsetZ - x * s + z * c)
            }
            val eyes = FloatArray(3)
            for (v in at) world(v).forEachIndexed { i, a -> eyes[i] += a / at.size }
            val flat = hypot(eyes[0], eyes[2] - 7f)
            // Level with them, or as low as a head that high over its own feet can come, and then little above.
            val level = kotlin.math.abs(eyes[1] - EYE) < maxOf(0.25f, 0.29f * flat)
            val look = f.way == dev.inkweaver.app.paint.Flight.Way.LOOK
            if (look && level) { if (stayed++ == 0 && came == 0f) came = t; longest = maxOf(longest, stayed) } else stayed = 0
            if (look) {
                for (v in p.indices.step(33)) { val w = world(v / 3); lowest = minOf(lowest, w[1]); if (w[1] < 1.7f) closest = minOf(closest, hypot(w[0], w[2] - 7f)) }
            } else if (f.way == dev.inkweaver.app.paint.Flight.Way.CIRCLE && came > 0f && t > came + 25f) {
                // Round again, after its visit and its way back up.
                val high = Math.toDegrees(kotlin.math.atan2((f.y - EYE).toDouble(), hypot(f.x, f.z - 7f).toDouble()))
                all++
                // About level with them: its middle is at their eyes (IW-197).
                if (high in -20.0..25.0) up++
                if (f.z < 7f) seen++
            }
        }
        val said = "$name: came after $came, looked ${longest / 30f} s, lowest $lowest closest $closest, circling up $up in front $seen of $all"
        println(said)
        assertTrue("too late, $said", came > 0f && came < 25f)
        assertTrue("did not stay, $said", longest >= 6 * 30)
        assertTrue("into the ground, $said", lowest > -0.1f)
        assertTrue("into the person, $said", closest > 0.3f)
        if (all > 60) assertTrue("not where it is seen, $said", up > 0.7f * all && seen > 0.8f * all)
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
        const val EYE = 1.65f
        const val SLICES = 10
        /** Radians between two slices of a tenth of the body each, over what was drawn. */
        const val KINK = 0.45f
    }
}
