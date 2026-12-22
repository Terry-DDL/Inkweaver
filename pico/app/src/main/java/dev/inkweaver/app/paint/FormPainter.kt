package dev.inkweaver.app.paint

import android.graphics.Bitmap
import dev.inkweaver.app.form.BuiltForm
import dev.inkweaver.app.form.DetailGroup
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormMesh
import dev.inkweaver.app.form.InflatedDrawing
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Temporary painter converting `FormEngine` outputs (`InflatedDrawing` and `BuiltForm`)
 * into `PaintedBatch` objects using the IW-10A blue-green painting utilities until IW-11B
 * supplies the full painted world kit.
 */
object FormPainter {
    private const val IVORY_HEX = 0xEBE2CF
    private const val MARKS_INK_HEX = 0x1A1816
    private val WORLD_OFFSET = BlueGreenWorldBuilder.SCULPTURE_WORLD_POS
    private val VIEWER_POS = BlueGreenWorldBuilder.VIEWER_POS

    private val IVORY_COLOR = hexToRgb(IVORY_HEX)
    private val INK_COLOR = InkPaintMath.COLOR_INK
    private val MONO_PAPER = InkPaintMath.MONO_PAPER

    /**
     * Paints an inflated user drawing into warm ivory with cool blue-green shading,
     * welded smooth-normal ink contour shell, crisp sumi marks, and a faint water reflection.
     */
    fun paintInflated(drawing: InflatedDrawing): List<PaintedBatch> {
        val batches = ArrayList<PaintedBatch>(4)
        val body = drawing.body
        if (body != null && body.triangleCount > 0) {
            val mesh = formMeshToPainted(body)
            val uvMesh = LookGateMeshUtils.projectDominantAxisUvs(mesh, scalePerMeter = 0.85f)
            val (colorVerts, inkVerts) = shadeIvoryPair(uvMesh)
            batches += PaintedBatch(
                texture = PaintTexture.GRAIN,
                layer = PaintLayer.SCULPTURE,
                positions = uvMesh.positions,
                uvs = uvMesh.uvs,
                colors = colorVerts,
                inkColors = inkVerts,
                indices = uvMesh.indices,
            )

            // Welded smooth-normal back-face ink contour shell
            val contourCol = LookGateMeshUtils.buildInkContourShell(
                source = mesh,
                baseThickness = 0.022f,
                noiseFreq = 1.6f,
                baseInkRgb = INK_COLOR,
                baseColorRgb = IVORY_COLOR,
                papRgb = InkPaintMath.COLOR_PAPER,
                viewerPos = VIEWER_POS,
                flipWinding = true,
                mistNear = 24f,
                mistFar = 95f,
            )
            val contourInk = LookGateMeshUtils.buildInkContourShell(
                source = mesh,
                baseThickness = 0.023f,
                noiseFreq = 1.6f,
                baseInkRgb = INK_COLOR,
                baseColorRgb = INK_COLOR,
                papRgb = MONO_PAPER,
                viewerPos = VIEWER_POS,
                flipWinding = true,
                mistNear = 24f,
                mistFar = 95f,
            )
            batches += PaintedBatch(
                texture = PaintTexture.SOLID,
                layer = PaintLayer.SCULPTURE,
                positions = contourCol.positions,
                uvs = contourCol.uvs,
                colors = linearizeRgbArray(contourCol.colors!!),
                inkColors = linearizeRgbArray(contourInk.colors!!),
                indices = contourCol.indices,
            )

            // Faint mirrored reflection on the calm water surface
            val reflCol = LookGateMeshUtils.buildQilinReflectionMesh(mesh, mono = false)
            val reflInk = LookGateMeshUtils.buildQilinReflectionMesh(mesh, mono = true)
            batches += PaintedBatch(
                texture = PaintTexture.SOLID,
                layer = PaintLayer.SCULPTURE,
                positions = reflCol.positions,
                uvs = reflCol.uvs,
                colors = linearizeRgbArray(reflCol.colors!!),
                inkColors = linearizeRgbArray(reflInk.colors!!),
                indices = reflCol.indices,
                transparent = true,
                twoSided = true,
            )
        }

        val marks = drawing.marks
        if (marks != null && marks.triangleCount > 0) {
            val mesh = formMeshToPainted(marks)
            val markColors = solidColorArray(mesh.vertexCount, MARKS_INK_HEX)
            batches += PaintedBatch(
                texture = PaintTexture.SOLID,
                layer = PaintLayer.SCULPTURE,
                positions = mesh.positions,
                uvs = mesh.uvs,
                colors = markColors,
                inkColors = markColors.copyOf(),
                indices = mesh.indices,
            )
        }

        return batches
    }

