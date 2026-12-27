package dev.inkweaver.app.content

import kotlin.math.exp
import kotlin.math.atan2
import kotlin.math.abs
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import dev.inkweaver.app.paint.PaperPlaceTones
import dev.inkweaver.app.paint.InkShape
import dev.inkweaver.app.paint.InkPiece
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import dev.inkweaver.app.paint.PreparedMeshData
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureParameter
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.WorldSkyGround
import dev.inkweaver.app.paint.WorldTextures
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Owns the 3D paper-proxy quad and stroke-spread waiting overlay used during Enter/Return
 * transitions so `AttachmentPanelComponent` is never faded over the 3D world.
 *
 * Uses Compose [CanvasDrawScope] calling the exact same `drawMargin`, `drawInkStroke`,
 * and `buildSmoothStrokePath` functions as the live Xuan paper panel (single implementation).
 */
internal class PaperProxyOverlay {
    private companion object {
        /** Each band is thinner than the scroll that hides its edge. */
        const val STRIPS = 24
    }

    private val sampler = WorldTextures.makeClampSampler()
    private val drawOrder = DrawOrderGroup.create()

    private var quadMesh: MeshResource? = null
    private var proxyMat: UnlitMaterial? = null
    private var waitMat: UnlitMaterial? = null
    private var proxyTex: TextureResource? = null
    private var waitTex: TextureResource? = null
    private var proxyEntity: Entity? = null
    private var waitEntity: Entity? = null

    private var scroll: ScrollWayIn? = null
    private var rollMat: UnlitMaterial? = null
    private val stripMeshes = ArrayList<MeshResource>()
    private val strips = ArrayList<Entity>()

    fun attachTo(addEntity: (Entity) -> Unit) {
        val quadData = WorldSkyGround.buildPaperProxyQuad(
            ContractToWorldTransform.PAPER_PANEL_WIDTH_M,
            ContractToWorldTransform.PAPER_PANEL_HEIGHT_M,
        )
        val mesh = PaintedBatchRenderer.uploadMesh(quadData, "inkweaver_paper_proxy_quad")
        val pMat = PaintedBatchRenderer.makeMaterial(
            tex = null,
            sampler = sampler,
            blending = BlendingMode.TRANSPARENT,
            culling = MaterialCullingMode.NONE,
            depthWrite = false,
            opacity = 0f,
        )
        val pEnt = ModelEntity(mesh, pMat).apply {
            setName("InkPaperProxyQuad")
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrder, 100)
            components[ModelComponent::class.java]?.isVisible = false
        }

