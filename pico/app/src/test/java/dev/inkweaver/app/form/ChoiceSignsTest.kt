package dev.inkweaver.app.form

import dev.inkweaver.app.TestSeed
import java.io.File
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Strokes, the arc, and the fade. No scene and no hand: the numbers stand on their own. */
class ChoiceSignsTest {
    @get:Rule val seed = TestSeed

    @Test
    fun everyWordOfChoicesHasStrokes() {
        val source = File("src/main/java/dev/inkweaver/app/form/Choices.kt").readText()
        val words = Regex(""""([A-Z][^"]*)"""").findAll(source).map { it.groupValues[1] }.toSet()
        assertEquals(35, words.size)
        val missing = words.filter { ChoiceStrokes.of(it).isNullOrEmpty() }
        assertTrue("missing ${missing.joinToString()}", missing.isEmpty())
        assertEquals(words, ChoiceStrokes.words)
    }

    @Test
    fun spinCurveAndWidthMatchTheSheet() {
        val stroke = checkNotNull(ChoiceStrokes.of("Spin")).first()
        val curve = ChoiceStrokes.curve(stroke, 22)
        assertEquals(199, curve.size / 2)
        near(curve, 0, 0.18, -0.1)
        near(curve, 22, 0.3, 0.16)
        near(curve, 99, -0.6025000000000001, -0.08625)
        near(curve, 198, 0.82, 0.12)
        assertEquals(0.05f, ChoiceStrokes.width(stroke, 0f), 2e-4f)
        assertEquals(0.09949747468305832f, ChoiceStrokes.width(stroke, 0.25f), 2e-4f)
        assertEquals(0.12f, ChoiceStrokes.width(stroke, 0.5f), 2e-4f)
        assertEquals(0.13757359312880713f, ChoiceStrokes.width(stroke, 0.75f), 2e-4f)
        assertEquals(0.18f, ChoiceStrokes.width(stroke, 1f), 2e-4f)
    }

    @Test
    fun signsForOneTwoAndThreeDoNotOverlapAndFaceTheEye() {
        val random = Random(seed.value)
        val bags = listOf(
            listOf("Shine"),
            listOf("Come closer", "Shine"),
            listOf("Come closer", "Shine", "Spin"),
            listOf("Spread out", "Change color", "Blow bubbles"),
        )
        repeat(8) {
            val above = SignV(random.nextFloat() * 6f - 3f, random.nextFloat() * 2f, random.nextFloat() * 6f - 3f)
            val eye = above + SignV(
                (random.nextFloat() - 0.5f) * 0.5f,
                0.15f + random.nextFloat() * 0.8f,
                1.4f + random.nextFloat() * 4f,
            )
            for (words in bags) {
                val layout = ChoiceSignLayout.places(words, above, eye)
                assertEquals(words.size, layout.places.size)
                if (words.size < 2) assertTrue(layout.arc.isEmpty()) else assertEquals(24, layout.arc.size)
                faceAndSeparate(layout, eye)
            }
        }
        val home = SignV(0f, 1f, 0f)
        val eye = SignV(0f, 1.4f, 2.5f)
        assertTrue(ChoiceSignLayout.places(emptyList(), home, eye).places.isEmpty())
        assertTrue(ChoiceSignLayout.places(listOf("", ""), home, eye).places.isEmpty())
        assertEquals(3, ChoiceSignLayout.places(listOf("Fly", "Dive", "Hop", "Nod"), home, eye).places.size)
    }

    @Test
    fun theHandRestsOnTheSignUnderIt() {
        val layout = ChoiceSignLayout.places(
            listOf("Come closer", "Shine", "Spin"),
            SignV(0.2f, 1.1f, -0.4f),
            SignV(0.1f, 1.5f, 2.2f),
        )
        assertEquals(-1, ChoiceSignLayout.resting(layout, null))
        assertEquals(0, ChoiceSignLayout.resting(layout, layout.places[0].center))
        assertEquals(1, ChoiceSignLayout.resting(layout, layout.places[1].center))
        assertEquals(2, ChoiceSignLayout.resting(layout, layout.places[2].center))
        val away = layout.places[1].center + SignV(0f, 4f, 0f)
        assertEquals(-1, ChoiceSignLayout.resting(layout, away))
    }

    @Test
    fun fadeTakesAQuarterInAndFourTenthsOut() {
        assertEquals(0.25f, ChoiceSignFade.IN_SEC, 0f)
        assertEquals(0.4f, ChoiceSignFade.OUT_SEC, 0f)
        assertEquals(0.1f / 0.25f, ChoiceSignFade.step(0f, hiding = false, dt = 0.1f), 1e-5f)
        assertEquals(1f, ChoiceSignFade.step(0f, hiding = false, dt = 0.25f), 1e-5f)
        assertEquals(1f - 0.2f / 0.4f, ChoiceSignFade.step(1f, hiding = true, dt = 0.2f), 1e-5f)
        assertEquals(0f, ChoiceSignFade.step(1f, hiding = true, dt = 0.4f), 1e-5f)
    }

    @Test
    fun aSignTurnsItsFaceTowardTheEye() {
        val right = SignV(1f, 0f, 0f)
        val up = SignV(0f, 1f, 0f)
        val normal = SignV(0f, 0f, 1f)
        val identity = signQuat(right, up, normal)
        close(SignV(0f, 0f, 1f), signRotate(identity, SignV(0f, 0f, 1f)))
        close(SignV(1f, 0f, 0f), signRotate(identity, SignV(1f, 0f, 0f)))
        close(SignV(0f, 1f, 0f), signRotate(identity, SignV(0f, 1f, 0f)))
        val turned = signQuat(SignV(-1f, 0f, 0f), SignV(0f, 1f, 0f), SignV(0f, 0f, -1f))
        close(SignV(0f, 0f, -1f), signRotate(turned, SignV(0f, 0f, 1f)))
        close(SignV(-1f, 0f, 0f), signRotate(turned, SignV(1f, 0f, 0f)))
        assertTrue(abs(turned[1]) > 0.99f)
    }

    private fun near(curve: FloatArray, index: Int, x: Double, y: Double) {
        assertEquals(x.toFloat(), curve[index * 2], 1e-5f)
        assertEquals(y.toFloat(), curve[index * 2 + 1], 1e-5f)
    }

    private fun faceAndSeparate(layout: SignLayout, eye: SignV) {
        val boxes = ArrayList<FloatArray>()
        val centroid = layout.places.fold(SignV(0f, 0f, 0f)) { acc, place -> acc + place.center } *
            (1f / layout.places.size)
        val view = signNorm(centroid - eye)
        var right = signCross(SignV(0f, 1f, 0f), view)
        if (signLen(right) < 1e-4f) right = SignV(1f, 0f, 0f)
        right = signNorm(right)
        val up = signNorm(signCross(view, right))
        for (place in layout.places) {
            val toward = signNorm(eye - place.center)
            assertTrue(signDot(toward, place.normal) > 0.98f)
            val top = place.glyphH * 0.5f
            val bottom = -(place.glyphH * 0.5f + place.wordGap + place.wordH)
            var minU = Float.MAX_VALUE
            var maxU = -Float.MAX_VALUE
            var minV = Float.MAX_VALUE
            var maxV = -Float.MAX_VALUE
            for (x in floatArrayOf(-place.halfW, place.halfW)) {
                for (y in floatArrayOf(bottom, top)) {
                    val corner = place.center + place.right * x + place.up * y
                    val rel = corner - eye
                    val depth = signDot(rel, view)
                    assertTrue(depth > 0.05f)
                    val flat = rel - view * depth
                    val u = signDot(flat, right) / depth
                    val v = signDot(flat, up) / depth
                    if (u < minU) minU = u
                    if (u > maxU) maxU = u
                    if (v < minV) minV = v
                    if (v > maxV) maxV = v
                }
            }
            boxes += floatArrayOf(minU, maxU, minV, maxV)
        }
        for (i in boxes.indices) {
            for (j in i + 1 until boxes.size) {
                val a = boxes[i]
                val b = boxes[j]
                val separated = a[1] <= b[0] || b[1] <= a[0] || a[3] <= b[2] || b[3] <= a[2]
                assertTrue("$i overlaps $j", separated)
            }
        }
    }

    private fun close(want: SignV, got: SignV) {
        assertEquals(want.x, got.x, 1e-4f)
        assertEquals(want.y, got.y, 1e-4f)
        assertEquals(want.z, got.z, 1e-4f)
    }
}
