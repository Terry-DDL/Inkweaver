package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldItem
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.sin

/** A column of pearls that widen as they rise. The kit spreads them over the height and the renderer lets them climb. */
internal object BubbleColumn {
    const val COUNT = 8

    /** Radius of the widest pearl at scale 1, and the height at which it is gone, in metres. */
    const val PEARL = 0.075f
    const val HEIGHT = 3.3f

    /** How far a climbing pearl strays to either side of its place, in metres. */
    const val WANDER = 0.05f

    /** Metres per second. */
    private const val CLIMB = 0.16f

    /** The pearls of [column] at rest, each turned so that its painted rim faces the middle of the viewer's ring. */
    fun pearls(column: WorldItem): List<WorldItem> {
        val dice = Dice((column.x * 977 + column.z * 131).toInt() + 4001L)
        return List(COUNT) { n ->
            val rise = (n + dice.range(0.1f, 0.7f)) / COUNT
            val x = column.x + sin(n * 1.9f + column.x) * 0.16f * column.scale; val z = column.z + sin(n * 2.7f) * 0.16f * column.scale
            column.copy(x = x, y = rise * HEIGHT, z = z, yaw = atan2(-x, -z), scale = column.scale * width(rise) * dice.range(0.55f, 1f))
        }
    }

    /** Where a pearl is after [timeSec]. At the top it shrinks away, and starts again from nothing at the foot. */
    fun climb(base: InstancePose, index: Int, timeSec: Float): InstancePose {
        val start = base.y / HEIGHT
        val rise = (start + timeSec * CLIMB / HEIGHT).let { it - floor(it) }
        val seen = Painter.step(0f, 0.08f, rise) * (1 - Painter.step(0.88f, 1f, rise))
        // Ends of the path are out of sight, so the wander may start again there too.
        val aside = WANDER * sin(rise * 14f + index)
        return base.copy(x = base.x + aside, y = rise * HEIGHT, z = base.z + aside * 0.6f, scale = base.scale * width(rise) / width(start) * seen)
    }

    private fun width(rise: Float) = 0.35f + 0.65f * rise
}
