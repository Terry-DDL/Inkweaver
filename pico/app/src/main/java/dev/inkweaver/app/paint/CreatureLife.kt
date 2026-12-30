package dev.inkweaver.app.paint

import dev.inkweaver.app.content.StoryLog
import dev.inkweaver.app.form.ActKind
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.BodyFrame
import dev.inkweaver.app.form.BondWord
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Gait
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.touch.InkLine
import dev.inkweaver.app.touch.InkRun
import dev.inkweaver.app.form.LifeCan
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.LifeTemper
import dev.inkweaver.app.form.LifeVoice
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.MotionParams
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.Posture
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.SubjectMaterial
import dev.inkweaver.app.form.VoiceFamily
import dev.inkweaver.app.sound.MountedVoice
import dev.inkweaver.app.sound.SoundCue
import dev.inkweaver.app.sound.SoundEvent
import dev.inkweaver.app.sound.SoundTuning
import dev.inkweaver.app.sound.VoiceSounds
import dev.inkweaver.app.touch.Character
import dev.inkweaver.app.touch.CreatureNumbers
import dev.inkweaver.app.touch.LifePlayer
import dev.inkweaver.app.touch.TouchEvent
import dev.inkweaver.app.touch.Manners
import dev.inkweaver.app.touch.MotionSoundEmitter
import dev.inkweaver.app.touch.MotionSoundEvent
import dev.inkweaver.app.touch.Obstacle
import dev.inkweaver.app.touch.Stand
import dev.inkweaver.app.touch.TouchNumbers
import dev.inkweaver.app.touch.Walker
import kotlin.math.exp
import kotlin.math.abs
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * What a being does at each moment of a visit when its answer does not say: chosen from what its body can show and its
 * temper, never from its name. The four lists differ, so walking up, standing, walking round and leaving each get their
 * own answer.
 */
internal fun mannersOf(temper: LifeTemper, wings: Boolean, legs: Int, long: Boolean, wet: Boolean, bulk: Float): Manners {
    val light = 1f - bulk.coerceIn(0f, 1f)
    fun step(a: LifeAction, secs: Float = 1.8f, times: Int = 2) = LifeStep(a, strength = 1f, secs = secs, times = times)
    // Each with how plainly this body shows it; a part that few bodies have speaks first.
    val shown = mutableListOf(
        1f + temper.curiosity to listOf(step(LifeAction.NOD)),
        0.5f + 2f * temper.fear to listOf(step(LifeAction.CROUCH)),
        0.9f to listOf(step(LifeAction.STRETCH)),
        0.6f to listOf(step(LifeAction.SWAY, 2.4f)),
    )
    if (wings) shown += 3f to listOf(step(LifeAction.SPREAD, 2f))
    if (legs >= 5) shown += 2.8f to listOf(step(LifeAction.SHAKE, 1.6f, 4))
    if (wet) shown += 2.5f to listOf(step(LifeAction.WATER_RING, 0.1f), step(LifeAction.SWELL, 2f))
    if (long && legs <= 2) shown += 2.4f to listOf(step(LifeAction.COIL, 2.2f))
    if (legs in 1..4) {
        shown += 0.8f + temper.anger to listOf(step(LifeAction.REAR))
        shown += 2f * temper.play * light to listOf(step(LifeAction.HOP, 1.6f, 3))
    }
    if (legs <= 4) shown += 1.6f * temper.play * light to listOf(step(LifeAction.SPIN))
    val ranked = shown.sortedByDescending { it.first }.map { it.second }
    val used = ranked.take(3).map { it.last().action }
    val last = if (LifeAction.NOD in used) LifeAction.SWAY else LifeAction.NOD
    return Manners(ranked[0], ranked[1], ranked[2], listOf(LifeStep(LifeAction.CALL), step(last)))
}

/**
 * Drives any living or answering subject across the standing world (IW-30/IW-33/IW-39/IW-40): delegates to the single
 * parametric [LifePlayer] motor and emits motor sound events plus prompt touch / soft near / rare idle calls.
 */
