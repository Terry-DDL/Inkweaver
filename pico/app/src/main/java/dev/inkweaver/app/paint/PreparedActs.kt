package dev.inkweaver.app.paint

import dev.inkweaver.app.form.ActRule
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.touch.TouchKind
import dev.inkweaver.app.touch.TouchNumbers
import dev.inkweaver.app.touch.TouchShape
import dev.inkweaver.app.touch.TouchTarget
import kotlin.math.hypot

/** The vertices of one item in the prepared batch [batch]. */
class ItemSpan(val batch: Int, val from: Int, val to: Int)

class ActItem(val item: WorldItem, val spans: List<ItemSpan>)

/** What can act in one world, worked out in the background (IW-43). */
class PreparedActs(
    /** The subject's rules, or null when the drawing has no design or nothing to add. */
    val subject: SubjectActPlan?,
    /** The prepared batches that make the sculpture, in the order of the plan's meshes. */
    val subjectBatches: IntArray,
    val items: List<ActItem>,
    /** Rules that the design wrote for the things it put into the world. */
    val kindRules: Map<WorldKind, List<ActRule>>,
) {
    /** Batches whose places change and so have to stay writable. */
    val moving: Set<Int> = HashSet<Int>().also { out ->
        if (subject != null) for (b in subjectBatches) out += b
        for (i in items) for (s in i.spans) out += s.batch
    }

    companion object {
        /** Items with a collider of their own; the rest is found from a touch on the ground. */
        private const val ITEM_TARGETS = 20
        private const val ITEM_HEIGHT = 0.5f

        internal fun of(world: PaintedWorld, design: FormDesign?, batches: List<PaintedBatch>): PreparedActs {
            val sculpture = batches.indices.filter { batches[it].layer == PaintLayer.SCULPTURE && batches[it].subject == 0 }
            val subject = if (design == null || sculpture.isEmpty()) null else SubjectActPlan.of(
                design,
                sculpture.map { batches[it].positions },
                sculpture.map { batches[it].indices },
                BooleanArray(sculpture.size) { batches[sculpture[it]].texture == PaintTexture.SOLID },
            )
            val index = java.util.IdentityHashMap<PaintedBatch, Int>()
            for ((i, b) in batches.withIndex()) index[b] = i
            val items = world.itemRanges.mapNotNull { (item, ranges) ->
                if (item.drawnScenery) return@mapNotNull null
                ActItem(item, ranges.mapNotNull { r -> index[r.batch]?.let { ItemSpan(it, r.from, r.to) } })
            }.filter { it.spans.isNotEmpty() }
            val kindRules = HashMap<WorldKind, List<ActRule>>()
            design?.world?.let { w ->
                for (s in w.scatter) if (s.rules.isNotEmpty()) kindRules[s.kind] = s.rules
                for (p in w.place) if (p.rules.isNotEmpty()) kindRules[p.kind] = p.rules
            }
            return PreparedActs(subject, sculpture.toIntArray(), items, kindRules)
        }

        /** Farther from the person than this nothing of the ground answers a touch (IW-240). */
        private const val TOUCH_REACH_M = 6f

        /** Colliders for the tallest near items and, on dry ground or water, one for the ground itself. */
        internal fun targets(acts: PreparedActs, setting: Setting?): List<TouchTarget> {
            val out = acts.items.asSequence().map { it.item }
                .filter { it.kind.height * it.scale >= ITEM_HEIGHT && !it.kind.airborne && hypot(it.x, it.z - TheMaking.PERSON_Z) <= TOUCH_REACH_M }
                .sortedBy { hypot(it.x, it.z) }
                .take(ITEM_TARGETS)
                .map {
                    val radius = maxOf(TouchNumbers.MIN_RADIUS, it.core * 0.8f)
                    val height = maxOf(radius * 2f, it.kind.height * it.scale)
                    TouchTarget(TouchKind.ITEM, it.x, it.y + height * 0.5f, it.z, radius, height, TouchShape.CAPSULE)
                }.toMutableList()
            if (setting != Setting.UNDERWATER) {
                out += TouchTarget(
                    TouchKind.GROUND, 0f, 0f, TheMaking.PERSON_Z,
                    radius = minOf(TouchNumbers.SEABED_HALF, TOUCH_REACH_M), height = TouchNumbers.SEABED_THIN, shape = TouchShape.BOX,
                )
            }
            return out
        }
    }
}
