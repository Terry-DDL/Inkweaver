package dev.inkweaver.app.paint

import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.touch.ItemInput
import dev.inkweaver.app.touch.MoverFish
import dev.inkweaver.app.touch.NearCue
import dev.inkweaver.app.touch.NearSign
import dev.inkweaver.app.touch.TouchFace
import dev.inkweaver.app.touch.TouchKind
import dev.inkweaver.app.touch.TouchShape
import dev.inkweaver.app.touch.TouchTarget
import dev.inkweaver.app.touch.TouchTargets
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Reads the touch targets out of a finished [PaintedWorld] (IW-16A). Kept apart from [SceneBuilder] so a test can build a
 * real sea or land world with [PaintedWorld.of] and check the targets against the actual places of the fish, tree and guqin.
 */
internal object TouchWorld {
    const val FACE_LOW = -0.15f
    const val FACE_AHEAD = 3f

    /** The touchable things of [world], in pure data. A school target is matched to its mounted mover by its anchor fish. */
    fun targetsOf(world: PaintedWorld, design: FormDesign?): List<TouchTarget> {
        val stationary = world.touchItems.mapNotNull { i ->
            if (i.nearAnswer == null || i.kind.schooling) return@mapNotNull null
            val (sign, height) = when (i.kind) {
                WorldKind.GUQIN -> NearSign.STRING to 0.07f
                WorldKind.PLUM -> NearSign.PETAL to 2.4f
                WorldKind.LOTUS -> NearSign.RIPPLE to 0.35f
                WorldKind.GIANT_CLAM -> NearSign.SHELL to 0.28f
                WorldKind.LANTERN -> NearSign.LANTERN to 0.2f
                WorldKind.CRANE -> NearSign.WING to 0f
                else -> return@mapNotNull null
            }
            val kind = when (i.kind) {
                WorldKind.GUQIN -> TouchKind.GUQIN
                WorldKind.GIANT_CLAM -> TouchKind.SEABED
                else -> TouchKind.ITEM
            }
            val r = i.reach.coerceIn(0.18f, 0.6f)
            TouchTarget(kind, i.x, i.y + height * i.scale, i.z, r, r * 2, TouchShape.SPHERE, nearCue = cue(i, sign))
        }
        val fish = world.movers.filter { it.kind.schooling }.sortedBy { m -> m.items.none { it.drawnScenery || it.nearAnswer != null } }
            .associateBy { m ->
                MoverFish(
                    FloatArray(m.items.size) { m.items[it].x },
                    FloatArray(m.items.size) { m.items[it].y },
                    FloatArray(m.items.size) { m.items[it].z },
                    FloatArray(m.items.size) { m.items[it].yaw },
                )
            }
        val nearFish = fish.values.flatMap { it.items }.filter { it.nearAnswer != null }.associateBy { it.x to it.z }
        val hasSeabed = world.setting == Setting.UNDERWATER
        val scenery = sceneryTarget(world)
        val hasSubject = scenery != null || !world.scenerySubject
        val room = TouchTargets.MAX - 1 - stationary.size - nearFish.values.map { it.nearAnswer }.distinct().size -
            (if (hasSeabed) 1 else 0)
        fun drawnTargets(movers: List<PaintedMover>) = movers.flatMap { mover ->
            mover.drawnAnchors.map { index ->
                val item = mover.items[index]
                val radius = item.reach.coerceAtLeast(0.25f)
                TouchTarget(TouchKind.ITEM, item.x, item.y, item.z, radius, radius * 2f, TouchShape.SPHERE,
                    members = intArrayOf(index))
            }
        }.sortedBy { WorldLayout.fromStart(it.x, it.z) }
        val (bubbles, otherMovers) = world.movers.filterNot { it.kind.schooling }.partition { it.kind == WorldKind.BUBBLES }
        val drawnMovers = drawnTargets(otherMovers).take(room)
        val remaining = room - drawnMovers.size
        val items = world.touchItems.mapNotNull { i ->
            val isTree = i.kind == WorldKind.OLD_TREE
            val isGuqin = i.kind == WorldKind.GUQIN && i.nearAnswer == null
            if (isTree || isGuqin) ItemInput(isTree, isGuqin, i.x, i.y + i.reach * 0.5f, i.z, i.reach, i.core) else null
        }.take(remaining)
        var freeTargets = remaining - items.size
        val isCreature = design?.kind == DesignKind.CREATURE && BodyFront.hasEyes(design)
        val frontAngle = if (design != null && (isCreature || BodyFront.drawnFront(design))) BodyFront.angle(design) else 0f
        val targets = TouchTargets.build(
            subjectReach = world.sculptureReach,
            subjectY = sculptureMidY(world),
            creatureFrontX = creatureFrontX(design),
            movers = fish.keys.toList(),
            items = items,
            hasSeabed = hasSeabed,
            // Group a mover's fish exactly as the renderer does, retaining its member indices.
            groupSchool = { mf ->
                val copies = fish.getValue(mf).items
                val groups = MoverAnimator.schools(InstancePose.fromWorldItems(copies))
                val (near, far) = groups.partition { copies[it.first()].nearAnswer != null }
                near + far.sortedBy { school -> school.none { copies[it].drawnScenery } }
                    .take(freeTargets).also { freeTargets -= it.size }
            },
            creatureFrontAngle = frontAngle,
            isCreature = isCreature,
        ).map { target ->
            val anchor = if (target.kind == TouchKind.SCHOOL) nearFish[target.anchorX to target.anchorZ] else null
            if (anchor == null) target else target.copy(nearCue = cue(anchor, NearSign.FISH))
        }
        val subject = scenery ?: targets.first().takeIf { hasSubject }
        return listOfNotNull(subject) + targets.drop(1) + stationary + drawnMovers + columnTargets(bubbles).take(freeTargets)
    }

