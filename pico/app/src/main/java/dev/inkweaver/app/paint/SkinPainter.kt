package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormMesh
import dev.inkweaver.app.form.Line
import dev.inkweaver.app.form.SculptField
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SubjectMaterial
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Pure-Kotlin ARGB texture atlas baked per subject so PICO and offline JVM tests render identical skin pixels. */
class SkinPicture(val width: Int, val height: Int, val pixels: IntArray)

/**
 * Bakes a painted body and organically masked dry-brush pattern into a single per-subject UV atlas (IW-65).
 *
 * Driven purely by 3D geometry, SDF occlusion, part radii, eyes, and limb distal fractions — never by species name.
 * Emits body and skinned detail meshes into one `PaintTexture.SKIN` batch with padded, non-overlapping atlas UVs.
 */
internal object SkinPainter {
    private const val ATLAS_SIZE = 640
    private const val CHART_PAD = 3
    private const val MIN_CHART_PX = 14
    private const val LIT_GAIN = 1.04f
    /** Vertices shaded between two looks at whether the build is still wanted. */
    private const val CHECK_EVERY = 256

    private class PartPigment(
        val hex: Int,
        val tint: FloatArray,
        val warmBelly: FloatArray,
        val cleanFace: FloatArray,
        val deepBack: FloatArray,
        val inkTint: FloatArray,
        val foldInk: FloatArray,
        val warmRed: Float,
        val value: Float,
    )

    /** Tactile close-up brush-stroke coat resolved purely from material, pattern, and geometry (IW-81 / IW-86). */
    private enum class SurfaceCoat {
        FUR, FEATHERS, SCALES, CLOTH, WOOD,
        GLAZE, METAL, GLASS, STONE, PAPER,
        SMOOTH,
    }

    private class PartMaterial(
        val pigment: PartPigment,
        val pattern: SkinPattern,
        val crispMaterial: Boolean,
        val coat: SurfaceCoat = SurfaceCoat.SMOOTH,
        val ownColor: Boolean = false,
    )

    private class CoatSeed(
        val ox: Float, val oy: Float, val oz: Float,
        val hueShift: Float,
        val backDepth: Float,
        val bellyLift: Float,
        val bellyHeightShift: Float,
        val dappleStrength: Float,
        val strandScale: Float,
    )

    private fun coatSeedOf(seed: Long): CoatSeed {
        var s = seed xor 0x517cc1b727220a95L
        fun nextUnit(): Float {
            s += -0x61c8864680b583ebL
            var z = s
            z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
            z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
            z = z xor (z ushr 31)
            return ((z ushr 40).toInt() and 0xFFFFFF) / 16777216f
        }
        return CoatSeed(
            ox = (nextUnit() - 0.5f) * 48f,
            oy = (nextUnit() - 0.5f) * 48f,
            oz = (nextUnit() - 0.5f) * 48f,
            hueShift = (nextUnit() - 0.5f) * 8f,
            backDepth = 0.56f + nextUnit() * 0.16f,
            bellyLift = 0.72f + nextUnit() * 0.12f,
            bellyHeightShift = (nextUnit() - 0.5f) * 0.10f,
            dappleStrength = 0.045f + nextUnit() * 0.050f,
            strandScale = 0.90f + nextUnit() * 0.22f,
        )
    }

    private class MeshChart(
        val mesh: FormMesh,
        val triIndices: IntArray, // flat triangle indices into `mesh.indices / 3`
        val triU: FloatArray,     // 3 floats per entry in `triIndices`
        val triV: FloatArray,
        val uMin: Float, val uMax: Float,
        val vMin: Float, val vMax: Float,
        val area3d: Float,
        val shape: SkinUv.Shape?, // null for planar skinned details
        val shapeIdx: Int,        // index in `shapes`, or -1 for planar skinned details
        val uScale: Float,
        val vScale: Float,
        val isDetail: Boolean,
        val detailColorHex: Int = -1,
        val detailRootX: Float = 0f, val detailRootY: Float = 0f, val detailRootZ: Float = 0f,
        val detailMaxDist: Float = 1f,
        /** Atlas texel-density multiplier: head/face and ears get extra room in the 640 atlas (IW-77). */
        val priority: Float = 1f,
        /** True when this chart sits as a paired ear flap/cone above or beside the head (IW-77). */
        val isEar: Boolean = false,
        val earCenterX: Float = 0f, val earCenterY: Float = 0f, val earCenterZ: Float = 0f,
        val earRadius: Float = 0.1f,
    ) {
        var rectX = 0; var rectY = 0; var rectW = MIN_CHART_PX; var rectH = MIN_CHART_PX
    }

    /** Bounding-boxed 2D polyline from the person's own drawing for fast atlas stroke distance lookup (IW-90). */
    private class DrawnStroke(
        val pts: FloatArray,
        val minX: Float, val maxX: Float,
        val minY: Float, val maxY: Float,
    )

    private class BodyMetrics(
        val minX: Float, val maxX: Float,
        val minY: Float, val maxY: Float,
        val minZ: Float, val maxZ: Float,
        val coreX: Float, val coreY: Float, val coreZ: Float,
        val torsoRadius: Float,
        val frontX: Float, val frontZ: Float,
        val eyes: List<FloatArray>,
        val maxEyeR: Float,
        val faceX: Float, val faceY: Float, val faceZ: Float,
        val faceR: Float,
        val isArchitectural: Boolean,
        val isCreature: Boolean,
        val faceColorHex: Int,
        val eyeMidX: Float, val eyeMidY: Float, val eyeMidZ: Float,
        val eyeRightX: Float, val eyeRightZ: Float,
        val eyeSpread: Float,
        val hasNose: Boolean,
        val noseX: Float, val noseY: Float, val noseZ: Float,
        val noseProj: Float,
        val pawTips: List<FloatArray>,
        val temperPlay: Float = 0.35f,
        val temperFear: Float = 0.25f,
        val temperAnger: Float = 0.15f,
        val subjectMaterial: SubjectMaterial = SubjectMaterial.SOFT,
        val isTranslucent: Boolean = false,
        val isDressed: Boolean = false,
        /** 0 for forward-facing eyes (human/cat/octopus), up to 1 for wide side-set eyes (bird/fish/elephant, IW-86). */
        val sideEyedAmt: Float = 0f,
        /** Painted front midline mouth line for creatures with a mouth cut or snoutless/blunt front and no explicit Line mouth (IW-90). */
        val hasMouthLine: Boolean = false,
        val mouthX: Float = 0f, val mouthY: Float = 0f, val mouthZ: Float = 0f,
        val mouthHalfW: Float = 0.14f,
        /** Person's own drawn 2D strokes painted into the stand-in skin atlas (IW-90). */
        val drawnStrokes: List<DrawnStroke> = emptyList(),
        val torsoMinY: Float = minY,
        val torsoMaxY: Float = maxY,
        val isUpright: Boolean = false,
        val coatSeed: CoatSeed = coatSeedOf(0L),
    ) {
        val height: Float = (maxY - minY).coerceAtLeast(0.1f)
        val torsoHeight: Float = (torsoMaxY - torsoMinY).coerceAtLeast(0.15f)
        val diag: Float = sqrt(
            (maxX - minX) * (maxX - minX) + height * height + (maxZ - minZ) * (maxZ - minZ),
        ).coerceAtLeast(0.2f)
    }

    private class VertexFields(
        val ao: FloatArray,
        val face: FloatArray,
        val limbTip: FloatArray,
        val nearColorSeam: BooleanArray,
    )

    private fun buildPigment(hex: Int, hueShiftDeg: Float = 0f): PartPigment {
        val rawTint = Painter.rgb(hex)
        val rawHsv = rgbToHsv(rawTint[0], rawTint[1], rawTint[2])
        val rawRedDist = min(rawHsv[0], 360f - rawHsv[0])
        val rawWarmRed = (1f - smoothstep(16f, 46f, rawRedDist)) * smoothstep(0.24f, 0.55f, rawHsv[1])
        val effectiveShift = hueShiftDeg * (1f - rawWarmRed * 0.75f)
        val shiftedH = if (effectiveShift != 0f && rawHsv[1] > 0.06f) (rawHsv[0] + effectiveShift + 360f) % 360f else rawHsv[0]
        val tint = if (shiftedH != rawHsv[0]) hsvToRgb(shiftedH, rawHsv[1], rawHsv[2]) else rawTint
        val hsv = floatArrayOf(shiftedH, rawHsv[1], rawHsv[2])
        val h = hsv[0]; val s = hsv[1]; val v = hsv[2]
        val isDark = smoothstep(0.42f, 0.16f, v)
        val redDist = min(h, 360f - h)
        val warmRed = (1f - smoothstep(16f, 46f, redDist)) * smoothstep(0.24f, 0.55f, s)
        val warmBelly = makeBellyPigment(tint, hsv, warmRed)
        val cleanFace = makeFacePigment(tint, hsv)
        // Chroma-preserving deepening: cinnabar deepens into luminous crimson rather than muddy brown;
        // dark pigments stay clear and readable instead of collapsing to black mud (IW-72 / IW-77).
        val deepH = if (warmRed > 0.25f) shiftHueToward(h, 354f, 6f * warmRed) else shiftHueToward(h, 224f, 4f)
        val deepS = (s * (1.10f + 0.08f * warmRed)).coerceIn(0f, 0.96f)
        val deepV = max(v * (0.76f + 0.12f * isDark), min(v, 0.16f))
        val deepBack = hsvToRgb(deepH, deepS, deepV)
        val foldH = if (warmRed > 0.25f) shiftHueToward(h, 350f, 8f * warmRed) else shiftHueToward(h, 226f, 8f)
        val foldS = (s * (1.08f + 0.10f * warmRed)).coerceIn(0f, 0.95f)
        val foldV = max(v * (0.58f + 0.16f * isDark), 0.16f)
        val foldInk = hsvToRgb(foldH, foldS, foldV)
        val inkS = (s * (0.86f + 0.10f * warmRed)).coerceIn(0f, 0.88f)
        val inkV = max(v * (0.44f + 0.14f * isDark), 0.13f)
        val inkTint = hsvToRgb(foldH, inkS, inkV)
        return PartPigment(hex, tint, warmBelly, cleanFace, deepBack, inkTint, foldInk, warmRed, v)
    }

    /** Diagnostic helper returning the primary body coat resolved for [design] (used by unit tests, IW-86). */
    internal fun primaryCoatName(design: FormDesign): String {
        val mat = design.effectiveLife().effectiveMaterial(design)
        val isTranslucent = PaintedWorld.isTranslucentSubject(design)
        val isCreature = design.kind == DesignKind.CREATURE
        val pat = design.skin.pattern
        val dummy = BodyMetrics(
            0f, 1f, 0f, 1f, 0f, 1f, 0.5f, 0.5f, 0.5f, 0.5f, 1f, 0f, emptyList(), 0.05f,
            0.5f, 0.5f, 0.5f, 0.3f, design.kind == DesignKind.OBJECT && pat == SkinPattern.PLANKS,
            isCreature, design.skin.tint, 0.5f, 0.5f, 0.5f, 0f, 1f, 0.2f, false, 0.5f, 0.5f, 0.5f, 0f,
            emptyList(), subjectMaterial = mat, isTranslucent = isTranslucent, isDressed = false,
        )
        return resolveCoat(pat, pat, design.skin.tint, 0.5f, crisp = !isCreature, isDetail = false, metrics = dummy).name
    }

    private fun colorDistance(hexA: Int, hexB: Int): Float {
        val a = Painter.rgb(hexA); val b = Painter.rgb(hexB)
        val dr = a[0] - b[0]; val dg = a[1] - b[1]; val db = a[2] - b[2]
        return sqrt(dr * dr + dg * dg + db * db)
    }

    private fun resolveCoat(
        pattern: SkinPattern,
        basePattern: SkinPattern,
        hex: Int,
        centerY: Float,
        crisp: Boolean,
        isDetail: Boolean,
        metrics: BodyMetrics,
    ): SurfaceCoat {
        val mat = metrics.subjectMaterial
        // Scales belong ONLY where the design explicitly asks for them (IW-86).
        if (pattern == SkinPattern.SCALES || (!crisp && basePattern == SkinPattern.SCALES)) return SurfaceCoat.SCALES
        if (pattern == SkinPattern.PLANKS) return SurfaceCoat.WOOD
        if (pattern == SkinPattern.FEATHERS || (!crisp && basePattern == SkinPattern.FEATHERS)) return SurfaceCoat.FEATHERS
        if (metrics.isTranslucent) return SurfaceCoat.GLASS
        when (mat) {
            SubjectMaterial.SHELL -> return SurfaceCoat.GLAZE
            SubjectMaterial.METAL -> return SurfaceCoat.METAL
            SubjectMaterial.STONE -> return SurfaceCoat.STONE
            SubjectMaterial.WOOD -> return SurfaceCoat.WOOD
            SubjectMaterial.PAPER -> return if (isDetail && metrics.isDressed) SurfaceCoat.CLOTH else SurfaceCoat.PAPER
            SubjectMaterial.WATER -> return SurfaceCoat.GLASS
            SubjectMaterial.AIR -> return if (metrics.isCreature) SurfaceCoat.FEATHERS else SurfaceCoat.PAPER
            SubjectMaterial.SOFT -> Unit
        }
        if (metrics.isDressed) {
            // Dressed figure: face/neck/hands stay clean smooth skin, crown hair gets fine strands, garments get cloth weave.
            if (hex == metrics.faceColorHex) return SurfaceCoat.SMOOTH
            if (centerY > metrics.eyeMidY + metrics.maxEyeR * 0.4f && metrics.eyes.isNotEmpty()) return SurfaceCoat.FUR
            return SurfaceCoat.CLOTH
        }
        if (isDetail && !metrics.isCreature) return SurfaceCoat.CLOTH
        if (metrics.isCreature) return SurfaceCoat.FUR
        return SurfaceCoat.SMOOTH
    }

    private fun resolveMaterials(
        shapes: List<SkinUv.Shape>,
        skin: Skin,
        metrics: BodyMetrics,
        cache: HashMap<Int, PartPigment>,
    ): Array<PartMaterial> {
        val seedHue = if (metrics.isCreature && !metrics.isArchitectural && !metrics.isDressed) metrics.coatSeed.hueShift else 0f
        fun pigmentOf(hex: Int, allowShift: Boolean) = cache.getOrPut(hex) {
            buildPigment(hex, if (allowShift) seedHue else 0f)
        }
        return Array(shapes.size) { i ->
            val s = shapes[i]
            val hex = s.color ?: skin.tint
            val ownColor = s.color != null && s.color != skin.tint
            val crisp = !metrics.isCreature || s.crispBoundary || (metrics.isDressed && s.blend <= 0.075f)
            val distinctPatch = ownColor && metrics.isCreature && colorDistance(hex, skin.tint) > 0.24f
            val pat = s.pattern ?: if (ownColor && (crisp || distinctPatch)) SkinPattern.NONE else skin.pattern
            val coat = resolveCoat(pat, skin.pattern, hex, s.centerY, ownColor && crisp, isDetail = false, metrics = metrics)
            PartMaterial(pigmentOf(hex, !crisp && !ownColor), pat, ownColor && crisp, coat, ownColor)
        }
    }

    /**
     * Packs all `PaintTexture.SKIN` solids (body sculpture + any skinned details) into one [SkinPicture] atlas,
     * emits their triangles into [target] with padded atlas UVs, and returns the baked [SkinPicture].
     */
    fun paintAndAdd(
        target: BatchBuffer,
        skinSolids: List<Pair<Solid, Paint>>,
        design: FormDesign,
        field: SculptField?,
        shapes: List<SkinUv.Shape>,
        skin: Skin,
        cancel: CancelCheck = CancelCheck.NEVER,
        seed: Long = 0L,
    ): SkinPicture? {
        if (skinSolids.isEmpty() || shapes.isEmpty()) return null
        val frontAngle = BodyFront.angle(design)
        val metrics = computeBodyMetrics(skinSolids.map { it.first.mesh }, design, shapes, frontAngle, seed)
        val charts = ArrayList<MeshChart>()
        val perSolidCharts = ArrayList<Pair<Pair<Solid, Paint>, List<MeshChart>>>(skinSolids.size)

        for (pair in skinSolids) {
            val solid = pair.first
            val m = solid.mesh
            val builtCharts = if (solid.detail) {
                buildDetailCharts(m, metrics)
            } else {
                buildBodyCharts(m, shapes, metrics)
            }
            charts += builtCharts
            perSolidCharts += pair to builtCharts
        }
        if (charts.isEmpty()) return null

        packCharts(charts, ATLAS_SIZE, ATLAS_SIZE)

        // Emit remapped UVs into the target batch (deduplicated per chart & original vertex so skinning stays watertight).
        val invW = 1f / ATLAS_SIZE
        val invH = 1f / ATLAS_SIZE
        for ((pair, sCharts) in perSolidCharts) {
            val m = pair.first.mesh
            val paint = pair.second
            val map = HashMap<Long, Int>(m.positions.size / 2)
            for ((chartIdx, ch) in sCharts.withIndex()) {
                val uSpan = (ch.uMax - ch.uMin).coerceAtLeast(1e-4f)
                val vSpan = (ch.vMax - ch.vMin).coerceAtLeast(1e-4f)
                val rw = (ch.rectW - 1).coerceAtLeast(1).toFloat()
                val rh = (ch.rectH - 1).coerceAtLeast(1).toFloat()
                val baseX = ch.rectX + 0.5f
                val baseY = ch.rectY + 0.5f
                for (ti in ch.triIndices.indices) {
                    val t = ch.triIndices[ti]
                    val c0 = emitChartVertex(target, map, m.positions, m.indices[t * 3], chartIdx, ch.triU[ti * 3], ch.triV[ti * 3], ch.uMin, uSpan, ch.vMin, vSpan, baseX, baseY, rw, rh, invW, invH, paint)
                    val c1 = emitChartVertex(target, map, m.positions, m.indices[t * 3 + 1], chartIdx, ch.triU[ti * 3 + 1], ch.triV[ti * 3 + 1], ch.uMin, uSpan, ch.vMin, vSpan, baseX, baseY, rw, rh, invW, invH, paint)
                    val c2 = emitChartVertex(target, map, m.positions, m.indices[t * 3 + 2], chartIdx, ch.triU[ti * 3 + 2], ch.triV[ti * 3 + 2], ch.uMin, uSpan, ch.vMin, vSpan, baseX, baseY, rw, rh, invW, invH, paint)
                    target.triangle(c0, c1, c2)
                }
            }
        }

        // Rasterize every chart into the ARGB atlas.
        val pixels = IntArray(ATLAS_SIZE * ATLAS_SIZE)
        val covered = ByteArray(ATLAS_SIZE * ATLAS_SIZE)
        val pigmentCache = HashMap<Int, PartPigment>()
        val seedHue = if (metrics.isCreature && !metrics.isArchitectural && !metrics.isDressed) metrics.coatSeed.hueShift else 0f
        val basePigment = pigmentCache.getOrPut(skin.tint) { buildPigment(skin.tint, seedHue) }
        val accent = Painter.rgb(skin.accent)
        val materials = resolveMaterials(shapes, skin, metrics, pigmentCache)
        val hasMultiPigment = materials.any { it.pigment.hex != skin.tint || it.pattern != skin.pattern }

        val fieldCache = HashMap<FormMesh, VertexFields>()
        for ((pair, sCharts) in perSolidCharts) {
            val solid = pair.first
            val m = solid.mesh
            val vf = fieldCache.getOrPut(m) {
                computeVertexFields(m, field, shapes, materials, hasMultiPigment, metrics, solid.detail, cancel)
            }
            for (ch in sCharts) {
                rasterizeChart(
                    pixels, covered, ATLAS_SIZE, ATLAS_SIZE, ch, vf,
                    metrics, skin, shapes, materials, hasMultiPigment, basePigment, pigmentCache, accent, cancel,
                )
            }
        }

        dilateGutter(pixels, covered, ATLAS_SIZE, ATLAS_SIZE, passes = 3, cancel = cancel, fallback = packArgb(
            (basePigment.tint[0] * LIT_GAIN).coerceIn(0f, 1f),
            (basePigment.tint[1] * LIT_GAIN).coerceIn(0f, 1f),
            (basePigment.tint[2] * LIT_GAIN).coerceIn(0f, 1f),
        ))
        return SkinPicture(ATLAS_SIZE, ATLAS_SIZE, pixels)
    }

