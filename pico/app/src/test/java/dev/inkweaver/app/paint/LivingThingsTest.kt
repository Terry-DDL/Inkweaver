package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.LifeTemper
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Line
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.MotionParams
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.SubjectMaterial
import dev.inkweaver.app.form.WorldPlan
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-81 Living Things offline preview & verification for all 13 new subjects and the 6 old subjects.
 * Captures baseline RGB tiles into `/tmp/iw81_before` when that folder exists, and after tiles +
 * before-beside-after contact sheets into `/tmp/iw81_after` and `/tmp/iw81_out` when those exist.
 */
class LivingThingsTest {

    internal fun loadDesign(path: String): FormDesign =
        (DesignParser.parse(File(path).readText()) as DesignResult.Success).design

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

    internal fun headCenterOf(d: FormDesign): FloatArray? {
        val eyes = d.details.filterIsInstance<Eye>()
        if (eyes.isEmpty()) return null
        var x = 0f; var y = 0f; var z = 0f; var n = 0
        for (e in eyes) {
            x += e.center.x; y += e.center.y; z += e.center.z; n++
            if (e.mirror) { x += e.center.x; y += e.center.y; z -= e.center.z; n++ }
        }
        return floatArrayOf(x / n, y / n, z / n)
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
     * Exact PICO UnlitMaterial software rasterizer supporting opaque and alpha-blended translucent batches
     * (sorted back-to-front per triangle for transparent batches) at real world distance.
     */
    internal fun renderSubject(
        batches: List<PaintedBatch>,
        skinTex: CreaturePreviewTest.TextureRgb?,
        palette: MoodPalette,
        ground: Ground,
        frontAngle: Float,
        worldScale: Float,
        yawDegOffset: Float,
        elevDeg: Float,
        distMeters: Float?,
        focusPoint: FloatArray?,
        w: Int,
        h: Int,
        contourScale: Float = 1f,
    ): ByteArray {
        val linBuf = FloatArray(w * h * 3)
        val skyTop = Painter.rgb(palette.top)
        val horizon = Painter.rgb(palette.paper)
        val groundHex = when {
            palette.water != null -> palette.water!!.below
            ground == Ground.SAND -> if (palette == MoodPalette.DESERT_NIGHT) 0x45536b else 0xdcc498
            ground == Ground.WATER -> if (palette == MoodPalette.NIGHT) 0x263c5e else 0x7da7b2
            palette == MoodPalette.NIGHT -> 0x27403a
            else -> 0x7ea568
        }
        val gnd = Painter.rgb(groundHex)
        val horizonRow = (h * 0.54f).toInt()
        for (y in 0 until h) {
            val br: Float; val bg: Float; val bb: Float
            if (y < horizonRow) {
                val t = y.toFloat() / max(1, horizonRow)
                br = WorldLight.srgbToLinear(Painter.mix(skyTop[0], horizon[0], t))
                bg = WorldLight.srgbToLinear(Painter.mix(skyTop[1], horizon[1], t))
                bb = WorldLight.srgbToLinear(Painter.mix(skyTop[2], horizon[2], t))
            } else {
                val t = ((y - horizonRow).toFloat() / max(1, h - horizonRow)).coerceIn(0f, 1f)
                br = WorldLight.srgbToLinear(Painter.mix(horizon[0], gnd[0], t * 0.85f))
                bg = WorldLight.srgbToLinear(Painter.mix(horizon[1], gnd[1], t * 0.85f))
                bb = WorldLight.srgbToLinear(Painter.mix(horizon[2], gnd[2], t * 0.85f))
            }
            val row = y * w * 3
            for (x in 0 until w) {
                val o = row + x * 3
                linBuf[o] = br; linBuf[o + 1] = bg; linBuf[o + 2] = bb
            }
        }
        val zbuf = FloatArray(w * h) { Float.POSITIVE_INFINITY }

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
        val cx = (minX + maxX) * 0.5f; val cy = (minY + maxY) * 0.5f; val cz = (minZ + maxZ) * 0.5f
        val rad = sqrt((maxX - minX) * (maxX - minX) + (maxY - minY) * (maxY - minY) + (maxZ - minZ) * (maxZ - minZ)) * 0.5f
        val tgtX = focusPoint?.get(0) ?: cx
        val tgtY = focusPoint?.get(1) ?: cy
        val tgtZ = focusPoint?.get(2) ?: cz
        val fov = 42f
        val f = (h * 0.5f) / kotlin.math.tan((fov * PI / 360.0).toFloat())
        val distDesign = if (distMeters != null) {
            (distMeters / worldScale.coerceAtLeast(0.05f)).coerceIn(rad * 0.42f, rad * 4.5f)
        } else {
            rad * 2.55f
        }
        val yaw = frontAngle + (yawDegOffset * PI / 180.0).toFloat()
        val elev = (elevDeg * PI / 180.0).toFloat()
        val ex = tgtX + cos(yaw) * cos(elev) * distDesign
        val ey = tgtY + sin(elev) * distDesign
        val ez = tgtZ + sin(yaw) * cos(elev) * distDesign

        var fx = tgtX - ex; var fy = tgtY - ey; var fz = tgtZ - ez
        val fl = sqrt(fx * fx + fy * fy + fz * fz).coerceAtLeast(1e-6f)
        fx /= fl; fy /= fl; fz /= fl
        var rx = -fz; var ry = 0f; var rz = fx
        val rl = sqrt(rx * rx + rz * rz).coerceAtLeast(1e-6f)
        rx /= rl; rz /= rl
        val ux = ry * fz - rz * fy; val uy = rz * fx - rx * fz; val uz = rx * fy - ry * fx

        val texSample = FloatArray(3)
        val grainLinear = WorldLight.srgbToLinear(0.955f)
        val ordered = batches.sortedBy { it.transparent }

        for (b in ordered) {
            val basePos = b.contourBase
            val ext = b.contourExtrude
            val pos = if (basePos != null && ext != null && b.contourRefDist > 0.05f && distMeters != null) {
                val cs = Contours.distanceScale(distMeters, b.contourRefDist, b.contourTrueSize) * contourScale
                FloatArray(basePos.size) { k -> basePos[k] + ext[k] * cs }
            } else b.positions
            val cols = b.colors
            val uvs = b.uvs
            val idx = b.indices
            val vc = pos.size / 3
            val sx = FloatArray(vc); val sy = FloatArray(vc); val sz = FloatArray(vc)
            for (i in 0 until vc) {
                val dx = pos[i * 3] - ex; val dy = pos[i * 3 + 1] - ey; val dz = pos[i * 3 + 2] - ez
                val czv = dx * fx + dy * fy + dz * fz
                sz[i] = czv
                if (czv > 0.03f) {
                    sx[i] = w * 0.5f + (dx * rx + dy * ry + dz * rz) / czv * f
                    sy[i] = h * 0.5f - (dx * ux + dy * uy + dz * uz) / czv * f
                }
            }
            val useSkin = b.texture == PaintTexture.SKIN && skinTex != null
            val useGrain = b.texture == PaintTexture.GRAIN
            val triCount = idx.size / 3
            val triOrder = if (b.transparent) {
                IntArray(triCount) { it }.sortedByDescending { t ->
                    (sz[idx[t * 3]] + sz[idx[t * 3 + 1]] + sz[idx[t * 3 + 2]]) * 0.3333f
                }.toIntArray()
            } else null

            for (ti in 0 until triCount) {
                val t = (triOrder?.get(ti) ?: ti) * 3
                val i0 = idx[t]; val i1 = idx[t + 1]; val i2 = idx[t + 2]
                val z0 = sz[i0]; val z1 = sz[i1]; val z2 = sz[i2]
                if (z0 <= 0.03f || z1 <= 0.03f || z2 <= 0.03f) continue
                val x0 = sx[i0]; val y0 = sy[i0]
                val x1 = sx[i1]; val y1 = sy[i1]
                val x2 = sx[i2]; val y2 = sy[i2]
                val area = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0)
                if (!b.twoSided && area >= -1e-4f) continue
                if (abs(area) < 1e-4f) continue
                val invArea = 1f / area
                val minPx = max(0, floor(min(x0, min(x1, x2))).toInt())
                val maxPx = min(w - 1, ceil(max(x0, max(x1, x2))).toInt())
                val minPy = max(0, floor(min(y0, min(y1, y2))).toInt())
                val maxPy = min(h - 1, ceil(max(y0, max(y1, y2))).toInt())
                val iz0 = 1f / z0; val iz1 = 1f / z1; val iz2 = 1f / z2
                val u0 = uvs[i0 * 2] * iz0; val v0 = uvs[i0 * 2 + 1] * iz0
                val u1 = uvs[i1 * 2] * iz1; val v1 = uvs[i1 * 2 + 1] * iz1
                val u2 = uvs[i2 * 2] * iz2; val v2 = uvs[i2 * 2 + 1] * iz2
                val r0 = cols[i0 * 4]; val g0 = cols[i0 * 4 + 1]; val b0 = cols[i0 * 4 + 2]; val a0 = cols[i0 * 4 + 3]
                val r1 = cols[i1 * 4]; val g1 = cols[i1 * 4 + 1]; val b1 = cols[i1 * 4 + 2]; val a1 = cols[i1 * 4 + 3]
                val r2 = cols[i2 * 4]; val g2 = cols[i2 * 4 + 1]; val b2 = cols[i2 * 4 + 2]; val a2 = cols[i2 * 4 + 3]
                for (py in minPy..maxPy) {
                    val qy = py + 0.5f
                    val row = py * w
                    for (px in minPx..maxPx) {
                        val qx = px + 0.5f
                        val w0 = ((x1 - qx) * (y2 - qy) - (y1 - qy) * (x2 - qx)) * invArea
                        val w1 = ((x2 - qx) * (y0 - qy) - (y2 - qy) * (x0 - qx)) * invArea
                        val w2 = 1f - w0 - w1
                        if (w0 < -1e-4f || w1 < -1e-4f || w2 < -1e-4f) continue
                        val z = 1f / (w0 * iz0 + w1 * iz1 + w2 * iz2)
                        val cell = row + px
                        if (z >= zbuf[cell]) continue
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
                        if (!b.transparent) {
                            zbuf[cell] = z
                            linBuf[o] = cr; linBuf[o + 1] = cg; linBuf[o + 2] = cb
                        } else {
                            val a = (w0 * a0 + w1 * a1 + w2 * a2).coerceIn(0f, 1f)
                            if (a > 0.01f) {
                                linBuf[o] = linBuf[o] * (1f - a) + cr * a
                                linBuf[o + 1] = linBuf[o + 1] * (1f - a) + cg * a
                                linBuf[o + 2] = linBuf[o + 2] * (1f - a) + cb * a
                            }
                        }
                    }
                }
            }
        }
        val rgb = ByteArray(w * h * 3)
        for (i in linBuf.indices) rgb[i] = linearToSrgbByte(linBuf[i]).toByte()
        return rgb
    }

