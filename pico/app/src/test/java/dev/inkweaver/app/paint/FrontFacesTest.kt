package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.SubjectMaterial
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.form.LocalDesign
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-86 verification and before-beside-after preview renderer (front & 3/4 view, full & 0.7 m).
 * Captures baseline RGB tiles into `/tmp/iw86_before` when that folder exists, and renders after tiles
 * + before-beside-after sheets into `/tmp/iw86_after` and `/tmp/iw86_out` when those exist.
 */
class FrontFacesTest {

    private val renderer = LivingThingsTest()

    private fun line(vararg p: Int): FloatArray {
        val out = ArrayList<Float>()
        for (i in 0 until p.size / 2 - 1) for (k in 0..12) {
            out += p[i * 2] + (p[i * 2 + 2] - p[i * 2]) * k / 12f
            out += p[i * 2 + 1] + (p[i * 2 + 3] - p[i * 2 + 1]) * k / 12f
        }
        if (p.size == 2) { out += p[0].toFloat(); out += p[1].toFloat() }
        return out.toFloatArray()
    }

    private fun ring(cx: Int, cy: Int, rx: Int, ry: Int = rx) = FloatArray(98) {
        val a = (it / 2) / 48f * 2 * PI.toFloat()
        if (it % 2 == 0) cx + rx * cos(a) else cy + ry * sin(a)
    }

    private fun spiral(cx: Int, cy: Int, r0: Float, r1: Float, turns: Float): FloatArray {
        val n = 72
        return FloatArray(n * 2) { i ->
            val t = (i / 2) / (n - 1f)
            val a = t * turns * 2f * PI.toFloat()
            val r = r0 + (r1 - r0) * t
            if (i % 2 == 0) cx + r * cos(a) else cy + r * sin(a)
        }
    }

    /** Six unseen drawings nobody named, including a scribble and a single line (IW-86 point 3). */
    internal fun unseenLocalDrawings(): List<Pair<String, List<FloatArray>>> = listOf(
        "single_line" to listOf(line(140, 290, 420, 200, 740, 280, 900, 220)),
        "scribble" to Random(17).let { r ->
            List(18) { line(*IntArray(10) { if (it % 2 == 0) r.nextInt(160, 840) else r.nextInt(80, 440) }) }
        },
        "spiral_coil" to listOf(spiral(500, 260, 22f, 185f, 2.2f)),
        "lantern_bell" to listOf(
            line(380, 140, 620, 140, 670, 320, 330, 320, 380, 140),
            ring(450, 220, 16), ring(550, 220, 16),
            line(455, 278, 500, 295, 545, 278),
            line(500, 320, 500, 430),
        ),
        "twin_crest" to listOf(
            ring(490, 270, 160, 110),
            line(390, 185, 340, 80, 440, 165),
            line(590, 185, 640, 80, 540, 165),
            ring(445, 250, 14), ring(535, 250, 14),
            line(420, 375, 405, 470), line(560, 375, 575, 470),
        ),
        "hook_arch" to listOf(
            line(220, 390, 310, 170, 520, 120, 710, 200, 780, 380),
            line(310, 170, 500, 250, 710, 200),
        ),
    )

    private fun unseenSideEyedDesign(): FormDesign = FormDesign(
        name = "River Stag",
        story = "unseen side-eyed creature for IW-86",
        kind = DesignKind.CREATURE,
        viewDistance = 6f,
        skin = Skin(SkinPattern.CLOUDS, tint = 0x9c6e44, accent = 0xe8cfa2, dark = 0f),
        parts = listOf(
            Ball(P3(0.3f, 1.3f, 0f), P3(0.75f, 0.45f, 0.42f), cut = false, blend = 0.16f, mirror = false),
            Limb(floatArrayOf(-0.25f, 1.45f, 0f, 0.28f, -0.65f, 1.95f, 0f, 0.22f, -0.95f, 2.25f, 0f, 0.24f), 0.14f, false),
            Ball(P3(-1.12f, 2.28f, 0f), P3(0.36f, 0.30f, 0.28f), cut = false, blend = 0.12f, mirror = false),
            Limb(floatArrayOf(-1.32f, 2.20f, 0f, 0.16f, -1.68f, 2.12f, 0f, 0.10f), 0.08f, false),
            Limb(floatArrayOf(-0.2f, 1.05f, 0.24f, 0.14f, -0.22f, 0.55f, 0.24f, 0.09f, -0.22f, 0.08f, 0.24f, 0.07f), 0.10f, true),
            Limb(floatArrayOf(0.8f, 1.05f, 0.24f, 0.15f, 0.84f, 0.55f, 0.24f, 0.09f, 0.82f, 0.08f, 0.24f, 0.07f), 0.10f, true),
        ),
        details = listOf(
            Eye(P3(-1.20f, 2.34f, 0.25f), 0.065f, P3(-0.45f, 0.05f, 0.88f), 0x3b2210, true),
        ),
        world = WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
        life = LifePlan(material = SubjectMaterial.SOFT, stature = 1.6f),
    )

    private fun unseenMaterialDesign(name: String, mat: SubjectMaterial, tint: Int, accent: Int): FormDesign = FormDesign(
        name = name,
        story = "unseen material test",
        kind = DesignKind.OBJECT,
        viewDistance = 5f,
        skin = Skin(SkinPattern.NONE, tint = tint, accent = accent, dark = 0f),
        parts = listOf(
            Ball(P3(0f, 1.1f, 0f), P3(0.62f, 0.56f, 0.58f), cut = false, blend = 0.08f, mirror = false),
            Ball(P3(0f, 1.66f, 0f), P3(0.32f, 0.16f, 0.30f), cut = false, blend = 0.05f, mirror = false),
        ),
        details = emptyList(),
        world = WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
        life = LifePlan(material = mat, stature = 1.0f),
    )

