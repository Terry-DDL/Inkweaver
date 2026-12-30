package dev.inkweaver.app.paint

import dev.inkweaver.app.form.ActRule
import dev.inkweaver.app.touch.HandThing
import dev.inkweaver.app.touch.corners
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.ActKind
import dev.inkweaver.app.form.Choice
import dev.inkweaver.app.form.choicesOf
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeVoice
import dev.inkweaver.app.touch.MotionSoundEvent
import dev.inkweaver.app.touch.Obstacle
import dev.inkweaver.app.touch.TouchTarget
import kotlin.math.cos
import kotlin.math.sin

/** A further subject, prepared in the background (IW-43). Its meshes are about its own middle. */
class PreparedSubject(
    val design: FormDesign,
    /** Where it stands: the number its batches carry is its place in the list plus one. */
    val atX: Float,
    val atZ: Float,
    /** The middle of its meshes seen from above, about which it turns. */
    val midX: Float,
    val midZ: Float,
    /** How wide it is about that middle. */
    val reach: Float,
    val batches: IntArray,
    val shadow: PreparedBatchModels?,
    val partRig: PreparedPartRig?,
    val acts: PreparedActs,
    val target: TouchTarget,
) {
    val homeX get() = atX + midX
    val homeZ get() = atZ + midZ
}

/**
 * One further subject on the stage (IW-43), driven by the same motor, rig and rules as the first. It hangs from the
 * sculpture's root, so it rises and dissolves with it, and turns about its own middle.
 */
