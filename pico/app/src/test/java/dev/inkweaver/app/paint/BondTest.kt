package dev.inkweaver.app.paint

import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.BondWord
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.DetailBuilder
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormLimits
import dev.inkweaver.app.form.Sculptor
import dev.inkweaver.app.form.Situation
import java.io.File
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-63: three very different bonds, stored with neutral names, played by the same code through one visit: the person
 * comes, stays, goes and comes again. With `SKIN_DUMP` set, sixteen moments of each are written out to be drawn.
 */
class BondTest {
    private val dt = 1f / 60f

    private fun design(body: String, bond: String, stature: Float? = null): FormDesign {
        val text = File("src/test/resources/ai/answer-$body.json").readText()
        val block = (stature?.let { "\"stature\":$it," } ?: "") + "\"bond\":" + File("src/test/resources/bond/$bond.json").readText()
        // Into the answer's own life where it has one, else a life of nothing but the bond.
        val life = Regex("\"life\"\\s*:\\s*\\{")
        val with = if (life.containsMatchIn(text)) text.replaceFirst(life, "\"life\":{$block,") else "{\"life\":{$block}," + text.trim().removePrefix("{")
        return (DesignParser.parse(with) as DesignResult.Success).design
    }

    private class Visit(val words: MutableSet<BondWord>, val seen: MutableSet<Situation>, val gaps: MutableList<Float>) {
        var nearest = 99f
        /** The same from the head itself, height and all. */
        var lens = 99f
        var sideways = 0f
        var table = ""
    }

    private fun visit(name: String, d: FormDesign, dump: File?): Visit {
        val sc = Sculptor.build(d.parts, 0xffffff, FormLimits())!!
        val groups = DetailBuilder.build(d.details, sc, FormLimits())
        var gy = 9f; var rad = 0.2f
        for (i in sc.mesh.positions.indices step 3) {
            gy = min(gy, sc.mesh.positions[i + 1]); rad = max(rad, hypot(sc.mesh.positions[i], sc.mesh.positions[i + 2]))
        }
        val front = BodyFront.angle(d)
        val rig = PartRig.create(d, groundY = gy, frontAngle = front)!!
        val meshes = listOf(sc.mesh) + groups.map { it.mesh }
        val skin = rig.bindSmooth(sc.mesh.positions, indices = sc.mesh.indices)
        val binds = LinkedHashMap<Int, PartRig.SkinBinding>()
        binds[0] = skin
        groups.forEachIndexed { i, g -> binds[i + 1] = rig.bindDetailsByComponent(g.mesh.positions, g.mesh.indices, skinBind = skin) }
        val life = CreatureLife(d, rad * 0.85f, emptyList(), 1L, legCount = rig.legCount, frontAngle = front)
        val drive = RigDrive(PreparedPartRig(rig, binds))
        val out = Visit(linkedSetOf(), linkedSetOf(), ArrayList())
        val lines = StringBuilder()
        val table = StringBuilder()
        // The person: metres from the body's home at each second of the visit.
        val way = listOf(0f to 9f, 2f to 9f, 8f to 4f, 22f to 4f, 28f to 9f, 32f to 9f, 38f to 4f, 48f to 4f)
        fun at(t: Float): Float {
            val i = way.indexOfLast { it.first <= t }.coerceIn(0, way.size - 2)
            val (a, x) = way[i]; val (b, y) = way[i + 1]
            return x + (y - x) * ((t - a) / (b - a)).coerceIn(0f, 1f)
        }
        var frame = 0
        var lastX = 0f
        while (frame < 48 * 60) {
            frame++
            val t = frame * dt
            val head = floatArrayOf(0f, 1.65f, at(t))
            life.advance(t, head)
            drive.update(dt, life)
            life.word?.let { out.words += it }
            life.situation?.let { out.seen += it }
            val gap = hypot(head[0] - life.offsetX, head[2] - life.offsetZ)
            out.sideways += kotlin.math.abs(life.offsetX - lastX); lastX = life.offsetX
            var near = 99f
            if (frame % 6 == 0) {
                val c = cos(life.yaw); val s = sin(life.yaw)
                for (p in binds.keys.map { drive.pose[it]!! }) for (i in p.indices step 3) {
                    val x = p[i] * life.scaleMul; val z = p[i + 2] * life.scaleMul
                    val across = hypot(x * c + z * s + life.offsetX - head[0], -x * s + z * c + life.offsetZ - head[2])
                    near = min(near, across)
                    out.lens = min(out.lens, hypot(across, p[i + 1] * life.scaleMul * life.squashY + life.offsetY - head[1]))
                }
                out.nearest = min(out.nearest, near)
                if (near < 0.3f) println("LENS $name $t $near ${life.word} gap=$gap")
            }
            if (frame % 180 == 0) {
                out.gaps += gap
                table.appendLine("| ${t.toInt()} | ${"%.1f".format(head[2])} | ${"%.1f".format(gap)} | ${"%.1f".format(near)} | ${life.word?.name?.lowercase() ?: ""} |")
                lines.append("${t.toInt()}s ${life.word?.name?.lowercase() ?: ""}|${life.offsetX} ${life.offsetY} ${life.offsetZ} ${life.yaw} ${life.scaleMul} ${life.squashY} ${head[0]} ${head[2]} ${life.pitchDeg} ${life.rollDeg + life.rollSpinDeg}|")
                lines.appendLine(binds.keys.joinToString(";") { drive.pose[it]!!.joinToString(" ") })
            }
        }
        out.table = "| s | person | body | nearest | word |\n|---|---|---|---|---|\n$table"
        if (dump != null) {
            dump.mkdirs()
            File(dump, "m_$name.txt").writeText(meshes.withIndex().joinToString("\n") { (i, m) -> "${if (i == 0) d.skin.tint else groups[i - 1].color} ${m.indices.joinToString(" ")}" })
            File(dump, "p_$name.txt").writeText(lines.toString())
            File(dump, "t_$name.md").writeText(out.table)
        }
        return out
    }

