package dev.inkweaver.app.content

import android.util.Log
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.paint.InkWayMesh
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.WorldSceneController
import dev.inkweaver.app.touch.HandRay
import dev.inkweaver.app.touch.InkWay
import dev.inkweaver.app.touch.minus
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Where the line is drawn for a pointer ray, in the world's metres. On a summit the ground ends a few metres ahead, so
 * a ray that passes over the rim, or meets only the fall below it, would draw nothing that is seen: the line then runs
 * along the rim, under where the person points. A ray that does not point down draws nothing.
 */
internal fun lineOnGround(ray: HandRay, land: Land): P3? {
    val hit = InkWay.onGround(ray, land)
    if (!land.summit || (hit != null && land.onTop(hit.x, hit.z))) return hit
    val d = ray.direction
    val flat = hypot(d.x, d.z)
    if (d.y >= 0f || flat <= 0f) return null
    fun at(s: Float) = P3(ray.origin.x + d.x / flat * s, 0f, ray.origin.z + d.z / flat * s)
    fun on(s: Float) = at(s).let { land.onTop(it.x, it.z, InkWay.MARGIN) }
    if (!on(0f)) return null
    var inside = 0f
    while (on(inside + RIM_STEP_M)) inside += RIM_STEP_M
    var outside = inside + RIM_STEP_M
    repeat(8) { val m = (inside + outside) / 2f; if (on(m)) inside = m else outside = m }
    return at(inside).let { P3(it.x, land.height(it.x, it.z), it.z) }
}

private const val RIM_STEP_M = 0.25f

/**
 * The line the brush draws on the ground (IW-259): [InkWay] makes it in the standing world's own metres, [InkWayMesh]
 * shows it under that world and the being is told to take it. All places come in tracked metres (StagePlaces.kt).
 */
internal class GroundLine(private val controller: WorldSceneController) : AutoCloseable {
    /** An unseen slab that a pointer can take hold of; only there while the brush is held. */
    val pad = Entity().apply { setName(PAD); enabled = false }
    private var shape: ShapeResource? = null
    private var surface: PhysicsMaterialResource? = null
    private var ground: WorldSceneController.LineGround? = null
    /** The standing world the line lies on. */
    private var world: Any? = null
    private var way: InkWay? = null
    private var mesh: InkWayMesh? = null
    /** What the last line did, until it is asked for: true when the being set out along it. */
    var took: Boolean? = null
    /** Holds the mesh a little over the ground, among the tips of the grass and not under it. */
    private var lifted: Entity? = null

    /** Lays the pad with its top at height [y] round [x], [z], in the metres of its parent, or takes it away. */
    fun lay(there: Boolean, x: Float, y: Float, z: Float) {
        pad.enabled = there
        if (!there) return
        if (shape == null) {
            val box = ShapeResource.createBox(Vector3(PAD_WIDE_M, PAD_THICK_M, PAD_WIDE_M))
            shape = box
            pad.components[CollisionComponent::class.java] = CollisionComponent(listOf(box), PhysicsMaterialResource(0f, 0f, 0f).also { surface = it })
            pad.components[InteractableComponent::class.java] = InteractableComponent()
        }
        PaintedBatchRenderer.setTransform(pad, pos = Vector3(x, y - PAD_THICK_M, z))
    }

    /** Where the pointer seen from [eyes] along [through] meets the ground, in tracked metres. */
    fun onGround(eyes: P3, through: P3): P3? {
        val at = controller.lineGround() ?: return null
        val from = local(at, eyes) ?: return null
        val to = local(at, through) ?: return null
        val hit = lineOnGround(HandRay(from, to - from), at.land) ?: return null
        val back = at.root.convertPositionTo(Vector3(hit.x, hit.y, hit.z), null) ?: return null
        return P3(back.x, back.y, back.z)
    }

    private fun local(at: WorldSceneController.LineGround, p: P3): P3? =
        at.root.convertPositionFrom(Vector3(p.x, p.y, p.z), null)?.let { P3(it.x, it.y, it.z) }

    fun begin(point: P3, person: P3, seconds: Float) {
        val now = controller.lineGround() ?: return
        if (now.root !== ground?.root) {
            close()
            ground = now
            world = controller.standingKey
            way = InkWay()
            val holder = Entity().apply { setName("InkWayLift") }.also { now.root.addChild(it); lifted = it }
            PaintedBatchRenderer.setTransform(holder, pos = Vector3(0f, LIFT_M, 0f))
            mesh = InkWayMesh(holder, now.land)
        }
        val p = local(now, point) ?: return
        val me = local(now, person) ?: return
        way?.begin(p.x, p.z, seconds, now.things, me.x, me.z)
    }

    fun move(point: P3, seconds: Float) {
        val at = ground ?: return
        val p = local(at, point) ?: return
        way?.move(p.x, p.z, seconds)
    }

    fun end(person: P3) {
        val at = ground ?: return
        val line = way?.end() ?: return
        val me = local(at, person) ?: return
        Log.i(TAG, "ground line ${line.length} m")
        took = controller.follow(line, me.x, me.z)
    }

    /** A tap with the brush: a gentle line from the being to [point], drawn as if by a hand. */
    fun sweep(point: P3, person: P3, seconds: Float) {
        val now = controller.lineGround() ?: return
        val to = local(now, point) ?: return
        val start = now.root.convertPositionTo(Vector3(now.beingX, now.land.height(now.beingX, now.beingZ), now.beingZ), null) ?: return
        val from = local(now, P3(start.x, start.y, start.z)) ?: return
        val dx = to.x - from.x; val dz = to.z - from.z
        val long = hypot(dx, dz)
        begin(P3(start.x, start.y, start.z), person, seconds)
        for (i in 1..SWEEP_STEPS) {
            val k = i.toFloat() / SWEEP_STEPS
            val bow = SWEEP_BOW * sin(k * PI.toFloat())
            way?.move(from.x + dx * k - dz * bow, from.z + dz * k + dx * bow, seconds + k * long / SWEEP_PACE)
        }
        end(person)
    }

    /** Every frame: the line grows, opens its flowers and sinks. */
    fun frame(dt: Float) {
        val at = ground ?: return
        if (controller.standingKey !== world) { close(); return }
        way?.let { mesh?.show(it, dt) }
    }

    /** The stage goes: the pad's own resources with it. */
    fun release() {
        close()
        pad.destroy()
        shape?.close()
        surface?.close()
    }

    override fun close() {
        mesh?.close()
        mesh = null
        lifted?.destroy()
        lifted = null
        way = null
        ground = null
        world = null
    }

    companion object {
        const val PAD = "InkLineGround"
        private const val TAG = "InkweaverFreeInk"
        private const val LIFT_M = 0.11f
        private const val PAD_WIDE_M = 24f
        private const val PAD_THICK_M = 0.02f
        private const val SWEEP_STEPS = 16
        private const val SWEEP_BOW = 0.12f
        private const val SWEEP_PACE = 0.5f
    }
}
