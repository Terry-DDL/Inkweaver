package dev.inkweaver.app.paint

import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.touch.MoverFish
import dev.inkweaver.app.touch.NearCue
import dev.inkweaver.app.touch.NearSign
import dev.inkweaver.app.touch.TouchFace
import dev.inkweaver.app.touch.TouchKind
import dev.inkweaver.app.touch.TouchShape
import dev.inkweaver.app.touch.TouchTarget
import dev.inkweaver.app.touch.TouchTargets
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
        val fish = world.movers.filter { m -> m.kind.schooling && m.items.any { it.nearAnswer != null } }.associateBy { m ->
            MoverFish(
                FloatArray(m.items.size) { m.items[it].x },
                FloatArray(m.items.size) { m.items[it].y },
                FloatArray(m.items.size) { m.items[it].z },
                FloatArray(m.items.size) { m.items[it].yaw },
            )
        }
        val nearFish = fish.values.flatMap { it.items }.filter { it.nearAnswer != null }
        val isCreature = design?.kind == DesignKind.CREATURE && BodyFront.hasEyes(design)
        val frontAngle = if (design != null && (isCreature || BodyFront.drawnFront(design))) BodyFront.angle(design) else 0f
        val subjectsAndSchools = TouchTargets.build(
            subjectReach = world.sculptureReach,
            subjectY = sculptureMidY(world),
            creatureFrontX = creatureFrontX(design),
            movers = fish.keys.toList(),
            items = emptyList(),
            hasSeabed = false,
            // Group a mover's fish into schools exactly as the renderer does, so one target matches one school.
            groupSchool = { mf ->
                val copies = fish.getValue(mf).items
                MoverAnimator.schools(InstancePose.fromWorldItems(copies))
                    .filter { members -> members.all { copies[it].nearAnswer != null } }
            },
            creatureFrontAngle = frontAngle,
            isCreature = isCreature,
        ).map { target ->
            if (target.kind != TouchKind.SCHOOL) target else {
                val anchor = nearFish.first { it.x == target.anchorX && it.z == target.anchorZ }
                target.copy(nearCue = cue(anchor, NearSign.FISH))
            }
        }
        val stationary = world.worldItems.mapNotNull { i ->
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
        val scenery = world.worldItems.any { it.drawnScenery }
        return if (scenery) listOfNotNull(sceneryTarget(world)) + subjectsAndSchools.drop(1) + stationary
        else subjectsAndSchools + stationary
    }

    /** Sample painted surfaces, favouring faces within reach from the summit. */
    private fun sceneryTarget(world: PaintedWorld): TouchTarget? {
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
        }.sortedBy { it.first }.take(24).map { it.second }
        val first = faces.firstOrNull() ?: return null
        return TouchTarget(TouchKind.SUBJECT, first.x, first.y, first.z, first.radius, first.radius * 2f,
            TouchShape.SPHERE, faces = faces)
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
