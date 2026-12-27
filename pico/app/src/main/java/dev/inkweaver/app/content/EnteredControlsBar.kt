package dev.inkweaver.app.content

import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Text
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/** Where the person's head is and which way it looks, in stage metres; [fx], [fy], [fz] is one metre of view. */
internal class HeadView(
    val x: Float, val y: Float, val z: Float, val fx: Float, val fy: Float, val fz: Float,
    /** The head's right side over the ground; for a level head it follows from where it looks. */
    val rx: Float = -fz, val rz: Float = fx,
) {
    companion object {
        /** A head turned by the unit quaternion [qx], [qy], [qz], [qw] looks along its own -z. */
        fun of(x: Float, y: Float, z: Float, qx: Float, qy: Float, qz: Float, qw: Float) = HeadView(
            x, y, z,
            -2f * (qx * qz + qw * qy), -2f * (qy * qz - qw * qx), -(1f - 2f * (qx * qx + qy * qy)),
            1f - 2f * (qy * qy + qz * qz), 2f * (qx * qz - qw * qy),
        )
    }
}

/** Where the bar stands: its middle in stage metres, turned by [yawDeg] about up and then tipped by [pitchDeg]. */
internal class BarPose(val x: Float, val y: Float, val z: Float, val yawDeg: Float, val pitchDeg: Float) {
    /** Point [metersLeft] to the left of this bar's centre along its own plane. */
    fun leftOf(metersLeft: Float): FloatArray {
        val r = yawDeg * (Math.PI / 180.0).toFloat()
        return floatArrayOf(x - metersLeft * cos(r), y, z + metersLeft * sin(r))
    }
}

/** State of the rolled scroll button resting at the left end of [EnteredControlsBar]. */
internal enum class ScrollButtonState { HIDDEN, ROLLED, OPEN }

/**
 * What the person sees of the being against something flat before them, all as angles from the head. [being] is in the
 * head's metres: x and z over the floor, its reach, and where it has a head also the head's x, height, z and radius.
 */
internal object InView {
    /** More of the body than this is not to be covered. */
    const val MOST_COVERED = 0.2f
    private const val RAD = (Math.PI / 180.0).toFloat()

    /** Over its head, or over more than [MOST_COVERED] of its body. */
    fun hides(h: HeadView, being: FloatArray?, bearing: Float, elevation: Float, halfWide: Float, halfHigh: Float): Boolean =
        overHead(h, being, bearing, elevation, halfWide, halfHigh) ||
            bodyShare(h, being, bearing, elevation, halfWide, halfHigh) > MOST_COVERED

    /** Over any of it. */
    fun touches(h: HeadView, being: FloatArray?, bearing: Float, elevation: Float, halfWide: Float, halfHigh: Float): Boolean =
        overHead(h, being, bearing, elevation, halfWide, halfHigh) || bodyShare(h, being, bearing, elevation, halfWide, halfHigh) > 0f

    fun overHead(h: HeadView, being: FloatArray?, bearing: Float, elevation: Float, halfWide: Float, halfHigh: Float): Boolean {
        if (being == null || being.size < 7) return false
        val dx = being[3] - h.x; val dz = being[5] - h.z
        val flat = hypot(dx, dz).coerceAtLeast(0.05f)
        val round = atan2(being[6], flat) / RAD
        return abs(ScrollPose.wrapDeg(atan2(-dx, -dz) / RAD - bearing)) < halfWide + round &&
            abs(atan2(being[4] - h.y, flat) / RAD - elevation) < halfHigh + round
    }

    /** The part of the box the body takes in the picture that lies behind the flat thing. */
    fun bodyShare(h: HeadView, being: FloatArray?, bearing: Float, elevation: Float, halfWide: Float, halfHigh: Float): Float {
        if (being == null || being.size < 3) return 0f
        val reach = being[2]
        val dx = being[0] - h.x; val dz = being[1] - h.z
        val flat = hypot(dx, dz).coerceAtLeast(0.05f)
        // It stands on the floor, or hangs about as far under its head as it is high.
        val tall = reach * TALL
        val foot = if (being.size >= 7) (being[4] - tall).coerceAtLeast(0f) else 0f
        val top = if (being.size >= 7) being[4] + being[6] else tall
        val at = ScrollPose.wrapDeg(atan2(-dx, -dz) / RAD - bearing)
        val wide = atan2(reach, flat) / RAD
        // Under the eye the lowest thing seen of it is its near side, not its middle.
        val near = if (foot < h.y) (flat - reach * NEAR_SIDE).coerceAtLeast(0.3f) else flat
        val low = atan2(foot - h.y, near) / RAD - elevation
        val high = atan2(top - h.y, flat) / RAD - elevation
        val across = minOf(at + wide, halfWide) - maxOf(at - wide, -halfWide)
        val up = minOf(high, halfHigh) - maxOf(low, -halfHigh)
        if (across <= 0f || up <= 0f) return 0f
        return across * up / (2f * wide * (high - low)).coerceAtLeast(1e-4f)
    }

