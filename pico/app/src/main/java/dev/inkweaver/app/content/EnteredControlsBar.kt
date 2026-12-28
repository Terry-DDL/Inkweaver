package dev.inkweaver.app.content

import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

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

/** A place in the world in stage metres, turned by [yawDeg] about up and then tipped by [pitchDeg]. */
internal class BarPose(val x: Float, val y: Float, val z: Float, val yawDeg: Float, val pitchDeg: Float)

/** State of the story scroll that rests rolled on the stone. */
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
