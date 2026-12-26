package dev.inkweaver.app.form

import dev.inkweaver.app.paint.PaintLimits
import dev.inkweaver.app.paint.PaintedWorld
import dev.inkweaver.app.paint.TouchWorld
import dev.inkweaver.app.touch.TouchKind
import dev.inkweaver.app.touch.TouchReaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class DrawingFrontAndRingsTest {
    @Test
    fun firstDrawingSetKeepsItsHeadings() = headings(
        "rough", 180, 0, 0, 90, 180, 90, 0, 180, 180, 180, 90, 0,
        180, 90, 180, 43, 19, 90, 0, 0, 0, 0, 180, 0,
    )

    @Test
    fun secondDrawingSetKeepsItsProfilesAndShowsItsFronts() = headings(
        "rough2", 90, 90, 90, 90, 180, 0, 0, 180, 90, 24, 180, 180,
        0, 90, 90, 0, 90, 0, 0, 0, 90, 0, 0, 90,
    )

    @Test
    fun aiDrawingHeadingsStayStable() {
        val expected = mapOf(
            "bird" to 180, "cat" to 180, "dragon" to 180, "fish" to 180, "flower" to 0,
            "house" to 180, "land" to 0, "long" to 180, "shelled" to 90, "winged" to 180,
        )
        expected.forEach { (name, angle) -> assertHeading("ai/answer-$name", angle) }
    }

    @Test
    fun viewerFacingDrawingsKeepTheirFrontWhenTouchedFromTheDrawingSide() {
        for (id in listOf("04", "15", "21")) {
            val design = fixture("rough2/$id")
            val world = PaintedWorld.of(FormEngine.build(design, 169, PaintLimits.FORM), design.skin, 169)
            val subject = TouchWorld.targetsOf(world, design).first { it.kind in setOf(TouchKind.SUBJECT, TouchKind.CREATURE) }
            assertEquals("rough2/$id should face the viewer already", 0f,
                TouchReaction.creatureTurnAngle(subject.frontAngle, 0f, 1f, 0.4f), 0.01f)
        }
    }

    @Test
    fun aWideFlatHeadCanFaceTheViewerAtTheEndOfALongBody() {
        for (shape in listOf("ball", "box")) {
            val json = """{"kind":"creature","parts":[
                {"k":"limb","p":[[-3,1,0,0.3],[-1,1,0,0.4],[1.5,1.3,0,0.3]]},
                {"k":"$shape","c":[1.5,1.6,0],"s":[0.7,0.5,0.2]}],
                "details":[
                    {"k":"eye","c":[1.1,1.7,0.17],"r":0.07,"d":[0,0,1]},
                    {"k":"eye","c":[1.9,1.7,0.17],"r":0.07,"d":[0,0,1]}]}
            """
            val design = parse(json)
            assertEquals(shape, (PI / 2).toFloat(), BodyFront.angle(design), 0.02f)
        }
    }

    @Test
    fun drawingSetRingsKeepTheirSeamsAndThickness() {
        for ((id, radius, count) in listOf(Triple("05", 0.031f, 2), Triple("12", 0.076f, 2), Triple("12", 0.034f, 2))) {
            val rims = fixture("rough2/$id").details.filterIsInstance<Line>().filter { it.radius == radius }
            assertEquals("rough2/$id", count, rims.size)
            for (rim in rims) assertEquals("rough2/$id seam", rim.points.first().coordinates(), rim.points.last().coordinates())
        }
    }

    @Test
    fun turnsAndSmallGapsCloseRingsAcrossScalesAndOrientations() {
        val random = Random(169)
        for (count in 8..24) {
            for ((sweep, closes, thickness) in listOf(
                Triple(310, true, 0.025), Triple(290, false, 0.025),
                Triple(295, true, 0.75), Triple(180, false, 0.025),
            )) {
                val scale = random.nextDouble(0.25, if (thickness > 0.5) 0.75 else 1.25)
                val tilt = random.nextDouble(0.0, PI)
                val phase = random.nextDouble(0.0, 2 * PI)
                val direction = if (random.nextBoolean()) 1 else -1
                val points = (0 until count).map { i ->
                    val angle = phase + direction * sweep * PI / 180 * i / (count - 1)
                    val wave = scale * sin(angle)
                    listOf(1 + scale * cos(angle), 2 + cos(tilt) * wave, -1 + sin(tilt) * wave)
                }
                val r = thickness * scale
                val line = points.joinToString(",") { it.toString() }
                val limb = points.joinToString(",") { (it + r).toString() }
                val design = parse("""{"kind":"object","parts":[{"k":"limb","p":[$limb]}],"details":[{"k":"line","r":$r,"p":[$line]}]}""")
                val detail = design.details.filterIsInstance<Line>().single()
                val nodes = (design.parts.single() as Limb).nodes
                val description = "$count points over $sweep degrees with radius $r"
                assertEquals(description, closes, detail.points.first().coordinates() == detail.points.last().coordinates())
                assertEquals(description, closes, nodes.take(3) == nodes.takeLast(4).take(3))
                assertEquals(r.toFloat().coerceIn(0.008f, 0.6f), detail.radius, 1e-5f)
                if (closes) assertEquals(nodes[3], nodes.last(), 0f)
            }
        }
    }

    @Test
    fun aBentStrokeWithNearbyEndsDoesNotBecomeADoubledSegment() {
        val design = parse("""{"kind":"object","details":[{"k":"line","r":0.1,"p":[[0,1,0],[0.5,1,0],[1,1,0],[0.5,1.01,0],[0,1.01,0]]}]}""")
        val line = design.details.filterIsInstance<Line>().single()
        assertFalse(line.points.first().coordinates() == line.points.last().coordinates())
    }

    private fun P3.coordinates() = listOf(x, y, z)

    private fun headings(directory: String, vararg expected: Int) {
        expected.forEachIndexed { index, angle -> assertHeading("$directory/%02d".format(index + 1), angle) }
    }

    private fun assertHeading(case: String, degrees: Int) {
        val angle = BodyFront.angle(fixture(case))
        val expected = degrees * PI / 180
        assertEquals("$case forward x", cos(expected), cos(angle).toDouble(), 0.02)
        assertEquals("$case forward z", sin(expected), sin(angle).toDouble(), 0.02)
    }

    private fun fixture(case: String): FormDesign = parse(
        checkNotNull(javaClass.getResource("/$case.json")).readText(),
    )

    private fun parse(json: String) = (DesignParser.parse(json) as DesignResult.Success).design
}
