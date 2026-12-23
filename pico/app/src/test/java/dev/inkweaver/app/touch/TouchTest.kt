package dev.inkweaver.app.touch

import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchTest {

    private fun school(moverIndex: Int, n: Int, cx: Float, cz: Float) = SchoolInput(
        moverIndex,
        FloatArray(n) { cx + (it - n / 2) * 0.4f },
        FloatArray(n) { cz + (it % 2) * 0.5f },
        FloatArray(n) { 1.4f + it * 0.05f },
    )

    @Test
    fun aLandWorldHasTheSubjectTheTreeAndTheGuqinButNoSchoolOrSeabed() {
        val targets = TouchTargets.build(
            subjectReach = 1.2f, subjectY = 1.2f, isCreature = true,
            schools = emptyList(),
            items = listOf(ItemInput(oldTree = true, guqin = false, x = -6f, y = 2f, z = -4f, reach = 2.3f), ItemInput(false, true, 3f, 0.4f, -2f, 0.7f)),
            hasSeabed = false,
        )
        assertEquals(TouchKind.CREATURE, targets.first().kind)
        val kinds = targets.map { it.kind }
        assertTrue(TouchKind.OLD_TREE in kinds && TouchKind.GUQIN in kinds)
        assertTrue(TouchKind.SCHOOL !in kinds && TouchKind.SEABED !in kinds)
    }

    @Test
    fun aSeaWorldHasSchoolsAndASeabedAndTheSubjectReportsOnlyWhenItIsNoCreature() {
        val targets = TouchTargets.build(
            subjectReach = 2f, subjectY = 1.6f, isCreature = false,
            schools = listOf(school(0, 6, 8f, 2f), school(1, 5, -7f, -3f)),
            items = emptyList(),
            hasSeabed = true,
        )
        assertEquals(TouchKind.SUBJECT, targets.first().kind)
        assertEquals(2, targets.count { it.kind == TouchKind.SCHOOL })
        assertEquals(TouchKind.SEABED, targets.last().kind)
        // A school target keeps the mover source so a reaction can find its fish.
        assertEquals(setOf(0, 1), targets.filter { it.kind == TouchKind.SCHOOL }.map { it.source }.toSet())
    }

    @Test
    fun aWorldWithoutAGuqinHasNoGuqinTarget() {
        val targets = TouchTargets.build(1.2f, 1.2f, true, emptyList(), listOf(ItemInput(true, false, 0f, 2f, -5f, 2.3f)), hasSeabed = false)
        assertTrue(targets.none { it.kind == TouchKind.GUQIN })
    }

    @Test
    fun thereAreNeverMoreThanTwentyFourTargets() {
        val many = List(40) { school(it, 5, it.toFloat(), 0f) }
        val targets = TouchTargets.build(1f, 1f, true, many, emptyList(), hasSeabed = true)
        assertTrue("${targets.size}", targets.size <= TouchTargets.MAX)
    }

    @Test
    fun theCreatureTurnsTowardThePersonThenBackToRest() {
        val rest = 0.3f; val person = TouchReaction.yawToPerson(x = 3f, z = -4f)
        assertEquals("starts at rest", 0f, TouchReaction.creatureTurn(rest, person, 0f), 0f)
        val total = TouchReaction.totalSeconds(TouchKind.CREATURE)
        val mid = TouchReaction.creatureTurn(rest, person, TouchNumbers.CREATURE_TURN + TouchNumbers.CREATURE_HOLD / 2)
        assertEquals("faces the person at the hold", person - rest, mid, 1e-3f)
        assertEquals("back to rest at the end", 0f, TouchReaction.creatureTurn(rest, person, total), 1e-4f)
        assertEquals("rest after the end", 0f, TouchReaction.creatureTurn(rest, person, total + 1f), 0f)
    }

    @Test
    fun aSchoolScatterBeginsAndEndsOnThePath() {
        val total = TouchReaction.totalSeconds(TouchKind.SCHOOL)
        assertEquals("no offset at the touch", 0f, TouchReaction.schoolDart(0f), 0f)
        assertTrue("parts in the middle", TouchReaction.schoolDart(TouchNumbers.SCHOOL_SCATTER + TouchNumbers.SCHOOL_APART / 2) > 0.9f)
        assertEquals("gathered at the end", 0f, TouchReaction.schoolDart(total), 1e-4f)
        // The offset of each fish begins at 0, grows, and returns to 0: no jump onto the old path.
        val cx = 8f; val cz = 2f
        for (i in 0 until 6) {
            val fx = cx + (i - 3) * 0.4f; val fz = cz + (i % 2) * 0.5f
            assertEquals("fish $i starts put", 0f, hypot(TouchReaction.schoolOffset(i, fx, fz, cx, cz, 0f)[0], TouchReaction.schoolOffset(i, fx, fz, cx, cz, 0f)[2]), 0f)
            val at = TouchReaction.schoolOffset(i, fx, fz, cx, cz, total)
            assertEquals("fish $i back on path", 0f, hypot(at[0], at[2]), 1e-4f)
            var last = 0f
            for (s in 0..100) {
                val o = TouchReaction.schoolOffset(i, fx, fz, cx, cz, s * total / 100f)
                val d = hypot(o[0], o[2]); assertTrue("fish $i has no jump", abs(d - last) < 0.1f); last = d
            }
        }
    }

    @Test
    fun seabedBubblesRiseThenStop() {
        assertEquals(0f, TouchReaction.seabedRise(0f), 0f)
        assertTrue(TouchReaction.seabedRise(TouchNumbers.SEABED_BUBBLES / 2) > 0f)
        assertEquals(0f, TouchReaction.seabedRise(TouchNumbers.SEABED_BUBBLES + 0.1f), 0f)
    }

    @Test
    fun aTouchIsRefusedUnlessTheWorldStands() {
        val state = TouchState()
        val t = TouchTarget(TouchKind.CREATURE, 0f, 1f, 0f, 1f, 1f, TouchShape.SPHERE)
        assertNull("no touch before the world stands", state.report(t, 0f, 1f, 0f, 1f))
        state.setStanding(true)
        assertNotNull("touch while it stands", state.report(t, 0f, 1f, 0f, 1f))
    }

    @Test
    fun oneTouchAtATimeAndLeavingTheStandingStateEndsIt() {
        val state = TouchState()
        val creature = TouchTarget(TouchKind.CREATURE, 0f, 1f, 0f, 1f, 1f, TouchShape.SPHERE)
        state.setStanding(true)
        assertNotNull(state.report(creature, 0f, 1f, 0f, 0f))
        // A second tap during the running reaction is ignored.
        assertNull(state.report(creature, 0f, 1f, 0f, 0.2f))
        // After the reaction ends it is free again.
        val after = TouchReaction.totalSeconds(TouchKind.CREATURE) + 0.1f
        state.settle(after)
        assertNotNull(state.report(creature, 0f, 1f, 0f, after))
        // Enter, Return or Reset ends any reaction at once.
        state.setStanding(false)
        assertNull(state.active)
    }
}
