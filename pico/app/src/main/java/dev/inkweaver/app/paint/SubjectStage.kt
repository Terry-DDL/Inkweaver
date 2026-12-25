package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Ground
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeVoice
import dev.inkweaver.app.form.MotionCarry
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

/** Eases the walking pose of one rig in while its subject moves and out when it stops (IW-36). */
internal class RigDrive(private val prepared: PreparedPartRig?, private val pivotX: Float = 0f, private val pivotZ: Float = 0f) {
    /** The posed places of each skinned batch. */
    val pose: Map<Int, FloatArray> =
        prepared?.bindingsByBatchIndex.orEmpty().mapValues { (_, bind) -> bind.copyRestToOut(); bind.outPos }
    private var weight = 0f
    private var hold = 0f
    private var flapWeight = 0f
    private var smoothBodyLiftY = 0f
    private var lagYaw = Float.NaN
    private var lagLift = 0f
    private var turnSpeed = 0f
    private var liftSpeed = 0f
    private var swingSide = 0f
    private var swingUp = 0f
    private var rigPhase = 0f
    private var hasRigPhase = false
    private var posed = false
    private val localHeadCanon = FloatArray(3)
    private val stance = prepared?.let { Stance.of(it.bindingsByBatchIndex.values.map { b -> b.basePos }, it.rig.groundY) }

    /** The farthest point of the skin and its details from the middle it turns about, seen from above. */
    private val span = prepared?.let { pr ->
        val cx = pr.rig.frame.toCanonX(pivotX, pivotZ); val cz = pr.rig.frame.toCanonZ(pivotX, pivotZ)
        var most = 0f
        for (b in pr.bindingsByBatchIndex.values) for (i in b.basePos.indices step 3) {
            most = maxOf(most, kotlin.math.hypot(b.basePos[i] - cx, b.basePos[i + 2] - cz))
        }
        most
    } ?: 0f

    /** The farthest forward, to either side and up, for acting close to the person (IW-63). */
    private val extent = prepared?.let { pr ->
        val cx = pr.rig.frame.toCanonX(pivotX, pivotZ); val cz = pr.rig.frame.toCanonZ(pivotX, pivotZ)
        val most = floatArrayOf(0f, 0f, 0f)
        for (b in pr.bindingsByBatchIndex.values) for (i in b.basePos.indices step 3) {
            most[0] = maxOf(most[0], kotlin.math.abs(b.basePos[i] - cx))
            most[1] = maxOf(most[1], kotlin.math.abs(b.basePos[i + 2] - cz))
            most[2] = maxOf(most[2], b.basePos[i + 1])
        }
        most
    } ?: FloatArray(3)

    /** How far the front of a long body is turned by now, in radians of `atan2(z, x)`. */
    val stanceTurn: Float get() = stance?.turn ?: 0f

    /** Diagnostics for IW-58: single whole-subject emergency brake, never below [PartRig.EMERGENCY_FLOOR]. */
    var lastBrakeScale = 1f; private set
    var brakeUsedThisFrame = false; private set
    var brakeFrames = 0; private set
    var minBrakeScale = 1f; private set

    /** The longest measure of the skin as drawn: along, across or up. */
    private val longest = prepared?.let { pr ->
        val lo = floatArrayOf(1e9f, 1e9f, 1e9f); val hi = floatArrayOf(-1e9f, -1e9f, -1e9f)
        for (b in pr.bindingsByBatchIndex.values) for (i in b.basePos.indices) {
            lo[i % 3] = minOf(lo[i % 3], b.basePos[i]); hi[i % 3] = maxOf(hi[i % 3], b.basePos[i])
        }
        maxOf(0f, hi[0] - lo[0], hi[1] - lo[1], hi[2] - lo[2])
    } ?: 0f

    /** Where it has been, counted in its own lengths, so that a changing size makes no jump. */
    private var trackX = 0f
    private var trackZ = 0f
    private var atX = 0f
    private var atZ = 0f
    private var lastContourScale = 1f

