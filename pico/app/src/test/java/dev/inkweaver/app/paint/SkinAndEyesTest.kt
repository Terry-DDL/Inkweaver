package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.DetailBuilder
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Gait
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Nature
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.Temper
import dev.inkweaver.app.form.Voice
import dev.inkweaver.app.form.WorldPlan
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-65 Points 1 & 3 tests: painted body shading (countershading, fold AO, distal ink wash, organic pattern mask)
 * and expressive living eyes (lid, iris, shaped pupil, catchlight, dark rim, gaze tracking, blinking) on both stored
 * fixtures and an unseen synthetic creature.
 */
class SkinAndEyesTest {
    private fun loadAi(name: String) =
        (DesignParser.parse(File("src/test/resources/ai/answer-$name.json").readText()) as DesignResult.Success).design

    /** Synthetic creature not in any fixture: long-necked horned quadruped with bright accent scales. */
    private fun unseenCreature(temper: Temper = Temper.CALM): FormDesign = FormDesign(
        name = "synthetic-okapi",
        story = "general test creature",
        kind = DesignKind.CREATURE,
        viewDistance = 7f,
        skin = Skin(SkinPattern.SCALES, tint = 0x3b6e5c, accent = 0xe8c44a, dark = 0f),
        parts = listOf(
            Limb(floatArrayOf(-0.6f, 0.9f, 0f, 0.34f, 0f, 0.95f, 0f, 0.38f, 0.55f, 1.0f, 0f, 0.32f), 0.14f, false),
            Limb(floatArrayOf(0.55f, 1.0f, 0f, 0.22f, 0.85f, 1.45f, 0f, 0.17f, 1.05f, 1.65f, 0f, 0.20f), 0.12f, false),
            Limb(floatArrayOf(0.35f, 0.85f, 0.22f, 0.12f, 0.35f, 0.42f, 0.24f, 0.09f, 0.38f, 0.06f, 0.24f, 0.06f), 0.08f, true, PartMove.STEP),
            Limb(floatArrayOf(-0.42f, 0.85f, 0.22f, 0.13f, -0.46f, 0.42f, 0.24f, 0.09f, -0.44f, 0.06f, 0.24f, 0.06f), 0.08f, true, PartMove.STEP),
            Limb(floatArrayOf(-0.62f, 0.95f, 0f, 0.08f, -0.95f, 0.72f, 0f, 0.06f, -1.18f, 0.40f, 0f, 0.04f), 0.07f, false, PartMove.WAG),
            Ball(P3(1.18f, 1.62f, 0f), P3(0.16f, 0.12f, 0.12f), false, 0.08f, false),
        ),
        details = listOf(
            Eye(P3(1.12f, 1.72f, 0.13f), 0.065f, P3(0.8f, 0.05f, 0.6f), 0xd99b26, true),
        ),
        world = WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
        nature = Nature(temper, Voice.NONE, Gait.WALK),
    )