        val blankTex = WorldTextures.uploadBitmap(
            Bitmap.createBitmap(IntArray(16 * 16), 16, 16, Bitmap.Config.ARGB_8888).apply {
                isPremultiplied = false
            },
            "inkweaver_paper_wait_blank",
            premultiplied = false,
        )
        val wMat = PaintedBatchRenderer.makeMaterial(
            tex = blankTex,
            sampler = sampler,
            blending = BlendingMode.TRANSPARENT,
            culling = MaterialCullingMode.NONE,
            depthWrite = false,
            opacity = 0f,
        )
        val wEnt = ModelEntity(mesh, wMat).apply {
            setName("InkPaperWaitWash")
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrder, 101)
            components[ModelComponent::class.java]?.isVisible = false
        }

        attachStrips(addEntity)
        scroll = ScrollWayIn(sampler).also { addEntity(it.holder) }
        quadMesh = mesh
        proxyMat = pMat
        waitMat = wMat
        waitTex = blankTex
        proxyEntity = pEnt
        waitEntity = wEnt
        addEntity(pEnt)
        addEntity(wEnt)
    }

    /** The sheet in bands, top first, so that it can hang out of a rolled scroll as far as that has turned. */
    private fun attachStrips(addEntity: (Entity) -> Unit) {
        val material = PaintedBatchRenderer.makeMaterial(
            tex = null,
            sampler = sampler,
            blending = BlendingMode.TRANSPARENT,
            culling = MaterialCullingMode.NONE,
            depthWrite = false,
            opacity = 1f,
        )
        rollMat = material
        val hw = ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f
        val h = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M
        val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
        for (i in 0 until STRIPS) {
            val high = 1f - i.toFloat() / STRIPS
            val low = 1f - (i + 1f) / STRIPS
            val mesh = PaintedBatchRenderer.uploadMesh(
                PreparedMeshData(
                    MeshModel(
                        positions = listOf(
                            Vector3(-hw, (low - 0.5f) * h, 0f), Vector3(hw, (low - 0.5f) * h, 0f),
                            Vector3(hw, (high - 0.5f) * h, 0f), Vector3(-hw, (high - 0.5f) * h, 0f),
                        ),
                        triangleIndices = listOf(0, 1, 2, 0, 2, 3),
                        normals = null,
                        uv0 = listOf(Vector2(0f, low), Vector2(1f, low), Vector2(1f, high), Vector2(0f, high)),
                        colors = null,
                    ),
                    BoundingBox(Vector3.ZERO, Vector3(hw, h * 0.5f, 0.02f)),
                ),
                "inkweaver_sheet_strip_$i",
            )
            stripMeshes += mesh
            val strip = ModelEntity(mesh, material).apply {
                setName("InkSheetStrip$i")
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrder, 103)
                components[ModelComponent::class.java]?.isVisible = false
            }
            PaintedBatchRenderer.setTransform(strip, pos = Vector3(c.x, c.y, c.z))
            strips += strip
            addEntity(strip)
        }
    }

    /** Shows the upper [open] share of the last snapshot; below zero nothing of it. */
    fun showRolled(open: Float) {
        for ((i, strip) in strips.withIndex()) {
            strip.components[ModelComponent::class.java]?.isVisible = (i + 0.5f) / strips.size <= open
        }
    }

    /** Renders the live Xuan paper snapshot and stroke-spread overlay via shared `DrawScope` helpers. */
    fun uploadSnapshot(
        brushes: InkPaperBrushes,
        strokes: List<InkStroke>,
        bounds: CanvasPanelBounds,
        story: List<InkStroke> = emptyList(),
        marks: List<SealMark> = emptyList(),
    ) {
        val proxyBmp = renderProxyBitmap(brushes, strokes, bounds, story, marks)
        val newProxyTex = WorldTextures.uploadBitmap(proxyBmp, "inkweaver_paper_proxy")
        proxyTex?.close()
        proxyTex = newProxyTex
        proxyMat?.setBaseColorTextureParameter(MaterialTextureParameter(newProxyTex, sampler))
        rollMat?.setBaseColorTextureParameter(MaterialTextureParameter(newProxyTex, sampler))

        val spreadBmp = renderInkSpreadBitmap(strokes, bounds)
        val newSpreadTex = WorldTextures.uploadBitmap(spreadBmp, "inkweaver_paper_spread", premultiplied = false)
        waitTex?.close()
        waitTex = newSpreadTex
        waitMat?.setBaseColorTextureParameter(MaterialTextureParameter(newSpreadTex, sampler))
        scroll?.paint(newProxyTex)
    }

    fun update(
        proxyActive: Boolean,
        paperOpacity: Float,
        worldOpacity: Float,
        phase: EnterWorldTimeline.Phase,
        inkWaitProgress: Float,
        waitElapsedSec: Float = 0f,
        wayIn: Float = 0f,
    ) {
        val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
        // The way in has the sheet in its own hands: no flat sheet beside the scroll.
        val unrolling = proxyActive && phase == EnterWorldTimeline.Phase.FADING_IN
        scroll?.show(if (unrolling) wayIn * EnterWorldTimeline.WAY_IN_SECONDS else -1f)
        val showProxy = proxyActive && !unrolling && paperOpacity > 0.005f
        val lift = (1f - paperOpacity) * 0.36f + worldOpacity * 0.16f
        val proxyZ = c.z - lift
        proxyEntity?.let { ent ->
            ent.components[ModelComponent::class.java]?.isVisible = showProxy
            proxyMat?.setOpacity(if (showProxy) paperOpacity else 0f)
            if (showProxy) {
                // Smooth continuous forward drift into the waiting world (-Z is forward in world space).
                PaintedBatchRenderer.setTransform(
                    ent,
                    pos = Vector3(c.x, c.y + lift * 0.16f, proxyZ),
                    scale = Vector3(1f + 0.08f * lift),
                )
            }
        }

        // Ink wash begins immediately on press, breathes gently throughout even slow builds (never freezes at t=2.2s), and fades cleanly with paperOpacity during FADING_IN.
        val waitActive = showProxy &&
            (phase == EnterWorldTimeline.Phase.ENTERING_BUILD || phase == EnterWorldTimeline.Phase.FADING_IN) &&
            (inkWaitProgress > 0.005f || waitElapsedSec > 0.005f)
        waitEntity?.let { ent ->
            val pulse = 0.5f - 0.5f * cos((waitElapsedSec.coerceAtLeast(inkWaitProgress * 2.2f)) * 2.6f)
            val swell = (0.36f + 0.58f * pulse)
            val wa = if (waitActive) (swell * paperOpacity).coerceIn(0f, 0.92f) else 0f
            ent.components[ModelComponent::class.java]?.isVisible = wa > 0.01f
            waitMat?.setOpacity(wa)
            if (wa > 0.01f) {
                val washLift = (0.04f + 0.10f * pulse)
                PaintedBatchRenderer.setTransform(
                    ent,
                    pos = Vector3(c.x, c.y + lift * 0.16f + washLift * 0.22f, proxyZ + 0.012f - washLift * 0.35f),
                    scale = Vector3(1f + 0.08f * lift + 0.11f * pulse),
                )
            }
        }
    }

    fun release() {
        scroll?.release(); scroll = null
        proxyMat?.close(); proxyMat = null
        waitMat?.close(); waitMat = null
        quadMesh?.close(); quadMesh = null
        proxyTex?.close(); proxyTex = null
        waitTex?.close(); waitTex = null
        rollMat?.close(); rollMat = null
        stripMeshes.forEach { it.close() }; stripMeshes.clear()
        strips.clear()
        proxyEntity = null
        waitEntity = null
    }

    private fun renderInkLayerImage(strokes: List<InkStroke>, w: Int, h: Int): ImageBitmap {
        val iw = w.coerceAtLeast(1)
        val ih = h.coerceAtLeast(1)
        val raw = SumiInkEngine.renderStrokesToPixels(iw, ih, strokes, FreeInkCanvasMetrics(iw.toFloat(), ih.toFloat()))
        for (i in raw.indices) raw[i] = premultiplyArgb(raw[i])
        return Bitmap.createBitmap(raw, iw, ih, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    private fun renderProxyBitmap(
        brushes: InkPaperBrushes,
        strokes: List<InkStroke>,
        bounds: CanvasPanelBounds,
        story: List<InkStroke>,
        marks: List<SealMark>,
        w: Int = ContractToWorldTransform.PAPER_PANEL_WIDTH_DP.toInt(),
        h: Int = ContractToWorldTransform.PAPER_PANEL_HEIGHT_DP.toInt(),
    ): Bitmap {
        val imageBitmap = ImageBitmap(w, h)
        val metrics = FreeInkCanvasMetrics(bounds.width, bounds.height)
        val inkLayer = renderInkLayerImage(strokes, bounds.width.toInt(), bounds.height.toInt())
        val storyInk = story.takeIf { it.isNotEmpty() }
            ?.let { renderInkLayerImage(it, bounds.width.toInt(), bounds.height.toInt()) }
        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = ComposeCanvas(imageBitmap),
            size = Size(w.toFloat(), h.toFloat()),
        ) {
            drawPaperSheetBackground(brushes.xuanBrush, brushes.vignetteBrush)
            translate(left = bounds.left, top = bounds.top) {
                drawMargin(metrics)
                drawImage(
                    image = inkLayer,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(inkLayer.width, inkLayer.height),
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(bounds.width.toInt().coerceAtLeast(1), bounds.height.toInt().coerceAtLeast(1)),
                )
                drawSheetAdditions(metrics, storyInk, marks)
            }
        }
        return imageBitmap.asAndroidBitmap()
    }

    private fun renderInkSpreadBitmap(
        strokes: List<InkStroke>,
        bounds: CanvasPanelBounds,
        w: Int = 540,
        h: Int = 340,
    ): Bitmap {
        val imageBitmap = ImageBitmap(w, h)
        val sx = w.toFloat() / ContractToWorldTransform.PAPER_PANEL_WIDTH_DP
        val sy = h.toFloat() / ContractToWorldTransform.PAPER_PANEL_HEIGHT_DP
        val metrics = FreeInkCanvasMetrics(bounds.width * sx, bounds.height * sy)
        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = ComposeCanvas(imageBitmap),
            size = Size(w.toFloat(), h.toFloat()),
        ) {
            translate(left = bounds.left * sx, top = bounds.top * sy) {
                for ((sw, alpha) in listOf(54f to 28f / 255f, 32f to 46f / 255f, 16f to 68f / 255f)) {
                    val washColor = Color(0xFF24201C).copy(alpha = alpha)
                    for (stroke in strokes) {
                        if (stroke.points.isEmpty()) continue
                        if (stroke.points.size == 1) {
                            drawCircle(washColor, radius = sw * 0.5f, center = metrics.paperToCanvas(stroke.points[0]))
                        } else {
                            drawPath(
                                path = buildSmoothStrokePath(stroke.points, metrics),
                                color = washColor,
                                style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        }
                    }
                }
            }
        }
        return imageBitmap.asAndroidBitmap().apply { isPremultiplied = false }
    }
}

