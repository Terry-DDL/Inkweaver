package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.Curve
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.DetailBuilder
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.Fan
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Line
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Sculptor
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldPlan
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-72 general verification on unseen subjects not named in the brief:
 * 1. Per-part color & pattern baked into the atlas (clean material edge vs soft living-flesh run + webbed fan pigment).
 * 2. Cinnabar stays red and dark pigments stay clear in shade.
 * 3. Smooth Catmull-Rom limbs with firm short bent knees/elbows and clean rig deformation.
 * 4. General upright mitten-hand + thumb and facial relief without species-specific code.
 * 5. Thin loops/spokes/ribs keep even thickness, smooth loop closure, and anchored ends.
 */
class PigmentsAndCurvesTest {

    @Test
    fun perPartColorsAndWebbedFansBakeDistinctPigmentsIntoAtlas() {
        // Unseen standing wooden puppet with warm wood head, dark hat, blue coat, and cinnabar cape web.
        val json = """
            {"name":"Painted Puppet","story":"A wooden puppet in an azurite coat and cinnabar cape.","kind":"creature",
            "skin":{"pattern":"clouds","tint":"#2b5f8c","accent":"#e0b84a","dark":0},
            "parts":[
              {"k":"ball","b":0.06,"c":[0,1.7,0],"s":[0.38,0.48,0.28]},
              {"k":"limb","b":0.04,"color":"#e2b68a","pattern":"none","p":[[0,2.15,0,0.10],[0,2.40,0,0.10]]},
              {"k":"ball","b":0.04,"color":"#e2b68a","pattern":"none","c":[0,2.68,0],"s":[0.30,0.32,0.28]},
              {"k":"ball","b":0.04,"color":"#1e222a","pattern":"none","c":[0,2.98,-0.02],"s":[0.36,0.18,0.34]},
              {"k":"limb","b":0.05,"color":"#2b5f8c","move":"step","p":[[-0.18,1.25,0,0.14],[-0.20,0.65,0,0.11],[-0.22,0.10,0,0.09]]},
              {"k":"limb","b":0.05,"color":"#2b5f8c","move":"step","p":[[0.18,1.25,0,0.14],[0.20,0.65,0,0.11],[0.22,0.10,0,0.09]]}
            ],
            "details":[
              {"k":"eye","c":[-0.11,2.70,0.26],"r":0.05,"d":[0,0,1],"color":"#3a2008"},
              {"k":"eye","c":[0.11,2.70,0.26],"r":0.05,"d":[0,0,1],"color":"#3a2008"},
              {"k":"fan","color":"red","w":0.3,"web":1,"o":[0,2.10,-0.25],"tips":[[-0.5,1.2,-0.55],[0,1.1,-0.62],[0.5,1.2,-0.55]]}
            ],
            "world":{"setting":"land","mood":"dawn","ground":"grass","ridge":"hills","light":"sun","scatter":[],"place":[]}}
        """.trimIndent()
        val parsed = DesignParser.parse(json) as DesignResult.Success
        val d = parsed.design
        assertEquals(0xe2b68a, d.parts[2].color)
        assertEquals(SkinPattern.NONE, d.parts[2].pattern)
        assertEquals(null, d.parts[0].color)

        val built = FormEngine.build(d, 7L, PaintLimits.FORM)
        val world = PaintedWorld.of(built, d.skin, 7L)
        val pic = world.skinPicture
        assertNotNull(pic)
        pic!!
        val batch = world.batches.first { it.layer == PaintLayer.SCULPTURE && it.texture == PaintTexture.SKIN }

        var coatR = 0.0; var coatB = 0.0; var coatN = 0
        var faceR = 0.0; var faceB = 0.0; var faceN = 0
        var hatLuma = 0.0; var hatN = 0
        var capeR = 0.0; var capeG = 0.0; var capeN = 0
        for (v in 0 until batch.positions.size / 3) {
            val x = batch.positions[v * 3]; val y = batch.positions[v * 3 + 1]; val z = batch.positions[v * 3 + 2]
            val px = (batch.uvs[v * 2] * (pic.width - 1)).toInt().coerceIn(0, pic.width - 1)
            val py = (batch.uvs[v * 2 + 1] * (pic.height - 1)).toInt().coerceIn(0, pic.height - 1)
            val c = pic.pixels[py * pic.width + px]
            val r = ((c shr 16) and 255) / 255.0
            val g = ((c shr 8) and 255) / 255.0
            val b = (c and 255) / 255.0
            if (y in 1.5f..1.9f && z > 0.12f) { coatR += r; coatB += b; coatN++ }
            if (y in 2.52f..2.78f && z > 0.14f) { faceR += r; faceB += b; faceN++ }
            if (y > 3.04f && abs(x) < 0.25f) { hatLuma += (r * 0.3 + g * 0.59 + b * 0.11); hatN++ }
            if (y in 1.25f..1.75f && z < -0.42f) { capeR += r; capeG += g; capeN++ }
        }
        assertTrue("sampled all regions (coat=$coatN face=$faceN hat=$hatN cape=$capeN)", coatN > 10 && faceN > 10 && hatN > 10 && capeN > 10)
        assertTrue("coat stays blue (R=${coatR / coatN} B=${coatB / coatN})", coatB / coatN > coatR / coatN * 1.25)
        assertTrue("face stays warm skin (R=${faceR / faceN} B=${faceB / faceN})", faceR / faceN > faceB / faceN * 1.2)
        assertTrue("hat stays dark (luma=${hatLuma / hatN})", hatLuma / hatN < 0.38)
        assertTrue("webbed cape stays red (R=${capeR / capeN} G=${capeG / capeN})", capeR / capeN > capeG / capeN * 2.0)
    }