    /** Updates any distance-adaptive subject contour's rest positions in canonical rig space when viewer distance changes (IW-77). */
    fun updateContourDistance(distMeters: Float, batches: List<PreparedBatchModels>): Boolean {
        val pr = prepared ?: return false
        var changed = false
        var applied = lastContourScale
        for ((idx, bind) in pr.bindingsByBatchIndex) {
            val b = batches.getOrNull(idx)?.batch ?: continue
            val base = b.contourBase ?: continue
            val ext = b.contourExtrude ?: continue
            if (b.contourRefDist <= 0.05f || base.size != bind.basePos.size) continue
            val s = Contours.distanceScale(distMeters, b.contourRefDist, b.contourTrueSize)
            if (kotlin.math.abs(s - lastContourScale) < 0.04f) continue
            applied = s
            val dst = bind.basePos
            val frame = pr.rig.frame
            for (i in base.indices step 3) {
                val x = base[i] + ext[i] * s
                val y = base[i + 1] + ext[i + 1] * s
                val z = base[i + 2] + ext[i + 2] * s
                dst[i] = frame.toCanonX(x, z)
                dst[i + 1] = y
                dst[i + 2] = frame.toCanonZ(x, z)
            }
            changed = true
        }
        // Only now: every line batch of the subject is compared with the same last size.
        lastContourScale = applied
        return changed
    }

