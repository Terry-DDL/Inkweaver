package dev.inkweaver.app.paint

import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Transform
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.WorldItem
import kotlin.math.PI

/**
 * Pure-Kotlin placement pose shared by `PaintedMover` items and `PaintedField` copies
 * (scale, turn by yaw around +Y, then move to `(x, y, z)`).
 */
data class InstancePose(
    val x: Float,
    val y: Float,
    val z: Float,
    val yawRad: Float,
    val scale: Float,
    /** Nose up or down, in radians. */
    val pitchRad: Float = 0f,
    /** The mesh looks along +z, not +x. */
    val noseZ: Boolean = false,
) {
    /** [upright] 1 as planted; less where something presses it down. */
    fun toTransform(upright: Float = 1f): Transform = Transform(
        Vector3(x, y, z),
        EulerAngles(
            if (noseZ) -pitchRad * 180f / PI.toFloat() else 0f,
            yawRad * 180f / PI.toFloat(),
            if (noseZ) 0f else pitchRad * 180f / PI.toFloat(),
        ),
        Vector3(scale, scale * upright, scale),
    )

    companion object {
        const val FIELD_STRIDE = 5

        fun fromWorldItems(items: List<WorldItem>): List<InstancePose> =
            items.map { InstancePose(it.x, it.y, it.z, it.yaw, it.scale) }

        /** Converts a packed `[x, y, z, yawRad, scale, ...]` buffer (`PaintedField.copies`) into poses. */
        fun fromFieldCopies(copies: FloatArray, stride: Int = FIELD_STRIDE): List<InstancePose> {
            if (copies.isEmpty()) return emptyList()
            require(stride >= FIELD_STRIDE && copies.size % stride == 0) {
                "Field copy buffer length ${copies.size} is not a multiple of stride $stride"
            }
            val count = copies.size / stride
            return List(count) { i ->
                val o = i * stride
                InstancePose(
                    x = copies[o],
                    y = copies[o + 1],
                    z = copies[o + 2],
                    yawRad = copies[o + 3],
                    scale = copies[o + 4],
                )
            }
        }
    }
}
