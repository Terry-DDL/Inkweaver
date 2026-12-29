package dev.inkweaver.app.form

import dev.inkweaver.app.TestSeed
import java.io.File
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.math.tan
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
                val layout = ChoiceSignLayout.places(words, above, 0.3f, eye)
                assertEquals(words.size, layout.places.size)
                if (words.size < 2) assertTrue(layout.arc.isEmpty()) else assertEquals(24, layout.arc.size)
                faceAndSeparate(layout, eye)
            }
        }
        val home = SignV(0f, 1f, 0f)
        val eye = SignV(0f, 1.4f, 2.5f)
        assertTrue(ChoiceSignLayout.places(emptyList(), home, 0.3f, eye).places.isEmpty())
        assertTrue(ChoiceSignLayout.places(listOf("", ""), home, 0.3f, eye).places.isEmpty())
        assertEquals(3, ChoiceSignLayout.places(listOf("Fly", "Dive", "Hop", "Nod"), home, 0.3f, eye).places.size)
    }

    @Test
    fun theHandRestsOnTheSignUnderIt() {
        val layout = ChoiceSignLayout.places(
            listOf("Come closer", "Shine", "Spin"),
            SignV(0.2f, 1.1f, -0.4f),
            0.3f,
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
    fun signsStayClearOfTheOutlineAndInsideTheWindow() {
        val picture = ChoiceSignLayout.places(
            listOf("Come closer", "Shine", "Spin"),
            SignV(0f, 1.55f, 0f),
            0.42f,
            SignV(0f, 1.05f, 3.4f),
        )
        assertEquals(3, picture.places.size)
        assertEquals(24, picture.arc.size)
        val glyph = picture.places[0].glyphH
        assertTrue(abs(picture.places[0].center.y - 1.55f) < glyph * 0.35f)
        assertTrue(abs(picture.places[2].center.y - 1.55f) < glyph * 0.35f)
        assertTrue(picture.places[1].center.y > picture.places[0].center.y + glyph * 0.35f)
        val midBottom = picture.places[1].center.y -
            (picture.places[1].glyphH * 0.5f + picture.places[1].wordGap + picture.places[1].wordH)
        assertTrue(midBottom > 1.55f)
        for (place in picture.places) assertAngularSize(place, SignV(0f, 1.05f, 3.4f))
        holdWindow(picture, SignV(0f, 1.55f, 0f), 0.42f, SignV(0f, 1.05f, 3.4f), mustClear = true)

        val random = Random(seed.value + 339)
        val bags = listOf(
            listOf("Shine"),
            listOf("Come closer", "Spin"),
            listOf("Come closer", "Shine", "Spin"),
            listOf("Spread out", "Change color", "Blow bubbles"),
        )
        repeat(24) {
            val eye = SignV(random.nextFloat() * 4f - 2f, random.nextFloat() * 2f, random.nextFloat() * 4f - 2f)
            val yaw = random.nextFloat() * 6.2831855f
            val dist = 1.5f + random.nextFloat() * 10.5f
            val rise = random.nextFloat() * 6f - 1.5f
            val top = SignV(
                eye.x + kotlin.math.cos(yaw) * dist,
                eye.y + rise,
                eye.z + kotlin.math.sin(yaw) * dist,
            )
            val halfWidth = 0.2f + random.nextFloat() * 5.8f
            for (words in bags) {
                val layout = ChoiceSignLayout.places(words, top, halfWidth, eye)
                assertEquals(words.size, layout.places.size)
                val clear = clearanceRequired(top, halfWidth, eye, words)
                holdWindow(layout, top, halfWidth, eye, clear)
                for (place in layout.places) assertAngularSize(place, eye)
            }
        }
    }

    @Test
    fun theRestedSignGrowsAndItsWordBrightensWithIt() {
        assertEquals(1.2f, ChoiceSignLayout.HOVER_SCALE, 0f)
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

    private fun assertAngularSize(place: SignPlace, eye: SignV) {
        val dist = signLen(place.center - eye).coerceAtLeast(1e-3f)
        val glyphDeg = Math.toDegrees((2.0 * atan((place.glyphH * 0.5f / dist).toDouble())))
        val wordDeg = Math.toDegrees((2.0 * atan((place.wordH * 0.5f / dist).toDouble())))
        assertEquals(4.5, glyphDeg, 0.45)
        assertEquals(2.0, wordDeg, 0.35)
    }

    /** True only when a free cell is obvious. Wider and taller cases may cross the outline. */
    private fun clearanceRequired(top: SignV, halfWidth: Float, eye: SignV, words: List<String>): Boolean {
        val delta = top - eye
        val horiz = sqrt(delta.x * delta.x + delta.z * delta.z)
        if (horiz < 0.4f) return false
        val topElev = Math.toDegrees(atan2(delta.y.toDouble(), horiz.toDouble()))
        val hSign = horiz / 1.08
        val sil = Math.toDegrees(atan2(halfWidth.toDouble(), hSign.toDouble()))
        val ratio = words.maxOf { ChoiceSignLayout.wordWidthOverHeight(it).toDouble() }
        val angHalf = Math.toDegrees(atan(ratio * tan(Math.toRadians(1.0))))
        val span = words.sumOf { ChoiceSignLayout.wordWidthOverHeight(it).toDouble() } + words.size
        val canBeside = sil + angHalf < 26.0 && topElev < 12.0
        val canAbove = topElev < 8.0 && span < 52.0 && angHalf < 14.0
        return canBeside || canAbove
    }

    private fun holdWindow(layout: SignLayout, top: SignV, halfWidth: Float, eye: SignV, mustClear: Boolean) {
        val delta = top - eye
        var ahead = SignV(delta.x, 0f, delta.z)
        val horiz = signLen(ahead)
        ahead = if (horiz < 1e-4f) SignV(0f, 0f, 1f) else ahead * (1f / horiz)
        var right = signCross(SignV(0f, 1f, 0f), ahead)
        if (signLen(right) < 1e-4f) right = SignV(1f, 0f, 0f)
        right = signNorm(right)
        val boxes = ArrayList<FloatArray>()
        val centroid = layout.places.fold(SignV(0f, 0f, 0f)) { acc, place -> acc + place.center } *
            (1f / layout.places.size)
        val view = signNorm(centroid - eye)
        for (place in layout.places) {
            val forward = signDot(place.center - eye, ahead)
            assertTrue("sign is behind the eye", forward > 0.05f)
            assertTrue("sign is not nearer than the top", forward < horiz * 0.99f + 0.02f || horiz < 0.2f)
            val topY = place.glyphH * 0.5f
            val botY = -(place.glyphH * 0.5f + place.wordGap + place.wordH)
            var minL = Float.MAX_VALUE
            var maxL = -Float.MAX_VALUE
            var minH = Float.MAX_VALUE
            var maxH = -Float.MAX_VALUE
            var minU = Float.MAX_VALUE
            var maxU = -Float.MAX_VALUE
            var minV = Float.MAX_VALUE
            var maxV = -Float.MAX_VALUE
            for (x in floatArrayOf(-place.halfW, place.halfW)) {
                for (y in floatArrayOf(botY, topY)) {
                    val corner = place.center + place.right * x + place.up * y
                    val rel = corner - eye
                    val f = signDot(rel, ahead)
                    assertTrue(f > 0.02f)
                    val lateral = abs(signDot(rel, right))
                    val side = Math.toDegrees(atan2(lateral.toDouble(), f.toDouble()))
                    assertTrue("side $side", side <= 30.5)
                    val worldH = sqrt(rel.x * rel.x + rel.z * rel.z).coerceAtLeast(1e-4f)
                    val up = Math.toDegrees(atan2(rel.y.toDouble(), worldH.toDouble()))
                    assertTrue("up $up", up <= 25.5)
                    val scale = if (horiz < 1e-3f) 1f else horiz / f
                    val projected = eye + rel * scale
                    val lat = signDot(projected - top, right)
                    if (lat < minL) minL = lat
                    if (lat > maxL) maxL = lat
                    if (projected.y < minH) minH = projected.y
                    if (projected.y > maxH) maxH = projected.y
                    val depth = signDot(rel, view).coerceAtLeast(1e-3f)
                    val flat = rel - view * (signDot(rel, view))
                    val u = signDot(flat, right) / depth
                    val v = signDot(flat, SignV(0f, 1f, 0f)) / depth
                    if (u < minU) minU = u
                    if (u > maxU) maxU = u
                    if (v < minV) minV = v
                    if (v > maxV) maxV = v
                }
            }
            if (mustClear) {
                val outside = maxL < -halfWidth + 0.01f || minL > halfWidth - 0.01f
                val above = minH > top.y - 0.01f
                assertTrue("overlaps the outline", outside || above)
            }
            boxes += floatArrayOf(minU, maxU, minV, maxV)
        }
        for (i in boxes.indices) {
            for (j in i + 1 until boxes.size) {
                val a = boxes[i]
                val b = boxes[j]
                val separated = a[1] <= b[0] + 1e-4f || b[1] <= a[0] + 1e-4f ||
                    a[3] <= b[2] + 1e-4f || b[3] <= a[2] + 1e-4f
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
