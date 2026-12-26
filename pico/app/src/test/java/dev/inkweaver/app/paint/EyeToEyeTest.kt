package dev.inkweaver.app.paint

import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.form.strokes
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-77 Eye-to-eye offline preview and lighting verification.
 * Uses exact world lighting/colour-space math matching PICO `UnlitMaterial` (`Painter.linear` + sRGB texture decode).
 */
class EyeToEyeTest {

    private data class EnvSpec(val label: String, val mood: Mood, val ground: Ground, val setting: Setting, val light: SkyLight)

    private fun loadDesign(path: String): FormDesign =
        (DesignParser.parse(File(path).readText()) as DesignResult.Success).design

    private fun withEnv(d: FormDesign, env: EnvSpec): FormDesign = FormDesign(
        name = d.name,
        story = d.story,
        kind = d.kind,
        viewDistance = d.viewDistance,
        skin = d.skin,
        parts = d.parts,
        details = d.details,
        world = WorldPlan(
            mood = env.mood,
            ground = env.ground,
            ridge = if (env.ground == Ground.SAND) Ridge.DUNES else d.world.ridge,
            light = env.light,
            scatter = emptyList(),
            place = emptyList(),
            setting = env.setting,
        ),
        nature = d.nature,
        life = d.life,
    )

    private fun envsFor(name: String): List<EnvSpec> = listOf(
        EnvSpec("grass", Mood.DAWN, Ground.GRASS, Setting.LAND, SkyLight.SUN),
        EnvSpec("sand", Mood.NOON, Ground.SAND, Setting.LAND, SkyLight.SUN),
        if (name == "octopus") EnvSpec("water", Mood.NOON, Ground.SAND, Setting.UNDERWATER, SkyLight.NONE)
        else EnvSpec("water", Mood.DAWN, Ground.WATER, Setting.LAND, SkyLight.SUN),
        if (name == "frog") EnvSpec("night", Mood.NIGHT, Ground.WATER, Setting.WATER, SkyLight.MOON)
        else EnvSpec("night", Mood.NIGHT, Ground.GRASS, Setting.LAND, SkyLight.MOON),
    )

    private fun headCenterOf(d: FormDesign): FloatArray? {
        val eyes = d.details.filterIsInstance<dev.inkweaver.app.form.Eye>()
        if (eyes.isEmpty()) return null
        var x = 0f; var y = 0f; var z = 0f; var n = 0
        for (e in eyes) {
            x += e.center.x; y += e.center.y; z += e.center.z; n++
            if (e.mirror) { x += e.center.x; y += e.center.y; z -= e.center.z; n++ }
        }
        return floatArrayOf(x / n, y / n, z / n)
    }