internal class SubjectStage(
    group: BatchGroup,
    sculptureRoot: Entity,
    drawOrderGroup: DrawOrderGroup,
    environment: SharedEnvironment,
    val prepared: PreparedSubject,
    batches: List<PreparedBatchModels>,
    private val lifeFx: LifeFxLayer,
    worldObstacles: List<Obstacle>,
    seed: Long,
    /** A call, with where it comes from in this world. */
    private val onCall: (LifeVoice, Float, Float, FloatArray, FloatArray?, FloatArray?) -> Unit,
    private val onFxSound: (LifeAction) -> Unit,
) {
    /** Turns and moves; [inner] puts the meshes' own numbers back about it. */
    private val outer = Entity().apply { setName("SubjectRoot") }.also { sculptureRoot.addChild(it) }
    val inner = Entity().apply { setName("SubjectInner") }.also { outer.addChild(it) }
    val shadowRoot = Entity().apply { setName("SubjectShadow") }.also { group.rootEntity.addChild(it) }
    val shadowInner = Entity().apply { setName("SubjectShadowInner") }.also { shadowRoot.addChild(it) }

    /** Obstacles about this subject's own home; the others are written in again as they move. */
    private val obstacles = ArrayList<Obstacle>().apply {
        for (o in worldObstacles) add(o.from(prepared.homeX, prepared.homeZ))
    }
    private val fixed = obstacles.size
    private val rig = RigDrive(prepared.partRig, prepared.midX, prepared.midZ)
    private val life = CreatureLife(
        prepared.design, prepared.reach, obstacles, seed,
        frontX = prepared.target.frontX.takeIf { it != 0f } ?: 1f, legCount = prepared.partRig?.rig?.legCount ?: 0,
        frontAngle = prepared.target.frontAngle,
    )
    private val acts = ActStage(
        group, inner, drawOrderGroup, environment, prepared.acts, batches, emptyList(), lifeFx, rig.pose,
        playStep = { life.play(it) },
        subjectPlace = { floatArrayOf(prepared.atX + life.offsetX, life.offsetY, prepared.atZ + life.offsetZ) },
        onFxSound = onFxSound,
        fixedSubjectFacing = CreatureLife.rigid(prepared.design),
    )
    private val stepsAnswer = prepared.design.life?.touch.isNullOrEmpty().not()
    private var rigChanged = false
    private var wasNear = false

    /** Where it is now, and how wide, for the others to go round. */
    val x get() = prepared.homeX + life.offsetX
    val z get() = prepared.homeZ + life.offsetZ
    val reach get() = prepared.reach * life.scale

    init {
        life.firstSeen = true
        place()
    }

    private val headBall = dev.inkweaver.app.form.Face.headBall(prepared.design)
    private val faceAngle = dev.inkweaver.app.form.BodyFront.faceAngle(prepared.design) ?: dev.inkweaver.app.form.BodyFront.angle(prepared.design)

    /** Where its head is now, in this world: x, y, z, radius. Null for who has no eyes. */
    private fun headPlace(): FloatArray? {
        val head = headBall ?: return null
        val c = cos(life.yaw); val s = sin(life.yaw)
        val k = life.scale * life.scaleMul
        val hx = head[0] - prepared.midX; val hz = head[2] - prepared.midZ
        return floatArrayOf(x + (hx * c + hz * s) * k, life.offsetY + head[1] * k, z + (hz * c - hx * s) * k, head[3] * k)
    }

    fun enqueue(queue: ArrayDeque<UploadTask>) = acts.enqueue(queue)

    fun bind() = acts.bind()

    fun keepClearOf(others: List<FloatArray>) {
        while (obstacles.size > fixed) obstacles.removeAt(obstacles.size - 1)
        for (o in others) obstacles.add(Obstacle(o[0] - prepared.homeX, o[1] - prepared.homeZ, o[2]))
    }

    /** Its box at rest about its own middle, for the resting hand. */
    private val box = ActBox.around(prepared.batches.toList().mapNotNull { ActBox.of(batches[it].batch.positions) })
    private val choices = choicesOf(prepared.design, life.canMove && CreatureLife.isAlive(prepared.design), life.call)
        .filter { c -> c.rule?.let(acts::canChoose) ?: true }

    fun handThing(): HandThing? {
        val b = box?.takeIf { choices.isNotEmpty() } ?: return null
        val corners = life.airBox()?.let { corners(it[0], it[1], it[2], it[3], it[4], it[5]) } ?: corners(
            b.minX - prepared.midX, b.minY, b.minZ - prepared.midZ, b.maxX - prepared.midX, b.maxY, b.maxZ - prepared.midZ,
            x, life.offsetY, z, life.yaw, life.scale,
        )
        return HandThing(
            this, corners, choices, ::choose, being = true,
            busy = { life.acting || chosenRule?.let(acts::subjectPlaying) == true }, hold = { life.waiting = it },
        )
    }

    private var chosenRule: ActRule? = null

    private fun choose(choice: Choice) {
        val rule = choice.rule
        chosenRule = rule
        val step = choice.step ?: rule?.takeIf { it.kind == ActKind.STEP }?.let(::stepOf)
        lifeFx.hear(life)
        life.choose(step)
        if (rule != null) acts.chooseSubject(rule)
    }

    /** A tap at a point of this world. */
    fun tapped(x: Float, y: Float, z: Float, timeSec: Float) {
        acts.clock = timeSec
        life.touch(timeSec, lastHeadX, lastHeadZ)
        val dx = x - this.x; val dz = z - this.z
        val c = cos(-life.yaw); val s = sin(-life.yaw)
        val k = life.scale
        acts.touchSubject(prepared.midX + (dx * c + dz * s) / k, (y - life.offsetY) / k, prepared.midZ + (dz * c - dx * s) / k, stepsAnswer)
    }

    private var lastHeadX = CreatureLife.FAR
    private var lastHeadZ = 0f

    fun animate(timeSec: Float, dt: Float, head: FloatArray?, standing: Boolean, onMotion: (MotionSoundEvent, CreatureLife) -> Unit) {
        // The motor works about its own home.
        val own = head?.copyOf()?.also { it[0] -= prepared.homeX; it[2] -= prepared.homeZ }
        lastHeadX = own?.get(0) ?: CreatureLife.FAR
        lastHeadZ = own?.get(2) ?: 0f
        life.stands = standing
        val call = life.advance(timeSec, own) { onMotion(it, life) }
        if (call) onCall(
            life.voice, life.size, life.lastCallGainScale, floatArrayOf(x, life.offsetY + prepared.target.y * life.scale, z),
            headPlace(), faceAngle?.let { RoarWave.turned(it, life.yaw) },
        )
        life.worldFx?.let {
            if (lifeFx.triggerAt(it, x, life.offsetY, z, reach, timeSec)) onFxSound(it)
        }
        place()
        if (rig.update(dt, life)) rigChanged = true
        acts.clock = timeSec
        if (standing) {
            val localHead = own?.let { h ->
                val c = cos(-life.yaw); val s = sin(-life.yaw)
                val dx = h[0] - life.offsetX; val dz = h[2] - life.offsetZ
                val k = life.scale
                floatArrayOf(prepared.midX + (dx * c + dz * s) / k, (h[1] - life.offsetY) / k, prepared.midZ + (dz * c - dx * s) / k)
            }
            acts.updateSubjectProximity(dt, localHead, prepared.reach, life.scale)
        }
        acts.advance(if (standing) dt else 0f, rigChanged, glowHead = if (standing) head else null)
        rigChanged = false
    }

    fun reset() {
        life.reset()
        if (rig.rest()) rigChanged = true
        acts.reset(rigChanged)
        rigChanged = false
        wasNear = false
        place()
    }

    private fun place() {
        val squash = life.squashY.coerceIn(0.6f, 1.45f)
        val wide = life.scaleMul / kotlin.math.sqrt(squash)
        val yaw = life.yaw * DEGREES
        PaintedBatchRenderer.setTransform(
            outer,
            pos = Vector3(x, life.offsetY, z),
            eulerDeg = EulerAngles(life.pitchDeg, yaw, life.rollDeg + life.rollSpinDeg),
            scale = Vector3(wide, life.scaleMul * squash, wide),
        )
        PaintedBatchRenderer.setTransform(inner, pos = Vector3(-prepared.midX, 0f, -prepared.midZ))
        PaintedBatchRenderer.setTransform(shadowRoot, pos = Vector3(x, 0f, z), eulerDeg = EulerAngles(0f, yaw, 0f), scale = Vector3(life.scale, 1f, life.scale))
        PaintedBatchRenderer.setTransform(shadowInner, pos = Vector3(-prepared.midX, 0f, -prepared.midZ))
    }

    private companion object {
        const val DEGREES = 180f / kotlin.math.PI.toFloat()
    }
}
