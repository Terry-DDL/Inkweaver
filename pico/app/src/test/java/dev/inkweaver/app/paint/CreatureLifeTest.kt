package dev.inkweaver.app.paint

import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Gait
import dev.inkweaver.app.form.Nature
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.Temper
import dev.inkweaver.app.form.Voice
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.touch.Obstacle
import kotlin.math.hypot
import org.junit.Assert.assertTrue
import org.junit.Test

/** The scene-driving bridge (IW-30): movement stays bounded, Return at any moment brings the subject home at once. */
class CreatureLifeTest {
    private val dt = 1f / 60f
    private val head = floatArrayOf(5f, 1.6f, 5f)

    private fun design(temper: Temper, gait: Gait) = FormDesign(
        name = "cat", story = "", kind = DesignKind.CREATURE, viewDistance = null,
        skin = Skin(SkinPattern.NONE, 0, 0, 0f), parts = emptyList(), details = emptyList(),
        world = WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList()),
        nature = Nature(temper, Voice.CAT, gait),
    )

    private fun life(temper: Temper) = CreatureLife(design(temper, Gait.WALK), radius = 0.4f, obstacles = emptyList(), seed = 7L)

    @Test
    fun aFriendlySubjectLeavesHomeThenReturns() {
        val life = life(Temper.FRIENDLY)
        life.touch(0f, head[0], head[2])
        var maxAway = 0f
        repeat(60 * 14) { t -> life.advance(t * dt, head); maxAway = maxOf(maxAway, hypot(life.offsetX, life.offsetZ)) }
        assertTrue("it left home", maxAway > 1f)
        assertTrue("it came home", hypot(life.offsetX, life.offsetZ) < 0.3f)
    }

    @Test
    fun returnAtAnyMomentBringsItHomeAtOnce() {
        for (cut in listOf(10, 120, 300)) {
            val life = life(Temper.SHY)
            life.touch(0f, head[0], head[2])
            repeat(cut) { t -> life.advance(t * dt, head) }
            life.reset()
            life.advance((cut + 1) * dt, head)
            assertTrue("home at once after reset at $cut", hypot(life.offsetX, life.offsetZ) < 1e-3f && life.atHome())
        }
    }

    @Test
    fun theVoiceSoundsAtLeastOncePerReaction() {
        val life = life(Temper.SHY)
        life.touch(0f, head[0], head[2])
        var calls = 0
        repeat(60 * 12) { t -> if (life.advance(t * dt, head)) calls++ }
        assertTrue("called at least once", calls >= 1)
    }
}