    @Test
    fun cinnabarStaysRedAndDarkPigmentsStayClearInShade() {
        val painter = Painter(MoodPalette.DAWN)
        val viewer = floatArrayOf(0f, 1.6f, 7f)
        val nShade = floatArrayOf(-Painter.LIGHT[0], -Painter.LIGHT[1], -Painter.LIGHT[2])
        val pos = floatArrayOf(0f, 1.6f, 0f)

        // 1. Direct detail pigment: cinnabar in shade stays red, not brown.
        val redShade = painter.paint(pos, nShade, Pigment.Flat(0xd03824), viewer, brush = Brush(subject = true)).color
        val sr = redShade[0].pow(1f / 2.2f); val sg = redShade[1].pow(1f / 2.2f); val sb = redShade[2].pow(1f / 2.2f)
        assertTrue("cinnabar detail in shade stays red (sRGB=$sr,$sg,$sb)", sr > 0.50f && sr > sg * 2.5f && sr > sb * 2.8f)

        // 2. Dark indigo pigment in shade stays clear blue, never black mud.
        val darkShade = painter.paint(pos, nShade, Pigment.Flat(0x1e2c48), viewer, brush = Brush(subject = true)).color
        val dr = darkShade[0].pow(1f / 2.2f); val dg = darkShade[1].pow(1f / 2.2f); val db = darkShade[2].pow(1f / 2.2f)
        assertTrue("dark indigo in shade stays clear blue (sRGB=$dr,$dg,$db)", db > 0.18f && db > dr * 1.35f)

        // 3. Baked atlas cinnabar sculpture in shade stays cinnabar red when multiplied by Pigment.Light.
        val redDesign = FormDesign(
            "lacquer-gourd", "Unseen cinnabar vessel.", DesignKind.CREATURE, 7f,
            Skin(SkinPattern.NONE, tint = 0xd03824, accent = 0xe8c050, dark = 0f),
            listOf(Ball(P3(0f, 1.2f, 0f), P3(0.55f, 0.55f, 0.55f), false, 0.1f, false)),
            emptyList(),
            WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
        )
        val built = FormEngine.build(redDesign, 7L, PaintLimits.FORM)
        val world = PaintedWorld.of(built, redDesign.skin, 7L)
        val pic = world.skinPicture!!
        val skinBatch = world.batches.first { it.layer == PaintLayer.SCULPTURE && it.texture == PaintTexture.SKIN }
        var shadedR = 0.0; var shadedG = 0.0; var shadedB = 0.0; var shadedN = 0
        var minV = 1f; var maxV = 0f
        for (v in 0 until skinBatch.positions.size / 3) {
            val lumaV = skinBatch.colors[v * 4]
            if (lumaV < minV) minV = lumaV; if (lumaV > maxV) maxV = lumaV
        }
        val shadeCut = minV + (maxV - minV) * 0.35f
        for (v in 0 until skinBatch.positions.size / 3) {
            val lumaV = skinBatch.colors[v * 4]
            if (lumaV > shadeCut) continue // shaded vertices only
            val px = (skinBatch.uvs[v * 2] * (pic.width - 1)).toInt().coerceIn(0, pic.width - 1)
            val py = (skinBatch.uvs[v * 2 + 1] * (pic.height - 1)).toInt().coerceIn(0, pic.height - 1)
            val c = pic.pixels[py * pic.width + px]
            val tr = (((c shr 16) and 255) / 255f).pow(2.2f) * skinBatch.colors[v * 4]
            val tg = (((c shr 8) and 255) / 255f).pow(2.2f) * skinBatch.colors[v * 4 + 1]
            val tb = ((c and 255) / 255f).pow(2.2f) * skinBatch.colors[v * 4 + 2]
            shadedR += tr.pow(1f / 2.2f); shadedG += tg.pow(1f / 2.2f); shadedB += tb.pow(1f / 2.2f); shadedN++
        }
        assertTrue("sampled shaded cinnabar atlas vertices ($shadedN)", shadedN > 20)
        val mr = shadedR / shadedN; val mg = shadedG / shadedN; val mb = shadedB / shadedN
        assertTrue("atlas cinnabar in shade stays red (sRGB=$mr,$mg,$mb)", mr > 0.42 && mr > mg * 2.3 && mr > mb * 2.5)
    }