/** Where the paper of the way in is [s] seconds after it was struck. Pure Kotlin. */
internal object ScrollMotion {
    /** The ring of paper stands this far from the eye; the sheet starts nearer, at its own place. */
    const val RADIUS = 1.75f
    val START_SCALE = -ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.z / RADIUS
    /** Half of the sheet's own angle, in radians. */
    val HALF_SHEET = atan2(ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f, -ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.z)
    const val CLOSED_AT = 2.5f

    /** How big the scroll is about the eye: it dents, springs, and draws back to [RADIUS]. Never nearer than at first. */
    fun scale(s: Float): Float {
        val spring = 0.07f * exp(-s / 0.18f) * abs(sin(s * 16f))
        return START_SCALE + (1f - START_SCALE) * smoothstep(0.15f, 0.65f, s) + spring
    }

    /** How far round, from straight ahead to each side, the paper has unrolled. */
    fun front(s: Float): Float = HALF_SHEET + (PI.toFloat() - HALF_SHEET) * smoothstep(0.65f, CLOSED_AT, s)

    /** How deep the [layer]th painted range has drawn back, as a multiple of [RADIUS]: far first, then the nearer. */
    fun depth(layer: Int, s: Float): Float {
        val from = CLOSED_AT + 0.05f + 0.35f * layer
        return 1f + floatArrayOf(13f, 7f, 3f)[layer] * smoothstep(from, from + 1.2f, s)
    }
}

