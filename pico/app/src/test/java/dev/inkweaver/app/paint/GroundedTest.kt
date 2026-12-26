package dev.inkweaver.app.paint

import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.parsed
import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-175: what stands or rolls touches the ground, measured on the meshes a person sees. */
class GroundedTest {
    private fun low(d: FormDesign): Float {
        val world = PaintedWorld.of(FormEngine.build(d, 7, PaintLimits.FORM), d.skin, 7)
        return world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 && it.positions.isNotEmpty() }
            .minOf { b -> (1 until b.positions.size step 3).minOf { b.positions[it] } }
    }

    /** Wagons nobody drew: random size, wheels and height over the ground. */
    @Test fun madeUpThingsOnWheelsStand() {
        val bad = (0 until 12).mapNotNull { seed ->
            val r = Random(seed)
            val wheel = 0.15f + 0.3f * r.nextFloat()
            val up = 1.2f * r.nextFloat() - 0.3f
            val long = 0.6f + r.nextFloat()
            val y = wheel + up
            val d = parsed(
                """{"kind":"object","legs":0,"world":{"ground":"sand"},"life":{"motion":{"carry":"roll"}},"parts":[
                {"k":"box","c":[0,${y + wheel * 1.5f},0],"s":[$long,${wheel * 0.8f},0.4]},
                {"m":1,"k":"ball","c":[${long * 0.7f},$y,0.45],"s":[$wheel,$wheel,${wheel * 0.4f}]},
                {"m":1,"k":"ball","c":[${-long * 0.7f},$y,0.45],"s":[$wheel,$wheel,${wheel * 0.4f}]}]}""",
            )
            val l = low(d)
            if (l in -0.08f..0.08f) null else "seed $seed up $up: $l"
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun keptAnswersThatStandOrRollTouchTheGround() {
        val root = File("src/test/resources")
        val bad = listOf("rough", "rough2").flatMap { File(root, it).listFiles { f -> f.extension == "json" }!!.sorted() }.mapNotNull { f ->
            val d = (DesignParser.parse(f.readText()) as? DesignResult.Success)?.design ?: return@mapNotNull null
            if (d.kind != DesignKind.OBJECT || d.effectiveLife().effectiveMotion(d).carry != MotionCarry.ROLL) return@mapNotNull null
            val l = low(d)
            if (l in -0.08f..0.08f) null else "${f.parentFile.name}/${f.name}: $l"
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }
}