    /** Vertex-colour equivalent for secondary subjects (`others` in `PaintedWorld`) that share no dedicated skin bitmap. */
    fun paintVertexColors(design: FormDesign, mesh: FormMesh, field: SculptField?, cancel: CancelCheck = CancelCheck.NEVER, seed: Long = 0L): FloatArray {
        val shapes = SkinUv.shapesFor(design)
        val frontAngle = BodyFront.angle(design)
        val metrics = computeBodyMetrics(listOf(mesh), design, shapes, frontAngle, seed)
        val skin = design.skin
        val pigmentCache = HashMap<Int, PartPigment>()
        val seedHue = if (metrics.isCreature && !metrics.isArchitectural && !metrics.isDressed) metrics.coatSeed.hueShift else 0f
        val basePigment = pigmentCache.getOrPut(skin.tint) { buildPigment(skin.tint, seedHue) }
        val accent = Painter.rgb(skin.accent)
        val materials = resolveMaterials(shapes, skin, metrics, pigmentCache)
        val hasMultiPigment = materials.any { it.pigment.hex != skin.tint || it.pattern != skin.pattern }
        val vf = computeVertexFields(mesh, field, shapes, materials, hasMultiPigment, metrics, isDetail = false, cancel = cancel)
        val pos = mesh.positions
        val norm = mesh.normals
        val out = FloatArray(pos.size)
        val rgb = FloatArray(3)
        val rgbAlt = FloatArray(3)
        val uv = FloatArray(2)
        val defaultMat = PartMaterial(basePigment, skin.pattern, false)
        for (v in 0 until pos.size / 3) {
            if (v % CHECK_EVERY == 0) cancel.check()
            val o = v * 3
            val px = pos[o]; val py = pos[o + 1]; val pz = pos[o + 2]
            val nx = norm[o]; val ny = norm[o + 1]; val nz = norm[o + 2]
            var u = px; var vv = py
            var bestIdx = -1
            if (shapes.isNotEmpty()) {
                var bestD = Float.MAX_VALUE
                for (si in shapes.indices) { val d = shapes[si].distance(px, py, pz); if (d < bestD) { bestD = d; bestIdx = si } }
                shapes[bestIdx].project(px, py, pz, uv); u = uv[0]; vv = uv[1]
            }
            val shape = if (bestIdx >= 0) shapes[bestIdx] else null
            val axisSign = shape?.flowAxisSign(metrics.frontX, metrics.frontZ, metrics.coreX, metrics.coreY, metrics.coreZ) ?: 1f
            if (hasMultiPigment && shapes.isNotEmpty()) {
                shadeMultiPart(
                    px, py, pz, nx, ny, nz, u, vv, 1f, 1f,
                    vf.ao[v], vf.face[v], vf.limbTip[v],
                    shape?.isLimbAxis == true, shape?.isAppendage == true, axisSign,
                    false, 0f, 0f, 0f, 0.1f,
                    metrics, shapes, materials, accent, rgb, rgbAlt,
                )
            } else {
                val mat = if (bestIdx >= 0) materials[bestIdx] else defaultMat
                shadeSurface(
                    px, py, pz, nx, ny, nz, u, vv, 1f, 1f,
                    vf.ao[v], vf.face[v], vf.limbTip[v], false,
                    shape?.isLimbAxis == true, shape?.isAppendage == true, axisSign,
                    false, 0f, 0f, 0f, 0.1f,
                    metrics, mat, accent, rgb,
                )
            }
            out[o] = rgb[0]; out[o + 1] = rgb[1]; out[o + 2] = rgb[2]
        }
        return out
    }

    private fun emitChartVertex(
        target: BatchBuffer,
        map: HashMap<Long, Int>,
        positions: FloatArray,
        origVert: Int,
        chartIdx: Int,
        u: Float, v: Float,
        uMin: Float, uSpan: Float,
        vMin: Float, vSpan: Float,
        baseX: Float, baseY: Float, rw: Float, rh: Float,
        invW: Float, invH: Float,
        paint: Paint,
    ): Int {
        val au = (baseX + ((u - uMin) / uSpan) * rw) * invW
        val av = (baseY + ((v - vMin) / vSpan) * rh) * invH
        // Quantize UV to 1/4096 inside the key so seam-split vertices stay separate while shared ones weld cleanly.
        val qU = (au * 4096f + 0.5f).toInt().toLong() and 0x1FFFL
        val qV = (av * 4096f + 0.5f).toInt().toLong() and 0x1FFFL
        val key = (origVert.toLong() shl 34) or (chartIdx.toLong() shl 26) or (qU shl 13) or qV
        return map.getOrPut(key) { target.vertex(positions, origVert, au, av, paint) }
    }

    private fun computeBodyMetrics(
        meshes: List<FormMesh>,
        design: FormDesign,
        shapes: List<SkinUv.Shape>,
        frontAngle: Float,
        seed: Long = 0L,
    ): BodyMetrics {
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (m in meshes) {
            val p = m.positions
            for (i in p.indices step 3) {
                minX = min(minX, p[i]); maxX = max(maxX, p[i])
                minY = min(minY, p[i + 1]); maxY = max(maxY, p[i + 1])
                minZ = min(minZ, p[i + 2]); maxZ = max(maxZ, p[i + 2])
            }
        }
        var wSum = 0f; var cx = 0f; var cy = 0f; var cz = 0f
        var maxR = 0.1f
        for (s in shapes) {
            val r = s.partRadius.coerceAtLeast(0.03f)
            if (r > maxR) maxR = r
            val w = r * r * r * if (s.isAppendage) 0.15f else 1f
            cx += s.centerX * w; cy += s.centerY * w; cz += s.centerZ * w; wSum += w
        }
        if (wSum > 1e-6f) { cx /= wSum; cy /= wSum; cz /= wSum }
        else { cx = (minX + maxX) * 0.5f; cy = (minY + maxY) * 0.5f; cz = (minZ + maxZ) * 0.5f }

        val fx = cos(frontAngle); val fz = sin(frontAngle)
        val eyes = ArrayList<FloatArray>()
        var maxEyeR = 0.05f
        var lookFwdSum = 0f; var lookCount = 0
        for (d in design.details) if (d is Eye) {
            if (d.radius > maxEyeR) maxEyeR = d.radius
            eyes += floatArrayOf(d.center.x, d.center.y, d.center.z)
            if (d.mirror) eyes += floatArrayOf(d.center.x, d.center.y, -d.center.z)
            val ll = sqrt(d.look.x * d.look.x + d.look.y * d.look.y + d.look.z * d.look.z).coerceAtLeast(1e-5f)
            val lx = d.look.x / ll; val lz = d.look.z / ll
            lookFwdSum += lx * fx + lz * fz; lookCount++
            if (d.mirror) { lookFwdSum += lx * fx - lz * fz; lookCount++ }
        }
        val avgEyeFwd = if (lookCount > 0) (lookFwdSum / lookCount).coerceIn(-1f, 1f) else 1f
        val sideEyedAmt = smoothstep(0.82f, 0.42f, avgEyeFwd)
        var faceX = cx; var faceY = cy; var faceZ = cz; var faceR = 0f
        var faceColorHex = design.skin.tint
        var ex = 0f; var ey = 0f; var ez = 0f
        if (eyes.isNotEmpty()) {
            for (e in eyes) { ex += e[0]; ey += e[1]; ez += e[2] }
            ex /= eyes.size; ey /= eyes.size; ez /= eyes.size
            var spread = 0f
            for (e in eyes) {
                val d = sqrt((e[0] - ex) * (e[0] - ex) + (e[1] - ey) * (e[1] - ey) + (e[2] - ez) * (e[2] - ez))
                if (d > spread) spread = d
            }
            faceR = max(spread * 1.45f + maxEyeR * 2.8f, maxR * 0.62f).coerceIn(0.22f, (maxY - minY).coerceAtLeast(0.4f) * 0.55f)
            faceX = ex + fx * faceR * 0.16f
            faceY = ey - faceR * 0.16f
            faceZ = ez + fz * faceR * 0.16f
            if (shapes.isNotEmpty()) {
                var bestS = shapes[0]; var bestD = Float.MAX_VALUE
                for (s in shapes) {
                    val d = s.distance(ex, ey, ez)
                    if (d < bestD) { bestD = d; bestS = s }
                }
                faceColorHex = bestS.color ?: design.skin.tint
            }
        }
        val arch = design.kind == DesignKind.OBJECT && design.skin.pattern == SkinPattern.PLANKS
        val isCreature = design.kind == DesignKind.CREATURE

        // Geometric eye frame, nose tip, and grounded paw tips for close-up facial/claw painting (IW-77).
        var eyeMidX = faceX; var eyeMidY = faceY; var eyeMidZ = faceZ
        var eyeRightX = -fz; var eyeRightZ = fx
        var eyeSpread = maxEyeR * 2.5f
        var hasNose = false
        var noseX = faceX; var noseY = faceY; var noseZ = faceZ; var noseProj = 0f
        if (isCreature && eyes.size >= 2) {
            eyeMidX = ex; eyeMidY = ey; eyeMidZ = ez
            val e0 = eyes[0]; val e1 = eyes[1]
            var rx = e1[0] - e0[0]; var rz = e1[2] - e0[2]
            val sp = sqrt(rx * rx + (e1[1] - e0[1]) * (e1[1] - e0[1]) + rz * rz)
            if (sp > 0.04f) {
                eyeSpread = sp
                val rProj = rx * fx + rz * fz
                rx -= rProj * fx; rz -= rProj * fz
                val rl = sqrt(rx * rx + rz * rz)
                if (rl > 1e-4f) { eyeRightX = rx / rl; eyeRightZ = rz / rl }
            }
            // Find the frontmost midline surface vertex just below the eye line -> nose / beak / muzzle tip.
            if (design.drawnLines.isEmpty()) {
                val eyeFwd = eyeMidX * fx + eyeMidZ * fz
                val maxLat = max(eyeSpread * 0.38f, maxEyeR * 1.15f)
                val minDy = -max(eyeSpread * 1.15f, faceR * 0.85f)
                val maxDy = maxEyeR * 0.55f
                var bestFwd = -Float.MAX_VALUE
                for (m in meshes) {
                    val p = m.positions
                    val n = m.normals
                    for (i in p.indices step 3) {
                        val px = p[i]; val py = p[i + 1]; val pz = p[i + 2]
                        val dy = py - eyeMidY
                        if (dy < minDy || dy > maxDy) continue
                        val lat = abs((px - eyeMidX) * eyeRightX + (pz - eyeMidZ) * eyeRightZ)
                        if (lat > maxLat) continue
                        val fwd = px * fx + pz * fz - eyeFwd
                        val nFwd = n[i] * fx + n[i + 2] * fz
                        if (nFwd > 0.25f && fwd > -faceR * 0.35f && fwd < faceR * 1.8f) {
                            val score = fwd - lat * 0.65f - abs(dy + eyeSpread * 0.35f) * 0.12f
                            if (score > bestFwd) {
                                bestFwd = score; noseX = px; noseY = py; noseZ = pz; noseProj = fwd; hasNose = true
                            }
                        }
                    }
                }
            }
        }
        // Detect grounded paw/foot tips from limb appendages reaching near minY.
        val pawTips = ArrayList<FloatArray>()
        if (isCreature) {
            val groundBand = minY + (maxY - minY).coerceAtLeast(0.2f) * 0.14f
            for (s in shapes) {
                if (!s.isAppendage) continue
                // Find the lowest frontmost point belonging to this appendage across meshes.
                var bestScore = Float.MAX_VALUE
                var bx = 0f; var by = 0f; var bz = 0f; var found = false
                for (m in meshes) {
                    val p = m.positions
                    for (i in p.indices step 3) {
                        val py = p[i + 1]
                        if (py > groundBand) continue
                        val d = s.distance(p[i], py, p[i + 2])
                        if (d < 0.08f) {
                            val score = py - (p[i] * fx + p[i + 2] * fz) * 0.25f
                            if (score < bestScore) {
                                bestScore = score; bx = p[i]; by = py; bz = p[i + 2]; found = true
                            }
                        }
                    }
                }
                if (found) pawTips += floatArrayOf(bx, by, bz, s.partRadius.coerceIn(0.05f, 0.28f))
            }
        }
        // Detect a painted front mouth line anchor when a creature has a horizontal mouth cut (e.g. fish)
        // or a blunt snoutless face without an explicit Line mouth detail (IW-90).
        var hasMouthLine = false
        var mouthX = noseX; var mouthY = noseY; var mouthZ = noseZ
        var mouthHalfW = 0.14f
        if (isCreature && eyes.size >= 2 && design.drawnLines.isEmpty()) {
            val hasExplicitMouthLine = design.details.filterIsInstance<Line>().any { ln ->
                if (ln.mirror || ln.points.size !in 2..7) return@any false
                val p0 = ln.points.first(); val p1 = ln.points.last()
                val closed = sqrt((p0.x - p1.x) * (p0.x - p1.x) + (p0.y - p1.y) * (p0.y - p1.y) + (p0.z - p1.z) * (p0.z - p1.z)) < 0.04f
                if (closed) return@any false
                val mid = ln.points[ln.points.size / 2]
                val dy = mid.y - eyeMidY
                val lat = abs((mid.x - eyeMidX) * eyeRightX + (mid.z - eyeMidZ) * eyeRightZ)
                dy < -maxEyeR * 0.45f && dy > -faceR * 1.6f && lat < max(eyeSpread * 0.65f, maxEyeR * 2.2f)
            }
            if (!hasExplicitMouthLine) {
                val mouthCut = design.parts.filterIsInstance<Ball>().firstOrNull { b ->
                    b.cut && !b.mirror && b.radii.y < max(b.radii.x, b.radii.z) * 0.55f &&
                        b.center.y < eyeMidY &&
                        abs((b.center.x - eyeMidX) * eyeRightX + (b.center.z - eyeMidZ) * eyeRightZ) < max(eyeSpread * 0.60f, maxEyeR * 2.5f)
                }
                if (mouthCut != null) {
                    // Anchor onto the frontmost midline surface vertex at the mouth cut's height so the painted mouth
                    // sits right on the visible front lip & groove (IW-90).
                    var bestScore = -Float.MAX_VALUE
                    var bx = mouthCut.center.x; var by = mouthCut.center.y; var bz = mouthCut.center.z
                    val cutLatR = abs(eyeRightX) * mouthCut.radii.x + abs(eyeRightZ) * mouthCut.radii.z
                    val maxLatM = max(cutLatR * 0.45f, 0.14f)
                    for (m in meshes) {
                        val p = m.positions; val n = m.normals
                        for (i in p.indices step 3) {
                            val nFwd = n[i] * fx + n[i + 2] * fz
                            if (nFwd < 0.25f) continue
                            val px = p[i]; val py = p[i + 1]; val pz = p[i + 2]
                            val dy = abs(py - mouthCut.center.y)
                            if (dy > max(mouthCut.radii.y * 2.8f, 0.18f)) continue
                            val lat = abs((px - eyeMidX) * eyeRightX + (pz - eyeMidZ) * eyeRightZ)
                            if (lat > maxLatM) continue
                            val fwd = (px - eyeMidX) * fx + (pz - eyeMidZ) * fz
                            val score = fwd - dy * 1.4f - lat * 1.2f
                            if (score > bestScore) { bestScore = score; bx = px; by = py; bz = pz }
                        }
                    }
                    hasMouthLine = true
                    mouthX = bx; mouthY = by; mouthZ = bz
                    val maxHalfWidth = eyeSpread * 0.65f
                    mouthHalfW = max(cutLatR * 0.92f, maxEyeR * 1.65f).coerceIn(min(0.09f, maxHalfWidth), maxHalfWidth)
                } else if (hasNose && noseProj < max(eyeSpread * 1.05f, faceR * 1.1f)) {
                    // Snoutless / blunt-muzzle creature without an explicit mouth line or long protruding beak/trunk.
                    val targetY = eyeMidY - max(eyeSpread * 0.52f, maxEyeR * 2.0f)
                    var bestScore = Float.MAX_VALUE
                    var bx = noseX; var by = targetY; var bz = noseZ
                    var found = false
                    for (m in meshes) {
                        val p = m.positions; val n = m.normals
                        for (i in p.indices step 3) {
                            val nFwd = n[i] * fx + n[i + 2] * fz
                            if (nFwd < 0.35f) continue
                            val px = p[i]; val py = p[i + 1]; val pz = p[i + 2]
                            val dy = py - targetY
                            if (abs(dy) > max(eyeSpread * 0.45f, 0.25f)) continue
                            val lat = abs((px - eyeMidX) * eyeRightX + (pz - eyeMidZ) * eyeRightZ)
                            if (lat > max(eyeSpread * 0.32f, maxEyeR * 1.1f)) continue
                            val fwd = (px - eyeMidX) * fx + (pz - eyeMidZ) * fz
                            if (fwd < -faceR * 0.2f || fwd > faceR * 1.6f) continue
                            val score = dy * dy * 2.5f + lat * lat * 3f - fwd * 0.35f
                            if (score < bestScore) { bestScore = score; bx = px; by = py; bz = pz; found = true }
                        }
                    }
                    if (found) {
                        hasMouthLine = true
                        mouthX = bx; mouthY = by; mouthZ = bz
                        mouthHalfW = max(eyeSpread * 0.26f, maxEyeR * 1.25f).coerceIn(0.07f, 0.22f)
                    }
                }
            }
        }
        val drawnStrokes = if (design.drawnLines.isEmpty()) emptyList() else design.drawnLines.mapNotNull { pts ->
            if (pts.size < 4) return@mapNotNull null
            var loX = Float.MAX_VALUE; var hiX = -Float.MAX_VALUE
            var loY = Float.MAX_VALUE; var hiY = -Float.MAX_VALUE
            var i = 0
            while (i + 1 < pts.size) {
                val px = pts[i]; val py = pts[i + 1]
                if (px < loX) loX = px; if (px > hiX) hiX = px
                if (py < loY) loY = py; if (py > hiY) hiY = py
                i += 2
            }
            DrawnStroke(pts, loX, hiX, loY, hiY)
        }
        val lt = design.effectiveLife().effectiveTemper()
        val subjectMaterial = design.effectiveLife().effectiveMaterial(design)
        val isTranslucent = PaintedWorld.isTranslucentSubject(design)
        val isDressed = isCreature && eyes.isNotEmpty() && faceColorHex != design.skin.tint
        // Compute non-appendage torso vertical bounds so back/belly countershading stays anchored to the
        // actual body even on very long-legged or legless beings (IW-107b).
        var torsoMinY = Float.MAX_VALUE; var torsoMaxY = -Float.MAX_VALUE
        var minFwd = Float.MAX_VALUE; var maxFwd = -Float.MAX_VALUE
        for (s in shapes) {
            if (s.isAppendage) continue
            if (s.minY < torsoMinY) torsoMinY = s.minY
            if (s.maxY > torsoMaxY) torsoMaxY = s.maxY
            val sf = s.centerX * fx + s.centerZ * fz
            if (sf - s.partRadius < minFwd) minFwd = sf - s.partRadius
            if (sf + s.partRadius > maxFwd) maxFwd = sf + s.partRadius
        }
        if (torsoMinY >= torsoMaxY) { torsoMinY = minY; torsoMaxY = maxY }
        val torsoDepth = if (maxFwd > minFwd) (maxFwd - minFwd) else max(maxX - minX, maxZ - minZ).coerceAtLeast(0.2f)
        val isUpright = (torsoMaxY - torsoMinY) > torsoDepth * 1.35f
        return BodyMetrics(
            minX, maxX, minY, maxY, minZ, maxZ, cx, cy, cz, maxR, fx, fz, eyes, maxEyeR,
            faceX, faceY, faceZ, faceR, arch, isCreature, faceColorHex,
            eyeMidX, eyeMidY, eyeMidZ, eyeRightX, eyeRightZ, eyeSpread,
            hasNose, noseX, noseY, noseZ, noseProj, pawTips,
            temperPlay = lt.play, temperFear = lt.fear, temperAnger = lt.anger,
            subjectMaterial = subjectMaterial, isTranslucent = isTranslucent, isDressed = isDressed,
            sideEyedAmt = sideEyedAmt,
            hasMouthLine = hasMouthLine, mouthX = mouthX, mouthY = mouthY, mouthZ = mouthZ, mouthHalfW = mouthHalfW,
            drawnStrokes = drawnStrokes,
            torsoMinY = torsoMinY, torsoMaxY = torsoMaxY, isUpright = isUpright,
            coatSeed = coatSeedOf(seed),
        )
    }