/**
 * Into the scroll (IW-223): the two rods fly apart, the paper unrolls and closes in a ring round the person with a
 * painted landscape on it and the person's own drawing in the middle, then it gains depth layer by layer and is gone.
 * Everything is built about the eye, so that growing it moves it away without changing how it looks.
 */
private class ScrollWayIn(private val sampler: MaterialTextureSampler) {
    private val eyeY = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.y
    private val order = DrawOrderGroup.create()
    val holder = Entity().apply { setName("InkScroll") }
    private val pieces = ArrayList<InkPiece>()
    private val halfHigh = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.5f / ScrollMotion.START_SCALE

    /** The paper of both sides, in the order in which it unrolls, with its painting on it. */
    private val sides = List(2 * PER_SIDE) { i ->
        val side = if (i % 2 == 0) 1f else -1f
        val (from, to) = span(i / 2)
        piece("paper_$i", InkShape().also { band(it, side * from, side * to); for (layer in 0..2) range(it, layer, side * from, side * to) }, 110)
    }
    private val ring = piece("ring_paper", InkShape().also { band(it, ScrollMotion.HALF_SHEET, 2f * PI.toFloat() - ScrollMotion.HALF_SHEET) }, 110)
    private val layers = List(3) { layer ->
        piece("layer_$layer", InkShape().also { range(it, layer, ScrollMotion.HALF_SHEET, 2f * PI.toFloat() - ScrollMotion.HALF_SHEET) }, 111 + layer)
    }
    private val rods = List(2) { piece("rod_$it", rod(), 116) }
    private val seal = piece("seal_ring", sealRing(), 117)

    private var sheetMesh: MeshResource? = null
    private var sheetMat: UnlitMaterial? = null
    private var sheet: Entity? = null
    private var sheetShown = false

