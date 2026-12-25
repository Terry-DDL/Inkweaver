package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** What [MoverAnimator.computePose] needs to place one moving copy. */
class MoverRef(val base: InstancePose, val index: Int, val turn: Float = 0f)

/** Pure-Kotlin motion calculator for animated `PaintedMover` copies (JVM-testable). */
object MoverAnimator {
    fun computePose(
        kind: WorldKind,
        base: InstancePose,
        index: Int,
        timeSec: Float,
        /** Radians per second around the subject, for a fish of a school under water. Fish in a pond have none. */
        turn: Float = 0f,
    ): InstancePose {
        if (kind.schooling && abs(base.yawRad - WorldLayout.NEAR_SCHOOL_YAW) < 1e-4f) return nearSchoolPose(base, index, timeSec)
        if (turn != 0f) return base.aroundSubject(turn * timeSec)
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
            WorldKind.JELLYFISH -> base.copy(y = base.y + sin(timeSec * 0.42f + phase) * 0.28f)
            WorldKind.BUBBLES -> BubbleColumn.climb(base, index, timeSec)
            // Sits, and looks to one side and back.
            WorldKind.SONGBIRD -> base.copy(yawRad = base.yawRad + sin(timeSec * 0.45f + phase).let { it * it * it } * 0.5f)
            WorldKind.SMALL_FISH, WorldKind.STRIPED_FISH, WorldKind.KOI -> swim(base, timeSec)
            else -> base
        }
    }

    /** The copies of one kind, split into schools: fish with the same yaw swim as one. Touch and [schoolTurns] share this. */
    fun schools(poses: List<InstancePose>): List<List<Int>> = poses.indices.groupBy { poses[it].yawRad }.values.toList()

    /** The [turn][computePose] of every copy. Fish with the same yaw are one school and swim as one, the way they look. */
    fun schoolTurns(poses: List<InstancePose>): FloatArray {
        val out = FloatArray(poses.size)
        for (school in schools(poses)) {
            val yaw = poses[school.first()].yawRad
            if (abs(yaw - WorldLayout.NEAR_SCHOOL_YAW) < 1e-4f) continue
            val x = school.map { poses[it].x }.average().toFloat(); val z = school.map { poses[it].z }.average().toFloat()
            val way = if (x * cos(yaw) - z * sin(yaw) > 0) 1f else -1f
            for (i in school) out[i] = way * SCHOOL_SPEED / hypot(x, z).coerceAtLeast(4f)
        }
        return out
    }

    /**
     * Gentle figure-eight pass 1.5–2.8 m in front of and beside the person (at z=7.0 facing -z), at chest/eye height (IW-37).
     * Fish stay cohesive around the moving school centre and point nose-first along the curve.
     */
    private fun nearSchoolPose(base: InstancePose, index: Int, timeSec: Float): InstancePose {
        val phase = timeSec * NEAR_OMEGA + NEAR_START_PHASE
        val leadX = NEAR_AMP_X * sin(phase)
        val leadZ = WorldLayout.NEAR_SCHOOL_Z + NEAR_AMP_Z * cos(phase * 2f)
        val vx = NEAR_AMP_X * NEAR_OMEGA * cos(phase)
        val vz = -2f * NEAR_AMP_Z * NEAR_OMEGA * sin(phase * 2f)
        val heading = atan2(-vz, vx)
        val dzOff = base.z - WorldLayout.NEAR_SCHOOL_Z
        val bobY = sin(timeSec * 0.9f + index * 0.65f) * 0.08f
        return base.copy(
            x = leadX + base.x * 0.72f,
            y = base.y + bobY,
            z = leadZ + dzOff * 0.75f,
            yawRad = heading,
        )
    }

    /** Keeps radius and height. The yaw turns against the position angle, because it is counted the other way round. */
    private fun InstancePose.aroundSubject(angle: Float): InstancePose {
        val c = cos(angle); val s = sin(angle)
        return copy(x = x * c - z * s, z = z * c + x * s, yawRad = yawRad - angle)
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

    /** Metres per second along the path of a school. */
    private const val SCHOOL_SPEED = 0.24f

    /** Near school loop in front of and beside the person (IW-37). */
    private const val NEAR_OMEGA = 0.24f
    private const val NEAR_START_PHASE = 0.62f
    private const val NEAR_AMP_X = 1.75f
    private const val NEAR_AMP_Z = 0.40f
}
