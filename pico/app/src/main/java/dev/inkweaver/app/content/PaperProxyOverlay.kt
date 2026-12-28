package dev.inkweaver.app.content

import android.graphics.Bitmap
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.MeshModel
import dev.inkweaver.app.paint.PreparedMeshData
import dev.inkweaver.app.paint.WorldInMaking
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
import kotlin.math.cos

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

    private var rollMat: UnlitMaterial? = null
    private val stripMeshes = ArrayList<MeshResource>()
    private val strips = ArrayList<Entity>()

    private var scroll: ScrollWayIn? = null
    private var heart: HeartLines? = null
    private var scrollTex: TextureResource? = null
    private var linesTex: TextureResource? = null
    private var writing: BrushWriting? = null
    private var seed = 0
    /** How far the cocoon has drawn back into depth; it only ever grows on the way in. */
    private var drawnBack = 0f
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
        val way = ScrollWayIn(sampler).also { addEntity(it.holder) }
        scroll = way
        writing = BrushWriting(way.order).also { addEntity(it.holder) }
        heart = HeartLines(sampler, way.order).also { addEntity(it.holder) }
        quadMesh = mesh
        proxyMat = pMat
        waitMat = wMat
        waitTex = blankTex
        proxyEntity = pEnt
        waitEntity = wEnt
        addEntity(pEnt)
        addEntity(wEnt)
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
        val lines = WorldTextures.uploadBitmap(renderLines(strokes, bounds), "inkweaver_heart_lines", premultiplied = false)
        heart?.take(lines, middleOf(strokes, bounds))
        linesTex?.close()
        linesTex = lines
        linesOf = strokes.toList()
    }

    /** Each way in is wound and written anew. */
    fun writingSeed(of: Int) { seed = of }

    /** The wood of the cocoon is out: the desk's rods are these now. */
    val rodsOut: Boolean get() = scroll?.rodsOut == true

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

        val spreadBmp = renderInkSpreadBitmap(strokes, bounds)
        val newSpreadTex = WorldTextures.uploadBitmap(spreadBmp, "inkweaver_paper_spread", premultiplied = false)
        waitTex?.close()
        waitTex = newSpreadTex
        waitMat?.setBaseColorTextureParameter(MaterialTextureParameter(newSpreadTex, sampler))
        // Once: the same paper and the same land for every drawing.
        if (scrollTex == null) scrollTex = WorldTextures.uploadBitmap(ScrollPainting.bake(brushes), "inkweaver_scroll_painting").also { scroll?.paint(it) }
        prepareLines(strokes, bounds)
    }

    /** [being] is where the being of the standing world is over the floor (stage x, z), if it is known. */
    fun update(proxyActive: Boolean, frame: TransitionFrame, phase: EnterWorldTimeline.Phase, being: FloatArray? = null) {
        val paperOpacity = frame.paperOpacity.coerceIn(0f, 1f)
        val worldOpacity = frame.worldOpacity.coerceIn(0f, 1f)
        val inkWaitProgress = frame.inkWaitProgress
        val waitElapsedSec = frame.waitElapsedSec
        val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
        // From the seal on the sheet is one with the paper of the cocoon.
        val struck = proxyActive && (phase == EnterWorldTimeline.Phase.ENTERING_BUILD || phase == EnterWorldTimeline.Phase.FADING_IN) &&
            scroll?.painted == true
        showWayIn(proxyActive, frame, phase, being)
        val showProxy = proxyActive && !struck && paperOpacity > 0.005f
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

    /** The cocoon, what is written in it, and the person's lines from the seal until the being has them. */
    private fun showWayIn(proxyActive: Boolean, frame: TransitionFrame, phase: EnterWorldTimeline.Phase, being: FloatArray?) {
        val entering = phase == EnterWorldTimeline.Phase.ENTERING_BUILD || phase == EnterWorldTimeline.Phase.FADING_IN
        val inWorld = phase == EnterWorldTimeline.Phase.SWELL_AND_HOLD || phase == EnterWorldTimeline.Phase.WAITING_INK ||
            phase == EnterWorldTimeline.Phase.HANDING_OVER || phase == EnterWorldTimeline.Phase.BLOOMING
        if (entering) handedOver = false
        if (phase == EnterWorldTimeline.Phase.ENTERING_BUILD) drawnBack = 0f
        val back = frame.returnSec
        val being3 = Vector3(being?.get(0) ?: 0f, 1.0f, being?.get(1) ?: -4f)
        if (proxyActive && back >= 0f) {
            // The crushed seal: the silk closes round again and unwinds down to the sheet, and the rods come home.
            val unwound = smoothstep(0.6f, 2.6f, back)
            val there = smoothstep(0f, 0.6f, back) * (1f - smoothstep(2.3f, 2.75f, back))
            val s = CocoonMotion.WIND_SECONDS * (1f - unwound)
            scroll?.show(s, 0f, there)
            writing?.show(BrushPlan.END_SEC * (1f - smoothstep(0.4f, 2.3f, back)), there, seed)
            // The being goes back into its lines where it stands, and they go home to the sheet with the silk.
            val home = smoothstep(1.3f, 2.6f, back)
            heart?.show(smoothstep(0.1f, 0.7f, back) * (1f - smoothstep(2.6f, 2.8f, back)), 2f * (1f - home), 1f - home, being3)
            return
        }
        // Back by the key during the way in: what is there stays as it is and goes as the sheet comes back.
        val returning = phase == EnterWorldTimeline.Phase.RETURNING
        val there = proxyActive && (entering || inWorld || returning)
        val fade = if (returning) 1f - frame.paperOpacity.coerceIn(0f, 1f) else 1f
        val s = frame.waySec
        val making = frame.makingElapsedSec
        val colour = if (phase == EnterWorldTimeline.Phase.BLOOMING) frame.bloomProgress else 0f
        if (!returning) drawnBack = maxOf(drawnBack, WorldInMaking.drawnBack(making), smoothstep(0f, 0.7f, colour))
        // While the world is not up, fine threads go on winding.
        val waiting = if (entering) smoothstep(CocoonMotion.WIND_SECONDS - 1f, CocoonMotion.WIND_SECONDS + 2f, s) * (1f - frame.wayOut) else 0f
        // In a world that stands whole none of it is left.
        val gone = !there || phase == EnterWorldTimeline.Phase.HANDING_OVER && frame.inColour
        // Back by the key the wood goes home the way it came.
        val rodS = if (returning) minOf(s, CocoonMotion.WIND_SECONDS) * (1f - frame.paperOpacity.coerceIn(0f, 1f)) else s
        val melt = smoothstep(CocoonMotion.WIND_SECONDS, CocoonMotion.WIND_SECONDS + 9f, s)
        scroll?.show(if (gone) -1f else s, drawnBack, fade, waiting, seed, rodS, melt)
        writing?.show(if (gone) -1f else making, fade * (1f - smoothstep(0.15f, 0.7f, colour)), seed)
        val going = maxOf(frame.handover, smoothstep(0f, 0.25f, colour))
        val alpha = if (!there || handedOver) 0f else 1f - smoothstep(0.55f, 1f, going)
        heart?.show(alpha * fade, s, going, being3)
        if (frame.handover >= 0.98f || colour >= 0.3f) handedOver = true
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
        writing?.release(); writing = null
        heart?.release(); heart = null
        linesTex?.close(); linesTex = null
        linesOf = emptyList()
        scrollTex?.close(); scrollTex = null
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