    /** True when [pose] was rewritten in this call. */
    fun update(dt: Float, life: CreatureLife?, phaseOverride: Float? = null, localHead: FloatArray? = null): Boolean {
        val pr = prepared ?: return false
        if (pose.isEmpty()) return false
        life?.span = span
        life?.measured(extent[0], extent[1], extent[2], longest)
        val k = life?.scale ?: 1f
        if (life != null) {
            trackX += (life.offsetX - atX) / k; trackZ += (life.offsetZ - atZ) / k
            atX = life.offsetX; atZ = life.offsetZ
        }
        val headCanon = if (localHead != null && localHead.size >= 3) {
            localHeadCanon[0] = localHead[0]; localHeadCanon[1] = localHead[1]; localHeadCanon[2] = localHead[2]
            pr.rig.frame.toCanonInPlace(localHeadCanon)
            localHeadCanon
        } else null
        val eyesActive = pr.eyeRig?.update(dt, headCanon, life?.headYaw ?: 0f, pr.bindingsByBatchIndex) == true
        val target = when {
            phaseOverride != null -> 1f
            life != null && life.isActive -> 1f
            life?.keepsAliveAtRest == true -> 0.55f
            else -> 0f
        }
        val step = if (phaseOverride != null) 1f else (dt / EASE_SEC).coerceIn(0f, 1f)
        weight = if (weight < target) minOf(target, weight + step) else maxOf(target, weight - step)
        val flapTarget = if (phaseOverride != null || life?.isAirborne == true) 1f else 0f
        val flapStep = if (phaseOverride != null) 1f else (dt / FLAP_EASE_SEC).coerceIn(0f, 1f)
        flapWeight = if (flapWeight < flapTarget) minOf(flapTarget, flapWeight + flapStep) else maxOf(flapTarget, flapWeight - flapStep)
        val form = pr.rig.form?.takeIf { life != null }
        form?.update(dt, life!!.posture, life.postureAmount, life.altitude, life.peer)
        val bend = pr.rig.bend?.takeIf { life != null }
        // A curled body keeps its head and spine where the curl put them (no double bend).
        val uncurled = 1f - (form?.curled ?: 0f)
        bend?.update(dt, trackX, trackZ, life!!.yaw, life.speedNow / k, if (life.long) 0f else life.headYaw * uncurled, trackScale = uncurled)
        val shaped = form?.active == true
        hold = if (shaped) minOf(1f, hold + step) else maxOf(0f, hold - step)
        if (life != null) {
            val turn = if (life.long) -life.headYaw * uncurled else 0f
            val spread = life.spread * (1f - 0.35f * flapWeight)
            stance?.update(dt, life.tip, life.lean, spread, turn, life.rise * uncurled, life.curl * uncurled)
        }
        // Limbs may be posed while the walking pose itself is at rest.
        val blend = maxOf(weight, hold)
        if (!eyesActive && blend <= 1e-3f && bend?.active != true && flapWeight <= 1e-3f && stance?.active != true) return still()
        val rawPhase = phaseOverride ?: life?.cyclePhase ?: 0f
        val phase = if (phaseOverride != null || !hasRigPhase) {
            rigPhase = rawPhase
            hasRigPhase = true
            rawPhase
        } else {
            var delta = (rawPhase - rigPhase) % 1f
            if (delta > 0.5f) delta -= 1f
            if (delta < -0.5f) delta += 1f
            // Small legs go quicker.
            val maxStepPhase = MAX_CYCLES_PER_SEC * (1f / kotlin.math.sqrt(k)).coerceIn(1f, 2.5f) * dt.coerceIn(0f, 0.05f)
            rigPhase = ((rigPhase + delta.coerceIn(-maxStepPhase, maxStepPhase)) % 1f + 1f) % 1f
            rigPhase
        }
        if (life != null) swingLoose(dt, life)
        val allowFlap = flapWeight > 1e-3f
        if (blend <= 1e-3f) {
            pr.rig.poseAt(0f, active = false)
        } else if (life != null) {
            val wantLift = if (life.motion.carry == MotionCarry.GROUND && life.altitude <= 0f) (life.offsetY - life.hop) / k else 0f
            val liftStep = 1.2f * dt.coerceIn(0f, 0.05f)
            smoothBodyLiftY += (wantLift - smoothBodyLiftY).coerceIn(-liftStep, liftStep)
            pr.rig.poseAt(
                phase, active = true, allowFlap = allowFlap, blend = blend, motion = life.motion,
                effSpring = life.effSpring, duty = life.duty, stride = life.effStride,
                // Aloft the feet go with the body instead of staying on the ground.
                bodyLiftY = smoothBodyLiftY,
                gait = weight / blend,
                open = form?.open ?: 0f, tuck = form?.tuck ?: 0f, splay = form?.splay ?: 0f,
                flapWeight = flapWeight,
                travel = life.travel,
                swingSide = swingSide, swingUp = swingUp,
            )
        } else {
            pr.rig.poseAt(phase, active = true, allowFlap = allowFlap, blend = weight, flapWeight = flapWeight)
        }
        // Layer-by-layer raw deform across ALL batches first, before computing the one shared emergency brake.
        // The brake judges the skin in the frame it is drawn in, before the stance: that is one smooth field over the
        // whole body and cannot tear, and braking it would only pull the body back and forth.
        var subjectScale = 1f
        for (bind in pr.bindingsByBatchIndex.values) {
            if (blend <= 1e-3f) bind.copyCanonRestToOut() else bind.deform(pr.rig.boneDq)
            val shape = bind.form
            if (form?.active == true && shape != null) form.apply(shape, bind.outPos)
            val own = bind.bend
            if (bend?.active == true && own != null) bend.apply(own, bind.outPos)
            pr.rig.frame.toDesignInPlace(bind.outPos)
            val s = bind.neededEmergencyScale()
            if (s < subjectScale) subjectScale = s
        }
        // The brake comes and goes over a moment: switched on in one frame it would be a jerk of its own (IW-68).
        val ease = BRAKE_PER_SEC * dt.coerceIn(0f, 0.05f)
        lastBrakeScale += (subjectScale - lastBrakeScale).coerceIn(-ease, ease)
        brakeUsedThisFrame = subjectScale < 0.999f
        if (brakeUsedThisFrame) brakeFrames++
        if (lastBrakeScale < 0.999f) {
            if (lastBrakeScale < minBrakeScale) minBrakeScale = lastBrakeScale
            for (bind in pr.bindingsByBatchIndex.values) bind.applyEmergencyScale(lastBrakeScale)
        }
        if (life != null && stance?.active == true) {
            val all = pr.bindingsByBatchIndex.values
            for (bind in all) pr.rig.frame.toCanonInPlace(bind.outPos)
            // A long body bends far: each detail rides on its patch of skin in one piece. Details first, while the skin is unbent.
            for (bind in all) {
                val skin = bind.skin
                if (life.long && skin != null) stance.carry(bind.outPos, skin.outPos, bind.pieceOf!!, bind.detailAnchors)
            }
            for (bind in all) if (!life.long || bind.skin == null) stance.apply(bind.outPos)
            for (bind in all) pr.rig.frame.toDesignInPlace(bind.outPos)
        }
        if (life != null) standOnGround(dt, life)
        posed = true
        return true
    }