    private fun buildBodyCharts(mesh: FormMesh, shapes: List<SkinUv.Shape>, metrics: BodyMetrics): List<MeshChart> {
        val triPart = SkinUv.assignTriangleParts(mesh.positions, mesh.indices, shapes)
        val byPart = Array(shapes.size) { ArrayList<Int>() }
        for (t in triPart.indices) byPart[triPart[t]].add(t)

        val uvScratch = FloatArray(2)
        val uArr = FloatArray(3); val vArr = FloatArray(3)
        val pos = mesh.positions
        val idx = mesh.indices
        val out = ArrayList<MeshChart>(shapes.size)

        for (pid in shapes.indices) {
            val tris = byPart[pid]
            if (tris.isEmpty()) continue
            val shape = shapes[pid]
            val tiles = shape.tiles
            val halfTiles = tiles * 0.5f
            val tIdx = IntArray(tris.size)
            val tU = FloatArray(tris.size * 3)
            val tV = FloatArray(tris.size * 3)
            var uMin = Float.MAX_VALUE; var uMax = -Float.MAX_VALUE
            var vMin = Float.MAX_VALUE; var vMax = -Float.MAX_VALUE
            var area3d = 0f

            for (k in tris.indices) {
                val t = tris[k]
                tIdx[k] = t
                val base = t * 3
                val i0 = idx[base]; val i1 = idx[base + 1]; val i2 = idx[base + 2]
                val ax = pos[i0 * 3]; val ay = pos[i0 * 3 + 1]; val az = pos[i0 * 3 + 2]
                val bx = pos[i1 * 3]; val by = pos[i1 * 3 + 1]; val bz = pos[i1 * 3 + 2]
                val cx = pos[i2 * 3]; val cy = pos[i2 * 3 + 1]; val cz = pos[i2 * 3 + 2]
                val ux = bx - ax; val uy = by - ay; val uz = bz - az
                val vx = cx - ax; val vy = cy - ay; val vz = cz - az
                val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
                area3d += 0.5f * sqrt(nx * nx + ny * ny + nz * nz)

                for (c in 0..2) {
                    val vi = idx[base + c]
                    shape.project(pos[vi * 3], pos[vi * 3 + 1], pos[vi * 3 + 2], uvScratch)
                    uArr[c] = uvScratch[0]; vArr[c] = uvScratch[1]
                }
                val triUMin = min(uArr[0], min(uArr[1], uArr[2]))
                val triUMax = max(uArr[0], max(uArr[1], uArr[2]))
                val unwrap = shape.wrapsU && (triUMax - triUMin > halfTiles)
                for (c in 0..2) {
                    var uu = uArr[c]
                    if (unwrap && c > 0) {
                        val d = uArr[c] - uArr[0]
                        if (d > halfTiles) uu -= tiles else if (d < -halfTiles) uu += tiles
                    }
                    val vv = vArr[c]
                    tU[k * 3 + c] = uu; tV[k * 3 + c] = vv
                    if (uu < uMin) uMin = uu; if (uu > uMax) uMax = uu
                    if (vv < vMin) vMin = vv; if (vv > vMax) vMax = vv
                }
            }
            // Vary pattern size across the body: bolder on thick torso, finer on narrower flanks/limbs,
            // keeping integer wrap counts on U so wrap seams remain invisible.
            val rRatio = (shape.partRadius / metrics.torsoRadius.coerceAtLeast(0.1f)).coerceIn(0.22f, 1.25f)
            val rawScale = (1.52f - 0.72f * rRatio).coerceIn(0.76f, 1.48f)
            val uScale = if (shape.wrapsU && tiles > 0) {
                max(1, (tiles * rawScale + 0.5f).toInt()).toFloat() / tiles.toFloat()
            } else rawScale
            val earInfo = classifyHeadOrEar(
                shape.centerX, shape.centerY, shape.centerZ, shape.partRadius,
                isDetail = false, metrics = metrics,
            )
            out += MeshChart(
                mesh = mesh, triIndices = tIdx, triU = tU, triV = tV,
                uMin = uMin, uMax = uMax, vMin = vMin, vMax = vMax,
                area3d = area3d.coerceAtLeast(1e-4f), shape = shape, shapeIdx = pid,
                uScale = uScale, vScale = rawScale, isDetail = false,
                priority = earInfo.first, isEar = earInfo.second,
                earCenterX = shape.centerX, earCenterY = shape.centerY, earCenterZ = shape.centerZ,
                earRadius = shape.partRadius.coerceAtLeast(0.06f),
            )
        }
        return out
    }

    /**
     * Classifies a chart as head/face (high atlas density) or paired ear (warm inner ear + higher density)
     * purely from 3D proximity to the eyes and face frame (IW-77).
     */
    private fun classifyHeadOrEar(
        cx: Float, cy: Float, cz: Float, partRadius: Float, isDetail: Boolean, metrics: BodyMetrics,
    ): Pair<Float, Boolean> {
        if (!metrics.isCreature || metrics.eyes.isEmpty() || metrics.faceR <= 0.05f) return 1f to false
        val dx = cx - metrics.eyeMidX
        val dy = cy - metrics.eyeMidY
        val dz = cz - metrics.eyeMidZ
        val dEyes = sqrt(dx * dx + dy * dy + dz * dz)
        val lat = abs(dx * metrics.eyeRightX + dz * metrics.eyeRightZ)
        val fwd = dx * metrics.frontX + dz * metrics.frontZ
        // Head / face chart: overlaps or closely surrounds the eyes.
        var minEyeDist = Float.MAX_VALUE
        for (e in metrics.eyes) {
            val ed = sqrt((cx - e[0]) * (cx - e[0]) + (cy - e[1]) * (cy - e[1]) + (cz - e[2]) * (cz - e[2]))
            if (ed < minEyeDist) minEyeDist = ed
        }
        val isEar = lat > metrics.eyeSpread * 0.44f &&
            dEyes < metrics.faceR * 2.55f &&
            dy > -metrics.faceR * 0.42f &&
            fwd < metrics.faceR * 0.45f &&
            (isDetail || partRadius < metrics.faceR * 0.92f)
        if (isEar) return 1.85f to true
        // One eye-radius of slack. More than that reaches a torso when the eyes sit on stalks.
        if (!isDetail && minEyeDist < partRadius + metrics.maxEyeR) return 3.2f to false
        return 1f to false
    }