    @Test
    fun faceAndBodyBrightnessAndPurityHoldAcrossAllMoods() {
        val subjects = listOf(
            "cat" to loadDesign("src/test/resources/ai/answer-cat.json"),
            "elephant" to loadDesign("src/test/resources/anything/a04.json"),
            "octopus" to loadDesign("src/test/resources/anything/a01.json"),
            "person" to loadDesign("src/test/resources/anything/a09.json"),
            "frog" to loadDesign("src/test/resources/anything/a13.json"),
            // Unseen subject not named in the brief: bright warm-ivory & vermilion fox-like creature.
            "unseen" to (DesignParser.parse(
                """{"name":"Cinnabar Fox","story":"Unseen test subject.","kind":"creature",
                "skin":{"pattern":"stripes","tint":"#d96b38","accent":"#f4e8d2","dark":0},
                "parts":[
                  {"k":"limb","b":0.12,"p":[[-0.5,0.8,0,0.28],[0,0.85,0,0.32],[0.55,0.9,0,0.28]]},
                  {"k":"ball","b":0.08,"c":[0.75,1.25,0],"s":[0.26,0.24,0.24]},
                  {"k":"limb","b":0.06,"move":"step","m":1,"p":[[0.38,0.75,0.18,0.10],[0.38,0.10,0.18,0.07]]},
                  {"k":"limb","b":0.06,"move":"step","m":1,"p":[[-0.38,0.75,0.18,0.10],[-0.38,0.10,0.18,0.07]]}
                ],
                "details":[{"k":"eye","m":1,"c":[0.92,1.30,0.12],"r":0.055,"d":[0.9,0,0.4],"color":"#30a070"}],
                "world":{"setting":"land","mood":"dawn","ground":"grass","ridge":"hills","light":"sun","scatter":[],"place":[]}}""".trimIndent(),
            ) as DesignResult.Success).design,
        )

        val allMoods = listOf(
            EnvSpec("dawn_grass", Mood.DAWN, Ground.GRASS, Setting.LAND, SkyLight.SUN),
            EnvSpec("noon_sand", Mood.NOON, Ground.SAND, Setting.LAND, SkyLight.SUN),
            EnvSpec("dusk_grass", Mood.DUSK, Ground.GRASS, Setting.LAND, SkyLight.SUN),
            EnvSpec("water", Mood.DAWN, Ground.WATER, Setting.LAND, SkyLight.SUN),
            EnvSpec("storm", Mood.STORM, Ground.GRASS, Setting.LAND, SkyLight.SUN),
            EnvSpec("snow", Mood.SNOW, Ground.SNOW, Setting.LAND, SkyLight.SUN),
            EnvSpec("night", Mood.NIGHT, Ground.GRASS, Setting.LAND, SkyLight.MOON),
            EnvSpec("underwater", Mood.NOON, Ground.SAND, Setting.UNDERWATER, SkyLight.NONE),
        )

        // 1. Direct Painter shaded-vs-lit ratio >= 70% in sRGB & linear AND pigment purity preserved.
        val viewer = floatArrayOf(0f, 1.6f, 7f)
        val nLit = Painter.LIGHT
        val nShade = floatArrayOf(-nLit[0], -nLit[1], -nLit[2])
        val pos2 = floatArrayOf(0f, 1.6f, 0f, 0f, 1.6f, 0f)
        val norm2 = floatArrayOf(nLit[0], nLit[1], nLit[2], nShade[0], nShade[1], nShade[2])
        for (env in allMoods) {
            val pal = MoodPalette.of(env.mood, env.setting, env.ground)
            val painter = Painter(pal, ground = env.ground)
            val lightPaint = painter.paint(pos2, norm2, Pigment.Light, viewer, brush = Brush(subject = true)).color
            val litSrgb = WorldLight.linearToSrgb((lightPaint[0] + lightPaint[1] + lightPaint[2]) / 3f)
            val shSrgb = WorldLight.linearToSrgb((lightPaint[4] + lightPaint[5] + lightPaint[6]) / 3f)
            val ratioSrgb = shSrgb / litSrgb.coerceAtLeast(1e-4f)
            assertTrue("${env.label}: shaded/lit sRGB ratio >= 0.78 (got $ratioSrgb)", ratioSrgb >= 0.78f)
            // Warm ochre subject detail must keep R > G > B in shade (never muddy brown-green).
            val ochre = painter.paint(pos2, norm2, Pigment.Flat(0xe2a84a), viewer, brush = Brush(subject = true)).color
            val sr = WorldLight.linearToSrgb(ochre[4]); val sg = WorldLight.linearToSrgb(ochre[5]); val sb = WorldLight.linearToSrgb(ochre[6])
            assertTrue("${env.label}: ochre keeps warm purity in shade (R=$sr G=$sg B=$sb)", sr > sg * 1.15f && sg > sb * 1.25f)
        }

        // 2. Ground bounce tint distinguishes green meadow, gold sand, and blue water on underside normals.
        val underPos = floatArrayOf(0f, 0.8f, 0f)
        val underN = floatArrayOf(0f, -0.85f, 0.52f)
        val gGrass = Painter(MoodPalette.DAWN, ground = Ground.GRASS).paint(underPos, underN, Pigment.Light, viewer, brush = Brush(subject = true)).color
        val gSand = Painter(MoodPalette.DESERT_NOON, ground = Ground.SAND).paint(underPos, underN, Pigment.Light, viewer, brush = Brush(subject = true)).color
        val gWater = Painter(MoodPalette.DAWN, ground = Ground.WATER).paint(underPos, underN, Pigment.Light, viewer, brush = Brush(subject = true)).color
        assertTrue("meadow bounce lifts green vs sand", gGrass[1] / gGrass[0] > gSand[1] / gSand[0])
        assertTrue("sand bounce lifts warm red/gold vs water", gSand[0] / gSand[2] > gWater[0] / gWater[2])
        assertTrue("water bounce lifts blue vs grass", gWater[2] / gWater[0] > gGrass[2] / gGrass[0])

        // 3. Compare face vs body brightness across subjects and moods, including night readability.
        for ((name, base) in subjects) {
            val head = headCenterOf(base) ?: continue
            var dawnBody = 0f; var nightBody = 0f; var nightFace = 0f
            for (env in listOf(allMoods[0], allMoods[1], allMoods[3], allMoods[6])) {
                val d = withEnv(base, env)
                val built = FormEngine.build(d, 7L, PaintLimits.FORM)
                val world = PaintedWorld.of(built, d.skin, 7L)
                val pic = world.skinPicture ?: continue
                val batch = world.batches.firstOrNull { it.layer == PaintLayer.SCULPTURE && it.texture == PaintTexture.SKIN } ?: continue
                var faceSum = 0.0; var faceN = 0
                var bodySum = 0.0; var bodyN = 0
                for (v in 0 until batch.positions.size / 3) {
                    val x = batch.positions[v * 3]; val y = batch.positions[v * 3 + 1]; val z = batch.positions[v * 3 + 2]
                    val px = (batch.uvs[v * 2] * (pic.width - 1)).toInt().coerceIn(0, pic.width - 1)
                    val py = (batch.uvs[v * 2 + 1] * (pic.height - 1)).toInt().coerceIn(0, pic.height - 1)
                    val c = pic.pixels[py * pic.width + px]
                    val lr = WorldLight.srgbToLinear(((c shr 16) and 255) / 255f) * batch.colors[v * 4]
                    val lg = WorldLight.srgbToLinear(((c shr 8) and 255) / 255f) * batch.colors[v * 4 + 1]
                    val lb = WorldLight.srgbToLinear((c and 255) / 255f) * batch.colors[v * 4 + 2]
                    val luma = WorldLight.linearToSrgb((lr * 0.299f + lg * 0.587f + lb * 0.114f).coerceIn(0f, 1f))
                    val hd = sqrt((x - head[0]) * (x - head[0]) + (y - head[1]) * (y - head[1]) + (z - head[2]) * (z - head[2]))
                    if (hd < 0.45f) { faceSum += luma; faceN++ } else { bodySum += luma; bodyN++ }
                }
                if (faceN < 5 || bodyN < 20) continue
                val fAvg = (faceSum / faceN).toFloat()
                val bAvg = (bodySum / bodyN).toFloat()
                if (env.label == "dawn_grass") dawnBody = bAvg
                if (env.label == "night") { nightBody = bAvg; nightFace = fAvg }
                // Face must stay clear and readable in every mood (>= body brightness or bright skin).
                assertTrue("$name/${env.label}: face ($fAvg) readable vs body ($bAvg)", fAvg >= bAvg * 0.94f && fAvg >= 0.36f)
            }
            if (dawnBody > 0f && nightBody > 0f) {
                assertTrue("$name: night body ($nightBody) darker than dawn ($dawnBody)", nightBody < dawnBody * 0.86f)
                assertTrue("$name: night face ($nightFace) stays readable above night body ($nightBody)", nightFace > nightBody * 1.05f)
            }
        }
    }