    /** So much higher than its own numbers say the body is to be placed, so that no part of it goes into the ground. */
    var groundLift = 0f; private set
    private var liftRate = 0f

    /**
     * A body is posed, pressed flat and tipped about a point on the ground, so its far end can go under. Whatever
     * the pose, the lowest point of it is brought up to the ground; what dives on purpose still dives by as much.
     */
    private fun standOnGround(dt: Float, life: CreatureLife) {
        // Water is there to dip into, and a rolling body is already placed about its axle.
        val dry = life.ground != Ground.WATER && life.setting != Setting.WATER
        var want = 0f
        if (dry && life.stands && life.rollSpinDeg == 0f) {
            val squash = life.squashY.coerceIn(0.6f, 1.45f)
            val wide = life.scaleMul / kotlin.math.sqrt(squash)
            val tall = life.scaleMul * squash
            val pitch = life.pitchDeg * RADIANS
            val roll = life.rollDeg * RADIANS
            val sp = sin(pitch); val cp = cos(pitch); val sr = sin(roll); val cr = cos(roll)
            var low = 0f
            for (bind in prepared!!.bindingsByBatchIndex.values) {
                val p = bind.outPos
                // Every third point is near enough, and this runs every frame.
                for (i in p.indices step 9) {
                    val y = ((p[i] - pivotX) * wide * sr + p[i + 1] * tall * cr) * cp - (p[i + 2] - pivotZ) * wide * sp
                    if (y < low) low = y
                }
            }
            // A toe or a belly may dip a little: lifting for that would drag the planted feet along.
            want = maxOf(0f, -(low + maxOf(0f, life.offsetY)) - MAY_DIP)
        }
        // Its speed is eased too, so that setting off and arriving are never a jerk of their own.
        val step = dt.coerceIn(0f, 0.05f)
        val speed = ((want - groundLift) * LIFT_PULL).coerceIn(-LIFT_FALL, LIFT_RISE)
        liftRate += (speed - liftRate).coerceIn(-LIFT_PUSH * step, LIFT_PUSH * step)
        groundLift = maxOf(0f, groundLift + liftRate * step)
    }

    /**
     * Follow-through (IW-68): tails, ears, feelers, fins and crests that move of themselves arrive late where the body
     * turns or rises, and swing out past it. One underdamped spring; it knows nothing of what hangs on it.
     */
    private fun swingLoose(dt: Float, life: CreatureLife) {
        val step = dt.coerceIn(0f, 0.05f)
        val lift = life.offsetY / life.scale
        if (lagYaw.isNaN()) { lagYaw = life.yaw; lagLift = lift }
        turnSpeed += (SWING * SWING * CreatureLife.wrapAngle(life.yaw - lagYaw) - 2f * SWING_DAMP * SWING * turnSpeed) * step
        lagYaw = CreatureLife.wrapAngle(lagYaw + turnSpeed * step)
        liftSpeed += (SWING * SWING * (lift - lagLift) - 2f * SWING_DAMP * SWING * liftSpeed) * step
        lagLift += liftSpeed * step
        // A long claw or wing is a long lever: never faster than this.
        val most = SWING_RATE * step
        swingSide += (CreatureLife.wrapAngle(lagYaw - life.yaw).coerceIn(-MOST_SWING, MOST_SWING) - swingSide).coerceIn(-most, most)
        swingUp += ((lagLift - lift).coerceIn(-MOST_SWING, MOST_SWING) - swingUp).coerceIn(-most, most)
    }

