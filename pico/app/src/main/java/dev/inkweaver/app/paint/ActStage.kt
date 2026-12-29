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
import dev.inkweaver.app.touch.GlowFront
import dev.inkweaver.app.touch.LifeWorldFx
import dev.inkweaver.app.touch.Proximity
import dev.inkweaver.app.touch.ProximityState
import dev.inkweaver.app.touch.SceneryWake
import dev.inkweaver.app.touch.placeGlowFront
import kotlin.math.PI
import kotlin.math.cos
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
    private val subjectLightRgb: Int = LIGHT_RGB,
    private val translucentSubject: Boolean = false,
    private val fixedSubjectFacing: Boolean = false,
) {
    private class Shell(val of: ActShell, val mesh: MeshResource, val material: UnlitMaterial, val entity: Entity) {
        val points = FloatArray(of.positions.size)
        val uploaded = UploadedVertices(of.positions)
    }

    private class SubjectGlow(val rule: Int, val entity: Entity, val material: UnlitMaterial)

    private val glowFront = GlowFront()

    /** A mesh of its own: a leaf that turns, a dark inside, light on the ground, a pane, the mouth under a lid. */
    private class Extra(val rule: Int, val mesh: MeshResource, val material: UnlitMaterial, val entity: Entity, val of: FlatMesh) {
        val points = of.positions.copyOf()
        /** What was last applied to it: a doorway that stays as it is costs no upload. */
        val applied = LastApplied()
    }

    private val leaves = ArrayList<Extra>()
    private val insides = ArrayList<Extra>()
    private val lights = ArrayList<Extra>()
    private val rims = ArrayList<Extra>()

    /** Turned (radians) so that a spout is towards the person while they are near; added to the subject's own yaw. */
    var turn = 0f
        private set

    private class Lamp(val entity: Entity, val material: UnlitMaterial, var rgb: Int, var owner: Any? = null)

    /** One item or one plant copy of the scenery that has been touched or entered proximity. */
    private inner class Actor(val item: ActItem?, val field: Int, val copy: Int, val box: ActBox, asked: List<ActRule>) {
        val x: Float; val y: Float; val z: Float
        init {
            val pose = if (item == null) fields[field].poses[copy] else null
            x = item?.item?.x ?: pose!!.x
            y = item?.item?.y ?: pose!!.y
            z = item?.item?.z ?: pose!!.z
        }
        private val centreY = if (item == null) y + box.cy else box.cy
        private val radius = box.radius.coerceIn(0.2f, 2.5f)
        val height = box.size(1).coerceAtLeast(0.2f)
        val rules: List<ActRule> = usable(asked, box)
        val motions = rules.map { ActMotion(it, box, x, y, z) }
        val player = ActPlayer(rules) { fire(it, x, centreY, z, radius) }
        private val lightRule = rules.firstOrNull { it.kind == ActKind.LIGHT || it.kind == ActKind.COLOR }
        private val shedRule = rules.firstOrNull {
            it.kind == ActKind.DROPS || it.kind == ActKind.DUST || (it.kind == ActKind.STEP && it.step in WORLD_WORDS)
        }
        val wake = SceneryWake(
            x = x, y = centreY, z = z, radius = radius,
            slender = box.slender || box.size(1) > 1.8f * maxOf(box.size(0), box.size(2)),
            heavy = box.radius > 0.9f && !box.slender && box.size(1) <= 1.8f * maxOf(box.size(0), box.size(2)),
            lightCapable = lightRule != null,
            shedCapable = shedRule != null,
            maxBendDeg = if (item == null) 26f else 18f,
        )
        val lightRgb = lightRule?.color ?: LIGHT_RGB
        val lightAmount = lightRule?.amount ?: 0f
        var shown = false
        val lampSize = (radius * 1.6f).coerceIn(0.6f, 3f)

        fun triggerShed() {
            shedRule?.let { fire(it, x, centreY, z, radius) }
        }

        /** Body words become the closest movement of the item; rules that leave a touch unanswered get the shape's answer. */
        private fun usable(asked: List<ActRule>, box: ActBox): List<ActRule> {
            val own = ofItem(asked)
            return if (own.any { it.on == ActWhen.TOUCH }) own else own + ShapeActs.forBox(box)
        }
    }

    private fun ofItem(asked: List<ActRule>): List<ActRule> = asked.mapNotNull { r ->
        if (r.kind != ActKind.STEP) r else {
            val word = r.step ?: return@mapNotNull null
            val kind = ActParser.onPart(word)
            if (kind != null) r.copy(kind = kind, amount = ActParser.range(kind).third, step = null)
            else r.takeIf { word in WORLD_WORDS }
        }
    }

    private val shells = ArrayList<Shell>()
    private val subjectGlows = ArrayList<SubjectGlow>()
    private val lamps = ArrayList<Lamp>()
    private val lampMeshes = HashMap<Int, MeshResource>()
    private val meshes = HashMap<Int, Pair<MeshResource, MeshResource>>()
    private val work = HashMap<Int, FloatArray>()
    private val dirty = HashSet<Int>()
    private val actors = LinkedHashMap<Any, Actor>()
    private val retiring = LinkedHashMap<Any, Actor>()
    private val subjectProx = ProximityState()
    private val candidates = ArrayList<Triple<Float, Any, () -> Actor?>>(64)
    private var scanTimer = 0f
    private var subjectShown = false

    private val plan = prepared.subject
    private val player = plan?.let { p -> ActPlayer(p.rules) { rule -> fireSubject(rule) } }
    private val subjectGlowBounds = if (plan?.rules?.any { it.kind == ActKind.LIGHT } == true) {
        ActBox.around(prepared.subjectBatches.asIterable().mapNotNull { ActBox.of(batches[it].batch.positions) })
    } else null

    /** True while the subject or the scenery differs from rest. */
    val busy: Boolean get() = player?.busy == true || actors.values.any { it.player.busy || it.wake.visible } || retiring.values.any { it.player.busy || it.wake.visible }

    fun enqueue(queue: ArrayDeque<UploadTask>) {
        val p = plan ?: return
        for ((n, s) in p.shells.withIndex()) queue += UploadTask("act_shell_$n") {
            val rule = p.rules[s.rule]
            val rgb = if (rule.kind == ActKind.COLOR || rule.color != LIGHT_RGB) rule.color else subjectLightRgb
            val mesh = upload(s.positions, FloatArray(s.positions.size / 3 * 2), s.indices, rgb, PaintTexture.SOLID, "inkweaver_act_shell_$n")
            val material = material(PaintTexture.SOLID, MaterialCullingMode.NONE)
            shells += Shell(s, mesh, material, entity("ActShell_$n", mesh, material, swellRoot))
        }
        for ((n, d) in p.doorways.withIndex()) queue += UploadTask("act_door_$n") {
            insides += extra("ActInside_$n", d.rule, d.inside, solid = true)
            // A closed leaf is seen from the start: the drawing has its door before anything moves.
            leaves += extra("ActLeaf_$n", d.rule, d.leaf, solid = true).also { show(it, true) }
            d.spill?.let { lights += extra("ActSpill_$n", d.rule, it, solid = false) }
        }
        for ((n, pane) in p.panes.withIndex()) queue += UploadTask("act_pane_$n") {
            lights += extra("ActPane_$n", pane.rule, pane.mesh, solid = false)
        }
        for ((n, g) in p.lidGaps.withIndex()) queue += UploadTask("act_gap_$n") {
            insides += extra("ActMouth_$n", g.rule, g.mouth, solid = true)
            rims += extra("ActRim_$n", g.rule, g.rim, solid = true)
        }
        var glowCount = 0
        for ((i, rule) in p.rules.withIndex()) {
            if (rule.kind != ActKind.LIGHT || glowCount >= SubjectActPlan.MAX_SHELLS) continue
            val idx = glowCount++
            queue += UploadTask("act_glow_$idx") {
                val rgb = if (rule.color != LIGHT_RGB) rule.color else subjectLightRgb
                val mat = material(PaintTexture.MIST)
                subjectGlows += SubjectGlow(i, entity("ActSubjectGlow_$idx", lampMesh(rgb), mat, swellRoot), mat)
            }
        }
    }

    /** Takes the mounted meshes of the batches that move. Call once everything is mounted. */
    fun bind() {
        for (i in prepared.moving) {
            val entity = group.batches.firstOrNull { it.inkEntity.getName() == "b_${i}_Ink" } ?: continue
            val ink = entity.inkEntity.components[ModelComponent::class.java]?.mesh ?: continue
            val color = entity.colorEntity.components[ModelComponent::class.java]?.mesh ?: continue
            meshes[i] = ink to color
            if (i in prepared.subjectBatches) uploaded[i] = UploadedVertices(batches[i].batch.positions)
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

    /** The rule of the subject's plan that was made from [rule]; a plan renumbers only what a rule comes after. */
    private fun planned(rule: ActRule) = plan?.rules?.indexOfFirst { it.copy(after = rule.after) == rule } ?: -1

    /** Whether choosing [rule] of the subject would show anything. */
    fun canChoose(rule: ActRule) = rule.kind == ActKind.STEP && rule.step != null || planned(rule) >= 0

    /** Plays one rule of the subject; a step of the body is left to the caller. */
    fun chooseSubject(rule: ActRule) {
        if (rule.kind == ActKind.STEP && rule.step !in WORLD_WORDS) return
        planned(rule).takeIf { it >= 0 }?.let { player?.choose(it) }
    }

    fun subjectPlaying(rule: ActRule) = planned(rule).let { it >= 0 && player?.playing(it) == true }

    fun sceneryPlaying(item: ActItem, rule: ActRule) =
        actors[item]?.let { a -> a.rules.indexOf(rule).let { it >= 0 && a.player.playing(it) } } == true

    /** The scenery that has rules of its own, each with those rules and its box in the world's metres. */
    fun sceneryThings(): List<Triple<ActItem, List<ActRule>, ActBox>> = prepared.items.mapNotNull { item ->
        val own = ofItem(prepared.kindRules[item.item.kind].orEmpty())
        if (own.isEmpty()) return@mapNotNull null
        Triple(item, own, boxOf(item) ?: return@mapNotNull null)
    }

    fun chooseScenery(item: ActItem, rule: ActRule) {
        val actor = actorFor(item) ?: return
        actor.rules.indexOf(rule).takeIf { it >= 0 }?.let(actor.player::choose)
    }

    private fun actorFor(item: ActItem): Actor? {
        val actor = actors.remove(item) ?: retiring.remove(item) ?: itemActor(item) ?: return null
        actors[item] = actor
        while (actors.size > MAX_ACTORS) {
            val oldest = actors.keys.first()
            actors.remove(oldest)?.let { rest(oldest, it) }
        }
        return actor
    }

    /** Left alone, the subject now and then does one thing of its own (IW-95). */
    fun pastime() {
        player?.pastime()
    }

    fun near(isNear: Boolean) {
        player?.near(isNear)
    }

    /** Updates the subject's proximity zones and nearest-part triggers from [head] (in the sculpture's own metres). */
    /**
     * [localHead] is in the sculpture's own metres, which are [scale] metres in the room each: near and far are the
     * person's, so a small being that walked out of a big drawing is not "far" from someone standing over it.
     */
    fun updateSubjectProximity(dt: Float, localHead: FloatArray?, subjectRadius: Float, scale: Float = 1f, localHands: List<FloatArray> = emptyList()) {
        val p = plan ?: return
        subjectProx.radius = (subjectRadius * scale).coerceAtLeast(0.25f)
        subjectProx.y = (subjectRadius * scale * 0.5f).coerceIn(0.4f, 1.8f)
        subjectProx.update(dt, localHead?.let { inRoom(it, scale) }, localHands.map { inRoom(it, scale) })
        val tag = if (localHead != null && subjectProx.zone.ordinal >= dev.inkweaver.app.touch.ProximityZone.NEAR.ordinal) {
            p.parts.nearest(localHead[0], localHead[1], localHead[2])
        } else ""
        player?.proximity(tag, subjectProx.zone, subjectProx.rushing)
    }

    private fun inRoom(p: FloatArray, scale: Float) = floatArrayOf(p[0] * scale, p[1] * scale, p[2] * scale)

    /**
     * [rigChanged] is true when the walking pose of the sculpture was rewritten in this frame.
     * When [head] (world-local metres) is given, the nearest [MAX_ACTORS] scenery items and plants react continuously.
     * [glowHead] also uses world-local metres and lets further subjects face the viewer with their halos.
     */
    fun advance(
        dt: Float,
        rigChanged: Boolean,
        head: FloatArray? = null,
        hands: List<FloatArray> = emptyList(),
        glowHead: FloatArray? = head,
    ) {
        if (head != null && dt > 0f) {
            scanTimer -= dt
            if (scanTimer <= 0f) {
                scanTimer = SCAN_INTERVAL
                refreshNearActors(head)
            }
        }
        player?.advance(dt)
        heed(dt, head)
        drawSubject(rigChanged, glowHead)
        val toDrop = ArrayList<Any>()
        for ((key, actor) in actors) {
            if (actor.wake.advance(dt, head, hands)) actor.triggerShed()
            actor.player.proximity("", actor.wake.prox.zone, actor.wake.prox.rushing)
            actor.player.advance(dt)
            drawActor(key, actor, head)
            if (!actor.player.busy && !actor.wake.visible && actor.wake.prox.zone == dev.inkweaver.app.touch.ProximityZone.FAR) {
                toDrop += key
            }
        }
        for (key in toDrop) actors.remove(key)
        val retDrop = ArrayList<Any>()
        for ((key, actor) in retiring) {
            actor.wake.advance(dt, head = null)
            actor.player.advance(dt)
            drawActor(key, actor, head)
            if (!actor.player.busy && !actor.wake.visible) retDrop += key
        }
        for (key in retDrop) { retiring.remove(key)?.let { rest(key, it) } }
        flush()
    }

    private fun refreshNearActors(head: FloatArray) {
        val hx = head[0]; val hz = head[2]
        candidates.clear()
        val scanR = 6.5f
        val scanR2 = scanR * scanR
        for (item in prepared.items) {
            val dx = item.item.x - hx; val dz = item.item.z - hz
            val d2 = dx * dx + dz * dz
            if (d2 <= scanR2) candidates += Triple(d2, item) { itemActor(item) }
        }
        for ((f, models) in fields.withIndex()) {
            for ((c, pose) in models.poses.withIndex()) {
                val dx = pose.x - hx; val dz = pose.z - hz
                val d2 = dx * dx + dz * dz
                if (d2 <= scanR2) {
                    val key = "$f/$c"
                    candidates += Triple(d2, key) { plantActor(f, c) }
                }
            }
        }
        if (candidates.isEmpty()) return
        val factoryByKey = HashMap<Any, () -> Actor?>(candidates.size)
        val candPairs = candidates.map { (d2, key, fac) ->
            factoryByKey[key] = fac
            d2 to key
        }
        val activeDist = actors.mapValues { (_, a) ->
            val dx = a.x - hx; val dz = a.z - hz
            dx * dx + dz * dz
        }
        val (evict, add) = Proximity.reconcileNearest(activeDist, candPairs, MAX_ACTORS)
        for (key in evict) {
            actors.remove(key)?.let { retiring[key] = it }
        }
        for (key in add) {
            val reused = retiring.remove(key)
            val actor = reused ?: factoryByKey[key]?.invoke() ?: continue
            actors[key] = actor
        }
    }

    /** Puts everything back as it stood. */
    fun reset(rigChanged: Boolean = false) {
        player?.reset()
        subjectProx.reset()
        drawSubject(rigChanged)
        for ((key, actor) in actors) rest(key, actor)
        for ((key, actor) in retiring) rest(key, actor)
        actors.clear()
        retiring.clear()
        scanTimer = 0f
        flush()
    }

    private fun drawSubject(rigChanged: Boolean, head: FloatArray? = null) {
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
            val maxOp = when {
                rule.kind == ActKind.COLOR -> 0.85f
                translucentSubject -> 0.26f
                else -> 0.82f
            }
            shell.material.setOpacity(strength.coerceIn(0f, 1f) * maxOp)
            if (strength <= 0.01f) continue
            val batch = prepared.subjectBatches[shell.of.mesh]
            val base = batches[batch].batch.positions
            val pose = rigPose[batch] ?: base
            for (p in shell.points.indices) {
                val from = shell.of.source[p / 3] * 3 + p % 3
                shell.points[p] = shell.of.positions[p] + pose[from] - base[from]
            }
            plan.deform(shell.of.mesh, shell.points, player::value, shell.of.source)
            shell.uploaded.write(shell.points) {
                shell.mesh.updateRawMeshVertexBuffer(0) { buf -> buf.asFloatBuffer().put(shell.points); true }
            }
        }
        drawExtras()
        val bounds = subjectGlowBounds
        var eye: Vector3? = null
        var eyeResolved = false
        for (g in subjectGlows) {
            val rule = plan!!.rules[g.rule]
            val strength = (player!!.value(g.rule) * rule.amount).coerceIn(0f, 1f)
            val pulse = player.shine(g.rule)
            val opacity = LifeWorldFx.glowOpacity(
                strength * if (translucentSubject) 0.35f else 0.78f,
                pulse, if (translucentSubject) 0.52f else 0.95f,
            )
            val on = opacity > 0f && bounds != null
            g.entity.components[ModelComponent::class.java]?.isVisible = on
            g.material.setOpacity(opacity)
            if (!on) continue
            if (!eyeResolved && head != null) {
                eye = swellRoot.convertPositionFrom(Vector3(head[0], head[1], head[2]), group.rootEntity)
                eyeResolved = true
            }
            val anchor = plan.motions[g.rule].box
            val front = glowFront
            bounds.placeGlowFront(eye?.x ?: anchor.cx, eye?.z ?: anchor.cz + 1f, front, x = anchor.cx, z = anchor.cz)
            val sc = (plan.size(g.rule) * 2.8f).coerceIn(0.55f, 1.55f) * (0.85f + 0.22f * maxOf(strength, pulse))
            PaintedBatchRenderer.setTransform(
                g.entity,
                pos = Vector3(front.x, anchor.cy, front.z),
                eulerDeg = EulerAngles(0f, front.yawDeg, 0f),
                scale = Vector3(sc, sc, 1f),
            )
        }
    }

    private fun drawExtras() {
        val p = plan ?: return
        for (e in insides) show(e, player!!.value(e.rule) > 0.002f)
        for (e in leaves) {
            val v = player!!.value(e.rule)
            if (!e.applied.changes(v)) continue
            show(e, true)
            e.of.positions.copyInto(e.points)
            if (v != 0f) for (i in 0 until e.points.size / 3) p.motions[e.rule].apply(e.points, i * 3, v, 1f)
            e.mesh.updateRawMeshVertexBuffer(0) { buf -> buf.asFloatBuffer().put(e.points); true }
        }
        for (e in lights) {
            val strength = player!!.value(e.rule).coerceIn(0f, 1f)
            show(e, strength > 0.01f)
            e.material.setOpacity(strength)
        }
        for (e in rims) {
            val high = player!!.value(e.rule) * p.rules[e.rule].amount
            if (!e.applied.changes(high)) continue
            show(e, high > 0.005f)
            PaintedBatchRenderer.setTransform(e.entity, pos = Vector3(0f, high, 0f))
        }
    }

    private fun show(e: Extra, on: Boolean) {
        e.entity.components[ModelComponent::class.java]?.isVisible = on
    }

    private fun extra(name: String, rule: Int, of: FlatMesh, solid: Boolean): Extra {
        val colors = FloatArray(of.colors.size) { if (it % 4 == 3) of.colors[it] else Painter.linear(of.colors[it]) }
        val batch = PaintedBatch(
            PaintTexture.SOLID, PaintLayer.SCULPTURE, of.positions, FloatArray(of.positions.size / 3 * 2), colors, colors,
            of.indices, transparent = !solid,
        )
        val order = EnvironmentOrder.LIGHT_SHAFTS - 2
        val prep = PaintedBatchRenderer.prepareModels(batch, order)
        val mesh = PaintedBatchRenderer.uploadBatchRawMesh(
            PreparedBatchModels(prep.batch, prep.bounds, prep.order, isDynamic = true), isInk = false, name = "inkweaver_$name",
        ).also { group.meshes += it }
        val material = PaintedBatchRenderer.makeMaterial(
            null, null, if (solid) BlendingMode.OPAQUE else BlendingMode.TRANSPARENT, MaterialCullingMode.NONE,
            depthWrite = solid, opacity = if (solid) 1f else 0f,
        ).also { group.materials += it }
        return Extra(rule, mesh, material, entity(name, mesh, material, swellRoot), of)
    }

    /** A spout is shown in profile: a little aside from pointing at the person, so that it can be seen. */
    private fun heed(dt: Float, head: FloatArray?) {
        if (fixedSubjectFacing) return
        val spout = plan?.spoutAngle ?: return
        var want = 0f
        if (head != null && subjectProx.zone.ordinal >= dev.inkweaver.app.touch.ProximityZone.NEAR.ordinal) {
            val at = subjectPlace()
            val yaw = if (at.size > 3) at[3] else 0f
            want = wrap(kotlin.math.atan2(head[0] - at[0], head[2] - at[2]) + SPOUT_ASIDE - spout - yaw)
        }
        turn = wrap(turn + wrap(want - turn).coerceIn(-TURN_RATE * dt, TURN_RATE * dt))
    }

    private fun wrap(a: Float) = kotlin.math.atan2(sin(a), cos(a))

    private fun drawActor(key: Any, actor: Actor, head: FloatArray? = null) {
        val visible = actor.player.visible || actor.wake.visible
        if (!visible && !actor.shown) return
        actor.shown = visible
        val item = actor.item
        if (item != null) {
            val bx = actor.wake.bendX * (PI.toFloat() / 180f)
            val bz = actor.wake.bendZ * (PI.toFloat() / 180f)
            val sw = 1f + actor.wake.swell
            val hasWake = bx != 0f || bz != 0f || sw != 1f
            val cx = if (bx != 0f) cos(bx) else 1f; val sx = if (bx != 0f) sin(bx) else 0f
            val cz = if (bz != 0f) cos(bz) else 1f; val sz = if (bz != 0f) sin(bz) else 0f
            for (span in item.spans) {
                val base = batches[span.batch].batch.positions
                val out = work.getOrPut(span.batch) { base.copyOf() }
                base.copyInto(out, span.from * 3, span.from * 3, span.to * 3)
                for ((n, m) in actor.motions.withIndex()) {
                    val v = actor.player.value(n)
                    if (v != 0f) for (p in span.from until span.to) m.apply(out, p * 3, v, 1f)
                }
                if (hasWake) {
                    val baseY = actor.y
                    val invH = 1f / actor.height
                    for (p in span.from until span.to) {
                        val o = p * 3
                        val dx = out[o] - actor.x
                        val dy = (out[o + 1] - baseY)
                        val dz = out[o + 2] - actor.z
                        val h = (dy * invH).coerceIn(0f, 1f)
                        val f = h * h
                        var rx = dx * sw; var ry = dy * sw; var rz = dz * sw
                        if (bz != 0f) {
                            val t = rx + (rx * cz - ry * sz - rx) * f
                            ry += (rx * sz + ry * cz - ry) * f
                            rx = t
                        }
                        if (bx != 0f) {
                            val t = ry + (ry * cx - rz * sx - ry) * f
                            rz += (ry * sx + rz * cx - rz) * f
                            ry = t
                        }
                        out[o] = actor.x + rx
                        out[o + 1] = maxOf(baseY + ry, minOf(base[o + 1], 0f))
                        out[o + 2] = actor.z + rz
                    }
                }
                dirty += span.batch
            }
        } else {
            drawPlant(actor)
        }
        var light = if (actor.wake.lightCapable) actor.wake.light * actor.lightAmount else 0f
        var color = actor.lightRgb
        var shine = 0f
        var shineRgb = color
        for ((n, r) in actor.rules.withIndex()) {
            if (r.kind != ActKind.LIGHT && r.kind != ActKind.COLOR) continue
            val s = actor.player.value(n) * r.amount
            if (s > light) { light = s; color = r.color }
            val pulse = actor.player.shine(n)
            if (pulse > shine) { shine = pulse; shineRgb = r.color }
        }
        val opacity = LifeWorldFx.glowOpacity(light.coerceIn(0f, 1f) * 0.70f, shine, 0.95f)
        lamp(key, actor, opacity, if (light > 0f) color else shineRgb, head)
    }

    /** A plant copy moves as a whole: it bends away from the person, tips, hops or swells about its foot. */
    private fun drawPlant(actor: Actor) {
        val models = fields[actor.field]
        val pose = models.poses[actor.copy]
        var leanX = actor.wake.bendX
        var leanZ = actor.wake.bendZ
        var up = 0f
        var grow = 1f + actor.wake.swell
        var turn = 0f
        for ((n, r) in actor.rules.withIndex()) {
            val v = actor.player.value(n)
            if (v == 0f) continue
            when (r.kind) {
                ActKind.BEND -> leanZ += r.amount * v
                ActKind.SHAKE -> leanZ += r.amount * v * sin(v * PI.toFloat() * 5f)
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
                EulerAngles(leanX, pose.yawRad * 180f / PI.toFloat() + turn, leanZ),
                Vector3(pose.scale * grow, pose.scale * grow, pose.scale * grow),
            ),
        )
    }

    private fun rest(key: Any, actor: Actor) {
        actor.player.reset()
        actor.wake.reset()
        drawActor(key, actor)
    }

    private fun lamp(key: Any, actor: Actor, opacity: Float, rgb: Int, head: FloatArray?) {
        var lamp = lamps.firstOrNull { it.owner == key }
        if (opacity <= 0f) { lamp?.let { douse(it) }; return }
        if (lamp == null) {
            lamp = lamps.firstOrNull { it.owner == null }
            if (lamp == null) {
                if (lamps.size >= MAX_LAMPS) return
                val material = material(PaintTexture.MIST)
                lamp = Lamp(entity("ActLamp_${lamps.size}", lampMesh(rgb), material, group.rootEntity), material, rgb)
                lamps += lamp
            }
            lamp.owner = key
        }
        if (lamp.rgb != rgb) {
            lamp.rgb = rgb
            lamp.entity.components[ModelComponent::class.java]?.mesh = lampMesh(rgb)
        }
        lamp.material.setOpacity(opacity)
        lamp.entity.components[ModelComponent::class.java]?.isVisible = true
        val front = glowFront
        actor.box.placeGlowFront(head?.get(0) ?: 0f, head?.get(2) ?: 0f, front)
        PaintedBatchRenderer.setTransform(
            lamp.entity,
            pos = Vector3(front.x, actor.box.cy, front.z),
            eulerDeg = EulerAngles(0f, front.yawDeg, 0f),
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

    private fun material(texture: PaintTexture, culling: MaterialCullingMode = MaterialCullingMode.NONE): UnlitMaterial {
        val image = if (texture == PaintTexture.MIST) environment.resolveTexture(texture, false, null) else null
        val sampler = if (image != null) environment.resolveSampler(texture) else null
        return PaintedBatchRenderer.makeMaterial(
            image, sampler, BlendingMode.TRANSPARENT, culling, depthWrite = false, opacity = 0f,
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

    private val uploaded = HashMap<Int, UploadedVertices>()

    private fun write(batch: Int, points: FloatArray) {
        val (ink, color) = meshes[batch] ?: return
        val applied = uploaded[batch]
        if (applied == null) upload(ink, color, points) else applied.write(points) { upload(ink, color, points) }
    }

    private fun upload(ink: MeshResource, color: MeshResource, points: FloatArray): Boolean {
        val inkWritten = ink.updateRawMeshVertexBuffer(0) { buf -> buf.asFloatBuffer().put(points); true }
        val colorWritten = color.updateRawMeshVertexBuffer(0) { buf -> buf.asFloatBuffer().put(points); true }
        return inkWritten && colorWritten
    }

    /** Each batch with a moved item is written once a frame, however many of its items move. */
    private fun flush() {
        for (i in dirty) work[i]?.let { write(i, it) }
        dirty.clear()
    }

    private fun boxOf(item: ActItem): ActBox? = ActBox.around(item.spans.mapNotNull { ActBox.of(batches[it.batch].batch.positions, it.from, it.to) })

    private fun itemActor(item: ActItem): Actor? {
        val box = boxOf(item) ?: return null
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
            playStep(stepOf(rule)!!)
            return
        }
        val c = if (rule.kind == ActKind.STEP && step == LifeAction.MIST) p.top(i) else p.centre(i)
        val at = subjectPlace()
        val yaw = (if (at.size > 3) at[3] else 0f) + turn
        val sc = if (at.size > 4) at[4] else 1f
        val cy = cos(yaw); val sy = sin(yaw)
        val wx = at[0] + (c[0] * cy + c[2] * sy) * sc
        val wy = at[1] + c[1] * sc
        val wz = at[2] + (c[2] * cy - c[0] * sy) * sc
        fire(rule, wx, wy, wz, p.size(i) * sc)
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
        const val MAX_ACTORS = Proximity.MAX_ACTIVE
        const val SCAN_INTERVAL = 0.15f
        const val MAX_LAMPS = 3
        /** A touch farther than this from everything finds nothing. */
        const val REACH = 2f
        const val PLANT_WINS = 0.25f
        const val SPOUT_ASIDE = 0.9f
        const val TURN_RATE = 1.6f

        val WORLD_WORDS = setOf(
            LifeAction.GLOW, LifeAction.PETALS, LifeAction.INK_RIPPLE, LifeAction.WATER_RING,
            LifeAction.MIST, LifeAction.BUBBLES, LifeAction.SPARKS,
        )
    }
}

/** The step of the body that a rule of kind STEP asks for. */
internal fun stepOf(rule: ActRule): LifeStep? = rule.step?.let {
    val far = it == LifeAction.COME || it == LifeAction.PASS_BY || it == LifeAction.LEAVE || it == LifeAction.CIRCLE
    LifeStep(it, far = if (far) 2f else 0f, speed = rule.speed, strength = 0.7f, secs = maxOf(0.6f, rule.secs))
}

/** Remembers one value, and says whether the next one differs from it. The first one always does. */
internal class LastApplied {
    private var last = Float.NaN

    fun changes(value: Float): Boolean = (value != last).also { last = value }
}
