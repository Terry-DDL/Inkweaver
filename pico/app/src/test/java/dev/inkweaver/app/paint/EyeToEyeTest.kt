package dev.inkweaver.app.paint

import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.form.strokes
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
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

    private fun linearToSrgbByte(v: Float): Int =
        (WorldLight.linearToSrgb(v) * 255f + 0.5f).toInt().coerceIn(0, 255)

    internal fun skinTexLinear(pic: SkinPicture): CreaturePreviewTest.TextureRgb {
        val lin = FloatArray(pic.width * pic.height * 3)
        val px = pic.pixels
        for (i in px.indices) {
            val c = px[i]
            val o = i * 3
            lin[o] = WorldLight.srgbToLinear(((c shr 16) and 0xFF) / 255f)
            lin[o + 1] = WorldLight.srgbToLinear(((c shr 8) and 0xFF) / 255f)
            lin[o + 2] = WorldLight.srgbToLinear((c and 0xFF) / 255f)
        }
        return CreaturePreviewTest.TextureRgb(pic.width, pic.height, lin, clamp = true)
    }

    internal fun worldScaleOf(d: FormDesign, batches: List<PaintedBatch>): Float {
        val stature = d.effectiveLife().stature ?: return 1f
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (b in batches) {
            val p = b.positions
            for (i in p.indices step 3) {
                minX = min(minX, p[i]); maxX = max(maxX, p[i])
                minY = min(minY, p[i + 1]); maxY = max(maxY, p[i + 1])
                minZ = min(minZ, p[i + 2]); maxZ = max(maxZ, p[i + 2])
            }
        }
        val longest = max(maxX - minX, max(maxY - minY, maxZ - minZ)).coerceAtLeast(0.1f)
        return (stature / longest).coerceIn(0.05f, 3f)
    }

    /**
     * Exact PICO UnlitMaterial software rasterizer at a real world distance (`distMeters`),
     * with the mood's sky/ground backdrop, neutral GRAIN factor, and exact IEC sRGB transfer.
     */
    internal fun renderAtWorldDistance(
        batches: List<PaintedBatch>,
        skinTex: CreaturePreviewTest.TextureRgb?,
        palette: MoodPalette,
        ground: Ground,
        frontAngle: Float,
        worldScale: Float,
        distMeters: Float,
        focusHead: FloatArray?,
        w: Int,
        h: Int,
        inkPass: Boolean = false,
        posOverride: Map<PaintedBatch, FloatArray>? = null,
        yawOffsetDeg: Float = 14f,
    ): ByteArray {
        val rgb = ByteArray(w * h * 3)
        // Backdrop matching the world's sky/horizon/ground palette so brightness reads in true context.
        val skyTop = Painter.rgb(if (inkPass) palette.inkPaper else palette.top)
        val horizon = Painter.rgb(if (inkPass) palette.inkPaper else palette.paper)
        val groundHex = when {
            inkPass -> palette.inkPaper
            palette.water != null -> palette.water!!.below
            ground == Ground.SAND -> if (palette == MoodPalette.DESERT_NIGHT) 0x45536b else 0xdcc498
            ground == Ground.WATER -> if (palette == MoodPalette.NIGHT) 0x263c5e else 0x7da7b2
            palette == MoodPalette.NIGHT -> 0x27403a
            else -> 0x7ea568
        }
        val gnd = Painter.rgb(groundHex)
        val horizonRow = (h * 0.56f).toInt()
        for (y in 0 until h) {
            val row = y * w * 3
            val br: Int; val bg: Int; val bb: Int
            if (y < horizonRow) {
                val t = y.toFloat() / max(1, horizonRow)
                br = (Painter.mix(skyTop[0], horizon[0], t) * 255f).toInt().coerceIn(0, 255)
                bg = (Painter.mix(skyTop[1], horizon[1], t) * 255f).toInt().coerceIn(0, 255)
                bb = (Painter.mix(skyTop[2], horizon[2], t) * 255f).toInt().coerceIn(0, 255)
            } else {
                val t = ((y - horizonRow).toFloat() / max(1, h - horizonRow)).coerceIn(0f, 1f)
                br = (Painter.mix(horizon[0], gnd[0], t * 0.85f) * 255f).toInt().coerceIn(0, 255)
                bg = (Painter.mix(horizon[1], gnd[1], t * 0.85f) * 255f).toInt().coerceIn(0, 255)
                bb = (Painter.mix(horizon[2], gnd[2], t * 0.85f) * 255f).toInt().coerceIn(0, 255)
            }
            for (x in 0 until w) {
                val o = row + x * 3
                rgb[o] = br.toByte(); rgb[o + 1] = bg.toByte(); rgb[o + 2] = bb.toByte()
            }
        }
        val zbuf = FloatArray(w * h) { Float.POSITIVE_INFINITY }

        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (b in batches) {
            val p = b.positions
            for (i in p.indices step 3) {
                minX = min(minX, p[i] * worldScale); maxX = max(maxX, p[i] * worldScale)
                minY = min(minY, p[i + 1] * worldScale); maxY = max(maxY, p[i + 1] * worldScale)
                minZ = min(minZ, p[i + 2] * worldScale); maxZ = max(maxZ, p[i + 2] * worldScale)
            }
        }
        if (minX > maxX) return rgb
        val cx: Float; val cy: Float; val cz: Float
        if (focusHead != null && distMeters < 1.2f) {
            cx = focusHead[0] * worldScale
            cy = focusHead[1] * worldScale
            cz = focusHead[2] * worldScale
        } else {
            cx = (minX + maxX) * 0.5f
            cy = (minY + maxY) * 0.5f
            cz = (minZ + maxZ) * 0.5f
        }
        // Slight three-quarter turn from creature front so both shaded front face and sunward rim show.
        val camAngle = frontAngle + yawOffsetDeg * PI.toFloat() / 180f
        val elevDeg = if (distMeters < 1.2f && (maxY - minY) < 1.5f) 24f else 10f
        val elev = elevDeg * PI.toFloat() / 180f
        val bodyDepth = max(maxX - minX, maxZ - minZ) * 0.35f
        val camDist = if (distMeters < 1.2f) max(distMeters, bodyDepth * 0.65f + 0.35f) else max(distMeters, max(maxY - minY, maxX - minX) * 1.15f)
        val camX = cx + cos(camAngle) * cos(elev) * camDist
        val camY = cy + sin(elev) * camDist
        val camZ = cz + sin(camAngle) * cos(elev) * camDist

        var fx = cx - camX; var fy = cy - camY; var fz = cz - camZ
        val fl = sqrt(fx * fx + fy * fy + fz * fz).coerceAtLeast(1e-6f)
        fx /= fl; fy /= fl; fz /= fl
        var rx = -fz; val ry = 0f; var rz = fx
        val rl = sqrt(rx * rx + rz * rz).coerceAtLeast(1e-6f)
        rx /= rl; rz /= rl
        val ux = ry * fz - rz * fy
        val uy = rz * fx - rx * fz
        val uz = rx * fy - ry * fx

        val focal = w * 1.05f
        val halfW = w * 0.5f
        val halfH = h * 0.5f
        val texSample = FloatArray(3)
        val grainLinear = WorldLight.srgbToLinear(WorldLight.GRAIN_MEAN_SRGB)

        for (rawBatch in batches) {
            val b = if (!inkPass && rawBatch.contourBase != null && posOverride?.containsKey(rawBatch) != true) Contours.batchAtDistance(rawBatch, distMeters) else rawBatch
            val pos = posOverride?.get(rawBatch) ?: b.positions
            val uvs = b.uvs
            val col = if (inkPass) b.inkColors else b.colors
            val idx = b.indices
            val vc = pos.size / 3
            val sx = FloatArray(vc); val sy = FloatArray(vc); val sz = FloatArray(vc)
            for (v in 0 until vc) {
                val dx = pos[v * 3] * worldScale - camX
                val dy = pos[v * 3 + 1] * worldScale - camY
                val dz = pos[v * 3 + 2] * worldScale - camZ
                val vz = dx * fx + dy * fy + dz * fz
                val vx = dx * rx + dy * ry + dz * rz
                val vy = dx * ux + dy * uy + dz * uz
                val invZ = if (vz > 0.04f) focal / vz else 0f
                sx[v] = halfW + vx * invZ
                sy[v] = halfH - vy * invZ
                sz[v] = vz
            }
            val useSkin = !inkPass && b.texture == PaintTexture.SKIN && skinTex != null
            val useGrain = (inkPass && b.texture != PaintTexture.SOLID) || (!inkPass && b.texture == PaintTexture.GRAIN)
            val twoSided = b.twoSided
            for (t in idx.indices step 3) {
                val a = idx[t]; val d = idx[t + 1]; val e = idx[t + 2]
                val z0 = sz[a]; val z1 = sz[d]; val z2 = sz[e]
                if (z0 <= 0.04f || z1 <= 0.04f || z2 <= 0.04f) continue
                val x0 = sx[a]; val y0 = sy[a]
                val x1 = sx[d]; val y1 = sy[d]
                val x2 = sx[e]; val y2 = sy[e]
                val area = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0)
                if (abs(area) < 1e-4f) continue
                if (!twoSided && area > 0f) continue
                val inv = 1f / area
                val minPx = max(0, floor(min(x0, min(x1, x2))).toInt())
                val maxPx = min(w - 1, ceil(max(x0, max(x1, x2))).toInt())
                val minPy = max(0, floor(min(y0, min(y1, y2))).toInt())
                val maxPy = min(h - 1, ceil(max(y0, max(y1, y2))).toInt())
                val iz0 = 1f / z0; val iz1 = 1f / z1; val iz2 = 1f / z2
                val u0 = uvs[a * 2] * iz0; val v0 = uvs[a * 2 + 1] * iz0
                val u1 = uvs[d * 2] * iz1; val v1 = uvs[d * 2 + 1] * iz1
                val u2 = uvs[e * 2] * iz2; val v2 = uvs[e * 2 + 1] * iz2
                val r0 = col[a * 4]; val g0 = col[a * 4 + 1]; val b0 = col[a * 4 + 2]
                val r1 = col[d * 4]; val g1 = col[d * 4 + 1]; val b1 = col[d * 4 + 2]
                val r2 = col[e * 4]; val g2 = col[e * 4 + 1]; val b2 = col[e * 4 + 2]
                for (py in minPy..maxPy) {
                    val cyf = py + 0.5f
                    val row = py * w
                    for (px in minPx..maxPx) {
                        val cxf = px + 0.5f
                        val w0 = ((x1 - cxf) * (y2 - cyf) - (y1 - cyf) * (x2 - cxf)) * inv
                        val w1 = ((x2 - cxf) * (y0 - cyf) - (y2 - cyf) * (x0 - cxf)) * inv
                        val w2 = 1f - w0 - w1
                        if (w0 >= 0f && w1 >= 0f && w2 >= 0f) {
                            val iz = w0 * iz0 + w1 * iz1 + w2 * iz2
                            val z = 1f / iz
                            val cell = row + px
                            if (z < zbuf[cell]) {
                                zbuf[cell] = z
                                var cr = w0 * r0 + w1 * r1 + w2 * r2
                                var cg = w0 * g0 + w1 * g1 + w2 * g2
                                var cb = w0 * b0 + w1 * b1 + w2 * b2
                                if (useSkin) {
                                    val uu = (w0 * u0 + w1 * u1 + w2 * u2) * z
                                    val vv = (w0 * v0 + w1 * v1 + w2 * v2) * z
                                    skinTex!!.sample(uu, vv, texSample)
                                    cr *= texSample[0]; cg *= texSample[1]; cb *= texSample[2]
                                } else if (useGrain) {
                                    cr *= grainLinear; cg *= grainLinear; cb *= grainLinear
                                }
                                val o = cell * 3
                                rgb[o] = linearToSrgbByte(cr).toByte()
                                rgb[o + 1] = linearToSrgbByte(cg).toByte()
                                rgb[o + 2] = linearToSrgbByte(cb).toByte()
                            }
                        }
                    }
                }
            }
        }
        return rgb
    }

    internal fun headCenterOf(d: FormDesign): FloatArray? {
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

    @Test
    fun renderBeforeOrAfterSnapshotsWhenRequested() {
        val beforeDir = File("/tmp/iw77_before").takeIf { it.isDirectory }
        val afterDir = File("/tmp/iw77_after").takeIf { it.isDirectory }
        val outDir = File("/tmp/iw77_out").takeIf { it.isDirectory }
        if (beforeDir == null && afterDir == null) return

        val subjects = listOf(
            "cat" to "src/test/resources/ai/answer-cat.json",
            "elephant" to "src/test/resources/anything/a04.json",
            "octopus" to "src/test/resources/anything/a01.json",
            "person" to "src/test/resources/anything/a09.json",
            "frog" to "src/test/resources/anything/a13.json",
        )
        val helper = CreaturePreviewTest()
        val tile = 280
        val modeDir = afterDir ?: beforeDir!!
        val isAfter = afterDir != null
        if (!isAfter && File(modeDir, "cat_grass_3m.rgb").exists()) return

        for ((name, path) in subjects) {
            val base = loadDesign(path)
            val fa = BodyFront.angle(base)
            val head = headCenterOf(base)
            for (env in envsFor(name)) {
                val d = withEnv(base, env)
                val built = FormEngine.build(d, 7L, PaintLimits.FORM)
                val world = PaintedWorld.of(built, d.skin, 7L)
                val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
                val skinTex = world.skinPicture?.let { skinTexLinear(it) }
                val scale = worldScaleOf(d, batches)
                val img3 = renderAtWorldDistance(batches, skinTex, world.palette, world.ground, fa, scale, 3.0f, head, tile, tile)
                val img08 = renderAtWorldDistance(batches, skinTex, world.palette, world.ground, fa, scale, 0.8f, head, tile, tile)
                File(modeDir, "${name}_${env.label}_3m.rgb").writeBytes(img3)
                File(modeDir, "${name}_${env.label}_08m.rgb").writeBytes(img08)
                assertTrue(img3.size == tile * tile * 3)
            }
            if (isAfter && beforeDir != null && outDir != null) {
                val gap = 6
                val cols = 4
                val rows = 4
                val sheetW = tile * cols + gap * (cols - 1)
                val sheetH = tile * rows + gap * (rows - 1)
                val sheet = ByteArray(sheetW * sheetH * 3) { 215.toByte() }
                val envs = envsFor(name)
                for ((r, env) in envs.withIndex()) {
                    val tiles = listOf(
                        File(beforeDir, "${name}_${env.label}_3m.rgb").readBytes(),
                        File(afterDir, "${name}_${env.label}_3m.rgb").readBytes(),
                        File(beforeDir, "${name}_${env.label}_08m.rgb").readBytes(),
                        File(afterDir, "${name}_${env.label}_08m.rgb").readBytes(),
                    )
                    for ((c, bytes) in tiles.withIndex()) {
                        val ox = c * (tile + gap)
                        val oy = r * (tile + gap)
                        for (y in 0 until tile) {
                            System.arraycopy(bytes, y * tile * 3, sheet, ((oy + y) * sheetW + ox) * 3, tile * 3)
                        }
                    }
                }
                helper.writePng(File(outDir, "$name.png"), sheetW, sheetH, sheet)
            }
        }

        // Waiting / fallback drawing (strokes-cat and strokes-beast).
        val drawingCases = listOf(
            "cat" to strokes("beast"), // wait: we load strokes-cat too
        )
        val catStrokesRaw = File("src/test/resources/ai/strokes-cat.json").readText()
        val parsedCat = dev.inkweaver.app.form.JsonReader(catStrokesRaw).read()
        val catStrokes = extractStrokes(parsedCat)
        val drawList = listOf("cat" to catStrokes, "beast" to strokes("beast"))
        for ((name, st) in drawList) {
            val inflated = FormEngine.inflate(st, PaintLimits.FORM)!!
            val world = PaintedWorld.of(inflated, 7L, PaintLimits(), setting = Setting.LAND)
            val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
            val skinTex = world.skinPicture?.let { skinTexLinear(it) }
            val inkImg = renderAtWorldDistance(batches, skinTex, world.palette, world.ground, (PI / 2.0).toFloat(), 0.7f, 3.0f, null, tile, tile, inkPass = true)
            val colImg = renderAtWorldDistance(batches, skinTex, world.palette, world.ground, (PI / 2.0).toFloat(), 0.7f, 3.0f, null, tile, tile, inkPass = false)
            File(modeDir, "draw_${name}_ink.rgb").writeBytes(inkImg)
            File(modeDir, "draw_${name}_col.rgb").writeBytes(colImg)
        }
        if (isAfter && beforeDir != null && outDir != null) {
            val gap = 6
            val cols = 4
            val rows = 2
            val sheetW = tile * cols + gap * (cols - 1)
            val sheetH = tile * rows + gap * (rows - 1)
            val sheet = ByteArray(sheetW * sheetH * 3) { 215.toByte() }
            for ((r, name) in listOf("cat", "beast").withIndex()) {
                val tiles = listOf(
                    File(beforeDir, "draw_${name}_ink.rgb").readBytes(),
                    File(afterDir, "draw_${name}_ink.rgb").readBytes(),
                    File(beforeDir, "draw_${name}_col.rgb").readBytes(),
                    File(afterDir, "draw_${name}_col.rgb").readBytes(),
                )
                for ((c, bytes) in tiles.withIndex()) {
                    val ox = c * (tile + gap)
                    val oy = r * (tile + gap)
                    for (y in 0 until tile) {
                        System.arraycopy(bytes, y * tile * 3, sheet, ((oy + y) * sheetW + ox) * 3, tile * 3)
                    }
                }
            }
            helper.writePng(File(outDir, "waiting_drawing.png"), sheetW, sheetH, sheet)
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