    private const val TALL = 1.4f
    private const val NEAR_SIDE = 0.5f
}

/**
 * Keeps the bar within reach and a little below the line of sight (IW-161). It stands still while it can be seen,
 * so that it can be aimed at, and glides after the person only once they have clearly turned or walked away.
 */
internal class BarFollow {
    private var seen = false
    private var turning = false
    private var walking = false
    private var x = 0f
    private var y = ContractToWorldTransform.REFERENCE_EYE_WORLD.y
    private var z = 0f
    private var yaw = 0f
    private var elevation = -BELOW_DEG
    private var drop = 0f
    private var lowered = false

    /** [head] is null without head data: the bar then stays, or before any data stands before the reference eye. */
    fun step(head: HeadView?, dtSec: Float): BarPose {
        if (head != null) follow(head, dtSec)
        return pose(elevation - drop)
    }

    private fun pose(deg: Float): BarPose {
        val e = deg * RAD
        val flat = DISTANCE_M * cos(e)
        return BarPose(x - flat * sin(yaw * RAD), y + DISTANCE_M * sin(e), z - flat * cos(yaw * RAD), yaw, deg)
    }

    /**
     * Sits lower while the being is where the bar would hang, so that the bar does not lie over it. [being] is as
     * [InView] takes it. It does not move away from under a look that aims at it.
     */
    fun makeWay(head: HeadView?, being: FloatArray?, dtSec: Float) {
        if (head == null || isAimedAt(head)) return
        val usual = pose(elevation)
        val dx = usual.x - head.x; val dy = usual.y - head.y; val dz = usual.z - head.z
        // Once low it stays so until the being is clearly out of the way.
        val spare = if (lowered) SPARE_DEG else 0f
        lowered = InView.touches(
            head, being,
            bearing = atan2(-dx, -dz) / RAD, elevation = atan2(dy, hypot(dx, dz)) / RAD,
            halfWide = HALF_WIDE_DEG + spare, halfHigh = HALF_HIGH_DEG + spare,
        )
        val wanted = if (lowered) DROP_DEG else 0f
        drop += (wanted - drop) * (1f - exp(-dtSec.coerceAtLeast(0f) / DROP_SEC))
    }

    /** True while the person looks at the bar. */
    fun isAimedAt(head: HeadView): Boolean {
        val bar = step(null, 0f)
        val dx = bar.x - head.x; val dy = bar.y - head.y; val dz = bar.z - head.z
        val length = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.01f)
        return (dx * head.fx + dy * head.fy + dz * head.fz) / length > AIMED_COS
    }

    private fun follow(head: HeadView, dtSec: Float) {
        // Looking straight up or down there is no heading to speak of: the last one holds.
        val heading = if (hypot(head.fx, head.fz) > 0.3f) atan2(-head.fx, -head.fz) / RAD else yaw
        val pitch = asin(head.fy.coerceIn(-1f, 1f)) / RAD
        val wanted = (pitch - BELOW_DEG).coerceIn(LOWEST_DEG, HIGHEST_DEG)
        if (!seen) {
            seen = true
            x = head.x; y = head.y; z = head.z; yaw = heading; elevation = wanted
            return
        }
        if (abs(turn(yaw, heading)) > TURN_DEG || elevation - pitch !in -SINK_DEG..RISE_DEG) turning = true
        if (hypot(head.x - x, head.z - z) > WALK_M || abs(head.y - y) > WALK_M) walking = true
        val k = 1f - exp(-dtSec.coerceAtLeast(0f) / GLIDE_SEC)
        if (turning) {
            yaw = turn(0f, yaw + turn(yaw, heading) * k)
            elevation += (wanted - elevation) * k
            turning = abs(turn(yaw, heading)) > 2f || abs(wanted - elevation) > 2f
        }
        if (walking) {
            x += (head.x - x) * k; y += (head.y - y) * k; z += (head.z - z) * k
            walking = hypot(head.x - x, head.z - z) > 0.03f || abs(head.y - y) > 0.03f
        }
    }

    /** The shorter way round from [from] to [to], in degrees. */
    private fun turn(from: Float, to: Float): Float = (((to - from) % 360f) + 540f) % 360f - 180f

    companion object {
        const val DISTANCE_M = 0.9f
        /** Under the line of sight: clear of the middle of the picture, well inside its lower half. */
        const val BELOW_DEG = 24f
        /** A heading this far off would take the bar's outer end out of the picture. */
        const val TURN_DEG = 22f
        /** How far under or over the line of sight the bar may be left before it is brought back. */
        const val SINK_DEG = 32f
        const val RISE_DEG = 12f
        /** A step, not a lean towards the button. */
        const val WALK_M = 0.3f
        private const val LOWEST_DEG = -60f
        private const val HIGHEST_DEG = 35f
        private const val GLIDE_SEC = 0.3f
        private const val AIMED_COS = 0.97f
        /** Lower still, its top edge stays under the feet of who stands [LifePlayer]'s seen-whole distance away. */
        const val DROP_DEG = 10f
        private const val DROP_SEC = 0.6f
        private const val SPARE_DEG = 3f
        private val HALF_WIDE_DEG = atan2(CONTROLS_PANEL_WIDTH_M * 0.5f, DISTANCE_M) / RAD
        private val HALF_HIGH_DEG =
            atan2(CONTROLS_PANEL_WIDTH_M * CONTROLS_PANEL_HEIGHT_DP / CONTROLS_PANEL_WIDTH_DP * 0.5f, DISTANCE_M) / RAD
        private const val RAD = (Math.PI / 180.0).toFloat()
    }
}

