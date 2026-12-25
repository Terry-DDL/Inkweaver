package dev.inkweaver.app.touch

import kotlin.math.hypot
import kotlin.math.max

/** One mounted mover of a schooling kind: the place and heading of each fish, so schools can be grouped and followed. */
class MoverFish(val xs: FloatArray, val ys: FloatArray, val zs: FloatArray, val yaws: FloatArray)

/** One standing item the builder may turn into a target. [core] is the trunk half-width; [reach] the whole crown. */
class ItemInput(val oldTree: Boolean, val guqin: Boolean, val x: Float, val y: Float, val z: Float, val reach: Float, val core: Float)

/**
 * Builds the touchable things of a finished world, in pure data, so it can be tested on the JVM. The still picture is
 * merged into batches, so standing items ([ItemInput]) give their place from the layout and are never split.
 *
 * Order and cap: the subject first, then each school (grouped like [schoolsOf]), then the old tree and the guqin, then the
 * seabed. At most [MAX].
 */
object TouchTargets {
    const val MAX = 24

    /**
     * @param groupSchool splits one mover's fish into schools by index, the same grouping the renderer uses, so a target
     *   matches exactly one school and leaves the others alone.
     */
    fun build(
        subjectReach: Float,
        subjectY: Float,
        /** +1 or -1 if the subject is a creature with eyes (which way its head points in world x); 0 for report-only. */
        creatureFrontX: Float,
        movers: List<MoverFish>,
        items: List<ItemInput>,
        hasSeabed: Boolean,
        groupSchool: (MoverFish) -> List<List<Int>>,
        /** Horizontal front angle in radians (`atan2(z, x)`); defaults to matching [creatureFrontX]. */
        creatureFrontAngle: Float = if (creatureFrontX < 0f) kotlin.math.PI.toFloat() else 0f,
        isCreature: Boolean = creatureFrontX != 0f,
    ): List<TouchTarget> {
        val out = ArrayList<TouchTarget>(MAX)

        val subjectRadius = max(TouchNumbers.MIN_RADIUS, subjectReach * TouchNumbers.SUBJECT_RADIUS_OF_REACH)
        out += TouchTarget(
            kind = if (isCreature) TouchKind.CREATURE else TouchKind.SUBJECT,
            x = 0f, y = subjectY, z = 0f,
            radius = subjectRadius, height = max(subjectRadius, subjectReach),
            shape = TouchShape.SPHERE,
            frontX = creatureFrontX,
            frontAngle = creatureFrontAngle,
        )

        for (m in movers) {
            if (m.xs.isEmpty()) continue
            for (school in groupSchool(m)) {
                if (out.size >= MAX) break
                if (school.isEmpty()) continue
                val cx = school.map { m.xs[it] }.average().toFloat()
                val cy = school.map { m.ys[it] }.average().toFloat()
                val cz = school.map { m.zs[it] }.average().toFloat()
                val spread = school.maxOf { hypot(m.xs[it] - cx, m.zs[it] - cz) }
                val first = school.first()
                out += TouchTarget(
                    TouchKind.SCHOOL, cx, cy, cz,
                    radius = max(TouchNumbers.MIN_RADIUS, spread * TouchNumbers.SCHOOL_RADIUS_OF_SPREAD),
                    height = max(TouchNumbers.MIN_RADIUS, spread),
                    shape = TouchShape.SPHERE,
                    members = school.toIntArray(),
                    anchorX = m.xs[first],
                    anchorZ = m.zs[first],
                )
            }
        }

        for (it in items) {
            if (out.size >= MAX) break
            when {
                it.oldTree -> {
                    // The trunk is a thin capsule so what stands behind the tree is not hidden; the crown is a light sphere.
                    val trunk = max(TouchNumbers.MIN_RADIUS, it.core)
                    out += TouchTarget(TouchKind.OLD_TREE, it.x, it.y, it.z, radius = trunk, height = max(trunk, it.reach * 2f), shape = TouchShape.CAPSULE)
                }
                it.guqin -> {
                    val r = max(TouchNumbers.MIN_RADIUS, it.reach)
                    out += TouchTarget(TouchKind.GUQIN, it.x, it.y, it.z, radius = r, height = max(r, it.reach * 2f), shape = TouchShape.CAPSULE)
                }
            }
        }

        if (hasSeabed && out.size < MAX) {
            out += TouchTarget(TouchKind.SEABED, 0f, 0f, 0f, radius = TouchNumbers.SEABED_HALF, height = TouchNumbers.SEABED_THIN, shape = TouchShape.BOX)
        }

        return out
    }
}