    /** One standing box round each drawn column, so that a tap anywhere on it answers, wherever its pearls have climbed to. */
    private fun columnTargets(movers: List<PaintedMover>) = movers.flatMap { mover ->
        mover.drawnAnchors.map { anchor ->
            // The anchor is the middle copy of its column.
            val members = IntArray(BubbleColumn.COUNT) { anchor - BubbleColumn.COUNT / 2 + it }
            val pearls = members.map(mover.items::get)
            val x = (pearls.minOf { it.x } + pearls.maxOf { it.x }) / 2
            val z = (pearls.minOf { it.z } + pearls.maxOf { it.z }) / 2
            val pearl = BubbleColumn.PEARL * pearls.maxOf { it.scale }
            val half = pearls.maxOf { maxOf(abs(it.x - x), abs(it.z - z)) } + BubbleColumn.WANDER + pearl
            TouchTarget(TouchKind.ITEM, x, BubbleColumn.HEIGHT / 2, z, half.coerceAtLeast(0.25f),
                BubbleColumn.HEIGHT / 2 + pearl, TouchShape.BOX, members = members)
        }
    }.sortedBy { WorldLayout.fromStart(it.x, it.z) }

    /** Whether the copies that [target] answers for belong to the mover of [kind] that shows [items]. */
    fun answersFor(target: TouchTarget, kind: WorldKind, items: List<WorldItem>): Boolean {
        if (target.kind != TouchKind.ITEM || target.members.isEmpty()) return false
        if (target.members.any { items.getOrNull(it)?.drawnScenery != true }) return false
        if (target.shape == TouchShape.BOX) return kind == WorldKind.BUBBLES
        val item = items[target.members.single()]
        return item.x == target.x && item.y == target.y && item.z == target.z
    }

    /** Sample painted surfaces, favouring faces within reach from the summit. */
    private fun sceneryTarget(world: PaintedWorld): TouchTarget? {
        val items = world.touchItems.filter { it.drawnScenery && !WorldKit.moves(it.kind) }
        if (items.isEmpty()) return null
        val eye = NearOutline.visitor
        val faces = world.itemRanges.flatMap { (item, ranges) ->
            if (!item.drawnScenery) return@flatMap emptyList()
            val nearest = HashMap<Int, Pair<Float, TouchFace>>()
            val radius = (item.core * 0.45f).coerceIn(0.25f, 0.85f)
            for (range in ranges) {
                if (range.batch.texture != PaintTexture.GRAIN || range.batch.transparent) continue
                val positions = range.batch.positions
                for (v in range.from * 3 until range.to * 3 step 3) {
                    val x = positions[v]; val y = positions[v + 1]; val z = positions[v + 2]
                    val ahead = eye[2] - z
                    if (y < FACE_LOW || (ahead < FACE_AHEAD && (!world.land.summit || item.adrift))) continue
                    val dx = x - eye[0]; val dy = y - eye[1]
                    val distanceSquared = dx * dx + ahead * ahead + dy * dy
                    val score = if (world.land.summit) sqrt(distanceSquared) - radius else distanceSquared + 2f * dy * dy
                    val band = kotlin.math.floor(x / (radius * 2f)).toInt()
                    if (score < (nearest[band]?.first ?: Float.POSITIVE_INFINITY)) {
                        nearest[band] = score to TouchFace(x, y, z, radius)
                    }
                }
            }
            nearest.values.sortedBy { it.first }.take(5)
        }.sortedBy { it.first }.take(TouchTargets.MAX).map { it.second }
        val hitAreas = faces.ifEmpty {
            // Mist and other transparent scenery supply no opaque face, so cover their painted centres.
            items.sortedBy { kotlin.math.hypot(it.x - eye[0], it.z - eye[2]) - it.reach }
                .take(TouchTargets.MAX).map { TouchFace(it.x, it.y, it.z, (it.reach * 0.45f).coerceAtLeast(0.25f)) }
        }
        val first = hitAreas.first()
        return TouchTarget(TouchKind.SUBJECT, first.x, first.y, first.z, first.radius, first.radius * 2f,
            TouchShape.SPHERE, faces = hitAreas)
    }

    private fun cue(item: WorldItem, sign: NearSign) = NearCue(item.kind, sign, 4f + 6f * checkNotNull(item.nearAnswer))

    /** The mean height of the sculpture's vertices, the centre of the subject's touch sphere, on land as under water. */
    private fun sculptureMidY(world: PaintedWorld): Float {
        var sum = 0.0; var n = 0
        for (b in world.batches) if (b.layer == PaintLayer.SCULPTURE && b.subject == 0) { var i = 1; while (i < b.positions.size) { sum += b.positions[i]; n++; i += 3 } }
        return if (n == 0) 1.2f else (sum / n).toFloat()
    }

    /** +1 or -1 if the design is a creature with eyes (the world-x side its head is on), else 0 for report-only. */
    private fun creatureFrontX(design: FormDesign?): Float {
        if (design?.kind != DesignKind.CREATURE) return 0f
        val eyes = design.details.filterIsInstance<Eye>()
        if (eyes.isEmpty()) return 0f
        return if (eyes.map { it.center.x }.average() < 0) -1f else 1f
    }

}