internal class CreatureLife(
    private val plan: LifePlan,
    val motion: MotionParams,
    private val radius: Float,
    private val world: List<Obstacle>,
    seed: Long,
    /** +1 or -1: the world-x side the sculpture's nose points at rest, so the body turns nose-first. */
    frontX: Float = 1f,
    val material: SubjectMaterial = SubjectMaterial.SOFT,
    val ground: Ground = Ground.GRASS,
    val setting: Setting? = Setting.LAND,
    private val legCount: Int = 0,
    /** Whether it may move and turn of itself; a house does not. */
    val alive: Boolean = true,
    can: LifeCan? = null,
    val frontAngle: Float = atan2(0f, if (frontX >= 0f) 1f else -1f),
    faceOff: Float = 0f,
    long: Boolean = false,
    /** It flies, so it lives in the air (IW-130). */
    private val flyer: Boolean = false,
    private val rigid: Boolean = false,
    answerOnNear: Boolean = false,
    /** Where its eyes are and how large its head is, in the drawing's frame; what flies looks at them with it. */
    private val look: BodyBend.Face? = null,
    manners: Manners = Manners(),
    /** So long that head-on it would be a knot: it rests with its body across. */
    standsAcross: Boolean = false,
    /** An animal or other being, not a thing that moves: see [living]. */
    private val living: Boolean = false,
    private val wingedBody: Boolean = false,
    /** Body thickness against length, and the longest leg against that length. Both come from the drawing at mounting. */
    private val thickOverLength: Float = 0f,
    private val legOverLength: Float = Float.POSITIVE_INFINITY,
) {
    constructor(
        design: FormDesign,
        radius: Float,
        obstacles: List<Obstacle>,
        seed: Long,
        frontX: Float = 1f,
        legCount: Int = 0,
        frontAngle: Float = atan2(0f, if (frontX >= 0f) 1f else -1f),
    ) : this(
        plan = design.effectiveLife(),
        // What flies is borne by the air, whatever it has to stand on.
        motion = design.effectiveLife().effectiveMotion(design).let { if (flies(design, legCount)) it.copy(carry = MotionCarry.FLOAT) else it },
        radius = radius,
        world = obstacles,
        seed = seed,
        frontX = frontX,
        material = design.effectiveLife().effectiveMaterial(design),
        ground = design.world.ground,
        setting = design.world.setting,
        legCount = legCount,
        alive = isAlive(design),
        can = grounded(design, legCount),
        frontAngle = frontAngle,
        faceOff = faceOf(design)?.let { wrapAngle(it - frontAngle) } ?: 0f,
        long = BodyFront.long(design, frontAngle) && !showsItsSide(design),
        flyer = flies(design, legCount),
        rigid = rigid(design),
        answerOnNear = design.kind == DesignKind.OBJECT && design.effectiveLife().bond == null && design.effectiveLife().near.isEmpty() && design.effectiveLife().touch.isNotEmpty(),
        look = if (flies(design, legCount)) BodyBend.face(design, BodyFrame(frontAngle)) else null,
        manners = mannersOf(
            design.effectiveLife().effectiveTemper(), hasWings(design), legCount, BodyFront.long(design, frontAngle),
            design.world.ground == Ground.WATER || design.world.setting == Setting.WATER, design.effectiveLife().size,
        ),
        // Only one drawn from the side has a side to stand across with.
        standsAcross = abs(cos(frontAngle)) > 0.7f && BodyFront.long(design, frontAngle, if (legCount == 0) LEGLESS_ACROSS else ACROSS),
        living = living(design),
        wingedBody = hasWings(design) || design.nature.gait == Gait.FLY,
        thickOverLength = VoiceSounds.proportions(design.parts).thickOverLength,
        legOverLength = VoiceSounds.proportions(design.parts).legOverLength,
    )

    /** The obstacles as seen from its home. */
    private val obstacles = ArrayList(world)
    private val obstacleSources = ArrayList(world)
    private var obstacleHomeX = 0f
    private var obstacleHomeZ = 0f
    private val rollsOnParts = rigid && plan.rules.any { it.kind == ActKind.TURN && it.target.isNotEmpty() }
    private val player = LifePlayer(plan, radius = radius, obstacles = obstacles, initialHeading = frontAngle, motion = motion, alive = alive, seed = seed, can = can, faceOff = faceOff, long = long,
        wet = ground == Ground.WATER || setting == Setting.WATER || setting == Setting.UNDERWATER,
        meadow = ground == Ground.GRASS && setting != Setting.UNDERWATER,
        answerOnNear = answerOnNear, manners = manners, legs = legCount)
    init {
        // Until the meshes are measured, the footprint stands for the surface.
        if (alive) player.span = radius
        player.thing = rigid
        if (standsAcross && !rigid && !flyer) player.across = if (cos(frontAngle) >= 0f) ACROSS_TURN else -ACROSS_TURN
        player.legged = legCount > 0 || flyer
        player.headed = legCount > 0
    }
    /** How far the drawn surface reaches from the middle (IW-62). */
    var span: Float
        get() = player.span
        set(value) { if (alive) { drawnSpan = value; player.span = value * scale } }
    /** The farthest of the drawn surface forward, to the side and up (IW-63), and its [longest] measure (IW-66). */
    fun measured(front: Float, across: Float, top: Float, longest: Float = 0f, around: FloatArray? = null) {
        player.frame.around = around
        drawn[0] = front; drawn[1] = across; drawn[2] = top
        if (longest > 0f) drawnLongest = longest
        player.frame.front = front * scale; player.frame.across = across * scale; player.frame.top = top * scale
    }
    /** Visitor in the rendered shape's coordinates, for measuring hand clearance from its posed skin. */
    fun measureGap(bindings: Collection<PartRig.SkinBinding>, pivotX: Float, pivotZ: Float) {
        if (flight != null) keepAboveGround(bindings)
        val dx = lastHeadX - offsetX
        val dz = lastHeadZ - offsetZ
        if (!player.friendly || hypot(dx, dz) > span + 1f) {
            player.posedGap = Float.NaN
            return
        }
        val squash = squashY.coerceIn(0.6f, 1.45f)
        val width = scaleMul / kotlin.math.sqrt(squash)
        val c = cos(yaw); val s = sin(yaw)
        val x = (c * dx - s * dz) / width + pivotX
        val z = (s * dx + c * dz) / width + pivotZ
        val high = (lastHeadY - offsetY) / (scaleMul * squash)
        var nearest = Float.POSITIVE_INFINITY
        for (binding in bindings) {
            val posed = binding.outPos
            for (i in posed.indices step 3) {
                if (posed[i + 1] > high) continue
                val px = posed[i] - x; val pz = posed[i + 2] - z
                nearest = minOf(nearest, px * px + pz * pz)
            }
        }
        player.posedGap = kotlin.math.sqrt(nearest) * width
    }

    /**
     * A head comes down as far as the posed skin lets it: what still reaches into the ground, because the spine
     * cannot bend it up, holds the whole of it that much higher.
     */
    private fun keepAboveGround(bindings: Collection<PartRig.SkinBinding>) {
        var lowest = Float.POSITIVE_INFINITY
        for (binding in bindings) for (i in 1 until binding.outPos.size step 3) lowest = minOf(lowest, binding.outPos[i])
        if (!lowest.isFinite()) return
        val under = offsetY + lowest * scaleMul * squashY
        dip = if (under < 0f) dip - under else maxOf(0f, dip - minOf(under, DIP_EASE))
        if (under < 0f) offsetY -= under
    }
    private var dip = 0f

    /** A body that walks on legs: it goes where the motor wants, but only as its legs carry it (IW-106). */
    var walker: Walker? = null
    private var walked = false
    private var drawnSpan = radius
    private var drawnLongest = 2f * radius
    private val drawn = FloatArray(3)

    /** Its size against the drawing's: 1 on the paper, the real one once it has walked out (IW-66). */
    var scale = 1f; private set
    /** Life has begun: the world stands and the colours are in. */
    var stands = true
    /** How far its whole length winds, 0 to 1 (IW-191); the rig says so. */
    var longBody = 0f

    /** A being of a world just opened: it is first seen standing as it was drawn. */
    var firstSeen = false
    /** It may stand nearer than it was drawn, to be seen large enough; only the one the world was made for does. */
    var comesNearer = false
    private var seenSec = 0f
    private var shown = false
    val drawnShown: Boolean get() = shown
    var planningOpeningDescent = false
    var openingRetreat: RigDrive.DescentRetreat? = null
    var openingDescentTime = 0f; private set
    var openingGroundTime = 0f; private set
    private var openingMotorSec = 0f
    val retreating: Boolean get() = openingDescentTime < (openingRetreat?.end ?: 0f)
    private var retreatX = 0f
    private var retreatZ = 0f
    private var skinCenterX = 0f
    private var skinCenterY = Float.NaN
    private var skinCenterZ = 0f
    private var lookedBack = false
    /** Just set down elsewhere; whoever follows its path starts afresh. */
    var placed = false
    /** True while it still stands as drawn. */
    val holding: Boolean get() = firstSeen && seenSec < HOLD_SEC
    /** What lives in the air or floats hangs where it was drawn and waves there, until it sets out. */
    private val hovering: Boolean get() = firstSeen && !setsOut && alive && (flyer || motion.carry == MotionCarry.FLOAT)
    /** Its head has turned, and it may set out. */
    private val setsOut: Boolean
        get() = !firstSeen || (!planningOpeningDescent && !retreating && seenSec >= HOLD_SEC + HEAD_FIRST_SEC)

    /** The picture plane of the drawing is turned to the person, a little aside so that depth shows. */
    private fun showAsDrawn(headX: Float, headZ: Float) {
        shown = true
        val far = hypot(headX - homeX, headZ - homeZ)
        val wanted = max(NEAREST_FIRST, max(drawnLongest, drawn[2]) * DIST_PER_SIZE)
        if (comesNearer && alive && far > wanted) {
            val k = 1f - wanted / far
            startAt(homeX + (headX - homeX) * k, homeZ + (headZ - homeZ) * k)
        }
        val turn = if (cos(frontAngle) < -0.1f) -DEPTH_TURN else DEPTH_TURN
        player.show(frontAngle - atan2(headX - homeX, headZ - homeZ) + turn)
        // It is put there, it does not walk or trail there.
        walker?.reset(); walked = false
        placed = true
    }
    /** Its size once out; a long flyer is never smaller than makes it impressive. */
    private val stature = if (flyer && long) (plan.stature ?: LONG_FLYER).coerceIn(3f, 6f) else plan.stature
    private val grows = alive && stature != null
    private var walkSec = 0f
    /** Still on its way out of the drawing. */
    internal val emerging get() = grows && walkSec > 0f && walkSec < WALK_SEC
    /** Where its ground is now, from where it was drawn. */
    private var homeX = 0f
    private var homeZ = 0f
    private var goalX = 0f
    private var fromX = 0f
    private var fromZ = 0f
    private var goalZ = 0f
    private var goalScale = 1f

    private fun resize(k: Float) {
        scale = k
        player.resize(k)
        player.span = drawnSpan * k
        player.length = drawnLongest * k
        player.frame.scale = k
        player.frame.front = drawn[0] * k; player.frame.across = drawn[1] * k; player.frame.top = drawn[2] * k
    }

    private var run: InkRun? = null
    /** Runs along [line] (world metres) to its end near the person; what never leaves its place stays. */
    fun follow(gait: Gait, line: InkLine, personX: Float, personZ: Float): Boolean {
        run = InkRun.of(gait, line, offsetX, offsetZ, personX, personZ, pace = 1f, turn = 3f, keepOff = LED_KEEP_OFF)
        if (run == null) player.leadEnd()
        return run != null
    }

    /** One smooth move out of the drawing: it comes to its own size on the way to its place before the person. */
    private fun walkOut(dt: Float, headX: Float, headZ: Float) {
        if (walkSec == 0f) {
            fromX = homeX; fromZ = homeZ
            // The one the world was made for is never too small to be made out.
            val size = if (comesNearer) max(stature!!, SMALLEST_SEEN) else stature!!
            goalScale = (size / drawnLongest.coerceAtLeast(0.1f)).coerceIn(0.05f, if (flyer) 6f else 3f)
            if (comesNearer) goalScale = maxOf(goalScale, openingRetreat?.visibleScale ?: 0f)
            if (openingRetreat == null) {
                // Where it will stand: far enough for its own size, near enough to be well seen.
                resize(goalScale)
                // A small one stands nearer than it would like to be approached, or it is hardly seen (IW-68).
                val room = if (stature < SMALL) player.relation.dare(player.minHeadDist) else player.relation.keep(player.minHeadDist, player.span)
                // A big one stands at least its own length off, or it would step back as soon as it is out.
                val long = if (stature >= LifePlayer.BIG_STATURE) drawnLongest * goalScale + 0.3f else 0f
                // A small one rests with its near side where it is seen whole, not only its middle.
                val whole = player.comeDist(headX, headZ) + if (stature < SMALL) drawnLongest * goalScale * 0.5f else 0f
                val away = maxOf(HOME_NEAR + HOME_PER_METRE * stature, room + 0.2f, long, whole)
                resize(1f)
                val d = hypot(headX, headZ).coerceAtLeast(1e-3f)
                goalX = headX - headX / d * away
                goalZ = headZ - headZ / d * away
            }
        }
        walkSec = minOf(WALK_SEC, walkSec + dt)
        val p = walkSec / WALK_SEC
        val s = p * p * (3f - 2f * p)
        if (openingRetreat == null) {
            val x = fromX + (goalX - fromX) * s; val z = fromZ + (goalZ - fromZ) * s
            player.carry(x - homeX, z - homeZ)
            homeX = x; homeZ = z
        }
        resize(Math.pow(goalScale.toDouble(), s.toDouble()).toFloat())
    }
    /** True while it is close up against the person on purpose. */
    val hop: Float get() = player.hop
    val performing: Boolean get() = player.performing
    val acting: Boolean get() = player.acting
    /** What it is showing of what it can, or showed last (IW-195). */
    val feat get() = player.feat
    val showing: Boolean get() = player.showing
    /** It has gone to its place, turned to them and had its first show. */
    val settled: Boolean get() = lookedBack && (!alive || player.firstShowOver)
    val galloping: Boolean get() = player.galloping
    val contact: Boolean get() = player.relation.contact
    val trust: Float get() = player.relation.trust
    val word get() = player.relation.word
    val situation get() = player.relation.situation
    /** It lives in the air, from its way out of the drawing on: it never takes to its legs. */
    val flies: Boolean get() = flyer
    /** The path its head flies and its body follows; null on the ground. */
    var flight: Flight? = null; private set
    /** The head at rest in the frame whose +x is the front, in drawing units; the rig knows it from the spine. */
    val nose = floatArrayOf(Float.NaN, 0f, 0f)
    private val spot = FloatArray(3)

    /**
     * Where the body is [s] drawing units behind the head, in that same frame and units, from the head: (-s, 0, 0) on a
     * straight level flight. It never goes below the ground the body left.
     */
    fun behind(s: Float, out: FloatArray) {
        val f = flight ?: run { out[0] = -s; out[1] = 0f; out[2] = 0f; return }
        val k = scaleMul.coerceAtLeast(0.05f)
        // Never into the ground: where the head is low, what is behind it stays up.
        val need = -(offsetY + (look?.low ?: 0f) * k)
        val share = (s * k / f.face.coerceAtLeast(0.2f)).coerceIn(0f, 1f)
        val least = if (need > 0f) need * share * share * (3f - 2f * share) else min(0f, -offsetY)
        f.behind(s * k, spot)
        val dx = spot[0] - f.x; val dz = spot[2] - f.z
        out[0] = (dx * cos(f.heading) + dz * sin(f.heading)) / k
        out[1] = max(spot[1] - f.y, least) / k
        out[2] = (-dx * sin(f.heading) + dz * cos(f.heading)) / k
    }

    /** From the walk out of the drawing straight into the air, without a jump: the flight takes the head from where it is. */
    private fun fly(dt: Float, head: FloatArray?) {
        val k = (player.scaleMul * scale).coerceAtLeast(0.05f)
        // The rig gives the head end of the spine to a long body only; a long body can lift the rest of itself.
        if (nose[0].isNaN()) { nose[0] = drawn[0]; nose[1] = drawn[2] * 0.6f; chainless = true }
        // The head may come down until it, or without a spine to lift the rest until anything, touches the ground.
        val sink = look?.let { if (chainless) it.low else it.headLow } ?: 0f
        val f = flight ?: Flight(drawnLongest * scale, plan.effectiveTemper()).also {
            val h = player.heading
            it.visits = !rigid
            it.start(
                offsetX + (nose[0] * cos(h) - nose[2] * sin(h)) * k, nose[1] * k,
                offsetZ + (nose[0] * sin(h) + nose[2] * cos(h)) * k, h,
            )
            flight = it
        }
        f.keep(longBody)
        f.hang = nose[1] * k
        f.tall = drawn[2] * k
        f.wide = drawnLongest * scale
        f.floor = (nose[1] - sink) * k + dip
        look?.let {
            f.eyeUp = (it.eyeY - nose[1]) * k
            f.eyeAhead = (it.eyeX - nose[0]) * k
            f.face = it.size * k
            f.snout = max(0f, drawn[0] - it.eyeX) * k
            f.low = it.low * k
        }
        if (waits) f.hover(dt)
        else f.step(
            dt, head != null, head?.get(0) ?: 0f, head?.get(1) ?: 0f, head?.get(2) ?: 0f, homeX, homeZ,
            head?.getOrNull(3) ?: 0f, head?.getOrNull(4) ?: 0f,
        )
        // A rigid subject can drift through the air while keeping the facing of its drawing.
        val shown = if (rigid) player.heading else f.heading
        offsetX = f.x - (nose[0] * cos(shown) - nose[2] * sin(shown)) * k
        offsetZ = f.z - (nose[0] * sin(shown) + nose[2] * cos(shown)) * k
        offsetY = max(dip - sink * k, f.y - nose[1] * k)
        yaw = wrapAngle(frontAngle - shown)
        pitchDeg = f.bank * cos(frontAngle) * RAD_TO_DEG
        rollDeg = f.bank * sin(frontAngle) * RAD_TO_DEG
        rollSpinDeg = 0f
        tiltX = 0f; tiltZ = 0f
        scaleMul = k
        squashY = 1f
        // Hovering for its signs, its head turns to who is there.
        val off = if (waits && head != null) wrapAngle(atan2(head[2] - f.z, head[0] - f.x) - f.heading).coerceIn(-NECK, NECK) else 0f
        headYaw += (-off - headYaw) * (1f - exp(-3f * dt))
        speedNow = f.speed
        isActive = true
        beat = nextBeat(dt)
    }
    /** The beat of its wings, slower the longer it is. */
    private fun nextBeat(dt: Float) = (beat + dt * BEATS * effTempo / sqrt(max(1f, drawnLongest * scale))) % 1f
    private var beat = 0f
    private var chainless = false

    // In the air the flight shapes the body: it does not rear, curl or coil as it would on the ground.
    val rise: Float get() = if (rigid || flight != null) 0f else player.rise
    val peer: Float get() = if (flight != null) 0f else player.peer
    val curl: Float get() = if (rigid || flight != null) 0f else player.curl
    private val soundEmitter = MotionSoundEmitter(plan.size, legCount, motion, ground, setting)
    private var lastSec = Float.NaN
    private var lastHeadY = 1.65f
    private var lastHeadX = FAR
    private var lastHeadZ = 0f
    private var idleCallTimer = SoundTuning.IDLE_CALL_GAP_SEC
    private var openedHeard = false
    private var wasNear = false
    private var touchCallPending = false
    private var lastTouchEvent: Any? = null

    val own get() = player.own
    /** What the answer says this body is able to do (IW-50). */
    val can get() = player.can
    val mood: String get() = plan.mood
    /** Chosen once, when the being is mounted. Sign, mouth, sound and roar strength read this and do not choose again. */
    val call: MountedVoice = VoiceSounds.mount(
        plan.voice,
        plan.size,
        legCount,
        wingedBody || flyer,
        setting == Setting.WATER || setting == Setting.UNDERWATER,
        living,
        thickOverLength,
        legOverLength,
    )
    val voice: LifeVoice get() = call.voice
    val size: Float get() = plan.size
    val canMove: Boolean get() = plan.moves || plan.motion != null || (alive && plan.stature != null)

    var offsetX = 0f; private set
    var offsetY = 0f; private set
    var offsetZ = 0f; private set
    var yaw = 0f; private set
    var pitchDeg = 0f; private set
    var rollDeg = 0f; private set
    /** How far [pitchDeg] and [rollDeg] tip it without meaning to, in radians; a head on a neck stays level against it. */
    var tiltX = 0f; private set
    var tiltZ = 0f; private set
    /** The most the drawing's body may tip without meaning to ([BodyBend.room]). */
    var tiltRoom = Float.MAX_VALUE
    var rollSpinDeg = 0f; private set
    var scaleMul = 1f; private set
    var squashY = 1f; private set
    /** How far head and eyes are turned, in radians about the up axis. */
    var headYaw = 0f; private set
    var speedNow = 0f; private set
    val long: Boolean get() = player.long
    /** It rests with its body across and turns only its head to the person. */
    val restsAcross: Boolean get() = !player.across.isNaN()
    /** What it is doing with the person just now, if anything. */
    internal val bondWord get() = player.relation.word
    val tip: Float get() = if (rigid) 0f else if (flight != null) 0f else player.tip
    val lean: Float get() = if (rigid) 0f else if (flight != null) 0f else player.lean
    val spread: Float get() = if (rigid) 0f else player.spread
    var worldFx: LifeAction? = null; private set
    /** The shower now asked of the world is the one the person chose. */
    val showerChosen: Boolean get() = player.showerChosen
    var isActive = false; private set
    val cyclePhase: Float get() = if (flight != null || hovering) beat else player.cyclePhase
    val effSpring: Float get() = player.effSpring
    val effTempo: Float get() = player.effTempo
    val duty: Float get() = player.duty
    val effStride: Float get() = player.effStride
    val posture: Posture get() = if (flight != null) Posture.DRAWN else player.posture
    val postureAmount: Float get() = if (flight != null) 0f else player.postureAmount
    val altitude: Float get() = if (flight != null) offsetY else player.altitude
    val keepsAliveAtRest: Boolean get() = motion.carry == MotionCarry.FLOAT || motion.wave > 0.15f
    val isAirborne: Boolean get() = flight != null || hovering || player.isAirborne
    /** How near the person is, as the body takes it (IW-57). */
    val stage get() = player.mind.stage
    val reachEdge: Float get() = player.reachEdge
    val nearEdge: Float get() = player.nearEdge
    val noticeEdge: Float get() = player.noticeEdge
    /** Gain multiplier for the call returned by [advance] (`1.0` touch, `0.62` near, `0.50` idle). */
    var lastCallGainScale: Float
        get() = call.gain
        private set(value) { call.gain = value }
    /** Live mouth openness in `0..1` driven by calls from [Mind], touch, and [VoiceSounds] (IW-99d). */
    var mouthOpen = 0f; private set

    /** One curve still running. A new call adds its own; it does not clear the ones already open. */
    private class RunningMouth(
        var elapsed: Float,
        val duration: Float,
        val pulses: Int,
        val strength: Float,
    )
    private val runningMouths = ArrayList<RunningMouth>(4)

    private var untoldTouches = 0
    private var toldSec = Float.NaN

    /** Tells the story of the visit what is seen of it now; nothing before it has come. */
    fun tell(story: StoryLog.Recorder) {
        if (!stands || (firstSeen && !shown) || lastSec.isNaN()) return
        val dt = if (toldSec.isNaN()) 0.02f else (lastSec - toldSec).coerceIn(0f, 0.1f)
        toldSec = lastSec
        while (untoldTouches > 0) {
            untoldTouches--
            story.recordTouch(player, lastHeadX, lastHeadZ, offsetX, offsetZ)
        }
        story.sample(player, lastHeadX, lastHeadZ, dt, offsetX, offsetY, offsetZ, aloft = flight != null)
    }

    fun touch(@Suppress("UNUSED_PARAMETER") nowSec: Float, headX: Float, headZ: Float) {
        if (stands) untoldTouches++
        endHold()
        answering = true
        touchCallPending = true
        player.triggerTouch(headX, headZ)
    }

    fun forwardTouch(event: Any?, @Suppress("UNUSED_PARAMETER") atSec: Float, head: FloatArray?) {
        if (event != null && event !== lastTouchEvent) {
            lastTouchEvent = event
            if (stands) untoldTouches++
            endHold()
            answering = true
            (event as? TouchEvent)?.let { player.feel(it.x - homeX, it.z - homeZ) }
            touchCallPending = !player.stroked
        }
        player.forwardTouch(event, head?.getOrNull(0) ?: FAR, head?.getOrNull(2) ?: 0f)
    }

    /** One points at ([x], [z]) in the world, or no more where [x] is null. */
    fun point(x: Float?, z: Float) { if (x == null) player.pointGone() else player.point(x - homeX, z - homeZ) }

    /** A hand moves over it at ([x], [z]): false where that is beside it. */
    fun stroke(x: Float, z: Float): Boolean {
        if (hypot(x - offsetX, z - offsetZ) > player.frame.radius + STROKE_NEAR) return false
        endHold()
        answering = true
        player.stroke(x - homeX, z - homeZ)
        return true
    }

    /** One body step asked for by a rule (IW-43). */
    fun play(step: LifeStep) {
        endHold()
        answering = true
        player.play(listOf(step), lastHeadX, lastHeadZ)
    }

    /** What the person chose from its signs; null only ends what it is doing. */
    fun choose(step: LifeStep?) {
        endHold()
        run = null
        player.leadEnd()
        player.choose(listOfNotNull(step), lastHeadX, lastHeadZ)
    }

    /** Its signs are out: it stays where it is, breathes and attends, and then goes on with what it did. */
    var waiting = false
    /** Touched or called meanwhile, it answers first. */
    private var answering = false
    private val waits get() = waiting && !answering

    /**
     * The box about the body where it flies now, which bends along its path and is not the box of the drawing:
     * least x, y, z, then most. Null on the ground.
     */
    fun airBox(): FloatArray? {
        val f = flight ?: return null
        val long = drawnLongest * scale
        val wide = max(drawn[1] * scale, long * 0.1f)
        val low = nose[1] * scaleMul
        val high = max(drawn[2] * scale - low, wide)
        val box = floatArrayOf(f.x, f.y, f.z, f.x, f.y, f.z)
        val at = FloatArray(3)
        for (i in 1..AIR_SAMPLES) {
            f.behind(long * i / AIR_SAMPLES, at)
            for (a in 0..2) { box[a] = min(box[a], at[a]); box[a + 3] = max(box[a + 3], at[a]) }
        }
        box[0] -= wide; box[1] -= low; box[2] -= wide
        box[3] += wide; box[4] += high; box[5] += wide
        return box
    }

    /** Whoever touches it has seen it. */
    private fun endHold() { seenSec = max(seenSec, HOLD_SEC + HEAD_FIRST_SEC) }

    /** Takes [x], [z] as the place where it is at home, before it is first seen. */
    fun startAt(x: Float, z: Float) {
        homeX = x; homeZ = z; offsetX = x; offsetZ = z
    }

    /** The ground body bends away from its drawn pivot. Move the life's anchor with its skin. */
    fun followOpeningSkin(x: Float, y: Float, z: Float) {
        val dx = x - skinCenterX
        val dz = z - skinCenterZ
        homeX += dx; homeZ += dz
        offsetX += dx; offsetZ += dz
        skinCenterX = x; skinCenterY = y; skinCenterZ = z
    }

    /** Where the touch volume sits above the floor, accounting for a body that has lain down. */
    fun touchHeight(drawnY: Float): Float = offsetY + if (skinCenterY.isFinite()) skinCenterY else drawnY * scale

    private fun refreshObstacles() {
        val moved = homeX != obstacleHomeX || homeZ != obstacleHomeZ
        val shifted = homeX != 0f || homeZ != 0f
        // Companion stages can replace obstacles in the same list as their neighbors move.
        for (i in world.indices) {
            val source = world[i]
            if (i >= obstacleSources.size) {
                obstacleSources.add(source)
                obstacles.add(if (shifted) source.from(homeX, homeZ) else source)
            } else if (moved || source !== obstacleSources[i]) {
                obstacleSources[i] = source
                obstacles[i] = if (shifted) source.from(homeX, homeZ) else source
            }
        }
        while (obstacleSources.size > world.size) {
            obstacleSources.removeAt(obstacleSources.lastIndex)
            obstacles.removeAt(obstacles.lastIndex)
        }
        obstacleHomeX = homeX; obstacleHomeZ = homeZ
    }

    fun reset() {
        player.reset()
        walker?.reset()
        flight = null; beat = 0f; dip = 0f
        walked = false
        seenSec = 0f; shown = false; lookedBack = false
        planningOpeningDescent = false; openingRetreat = null; openingDescentTime = 0f; retreatX = 0f; retreatZ = 0f
        openingGroundTime = 0f
        openingMotorSec = 0f
        skinCenterX = 0f; skinCenterY = Float.NaN; skinCenterZ = 0f
        soundEmitter.reset()
        walkSec = 0f; homeX = 0f; homeZ = 0f; resize(1f)
        refreshObstacles()
        offsetX = 0f; offsetY = 0f; offsetZ = 0f
        yaw = 0f; pitchDeg = 0f; rollDeg = 0f; rollSpinDeg = 0f; scaleMul = 1f; squashY = 1f; speedNow = 0f; headYaw = 0f; tiltX = 0f; tiltZ = 0f
        worldFx = null; lastSec = Float.NaN
        isActive = false
        idleCallTimer = SoundTuning.IDLE_CALL_GAP_SEC
        wasNear = false
        touchCallPending = false
        lastTouchEvent = null
        waiting = false; answering = false
        lastCallGainScale = 1f
        mouthOpen = 0f
        runningMouths.clear()
    }

    /** The way its feet step, against its nose. */
    val travel: Float get() = player.travel

    fun atHome(): Boolean = hypot(player.posX, player.posZ) < CreatureNumbers.REACH_EPS

    /** The gesture in the walker's own terms: heights in drawing units, told by the body's own height. */
    private fun show(walker: Walker) {
        val kind = player.gesture
        val e = player.gestureAmount
        val tall = if (drawn[2] > 0f) drawn[2] else 2f * walker.spec.legLength
        val swing = sin(player.gestureProgress * 6f * PI.toFloat())
        var front = 0f
        var rear = 0f
        var side = 0f
        var head = 0f
        when (kind) {
            LifeAction.CROUCH, LifeAction.FLATTEN -> { front = -tall / 3f * e; head = 0.5f * e }
            LifeAction.LIE_DOWN -> { front = -tall / 3f * e; rear = -tall / 4f * e }
            LifeAction.STRETCH -> { front = tall / 8f * e; rear = tall / 8f * e; head = -0.6f * e }
            // Legs cannot stretch: it draws itself up by sitting back, chest out and head high.
            LifeAction.SWELL, LifeAction.SPREAD -> { front = tall / 12f * e; rear = -tall / 5f * e; head = -0.8f * e }
            LifeAction.NOD -> head = 0.8f * e * kotlin.math.abs(sin(player.gestureProgress * 2f * PI.toFloat()))
            LifeAction.SWAY -> side = 0.16f * tall * e * sin(player.gestureProgress * 4f * PI.toFloat())
            LifeAction.SHAKE -> side = 0.06f * tall * e * sin(player.gestureProgress * 12f * PI.toFloat())
            LifeAction.HOP -> rear = tall / 8f * e * swing
            else -> Unit
        }
        val low = player.bashful
        // Each bound of a run throws one end up after the other; one that only stands shifts its weight.
        walker.gestureFront = front - tall / 6f * low + tall / 9f * player.boundFront
        walker.gestureRear = rear + tall / 9f * player.boundRear
        side += tall / 60f * player.shifting
        // A sway turns the trunk about its rear end: the farthest part moves as far as the gesture says, not more, or a
        // short trunk would whip a long beak or tail round.
        val t = walker.spec.trunk
        val span = abs(t[t.size - 3] - t[0])
        walker.gestureSide = side * span / maxOf(span, drawnLongest, 1e-3f)
        walker.gestureHead = head + 0.45f * low
    }

    /** See [LifePlayer.gathered]. */
    val gathered: Float get() = player.gathered

    /** How wide wings are held open for a gesture, 0 to 1. */
    val wings: Float get() = if (flight == null && player.gesture == LifeAction.SPREAD) player.gestureAmount.coerceAtLeast(0f) else 0f

    /** The legs carry the body to where the motor is. It is never scaled or squashed and stays level on its feet. */
    private fun walk(walker: Walker, dt: Float) {
        val aloft = player.altitude > GROUNDED_ALTITUDE || player.hop > GROUNDED_HOP
        val word = player.relation.word
        // Somebody it could not get away from in time: it ducks.
        val stand = when {
            player.pressed -> Stand.CROUCH
            // On its way out it stays on its feet, whatever it was about to act.
            player.givingWay -> Stand.UP
            word == BondWord.SIT || word == BondWord.GROOM || word == BondWord.SCRATCH -> Stand.SIT
            word == BondWord.LIE || word == BondWord.SLEEP -> Stand.LIE
            word == BondWord.STALK || word == BondWord.POUNCE -> Stand.CROUCH
            player.posture == Posture.REAR && player.postureAmount > 0.3f -> Stand.REAR
            player.gesture != null -> Stand.UP
            player.posture == Posture.FLAT && player.postureAmount > 0.3f -> Stand.LIE
            else -> Stand.UP
        }
        val urgent = when {
            word == BondWord.LUNGE || player.galloping -> 2
            player.givingWay || (player.performing && player.speedNow > 1.2f) -> 1
            else -> 0
        }
        // The head keeps looking where the motor looks, although the body may still be turning.
        val behind = wrapAngle(player.heading - walker.heading).coerceIn(-1f, 1f)
        walked = true
        show(walker)
        walker.step(
            dt, offsetX, offsetZ, player.heading, scale, urgent, stand, (headYaw - behind).coerceIn(-NECK, NECK), aloft,
            stones = world, retreat = player.givingWay || player.pressed,
            may = { nx, nz ->
                player.mayStep(
                    nx - homeX, nz - homeZ, lastHeadX - homeX, lastHeadZ - homeZ,
                    walker.x - homeX, walker.z - homeZ, yielding = player.clearingVisitor,
                )
            },
        )
        offsetX = walker.x
        offsetZ = walker.z
        // Only what is over the threshold lifts it: switched on whole, the height would be a jump of one frame.
        offsetY = max(0f, player.altitude - GROUNDED_ALTITUDE) + max(0f, player.hop - GROUNDED_HOP)
        yaw = wrapAngle(frontAngle - walker.heading)
        pitchDeg = 0f; rollDeg = 0f; rollSpinDeg = 0f; tiltX = 0f; tiltZ = 0f
        scaleMul = scale
        squashY = 1f
        speedNow = walker.speed
        isActive = true
    }

    fun advance(
        timeSec: Float,
        head: FloatArray?,
        onMotionSound: ((MotionSoundEvent) -> Unit)? = null,
    ): Boolean {
        // Transition frames still evaluate visible breathing, but do not advance the motor or its timers.
        val dt = if (!stands || lastSec.isNaN()) 0f else (timeSec - lastSec).coerceIn(0f, 0.05f)
        lastSec = if (stands) timeSec else Float.NaN
        val headX = head?.getOrNull(0) ?: FAR
        val headZ = head?.getOrNull(2) ?: 0f

        lastHeadX = headX; lastHeadZ = headZ
        lastHeadY = head?.getOrNull(1) ?: 1.65f
        val prevX = offsetX; val prevZ = offsetZ
        // The first frame only measures the meshes; it is shown from the second on.
        if (firstSeen && !shown && head != null && dt > 0f) showAsDrawn(headX, headZ)
        if (shown) openingGroundTime += dt
        val retreat = openingRetreat
        if (retreat != null && openingDescentTime < retreat.end && dt > 0f) {
            openingDescentTime = minOf(retreat.end, openingDescentTime + dt)
            val shift = retreat.shift(openingDescentTime).coerceAtLeast(0f)
            val x = retreat.nx * shift
            val z = retreat.nz * shift
            homeX += x - retreatX
            homeZ += z - retreatZ
            retreatX = x
            retreatZ = z
        }
        if (firstSeen && stands && head != null) seenSec += dt
        val held = holding
        // Once it has gone to its place it turns to them; what does not grow gets a moment to set out first.
        if (firstSeen && !lookedBack && setsOut && (!grows || walkSec >= WALK_SEC)) {
            lookedBack = true
            player.lookBackOnce(if (grows) 0f else WALK_SEC)
            // What lives in the air shows that all along.
            if (!flyer) player.firstSight()
        }
        if (answering && !player.stepping) answering = false
        player.waiting = waits
        if (!waits && grows && setsOut && (stands || walker != null) && head != null && walkSec < WALK_SEC && dt > 0f) walkOut(dt, headX, headZ)
        val guided = planningOpeningDescent || retreating
        // The guided body uses its planned path. Refresh the motor's obstacle frame when it resumes.
        if (!guided) refreshObstacles()
        player.own?.worldSec = timeSec
        walker?.let {
            // Use the breadth of its current stance to time the step out of the way.
            val turn = if (walked) kotlin.math.abs(wrapAngle(player.heading - it.heading)) else 0f
            val width = player.passingBreadth() + PERSON
            player.headStartSec = (it.clearSec(width, BRISK) + it.turnSec(turn)).coerceAtMost(player.noticeEdge / BRISK)
            // Only once it has stood somewhere.
            if (walked) player.stands(it.x - homeX, it.z - homeZ, it.heading, it.spec.legLength * scale)
        }
        player.lookX = head?.getOrNull(3) ?: 0f
        player.lookZ = head?.getOrNull(4) ?: 0f
        run?.takeUnless { waits }?.let {
            it.step(dt, homeX + player.posX, homeZ + player.posZ, player.heading)
            if (it.resting) { run = null; player.leadEnd() } else player.lead(it.aimX - homeX, it.aimZ - homeZ)
        }
        if (!held && !guided) {
            val motorDt = if (retreat != null) {
                openingMotorSec = minOf(0.5f, openingMotorSec + dt)
                dt * TouchNumbers.ease(openingMotorSec / 0.5f)
            } else dt
            player.advance(motorDt, headX - homeX, headZ - homeZ)
        }
        if (hovering) beat = nextBeat(dt)
        val moved = hypot(player.posX + homeX - prevX, player.posZ + homeZ - prevZ)
        speedNow = player.speedNow
        isActive = moved > 1e-4f || player.isMoving || (keepsAliveAtRest && canMove)
        // Turning the head by d in heading is turning it by -d about the up axis.
        headYaw = -player.lookYaw
        offsetX = homeX + player.posX
        offsetZ = homeZ + player.posZ
        // In the air the flight says where it is, not the ground motor.
        offsetY = player.offsetY
        yaw = wrapAngle(frontAngle - player.heading)
        // A flank leans about the way the body faces, whichever way it was drawn.
        pitchDeg = (player.pitchRad + player.flankRad * cos(frontAngle)) * RAD_TO_DEG
        rollDeg = (player.rollRad + player.flankRad * sin(frontAngle)) * RAD_TO_DEG
        rollSpinDeg = player.rollSpinRad * RAD_TO_DEG
        // What it may not tip is taken off the whole body.
        val far = hypot(player.carriedPitch, player.carriedRoll)
        val keep = if (far > tiltRoom) tiltRoom / far else 1f
        tiltX = player.carriedPitch * keep
        tiltZ = player.carriedRoll * keep
        pitchDeg -= player.carriedPitch * (1f - keep) * RAD_TO_DEG
        rollDeg -= player.carriedRoll * (1f - keep) * RAD_TO_DEG
        scaleMul = player.scaleMul * scale
        squashY = player.squashY
        worldFx = player.worldFx
        if (flyer && (flight != null || (if (grows) walkSec >= WALK_SEC else stands && setsOut))) fly(dt, head) else walker?.let { walk(it, dt) }
        // It breathes while it stands to be looked at.
        if (held && alive && !rigid) squashY = 1f + BREATH * sin(timeSec * 2f * PI.toFloat() / BREATH_SEC)
        if (rigid) { pitchDeg = 0f; rollDeg = 0f; squashY = 1f; tiltX = 0f; tiltZ = 0f }
        // What has wheels of its own rolls on them; a thing that is one wheel still rolls as a whole.
        if (rollsOnParts) rollSpinDeg = 0f

        if (onMotionSound != null) {
            soundEmitter.update(dt, player.cyclePhase, player.offsetY, player.rollSpinRad, player.speedNow, player.effSpring, onMotionSound)
        }

        // Calls: touch ALWAYS (prompt within 0.15s), near softly, idle rarely. A living being also calls as it appears.
        val hasVoice = !call.silent
        var called = false
        if (touchCallPending || player.callNow) {
            touchCallPending = false
            idleCallTimer = SoundTuning.IDLE_CALL_GAP_SEC
            lastCallGainScale = 1f
            called = true
        } else {
            val distToHead = hypot(headX - offsetX, headZ - offsetZ)
            val isNear = distToHead < 2.8f
            if (isNear && !wasNear && hasVoice) {
                wasNear = true
                lastCallGainScale = SoundTuning.NEAR_CALL_GAIN
                called = true
            } else {
                if (!isNear) wasNear = false
                if (hasVoice && player.atHome) {
                    idleCallTimer -= dt
                    if (idleCallTimer <= 0f) {
                        idleCallTimer = SoundTuning.IDLE_CALL_GAP_SEC
                        lastCallGainScale = SoundTuning.IDLE_CALL_GAIN
                        called = true
                    }
                }
            }
        }
        if (shown && !openedHeard) {
            openedHeard = true
            if (call.offersItself && !called) {
                lastCallGainScale = 1f
                called = true
                idleCallTimer = SoundTuning.IDLE_CALL_GAP_SEC
            }
        }
        if (called) beginMouthCall(lastCallGainScale)
        advanceMouthCall(dt)
        return called
    }

    /**
     * One rule. Each call keeps the curve it asked for, and the trunk's curve when that differs. A frame's mouth is
     * the larger of the curves still open. Nothing is thrown away, and nothing is keyed to one family or one moment.
     */
    private fun beginMouthCall(gainScale: Float) {
        fun speedOf(cue: SoundCue?) = (cue?.speed ?: 1f).coerceIn(0.6f, 1.8f)
        fun lasting(baseSec: Float, speed: Float) = (baseSec / speed).coerceIn(0.32f, 1.35f)
        val mindBoost = when {
            player.mind.rushed -> 1.15f
            player.mind.character == Character.BOLD -> 1.08f
            player.mind.character == Character.SHY -> 0.84f
            else -> 1.0f
        }
        val strength = (gainScale * mindBoost).coerceIn(0.45f, 1.0f)
        val askedCue = VoiceSounds.callCue(call, plan.size, gainScale)
        val (askBase, askPulses) = askedBeats(askedCue?.event)
        val askDur = lasting(askBase, speedOf(askedCue))
        hear(askDur, askPulses, strength)
        val trunkCue = trunkEvent(plan.voice.family)?.let { VoiceSounds.callCue(plan.voice, plan.size, gainScale) }
        val (trunkBase, trunkPulses) = trunkBeats(plan.voice.family)
        val trunkDur = lasting(trunkBase, speedOf(trunkCue))
        if (trunkDur != askDur || trunkPulses != askPulses) hear(trunkDur, trunkPulses, strength)
    }

    private fun hear(duration: Float, pulses: Int, strength: Float) {
        if (duration <= 0f) return
        runningMouths.add(RunningMouth(0f, duration, pulses, strength))
    }

    private fun advanceMouthCall(dt: Float) {
        var open = 0f
        var i = runningMouths.lastIndex
        while (i >= 0) {
            val m = runningMouths[i]
            m.elapsed += dt
            if (m.elapsed >= m.duration) runningMouths.removeAt(i)
            else open = max(open, openness(m))
            i--
        }
        mouthOpen = open.coerceIn(0f, 1f)
    }

    private fun openness(m: RunningMouth): Float {
        val u = (m.elapsed / m.duration).coerceIn(0f, 1f)
        val attack = ((u / CALL_ATTACK).coerceIn(0f, 1f)).let { it * it * (3f - 2f * it) }
        val release = (((1f - u) / 0.22f).coerceIn(0f, 1f)).let { it * it * (3f - 2f * it) }
        val carrier = if (m.pulses == 2) {
            0.52f + 0.48f * abs(sin(u * 2f * PI.toFloat()))
        } else {
            0.82f + 0.18f * sin(u * PI.toFloat())
        }
        return attack * release * carrier * m.strength
    }

    private fun trunkBeats(family: VoiceFamily): Pair<Float, Int> = when (family) {
        VoiceFamily.CHIRP, VoiceFamily.SQUEAK -> 0.50f to 2
        VoiceFamily.BARK -> 0.46f to 2
        VoiceFamily.MEOW, VoiceFamily.HISS, VoiceFamily.NEIGH -> 0.72f to 1
        VoiceFamily.ROAR, VoiceFamily.GROWL, VoiceFamily.MOO -> 0.94f to 1
        else -> PLAIN_CALL_SEC to 1
    }

    private fun askedBeats(event: SoundEvent?): Pair<Float, Int> = when (event) {
        SoundEvent.VOICE_BIRD, SoundEvent.VOICE_SQUEAK, SoundEvent.VOICE_CROAK -> 0.50f to 2
        SoundEvent.VOICE_BLEAT, SoundEvent.VOICE_DOG -> 0.46f to 2
        SoundEvent.VOICE_CAT, SoundEvent.VOICE_HISS, SoundEvent.VOICE_HORSE -> 0.72f to 1
        SoundEvent.VOICE_ROAR, SoundEvent.VOICE_GROWL, SoundEvent.VOICE_COW -> 0.94f to 1
        else -> PLAIN_CALL_SEC to 1
    }

    /** Families the trunk gave a sound. Any other keeps the plain pace, as that trunk did when it had no cue. */
    private fun trunkEvent(family: VoiceFamily): SoundEvent? = when (family) {
        VoiceFamily.MEOW -> SoundEvent.VOICE_CAT
        VoiceFamily.BARK -> SoundEvent.VOICE_DOG
        VoiceFamily.CHIRP -> SoundEvent.VOICE_BIRD
        VoiceFamily.NEIGH -> SoundEvent.VOICE_HORSE
        VoiceFamily.MOO -> SoundEvent.VOICE_COW
        VoiceFamily.ROAR -> SoundEvent.VOICE_ROAR
        VoiceFamily.GROWL -> SoundEvent.VOICE_GROWL
        VoiceFamily.HISS -> SoundEvent.VOICE_HISS
        VoiceFamily.SQUEAK -> SoundEvent.VOICE_SQUEAK
        VoiceFamily.BELL -> SoundEvent.CHIME
        VoiceFamily.WOOD -> SoundEvent.FX_WOOD
        VoiceFamily.STRING -> SoundEvent.GUQIN_PLUCK
        VoiceFamily.WATER -> SoundEvent.BUBBLE
        VoiceFamily.WIND -> SoundEvent.FX_WHOOSH
        else -> null
    }

    companion object {
        private const val AIR_SAMPLES = 8
        /** A person's easy walk, in m/s. */
        private const val BRISK = 1.2f
        const val STROKE_NEAR = 0.3f
        /** The mouth of a call with no family of its own, in seconds, and the part of a call in which it opens. */
        private const val PLAIN_CALL_SEC = 0.58f
        private const val CALL_ATTACK = 0.14f
        /** Half the breadth of a person and how far a neck turns. */
        private const val PERSON = 0.3f
        private const val NECK = 1.2f
        /** Metres a frame: how fast it comes down again once nothing reaches into the ground. */
        private const val DIP_EASE = 0.003f
        /** So high in the air or in a hop, in metres, a walker still has its feet on the ground. */
        private const val GROUNDED_ALTITUDE = 0.05f
        private const val GROUNDED_HOP = 0.12f
        const val FAR = 7f
        const val WALK_SEC = 3f
        /** How long it stands as drawn, and how long its head then turns before it sets out. */
        const val HOLD_SEC = 4f
        private const val HEAD_FIRST_SEC = 1f
        /** About 15 degrees: enough for depth, little enough that the outline stays. */
        private const val DEPTH_TURN = 0.26f
        /** At this many times its longer side it fills about two fifths of a view a right angle wide. */
        private const val DIST_PER_SIZE = 1.2f
        /** Clear of the person and of the bar by their feet. */
        private const val NEAREST_FIRST = 2.6f
        private const val BREATH = 0.012f
        private const val BREATH_SEC = 3.5f
        /** How many times longer than wide a body is to rest across: without legs, and with them. */
        private const val LEGLESS_ACROSS = 2f
        private const val ACROSS = 3f
        /** How far off the line to the person such a body rests: across, and still within what its neck can turn back. */
        private const val ACROSS_TURN = 1.15f
        private const val HOME_NEAR = 1.6f
        private const val SMALL = 1.5f
        private const val HOME_PER_METRE = 0.35f
        private const val LONG_FLYER = 4f
        /** Metres: smaller than this it is under a fifth of the picture even where it comes nearest (IW-197). */
        private const val SMALLEST_SEEN = 1f
        private const val BEATS = 1.6f
        const val RAD_TO_DEG = 180f / PI.toFloat()

        fun forRawDrawing(radius: Float): CreatureLife = CreatureLife(
            plan = LifePlan(
                mood = "raw drawing", size = 0.4f,
                idle = listOf(LifeStep(LifeAction.SWELL, strength = 0.25f, secs = 1.8f)),
                touch = listOf(listOf(
                    LifeStep(LifeAction.CALL),
                    LifeStep(LifeAction.INK_RIPPLE),
                    LifeStep(LifeAction.SWAY, strength = 0.55f, secs = 1.2f),
                    LifeStep(LifeAction.SWELL, strength = 0.45f, secs = 0.9f),
                )),
                voice = LifeVoice(VoiceFamily.BELL, 0.1f),
                material = SubjectMaterial.PAPER,
            ),
            motion = MotionParams(carry = MotionCarry.GROUND, wave = 0.1f, spring = 0.0f),
            radius = radius,
            world = emptyList(),
            seed = 0L,
            material = SubjectMaterial.PAPER,
            alive = false,
        )

        /** What is no animal and has no eyes turns the side it was drawn from to the person, not an end of it (IW-70). */
        private fun showsItsSide(design: FormDesign): Boolean =
            design.kind == DesignKind.ABSTRACT && BodyFront.faceAngle(design) == null

        private fun faceOf(design: FormDesign): Float? =
            if (showsItsSide(design)) (PI / 2).toFloat() else BodyFront.faceAngle(design)

        private fun hasWings(design: FormDesign): Boolean =
            design.parts.any { it is Limb && it.move == PartMove.FLAP } ||
                design.details.any { it is dev.inkweaver.app.form.Fan && it.move == PartMove.FLAP }

        /** What the answer says it can do, without leaving the ground for what has nothing to leave it with (IW-57). */
        private fun grounded(design: FormDesign, legCount: Int): LifeCan {
            val motion = design.effectiveLife().effectiveMotion(design)
            val floats = motion.carry == MotionCarry.FLOAT
            val wings = hasWings(design)
            // Whether it flies is the answer's to say, wings or none (IW-187); a guess needs something to fly with.
            val can = design.effectiveLife().can
                ?: LifeCan.derive(motion, wings, legs = legCount > 0).let { it.copy(fly = if (wings || floats) it.fly else 0f) }
            return can.copy(dive = if (floats) can.dive else 0f)
        }

        /**
         * The answer says it can fly and it is no water animal, or it floats in an air setting: it lives in the air.
         * Wings alone do not say so: a walker with wings stays a walker unless its answer lets it fly.
         */
        fun flies(design: FormDesign, legCount: Int = 0): Boolean {
            val world = design.world
            if (!isAlive(design) || world.ground == Ground.WATER || world.setting == Setting.WATER || world.setting == Setting.UNDERWATER) return false
            return (design.effectiveLife().can != null && grounded(design, legCount).fly >= 0.5f) ||
                (world.setting == Setting.AIR && design.effectiveLife().effectiveMotion(design).carry == MotionCarry.FLOAT)
        }

        /**
         * A made thing, or ink with no face, has no body that could bend: it stays level and in one piece, whatever it
         * is told to do. Its own rules still move its parts.
         */
        fun rigid(design: FormDesign): Boolean = design.kind == DesignKind.OBJECT ||
            design.kind == DesignKind.ABSTRACT && BodyFront.faceAngle(design) == null

        /**
         * The one place that says what is living. The answer judges what was drawn: a creature is a being with an animal
         * call. Everything else, also one that moves (a fountain, a bell, a kite), keeps the sound it was given.
         */
        fun living(design: FormDesign): Boolean = design.kind == DesignKind.CREATURE

        /** A creature or ink spirit, or anything the answer says walks, swims, flies or rolls. */
        fun isAlive(design: FormDesign): Boolean =
            design.kind == DesignKind.CREATURE || design.kind == DesignKind.ABSTRACT ||
                design.nature.gait != Gait.NONE || design.effectiveLife().effectiveMotion(design).carry == MotionCarry.ROLL ||
                // The answer gave it both a way of travelling and steps that travel.
                (design.effectiveLife().motion != null && design.effectiveLife().moves)

        /** How it goes along a drawn line: whatever can move takes one, and only what truly cannot stays. */
        fun lineGait(design: FormDesign): Gait {
            if (design.nature.gait != Gait.NONE) return design.nature.gait
            val carry = design.effectiveLife().effectiveMotion(design).carry
            return when {
                // A made thing floats only if the answer says that it moves.
                carry == MotionCarry.FLOAT && (design.kind != DesignKind.OBJECT || isAlive(design)) -> Gait.FLY
                isAlive(design) -> Gait.WALK
                else -> Gait.NONE
            }
        }

        private const val LED_KEEP_OFF = 1.2f

        fun wrapAngle(a: Float): Float {
            val twoPi = (2.0 * PI).toFloat()
            var r = a % twoPi
            if (r > PI) r -= twoPi
            if (r < -PI) r += twoPi
            return r
        }
    }
}
