package dev.inkweaver.app.touch

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.controller.ControllerPose
import com.pico.spatial.tracking.controller.ControllerTrackingProvider
import com.pico.spatial.tracking.hand.HandAim
import com.pico.spatial.tracking.hand.HandJoint as PicoJoint
import com.pico.spatial.tracking.hand.HandPinch
import com.pico.spatial.tracking.hand.HandPose as PicoPose
import com.pico.spatial.tracking.hand.HandTrackingData
import com.pico.spatial.tracking.hand.HandTrackingProvider
import dev.inkweaver.app.form.P3

/**
 * A controller tracking that was opened in another input mode never finds anything. When neither a pointer nor a hand
 * has been there for [LOST_MS], [due] says once every [AGAIN_MS] to open it anew.
 */
internal class PointerHeal {
    private var sinceMs: Long? = null

    /** How often it has been opened anew since something was last there. */
    var tries = 0
        private set

    fun due(found: Boolean, nowMs: Long): Boolean {
        if (found) {
            reset()
            return false
        }
        val since = sinceMs ?: nowMs.also { sinceMs = it }
        if (nowMs - since < if (tries == 0) LOST_MS else AGAIN_MS) return false
        sinceMs = nowMs
        tries++
        return true
    }

    fun reset() {
        sinceMs = null
        tries = 0
    }

    companion object {
        const val LOST_MS = 1_000L
        /** Long enough for a new tracking to deliver, short enough that the hand is soon back. */
        const val AGAIN_MS = 2_000L
    }
}

/**
 * Holds at most one tracking. One that failed to stop, or failed while it started, can still be registered: it is kept
 * until it has stopped, and no other one is opened before.
 */
internal class OneTracking<T : Any>(
    private val open: () -> T?,
    private val start: (T) -> Unit,
    private val stop: (T) -> Unit,
) {
    var current: T? = null
        private set

    fun renew() {
        if (!close()) return
        attempt {
            val opened = open() ?: return@attempt
            current = opened
            start(opened)
        }
    }

    /** False when it did not stop and is still held. */
    fun close(): Boolean {
        val held = current ?: return true
        val stopped = attempt { stop(held) }
        if (stopped) current = null
        return stopped
    }

    private inline fun attempt(action: () -> Unit): Boolean = try {
        action()
        true
    } catch (_: RuntimeException) {
        false
    } catch (_: LinkageError) {
        false
    }
}

/** Use from the stage thread. Read once per frame, after the stage is in Full Space. */
internal class HandSource(private val activity: Activity) : AutoCloseable {
    private val left = HandPoseFilter(HandSide.LEFT)
    private val right = HandPoseFilter(HandSide.RIGHT)
    private var provider: HandTrackingProvider? = null
    private var active = false
    private var started = false
    private var lastData: HandTrackingData? = null
    private val controllers = OneTracking(
        open = { ControllerTrackingProvider().takeIf { it.supportState != DataProvider.SupportState.DEVICE_NOT_SUPPORTED } },
        start = { it.start() },
        stop = { it.stop() },
    )
    private var sample: HandRay? = null
    private val heal = PointerHeal()

    /** Where the pointer of a controller (in the emulator: the mouse) goes, the right one first; null without any. As of the last [frame]. */
    fun pointer(): HandRay? = sample

    private fun readPointer(): HandRay? = try {
        val data = controllers.current?.takeIf { it.state == DataProvider.State.STARTED }?.latestData
        data?.right.ray() ?: data?.left.ray()
    } catch (_: RuntimeException) {
        null
    } catch (_: LinkageError) {
        null
    }

    fun start() {
        if (active) return
        active = true
        heal.reset()
        controllers.renew()
        try {
            val candidate = HandTrackingProvider()
            if (candidate.supportState == DataProvider.SupportState.DEVICE_NOT_SUPPORTED) return
            provider = candidate
            if (hasPermission()) startProvider(candidate)
            else requestPermissionOnce()
        } catch (_: RuntimeException) {
            stopHands()
        } catch (_: LinkageError) {
            stopHands()
        }
    }