/**
 * Makes the system's back call [onBack] while [enabled]. The stage and each panel have a window of their own and the key
 * goes to the one in focus, so this has to stand in every one of them.
 */
@Composable
internal fun SystemBack(enabled: Boolean, onBack: () -> Unit) {
    val view = LocalView.current
    val latest by rememberUpdatedState(onBack)
    DisposableEffect(view, enabled) {
        val dispatcher = if (enabled) view.findOnBackInvokedDispatcher() else null
        val callback = OnBackInvokedCallback { latest() }
        dispatcher?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        onDispose { dispatcher?.unregisterOnBackInvokedCallback(callback) }
    }
}

/** The Return/Reset bar of the entered world, with the rolled scroll resting at its left end. */
@Composable
internal fun EnteredControlsBar(
    onReturn: () -> Unit,
    onReset: () -> Unit,
    scroll: ScrollButtonState = ScrollButtonState.HIDDEN,
    onScrollClick: () -> Unit = {},
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PaperSheetStyle.PaperWarmFallback)
            .border(1.2.dp, PaperSheetStyle.ControlsBorder)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RolledScrollButton(state = scroll, onClick = onScrollClick)
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(38.dp)
                    .background(PaperSheetStyle.MarginHairline),
            )
            Button(
                onClick = onReturn,
                size = ButtonDefaults.buttonSize(width = 152.dp, height = 46.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PaperSheetStyle.InkPrimary,
                    contentColor = PaperSheetStyle.PaperWarmFallback,
                ),
            ) {
                Text(
                    text = UiText.BACK,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Button(
                onClick = onReset,
                size = ButtonDefaults.buttonSize(width = 152.dp, height = 46.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PaperSheetStyle.PaperStone,
                    contentColor = PaperSheetStyle.PaperStoneText,
                ),
            ) {
                Text(
                    text = UiText.NEW_DRAWING,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

/** Miniature rolled handscroll at the left end of the control bar (68 x 54 dp hit target). */
@Composable
private fun RolledScrollButton(state: ScrollButtonState, onClick: () -> Unit) {
    val enabled = state != ScrollButtonState.HIDDEN
    val isOpen = state == ScrollButtonState.OPEN
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .size(width = 68.dp, height = 54.dp)
            .clip(shape)
            .background(if (isOpen) PaperSheetStyle.SealVermilion.copy(alpha = 0.14f) else PaperSheetStyle.PaperStone)
            .border(
                width = if (isOpen) 1.6.dp else 1.dp,
                color = if (isOpen) PaperSheetStyle.SealVermilion else PaperSheetStyle.PaperEdgeBorder,
                shape = shape,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.24f),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Canvas(Modifier.size(width = 42.dp, height = 18.dp)) {
                val knobW = 6.dp.toPx()
                val knobH = size.height * 0.56f
                val knobY = (size.height - knobH) * 0.5f
                val rollH = size.height * 0.84f
                val rollY = (size.height - rollH) * 0.5f
                val rollX = knobW * 0.7f
                val rollW = size.width - rollX * 2f
                // Wooden roller knobs on both ends.
                drawRoundRect(PaperSheetStyle.WoodDark, Offset(0f, knobY), Size(knobW, knobH), CornerRadius(2.dp.toPx()))
                drawRoundRect(PaperSheetStyle.WoodDark, Offset(size.width - knobW, knobY), Size(knobW, knobH), CornerRadius(2.dp.toPx()))
                // Rolled warm Xuan parchment cylinder.
                drawRoundRect(PaperSheetStyle.PaperWarmFallback, Offset(rollX, rollY), Size(rollW, rollH), CornerRadius(4.dp.toPx()))
                drawRoundRect(PaperSheetStyle.PaperEdgeBorder, Offset(rollX, rollY + rollH * 0.65f), Size(rollW, rollH * 0.35f), CornerRadius(3.dp.toPx()))
                // Vermilion silk tie ribbon around the middle.
                val tieW = 5.dp.toPx()
                drawRect(PaperSheetStyle.SealVermilion, Offset((size.width - tieW) * 0.5f, rollY), Size(tieW, rollH))
            }
            Text(
                text = UiText.SCROLL,
                color = if (isOpen) PaperSheetStyle.SealVermilion else PaperSheetStyle.PaperStoneText,
                fontSize = 12.sp,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}