    @Test
    fun curvedLimbsSmoothLongChainsKeepKneesFirmAndBendInRig() {
        // Long S-curved sea ribbon (6 nodes): must subdivide smoothly with strictly bounded radius.
        val ribbon = floatArrayOf(
            -2.0f, 0.5f, 0f, 0.22f,
            -1.2f, 1.2f, 0.3f, 0.19f,
            -0.4f, 0.4f, -0.3f, 0.16f,
            0.4f, 1.1f, 0.3f, 0.13f,
            1.2f, 0.5f, -0.2f, 0.09f,
            2.0f, 0.9f, 0f, 0.04f,
        )
        val smooth = Curve.resampleLimb(ribbon, PartMove.WAVE, isLeg = false, organic = true)
        assertTrue("long wave limb subdivided (${smooth.size / 4} nodes)", smooth.size / 4 >= 14)
        for (i in 3 until smooth.size step 4) {
            assertTrue("monotone radius in bounds (${smooth[i]})", smooth[i] in 0.039f..0.221f)
        }

        // Short sharply bent leg (3 nodes, 80-deg knee): must stay firm at knee.
        val leg = floatArrayOf(
            0f, 1.2f, 0.25f, 0.18f,
            0.45f, 0.65f, 0.28f, 0.11f,
            0.05f, 0.10f, 0.28f, 0.08f,
        )
        val firm = Curve.resampleLimb(leg, PartMove.STEP, isLeg = true, organic = true)
        assertEquals("short bent leg keeps firm knee node count", 3, firm.size / 4)

        // Verify PartRig binds and bends a curved creature cleanly without stretching edges.
        val dragon = FormDesign(
            "jade-eel", "Unseen curved swimmer.", DesignKind.CREATURE, 7f,
            Skin(SkinPattern.SCALES, 0x2f8864, 0xe0c050, 0f),
            listOf(Limb(ribbon, 0.10f, false, PartMove.WAVE)),
            emptyList(),
            WorldPlan(Mood.NOON, Ground.SAND, Ridge.HILLS, SkyLight.NONE, emptyList(), emptyList(), Setting.UNDERWATER),
        )
        val sc = Sculptor.build(dragon.parts, dragon.skin.tint, PaintLimits.FORM, organic = true)!!
        val rig = PartRig.create(dragon, groundY = 0.1f, frontAngle = BodyFront.angle(dragon))!!
        val bind = rig.bindSmooth(sc.mesh.positions, indices = sc.mesh.indices)
        rig.poseAt(phase = 0.35f, active = true)
        bind.deform(rig.boneDq)
        assertTrue("curved limb rig keeps low bad-edge share (${bind.badEdgeShare()})", bind.badEdgeShare() < 0.02f)
    }

