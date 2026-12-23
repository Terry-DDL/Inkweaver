package dev.inkweaver.app.touch

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchTest {

    /** Group a mover's fish the way the renderer does: by equal yaw. */
    private val byYaw: (MoverFish) -> List<List<Int>> = { mf -> mf.yaws.indices.groupBy { mf.yaws[it] }.values.toList() }

    private fun fish(n: Int, cx: Float, cz: Float, yaw: Float) =
        MoverFish(FloatArray(n) { cx + (it - n / 2) * 0.4f }, FloatArray(n) { 1.4f + it * 0.05f }, FloatArray(n) { cz + (it % 2) * 0.5f }, FloatArray(n) { yaw })

    @Test
    fun aLandWorldHasTheSubjectTheTreeAndTheGuqinButNoSchoolOrSeabed() {
        val targets = TouchTargets.build(
            subjectReach = 1.2f, subjectY = 1.2f, creatureFrontX = -1f,
            movers = emptyList(),
            items = listOf(ItemInput(true, false, -6f, 2f, -4f, reach = 2.3f, core = 0.4f), ItemInput(false, true, 3f, 0.4f, -2f, reach = 0.7f, core = 0.3f)),
            hasSeabed = false, groupSchool = byYaw,
        )
        assertEquals(TouchKind.CREATURE, targets.first().kind)
        val kinds = targets.map { it.kind }
        assertTrue(TouchKind.OLD_TREE in kinds && TouchKind.GUQIN in kinds)
        assertTrue(TouchKind.SCHOOL !in kinds && TouchKind.SEABED !in kinds)
        // The tree's collider is a thin trunk, not its whole crown, so it does not hide what stands behind it.
        assertTrue(targets.first { it.kind == TouchKind.OLD_TREE }.radius < 1f)
    }

    @Test
    fun twoSchoolsOfOneKindAreTwoTargetsEachOverItsOwnFish() {
        val left = fish(6, -8f, 2f, 0.6f)
        val together = MoverFish(
            left.xs + FloatArray(5) { 9f + it * 0.3f },
            left.ys + FloatArray(5) { 2f },
            left.zs + FloatArray(5) { -3f + (it % 2) },
            left.yaws + FloatArray(5) { 2.1f },
        )
        val targets = TouchTargets.build(2f, 1.6f, 0f, listOf(together), emptyList(), hasSeabed = true, groupSchool = byYaw)
        val schools = targets.filter { it.kind == TouchKind.SCHOOL }
        assertEquals(2, schools.size)
        assertTrue("one school is on the left", schools.any { it.x < 0 } && schools.any { it.x > 0 })
        // The members of the two schools do not overlap.
        assertTrue((schools[0].members.toSet() intersect schools[1].members.toSet()).isEmpty())
    }

    @Test
    fun noEyesOrNoDesignMeansReportOnly() {
        val t = TouchTargets.build(1.2f, 1.2f, creatureFrontX = 0f, movers = emptyList(), items = emptyList(), hasSeabed = false, groupSchool = byYaw)
        assertEquals(TouchKind.SUBJECT, t.first().kind)
    }

    @Test
    fun thereAreNeverMoreThanTwentyFourTargets() {
        val many = List(40) { fish(5, it.toFloat(), 0f, it * 0.13f) }
        val targets = TouchTargets.build(1f, 1f, -1f, many, emptyList(), hasSeabed = true, groupSchool = byYaw)
        assertTrue("${targets.size}", targets.size <= TouchTargets.MAX)
    }

    @Test
    fun aCreatureWithItsHeadAtMinusXFacesThePersonWhicheverWayTheyStand() {
        // Head points to -x. Person straight ahead (z = +7): it must turn its -x front to face +z.
        checkFaces(frontX = -1f, headX = 0f, headZ = 7f)
        // Person to the right (x = +7): front must end pointing to +x.
        checkFaces(frontX = -1f, headX = 7f, headZ = 0f)
        // Head at +x, same two people.
        checkFaces(frontX = 1f, headX = 0f, headZ = 7f)
        checkFaces(frontX = 1f, headX = 7f, headZ = 0f)
    }

    private fun checkFaces(frontX: Float, headX: Float, headZ: Float) {
        assertEquals("starts at rest", 0f, TouchReaction.creatureTurn(frontX, headX, headZ, 0f), 0f)
        val hold = TouchNumbers.CREATURE_TURN + TouchNumbers.CREATURE_HOLD / 2
        val turn = TouchReaction.creatureTurn(frontX, headX, headZ, hold)
        // After the turn, the front direction (frontAngle + turn) points at the person.
        val frontAngle = atan2(0f, frontX)
        val faced = frontAngle + turn
        val want = atan2(headZ, headX)
        assertEquals("faces the person", 0f, wrap(want - faced), 1e-3f)
        val total = TouchReaction.totalSeconds(TouchKind.CREATURE)
        assertEquals("back to rest", 0f, TouchReaction.creatureTurn(frontX, headX, headZ, total), 1e-4f)
    }

    private fun wrap(a: Float): Float {
        val twoPi = (2.0 * PI).toFloat(); var x = a % twoPi
        if (x > PI) x -= twoPi; if (x < -PI) x += twoPi; return x
    }

    @Test
    fun aSchoolScatterBeginsAndEndsOnThePath() {
        val total = TouchReaction.totalSeconds(TouchKind.SCHOOL)
        assertEquals(0f, TouchReaction.schoolDart(0f), 0f)
        assertTrue(TouchReaction.schoolDart(TouchNumbers.SCHOOL_SCATTER + TouchNumbers.SCHOOL_APART / 2) > 0.9f)
        assertEquals(0f, TouchReaction.schoolDart(total), 1e-4f)
        // A direction is a unit vector away from the centre and stays constant; dart scales it to 0 at the ends.
        val d = TouchReaction.dartDirection(0, 9f, 2f, 8f, 1f)
        assertEquals(1f, hypot(d[0], d[1]), 1e-4f)
        var last = 0f
        for (s in 0..100) { val k = TouchReaction.schoolDart(s * total / 100f); assertTrue("no jump", abs(k - last) < 0.1f); last = k }
    }

    @Test
    fun seabedBubblesRiseThenStop() {
        assertEquals(0f, TouchReaction.seabedRise(0f), 0f)
        assertTrue(TouchReaction.seabedRise(TouchNumbers.SEABED_BUBBLES / 2) > 0f)
        assertEquals(0f, TouchReaction.seabedRise(TouchNumbers.SEABED_BUBBLES + 0.1f), 0f)
    }

    @Test
    fun aTouchIsRefusedUnlessTheWorldStandsAndIsGivenToTheListenerOnce() {
        val heard = ArrayList<TouchEvent>()
        val state = TouchState { heard += it }
        val t = TouchTarget(TouchKind.GUQIN, 1f, 0.4f, -2f, 0.4f, 0.8f, TouchShape.CAPSULE)
        assertNull(state.report(t, 1f, 0.4f, -2f, 1f))
        assertTrue(heard.isEmpty())
        state.setStanding(true)
        assertNotNull(state.report(t, 1f, 0.4f, -2f, 1f))
        // A report-only touch lasts no time, but the listener still heard it once.
        assertEquals(1, heard.size)
        state.settle(1f)
        assertNull("report-only leaves nothing standing", state.active)
    }

    @Test
    fun oneTouchAtATimeAndLeavingTheStandingStateEndsIt() {
        val state = TouchState()
        val creature = TouchTarget(TouchKind.CREATURE, 0f, 1f, 0f, 1f, 1f, TouchShape.SPHERE, frontX = -1f)
        state.setStanding(true)
        assertNotNull(state.report(creature, 0f, 1f, 0f, 0f))
        assertNull(state.report(creature, 0f, 1f, 0f, 0.2f))
        val after = TouchReaction.totalSeconds(TouchKind.CREATURE) + 0.1f
        state.settle(after)
        assertNotNull(state.report(creature, 0f, 1f, 0f, after))
        state.setStanding(false)
        assertNull(state.active)
    }
}