    @Test
    fun closeUpAtlasHeadDensityReliefAndAdaptiveOutlines() {
        // 1. Distance- and true-size-adaptive outline width: thinner close up and thinner on small beings.
        val smallClose = Contours.worldWidth(0.75f, trueSize = 0.6f)
        val smallFar = Contours.worldWidth(3.0f, trueSize = 0.6f)
        val largeFar = Contours.worldWidth(3.0f, trueSize = 3.6f)
        val largeClose = Contours.worldWidth(0.75f, trueSize = 3.6f)
        assertTrue("small close outline razor-fine (< 2 mm, got $smallClose)", smallClose < 0.002f)
        assertTrue("close outline thinner than far ($largeClose < $largeFar)", largeClose < largeFar * 0.45f)
        assertTrue("small being capped below large being at 3m ($smallFar < $largeFar)", smallFar < largeFar * 0.8f)

        // 2. Head/face region receives higher atlas texel density than the body in the 640 atlas.
        for (path in listOf("src/test/resources/ai/answer-cat.json", "src/test/resources/anything/a04.json", "src/test/resources/anything/a13.json")) {
            val d = loadDesign(path)
            val head = headCenterOf(d)!!
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            val world = PaintedWorld.of(built, d.skin, 7L)
            val pic = world.skinPicture!!
            assertTrue("640 atlas", pic.width == 640 && pic.height == 640)
            val skin = world.batches.first { it.layer == PaintLayer.SCULPTURE && it.texture == PaintTexture.SKIN }
            var headUvArea = 0.0; var head3dArea = 0.0
            var bodyUvArea = 0.0; var body3dArea = 0.0
            val p = skin.positions; val uv = skin.uvs; val idx = skin.indices
            for (t in idx.indices step 3) {
                val a = idx[t]; val b = idx[t + 1]; val c = idx[t + 2]
                val ax = p[a * 3]; val ay = p[a * 3 + 1]; val az = p[a * 3 + 2]
                val bx = p[b * 3]; val by = p[b * 3 + 1]; val bz = p[b * 3 + 2]
                val cx = p[c * 3]; val cy = p[c * 3 + 1]; val cz = p[c * 3 + 2]
                val ux = bx - ax; val uy = by - ay; val uz = bz - az
                val vx = cx - ax; val vy = cy - ay; val vz = cz - az
                val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
                val a3 = 0.5 * sqrt((nx * nx + ny * ny + nz * nz).toDouble())
                val du1 = (uv[b * 2] - uv[a * 2]) * pic.width; val dv1 = (uv[b * 2 + 1] - uv[a * 2 + 1]) * pic.height
                val du2 = (uv[c * 2] - uv[a * 2]) * pic.width; val dv2 = (uv[c * 2 + 1] - uv[a * 2 + 1]) * pic.height
                val auv = 0.5 * abs(du1 * dv2 - dv1 * du2).toDouble()
                val mx = (ax + bx + cx) / 3f; val my = (ay + by + cy) / 3f; val mz = (az + bz + cz) / 3f
                val hd = sqrt((mx - head[0]) * (mx - head[0]) + (my - head[1]) * (my - head[1]) + (mz - head[2]) * (mz - head[2]))
                if (hd < 0.55f) { headUvArea += auv; head3dArea += a3 } else { bodyUvArea += auv; body3dArea += a3 }
            }
            val headDensity = headUvArea / head3dArea.coerceAtLeast(1e-4)
            val bodyDensity = bodyUvArea / body3dArea.coerceAtLeast(1e-4)
            assertTrue("$path head density ($headDensity) > body density ($bodyDensity)", headDensity > bodyDensity * 1.15)

            // Subject contour carries dynamic distance scaling data and thins at 0.8 m vs 3.0 m.
            val contour = world.batches.firstOrNull { it.layer == PaintLayer.SCULPTURE && it.texture == PaintTexture.SOLID }
            assertTrue("$path has distance-adaptive contour", contour?.contourBase != null && contour.contourExtrude != null)
            val c08 = Contours.batchAtDistance(contour!!, 0.8f)
            val c30 = Contours.batchAtDistance(contour, 3.0f)
            var d08 = 0.0; var d30 = 0.0
            val base = contour.contourBase!!
            for (i in base.indices step 3) {
                d08 += sqrt(((c08.positions[i] - base[i]) * (c08.positions[i] - base[i]) + (c08.positions[i + 1] - base[i + 1]) * (c08.positions[i + 1] - base[i + 1]) + (c08.positions[i + 2] - base[i + 2]) * (c08.positions[i + 2] - base[i + 2])).toDouble())
                d30 += sqrt(((c30.positions[i] - base[i]) * (c30.positions[i] - base[i]) + (c30.positions[i + 1] - base[i + 1]) * (c30.positions[i + 1] - base[i + 1]) + (c30.positions[i + 2] - base[i + 2]) * (c30.positions[i + 2] - base[i + 2])).toDouble())
            }
            assertTrue("$path contour at 0.8m ($d08) thinner than at 3.0m ($d30)", d08 < d30 * 0.72)
        }
    }