    init {
        val mat = PaintedBatchRenderer.makeMaterial(null, null, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 1f)
        val positions = ArrayList<Vector3>()
        val uvs = ArrayList<Vector2>()
        val indices = ArrayList<Int>()
        val n = 12
        for (k in 0..n) {
            val u = k.toFloat() / n
            // The drawing keeps its own look: even across the flat sheet, bent onto the ring.
            val half = ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f / -ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.z
            val a = atan2((u * 2f - 1f) * half, 1f)
            val x = sin(a) * ScrollMotion.RADIUS; val z = -cos(a) * ScrollMotion.RADIUS
            val h = halfHigh * cos(a)
            positions += Vector3(x, -h, z); uvs += Vector2(u, 0f)
            positions += Vector3(x, h, z); uvs += Vector2(u, 1f)
        }
        for (k in 0 until n) {
            val i = k * 2
            indices += listOf(i, i + 2, i + 3, i, i + 3, i + 1)
        }
        val mesh = PaintedBatchRenderer.uploadMesh(
            PreparedMeshData(
                MeshModel(positions = positions, triangleIndices = indices, normals = null, uv0 = uvs, colors = null),
                BoundingBox(Vector3.ZERO, Vector3(ScrollMotion.RADIUS, halfHigh, ScrollMotion.RADIUS)),
            ),
            "inkweaver_scroll_sheet",
        )
        sheet = ModelEntity(mesh, mat).apply {
            setName("InkScrollSheet")
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(order, 115)
            components[ModelComponent::class.java]?.isVisible = false
        }.also { holder.addChild(it) }
        sheetMesh = mesh
        sheetMat = mat
    }

    fun paint(picture: TextureResource) {
        sheetMat?.setBaseColorTextureParameter(MaterialTextureParameter(picture, sampler))
    }

    /** The way in [s] seconds after the strike; below zero nothing of it is there. */
    fun show(s: Float) {
        val on = s >= 0f
        if (on != sheetShown) { sheet?.components?.get(ModelComponent::class.java)?.isVisible = on; sheetShown = on }
        if (!on) {
            pieces.forEach { it.show(0f) }
            return
        }
        val eye = Vector3(0f, eyeY, 0f)
        val k = ScrollMotion.scale(s)
        val size = Vector3(k)
        val front = ScrollMotion.front(s)
        val closed = s >= ScrollMotion.CLOSED_AT
        for ((i, part) in sides.withIndex()) part.show(if (!closed && span(i / 2).first < front) 1f else 0f, eye, size)
        ring.show(if (closed) 1f - smoothstep(2.9f, 3.9f, s) else 0f, eye, size)
        for ((i, layer) in layers.withIndex()) layer.show(if (closed) 1f - smoothstep(3.5f, 4.45f, s) else 0f, eye, Vector3(k * ScrollMotion.depth(i, s)))
        // The rods fly apart at the leading edges and meet again behind, where they are gone.
        val rodThere = if (s < ScrollMotion.CLOSED_AT) smoothstep(0.5f, 0.65f, s) else 0f
        for ((i, rod) in rods.withIndex()) {
            val a = front * if (i == 0) 1f else -1f
            rod.show(rodThere, Vector3(sin(a) * ScrollMotion.RADIUS * k, eyeY, -cos(a) * ScrollMotion.RADIUS * k), size)
        }
        val struck = (s / 0.9f).coerceIn(0f, 1f)
        val grow = 0.08f + 1.25f * (1f - (1f - struck) * (1f - struck))
        seal.show(1f - smoothstep(0.35f, 0.9f, s), Vector3(0f, eyeY, -ScrollMotion.RADIUS * k + 0.02f), Vector3(grow, grow, 1f))
        // The drawing stays to the last, going back to where it will stand.
        val leave = smoothstep(3.3f, 4.5f, s)
        PaintedBatchRenderer.setTransform(sheet ?: return, pos = eye, scale = Vector3(k * (1f + 2.6f * leave)))
        sheetMat?.setOpacity(1f - smoothstep(3.8f, 4.48f, s))
    }

    fun release() {
        pieces.forEach { it.release() }; pieces.clear()
        sheetMat?.close(); sheetMat = null
        sheetMesh?.close(); sheetMesh = null
        sheet = null
    }

    private fun piece(name: String, shape: InkShape, at: Int) = InkPiece("scroll_$name", shape, order, at, holder).also { pieces += it }

    /** The angles of the [n]th part of one side. */
    private fun span(n: Int): Pair<Float, Float> {
        val step = (PI.toFloat() - ScrollMotion.HALF_SHEET) / PER_SIDE
        return ScrollMotion.HALF_SHEET + n * step to ScrollMotion.HALF_SHEET + (n + 1) * step
    }

