package dev.inkweaver.app.paint

import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Transform
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.ActKind
import dev.inkweaver.app.form.ActParser
import dev.inkweaver.app.form.ActRule
import dev.inkweaver.app.form.ActWhen
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.touch.ActPlayer
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Shows the rules of one standing world (IW-43): it rewrites the places of the vertices that move, turns copies of plants,
 * and fades the lit shells and lamps. Draw calls and triangles of the standing picture do not change.
 */
internal class ActStage(
    private val group: BatchGroup,
    private val swellRoot: Entity,
    private val drawOrderGroup: DrawOrderGroup,
    private val environment: SharedEnvironment,
    private val prepared: PreparedActs,
    private val batches: List<PreparedBatchModels>,
    private val fields: List<PreparedFieldModels>,
    private val lifeFx: LifeFxLayer,
    /** The sculpture's own walking pose per batch, where it has one. */
    private val rigPose: Map<Int, FloatArray>,
    private val playStep: (LifeStep) -> Unit,
    private val subjectPlace: () -> FloatArray,
    private val onFxSound: (LifeAction) -> Unit,
) {
    private class Shell(val of: ActShell, val mesh: MeshResource, val material: UnlitMaterial, val entity: Entity) {
        val points = FloatArray(of.positions.size)
    }

    private class Lamp(val entity: Entity, val material: UnlitMaterial, var owner: Any? = null)

    /** One item or one plant copy of the scenery that has been touched. */
    private inner class Actor(val item: ActItem?, val field: Int, val copy: Int, box: ActBox, asked: List<ActRule>) {
        val x: Float; val y: Float; val z: Float
        init {
            val pose = if (item == null) fields[field].poses[copy] else null
            x = item?.item?.x ?: pose!!.x
            y = item?.item?.y ?: pose!!.y
            z = item?.item?.z ?: pose!!.z
        }
        private val centreY = if (item == null) y + box.cy else box.cy
        private val radius = box.radius.coerceIn(0.2f, 2.5f)
        val rules: List<ActRule> = usable(asked, box)
        val motions = rules.map { ActMotion(it, box, x, y, z) }
        val player = ActPlayer(rules) { fire(it, x, centreY, z, radius) }
        var shown = false
        val lampY = centreY
        val lampSize = (radius * 1.6f).coerceIn(0.6f, 3f)

        /** Body words become the closest movement of the item; rules that leave a touch unanswered get the shape's answer. */
        private fun usable(asked: List<ActRule>, box: ActBox): List<ActRule> {
            val own = asked.mapNotNull { r ->
                if (r.kind != ActKind.STEP) r else {
                    val word = r.step ?: return@mapNotNull null
                    val kind = ActParser.onPart(word)
                    if (kind != null) r.copy(kind = kind, amount = ActParser.range(kind).third, step = null)
                    else r.takeIf { word in WORLD_WORDS }
                }
            }
            return if (own.any { it.on == ActWhen.TOUCH }) own else own + ShapeActs.forBox(box)
        }
    }

    private val shells = ArrayList<Shell>()
    private val lamps = ArrayList<Lamp>()
    private val lampMeshes = HashMap<Int, MeshResource>()
    private val meshes = HashMap<Int, Pair<MeshResource, MeshResource>>()
    private val work = HashMap<Int, FloatArray>()
    private val dirty = HashSet<Int>()
    private val actors = LinkedHashMap<Any, Actor>()
    private var subjectShown = false

    private val plan = prepared.subject
    private val player = plan?.let { p -> ActPlayer(p.rules) { rule -> fireSubject(rule) } }

    /** True while the subject or the scenery differs from rest. */
    val busy: Boolean get() = player?.busy == true || actors.values.any { it.player.busy }

    fun enqueue(queue: ArrayDeque<UploadTask>) {
        val p = plan ?: return
        for ((n, s) in p.shells.withIndex()) queue += UploadTask("act_shell_$n") {
            val rule = p.rules[s.rule]
            val rgb = if (rule.kind == ActKind.COLOR) rule.color else LIGHT_RGB
            val mesh = upload(s.positions, FloatArray(s.positions.size / 3 * 2), s.indices, rgb, PaintTexture.SOLID, "inkweaver_act_shell_$n")
            val material = material(PaintTexture.SOLID)
            shells += Shell(s, mesh, material, entity("ActShell_$n", mesh, material, swellRoot))
        }
    }

    /** Takes the mounted meshes of the batches that move. Call once everything is mounted. */
    fun bind() {
        for (i in prepared.moving) {
            val entity = group.batches.firstOrNull { it.inkEntity.getName() == "b_${i}_Ink" } ?: continue
            val ink = entity.inkEntity.components[ModelComponent::class.java]?.mesh ?: continue
            val color = entity.colorEntity.components[ModelComponent::class.java]?.mesh ?: continue
            meshes[i] = ink to color
        }
    }

    /** A touch on the subject at a point of the sculpture's own space. */
    fun touchSubject(x: Float, y: Float, z: Float, stepsAnswer: Boolean) {
        val p = plan ?: return
        // Where the walking steps already answer, a part answers only when it is touched itself.
        player?.touch(p.parts.nearest(x, y, z), mustAnswer = !stepsAnswer)
    }

    /** A touch out in the world: the nearest standing item or plant copy answers. */
    fun touchScenery(x: Float, z: Float) {
        var item: ActItem? = null
        var best = REACH
        for (i in prepared.items) {
            val d = maxOf(0f, hypot(i.item.x - x, i.item.z - z) - i.item.core)
            if (d < best) { best = d; item = i }
        }
        var field = -1
        var copy = -1
        for ((f, models) in fields.withIndex()) for ((c, pose) in models.poses.withIndex()) {
            val d = hypot(pose.x - x, pose.z - z)
            // A plant that is under the finger wins over an item that only reaches there.
            if (d < best || (d < PLANT_WINS && best == 0f && copy < 0)) { best = d; field = f; copy = c }
        }
        val key: Any = if (copy >= 0) "$field/$copy" else item ?: return
        val actor = actors.remove(key) ?: (if (copy >= 0) plantActor(field, copy) else itemActor(item!!)) ?: return
        actors[key] = actor
        while (actors.size > MAX_ACTORS) {
            val oldest = actors.keys.first()
            actors.remove(oldest)?.let { rest(oldest, it) }
        }
        actor.player.touch("")
    }

    fun near(isNear: Boolean) {
        player?.near(isNear)
    }

    /** [rigChanged] is true when the walking pose of the sculpture was rewritten in this frame. */
    fun advance(dt: Float, rigChanged: Boolean) {
        player?.advance(dt)
        drawSubject(rigChanged)
        for ((key, actor) in actors) {
            actor.player.advance(dt)
            drawActor(key, actor)
        }
        flush()
    }

    /** Puts everything back as it stood. */
    fun reset(rigChanged: Boolean = false) {
        player?.reset()
        drawSubject(rigChanged)
        for ((key, actor) in actors) rest(key, actor)
        actors.clear()
        flush()
    }

    private fun drawSubject(rigChanged: Boolean) {
        val visible = player?.visible == true
        val changed = visible || subjectShown
        subjectShown = visible
        if (!changed && !rigChanged) return
        for ((n, i) in prepared.subjectBatches.withIndex()) {
            if (i !in meshes) continue
            val source = rigPose[i] ?: batches[i].batch.positions
            if (!visible) { write(i, source); continue }
            val out = work.getOrPut(i) { FloatArray(source.size) }
            source.copyInto(out)
            plan!!.deform(n, out, player!!::value)
            write(i, out)
        }
        for (shell in shells) {
            val rule = plan!!.rules[shell.of.rule]
            val strength = player!!.value(shell.of.rule) * rule.amount
            shell.entity.components[ModelComponent::class.java]?.isVisible = strength > 0.01f
            shell.material.setOpacity(strength.coerceIn(0f, 1f) * if (rule.kind == ActKind.COLOR) 0.85f else 0.6f)
            if (strength <= 0.01f) continue
            val batch = prepared.subjectBatches[shell.of.mesh]
            val base = batches[batch].batch.positions
            val pose = rigPose[batch] ?: base
            for (p in shell.points.indices) {
                val from = shell.of.source[p / 3] * 3 + p % 3
                shell.points[p] = shell.of.positions[p] + pose[from] - base[from]
            }
            plan.deform(shell.of.mesh, shell.points, player::value, shell.of.source)
            shell.mesh.updateRawMeshVertexBuffer(0) { buf -> buf.asFloatBuffer().put(shell.points); true }
        }
    }

    private fun drawActor(key: Any, actor: Actor) {
        val visible = actor.player.visible
        if (!visible && !actor.shown) return
        actor.shown = visible
        val item = actor.item
        if (item != null) {
            for (span in item.spans) {
                val base = batches[span.batch].batch.positions
                val out = work.getOrPut(span.batch) { base.copyOf() }
                base.copyInto(out, span.from * 3, span.from * 3, span.to * 3)
                for ((n, m) in actor.motions.withIndex()) {
                    val v = actor.player.value(n)
                    if (v != 0f) for (p in span.from until span.to) m.apply(out, p * 3, v, 1f)
                }
                dirty += span.batch
            }
        } else {
            drawPlant(actor)
        }
        var light = 0f
        var color = LIGHT_RGB
        for ((n, r) in actor.rules.withIndex()) {
            if (r.kind != ActKind.LIGHT && r.kind != ActKind.COLOR) continue
            val s = actor.player.value(n) * r.amount
            if (s > light) { light = s; if (r.kind == ActKind.COLOR) color = r.color }
        }
        lamp(key, actor, light, color)
    }

    /** A plant copy moves as a whole: it tips, hops or swells about its foot. */
    private fun drawPlant(actor: Actor) {
        val models = fields[actor.field]
        val pose = models.poses[actor.copy]
        var lean = 0f
        var up = 0f
        var grow = 1f
        var turn = 0f
        for ((n, r) in actor.rules.withIndex()) {
            val v = actor.player.value(n)
            if (v == 0f) continue
            when (r.kind) {
                ActKind.BEND -> lean += r.amount * v
                ActKind.SHAKE -> lean += r.amount * v * sin(v * PI.toFloat() * 5f)
                ActKind.TURN -> turn += r.amount * v
                ActKind.SLIDE -> up += r.amount * v
                ActKind.SWELL -> grow += r.amount * v
                else -> Unit
            }
        }
        val instances = group.instancedBatches.firstOrNull { it.label == "fld_${actor.field}" } ?: return
        instances.instances.update(
            actor.copy.toString(),
            Transform(
                Vector3(pose.x, pose.y + maxOf(0f, up), pose.z),
                EulerAngles(0f, pose.yawRad * 180f / PI.toFloat() + turn, lean),
                Vector3(pose.scale * grow, pose.scale * grow, pose.scale * grow),
            ),
        )
    }

    private fun rest(key: Any, actor: Actor) {
        actor.player.reset()
        drawActor(key, actor)
    }

    private fun lamp(key: Any, actor: Actor, strength: Float, rgb: Int) {
        var lamp = lamps.firstOrNull { it.owner == key }
        if (strength <= 0.01f) { lamp?.let { douse(it) }; return }
        if (lamp == null) {
            lamp = lamps.firstOrNull { it.owner == null }
            if (lamp == null) {
                if (lamps.size >= MAX_LAMPS) return
                val material = material(PaintTexture.MIST)
                lamp = Lamp(entity("ActLamp_${lamps.size}", lampMesh(rgb), material, group.rootEntity), material)
                lamps += lamp
            }
            lamp.owner = key
            lamp.entity.components[ModelComponent::class.java]?.mesh = lampMesh(rgb)
        }
        lamp.material.setOpacity(strength.coerceIn(0f, 1f) * 0.7f)
        lamp.entity.components[ModelComponent::class.java]?.isVisible = true
        // Turned to the middle, where the person stands.
        val yaw = kotlin.math.atan2(-actor.x, -actor.z) * 180f / PI.toFloat()
        val d = hypot(actor.x, actor.z).coerceAtLeast(1e-3f)
        PaintedBatchRenderer.setTransform(
            lamp.entity,
            pos = Vector3(actor.x - actor.x / d * 0.6f, actor.lampY, actor.z - actor.z / d * 0.6f),
            eulerDeg = EulerAngles(0f, yaw, 0f),
            scale = Vector3(actor.lampSize, actor.lampSize, 1f),
        )
    }

    private fun douse(lamp: Lamp) {
        lamp.owner = null
        lamp.material.setOpacity(0f)
        lamp.entity.components[ModelComponent::class.java]?.isVisible = false
    }

    private fun lampMesh(rgb: Int) = lampMeshes.getOrPut(rgb) {
        upload(
            floatArrayOf(-0.5f, -0.5f, 0f, 0.5f, -0.5f, 0f, 0.5f, 0.5f, 0f, -0.5f, 0.5f, 0f),
            floatArrayOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f), intArrayOf(0, 1, 2, 0, 2, 3), rgb, PaintTexture.MIST,
            "inkweaver_act_lamp_$rgb",
        )
    }

    private fun upload(positions: FloatArray, uvs: FloatArray, indices: IntArray, rgb: Int, texture: PaintTexture, name: String): MeshResource {
        val linear = Painter.rgb(rgb).let { c -> FloatArray(3) { Painter.linear(c[it]) } }
        val colors = FloatArray(positions.size / 3 * 4) { if (it % 4 == 3) 1f else linear[it % 4] }
        val batch = PaintedBatch(texture, PaintLayer.SCULPTURE, positions, uvs, colors, colors, indices, transparent = true)
        val prep = PaintedBatchRenderer.prepareModels(batch, EnvironmentOrder.LIGHT_SHAFTS - 2)
        return PaintedBatchRenderer.uploadBatchRawMesh(
            PreparedBatchModels(prep.batch, prep.bounds, prep.order, isDynamic = true), isInk = false, name = name,
        ).also { group.meshes += it }
    }

    private fun material(texture: PaintTexture): UnlitMaterial {
        val image = if (texture == PaintTexture.MIST) environment.resolveTexture(texture, false, null) else null
        val sampler = if (image != null) environment.resolveSampler(texture) else null
        return PaintedBatchRenderer.makeMaterial(
            image, sampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f,
        ).also { group.materials += it }
    }

    private fun entity(name: String, mesh: MeshResource, material: UnlitMaterial, parent: Entity): Entity =
        ModelEntity(mesh, material).apply {
            setName(name)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, EnvironmentOrder.LIGHT_SHAFTS - 2)
            components[ModelComponent::class.java]?.isVisible = false
            parent.addChild(this)
            group.entities += this
        }

    private fun write(batch: Int, points: FloatArray) {
        val (ink, color) = meshes[batch] ?: return
        ink.updateRawMeshVertexBuffer(0) { buf -> buf.asFloatBuffer().put(points); true }
        color.updateRawMeshVertexBuffer(0) { buf -> buf.asFloatBuffer().put(points); true }
    }

    /** Each batch with a moved item is written once a frame, however many of its items move. */
    private fun flush() {
        for (i in dirty) work[i]?.let { write(i, it) }
        dirty.clear()
    }

    private fun itemActor(item: ActItem): Actor? {
        val boxes = item.spans.mapNotNull { ActBox.of(batches[it.batch].batch.positions, it.from, it.to) }
        if (boxes.isEmpty()) return null
        val box = ActBox(
            boxes.minOf { it.minX }, boxes.minOf { it.minY }, boxes.minOf { it.minZ },
            boxes.maxOf { it.maxX }, boxes.maxOf { it.maxY }, boxes.maxOf { it.maxZ },
        )
        return Actor(item, -1, -1, box, prepared.kindRules[item.item.kind].orEmpty())
    }

    private fun plantActor(field: Int, copy: Int): Actor? {
        val s = fields[field].poses[copy].scale
        val box = ActBox.of(fields[field].models.batch.positions) ?: return null
        return Actor(null, field, copy, ActBox(box.minX * s, box.minY * s, box.minZ * s, box.maxX * s, box.maxY * s, box.maxZ * s), emptyList())
    }

    private fun fireSubject(rule: ActRule) {
        val p = plan ?: return
        val i = p.rules.indexOfFirst { it === rule }
        if (i < 0) return
        val step = rule.step
        if (rule.kind == ActKind.STEP && step != null && step !in WORLD_WORDS) {
            playStep(LifeStep(step, far = if (step in FAR_WORDS) 2f else 0f, speed = rule.speed, strength = 0.7f, secs = maxOf(0.6f, rule.secs)))
            return
        }
        val c = p.centre(i)
        val at = subjectPlace()
        fire(rule, at[0] + c[0], at[1] + c[1], at[2] + c[2], p.size(i))
    }

    private fun fire(rule: ActRule, x: Float, y: Float, z: Float, radius: Float) {
        val (action, falls) = when (rule.kind) {
            ActKind.DROPS -> LifeAction.BUBBLES to true
            ActKind.DUST -> LifeAction.MIST to true
            ActKind.STEP -> (rule.step?.takeIf { it in WORLD_WORDS } ?: return) to false
            else -> return
        }
        val now = clock
        if (lifeFx.triggerAt(action, x, y, z, radius, now, falls)) onFxSound(action)
    }

    /** The world clock of the current frame, set by the owner before [advance] and the touches. */
    var clock = 0f

    private companion object {
        const val LIGHT_RGB = 0xffd27a
        const val MAX_ACTORS = 6
        const val MAX_LAMPS = 3
        /** A touch farther than this from everything finds nothing. */
        const val REACH = 2f
        const val PLANT_WINS = 0.25f

        val WORLD_WORDS = setOf(
            LifeAction.GLOW, LifeAction.PETALS, LifeAction.INK_RIPPLE, LifeAction.WATER_RING,
            LifeAction.MIST, LifeAction.BUBBLES, LifeAction.SPARKS,
        )
        val FAR_WORDS = setOf(LifeAction.COME, LifeAction.PASS_BY, LifeAction.LEAVE, LifeAction.CIRCLE)
    }
}