    private fun buildDetailCharts(mesh: FormMesh, metrics: BodyMetrics): List<MeshChart> {
        val pos = mesh.positions
        val norm = mesh.normals
        val idx = mesh.indices
        val vc = pos.size / 3
        val parent = IntArray(vc) { it }
        fun find(x0: Int): Int {
            var x = x0
            while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }
            return x
        }
        fun union(a: Int, b: Int) {
            val ra = find(a); val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }
        for (t in idx.indices step 3) {
            val a = idx[t]; val b = idx[t + 1]; val c = idx[t + 2]
            if (a < vc && b < vc && c < vc) { union(a, b); union(a, c) }
        }
        val compTris = LinkedHashMap<Int, ArrayList<Int>>()
        for (t in 0 until idx.size / 3) {
            compTris.getOrPut(find(idx[t * 3])) { ArrayList() }.add(t)
        }
        val out = ArrayList<MeshChart>(compTris.size)
        for ((_, tris) in compTris) {
            var nxSum = 0f; var nySum = 0f; var nzSum = 0f
            var ox = Float.MAX_VALUE; var oy = Float.MAX_VALUE; var oz = Float.MAX_VALUE
            var rootX = 0f; var rootY = 0f; var rootZ = 0f; var bestRootD2 = Float.MAX_VALUE
            for (t in tris) {
                for (c in 0..2) {
                    val vi = idx[t * 3 + c] * 3
                    nxSum += norm[vi]; nySum += norm[vi + 1]; nzSum += norm[vi + 2]
                    val px = pos[vi]; val py = pos[vi + 1]; val pz = pos[vi + 2]
                    if (px < ox) ox = px; if (py < oy) oy = py; if (pz < oz) oz = pz
                    val d2 = (px - metrics.coreX) * (px - metrics.coreX) +
                        (py - metrics.coreY) * (py - metrics.coreY) +
                        (pz - metrics.coreZ) * (pz - metrics.coreZ)
                    if (d2 < bestRootD2) { bestRootD2 = d2; rootX = px; rootY = py; rootZ = pz }
                }
            }
            val nl = sqrt(nxSum * nxSum + nySum * nySum + nzSum * nzSum)
            val nx = if (nl > 1e-4f) nxSum / nl else 0f
            val ny = if (nl > 1e-4f) nySum / nl else 0f
            val nz = if (nl > 1e-4f) nzSum / nl else 1f
            val ax = if (abs(ny) < 0.8f) 0f else 1f
            val ay = if (abs(ny) < 0.8f) 1f else 0f
            val ux0 = ay * nz; val uy0 = -ax * nz; val uz0 = ax * ny - ay * nx
            val ul = sqrt(ux0 * ux0 + uy0 * uy0 + uz0 * uz0).coerceAtLeast(1e-5f)
            val ux = ux0 / ul; val uy = uy0 / ul; val uz = uz0 / ul
            val vx = ny * uz - nz * uy; val vy = nz * ux - nx * uz; val vz = nx * uy - ny * ux

            val tIdx = IntArray(tris.size)
            val tU = FloatArray(tris.size * 3)
            val tV = FloatArray(tris.size * 3)
            var uMin = Float.MAX_VALUE; var uMax = -Float.MAX_VALUE
            var vMin = Float.MAX_VALUE; var vMax = -Float.MAX_VALUE
            var area3d = 0f; var maxRootDist = 0.1f
            for (k in tris.indices) {
                val t = tris[k]
                tIdx[k] = t
                val base = t * 3
                val i0 = idx[base] * 3; val i1 = idx[base + 1] * 3; val i2 = idx[base + 2] * 3
                val ex1 = pos[i1] - pos[i0]; val ey1 = pos[i1 + 1] - pos[i0 + 1]; val ez1 = pos[i1 + 2] - pos[i0 + 2]
                val ex2 = pos[i2] - pos[i0]; val ey2 = pos[i2 + 1] - pos[i0 + 1]; val ez2 = pos[i2 + 2] - pos[i0 + 2]
                val cnx = ey1 * ez2 - ez1 * ey2; val cny = ez1 * ex2 - ex1 * ez2; val cnz = ex1 * ey2 - ey1 * ex2
                area3d += 0.5f * sqrt(cnx * cnx + cny * cny + cnz * cnz)
                for (c in 0..2) {
                    val vi = idx[base + c] * 3
                    val dx = pos[vi] - ox; val dy = pos[vi + 1] - oy; val dz = pos[vi + 2] - oz
                    val uu = dx * ux + dy * uy + dz * uz
                    val vv = dx * vx + dy * vy + dz * vz
                    tU[k * 3 + c] = uu; tV[k * 3 + c] = vv
                    if (uu < uMin) uMin = uu; if (uu > uMax) uMax = uu
                    if (vv < vMin) vMin = vv; if (vv > vMax) vMax = vv
                    val rd = sqrt((pos[vi] - rootX) * (pos[vi] - rootX) + (pos[vi + 1] - rootY) * (pos[vi + 1] - rootY) + (pos[vi + 2] - rootZ) * (pos[vi + 2] - rootZ))
                    if (rd > maxRootDist) maxRootDist = rd
                }
            }
            var detailHex = -1
            if (tris.isNotEmpty() && mesh.colors.size >= vc * 3) {
                val vi0 = idx[tris[0] * 3] * 3
                val dr = (mesh.colors[vi0].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                val dg = (mesh.colors[vi0 + 1].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                val db = (mesh.colors[vi0 + 2].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                detailHex = (dr shl 16) or (dg shl 8) or db
            }
            var cxSum = 0f; var cySum = 0f; var czSum = 0f; var vTotal = 0
            for (t in tris) for (c in 0..2) {
                val vi = idx[t * 3 + c] * 3
                cxSum += pos[vi]; cySum += pos[vi + 1]; czSum += pos[vi + 2]; vTotal++
            }
            val dcx = if (vTotal > 0) cxSum / vTotal else rootX
            val dcy = if (vTotal > 0) cySum / vTotal else rootY
            val dcz = if (vTotal > 0) czSum / vTotal else rootZ
            val earInfo = classifyHeadOrEar(dcx, dcy, dcz, maxRootDist * 0.5f, isDetail = true, metrics = metrics)
            out += MeshChart(
                mesh = mesh, triIndices = tIdx, triU = tU, triV = tV,
                uMin = uMin, uMax = uMax, vMin = vMin, vMax = vMax,
                area3d = area3d.coerceAtLeast(1e-4f), shape = null, shapeIdx = -1,
                uScale = 1.25f, vScale = 1.25f, isDetail = true, detailColorHex = detailHex,
                detailRootX = rootX, detailRootY = rootY, detailRootZ = rootZ, detailMaxDist = maxRootDist,
                priority = earInfo.first, isEar = earInfo.second,
                earCenterX = dcx, earCenterY = dcy, earCenterZ = dcz, earRadius = maxRootDist.coerceAtLeast(0.10f),
            )
        }
        return out
    }

    private fun packCharts(charts: List<MeshChart>, atlasW: Int, atlasH: Int) {
        val totalArea = charts.sumOf { (it.area3d * it.priority).toDouble() }.toFloat().coerceAtLeast(1e-4f)
        val baseW = FloatArray(charts.size)
        val baseH = FloatArray(charts.size)
        for (i in charts.indices) {
            val ch = charts[i]
            val uSpan = (ch.uMax - ch.uMin).coerceAtLeast(0.05f)
            val vSpan = (ch.vMax - ch.vMin).coerceAtLeast(0.05f)
            val aspect = (uSpan / vSpan).coerceIn(0.32f, 3.2f)
            val floorShare = if (ch.priority > 2f) 0.08f else 0.012f
            val weight = max(ch.area3d * ch.priority, totalArea * floorShare)
            baseW[i] = sqrt(weight * aspect)
            baseH[i] = sqrt(weight / aspect)
        }
        val order = charts.indices.sortedByDescending { baseH[it] }

        fun tryLayout(scale: Float, commit: Boolean): Boolean {
            var x = CHART_PAD
            var y = CHART_PAD
            var rowH = 0
            for (i in order) {
                val rw = max(MIN_CHART_PX, (baseW[i] * scale + 0.5f).toInt())
                val rh = max(MIN_CHART_PX, (baseH[i] * scale + 0.5f).toInt())
                if (rw + CHART_PAD * 2 > atlasW) return false
                if (x + rw + CHART_PAD > atlasW) {
                    x = CHART_PAD
                    y += rowH + CHART_PAD
                    rowH = 0
                }
                if (y + rh + CHART_PAD > atlasH) return false
                if (commit) {
                    charts[i].rectX = x; charts[i].rectY = y
                    charts[i].rectW = rw; charts[i].rectH = rh
                }
                x += rw + CHART_PAD
                if (rh > rowH) rowH = rh
            }
            return true
        }

        var lo = 1f
        var hi = (atlasW * 0.85f) / max(baseW.maxOrNull() ?: 1f, baseH.maxOrNull() ?: 1f).coerceAtLeast(1e-4f)
        while (!tryLayout(lo, false) && lo > 0.01f) lo *= 0.5f
        while (tryLayout(hi, false) && hi < 1e5f) hi *= 1.6f
        repeat(16) {
            val mid = (lo + hi) * 0.5f
            if (tryLayout(mid, false)) lo = mid else hi = mid
        }
        tryLayout(lo, true)
    }

    private fun computeVertexFields(
        mesh: FormMesh,
        field: SculptField?,
        shapes: List<SkinUv.Shape>,
        materials: Array<PartMaterial>,
        hasMultiPigment: Boolean,
        metrics: BodyMetrics,
        isDetail: Boolean,
        cancel: CancelCheck,
    ): VertexFields {
        val pos = mesh.positions
        val norm = mesh.normals
        val vc = pos.size / 3
        val ao = FloatArray(vc)
        val face = FloatArray(vc)
        val limbTip = FloatArray(vc)
        val nearColorSeam = BooleanArray(vc)
        val aoScale = (metrics.diag * 0.16f).coerceIn(0.11f, 0.42f)
        val hasEyes = metrics.eyes.isNotEmpty()
        val faceR = metrics.faceR.coerceAtLeast(0.1f)

        for (v in 0 until vc) {
            if (v % CHECK_EVERY == 0) cancel.check()
            val o = v * 3
            val px = pos[o]; val py = pos[o + 1]; val pz = pos[o + 2]
            val nx = norm[o]; val ny = norm[o + 1]; val nz = norm[o + 2]

            // 1. SDF Ambient Occlusion + part-junction crease darkening.
            var occ = 0f
            // A vertex within the body is under another shell at rest and comes into sight when a leg swings: it is
            // painted as open skin (IW-114).
            if (field != null && field.sample(px, py, pz) >= -field.step) {
                val d1 = 0.22f * aoScale; val d2 = 0.55f * aoScale; val d3 = 1.00f * aoScale
                val o1 = ((d1 - field.sample(px + nx * d1, py + ny * d1, pz + nz * d1)) / d1).coerceIn(0f, 1f)
                val o2 = ((d2 - field.sample(px + nx * d2, py + ny * d2, pz + nz * d2)) / d2).coerceIn(0f, 1f)
                val o3 = ((d3 - field.sample(px + nx * d3, py + ny * d3, pz + nz * d3)) / d3).coerceIn(0f, 1f)
                val normalOcc = o1 * 0.42f + o2 * 0.36f + o3 * 0.22f
                // Four tangent-tilted hemisphere probes catch narrow creases and armpits.
                val ax = if (abs(ny) < 0.85f) 0f else 1f
                val ay = if (abs(ny) < 0.85f) 1f else 0f
                var t1x = ay * nz; var t1y = -ax * nz; var t1z = ax * ny - ay * nx
                val t1l = sqrt(t1x * t1x + t1y * t1y + t1z * t1z).coerceAtLeast(1e-5f)
                t1x /= t1l; t1y /= t1l; t1z /= t1l
                val t2x = ny * t1z - nz * t1y; val t2y = nz * t1x - nx * t1z; val t2z = nx * t1y - ny * t1x
                val dt = 0.48f * aoScale
                var tiltSum = 0f
                for (k in 0..3) {
                    val sgn = if (k < 2) 1f else -1f
                    val tx = if ((k and 1) == 0) t1x * sgn else t2x * sgn
                    val ty = if ((k and 1) == 0) t1y * sgn else t2y * sgn
                    val tz = if ((k and 1) == 0) t1z * sgn else t2z * sgn
                    val rx = nx * 0.78f + tx * 0.625f
                    val ry = ny * 0.78f + ty * 0.625f
                    val rz = nz * 0.78f + tz * 0.625f
                    tiltSum += ((dt - field.sample(px + rx * dt, py + ry * dt, pz + rz * dt)) / dt).coerceIn(0f, 1f)
                }
                val rawOcc = normalOcc * 0.52f + (tiltSum * 0.25f) * 0.48f
                occ = smoothstep(0.11f, 0.72f, rawOcc)
            }
            var best1 = Float.MAX_VALUE; var best2 = Float.MAX_VALUE
            var bestIdx = -1; var best2Idx = -1
            var bestShape: SkinUv.Shape? = null
            for (si in shapes.indices) {
                val s = shapes[si]
                val d = s.distance(px, py, pz)
                if (d < best1) { best2 = best1; best2Idx = bestIdx; best1 = d; bestShape = s; bestIdx = si }
                else if (d < best2) { best2 = d; best2Idx = si }
            }
            if (hasMultiPigment && !isDetail && bestIdx >= 0) {
                val m1 = materials[bestIdx]
                var otherD = Float.MAX_VALUE
                for (si in shapes.indices) {
                    val ms = materials[si]
                    if (ms.pigment.hex == m1.pigment.hex && ms.pattern == m1.pattern) continue
                    val d = shapes[si].distance(px, py, pz)
                    if (d < otherD) otherD = d
                }
                if (otherD - best1 < 0.50f) nearColorSeam[v] = true
            }
            // Keep crisp fold darkening at colour/clothing seams or appendage junctions without painting fake dark rings
            // across smoothly blended same-colour torso, waist, or neck joints (IW-86).
            if (shapes.size >= 2 && bestIdx >= 0 && best2Idx >= 0 && best2 < metrics.torsoRadius * 0.42f) {
                val sameTone = materials[bestIdx].pigment.hex == materials[best2Idx].pigment.hex
                val bothBody = !shapes[bestIdx].isAppendage && !shapes[best2Idx].isAppendage
                val creaseWeight = if (sameTone && bothBody) 0.24f else if (sameTone) 0.44f else 0.72f
                val crease = (1f - smoothstep(0.01f, metrics.torsoRadius * 0.30f, best2 - best1)) * creaseWeight
                if (crease > occ) occ = crease
            }
            ao[v] = occ.coerceIn(0f, 1f)

            // 2. Face mask (clean painted face around eyes, cheeks, snout/beak).
            var fMask = 0f
            if (hasEyes && !isDetail) {
                var minEyeD = Float.MAX_VALUE
                for (e in metrics.eyes) {
                    val d = sqrt((px - e[0]) * (px - e[0]) + (py - e[1]) * (py - e[1]) + (pz - e[2]) * (pz - e[2]))
                    if (d < minEyeD) minEyeD = d
                }
                val nearEyes = 1f - smoothstep(metrics.maxEyeR * 1.4f, metrics.maxEyeR * 3.4f, minEyeD)
                val dfx = px - metrics.faceX; val dfy = py - metrics.faceY; val dfz = pz - metrics.faceZ
                val df = sqrt(dfx * dfx + dfy * dfy + dfz * dfz) / faceR
                val fwdDot = (dfx * metrics.frontX + dfz * metrics.frontZ) / faceR
                val inFront = smoothstep(-0.22f, 0.32f, fwdDot + 0.18f)
                val faceZone = (1f - smoothstep(0.46f, 0.98f, df)) * inFront
                fMask = max(nearEyes, faceZone).coerceIn(0f, 1f)
            }
            face[v] = fMask

            // 3. Distal limb extremity factor: restricted strictly to the very last paw/foot/claw tip (IW-65 review).
            var tip = 0f
            if (!isDetail && bestShape != null) {
                if (bestShape.isAppendage) {
                    val uDist = bestShape.distalFraction(px, py, pz, metrics.coreX, metrics.coreY, metrics.coreZ)
                    tip = smoothstep(0.76f, 0.98f, uDist)
                } else if (bestShape.partRadius < metrics.torsoRadius * 0.38f) {
                    val dCore = sqrt(
                        (px - metrics.coreX) * (px - metrics.coreX) +
                            (py - metrics.coreY) * (py - metrics.coreY) +
                            (pz - metrics.coreZ) * (pz - metrics.coreZ),
                    )
                    if (dCore > metrics.torsoRadius * 1.32f) {
                        tip = smoothstep(metrics.torsoRadius * 1.32f, metrics.torsoRadius * 1.92f, dCore) * 0.65f
                    }
                }
                tip *= (1f - fMask)
            }
            limbTip[v] = tip.coerceIn(0f, 1f)
        }
        return VertexFields(ao, face, limbTip, nearColorSeam)
    }

    private fun rasterizeChart(
        pixels: IntArray,
        covered: ByteArray,
        atlasW: Int, atlasH: Int,
        ch: MeshChart,
        vf: VertexFields,
        metrics: BodyMetrics,
        skin: Skin,
        shapes: List<SkinUv.Shape>,
        materials: Array<PartMaterial>,
        hasMultiPigment: Boolean,
        basePigment: PartPigment,
        pigmentCache: HashMap<Int, PartPigment>,
        accent: FloatArray,
        cancel: CancelCheck,
    ) {
        val pos = ch.mesh.positions
        val norm = ch.mesh.normals
        val idx = ch.mesh.indices
        val uSpan = (ch.uMax - ch.uMin).coerceAtLeast(1e-4f)
        val vSpan = (ch.vMax - ch.vMin).coerceAtLeast(1e-4f)
        val rw = (ch.rectW - 1).coerceAtLeast(1).toFloat()
        val rh = (ch.rectH - 1).coerceAtLeast(1).toFloat()
        val baseX = ch.rectX + 0.5f
        val baseY = ch.rectY + 0.5f
        val rgb = FloatArray(3)
        val rgbAlt = FloatArray(3)

        val chartMat: PartMaterial = if (ch.isDetail) {
            val hex = if (ch.detailColorHex >= 0) ch.detailColorHex else skin.tint
            val ownDetail = ch.detailColorHex >= 0 && ch.detailColorHex != skin.tint
            val pat = if (metrics.isCreature) skin.pattern else SkinPattern.NONE
            val coat = resolveCoat(pat, skin.pattern, hex, ch.earCenterY, !metrics.isCreature || ownDetail, isDetail = true, metrics = metrics)
            PartMaterial(pigmentCache.getOrPut(hex) { buildPigment(hex) }, pat, !metrics.isCreature || ownDetail, coat, ownDetail)
        } else if (ch.shapeIdx in materials.indices) {
            materials[ch.shapeIdx]
        } else {
            PartMaterial(basePigment, skin.pattern, false, resolveCoat(skin.pattern, skin.pattern, skin.tint, metrics.coreY, false, false, metrics))
        }
        val chAxisSign = ch.shape?.flowAxisSign(metrics.frontX, metrics.frontZ, metrics.coreX, metrics.coreY, metrics.coreZ) ?: 1f
        val chIsAppendage = ch.shape?.isAppendage == true

        for (ti in ch.triIndices.indices) {
            val t = ch.triIndices[ti]
            val v0 = idx[t * 3]; val v1 = idx[t * 3 + 1]; val v2 = idx[t * 3 + 2]
            val pu0 = ch.triU[ti * 3]; val pv0 = ch.triV[ti * 3]
            val pu1 = ch.triU[ti * 3 + 1]; val pv1 = ch.triV[ti * 3 + 1]
            val pu2 = ch.triU[ti * 3 + 2]; val pv2 = ch.triV[ti * 3 + 2]

            val x0 = baseX + ((pu0 - ch.uMin) / uSpan) * rw
            val y0 = baseY + ((pv0 - ch.vMin) / vSpan) * rh
            val x1 = baseX + ((pu1 - ch.uMin) / uSpan) * rw
            val y1 = baseY + ((pv1 - ch.vMin) / vSpan) * rh
            val x2 = baseX + ((pu2 - ch.uMin) / uSpan) * rw
            val y2 = baseY + ((pv2 - ch.vMin) / vSpan) * rh

            val area = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0)
            if (abs(area) < 1e-4f) continue
            val invArea = 1f / area

            val minX = max(ch.rectX, floor(min(x0, min(x1, x2))).toInt())
            val maxX = min(ch.rectX + ch.rectW - 1, ceil(max(x0, max(x1, x2))).toInt())
            val minY = max(ch.rectY, floor(min(y0, min(y1, y2))).toInt())
            val maxY = min(ch.rectY + ch.rectH - 1, ceil(max(y0, max(y1, y2))).toInt())

            val p0x = pos[v0 * 3]; val p0y = pos[v0 * 3 + 1]; val p0z = pos[v0 * 3 + 2]
            val p1x = pos[v1 * 3]; val p1y = pos[v1 * 3 + 1]; val p1z = pos[v1 * 3 + 2]
            val p2x = pos[v2 * 3]; val p2y = pos[v2 * 3 + 1]; val p2z = pos[v2 * 3 + 2]

            val n0x = norm[v0 * 3]; val n0y = norm[v0 * 3 + 1]; val n0z = norm[v0 * 3 + 2]
            val n1x = norm[v1 * 3]; val n1y = norm[v1 * 3 + 1]; val n1z = norm[v1 * 3 + 2]
            val n2x = norm[v2 * 3]; val n2y = norm[v2 * 3 + 1]; val n2z = norm[v2 * 3 + 2]

            val ao0 = vf.ao[v0]; val ao1 = vf.ao[v1]; val ao2 = vf.ao[v2]
            val fa0 = vf.face[v0]; val fa1 = vf.face[v1]; val fa2 = vf.face[v2]
            val lt0 = vf.limbTip[v0]; val lt1 = vf.limbTip[v1]; val lt2 = vf.limbTip[v2]
            val checkSeam = hasMultiPigment && !ch.isDetail &&
                (vf.nearColorSeam[v0] || vf.nearColorSeam[v1] || vf.nearColorSeam[v2])

            for (py in minY..maxY) {
                cancel.check()
                val fy = py + 0.5f
                val rowOff = py * atlasW
                for (px in minX..maxX) {
                    val fx = px + 0.5f
                    val w0 = ((x1 - fx) * (y2 - fy) - (y1 - fy) * (x2 - fx)) * invArea
                    val w1 = ((x2 - fx) * (y0 - fy) - (y2 - fy) * (x0 - fx)) * invArea
                    val w2 = 1f - w0 - w1
                    // Small edge bias (-0.02) closes sub-pixel cracks between adjacent triangles inside one chart.
                    if (w0 < -0.02f || w1 < -0.02f || w2 < -0.02f) continue
                    val bw0 = w0.coerceIn(0f, 1f); val bw1 = w1.coerceIn(0f, 1f); val bw2 = (1f - bw0 - bw1).coerceIn(0f, 1f)
                    val wx = p0x * bw0 + p1x * bw1 + p2x * bw2
                    val wy = p0y * bw0 + p1y * bw1 + p2y * bw2
                    val wz = p0z * bw0 + p1z * bw1 + p2z * bw2
                    var nx = n0x * bw0 + n1x * bw1 + n2x * bw2
                    var ny = n0y * bw0 + n1y * bw1 + n2y * bw2
                    var nz = n0z * bw0 + n1z * bw1 + n2z * bw2
                    val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
                    nx /= nl; ny /= nl; nz /= nl

                    val pu = pu0 * bw0 + pu1 * bw1 + pu2 * bw2
                    val pv = pv0 * bw0 + pv1 * bw1 + pv2 * bw2
                    val aoVal = ao0 * bw0 + ao1 * bw1 + ao2 * bw2
                    val faceVal = fa0 * bw0 + fa1 * bw1 + fa2 * bw2
                    var tipVal = lt0 * bw0 + lt1 * bw1 + lt2 * bw2
                    if (ch.isDetail) {
                        val rd = sqrt(
                            (wx - ch.detailRootX) * (wx - ch.detailRootX) +
                                (wy - ch.detailRootY) * (wy - ch.detailRootY) +
                                (wz - ch.detailRootZ) * (wz - ch.detailRootZ),
                        ) / ch.detailMaxDist
                        tipVal = smoothstep(0.55f, 0.98f, rd)
                    }

                    if (checkSeam) {
                        shadeMultiPart(
                            wx, wy, wz, nx, ny, nz, pu, pv, ch.uScale, ch.vScale,
                            aoVal, faceVal, tipVal, ch.shape?.isLimbAxis == true, chIsAppendage, chAxisSign,
                            ch.isEar, ch.earCenterX, ch.earCenterY, ch.earCenterZ, ch.earRadius,
                            metrics, shapes, materials, accent, rgb, rgbAlt,
                        )
                    } else {
                        shadeSurface(
                            wx, wy, wz, nx, ny, nz, pu, pv, ch.uScale, ch.vScale,
                            aoVal, faceVal, tipVal, ch.isDetail, ch.shape?.isLimbAxis == true, chIsAppendage, chAxisSign,
                            ch.isEar, ch.earCenterX, ch.earCenterY, ch.earCenterZ, ch.earRadius,
                            metrics, chartMat, accent, rgb,
                        )
                    }
                    val cell = rowOff + px
                    pixels[cell] = packArgb(
                        (rgb[0] * LIT_GAIN).coerceIn(0f, 1f),
                        (rgb[1] * LIT_GAIN).coerceIn(0f, 1f),
                        (rgb[2] * LIT_GAIN).coerceIn(0f, 1f),
                    )
                    covered[cell] = 1
                }
            }
        }
    }

    /**
     * Resolves per-part pigment & pattern at `(x, y, z)` across neighboring solid parts (IW-72):
     * soft ink-wash run at blended joints of living flesh, razor-clean edge between cloth, hair, wood, metal.
     */
    private fun shadeMultiPart(
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        pu: Float, pv: Float,
        uScale: Float, vScale: Float,
        ao: Float, faceMask: Float, limbTip: Float,
        isLimbAxis: Boolean = false,
        isAppendage: Boolean = false,
        axisSign: Float = 1f,
        isEar: Boolean = false,
        earCx: Float = 0f, earCy: Float = 0f, earCz: Float = 0f, earR: Float = 0.1f,
        metrics: BodyMetrics,
        shapes: List<SkinUv.Shape>,
        materials: Array<PartMaterial>,
        accent: FloatArray,
        out: FloatArray,
        alt: FloatArray,
    ) {
        var best1 = Float.MAX_VALUE
        var id1 = 0
        for (i in shapes.indices) {
            val d = shapes[i].distance(x, y, z)
            if (d < best1) { best1 = d; id1 = i }
        }
        val m1 = materials[id1]
        var best2 = Float.MAX_VALUE
        var id2 = -1
        for (i in shapes.indices) {
            val ms = materials[i]
            if (ms.pigment.hex == m1.pigment.hex && ms.pattern == m1.pattern) continue
            val d = shapes[i].distance(x, y, z)
            if (d < best2) { best2 = d; id2 = i }
        }
        if (id2 < 0) {
            shadeSurface(x, y, z, nx, ny, nz, pu, pv, uScale, vScale, ao, faceMask, limbTip, false, isLimbAxis, isAppendage, axisSign, isEar, earCx, earCy, earCz, earR, metrics, m1, accent, out)
            return
        }
        val s1 = shapes[id1]
        val s2 = shapes[id2]
        val m2 = materials[id2]
        val organicCoat = m1.coat == SurfaceCoat.FUR || m1.coat == SurfaceCoat.FEATHERS || m1.coat == SurfaceCoat.SCALES ||
            m2.coat == SurfaceCoat.FUR || m2.coat == SurfaceCoat.FEATHERS || m2.coat == SurfaceCoat.SCALES
        val cleanEdge = !metrics.isCreature || s1.crispBoundary || s2.crispBoundary ||
            (metrics.isDressed && (s1.blend <= 0.075f || s2.blend <= 0.075f)) || !organicCoat
        val t2: Float
        if (cleanEdge) {
            val w = 0.015f
            val delta = (best2 - best1).coerceAtLeast(0f)
            if (delta >= w) {
                shadeSurface(x, y, z, nx, ny, nz, pu, pv, uScale, vScale, ao, faceMask, limbTip, false, isLimbAxis, isAppendage, axisSign, isEar, earCx, earCy, earCz, earR, metrics, m1, accent, out)
                return
            }
            t2 = 0.5f * (1f - smoothstep(0f, w, delta))
        } else {
            // Soft hair-aligned transition for living coats, scaled from local part radius & blend (IW-107b).
            val minR = min(s1.partRadius, s2.partRadius).coerceAtLeast(0.05f)
            val baseW = max(min(s1.blend, s2.blend) * 1.02f, minR * 0.42f).coerceIn(0.052f, 0.25f)
            val w = min(baseW, minR * 0.56f).coerceAtLeast(0.050f)
            val edgeCoat = if (m1.coat == SurfaceCoat.FUR || m1.coat == SurfaceCoat.FEATHERS || m1.coat == SurfaceCoat.SCALES) m1.coat else m2.coat
            val streak = sampleHairBoundaryStreak(edgeCoat, x, y, z, nx, ny, nz, pu, pv, uScale, vScale, isLimbAxis, axisSign, metrics)
            val cs = metrics.coatSeed
            val broad = Noise.cloud((x + cs.ox) * 2.1f + 3.1f, (y + cs.oy) * 2.1f - 1.7f, (z + cs.oz) * 2.1f + 5.3f) - 0.5f
            val jitter = (streak * 0.68f + broad * 0.52f) * w
            val signedD = (best2 - best1) + if (id1 < id2) jitter else -jitter
            t2 = 1f - smoothstep(-w, w, signedD)
        }
        if (t2 <= 0.002f) {
            shadeSurface(x, y, z, nx, ny, nz, pu, pv, uScale, vScale, ao, faceMask, limbTip, false, isLimbAxis, s1.isAppendage, axisSign, isEar, earCx, earCy, earCz, earR, metrics, m1, accent, out)
            return
        }
        if (t2 >= 0.998f) {
            shadeSurface(x, y, z, nx, ny, nz, pu, pv, uScale, vScale, ao, faceMask, limbTip, false, isLimbAxis, s2.isAppendage, axisSign, isEar, earCx, earCy, earCz, earR, metrics, m2, accent, out)
            return
        }
        shadeSurface(x, y, z, nx, ny, nz, pu, pv, uScale, vScale, ao, faceMask, limbTip, false, isLimbAxis, s1.isAppendage, axisSign, isEar, earCx, earCy, earCz, earR, metrics, m1, accent, out)
        shadeSurface(x, y, z, nx, ny, nz, pu, pv, uScale, vScale, ao, faceMask, limbTip, false, isLimbAxis, s2.isAppendage, axisSign, isEar, earCx, earCy, earCz, earR, metrics, m2, accent, alt)
        out[0] = mix(out[0], alt[0], t2)
        out[1] = mix(out[1], alt[1], t2)
        out[2] = mix(out[2], alt[2], t2)
    }

    private fun shadeSurface(
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        pu: Float, pv: Float,
        uScale: Float, vScale: Float,
        ao: Float, rawFaceMask: Float, rawLimbTip: Float,
        isDetail: Boolean,
        isLimbAxis: Boolean = false,
        isAppendage: Boolean = false,
        axisSign: Float = 1f,
        isEar: Boolean = false,
        earCx: Float = 0f, earCy: Float = 0f, earCz: Float = 0f, earR: Float = 0.1f,
        metrics: BodyMetrics,
        material: PartMaterial,
        accent: FloatArray,
        out: FloatArray,
    ) {
        val pigment = material.pigment
        val tint = pigment.tint
        val warmBelly = pigment.warmBelly
        val cleanFace = pigment.cleanFace
        val deepBack = pigment.deepBack
        val inkTint = pigment.inkTint
        val foldInk = pigment.foldInk
        val pattern = material.pattern
        val crisp = material.crispMaterial
        val coat = material.coat
        val cs = metrics.coatSeed
        // Isolate face glow/blush to the face part's own pigment so dark hair, hats or collars next to eyes stay clean.
        val faceMask = if (pigment.hex == metrics.faceColorHex) rawFaceMask else 0f
        val limbTip = if (crisp) rawLimbTip * 0.22f else rawLimbTip
        val hNorm = ((y - metrics.minY) / metrics.height).coerceIn(0f, 1f)
        val torsoYNorm = ((y - metrics.torsoMinY) / metrics.torsoHeight).coerceIn(0f, 1f)
        val frontDot = nx * metrics.frontX + nz * metrics.frontZ
        val sx = x + cs.ox; val sy = y + cs.oy; val sz = z + cs.oz
        val washLow = Noise.cloud(sx * 1.65f + 2.3f, sy * 1.65f - 1.1f, sz * 1.65f + 4.7f)
        val washMid = Noise.value(sx * 3.8f + 7.1f, sy * 3.8f + 1.3f, sz * 3.8f - 3.5f)
        val grain = 0.986f + 0.028f * Noise.value(x * 13f + 1.7f, y * 13f + 8.3f, z * 13f - 2.1f)
        val isLivingCoat = metrics.isCreature && !metrics.isArchitectural &&
            (coat == SurfaceCoat.FUR || coat == SurfaceCoat.FEATHERS || coat == SurfaceCoat.SCALES)
        val hairStreak = if (isLivingCoat && !isEar) {
            sampleHairBoundaryStreak(coat, x, y, z, nx, ny, nz, pu, pv, uScale, vScale, isLimbAxis, axisSign, metrics)
        } else 0f

        // 1. Painted body: darker back, lighter warm belly with soft hair-feathered edge (IW-107b).
        val dorsal = if (metrics.isArchitectural || (isDetail && !metrics.isCreature)) {
            smoothstep(0.55f, 0.95f, hNorm) * 0.24f
        } else if (isAppendage && !isDetail) {
            smoothstep(0.08f, 0.72f, ny) * 0.45f * if (crisp) 0.48f else 1f
        } else {
            val topBack = smoothstep(0.06f, 0.72f, ny) * smoothstep(0.28f, 0.76f, torsoYNorm)
            val rearBack = smoothstep(0.20f, 0.78f, -frontDot) * smoothstep(0.32f, 0.78f, torsoYNorm) * 0.46f
            val spineBoost = smoothstep(0.55f, 0.94f, ny) * smoothstep(0.45f, 0.85f, torsoYNorm) * 0.22f
            (max(topBack, rearBack) + spineBoost).coerceAtMost(1f) * if (crisp) 0.48f else 1f
        }
        val belly = if (metrics.isArchitectural || (isDetail && !metrics.isCreature) || crisp) {
            0f
        } else if (isAppendage && !isDetail) {
            smoothstep(0.06f, -0.52f, ny) * 0.36f
        } else {
            val under = smoothstep(0.16f, -0.46f, ny) * smoothstep(0.76f + cs.bellyHeightShift, 0.14f, torsoYNorm)
            val chest = smoothstep(0.38f, 0.86f, frontDot) * smoothstep(0.68f, 0.18f, torsoYNorm) *
                smoothstep(0.34f, -0.14f, ny) * (1f - faceMask * 0.85f) * 0.72f
            max(under, chest)
        }
        val ownScale = if (material.ownColor) 0.55f else 1f
        // Keep dorsal darkening off the face so the head is never dark or muddy.
        val dorsalAmt = smoothstep(0.14f, 0.84f, dorsal + hairStreak * 0.14f + (washLow - 0.5f) * 0.22f) *
            (1f - faceMask * 0.96f) * ownScale
        // Soft hair-feathered belly transition: never a cut line, never a noisy sawtooth.
        val bellyEdge = belly + hairStreak * 0.16f + (washLow - 0.5f) * 0.24f
        val bellyAmt = smoothstep(0.20f, 0.80f, bellyEdge) * (1f - dorsalAmt * 0.65f) *
            (1f - faceMask * 0.72f) * ownScale

        var r = tint[0]; var g = tint[1]; var b = tint[2]
        // Deepen back richly without turning mid-colours into heavy dark blocks.
        r = mix(r, deepBack[0], dorsalAmt * cs.backDepth)
        g = mix(g, deepBack[1], dorsalAmt * cs.backDepth)
        b = mix(b, deepBack[2], dorsalAmt * cs.backDepth)
        // Lighten belly toward a bright, hue-faithful warm tint (white bellies stay clean warm white, never grey).
        r = mix(r, warmBelly[0], bellyAmt * cs.bellyLift)
        g = mix(g, warmBelly[1], bellyAmt * cs.bellyLift)
        b = mix(b, warmBelly[2], bellyAmt * cs.bellyLift)

        // Broad painterly pigment wash & subtle seed-driven organic variation (never one flat brown, never noisy).
        val plainBoost = if (pattern == SkinPattern.NONE && isLivingCoat) 1.35f else 0.85f
        val dapple = (Noise.cloud(sx * 0.95f - 4.1f, sy * 0.95f + 2.7f, sz * 0.95f + 6.3f) - 0.5f) *
            cs.dappleStrength * plainBoost * (1f - faceMask * 0.7f)
        val mottle = 0.972f + 0.056f * (washLow * 0.72f + washMid * 0.28f) + dapple
        r = (r * mottle + dapple * 0.16f).coerceIn(0f, 1f)
        g = (g * mottle + dapple * 0.10f).coerceIn(0f, 1f)
        b = (b * mottle - dapple * 0.04f).coerceIn(0f, 1f)

        // Clean, luminous painted face: lightest, clearest part of the body, with soft rouge blush round eye & mouth.
        if (faceMask > 0.005f && !metrics.isArchitectural) {
            val faceLift = faceMask * 0.78f
            r = mix(r, cleanFace[0], faceLift)
            g = mix(g, cleanFace[1], faceLift)
            b = mix(b, cleanFace[2], faceLift)

            val eyeR = metrics.maxEyeR.coerceAtLeast(0.055f)
            var eyeBlush = 0f
            for (e in metrics.eyes) {
                val dx = x - e[0]; val dy = y - e[1]; val dz = z - e[2]
                val d = sqrt(dx * dx + dy * dy + dz * dz) / eyeR
                // Soft rosy halo around eye socket, slightly richer under/beside the eye cheek.
                val ring = smoothstep(1.05f, 1.65f, d) * (1f - smoothstep(1.95f, 3.25f, d))
                val cheekBias = 0.65f + 0.35f * smoothstep(0.6f, -0.7f, dy / eyeR)
                val eb = ring * cheekBias
                if (eb > eyeBlush) eyeBlush = eb
            }
            // Soft blush around muzzle / mouth below the face centre.
            val mDx = x - (metrics.faceX + metrics.frontX * metrics.faceR * 0.20f)
            val mDy = y - (metrics.faceY - metrics.faceR * 0.24f)
            val mDz = z - (metrics.faceZ + metrics.frontZ * metrics.faceR * 0.20f)
            val mDist = sqrt(mDx * mDx + mDy * mDy + mDz * mDz) / metrics.faceR.coerceAtLeast(0.15f)
            val mouthBlush = (1f - smoothstep(0.12f, 0.66f, mDist)) * smoothstep(-0.10f, 0.35f, frontDot) * 0.75f
            val blushGain = (0.18f + 0.10f * metrics.temperPlay + 0.08f * metrics.temperFear - 0.10f * metrics.temperAnger).coerceIn(0.08f, 0.28f)
            val blushAmt = (max(eyeBlush, mouthBlush) * faceMask * (0.78f + 0.28f * washMid) * blushGain).coerceIn(0f, 0.26f)
            if (blushAmt > 0.002f) {
                val br = mix(cleanFace[0], 0.96f, 0.72f)
                val bg = mix(cleanFace[1], 0.58f, 0.72f)
                val bb = mix(cleanFace[2], 0.50f, 0.72f)
                r = mix(r, br, blushAmt)
                g = mix(g, bg, blushAmt)
                b = mix(b, bb, blushAmt)
            }
            // Subtle under-brow socket depth, firmer for proud/stern tempers so brows cast living expression.
            var browShade = 0f
            for (e in metrics.eyes) {
                val dx = x - e[0]; val dy = (y - e[1]) / eyeR; val dz = z - e[2]
                val lat = abs(dx * metrics.eyeRightX + dz * metrics.eyeRightZ) / eyeR
                val band = smoothstep(0.55f, 1.05f, dy) * (1f - smoothstep(1.30f, 1.95f, dy)) * (1f - smoothstep(0.95f, 1.75f, lat))
                if (band > browShade) browShade = band
            }
            if (browShade > 0.01f) {
                val depth = (browShade * (0.10f + 0.14f * metrics.temperAnger) * faceMask).coerceIn(0f, 0.22f)
                r = mix(r, foldInk[0], depth); g = mix(g, foldInk[1], depth); b = mix(b, foldInk[2], depth)
            }
            // Front-face tonal planes (IW-86 / IW-90): subtle, stroke-aligned bridge highlight and lore/brow/crown
            // shading at half strength along the coat brush direction so planes read as brushwork, never smudges.
            if (metrics.eyes.size >= 2 && frontDot > 0.02f) {
                val planeWeight = 0.18f + 0.82f * metrics.sideEyedAmt
                val halfSp = max(metrics.eyeSpread * 0.5f, eyeR * 1.4f)
                val fLat = ((x - metrics.eyeMidX) * metrics.eyeRightX + (z - metrics.eyeMidZ) * metrics.eyeRightZ) / halfSp
                val fUp = (y - metrics.eyeMidY) / halfSp
                val fFwd = ((x - metrics.eyeMidX) * metrics.frontX + (z - metrics.eyeMidZ) * metrics.frontZ) / halfSp
                val absLat = abs(fLat)
                val fwdVis = smoothstep(0.02f, 0.42f, frontDot)
                val strokeAlong = fUp * 0.72f - fFwd * 0.68f
                val strokeNoise = Noise.value(fLat * 18f + (washLow - 0.5f) * 1.4f, strokeAlong * 3.6f, y * 2.2f + 3.1f)
                val strokeMod = 0.35f + 0.65f * smoothstep(0.20f, 0.80f, strokeNoise)
                // 1. Soft illuminated central bridge plane feathered along the strokes.
                val bridgeBand = (1f - smoothstep(0.16f, 0.56f, absLat)) *
                    smoothstep(-1.35f, -0.65f, fUp) * (1f - smoothstep(0.36f, 0.88f, fUp)) * fwdVis
                if (bridgeBand > 0.01f) {
                    val hi = (bridgeBand * faceMask * (0.16f + 0.04f * washMid) * planeWeight * strokeMod).coerceIn(0f, 0.19f)
                    val lr = mix(cleanFace[0], 0.98f, 0.42f)
                    val lg = mix(cleanFace[1], 0.97f, 0.42f)
                    val lb = mix(cleanFace[2], 0.93f, 0.42f)
                    r = mix(r, lr, hi)
                    g = mix(g, lg, hi)
                    b = mix(b, lb, hi)
                }
                // 2. Subtle stroke-feathered lore, brow-arch, and temple-flank shading at half strength.
                val loreFlank = smoothstep(0.28f, 0.62f, absLat) * (1f - smoothstep(0.92f, 1.38f, absLat)) *
                    smoothstep(-0.95f, -0.25f, fUp) * (1f - smoothstep(0.32f, 0.82f, fUp)) * fwdVis
                val browArcY = 0.34f + 0.16f * (1f - smoothstep(0.0f, 0.85f, absLat))
                val browArc = (1f - smoothstep(0.08f, 0.30f, abs(fUp - browArcY))) *
                    (1f - smoothstep(0.75f, 1.25f, absLat)) * fwdVis * 0.80f
                val crownFrame = smoothstep(0.52f, 0.98f, fUp) * (1f - smoothstep(1.25f, 1.85f, fUp)) *
                    (0.50f + 0.50f * smoothstep(0.20f, 0.82f, absLat)) * fwdVis * 0.72f
                val planeShade = (max(loreFlank, max(browArc, crownFrame)) * faceMask * (0.19f + 0.04f * washLow) * planeWeight * strokeMod).coerceIn(0f, 0.22f)
                if (planeShade > 0.005f) {
                    r = mix(r, inkTint[0], planeShade)
                    g = mix(g, inkTint[1], planeShade)
                    b = mix(b, inkTint[2], planeShade)
                }
            }
        }

        // 2. Intrinsic painter warmth (NO directional Painter.LIGHT darkening here — Painter owns world light so
        //    atlas and vertex shading never double-darken the viewer-facing shaded side, IW-77).
        val topWarm = (smoothstep(-0.05f, 0.80f, ny) * 0.45f + faceMask * 0.35f) * (0.80f + 0.40f * washMid)
        val darkScale = smoothstep(0.14f, 0.48f, pigment.value)
        val lift = 1f + 0.045f * topWarm
        r = (r * lift + 0.014f * topWarm * darkScale).coerceIn(0f, 1f)
        g = (g * lift + 0.007f * topWarm * darkScale).coerceIn(0f, 1f)
        b = (b * lift - 0.004f * topWarm * darkScale).coerceIn(0f, 1f)

        // 3. Deeper tone in folds, creases, and between limbs — gently softened on the face so brow/socket/mouth relief still reads.
        if (ao > 0.001f) {
            val foldAmt = (ao * (0.40f - 0.08f * pigment.warmRed) * (1f - faceMask * 0.62f)).coerceIn(0f, 0.44f)
            r = mix(r, foldInk[0], foldAmt)
            g = mix(g, foldInk[1], foldAmt)
            b = mix(b, foldInk[2], foldAmt)
        }

        // 4. Thin ink wash strictly at the very last part of paws/feet/tips (never muddy up the leg).
        if (limbTip > 0.001f && !metrics.isArchitectural && !(isDetail && !metrics.isCreature)) {
            val edgeNoise = (washLow - 0.5f) * 0.22f + (washMid - 0.5f) * 0.14f
            val inkAmt = smoothstep(0.28f, 0.92f, limbTip + edgeNoise) * if (isDetail) 0.34f else 0.40f
            r = mix(r, inkTint[0], inkAmt)
            g = mix(g, inkTint[1], inkAmt)
            b = mix(b, inkTint[2], inkAmt)
        }

        // Distance to the person's own drawn strokes (when present on a stand-in being, IW-90).
        val hasDrawn = metrics.drawnStrokes.isNotEmpty() && !isDetail
        val drawnBaseW = if (metrics.drawnStrokes.size >= 10) 0.028f else 0.044f
        val drawnDist = if (hasDrawn) drawnLineDistance(x, y, metrics.drawnStrokes, drawnBaseW * 3.4f) else Float.MAX_VALUE

        // 5. Pattern: strong gold on the back, larger there and finer toward the edge,
        //    breaking off crisply like a drying brush, plus a few fine strokes leading to the eyes.
        if (pattern != SkinPattern.NONE) {
            val mask: Float
            val edgeFactor: Float
            if (metrics.isArchitectural) {
                val wear = smoothstep(0.18f, 0.72f, washLow * 0.6f + washMid * 0.4f)
                mask = 0.48f + 0.48f * wear
                edgeFactor = 0.3f
            } else {
                val dorsalCore = smoothstep(0.08f, 0.70f, ny) * smoothstep(0.26f, 0.74f, hNorm)
                edgeFactor = ((1f - smoothstep(0.06f, 0.74f, ny)) * 0.62f +
                    (1f - smoothstep(0.24f, 0.78f, hNorm)) * 0.38f).coerceIn(0f, 1f)
                val dorsalFlank = if (isDetail) {
                    0.96f * (1f - smoothstep(0.62f, 0.95f, limbTip))
                } else {
                    val slope = smoothstep(-0.24f, 0.26f, ny)
                    val heightFade = smoothstep(0.14f, 0.42f, hNorm)
                    val backBoost = smoothstep(-0.10f, 0.52f, -frontDot) * 0.42f
                    (slope * heightFade * 1.10f + backBoost + dorsalCore * 0.28f).coerceIn(0f, 1.15f)
                }
                var cov = dorsalFlank
                cov *= (1f - smoothstep(0.26f, 0.70f, bellyAmt))
                cov *= (1f - smoothstep(0.16f, 0.64f, faceMask))
                cov *= (1f - smoothstep(0.28f, 0.72f, limbTip))
                // Bare pigment openings occur mainly along the mid-flanks, keeping the back strong and rich.
                val bareNoise = smoothstep(0.24f, 0.56f, Noise.cloud(x * 1.45f + 11.2f, y * 1.45f - 5.1f, z * 1.45f + 3.4f))
                val bareWeight = (1f - dorsalCore * 0.80f).coerceIn(0.15f, 1f)
                cov *= (1f - bareWeight * 0.62f * (1f - bareNoise))
                // Soft continuous 3D wash transition without UV-seam jumps or jagged sawtooth borders on forehead/flanks (IW-90).
                val dryStreak = Noise.cloud(x * 2.4f - 1.7f, y * 2.4f + 2.9f, z * 2.4f + 0.8f)
                mask = smoothstep(0.28f, 0.72f, cov + (dryStreak - 0.50f) * 0.22f)
            }

            // Crisp vivid accent colour (chroma-preserved in folds so red/gold accents never muddy).
            val aoAcc = ao * 0.12f * (1f - faceMask)
            val ar = (accent[0] * (1f - aoAcc * 0.30f + 0.035f * topWarm)).coerceIn(0f, 1f)
            val ag = (accent[1] * (1f - aoAcc * 0.36f + 0.024f * topWarm)).coerceIn(0f, 1f)
            val ab = (accent[2] * (1f - aoAcc * 0.36f + 0.010f * topWarm)).coerceIn(0f, 1f)

            if (mask > 0.01f) {
                // Larger motifs on the back (0.76x frequency), finer toward the flanks and edges (1.42x frequency).
                val vMod = 0.76f + 0.66f * edgeFactor
                val wobbleU = (washMid - 0.5f) * 0.028f
                val wobbleV = (washLow - 0.5f) * 0.034f
                val patOut = if (pattern == SkinPattern.FEATHERS || pattern == SkinPattern.SCALES) {
                    sampleDirectionalPattern(
                        pattern, x, y, z, nx, ny, nz, pu, pv, uScale, vScale * vMod,
                        isLimbAxis, axisSign, isDetail, earCx, earCy, earCz, washLow, washMid, metrics,
                    )
                } else {
                    evaluatePatternRelief(
                        pattern,
                        pu * uScale + wobbleU,
                        pv * vScale * vMod + wobbleV,
                        x, y, z, vScale * vMod, hairStreak,
                    )
                }
                val pat = patOut[0]
                val relief = patOut[1] * mask
                val bristle = 0.86f + 0.14f * smoothstep(0.18f, 0.68f, Noise.value(pu * 14f + x * 3f, pv * 8f + y * 3f, z * 4f + 1.9f))
                // On a stand-in with the person's own lines, keep the background pattern quiet between the strokes (IW-90).
                val quietScale = if (hasDrawn) {
                    0.34f * smoothstep(drawnBaseW * 1.1f, drawnBaseW * 3.0f, drawnDist)
                } else 1f
                val strength = (pat * mask * bristle * quietScale).coerceIn(0f, 0.96f)
                r = mix(r, ar, strength)
                g = mix(g, ag, strength)
                b = mix(b, ab, strength)
                // Painted relief depth: shaded under-lip and raised crown highlight so scales/feathers/fur read close up (IW-77).
                val reliefQ = relief * quietScale
                if (reliefQ < -0.01f) {
                    val dep = (-reliefQ * 0.24f).coerceIn(0f, 0.30f)
                    r = mix(r, foldInk[0], dep)
                    g = mix(g, foldInk[1], dep)
                    b = mix(b, foldInk[2], dep)
                } else if (reliefQ > 0.01f) {
                    val hi = (reliefQ * 0.10f).coerceIn(0f, 0.13f)
                    r = (r * (1f + hi) + hi * 0.26f).coerceIn(0f, 1f)
                    g = (g * (1f + hi) + hi * 0.23f).coerceIn(0f, 1f)
                    b = (b * (1f + hi) + hi * 0.17f).coerceIn(0f, 1f)
                }
            }

            // A few delicate fine accent strokes curving from temple/brow toward each eye (IW-65 review).
            if (!isDetail && !metrics.isArchitectural && faceMask > 0.12f && metrics.eyes.isNotEmpty()) {
                val eyeR = metrics.maxEyeR.coerceAtLeast(0.055f)
                var eyeStroke = 0f
                for (e in metrics.eyes) {
                    val dx = x - e[0]; val dy = y - e[1]; val dz = z - e[2]
                    val dist = sqrt(dx * dx + dy * dy + dz * dz) / eyeR
                    if (dist < 1.45f || dist > 4.4f) continue
                    // Sweep behind and slightly above the eye along the temple/brow arc.
                    val backProj = -(dx * metrics.frontX + dz * metrics.frontZ) / (dist * eyeR)
                    val upProj = dy / (dist * eyeR)
                    val arcZone = smoothstep(-0.20f, 0.25f, backProj + upProj * 0.65f) *
                        smoothstep(1.45f, 1.85f, dist) * (1f - smoothstep(3.1f, 4.35f, dist))
                    if (arcZone <= 0.01f) continue
                    val crossCoord = upProj * 2.4f - backProj * 0.75f + (washMid - 0.5f) * 0.18f
                    val wave = sin((crossCoord * 3.2f + dist * 0.45f) * PI.toFloat())
                    val line = smoothstep(0.76f, 0.94f, wave) * arcZone
                    val dryTip = smoothstep(0.28f, 0.62f, Noise.value(x * 11f, y * 11f, z * 11f) + (1f - (dist - 1.5f) / 3.0f) * 0.45f)
                    val s = line * dryTip * 0.85f
                    if (s > eyeStroke) eyeStroke = s
                }
                if (eyeStroke > 0.01f) {
                    r = mix(r, ar, eyeStroke)
                    g = mix(g, ag, eyeStroke)
                    b = mix(b, ab, eyeStroke)
                }
            }
        }

        // 6. Directional coat brushwork along the body: pole-free fur, feathers, scales, cloth, wood (IW-81 / IW-107b).
        if (coat != SurfaceCoat.SMOOTH && !isEar) {
            val faceSoft = if (coat == SurfaceCoat.GLAZE || coat == SurfaceCoat.METAL || coat == SurfaceCoat.GLASS || coat == SurfaceCoat.STONE || coat == SurfaceCoat.PAPER) {
                1f - faceMask * 0.35f
            } else {
                1f - faceMask * 0.68f
            }
            val coatRelief = sampleCoatRelief(
                coat, x, y, z, nx, ny, nz, frontDot, pu, pv, uScale, vScale,
                isLimbAxis, axisSign, isDetail, earCx, earCy, earCz, washLow, washMid, metrics,
            )
            // Avoid double-grid clash when accent pattern already draws feathers/scales in the same direction.
            val patHarmonise = when {
                coat == SurfaceCoat.FEATHERS && pattern == SkinPattern.FEATHERS -> 0.52f
                coat == SurfaceCoat.SCALES && pattern == SkinPattern.SCALES -> 0.52f
                else -> 1f
            }
            // Soften scale contrast on the pale belly so ventral scutes stay smooth and gentle.
            val bellySoft = if (coat == SurfaceCoat.SCALES) (1f - bellyAmt * 0.42f) else 1f
            val gainScale = faceSoft * patHarmonise * bellySoft
            val darkGain = when (coat) {
                SurfaceCoat.WOOD -> 0.28f
                SurfaceCoat.SCALES -> 0.22f
                SurfaceCoat.FEATHERS -> 0.21f
                SurfaceCoat.CLOTH -> 0.20f
                SurfaceCoat.FUR -> 0.17f
                SurfaceCoat.GLAZE -> 0.26f
                SurfaceCoat.METAL -> 0.34f
                SurfaceCoat.GLASS -> 0.14f
                SurfaceCoat.STONE -> 0.32f
                SurfaceCoat.PAPER -> 0.20f
                SurfaceCoat.SMOOTH -> 0f
            } * gainScale
            val lightGain = when (coat) {
                SurfaceCoat.WOOD -> 0.14f
                SurfaceCoat.SCALES -> 0.13f
                SurfaceCoat.FEATHERS -> 0.13f
                SurfaceCoat.CLOTH -> 0.12f
                SurfaceCoat.FUR -> 0.11f
                SurfaceCoat.GLAZE -> 0.32f
                SurfaceCoat.METAL -> 0.38f
                SurfaceCoat.GLASS -> 0.30f
                SurfaceCoat.STONE -> 0.18f
                SurfaceCoat.PAPER -> 0.16f
                SurfaceCoat.SMOOTH -> 0f
            } * gainScale
            if (coatRelief < -0.02f) {
                val dep = (-coatRelief * darkGain).coerceIn(0f, 0.38f)
                r = mix(r, foldInk[0], dep); g = mix(g, foldInk[1], dep); b = mix(b, foldInk[2], dep)
            } else if (coatRelief > 0.02f) {
                val isSheen = coat == SurfaceCoat.GLAZE || coat == SurfaceCoat.METAL || coat == SurfaceCoat.GLASS
                val hi = (coatRelief * lightGain).coerceIn(0f, if (isSheen) 0.36f else 0.18f)
                val sheenBias = if (isSheen) 0.52f else 0.20f
                val mul = if (isSheen) 0.72f else 1f
                r = (r * (1f + hi * mul) + hi * sheenBias).coerceIn(0f, 1f)
                g = (g * (1f + hi * mul) + hi * sheenBias * (if (isSheen) 0.96f else 0.90f)).coerceIn(0f, 1f)
                b = (b * (1f + hi * mul) + hi * sheenBias * (if (isSheen) 0.90f else 0.70f)).coerceIn(0f, 1f)
            }
            // Colour running along the hair / feather locks: warm sunlit guard tips and richer deeper undercoat.
            if ((coat == SurfaceCoat.FUR || coat == SurfaceCoat.FEATHERS) && gainScale > 0.05f) {
                val chromaRun = (hairStreak * 0.55f + coatRelief * 0.45f).coerceIn(-1f, 1f) * gainScale
                if (chromaRun > 0.02f) {
                    val w = (chromaRun * 0.09f).coerceIn(0f, 0.10f)
                    r = mix(r, warmBelly[0], w); g = mix(g, warmBelly[1], w); b = mix(b, warmBelly[2], w)
                } else if (chromaRun < -0.02f) {
                    val w = (-chromaRun * 0.12f).coerceIn(0f, 0.13f)
                    r = mix(r, deepBack[0], w); g = mix(g, deepBack[1], w); b = mix(b, deepBack[2], w)
                }
            }
        }

        // 6b. Paint the person's own drawn lines into the stand-in skin atlas as brush lines a little darker than the body (IW-90).
        if (hasDrawn && drawnDist < drawnBaseW * 1.75f) {
            val strokeW = drawnBaseW * (0.85f + 0.30f * washMid)
            val lineCore = 1f - smoothstep(strokeW * 0.42f, strokeW * 1.15f, drawnDist)
            val washHalo = (1f - smoothstep(strokeW * 0.88f, strokeW * 1.65f, drawnDist)) * 0.22f
            val bristle = 0.78f + 0.22f * smoothstep(0.18f, 0.76f, Noise.value(x * 16f + y * 5f, y * 16f - x * 5f, z * 7f))
            val amt = (max(lineCore, washHalo) * bristle * 0.66f).coerceIn(0f, 0.70f)
            if (amt > 0.005f) {
                val lr = mix(foldInk[0], inkTint[0], 0.35f) * 0.58f
                val lg = mix(foldInk[1], inkTint[1], 0.35f) * 0.58f
                val lb = mix(foldInk[2], inkTint[2], 0.35f) * 0.58f
                r = mix(r, lr, amt)
                g = mix(g, lg, amt)
                b = mix(b, lb, amt)
            }
        }

        // 7. Close-up inner ear hollow on paired ear charts above/beside the head (IW-77).
        if (isEar && metrics.isCreature && frontDot > 0.14f) {
            val ex = x - earCx; val ey = y - earCy; val ez = z - earCz
            val eDist = sqrt(ex * ex + ey * ey + ez * ez) / earR.coerceAtLeast(0.08f)
            val inset = (1f - smoothstep(0.42f, 0.88f, eDist)) * smoothstep(0.14f, 0.52f, frontDot)
            if (inset > 0.01f) {
                val innerR = mix(warmBelly[0], 0.94f, 0.42f)
                val innerG = mix(warmBelly[1], 0.68f, 0.42f)
                val innerB = mix(warmBelly[2], 0.64f, 0.42f)
                // Deepen gently toward the ear canal base closer to the head midline.
                val toHead = sqrt(
                    (x - metrics.eyeMidX) * (x - metrics.eyeMidX) +
                        (y - metrics.eyeMidY) * (y - metrics.eyeMidY) +
                        (z - metrics.eyeMidZ) * (z - metrics.eyeMidZ),
                ) / (metrics.faceR * 1.6f).coerceAtLeast(0.15f)
                val canal = (1f - smoothstep(0.25f, 0.85f, toHead)) * 0.34f
                val er = mix(innerR, foldInk[0], canal)
                val eg = mix(innerG, foldInk[1], canal)
                val eb = mix(innerB, foldInk[2], canal)
                val w = (inset * 0.78f).coerceIn(0f, 0.80f)
                r = mix(r, er, w); g = mix(g, eg, w); b = mix(b, eb, w)
            }
        }

        // 8. Close-up painted nose, nostrils, and subtle bridge/philtrum below eyes (IW-77).
        if (metrics.hasNose && !isDetail && !isEar && faceMask > 0.14f && frontDot > 0.12f) {
            val noseR = max(metrics.eyeSpread * 0.18f, metrics.maxEyeR * 0.62f).coerceIn(0.032f, 0.14f)
            val ndx = x - metrics.noseX; val ndy = y - metrics.noseY; val ndz = z - metrics.noseZ
            val nLat = (ndx * metrics.eyeRightX + ndz * metrics.eyeRightZ) / noseR
            val nUp = ndy / noseR
            val nFwd = (ndx * metrics.frontX + ndz * metrics.frontZ) / noseR
            val nRad = sqrt(nLat * nLat * 0.85f + nUp * nUp * 1.15f + nFwd * nFwd * 0.45f)
            if (nRad < 2.2f) {
                val snouted = metrics.noseProj > max(metrics.eyeSpread * 0.85f, metrics.maxEyeR * 2.2f)
                if (snouted) {
                    // Delicate velvety nose pad at a protruding muzzle tip with moist top highlight and two nostrils.
                    val padShape = sqrt((nLat * 1.05f) * (nLat * 1.05f) + ((nUp - 0.10f) * 1.28f) * ((nUp - 0.10f) * 1.28f))
                    val pad = (1f - smoothstep(0.42f, 0.72f, padShape)) * smoothstep(0.14f, 0.45f, frontDot)
                    if (pad > 0.01f) {
                        val pr = mix(inkTint[0], 0.50f, 0.36f)
                        val pg = mix(inkTint[1], 0.30f, 0.36f)
                        val pb = mix(inkTint[2], 0.30f, 0.36f)
                        val moist = (1f - smoothstep(0.0f, 0.40f, sqrt(nLat * nLat + (nUp - 0.34f) * (nUp - 0.34f)))) * 0.32f
                        r = mix(r, (pr + moist).coerceIn(0f, 1f), pad * 0.76f)
                        g = mix(g, (pg + moist * 0.94f).coerceIn(0f, 1f), pad * 0.76f)
                        b = mix(b, (pb + moist * 0.90f).coerceIn(0f, 1f), pad * 0.76f)
                    }
                    val nosD = min(
                        sqrt((nLat - 0.30f) * (nLat - 0.30f) + (nUp + 0.02f) * (nUp + 0.02f)),
                        sqrt((nLat + 0.30f) * (nLat + 0.30f) + (nUp + 0.02f) * (nUp + 0.02f)),
                    )
                    val nostril = (1f - smoothstep(0.09f, 0.21f, nosD)) * 0.78f
                    val philtrum = (1f - smoothstep(0.05f, 0.13f, abs(nLat))) *
                        smoothstep(-0.26f, -0.50f, nUp) * (1f - smoothstep(-0.95f, -1.28f, nUp)) * 0.45f
                    val darkMark = max(nostril, philtrum)
                    if (darkMark > 0.01f) {
                        r = mix(r, 0.10f, darkMark); g = mix(g, 0.09f, darkMark); b = mix(b, 0.10f, darkMark)
                    }
                } else {
                    // Broad or gentle face: soft nose-bridge glint + two tiny subtle nostril dots (no heavy dark pad).
                    val bridge = (1f - smoothstep(0.12f, 0.42f, abs(nLat))) *
                        smoothstep(-0.10f, 0.25f, nUp) * (1f - smoothstep(0.55f, 1.15f, nUp)) * 0.12f
                    if (bridge > 0.005f) {
                        r = (r + bridge * 0.55f).coerceIn(0f, 1f)
                        g = (g + bridge * 0.50f).coerceIn(0f, 1f)
                        b = (b + bridge * 0.42f).coerceIn(0f, 1f)
                    }
                    val nosD = min(
                        sqrt((nLat - 0.34f) * (nLat - 0.34f) + (nUp + 0.18f) * (nUp + 0.18f)),
                        sqrt((nLat + 0.34f) * (nLat + 0.34f) + (nUp + 0.18f) * (nUp + 0.18f)),
                    )
                    val nostril = (1f - smoothstep(0.08f, 0.20f, nosD)) * 0.42f
                    if (nostril > 0.01f) {
                        r = mix(r, foldInk[0] * 0.68f, nostril)
                        g = mix(g, foldInk[1] * 0.68f, nostril)
                        b = mix(b, foldInk[2] * 0.68f, nostril)
                    }
                }
            }
        }

        // 8b. Crisp painted midline mouth line for creatures with a mouth cut or snoutless/blunt front (IW-90).
        if (metrics.hasMouthLine && !isDetail && !isEar && frontDot > 0.12f) {
            val mdx = x - metrics.mouthX; val mdy = y - metrics.mouthY; val mdz = z - metrics.mouthZ
            val hw = metrics.mouthHalfW.coerceAtLeast(0.06f)
            val mLat = (mdx * metrics.eyeRightX + mdz * metrics.eyeRightZ) / hw
            val mFwd = abs(mdx * metrics.frontX + mdz * metrics.frontZ)
            if (abs(mLat) < 1.15f && mFwd < hw * 2.20f && abs(mdy) < hw * 0.90f) {
                val u2 = (mLat * mLat).coerceAtMost(1.3f)
                val curveY = hw * (0.09f * u2 - 0.03f)
                val relY = mdy - curveY
                val absY = abs(relY)
                val lineW = hw * (0.052f + 0.055f * (1f - u2).coerceAtLeast(0f))
                val endFade = 1f - smoothstep(0.76f, 1.04f, abs(mLat))
                val fwdFade = smoothstep(0.14f, 0.42f, frontDot) * (1f - smoothstep(hw * 1.35f, hw * 2.15f, mFwd))
                val stroke = (1f - smoothstep(lineW * 0.48f, lineW * 1.35f, absY)) * endFade * fwdFade
                val upperHi = if (relY > 0f) (1f - smoothstep(lineW * 0.8f, lineW * 2.8f, relY)) * endFade * fwdFade * 0.12f else 0f
                val lowerSh = if (relY < 0f) (1f - smoothstep(lineW * 0.8f, lineW * 3.0f, -relY)) * endFade * fwdFade * 0.16f else 0f
                if (upperHi > 0.005f) {
                    r = mix(r, 0.96f, upperHi); g = mix(g, 0.94f, upperHi); b = mix(b, 0.90f, upperHi)
                }
                if (lowerSh > 0.005f) {
                    r = mix(r, foldInk[0], lowerSh); g = mix(g, foldInk[1], lowerSh); b = mix(b, foldInk[2], lowerSh)
                }
                if (stroke > 0.005f) {
                    val mAmt = (stroke * 0.86f).coerceIn(0f, 0.88f)
                    r = mix(r, foldInk[0] * 0.30f, mAmt)
                    g = mix(g, foldInk[1] * 0.30f, mAmt)
                    b = mix(b, foldInk[2] * 0.30f, mAmt)
                }
            }
        }

        // 9. Close-up claws / toenails along the front rim of grounded paws (IW-77).
        if (metrics.pawTips.isNotEmpty() && !isDetail && !isEar && hNorm < 0.15f && frontDot > 0.14f) {
            var clawAmt = 0f
            var nailBed = 0f
            for (pt in metrics.pawTips) {
                val pr = pt[3]
                val px = x - pt[0]; val py = y - pt[1]; val pz = z - pt[2]
                val d2 = px * px + py * py + pz * pz
                val reach = pr * 1.95f
                if (d2 > reach * reach) continue
                val pf = (px * metrics.frontX + pz * metrics.frontZ) / pr
                val ps = (px * metrics.eyeRightX + pz * metrics.eyeRightZ) / pr
                val puY = py / pr
                // Three crisp claw/nail tips across the front of the paw (-0.52, 0, +0.52 lateral).
                if (pf > 0.10f && pf < 1.55f && puY > -0.65f && puY < 0.55f) {
                    var bestToe = 9f
                    for (ti in -1..1) {
                        val tLat = ps - ti * 0.46f
                        val td = sqrt(tLat * tLat * 3.8f + (pf - 0.85f) * (pf - 0.85f) * 1.1f + (puY + 0.12f) * (puY + 0.12f) * 2.2f)
                        if (td < bestToe) bestToe = td
                    }
                    val c = (1f - smoothstep(0.22f, 0.44f, bestToe)) * smoothstep(0.14f, 0.45f, frontDot)
                    val bed = smoothstep(0.32f, 0.46f, bestToe) * (1f - smoothstep(0.46f, 0.64f, bestToe)) * 0.55f
                    if (c > clawAmt) clawAmt = c
                    if (bed > nailBed) nailBed = bed
                }
            }
            if (nailBed > 0.01f) {
                r = mix(r, inkTint[0], nailBed); g = mix(g, inkTint[1], nailBed); b = mix(b, inkTint[2], nailBed)
            }
            if (clawAmt > 0.01f) {
                // Warm pale horn/ivory claw tip so claws stand out cleanly even on dark paws.
                r = mix(r, 0.94f, clawAmt * 0.85f)
                g = mix(g, 0.90f, clawAmt * 0.85f)
                b = mix(b, 0.80f, clawAmt * 0.85f)
            }
        }

        out[0] = (r * grain).coerceIn(0f, 1f)
        out[1] = (g * grain).coerceIn(0f, 1f)
        out[2] = (b * grain).coerceIn(0f, 1f)
    }

    /** Fast 2D distance from `(x, y)` to the nearest segment of the person's drawn lines, capped at [maxDist] (IW-90). */
    private fun drawnLineDistance(x: Float, y: Float, strokes: List<DrawnStroke>, maxDist: Float): Float {
        var bestD2 = maxDist * maxDist
        var pad = maxDist
        for (si in strokes.indices) {
            val s = strokes[si]
            if (x < s.minX - pad || x > s.maxX + pad || y < s.minY - pad || y > s.maxY + pad) continue
            val p = s.pts
            var i = 0
            while (i + 3 < p.size) {
                val ax = p[i]; val ay = p[i + 1]
                val bx = p[i + 2]; val by = p[i + 3]
                val dx = bx - ax; val dy = by - ay
                val l2 = dx * dx + dy * dy
                val t = if (l2 < 1e-8f) 0f else (((x - ax) * dx + (y - ay) * dy) / l2).coerceIn(0f, 1f)
                val qx = x - (ax + dx * t); val qy = y - (ay + dy * t)
                val d2 = qx * qx + qy * qy
                if (d2 < bestD2) {
                    bestD2 = d2
                    pad = sqrt(d2)
                }
                i += 2
            }
        }
        return if (bestD2 >= maxDist * maxDist) Float.MAX_VALUE else sqrt(bestD2)
    }

    /** Light warm tint of the body's own pigment in HSV space so cool blues/teals never turn grey and white bellies stay bright. */
    private fun makeBellyPigment(tint: FloatArray, hsv: FloatArray, warmRed: Float): FloatArray {
        val targetH = if (warmRed > 0.25f) 18f else 42f
        val maxShift = if (warmRed > 0.25f) 6f else 14f
        val h = shiftHueToward(hsv[0], targetH, maxShift)
        val s = (hsv[1] * (0.42f + 0.34f * warmRed)).coerceIn(0.08f, 0.78f)
        val darkScale = smoothstep(0.14f, 0.36f, hsv[2])
        val v = mix(max(hsv[2] + 0.18f, 0.30f), max(hsv[2] + 0.38f, 0.93f), darkScale).coerceAtMost(0.98f)
        val rgb = hsvToRgb(h, s, v)
        return floatArrayOf(
            (rgb[0] + 0.022f * darkScale).coerceIn(0f, 1f),
            (rgb[1] + 0.014f * darkScale).coerceIn(0f, 1f),
            (rgb[2] - 0.004f * darkScale).coerceIn(0f, 1f),
        )
    }

    /** Clean luminous face pigment lifted from the body's own hue without mud or grey. */
    private fun makeFacePigment(tint: FloatArray, hsv: FloatArray): FloatArray {
        val h = shiftHueToward(hsv[0], 40f, 6f)
        val s = (hsv[1] * 0.86f).coerceIn(0.14f, 0.84f)
        val darkScale = smoothstep(0.14f, 0.36f, hsv[2])
        val v = mix(max(hsv[2] + 0.16f, 0.32f), max(hsv[2] + 0.28f, 0.82f), darkScale).coerceAtMost(0.97f)
        val rgb = hsvToRgb(h, s, v)
        return floatArrayOf(
            (rgb[0] + 0.016f * darkScale).coerceIn(0f, 1f),
            (rgb[1] + 0.008f * darkScale).coerceIn(0f, 1f),
            rgb[2].coerceIn(0f, 1f),
        )
    }

    private fun shiftHueToward(h: Float, target: Float, maxDeg: Float): Float {
        var diff = ((target - h + 540f) % 360f) - 180f
        diff = diff.coerceIn(-maxDeg, maxDeg)
        return (h + diff + 360f) % 360f
    }

    private fun rgbToHsv(r: Float, g: Float, b: Float): FloatArray {
        val hi = max(r, max(g, b))
        val lo = min(r, min(g, b))
        val d = hi - lo
        val h = when {
            d < 1e-5f -> 0f
            hi == r -> 60f * (((g - b) / d) % 6f)
            hi == g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }
        val s = if (hi > 1e-5f) d / hi else 0f
        return floatArrayOf((h + 360f) % 360f, s, hi)
    }

    private fun hsvToRgb(h: Float, s: Float, v: Float): FloatArray {
        val c = v * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = v - c
        val (rp, gp, bp) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return floatArrayOf((rp + m).coerceIn(0f, 1f), (gp + m).coerceIn(0f, 1f), (bp + m).coerceIn(0f, 1f))
    }

    /**
     * Smooth directional streak in `-1..+1` aligned with the body's hair, feather, or scale flow (high frequency
     * across the coat, low frequency along it), used to feather patch borders and back/belly edges along the hair.
     */
    private fun hairStreak2D(coat: SurfaceCoat, across: Float, along: Float, cs: CoatSeed): Float {
        val sc = cs.strandScale
        return when (coat) {
            SurfaceCoat.FEATHERS -> {
                val uC = across * 6.2f * sc + cs.ox * 0.13f
                val vC = along * 4.8f * sc + cs.oy * 0.11f
                val row = floor(vC).toInt()
                val su = (((uC + (row and 1) * 0.5f) % 1f) + 1f) % 1f - 0.5f
                val sv = ((vC % 1f) + 1f) % 1f - 0.30f
                val vane = 1f - smoothstep(0.32f, 0.58f, hypot(su * 1.45f, sv * 0.88f))
                val fine = Noise.value(across * 18f * sc + cs.ox, along * 3.6f + cs.oy, 2.7f) - 0.5f
                ((vane - 0.45f) * 1.25f + fine * 0.65f).coerceIn(-1f, 1f)
            }
            SurfaceCoat.SCALES -> {
                val uC = across * 7.2f * sc + cs.ox * 0.13f
                val vC = along * 6.8f * sc + cs.oy * 0.11f
                val row = floor(vC).toInt()
                val su = (((uC + (row and 1) * 0.5f) % 1f) + 1f) % 1f - 0.5f
                val sv = ((vC % 1f) + 1f) % 1f - 0.22f
                val plate = 1f - smoothstep(0.36f, 0.56f, hypot(su * 1.16f, sv * 0.96f))
                ((plate - 0.48f) * 1.55f).coerceIn(-1f, 1f)
            }
            else -> {
                // Multi-scale fur locks: broad interlocking tufts + delicate hair tips flowing strictly along `along`.
                val lock = Noise.value(across * 13.5f * sc + cs.ox * 0.2f, along * 2.5f + cs.oy * 0.2f, 3.7f) - 0.5f
                val fine = Noise.value(across * 25.0f * sc - cs.oy * 0.17f, along * 4.2f + cs.oz * 0.19f, 8.1f) - 0.5f
                (lock * 1.38f + fine * 0.68f).coerceIn(-1f, 1f)
            }
        }
    }

    /** Evaluates pole-free directional hair/feather/scale streak on any limb, detail, or rounded torso/head. */
    private fun sampleHairBoundaryStreak(
        coat: SurfaceCoat,
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        pu: Float, pv: Float,
        uScale: Float, vScale: Float,
        isLimbAxis: Boolean,
        axisSign: Float,
        metrics: BodyMetrics,
    ): Float {
        val cs = metrics.coatSeed
        if (isLimbAxis) {
            return hairStreak2D(coat, pu * uScale, pv * vScale * axisSign, cs)
        }
        val fwd = (x - metrics.coreX) * metrics.frontX + (z - metrics.coreZ) * metrics.frontZ
        val side = (x - metrics.coreX) * (-metrics.frontZ) + (z - metrics.coreZ) * metrics.frontX
        val up = y - metrics.coreY
        val nFwd = nx * metrics.frontX + nz * metrics.frontZ
        val nSide = nx * (-metrics.frontZ) + nz * metrics.frontX
        val wU0 = (ny * ny) * (ny * ny)
        val wR0 = (nSide * nSide) * (nSide * nSide)
        val wF0 = (nFwd * nFwd) * (nFwd * nFwd)
        val inv = 1f / (wU0 + wR0 + wF0).coerceAtLeast(1e-5f)
        val wU = wU0 * inv; val wR = wR0 * inv; val wF = wF0 * inv
        var acc = 0f
        if (wU > 0.04f) acc += wU * hairStreak2D(coat, side * 1.05f, -fwd * 1.05f, cs)
        if (wR > 0.04f) {
            val acR = if (metrics.isUpright) fwd * 1.05f else (up * 0.92f - fwd * 0.38f) * 1.05f
            val alR = if (metrics.isUpright) -up * 1.05f else (-fwd * 0.92f - up * 0.38f) * 1.05f
            acc += wR * hairStreak2D(coat, acR, alR, cs)
        }
        if (wF > 0.04f) acc += wF * hairStreak2D(coat, side * 1.05f, -up * 1.05f, cs)
        return acc.coerceIn(-1f, 1f)
    }

    /** Evaluates pole-free directional coat relief (`-1..+1`) across limbs, details, and rounded bodies (IW-107b). */
    private fun sampleCoatRelief(
        coat: SurfaceCoat,
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        frontDot: Float,
        pu: Float, pv: Float,
        uScale: Float, vScale: Float,
        isLimbAxis: Boolean,
        axisSign: Float,
        isDetail: Boolean,
        earCx: Float, earCy: Float, earCz: Float,
        washLow: Float,
        washMid: Float,
        metrics: BodyMetrics,
    ): Float {
        val cs = metrics.coatSeed
        if (isLimbAxis) {
            return evaluateDirectionalCoat(coat, pu * uScale, pv * vScale * axisSign, x, y, z, nx, ny, nz, frontDot, washLow, washMid, cs)
        }
        if (isDetail) {
            val rd = sqrt((x - earCx) * (x - earCx) + (y - earCy) * (y - earCy) + (z - earCz) * (z - earCz))
            return evaluateDirectionalCoat(coat, pu * uScale, pv * vScale * 0.55f + rd * 1.15f, x, y, z, nx, ny, nz, frontDot, washLow, washMid, cs)
        }
        // Built wood is laid in planks: its grain runs along them, level, and never across.
        if (coat == SurfaceCoat.WOOD && metrics.isArchitectural) {
            return evaluateDirectionalCoat(coat, (y - metrics.minY) * 1.25f, (x + z) * 1.05f, x, y, z, nx, ny, nz, frontDot, washLow, washMid, cs)
        }
        if (coat == SurfaceCoat.CLOTH || coat == SurfaceCoat.WOOD || coat == SurfaceCoat.PAPER) {
            return evaluateDirectionalCoat(coat, pu * uScale, -(y - metrics.minY) * 1.25f, x, y, z, nx, ny, nz, frontDot, washLow, washMid, cs)
        }
        // Rounded torsos & heads: pole-free triplanar body flow (head-to-tail on back/belly/flanks, downward on chest/rump).
        val fwd = (x - metrics.coreX) * metrics.frontX + (z - metrics.coreZ) * metrics.frontZ
        val side = (x - metrics.coreX) * (-metrics.frontZ) + (z - metrics.coreZ) * metrics.frontX
        val up = y - metrics.coreY
        val nFwd = nx * metrics.frontX + nz * metrics.frontZ
        val nSide = nx * (-metrics.frontZ) + nz * metrics.frontX
        val wU0 = (ny * ny) * (ny * ny)
        val wR0 = (nSide * nSide) * (nSide * nSide)
        val wF0 = (nFwd * nFwd) * (nFwd * nFwd)
        val inv = 1f / (wU0 + wR0 + wF0).coerceAtLeast(1e-5f)
        val wU = wU0 * inv; val wR = wR0 * inv; val wF = wF0 * inv
        var acc = 0f
        if (wU > 0.04f) {
            acc += wU * evaluateDirectionalCoat(coat, side * 1.05f, -fwd * 1.05f, x, y, z, nx, ny, nz, frontDot, washLow, washMid, cs)
        }
        if (wR > 0.04f) {
            val acR = if (metrics.isUpright) fwd * 1.05f else (up * 0.92f - fwd * 0.38f) * 1.05f
            val alR = if (metrics.isUpright) -up * 1.05f else (-fwd * 0.92f - up * 0.38f) * 1.05f
            acc += wR * evaluateDirectionalCoat(coat, acR, alR, x, y, z, nx, ny, nz, frontDot, washLow, washMid, cs)
        }
        if (wF > 0.04f) {
            acc += wF * evaluateDirectionalCoat(coat, side * 1.05f, -up * 1.05f, x, y, z, nx, ny, nz, frontDot, washLow, washMid, cs)
        }
        return acc.coerceIn(-1f, 1f)
    }

    /** Evaluates feather/scale accent patterns along the exact same pole-free body flow as [sampleCoatRelief]. */
    private fun sampleDirectionalPattern(
        pattern: SkinPattern,
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        pu: Float, pv: Float,
        uScale: Float, vScale: Float,
        isLimbAxis: Boolean,
        axisSign: Float,
        isDetail: Boolean,
        earCx: Float, earCy: Float, earCz: Float,
        washLow: Float,
        washMid: Float,
        metrics: BodyMetrics,
    ): FloatArray {
        val wU = (washMid - 0.5f) * 0.03f
        val wV = (washLow - 0.5f) * 0.03f
        if (isLimbAxis) {
            return evaluatePatternRelief(pattern, pu * uScale + wU, pv * vScale * axisSign + wV, x, y, z, vScale, 0f)
        }
        if (isDetail) {
            val rd = sqrt((x - earCx) * (x - earCx) + (y - earCy) * (y - earCy) + (z - earCz) * (z - earCz))
            return evaluatePatternRelief(pattern, pu * uScale + wU, pv * vScale * 0.55f + rd * 1.15f + wV, x, y, z, vScale, 0f)
        }
        val fwd = (x - metrics.coreX) * metrics.frontX + (z - metrics.coreZ) * metrics.frontZ
        val side = (x - metrics.coreX) * (-metrics.frontZ) + (z - metrics.coreZ) * metrics.frontX
        val up = y - metrics.coreY
        val nFwd = nx * metrics.frontX + nz * metrics.frontZ
        val nSide = nx * (-metrics.frontZ) + nz * metrics.frontX
        val wtU0 = (ny * ny) * (ny * ny)
        val wtR0 = (nSide * nSide) * (nSide * nSide)
        val wtF0 = (nFwd * nFwd) * (nFwd * nFwd)
        val inv = 1f / (wtU0 + wtR0 + wtF0).coerceAtLeast(1e-5f)
        val wtU = wtU0 * inv; val wtR = wtR0 * inv; val wtF = wtF0 * inv
        var pSum = 0f; var rSum = 0f
        if (wtU > 0.04f) {
            val o = evaluatePatternRelief(pattern, side * 1.05f + wU, -fwd * 1.05f + wV, x, y, z, vScale, 0f)
            pSum += wtU * o[0]; rSum += wtU * o[1]
        }
        if (wtR > 0.04f) {
            val acR = if (metrics.isUpright) fwd * 1.05f else (up * 0.92f - fwd * 0.38f) * 1.05f
            val alR = if (metrics.isUpright) -up * 1.05f else (-fwd * 0.92f - up * 0.38f) * 1.05f
            val o = evaluatePatternRelief(pattern, acR + wU, alR + wV, x, y, z, vScale, 0f)
            pSum += wtR * o[0]; rSum += wtR * o[1]
        }
        if (wtF > 0.04f) {
            val o = evaluatePatternRelief(pattern, side * 1.05f + wU, -up * 1.05f + wV, x, y, z, vScale, 0f)
            pSum += wtF * o[0]; rSum += wtF * o[1]
        }
        return floatArrayOf(pSum.coerceIn(0f, 1f), rSum.coerceIn(-1f, 1f))
    }

    /**
     * Evaluates directional hand-painted brush strokes along the body (`-1..+1` relief) readable at 0.7 m close up:
     * silky fur locks, layered feathers with quills & barbules, scalloped scales, woven cloth drape, sinuous wood grain,
     * plus glazed porcelain, brushed metal, clear glass, dry-brush stone, and handmade Xuan paper (IW-81 / IW-86 / IW-107b).
     */
    private fun evaluateDirectionalCoat(
        coat: SurfaceCoat,
        across: Float,
        along: Float,
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        frontDot: Float,
        washLow: Float,
        washMid: Float,
        cs: CoatSeed = coatSeedOf(0L),
    ): Float = when (coat) {
        SurfaceCoat.SMOOTH -> 0f
        SurfaceCoat.FUR -> {
            // Silky hand-painted fur locks sweeping smoothly along `along` (directional, never noisy or corduroy).
            val sc = cs.strandScale
            val curl = (washLow - 0.5f) * 0.42f + (washMid - 0.5f) * 0.16f
            val uA = across * 13.0f * sc + curl * 2.2f + cs.ox * 0.11f
            val vA = along * 2.9f * sc + cs.oy * 0.09f
            val row = floor(vA).toInt()
            val col = floor(uA + (row and 1) * 0.5f).toInt()
            val jitterV = (Noise.value(col * 3.1f + 1.7f, row * 2.7f - 0.9f, 4.2f) - 0.5f) * 0.68f
            val jitterU = (Noise.value(col * 2.3f - 4.1f, row * 3.7f + 2.1f, 7.3f) - 0.5f) * 0.30f
            val fu = ((((uA + (row and 1) * 0.5f) % 1f) + 1f) % 1f - 0.5f) + jitterU
            val fv = (((vA + jitterV) % 1f) + 1f) % 1f
            val halfW = (0.32f * (1f - fv * 0.62f)).coerceAtLeast(0.08f)
            val tuft = (1f - smoothstep(halfW * 0.25f, halfW, abs(fu))) *
                smoothstep(0.0f, 0.26f, fv) * (1f - smoothstep(0.68f, 1.0f, fv))
            // Smooth anisotropic hair strands (6:1 elongation along `along`) with zero high-frequency speckle.
            val s1 = Noise.value(across * 22f * sc + curl * 3.2f + cs.ox * 0.15f, along * 3.8f + cs.oy * 0.13f, 2.3f)
            val s2 = Noise.value(across * 12f * sc - curl * 1.8f + cs.oz * 0.17f, along * 2.2f + cs.ox * 0.11f, 6.1f)
            val strands = (s1 - 0.5f) * 0.90f + (s2 - 0.5f) * 0.55f
            val undercoat = (1f - tuft) * smoothstep(0.42f, 0.88f, 1f - fv) * 0.26f
            (tuft * 0.58f + strands * 0.58f - undercoat).coerceIn(-1f, 1f)
        }
        SurfaceCoat.FEATHERS -> {
            // Imbricated overlapping plume strokes pointing along `along`, with central quill and gentle barbules.
            val sc = cs.strandScale
            val uCell = across * 6.2f * sc + (washLow - 0.5f) * 0.18f + cs.ox * 0.08f
            val vCell = along * 4.8f * sc + (washMid - 0.5f) * 0.14f + cs.oy * 0.08f
            val row = floor(vCell).toInt()
            val su = (((uCell + (row and 1) * 0.5f) % 1f) + 1f) % 1f - 0.5f
            val sv = ((vCell % 1f) + 1f) % 1f - 0.30f // -0.30 base -> +0.70 rounded tip
            val d = hypot(su * 1.48f, sv * 0.88f)
            val inside = 1f - smoothstep(0.46f, 0.58f, d)
            val underEdge = smoothstep(0.48f, 0.58f, d) * (1f - smoothstep(0.60f, 0.74f, d)) * smoothstep(-0.20f, 0.25f, sv)
            val quill = (1f - smoothstep(0.015f, 0.085f, abs(su))) * inside * 0.65f
            val barbules = sin((abs(su) * 16f - sv * 10f) * PI.toFloat()) * inside * 0.30f
            val crown = smoothstep(0.10f, 0.44f, d) * inside * smoothstep(0.35f, -0.20f, sv) * 0.34f
            (quill + barbules + crown - underEdge * 0.95f).coerceIn(-1f, 1f)
        }
        SurfaceCoat.SCALES -> {
            // Overlapping crescent scale plates aligned head-to-tail along `along`, with crisp recessed under-lip.
            val sc = cs.strandScale
            val uCell = across * 7.2f * sc + (washLow - 0.5f) * 0.14f + cs.ox * 0.08f
            val vCell = along * 6.8f * sc + (washMid - 0.5f) * 0.14f + cs.oy * 0.08f
            val row = floor(vCell).toInt()
            val su = (((uCell + (row and 1) * 0.5f) % 1f) + 1f) % 1f - 0.5f
            val sv = ((vCell % 1f) + 1f) % 1f - 0.22f
            val d = hypot(su * 1.18f, sv * 0.96f)
            val inside = 1f - smoothstep(0.46f, 0.56f, d)
            val underLip = smoothstep(0.48f, 0.58f, d) * (1f - smoothstep(0.60f, 0.74f, d))
            val crownHi = smoothstep(0.12f, 0.44f, d) * inside * smoothstep(0.40f, -0.25f, sv)
            val stria = sin(su * 20f) * inside * 0.16f
            (crownHi * 0.88f + stria - underLip * 0.95f).coerceIn(-1f, 1f)
        }
        SurfaceCoat.CLOTH -> {
            // Flowing painted silk/linen drape folds along `along` + fine directional warp/weft brush weave.
            val foldPhase = across * 5.2f + sin(along * 1.4f + washLow * 3.2f) * 0.45f
            val drape = sin(foldPhase * PI.toFloat() * 2f) * 0.48f
            val warp = (Noise.value(across * 28f, along * 6.5f, 1.3f) - 0.5f) * 0.95f
            val weft = (Noise.value(across * 6.5f, along * 24f, 5.7f) - 0.5f) * 0.52f
            val brush = (warp + weft) * 0.62f
            (drape + brush).coerceIn(-1f, 1f)
        }
        SurfaceCoat.WOOD -> woodGrain(across + cs.ox * 0.1f, along, washLow)
        SurfaceCoat.GLAZE -> {
            // Celadon / porcelain glaze (IW-86): luminous specular shine sweep, fine ice-crackle veins, soft glaze edge.
            val specDir = ny * 0.66f + frontDot * 0.68f + (nx * 0.18f - nz * 0.14f)
            val shineBand = smoothstep(0.56f, 0.84f, specDir + (washLow - 0.5f) * 0.10f)
            val glazeEdge = smoothstep(0.32f, 0.04f, abs(specDir - 0.36f)) * (1f - smoothstep(0.52f, 0.74f, specDir)) * 0.26f
            // Sparse celadon ice-crackle (`binglie`): fine warped cellular ridges, never busy scales.
            val cs = 3.4f
            val wx = x * cs + (washLow - 0.5f) * 0.45f
            val wy = y * cs + (washMid - 0.5f) * 0.45f
            val wz = z * cs - (washLow - 0.5f) * 0.38f
            val c1 = abs(Noise.value(wx, wy, wz) - 0.5f)
            val c2 = abs(Noise.value(wx * 1.37f + 7.3f, wy * 1.37f - 4.1f, wz * 1.37f + 2.9f) - 0.5f)
            val crackleA = 1f - smoothstep(0.012f, 0.042f, c1)
            val crackleB = (1f - smoothstep(0.010f, 0.036f, c2)) * smoothstep(0.38f, 0.68f, washMid)
            val crackle = max(crackleA, crackleB * 0.75f) * 0.78f
            val pooledLip = smoothstep(-0.35f, -0.05f, -ny) * smoothstep(0.42f, 0.68f, washLow) * 0.24f
            (shineBand * 0.98f + glazeEdge - crackle - pooledLip).coerceIn(-1f, 1f)
        }
        SurfaceCoat.METAL -> {
            // Burnished metal (IW-86): high-contrast anisotropic specular ribbon + dark reflected valley + fine brushed grain.
            val viewDot = ny * 0.64f + frontDot * 0.70f + (washLow - 0.5f) * 0.08f
            val primaryShine = smoothstep(0.58f, 0.82f, viewDot)
            val rimGlint = smoothstep(0.28f, 0.02f, abs(frontDot)) * smoothstep(-0.15f, 0.55f, ny) * 0.58f
            val darkBand = smoothstep(0.10f, 0.36f, viewDot) * (1f - smoothstep(0.42f, 0.62f, viewDot)) * 0.72f
            val brushed = (Noise.value(across * 26f, along * 4.2f, x * 2.1f + y * 2.1f) - 0.5f) * 0.48f
            val edgeStroke = (1f - smoothstep(0.015f, 0.055f, abs(viewDot - 0.54f))) * 0.35f
            (primaryShine * 1.05f + rimGlint + brushed + edgeStroke - darkBand).coerceIn(-1f, 1f)
        }
        SurfaceCoat.GLASS -> {
            // Clear glass / wet translucent veil (IW-86): narrow curved shine streak + crisp wet Fresnel edge + airy ripple.
            val spec = ny * 0.56f + frontDot * 0.78f
            val glint = smoothstep(0.66f, 0.90f, spec + (washMid - 0.5f) * 0.08f)
            val fresnel = smoothstep(0.42f, 0.08f, abs(frontDot)) * 0.62f
            val wetEdge = (1f - smoothstep(0.02f, 0.08f, abs(spec - 0.58f))) * 0.30f
            val ripple = sin((along * 4.5f + washLow * 2.2f) * PI.toFloat()) * 0.18f
            (glint * 0.95f + fresnel + ripple - wetEdge).coerceIn(-1f, 1f)
        }
        SurfaceCoat.STONE -> {
            // Carved stone (IW-86): dry-brush axe-cut clefts (`cunfa`), chiseled facet edge, subtle mineral speckle.
            val facet = Noise.cloud(x * 3.8f + 1.3f, y * 4.6f - 2.7f, z * 3.8f + 4.1f)
            val stepEdge = (1f - smoothstep(0.02f, 0.075f, abs(facet - 0.48f))) * 0.85f
            val cleft = (1f - smoothstep(0.015f, 0.052f, abs(Noise.value(x * 5.2f + facet * 1.6f, y * 2.8f, z * 5.2f) - 0.5f))) * 0.72f
            val dryBrush = (Noise.value(across * 16f + facet * 3f, along * 5.5f, z * 4f) - 0.5f) * 0.58f
            val speck = smoothstep(0.76f, 0.92f, Noise.value(x * 24f, y * 24f, z * 24f)) * 0.55f
            val ridgeHi = smoothstep(0.56f, 0.78f, facet) * 0.46f
            (ridgeHi + speck + dryBrush - max(stepEdge, cleft)).coerceIn(-1f, 1f)
        }
        SurfaceCoat.PAPER -> {
            // Handmade Xuan paper (IW-86): fine mulberry fiber threads, mineral brush-edge bloom, subtle fold tooth.
            val f1 = Noise.value(across * 24f + washLow * 2.5f, along * 4.2f, 2.3f)
            val f2 = Noise.value(across * 4.5f, along * 22f + washMid * 2.5f, 6.7f)
            val fibers = (smoothstep(0.68f, 0.86f, f1) + smoothstep(0.70f, 0.88f, f2)) * 0.46f
            val brushEdge = (1f - smoothstep(0.025f, 0.085f, abs(washLow - 0.52f))) * 0.62f
            val tooth = (Noise.value(x * 18f, y * 18f, z * 18f) - 0.5f) * 0.42f
            val fold = sin((across * 3.0f + along * 0.7f) * PI.toFloat()) * 0.20f
            (fibers + tooth + fold - brushEdge).coerceIn(-1f, 1f)
        }
    }

    /**
     * Wood as coloured Chinese painting has it: a quiet grain drawn out along the length ([along]), in two near tones,
     * with no dark lines and no waves.
     */
    internal fun woodGrain(across: Float, along: Float, wash: Float): Float {
        val a = across * 7f + (wash - 0.5f) * 0.4f
        val tone = smoothstep(0.40f, 0.60f, Noise.value(a, along * 0.5f, 3.9f)) - 0.5f
        val fibre = Noise.value(across * 22f, along * 1.6f, 1.7f) - 0.5f
        return (tone * 0.45f + fibre * 0.30f).coerceIn(-0.4f, 0.4f)
    }

    /** Returns `(patternStrength, paintedRelief)` where relief in `-1..+1` adds shadow-lip & crown depth close up (IW-77). */
    private fun evaluatePatternRelief(
        pattern: SkinPattern,
        uIn: Float, vIn: Float,
        x: Float, y: Float, z: Float,
        scale3d: Float,
        hairStreak: Float = 0f,
    ): FloatArray {
        val u = uIn - floor(uIn)
        val v = vIn - floor(vIn)
        return when (pattern) {
            SkinPattern.NONE -> floatArrayOf(0f, 0f)
            SkinPattern.LEIWEN -> {
                val gu = abs(((u * 5f) % 1f) - 0.5f)
                val gv = abs(((v * 5f) % 1f) - 0.5f)
                val m = max(gu, gv)
                val outer = smoothstep(0.34f, 0.385f, m) * (1f - smoothstep(0.425f, 0.47f, m))
                val inner = smoothstep(0.15f, 0.195f, m) * (1f - smoothstep(0.23f, 0.275f, m))
                val gap = 1f - smoothstep(0.32f, 0.54f, Noise.value(uIn * 5f + 3.1f, vIn * 5f - 1.7f, 2.3f)) * 0.36f
                val strength = ((outer + inner * 0.88f) * gap).coerceIn(0f, 1f) * 0.95f
                // Embossed lacquer relief: subtle incised groove next to raised gold ridge.
                val mShifted = max(abs((((u + 0.012f) * 5f) % 1f) - 0.5f), abs((((v + 0.012f) * 5f) % 1f) - 0.5f))
                val groove = (smoothstep(0.34f, 0.385f, mShifted) * (1f - smoothstep(0.425f, 0.47f, mShifted)) - outer) * 0.85f
                floatArrayOf(strength, (strength * 0.55f - groove * 0.95f).coerceIn(-1f, 1f))
            }
            SkinPattern.SCALES -> {
                val row = floor(v * 4.5f).toInt()
                val su = (((u * 4f + (row and 1) * 0.5f) % 1f) + 1f) % 1f - 0.5f
                val sv = ((v * 4.5f) % 1f) - 0.18f
                val d = hypot(su * 1.12f, sv)
                val rim = smoothstep(0.38f, 0.47f, d) * (1f - smoothstep(0.56f, 0.67f, d))
                val core = (1f - smoothstep(0.10f, 0.44f, d)) * 0.28f
                val strength = (rim * 1.05f + core).coerceIn(0f, 1f)
                // Shadow recess immediately outside each overlapping scale lip + raised crown highlight + fine radial ridge.
                val underLip = smoothstep(0.54f, 0.64f, d) * (1f - smoothstep(0.66f, 0.78f, d))
                val crownHi = smoothstep(0.18f, 0.40f, d) * (1f - smoothstep(0.44f, 0.56f, d)) * smoothstep(-0.35f, 0.30f, -sv)
                val stria = (sin(su * 26f) * 0.22f) * (1f - smoothstep(0.45f, 0.58f, d))
                floatArrayOf(strength, (crownHi * 0.82f + stria - underLip * 0.92f).coerceIn(-1f, 1f))
            }
            SkinPattern.CLOUDS -> {
                val s = scale3d * 1.35f
                val n = Noise.cloud(x * s + 2f, y * s + 5f, z * s + 1.3f)
                val sw = Noise.cloud(x * s * 2.1f - n * 1.1f, y * s * 2.1f + 1f, z * s * 2.1f - 0.7f)
                val f = n * 0.62f + sw * 0.38f + hairStreak * 0.04f
                val strength = smoothstep(0.45f, 0.68f, f) * 0.92f
                val edgePool = smoothstep(0.42f, 0.50f, f) * (1f - smoothstep(0.50f, 0.58f, f))
                val crown = smoothstep(0.58f, 0.76f, f)
                floatArrayOf(strength, (crown * 0.55f - edgePool * 0.70f).coerceIn(-1f, 1f))
            }
            SkinPattern.STRIPES -> {
                val s = scale3d * 1.2f
                val warp = Noise.cloud(x * s * 1.8f, y * s * 1.8f, z * s * 1.8f)
                val wave = sin(((x * 2.6f + y * 1.4f + z * 0.8f) * s + warp * 1.1f + hairStreak * 0.11f) * PI.toFloat() * 2f)
                val strength = smoothstep(0.22f, 0.70f, wave * 0.5f + 0.5f) * 0.92f
                val tuftRelief = hairStreak * 0.55f * (0.45f + 0.55f * strength)
                floatArrayOf(strength, tuftRelief.coerceIn(-1f, 1f))
            }
            SkinPattern.FEATHERS -> {
                val row = floor(v * 4.5f).toInt()
                val su = (((u * 4f + (row and 1) * 0.5f) % 1f) + 1f) % 1f - 0.5f
                val sv = ((v * 4.5f) % 1f) - 0.28f
                val d = hypot(su * 1.42f, sv * 0.84f)
                val arc = smoothstep(0.32f, 0.42f, d) * (1f - smoothstep(0.50f, 0.62f, d))
                val quill = (1f - smoothstep(0.02f, 0.10f, abs(su))) * smoothstep(0.0f, 0.35f, sv + 0.25f) * 0.52f
                val strength = (arc * 1.05f + quill).coerceIn(0f, 1f)
                // Barbule brush strokes fanning from central quill + recessed overlap shadow beneath each vane tip.
                val barb = sin((abs(su) * 16f - sv * 10f) * PI.toFloat()) * (1f - smoothstep(0.44f, 0.58f, d)) * 0.38f
                val overlapShade = smoothstep(0.48f, 0.58f, d) * (1f - smoothstep(0.60f, 0.72f, d))
                floatArrayOf(strength, (quill * 0.72f + barb - overlapShade * 0.88f).coerceIn(-1f, 1f))
            }
            SkinPattern.PLANKS -> {
                val plank = (v * 8f) % 1f
                val seam = smoothstep(0.0f, 0.055f, plank) * smoothstep(0.0f, 0.055f, 1f - plank)
                val woodGrain = smoothstep(0.45f, 0.78f, Noise.value(u * 12f, v * 48f, 3.7f)) * 0.22f
                val strength = ((1f - seam) * 0.78f + woodGrain).coerceIn(0f, 1f)
                floatArrayOf(strength, (woodGrain * 0.5f - (1f - seam) * 0.55f).coerceIn(-1f, 1f))
            }
        }
    }

    /** Bleeds covered edge pixels outward into chart gutters so bilinear filtering never pulls background colour. */
    private fun dilateGutter(pixels: IntArray, covered: ByteArray, w: Int, h: Int, passes: Int, cancel: CancelCheck, fallback: Int) {
        val nextCov = covered.copyOf()
        val nextPix = pixels.copyOf()
        repeat(passes) {
            var changed = false
            for (y in 0 until h) {
                cancel.check()
                val row = y * w
                for (x in 0 until w) {
                    val idx = row + x
                    if (covered[idx].toInt() != 0) continue
                    var r = 0; var g = 0; var b = 0; var n = 0
                    if (x > 0 && covered[idx - 1].toInt() != 0) { val c = pixels[idx - 1]; r += (c shr 16) and 255; g += (c shr 8) and 255; b += c and 255; n++ }
                    if (x + 1 < w && covered[idx + 1].toInt() != 0) { val c = pixels[idx + 1]; r += (c shr 16) and 255; g += (c shr 8) and 255; b += c and 255; n++ }
                    if (y > 0 && covered[idx - w].toInt() != 0) { val c = pixels[idx - w]; r += (c shr 16) and 255; g += (c shr 8) and 255; b += c and 255; n++ }
                    if (y + 1 < h && covered[idx + w].toInt() != 0) { val c = pixels[idx + w]; r += (c shr 16) and 255; g += (c shr 8) and 255; b += c and 255; n++ }
                    if (n > 0) {
                        nextPix[idx] = (0xFF shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
                        nextCov[idx] = 1
                        changed = true
                    }
                }
            }
            if (!changed) return@repeat
            System.arraycopy(nextPix, 0, pixels, 0, pixels.size)
            System.arraycopy(nextCov, 0, covered, 0, covered.size)
        }
        for (i in pixels.indices) if (covered[i].toInt() == 0) pixels[i] = fallback
    }

    private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun packArgb(r: Float, g: Float, b: Float): Int {
        val ri = (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        val gi = (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        val bi = (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
    }
}
