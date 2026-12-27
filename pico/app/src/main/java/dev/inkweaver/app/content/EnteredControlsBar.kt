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

/** Where the second seal stands in the world: its middle in stage metres, turned by [yawDeg] about up and then tipped by [pitchDeg]. */
internal class BarPose(val x: Float, val y: Float, val z: Float, val yawDeg: Float, val pitchDeg: Float) {
    /** Point [metersLeft] to the left of this bar's centre along its own plane. */
    fun leftOf(metersLeft: Float): FloatArray {
        val r = yawDeg * (Math.PI / 180.0).toFloat()
        return floatArrayOf(x - metersLeft * cos(r), y, z + metersLeft * sin(r))
    }
}

/** State of the story scroll that rests rolled beside the second seal. */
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
 * Keeps the second seal within reach, low and at the side (IW-161, IW-224). It stands still while it can be seen, so
 * that it can be aimed at, and glides after the person only once they have clearly turned or walked away. It changes to
 * the other side rather than stand in front of the being.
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
    /** `1` at the person's right, `-1` at the left. */
    private var side = 1f

    /** [head] is null without head data: the bar then stays, or before any data stands before the reference eye. */
    fun step(head: HeadView?, dtSec: Float): BarPose {
        if (head != null) follow(head, dtSec)
        return pose(elevation - drop)
    }

    private fun pose(deg: Float): BarPose {
        val e = deg * RAD
        val flat = DISTANCE_M * cos(e)
        val turned = yaw - side * SIDE_DEG
        return BarPose(x - flat * sin(turned * RAD), y + DISTANCE_M * sin(e), z - flat * cos(turned * RAD), turned, deg)
    }

    /**
     * Sits lower while the being is where the bar would hang, so that the bar does not lie over it. [being] is as
     * [InView] takes it. It does not move away from under a look that aims at it.
     */
    fun makeWay(head: HeadView?, being: FloatArray?, dtSec: Float) {
        if (head == null || isAimedAt(head)) return
        // Once low it stays so until the being is clearly out of the way.
        val spare = if (lowered) SPARE_DEG else 0f
        fun inTheWay(): Boolean {
            val usual = pose(elevation)
            val dx = usual.x - head.x; val dy = usual.y - head.y; val dz = usual.z - head.z
            return InView.touches(
                head, being,
                bearing = atan2(-dx, -dz) / RAD, elevation = atan2(dy, hypot(dx, dz)) / RAD,
                halfWide = HALF_WIDE_DEG + spare, halfHigh = HALF_HIGH_DEG + spare,
            )
        }
        lowered = inTheWay()
        if (lowered) {
            side = -side
            if (inTheWay()) side = -side else lowered = false
        }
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
        // Turning toward the seal at its side is not turning away from it.
        val off = abs(turn(heading, yaw - side * SIDE_DEG))
        if ((abs(turn(yaw, heading)) > TURN_DEG || off > OUT_DEG || elevation - pitch !in -SINK_DEG..RISE_DEG) && !isAimedAt(head)) turning = true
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
        /** At the side of where the person faces, clear of the being before them. */
        const val SIDE_DEG = 20f
        /** Farther than this to the side of the look it is brought back. */
        const val OUT_DEG = 32f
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
        private val HALF_WIDE_DEG = atan2(WORLD_SEAL_WIDE_M * 0.5f, DISTANCE_M) / RAD
        private val HALF_HIGH_DEG = atan2(WORLD_SEAL_HIGH_M * 0.5f, DISTANCE_M) / RAD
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
