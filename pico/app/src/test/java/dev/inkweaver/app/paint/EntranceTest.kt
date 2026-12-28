package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.look.SUBJECT_FORM_LIMITS
import dev.inkweaver.app.look.SUBJECT_PAINT_LIMITS
import dev.inkweaver.app.look.SubjectStage
import dev.inkweaver.app.look.subjectOnlyDesign
import dev.inkweaver.app.touch.Feat
import dev.inkweaver.app.touch.Obstacle
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-195: the first half minute shows what a being is; measured on where the body really is and what form it takes. */
class EntranceTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val dt = 1f / 30f

    /** The person stands [FAR] m off and looks at where the drawing stands. */
    private val head = floatArrayOf(0f, 1.6f, FAR, 0f, -1f)

    private class Seen {
        var firstAt = Float.NaN
        var bestAt = Float.NaN
        /** The longest a flight stayed wider than the view or beyond [FARTHEST]. */
        var outSec = 0f
        var longestWait = 0f
        var shows = 0
        /** Anything seen from afar: a show, or a run or flight of its own. */
        var far = 0
    }

    private fun watch(stage: SubjectStage, secs: Float, touchAt: Float = -1f): Seen {
        val life = stage.life
        life.firstSeen = true
        life.comesNearer = true
        val seen = Seen()
        var was = false
        var wasFar = false
        var last = 0f
        var path = 0f
        var atX = 0f
        var atZ = 0f
        var out = 0f
        var t = 0f
        var frame = 0
        while (t < secs) {
            t = ++frame * dt
            if (touchAt > 0f && abs(t - touchAt) < dt / 2f) life.touch(t, head[0], head[2])
            life.advance(t, head)
            val isFar = life.showing || life.galloping || abs(life.altitude) > 0.3f
            if (isFar && !wasFar) {
                seen.far++
                seen.longestWait = maxOf(seen.longestWait, t - last)
            }
            if (isFar) last = t
            wasFar = isFar
            if (life.showing && !was) {
                seen.shows++
                path = 0f; atX = life.offsetX; atZ = life.offsetZ
                if (seen.firstAt.isNaN()) seen.firstAt = t
            }
            was = life.showing
            // Flights only: in the air from the start, or taken off.
            // A flyer's body hangs along the path of its head.
            val x = life.flight?.x?.plus(0f) ?: life.offsetX
            val z = life.flight?.z ?: life.offsetZ
            val off = hypot(x - head[0], z - head[2])
            // How long at a stretch it is wider off or farther than it may be.
            val gone = (life.flight != null || life.altitude > 0.3f) && off > 1f && (abs(atan2(x - head[0], head[2] - z)) > VIEW || off > FARTHEST)
            out = if (gone) out + dt else 0f
            seen.outSec = maxOf(seen.outSec, out)
            if (life.showing && seen.shows == 1) {
                path += hypot(life.offsetX - atX, life.offsetZ - atZ)
                atX = life.offsetX; atZ = life.offsetZ
                val visible = when (life.feat!!) {
                    Feat.FLY -> life.altitude > 0.4f
                    Feat.DIVE -> life.altitude < -0.15f
                    Feat.GALLOP, Feat.CREEP -> path > 0.8f
                    Feat.LEAP -> life.offsetY > 0.15f
                    Feat.COIL, Feat.REAR, Feat.SPREAD -> life.postureAmount > 0.6f
                    Feat.TRICK, Feat.HOP -> life.performing
                }
                // It counts only within the view.
                if (visible && seen.bestAt.isNaN() && abs(atan2(life.offsetX - head[0], head[2] - life.offsetZ)) <= VIEW) seen.bestAt = t
            }
        }
        return seen
    }

    internal fun stages(): List<Pair<String, SubjectStage>> = listOf("rough", "rough2", "rough3", "ai").flatMap { folder ->
        File("src/test/resources/$folder").listFiles { f -> f.name.endsWith(".json") }!!.sorted().mapNotNull { file ->
            val design = (DesignParser.parse(file.readText()) as? DesignResult.Success)?.design ?: return@mapNotNull null
            val subject = subjectOnlyDesign(design)
            val built = FormEngine.build(subject, SEED, SUBJECT_FORM_LIMITS)
            val world = PaintedWorld.of(built, subject.skin, SEED, SUBJECT_PAINT_LIMITS)
            if (world.batches.none { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }) return@mapNotNull null
            val meshes = listOfNotNull(built.sculpture?.mesh) + built.details.map { it.mesh }
            val things = WorldLayout.of(design, SEED, meshes).items.map { Obstacle(it.x, it.z, it.core, it.kind) }
            "$folder/${file.name}" to SubjectStage(subject, world, SEED, obstacles = things)
        }
    }

    @Test fun everyLivingBeingShowsWhatItCanWithinFifteenSeconds() {
        val failed = ArrayList<String>()
        var count = 0
        for ((name, stage) in stages()) {
            val life = stage.life
            if (!life.alive || life.flies) continue
            count++
            val seen = watch(stage, 40f)
            if (!(seen.bestAt <= 15f)) failed += "$name ${life.feat} began ${seen.firstAt} seen ${seen.bestAt}"
        }
        assertTrue("only $count beings", count > 30)
        assertTrue(failed.joinToString("\n"), failed.isEmpty())
    }

    @Test fun aFlightStaysBeforeThemAndNear() {
        val failed = ArrayList<String>()
        for ((name, stage) in stages()) {
            if (!stage.life.alive) continue
            val seen = watch(stage, 60f)
            if (seen.outSec > BACK_SEC) failed += "$name flies=${stage.life.flies} out for ${seen.outSec} s"
        }
        assertTrue(failed.joinToString("\n"), failed.isEmpty())
    }

    @Test fun somethingIsSeenFromAfarAgainAndAgainAlsoAfterATouch() {
        val all = stages().filter { it.second.life.alive && !it.second.life.flies }
        // A different draw at each run.
        val seed = TestSeed.value
        val some = all.shuffled(Random(seed)).take(8)
        for ((name, stage) in some) {
            val touch = 9f + Random(seed).nextFloat() * 4f
            val seen = watch(stage, 120f, touch)
            assertTrue("$name (seed $seed, touch $touch): ${seen.far} seen from afar, waited ${seen.longestWait}", seen.far >= 5 && seen.longestWait <= 25f)
        }
    }

    private companion object {
        const val SEED = 7L
        const val FAR = 4f
        /** 35 degrees. */
        const val VIEW = 0.61f
        const val FARTHEST = 7f
        const val BACK_SEC = 8f
    }
}
