package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldKind
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Pure-Kotlin motion calculator for animated `PaintedMover` copies (JVM-testable). */
object MoverAnimator {
    fun computePose(
        kind: WorldKind,
        base: InstancePose,
        index: Int,
        timeSec: Float,
    ): InstancePose {
        val phase = index * 1.9f
        return when (kind) {
            WorldKind.CRANE -> {
                val r = hypot(base.x, base.z).coerceAtLeast(8f)
                val a0 = atan2(base.z, base.x)
                val a = a0 + timeSec * 0.08f
                InstancePose(
                    x = cos(a) * r,
                    y = base.y + sin(timeSec * 0.7f + phase) * 0.55f,
                    z = sin(a) * r,
                    yawRad = -a,
                    scale = base.scale,
                )
            }
            WorldKind.BUTTERFLY -> {
                val dx = cos(timeSec * 0.9f + phase)
                val dz = -sin(timeSec * 0.7f + phase)
                InstancePose(
                    x = base.x + sin(timeSec * 0.9f + phase) * 0.6f,
                    y = base.y + sin(timeSec * 1.6f + phase) * 0.35f,
                    z = base.z + cos(timeSec * 0.7f + phase) * 0.6f,
                    yawRad = atan2(dx, dz),
                    scale = base.scale,
                )
            }
            WorldKind.LANTERN -> InstancePose(
                x = base.x,
                y = base.y + sin(timeSec * 0.55f + phase) * 0.25f,
                z = base.z,
                yawRad = base.yawRad,
                scale = base.scale,
            )
            WorldKind.DRAGONFLY -> base.copy(
                x = base.x + sin(timeSec * 0.5f + phase) * 0.22f,
                y = base.y + sin(timeSec * 1.3f + phase) * 0.05f,
                z = base.z + cos(timeSec * 0.4f + phase) * 0.22f,
                yawRad = base.yawRad + sin(timeSec * 0.3f + phase) * 0.6f,
            )
            // Sits, and looks to one side and back.
            WorldKind.SONGBIRD -> base.copy(yawRad = base.yawRad + sin(timeSec * 0.45f + phase).let { it * it * it } * 0.5f)
            WorldKind.SMALL_FISH, WorldKind.STRIPED_FISH, WorldKind.KOI -> swim(base, timeSec)
            else -> base
        }
    }

    /** A slow circle ahead of the fish. A school turns together, so nobody meets, and all stay close to their places. */
    private fun swim(base: InstancePose, timeSec: Float): InstancePose {
        val yaw = base.yawRad + timeSec * SWIM_TURN
        return base.copy(
            x = base.x + (cos(base.yawRad) - cos(yaw)) * SWIM_RADIUS,
            z = base.z + (sin(yaw) - sin(base.yawRad)) * SWIM_RADIUS,
            yawRad = yaw,
        )
    }

    /** Metres and radians per second: about 12 cm per second. */
    private const val SWIM_RADIUS = 0.45f
    private const val SWIM_TURN = 0.27f
}