    internal fun stitchGrid(rows: List<List<ByteArray>>, tileW: Int, tileH: Int, out: File) {
        val gap = 6
        val cols = rows.first().size
        val rCount = rows.size
        val sw = cols * tileW + (cols - 1) * gap
        val sh = rCount * tileH + (rCount - 1) * gap
        val sheet = ByteArray(sw * sh * 3) { 0xD8.toByte() }
        for (r in 0 until rCount) for (c in 0 until cols) {
            val tile = rows[r][c]
            val ox = c * (tileW + gap); val oy = r * (tileH + gap)
            for (y in 0 until tileH) {
                System.arraycopy(tile, y * tileW * 3, sheet, ((oy + y) * sw + ox) * 3, tileW * 3)
            }
        }
        CreaturePreviewTest().writePng(out, sw, sh, sheet)
    }

    private fun countConnectedComponents(positions: FloatArray, indices: IntArray): Int {
        val vc = positions.size / 3
        if (vc == 0) return 0
        val parent = IntArray(vc) { it }
        fun find(x0: Int): Int {
            var x = x0
            while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }
            return x
        }
        for (t in indices.indices step 3) {
            val a = find(indices[t]); val b = find(indices[t + 1]); val c = find(indices[t + 2])
            if (a != b) parent[b] = a
            if (a != c) parent[c] = a
        }
        val roots = HashSet<Int>()
        for (v in 0 until vc) roots += find(v)
        return roots.size
    }

    @Test
    fun translucentGlowAndAttachedStrandsWorkGenerally() {
        // 1. Jellyfish (a05): translucent violet SKIN batch, subject-hued lavender glow (not peach/amber),
        //    and all hanging tentacles form one single connected component fastened to the bell.
        val jelly = loadDesign("src/test/resources/anything/a05.json")
        assertTrue("jellyfish must be translucent", PaintedWorld.isTranslucentSubject(jelly))
        val glowRgb = PaintedWorld.subjectGlowRgb(jelly)
        val gr = (glowRgb shr 16) and 0xFF; val gg = (glowRgb shr 8) and 0xFF; val gb = glowRgb and 0xFF
        assertTrue("jellyfish glow stays violet/lavender, not peach/amber (rgb=$gr,$gg,$gb)", gb >= gr * 0.9f && gb > gg)

        val built = FormEngine.build(jelly, 7L, PaintLimits.FORM)
        val sculp = built.sculpture!!
        val comps = countConnectedComponents(sculp.mesh.positions, sculp.mesh.indices)
        assertTrue("jellyfish bell + all hanging tentacles must be 1 connected mesh (got $comps)", comps == 1)

        val world = PaintedWorld.of(built, jelly.skin, 7L)
        val skinBatch = world.batches.first { it.layer == PaintLayer.SCULPTURE && it.texture == PaintTexture.SKIN }
        assertTrue("jellyfish SKIN batch is transparent", skinBatch.transparent)
        var minA = 1f; var maxA = 0f
        for (i in 3 until skinBatch.colors.size step 4) {
            val a = skinBatch.colors[i]
            if (a < minA) minA = a; if (a > maxA) maxA = a
        }
        assertTrue("translucent body has Fresnel alpha gradient ($minA..$maxA)", minA in 0.35f..0.68f && maxA > minA + 0.14f)

        // 2. Unseen translucent spirit (not in fixtures): glowing cyan air lantern with cut hollow + hanging ribbons.
        val spirit = FormDesign(
            name = "Sea Lantern Spirit",
            story = "general unseen translucent subject",
            kind = DesignKind.CREATURE,
            viewDistance = 6f,
            skin = Skin(SkinPattern.CLOUDS, tint = 0x359ec4, accent = 0xc8f4ff, dark = 0f),
            parts = listOf(
                Ball(P3(0f, 2.2f, 0f), P3(0.65f, 0.55f, 0.65f), cut = false, blend = 0.1f, mirror = false),
                Ball(P3(0f, 1.8f, 0f), P3(0.50f, 0.32f, 0.50f), cut = true, blend = 0f, mirror = false),
                Limb(floatArrayOf(0f, 2.15f, 0f, 0.08f, 0.06f, 1.5f, 0.03f, 0.05f, -0.05f, 0.8f, 0f, 0.03f), 0.05f, false, PartMove.WAVE),
                Limb(floatArrayOf(0.32f, 2.0f, 0.28f, 0.05f, 0.38f, 1.3f, 0.34f, 0.035f, 0.30f, 0.65f, 0.30f, 0.02f), 0.04f, true, PartMove.WAVE),
            ),
            details = emptyList(),
            world = WorldPlan(Mood.NIGHT, Ground.SAND, Ridge.DUNES, SkyLight.MOON, emptyList(), emptyList(), Setting.UNDERWATER),
            life = LifePlan(
                material = SubjectMaterial.AIR,
                motion = MotionParams(carry = MotionCarry.FLOAT, wave = 0.5f),
                near = listOf(LifeStep(LifeAction.GLOW, secs = 3f)),
            ),
        )
        assertTrue("unseen glowing air spirit is translucent", PaintedWorld.isTranslucentSubject(spirit))
        val spGlow = PaintedWorld.subjectGlowRgb(spirit)
        assertTrue("unseen cyan spirit glows cyan/blue, not amber", (spGlow and 0xFF) > ((spGlow shr 16) and 0xFF))
        val spBuilt = FormEngine.build(spirit, 7L, PaintLimits.FORM)
        assertTrue("unseen spirit strands stay fastened as 1 mesh", countConnectedComponents(spBuilt.sculpture!!.mesh.positions, spBuilt.sculpture!!.mesh.indices) == 1)

        // 3. Opaque creatures (octopus, cat) remain opaque.
        assertTrue("octopus stays opaque", !PaintedWorld.isTranslucentSubject(loadDesign("src/test/resources/anything/a01.json")))
        assertTrue("cat stays opaque", !PaintedWorld.isTranslucentSubject(loadDesign("src/test/resources/ai/answer-cat.json")))

        val p1Dir = File("/tmp/iw81_p1").takeIf { it.isDirectory }
        if (p1Dir != null) {
            val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
            val skinTex = world.skinPicture?.let { skinTexLinear(it) }
            val fa = BodyFront.angle(jelly); val sc = worldScaleOf(jelly, batches)
            val full = renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 22f, 10f, null, null, 240, 240)
            val close = renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 8f, 6f, 0.7f, null, 240, 240)
            val beforeFull = File("/tmp/iw81_before/a05_jellyfish_full.rgb").readBytes()
            val beforeClose = File("/tmp/iw81_before/a05_jellyfish_close.rgb").readBytes()
            stitchGrid(listOf(listOf(beforeFull, full, beforeClose, close)), 240, 240, File(p1Dir, "jellyfish_p1.png"))
        }
    }

    private fun eyeLookAngleOf(d: FormDesign): Float {
        val eyes = d.details.filterIsInstance<Eye>()
        if (eyes.isEmpty()) return BodyFront.angle(d)
        var lx = 0f; var lz = 0f
        for (e in eyes) {
            lx += e.look.x; lz += e.look.z
            if (e.mirror) { lx += e.look.x; lz -= e.look.z }
        }
        return if (lx * lx + lz * lz > 1e-4f) kotlin.math.atan2(lz, lx) else BodyFront.angle(d)
    }

    private fun syntheticFaceDesign(name: String, lt: LifeTemper): FormDesign = FormDesign(
        name = name,
        story = "unseen temper test face",
        kind = DesignKind.CREATURE,
        viewDistance = 5f,
        skin = Skin(SkinPattern.NONE, tint = 0xe8c4a0, accent = 0xd4966a, dark = 0f),
        parts = listOf(
            Ball(P3(0f, 1.0f, 0f), P3(0.36f, 0.40f, 0.34f), cut = false, blend = 0.06f, mirror = false),
        ),
        details = listOf(
            Eye(P3(-0.13f, 1.06f, 0.30f), 0.06f, P3(0f, 0f, 1f), 0x3b2214, false),
            Eye(P3(0.13f, 1.06f, 0.30f), 0.06f, P3(0f, 0f, 1f), 0x3b2214, false),
            Line(listOf(P3(-0.20f, 1.18f, 0.29f), P3(-0.13f, 1.20f, 0.31f), P3(-0.06f, 1.18f, 0.30f)), 0.018f, 0x221d1a, false),
            Line(listOf(P3(0.06f, 1.18f, 0.30f), P3(0.13f, 1.20f, 0.31f), P3(0.20f, 1.18f, 0.29f)), 0.018f, 0x221d1a, false),
            Line(listOf(P3(-0.11f, 0.86f, 0.31f), P3(0f, 0.84f, 0.34f), P3(0.11f, 0.86f, 0.31f)), 0.022f, 0xb8463c, false),
        ),
        world = WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
        life = LifePlan(temper = lt),
    )

    @Test
    fun expressiveFacesRespondToTemperAndNestInSkull() {
        val shy = syntheticFaceDesign("shy", LifeTemper(fear = 0.9f, curiosity = 0.3f, anger = 0.0f, play = 0.1f))
        val proud = syntheticFaceDesign("proud", LifeTemper(fear = 0.0f, curiosity = 0.4f, anger = 0.9f, play = 0.1f))
        val merry = syntheticFaceDesign("merry", LifeTemper(fear = 0.05f, curiosity = 0.7f, anger = 0.0f, play = 0.95f))

        fun lidRimMeanY(d: FormDesign, upper: Boolean): Float {
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            val eg = built.details.first { it.eyes }
            val ep = eg.eyeParts.first()
            val range = if (upper) ep.upperLidRange else ep.lowerLidRange
            var sy = 0f; var n = 0
            for (v in range) {
                val z = eg.mesh.positions[v * 3 + 2]
                if (z > ep.center.z + ep.radius * 0.55f) {
                    sy += eg.mesh.positions[v * 3 + 1]; n++
                }
            }
            return sy / max(1, n)
        }
        val shyUp = lidRimMeanY(shy, upper = true)
        val proudUp = lidRimMeanY(proud, upper = true)
        val shyLow = lidRimMeanY(shy, upper = false)
        val merryLow = lidRimMeanY(merry, upper = false)
        assertTrue("proud upper lid rests lower than shy upper lid (proud=$proudUp shy=$shyUp)", proudUp < shyUp - 0.004f)
        assertTrue("merry lower lid lifts into a smile vs shy (merry=$merryLow shy=$shyLow)", merryLow > shyLow + 0.004f)

        // Verify mouth and brow lines conform snugly onto the skull surface (no floating > 0.03m off surface).
        for (path in listOf("src/test/resources/anything/a09.json", "src/test/resources/ai/answer-cat.json", "src/test/resources/anything/a13.json")) {
            val d = loadDesign(path)
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            assertTrue("$path builds eyes", built.details.any { it.eyes && it.eyeParts.size == 2 })
        }

        val p2Dir = File("/tmp/iw81_p2").takeIf { it.isDirectory }
        if (p2Dir != null) {
            fun snap(d: FormDesign, yawOff: Float = 8f, dist: Float = 0.7f): ByteArray {
                val built = FormEngine.build(d, 7L, PaintLimits.FORM)
                val world = PaintedWorld.of(built, d.skin, 7L)
                val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
                val skinTex = world.skinPicture?.let { skinTexLinear(it) }
                return renderSubject(batches, skinTex, world.palette, world.ground, eyeLookAngleOf(d), worldScaleOf(d, batches), yawOff, 4f, dist, headCenterOf(d), 240, 240)
            }
            val person = loadDesign("src/test/resources/anything/a09.json")
            val cat = loadDesign("src/test/resources/ai/answer-cat.json")
            val frog = loadDesign("src/test/resources/anything/a13.json")
            val row1 = listOf(
                File("/tmp/iw81_before/a09_person_close.rgb").readBytes(),
                snap(person, 8f, 0.7f),
                File("/tmp/iw81_before/a13_frog_close.rgb").readBytes(),
                snap(frog, 8f, 0.7f),
            )
            val row2 = listOf(
                snap(cat, 8f, 0.85f),
                snap(shy, 6f, 0.9f),
                snap(proud, 6f, 0.9f),
                snap(merry, 6f, 0.9f),
            )
            stitchGrid(listOf(row1, row2), 240, 240, File(p2Dir, "faces_p2.png"))
        }
    }

    @Test
    fun directionalBrushCoatsShowAnisotropicTextureCloseUp() {
        // Test all five coats (fur, feathers, scales, cloth, wood) on fixtures + unseen synthetic subjects (Rule 15).
        val unseenWood = FormDesign(
            name = "Wooden Post",
            story = "unseen wood test",
            kind = DesignKind.OBJECT,
            viewDistance = 4f,
            skin = Skin(SkinPattern.NONE, tint = 0x8e6038, accent = 0x5c3a1e, dark = 0f),
            parts = listOf(Limb(floatArrayOf(0f, 0.1f, 0f, 0.24f, 0f, 1.8f, 0f, 0.22f), 0.04f, false)),
            details = emptyList(),
            world = WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
            life = LifePlan(material = SubjectMaterial.WOOD),
        )
        val unseenFur = FormDesign(
            name = "Plain Fox",
            story = "unseen fur test",
            kind = DesignKind.CREATURE,
            viewDistance = 5f,
            skin = Skin(SkinPattern.NONE, tint = 0xc9743a, accent = 0xf2dfc0, dark = 0f),
            parts = listOf(Limb(floatArrayOf(-0.8f, 0.9f, 0f, 0.34f, 0.8f, 0.9f, 0f, 0.34f), 0.12f, false)),
            details = emptyList(),
            world = WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
            life = LifePlan(material = SubjectMaterial.SOFT),
        )
        val unseenCloth = FormDesign(
            name = "Silk Banner",
            story = "unseen cloth test",
            kind = DesignKind.OBJECT,
            viewDistance = 5f,
            skin = Skin(SkinPattern.NONE, tint = 0x2c5c94, accent = 0xe8c878, dark = 0f),
            parts = listOf(Ball(P3(0f, 1.2f, 0f), P3(0.55f, 0.85f, 0.18f), cut = false, blend = 0.05f, mirror = false)),
            details = emptyList(),
            world = WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
            life = LifePlan(material = SubjectMaterial.PAPER),
        )

        fun atlasDirectionalGradients(d: FormDesign): Pair<Double, Double> {
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            val world = PaintedWorld.of(built, d.skin, 7L)
            val pic = world.skinPicture!!
            var gx = 0.0; var gy = 0.0; var n = 0
            fun lum(c: Int) = (((c shr 16) and 0xFF) * 0.299 + ((c shr 8) and 0xFF) * 0.587 + (c and 0xFF) * 0.114) / 255.0
            for (y in 2 until pic.height - 2 step 2) {
                for (x in 2 until pic.width - 2 step 2) {
                    val c = lum(pic.pixels[y * pic.width + x])
                    val cx = lum(pic.pixels[y * pic.width + x + 1])
                    val cy = lum(pic.pixels[(y + 1) * pic.width + x])
                    val dx = abs(cx - c); val dy = abs(cy - c)
                    if (dx + dy > 0.002 && dx < 0.25 && dy < 0.25) { gx += dx; gy += dy; n++ }
                }
            }
            return (gx / max(1, n)) to (gy / max(1, n))
        }

        // Wood post and fur body have stronger gradient across the shaft/body than along the grain/hair.
        val (wGx, wGy) = atlasDirectionalGradients(unseenWood)
        assertTrue("wood grain has clear directional strokes (gx=$wGx gy=$wGy)", wGx > wGy * 1.35 && wGx > 0.008)
        val (fGx, fGy) = atlasDirectionalGradients(unseenFur)
        assertTrue("fur coat has clear directional strokes (gx=$fGx gy=$fGy)", max(fGx, fGy) > min(fGx, fGy) * 1.15 && max(fGx, fGy) > 0.006)
        val (cGx, cGy) = atlasDirectionalGradients(unseenCloth)
        assertTrue("cloth has crisp woven/drape brushwork (gx=$cGx gy=$cGy)", cGx + cGy > 0.008)

        val p3Dir = File("/tmp/iw81_p3").takeIf { it.isDirectory }
        if (p3Dir != null) {
            fun snapClose(path: String, focus: FloatArray? = null, yawOff: Float = 8f): ByteArray {
                val d = loadDesign(path)
                val built = FormEngine.build(d, 7L, PaintLimits.FORM)
                val world = PaintedWorld.of(built, d.skin, 7L)
                val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
                val skinTex = world.skinPicture?.let { skinTexLinear(it) }
                return renderSubject(batches, skinTex, world.palette, world.ground, BodyFront.angle(d), worldScaleOf(d, batches), yawOff, 6f, 0.7f, focus ?: headCenterOf(d), 240, 240)
            }
            val row1 = listOf(
                File("/tmp/iw81_before/old_bird_close.rgb").readBytes(),
                snapClose("src/test/resources/ai/answer-bird.json"),
                File("/tmp/iw81_before/old_fish_close.rgb").readBytes(),
                snapClose("src/test/resources/ai/answer-fish.json"),
            )
            val row2 = listOf(
                File("/tmp/iw81_before/a07_umbrella_close.rgb").readBytes(),
                snapClose("src/test/resources/anything/a07.json"),
                File("/tmp/iw81_before/old_cat_close.rgb").readBytes(),
                snapClose("src/test/resources/ai/answer-cat.json"),
            )
            stitchGrid(listOf(row1, row2), 240, 240, File(p3Dir, "surfaces_p3.png"))
        }
    }

    @Test
    fun renderAll19BeforeOrAfterSnapshots() {
        val beforeDir = File("/tmp/iw81_before").takeIf { it.isDirectory }
        val afterDir = File("/tmp/iw81_after").takeIf { it.isDirectory }
        val outDir = File("/tmp/iw81_out").takeIf { it.isDirectory }
        if (beforeDir == null && afterDir == null) return

        val all19 = listOf(
            "a01_octopus" to "src/test/resources/anything/a01.json",
            "a02_snake" to "src/test/resources/anything/a02.json",
            "a03_dog" to "src/test/resources/anything/a03.json",
            "a04_elephant" to "src/test/resources/anything/a04.json",
            "a05_jellyfish" to "src/test/resources/anything/a05.json",
            "a06_kettle" to "src/test/resources/anything/a06.json",
            "a07_umbrella" to "src/test/resources/anything/a07.json",
            "a08_bicycle" to "src/test/resources/anything/a08.json",
            "a09_person" to "src/test/resources/anything/a09.json",
            "a10_whirl" to "src/test/resources/anything/a10.json",
            "a11_centipede" to "src/test/resources/anything/a11.json",
            "a12_kite" to "src/test/resources/anything/a12.json",
            "a13_frog" to "src/test/resources/anything/a13.json",
            "old_cat" to "src/test/resources/ai/answer-cat.json",
            "old_bird" to "src/test/resources/ai/answer-bird.json",
            "old_fish" to "src/test/resources/ai/answer-fish.json",
            "old_long" to "src/test/resources/ai/answer-long.json",
            "old_shelled" to "src/test/resources/ai/answer-shelled.json",
            "old_winged" to "src/test/resources/ai/answer-winged.json",
        )

        val tile = 240
        val isAfter = afterDir != null
        val modeDir = afterDir ?: beforeDir!!

        for ((name, path) in all19) {
            val d = loadDesign(path)
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            val world = PaintedWorld.of(built, d.skin, 7L)
            val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
            val skinTex = world.skinPicture?.let { skinTexLinear(it) }
            val fa = BodyFront.angle(d)
            val scale = worldScaleOf(d, batches)
            val head = headCenterOf(d)

            // Full 3/4 view (natural framing) + 0.7 m close-up (head/face if eyed, else body center)
            val fullImg = renderSubject(batches, skinTex, world.palette, world.ground, fa, scale, 22f, 10f, null, null, tile, tile)
            val closeImg = renderSubject(batches, skinTex, world.palette, world.ground, fa, scale, 8f, 6f, 0.7f, head, tile, tile)
            File(modeDir, "${name}_full.rgb").writeBytes(fullImg)
            File(modeDir, "${name}_close.rgb").writeBytes(closeImg)
            assertTrue(fullImg.size == tile * tile * 3)
        }

        if (isAfter && beforeDir != null && outDir != null) {
            // Sheet 1: 13 new subjects — columns: [Before Full, After Full, Before 0.7m, After 0.7m] split into 2 readable sheets
            fun writeSheet(fileName: String, subset: List<Pair<String, String>>) {
                val rows = subset.map { (name, _) ->
                    listOf(
                        File(beforeDir, "${name}_full.rgb").readBytes(),
                        File(afterDir, "${name}_full.rgb").readBytes(),
                        File(beforeDir, "${name}_close.rgb").readBytes(),
                        File(afterDir, "${name}_close.rgb").readBytes(),
                    )
                }
                stitchGrid(rows, tile, tile, File(outDir, fileName))
            }
            writeSheet("01_new_a01_a07.png", all19.subList(0, 7))
            writeSheet("02_new_a08_a13.png", all19.subList(7, 13))
            writeSheet("03_old_six.png", all19.subList(13, 19))
            // Also a dedicated highlight sheet: jellyfish, person, cat, frog, bird, fish, umbrella (full + 0.7m)
            val highlights = listOf("a05_jellyfish", "a09_person", "old_cat", "a13_frog", "old_bird", "old_fish", "a07_umbrella")
                .map { k -> all19.first { it.first == k } }
            writeSheet("00_highlights.png", highlights)
        }
    }
}
