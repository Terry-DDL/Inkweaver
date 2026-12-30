package dev.inkweaver.app.content

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import android.graphics.Bitmap
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.MeshModel
import dev.inkweaver.app.paint.PreparedMeshData
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.pico.spatial.core.math.Vector2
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
import dev.inkweaver.app.paint.PaperPlaceTones
import dev.inkweaver.app.paint.WorldSkyGround
import dev.inkweaver.app.paint.WorldTextures

/**
 * Owns the 3D paper-proxy quad and thin winding paper used during Enter/Return
 * transitions so `AttachmentPanelComponent` is never faded over the 3D world.
 *
 * Uses Compose [CanvasDrawScope] calling the exact same `drawMargin`, `drawInkStroke`,
 * and `buildSmoothStrokePath` functions as the live Xuan paper panel (single implementation).
 */
internal class PaperProxyOverlay {
    companion object {
        /** Each band is thinner than the scroll that hides its edge. */
        private const val STRIPS = 24

        /** So far the painted sheet stands before the live panel while the one hands over to the other. */
        private const val HAND_OVER_LIFT = 0.002f

        /** So long the painted sheet stays after the way back: the panel needs some frames until it is seen. */
        const val HAND_OVER_MS = 250L

        /**
         * On the way back the panel comes to its place only behind a whole painted sheet: unseen, it still hides
         * what lies behind it, and what it last showed may be seen for a moment.
         */
        fun sheetWhole(paperOpacity: Float): Boolean = paperOpacity >= 0.999f

        /**
         * How far the floating lines have settled onto the sheet, by what is left of them on the way back. They are
         * there when half is left, before the sheet shows its own lines: the drawing is never seen twice.
         */
        fun settled(returnFade: Float): Float = smoothstep(0f, 0.5f, 1f - returnFade)

        /**
         * How much of the painted sheet is seen. [active]: a way is under way, and it has [share]. [held]: the way back
         * is just over, and it stays whole until the panel, where [shown] says it belongs, is seen.
         */
        fun paintedShare(active: Boolean, held: Boolean, shown: Boolean, share: Float): Float = when {
            active -> share
            held && shown -> 1f
            else -> 0f
        }
    }

    private val sampler = WorldTextures.makeClampSampler()
    private val drawOrder = DrawOrderGroup.create()

    private var quadMesh: MeshResource? = null
    private var proxyMat: UnlitMaterial? = null
    private var proxyTex: TextureResource? = null
    private var proxyEntity: Entity? = null

    private var rollMat: UnlitMaterial? = null
    private val stripMeshes = ArrayList<MeshResource>()
    private val strips = ArrayList<Entity>()

