package dev.inkweaver.app.touch

import kotlin.math.hypot
import kotlin.math.max

/** One school as the builder sees it: the index of its mover and the places of its fish. */
class SchoolInput(val moverIndex: Int, val xs: FloatArray, val zs: FloatArray, val ys: FloatArray)

/** One standing item the builder may turn into a target: its kind and place. */
class ItemInput(val oldTree: Boolean, val guqin: Boolean, val x: Float, val y: Float, val z: Float, val reach: Float)

/**
 * Builds the touchable things of a finished world, in pure data, so it can be tested on the JVM. The still picture is
 * merged into batches, so standing items ([ItemInput]) give their place from the layout and are never split.
 *
 * Order and cap: the subject first, then schools, then the old tree and the guqin, then the seabed. At most [MAX].
 */
object TouchTargets {
    const val MAX = 24

    fun build(
        /** Centre and reach of the sculpture, in the world's local metres. */
        subjectReach: Float,
        subjectY: Float,
        isCreature: Boolean,
        schools: List<SchoolInput>,
        items: List<ItemInput>,
        /** True for an underwater world, which has a seabed to touch. */
        hasSeabed: Boolean,
    ): List<TouchTarget> {
        val out = ArrayList<TouchTarget>(MAX)

        val subjectRadius = max(TouchNumbers.MIN_RADIUS, subjectReach * TouchNumbers.SUBJECT_RADIUS_OF_REACH)
        out += TouchTarget(
            kind = if (isCreature) TouchKind.CREATURE else TouchKind.SUBJECT,
            x = 0f, y = subjectY, z = 0f,
            radius = subjectRadius, height = max(subjectRadius, subjectReach),
            shape = TouchShape.SPHERE,
        )

        for (s in schools) {
            if (out.size >= MAX) break
            if (s.xs.isEmpty()) continue
            val cx = s.xs.average().toFloat(); val cz = s.zs.average().toFloat(); val cy = s.ys.average().toFloat()
            val spread = (s.xs.indices).maxOf { hypot(s.xs[it] - cx, s.zs[it] - cz) }
            out += TouchTarget(
                TouchKind.SCHOOL, cx, cy, cz,
                radius = max(TouchNumbers.MIN_RADIUS, spread * TouchNumbers.SCHOOL_RADIUS_OF_SPREAD),
                height = max(TouchNumbers.MIN_RADIUS, spread),
                shape = TouchShape.SPHERE,
                source = s.moverIndex,
            )
        }

        for (it in items) {
            if (out.size >= MAX) break
            val kind = when {
                it.oldTree -> TouchKind.OLD_TREE
                it.guqin -> TouchKind.GUQIN
                else -> continue
            }
            val radius = max(TouchNumbers.MIN_RADIUS, it.reach)
            out += TouchTarget(kind, it.x, it.y, it.z, radius = radius, height = max(radius, it.reach * 2f), shape = TouchShape.CAPSULE)
        }

        if (hasSeabed && out.size < MAX) {
            out += TouchTarget(
                TouchKind.SEABED, 0f, 0f, 0f,
                radius = TouchNumbers.SEABED_HALF, height = TouchNumbers.SEABED_THIN,
                shape = TouchShape.BOX,
            )
        }

        return out
    }
}
