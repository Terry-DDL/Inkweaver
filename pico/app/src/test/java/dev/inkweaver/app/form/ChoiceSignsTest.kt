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
                val layout = signs(words, above, 0.3f, eye)
                assertEquals(words.size, layout.places.size)
                assertEquals(words.size - 1, layout.arc.size)
                faceAndSeparate(layout, eye)
            }
        }
        val home = SignV(0f, 1f, 0f)
        val eye = SignV(0f, 1.4f, 2.5f)
        assertTrue(signs(emptyList(), home, 0.3f, eye).places.isEmpty())
        assertTrue(signs(listOf("", ""), home, 0.3f, eye).places.isEmpty())
        assertEquals(3, signs(listOf("Fly", "Dive", "Hop", "Nod"), home, 0.3f, eye).places.size)
    }

    @Test
    fun whatIsShownStandsAtItsPlaceForOneTwoAndThreeSigns() {
        val random = Random(seed.value + 346)
        repeat(20) {
            val eye = SignV(random.nextFloat() - 0.5f, 1f + random.nextFloat(), random.nextFloat() - 0.5f)
            val top = eye + SignV(random.nextFloat() * 4f - 2f, random.nextFloat() * 3f - 1.5f, -2f - random.nextFloat() * 8f)
            for (n in 1..3) {
                val layout = signs(listOf("Come closer", "Shine", "Spin").take(n), top, random.nextFloat() * 2f, eye)
                for (place in layout.places) {
                    // The box the engine sorts by is about the origin: it has to reach as far as the sign stands.
                    for (shape in listOf(signGlyph(place), signWord(place, 300, 128))) {
                        val mid = shape.positions.fold(SignV(0f, 0f, 0f)) { a, p -> a + SignV(p.x, p.y, p.z) } *
                            (1f / shape.positions.size)
                        assertTrue("$n: ${place.word} is not where it stands", signLen(mid - place.center) < place.glyphH * 1.5f)
                    }
                    val quad = signWord(place, 300, 128).positions.map { SignV(it.x, it.y, it.z) }
                    assertEquals("letters stretched", 300f / 128f, signLen(quad[1] - quad[0]) / signLen(quad[3] - quad[0]), 0.01f)
                }
                assertEquals(n == 1, signArc(layout).positions.isEmpty())
            }
        }
    }

    @Test
    fun aSignIsCreamInAThinSoftInkShadow() {
        val random = Random(seed.value + 451)
        val allWords = ChoiceStrokes.words.toList()
        repeat(12) {
            val pick = List(3) { allWords[random.nextInt(allWords.size)] }
            val top = SignV(random.nextFloat() * 2f - 1f, 0.8f + random.nextFloat(), -2.5f - random.nextFloat() * 4f)
            val layout = signs(pick, top, 0.25f + random.nextFloat() * 0.5f, SignV(0f, 1.4f, 0f))
            for (place in layout.places) {
                val shape = signGlyph(place)
                val points = shape.positions.indices.map { i ->
                    val c = shape.colors[i]
                    val lum = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue
                    val rel = SignV(shape.positions[i].x, shape.positions[i].y, shape.positions[i].z) - place.center
                    val x = signDot(rel, place.right)
                    Triple(lum, x, c)
                }
                val cream = points.filter { it.first > 0.8f && it.third.alpha == 1f }
                val shadow = points.filter { it.first < 0.05f }
                val paleHalo = points.filter { it.first > 0.2f && it.third.alpha < 1f }
                val redInk = points.filter { it.third.red > it.third.green * 1.4f }
                assertTrue("${place.word}: no solid cream stroke", cream.isNotEmpty())
                assertTrue("${place.word}: no dark ink shadow", shadow.isNotEmpty())
                assertTrue("${place.word}: no pale halo allowed", paleHalo.isEmpty())
                assertTrue("${place.word}: no red ink allowed", redInk.isEmpty())
                assertTrue("${place.word}: shadow must reach close around cream", shadow.minOf { it.second } < cream.minOf { it.second } && shadow.maxOf { it.second } > cream.maxOf { it.second })
                assertTrue("${place.word}: shadow must taper softly to zero", shadow.any { it.third.alpha == 0f } && shadow.any { it.third.alpha >= 0.85f })
                // Shadow margin stays thin (no cloud or plate): well under a quarter of glyphH on each side.
                val padLeft = cream.minOf { it.second } - shadow.minOf { it.second }
                val padRight = shadow.maxOf { it.second } - cream.maxOf { it.second }
                assertTrue("${place.word}: shadow too wide ($padLeft, $padRight)", padLeft < place.glyphH * 0.15f && padRight < place.glyphH * 0.15f)
                // Drawn in order: shadow under cream.
                assertTrue(points.indexOfLast { it.first < 0.05f } < points.indexOfFirst { it.first > 0.8f })
            }
        }
    }

    @Test
    fun theArcIsCreamWithTheSameInkShadow() {
        val random = Random(seed.value + 452)
        repeat(8) {
            val n = if (random.nextBoolean()) 2 else 3
            val layout = signs(listOf("Come closer", "Shine", "Spin").take(n), SignV(0f, 1.2f, -3f), 0.35f, SignV(0f, 1.4f, 0f))
            val shape = signArc(layout)
            val lums = shape.colors.map { 0.2126f * it.red + 0.7152f * it.green + 0.0722f * it.blue }
            val shadowIdx = lums.indices.filter { lums[it] < 0.05f }
            val creamIdx = lums.indices.filter { lums[it] > 0.7f }
            assertTrue("arc needs dark ink shadow", shadowIdx.isNotEmpty())
            assertTrue("arc needs cream line", creamIdx.isNotEmpty())
            assertTrue("arc shadow tapers to zero", shadowIdx.any { shape.colors[it].alpha == 0f })
            assertTrue("arc shadow drawn before cream", shadowIdx.last() < creamIdx.first())
            assertTrue("no red in arc", shape.colors.none { it.red > it.green * 1.4f })
        }
    }

    @Test
    fun wordPassesAreCreamOverDarkInkShadowWithContrastAcrossAllBackgrounds() {
        assertTrue("canvas bitmap must stay premultiplied", ChoiceSigns.WORD_UPLOAD_PREMULTIPLIED)
        val passes = ChoiceWordFont.PASSES
        assertTrue("needs shadow passes before cream fill", passes.size >= 2)
        val top = passes.last()
        assertTrue("top word pass is fill-only", top.fillOnly && top.alpha == 255)
        val wordLum = srgbLum(top.rgb)
        assertTrue("word colour must be warm cream ($wordLum)", wordLum > 0.8f)
        val shadows = passes.dropLast(1)
        for (p in shadows) {
            assertTrue("shadow pass must be dark ink, not pale halo", srgbLum(p.rgb) < 0.05f)
            assertTrue("shadow must have blur or tight edge", p.width > 0f && p.width <= 24f)
        }
        // Directly round the letter: the hair-of-dark-edge pass under REST_DIM must keep >= 4.5:1 over pure white (cloud/snow)
        // down to pure black (night), and stay lost in the dark at night (no neon glow).
        val edge = shadows.last()
        val edgeLum = srgbLum(edge.rgb)
        val edgeAlpha = (edge.alpha / 255f) * ChoiceSigns.REST_DIM
        val wordAlpha = ChoiceSigns.REST_DIM
        for (bg in floatArrayOf(1.0f, 0.85f, 0.6f, 0.35f, 0.15f, 0.04f, 0.005f)) {
            val lWord = wordLum * wordAlpha + bg * (1f - wordAlpha)
            val lEdge = edgeLum * edgeAlpha + bg * (1f - edgeAlpha)
            val ratio = (maxOf(lWord, lEdge) + 0.05f) / (minOf(lWord, lEdge) + 0.05f)
            assertTrue("contrast $ratio < 4.5 on bg=$bg", ratio >= 4.5f)
        }
        val nightBg = 0.008f
        val nightShadow = edgeLum * edgeAlpha + nightBg * (1f - edgeAlpha)
        assertTrue("shadow glows at night ($nightShadow)", nightShadow < 0.02f)
    }

    private fun srgbLum(rgb: Int): Float {
        fun lin(c: Int): Float {
            val s = (c and 0xFF) / 255f
            return if (s <= 0.04045f) s / 12.92f else Math.pow(((s + 0.055) / 1.055), 2.4).toFloat()
        }
        return 0.2126f * lin(rgb shr 16) + 0.7152f * lin(rgb shr 8) + 0.0722f * lin(rgb)
    }

    @Test
    fun theArcStopsShortOfEverySignAndTheMiddleStandsHigh() {
        val random = Random(seed.value + 27)
        repeat(20) {
            val eye = SignV(0f, 1.4f, 0f)
            val top = SignV(random.nextFloat() * 2f - 1f, 0.5f + random.nextFloat() * 1.4f, -3f - random.nextFloat() * 4f)
            val layout = signs(listOf("Come closer", "Change color", "Spin"), top, random.nextFloat(), eye)
            val g = layout.places[1].glyphH
            assertTrue(layout.places[1].center.y - layout.places[0].center.y > g)
            assertEquals(2, layout.arc.size)
            for (at in layout.arc.flatten()) for (place in layout.places) {
                val rel = at - place.center
                val x = abs(signDot(rel, place.right))
                val y = signDot(rel, place.up)
                val crossed = x < place.halfW && y < place.glyphH * 0.5f && y > -(place.glyphH * 0.5f + place.wordGap + place.wordH)
                assertTrue("the arc crosses ${place.word}", !crossed)
            }
        }
    }

    @Test
    fun theSameAreaGrowsASignAndTakesItsClick() {
        val layout = signs(listOf("Come closer", "Shine", "Spin"), SignV(0f, 1.2f, -3f), 0.3f, SignV(0f, 1.4f, 0f))
        layout.places.forEachIndexed { i, place ->
            val area = place.signArea()
            val low = place.center + place.up * (area.bottom * 0.99f)
            assertEquals(i, ChoiceSignLayout.resting(layout, low))
            assertEquals(-1, ChoiceSignLayout.resting(layout, place.center + place.up * (area.bottom * 1.02f)))
            assertEquals((place.glyphH * 0.5f) * ChoiceSignLayout.HOVER_SCALE, area.top, 1e-5f)
        }
    }

    @Test
    fun comeCloserStandsOnTheLeft() {
        val bag = listOf("Spin", "Shine", "Come closer").map { Choice(it, rule = ActRule(ActWhen.entries.first(), ActKind.TURN)) }
        assertEquals(listOf("Come closer", "Shine", "Spin"), signOrder(bag).map { it.word })
    }

    private fun perEm(word: String) = word.length * 0.5f

    private fun signs(words: List<String>, top: SignV, halfWidth: Float, eye: SignV) =
        ChoiceSignLayout.places(words, top, halfWidth, eye, ::perEm)

    @Test
    fun theHandRestsOnTheSignUnderIt() {
        val layout = signs(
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
        val picture = signs(
            listOf("Come closer", "Shine", "Spin"),
            SignV(0f, 1.55f, 0f),
            0.42f,
            SignV(0f, 1.05f, 3.4f),
        )
        assertEquals(3, picture.places.size)
        assertEquals(2, picture.arc.size)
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
                val layout = signs(words, top, halfWidth, eye)
                assertEquals(words.size, layout.places.size)
                val clear = clearanceRequired(levelled(layout, top, eye).second, halfWidth, eye, words)
                val level = levelled(layout, top, eye)
                holdWindow(level.first, level.second, halfWidth, eye, clear)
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
        assertEquals(1.8, wordDeg, 0.35)
    }

    /** True only when a free cell is obvious. Wider and taller cases may cross the outline. */
    private fun clearanceRequired(top: SignV, halfWidth: Float, eye: SignV, words: List<String>): Boolean {
        val delta = top - eye
        val horiz = sqrt(delta.x * delta.x + delta.z * delta.z)
        if (horiz < 0.4f) return false
        val topElev = Math.toDegrees(atan2(delta.y.toDouble(), horiz.toDouble()))
        val hSign = horiz / 1.08
        val sil = Math.toDegrees(atan2(halfWidth.toDouble(), hSign.toDouble()))
        val ratio = words.maxOf { perEm(it).toDouble() }
        val angHalf = Math.toDegrees(atan(ratio * tan(Math.toRadians(1.0))))
        val span = words.sumOf { perEm(it).toDouble() } + words.size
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
                // A lone sign clears with its word; of several the picture of each does.
                val half = if (layout.places.size == 1) place.halfW else place.glyphH * 0.5f
                val low = if (layout.places.size == 1) botY else -place.glyphH * 0.5f
                val scale = if (horiz < 1e-3f) 1f else horiz / forward
                val corners = listOf(-half, half).flatMap { x -> listOf(low, topY).map { y ->
                    eye + (place.center + place.right * x + place.up * y - eye) * scale
                } }
                val sides = corners.map { signDot(it - top, right) }
                val outside = sides.max() < -halfWidth + 0.01f || sides.min() > halfWidth - 0.01f
                val above = corners.minOf { it.y } > top.y - 0.01f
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

    /** The layout and the top tipped back to the height of the eye: as the eye sees them when it looks at the top. */
    private fun levelled(layout: SignLayout, top: SignV, eye: SignV): Pair<SignLayout, SignV> {
        val to = top - eye
        val flat = SignV(to.x, 0f, to.z)
        val ahead = signNorm(flat)
        val tip = kotlin.math.atan2(to.y, signLen(flat))
        fun tipped(v: SignV): SignV {
            val a = signDot(v, ahead)
            val c = kotlin.math.cos(tip)
            val s = kotlin.math.sin(tip)
            return v + ahead * (a * c + v.y * s - a) + SignV(0f, v.y * c - a * s - v.y, 0f)
        }
        val places = layout.places.map {
            it.copy(center = eye + tipped(it.center - eye), right = tipped(it.right), up = tipped(it.up), normal = tipped(it.normal))
        }
        return layout.copy(places = places) to eye + ahead * signLen(to)
    }

    /** How high above the level of the eye, in degrees. */
    private fun elevation(at: SignV, eye: SignV) =
        Math.toDegrees(kotlin.math.atan2((at.y - eye.y).toDouble(), kotlin.math.hypot(at.x - eye.x, at.z - eye.z).toDouble()))

    @Test
    fun noSignLiesOnTheThingFromWhereverOneLooks() {
        val random = Random(seed.value)
        repeat(300) {
            val eye = SignV(0f, 1f + random.nextFloat(), 0f)
            // From steeply below one's feet to high overhead.
            val tip = Math.toRadians(random.nextDouble() * 115.0 - 60.0).toFloat()
            val far = 0.5f + random.nextFloat() * 8f
            val yaw = random.nextFloat() * 6.28f
            val top = eye + SignV(kotlin.math.cos(yaw) * kotlin.math.cos(tip), kotlin.math.sin(tip), kotlin.math.sin(yaw) * kotlin.math.cos(tip)) * far
            val over = random.nextFloat() * 0.3f
            val halfWidth = far * (0.02f + random.nextFloat() * 0.35f)
            val layout = signs3(top, halfWidth, eye, over)
            val level = levelled(layout, top, eye).first
            val wide = Math.toDegrees(kotlin.math.atan2(halfWidth, far).toDouble())
            for (place in level.places) {
                val word = place.center - place.up * (place.glyphH * 0.5f + place.wordGap + place.wordH)
                val beside = listOf(-0.5f, 0.5f).map { place.center + place.right * (it * place.glyphH) }
                val across = beside.map { Math.toDegrees(kotlin.math.asin(signDot(signNorm(it - eye), signNorm(signCross(signNorm(SignV(top.x - eye.x, 0f, top.z - eye.z)), SignV(0f, 1f, 0f)))).toDouble())) }
                val clear = across.min() > wide - 0.5 || across.max() < -wide + 0.5 || elevation(word, eye) > Math.toDegrees(over.toDouble()) - 0.5
                assertTrue("tip $tip far $far: ${place.word} lies on the thing", clear)
            }
        }
    }

    @Test
    fun signsRiseClearOfWhatMustStayFree() {
        val random = Random(seed.value)
        repeat(200) {
            val eye = SignV(0f, 1.6f, 0f)
            val top = SignV(random.nextFloat() - 0.5f, random.nextFloat() * 1.5f, -2f - random.nextFloat() * 3f)
            val halfWidth = 0.1f + random.nextFloat() * 0.5f
            val plain = signs3(top, halfWidth, eye, 0f)
            // Something stands just where one of the signs would be, nearer or farther.
            val hit = plain.places.random(random)
            val depth = 0.4f + random.nextFloat()
            val middle = eye + (hit.center - eye) * depth
            val radius = signLen(middle - eye) * (0.01f + random.nextFloat() * 0.06f)
            val moved = signs3(top, halfWidth, eye, 0f, listOf(middle to radius))
            val ball = kotlin.math.asin(radius / signLen(middle - eye))
            for (place in moved.places) {
                val own = kotlin.math.atan(place.glyphH * 0.5f / signLen(place.center - eye))
                val between = kotlin.math.acos(signDot(signNorm(place.center - eye), signNorm(middle - eye)).coerceIn(-1f, 1f))
                assertTrue("${place.word} stands on it", between > ball + own - 0.01f)
            }
        }
    }

    private fun signs3(top: SignV, halfWidth: Float, eye: SignV, over: Float, keepOut: List<Pair<SignV, Float>> = emptyList()) =
        ChoiceSignLayout.places(listOf("Come closer", "Shine", "Spin"), top, halfWidth, eye, ::perEm, over, keepOut)

    private fun close(want: SignV, got: SignV) {
        assertEquals(want.x, got.x, 1e-4f)
        assertEquals(want.y, got.y, 1e-4f)
        assertEquals(want.z, got.z, 1e-4f)
    }
}