    /**
     * Paints a bundled `FormDesign` built via `FormEngine.build` using dominant-axis UVs,
     * the design's tint colour (or `SKIN` when patterned), ink contours, detail groups,
     * and a faint water reflection.
     */
    fun paintBuiltForm(design: FormDesign, built: BuiltForm): List<PaintedBatch> {
        val batches = ArrayList<PaintedBatch>(built.details.size + 4)
        val sculpture = built.sculpture
        if (sculpture != null && sculpture.mesh.triangleCount > 0) {
            val mesh = formMeshToPainted(sculpture.mesh)
            val uvMesh = LookGateMeshUtils.projectDominantAxisUvs(mesh, scalePerMeter = 1.0f)
            val tintRgb = hexToRgb(design.skin.tint)
            val useSkin = design.skin.pattern != SkinPattern.NONE
            val (colorVerts, inkVerts) = if (useSkin) {
                shadeLightOnlyPair(uvMesh)
            } else {
                shadeTintedPair(uvMesh, tintRgb)
            }
            batches += PaintedBatch(
                texture = if (useSkin) PaintTexture.SKIN else PaintTexture.GRAIN,
                layer = PaintLayer.SCULPTURE,
                positions = uvMesh.positions,
                uvs = uvMesh.uvs,
                colors = colorVerts,
                inkColors = inkVerts,
                indices = uvMesh.indices,
            )

            val contourCol = LookGateMeshUtils.buildInkContourShell(
                source = mesh,
                baseThickness = 0.020f,
                noiseFreq = 1.5f,
                baseInkRgb = INK_COLOR,
                baseColorRgb = tintRgb,
                papRgb = InkPaintMath.COLOR_PAPER,
                viewerPos = VIEWER_POS,
                flipWinding = true,
                mistNear = 24f,
                mistFar = 95f,
            )
            val contourInk = LookGateMeshUtils.buildInkContourShell(
                source = mesh,
                baseThickness = 0.022f,
                noiseFreq = 1.5f,
                baseInkRgb = INK_COLOR,
                baseColorRgb = INK_COLOR,
                papRgb = MONO_PAPER,
                viewerPos = VIEWER_POS,
                flipWinding = true,
                mistNear = 24f,
                mistFar = 95f,
            )
            batches += PaintedBatch(
                texture = PaintTexture.SOLID,
                layer = PaintLayer.SCULPTURE,
                positions = contourCol.positions,
                uvs = contourCol.uvs,
                colors = linearizeRgbArray(contourCol.colors!!),
                inkColors = linearizeRgbArray(contourInk.colors!!),
                indices = contourCol.indices,
            )

            val reflCol = LookGateMeshUtils.buildQilinReflectionMesh(mesh, mono = false)
            val reflInk = LookGateMeshUtils.buildQilinReflectionMesh(mesh, mono = true)
            batches += PaintedBatch(
                texture = PaintTexture.SOLID,
                layer = PaintLayer.SCULPTURE,
                positions = reflCol.positions,
                uvs = reflCol.uvs,
                colors = linearizeRgbArray(reflCol.colors!!),
                inkColors = linearizeRgbArray(reflInk.colors!!),
                indices = reflCol.indices,
                transparent = true,
                twoSided = true,
            )
        }

        for (group in built.details) {
            if (group.mesh.triangleCount > 0) {
                batches += paintDetailGroup(group)
            }
        }
        return batches
    }