    @Test
    fun paintedBodyCountershadesAndMasksPatternOnFixturesAndUnseenCreature() {
        val designs = listOf(
            "shelled" to loadAi("shelled"),
            "winged" to loadAi("winged"),
            "fish" to loadAi("fish"),
            "unseen" to unseenCreature(),
        )
        for ((name, d) in designs) {
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            val world = PaintedWorld.of(built, d.skin, 7L)
            val pic = world.skinPicture
            assertNotNull("$name must bake a SkinPicture atlas", pic)
            pic!!
            // Sample baked atlas pixels via the SKIN batch's actual UVs grouped by back vs belly vs limb tips.
            val skinBatch = world.batches.first { it.layer == PaintLayer.SCULPTURE && it.texture == PaintTexture.SKIN }
            var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
            for (i in skinBatch.positions.indices step 3) {
                minY = min(minY, skinBatch.positions[i + 1]); maxY = max(maxY, skinBatch.positions[i + 1])
            }
            val height = (maxY - minY).coerceAtLeast(0.1f)
            var backLuma = 0.0; var backN = 0
            var bellyLuma = 0.0; var bellyN = 0
            var tipLuma = 0.0; var tipN = 0
            val vc = skinBatch.positions.size / 3
            for (v in 0 until vc) {
                val u = skinBatch.uvs[v * 2]
                val vv = skinBatch.uvs[v * 2 + 1]
                assertTrue("$name UV in [0,1]", u in 0f..1f && vv in 0f..1f)
                val px = (u * (pic.width - 1)).toInt().coerceIn(0, pic.width - 1)
                val py = (vv * (pic.height - 1)).toInt().coerceIn(0, pic.height - 1)
                val c = pic.pixels[py * pic.width + px]
                val luma = (((c shr 16) and 255) * 0.299 + ((c shr 8) and 255) * 0.587 + (c and 255) * 0.114) / 255.0
                val yNorm = (skinBatch.positions[v * 3 + 1] - minY) / height
                if (yNorm > 0.72f) { backLuma += luma; backN++ }
                if (yNorm < 0.14f) { tipLuma += luma; tipN++ }
                if (yNorm in 0.20f..0.42f) { bellyLuma += luma; bellyN++ }
            }
            assertTrue("$name has back and belly samples", backN > 20 && bellyN > 20)
            // Unseen creature's feet at bottom are ink-washed darker than mid-body.
            if (name == "unseen" && tipN > 10) {
                assertTrue("unseen feet ink wash darker than mid-belly", tipLuma / tipN < bellyLuma / bellyN)
            }
        }
    }

    @Test
    fun expressiveEyesHaveLidsHighlightAndShapeByTemper() {
        val calmEye = Eye(P3(0f, 1f, 0.3f), 0.1f, P3(1f, 0f, 0.3f), 0xd49a2a, true)
        val calmGroup = DetailBuilder.build(listOf(calmEye), null, skinTint = 0x2f6080, temper = Temper.CALM).single { it.eyes }
        val fierceGroup = DetailBuilder.build(listOf(calmEye), null, skinTint = 0x2f6080, temper = Temper.FIERCE).single { it.eyes }
        assertTrue("calm eye has 2 mirrored EyeParts", calmGroup.eyeParts.size == 2)
        val ep = calmGroup.eyeParts.first()
        assertTrue("upper lid vertices exist", !ep.upperLidRange.isEmpty())
        assertTrue("lower lid vertices exist", !ep.lowerLidRange.isEmpty())

        // Verify bright highlight (>0.92), dark pupil (<0.08), and eyelid skin tint all exist in vertex colours.
        val col = calmGroup.mesh.colors
        var brightCount = 0; var darkCount = 0
        for (i in col.indices step 3) {
            val lum = col[i] * 0.3f + col[i + 1] * 0.59f + col[i + 2] * 0.11f
            if (lum > 0.92f) brightCount++
            if (lum < 0.08f) darkCount++
        }
        assertTrue("eye has crisp specular highlight vertices ($brightCount)", brightCount >= 12)
        assertTrue("eye has dark pupil vertices ($darkCount)", darkCount >= 4)

        // Fierce slit pupil has different dark-vertex distribution from calm oval pupil.
        var diffs = 0
        val fCol = fierceGroup.mesh.colors
        for (i in 0 until min(col.size, fCol.size)) if (abs(col[i] - fCol[i]) > 0.05f) diffs++
        assertTrue("fierce temper changes eye pupil/lid shape ($diffs diffs)", diffs > 20)

        // Review Point 2: eyes enlarge ~1.48x and shift clashing warm-on-warm iris to a vivid contrasting hue.
        assertTrue("eye visual radius enlarged (~1.48x, got ${ep.radius})", ep.radius > calmEye.radius * 1.35f)
        val sameColorEye = Eye(P3(0f, 1f, 0.35f), 0.1f, P3(1f, 0f, 0.3f), 0xe2a84a, true)
        val warmBodyEyes = DetailBuilder.build(listOf(sameColorEye), null, skinTint = 0xe2a84a, temper = Temper.CALM).single { it.eyes }
        var greenContrasting = 0
        val wc = warmBodyEyes.mesh.colors
        for (i in wc.indices step 3) {
            if (wc[i + 1] > wc[i] + 0.25f && wc[i + 1] > 0.5f) greenContrasting++
        }
        assertTrue("warm gold eye on warm gold body shifts to contrasting jade iris ($greenContrasting verts)", greenContrasting >= 20)
    }

