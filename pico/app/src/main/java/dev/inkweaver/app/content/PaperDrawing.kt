package dev.inkweaver.app.content

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import kotlin.math.min

/**
 * Shared visual constants and coordinate mapping used by both the live Compose Xuan paper sheet
 * and the 3D paper-proxy copy rendered during Enter/Return transitions (single source of truth).
 */
internal object PaperSheetStyle {
    val PaperWarmFallback = Color(0xFFEFE7D8)
    val InkPrimary = Color(0xFF1A1816)
    val InkCoreProxy = Color(0xFF26221E)
    val InkWashOuter = Color(0xFF332C25)
    val InkMuted = Color(0xFF62594D)
    val PaperStone = Color(0xFFE1D5C1)
    val PaperStoneText = Color(0xFF3B352D)
    val SealVermilion = Color(0xFFB33928)
    val PaperEdgeBorder = Color(0xFFCCBEAA)
    val MarginHairline = Color(0x2E5E4F3D)
    val ControlsBorder = Color(0x3D5E4F3D)

    const val XUAN_SHADER_SCALE = 0.58f
    const val SUMI_SHADER_SCALE = 0.42f

    const val MARGIN_CORNER_RADIUS_PX = 8f
    const val MARGIN_STROKE_WIDTH_PX = 1.4f

    const val SEAL_WIDTH_PX = 18f
    const val SEAL_HEIGHT_PX = 24f
    const val SEAL_INSET_RIGHT_PX = 14f
    const val SEAL_INSET_BOTTOM_PX = 12f
    const val SEAL_CORNER_RADIUS_PX = 2.5f
    const val SEAL_FILL_ALPHA = 0.10f
    const val SEAL_STROKE_ALPHA = 0.78f
    const val SEAL_STROKE_WIDTH_PX = 1.9f

    const val WET_BLEED_WIDTH_PX = 12.5f
    const val WET_BLEED_ALPHA = 0.14f
    const val PROXY_CORE_WIDTH_PX = 5.2f
    const val PROXY_CORE_ALPHA = 0.89f
    const val SINGLE_POINT_BLEED_RADIUS_PX = 10.5f
    const val SINGLE_POINT_CORE_RADIUS_PX = 5.4f

    const val PAPER_COLOR_RGB = 0xFFEFE7D8.toInt()
    const val EDGE_BORDER_RGB = 0xFFCCBEAA.toInt()
    const val MARGIN_HAIRLINE_ARGB = 0x2E5E4F3D
    const val SEAL_FILL_ARGB = 0x1AB33928
    const val SEAL_STROKE_ARGB = 0xC7B33928.toInt()
    const val WET_BLEED_ARGB = 0x24332C25
    const val PROXY_CORE_ARGB = 0xE426221E.toInt()
    const val SPREAD_WASH_RGB = 0x0024201C
}

/** Exact `FreeInkCanvas` bounds inside the `1080 × 680` panel for 1:1 proxy alignment. */
internal data class CanvasPanelBounds(
    val left: Float = 36f,
    val top: Float = 96f,
    val width: Float = 1008f,
    val height: Float = 492f,
)

/**
 * Isotropic coordinate mapping between paper metres (`x in [-0.50, 0.50]`, `y in [-0.26, 0.26]`,
 * +Y up) and canvas pixels (+Y down).
 */
internal data class FreeInkCanvasMetrics(
    val canvasWidth: Float,
    val canvasHeight: Float,
) {
    private val padX = 18f
    private val padY = 14f
    val pxPerMeter: Float = min(
        (canvasWidth - 2f * padX).coerceAtLeast(1f) / FreeInkState.PAPER_WIDTH,
        (canvasHeight - 2f * padY).coerceAtLeast(1f) / FreeInkState.PAPER_HEIGHT,
    )
    private val centerX = canvasWidth * 0.5f
    private val centerY = canvasHeight * 0.5f

    fun paperToCanvas(point: PaperPoint): Offset = Offset(
        x = centerX + point.x * pxPerMeter,
        y = centerY - point.y * pxPerMeter,
    )

    fun canvasToPaper(offset: Offset): PaperPoint = PaperPoint(
        x = (offset.x - centerX) / pxPerMeter,
        y = (centerY - offset.y) / pxPerMeter,
    )

    fun paperRectTopLeft(): Offset = paperToCanvas(
        PaperPoint(FreeInkState.PAPER_MIN_X, FreeInkState.PAPER_MAX_Y),
    )

    fun paperRectSize(): Size = Size(
        width = FreeInkState.PAPER_WIDTH * pxPerMeter,
        height = FreeInkState.PAPER_HEIGHT * pxPerMeter,
    )

    fun sealTopLeft(): Offset {
        val tl = paperRectTopLeft()
        val sz = paperRectSize()
        return Offset(
            x = tl.x + sz.width - PaperSheetStyle.SEAL_WIDTH_PX - PaperSheetStyle.SEAL_INSET_RIGHT_PX,
            y = tl.y + sz.height - PaperSheetStyle.SEAL_HEIGHT_PX - PaperSheetStyle.SEAL_INSET_BOTTOM_PX,
        )
    }
}

/** Shared empty-paper guard so Enter stays disabled until at least one stroke exists. */
internal fun canEnterWorld(strokes: List<InkStroke>): Boolean = strokes.isNotEmpty()