    private fun paintDetailGroup(group: DetailGroup): PaintedBatch {
        val m = group.mesh
        val vc = m.vertexCount
        val uvs = FloatArray(vc * 2)
        val col = FloatArray(vc * 4)
        val ink = FloatArray(vc * 4)
        val lightDir = V3(0.32f, 0.72f, 0.62f).normalized()
        for (i in 0 until vc) {
            val nx = m.normals[i * 3]
            val ny = m.normals[i * 3 + 1]
            val nz = m.normals[i * 3 + 2]
            val ndl = (nx * lightDir.x + ny * lightDir.y + nz * lightDir.z).coerceIn(0f, 1f)
            val lit = if (group.eyes) 1.0f else (0.76f + 0.24f * ndl)
            val sr = (m.colors[i * 3] * lit).coerceIn(0f, 1f)
            val sg = (m.colors[i * 3 + 1] * lit).coerceIn(0f, 1f)
            val sb = (m.colors[i * 3 + 2] * lit).coerceIn(0f, 1f)
            col[i * 4] = Rgb.srgbToLinear(sr)
            col[i * 4 + 1] = Rgb.srgbToLinear(sg)
            col[i * 4 + 2] = Rgb.srgbToLinear(sb)
            col[i * 4 + 3] = 1f

            val lum = (0.299f * sr + 0.587f * sg + 0.114f * sb).coerceIn(0f, 1f)
            val mr = 0.08f + (MONO_PAPER.r - 0.08f) * lum
            val mg = 0.075f + (MONO_PAPER.g - 0.075f) * lum
            val mb = 0.070f + (MONO_PAPER.b - 0.070f) * lum
            ink[i * 4] = Rgb.srgbToLinear(mr)
            ink[i * 4 + 1] = Rgb.srgbToLinear(mg)
            ink[i * 4 + 2] = Rgb.srgbToLinear(mb)
            ink[i * 4 + 3] = 1f
        }
        return PaintedBatch(
            texture = PaintTexture.SOLID,
            layer = PaintLayer.SCULPTURE,
            positions = m.positions,
            uvs = uvs,
            colors = col,
            inkColors = ink,
            indices = m.indices,
            twoSided = true,
        )
    }

    private fun formMeshToPainted(m: FormMesh): PaintedMesh {
        val vc = m.vertexCount
        return PaintedMesh(
            positions = m.positions,
            normals = m.normals,
            uvs = FloatArray(vc * 2),
            colors = null,
            indices = m.indices,
        )
    }

    /** Warm ivory mineral wash with subtle cool blue-green shadow side and ink-on-paper pair. */
    private fun shadeIvoryPair(mesh: PaintedMesh): Pair<FloatArray, FloatArray> {
        val vc = mesh.vertexCount
        val col = FloatArray(vc * 4)
        val ink = FloatArray(vc * 4)
        val lightDir = V3(0.32f, 0.72f, 0.62f).normalized()
        for (i in 0 until vc) {
            val px = mesh.positions[i * 3]
            val py = mesh.positions[i * 3 + 1]
            val pz = mesh.positions[i * 3 + 2]
            val nx = mesh.normals[i * 3]
            val ny = mesh.normals[i * 3 + 1]
            val nz = mesh.normals[i * 3 + 2]
            val ndl = (nx * lightDir.x + ny * lightDir.y + nz * lightDir.z).coerceIn(0f, 1f)
            val shade = InkPaintMath.smoothstep(0.05f, 0.85f, ndl)
            val n = InkPaintMath.fb2(px * 1.4f + pz * 0.7f, py * 1.4f, 2, 19)
            val grain = 0.94f + 0.08f * n

            // Lit warm ivory -> subtle blue-green-tinted stone shadow
            val sr = (0.76f + (IVORY_COLOR.r - 0.76f) * shade) * grain
            val sg = (0.79f + (IVORY_COLOR.g - 0.79f) * shade) * grain
            val sb = (0.78f + (IVORY_COLOR.b - 0.78f) * shade) * grain
            col[i * 4] = Rgb.srgbToLinear(sr.coerceIn(0f, 1f))
            col[i * 4 + 1] = Rgb.srgbToLinear(sg.coerceIn(0f, 1f))
            col[i * 4 + 2] = Rgb.srgbToLinear(sb.coerceIn(0f, 1f))
            col[i * 4 + 3] = 1f

            // Pure black-ink wash on warm paper
            val mTone = 0.42f + 0.50f * shade + 0.05f * n
            val mr = 0.09f + (MONO_PAPER.r - 0.09f) * mTone
            val mg = 0.085f + (MONO_PAPER.g - 0.085f) * mTone
            val mb = 0.080f + (MONO_PAPER.b - 0.080f) * mTone
            ink[i * 4] = Rgb.srgbToLinear(mr.coerceIn(0f, 1f))
            ink[i * 4 + 1] = Rgb.srgbToLinear(mg.coerceIn(0f, 1f))
            ink[i * 4 + 2] = Rgb.srgbToLinear(mb.coerceIn(0f, 1f))
            ink[i * 4 + 3] = 1f
        }
        return col to ink
    }

