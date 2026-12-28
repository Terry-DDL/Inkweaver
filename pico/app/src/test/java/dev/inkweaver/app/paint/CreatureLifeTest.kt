package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.ActKind
import dev.inkweaver.app.form.ActRule
import dev.inkweaver.app.form.ActWhen
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Gait
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.MotionParams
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
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The scene-driving bridge (IW-30): movement stays bounded, Return at any moment brings the subject home at once. */
class CreatureLifeTest {
    @get:org.junit.Rule val seedSaid = TestSeed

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
    fun rigidBodyDoesNotScanFixedRulesEachFrame() {
        var reads = 0
        val turn = ActRule(ActWhen.NEAR, ActKind.TURN, target = "wheel")
        val rules = object : AbstractList<ActRule>() {
            override val size = 1
            override fun get(index: Int): ActRule {
                check(index == 0)
                reads++
                return turn
            }
        }
        val life = CreatureLife(plan = LifePlan(rules = rules), motion = MotionParams(), radius = 0.4f,
            world = emptyList(), seed = 7L, rigid = true, alive = false)
        val readsAtSetup = reads
        repeat(60) { life.advance(it * dt, head) }
        assertEquals(0, reads - readsAtSetup)
        assertEquals(1, readsAtSetup)
        assertEquals(0f, life.rollSpinDeg, 0f)
    }

    @Test
    fun restingFramesReuseTranslatedObstaclesAndRefreshOnlyChangedInputs() {
        val random = Random(TestSeed.int)
        val world = MutableList(12) { Obstacle(random.nextFloat() * 10f, random.nextFloat() * 10f, 0.4f) }
        val life = CreatureLife(design(Temper.CALM, Gait.WALK), radius = 0.4f, obstacles = world, seed = random.nextLong())
        val field = CreatureLife::class.java.getDeclaredField("obstacles").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val local = field.get(life) as List<Obstacle>
        life.startAt(2f, -3f)
        life.advance(0f, head)
        val first = local.toList()
        var allocated = 0
        repeat(60) { frame ->
            life.advance((frame + 1) * dt, head)
            allocated += local.indices.count { local[it] !== first[it] }
        }
        println("Resting frames replaced $allocated translated obstacles across 60 frames")
        assertEquals(0, allocated)

        world[0] = Obstacle(7f, 11f, 0.5f)
        life.advance(61 * dt, head)
        assertEquals(5f, local[0].x, 0f)
        assertEquals(14f, local[0].z, 0f)
        assertSame(first[1], local[1])
        world.removeAt(world.lastIndex)
        life.startAt(0f, 0f)
        life.advance(62 * dt, head)
        assertEquals(world.size, local.size)
        assertSame(world[0], local[0])
        life.reset()
        assertSame(world[1], local[1])
    }

    @Test
    fun aFriendlySubjectLeavesHomeThenReturns() {
        val life = life(Temper.FRIENDLY)
        life.touch(0f, head[0], head[2])
        var maxAway = 0f
        repeat(60 * 14) { t -> life.advance(t * dt, head); maxAway = maxOf(maxAway, hypot(life.offsetX, life.offsetZ)) }
        assertTrue("it left home", maxAway > 1f)
        val gone = floatArrayOf(30f, 1.6f, 30f)
        repeat(60 * 25) { t -> life.advance((60 * 14 + t) * dt, gone) }
        assertTrue("it came home", hypot(life.offsetX, life.offsetZ) < 0.3f)
    }

    @Test
    fun transitionFramesDoNotAdvanceALivingSubject() {
        val life = life(Temper.FRIENDLY)
        life.stands = false
        life.touch(0f, head[0], head[2])
        repeat(120) { frame ->
            life.advance(frame * dt, head)
            assertEquals(0f, hypot(life.offsetX, life.offsetZ), 0f)
        }
        life.stands = true
        var away = 0f
        repeat(600) { frame ->
            life.advance((120 + frame) * dt, head)
            away = maxOf(away, hypot(life.offsetX, life.offsetZ))
        }
        assertTrue(away > 1f)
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

    @Test
    fun holdingSameTouchEventNeverWarmsCalmCreature() {
        // Point 1: re-forwarding the same TouchEvent across CALM_HOLD must not re-fire or warm CALM -> FRIENDLY.
        val life = life(Temper.CALM)
        val sameEvent = Any()
        var maxMoved = 0f
        repeat(60 * 6) { t ->
            val gone = floatArrayOf(30f, 1.6f, 30f)
            life.forwardTouch(sameEvent, atSec = 0f, head = gone)
            life.advance(t * dt, gone)
            maxMoved = maxOf(maxMoved, hypot(life.offsetX, life.offsetZ))
        }
        assertTrue("calm creature must stay home on one held touch, moved=$maxMoved", maxMoved < 0.05f)
    }

    @Test
    fun calmCreatureTurnsTowardPersonWhileAtHome() {
        // Point 2: CALM stays atHome(), yet yaw must rotate smoothly toward the person.
        val life = CreatureLife(design(Temper.CALM, Gait.WALK), radius = 0.4f, obstacles = emptyList(), seed = 7L, frontX = -1f)
        life.forwardTouch(Any(), atSec = 0f, head = floatArrayOf(0f, 1.6f, 7f))
        repeat(90) { t -> life.advance(t * dt, floatArrayOf(0f, 1.6f, 7f)) }
        assertTrue("calm creature stays home", life.atHome())
        val facing = life.yaw + life.headYaw
        assertTrue("head turns toward +z (expected ~+pi/2 for frontX=-1), got $facing", facing > 1.0f)
    }

    @Test
    fun rawDrawingSwaysBreathesAndRipplesInkWithoutMoving() {
        val raw = CreatureLife.forRawDrawing(radius = 0.4f)
        raw.forwardTouch(Any(), atSec = 0f, head = head)
        var maxScale = 1f; var sawRipple = false; var maxRoll = 0f
        repeat(120) { t ->
            raw.advance(t * dt, head)
            maxScale = maxOf(maxScale, raw.scaleMul)
            maxRoll = maxOf(maxRoll, kotlin.math.abs(raw.rollDeg))
            if (raw.worldFx == dev.inkweaver.app.form.LifeAction.INK_RIPPLE) sawRipple = true
        }
        assertTrue("raw drawing stays home", raw.atHome())
        assertTrue("raw drawing emits ink ripple", sawRipple)
        assertTrue("raw drawing breathes (scale=$maxScale)", maxScale > 1.05f)
        assertTrue("raw drawing sways (roll=$maxRoll)", maxRoll > 1.5f)
    }

    @Test
    fun negativeFrontWalksNoseFirstTowardViewer() {
        // Point 4: frontX=-1 starts at yaw=0; walking toward +z yields yaw=+pi/2 (not atan2's +pi/2 wrong sign).
        val life = CreatureLife(design(Temper.FRIENDLY, Gait.WALK), radius = 0.4f, obstacles = emptyList(), seed = 7L, frontX = -1f)
        life.advance(0f, floatArrayOf(0f, 1.6f, 7f))
        assertTrue("rest yaw starts at 0 for frontX=-1, got ${life.yaw}", kotlin.math.abs(life.yaw) < 1e-3f)
        life.forwardTouch(Any(), atSec = 0f, head = floatArrayOf(0f, 1.6f, 7f))
        repeat(150) { t -> life.advance((t + 1) * dt, floatArrayOf(0f, 1.6f, 7f)) }
        assertTrue("yaw turns positively around +Y for frontX=-1 moving +z, got ${life.yaw}", life.yaw > 0.7f)
    }
}