    @Test
    fun generalFormingAddsMittenThumbAndFacialReliefOnUnseenUprightBeing() {
        // Plain upright wooden doll with straight-ended arm limbs and spherical head (no explicit thumb or nose).
        val head = Ball(P3(0f, 2.55f, 0f), P3(0.30f, 0.33f, 0.28f), false, 0.05f, false)
        val rightArm = Limb(floatArrayOf(0.36f, 2.0f, 0f, 0.12f, 0.72f, 2.25f, 0f, 0.095f, 0.90f, 2.65f, 0f, 0.085f), 0.05f, false)
        val leftArm = Limb(floatArrayOf(-0.36f, 2.0f, 0f, 0.12f, -0.68f, 1.65f, 0f, 0.095f, -0.78f, 1.25f, 0f, 0.085f), 0.05f, false)
        val parts = listOf(
            Ball(P3(0f, 1.75f, 0f), P3(0.36f, 0.44f, 0.25f), false, 0.08f, false),
            Limb(floatArrayOf(0f, 2.15f, 0f, 0.10f, 0f, 2.35f, 0f, 0.10f), 0.04f, false),
            head, rightArm, leftArm,
            Limb(floatArrayOf(-0.18f, 1.32f, 0f, 0.14f, -0.20f, 0.70f, 0f, 0.10f, -0.22f, 0.10f, 0f, 0.09f), 0.05f, false, PartMove.STEP),
            Limb(floatArrayOf(0.18f, 1.32f, 0f, 0.14f, 0.20f, 0.70f, 0f, 0.10f, 0.22f, 0.10f, 0f, 0.09f), 0.05f, false, PartMove.STEP),
        )
        val eyes = listOf(
            Eye(P3(-0.11f, 2.58f, 0.26f), 0.05f, P3(0f, 0f, 1f), 0x3a2008, false),
            Eye(P3(0.11f, 2.58f, 0.26f), 0.05f, P3(0f, 0f, 1f), 0x3a2008, false),
        )
        val plain = Sculptor.build(parts, 0xd8a880, PaintLimits.FORM, organic = false)!!
        val formed = Sculptor.build(parts, 0xd8a880, PaintLimits.FORM, organic = true, frontX = 0f, frontZ = 1f, eyes = eyes)!!
        // General mitten hand extends past wrist tip along forearm direction, and nose protrudes at front midline.
        fun handTop(mesh: dev.inkweaver.app.form.FormMesh): Float {
            var hi = -9f
            for (i in mesh.positions.indices step 3) {
                if (mesh.positions[i] > 0.72f) hi = max(hi, mesh.positions[i + 1])
            }
            return hi
        }
        val plainHandTop = handTop(plain.mesh)
        val formedHandTop = handTop(formed.mesh)
        assertTrue("mitten extends past plain wrist tip (plain=$plainHandTop formed=$formedHandTop)", formedHandTop > plainHandTop + 0.04f)
        val noseSdfPlain = plain.field.sample(0f, 2.49f, 0.305f)
        val noseSdfFormed = formed.field.sample(0f, 2.49f, 0.305f)
        assertTrue("sculpted nose protrudes forward of plain sphere (plain=$noseSdfPlain formed=$noseSdfFormed)", noseSdfFormed < noseSdfPlain - 0.01f)
    }