    /** Tinted solid colour with deep blue-green shadow side (for untextured `FormDesign` skins). */
    private fun shadeTintedPair(mesh: PaintedMesh, base: Rgb): Pair<FloatArray, FloatArray> {
        val vc = mesh.vertexCount
        val col = FloatArray(vc * 4)
        val ink = FloatArray(vc * 4)
        val lightDir = V3(0.32f, 0.72f, 0.62f).normalized()
        for (i in 0 until vc) {
            val nx = mesh.normals[i * 3]
            val ny = mesh.normals[i * 3 + 1]
            val nz = mesh.normals[i * 3 + 2]
            val ndl = (nx * lightDir.x + ny * lightDir.y + nz * lightDir.z).coerceIn(0f, 1f)
            val shade = InkPaintMath.smoothstep(0.08f, 0.88f, ndl)
            val sr = (base.r * (0.48f + 0.52f * shade) + 0.05f * (1f - shade)).coerceIn(0f, 1f)
            val sg = (base.g * (0.56f + 0.44f * shade) + 0.06f * (1f - shade)).coerceIn(0f, 1f)
            val sb = (base.b * (0.64f + 0.36f * shade) + 0.08f * (1f - shade)).coerceIn(0f, 1f)
            col[i * 4] = Rgb.srgbToLinear(sr)
            col[i * 4 + 1] = Rgb.srgbToLinear(sg)
            col[i * 4 + 2] = Rgb.srgbToLinear(sb)
            col[i * 4 + 3] = 1f

            val mTone = 0.24f + 0.58f * shade
            ink[i * 4] = Rgb.srgbToLinear(0.09f + (MONO_PAPER.r - 0.09f) * mTone)
            ink[i * 4 + 1] = Rgb.srgbToLinear(0.085f + (MONO_PAPER.g - 0.085f) * mTone)
            ink[i * 4 + 2] = Rgb.srgbToLinear(0.080f + (MONO_PAPER.b - 0.080f) * mTone)
            ink[i * 4 + 3] = 1f
        }
        return col to ink
    }

    /** Light-only vertex colours multiplied with the generated `SKIN` texture. */
    private fun shadeLightOnlyPair(mesh: PaintedMesh): Pair<FloatArray, FloatArray> {
        val vc = mesh.vertexCount
        val col = FloatArray(vc * 4)
        val ink = FloatArray(vc * 4)
        val lightDir = V3(0.32f, 0.72f, 0.62f).normalized()
        for (i in 0 until vc) {
            val nx = mesh.normals[i * 3]
            val ny = mesh.normals[i * 3 + 1]
            val nz = mesh.normals[i * 3 + 2]
            val ndl = (nx * lightDir.x + ny * lightDir.y + nz * lightDir.z).coerceIn(0f, 1f)
            val shade = InkPaintMath.smoothstep(0.06f, 0.88f, ndl)
            val lr = 0.34f + 0.66f * shade
            val lg = 0.54f + 0.46f * shade
            val lb = 0.64f + 0.32f * shade
            col[i * 4] = Rgb.srgbToLinear(lr.coerceIn(0f, 1f))
            col[i * 4 + 1] = Rgb.srgbToLinear(lg.coerceIn(0f, 1f))
            col[i * 4 + 2] = Rgb.srgbToLinear(lb.coerceIn(0f, 1f))
            col[i * 4 + 3] = 1f

            val mTone = 0.42f + 0.52f * shade
            ink[i * 4] = Rgb.srgbToLinear(mTone)
            ink[i * 4 + 1] = Rgb.srgbToLinear((mTone * 0.98f).coerceIn(0f, 1f))
            ink[i * 4 + 2] = Rgb.srgbToLinear((mTone * 0.95f).coerceIn(0f, 1f))
            ink[i * 4 + 3] = 1f
        }
        return col to ink
    }

    private fun solidColorArray(vertexCount: Int, hex: Int): FloatArray {
        val c = hexToRgb(hex)
        val lr = Rgb.srgbToLinear(c.r)
        val lg = Rgb.srgbToLinear(c.g)
        val lb = Rgb.srgbToLinear(c.b)
        val out = FloatArray(vertexCount * 4)
        for (i in 0 until vertexCount) {
            out[i * 4] = lr
            out[i * 4 + 1] = lg
            out[i * 4 + 2] = lb
            out[i * 4 + 3] = 1f
        }
        return out
    }

    private fun linearizeRgbArray(srgb: FloatArray): FloatArray {
        val out = FloatArray(srgb.size)
        var i = 0
        while (i + 3 < srgb.size) {
            out[i] = Rgb.srgbToLinear(srgb[i].coerceIn(0f, 1f))
            out[i + 1] = Rgb.srgbToLinear(srgb[i + 1].coerceIn(0f, 1f))
            out[i + 2] = Rgb.srgbToLinear(srgb[i + 2].coerceIn(0f, 1f))
            out[i + 3] = srgb[i + 3].coerceIn(0f, 1f)
            i += 4
        }
        return out
    }