    @Test
    fun waitingDrawingShowsLivingInkPaperLightAndColorRunInFromStrokes() {
        // Test both cat strokes and an unseen synthetic kite/diamond drawing.
        val unseenDiamond = listOf(
            floatArrayOf(200f, 100f, 340f, 240f, 200f, 380f, 60f, 240f, 200f, 100f),
            floatArrayOf(200f, 120f, 200f, 360f),
            floatArrayOf(85f, 240f, 315f, 240f),
        )
        val catStrokes = extractStrokes(dev.inkweaver.app.form.JsonReader(File("src/test/resources/ai/strokes-cat.json").readText()).read())
        for ((label, st) in listOf("cat" to catStrokes, "unseen_diamond" to unseenDiamond)) {
            val inflated = FormEngine.inflate(st, PaintLimits.FORM)!!
            assertTrue("$label keeps world strokes", inflated.strokes.isNotEmpty())
            val world = PaintedWorld.of(inflated, 11L, PaintLimits(), setting = Setting.LAND)
            val pic = world.skinPicture
            assertTrue("$label bakes drawing colour-run atlas", pic != null && pic.width == 512)
            pic!!
            val bodyBatch = world.batches.first { it.layer == PaintLayer.SCULPTURE && it.texture == PaintTexture.SKIN }

            // 1. Waiting ink pass has both luminous backlit paper (>0.78 sRGB) and deep wet ink strokes (<0.45 sRGB).
            var brightPaper = 0; var darkStroke = 0
            for (v in 0 until bodyBatch.positions.size / 3) {
                val r = WorldLight.linearToSrgb(bodyBatch.inkColors[v * 4])
                val g = WorldLight.linearToSrgb(bodyBatch.inkColors[v * 4 + 1])
                val b = WorldLight.linearToSrgb(bodyBatch.inkColors[v * 4 + 2])
                val luma = r * 0.299f + g * 0.587f + b * 0.114f
                if (luma > 0.78f) brightPaper++
                if (luma < 0.48f) darkStroke++
            }
            assertTrue("$label waiting ink has backlit paper ($brightPaper) and dark strokes ($darkStroke)", brightPaper > 20 && darkStroke > 20)

            // 2. Colour atlas shows chromatic mineral wash running in from strokes alongside warm paper light.
            var chromaPx = 0; var paperPx = 0; var inkPx = 0
            for (c in pic.pixels) {
                val r = ((c shr 16) and 255) / 255f
                val g = ((c shr 8) and 255) / 255f
                val b = (c and 255) / 255f
                val hi = max(r, max(g, b)); val lo = min(r, min(g, b))
                if (hi - lo > 0.16f && hi > 0.35f) chromaPx++
                if (hi > 0.88f && (hi - lo) < 0.15f) paperPx++
                if (hi < 0.25f) inkPx++
            }
            assertTrue("$label colour atlas has mineral colour ($chromaPx), paper light ($paperPx), and ink ($inkPx)", chromaPx > 1500 && paperPx > 2000 && inkPx > 500)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun extractStrokes(raw: Any?): List<FloatArray> {
        val list = when (raw) {
            is Map<*, *> -> raw["strokes"] as? List<*> ?: emptyList<Any>()
            is List<*> -> raw
            else -> emptyList<Any>()
        }
        return list.mapNotNull { s ->
            val pts = s as? List<*> ?: return@mapNotNull null
            val out = ArrayList<Float>(pts.size * 2)
            for (p in pts) {
                when (p) {
                    is List<*> -> if (p.size >= 2) {
                        out.add((p[0] as Number).toFloat())
                        out.add((p[1] as Number).toFloat())
                    }
                    is Number -> out.add(p.toFloat())
                }
            }
            if (out.size >= 2) out.toFloatArray() else null
        }
    }
}