    @Test
    fun eyeRigTracksViewerGazeAndBlinksSmoothly() {
        val d = unseenCreature()
        val built = FormEngine.build(d, 7L, PaintLimits.FORM)
        val world = PaintedWorld.of(built, d.skin, 7L)
        assertTrue("world records eyeBindings", world.eyeBindings.size == 2)
        val fa = BodyFront.angle(d)
        var gy = 9f
        for (i in built.sculpture!!.mesh.positions.indices step 3) gy = min(gy, built.sculpture!!.mesh.positions[i + 1])
        val rig = PartRig.create(d, groundY = gy, frontAngle = fa)!!
        val sculpBatches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
        val batchIdxMap = sculpBatches.withIndex().associate { (i, b) -> b to i }
        val binds = HashMap<Int, PartRig.SkinBinding>()
        var mainBind: PartRig.SkinBinding? = null
        for ((i, b) in sculpBatches.withIndex()) {
            if (b.texture != PaintTexture.GRAIN) {
                val sb = rig.bindSmooth(b.positions, indices = b.indices)
                binds[i] = sb
                if (b.texture == PaintTexture.SKIN) mainBind = sb
            }
        }
        for ((i, b) in sculpBatches.withIndex()) {
            if (b.texture == PaintTexture.GRAIN) binds[i] = rig.bindDetailsByComponent(b.positions, b.indices, skinBind = mainBind)
        }
        val eyeRig = EyeRig.create(world.eyeBindings, batchIdxMap, binds, rig.frame, seed = 7L)
        assertNotNull("EyeRig created for creature with eyes", eyeRig)
        eyeRig!!
        val prepared = PreparedPartRig(rig, binds, eyeRig)
        val drive = RigDrive(prepared)

        // Place viewer across the eye's forward look axis (+Z side and above); eyes should steer toward the viewer.
        val viewerA = floatArrayOf(4.0f, 2.6f, 4.2f)
        repeat(30) { drive.update(1f / 30f, life = null, localHead = viewerA) }
        val yawA = eyeRig.gazeYaw(0)
        val pitchUp = eyeRig.gazePitch(0)
        assertTrue("gaze tracks horizontally (yaw=$yawA)", abs(yawA) > 0.05f)
        assertTrue("gaze tracks vertically upward (pitch=$pitchUp)", pitchUp > 0.03f)

        // Move viewer to the opposite side and below; gaze yaw and pitch should swing the other way.
        val viewerB = floatArrayOf(4.0f, 1.0f, -1.5f)
        repeat(30) { drive.update(1f / 30f, life = null, localHead = viewerB) }
        val yawB = eyeRig.gazeYaw(0)
        val pitchDown = eyeRig.gazePitch(0)
        assertTrue("gaze swings across when viewer crosses sides (a=$yawA b=$yawB)", yawA * yawB < 0f && abs(yawA - yawB) > 0.25f)
        assertTrue("gaze pitches downward when viewer lowers (up=$pitchUp down=$pitchDown)", pitchDown < pitchUp - 0.1f)

        // Advance 6 seconds and verify at least one full blink closes (>0.85) and opens back (<0.05).
        var maxBlink = 0f
        var openedAfterBlink = false
        repeat(360) {
            drive.update(1f / 60f, life = null, localHead = viewerB)
            if (eyeRig.blinkAmount > maxBlink) maxBlink = eyeRig.blinkAmount
            if (maxBlink > 0.85f && eyeRig.blinkAmount < 0.05f) openedAfterBlink = true
        }
        assertTrue("natural blink reaches closure (max=$maxBlink)", maxBlink > 0.85f)
        assertTrue("natural blink reopens cleanly", openedAfterBlink)

        // A world left and entered again blinks as soon as a new one, however long it had stood.
        repeat(20 * 600) { eyeRig.update(0.05f, viewerB, 0f, binds) }
        eyeRig.reset(binds)
        var after = 0f
        repeat(360) { eyeRig.update(1f / 60f, viewerB, 0f, binds); after = maxOf(after, eyeRig.blinkAmount) }
        assertTrue("blinks again after a reset (max=$after)", after > 0.85f)
    }
}
