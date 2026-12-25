package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.touch.Obstacle
import org.junit.Assert.assertEquals
import org.junit.Test

class FlyerPlaceTest {
    /** A being goes after what the world shows: the same clock, the same turn, seen from its own home. */
    @Test
    fun whatMovesIsWhereTheWorldShowsItFromAnyOrigin() {
        val base = InstancePose(3f, 1.2f, -2f, 0.7f, 1f)
        for (kind in WorldKind.entries) for (turn in floatArrayOf(0f, 0.05f)) {
            val seen = Obstacle(base.x, base.z, 0.3f, kind, MoverRef(base, 2, turn)).from(1f, -0.5f).from(0.25f, 0f)
            val shown = MoverAnimator.computePose(kind, base, 2, 41f, turn)
            val (x, z) = seen.at(41f)
            assertEquals("$kind x", shown.x - 1.25f, x, 1e-4f)
            assertEquals("$kind z", shown.z + 0.5f, z, 1e-4f)
        }
    }

    @Test
    fun whatStandsStaysWhereItIs() {
        val (x, z) = Obstacle(2f, 4f, 1f, WorldKind.ROCK).from(1f, 1f).at(100f)
        assertEquals(1f, x, 0f)
        assertEquals(3f, z, 0f)
    }
}
