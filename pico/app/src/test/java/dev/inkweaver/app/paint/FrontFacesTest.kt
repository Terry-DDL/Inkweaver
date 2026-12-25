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
        val beforeDir = File("/tmp/iw86_before").takeIf { it.isDirectory }
        val afterDir = File("/tmp/iw86_after").takeIf { it.isDirectory }
        val outDir = File("/tmp/iw86_out").takeIf { it.isDirectory }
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
            assertTrue("$name front 0.7m face has readable tonal structure (std=$std)", std > 0.045)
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
            // No spurious scales forced on plain strokes.
            assertTrue("$name does not force scales coat", SkinPainter.primaryCoatName(d) != "SCALES")
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            val world = PaintedWorld.of(built, d.skin, 7L)
            val pic = world.skinPicture
            assertNotNull("$name builds full SkinPicture atlas", pic)
            // Verify painted light & coat variation in the atlas.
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
}