    @Test
    fun thinLoopsAndSpokesHaveEvenThicknessNoKinksAndAnchoredEnds() {
        // Unseen spoked lantern wheel: closed 8-point loop + spoke ending 6 cm short of the rim.
        val rimPts = ArrayList<P3>()
        for (i in 0..8) {
            val a = i * (2.0 * Math.PI / 8.0)
            rimPts += P3(cos(a).toFloat() * 0.8f, 1.0f + sin(a).toFloat() * 0.8f, 0f)
        }
        val rim = Line(rimPts, radius = 0.05f, color = 0x1b1714, mirror = false)
        val spoke = Line(listOf(P3(-0.74f, 1.0f, 0f), P3(0.74f, 1.0f, 0f)), radius = 0.02f, color = 0xb98a35, mirror = false)
        val groups = DetailBuilder.build(listOf(rim, spoke), null, PaintLimits.FORM, isCreature = false)
        val rimMesh = groups.first { it.color == 0x1b1714 }.mesh
        val spokeMesh = groups.first { it.color == 0xb98a35 }.mesh

        // Check rim thickness around all 4 quadrants is uniform (no 72% taper step).
        var q0Max = 0f; var q3Max = 0f
        for (i in rimMesh.positions.indices step 3) {
            val x = rimMesh.positions[i]; val y = rimMesh.positions[i + 1] - 1.0f; val z = abs(rimMesh.positions[i + 2])
            if (x > 0.5f && y > 0.2f) q0Max = max(q0Max, z)
            if (x > 0.5f && y < -0.2f) q3Max = max(q3Max, z)
        }
        assertTrue("closed loop keeps even thickness across start/end (q0=$q0Max q3=$q3Max)", q0Max > 0.04f && min(q0Max, q3Max) / max(q0Max, q3Max) > 0.90f)

        // Check spoke anchored all the way out to the rim (radius 0.80 m) and kept even thickness at both ends.
        assertTrue("spoke anchored into rim (minX=${spokeMesh.bounds.minX} maxX=${spokeMesh.bounds.maxX})", spokeMesh.bounds.minX <= -0.79f && spokeMesh.bounds.maxX >= 0.79f)
        var leftZ = 0f; var rightZ = 0f
        for (i in spokeMesh.positions.indices step 3) {
            val x = spokeMesh.positions[i]; val z = abs(spokeMesh.positions[i + 2])
            if (x < -0.5f) leftZ = max(leftZ, z)
            if (x > 0.5f) rightZ = max(rightZ, z)
        }
        assertTrue("spoke keeps even thickness from end to end (left=$leftZ right=$rightZ)", min(leftZ, rightZ) / max(leftZ, rightZ) > 0.90f)

        // Check arched canopy rib matches webbed fan height midway along the rib.
        val root = P3(0f, 3.0f, 0f)
        val tips = (0 until 8).map { i ->
            val a = i * (2.0 * Math.PI / 8.0)
            P3(cos(a).toFloat() * 1.6f, 2.2f, sin(a).toFloat() * 1.6f)
        }
        val canopy = Fan(root, tips, width = 0.5f, color = 0xd03824, mirror = false, web = 1f)
        val rib = Line(listOf(root, tips[0]), radius = 0.02f, color = 0x1b1714, mirror = false)
        val canopyGroups = DetailBuilder.build(listOf(canopy, rib), null, PaintLimits.FORM, isCreature = false)
        val ribMesh = canopyGroups.first { it.color == 0x1b1714 }.mesh
        // Straight midpoint would be y = 2.60; arched canopy midpoint lifts by ~0.13 * len ~ +0.23 -> y > 2.75.
        var midY = 0f
        for (i in ribMesh.positions.indices step 3) {
            if (ribMesh.positions[i] in 0.7f..0.9f) midY = max(midY, ribMesh.positions[i + 1])
        }
        assertTrue("canopy rib arches flush with webbed fan (midY=$midY)", midY > 2.74f)
    }
}