    private fun column(shape: InkShape, a: Float, y: Float, rgb: FloatArray, alpha: Float, radius: Float = ScrollMotion.RADIUS) =
        shape.point(sin(a) * radius, y, -cos(a) * radius, rgb, alpha)

    private fun band(shape: InkShape, from: Float, to: Float) {
        val paper = PaperPlaceTones.linear(0xF0E6D2)
        val border = PaperPlaceTones.linear(0x6E5B47)
        val n = (abs(to - from) / 0.1f).toInt() + 1
        for (k in 0 until n) {
            val a = from + (to - from) * k / n; val b = from + (to - from) * (k + 1) / n
            // The sheet's height, bare paper between two thin silk borders.
            val edges = floatArrayOf(-halfHigh, -halfHigh * 0.9f, halfHigh * 0.9f, halfHigh)
            for (row in 0..2) {
                val rgb = if (row == 1) paper else border
                shape.quad(column(shape, a, edges[row], rgb, 1f), column(shape, b, edges[row], rgb, 1f), column(shape, b, edges[row + 1], rgb, 1f), column(shape, a, edges[row + 1], rgb, 1f))
            }
        }
    }

    /** One painted range along the scroll: green and blue-green running into mist at its foot (rule 21). */
    private fun range(shape: InkShape, layer: Int, from: Float, to: Float) {
        val crest = PaperPlaceTones.linear(intArrayOf(0x7FA0A3, 0x4F8076, 0x4E6B3A)[layer])
        val foot = PaperPlaceTones.linear(intArrayOf(0xC9D3CC, 0xA8C0A8, 0x8DA468)[layer])
        fun height(a: Float): Float {
            val base = floatArrayOf(0.34f, 0.02f, -0.36f)[layer]
            val tall = floatArrayOf(0.34f, 0.3f, 0.2f)[layer]
            val wave = abs(sin(a * (3.1f + layer) + layer * 1.9f)) * 0.7f + 0.3f * sin(a * (8.7f + 2f * layer) + layer)
            return halfHigh * (base + tall * wave)
        }
        val n = (abs(to - from) / 0.04f).toInt() + 1
        for (k in 0 until n) {
            val a = from + (to - from) * k / n; val b = from + (to - from) * (k + 1) / n
            val low = -halfHigh * 0.88f
            shape.quad(column(shape, a, low, foot, 0.25f), column(shape, b, low, foot, 0.25f), column(shape, b, height(b), crest, 0.95f), column(shape, a, height(a), crest, 0.95f))
        }
    }

    private fun rod(): InkShape = InkShape().apply {
        val wood = PaperPlaceTones.linear(0x4A2C1E)
        val light = PaperPlaceTones.linear(0x8A5A38)
        val high = halfHigh * 1.14f
        val n = 8
        for (k in 0 until n) {
            val a = k * 2f * PI.toFloat() / n; val b = (k + 1) * 2f * PI.toFloat() / n
            val r = 0.025f
            val rgb = if (k % n < 3) light else wood
            quad(point(cos(a) * r, -high, sin(a) * r, rgb, 1f), point(cos(b) * r, -high, sin(b) * r, rgb, 1f), point(cos(b) * r, high, sin(b) * r, wood, 1f), point(cos(a) * r, high, sin(a) * r, wood, 1f))
        }
    }

    /** The red-black ring that runs out from the strike, a quarter metre in radius. */
    private fun sealRing(): InkShape = InkShape().apply {
        val red = PaperPlaceTones.linear(0xA32A1E)
        val ink = PaperPlaceTones.linear(0x1E1612)
        val n = 48
        for (k in 0..n) {
            val a = k * 2f * PI.toFloat() / n
            val ragged = 1f + 0.05f * sin(a * 9f) + 0.03f * sin(a * 23f)
            val x = cos(a) * 0.25f * ragged; val y = sin(a) * 0.25f * ragged
            point(x * 0.78f, y * 0.78f, 0f, red, 0f)
            point(x * 0.92f, y * 0.92f, 0f, red, 0.95f)
            point(x, y, 0f, ink, 0.9f)
            point(x * 1.06f, y * 1.06f, 0f, ink, 0f)
        }
        for (k in 0 until n) {
            val i = k * 4
            for (r in 0..2) quad(i + r, i + r + 1, i + r + 5, i + r + 4)
        }
    }

    private companion object {
        const val PER_SIDE = 8
    }
}
