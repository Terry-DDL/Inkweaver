package dev.inkweaver.app.paint

import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.touch.ActPlayer
import dev.inkweaver.app.touch.Obstacle
import dev.inkweaver.app.touch.ProximityState
import dev.inkweaver.app.touch.ProximityZone
import java.io.File
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-70: stored answers to drawings of very different kinds, each walked up to as a person does it: come, stand, go,
 * come again, reach. Every answer in the folder is held to the same.
 */
class AnythingTest {
    private val dt = 1f / 30f

    /** What one walk showed. */
    private class Seen {
        var lowest = 9f
        var highest = 0f
        var fired = 0
        var moved = 0f
        var jump = 0f
        var answered = 0f
        val words = LinkedHashSet<String>()
    }

    @Test
    fun everyBeingOfTheDeviceStandsUpAndAnswersAPerson() {
        val errs = java.util.Collections.synchronizedList(ArrayList<String>())
        LocalDesignTest().drawings.toList().parallelStream().forEach { (name, strokes) ->
            val seen = walk(name, dev.inkweaver.app.form.LocalDesign.of(strokes, 3L)!!.design)
            println("LOCALWALK $name low=${"%.2f".format(seen.lowest)} high=${"%.2f".format(seen.highest)} moved=${"%.2f".format(seen.moved)} answered=${"%.2f".format(seen.answered)} words=${seen.words}")
            if (seen.lowest < -0.6f) errs += "$name sinks to ${seen.lowest}"
            if (seen.moved < 0.02f && seen.answered < 0.05f) errs += "$name is dead"
        }
        assertTrue(errs.joinToString(), errs.isEmpty())
    }

    @Test
    fun everyStoredAnswerStandsUpAndAnswersAPerson() {
        val files = File("src/test/resources/anything").listFiles { f -> f.extension == "json" }!!.sorted()
        val errs = java.util.Collections.synchronizedList(ArrayList<String>())
        files.toList().parallelStream().forEach { file ->
            val name = file.nameWithoutExtension
            val result = DesignParser.parse(file.readText())
            assertTrue("$name is not read", result is DesignResult.Success)
            val seen = walk(name, (result as DesignResult.Success).design)
            println("ANY $name low=${"%.2f".format(seen.lowest)} high=${"%.2f".format(seen.highest)} moved=${"%.2f".format(seen.moved)} " +
                "jump=${"%.2f".format(seen.jump)} rules=${seen.fired} answered=${"%.2f".format(seen.answered)} words=${seen.words}")
            if (seen.lowest < -0.6f) errs += "$name sinks to ${seen.lowest}"
            if (seen.moved < 0.02f && seen.answered < 0.05f) errs += "$name is dead"
        }
        assertTrue(errs.joinToString(), errs.isEmpty())
    }