    private fun closeFocusOf(d: FormDesign, batches: List<PaintedBatch>, frontAngle: Float): FloatArray {
        renderer.headCenterOf(d)?.let { return it }
        val fx = cos(frontAngle); val fz = sin(frontAngle)
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        var maxFwd = -Float.MAX_VALUE
        for (b in batches) {
            val p = b.positions
            for (i in p.indices step 3) {
                val x = p[i]; val y = p[i + 1]; val z = p[i + 2]
                if (x < minX) minX = x; if (x > maxX) maxX = x
                if (y < minY) minY = y; if (y > maxY) maxY = y
                if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
                val fwd = x * fx + z * fz
                if (fwd > maxFwd) maxFwd = fwd
            }
        }
        val cx = (minX + maxX) * 0.5f; val cy = (minY + maxY) * 0.5f; val cz = (minZ + maxZ) * 0.5f
        val centerFwd = cx * fx + cz * fz
        val shift = (maxFwd - centerFwd).coerceAtLeast(0f) * 0.72f
        return floatArrayOf(cx + fx * shift, cy, cz + fz * shift)
    }

    private fun snapFourViews(
        d: FormDesign,
        tile: Int,
        frontOverride: Float? = null,
    ): List<ByteArray> {
        val built = FormEngine.build(d, 7L, PaintLimits.FORM)
        val world = PaintedWorld.of(built, d.skin, 7L)
        val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
        val skinTex = world.skinPicture?.let { renderer.skinTexLinear(it) }
        val fa = frontOverride ?: BodyFront.angle(d)
        val sc = renderer.worldScaleOf(d, batches)
        val focus = closeFocusOf(d, batches, fa)
        val fullFront = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 0f, 6f, null, null, tile, tile)
        val full34 = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 30f, 10f, null, null, tile, tile)
        val closeFront = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 0f, 4f, 0.7f, focus, tile, tile)
        val close34 = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 26f, 6f, 0.7f, focus, tile, tile)
        return listOf(fullFront, full34, closeFront, close34)
    }

    @Test
    fun renderBeforeOrAfterSheets() {
        val iw90After = File("/tmp/iw90_after").takeIf { it.isDirectory }
        val iw90Out = File("/tmp/iw90_out").takeIf { it.isDirectory }
        val beforeDir = if (iw90After != null) {
            File("/tmp/iw86_after").takeIf { it.isDirectory } ?: File("/tmp/iw86_before").takeIf { it.isDirectory }
        } else {
            File("/tmp/iw86_before").takeIf { it.isDirectory }
        }
        val afterDir = iw90After ?: File("/tmp/iw86_after").takeIf { it.isDirectory }
        val outDir = iw90Out ?: File("/tmp/iw86_out").takeIf { it.isDirectory }
        if (beforeDir == null && afterDir == null) return
        if (afterDir == null && File(beforeDir!!, "base_faces.png").isFile) return

        val tile = 220
        val isAfter = afterDir != null
        val modeDir = afterDir ?: beforeDir!!

        val faceDesigns = listOf(
            "bird" to renderer.loadDesign("src/test/resources/ai/answer-bird.json"),
            "fish" to renderer.loadDesign("src/test/resources/ai/answer-fish.json"),
            "dog" to renderer.loadDesign("src/test/resources/anything/a03.json"),
            "elephant" to renderer.loadDesign("src/test/resources/anything/a04.json"),
            "stag_unseen" to unseenSideEyedDesign(),
        )
        val coatDesigns = listOf(
            "kettle" to renderer.loadDesign("src/test/resources/anything/a06.json"),
            "teapot" to renderer.loadDesign("src/test/resources/motion/teapot.json"),
            "bicycle" to renderer.loadDesign("src/test/resources/anything/a08.json"),
            "jellyfish" to renderer.loadDesign("src/test/resources/anything/a05.json"),
            "kite" to renderer.loadDesign("src/test/resources/anything/a12.json"),
            "stone_unseen" to unseenMaterialDesign("Stone Vessel", SubjectMaterial.STONE, 0x7d847e, 0xd8d2c2),
        )
        val localDesigns = unseenLocalDrawings().map { (name, strokes) ->
            val made = LocalDesign.of(strokes, name.hashCode().toLong() and 0xffffff)
            assertNotNull("local $name", made)
            "local_$name" to made!!.design
        }
        val shapeDesigns = listOf(
            "cat" to renderer.loadDesign("src/test/resources/ai/answer-cat.json"),
            "octopus" to renderer.loadDesign("src/test/resources/anything/a01.json"),
            "person" to renderer.loadDesign("src/test/resources/anything/a09.json"),
        )

        val all = faceDesigns + coatDesigns + localDesigns + shapeDesigns
        for ((name, d) in all) {
            val views = snapFourViews(d, tile)
            val tags = listOf("ff", "f34", "cf", "c34")
            for (k in views.indices) {
                File(modeDir, "${name}_${tags[k]}.rgb").writeBytes(views[k])
                assertTrue(views[k].size == tile * tile * 3)
            }
        }

        if (!isAfter && beforeDir != null) {
            // Quick baseline inspection sheet of key subjects (front full, 3/4 full, front 0.7m, 3/4 0.7m).
            fun writeBaseline(fileName: String, names: List<String>) {
                val rows = names.map { n ->
                    listOf("ff", "f34", "cf", "c34").map { t -> File(beforeDir, "${n}_$t.rgb").readBytes() }
                }
                renderer.stitchGrid(rows, tile, tile, File(beforeDir, fileName))
            }
            writeBaseline("base_faces.png", faceDesigns.map { it.first })
            writeBaseline("base_coats.png", coatDesigns.map { it.first })
            writeBaseline("base_local.png", localDesigns.map { it.first })
            writeBaseline("base_shape.png", shapeDesigns.map { it.first })
        }

        if (isAfter && beforeDir != null && outDir != null) {
            // Before beside After: each row has [Before Front Full, After Front Full, Before 3/4 Full, After 3/4 Full,
            //                                     Before Front 0.7m, After Front 0.7m, Before 3/4 0.7m, After 3/4 0.7m]
            // Split cleanly into 4 columns per sheet (Full vs 0.7m, or combined 4-column pairs) for crisp readability.
            fun writePairSheet(fileName: String, names: List<String>) {
                val rows = names.map { n ->
                    listOf(
                        File(beforeDir, "${n}_ff.rgb").readBytes(),
                        File(afterDir, "${n}_ff.rgb").readBytes(),
                        File(beforeDir, "${n}_f34.rgb").readBytes(),
                        File(afterDir, "${n}_f34.rgb").readBytes(),
                        File(beforeDir, "${n}_cf.rgb").readBytes(),
                        File(afterDir, "${n}_cf.rgb").readBytes(),
                        File(beforeDir, "${n}_c34.rgb").readBytes(),
                        File(afterDir, "${n}_c34.rgb").readBytes(),
                    )
                }
                renderer.stitchGrid(rows, tile, tile, File(outDir, fileName))
            }
            writePairSheet("01_front_faces.png", faceDesigns.map { it.first })
            writePairSheet("02_material_coats.png", coatDesigns.map { it.first })
            writePairSheet("03_local_standin.png", localDesigns.map { it.first })
            writePairSheet("04_shape_joints.png", shapeDesigns.map { it.first })
        }
    }

    @Test
    fun frontFacesHaveReadablePlanesAndForwardTurnedEyes() {
        // Test bird, fish, elephant, and unseen side-eyed River Stag (IW-86 point 1).
        val targets = listOf(
            "bird" to renderer.loadDesign("src/test/resources/ai/answer-bird.json"),
            "fish" to renderer.loadDesign("src/test/resources/ai/answer-fish.json"),
            "elephant" to renderer.loadDesign("src/test/resources/anything/a04.json"),
            "stag_unseen" to unseenSideEyedDesign(),
        )
        for ((name, d) in targets) {
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            val fa = BodyFront.angle(d)
            val fx = cos(fa); val fz = sin(fa)
            val eyeGroup = built.details.firstOrNull { it.eyes }
            assertNotNull("$name has eyes", eyeGroup)
            assertTrue("$name has 2 eye parts", eyeGroup!!.eyeParts.size == 2)
            // Every side-set eye turns appreciably forward toward body front (`fwdDot >= 0.72`).
            for (ep in eyeGroup.eyeParts) {
                val fwdDot = ep.look.x * fx + ep.look.z * fz
                assertTrue("$name eye looks forward enough from front (fwdDot=$fwdDot)", fwdDot >= 0.72f)
            }
            // Front face between the eyes shows real tonal variation (brow-to-muzzle planes, not a flat empty ball).
            val world = PaintedWorld.of(built, d.skin, 7L)
            val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
            val skinTex = world.skinPicture?.let { renderer.skinTexLinear(it) }
            val sc = renderer.worldScaleOf(d, batches)
            val head = renderer.headCenterOf(d)
            val img = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 0f, 4f, 0.7f, head, 120, 120)
            // Measure luminance variance in central face patch (rows 30..90, cols 35..85).
            var sum = 0.0; var sum2 = 0.0; var n = 0
            for (y in 30 until 90) for (x in 35 until 85) {
                val o = (y * 120 + x) * 3
                val lum = ((img[o].toInt() and 0xFF) * 0.299 + (img[o + 1].toInt() and 0xFF) * 0.587 + (img[o + 2].toInt() and 0xFF) * 0.114) / 255.0
                sum += lum; sum2 += lum * lum; n++
            }
            val mean = sum / n
            val std = kotlin.math.sqrt((sum2 / n - mean * mean).coerceAtLeast(0.0))
            assertTrue("$name front 0.7m face has subtle stroke-aligned tonal structure (std=$std)", std > 0.015)
        }
        // Verify bird's beak is NOT severed into a detached piece by the beak cut.
        val bird = renderer.loadDesign("src/test/resources/ai/answer-bird.json")
        val birdMesh = FormEngine.build(bird, 7L, PaintLimits.FORM).sculpture!!.mesh
        val vc = birdMesh.positions.size / 3
        val parent = IntArray(vc) { it }
        fun find(x0: Int): Int { var x = x0; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x }
        for (t in birdMesh.indices.indices step 3) {
            val a = find(birdMesh.indices[t]); val b = find(birdMesh.indices[t + 1]); val c = find(birdMesh.indices[t + 2])
            if (a != b) parent[b] = a; if (a != c) parent[c] = a
        }
        val comps = (0 until vc).map { find(it) }.toSet().size
        assertTrue("bird sculpture stays 1 connected mesh (no detached beak tip), got $comps", comps == 1)
    }

    @Test
    fun materialCoatsMatchMaterialAndGateScales() {
        // 1. Teapot / kettle (`SHELL` without `SCALES` pattern) gets GLAZE, never SCALES (IW-86 point 2).
        val kettle = renderer.loadDesign("src/test/resources/anything/a06.json")
        assertTrue("kettle uses GLAZE not SCALES, got ${SkinPainter.primaryCoatName(kettle)}", SkinPainter.primaryCoatName(kettle) == "GLAZE")
        // 2. Scales belong ONLY where the design explicitly asks for `SkinPattern.SCALES`.
        val fish = renderer.loadDesign("src/test/resources/ai/answer-fish.json")
        assertTrue("fish with SCALES pattern gets SCALES", SkinPainter.primaryCoatName(fish) == "SCALES")
        val snake = renderer.loadDesign("src/test/resources/anything/a02.json")
        assertTrue("snake with SCALES pattern gets SCALES", SkinPainter.primaryCoatName(snake) == "SCALES")
        // 3. Glazed, metal, glass, stone, and paper each resolve to their own coat and produce distinct surface brushwork.
        val cases = listOf(
            "GLAZE" to unseenMaterialDesign("Glazed Vase", SubjectMaterial.SHELL, 0x3b8678, 0xf0e4c8),
            "METAL" to unseenMaterialDesign("Bronze Bell", SubjectMaterial.METAL, 0xb88b3a, 0xf2df9e),
            "GLASS" to unseenMaterialDesign("Glass Drop", SubjectMaterial.WATER, 0x6ba6c8, 0xe8f6ff),
            "STONE" to unseenMaterialDesign("Stone Vessel", SubjectMaterial.STONE, 0x7d847e, 0xd8d2c2),
            "PAPER" to unseenMaterialDesign("Paper Lantern", SubjectMaterial.PAPER, 0x3a6494, 0xf2e4c4),
        )
        fun atlasDetailMetric(d: FormDesign): Double {
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            val world = PaintedWorld.of(built, d.skin, 7L)
            val pic = world.skinPicture!!
            var sum = 0.0; var n = 0
            fun lum(c: Int) = (((c shr 16) and 0xFF) * 0.299 + ((c shr 8) and 0xFF) * 0.587 + (c and 0xFF) * 0.114) / 255.0
            for (y in 2 until pic.height - 2 step 2) for (x in 2 until pic.width - 2 step 2) {
                val c = lum(pic.pixels[y * pic.width + x])
                val dx = kotlin.math.abs(lum(pic.pixels[y * pic.width + x + 1]) - c)
                val dy = kotlin.math.abs(lum(pic.pixels[(y + 1) * pic.width + x]) - c)
                if (dx + dy > 0.001 && dx < 0.3 && dy < 0.3) { sum += dx + dy; n++ }
            }
            return sum / kotlin.math.max(1, n)
        }
        for ((expectedCoat, d) in cases) {
            assertTrue("${d.name} resolves to $expectedCoat", SkinPainter.primaryCoatName(d) == expectedCoat)
            val grad = atlasDetailMetric(d)
            assertTrue("${d.name} ($expectedCoat) has visible tactile coat strokes (grad=$grad)", grad > 0.005)
        }
    }

    @Test
    fun standInBeingHasFullSkinCoatEyesAndLightAcrossSixUnseenDrawings() {
        val unseen = unseenLocalDrawings()
        assertTrue("at least six unseen drawings", unseen.size >= 6)
        assertTrue("includes a single line", unseen.any { it.first == "single_line" })
        assertTrue("includes a scribble", unseen.any { it.first == "scribble" })

        for ((name, strokes) in unseen) {
            val made = LocalDesign.of(strokes, name.hashCode().toLong() and 0xffffff)
            assertNotNull("stand-in $name built", made)
            val d = made!!.design
            // No tube lines; the person's own lines are carried for atlas painting (IW-90).
            assertTrue("$name has no wire tubes", d.details.none { it is dev.inkweaver.app.form.Line })
            assertTrue("$name preserves person's drawn lines for atlas painting", d.drawnLines.isNotEmpty())
            // No spurious scales forced on plain strokes.
            assertTrue("$name does not force scales coat", SkinPainter.primaryCoatName(d) != "SCALES")
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            val world = PaintedWorld.of(built, d.skin, 7L)
            val pic = world.skinPicture
            assertNotNull("$name builds full SkinPicture atlas", pic)
            // Verify painted light & coat variation in the atlas, and that person's lines darken the atlas along the strokes.
            var sum = 0.0; var sum2 = 0.0; var n = 0
            fun lum(c: Int) = (((c shr 16) and 0xFF) * 0.299 + ((c shr 8) and 0xFF) * 0.587 + (c and 0xFF) * 0.114) / 255.0
            for (y in 4 until pic!!.height - 4 step 4) for (x in 4 until pic.width - 4 step 4) {
                val l = lum(pic.pixels[y * pic.width + x])
                sum += l; sum2 += l * l; n++
            }
            val mean = sum / n
            val std = kotlin.math.sqrt((sum2 / n - mean * mean).coerceAtLeast(0.0))
            assertTrue("$name has luminous painted skin (mean=$mean)", mean > 0.22)
            assertTrue("$name has painted light and coat variation (std=$std)", std > 0.025)
            // Compare with a line-free copy to verify the person's own strokes actually paint darker brush lines into the atlas.
            val plainD = FormDesign(
                d.name, d.story, d.kind, d.viewDistance, d.skin, d.parts, d.details, d.world,
                d.nature, d.life, d.declaredLegs, d.others, d.atX, d.atZ, drawnLines = emptyList(),
            )
            val plainPic = PaintedWorld.of(FormEngine.build(plainD, 7L, PaintLimits.FORM), plainD.skin, 7L).skinPicture!!
            var darkerPx = 0; var totalPx = 0
            for (y in 4 until pic.height - 4 step 4) for (x in 4 until pic.width - 4 step 4) {
                totalPx++
                if (lum(plainPic.pixels[y * pic.width + x]) - lum(pic.pixels[y * pic.width + x]) > 0.04) darkerPx++
            }
            assertTrue("$name atlas visibly paints person's lines ($darkerPx/$totalPx darkened texels)", darkerPx > totalPx / 50)
            // Close-up render is clear & brightly lit (never blacked out by wire tubes, especially scribble!).
            val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
            val skinTex = renderer.skinTexLinear(pic)
            val fa = BodyFront.angle(d)
            val sc = renderer.worldScaleOf(d, batches)
            val img = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 0f, 6f, 0.7f, closeFocusOf(d, batches, fa), 96, 96)
            var rLum = 0.0
            for (i in img.indices step 3) {
                rLum += ((img[i].toInt() and 0xFF) * 0.299 + (img[i + 1].toInt() and 0xFF) * 0.587 + (img[i + 2].toInt() and 0xFF) * 0.114) / 255.0
            }
            val meanClose = rLum / (96 * 96)
            assertTrue("$name close-up is not blacked out (meanClose=$meanClose)", meanClose > 0.28)
        }
        // Drawings with eyes get living 2-eye rigs (both front-facing and side-view single-eye mirrored).
        val lantern = LocalDesign.of(unseen.first { it.first == "lantern_bell" }.second, 3L)!!.design
        assertTrue("lantern_bell builds 2 eye parts", FormEngine.build(lantern, 7L, PaintLimits.FORM).details.first { it.eyes }.eyeParts.size == 2)
        val sideView = LocalDesign.of(LocalDesignTest().drawings.first { it.first == "beast" }.second, 3L)!!.design
        assertTrue("side-view single eye mirrors into 2 eye parts", FormEngine.build(sideView, 7L, PaintLimits.FORM).details.first { it.eyes }.eyeParts.size == 2)

        // Person's own stroke colours pass straight through into skin tint (dominant) and accent (secondary).
        val twin = unseen.first { it.first == "twin_crest" }.second
        val userColors = IntArray(twin.size) { if (it < 3) 0x3b8c6e else 0xd46a40 }
        val colored = LocalDesign.of(twin, 5L, colors = userColors)!!.design
        assertTrue("user stroke colour sets skin tint", colored.skin.tint == 0x3b8c6e)
        assertTrue("second user stroke colour sets skin accent", colored.skin.accent == 0xd46a40)
    }

    @Test
    fun softJointsAndContinuousBackLineStayWithinBudget() {
        val subjects = listOf(
            "cat" to renderer.loadDesign("src/test/resources/ai/answer-cat.json"),
            "octopus" to renderer.loadDesign("src/test/resources/anything/a01.json"),
            "person" to renderer.loadDesign("src/test/resources/anything/a09.json"),
            "dog" to renderer.loadDesign("src/test/resources/anything/a03.json"),
            "elephant" to renderer.loadDesign("src/test/resources/anything/a04.json"),
            "stag_unseen" to unseenSideEyedDesign(),
        )
        for ((name, d) in subjects) {
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            val mesh = built.sculpture!!.mesh
            val tris = mesh.indices.size / 3
            assertTrue("$name stays within triangle budget ($tris <= ${PaintLimits.FORM.sculptureTriangles})", tris <= PaintLimits.FORM.sculptureTriangles)
            assertTrue("$name has non-empty sculpted mesh", tris > 200)
            // Single connected body (no severed joints or floating parts).
            val vc = mesh.positions.size / 3
            val parent = IntArray(vc) { it }
            fun find(x0: Int): Int { var x = x0; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x }
            for (t in mesh.indices.indices step 3) {
                val a = find(mesh.indices[t]); val b = find(mesh.indices[t + 1]); val c = find(mesh.indices[t + 2])
                if (a != b) parent[b] = a; if (a != c) parent[c] = a
            }
            val comps = (0 until vc).map { find(it) }.toSet().size
            assertTrue("$name forms 1 connected body, got $comps", comps == 1)
        }
        // Verify octopus arm root fillet is smooth and soft near the body while tips stay separate (in raw sculpt space).
        val octo = renderer.loadDesign("src/test/resources/anything/a01.json")
        val octoSculpt = dev.inkweaver.app.form.Sculptor.build(
            octo.parts, 0, PaintLimits.FORM, organic = true,
            frontX = cos(BodyFront.angle(octo)), frontZ = sin(BodyFront.angle(octo)),
            eyes = octo.details.filterIsInstance<Eye>(),
            lifeTemper = octo.effectiveLife().effectiveTemper(),
            details = octo.details,
        )!!
        val field = octoSculpt.field
        // Read the actual lower-head ball and first arm root (after Settings.enforce lift) and sample their midpoint.
        val headBall = octo.parts.filterIsInstance<Ball>().filter { !it.cut }[1]
        val armLimb = octo.parts.filterIsInstance<Limb>().first()
        val mx = (headBall.center.x + armLimb.nodes[0]) * 0.5f
        val my = (headBall.center.y + armLimb.nodes[1]) * 0.5f
        val mz = (headBall.center.z + armLimb.nodes[2]) * 0.5f
        val rootSample = field.sample(mx, my, mz)
        assertTrue("octopus arm root junction fills smoothly (sdf=$rootSample)", rootSample < -0.04f)
        // Midpoint in air between two front arm tips stays clearly outside the surface (tips not webbed).
        val tipY = armLimb.nodes[armLimb.nodes.size - 3]
        val betweenTips = field.sample(0f, tipY, armLimb.nodes[armLimb.nodes.size - 2])
        assertTrue("octopus arm tips stay separate (sdf=$betweenTips)", betweenTips > 0.05f)
    }

    /** Exact 3D Möller-Trumbore ray-triangle hit test (t > 1e-4f). */
    private fun rayHitsMesh(
        ox: Float, oy: Float, oz: Float,
        dx: Float, dy: Float, dz: Float,
        pos: FloatArray, idx: IntArray,
        triSubset: IntArray,
        maxT: Float = 4f,
    ): Boolean {
        for (ti in triSubset) {
            val i0 = idx[ti * 3] * 3; val i1 = idx[ti * 3 + 1] * 3; val i2 = idx[ti * 3 + 2] * 3
            val v0x = pos[i0]; val v0y = pos[i0 + 1]; val v0z = pos[i0 + 2]
            val e1x = pos[i1] - v0x; val e1y = pos[i1 + 1] - v0y; val e1z = pos[i1 + 2] - v0z
            val e2x = pos[i2] - v0x; val e2y = pos[i2 + 1] - v0y; val e2z = pos[i2 + 2] - v0z
            val px = dy * e2z - dz * e2y
            val py = dz * e2x - dx * e2z
            val pz = dx * e2y - dy * e2x
            val det = e1x * px + e1y * py + e1z * pz
            if (kotlin.math.abs(det) < 1e-7f) continue
            val invDet = 1f / det
            val tx = ox - v0x; val ty = oy - v0y; val tz = oz - v0z
            val u = (tx * px + ty * py + tz * pz) * invDet
            if (u < 0f || u > 1f) continue
            val qx = ty * e1z - tz * e1y
            val qy = tz * e1x - tx * e1z
            val qz = tx * e1y - ty * e1x
            val v = (dx * qx + dy * qy + dz * qz) * invDet
            if (v < 0f || u + v > 1f) continue
            val t = (e2x * qx + e2y * qy + e2z * qz) * invDet
            if (t > 1e-4f && t < maxT) return true
        }
        return false
    }

    /** Measures `(visibleShare, skinCoveredShare)` of every eye in [d] against the actual 3D sculpture & eyelid meshes (IW-90). */
    internal fun measureIrisVisibility(d: FormDesign): List<Pair<Float, Float>> {
        val built = FormEngine.build(d, 7L, PaintLimits.FORM)
        val scMesh = built.sculpture?.mesh ?: return emptyList()
        val scField = built.sculpture.field
        val eyeGroup = built.details.firstOrNull { it.eyes } ?: return emptyList()
        if (eyeGroup.eyeParts.isEmpty()) return emptyList()
        val fa = BodyFront.angle(d)
        val fx = cos(fa); val fz = sin(fa)
        // Collect original un-turned look directions matching emitted EyeParts order.
        val origLooks = ArrayList<P3>()
        for (det in d.details) if (det is Eye) {
            val l = kotlin.math.sqrt(det.look.x * det.look.x + det.look.y * det.look.y + det.look.z * det.look.z).coerceAtLeast(1e-5f)
            val ux = det.look.x / l; val uy = det.look.y / l; val uz = det.look.z / l
            origLooks += P3(ux, uy, uz)
            if (det.mirror) origLooks += P3(ux, uy, -uz)
        }
        val pairFrontSet = origLooks.size >= 2 &&
            (origLooks[0].x * origLooks[1].x + origLooks[0].y * origLooks[1].y + origLooks[0].z * origLooks[1].z) > 0.45f
        val pairFaceFwd = if (pairFrontSet) {
            val sx = origLooks[0].x + origLooks[1].x; val sz = origLooks[0].z + origLooks[1].z
            val sl = kotlin.math.sqrt(sx * sx + sz * sz)
            if (sl > 1e-4f) P3(sx / sl, 0f, sz / sl) else P3(fx, 0f, fz)
        } else null
        val scPos = scMesh.positions; val scIdx = scMesh.indices
        val eyePos = eyeGroup.mesh.positions; val eyeIdx = eyeGroup.mesh.indices
        val out = ArrayList<Pair<Float, Float>>()
        for ((ei, ep) in eyeGroup.eyeParts.withIndex()) {
            val ol = origLooks.getOrElse(ei) { ep.look }
            val origFwdDot = ol.x * fx + ol.z * fz
            val view = if (pairFaceFwd != null) {
                pairFaceFwd
            } else if (origFwdDot < 0.72f) {
                val c45 = 0.70710678f
                val vAx = fx * c45 - fz * c45; val vAz = fx * c45 + fz * c45
                val vBx = fx * c45 + fz * c45; val vBz = -fx * c45 + fz * c45
                if (vAx * ol.x + vAz * ol.z >= vBx * ol.x + vBz * ol.z) P3(vAx, 0f, vAz) else P3(vBx, 0f, vBz)
            } else {
                P3(fx, 0f, fz)
            }
            // Pre-filter sculpture triangles near the eye ray corridor for fast exact ray tests.
            val pad = ep.radius * 2.2f + 0.08f
            val nearSc = ArrayList<Int>()
            for (ti in 0 until scIdx.size / 3) {
                val a = scIdx[ti * 3] * 3; val b = scIdx[ti * 3 + 1] * 3; val c = scIdx[ti * 3 + 2] * 3
                val tMinY = minOf(scPos[a + 1], scPos[b + 1], scPos[c + 1])
                val tMaxY = maxOf(scPos[a + 1], scPos[b + 1], scPos[c + 1])
                if (tMaxY < ep.center.y - pad || tMinY > ep.center.y + pad) continue
                val tMinX = minOf(scPos[a], scPos[b], scPos[c])
                val tMaxX = maxOf(scPos[a], scPos[b], scPos[c])
                val tMinZ = minOf(scPos[a + 2], scPos[b + 2], scPos[c + 2])
                val tMaxZ = maxOf(scPos[a + 2], scPos[b + 2], scPos[c + 2])
                val cx = (tMinX + tMaxX) * 0.5f - ep.center.x
                val cz = (tMinZ + tMaxZ) * 0.5f - ep.center.z
                val along = cx * view.x + cz * view.z
                val perp = kotlin.math.abs(cx * (-view.z) + cz * view.x)
                val triRad = kotlin.math.hypot(tMaxX - tMinX, tMaxZ - tMinZ) * 0.6f
                if (along + triRad >= -pad && perp - triRad <= pad) nearSc += ti
            }
            val scTris = nearSc.toIntArray()
            val lidTris = ArrayList<Int>()
            for (ti in 0 until eyeIdx.size / 3) {
                val v0 = eyeIdx[ti * 3]; val v1 = eyeIdx[ti * 3 + 1]; val v2 = eyeIdx[ti * 3 + 2]
                if (v0 in ep.upperLidRange || v0 in ep.lowerLidRange ||
                    v1 in ep.upperLidRange || v1 in ep.lowerLidRange ||
                    v2 in ep.upperLidRange || v2 in ep.lowerLidRange
                ) lidTris += ti
            }
            val lidArr = lidTris.toIntArray()
            var total = 0; var visible = 0; var skinHit = 0
            for (gi in -5..5) for (gj in -5..5) {
                val lx = gi * 0.125f; val ly = gj * 0.125f
                val l2 = lx * lx + ly * ly
                if (l2 > 0.65f * 0.65f) continue
                total++
                val cosA = kotlin.math.sqrt(1f - l2)
                val nx = ep.look.x * cosA + ep.right.x * lx + ep.up.x * ly
                val ny = ep.look.y * cosA + ep.right.y * lx + ep.up.y * ly
                val nz = ep.look.z * cosA + ep.right.z * lx + ep.up.z * ly
                val px = ep.center.x + nx * ep.radius
                val py = ep.center.y + ny * ep.radius
                val pz = ep.center.z + nz * ep.radius
                val ox = px + nx * 0.0015f; val oy = py + ny * 0.0015f; val oz = pz + nz * 0.0015f
                val inSkin = scField.sample(px, py, pz) <= -0.002f
                val hitSkin = inSkin || rayHitsMesh(ox, oy, oz, view.x, view.y, view.z, scPos, scIdx, scTris)
                if (hitSkin) {
                    skinHit++
                } else {
                    val facing = nx * view.x + ny * view.y + nz * view.z > 0.03f
                    val hitLid = rayHitsMesh(ox, oy, oz, view.x, view.y, view.z, eyePos, eyeIdx, lidArr, maxT = ep.radius * 2.5f)
                    if (facing && !hitLid) visible++
                }
            }
            out += (visible.toFloat() / total) to (skinHit.toFloat() / total)
        }
        return out
    }

    /** Forty procedurally varied made-up heads (round, narrow, wide, snouted, flat, boxy, asymmetric, all tempers, IW-90). */
    private fun fortyMadeUpHeads(): List<Pair<String, FormDesign>> {
        val rng = Random(9040)
        val tempers = dev.inkweaver.app.form.Temper.entries
        val out = ArrayList<Pair<String, FormDesign>>(40)
        for (i in 0 until 40) {
            val sideEyed = i % 2 == 1
            val hasSnout = i % 3 == 0
            val asymmetric = i in 24..31
            val flatOrBox = i in 32..39
            val rx = 0.28f + rng.nextFloat() * 0.34f
            val ry = 0.26f + rng.nextFloat() * 0.32f
            val rz = if (flatOrBox && i % 2 == 0) rx * 0.36f else 0.26f + rng.nextFloat() * 0.32f
            val hy = 1.6f + rng.nextFloat() * 0.8f
            val parts = ArrayList<dev.inkweaver.app.form.Part>()
            // Torso below/behind the head so head-to-body ratios span the full range.
            parts += Ball(P3(0f, hy - ry - 0.55f, if (sideEyed) 0f else -0.05f), P3(0.45f, 0.55f, 0.38f), false, 0.14f, false)
            if (flatOrBox && i % 2 == 1) {
                parts += dev.inkweaver.app.form.Box(P3(0f, hy, 0f), P3(rx, ry, rz), 0.08f, 0f, 0.10f, false)
            } else {
                parts += Ball(P3(0f, hy, 0f), P3(rx, ry, rz), false, 0.12f, false)
            }
            if (asymmetric) {
                // Asymmetric neighbouring cheek/disc on one side (like hand-drawn multi-disc heads).
                parts += Ball(P3(rx * 0.42f, hy - ry * 0.05f, rz * 0.18f), P3(rx * 0.62f, ry * 0.65f, rz * 0.72f), false, 0.16f, false)
            }
            if (hasSnout) {
                if (sideEyed) {
                    parts += Limb(floatArrayOf(-rx * 0.7f, hy - ry * 0.18f, 0f, ry * 0.38f, -rx * 1.45f, hy - ry * 0.28f, 0f, ry * 0.20f), 0.10f, false)
                } else {
                    parts += Ball(P3(0f, hy - ry * 0.22f, rz * 0.88f), P3(rx * 0.38f, ry * 0.30f, rz * 0.42f), false, 0.10f, false)
                }
            }
            val eyeR = (minOf(rx, ry, rz) * (0.17f + rng.nextFloat() * 0.12f)).coerceIn(0.042f, 0.11f)
            val details = ArrayList<dev.inkweaver.app.form.Detail>()
            if (sideEyed) {
                val ex = -rx * (0.28f + rng.nextFloat() * 0.32f)
                val ey = hy + ry * (0.05f + rng.nextFloat() * 0.22f)
                val ez = rz * (0.78f + rng.nextFloat() * 0.14f)
                val lx = -(0.22f + rng.nextFloat() * 0.48f)
                details += Eye(P3(ex, ey, ez), eyeR, P3(lx, 0.04f, 0.85f), 0xd89630, true)
            } else {
                val spreadX = rx * (0.28f + rng.nextFloat() * 0.24f)
                val ey = hy + ry * (0.05f + rng.nextFloat() * 0.20f)
                val ez = rz * 0.92f
                val splay = 0.06f + rng.nextFloat() * 0.16f
                details += Eye(P3(-spreadX, ey, ez), eyeR, P3(-splay, 0.02f, 1f), 0x3b8a6b, false)
                details += Eye(P3(spreadX, ey, ez), eyeR, P3(splay, 0.02f, 1f), 0x3b8a6b, false)
            }
            val temper = tempers[i % tempers.size]
            val d = FormDesign(
                name = "Head_$i",
                story = "procedural head $i",
                kind = DesignKind.CREATURE,
                viewDistance = 6f,
                skin = Skin(SkinPattern.CLOUDS, tint = 0x5c7c98, accent = 0xe8d4a6, dark = 0f),
                parts = parts,
                details = details,
                world = WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
                nature = dev.inkweaver.app.form.Nature(temper, dev.inkweaver.app.form.Voice.NONE, dev.inkweaver.app.form.Gait.NONE),
                life = LifePlan(front = !sideEyed, material = SubjectMaterial.SOFT, stature = 1.4f),
            )
            out += "madeup_$i" to d
        }
        return out
    }

    @Test
    fun everyEyeIrisVisibleAndBalancedAcrossStoredUnseenAndFortyHeads() {
        val cases = ArrayList<Pair<String, FormDesign>>()
        // 1. All stored JSON designs with eyes.
        val resRoot = File("src/test/resources")
        resRoot.walkTopDown().filter { it.isFile && it.extension == "json" }.sortedBy { it.path }.forEach { f ->
            val parsed = dev.inkweaver.app.form.DesignParser.parse(f.readText())
            if (parsed is dev.inkweaver.app.form.DesignResult.Success) {
                val d = parsed.design
                if (d.details.any { it is Eye } && d.parts.any { it !is Ball || !it.cut }) {
                    cases += f.relativeTo(resRoot).path to d
                }
            }
        }
        // 2. Unseen designs (River Stag, lantern_bell, twin_crest, and eyed LocalDesign drawings).
        cases += "unseen_river_stag" to unseenSideEyedDesign()
        for ((name, strokes) in unseenLocalDrawings()) {
            val d = LocalDesign.of(strokes, name.hashCode().toLong() and 0xffffff)!!.design
            if (d.details.any { it is Eye }) cases += "unseen_local_$name" to d
        }
        for ((name, strokes) in LocalDesignTest().drawings) {
            val d = LocalDesign.of(strokes, 3L)!!.design
            if (d.details.any { it is Eye }) cases += "local_$name" to d
        }
        // 3. 40 made-up heads.
        cases += fortyMadeUpHeads()

        val failures = ArrayList<String>()
        var checkedEyes = 0
        for ((name, d) in cases) {
            val res = measureIrisVisibility(d)
            if (res.isEmpty()) continue
            checkedEyes += res.size
            for ((ei, pair) in res.withIndex()) {
                val (vis, skinCov) = pair
                if (vis < 0.70f) failures += "$name eye#$ei vis=${"%.2f".format(vis)} (<0.70) skinCov=${"%.2f".format(skinCov)}"
                if (skinCov > 0.12f) failures += "$name eye#$ei skinCov=${"%.2f".format(skinCov)} (>0.12)"
            }
            if (res.size == 2) {
                val diff = kotlin.math.abs(res[0].first - res[1].first)
                if (diff > 0.10f) failures += "$name pair diff=${"%.2f".format(diff)} (>0.10) L=${"%.2f".format(res[0].first)} R=${"%.2f".format(res[1].first)}"
            }
        }
        assertTrue("checked >= 100 eyes (got $checkedEyes across ${cases.size} designs)", checkedEyes >= 100)
        assertTrue("Iris visibility failures (${failures.size}/${cases.size}):\n${failures.joinToString("\n")}", failures.isEmpty())
    }

    @Test
    fun skullReliefOnlyOnGenuineRoundedHeadsNotFlatOrBoxBodies() {
        fun hasRelief(d: FormDesign): Boolean {
            val fa = BodyFront.angle(d)
            val ctx = dev.inkweaver.app.form.OrganicContext.of(
                d.parts, cos(fa), sin(fa), d.details.filterIsInstance<Eye>(),
                d.effectiveLife().effectiveTemper(), d.details,
            )
            return ctx.faceRelief != null
        }
        // Lantern bell (wide trapezoid slab), kite-flat body, and box-like body must NOT get skull planes or drop nose.
        val lantern = LocalDesign.of(unseenLocalDrawings().first { it.first == "lantern_bell" }.second, 3L)!!.design
        assertTrue("lantern_bell slab gets no skull relief", !hasRelief(lantern))

        val kiteFlat = FormDesign(
            "Kite Creature", "", DesignKind.CREATURE, 6f,
            Skin(SkinPattern.NONE, 0x5588aa, 0xeeddbb, 0f),
            listOf(
                Ball(P3(0f, 1.4f, 0f), P3(0.55f, 0.58f, 0.16f), false, 0.10f, false),
                Limb(floatArrayOf(0f, 0.85f, 0f, 0.08f, 0f, 0.10f, 0f, 0.06f), 0.08f, false),
            ),
            listOf(
                Eye(P3(-0.18f, 1.52f, 0.15f), 0.06f, P3(-0.08f, 0f, 1f), 0xd89030, false),
                Eye(P3(0.18f, 1.52f, 0.15f), 0.06f, P3(0.08f, 0f, 1f), 0xd89030, false),
            ),
            WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
            life = LifePlan(front = true, material = SubjectMaterial.PAPER, stature = 1.4f),
        )
        assertTrue("kite-flat body gets no skull relief", !hasRelief(kiteFlat))

        val boxBody = FormDesign(
            "Box Creature", "", DesignKind.CREATURE, 6f,
            Skin(SkinPattern.NONE, 0x667788, 0xeeddbb, 0f),
            listOf(
                dev.inkweaver.app.form.Box(P3(0f, 1.4f, 0f), P3(0.45f, 0.45f, 0.35f), 0.06f, 0f, 0.08f, false),
                Ball(P3(0f, 1.4f, 0.10f), P3(0.32f, 0.32f, 0.30f), false, 0.08f, false),
                Limb(floatArrayOf(0f, 0.90f, 0f, 0.10f, 0f, 0.10f, 0f, 0.08f), 0.08f, false),
            ),
            listOf(
                Eye(P3(-0.16f, 1.50f, 0.36f), 0.06f, P3(-0.08f, 0f, 1f), 0xd89030, false),
                Eye(P3(0.16f, 1.50f, 0.36f), 0.06f, P3(0.08f, 0f, 1f), 0xd89030, false),
            ),
            WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
            life = LifePlan(front = true, material = SubjectMaterial.STONE, stature = 1.4f),
        )
        assertTrue("box-like body gets no skull relief", !hasRelief(boxBody))

        // Genuine rounded heads (person, bird, fish, elephant, stag) still get skull relief.
        for (path in listOf("src/test/resources/anything/a09.json", "src/test/resources/ai/answer-bird.json", "src/test/resources/ai/answer-fish.json", "src/test/resources/anything/a04.json")) {
            assertTrue("$path rounded head keeps skull relief", hasRelief(renderer.loadDesign(path)))
        }
        assertTrue("River Stag rounded head keeps skull relief", hasRelief(unseenSideEyedDesign()))
    }

    @Test
    fun fishFrontHasMidlineMouthAndSmoothBellyBackBorder() {
        val fish = renderer.loadDesign("src/test/resources/ai/answer-fish.json")
        val built = FormEngine.build(fish, 7L, PaintLimits.FORM)
        val world = PaintedWorld.of(built, fish.skin, 7L)
        val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
        val skinTex = renderer.skinTexLinear(world.skinPicture!!)
        val fa = BodyFront.angle(fish)
        val sc = renderer.worldScaleOf(fish, batches)
        val head = renderer.headCenterOf(fish)!!
        val w = 140
        // Focus on the fish's front face + snout from straight ahead so both mouth and snout-belly border are in view.
        val mouthFocus = floatArrayOf(head[0], head[1] - 0.18f, head[2])
        val img = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 0f, 4f, 1.3f, mouthFocus, w, w)
        fun lum(x: Int, y: Int): Double {
            val o = (y * w + x) * 3
            return ((img[o].toInt() and 0xFF) * 0.299 + (img[o + 1].toInt() and 0xFF) * 0.587 + (img[o + 2].toInt() and 0xFF) * 0.114) / 255.0
        }
        // Central lower front snout must show a crisp dark horizontal mouth line noticeably darker than skin above it.
        var minRowLum = 1.0
        var minRow = -1
        for (y in 55 until 125) {
            var s = 0.0
            for (x in 58 until 82) s += lum(x, y)
            val m = s / 24.0
            if (m < minRowLum) { minRowLum = m; minRow = y }
        }
        var aboveLum = 0.0
        for (y in (minRow - 14).coerceAtLeast(30) until (minRow - 6).coerceAtLeast(31)) {
            for (x in 58 until 82) aboveLum += lum(x, y)
        }
        aboveLum /= (8 * 24).toDouble()
        assertTrue(
            "fish front shows clear midline mouth line (minRow=$minRow lum=${"%.3f".format(minRowLum)} vs above=${"%.3f".format(aboveLum)})",
            aboveLum - minRowLum > 0.06,
        )
        // Smooth belly/back colour transition across the snout above the mouth (no sharp jagged sawtooth spikes).
        val close = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 0f, 4f, 0.7f, head, w, w)
        var maxJump = 0.0
        for (y in 40 until 78) for (x in 44 until 96) {
            val o1 = (y * w + x) * 3; val o2 = (y * w + x + 1) * 3
            val l1 = ((close[o1].toInt() and 0xFF) * 0.299 + (close[o1 + 1].toInt() and 0xFF) * 0.587 + (close[o1 + 2].toInt() and 0xFF) * 0.114) / 255.0
            val l2 = ((close[o2].toInt() and 0xFF) * 0.299 + (close[o2 + 1].toInt() and 0xFF) * 0.587 + (close[o2 + 2].toInt() and 0xFF) * 0.114) / 255.0
            val jump = kotlin.math.abs(l2 - l1)
            if (jump > maxJump) maxJump = jump
        }
        assertTrue("fish snout has no jagged colour cliff (maxJump=${"%.3f".format(maxJump)})", maxJump < 0.08)
    }
}
