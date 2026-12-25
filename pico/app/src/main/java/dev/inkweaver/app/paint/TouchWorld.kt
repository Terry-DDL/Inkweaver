package dev.inkweaver.app.paint

import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.touch.ItemInput
import dev.inkweaver.app.touch.MoverFish
import dev.inkweaver.app.touch.TouchTarget
import dev.inkweaver.app.touch.TouchTargets

/**
 * Reads the touch targets out of a finished [PaintedWorld] (IW-16A). Kept apart from [SceneBuilder] so a test can build a
 * real sea or land world with [PaintedWorld.of] and check the targets against the actual places of the fish, tree and guqin.
 */
internal object TouchWorld {

    /** The touchable things of [world], in pure data. A school target is matched to its mounted mover by its anchor fish. */
    fun targetsOf(world: PaintedWorld, design: FormDesign?): List<TouchTarget> {
        val fish = world.movers.mapNotNull { m ->
            if (!m.kind.schooling || m.items.isEmpty()) null
            else MoverFish(
                FloatArray(m.items.size) { m.items[it].x },
                FloatArray(m.items.size) { m.items[it].y },
                FloatArray(m.items.size) { m.items[it].z },
                FloatArray(m.items.size) { m.items[it].yaw },
            )
        }
        val items = world.worldItems.mapNotNull { i ->
            val isTree = i.kind == WorldKind.OLD_TREE; val isGuqin = i.kind == WorldKind.GUQIN
            if (isTree || isGuqin) ItemInput(isTree, isGuqin, i.x, i.y + i.reach * 0.5f, i.z, i.reach, i.core) else null
        }
        val frontAngle = if (design != null && design.kind == DesignKind.CREATURE && dev.inkweaver.app.form.BodyFront.hasEyes(design)) {
            dev.inkweaver.app.form.BodyFront.angle(design)
        } else 0f
        val isCreature = design?.kind == DesignKind.CREATURE && dev.inkweaver.app.form.BodyFront.hasEyes(design)
        return TouchTargets.build(
            subjectReach = world.sculptureReach,
            subjectY = sculptureMidY(world),
            creatureFrontX = creatureFrontX(design),
            movers = fish,
            items = items,
            hasSeabed = world.setting == Setting.UNDERWATER,
            // Group a mover's fish into schools exactly as the renderer does, so one target matches one school.
            groupSchool = { mf -> MoverAnimator.schools(InstancePose.fromFieldCopies(packFish(mf))) },
            creatureFrontAngle = frontAngle,
            isCreature = isCreature,
        )
    }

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

    /** Packs one mover's fish into the [x, y, z, yaw, scale] buffer that [MoverAnimator.schools] groups by yaw. */
    private fun packFish(mf: MoverFish): FloatArray {
        val n = mf.xs.size
        val out = FloatArray(n * InstancePose.FIELD_STRIDE)
        for (i in 0 until n) {
            val o = i * InstancePose.FIELD_STRIDE
            out[o] = mf.xs[i]; out[o + 1] = mf.ys[i]; out[o + 2] = mf.zs[i]; out[o + 3] = mf.yaws[i]; out[o + 4] = 1f
        }
        return out
    }
}
