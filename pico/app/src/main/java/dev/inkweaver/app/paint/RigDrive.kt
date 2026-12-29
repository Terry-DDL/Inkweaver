package dev.inkweaver.app.paint

import dev.inkweaver.app.touch.Walker
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.MotionParams
import dev.inkweaver.app.form.Posture
import dev.inkweaver.app.form.WaveAxis
import dev.inkweaver.app.form.LegOrder
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

private const val EASE_SEC = 0.30f
private const val FLAP_EASE_SEC = 0.30f
private const val MAX_CYCLES_PER_SEC = 1.0f
private const val BRAKE_PER_SEC = 0.6f
private const val SWING = 11f
private const val SWING_DAMP = 0.35f
private const val MOST_SWING = 0.25f
private const val SWING_RATE = 0.6f
private const val SECTORS = 24
private const val MAX_DESCENT_APPROACH = 0.30f
private const val DESCENT_VIEW_MARGIN = 1.25f
private const val DESCENT_PERSPECTIVE_GROWTH = 1.10f
private const val DESCENT_RETREAT_EASE = 0.025f
/** Strokes a second of a tail or of a creeping body, at an even temper. */
private const val STROKES = 0.7f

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
    private var descentView: DescentView? = null
    private val stance = prepared?.let { Stance.of(it.bindingsByBatchIndex.values.map { b -> b.basePos }, it.rig.groundY, it.rig.legCount == 0) }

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

    /** How far it reaches in each direction, counted from the front (IW-115). */
    private val around = prepared?.let { pr ->
        val cx = pr.rig.frame.toCanonX(pivotX, pivotZ); val cz = pr.rig.frame.toCanonZ(pivotX, pivotZ)
        val most = FloatArray(SECTORS)
        for (b in pr.bindingsByBatchIndex.values) for (i in b.basePos.indices step 3) {
            val x = b.basePos[i] - cx; val z = b.basePos[i + 2] - cz
            val at = Math.floorMod(Math.round(kotlin.math.atan2(z, x) / (2f * Math.PI.toFloat()) * SECTORS), SECTORS)
            most[at] = maxOf(most[at], kotlin.math.hypot(x, z))
        }
        most
    }

    /** For a body that walks on legs: its walker and how each mesh hangs on the bones. */
    private val walker = prepared?.rig?.skeleton?.let { s ->
        val frame = prepared.rig.frame
        val spec = s.spec(frame.toCanonX(pivotX, pivotZ), frame.toCanonZ(pivotX, pivotZ), prepared.rearSlope, prepared.belly)
        if (spec.canWalk) Walker(spec) else null
    }
    /** The walker of a body on legs, for measuring. */
    val walking get() = walker
    /** The bones the walker posed, over every mesh. Nothing is scaled, bent or braked. */
    private fun walk(pr: PreparedPartRig, walker: Walker): Boolean {
        val skeleton = pr.rig.skeleton!!
        val floor = minOf(0f, pr.rig.groundY)
        // The first solved stance can differ from the drawing, especially for splayed legs.
        val takeWeight = Walker.smooth(walker.clock / EASE_SEC)
        for (bind in pr.bindingsByBatchIndex.values) {
            skeleton.skin(walker, pr.hung.getValue(bind), bind.basePos, bind.outPos, floor)
            pr.rig.frame.toDesignInPlace(bind.outPos)
            if (takeWeight < 1f) for (i in bind.outPos.indices) {
                val drawn = bind.restDesignPos[i]
                bind.outPos[i] = drawn + (bind.outPos[i] - drawn) * takeWeight
            }
        }
        posed = true
        return true
    }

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

    private var waved: MotionParams? = null
    private var calm: MotionParams? = null
    private var calmLeft = 0f
    private var strokeClock = 0f
    private var creeping = 0f

    /** [motion] with the share [left] of its wave, the rest of which the spine carries as a whole. */
    private fun unwaved(motion: MotionParams, left: Float): MotionParams {
        if (waved !== motion || abs(left - calmLeft) > 0.02f || (left == 0f) != (calmLeft == 0f)) {
            waved = motion; calmLeft = left; calm = motion.copy(wave = motion.wave * left)
        }
        return calm!!
    }

    /** True when [pose] was rewritten in this call. */
    fun update(dt: Float, life: CreatureLife?, phaseOverride: Float? = null, localHead: FloatArray? = null): Boolean {
        val pr = prepared ?: return false
        if (pose.isEmpty() || !dt.isFinite()) return false
        life?.span = span
        life?.measured(extent[0], extent[1], extent[2], longest, around)
        val size = life?.scale ?: 1f
        val usableSize = size.isFinite() && size > 0f
        val k = if (usableSize) size else 1f
        if (!usableSize) life?.walker = null
        if (life != null) {
            if (life.placed) { life.placed = false; pr.rig.bend?.placed(); atX = life.offsetX; atZ = life.offsetZ }
            trackX += (life.offsetX - atX) / k; trackZ += (life.offsetZ - atZ) / k
            atX = life.offsetX; atZ = life.offsetZ
        }
        val headCanon = if (localHead != null && localHead.size >= 3) {
            localHeadCanon[0] = localHead[0]; localHeadCanon[1] = localHead[1]; localHeadCanon[2] = localHead[2]
            pr.rig.frame.toCanonInPlace(localHeadCanon)
            localHeadCanon
        } else null
        val eyesActive = pr.eyeRig?.update(dt, headCanon, life?.headYaw ?: 0f, pr.bindingsByBatchIndex) == true
        val mouthActive = pr.mouthRig?.update(life?.mouthOpen ?: 0f, pr.bindingsByBatchIndex) == true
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
        val walkingPose = walker != null && life != null && !life.flies && phaseOverride == null && usableSize
        val bend = pr.rig.bend?.takeIf { life != null && !walkingPose }
        // A curled body keeps its head and spine where the curl put them (no double bend).
        val uncurled = 1f - (form?.curled ?: 0f)
        if (bend != null) bend.air = life?.takeIf { it.flight != null }
        if (bend != null) life?.let { bend.noseInto(it.nose) }
        life?.tiltRoom = bend?.room ?: Float.MAX_VALUE
        bend?.update(dt, trackX, trackZ, life!!.yaw, life.speedNow / k, if (life.long) 0f else life.headYaw * uncurled, trackScale = uncurled,
            tiltX = life.tiltX * uncurled, tiltZ = life.tiltZ * uncurled)
        // A long body that waves or flies lives with its whole length, and nothing else bends it (IW-187).
        val winds = bend != null && (bend.comesDown || bend.canWind(pr.rig.legCount, life!!.flight != null) &&
            (life.flight != null || life.motion.wave > 0.15f && life.motion.carry != MotionCarry.ROLL))
        if (winds) {
            val motion = life!!.motion
            val posture = life.posture
            val spine = bend!!
            val look = if (spine.comesDown && headCanon != null && spine.taken >= 1f) {
                atan2(spine.restChain[2] - headCanon[2], headCanon[0] - spine.restChain[0])
            } else life.headYaw
            spine.weave(
                dt, motion.wave, motion.waveLen, motion.waveAxis == WaveAxis.UP, life.speedNow / k,
                maxOf(life.rise, if (posture == Posture.REAR) life.postureAmount else 0f),
                maxOf(life.curl, if (posture == Posture.COIL) life.postureAmount else 0f),
                life.can.creep, life.can.rear, life.can.coil, ground = 0f, look = look,
                firstSight = life.firstSeen,
            )
        }
        life?.longBody = if (winds) bend!!.winding else 0f
        val shaped = !winds && form?.active == true
        hold = if (shaped) minOf(1f, hold + step) else maxOf(0f, hold - step)
        if (life != null && !walkingPose) {
            val turn = if (life.long && bend?.comesDown != true) -life.headYaw * uncurled else 0f
            val spread = life.spread * (1f - 0.35f * flapWeight)
            stance?.update(dt, life.tip, life.lean, spread, turn, if (winds) 0f else life.rise * uncurled, if (winds) 0f else life.curl * uncurled)
            strokeClock += dt.coerceIn(0f, 0.05f) * STROKES * life.motion.tempo
            val cycle = sin(2f * PI.toFloat() * strokeClock)
            val swims = life.motion.carry == MotionCarry.FLOAT && life.motion.waveAxis == WaveAxis.UP
            val creeps = pr.rig.legCount == 0 && life.motion.carry == MotionCarry.GROUND
            creeping += ((if (creeps && life.speedNow > 0.05f) 1f else 0f) - creeping).coerceIn(-dt, dt)
            stance?.stroke(if (!winds && swims) cycle * life.motion.wave.coerceIn(0f, 1f) * weight else 0f, if (winds) 0f else cycle * creeping, if (winds) 0f else life.gathered * (2f * life.motion.pulse).coerceAtMost(1f))
        }
        // Limbs may be posed while the walking pose itself is at rest.
        val blend = maxOf(weight, hold)
        if (!winds && !walkingPose && !eyesActive && !mouthActive && blend <= 1e-3f && bend?.active != true && flapWeight <= 1e-3f && stance?.active != true) {
            val changed = still()
            life?.measureGap(pr.bindingsByBatchIndex.values, pivotX, pivotZ)
            return changed
        }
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
        if (life != null) swingLoose(dt, life, k)
        val allowFlap = flapWeight > 1e-3f
        if (walkingPose && walker != null && life != null) {
            life.walker = walker
            walker.bounding = if (life.motion.order == LegOrder.TOGETHER) life.motion.spring else 0f
            walker.rocking = if (life.motion.order == LegOrder.PAIRS) life.motion.spring else 0f
            walker.leaps = life.motion.order == LegOrder.TOGETHER || life.can.leap > 0.5f
            pr.rig.poseAppendages(
                phase, life.motion, allowFlap, flapWeight, weight,
                form?.open ?: 0f, swingSide, swingUp, walker, wide = life.wings,
            )
            val changed = walk(pr, walker)
            life.measureGap(pr.bindingsByBatchIndex.values, pivotX, pivotZ)
            return changed
        }
        if (blend <= 1e-3f) {
            pr.rig.poseAt(0f, active = false)
        } else if (life != null) {
            val wantLift = if (life.motion.carry == MotionCarry.GROUND && life.altitude <= 0f) (life.offsetY - life.hop) / k else 0f
            val liftStep = 1.2f * dt.coerceIn(0f, 0.05f)
            smoothBodyLiftY += (wantLift - smoothBodyLiftY).coerceIn(-liftStep, liftStep)
            pr.rig.poseAt(
                phase, active = true, allowFlap = allowFlap, blend = blend, motion = if (winds) unwaved(life.motion, 1f - bend!!.taken) else life.motion,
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
            if (!winds && form?.active == true && shape != null) form.apply(shape, bind.outPos)
            val own = bind.bend
            if (!winds && bend?.active == true && own != null) bend.apply(own, bind.outPos)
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
        // After the brake: the drawn corners flowing out stretch their insides, which is meant.
        if (winds) for (bind in pr.bindingsByBatchIndex.values) {
            val on = bind.bend ?: continue
            pr.rig.frame.toCanonInPlace(bind.outPos)
            bend!!.apply(on, bind.outPos)
            pr.rig.frame.toDesignInPlace(bind.outPos)
        }
        val own = pr.rig.bend
        if (life != null && own != null) {
            val all = pr.bindingsByBatchIndex.values
            for (bind in all) pr.rig.frame.toCanonInPlace(bind.outPos)
            if (own.comesDown) {
                plantBelly(pr, own, life)
            } else {
                own.hold(all, pr.rig.groundY)
            }
            for (bind in all) pr.rig.frame.toDesignInPlace(bind.outPos)
        }
        posed = true
        if (own?.comesDown == true && life?.firstSeen == true && localHead != null && headCanon != null) {
            clearDescent(life, localHead, own.descentClearance)
        }
        life?.measureGap(pr.bindingsByBatchIndex.values, pivotX, pivotZ)
        return true
    }

    /**
     * Measure in the viewer's horizontal plane after belly contact. The retreat is applied to the entire
     * pose in that plane, so the skin, details and ground contact travel together.
     */
    private fun clearDescent(life: CreatureLife, eye: FloatArray, weight: Float) {
        val ex = (eye[0] - pivotX) * life.scale
        val ez = (eye[2] - pivotZ) * life.scale
        val range = kotlin.math.hypot(ex, ez)
        if (!range.isFinite() || range < 0.01f || !eye[1].isFinite()) return
        val nx = -ex / range
        val nz = -ez / range
        val ey = eye[1] * life.scale
        val radians = PI.toFloat() / 180f
        val pitch = life.pitchDeg * radians
        val roll = life.rollDeg * radians
        val cp = cos(pitch); val sp = sin(pitch)
        val cr = cos(roll); val sr = sin(roll)
        val squash = life.squashY.coerceIn(0.6f, 1.45f)
        val wide = life.scaleMul / sqrt(squash)
        val tall = life.scaleMul * squash
        if (wide <= 0f || tall <= 0f) return
        val view = descentView ?: DescentView(wide, tall).also { descentView = it }
        val first = view.nearest == Float.POSITIVE_INFINITY
        if (!first && weight <= 0f) return
        val size = maxOf(wide / view.wide, tall / view.tall)
        val safe = (view.nearest - MAX_DESCENT_APPROACH).coerceAtLeast(0f)
        var retreat = Float.NEGATIVE_INFINITY
        for ((index, points) in pose) {
            val drawn = view.depths.getOrPut(index) { FloatArray(points.size / 3) }
            for (i in points.indices step 3) {
                val x = (points[i] - pivotX) * wide
                val y = points[i + 1] * tall
                val z = (points[i + 2] - pivotZ) * wide
                val px = x * cr - y * sr
                val ry = x * sr + y * cr
                val py = ry * cp - z * sp - ey
                val pz = ry * sp + z * cp
                val side = px * nz - pz * nx
                val depth = range + px * nx + pz * nz
                if (first) {
                    drawn[i / 3] = depth
                    view.nearest = minOf(view.nearest, sqrt(depth * depth + side * side + py * py))
                } else {
                    val clearance = sqrt((safe * safe - side * side - py * py).coerceAtLeast(0f))
                    // Reserve room for the viewer to look slightly down within a 90-degree field of view.
                    val frame = DESCENT_VIEW_MARGIN * maxOf(abs(side), abs(py))
                    // Leave part of the apparent-width budget to the skin as it flexes.
                    val perspective = drawn[i / 3] * size / DESCENT_PERSPECTIVE_GROWTH
                    retreat = maxOf(retreat, maxOf(clearance, frame, perspective) - depth)
                }
            }
        }
        val ease = DESCENT_RETREAT_EASE
        if (first || retreat <= -ease) return
        // Round the switch to retreat without giving back any of the clearance.
        val eased = (if (retreat >= ease) retreat else (retreat + ease) * (retreat + ease) / (4f * ease)) * weight
        val dx = eased * nx
        val dz = eased * nz
        // Undo pitch, roll and scale so the resulting movement has no vertical component in the room.
        val x = (dx * cr + dz * sp * sr) / wide
        val y = (-dx * sr + dz * sp * cr) / tall
        val z = dz * cp / wide
        for (points in pose.values) for (i in points.indices step 3) {
            points[i] += x
            points[i + 1] += y
            points[i + 2] += z
        }
    }

    private class DescentView(val wide: Float, val tall: Float) {
        val depths = mutableMapOf<Int, FloatArray>()
        var nearest = Float.POSITIVE_INFINITY
    }

    /** The world floor expressed in the pitched, rolled and scaled coordinates of the skin. */
    private fun plantBelly(pr: PreparedPartRig, bend: BodyBend, life: CreatureLife) {
        val all = pr.bindingsByBatchIndex.values
        val squash = life.squashY.coerceIn(0.6f, 1.45f)
        val pitch = life.pitchDeg * (PI.toFloat() / 180f)
        val roll = life.rollDeg * (PI.toFloat() / 180f)
        val verticalScale = life.scaleMul * squash * cos(pitch) * cos(roll)
        // At a right angle local Y cannot move skin toward the floor.
        if (verticalScale <= 0.001f) return
        val floor = -life.offsetY / verticalScale
        val width = life.scaleMul / sqrt(squash)
        val dx = -width * sin(roll) * cos(pitch) / verticalScale
        val dz = width * sin(pitch) / verticalScale
        val frame = pr.rig.frame
        val sink = if (life.ground == Ground.GRASS) 0.025f else 0.004f
        bend.hold(all, floor)
        bend.plantBelly(all, floor - dx * pivotX - dz * pivotZ, sink / verticalScale,
            frame.toCanonX(dx, dz), frame.toCanonZ(dx, dz))
    }

    /**
     * Follow-through (IW-68): tails, ears, feelers, fins and crests that move of themselves arrive late where the body
     * turns or rises, and swing out past it. One underdamped spring; it knows nothing of what hangs on it.
     */
    private fun swingLoose(dt: Float, life: CreatureLife, size: Float) {
        val step = dt.coerceIn(0f, 0.05f)
        val lift = life.offsetY / size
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
        lagYaw = Float.NaN; turnSpeed = 0f; liftSpeed = 0f; swingSide = 0f; swingUp = 0f
        smoothBodyLiftY = 0f
        hasRigPhase = false
        descentView = null
        trackX = 0f; trackZ = 0f; atX = 0f; atZ = 0f
        lastBrakeScale = 1f
        brakeUsedThisFrame = false
        prepared?.rig?.bend?.reset()
        prepared?.rig?.form?.reset()
        stance?.reset()
        prepared?.let {
            it.eyeRig?.reset(it.bindingsByBatchIndex)
            it.mouthRig?.reset(it.bindingsByBatchIndex)
        }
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