    private var scroll: ScrollWayIn? = null
    private var heart: HeartLines? = null
    private var awake: InkAwakeSheet? = null
    /** [TransitionFrame.waySec] when the answer was first there; below zero before that. */
    private var answeredAt = -1f
    private var linesOf: List<InkStroke> = emptyList()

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
            components[ModelComponent::class.java]?.isVisible = false
        }

        attachStrips(addEntity)
        val way = ScrollWayIn(sampler).also { addEntity(it.holder) }
        // Over the paper of the way in, which it gives way to softly, and under the drawing.
        pEnt.components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(way.order, 115)
        scroll = way
        heart = HeartLines(sampler, way.order).also { addEntity(it.holder) }
        awake = InkAwakeSheet(sampler, way.order).also { addEntity(it.holder) }
        quadMesh = mesh
        proxyMat = pMat
        proxyEntity = pEnt
        addEntity(pEnt)
    }

    /** The sheet in upright bands, so that it can open from its middle as far as the two rods have parted. */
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
        val w = ContractToWorldTransform.PAPER_PANEL_WIDTH_M
        val h = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M
        val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
        for (i in 0 until STRIPS) {
            val left = i.toFloat() / STRIPS
            val right = (i + 1f) / STRIPS
            val mesh = PaintedBatchRenderer.uploadMesh(
                PreparedMeshData(
                    MeshModel(
                        positions = listOf(
                            Vector3((left - 0.5f) * w, -h * 0.5f, 0f), Vector3((right - 0.5f) * w, -h * 0.5f, 0f),
                            Vector3((right - 0.5f) * w, h * 0.5f, 0f), Vector3((left - 0.5f) * w, h * 0.5f, 0f),
                        ),
                        triangleIndices = listOf(0, 1, 2, 0, 2, 3),
                        normals = null,
                        uv0 = listOf(Vector2(left, 0f), Vector2(right, 0f), Vector2(right, 1f), Vector2(left, 1f)),
                        colors = null,
                    ),
                    BoundingBox(Vector3.ZERO, Vector3(w * 0.5f, h * 0.5f, 0.02f)),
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

    /** The picture of the lines alone, made at the pinch so that the strike has nothing left to wait for. */
    fun prepareLines(strokes: List<InkStroke>, bounds: CanvasPanelBounds) {
        if (strokes.isEmpty() || strokes == linesOf) return
        val ready = heart?.take(middleOf(strokes, bounds)) {
            WorldTextures.uploadBitmap(renderLines(strokes, bounds), "inkweaver_heart_lines", premultiplied = false)
        }
        awake?.take(awakeStrokes(strokes, bounds))
        linesOf = if (ready == true) strokes.toList() else emptyList()
    }

    /** A frame's share of the cocoon's meshes; true once all of them are there. */
    fun buildAhead(): Boolean = scroll?.build(2) == true

    /** Shows the middle [open] share of the last snapshot; below zero nothing of it. */
    fun showRolled(open: Float) {
        for ((i, strip) in strips.withIndex()) {
            strip.components[ModelComponent::class.java]?.isVisible = kotlin.math.abs((i + 0.5f) / strips.size - 0.5f) * 2f <= open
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

        // Once: the same paper for every drawing.
        scroll?.paint(
            { WorldTextures.uploadBitmap(renderPaper(brushes), "inkweaver_way_paper") },
            { WorldTextures.uploadBitmap(renderGrain(brushes), "inkweaver_calm_grain") },
        )
        prepareLines(strokes + story, bounds)
        heart?.takeStamp { WorldTextures.uploadBitmap(renderStamps(bounds, marks), "inkweaver_heart_stamp", premultiplied = false) }
    }

    /** The sheet's own paper without its border and shade: it goes on from the sheet without a seam. */
    private fun renderPaper(brushes: InkPaperBrushes): Bitmap = sheetSized {
        drawRect(PaperSheetStyle.PaperWarmFallback)
        drawRect(brushes.xuanBrush)
    }

    /** One whole tile of the sheet's paper, point for point as large as its picture, made into the calm sheet's grain. */
    private fun renderGrain(brushes: InkPaperBrushes): Bitmap {
        val size = CalmPaper.SIZE
        val image = ImageBitmap(size, size)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, ComposeCanvas(image), Size(size.toFloat(), size.toFloat())) {
            scale(1f / PaperSheetStyle.XUAN_SHADER_SCALE, pivot = Offset.Zero) {
                val tile = size * PaperSheetStyle.XUAN_SHADER_SCALE
                drawRect(brushes.xuanBrush, size = Size(tile, tile))
            }
        }
        val drawn = image.asAndroidBitmap()
        val pixels = IntArray(size * size)
        drawn.getPixels(pixels, 0, size, 0, 0, size, size)
        drawn.recycle()
        return Bitmap.createBitmap(CalmPaper.grain(pixels), size, size, Bitmap.Config.ARGB_8888)
    }

    private fun renderStamps(bounds: CanvasPanelBounds, marks: List<SealMark>): Bitmap = sheetSized {
        translate(left = bounds.left, top = bounds.top) {
            drawSheetAdditions(FreeInkCanvasMetrics(bounds.width, bounds.height), null, marks)
        }
    }.apply { isPremultiplied = false }

    private fun sheetSized(draw: DrawScope.() -> Unit): Bitmap {
        val w = ContractToWorldTransform.PAPER_PANEL_WIDTH_DP.toInt()
        val h = ContractToWorldTransform.PAPER_PANEL_HEIGHT_DP.toInt()
        val image = ImageBitmap(w, h)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, ComposeCanvas(image), Size(w.toFloat(), h.toFloat()), draw)
        return image.asAndroidBitmap()
    }

    fun update(proxyActive: Boolean, frame: TransitionFrame, phase: EnterWorldTimeline.Phase, held: Boolean, panelShown: Boolean) {
        val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
        showWayIn(proxyActive, frame, phase)
        // The sheet with its border and shade is gone before paper grows beside it, so that the bare paper under it,
        // which stays, and the new paper are one. On the way back it comes as the desk does.
        val sheet = if (scroll?.painted == true) {
            PaperPlaceTones.landShare(frame.paperOpacity, frame.waySec, phase == EnterWorldTimeline.Phase.RETURNING)
        } else {
            frame.paperOpacity.coerceIn(0f, 1f)
        }
        val seen = paintedShare(proxyActive, held, panelShown, sheet)
        val showProxy = seen > 0.005f
        val lift = if (held || phase == EnterWorldTimeline.Phase.RETURNING) HAND_OVER_LIFT else 0f
        proxyEntity?.let { ent ->
            ent.components[ModelComponent::class.java]?.isVisible = showProxy
            proxyMat?.setOpacity(if (showProxy) seen else 0f)
            if (showProxy) PaintedBatchRenderer.setTransform(ent, pos = Vector3(c.x, c.y, c.z + lift))
        }
    }

    /** The paper round the person, and the drawing before their eyes until the world has taken its place. */
    private fun showWayIn(proxyActive: Boolean, frame: TransitionFrame, phase: EnterWorldTimeline.Phase) {
        val back = frame.returnSec
        if (!frame.answered || frame.waySec < answeredAt) answeredAt = -1f
        if (frame.answered && answeredAt < 0f) answeredAt = frame.waySec
        val answerSec = if (answeredAt < 0f) 0f else frame.waySec - answeredAt
        val time = AwakeTime(frame.waySec, frame.revealSec, back, frame.returnFade, phase == EnterWorldTimeline.Phase.RETURNING, answerSec)
        val there = proxyActive && phase != EnterWorldTimeline.Phase.PAPER
        // The drawing wakes (IW-529): from then on it is this that is seen of it, not the floating lines.
        val woken = awake?.takeIf { there && it.ready }
        awake?.show(if (woken != null) time else null)
        // By silk the winding runs backwards, round a world that is still there.
        val wound = if (back >= 0f) CocoonMotion.unwound(frame.waySec, back) else frame.waySec
        val calm = CocoonMotion.calmed(frame.waySec, frame.revealSec, back)
        scroll?.show(wound, if (proxyActive) frame.windOpacity else 0f, if (back >= 0f) 0f else frame.worldOpacity, calm)
        if (proxyActive && back >= 0f) {
            // The drawing comes back and goes home to the sheet; a woken one is home already when these lines take it.
            val held = woken != null && InkAwake.woken(time)
            val beside = if (held) InkAwake.floatingBack(time) else 0f
            // While both are seen they are one drawing: the same clock and the same way home.
            val clock = if (beside > 0f) frame.waySec else wound * (1f - smoothstep(1.3f, 2.6f, back))
            heart?.show(maxOf(beside, InkAwake.linesBack(back, held)), clock, if (held) InkAwake.home(time) else 0f)
            return
        }
        // The strokes fade as the thing itself appears where they hang.
        val left = 1f - smoothstep(0.02f, 0.5f, frame.worldOpacity)
        val floating = if (woken != null) 1f - InkAwake.share(time) else 1f
        heart?.show(if (there) left * frame.returnFade * floating else 0f, frame.waySec, settled(frame.returnFade))
    }

    /** The lines of the drawing alone, in the sheet's own ink. */
    private fun renderLines(strokes: List<InkStroke>, bounds: CanvasPanelBounds): Bitmap = sheetSized {
        val layer = renderInkLayerImage(strokes, bounds.width.toInt(), bounds.height.toInt())
        translate(left = bounds.left, top = bounds.top) {
            drawImage(
                image = layer,
                dstSize = IntSize(bounds.width.toInt().coerceAtLeast(1), bounds.height.toInt().coerceAtLeast(1)),
            )
        }
    }.apply { isPremultiplied = false }

    /** The strokes as they lie on the sheet, in metres from its middle, each place with the brush's half width. */
    private fun awakeStrokes(strokes: List<InkStroke>, bounds: CanvasPanelBounds): List<AwakeStroke> {
        val metrics = FreeInkCanvasMetrics(bounds.width, bounds.height)
        val m = ContractToWorldTransform.PAPER_PANEL_WIDTH_M / ContractToWorldTransform.PAPER_PANEL_WIDTH_DP
        val scale = (metrics.pxPerMeter / 950f).coerceIn(0.45f, 1.55f)
        return strokes.filter { it.points.isNotEmpty() }.map { stroke ->
            val at = stroke.points.map { metrics.paperToCanvas(it) }
            val dot = at.size == 1
            AwakeStroke(
                FloatArray(at.size) { (at[it].x + bounds.left - ContractToWorldTransform.PAPER_PANEL_WIDTH_DP * 0.5f) * m },
                FloatArray(at.size) { (ContractToWorldTransform.PAPER_PANEL_HEIGHT_DP * 0.5f - at[it].y - bounds.top) * m },
                FloatArray(at.size) {
                    val given = stroke.speeds.getOrNull(it)
                    // A measured half is metres on the sheet. The same map that places the points makes it world metres.
                    if (given != null && given < 0f) -given * metrics.pxPerMeter * m
                    else {
                        val pressure = stroke.pressures.getOrNull(it)?.coerceIn(0.15f, 1f) ?: 0.67f
                        val radius = if (dot) (7.2f + 7.5f * pressure).coerceIn(6.5f, 16f)
                        else SumiInkEngine.brushRadius(scale, given?.coerceIn(0f, 1f) ?: 0.4f, pressure)
                        radius * stroke.fine * m
                    }
                },
            )
        }
    }

    /** Where the middle of the drawing lies, in metres from the middle of the sheet. */
    private fun middleOf(strokes: List<InkStroke>, bounds: CanvasPanelBounds): Vector2 {
        val metrics = FreeInkCanvasMetrics(bounds.width, bounds.height)
        val points = strokes.flatMap { it.points }.map { metrics.paperToCanvas(it) }
        if (points.isEmpty()) return Vector2(0f, 0f)
        val x = (points.minOf { it.x } + points.maxOf { it.x }) * 0.5f + bounds.left
        val y = (points.minOf { it.y } + points.maxOf { it.y }) * 0.5f + bounds.top
        val m = ContractToWorldTransform.PAPER_PANEL_WIDTH_M / ContractToWorldTransform.PAPER_PANEL_WIDTH_DP
        return Vector2((x - ContractToWorldTransform.PAPER_PANEL_WIDTH_DP * 0.5f) * m, (ContractToWorldTransform.PAPER_PANEL_HEIGHT_DP * 0.5f - y) * m)
    }

    fun release() {
        scroll?.release(); scroll = null
        heart?.release(); heart = null
        awake?.release(); awake = null
        linesOf = emptyList()
        proxyMat?.close(); proxyMat = null
        quadMesh?.close(); quadMesh = null
        proxyTex?.close(); proxyTex = null
        rollMat?.close(); rollMat = null
        stripMeshes.forEach { it.close() }; stripMeshes.clear()
        strips.clear()
        proxyEntity = null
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
}