    /** Back to the drawn pose and forgets where it has been. True when [pose] changed. */
    fun rest(): Boolean {
        flapWeight = 0f
        groundLift = 0f
        liftRate = 0f
        lagYaw = Float.NaN; turnSpeed = 0f; liftSpeed = 0f; swingSide = 0f; swingUp = 0f
        smoothBodyLiftY = 0f
        hasRigPhase = false
        trackX = 0f; trackZ = 0f; atX = 0f; atZ = 0f
        lastBrakeScale = 1f
        brakeUsedThisFrame = false
        prepared?.rig?.bend?.reset()
        prepared?.rig?.form?.reset()
        stance?.reset()
        prepared?.let { it.eyeRig?.reset(it.bindingsByBatchIndex) }
        prepared?.rig?.resetPose()
        return still()
    }

    private fun still(): Boolean {
        weight = 0f
        hold = 0f
        lastBrakeScale = 1f
        brakeUsedThisFrame = false
        val pr = prepared ?: return false
        if (!posed) return false
        posed = false
        pr.rig.poseAt(0f, active = false)
        for (bind in pr.bindingsByBatchIndex.values) bind.copyRestToOut()
        return true
    }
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
    private val onCall: (LifeVoice, Float, Float, FloatArray) -> Unit,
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
    )
    private val stepsAnswer = prepared.design.life?.touch.isNullOrEmpty().not()
    private var rigChanged = false
    private var wasNear = false

    /** Where it is now, and how wide, for the others to go round. */
    val x get() = prepared.homeX + life.offsetX
    val z get() = prepared.homeZ + life.offsetZ
    val reach get() = prepared.reach * life.scale

    init {
        place()
    }

    fun enqueue(queue: ArrayDeque<UploadTask>) = acts.enqueue(queue)

    fun bind() = acts.bind()

    fun keepClearOf(others: List<FloatArray>) {
        while (obstacles.size > fixed) obstacles.removeAt(obstacles.size - 1)
        for (o in others) obstacles.add(Obstacle(o[0] - prepared.homeX, o[1] - prepared.homeZ, o[2]))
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
        val own = head?.let { floatArrayOf(it[0] - prepared.homeX, it[1], it[2] - prepared.homeZ) }
        lastHeadX = own?.get(0) ?: CreatureLife.FAR
        lastHeadZ = own?.get(2) ?: 0f
        life.stands = standing
        val call = life.advance(timeSec, own) { onMotion(it, life) }
        if (call) onCall(life.voice, life.size, life.lastCallGainScale, floatArrayOf(x, life.offsetY + prepared.target.y * life.scale, z))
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
        acts.advance(if (standing) dt else 0f, rigChanged)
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
            pos = Vector3(x, life.offsetY + rig.groundLift, z),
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

private const val EASE_SEC = 0.30f
private const val FLAP_EASE_SEC = 0.30f
private const val MAX_CYCLES_PER_SEC = 1.0f
private const val BRAKE_PER_SEC = 0.6f
private const val MAY_DIP = 0.05f
private const val LIFT_RISE = 2f
private const val LIFT_FALL = 0.6f
private const val LIFT_PULL = 12f
private const val LIFT_PUSH = 18f
private const val RADIANS = kotlin.math.PI.toFloat() / 180f
private const val SWING = 11f
private const val SWING_DAMP = 0.35f
private const val MOST_SWING = 0.25f
private const val SWING_RATE = 0.6f
