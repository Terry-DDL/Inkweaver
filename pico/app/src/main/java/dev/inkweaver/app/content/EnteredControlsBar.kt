package dev.inkweaver.app.content

import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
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
internal class HeadView(val x: Float, val y: Float, val z: Float, val fx: Float, val fy: Float, val fz: Float) {
    companion object {
        /** A head turned by the unit quaternion [qx], [qy], [qz], [qw] looks along its own -z. */
        fun of(x: Float, y: Float, z: Float, qx: Float, qy: Float, qz: Float, qw: Float) = HeadView(
            x, y, z,
            -2f * (qx * qz + qw * qy), -2f * (qy * qz - qw * qx), -(1f - 2f * (qx * qx + qy * qy)),
        )
    }
}

/** Where the bar stands: its middle in stage metres, turned by [yawDeg] about up and then tipped by [pitchDeg]. */
internal class BarPose(val x: Float, val y: Float, val z: Float, val yawDeg: Float, val pitchDeg: Float)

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

    /** [head] is null without head data: the bar then stays, or before any data stands before the reference eye. */
    fun step(head: HeadView?, dtSec: Float): BarPose {
        if (head != null) follow(head, dtSec)
        val e = elevation * RAD
        val flat = DISTANCE_M * cos(e)
        return BarPose(x - flat * sin(yaw * RAD), y + DISTANCE_M * sin(e), z - flat * cos(yaw * RAD), yaw, elevation)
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

/** The Return/Reset bar of the entered world. It is always at full strength, so that the way back reads at a glance. */
@Composable
internal fun EnteredControlsBar(
    onReturn: () -> Unit,
    onReset: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PaperSheetStyle.PaperWarmFallback)
            .border(1.2.dp, PaperSheetStyle.ControlsBorder)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
