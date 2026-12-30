package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.Anatomy
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.look.SubjectStage
import java.io.File
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** A child's cat has a head larger than its body, and cheeks that bear the eyes. They are one head, not one to each eye. */
class BigHeadTest {
    @get:Rule val seed = TestSeed

    private fun design(name: String): FormDesign =
        (DesignParser.parse(File("src/test/resources/ai/$name").readText()) as DesignResult.Success).design

    @Test
    fun aHeadLargerThanItsBodyIsOneHead() {
        val faces = Anatomy.faceAttachments(design("answer-bighead.json"))
        assertEquals(1, faces.size)
        assertTrue("only ${faces.single().parts.size} parts", faces.single().parts.size >= 11)
    }

    @Test
    fun itsSkinHoldsTogetherWhileItLives() {
        val design = design("answer-bighead.json")
        val world = PaintedWorld.of(FormEngine.build(design, 7L, PaintLimits.FORM), design.skin, 7L)
        val stage = SubjectStage(design, world, seed.value)
        val random = Random(seed.value)
        val eye = floatArrayOf(0f, 1.6f, 5f)
        val skin = stage.mine.indices.filter { stage.mine[it].texture == PaintTexture.SKIN }
        var time = 0f
        for (frame in 0 until 900) {
            if (frame % 90 == 0) { eye[0] = random.nextFloat() * 8f - 4f; eye[2] = 2f + random.nextFloat() * 4f }
            time += 1f / 30f
            stage.step(1f / 30f, time, eye)
            if (frame % 15 != 0) continue
            var most = 0f
            for (n in skin) {
                val rest = stage.mine[n].positions
                val now = stage.binds[n]?.outPos ?: rest
                val faces = stage.mine[n].indices
                for (i in faces.indices) {
                    val a = faces[i] * 3
                    val b = faces[if (i % 3 == 2) i - 2 else i + 1] * 3
                    // The face and all about it; ears may give a little at their root.
                    if (rest[a + 1] < 1.5f || rest[a + 1] > 3f) continue
                    fun long(p: FloatArray): Float {
                        val x = p[a] - p[b]; val y = p[a + 1] - p[b + 1]; val z = p[a + 2] - p[b + 2]
                        return sqrt(x * x + y * y + z * z)
                    }
                    if (rest[a] < 1.5f) most = max(most, long(now) - long(rest))
                }
            }
            assertTrue("torn by $most m at $time s", most < 0.12f)
        }
    }
}
