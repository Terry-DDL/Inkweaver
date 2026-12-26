package dev.inkweaver.app.paint

import kotlin.math.max
import kotlin.math.sqrt

/**
 * How far a place of the skin may move in one frame, in drawn units. Standing feet hold it to [STILL]. A swinging foot
 * goes a whole stride, at most 2.3 leg lengths (Alexander), along the way of least jerk (peak 1.875 times the mean) in
 * the time a leg of its length in the world takes to swing, never under 0.09 s.
 */
internal object WalkingStep {
    private const val STILL = 0.12f

    fun swinging(drive: RigDrive): Boolean {
        val walker = drive.walking ?: return false
        return walker.spec.legs.indices.any { !walker.planted(it) }
    }

    /** [swung] is what [swinging] said at the frame before. */
    fun may(drive: RigDrive, life: CreatureLife, swung: Boolean, dt: Float): Float {
        val walker = drive.walking ?: return STILL
        if (!swinging(drive) && !swung) return STILL
        val leg = walker.spec.legLength
        val swing = max(0.8f * sqrt(leg * life.scale / 9.81f), 0.09f)
        return max(STILL, 1.875f * 2.3f * leg * dt / swing)
    }
}