    private fun walk(name: String, d: FormDesign): Seen {
        val seen = Seen()
        val world = PaintedWorld.of(FormEngine.build(d, 7L, PaintLimits.FORM), d.skin, 7L)
        val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
        assertTrue("$name has no body", batches.isNotEmpty())
        checkLasting(name, world)
        var x0 = 9f; var x1 = -9f; var z0 = 9f; var z1 = -9f; var y0 = 9f; var y1 = -9f
        for (b in batches) for (i in b.positions.indices step 3) {
            x0 = min(x0, b.positions[i]); x1 = max(x1, b.positions[i])
            y0 = min(y0, b.positions[i + 1]); y1 = max(y1, b.positions[i + 1])
            z0 = min(z0, b.positions[i + 2]); z1 = max(z1, b.positions[i + 2])
        }
        val midX = (x0 + x1) / 2; val midZ = (z0 + z1) / 2
        val front = dev.inkweaver.app.form.BodyFront.angle(d)
        val life0 = d.effectiveLife()
        val rigs = life0.moves || life0.motion != null || d.nature.moves || d.kind == dev.inkweaver.app.form.DesignKind.CREATURE
        val rig = if (rigs) PartRig.create(d, groundY = y0, frontAngle = front) else null
        val binds = LinkedHashMap<Int, PartRig.SkinBinding>()
        if (rig != null) {
            var skin: PartRig.SkinBinding? = null
            batches.forEachIndexed { i, b ->
                if (b.texture != PaintTexture.GRAIN) {
                    binds[i] = rig.bindSmooth(b.positions, indices = b.indices)
                    if (b.texture == PaintTexture.SKIN) skin = binds[i]
                }
            }
            batches.forEachIndexed { i, b -> if (b.texture == PaintTexture.GRAIN) binds[i] = rig.bindDetailsByComponent(b.positions, b.indices, skinBind = skin) }
        }
        val drive = RigDrive(if (rig != null && binds.isNotEmpty()) PreparedPartRig(rig, binds) else null, midX, midZ)
        val obstacles = world.worldItems.map { Obstacle(it.x, it.z, it.core) }
        val life = CreatureLife(d, world.sculptureReach, obstacles, 7L, legCount = rig?.legCount ?: 0, frontAngle = front)
        val plan = SubjectActPlan.of(d, batches.map { it.positions }, batches.map { it.indices }, BooleanArray(batches.size) { batches[it].texture == PaintTexture.SOLID })
        val player = plan?.let { p ->
            ActPlayer(p.rules) { rule ->
                seen.fired++
                val step = rule.step
                seen.words.add("${rule.on}:${rule.step ?: rule.kind}".lowercase())
                if (rule.kind == dev.inkweaver.app.form.ActKind.STEP && step != null) life.play(dev.inkweaver.app.form.LifeStep(step, strength = 0.7f, secs = maxOf(0.6f, rule.secs)))
            }
        }
        val prox = ProximityState()
        var hx = 0f; var hz = 7f
        var t = 0f
        var last: FloatArray? = null
        val world3 = batches.map { FloatArray(it.positions.size) }
        while (t < 46f) {
            t += dt
            // Where the person means to be: this far from the thing, on the side they are on now.
            val cx = midX + life.offsetX; val cz = midZ + life.offsetZ
            val size = world.sculptureReach * life.scale
            val away = when {
                t < 5f -> null
                t < 19f -> size + 1.1f
                t < 29f -> 7.5f
                t < 38f -> size + 1.1f
                else -> size + 0.25f
            }
            if (away != null) {
                val dx = hx - cx; val dz = hz - cz
                val k = hypot(dx, dz).coerceAtLeast(1e-3f)
                val gx = cx + dx / k * away; val gz = cz + dz / k * away
                val g = hypot(gx - hx, gz - hz)
                val s = min(1f, 0.9f * dt / g.coerceAtLeast(1e-4f))
                hx += (gx - hx) * s; hz += (gz - hz) * s
            }
            val head = floatArrayOf(hx, 1.65f, hz)
            life.advance(t, head)
            val c = cos(-life.yaw); val s = sin(-life.yaw)
            val k = life.scale
            val dx = hx - life.offsetX - midX; val dz = hz - life.offsetZ - midZ
            val local = floatArrayOf(midX + (dx * c + dz * s) / k, (1.65f - life.offsetY) / k, midZ + (dz * c - dx * s) / k)
            drive.update(dt, life, localHead = local)
            if (plan != null) {
                // As the stage does it: near and far in the room's metres, not the drawing's (ActStage.updateSubjectProximity).
                prox.radius = (world.sculptureReach * k).coerceAtLeast(0.25f)
                prox.y = (world.sculptureReach * k * 0.5f).coerceIn(0.4f, 1.8f)
                prox.x = midX * k; prox.z = midZ * k
                prox.update(dt, floatArrayOf(local[0] * k, local[1] * k, local[2] * k))
                val tag = if (prox.zone.ordinal >= ProximityZone.NEAR.ordinal) plan.parts.nearest(local[0], local[1], local[2]) else ""
                player!!.proximity(tag, prox.zone, prox.rushing)
                player.advance(dt)
            }

            // The body as it stands in the world this frame.
            val cy = cos(life.yaw); val sy = sin(life.yaw)
            val pitch = Math.toRadians(life.pitchDeg.toDouble()).toFloat()
            val roll = Math.toRadians((life.rollDeg + life.rollSpinDeg).toDouble()).toFloat()
            val squash = life.squashY.coerceIn(0.6f, 1.45f)
            val wide = life.scaleMul / kotlin.math.sqrt(squash)
            var low = 9f; var high = -9f
            batches.forEachIndexed { n, b ->
                val pose = (binds[n]?.outPos ?: b.positions).copyOf()
                if (plan != null && player!!.visible) {
                    plan.deform(n, pose, player::value)
                    for (i in pose.indices) seen.answered = max(seen.answered, kotlin.math.abs(pose[i] - (binds[n]?.outPos ?: b.positions)[i]))
                }
                for (i in pose.indices) assertTrue("$name is not finite", pose[i].isFinite())
                val to = world3[n]
                for (i in pose.indices step 3) {
                    val px = (pose[i] - midX) * wide; val py = pose[i + 1] * life.scaleMul * squash; val pz = (pose[i + 2] - midZ) * wide
                    val rx = px * cos(roll) - py * sin(roll); val ry = px * sin(roll) + py * cos(roll)
                    val qy = ry * cos(pitch) - pz * sin(pitch); val qz = ry * sin(pitch) + pz * cos(pitch)
                    to[i] = midX + life.offsetX + rx * cy + qz * sy
                    to[i + 1] = life.offsetY + qy
                    to[i + 2] = midZ + life.offsetZ + qz * cy - rx * sy
                    low = min(low, to[i + 1]); high = max(high, to[i + 1])
                }
            }
            if (t > 4f) {
                seen.lowest = min(seen.lowest, low); seen.highest = max(seen.highest, high)
                val prev = last
                if (prev != null) {
                    var step = 0f
                    var at = 0
                    for (p in world3) for (i in p.indices step 3) {
                        step = max(step, hypot(hypot(p[i] - prev[at], p[i + 1] - prev[at + 1]), p[i + 2] - prev[at + 2])); at += 3
                    }
                    seen.moved = max(seen.moved, step / dt); seen.jump = max(seen.jump, step)
                }
                val now = FloatArray(world3.sumOf { it.size })
                var at = 0
                for (p in world3) { p.copyInto(now, at); at += p.size }
                last = now
            }
            if (life.word != null) seen.words.add(life.word.toString().lowercase())
        }
        return seen
    }

    /** Only what may never change with the picture: finite numbers, colours in range, triangles of existing points, the budget. */
    private fun checkLasting(label: String, w: PaintedWorld) {
        assertTrue("$label ${w.triangles} triangles", w.triangles <= w.limit)
        for (b in w.batches + w.movers.map { it.batch } + w.fields.map { it.batch } + listOfNotNull(w.shadows, w.subjectShadow, w.petals?.petal)) {
            assertTrue("$label NaN", b.positions.all { it.isFinite() } && b.uvs.all { it.isFinite() })
            assertTrue("$label colour", b.colors.all { it in 0f..1f } && b.inkColors.all { it in 0f..1f })
            assertTrue("$label index", b.indices.all { it in 0 until b.positions.size / 3 })
        }
    }
}
