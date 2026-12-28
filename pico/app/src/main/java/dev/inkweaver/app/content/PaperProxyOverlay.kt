package dev.inkweaver.app.content

import android.graphics.Bitmap
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.MeshModel
import dev.inkweaver.app.paint.PreparedMeshData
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
    private companion object {
        /** Each band is thinner than the scroll that hides its edge. */
        const val STRIPS = 24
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
    private var linesOf: List<InkStroke> = emptyList()
    private var handedOver = false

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

        attachStrips(addEntity)
        val way = ScrollWayIn(sampler).also { addEntity(it.holder) }
        scroll = way
        heart = HeartLines(sampler, way.order).also { addEntity(it.holder) }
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
        linesOf = if (ready == true) strokes.toList() else emptyList()
    }

    /** A frame's share of the cocoon's meshes; true once all of them are there. */
    fun buildAhead(): Boolean = scroll?.build(1) == true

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

        // Once: the same paper and the same land for every drawing.
        scroll?.paint { WorldTextures.uploadBitmap(ScrollPainting.bake(brushes, ScrollPainting.standIn()), "inkweaver_scroll_painting") }
        prepareLines(strokes, bounds)
    }

    /** [being] is where the being of the standing world is over the floor (stage x, z), if it is known. */
    fun update(proxyActive: Boolean, frame: TransitionFrame, phase: EnterWorldTimeline.Phase, being: FloatArray? = null) {
        val paperOpacity = frame.paperOpacity.coerceIn(0f, 1f)
        val worldOpacity = frame.worldOpacity.coerceIn(0f, 1f)
        val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
        showWayIn(proxyActive, frame, phase, being)
        // The sheet goes as the desk does: gone when the world behind it is half clear.
        val sheet = smoothstep(0.45f, 0.92f, paperOpacity)
        val showProxy = proxyActive && sheet > 0.005f
        // It stands still through the wait, or its lines would be seen twice behind the floating ones.
        val lift = smoothstep(EnterWorldTimeline.INK_WAIT_MOST, 1f, worldOpacity) * 0.52f
        val proxyZ = c.z - lift
        proxyEntity?.let { ent ->
            ent.components[ModelComponent::class.java]?.isVisible = showProxy
            proxyMat?.setOpacity(if (showProxy) sheet else 0f)
            if (showProxy) {
                // Smooth continuous forward drift into the waiting world (-Z is forward in world space).
                PaintedBatchRenderer.setTransform(
                    ent,
                    pos = Vector3(c.x, c.y + lift * 0.16f, proxyZ),
                    scale = Vector3(1f + 0.08f * lift),
                )
            }
        }
    }

    /** The thin paper, and the person's lines from the moment the world shows until the being has them. */
    private fun showWayIn(proxyActive: Boolean, frame: TransitionFrame, phase: EnterWorldTimeline.Phase, being: FloatArray?) {
        if (phase == EnterWorldTimeline.Phase.ENTERING_BUILD) handedOver = false
        val back = frame.returnSec
        val being3 = Vector3(being?.get(0) ?: 0f, 1.0f, being?.get(1) ?: -4f)
        // By silk the winding runs backwards.
        val wound = if (back >= 0f) (frame.waySec - back).coerceAtLeast(0f) else frame.waySec
        scroll?.show(wound, if (proxyActive) frame.windOpacity else 0f, frame.worldOpacity)
        if (proxyActive && back >= 0f) {
            // The being goes back into its lines where it stands, and they go home to the sheet with the paper.
            val home = smoothstep(1.3f, 2.6f, back)
            heart?.show(smoothstep(0.1f, 0.7f, back) * (1f - smoothstep(2.6f, 2.8f, back)), 2f * (1f - home), 1f - home, being3)
            return
        }
        val there = proxyActive && phase != EnterWorldTimeline.Phase.PAPER
        val colour = if (phase == EnterWorldTimeline.Phase.BLOOMING || phase == EnterWorldTimeline.Phase.STEADY) frame.bloomProgress else 0f
        val going = smoothstep(0.15f, 0.8f, colour)
        // The strokes stay the longest: they lift off the sheet as the outlines come, and go into the being.
        // While the paper winds they lie on the sheet over it, so that it does not turn them pale.
        val kept = maxOf(smoothstep(0.5f, 4f, frame.waySec), smoothstep(0f, 0.4f, frame.revealSec))
        val alpha = if (!there || handedOver) 0f else kept * (1f - smoothstep(0.55f, 1f, going))
        heart?.show(alpha * frame.returnFade, frame.revealSec, going, being3)
        if (colour >= 0.8f) handedOver = true
    }

    /** The lines of the drawing alone, as thick wet ink. */
    private fun renderLines(strokes: List<InkStroke>, bounds: CanvasPanelBounds): Bitmap {
        val w = ContractToWorldTransform.PAPER_PANEL_WIDTH_DP.toInt()
        val h = ContractToWorldTransform.PAPER_PANEL_HEIGHT_DP.toInt()
        val image = ImageBitmap(w, h)
        val metrics = FreeInkCanvasMetrics(bounds.width, bounds.height)
        val layer = renderInkLayerImage(strokes, bounds.width.toInt(), bounds.height.toInt())
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, ComposeCanvas(image), Size(w.toFloat(), h.toFloat())) {
            translate(left = bounds.left, top = bounds.top) {
                for (stroke in strokes) {
                    if (stroke.points.isEmpty()) continue
                    val ink = PaperSheetStyle.InkPrimary
                    if (stroke.points.size == 1) {
                        drawCircle(ink, radius = 9f, center = metrics.paperToCanvas(stroke.points[0]))
                    } else {
                        val path = buildSmoothStrokePath(stroke.points, metrics)
                        drawPath(path, ink, style = Stroke(width = 15f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        // The light that lies on wet ink.
                        translate(-2.5f, -3f) {
                            drawPath(path, Color(0x668E887E), style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                    }
                }
                drawImage(layer)
            }
        }
        return image.asAndroidBitmap().apply { isPremultiplied = false }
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