    fun frame(nowMs: Long = SystemClock.elapsedRealtime()): Hands {
        val hands = tracked(nowMs)
        sample = readPointer()
        if (active && heal.due(hands.left != null || hands.right != null || sample != null, nowMs)) {
            if (heal.tries == 1) Log.i(TAG, "no pointer, no hand: controller tracking opened anew")
            controllers.renew()
        }
        return hands
    }

    private fun tracked(nowMs: Long): Hands {
        val candidate = provider ?: return Hands()
        return try {
            if (!hasPermission()) {
                stopProvider()
                return Hands()
            }
            startProvider(candidate)
            if (candidate.state != DataProvider.State.STARTED) {
                lastData = candidate.latestData
                left.reset()
                right.reset()
                return Hands()
            }
            val data = candidate.latestData
            if (data === lastData) return Hands(left.current(nowMs), right.current(nowMs))
            lastData = data
            Hands(
                left.sample(data?.left.points(), nowMs, data?.leftPinch.readyValue(), data?.leftAim.ray()),
                right.sample(data?.right.points(), nowMs, data?.rightPinch.readyValue(), data?.rightAim.ray()),
            )
        } catch (_: RuntimeException) {
            stopHands()
            Hands()
        } catch (_: LinkageError) {
            stopHands()
            Hands()
        }
    }

    override fun close() {
        active = false
        sample = null
        controllers.close()
        stopHands()
    }

    /** Hands that fail take nothing of the pointer with them. */
    private fun stopHands() {
        stopProvider()
        provider = null
    }

    private fun startProvider(candidate: HandTrackingProvider) {
        if (started) return
        started = true
        candidate.start()
        // Ignore a sample replayed from a previous stage until this session supplies fresh data.
        lastData = candidate.latestData
    }

    private fun stopProvider() {
        if (started) {
            started = false
            try {
                provider?.stop()
            } catch (_: RuntimeException) {
                // The runtime can already have shut down with the stage.
            } catch (_: LinkageError) {
                // Hand tracking is optional on this runtime.
            }
        }
        clearSamples()
    }

    private fun clearSamples() {
        lastData = null
        left.reset()
        right.reset()
    }

    private fun hasPermission() = activity.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    private fun requestPermissionOnce() {
        if (!activity.packageManager.permissionExists()) return
        val prefs = activity.getSharedPreferences("hand_tracking", Context.MODE_PRIVATE)
        if (prefs.getBoolean(PERMISSION, false)) return
        activity.requestPermissions(arrayOf(PERMISSION), REQUEST_CODE)
        prefs.edit().putBoolean(PERMISSION, true).apply()
    }

    private fun PackageManager.permissionExists() = try {
        getPermissionInfo(PERMISSION, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun PicoPose?.points(): List<P3>? {
        if (this == null || handJoints.size != HandJoint.entries.size) return null
        val byIndex = handJoints.associateBy { it.index }
        return JOINTS.map { byIndex[it]?.position?.point() ?: return null }
    }

    private fun HandPinch?.readyValue() = this?.takeIf { it.isReady }?.pinchValue

    private fun HandAim?.ray(): HandRay? {
        val pose = this?.takeIf { it.isReady }?.aimPose ?: return null
        val direction = pose.rotation.rotateVector(Vector3(0f, 0f, -1f)).point().unit() ?: return null
        return HandRay(pose.position.point().takeIf { it.finite() } ?: return null, direction)
    }

    /** A controller that lies at the origin was never found. */
    private fun ControllerPose?.ray(): HandRay? {
        val at = this?.position?.point()?.takeIf { it.finite() && it.length() > 0.01f } ?: return null
        val direction = rotation.rotateVector(Vector3(0f, 0f, -1f)).point().unit() ?: return null
        return HandRay(at, direction)
    }

    private fun Vector3.point() = P3(x, y, z)

    private companion object {
        const val PERMISSION = "com.picovr.permission.HAND_TRACKING"
        const val REQUEST_CODE = 239
        const val TAG = "InkweaverHands"
        val JOINTS = HandJoint.entries.map { PicoJoint.Index.valueOf(it.name) }
    }
}