    @Test
    fun threeBondsAreThreeDifferentBeings() {
        val dump = System.getenv("BOND_DUMP")?.let { File(it) }
        val one = visit("one", design("cat", "one"), dump)
        val two = visit("two", design("long", "two"), dump)
        val three = visit("three", design("shelled", "three"), dump)
        for ((n, v) in listOf("one" to one, "two" to two, "three" to three)) {
            println("BOND $n words=${v.words} situations=${v.seen} nearest=${v.nearest} sideways=${v.sideways}\n${v.table}")
        }
        // One comes up to be touched, never into the lens; two keeps far off and roars; three goes to and fro.
        assertTrue("one rubs: ${one.words}", BondWord.RUB in one.words || BondWord.NUZZLE in one.words)
        // A body of the drawing's size keeps its surface 1.5 m off; no held lean reaches nearer than that any more (IW-68).
        // Head on, its front is what comes nearest, and that stays a little farther off than a flank did (IW-105).
        assertTrue("one comes close: ${one.nearest}", one.nearest in 0.3f..2f)
        assertTrue("two roars: ${two.words}", BondWord.ROAR in two.words)
        assertTrue("two stays away: ${two.nearest}", two.nearest >= 1.5f)
        assertTrue("two is farther than one", two.gaps.average() > one.gaps.average() + 0.7)
        assertTrue("three dances: ${three.words}", BondWord.DANCE in three.words)
        assertTrue("three goes to and fro: ${three.sideways} against ${two.sideways}", three.sideways > 3f)
    }

    /** IW-66: the same visit at real sizes. */
    @Test
    fun atTheirOwnSizesTheyComeNearButNeverIntoTheLens() {
        val dump = System.getenv("STATURE_DUMP")?.let { File(it) }
        val all = listOf(
            "small" to design("cat", "one", 0.9f), "tall" to design("long", "two", 2.6f),
            "tiny" to design("shelled", "three", 0.5f), "huge" to design("bird", "two", 7f),
        ).map { (n, d) -> n to visit(n, d, dump) }
        for ((n, v) in all) println("STATURE $n words=${v.words} nearest=${v.nearest} lens=${v.lens}\n${v.table}")
        for ((n, v) in all) assertTrue("$n into the lens: ${v.lens}", v.lens >= 0.45f)
        val near = all.associate { (n, v) -> n to v.nearest }
        assertTrue("the small one comes to their legs: $near", near["small"]!! < 0.9f)
        assertTrue("the large one stands farther off: $near", near["huge"]!! > near["small"]!! + 1f)
    }

    @Test
    fun aBondIsReadSafely() {
        val d = design("cat", "one")
        assertEquals(4, d.life!!.bond!!.answers.size)
        val text = File("src/test/resources/ai/answer-cat.json").readText()
        val odd = """{"life":{"bond":{"space":{"keep":999,"give":-4,"dare":0},"when":[{"on":"nonsense","do":[{"do":"rub"}]},7,{"on":"reach","do":[{"do":"fly_to_the_moon"},{"do":"SIT","secs":99}]}]}},""" +
            text.trim().removePrefix("{")
        val bond = (DesignParser.parse(odd) as DesignResult.Success).design.life!!.bond!!
        assertEquals(8f, bond.space.keep)
        assertEquals(0f, bond.space.give)
        assertEquals(0.35f, bond.space.dare)
        assertEquals(listOf(Situation.REACH), bond.answers.keys.toList())
        assertEquals(8f, bond.answers[Situation.REACH]!![0][0].secs)
        val without = (DesignParser.parse(text) as DesignResult.Success).design
        assertNull(without.life?.bond)
    }

    @Test
    fun trustGrowsWithGentlenessAndFallsWithRushing() {
        val life = CreatureLife(design("cat", "one"), 0.8f, emptyList(), 1L)
        var t = 0f
        fun run(secs: Float, z: (Float) -> Float) {
            val from = t
            while (t < from + secs) { t += dt; life.advance(t, floatArrayOf(0f, 1.65f, z(t - from))) }
        }
        run(2f) { 7f }
        val first = life.trust
        run(20f) { max(3.5f, 7f - 0.7f * it) }
        val eased = life.trust
        assertTrue("$first then $eased", eased > first + 0.1f)
        run(3f) { 9f }
        run(3f) { max(2f, 9f - 2.5f * it) }
        assertTrue("${life.trust} after a rush", life.trust < eased - 0.2f)
    }
}
