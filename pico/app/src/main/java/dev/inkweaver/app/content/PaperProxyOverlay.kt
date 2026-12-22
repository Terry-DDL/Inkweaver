package dev.inkweaver.app.content

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.Shader
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.OpacityControllerComponent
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
import kotlin.math.sin

/**
 * Owns the 3D paper-proxy quad and stroke-spread waiting overlay used during Enter/Return
 * transitions so `AttachmentPanelComponent` is never faded over the 3D world.
 *
 * Replaces all scattered `arrayOfNulls(1)` holders with one self-contained resource owner.
 */
internal class PaperProxyOverlay {
    private val sampler = WorldTextures.makeClampSampler()
    private val drawOrder = DrawOrderGroup.create()

    private var quadMesh: MeshResource? = null
    private var proxyMat: UnlitMaterial? = null
    private var waitMat: UnlitMaterial? = null
    private var proxyTex: TextureResource? = null
    private var waitTex: TextureResource? = null
    private var proxyEntity: Entity? = null
    private var waitEntity: Entity? = null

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
            components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrder, 100)
            components[ModelComponent::class.java]?.isVisible = false
        }

        val blankTex = WorldTextures.uploadBitmap(
            Bitmap.createBitmap(IntArray(16 * 16), 16, 16, Bitmap.Config.ARGB_8888).apply {
                isPremultiplied = false
            },
            "inkweaver_paper_wait_blank",
            global = true,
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
            components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrder, 101)
            components[ModelComponent::class.java]?.isVisible = false
        }

        quadMesh = mesh
        proxyMat = pMat
        waitMat = wMat
        waitTex = blankTex
        proxyEntity = pEnt
        waitEntity = wEnt
        addEntity(pEnt)
        addEntity(wEnt)
    }

    /** Renders the live Xuan paper snapshot and stroke-spread wash overlay using [PaperSheetStyle]. */
    fun uploadSnapshot(xuanBmp: Bitmap, strokes: List<InkStroke>, bounds: CanvasPanelBounds) {
        val proxyBmp = renderProxyBitmap(xuanBmp, strokes, bounds)
        proxyTex?.close()
        val newProxyTex = WorldTextures.uploadBitmap(proxyBmp, "inkweaver_paper_proxy", global = true)
        proxyTex = newProxyTex
        proxyMat?.setBaseColorTextureParameter(MaterialTextureParameter(newProxyTex, sampler))

        val spreadBmp = renderInkSpreadBitmap(strokes, bounds)
        waitTex?.close()
        val newSpreadTex = WorldTextures.uploadBitmap(spreadBmp, "inkweaver_paper_spread", global = true, premultiplied = false)
        waitTex = newSpreadTex
        waitMat?.setBaseColorTextureParameter(MaterialTextureParameter(newSpreadTex, sampler))
    }

    fun update(
        proxyActive: Boolean,
        paperOpacity: Float,
        worldOpacity: Float,
        phase: EnterWorldTimeline.Phase,
        inkWaitProgress: Float,
    ) {
        val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
        val showProxy = proxyActive && paperOpacity > 0.005f
        proxyEntity?.let { ent ->
            ent.components[ModelComponent::class.java]?.isVisible = showProxy
            ent.components[OpacityControllerComponent::class.java]?.opacity = if (showProxy) paperOpacity else 0f
            proxyMat?.setOpacity(if (showProxy) paperOpacity else 0f)
            if (showProxy) {
                PaintedBatchRenderer.setTransform(
                    ent,
                    pos = Vector3(c.x, c.y, c.z - worldOpacity * 0.45f),
                    scale = Vector3(1f - 0.14f * worldOpacity),
                )
            }
        }

        // Ink-spread halo belongs strictly to Enter waiting only (never shown during Return).
        val waitVisible = showProxy &&
            phase == EnterWorldTimeline.Phase.ENTERING_BUILD &&
            inkWaitProgress > 0.01f &&
            worldOpacity <= 0.01f
        waitEntity?.let { ent ->
            val wa = if (waitVisible) {
                0.28f + 0.62f * sin(inkWaitProgress.coerceIn(0f, 1f) * PI.toFloat()).coerceIn(0f, 1f)
            } else 0f
            ent.components[ModelComponent::class.java]?.isVisible = wa > 0.01f
            ent.components[OpacityControllerComponent::class.java]?.opacity = wa
            waitMat?.setOpacity(wa)
            if (wa > 0.01f) {
                PaintedBatchRenderer.setTransform(
                    ent,
                    pos = Vector3(c.x, c.y, c.z + 0.004f),
                    scale = Vector3.ONE,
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
        proxyEntity = null
        waitEntity = null
    }

    private fun renderProxyBitmap(
        xuanBmp: Bitmap,
        strokes: List<InkStroke>,
        bounds: CanvasPanelBounds,
        w: Int = ContractToWorldTransform.PAPER_PANEL_WIDTH_DP.toInt(),
        h: Int = ContractToWorldTransform.PAPER_PANEL_HEIGHT_DP.toInt(),
    ): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(out)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = PaperSheetStyle.PAPER_COLOR_RGB
        })
        val shader = BitmapShader(xuanBmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
            setLocalMatrix(Matrix().apply {
                setScale(PaperSheetStyle.XUAN_SHADER_SCALE, PaperSheetStyle.XUAN_SHADER_SCALE)
            })
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader })
        canvas.drawRect(1.5f, 1.5f, w - 1.5f, h - 1.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = PaperSheetStyle.EDGE_BORDER_RGB
        })

        val metrics = FreeInkCanvasMetrics(bounds.width, bounds.height)
        drawMarginAndSeal(canvas, metrics, bounds.left, bounds.top)
        drawStrokes(canvas, strokes, metrics, bounds.left, bounds.top)
        return out
    }

    private fun drawMarginAndSeal(canvas: AndroidCanvas, metrics: FreeInkCanvasMetrics, ox: Float, oy: Float) {
        val tl = metrics.paperRectTopLeft()
        val sz = metrics.paperRectSize()
        canvas.drawRoundRect(
            ox + tl.x, oy + tl.y, ox + tl.x + sz.width, oy + tl.y + sz.height,
            PaperSheetStyle.MARGIN_CORNER_RADIUS_PX, PaperSheetStyle.MARGIN_CORNER_RADIUS_PX,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = PaperSheetStyle.MARGIN_STROKE_WIDTH_PX
                color = PaperSheetStyle.MARGIN_HAIRLINE_ARGB
            },
        )
        val sl = metrics.sealTopLeft()
        val x0 = ox + sl.x; val y0 = oy + sl.y
        val x1 = x0 + PaperSheetStyle.SEAL_WIDTH_PX; val y1 = y0 + PaperSheetStyle.SEAL_HEIGHT_PX
        canvas.drawRoundRect(
            x0, y0, x1, y1,
            PaperSheetStyle.SEAL_CORNER_RADIUS_PX, PaperSheetStyle.SEAL_CORNER_RADIUS_PX,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PaperSheetStyle.SEAL_FILL_ARGB },
        )
        val sealLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
            color = PaperSheetStyle.SEAL_STROKE_ARGB
        }
        canvas.drawRoundRect(x0, y0, x1, y1, PaperSheetStyle.SEAL_CORNER_RADIUS_PX, PaperSheetStyle.SEAL_CORNER_RADIUS_PX, sealLine)
        canvas.drawLine(x0 + 4.5f, y0 + 7.5f, x1 - 4.5f, y0 + 7.5f, sealLine)
        canvas.drawLine(x0 + PaperSheetStyle.SEAL_WIDTH_PX * 0.5f, y0 + 7.5f, x0 + PaperSheetStyle.SEAL_WIDTH_PX * 0.5f, y1 - 5.5f, sealLine)
        canvas.drawLine(x0 + 5f, y0 + 15.5f, x1 - 5f, y0 + 15.5f, sealLine)
    }

    private fun drawStrokes(
        canvas: AndroidCanvas,
        strokes: List<InkStroke>,
        metrics: FreeInkCanvasMetrics,
        ox: Float,
        oy: Float,
    ) {
        val bleed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = PaperSheetStyle.WET_BLEED_WIDTH_PX
            color = PaperSheetStyle.WET_BLEED_ARGB
        }
        val core = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = PaperSheetStyle.PROXY_CORE_WIDTH_PX
            color = PaperSheetStyle.PROXY_CORE_ARGB
        }
        for (stroke in strokes) {
            if (stroke.points.isEmpty()) continue
            if (stroke.points.size == 1) {
                val p = metrics.paperToCanvas(stroke.points[0])
                canvas.drawCircle(ox + p.x, oy + p.y, PaperSheetStyle.SINGLE_POINT_BLEED_RADIUS_PX, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PaperSheetStyle.WET_BLEED_ARGB })
                canvas.drawCircle(ox + p.x, oy + p.y, 4.6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PaperSheetStyle.PROXY_CORE_ARGB })
            } else {
                val path = buildAndroidPath(stroke, metrics, ox, oy)
                canvas.drawPath(path, bleed)
                canvas.drawPath(path, core)
            }
        }
    }

    private fun renderInkSpreadBitmap(
        strokes: List<InkStroke>,
        bounds: CanvasPanelBounds,
        w: Int = 540,
        h: Int = 340,
    ): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(out)
        val sx = w.toFloat() / ContractToWorldTransform.PAPER_PANEL_WIDTH_DP
        val sy = h.toFloat() / ContractToWorldTransform.PAPER_PANEL_HEIGHT_DP
        val metrics = FreeInkCanvasMetrics(bounds.width * sx, bounds.height * sy)
        val ox = bounds.left * sx
        val oy = bounds.top * sy

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        for ((sw, alpha) in listOf(54f to 28, 32f to 46, 16f to 68)) {
            paint.strokeWidth = sw
            paint.color = (alpha shl 24) or PaperSheetStyle.SPREAD_WASH_RGB
            for (stroke in strokes) {
                if (stroke.points.isEmpty()) continue
                if (stroke.points.size == 1) {
                    val p = metrics.paperToCanvas(stroke.points[0])
                    canvas.drawCircle(ox + p.x, oy + p.y, sw * 0.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = paint.color })
                } else {
                    canvas.drawPath(buildAndroidPath(stroke, metrics, ox, oy), paint)
                }
            }
        }
        out.isPremultiplied = false
        return out
    }

    private fun buildAndroidPath(
        stroke: InkStroke,
        metrics: FreeInkCanvasMetrics,
        ox: Float,
        oy: Float,
    ): AndroidPath = AndroidPath().apply {
        stroke.points.forEachIndexed { i, pt ->
            val p = metrics.paperToCanvas(pt)
            if (i == 0) moveTo(ox + p.x, oy + p.y) else lineTo(ox + p.x, oy + p.y)
        }
    }
}
