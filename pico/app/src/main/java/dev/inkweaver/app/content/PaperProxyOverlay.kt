package dev.inkweaver.app.content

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
    }

    fun update(
        proxyActive: Boolean,
        paperOpacity: Float,
        worldOpacity: Float,
        phase: EnterWorldTimeline.Phase,
        inkWaitProgress: Float,
        waitElapsedSec: Float = 0f,
    ) {
        val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
        val showProxy = proxyActive && paperOpacity > 0.005f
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
