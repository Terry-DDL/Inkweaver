package dev.inkweaver.app.gate

import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.LocalDesign
import dev.inkweaver.app.paint.LocalDesignTest
import java.io.File
import kotlin.random.Random

/** The bodies the gate measures: every stored answer, the stand-ins for the drawings and made-up designs from a seed. */
internal object GateBodies {
    fun all(seed: Int): List<Pair<String, FormDesign>> = stored() + standIns() + madeUp(seed)

    /** A few of each sort, for the quick form. */
    fun quick(seed: Int): List<Pair<String, FormDesign>> {
        val some = setOf("ai/answer-cat", "ai/answer-bird", "ai/answer-house", "anything/a01", "anything/a04", "motion/crab", "motion/kite", "form/design-carp")
        return stored().filter { it.first in some } + standIns().take(3) + madeUp(seed).take(5)
    }

    private fun stored(): List<Pair<String, FormDesign>> {
        val root = File("src/test/resources")
        return root.walkTopDown().filter { it.isFile && it.extension == "json" }
            .map { it.relativeTo(root).invariantSeparatorsPath.removeSuffix(".json") to it }
            .sortedBy { it.first }
            .mapNotNull { (name, file) ->
                val design = (DesignParser.parse(file.readText()) as? DesignResult.Success)?.design
                design?.takeIf { it.parts.isNotEmpty() }?.let { name to it }
            }.toList()
    }

    private fun standIns() = LocalDesignTest().drawings.map { (name, strokes) -> "standin/$name" to LocalDesign.of(strokes, 3L)!!.design }

    /** A trunk and a head with two eyes; sometimes legs, wings or a tail; any ground, any real size. */
    private fun madeUp(seed: Int): List<Pair<String, FormDesign>> {
        val rng = Random(seed)
        return List(40) { n ->
            fun f(from: Float, to: Float) = from + rng.nextFloat() * (to - from)
            val half = f(0.3f, 1.4f)
            val y = f(0.7f, 1.6f)
            val thick = f(0.15f, 0.45f)
            val head = f(0.2f, 0.42f)
            val hx = half + head * 0.6f
            val hy = y + f(0.1f, 0.6f)
            val parts = arrayListOf(
                """{"k":"limb","p":[[${-half},$y,0,${thick * 0.7f}],[0,${y + f(-0.1f, 0.1f)},0,$thick],[$half,$y,0,${thick * 0.8f}]]}""",
                """{"k":"limb","p":[[$half,$y,0,${thick * 0.6f}],[$hx,$hy,0,${head * 0.6f}]]}""",
                """{"k":"ball","c":[$hx,$hy,0],"s":[$head,$head,$head]}""",
            )
            val pairs = rng.nextInt(4)
            repeat(pairs) { i ->
                val x = -half * 0.8f + half * 1.6f * (if (pairs == 1) 0.5f else i / (pairs - 1f))
                parts += """{"k":"limb","m":true,"move":"step","p":[[$x,$y,${thick * 0.6f},${thick * 0.4f}],[${x + 0.1f},${y * 0.5f},${thick + 0.1f},0.08],[$x,0.07,${thick + 0.12f},0.07]]}"""
            }
            if (rng.nextInt(3) == 0) parts += """{"k":"limb","m":true,"move":"flap","p":[[0,$y,${thick * 0.7f},0.1],[-0.1,${y + 0.25f},${thick + 0.55f},0.07],[-0.3,${y + 0.15f},${thick + 1.2f},0.04]]}"""
            if (rng.nextBoolean()) parts += """{"k":"limb","move":"wag","p":[[${-half},$y,0,${thick * 0.4f}],[${-half - 0.4f},${y + 0.2f},0,0.08],[${-half - 0.7f},${y + 0.45f},0,0.05]]}"""
            val eye = """{"k":"eye","c":[${hx + head * 0.55f},${hy + head * 0.2f},${head * 0.78f}],"r":${head * 0.2f},"d":[0.6,0,0.8],"m":true,"color":"#302010"}"""
            val stature = if (rng.nextBoolean()) ""","life":{"stature":${f(0.3f, 4f)}}""" else ""
            val ground = listOf("grass", "sand", "snow", "water")[rng.nextInt(4)]
            val json = """{"name":"made $n","kind":"creature","parts":[${parts.joinToString(",")}],"details":[$eye],""" +
                """"world":{"mood":"${listOf("dawn", "noon", "dusk", "night")[rng.nextInt(4)]}","ground":"$ground"}$stature}"""
            "made/$seed-${"%02d".format(n)}" to (DesignParser.parse(json) as DesignResult.Success).design
        }
    }
}
