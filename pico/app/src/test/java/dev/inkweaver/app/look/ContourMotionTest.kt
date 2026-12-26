package dev.inkweaver.app.look

import dev.inkweaver.app.form.BaseAnswer
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.disturbAnswer
import dev.inkweaver.app.form.parsed
import dev.inkweaver.app.paint.PaintLimits
import dev.inkweaver.app.paint.Contours
import dev.inkweaver.app.paint.PaintedBatch
import dev.inkweaver.app.paint.PaintedWorld
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class ContourMotionTest {
    private val size = 256
    private val dt = 1f / 30f
    private val actions = listOf(null, LifeAction.REAR, LifeAction.COIL, LifeAction.FLY, LifeAction.CALL)

    @Test
    fun foldedContoursStayAtTheSilhouette() {
        val names = listOf("05", "10", "11", "01", "02", "03", "06", "07", "08", "09")
        val pool = names.map { name ->
            val json = checkNotNull(javaClass.getResource("/rough/$name.json")).readText()
            val design = parsed(json)
            BaseAnswer(name, design, design.details.any { it is Eye })
        }
        val seed = System.getProperty("inkweaver.contourSeed", "1180").toInt()
        val random = Random(seed)
        val order = pool.indices.shuffled(random)
        val samples = pool.take(3).map { "rough/${it.label}" to it.design } +
            order.indices.map { i ->
                val caseSeed = if (i == 0) seed else random.nextInt()
                val case = disturbAnswer(caseSeed, i, pool, pool.filter { it.hadEyes }, order)
                "$caseSeed/${case.base.label}/${case.mutations}" to case.design
            }
        val failures = samples.flatMap { (label, design) -> inspect(label, design, seed.toLong()) }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun stillCreatureAndLiveRigidObjectKeepTheirOutlines() {
        val creature = parsed(checkNotNull(javaClass.getResource("/rough/10.json")).readText())
        val still = PaintedWorld.of(FormEngine.build(creature, 7L, PaintLimits.FORM), creature.skin, 7L)
        assertTrue("still creature retains its hull", still.batches.any { it.contourBase != null })

        val rigid = parsed(checkNotNull(javaClass.getResource("/form/design-lighthouse.json")).readText())
        val live = PaintedWorld.of(FormEngine.build(rigid, 7L, PaintLimits.FORM), rigid.skin, 7L)
        assertTrue("live rigid subject retains its hull", live.batches.any { it.contourBase != null })
    }

    @Test
    fun pullsAnInvertedFaceInAndKeepsAnUnfoldedLine() {
        val skin = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 2f, 0f, 0f, 3f, 0f, 0f, 2f, 1f, 0f)
        val shell = skin.copyOf().also { for (i in 2 until it.size step 3) it[i] = 0.01f }
        val standing = shell.copyOf()
        val triangles = intArrayOf(0, 2, 1, 3, 5, 4)
        val check = Contours.PoseClearance(shell, skin, triangles, Array(6) { skin }, IntArray(6) { it * 3 })
        check.pullIn()
        assertArrayEquals(standing, shell, 0f)
        org.junit.Assert.assertArrayEquals(triangles, check.visibleIndices)
        shell[0] = 2f
        check.pullIn()
        assertArrayEquals(skin.copyOfRange(0, 9), shell.copyOfRange(0, 9), 0f)
        assertArrayEquals(standing.copyOfRange(9, 18), shell.copyOfRange(9, 18), 0f)
        org.junit.Assert.assertArrayEquals(intArrayOf(0, 0, 0, 3, 5, 4), check.visibleIndices)
        standing.copyInto(shell)
        check.pullIn()
        org.junit.Assert.assertArrayEquals(triangles, check.visibleIndices)
    }

    @Test
    fun hidesTheHullWhereSkinAcrossAnEdgeFoldsOverIt() {
        val base = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 1f, 1f, 0f)
        val skin = base.copyOf()
        val shell = base.copyOf().also { for (i in 2 until it.size step 3) it[i] = 0.01f }
        val triangles = intArrayOf(0, 2, 1, 1, 2, 3)
        val check = Contours.PoseClearance(shell, base, triangles, Array(4) { skin }, IntArray(4) { it * 3 })
        check.pullIn()
        assertArrayEquals(triangles, check.visibleIndices)

        skin[11] = 0.2f
        shell[11] = 0.21f
        check.pullIn()
        assertArrayEquals(intArrayOf(0, 0, 0), check.visibleIndices.copyOf(3))
    }

    private fun inspect(label: String, design: FormDesign, seed: Long): List<String> {
        val built = FormEngine.build(design, seed, PaintLimits.FORM)
        val subject = built.design ?: design
        val world = PaintedWorld.of(built, subject.skin, seed, PaintLimits())
        val stage = SubjectStage(subject, world, seed)
        assertTrue("$label retains painted skin", stage.mine.any { it.contourBase == null && it.indices.isNotEmpty() })
        val viewer = floatArrayOf(0f, 1.6f, 7f)
        val outlines = stage.mine.map { it.contourBase != null }
        if (label.startsWith("rough/")) assertTrue("$label retains its hull", outlines.any { it })
        val standing = stage.posedBatches(away = 2.5f)
        val stillSpill = maxOf(exposedInk(standing, outlines, stage.front + 0.7f), exposedInk(standing, outlines, stage.front + 1.57f))
        val failures = actions.mapNotNull { action ->
            stage.life.reset()
            for (frame in 0..75) stage.step(dt, frame * dt, viewer)
            var worst = 0f
            var worstFrame = 0
            val end = if (action == null) 600 else 96
            for (frame in 1..end) {
                if (action != null && frame <= 18) stage.life.play(LifeStep(action, strength = 1f, secs = 3f))
                stage.step(dt, (75 + frame) * dt, viewer)
                if (frame % (if (action == null) 30 else 8) != 0) continue
                val batches = stage.posedBatches(away = 2.5f)
                assertTrue("$label has finite posed geometry", batches.all { b -> b.positions.all { it.isFinite() } })
                val facing = stage.front - stage.life.yaw
                for (angle in floatArrayOf(0.7f, 1.57f)) {
                    val share = exposedInk(batches, outlines, facing + angle)
                    if (share > worst) {
                        worst = share
                        worstFrame = frame
                    }
                }
            }
            "$label ${action ?: "FREE"} frame $worstFrame: ${worst * 100}% shell spill"
                .takeIf { worst >= 0.005f }
        }
        return if (stillSpill >= 0.005f) failures + "$label standing: ${stillSpill * 100}% shell spill" else failures
    }

    /** White is skin and red is contour, tagged before rasterization so drawn dark marks do not count as shell. */
    private fun exposedInk(batches: List<PaintedBatch>, outlines: List<Boolean>, yaw: Float): Float {
        if (outlines.none { it }) return 0f
        val skin = batches.filterIndexed { i, batch -> !outlines[i] && !batch.transparent }
        val (eye, aim) = frameTwoThirds(skin, yaw, 0.18f, 45f, size, size)
        val render = Renderer(size, size, eye, aim, 45f)
        fun draw(batch: PaintedBatch, ink: Boolean) = with(batch) {
            val tag = FloatArray(colors.size) { if (ink && it % 4 in 1..2) 0f else 1f }
            // The reversed winding changes floating-point interpolation order even for coincident faces.
            render.draw(PaintedBatch(texture, layer, positions, uvs, tag, tag, indices, false, twoSided), null,
                depthTolerance = if (ink) 2e-6f else 0f)
        }
        for (batch in skin) draw(batch, ink = false)
        val body = render.picture().rgb
        for ((i, batch) in batches.withIndex()) if (outlines[i]) draw(batch, ink = true)
        val composed = render.picture().rgb
        var figure = 0
        var spill = 0
        for (y in 2 until size - 2) for (x in 2 until size - 2) {
            val at = (y * size + x) * 3
            val covered = body[at] != 0.toByte()
            val ink = composed[at] != 0.toByte() && composed[at + 1] == 0.toByte()
            if (covered || ink) figure++
            // Allow two pixels at the silhouette, inside or outside the projected skin.
            if (ink && (-2..2).all { dy ->
                    (-2..2).all { dx -> (body[at + (dy * size + dx) * 3] != 0.toByte()) == covered }
                }) spill++
        }
        return if (figure > 0) spill.toFloat() / figure else 0f
    }
}