    fun hexToRgb(hex: Int): Rgb = Rgb(
        r = ((hex shr 16) and 0xFF) / 255f,
        g = ((hex shr 8) and 0xFF) / 255f,
        b = (hex and 0xFF) / 255f,
    )

    /**
     * Generates a compact `512x512` tileable sRGB skin texture from a [Skin] design
     * with subtle lit gain baked in so `UnlitMaterial` vertex colours multiply cleanly.
     */
    fun buildSkinBitmap(skin: Skin, w: Int = 512, h: Int = 512): Bitmap {
        val px = IntArray(w * h)
        val base = hexToRgb(skin.tint)
        val acc = hexToRgb(skin.accent)
        val gain = 1.08f
        val br = (base.r * gain).coerceIn(0f, 1f)
        val bg = (base.g * gain).coerceIn(0f, 1f)
        val bb = (base.b * gain).coerceIn(0f, 1f)
        val ar = (acc.r * gain).coerceIn(0f, 1f)
        val ag = (acc.g * gain).coerceIn(0f, 1f)
        val ab = (acc.b * gain).coerceIn(0f, 1f)

        for (y in 0 until h) {
            val v = y.toFloat() / h
            val rowOff = y * w
            for (x in 0 until w) {
                val u = x.toFloat() / w
                val pat = when (skin.pattern) {
                    SkinPattern.SCALES -> {
                        val row = floor(v * 5f).toInt()
                        val su = (u * 4f + (row and 1) * 0.5f).let { it - floor(it) } - 0.5f
                        val sv = (v * 5f).let { it - floor(it) } - 0.15f
                        val d = hypot(su * 1.15f, sv * 1.0f)
                        InkPaintMath.smoothstep(0.46f, 0.54f, d) * (1f - InkPaintMath.smoothstep(0.56f, 0.65f, d))
                    }
                    SkinPattern.STRIPES -> {
                        val s = 0.5f + 0.5f * sin((u * 6f + v * 2f) * Math.PI.toFloat() * 2f)
                        InkPaintMath.smoothstep(0.62f, 0.78f, s) * 0.85f
                    }
                    SkinPattern.FEATHERS -> {
                        val row = floor(v * 6f).toInt()
                        val su = (u * 5f + (row and 1) * 0.5f).let { it - floor(it) } - 0.5f
                        val sv = (v * 6f).let { it - floor(it) } - 0.3f
                        val d = hypot(su * 1.6f, sv * 0.85f)
                        InkPaintMath.smoothstep(0.38f, 0.48f, d) * (1f - InkPaintMath.smoothstep(0.49f, 0.58f, d))
                    }
                    SkinPattern.CLOUDS -> {
                        val n = InkPaintMath.fb2(u * 4f + 2f, v * 4f + 5f, 3, 29)
                        InkPaintMath.smoothstep(0.52f, 0.70f, n) * 0.80f
                    }
                    SkinPattern.LEIWEN -> {
                        val gu = abs(((u * 6f).let { it - floor(it) }) - 0.5f)
                        val gv = abs(((v * 6f).let { it - floor(it) }) - 0.5f)
                        val ring = maxOf(gu, gv)
                        (InkPaintMath.smoothstep(0.34f, 0.38f, ring) * (1f - InkPaintMath.smoothstep(0.42f, 0.46f, ring))) * 0.85f
                    }
                    SkinPattern.PLANKS -> {
                        val plank = (v * 8f).let { it - floor(it) }
                        val seam = InkPaintMath.smoothstep(0.0f, 0.06f, plank) * InkPaintMath.smoothstep(0.0f, 0.06f, 1f - plank)
                        (1f - seam) * 0.70f
                    }
                    SkinPattern.NONE -> 0f
                }
                val grain = 0.94f + 0.10f * InkPaintMath.n2(u * 18f, v * 18f, 13)
                val r = ((br + (ar - br) * pat) * grain).coerceIn(0f, 1f)
                val g = ((bg + (ag - bg) * pat) * grain).coerceIn(0f, 1f)
                val b = ((bb + (ab - bb) * pat) * grain).coerceIn(0f, 1f)
                px[rowOff + x] = (0xFF shl 24) or ((r * 255f).toInt() shl 16) or ((g * 255f).toInt() shl 8) or (b * 255f).toInt()
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }
}
