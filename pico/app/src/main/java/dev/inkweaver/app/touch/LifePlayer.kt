package dev.inkweaver.app.touch

import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.Bond
import dev.inkweaver.app.form.BondWord
import dev.inkweaver.app.form.LegOrder
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeCan
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.MotionParams
import dev.inkweaver.app.form.OwnWord
import dev.inkweaver.app.form.Posture
import dev.inkweaver.app.form.Situation
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Pure-Kotlin single-motor player for any [LifePlan] and [MotionParams] (IW-33/IW-39/IW-45).
 *
 * One body with inertia: speed and turn rate grow and fade, and it travels only where its nose points (plus the
 * `heading` offset of [motion]), so it turns in curves. Eyes and head may follow a visitor within reach ([lookYaw]).
 * Left alone it rests. A [Mind] takes it through the stages of the person's coming and going (IW-57):
 * noticed, its character once when near, its strongest answer within reach, and letting go. These steps keep the front on
 * the person, forward, back or sideways. While they stay far off it now and then walks to another spot and rests there. What is not [alive] never turns as a whole unless a step names it.
 * - Its own steps never bring the body surface nearer to the head than 1.5 m once [span] is measured (IW-62), and it
 *   gives way backward or to the side when the person walks on.
 * - Every step list finishes within 12.0 s; with the person gone it goes home.
 * - A stroll never leads so near the person that it would be noticed by the stroll itself.
 * - A touch shows within 0.15 s, every time.
 */
/** The body's own answers to the four moments of a visit, for what the drawing's answer leaves unsaid. */
class Manners(
    val greet: List<LifeStep> = emptyList(),
    val stay: List<LifeStep> = emptyList(),
    val round: List<LifeStep> = emptyList(),
    val farewell: List<LifeStep> = emptyList(),
)

/** What a being can show that is seen from afar; in the order that decides between equals (IW-195). */
enum class Feat { FLY, DIVE, GALLOP, LEAP, CREEP, COIL, REAR, SPREAD, TRICK, HOP }

class LifePlayer(
    private val plan: LifePlan,
    radius: Float,
    private val obstacles: List<Obstacle>,
    private val initialHeading: Float = 0f,
    motion: MotionParams = plan.effectiveMotion(),
    private val alive: Boolean = true,
    seed: Long = 1L,
    can: LifeCan? = null,
    /** Where the face points, from the front of the body, in radians of heading (IW-59). */
    private val faceOff: Float = 0f,
    /** True for a body clearly longer than wide: it watches standing across, its front turned to them. */
    val long: Boolean = false,
    /** True where there is water underfoot or all round. */
    private val wet: Boolean = false,
    /** True where the ground itself is full of flowers. */
    meadow: Boolean = false,
    /** An object with `life.touch` steps and no bond answers automatically when approached (IW-133). */
    private val answerOnNear: Boolean = false,
    private val manners: Manners = Manners(),
    /** How many legs it stands on, for what it can do by itself (IW-148). */
    legs: Int = 0,
) {
    val motion: MotionParams = motion.clamped()
    val mind = Mind(plan.effectiveTemper())
    /** What the body is, for acting with a person (IW-63). */
    val frame = Frame()
    private val stature: Float? = if (alive) plan.stature else null
    val bond: Bond = plan.bond ?: Bond.derive(plan.effectiveTemper(), plan.size, stature)
    val relation = Relationship(bond, frame)
    /** Its bond says something about the person: then one who stands is not left beside or behind it. */
    private val minds = bond.space.follow > 0f || bond.answers.isNotEmpty()
    private var restTurning = false
    /**
     * How much air it leaves between its surface and the person before it gives way, told by its temper (IW-115): a
     * friendly or curious one is within the reach of a hand, a wary or angry one farther off.
     */
    val room: Float = plan.effectiveTemper().let { t ->
        val warm = maxOf(t.curiosity, t.play)
        ARMS_REACH + 0.05f * (t.fear - warm).coerceIn(-1f, 0f) + WARY_ROOM * (t.fear - warm).coerceAtLeast(0f) +
            CROSS_ROOM * (t.anger - warm).coerceAtLeast(0f)
    }
    /** It lets itself be reached. */
    val friendly: Boolean get() = room <= REACHABLE
    /**
     * Where the body really is, where legs carry it after the motor; NaN while the two are one. Everything about it is
     * judged from here ([atX], [atZ]); the motor's point [posX], [posZ] only leads it, by a few steps at most.
     */
    private var bodyX = Float.NaN
    private var bodyZ = 0f
    private var bodyHeading = 0f
    private var leadLimit = STEP_LEAD
    /** [stride] is about one leg: legs set off only for a goal about that far, so the motor may lead by it. */
    fun stands(x: Float, z: Float, heading: Float, stride: Float) {
        bodyX = x; bodyZ = z; bodyHeading = heading
        val ahead = hypot(posX - x, posZ - z)
        leadLimit = maxOf(STEP_LEAD, stride)
        if (ahead > leadLimit) {
            posX = x + (posX - x) * leadLimit / ahead
            posZ = z + (posZ - z) * leadLimit / ahead
        }
    }
    private val atX: Float get() = if (bodyX.isNaN()) posX else bodyX
    private val atZ: Float get() = if (bodyX.isNaN()) posZ else bodyZ
    private val facing: Float get() = if (bodyX.isNaN()) heading else bodyHeading

    /** How far from the person its middle stays as it is turned now: what it reaches toward them, and [room]. */
    fun standOff(headX: Float, headZ: Float): Float {
        return skinReach(headX - atX, headZ - atZ) + room
    }

    private fun skinReach(dx: Float, dz: Float): Float =
        frame.reach(atan2(dz, dx) - facing).let { if (it.isNaN()) footprint else it }

    /**
     * The air a big being leaves before its surface so that its head and most of it fit the level view (IW-152), from
     * its height and the breadth it shows; 0 for what is not big.
     */
    private fun viewGap(): Float {
        // By what was measured, whether or not the design gave it a stature.
        if (!alive || maxOf(frame.top, 2f * frame.front) < BIG_STATURE) return 0f
        // A long body watches standing across: half its length is beside its flank, and its head at the end of it.
        val side = if (long) VIEW_FIT * frame.front - frame.across else VIEW_FIT * frame.across
        return maxOf(VIEW_FIT * (frame.top - EYE), VIEW_FIT * 0.5f * frame.top, side, room)
    }

    /** How near its middle may be with all of that in view, as it is turned now; 0 for what is not big. */
    fun viewDist(headX: Float, headZ: Float): Float =
        viewGap().let { if (it > 0f) skinReach(headX - atX, headZ - atZ) + it else 0f }

    private var madeRoom = false
    private var jumpedIn = false
    /** Where it stood before it backed out of their way; NaN when it has not. */
    private var gaveX = Float.NaN
    private var gaveZ = 0f
    /** Which way the person looks over the ground; both zero where that is not known. */
    var lookX = 0f
    var lookZ = 0f
    /** Where it keeps before the person in the first minutes (IW-186). */
    private val front = Forestage()
    private var staged = false
    private fun stage(dt: Float, headX: Float, headZ: Float) {
        front.look(dt, lookX, lookZ)
        staged = !front.way.isNaN() && clockSec < STAGE_SEC && hypot(headX - atX, headZ - atZ) < STAGE_LOST
        if (!staged) return
        // A little clear of the nearest it goes of itself, so that a way past them is never refused.
        front.near = maxOf(STAGE_NEAR, minHeadDist + 0.3f, comeDist(headX, headZ)) + STAGE_CLEAR
        // Small ones come close, so that they are not specks.
        front.far = (SEEN_LENGTHS * maxOf(length, 2f * footprint)).coerceIn(front.near + 0.5f, maxOf(STAGE_FAR, front.near + 0.5f))
    }

    private val drawnRadius = radius
    private var footprint = radius
    /** How large it stands there against the drawing, 1 until it walks out of it (IW-66). */
    private var scale = 1f
    /** Heights of hops and hovering, and the pace, follow the size. */
    private var heightScale = 1f
    private var paceScale = 1f
    /** The way it travels against its nose, within a quarter turn either way, for the feet to follow. */
    var travel = 0f; private set

    init {
        frame.radius = drawnRadius
        if (stature != null) {
            frame.real = true
            frame.gauge = (stature / 3f).coerceIn(SMALLEST_GAUGE, 1f)
            frame.clear = minOf(1.5f, bond.space.dare)
        }
    }

    /** The body now stands [k] times the drawing's size; [front], [across] and [top] of [Frame] are set with it. */
    fun resize(k: Float) {
        scale = k
        footprint = drawnRadius * k
        frame.radius = footprint
        heightScale = sqrt(k).coerceIn(0.35f, 1.25f)
        paceScale = sqrt(sqrt(k)).coerceIn(0.65f, 1.15f)
        // A body that is both tall and near must not come into the lens.
        if (frame.real) frame.clear = minOf(1.5f, if (frame.top > 1.2f) maxOf(0.6f, bond.space.dare) else bond.space.dare)
    }

    private var carryX = 0f
    private var carryZ = 0f
    /** Walking out of the drawing: this frame the ground under it has moved by so much, and its own motor rests. */
    fun carry(dx: Float, dz: Float) { carryX = dx; carryZ = dz }

    /** A drawn line leads the body (IW-259): while [leading] it makes for this place, whatever it would do of itself. */
    private var leading = false
    private var leadX = 0f
    private var leadZ = 0f
    fun lead(x: Float, z: Float) {
        if (!leading) { activeSteps = emptyList(); stepIdx = -1 }
        leading = true; leadX = x; leadZ = z
    }
    fun leadEnd() { leading = false }
    var waiting = false
    private var responseSteps: List<LifeStep>? = null
    internal val answering: Boolean
        get() = leading || chosen != null || felt < JOLT_SEC || stroked || activeSteps === responseSteps
    internal val waits: Boolean get() = waiting && !answering
    internal fun flown(x: Float, z: Float, direction: Float) {
        posX = x; posZ = z; heading = direction
    }

    /** How it carries itself near someone, from what its bond is made of. */
    private val carriage: Character = when {
        bond.has(BondWord.ROAR, BondWord.LUNGE, BondWord.STALK) -> Character.BOLD
        bond.has(BondWord.DANCE, BondWord.POUNCE, BondWord.ROLL_OVER, BondWord.BOW) -> Character.PLAYFUL
        bond.space.give >= 0.6f && bond.space.follow < 0.4f -> Character.SHY
        bond.has(BondWord.NUZZLE, BondWord.RUB, BondWord.SNIFF, BondWord.LEAN) -> Character.CURIOUS
        else -> mind.character
    }
    /** A flank leant over, in radians about the way it faces. */
    var flankRad = 0f; private set
    private var glanceIn = 6f
    private var glance = 0f
    /** The part of [offsetY] that is a word's own hop or turn-over, in which the whole body leaves the ground, feet and all. */
    var hop = 0f; private set
    private var paced = 0f
    private var pulsed = 0f
    /** How far a pulsing body is drawn together by its beat now, 0 to 1. */
    var gathered = 0f; private set
    /** What it does for itself while it may (IW-73); only in a world whose things are known. */
    val own: OwnRunner? = if (alive && obstacles.any { it.kind != null }) OwnRunner(plan.effectiveOwn(), plan.effectiveTemper(), obstacles, wet, meadow, seed, company(),
        OwnBody(legs, this.motion.carry == MotionCarry.GROUND, can?.leap ?: this.motion.spring)) else null
    val can: LifeCan = can ?: plan.can ?: LifeCan.derive(this.motion, wings = false, legs = this.motion.carry == MotionCarry.GROUND)

    /** The gesture of a visit's moment now being made: large, held, and gone again. */
    var gesture: LifeAction? = null; private set
    /** How far into it, -0.2 (the wind-up, the other way) to 1 (held). */
    var gestureAmount = 0f; private set
    /** How far through it, 0 to 1. */
    var gestureProgress = 0f; private set
    /** It stands on legs, or flies, and so acts a gesture out; told by the body once it does. */
    var legged = false
    /** Its own longest measure in metres, as it stands there; 0 while unknown. */
    var length = 0f
    /** 0 to 1: somebody is nearer than it is long, and it makes itself low. */
    var bashful = 0f; private set
    private var visitSteps: List<LifeStep>? = null
    private var quietSec = 0f
    private val big: Boolean get() = frame.real && stature != null && stature >= BIG_STATURE && length > 0f

    /** The form the body is taking and how fully, for the skin to follow (IW-50). */
    var posture = Posture.DRAWN; private set
    var postureAmount = 0f; private set
    /** Height gained by flying or diving, on top of everything else; never below zero for long. */
    var altitude = 0f; private set
    val flying: Boolean get() = flightSec >= 0f

    private var flightSec = -1f
    private var flightAngle = 0f
    private var trickRest = 0f
    private var formHeld = 0f
    private var shuffle = 0f
    private var shuffleSpeed = 0f
    private var nodSec = 0f
    private val rng = Random(seed)
    /** Where it rests while nobody is near: home, or where its last stroll led. */
    private var spotX = 0f
    private var spotZ = 0f
    private var strollIn = nextStroll()

    /** Current position, heading, body pose offsets, and one-shot cues (updated in-place each [advance]). */
    var posX = 0f; private set
    var posZ = 0f; private set
    var offsetY = 0f; private set
    var heading = initialHeading; private set
    /** A made thing keeps its drawn heading unless it performs a step of its own. */
    var thing = false
    /** How far off the person's way a very long body rests, so that it stands across; NaN for all others. */
    var across = Float.NaN
    /** Stands so from the start, before anything has moved it. */
    fun show(at: Float) { heading = wrapAngle(at) }
    /** How the front stands against the back (+ up in front), leans forward (+) and how wide it makes itself (IW-59). */
    var tip = 0f; private set
    var lean = 0f; private set
    var spread = 0f; private set
    private var targetTip = 0f
    private var targetLean = 0f
    private var targetSpread = 0f
    /** How far the front third of a long body rises and its rest curls toward the person, 0..1 (IW-62). */
    var rise = 0f; private set
    /** How far a towering body lowers its front to the person, 0..1 (IW-68). */
    var peer = 0f; private set
    /** How long the body has been turned too far from them: eyes first, then the head, then the rest. */
    var curl = 0f; private set
    private var targetRise = 0f
    private var targetCurl = 0f
    /** The motion of giving way, on top of the motor: it may go backward or sideways while facing them. */
    private var giveX = 0f
    private var giveZ = 0f
    private var giveSide = 0f
    private var headVelX = 0f
    private var headVelZ = 0f
    /** True while a list of steps runs: a touch answer or the trick. */
    val performing: Boolean get() = activeSteps.isNotEmpty() && !idling || flying

    /** It plays what it does between two things of its own life. */
    var idling = false; private set
    private val idleSteps = plan.idle.filter { it.action in BODY_STEPS || it.action in CUES }
        .map { it.copy(strength = it.strength.coerceIn(IDLE_SOFT_LEAST, IDLE_SOFT_MOST), secs = it.secs.coerceIn(2f, 4f)) }
    private val stir = Random(seed xor 0x1D7EL)
    private var idleIn = IDLE_FIRST

    /** Seconds into a run of its own accord; below zero while it does not run. */
    private var runSec = -1f
    val galloping: Boolean get() = runSec >= 0f
    private var runIn = RUN_FIRST
    private var flyIn = FLY_FIRST
    private var boundPhase = 0f
    /** Which way round the loop goes: the one it already faces. */
    private var runWay = 1f
    /** How far the front and the back are thrown with each bound of a run, -1 to 1. */
    var boundFront = 0f; private set
    var boundRear = 0f; private set
    /** Seconds into a jump over something; below zero while on the ground. */
    private var leapSec = -1f
    private var leapRest = 0f
    private var leapt = false
    /** It goes down and along the bottom instead of up. */
    var diving = false; private set
    /** The slow shifting of one that only stands, -1 to 1. */
    var shifting = 0f; private set
    /** True while it is moving out of the person's way, which it may do in any direction. */
    val givingWay: Boolean get() = giveX != 0f || giveZ != 0f
    /** The visitor is about to reach the skin and the body cannot take another step away. */
    var pressed = false; private set
    var clearingVisitor = false; private set
    private var gazeMoving = false
    /** How far head and eyes are turned from their drawn place, in radians of heading. */
    var lookYaw = 0f; private set
    var pitchRad = 0f; private set
    var rollRad = 0f; private set
    /**
     * The share of [pitchRad] and [rollRad] that comes from moving, crouching, starting and shifting weight: nothing it
     * means to show, so the neck takes it back. A nod, a shake or a tilted head is meant and is not in it.
     */
    var carriedPitch = 0f; private set
    var carriedRoll = 0f; private set
    private var wantCarriedPitch = 0f
    private var wantCarriedRoll = 0f
    var rollSpinRad = 0f; private set
    var scaleMul = 1f; private set
    var squashY = 1f; private set
    var speedNow = 0f; private set
    var turnRateNow = 0f; private set
    var cyclePhase = 0f; private set
    var effSpring = this.motion.spring; private set
    var effTempo = this.motion.tempo; private set
    var duty = computeDuty(this.motion.spring); private set
    var effStride = this.motion.stride; private set
    var callNow = false; private set
    var worldFx: LifeAction? = null; private set
    private var asked: List<LifeStep>? = null
    private var askedNow = false
    /** True while [worldFx] is the shower that the person chose: the wish travels with that one event. */
    val showerChosen: Boolean get() = askedNow && worldFx == LifeAction.PETALS

    private val headingOffsetRad = this.motion.headingDeg * (PI.toFloat() / 180f)
    private var activeSteps: List<LifeStep> = emptyList()
    private var stepIdx = -1
    private var stepSec = 0f
    private var answerSec = 0f
    /** The hand (IW-250): where one points, and where and how often it was touched. */
    private var pointX = 0f
    private var pointZ = 0f
    private var pointStill = POINT_QUIET
    private var felt = FELT_OVER
    private var feltX = Float.NaN
    private var feltZ = 0f
    private var fond = 0
    /** It has a head that can turn by itself; told by the body. */
    var headed = true
    /** While one points at it or past it and the pointer moves. */
    val pointing: Boolean get() = alive && !thing && pointStill < POINT_QUIET
    /** It has been touched again and again, and not long ago: it stays for it. */
    val stroked: Boolean get() = fond > 0 && felt < STROKE_GAP
    /** How much it is enjoying it, 0 to 1. */
    val fondness: Float get() = (fond / FOND_FULL).coerceAtMost(1f)

    /** One points at ([x], [z]). A pointer that rests says nothing new. */
    fun point(x: Float, z: Float) {
        if (hypot(x - pointX, z - pointZ) < POINT_MOVED) return
        // A thing has no eyes: it only stirs when it is first pointed at.
        if (thing && pointStill >= POINT_QUIET) noticeSec = NOTICE_SEC
        pointX = x; pointZ = z; pointStill = 0f
    }

    fun pointGone() { pointStill = POINT_QUIET }

    /** A hand is at ([x], [z]), now: the body answers there. Again soon after, it is a stroke. */
    fun feel(x: Float, z: Float) {
        fond = if (felt < STROKE_GAP) fond + 1 else 0
        // Within a stroke the body does not start anew.
        felt = if (fond > 0) minOf(felt, FELT_IN) else 0f
        feltX = x; feltZ = z
    }

    /** [feel], and nothing else it does goes on. */
    fun stroke(x: Float, z: Float) {
        feel(x, z)
        if (fond == 0) return
        endShow(); stopIdle(); stopRun()
        activeSteps = emptyList(); stepIdx = -1
    }
    private var touchCursor = 0
    private var nearAnswered = false
    private val greetSteps = plan.near.filter { it.action in BODY_STEPS || it.action in GOING_STEPS }.ifEmpty { manners.greet }
    private val staySteps = plan.trick.ifEmpty { manners.stay }
    private val roundSteps = manners.round.filter {
        (it.action in BODY_STEPS && it.action != LifeAction.SPIN) || (it.action in CUES && it.action != LifeAction.CALL)
    }
    /** The moment waiting for the body to be free, and for how much longer. */
    private var due: List<LifeStep> = emptyList()
    private var dueSec = 0f
    private var greeted = false
    private var stayed = false
    private var wentRound = false
    /** How far round it the person has walked, in radians, either way. */
    private var arc = 0f
    private var lastTouchEvent: Any? = null
    private var clockSec = 0f
    private var targetX = 0f
    private var targetZ = 0f
    private var targetPitch = 0f
    private var targetRoll = 0f
    private var targetScale = 1f
    private var targetSquashY = 1f
    private var targetY = 0f
    private var baseCrouchY = 0f
    private var speed = 0f
    private var turnRate = 0f
    private var lastDist = Float.NaN
    private var lastHeadAtX = 0f
    private var lastHeadAtZ = 0f
    private var approach = 0f
    private var headSpeed = 0f
    private var stillSec = 0f
    private var rushed = false
    private var joltSec = 0f
    private var noticeSec = 0f
    private var poseScale = 1f
    private var poseY = 0f
    private var goalOn = false
    private var wantX = 0f
    private var wantZ = 0f
    private var wantSpeed = 0f
    private var faceOn = false
    private var faceTo = 0f
    private var watching = false
    private var spin = 0f

    /** How far the farthest point of the drawn surface is from the middle, seen from above; 0 while nobody measured it. */
    var span = 0f

    /** How early it starts out of the person's way, in seconds of their walk; its legs tell. */
    var headStartSec = GIVE_EARLY

    /** The half breadth across the visitor's path in the body's current stance. */
    internal fun passingBreadth(): Float {
        if (headSpeed <= OWN_STARTLED) return frame.across
        val path = atan2(headVelZ, headVelX)
        val side = path - facing + PI.toFloat() / 2f
        val left = frame.support(side)
        val right = frame.support(side - PI.toFloat())
        return if (left.isNaN() || right.isNaN()) frame.across else maxOf(frame.across, left, right)
    }

    /** Clearance of the last rendered pose along the visitor's upright. */
    var posedGap = Float.NaN

    /**
     * The nearest its middle comes to the person: the surface stays [CLEAR] m off whichever way it stands, and the whole
     * outline fits into about 60 degrees of view (IW-62). Large creatures (`size > 0.7f`) keep at least 3.0 m.
     */
    val minHeadDist: Float
        get() = if (frame.real) maxOf(
            // The surface keeps its own clearance, the outline fits the view across and upward.
            (if (span > 0f) span else footprint) * MAX_SIZE + frame.clear,
            if (span > 0f) span * REAL_FILL else 0f,
            (frame.top - EYE) * TALL_FILL,
        ) else maxOf(
            CreatureNumbers.HEAD_CLEARANCE + footprint,
            if (plan.size > LARGE_SIZE) CreatureNumbers.FIERCE_MIN_DIST else 0f,
            if (span > 0f) maxOf(span * MAX_SIZE + CLEAR, span * FILL) else 0f,
        )

    /** Where the three stages begin, as distances from the person to the body's middle. */
    val reachEdge: Float get() = maxOf(REACH_EDGE * frame.gauge, relation.usualDare(minHeadDist) + ARM_LENGTH)
    val nearEdge: Float get() = maxOf(NEAR_EDGE * maxOf(frame.gauge, 0.55f), reachEdge + 1.2f * maxOf(frame.gauge, 0.5f))
    val noticeEdge: Float get() = maxOf(NOTICE_EDGE * maxOf(frame.gauge, 0.7f), nearEdge + 2f)

    private val bulk = plan.size.coerceIn(0f, 1f)

    /** Size shapes feel: heavy things move and turn slower, light things quicker. */
    private val sizeSpeedScale: Float = (1.25f - 0.55f * bulk).coerceIn(0.65f, 1.25f)
    private val accel = 2.6f - 1.4f * bulk
    private val turnMax = 2.4f - 1.2f * bulk
    private val spotTurnMax = 1.9f - 0.6f * bulk
    private val turnAccel = 4.5f - 2.5f * bulk

    /** True while at its resting place with no active step list. */
    val atHome: Boolean get() = (activeSteps.isEmpty() || idling) && hypot(atX - spotX, atZ - spotZ) < CreatureNumbers.REACH_EPS

    /** True when the body is visibly away from the ground via floating or spring arc. */
    val isAirborne: Boolean get() = motion.carry == MotionCarry.FLOAT || offsetY > 0.12f

    /** True while anything of the body moves. */
    val isMoving: Boolean
        get() = abs(speed) > 0.02f || abs(turnRate) > 0.05f || givingWay || relation.word != null || joltSec > 0f || gazeMoving || altitude > 0.01f || activeSteps.isNotEmpty()

    /** Forwards each distinct touch event once, cycling through `plan.touch` answers in turn. */
    fun forwardTouch(event: Any?, headX: Float, headZ: Float) {
        if (event == null || event === lastTouchEvent) return
        lastTouchEvent = event
        triggerTouch(headX, headZ)
    }

    /**
     * Answers at once: a jolt that is seen from afar, the body leaning into the hand and the next `plan.touch` list.
     * What it was doing is broken off; nothing waits (IW-250). Within a stroke it only goes on leaning.
     */
    fun triggerTouch(headX: Float, headZ: Float) {
        if (felt > FELT_IN) feel(headX, headZ)
        if (stroked) {
            stroke(feltX, feltZ)
            return
        }
        joltSec = JOLT_SEC
        shuffle = 0f
        endShow()
        stopIdle(); stopRun()
        turnForVisitor(atan2(headZ - atZ, headX - atX))
        if (plan.touch.isEmpty()) return
        touched = true
        startNextTouch(headX, headZ)
        responseSteps = activeSteps.takeIf { it.isNotEmpty() }
    }

    /** Performs [steps] for a rule, unless an answer is already running (IW-43). */
    fun play(steps: List<LifeStep>, headX: Float, headZ: Float) {
        stopIdle(); stopRun()
        if (activeSteps.isNotEmpty() && !waits) return
        startList(steps, headX, headZ)
        responseSteps = activeSteps.takeIf { it.isNotEmpty() }
    }

    /** The person chose [steps]: whatever it was doing ends, its pose easing on into the first of them. */
    fun choose(steps: List<LifeStep>, headX: Float, headZ: Float) {
        endShow(); stopIdle(); stopRun()
        lookIn = 0f; answerSec = 0f
        activeSteps = emptyList(); stepIdx = -1
        // It begins inside the next frame, where its call and its effect are read.
        chosen = steps
        asked = steps
        responseSteps = steps.takeIf { it.isNotEmpty() }
    }
    private var chosen: List<LifeStep>? = null
    /** True from the moment something is chosen until it has been done. */
    val acting: Boolean get() = chosen != null || performing

    /** How near its middle it comes of its own accord: feet and head are both in a level view there. */
    fun comeDist(headX: Float, headZ: Float): Float = maxOf(viewDist(headX, headZ), SEEN_WHOLE)

    /** What it is showing off, or showed last; null before the first time. */
    var feat: Feat? = null; private set
    /** While true it is showing what it can. */
    var showing = false; private set
    val firstShowOver: Boolean get() = !entranceDue && !showing
    /** Seconds since [firstSight]; below zero before it. */
    private var seenFor = -1f
    private var entranceDue = false
    private var entranceIn = -1f
    private var entranceWaited = 0f
    private var sinceFeat = 0f
    private var farTurn = 0
    private var runStyle = Feat.GALLOP
    private var rollX = 0f
    private var rollZ = 0f
    private var rollRadius = 0f
    /** The steps now running answer a touch. */
    private var touched = false

    /** It has just been seen for the first time: after its look at them it shows what it does best. */
    fun firstSight() { seenFor = 0f; entranceDue = true; entranceIn = -1f; entranceWaited = 0f; sinceFeat = 0f; farTurn = 0 }

    /** What this body can really do, the best first. */
    private fun feats(): List<Pair<Feat, Float>> {
        val grounded = motion.carry == MotionCarry.GROUND
        val floats = motion.carry == MotionCarry.FLOAT
        return listOf(
            Feat.FLY to can.fly,
            Feat.DIVE to if (floats) can.dive else 0f,
            Feat.GALLOP to if (grounded) can.gallop else 0f,
            Feat.LEAP to if (grounded && legged) can.leap else 0f,
            Feat.CREEP to if (floats || thing) 0f else can.creep,
            Feat.COIL to if (thing) 0f else can.coil,
            Feat.REAR to if (thing) 0f else can.rear,
            Feat.SPREAD to if (thing) 0f else can.spread,
        ).filter { it.second > 0f }.sortedByDescending { it.second }
    }

    /** Its best; where nothing is worth much, the answer's own trick, or a hop. */
    private fun best(): Feat {
        // What rolls shows that; what can fly takes off, and spreads its wings doing so (IW-197).
        if (motion.carry == MotionCarry.ROLL) return Feat.GALLOP
        val top = feats().firstOrNull()
        return when {
            top?.first == Feat.SPREAD && can.fly >= WORTH_SHOWING -> Feat.FLY
            top != null && top.second >= WORTH_SHOWING -> top.first
            plan.trick.isNotEmpty() -> Feat.TRICK
            else -> top?.first ?: Feat.HOP
        }
    }

    /** What is seen from afar, in turn: the ways it travels, or else its best. */
    private fun farFeat(): Feat {
        val far = feats().filter { it.first == Feat.FLY || it.first == Feat.DIVE || it.first == Feat.GALLOP }
        val good = far.filter { it.second >= WORTH_SHOWING }.ifEmpty { far }
        return if (good.isEmpty()) best() else good[farTurn++ % good.size].first
    }

    private fun showOff(dt: Float, headX: Float, headZ: Float) {
        if (seenFor < 0f || !alive) return
        seenFor += dt
        sinceFeat += dt
        val crowded = relation.contact || pressed || givingWay
        if (showing) {
            if (pressed) endShow()
            else if (!galloping && !flying && activeSteps.isEmpty()) {
                showing = false
                if (thing && motion.carry == MotionCarry.ROLL && feat == Feat.GALLOP) {
                    // Present the drawn side again after the roll, from where it came to a stop.
                    visitorTurn = wrapAngle(initialHeading + atan2(headZ - atZ, headX - atX) - PI.toFloat() / 2f)
                    lookLeft = LOOK_ONCE_SEC
                } else lookBackOnce(0f)
            }
            return
        }
        if (entranceIn > 0f) entranceIn = maxOf(0f, entranceIn - dt)
        if (activeSteps.isEmpty()) touched = false
        // The answer to a touch is never cut off; what it does of itself gives way.
        if (pressed || flying || touched) return
        if (entranceDue) {
            if (entranceIn != 0f) return
            // Somebody right by it: it waits a little for room, not for ever.
            if (crowded) { entranceWaited += dt; if (entranceWaited < ENTRANCE_WAIT) return }
            entranceDue = false
            // The entrance is not the first of the turns: what travels comes round after it.
            perform(best(), headX, headZ)
        } else if (!crowded && seenFor < EARLY_SEC && sinceFeat >= FAR_EVERY && !galloping && approach <= OWN_STARTLED && headSpeed <= OWN_STARTLED) {
            perform(farFeat(), headX, headZ)
        }
    }

    /** While it shows what it can it does not leave their sight: at the edge it slides along. */
    private fun stayInView(dt: Float, wasX: Float, wasZ: Float, headX: Float, headZ: Float) {
        if (front.sees(posX, posZ, headX, headZ, lookX, lookZ)) return
        val d = hypot(posX - headX, posZ - headZ)
        val was = hypot(wasX - headX, wasZ - headZ)
        if (d < 1e-3f || was < 1e-3f) return
        val off = wrapAngle(atan2(posZ - headZ, posX - headX) - front.way)
        // One already outside is drawn back in.
        val widest = maxOf(VIEW_EDGE, abs(wrapAngle(atan2(wasZ - headZ, wasX - headX) - front.way)) - VIEW_BACK_RATE * dt)
        val farthest = maxOf(VIEW_FARTHEST, was - dt)
        if (abs(off) <= widest && d <= farthest) return
        val at = front.way + off.coerceIn(-widest, widest)
        val r = minOf(d, farthest)
        posX = headX + cos(at) * r; posZ = headZ + sin(at) * r
    }

    private fun endShow() {
        if (!showing) return
        showing = false
        stopRun()
        if (activeSteps.isNotEmpty() && activeSteps === visitSteps) { activeSteps = emptyList(); stepIdx = -1 }
    }

    private fun perform(what: Feat, headX: Float, headZ: Float) {
        stopIdle(); stopRun()
        activeSteps = emptyList(); stepIdx = -1
        own?.suspend()
        lookLeft = 0f; lookIn = -1f; settleLeft = 0f
        feat = what
        showing = true
        sinceFeat = 0f
        fun shown(steps: List<LifeStep>) { visitSteps = steps; startList(steps, headX, headZ) }
        fun held(action: LifeAction) = shown(listOf(LifeStep(action, strength = 1f, secs = HELD_SEC)))
        when (what) {
            Feat.FLY -> takeOff(headX, headZ, false)
            Feat.DIVE -> takeOff(headX, headZ, true)
            Feat.GALLOP, Feat.LEAP, Feat.CREEP -> { runStyle = what; runSec = 0f; boundPhase = 0f; leapt = false; leapRest = 0f }
            Feat.COIL -> held(LifeAction.COIL)
            Feat.REAR -> held(LifeAction.REAR)
            Feat.SPREAD -> held(LifeAction.SPREAD)
            Feat.TRICK -> shown(plan.trick.map { it.copy(strength = 1f, secs = it.secs.coerceIn(1.5f, 3f)) })
            Feat.HOP -> shown(listOf(LifeStep(LifeAction.HOP, strength = 1f, secs = HELD_SEC, times = 3)))
        }
    }

    /** Takes one look at the person [after] seconds from now. */
    fun lookBackOnce(after: Float) { lookIn = maxOf(after, 1e-3f) }
    /** It has taken up a life of its own since it was first seen: how it rested then holds it no longer. */
    private var ownBegun = false
    private var lookIn = -1f
    private var lookLeft = 0f
    private var visitorTurn = 0f
    private var settleTurn = 0f
    private var settleLeft = 0f
    private val curiosityGap = plan.effectiveTemper().let {
        // Play and curiosity shorten the wait. Fear lengthens it, and only time at ease counts.
        40f / (0.3f + it.curiosity + 0.5f * it.play) * (1f + it.fear)
    }
    private var curiousIn = curiosityGap

    private fun turnForVisitor(toward: Float) {
        if (!alive || thing || flying) return
        visitorTurn = wrapAngle(toward - frontOff)
        val side = if (wrapAngle(heading + faceOff - toward) < 0f) -1f else 1f
        settleTurn = wrapAngle(toward - faceOff + side * COMPANY_ANGLE)
        lookLeft = LOOK_ONCE_SEC
        settleLeft = 0f
        curiousIn = curiosityGap
    }

    /** Ends everything at once and puts the subject cleanly at home (Return, Reset, AI handover). */
    fun reset() {
        waiting = false; responseSteps = null; leading = false
        posX = 0f; posZ = 0f; offsetY = 0f
        heading = initialHeading; lookYaw = 0f
        carriedPitch = 0f; carriedRoll = 0f
        pitchRad = 0f; rollRad = 0f; rollSpinRad = 0f; scaleMul = 1f; squashY = 1f
        speedNow = 0f; turnRateNow = 0f; cyclePhase = 0f; speed = 0f; turnRate = 0f
        effSpring = motion.spring; effTempo = motion.tempo; duty = computeDuty(motion.spring); effStride = motion.stride
        callNow = false; worldFx = null; asked = null; askedNow = false
        activeSteps = emptyList(); stepIdx = -1; stepSec = 0f; answerSec = 0f
        chosen = null
        pointStill = POINT_QUIET; felt = FELT_OVER; feltX = Float.NaN; fond = 0
        idling = false; idleIn = IDLE_FIRST; runSec = -1f; runIn = RUN_FIRST; flyIn = FLY_FIRST; boundPhase = 0f; boundFront = 0f; boundRear = 0f
        leapSec = -1f; leapRest = 0f; leapt = false; diving = false; shifting = 0f
        nearAnswered = false; madeRoom = false
        due = emptyList(); greeted = false; stayed = false; wentRound = false; arc = 0f
        lookIn = -1f; lookLeft = 0f; ownBegun = false
        touched = false; settleLeft = 0f; curiousIn = curiosityGap
        feat = null; showing = false; seenFor = -1f; entranceDue = false; entranceIn = -1f; sinceFeat = 0f; farTurn = 0; runStyle = Feat.GALLOP
        front.reset(); staged = false
        visitSteps = null; quietSec = 0f; gesture = null; gestureAmount = 0f; gestureProgress = 0f; bashful = 0f
        lastTouchEvent = null
        bodyX = Float.NaN; passSide = 0f; pressed = false; clearingVisitor = false; posedGap = Float.NaN
        targetPitch = 0f; targetRoll = 0f; targetScale = 1f; targetSquashY = 1f; targetY = 0f; baseCrouchY = 0f
        clockSec = 0f
        lastDist = Float.NaN; approach = 0f; headSpeed = 0f; stillSec = 0f; rushed = false
        joltSec = 0f; noticeSec = 0f; poseScale = 1f; poseY = 0f
        posture = Posture.DRAWN; postureAmount = 0f; altitude = 0f
        flightSec = -1f; trickRest = 0f; formHeld = 0f; shuffle = 0f; nodSec = 0f
        spotX = 0f; spotZ = 0f; strollIn = nextStroll()
        tip = 0f; lean = 0f; spread = 0f; gazeMoving = false
        rise = 0f; peer = 0f; restTurning = false; jumpedIn = false; gaveX = Float.NaN; curl = 0f; travel = 0f; carryX = 0f; carryZ = 0f; giveX = 0f; giveZ = 0f; giveSide = 0f; headVelX = 0f; headVelZ = 0f
        own?.reset(); pulsed = 0f
        mind.reset(); relation.reset(); flankRad = 0f; glance = 0f; glanceIn = 6f; paced = 0f; hop = 0f; leant = 0f
    }

    /** Advances by [dtRaw] seconds with person's head at ([headX], [headZ]). Zero per-frame allocations. */
    fun advance(dtRaw: Float, headX: Float, headZ: Float) {
        val dt = dtRaw.coerceIn(0f, 0.05f)
        callNow = false
        worldFx = null; askedNow = false
        if (dt <= 0f) return
        clockSec += dt
        chosen?.let { chosen = null; startList(it, headX, headZ) }
        val restingHand = waits
        val dist = hypot(headX - atX, headZ - atZ)
        sense(dt, dist, headX, headZ)
        stage(dt, headX, headZ)
        val carried = carryX != 0f || carryZ != 0f
        if (alive && !thing && !carried && !restingHand) {
            relation.advance(
                dt, atX, atZ, heading, headX, headZ, approach, headSpeed, minHeadDist, standOff(headX, headZ), span, noticeEdge,
                busy = performing || galloping,
            )
            if (relation.call) callNow = true
            if (relation.wave) worldFx = LifeAction.INK_RIPPLE
        }
        trickRest = (trickRest - dt).coerceAtLeast(0f)

        // Safety cap: every answer ends within MAX_ANSWER_SEC.
        if (!restingHand && activeSteps.isNotEmpty()) {
            answerSec += dt
            if (answerSec >= MAX_ANSWER_SEC) { activeSteps = emptyList(); stepIdx = -1 }
        }

        goalOn = false; faceOn = false; watching = false; spin = 0f
        wantSpeed = CreatureNumbers.SPEED * sizeSpeedScale * paceScale
        targetPitch = 0f; targetRoll = 0f; targetScale = 1f; targetSquashY = 1f; targetY = baseCrouchY
        wantCarriedPitch = 0f; wantCarriedRoll = 0f
        targetTip = 0f; targetLean = 0f; targetSpread = 0f; targetRise = 0f; targetCurl = 0f
        // A very large one notices from farther off than a small one.
        val engaged = dist < if (frame.real) maxOf(ATTENTION, noticeEdge + 1f) else ATTENTION
        val toward = atan2(headZ - atZ, headX - atX)

        if (!restingHand) {
            ownAccord(dt, headX, headZ)
            if (!waiting) showOff(dt, headX, headZ)
            if (performing) own?.interrupt()
        }
        if (!restingHand && lookIn > 0f) {
            lookIn -= dt
            if (lookIn <= 0f) {
                turnForVisitor(toward)
                if (entranceDue && entranceIn < 0f) entranceIn = LOOK_BEFORE
            }
        }
        hand(dt)
        if (restingHand) targetY = baseCrouchY
        else if (stepIdx in activeSteps.indices) {
            runStep(dt, headX, headZ, toward)
        } else if ((lookLeft > 0f || pointing || felt < STROKE_GAP) && alive && !thing && !flying) {
            own?.suspend()
            own?.rest(dt, headX, headZ)
            baseCrouchY = 0f; targetY = 0f
        } else if (galloping) {
            baseCrouchY = 0f; targetY = 0f
            gallop(dt, headX, headZ)
        } else if (!thing && ownTurn(dt, dist, headX, headZ)) {
            ownBegun = true
            baseCrouchY = 0f
        } else {
            baseCrouchY = 0f
            targetY = 0f
            if (alive && !thing && mind.stage != Stage.ALONE) {
                live(dt, headX, headZ, toward)
                // Out of their sight it comes before them, whatever the visit holds it to.
                if (staged && relation.word == null && !givingWay && !clearingVisitor && viewDist(headX, headZ) == 0f &&
                    !inView(headX, headZ)
                ) {
                    goBefore(atX, atZ, CreatureNumbers.SPEED * sizeSpeedScale, headX, headZ)
                }
            } else if (!thing) rest(dt, headX, headZ, engaged)
        }

        gestures(dt, dist)
        act(dt)
        lean(headX, headZ)
        if (!restingHand) fly(dt, headX, headZ, engaged)
        look(dt, engaged, toward, restingHand)
        val prevX = posX; val prevZ = posZ
        if (carried && !thing && across.isNaN()) {
            val way = wrapAngle(atan2(carryZ, carryX) - headingOffsetRad)
            val turn = turnMax * 2f * dt
            heading = wrapAngle(heading + wrapAngle(way - heading).coerceIn(-turn, turn))
        } else if (!carried) {
            // Keep the breadth already presented to the visitor while getting off their line.
            if (!bodyX.isNaN() && passSide != 0f) { goalOn = false; faceOn = false }
            if (leading) {
                // Aimed past the place, so that it does not slow before each point of the line.
                val far = hypot(leadX - posX, leadZ - posZ).coerceAtLeast(1e-3f)
                val reach = maxOf(far, LED_AIM) / far
                goalOn = true; faceOn = false; spin = 0f
                wantX = posX + (leadX - posX) * reach; wantZ = posZ + (leadZ - posZ) * reach
                wantSpeed = CreatureNumbers.SPEED * sizeSpeedScale * paceScale * LED_PACE
            }
            if (restingHand) shuffle = 0f
            steer(dt, headX, headZ)
            if (restingHand) {
                // Keep braking even inside stand-off, without using the paused relationship's last velocity.
                clearingVisitor = false; pressed = false; passSide = 0f
                moveDrift(dt, headX, headZ, 0f, 0f, Float.POSITIVE_INFINITY, passing = false)
            } else drift(dt, headX, headZ)
            if (!restingHand && staged && !thing && (showing || galloping || flying)) stayInView(dt, prevX, prevZ, headX, headZ)
            if (pressed) {
                targetSquashY = minOf(targetSquashY, 0.63f)
                targetLean -= 0.06f
                targetTip -= 0.1f
            }
        }
        val movedX = if (carried) carryX else posX - prevX
        val movedZ = if (carried) carryZ else posZ - prevZ
        carryX = 0f; carryZ = 0f
        val nose = heading + headingOffsetRad
        val gear = if (movedX * cos(nose) + movedZ * sin(nose) < 0f) -1f else 1f
        val distMoved = hypot(movedX, movedZ)
        // Sideways and backward the feet step the way it goes.
        var aside = if (distMoved > 1e-4f) wrapAngle(atan2(movedZ, movedX) - nose) else 0f
        if (gear < 0f) aside = wrapAngle(aside - PI.toFloat())
        travel += (aside - travel).coerceIn(-TRAVEL_TURNS * dt, TRAVEL_TURNS * dt)
        speedNow = distMoved / dt
        turnRateNow = turnRate
        // ONE continuous parametric law: speed raises spring and tempo smoothly, lowering duty automatically.
        // Stepping out of the way stays a quick walk, never a gallop.
        // The gait takes it up over a moment, so that no sudden drift jerks the legs.
        val pace = (speedNow / (BASE_SPEED * heightScale)).coerceIn(0f, if (givingWay) DRIFT_GAIT else 2.5f)
        paced += (pace - paced).coerceIn(-GAIT_TAKES_UP * dt, GAIT_TAKES_UP * dt)
        val speedNorm = paced
        effSpring = (motion.spring + (speedNorm - 0.85f).coerceAtLeast(0f) * SPEED_SPRING_GAIN).coerceIn(0f, 1f)
        effTempo = (motion.tempo * (0.75f + 0.45f * speedNorm)).coerceIn(0.2f, 3.5f)
        duty = computeDuty(effSpring)
        effStride = motion.stride.coerceAtLeast(0.05f)

        // Advance phase in exact lockstep with ground distance so carrying feet never slide (delta_p = delta_s * duty / stride).
        if (distMoved > 1e-4f) {
            cyclePhase = ((cyclePhase + gear * distMoved * duty / (effStride * scale)) % 1f + 1f) % 1f
        } else if (abs(turnRate) > 0.05f && motion.carry == MotionCarry.GROUND) {
            // Turning on the spot takes steps.
            cyclePhase = (cyclePhase + abs(turnRate) * footprint * dt * duty / (effStride * scale)) % 1f
        } else if (altitude <= 0.05f && (motion.carry == MotionCarry.FLOAT || motion.wave > 0.15f)) {
            cyclePhase = (cyclePhase + dt * IDLE_WAVE_RATE * effTempo) % 1f
        }

        // Aloft the wings beat by time, not by ground covered.
        if (altitude > 0.05f) cyclePhase = (cyclePhase + dt * FLAP_RATE * effTempo) % 1f

        // Lean and pitch follow speed and turn rate for every carrier.
        val bank = (-turnRateNow * 0.28f * motion.lean).coerceIn(-0.34f, 0.34f)
        val dive = (speedNorm * 0.07f * motion.lean).coerceIn(0f, 0.16f)
        targetRoll += bank; wantCarriedRoll += bank
        targetPitch += dive; wantCarriedPitch += dive

        val bob: Float = when (motion.carry) {
            MotionCarry.ROLL -> {
                if (distMoved > 1e-4f) {
                    rollSpinRad = (rollSpinRad + distMoved / footprint.coerceAtLeast(0.1f)) % (2f * PI.toFloat())
                }
                if (distMoved > 1e-4f && effSpring > 0.2f) {
                    0.05f * (effSpring - 0.2f) * abs(sin(PI.toFloat() * cyclePhase))
                } else 0f
            }
            MotionCarry.FLOAT -> {
                val hover = 0.28f + 0.12f * motion.wave + 0.10f * effSpring
                hover + (0.045f + 0.08f * effSpring) * sin(clockSec * (1.2f + 0.8f * effTempo))
            }
            MotionCarry.GROUND -> {
                if (distMoved <= 1e-4f) {
                    0f
                } else {
                    val u = cyclePhase
                    if (effSpring <= 0.25f) {
                        0.032f * (0.4f + effSpring * 2.2f) * sin(2f * PI.toFloat() * u)
                    } else {
                        val sAmp = ((effSpring - 0.25f) / 0.75f).coerceIn(0f, 1f)
                        when {
                            u < 0.18f -> {
                                targetSquashY = 1f - 0.24f * motion.squash * sAmp
                                -0.07f * sAmp * sin(u / 0.18f * PI.toFloat())
                            }
                            u < 0.80f -> {
                                val f = (u - 0.18f) / 0.62f
                                targetSquashY = 1f + 0.16f * motion.squash * sAmp
                                sin(f * PI.toFloat()) * (0.14f + 0.34f * sAmp)
                            }
                            else -> {
                                val l = (u - 0.80f) / 0.20f
                                targetSquashY = 1f - 0.28f * motion.squash * sAmp * sin(l * PI.toFloat())
                                0f
                            }
                        }
                    }
                }
            }
        }

        // Each beat gathers quickly, lifts the body and lets it sink again; no two are quite alike.
        var beat = 0f
        gathered = 0f
        if (motion.pulse > 0f) {
            pulsed = (pulsed + dt * effTempo * (0.5f + 0.14f * sin(clockSec * 0.23f))) % 1f
            val gather = if (pulsed < 0.25f) sin(pulsed / 0.25f * PI.toFloat() / 2f) else cos((pulsed - 0.25f) / 0.75f * PI.toFloat() / 2f)
            val strength = motion.pulse * (0.8f + 0.2f * sin(clockSec * 0.37f))
            targetSquashY += PULSE_SQUASH * strength * gather
            gathered = gather.coerceIn(0f, 1f)
            beat = PULSE_RISE * strength * (sin(2f * PI.toFloat() * (pulsed - 0.15f)) + 1f) / 2f
        }

        // Breathing.
        if (alive) targetSquashY += BREATH * sin(clockSec * 1.7f)

        // Lying flat, whoever has legs lets the belly down between them; the feet stay on the ground.
        if (posture == Posture.FLAT && motion.carry == MotionCarry.GROUND && can.gallop > 0f) {
            targetY = minOf(targetY, -FLAT_SINK * postureAmount)
        }

        // A greeting still needs a readable silhouette when an authored gesture or locomotion supplies the pose.
        if (alive && !thing && !legged && !touched && !showing && mind.age < ANSWER_POSE_SEC) {
            val strength = when (mind.stage) {
                Stage.NEAR -> 0.18f
                Stage.REACH -> 0.24f
                else -> 0f
            }
            if (strength > 0f) {
                val share = strength * envelope(mind.age / ANSWER_POSE_SEC)
                targetSquashY = if (carriage == Character.BOLD) maxOf(targetSquashY, 1f + share)
                    else minOf(targetSquashY, 1f - share)
            }
        }

        joltSec = (joltSec - dt).coerceAtLeast(0f)
        nodSec = (nodSec - dt).coerceAtLeast(0f)
        noticeSec = (noticeSec - dt).coerceAtLeast(0f)
        val poseRate = if (activeSteps.isNotEmpty() && answerSec < 0.25f) TOUCH_START_POSE_RATE else POSE_RATE
        val poseAlpha = 1f - exp(-poseRate * dt)
        pitchRad += (targetPitch - pitchRad) * poseAlpha
        rollRad += (targetRoll - rollRad) * poseAlpha
        carriedPitch += (wantCarriedPitch - carriedPitch) * poseAlpha
        carriedRoll += (wantCarriedRoll - carriedRoll) * poseAlpha
        squashY += (targetSquashY - squashY) * poseAlpha
        poseScale += (targetScale - poseScale) * poseAlpha
        poseY += ((targetY + bob + beat) * heightScale - poseY) * poseAlpha

        val stanceAlpha = 1f - exp(-STANCE_RATE * dt)
        tip += (targetTip - tip) * stanceAlpha
        lean += (targetLean - lean) * stanceAlpha
        spread += (targetSpread - spread) * stanceAlpha
        flankRad -= leant
        val ownFlank = own?.takeIf { it.active }?.pose?.flank ?: 0f
        if (relation.word == BondWord.ROLL_OVER) flankRad = relation.flank
        else if (own?.active == true && own.word == OwnWord.ROLL_OVER) flankRad = ownFlank
        else {
            flankRad = wrapAngle(flankRad)
            flankRad += (relation.flank + ownFlank - flankRad) * poseAlpha
        }
        flankRad += leant
        // A very large body bends its neck down to the person, so that its face can be seen.
        val near = mind.stage == Stage.NEAR || mind.stage == Stage.REACH
        val bend = if (alive && frame.real && near && relation.word != BondWord.ROAR) ((frame.top - if (big && friendly) EYE else TOWERS) / 1.5f).coerceIn(0f, 1f) else 0f
        peer += (bend - peer) * (1f - exp(-PEER_RATE * dt))
        rise += (targetRise - rise) * stanceAlpha
        curl += (targetCurl - curl) * stanceAlpha

        // The jolt of a touch and the smaller start on noticing lie on top, so no other pose can hide them.
        val j = if (joltSec > 0f) 1f - joltSec / JOLT_SEC else 0f
        val jolt = if (joltSec > 0f) sin(PI.toFloat() * j).let { it * it } else 0f
        val notice = if (noticeSec > 0f) sin(PI.toFloat() * (1f - noticeSec / NOTICE_SEC)) else 0f
        val mine = own?.takeIf { it.active }
        val top = if (frame.top > 0f) frame.top else frame.radius
        val ownLift = when {
            mine == null -> 0f
            mine.word == OwnWord.ROLL_OVER -> top * 0.5f * (1f - cos(mine.pose.flank))
            else -> mine.pose.lift * (1f - 0.6f * bulk) * heightScale
        }
        hop += (relation.lift + ownLift + jump(dt) - hop) * poseAlpha
        // A thing gives way where it is pressed and springs back; the living start up.
        val bounce = if (thing || !alive) -sin(2f * PI.toFloat() * j) * (1f - j) * 0.2f else 0.12f * jolt
        scaleMul = minOf(MAX_SIZE, poseScale + bounce + (if (thing) 0.05f else 0.1f) * notice)
        offsetY = poseY + hop + altitude + if (alive) 0.18f * jolt * (1f - 0.5f * bulk) * heightScale else 0f
        shape(dt)
        // It draws itself up and lifts its front: feet stay where they are.
        if (alive) {
            pitchRad -= 0.16f * notice * dt * POSE_RATE
            carriedPitch -= 0.16f * notice * dt * POSE_RATE
        }
        if (!alive) rollRad += 0.05f * jolt * sin(j * 6f * PI.toFloat())
    }

    private fun sense(dt: Float, dist: Float, headX: Float, headZ: Float) {
        if (lastDist.isNaN()) { lastDist = dist; lastHeadAtX = headX; lastHeadAtZ = headZ }
        val step = hypot(headX - lastHeadAtX, headZ - lastHeadAtZ)
        // The part of the person's own step that brings them nearer, apart from the body's moving.
        val before = hypot(lastHeadAtX - atX, lastHeadAtZ - atZ)
        val k = 1f - exp(-6f * dt)
        // A jump of the tracked head is not a movement.
        val jumped = step > 1f
        approach += ((if (jumped) 0f else (before - dist) / dt) - approach) * k
        headSpeed += ((if (jumped) 0f else step / dt) - headSpeed) * k
        headVelX += ((if (jumped) 0f else (headX - lastHeadAtX) / dt) - headVelX) * k
        headVelZ += ((if (jumped) 0f else (headZ - lastHeadAtZ) / dt) - headVelZ) * k
        stillSec = if (headSpeed < 0.15f) stillSec + dt else 0f
        // Who is suddenly there has not come gently: until it can be seen whole again, it is not left standing against them.
        // Seen whole, it goes on round to their eyes while they stand; who then walks up has come gently.
        // Let drift decide whether to make room at the new landing.
        if (jumped) madeRoom = false
        jumpedIn = (jumped || jumpedIn) && (dist < viewDist(headX, headZ) - ROOM_SLACK || madeRoom && approach <= OWN_STARTLED)
        if (!jumped && mind.stage != Stage.ALONE) {
            // Only the person's own steps count, not the turning of the body under them.
            var turned = atan2(headZ - atZ, headX - atX) - atan2(lastHeadAtZ - atZ, lastHeadAtX - atX)
            if (turned > PI.toFloat()) turned -= 2f * PI.toFloat()
            if (turned < -PI.toFloat()) turned += 2f * PI.toFloat()
            arc += turned
        }
        lastDist = dist; lastHeadAtX = headX; lastHeadAtZ = headZ
        if (!waits && alive && (!thing || answerOnNear) && mind.feel(dt, dist, approach, headSpeed, reachEdge, nearEdge, noticeEdge, jumped)) enter(headX, headZ)
    }

    /** A new stage begins: the one start, call or step that belongs to it. */
    private fun enter(headX: Float, headZ: Float) {
        if (mind.stage != Stage.ALONE) stopIdle()
        shuffle = 0f
        val startled = mind.rushed
        when (mind.stage) {
            Stage.ALONE -> {
                nearAnswered = false
                greeted = false; stayed = false; wentRound = false; arc = 0f
                gaveX = Float.NaN
            }
            Stage.LEAVING -> {
                nearAnswered = false
                nodSec = NOD_SEC
                // Nobody left to surprise.
                if (activeSteps === staySteps || activeSteps === visitSteps) { activeSteps = emptyList(); stepIdx = -1 }
                due = emptyList()
                if (greeted) owe(manners.farewell)
                // A farewell cannot wait: they are going.
                quietSec = QUIET_SEC + 1f
                greeted = false; stayed = false; wentRound = false; arc = 0f
            }
            Stage.NOTICED -> noticeSec = NOTICE_SEC
            Stage.NEAR -> {
                noticeSec = NOTICE_SEC
                if (startled) joltSec = JOLT_SEC
                if (!greeted) { greeted = true; arc = 0f; owe(greetSteps) }
                for (s in plan.near) {
                    if (s.action == LifeAction.CALL) callNow = true
                    if (s.action in CUES) worldFx = s.action
                }
                if (answerOnNear && !nearAnswered && activeSteps.isEmpty() && plan.touch.isNotEmpty()) {
                    nearAnswered = true
                    startNextTouch(headX, headZ)
                }
            }
            Stage.REACH -> {
                noticeSec = NOTICE_SEC
                callNow = true
                // Who came at once into its reach is greeted as well.
                if (!greeted) { greeted = true; arc = 0f; owe(greetSteps) }
                if (startled) joltSec = JOLT_SEC
                if (answerOnNear && !nearAnswered && activeSteps.isEmpty() && plan.touch.isNotEmpty()) {
                    nearAnswered = true
                    startNextTouch(headX, headZ)
                }
            }
        }
    }

    /**
     * A being under [SMALL_STATURE] stays by a person who stands still (IW-75): within about 4 m, nearer the more it
     * follows and wonders; a shy one keeps to the edge of view.
     */
    private fun company(): Float {
        if (stature == null || stature >= SMALL_STATURE) return 0f
        val temper = plan.effectiveTemper()
        val follow = bond.space.follow
        val wished = if (temper.fear > 0.55f || follow < 0.2f) 4f else 3.8f - 1.1f * follow - 0.6f * temper.curiosity
        return maxOf(wished, SEEN_WHOLE / 0.9f + 0.15f)
    }

    /** True when this frame belongs to its own life: nobody about, or somebody it has got used to (IW-73). */
    private fun ownTurn(dt: Float, dist: Float, headX: Float, headZ: Float): Boolean {
        val own = own ?: return false
        val circling = headSpeed > OWN_STARTLED && abs(approach) < OWN_STARTLED
        val coming = dist < noticeEdge + 2f && (approach > OWN_STARTLED || headSpeed > OWN_STARTLED && !circling)
        // Who has stood so long is no visit that needs an answer (IW-148).
        val stands = stillSec > USED_REACH
        // Left out of their sight, it does not wait to be got used to before it comes back.
        val lost = staged && !inView(headX, headZ)
        val used = stands || lost || circling && own.active || when (mind.stage) {
            Stage.ALONE -> true
            Stage.NOTICED -> stillSec > USED_FAR
            Stage.NEAR -> stillSec > USED_NEAR
            Stage.REACH -> stillSec > USED_REACH
            Stage.LEAVING -> false
        }
        if (coming || !used || flying) {
            own.suspend()
            own.rest(dt, headX, headZ)
            return false
        }
        // A moment for them in between: it goes on with what it was at afterwards. Whoever is within its reach has all of it.
        if (relation.word != null || relation.contact || hypot(giveX, giveZ) > OWN_PUSHED || madeRoom || dist < viewDist(headX, headZ) - ROOM_SLACK ||
            friendly && !stands && !lost && dist < standOff(headX, headZ) + WITHIN_REACH
        ) {
            own.suspend()
            own.rest(dt, headX, headZ)
            return false
        }
        // Never a place it would have to give way from, nor one where they could not see all of it.
        val off = maxOf(maxOf(minHeadDist, relation.floor) + if (mind.stage == Stage.ALONE) 0.5f else 0.3f, comeDist(headX, headZ))
        own.lookX = lookX; own.lookZ = lookZ
        own.front = if (staged) front else null
        own.advance(dt, atX, atZ, footprint, headX, headZ, off)
        val pose = own.pose
        if (own.walking) goBefore(own.goalX, own.goalZ, CreatureNumbers.SPEED * sizeSpeedScale * paceScale * own.pace, headX, headZ, OWN_LEASH)
        else {
            if (!own.faceTo.isNaN()) { faceOn = true; faceTo = wrapAngle(own.faceTo - headingOffsetRad) }
        }
        targetSquashY = pose.height; targetTip = pose.tip; targetLean = pose.lean; targetSpread = pose.spread
        targetPitch = pose.pitch
        if (own.ripple) worldFx = LifeAction.WATER_RING
        return true
    }

    private fun inView(headX: Float, headZ: Float): Boolean =
        front.holds(atX, atZ, headX, headZ) || front.sees(atX, atZ, headX, headZ, lookX, lookZ)

    /** As [goTo], but while staged only to a place before the person, however far they have walked. */
    private fun goBefore(x: Float, z: Float, speedAt: Float, headX: Float, headZ: Float, leash: Float = LEASH) {
        if (!staged) return goTo(x, z, speedAt, leash)
        front.keep(x, z, headX, headZ)
        // It does not walk through them: from behind or beside it goes round, a part at a time.
        val from = atan2(atZ - headZ, atX - headX)
        val round = wrapAngle(atan2(front.z - headZ, front.x - headX) - from)
        if (abs(round) > ROUND_STEP) {
            val d = hypot(atX - headX, atZ - headZ).coerceIn(front.near + STAGE_CLEAR, maxOf(front.far, front.near + STAGE_CLEAR))
            val a = from + if (round < 0f) -ROUND_STEP else ROUND_STEP
            goTo(headX + cos(a) * d, headZ + sin(a) * d, speedAt, Float.MAX_VALUE)
        } else goTo(front.x, front.z, speedAt, Float.MAX_VALUE)
    }

    /** What the body does while the person is about: one thing for each stage, held. */
    private fun live(dt: Float, headX: Float, headZ: Float, toward: Float) {
        // Someone who only stands there is got used to.
        val fresh = 1f - ((stillSec - CALM_AFTER) / CALM_OVER).coerceIn(0f, 1f) * 0.75f
        // A pose is an answer (IW-68): it comes with the stage and goes again, and the body stands as it was drawn.
        val answering = mind.age < ANSWER_POSE_SEC
        // A low body goes on looking up at the face of who stands over it.
        if (mind.stage == Stage.REACH && frame.real && frame.top < EYE * 0.6f) targetTip = 0.05f
        if (answering) when (mind.stage) {
            Stage.ALONE -> Unit
            Stage.NOTICED -> {
                // Head up, toward them.
                targetPitch = -0.13f * fresh; targetY = 0.07f * fresh
                targetSquashY = 1f + 0.07f * fresh; targetTip = 0.07f * fresh
            }
            Stage.NEAR -> {
                // Less than at arm's length, so that the two answers are told apart.
                val much = 0.8f
                when (carriage) {
                    // Draws back, the front low.
                    Character.SHY -> stance(0.82f, -0.05f, -0.03f, 0.0f, much)
                    // Rises with the front.
                    Character.BOLD -> stance(1.18f, 0.06f, 0.015f, 0.03f, much)
                    // Leans forward.
                    Character.CURIOUS -> { stance(0.86f, 0.03f, 0.05f, 0.0f, much); if (mind.age < TILT_SEC) targetRoll = 0.1f * much }
                    // Bows and bounces.
                    Character.PLAYFUL -> {
                        stance(0.84f, -0.07f, 0.015f, 0.04f, much)
                        if (mind.age < 2f) targetY = abs(sin(mind.age * PI.toFloat())) * (0.2f + 0.2f * can.leap) * (1f - 0.6f * bulk)
                    }
                }
                if (long) { targetRise = 0.15f * much; targetCurl = 0.15f * much }
            }
            Stage.REACH -> {
                // A long body shows it with its shape: the front third up, the rest curled nearer.
                if (long) { targetRise = if (relation.word == BondWord.ROAR) 0.45f else if (carriage == Character.SHY) 0.75f else 1f; targetCurl = 1f }
                when (carriage) {
                    Character.SHY -> stance(0.63f, -0.1f, -0.06f, 0.0f, 1f)
                    Character.BOLD -> stance(1.38f, 0.1f, 0.025f, 0.08f, 1f)
                    Character.CURIOUS -> { stance(0.68f, if (frame.real && frame.top < EYE * 0.6f) 0.1f else 0.06f, 0.1f, 0.03f, 1f); targetRoll = 0.12f * sin(mind.age * 3f) }
                    Character.PLAYFUL -> {
                        stance(0.66f, -0.11f, 0.025f, 0.1f, 1f)
                        targetY = abs(sin(mind.age * 3.5f)) * 0.2f * (1f - 0.6f * bulk)
                        targetRoll = 0.14f * sin(mind.age * 3.5f)
                    }
                }
            }
            Stage.LEAVING -> {
                // Draws itself up to look after them.
                targetTip = 0.07f; targetY = 0.06f; targetSquashY = 1.07f
                if (nodSec > 0f) targetPitch = 0.32f * sin(PI.toFloat() * (1f - nodSec / NOD_SEC))
            }
        }
        visit(dt, headX, headZ)
    }

    /** The body's part of a visit's step, from its wind-up to its soft end; and the low head of one crowded. */
    private fun gestures(dt: Float, dist: Float) {
        val step = if (activeSteps.isNotEmpty() && activeSteps === visitSteps) activeSteps.getOrNull(stepIdx) else null
        quietSec = if (activeSteps.isEmpty()) quietSec + dt else 0f
        val near = if (big && alive && dist < length) 1f else 0f
        bashful += (near - bashful) * (1f - exp(-BASHFUL_RATE * dt))
        if (bashful > 0.01f) { targetPitch += 0.2f * bashful; targetTip -= 0.1f * bashful }
        val made = step?.takeIf { it.action in BODY_STEPS }
        if (made != null) {
            gesture = made.action
            gestureProgress = (stepSec / made.secs).coerceIn(0f, 1f)
        }
        // Cut short, it still comes back softly and never in one frame.
        val want = if (made != null) envelope(gestureProgress) else 0f
        gestureAmount += (want - gestureAmount).coerceIn(-GESTURE_RATE * dt, GESTURE_RATE * dt)
        if (made == null && abs(gestureAmount) < 0.001f) { gesture = null; gestureAmount = 0f; gestureProgress = 0f }
        if (made == null) return
        val e = gestureAmount
        when (made.action) {
            LifeAction.CROUCH, LifeAction.LIE_DOWN, LifeAction.FLATTEN -> { targetTip = -0.3f * e; targetPitch = 0.3f * e }
            LifeAction.REAR -> targetTip = 0.3f * e
            LifeAction.NOD -> targetPitch = 0.45f * e * abs(sin(gestureProgress * made.times * PI.toFloat()))
            else -> Unit
        }
    }

    private fun owe(steps: List<LifeStep>) {
        if (steps.isEmpty()) return
        // On legs or wings, a moment of a visit is made large and slow enough to be read from across the room. Without them
        // one slow step hides the ones after it: those stay as told.
        due = steps.map { if (legged && it.action in BODY_STEPS) it.copy(strength = 1f, secs = it.secs.coerceIn(2.4f, 4f)) else it }
        dueSec = DUE_SEC
    }

    /** Once each to a visitor: what is done when they stand a while, and when they walk round. */
    private fun visit(dt: Float, headX: Float, headZ: Float) {
        if (!alive) return
        val close = mind.stage == Stage.NEAR || mind.stage == Stage.REACH
        val free = activeSteps.isEmpty() && relation.word == null && !flying
        if (greeted && close && free && due.isEmpty()) {
            if (!wentRound && abs(arc) > ROUND_RAD) {
                wentRound = true
                owe(roundSteps)
            } else if (!stayed && stillSec > STAY_SEC && trickRest <= 0f && staySteps.isNotEmpty()) {
                stayed = true
                trickRest = TRICK_GAP_SEC
                owe(staySteps)
            }
        }
        if (due.isEmpty()) return
        dueSec -= dt
        if (free && !galloping && quietSec > QUIET_SEC) {
            visitSteps = due
            startList(due, headX, headZ)
            due = emptyList()
        } else if (dueSec <= 0f) due = emptyList()
    }

    /** One form of the whole body, told by its outline and not by its size. */
    private fun stance(height: Float, tipped: Float, leaning: Float, wide: Float, much: Float) {
        targetSquashY = 1f + (height - 1f) * much
        targetTip = tipped * much; targetLean = leaning * much; targetSpread = wide * much
    }

    /** The word it is acting out lies over its carriage; a small shifting of weight never stops. */
    private fun act(dt: Float) {
        if (!alive) return
        targetSquashY = (targetSquashY * relation.height).coerceIn(minOf(targetSquashY, 0.68f), maxOf(targetSquashY, 1.38f))
        targetTip = (targetTip + relation.tip).coerceIn(minOf(targetTip, -0.11f), maxOf(targetTip, 0.11f))
        targetLean = (targetLean + relation.lean).coerceIn(-0.1f, 0.1f)
        targetSpread = (targetSpread + relation.spread).coerceAtMost(maxOf(targetSpread, 0.09f))
        targetPitch += relation.pitch
        // Up close nothing of it swings or curls round at them.
        if (relation.contact) { targetCurl = 0f; targetRise = 0f }
        // Standing with nothing to do it still moves: from one side to the other, and the head after it.
        val standing = own?.active == true && abs(speed) < 0.05f && activeSteps.isEmpty() && !flying
        shifting = if (standing) sin(clockSec * 0.45f) * sin(clockSec * 0.17f + 1f) else 0f
        if (mind.stage != Stage.ALONE || standing) {
            val shift = WEIGHT * sin(clockSec * 0.45f) * sin(clockSec * 0.17f + 1f)
            targetRoll += shift; wantCarriedRoll += shift
        }
        if (standing) {
            val look = STANDING_PITCH * sin(clockSec * 0.61f + 2f)
            targetPitch += look; wantCarriedPitch += look
        }
        // Now and then something else catches its eye, while nobody is close or nobody does anything.
        glanceIn -= dt
        if (glanceIn <= -GLANCE_SEC) glanceIn = 5f + rng.nextFloat() * 6f
        val free = relation.word == null && (mind.stage == Stage.ALONE || stillSec > LONG_STILL)
        glance = if (free && glanceIn < 0f) (if (glanceIn < -GLANCE_SEC / 2f) 0.3f else -0.3f) else 0f
    }

    /** Between two things of its own life, with nobody asking anything of it: it idles, and now and then it runs. */
    private fun ownAccord(dt: Float, headX: Float, headZ: Float) {
        if (activeSteps.isEmpty()) idling = false
        idleIn -= dt; runIn -= dt; flyIn -= dt
        // A show has its own rules for when it ends.
        if (showing) return
        val free = alive && !thing && !flying && relation.word == null && !relation.contact && (due.isEmpty() || galloping) &&
            !givingWay && !madeRoom && lookLeft <= 0f && approach <= OWN_STARTLED && headSpeed <= OWN_STARTLED
        if (!free) { stopIdle(); stopRun(); return }
        if (galloping || idling || activeSteps.isNotEmpty()) return
        // All of this lies between two things of a life of its own: what has none stays as it rests.
        if (own?.between != true) return
        val there = hypot(headX - atX, headZ - atZ) < maxOf(ATTENTION, noticeEdge + 1f)
        if (flyIn <= 0f && there && can.fly >= FLIES_FROM && motion.carry == MotionCarry.GROUND) {
            // One that stands on the ground and can fly takes off now and then.
            flyIn = FLY_GAP * (1.5f - can.fly) * (1f + stir.nextFloat())
            takeOff(headX, headZ, false)
        } else if (runIn <= 0f && there && can.gallop >= RUNS_FROM && motion.carry == MotionCarry.GROUND) {
            runStyle = Feat.GALLOP; runSec = 0f; boundPhase = 0f; leapt = false; sinceFeat = 0f
            runIn = RUN_GAP * (1.5f - can.gallop) * (1f + stir.nextFloat())
            own?.suspend()
        } else if (idleIn <= 0f && idleSteps.isNotEmpty()) {
            idleIn = IDLE_GAP * (1f + stir.nextFloat())
            visitSteps = idleSteps
            startList(idleSteps, headX, headZ)
            idling = activeSteps.isNotEmpty()
        }
    }

    private fun stopIdle() {
        if (!idling) return
        idling = false
        activeSteps = emptyList(); stepIdx = -1
        baseCrouchY = 0f
    }

    private fun stopRun() {
        runSec = -1f; boundFront = 0f; boundRear = 0f
    }

    /** A loop before the person, or round them once it is no longer kept before them; the body gathers and stretches. */
    private fun gallop(dt: Float, headX: Float, headZ: Float) {
        runSec += dt
        val rolls = motion.carry == MotionCarry.ROLL
        // What rolls has gone round, and then rolls on to the middle before them and stops there.
        val last = rolls && (staged || thing) && runSec >= RUN_SEC
        if (runSec >= RUN_SEC && (!last || runSec >= RUN_SEC + ROLL_IN_SEC)) { stopRun(); return }
        val pace = CreatureNumbers.SPEED * sizeSpeedScale * paceScale * when (runStyle) {
            Feat.CREEP -> CREEP_PACE
            Feat.LEAP -> CREEP_PACE
            else -> 1.5f + can.gallop
        }
        if (thing && rolls) {
            // The roll is an entrance of its own. Keep the route chosen when it sets out.
            if (runSec <= dt) {
                val d = (front.near + front.far) / 2f
                if (staged) front.place(d, 0f, headX, headZ)
                rollX = if (staged) front.x else atX
                rollZ = if (staged) front.z else atZ
                rollRadius = if (staged) minOf(RUN_LOOP * (front.far - front.near) / 2f, d * sin(Forestage.HALF)) else length + RUN_ROOM
            }
            val a = atan2(atZ - rollZ, atX - rollX) + runWay(rollX, rollZ) * RUN_AHEAD
            val radius = if (last) 0f else rollRadius
            goTo(rollX + cos(a) * radius, rollZ + sin(a) * radius, pace, Float.MAX_VALUE)
            if (last && hypot(rollX - atX, rollZ - atZ) < CreatureNumbers.REACH_EPS) stopRun()
            return
        }
        if (last) {
            front.place((front.near + front.far) / 2f, 0f, headX, headZ)
            goTo(front.x, front.z, pace, Float.MAX_VALUE)
            if (hypot(front.x - atX, front.z - atZ) < CreatureNumbers.REACH_EPS) stopRun()
            return
        }
        if (staged) {
            val d = (front.near + front.far) / 2f
            // The loop keeps clear of the near edge: whoever runs it overshoots a little.
            val r = minOf(RUN_LOOP * (front.far - front.near) / 2f, d * sin(Forestage.HALF))
            front.place(d, 0f, headX, headZ)
            val a = atan2(atZ - front.z, atX - front.x) + runWay(front.x, front.z) * RUN_AHEAD
            goTo(front.x + cos(a) * r, front.z + sin(a) * r, pace, Float.MAX_VALUE)
        } else {
            // Wide of the room it needs to be seen in, or it would stop to make room.
            val d = maxOf(hypot(atX - headX, atZ - headZ), maxOf(comeDist(headX, headZ), length) + RUN_ROOM)
            val a = atan2(atZ - headZ, atX - headX) + runWay(headX, headZ) * RUN_AHEAD / 2f
            goTo(headX + cos(a) * d, headZ + sin(a) * d, pace)
        }
        // Low and long it goes, without a bound.
        if (runStyle == Feat.CREEP || rolls) return
        if (runStyle == Feat.LEAP) {
            if (leapSec < 0f && leapRest <= 0f) leapSec = 0f
            return
        }
        // A short leg bounds more often than a long one.
        boundPhase += dt * 2f * PI.toFloat() * BOUND_RATE / heightScale
        val much = minOf(runSec / RUN_EASE, (RUN_SEC - runSec) / RUN_EASE, 1f)
        boundFront = sin(boundPhase) * much
        boundRear = sin(boundPhase - BOUND_LAG) * much
        targetSquashY = 1f - BOUND_SQUASH * boundFront
        targetPitch = BOUND_PITCH * cos(boundPhase) * much
        if (can.leap >= LEAPS_FROM && leapSec < 0f && leapRest <= 0f) {
            val way = heading + headingOffsetRad
            val reach = footprint + abs(speed) * LEAP_SEC / 2f
            val ahead = obstacles.any {
                small(it) && (it.x - atX) * cos(way) + (it.z - atZ) * sin(way) in 0f..reach + it.radius &&
                    abs((it.z - atZ) * cos(way) - (it.x - atX) * sin(way)) < it.radius + footprint
            }
            // With nothing in the way it still jumps once, over the grass.
            if (ahead || !leapt && runSec > RUN_SEC / 3f) { leapSec = 0f; leapt = true }
        }
    }

    private fun runWay(x: Float, z: Float): Float {
        if (runSec <= RUN_EASE / 8f) {
            val round = atan2(atZ - z, atX - x) + PI.toFloat() / 2f
            runWay = if (cos(heading + headingOffsetRad - round) >= 0f) 1f else -1f
        }
        return runWay
    }

    /** What it can jump over: on the ground, and small beside it. */
    private fun small(o: Obstacle): Boolean = o.kind in LOW_THINGS && o.radius <= footprint

    /** The height of a jump just now. */
    private fun jump(dt: Float): Float {
        leapRest = (leapRest - dt).coerceAtLeast(0f)
        if (leapSec < 0f) return 0f
        leapSec += dt
        if (leapSec >= LEAP_SEC) { leapSec = -1f; leapRest = LEAP_REST; return 0f }
        return sin(PI.toFloat() * leapSec / LEAP_SEC) * (0.3f + 0.6f * can.leap) * (1f - 0.4f * bulk) * heightScale
    }

    private fun takeOff(headX: Float, headZ: Float, down: Boolean) {
        if (!alive || flying) return
        diving = down
        sinceFeat = 0f
        flightSec = 0f
        flightAngle = atan2(atZ - headZ, atX - headX)
    }

    /** One flight from start to end: gather, climb, go round over the person, come down. It always ends on the ground. */
    private fun fly(dt: Float, headX: Float, headZ: Float, engaged: Boolean) {
        if (!flying) {
            altitude = 0f
            return
        }
        // With the person gone it lands at once.
        if (!engaged && flightSec < LAND_AT) flightSec = LAND_AT
        flightSec += dt
        val height = (0.8f + 1.4f * maxOf(can.fly, can.dive)) * (1f - 0.35f * bulk)
        var goal = 0f
        if (diving) {
            // Down as far as its floating leaves room, along there, and up again.
            val hover = minOf((0.28f + 0.12f * motion.wave + 0.1f * effSpring) * heightScale, DIVE_DEEPEST)
            // In water, about its own length; over dry ground there is nothing to go into.
            val depth = if (wet) maxOf(hover, minOf(length, DIVE_LONGEST)) else hover
            if (flightSec < LAND_AT - DIVE_UP) goal = -depth
            if (goal < altitude - 0.05f) targetPitch += DIVE_PITCH
            else if (goal > altitude + 0.05f) targetPitch -= DIVE_PITCH
        }
        if (flightSec >= (if (diving) 0f else GATHER_SEC) && flightSec < LAND_AT) {
            // Before them, the middle of it at their eyes or a little above, so that it stays in their view.
            if (!diving) goal = if (staged) maxOf(LOW_FLIGHT, EYE + EYE_LIFT - frame.top / 2f) else height
            flightAngle += dt * 0.75f
            val r = minHeadDist + 0.5f
            if (staged) {
                // An arc before them, to and fro, where it is large and whole in their sight.
                val d = maxOf((front.near + front.far) / 2f, comeDist(headX, headZ)).coerceAtMost(ARC_FARTHEST)
                front.place(maxOf(d + ARC_DEEP * cos(flightAngle * 1.6f), comeDist(headX, headZ), front.near + STAGE_CLEAR), Forestage.HALF * sin(flightAngle * 1.6f), headX, headZ)
                goTo(front.x, front.z, CreatureNumbers.SPEED * sizeSpeedScale * 1.7f, Float.MAX_VALUE)
            } else goTo(headX + cos(flightAngle + 0.6f) * r, headZ + sin(flightAngle + 0.6f) * r, CreatureNumbers.SPEED * sizeSpeedScale * 1.7f)
        } else {
            goBefore(0f, 0f, CreatureNumbers.SPEED * sizeSpeedScale, headX, headZ)
        }
        val rate = if (goal > altitude) CLIMB_RATE else SINK_RATE
        altitude += ((goal - altitude) * 2.5f).coerceIn(-rate, rate) * dt
        if (flightSec >= LAND_AT && abs(altitude) < 0.02f) {
            altitude = 0f
            flightSec = -1f
        }
    }

    /** Which form fits what the body is doing now. A form of its own answer is held for some seconds. */
    private fun shape(dt: Float) {
        var p = Posture.DRAWN
        var a = 0f
        fun take(form: Posture, amount: Float) { p = form; a = amount }
        var own = false
        if (galloping && runStyle == Feat.CREEP) take(Posture.STRETCH, 1f)
        else if (galloping) take(Posture.STRETCH, ((boundFront + 1f) / 2f) * can.gallop)
        else if (alive) {
            val step = activeSteps.getOrNull(stepIdx)
            when {
                gesture != null && step?.action == LifeAction.REAR -> take(Posture.REAR, gestureAmount.coerceAtLeast(0f))
                gesture != null && step?.action == LifeAction.SPREAD -> take(Posture.SPREAD, gestureAmount.coerceAtLeast(0f))
                gesture != null && (step?.action == LifeAction.CROUCH || step?.action == LifeAction.FLATTEN) ->
                    take(Posture.FLAT, gestureAmount.coerceAtLeast(0f))
                idling && step?.action == LifeAction.COIL -> take(Posture.COIL, step.strength)
                idling && step?.action == LifeAction.FLATTEN -> take(Posture.FLAT, step.strength)
                step?.action == LifeAction.REAR -> take(Posture.REAR, maxOf(can.rear, step.strength))
                step?.action == LifeAction.COIL -> take(Posture.COIL, maxOf(can.coil, step.strength))
                step?.action == LifeAction.FLATTEN -> take(Posture.FLAT, maxOf(can.flat, step.strength))
                step?.action == LifeAction.SPREAD -> take(Posture.SPREAD, maxOf(can.spread, step.strength))
                step?.action == LifeAction.STRETCH -> take(Posture.STRETCH, step.strength)
                step?.action == LifeAction.CROUCH || step?.action == LifeAction.LIE_DOWN -> take(Posture.FLAT, can.flat * step.strength)
                flying -> when {
                    diving -> take(Posture.STRETCH, 0.8f)
                    flightSec < GATHER_SEC -> take(Posture.FLAT, 0.6f)
                    flightSec < GATHER_SEC + 1.4f || flightSec >= LAND_AT + 0.8f -> take(Posture.SPREAD, can.spread)
                    else -> take(Posture.STRETCH, 0.8f)
                }
                else -> {
                    own = true
                    val much = when {
                        mind.age >= ANSWER_POSE_SEC && relation.word != BondWord.ROAR -> 0f
                        mind.stage == Stage.NEAR -> 0.6f
                        mind.stage == Stage.REACH -> 1f
                        else -> 0f
                    }
                    if (much > 0f) when (carriage) {
                        Character.SHY -> take(Posture.FLAT, much * maxOf(can.flat, 0.4f))
                        Character.BOLD ->
                            // All the way up only while it roars; otherwise the face stays where they can see it.
                            // One that towers over them never goes up: they would lose its face.
                            if (frame.real && frame.top > TOWERS) Unit
                            else if (can.rear >= can.spread * 0.8f) take(Posture.REAR, much * can.rear * if (relation.word == BondWord.ROAR) ROAR_REAR else HELD_REAR) else take(Posture.SPREAD, much * can.spread)
                        Character.PLAYFUL -> take(Posture.SPREAD, much * can.spread)
                        Character.CURIOUS -> Unit
                    }
                }
            }
        }
        formHeld += dt
        val letGo = mind.stage == Stage.LEAVING || mind.stage == Stage.ALONE
        if (own && p == Posture.DRAWN && posture != Posture.DRAWN && formHeld < FORM_SEC && !letGo) return
        if (p != posture) formHeld = 0f
        posture = p
        postureAmount = a.coerceIn(0f, 1f)
    }

    /** Nobody about: it stands at its spot. Someone far off sees it stroll to a new one now and then. */
    private fun rest(dt: Float, headX: Float, headZ: Float, engaged: Boolean) {
        if (!alive) return
        if (!engaged) { spotX = 0f; spotZ = 0f }
        val there = hypot(atX - spotX, atZ - spotZ) < CreatureNumbers.REACH_EPS
        if (engaged && there && mind.stage == Stage.ALONE && !staged) {
            strollIn -= dt
            if (strollIn <= 0f) stroll(headX, headZ)
        }
        if (staged && !inView(headX, headZ)) {
            goBefore(atX, atZ, CreatureNumbers.SPEED * sizeSpeedScale, headX, headZ)
            spotX = front.x; spotZ = front.z
        } else if (ownBegun && staged) Unit
        else if (hypot(atX - spotX, atZ - spotZ) >= CreatureNumbers.REACH_EPS) goTo(spotX, spotZ, CreatureNumbers.SPEED * sizeSpeedScale * 0.6f)
        else if (!engaged) { faceOn = true; faceTo = initialHeading }
    }

    /** Picks another place to stand, clear of things and well outside where the person would be noticed. */
    private fun stroll(headX: Float, headZ: Float) {
        strollIn = nextStroll()
        repeat(STROLL_TRIES) {
            val a = rng.nextFloat() * 2f * PI.toFloat()
            val r = STROLL_MIN + rng.nextFloat() * STROLL_MORE
            val x = cos(a) * r
            val z = sin(a) * r
            if (hypot(x - atX, z - atZ) >= STROLL_MIN && hypot(x - headX, z - headZ) > noticeEdge + 1f &&
                obstacles.none { hypot(x - it.x, z - it.z) < it.radius + footprint }
            ) {
                spotX = x; spotZ = z
                return
            }
        }
    }

    private fun nextStroll(): Float = STROLL_GAP + rng.nextFloat() * STROLL_GAP

    private fun goTo(x: Float, z: Float, speedAt: Float, leash: Float = LEASH) {
        val r = hypot(x, z)
        val k = if (r > leash) leash / r else 1f
        goalOn = true; wantX = x * k; wantZ = z * k; wantSpeed = speedAt
    }

    private fun behindSomething(headX: Float, headZ: Float) {
        var big: Obstacle? = null
        for (o in obstacles) if (o.radius >= 1.2f && (big == null || hypot(o.x - atX, o.z - atZ) < hypot(big.x - atX, big.z - atZ))) big = o
        if (big != null) {
            val ax = big.x - headX; val az = big.z - headZ
            val al = hypot(ax, az).coerceAtLeast(1e-3f)
            targetX = big.x + ax / al * (big.radius + footprint + 0.3f)
            targetZ = big.z + az / al * (big.radius + footprint + 0.3f)
        } else {
            val off = atan2(-headZ, -headX)
            targetX = cos(off) * 2.5f; targetZ = sin(off) * 2.5f
        }
    }

    /** Turns one step word of the AI into a wish to the body. */
    private fun runStep(dt: Float, headX: Float, headZ: Float, toward: Float) {
        val s = activeSteps[stepIdx]
        stepSec += dt
        val prog = (stepSec / s.secs.coerceAtLeast(0.2f)).coerceIn(0f, 1f)
        val amt = s.strength.coerceIn(0f, 1f)
        val osc = sin(prog * s.times * 2f * PI.toFloat())
        wantSpeed = CreatureNumbers.SPEED * s.speed.coerceIn(0.2f, 2.5f) * sizeSpeedScale
        var travels = false
        when (s.action) {
            LifeAction.TURN_AWAY -> { faceOn = true; faceTo = toward + if (staged) SHOWN_TO else PI.toFloat() }
            LifeAction.COME, LifeAction.PASS_BY, LifeAction.LEAVE, LifeAction.HIDE, LifeAction.HOME ->
                if (alive) { goBefore(targetX, targetZ, wantSpeed, headX, headZ); travels = true }
            LifeAction.CIRCLE -> if (alive && staged) {
                // Round a place before them, not round behind them.
                val d = (front.near + front.far) / 2f
                val r = minOf((front.far - front.near) / 2f, d * sin(Forestage.HALF))
                front.place(d, 0f, headX, headZ)
                val a = atan2(atZ - front.z, atX - front.x) + 0.9f
                goTo(front.x + cos(a) * r, front.z + sin(a) * r, wantSpeed, Float.MAX_VALUE)
            } else if (alive) {
                val r = s.far.coerceIn(1.2f, 3.0f)
                val a = atan2(atZ, atX) + 0.7f
                goTo(cos(a) * r, sin(a) * r, wantSpeed)
            }
            LifeAction.CROUCH -> { targetY = -0.18f * amt; targetPitch = 0.08f * amt; wantCarriedPitch = targetPitch; baseCrouchY = targetY }
            LifeAction.STRETCH -> { targetY = 0.10f * amt; targetScale = 1f + 0.08f * amt }
            LifeAction.HOP -> targetY = abs(sin(prog * s.times * PI.toFloat())) * (0.28f + 0.18f * (1f - bulk)) * amt
            LifeAction.SHAKE -> targetRoll = osc * 0.16f * amt
            LifeAction.NOD -> targetPitch = osc * 0.22f * amt
            LifeAction.SWAY -> targetRoll = osc * 0.12f * amt
            LifeAction.SPIN -> spin = s.times * 2f * PI.toFloat() / s.secs.coerceAtLeast(0.2f)
            LifeAction.SWELL -> targetScale = 1f + 0.22f * amt * sin(prog * PI.toFloat())
            LifeAction.SHRINK -> targetScale = (1f - 0.18f * amt * sin(prog * PI.toFloat())).coerceAtLeast(0.7f)
            LifeAction.LIE_DOWN -> { targetY = -0.26f * amt; baseCrouchY = targetY }
            LifeAction.RISE -> { targetY = 0f; baseCrouchY = 0f }
            LifeAction.REAR, LifeAction.COIL, LifeAction.FLATTEN, LifeAction.SPREAD -> Unit
            LifeAction.FLY, LifeAction.DIVE -> Unit
            LifeAction.LOOK, LifeAction.CALL, LifeAction.WAIT, LifeAction.GLOW, LifeAction.PETALS, LifeAction.INK_RIPPLE,
            LifeAction.WATER_RING, LifeAction.MIST, LifeAction.BUBBLES, LifeAction.SPARKS -> Unit
        }
        val instantCue = s.action == LifeAction.CALL || s.action == LifeAction.GLOW ||
            s.action == LifeAction.PETALS || s.action == LifeAction.INK_RIPPLE ||
            s.action == LifeAction.WATER_RING || s.action == LifeAction.MIST ||
            s.action == LifeAction.BUBBLES || s.action == LifeAction.SPARKS
        val arrived = travels && hypot(wantX - atX, wantZ - atZ) <= CreatureNumbers.REACH_EPS
        if (instantCue || stepSec >= s.secs || arrived) {
            if (s.action == LifeAction.CALL || s.action == LifeAction.COME && arrived) turnForVisitor(toward)
            advanceStep(headX, headZ)
        }
    }

    /** Time goes by for the pointer and the hand; when a stroking hand stops, it looks after it and asks once. */
    private fun hand(dt: Float) {
        pointStill += dt
        val before = felt
        felt += dt
        if (fond > 0 && before < STROKE_GAP && felt >= STROKE_GAP) {
            fond = 0
            if (!feltX.isNaN()) { pointX = feltX; pointZ = feltZ; pointStill = 0f }
            nodSec = NOD_SEC
            callNow = true
        }
    }

    /**
     * The body about a hand: it ducks and sways aside where it is touched, then leans into it, the more the longer one strokes.
     * A shy one draws back first and longer and then comes less far; a bold one comes farther.
     */
    private fun lean(headX: Float, headZ: Float) {
        if (!alive || thing || felt >= STROKE_GAP + FADE) return
        val x = if (feltX.isNaN() || hypot(feltX - atX, feltZ - atZ) < POINT_MOVED) headX else feltX
        val z = if (x == headX) headZ else feltZ
        val way = wrapAngle(atan2(z - atZ, x - atX) - heading - headingOffsetRad)
        val shy = carriage == Character.SHY
        val start = if (shy) 0.45f else 0.14f
        val give = if (fond == 0 && felt < start) sin(PI.toFloat() * felt / start) else 0f
        val into = ((felt - start) / 0.3f).coerceIn(0f, 1f) * (1f - (felt - STROKE_GAP) / FADE).coerceIn(0f, 1f)
        val much = (if (shy) 0.08f else if (carriage == Character.BOLD) 0.15f else 0.12f) * (1f + fondness)
        val towards = much * into - 0.1f * give
        flankRad += towards * sin(way) - leant
        leant = towards * sin(way)
        // Forwards only into the hand, and the face stays level: a flinch that throws the head up hides the mouth that opens to call (IW-277).
        targetLean += much * into * cos(way)
        targetSquashY *= 1f - 0.1f * give - 0.05f * fondness * into
    }
    private var leant = 0f

    /** The eyes lead the neck. Once the visitor is beyond its reach, it goes back to its own gaze. */
    private fun look(dt: Float, engaged: Boolean, toward: Float, restingHand: Boolean) {
        if (!alive) return
        if (thing) {
            if (!restingHand && lookLeft > 0f) {
                lookLeft -= dt
                if (!goalOn && !faceOn && spin == 0f && activeSteps.isEmpty()) {
                    faceOn = true; watching = true; faceTo = visitorTurn
                }
            }
            return
        }
        val busy = own?.active == true
        val person = restingHand || !busy || own?.lookBack == true || headSpeed > OWN_STARTLED
        val error = wrapAngle(toward - heading - faceOff)
        val reach = if (relation.contact) CONTACT_LOOK else HEAD_REACH
        val release = ((HEAD_REACH + HEAD_RELEASE - abs(error)) / HEAD_RELEASE).coerceIn(0f, 1f)
        val tracking = if (person && engaged) error.coerceIn(-reach, reach) * release else 0f
        val at = if (pointing) atan2(pointZ - atZ, pointX - atX) else 0f
        val off = if (pointing) wrapAngle(at - heading - faceOff) else 0f
        val target = if (pointing) off.coerceIn(-HEAD_REACH, HEAD_REACH)
            else (tracking + relation.lookAside + glance + (own?.pose?.lookAside ?: 0f)).coerceIn(-reach, reach)
        val quick = if (pointing) POINT_QUICK else 1f
        val step = (target - lookYaw) * (1f - exp(-HEAD_RESPONSE * quick * dt))
        lookYaw += step.coerceIn(-HEAD_RATE * quick * dt, HEAD_RATE * quick * dt)
        gazeMoving = abs(target - lookYaw) > 0.02f
        if (restingHand) return

        val rushing = mind.stage != Stage.ALONE && approach > Mind.RUSH
        val behind = relation.situation == Situation.BEHIND
        if ((!rushed && rushing || relation.call && !behind) && !showing) turnForVisitor(toward)
        rushed = rushing
        val canTurn = !goalOn && !faceOn && spin == 0f && !flying && !galloping && !relation.still
        if (!behind && !relation.faceTo.isNaN() && canTurn) {
            faceOn = true; watching = true; faceTo = wrapAngle(relation.faceTo - headingOffsetRad)
        }
        // While they walk only the head follows. Once they stand, it brings its front round far enough to be seen.
        val restOff = wrapAngle(toward - frontOff - heading)
        restTurning = minds && own?.active != true && alive && !thing && canTurn && !showing && !behind && activeSteps.isEmpty() &&
            lookLeft <= 0f && mind.stage != Stage.ALONE && stillSec > REST_AFTER && roomToTurn() &&
            abs(restOff) > if (restTurning) REST_FACED else REST_TURN
        if (restTurning) { faceOn = true; watching = true; faceTo = wrapAngle(toward - frontOff) }
        if ((!minds || own != null) && lookLeft <= 0f && settleLeft <= 0f && canTurn && !showing && (!busy || own?.between == true) &&
            engaged && mind.stage != Stage.ALONE && stillSec > USED_FAR && relation.word == null
        ) {
            curiousIn -= dt
            if (curiousIn <= 0f) turnForVisitor(toward)
        }
        // Where the head cannot reach, or there is none of its own, the front of the body goes.
        if (pointing && canTurn && (!headed || long || abs(off) > POINT_HEAD_ALONE)) {
            faceOn = true; watching = true; faceTo = wrapAngle(at - frontOff)
        }
        if (lookLeft > 0f) {
            lookLeft -= dt
            if (canTurn && !faceOn) { faceOn = true; watching = true; faceTo = visitorTurn }
            if (lookLeft <= 0f) settleLeft = LOOK_ONCE_SEC
        } else if (settleLeft > 0f) {
            settleLeft = if (canTurn && !faceOn) settleLeft - dt else 0f
            if (settleLeft > 0f) { faceOn = true; watching = true; faceTo = settleTurn }
        }
    }

    /** Its front can come round to them without swinging into them. */
    private fun roomToTurn(): Boolean {
        val front = frame.reach(frontOff).let { if (it.isNaN()) footprint else it }
        return lastDist > front + PERSON_RADIUS
    }

    /** How far off the person's way its body rests while it looks at them. */
    private val frontOff: Float
        // Share a face drawn off the axis between a long trunk and its gaze.
        get() = if (!across.isNaN() && !ownBegun) across else if (long) 0.5f * faceOff else faceOff

    /** The one motor: the turn rate and the speed change only gradually, and the body goes where its nose points. */
    private fun steer(dt: Float, headX: Float, headZ: Float) {
        var speedWanted = 0f
        var error = 0f
        val distance = if (goalOn) hypot(wantX - posX, wantZ - posZ) else 0f
        if (goalOn && distance > CreatureNumbers.REACH_EPS * 0.6f) {
            var desired = atan2(wantZ - posZ, wantX - posX)
            desired += avoid(desired, headX, headZ)
            error = wrapAngle(desired - (heading + headingOffsetRad))
            speedWanted = minOf(wantSpeed, sqrt(2f * accel * distance)) * cos(error).coerceAtLeast(0.2f)
            // Too near to curve round to it, or far off the nose: turn first.
            if (abs(error) > 2f || (abs(error) > 0.8f && distance < 2f * speed / turnMax + 0.2f)) speedWanted = 0f
        } else {
            if (faceOn) error = wrapAngle(faceTo - heading)
            if (activeSteps.isEmpty() && abs(shuffle) > 0.05f) {
                speedWanted = sign(shuffle) * minOf(shuffleSpeed, sqrt(2f * accel * abs(shuffle)))
            }
        }
        val limit = if (watching) maxOf(WATCH_TURN, turnMax) else if (abs(speed) > 0.15f) turnMax else spotTurnMax
        val turnGain = if (watching) minOf(1.6f * turnAccel, WATCH_ACCEL) else turnAccel
        var turnWanted = sign(error) * minOf(limit, sqrt(1.6f * turnGain * abs(error)), 4f * abs(error))
        if (spin != 0f) turnWanted = spin.coerceIn(-turnMax, turnMax)
        turnRate += (turnWanted - turnRate).coerceIn(-turnGain * dt, turnGain * dt)
        heading = wrapAngle(heading + turnRate * dt)

        val quicken = if (speed < 0f) 2f else 1f
        val slacken = if (speed > 0f) 2f else 1f
        speed += (speedWanted - speed).coerceIn(-slacken * accel * dt, quicken * accel * dt)
        if (abs(speed) <= 1e-3f) { speed = 0f; return }
        val way = heading + headingOffsetRad
        val nx = posX + cos(way) * speed * dt
        val nz = posZ + sin(way) * speed * dt
        if (mayStep(nx, nz, headX, headZ)) {
            posX = nx; posZ = nz
            if (abs(shuffle) > 0.05f) shuffle -= sign(shuffle) * minOf(abs(shuffle), abs(speed * dt))
        } else {
            speed = 0f; shuffle = 0f
        }
    }

    /**
     * Never nearer to the head or into a thing than allowed; whoever is already too near may always go farther. Every
     * step, of the motor and of the legs, passes here.
     */
    fun mayStep(
        nx: Float, nz: Float, headX: Float, headZ: Float, fromX: Float = posX, fromZ: Float = posZ,
        yielding: Boolean = false,
    ): Boolean {
        val head = hypot(nx - headX, nz - headZ)
        val before = hypot(fromX - headX, fromZ - headZ)
        if (yielding) {
            // A side step can be nearer the middle and still take the skin away from the person.
            val gap = head - skinReach(headX - nx, headZ - nz)
            val oldGap = before - skinReach(headX - fromX, headZ - fromZ)
            if (gap < PERSON_RADIUS && gap < oldGap && head < before) return false
        } else {
            val least = maxOf(
                if (relation.contact) minOf(minHeadDist, relation.floor) else minHeadDist,
                // While staged its places are already that far off; on the way there it may pass nearer.
                if (own?.active == true && !staged && !relation.contact) comeDist(headX, headZ) else viewDist(headX, headZ),
            )
            if (head < least && head < before) return false
        }
        for (o in obstacles) {
            val d = hypot(nx - o.x, nz - o.z)
            if (o.solid && !(leapSec >= 0f && small(o)) && d < o.radius + footprint * 0.6f && d < hypot(fromX - o.x, fromZ - o.z)) return false
        }
        val out = hypot(nx, nz)
        val view = viewDist(headX, headZ)
        // A big one may go as far out as it takes to stand before them.
        return leading || staged && out <= hypot(headX, headZ) + front.far + GIVE_GROUND || out <= maxOf(leashLimit, if (view > 0f) hypot(headX, headZ) + view + GIVE_GROUND else 0f) || out < hypot(fromX, fromZ)
    }

    private val LED_PACE = 1.8f
    private val LED_AIM = 1f

    private val leashLimit: Float get() = (if (own != null) OWN_LEASH else LEASH) + 0.5f

    /**
     * The person walks on into its room: it moves off without turning its face away, at their pace, aside from the way
     * they are walking, and round the corner of its ground when straight back is used up (IW-62). Otherwise the
     * relationship's own wish moves it (IW-63), never nearer than its floor allows.
     */
    private fun drift(dt: Float, headX: Float, headZ: Float) {
        // A thing that walks or rolls can get out of their way; what cannot move stays where it is.
        if (thing && !alive) return
        var wantVx = relation.velX; var wantVz = relation.velZ
        val dx = atX - headX; val dz = atZ - headZ
        val d = hypot(dx, dz)
        val stand = standOff(headX, headZ)
        // A big one keeps its own length, so that all of it can be seen; a friendly one still lets itself be reached.
        val wide = big && !friendly && !long
        val view = viewDist(headX, headZ)
        // Who comes gently to a friendly one is let in. Who comes briskly may not stop: it sets off in time.
        val brisk = ((approach - (if (friendly) GENTLE else SHY_GENTLE)) / BRISKER).coerceIn(0f, 1f)
        val gentle = friendly && !jumpedIn && !relation.contact && brisk == 0f &&
            (!staged || approach > OWN_STARTLED || d <= stand + WITHIN_REACH)
        val crowded = !gentle && (wide && d < length || d < view - ROOM_SLACK)
        val keep = when {
            gentle -> stand
            wide -> maxOf(view, stand, length)
            relation.contact -> maxOf(view, relation.floor)
            else -> maxOf(view, stand)
        }
        var short = if (gentle) PERSON_RADIUS - (if (posedGap.isNaN()) d - (stand - room) else posedGap)
            else keep + (if (relation.contact) 0f else minOf(headStartSec, MAX_BACK_UP_SEC) * brisk * approach.coerceIn(0f, 1.5f)) - d
        val passing = alive && inTheWay(headX, headZ)
        clearingVisitor = passing || (alive && short > 0f)
        pressed = false
        if (gentle) madeRoom = false
        else if (view > 0f && (short > SUDDEN || jumpedIn)) madeRoom = true
        // Room that is made where they do not look is no use: it goes round them to where they do.
        var round = 0f
        if (madeRoom && (lookX != 0f || lookZ != 0f)) {
            round = wrapAngle(atan2(lookZ, lookX) - atan2(dz, dx))
            if (abs(round) < IN_FRONT) round = 0f
            short = hypot((view - d).coerceAtLeast(0f), round * maxOf(d, view))
            clearingVisitor = passing || short > 0f
        }
        // With the room made, it answers who came so near.
        if (madeRoom && short <= ROOM_SLACK && activeSteps.isEmpty()) {
            madeRoom = false
            startList(greetSteps.ifEmpty { plan.touch.firstOrNull().orEmpty() }, headX, headZ)
        }
        var remaining = Float.POSITIVE_INFINITY
        // A friendly one that somebody has come up to does not draw back from them.
        if (alive && gentle && d > 1e-3f && d < stand + WITHIN_REACH) {
            val outward = (wantVx * dx + wantVz * dz) / hypot(dx, dz).coerceAtLeast(1e-3f)
            if (outward > 0f) { wantVx -= dx / d * outward; wantVz -= dz / d * outward }
        }
        // Its wishes end at the floor and at the edge of its ground.
        if (d > 1e-3f) {
            val inward = -(wantVx * dx + wantVz * dz) / d
            val room = ((d - keep) * 3f).coerceAtLeast(0f)
            if (inward > room) { wantVx += dx / d * (inward - room); wantVz += dz / d * (inward - room) }
        }
        val home = hypot(atX, atZ)
        if (home > LEASH) {
            val outward = (wantVx * atX + wantVz * atZ) / home
            if (outward > 0f) { wantVx -= atX / home * outward; wantVz -= atZ / home * outward }
        }
        if (passing) {
            giveSide = passSide
            remaining = (passDistance - ((posX - atX) * asideX + (posZ - atZ) * asideZ)).coerceAtLeast(0f)
            wantVx = asideX * GIVE_SPEED; wantVz = asideZ * GIVE_SPEED
        } else if (round != 0f) {
            passSide = 0f
            val at = if (d > 1e-3f) atan2(dz, dx) else atan2(lookZ, lookX)
            val out = (view - d).coerceAtLeast(0f)
            // Out first, then round: close to them a sideways step would only carry it into them.
            val along = round * maxOf(d, view) * (d / view).coerceAtMost(1f).let { it * it }
            val vx = cos(at) * out - sin(at) * along
            val vz = sin(at) * out + cos(at) * along
            val way = hypot(vx, vz)
            val pace = (GIVE_URGE * way).coerceAtMost(GIVE_SPEED)
            remaining = way
            wantVx = vx / way * pace; wantVz = vz / way * pace
        } else if (alive && short > 0f && (approach > 0f || !gentle || crowded)) {
            passSide = 0f
            if (friendly && minds && gaveX.isNaN() && brisk > 0f) { gaveX = atX; gaveZ = atZ }
            val back = if (d > 1e-3f) atan2(dz, dx) else heading + PI.toFloat()
            val ground = maxOf(LEASH, keep + GIVE_GROUND)
            val aheadX = headVelX * GIVE_LOOK; val aheadZ = headVelZ * GIVE_LOOK
            val aheadSq = aheadX * aheadX + aheadZ * aheadZ
            var best = -Float.MAX_VALUE; var bestX = 0f; var bestZ = 0f; var bestSide = 0f
            for (turn in GIVE_WAYS) {
                val a = back + turn
                var x = atX + cos(a) * GIVE_PROBE
                var z = atZ + sin(a) * GIVE_PROBE
                val out = hypot(x, z)
                if (out > ground) { x *= ground / out; z *= ground / out }
                // Far from where they are and from the way they are walking.
                val t = if (aheadSq < 1e-4f) 0f else (((x - headX) * aheadX + (z - headZ) * aheadZ) / aheadSq).coerceIn(0f, 1f)
                val now = hypot(x - headX, z - headZ)
                var score = hypot(x - headX - aheadX * t, z - headZ - aheadZ * t) + now
                score -= 6f * (d - now).coerceAtLeast(0f)
                for (o in obstacles) if (o.solid) score -= 2f * (o.radius + footprint * 0.6f - hypot(x - o.x, z - o.z)).coerceAtLeast(0f)
                if (giveSide != 0f && sign(turn) == giveSide) score += GIVE_STAYS
                if (score > best) { best = score; bestX = x - atX; bestZ = z - atZ; bestSide = sign(turn) }
            }
            val way = hypot(bestX, bestZ)
            if (way > 1e-3f) {
                val pace = (approach.coerceAtLeast(0f) + GIVE_URGE * short).coerceAtMost(GIVE_SPEED)
                // The legs still have the last goal to walk to. Count that distance against the room needed now.
                val lead = ((posX - atX) * bestX + (posZ - atZ) * bestZ) / way
                remaining = (short - lead).coerceAtLeast(0f)
                wantVx = bestX / way * pace; wantVz = bestZ / way * pace
                if (bestSide != 0f) giveSide = bestSide
            }
        } else {
            passSide = 0f
            if (short < -1f) giveSide = 0f
            // It made way for someone who came briskly. Once they stand, a friendly one comes back.
            if (!gaveX.isNaN() && stillSec > REST_AFTER && mind.stage != Stage.ALONE) {
                val bx = gaveX - atX; val bz = gaveZ - atZ
                val way = hypot(bx, bz)
                val nearest = maxOf(comeDist(headX, headZ), stand, relation.floor)
                if (way <= CreatureNumbers.REACH_EPS || d <= nearest + ROOM_SLACK) gaveX = Float.NaN
                else {
                    val pace = (GIVE_URGE * way).coerceAtMost(CreatureNumbers.SPEED * sizeSpeedScale)
                    remaining = minOf(way, d - nearest)
                    wantVx = bx / way * pace; wantVz = bz / way * pace
                }
            }
        }
        moveDrift(dt, headX, headZ, wantVx, wantVz, remaining, passing)
        pressed = passing && passTooLate
    }

    private fun moveDrift(dt: Float, headX: Float, headZ: Float, wantVx: Float, wantVz: Float, remaining: Float, passing: Boolean) {
        val most = GIVE_ACCEL * dt
        giveX += (wantVx - giveX).coerceIn(-most, most)
        giveZ += (wantVz - giveZ).coerceIn(-most, most)
        val step = hypot(giveX, giveZ) * dt
        val fraction = if (step > remaining) remaining / step else 1f
        // A passing walker chases a gap across the line. Drop any stale lead along the line.
        val carryAside = passing && !bodyX.isNaN()
        val lead = minOf(leadLimit, passDistance)
        val nx = if (carryAside) atX + asideX * lead else posX + giveX * dt * fraction
        val nz = if (carryAside) atZ + asideZ * lead else posZ + giveZ * dt * fraction
        val fromX = if (carryAside) atX else posX
        val fromZ = if (carryAside) atZ else posZ
        if (mayStep(nx, nz, headX, headZ, fromX, fromZ, yielding = clearingVisitor)) {
            posX = nx; posZ = nz
        } else {
            giveX = 0f; giveZ = 0f
        }
    }

    private var passSide = 0f
    private var asideX = 0f
    private var asideZ = 0f
    private var passDistance = 0f
    private var passTooLate = false

    /**
     * Somebody walks briskly and their way leads through the body: backing before them only gets it overtaken, so it
     * steps out of their line, to the side it is on already, far enough for the breadth it shows that line (IW-115).
     */
    private fun inTheWay(headX: Float, headZ: Float): Boolean {
        val v = hypot(headVelX, headVelZ)
        if (v < BRISK_WALK) return false
        val ux = headVelX / v; val uz = headVelZ / v
        val along = (atX - headX) * ux + (atZ - headZ) * uz
        val off = (atZ - headZ) * ux - (atX - headX) * uz
        val newPass = passSide == 0f
        val side = if (!newPass) passSide else if (off < 0f) -1f else 1f
        val sx = -uz * side; val sz = ux * side
        // What it still shows their line, on the side away from where it steps.
        // Squashing spreads the rendered skin. Give that wider pose the same clearance as the drawn pose.
        val spread = maxOf(1f, scaleMul / sqrt(squashY.coerceIn(0.6f, 1.45f)))
        val wide = frame.support(atan2(-sz, -sx) - facing).let { if (it.isNaN()) footprint else it } * spread
        val long = frame.support(atan2(-uz, -ux) - facing).let { if (it.isNaN()) footprint else it } * spread
        val behind = frame.support(atan2(uz, ux) - facing).let { if (it.isNaN()) footprint else it } * spread
        val clear = wide + PASSING
        // Not yet past, near enough in time to have to start, and not yet out of the line.
        val committedStep = !bodyX.isNaN() && !newPass
        // Early enough to be out of the line in time, however wide it shows.
        val lead = maxOf(headStartSec, (clear - off * side) / GIVE_SPEED + GIVE_SPEED / GIVE_ACCEL)
        if (along <= -behind || (!committedStep && (along - long >= v * (lead + PASS_SPARE) || off * side >= clear))) {
            return false
        }
        var need = (clear - off * side).coerceAtLeast(0f)
        if (newPass) {
            passSide = side
            val room = passRoom(ux, uz, passSide, need, headX, headZ)
            val length = passDistance
            val otherWide = frame.support(atan2(sz, sx) - facing).let { if (it.isNaN()) footprint else it } * spread
            val otherNeed = otherWide + PASSING + off * passSide
            val otherRoom = passRoom(ux, uz, -passSide, otherNeed, headX, headZ)
            if (otherRoom > room || (otherRoom == room && passDistance < length)) {
                passSide = -passSide
                need = otherNeed
            }
        }
        // Feet commit to one side until the visitor is past, even when a turn or a planted foot briefly clears it.
        if (need > 0f) passRoom(ux, uz, passSide, need, headX, headZ) else passDistance = 0f
        // The legs may still be walking to the goal when the visitor comes across the outline.
        val timeToSkin = (along - long) / v
        val required = (need - (PASSING - PERSON_RADIUS)).coerceAtLeast(0f)
        val timeToSide = if (bodyX.isNaN()) {
            maxOf(sqrt(2f * required / GIVE_ACCEL), required / GIVE_SPEED)
        } else headStartSec * (required / clear)
        passTooLate = required > 0f && timeToSkin < timeToSide
        return true
    }

    /**
     * The nearest point on the side of the visitor's line that lies on this body's ground.
     * At the boundary it can move along the line as well as across it, preserving the width it clears.
     */
    private fun passRoom(ux: Float, uz: Float, side: Float, need: Float, headX: Float, headZ: Float): Float {
        val sx = -uz * side; val sz = ux * side
        val cross = atX * sx + atZ * sz
        val along = atX * ux + atZ * uz
        // A body already outside its usual range must be able to clear the visitor before it heads home.
        val limit = maxOf(leashLimit, hypot(atX, atZ))
        val aimCross = (cross + need).coerceIn(-limit, limit)
        val end = sqrt((limit * limit - aimCross * aimCross).coerceAtLeast(0f))
        val aimAlong = along.coerceIn(-end, end)
        val dx = sx * (aimCross - cross) + ux * (aimAlong - along)
        val dz = sz * (aimCross - cross) + uz * (aimAlong - along)
        passDistance = hypot(dx, dz)
        if (passDistance > 0f) {
            asideX = dx / passDistance
            asideZ = dz / passDistance
        } else {
            asideX = sx; asideZ = sz
        }
        return if (mayStep(atX + dx, atZ + dz, headX, headZ, atX, atZ, yielding = true)) {
            (aimCross - cross - need).coerceAtMost(0f)
        } else -need
    }

    /** How far to steer aside from [desired] for the things and the person ahead. */
    private fun avoid(desired: Float, headX: Float, headZ: Float): Float {
        var turn = 0f
        fun around(x: Float, z: Float, keep: Float) {
            val d = hypot(x - atX, z - atZ)
            if (d > keep + 1.2f || d > hypot(wantX - atX, wantZ - atZ) + keep) return
            val off = wrapAngle(atan2(z - atZ, x - atX) - desired)
            // Already at its edge: steer a little outward, not merely along it.
            val half = if (d <= keep) 1.9f else asin((keep / d).coerceIn(0f, 1f))
            if (abs(off) < half) turn += if (off > 0f) off - half else off + half
        }
        for (o in obstacles) if (o.solid) around(o.x, o.z, o.radius + footprint * 0.6f + 0.3f)
        around(headX, headZ, minHeadDist)
        return turn.coerceIn(-1.8f, 1.8f)
    }

    private fun startNextTouch(headX: Float, headZ: Float) {
        val list = plan.touch[touchCursor % plan.touch.size]
        touchCursor++
        startList(list, headX, headZ)
    }

    private fun startList(list: List<LifeStep>, headX: Float, headZ: Float) {
        if (list.isEmpty()) return
        activeSteps = list
        stepIdx = -1
        answerSec = 0f
        advanceStep(headX, headZ)
    }

    private fun advanceStep(headX: Float, headZ: Float) {
        // Who has fled looks back.
        val done = activeSteps.getOrNull(stepIdx)?.action
        if (done == LifeAction.LEAVE || done == LifeAction.HIDE) lookIn = 1e-3f
        stepIdx++
        stepSec = 0f
        if (stepIdx >= activeSteps.size) {
            activeSteps = emptyList()
            stepIdx = -1
            return
        }
        val s = activeSteps[stepIdx]
        when (s.action) {
            LifeAction.CALL -> callNow = true
            LifeAction.GLOW, LifeAction.PETALS, LifeAction.INK_RIPPLE, LifeAction.WATER_RING,
            LifeAction.MIST, LifeAction.BUBBLES, LifeAction.SPARKS -> { worldFx = s.action; askedNow = activeSteps === asked }
            LifeAction.COME -> {
                val d = hypot(headX, headZ).coerceAtLeast(1e-3f)
                val ux = headX / d; val uz = headZ / d
                // Greeting of its own accord it keeps the room its bond gives.
                val room = if (activeSteps === visitSteps) standOff(headX, headZ) else 0f
                val want = maxOf(minHeadDist, s.far.coerceAtLeast(minHeadDist), room)
                val dist = (d - want).coerceAtLeast(0f)
                targetX = ux * dist; targetZ = uz * dist
            }
            LifeAction.PASS_BY -> {
                val d = hypot(headX, headZ).coerceAtLeast(1e-3f)
                val ux = headX / d; val uz = headZ / d
                val side = s.far.coerceIn(0.6f, 2.0f)
                val stop = (d - minHeadDist).coerceAtLeast(0f)
                targetX = ux * stop - uz * side; targetZ = uz * stop + ux * side
            }
            LifeAction.LEAVE -> {
                val away = atan2(-headZ, -headX)
                val r = s.far.coerceIn(1.5f, FLEE_MOST)
                targetX = atX + cos(away) * r; targetZ = atZ + sin(away) * r
            }
            LifeAction.HIDE -> {
                behindSomething(headX, headZ)
                val way = hypot(targetX - atX, targetZ - atZ)
                if (way > FLEE_MOST) { targetX = atX + (targetX - atX) * FLEE_MOST / way; targetZ = atZ + (targetZ - atZ) * FLEE_MOST / way }
            }
            // What swims better than it flies never climbs like a bird.
            LifeAction.FLY -> if (can.fly > 0.05f) takeOff(headX, headZ, motion.carry == MotionCarry.FLOAT && can.dive > can.fly)
            // Only what swims or floats goes under.
            LifeAction.DIVE -> if (motion.carry == MotionCarry.FLOAT && (can.dive > 0.05f || can.fly > 0.05f)) takeOff(headX, headZ, can.dive > 0.05f)
            LifeAction.HOME -> { targetX = 0f; targetZ = 0f }
            else -> Unit
        }
    }

    companion object {
        /** How far a resting thing is turned from the side it was drawn from, in radians. */
        /** A wind-up the other way, the rise, the hold and the soft way back. */
        fun envelope(p: Float): Float {
            fun soft(a: Float, b: Float): Float {
                val t = ((p - a) / (b - a)).coerceIn(0f, 1f)
                return t * t * (3f - 2f * t)
            }
            val wind = -0.2f * sin(PI.toFloat() * (p / 0.18f).coerceIn(0f, 1f))
            return wind + soft(0.14f, 0.38f) * (1f - soft(0.72f, 1f))
        }
        /** The quickest a gesture grows or goes, in wholes a second. */
        private const val GESTURE_RATE = 3f
        private const val QUIET_SEC = 1.5f
        /** From this height on it counts as big and gives a person room to see all of it. */
        const val BIG_STATURE = 1.8f
        private const val BASHFUL_RATE = 3f
        const val BASE_SPEED = 0.95f
        const val SPEED_SPRING_GAIN = 0.55f
        private const val GATHER_SEC = 0.7f
        /** Seconds after take-off at which a flight turns for the ground. */
        const val LAND_AT = 7.5f
        private const val CLIMB_RATE = 1.3f
        private const val SINK_RATE = 0.8f
        private const val FLAP_RATE = 1.3f
        private const val FLAT_SINK = 0.3f
        private const val TRICK_GAP_SEC = 60f
        private const val STAY_SEC = 5f
        private const val ROUND_RAD = 1.2f
        private const val DUE_SEC = 6f
        private val BODY_STEPS = setOf(
            LifeAction.CROUCH, LifeAction.STRETCH, LifeAction.HOP, LifeAction.SHAKE, LifeAction.NOD, LifeAction.SWAY,
            LifeAction.SPIN, LifeAction.SWELL, LifeAction.SHRINK, LifeAction.LIE_DOWN, LifeAction.REAR, LifeAction.COIL,
            LifeAction.FLATTEN, LifeAction.SPREAD,
        )
        private const val FORM_SEC = 2.4f
        private const val ANSWER_POSE_SEC = 2.2f
        /** Taller than this it stands over the person, and lowers its front to them. */
        private const val TOWERS = 3.2f
        private const val PEER_RATE = 1.6f
        private const val CALM_AFTER = 5f
        private const val CALM_OVER = 3f
        private const val NOD_SEC = 1.2f
        /** How long after the first sight it keeps before the person, and how near and far (IW-186). */
        private const val STAGE_SEC = 120f
        private const val STAGE_NEAR = 2.5f
        private const val STAGE_FAR = 5f
        /** Farther than this nobody is there to be seen by. */
        private const val STAGE_LOST = 30f
        /** At up to so many of its lengths away a small one is still more than a speck. */
        private const val SEEN_LENGTHS = 2.5f
        /** Radians off facing them that still show face or side; a long body shows its side from so far on. */
        private const val SHOWN_TO = 1.4f
        private const val FLEE_MOST = 3f
        private const val ROUND_STEP = 0.5f
        private const val STAGE_CLEAR = 0.3f
        /** How far over their eyes its middle flies, and the least it leaves the ground by. */
        private const val EYE_LIFT = 0.15f
        private const val LOW_FLIGHT = 0.5f
        /** At most so long it takes to the middle after its round. */
        private const val ROLL_IN_SEC = 6f
        /** A stroll begins between this many seconds and twice as many after the last. */
        private const val STROLL_GAP = 15f
        private const val STROLL_MIN = 1f
        private const val STROLL_MORE = 1.2f
        private const val STROLL_TRIES = 6
        private const val BREATH = 0.015f
        private const val REACH_EDGE = 2.8f
        private const val IDLE_WAVE_RATE = 0.42f
        private val GOING_STEPS = setOf(
            LifeAction.TURN_AWAY, LifeAction.COME, LifeAction.PASS_BY, LifeAction.LEAVE, LifeAction.CIRCLE,
            LifeAction.HIDE, LifeAction.HOME, LifeAction.FLY, LifeAction.DIVE,
        )
        private const val IDLE_FIRST = 6f
        private const val IDLE_GAP = 12f
        private const val IDLE_SOFT_LEAST = 0.5f
        private const val IDLE_SOFT_MOST = 0.8f
        /** From this much gallop on it runs of itself. */
        private const val RUNS_FROM = 0.5f
        private const val RUN_FIRST = 12f
        private const val RUN_GAP = 25f
        private val LOW_THINGS = setOf(
            WorldKind.ROCK, WorldKind.PEONY, WorldKind.AZALEA, WorldKind.IRIS, WorldKind.LOTUS, WorldKind.FERN,
            WorldKind.SILVER_GRASS, WorldKind.REED, WorldKind.CORAL, WorldKind.SEA_GRASS,
        )
        private const val RUN_SEC = 7f
        private const val RUN_ROOM = 1f
        /** From this much on, one that stands on the ground takes off of itself. */
        private const val FLIES_FROM = 0.5f
        private const val FLY_FIRST = 10f
        private const val FLY_GAP = 30f
        private const val RUN_EASE = 0.6f
        private const val RUN_AHEAD = 1.1f
        private const val BOUND_RATE = 1.7f
        private const val BOUND_LAG = 1.8f
        private const val BOUND_SQUASH = 0.12f
        private const val BOUND_PITCH = 0.14f
        private const val LEAPS_FROM = 0.25f
        private const val LEAP_SEC = 0.8f
        private const val LEAP_REST = 1f
        private const val DIVE_UP = 2f
        private const val DIVE_DEEPEST = 0.24f
        /** The deepest a swimmer goes: what the way down and up leaves time for. */
        private const val DIVE_LONGEST = 2f
        private const val ENTRANCE_WAIT = 0.5f
        /** How long it looks at them before its entrance. */
        private const val LOOK_BEFORE = 1.5f
        /** From one thing seen from afar to the next: with its own few seconds, under 25 s. */
        private const val FAR_EVERY = 20f
        /** For so long after the first sight something is seen from afar again and again. */
        private const val EARLY_SEC = 120f
        /** An ability below this is no show. */
        private const val WORTH_SHOWING = 0.5f
        private const val HELD_SEC = 3.5f
        /** The middle of its flight before them, at most this far, and how far it swings nearer and farther. */
        private const val ARC_FARTHEST = 5.5f
        private const val ARC_DEEP = 0.8f
        /** Inside 35 degrees and 7 m, with room for the body about its middle. */
        private const val VIEW_EDGE = 0.5f
        private const val VIEW_FARTHEST = 6.5f
        private const val VIEW_BACK_RATE = 0.8f
        private const val CREEP_PACE = 1.2f
        private const val RUN_LOOP = 0.75f
        private const val DIVE_PITCH = 0.28f
        private const val STANDING_PITCH = 0.025f
        private val CUES = setOf(
            LifeAction.GLOW, LifeAction.PETALS, LifeAction.INK_RIPPLE, LifeAction.WATER_RING, LifeAction.MIST, LifeAction.BUBBLES, LifeAction.SPARKS,
        )
        private const val LARGE_SIZE = 0.7f
        private const val MAX_ANSWER_SEC = 12.0f
        private const val POSE_RATE = 7.0f
        private const val JOLT_SEC = 0.6f
        /** A pointer quiet for this long points no more, and it moves only from this many metres on. */
        private const val POINT_QUIET = 1.2f
        private const val POINT_MOVED = 0.06f
        private const val POINT_QUICK = 2f
        /** Beyond this the body comes round after the head. */
        private const val POINT_HEAD_ALONE = 0.7f
        /** Touches closer than this are one stroke; a single touch's answer is over after it and [FADE]. */
        private const val STROKE_GAP = 1.8f
        private const val FADE = 0.6f
        private const val FELT_IN = 0.5f
        private const val FELT_OVER = 100f
        private const val FOND_FULL = 4f
        private const val NOTICE_SEC = 0.9f
        private const val NEAR_EDGE = 4.5f
        private const val NOTICE_EDGE = 7.5f
        /** Within this many metres the person has its attention. */
        const val ATTENTION = 12f
        const val SMALL_STATURE = 1.5f
        /** It never goes farther from home than this. */
        const val LEASH = 5f
        /** The neck turns 60 degrees at most and lets go over the next 30. */
        private const val HEAD_REACH = 1.047f
        private const val HEAD_RELEASE = 0.524f
        private const val HEAD_RESPONSE = 5f
        private const val HEAD_RATE = 3.5f
        /** A head cocked aside comes back after this long; it is never held so. */
        private const val TILT_SEC = 1f
        private const val WATCH_TURN = 2.5f
        private const val WATCH_ACCEL = 5f
        private const val STANCE_RATE = 4f
        /** The nearest point of the surface to the head. */
        private const val CLEAR = 1.5f
        /** The middle keeps this many spans off, so the outline does not fill the view. */
        private const val FILL = 1.8f
        private const val REAL_FILL = 2.35f
        private const val WEIGHT = 0.02f
        private const val GLANCE_SEC = 1.4f
        private const val GAIT_TAKES_UP = 4f
        private const val DRIFT_GAIT = 0.85f
        private const val LONG_STILL = 30f
        private const val HELD_REAR = 0.45f
        private const val ROAR_REAR = 0.55f
        private const val SMALLEST_GAUGE = 0.35f
        /** The height of the person's eyes, and how far off a body must stand for each metre it rises above them. */
        private const val EYE = 1.65f
        private const val TALL_FILL = 1.7f
        private const val TRAVEL_TURNS = 7f
        /** Metres of distance for each metre to be seen to either side of the line of sight: half a view of 60 degrees. */
        private const val VIEW_FIT = 1.73f
        /** A level view takes in the ground from here on. */
        private const val SEEN_WHOLE = VIEW_FIT * EYE
        private const val LOOK_ONCE_SEC = 1.8f
        /** A walker pauses shorter than this. Past [REST_TURN] off them a front shows less than half; it stops at [REST_FACED], short of a stare. */
        private const val REST_AFTER = 1f
        private const val REST_TURN = 0.42f
        private const val REST_FACED = 0.35f
        private const val COMPANY_ANGLE = 1.05f
        /** So much nearer than its place it does not mind; so much nearer is no small shifting. */
        private const val ROOM_SLACK = 0.25f
        private const val SUDDEN = 0.8f
        /** Radians off where they look that still count as before them. */
        private const val IN_FRONT = 0.2f
        /** How long they stand still before it goes back to its own life, far off and nearer. */
        private const val USED_FAR = 4f
        private const val USED_NEAR = 8f
        private const val USED_REACH = 12f
        private const val OWN_PUSHED = 0.2f
        private const val OWN_STARTLED = 0.2f
        /** By itself it goes a little farther from home than it does before someone. */
        const val OWN_LEASH = 6.5f
        private const val PULSE_SQUASH = 0.16f
        private const val PULSE_RISE = 0.3f
        private const val CONTACT_LOOK = 0.35f
        /** Arm's length beyond the nearest it lets them: more than the room it starts giving way in. */
        private const val ARM_LENGTH = 0.9f
        /** The air a friendly being leaves: within a hand's reach, and never in the lens. */
        private const val ARMS_REACH = 0.5f
        private const val WARY_ROOM = 2f
        private const val CROSS_ROOM = 1f
        private const val REACHABLE = 0.6f
        private const val WITHIN_REACH = 0.8f
        /** Metres a second of somebody who will stop where they mean to. */
        private const val GENTLE = 0.5f
        private const val SHY_GENTLE = 0.1f
        private const val BRISKER = 0.4f
        /** And when it only makes a little room: any more and it would end up far off. */
        private const val STEP_LEAD = 0.3f
        /** Faster than this somebody is going somewhere; the air they need beside the body; and seconds to spare. */
        private const val BRISK_WALK = 0.7f
        private const val PERSON_RADIUS = 0.15f
        private const val PASSING = 0.45f
        private const val PASS_SPARE = 2f
        private const val GIVE_EARLY = 0.5f
        private const val MAX_BACK_UP_SEC = 4f
        private const val GIVE_SPEED = 2.6f
        private const val GIVE_URGE = 3f
        private const val GIVE_ACCEL = 8f
        private const val GIVE_PROBE = 1.2f
        /** Seconds of the person's walk it keeps out of. */
        private const val GIVE_LOOK = 2.5f
        private const val GIVE_STAYS = 0.6f
        private const val GIVE_GROUND = 0.8f
        /** Straight back first, then ever farther to either side. */
        private val GIVE_WAYS = floatArrayOf(0f, 0.6f, -0.6f, 1.2f, -1.2f, 1.8f, -1.8f, 2.4f, -2.4f)
        /** Growing by more looks like a balloon. */
        const val MAX_SIZE = 1.12f
        private const val TOUCH_START_POSE_RATE = 18.0f

        /** Stance fraction smoothly decreases as spring increases, yielding aerial suspension at high spring. */
        fun computeDuty(spring: Float): Float = (0.72f - 0.36f * spring.coerceIn(0f, 1f)).coerceIn(0.32f, 0.78f)

        /** Computes normalized phase offset in `[0, 1)` for a leg given [order], its [row] in `[0, rows)`, and [sideSign]. */
        fun legPhaseForOrder(order: LegOrder, row: Int, rows: Int, sideSign: Int): Float {
            val safeRows = rows.coerceAtLeast(1)
            return when (order) {
                LegOrder.TOGETHER -> 0f
                LegOrder.PAIRS -> row.toFloat() / safeRows
                LegOrder.RIPPLE -> {
                    val base = row.toFloat() / safeRows
                    if (sideSign < 0) (base + 0.5f / safeRows) % 1f else base
                }
                LegOrder.ALTERNATE -> {
                    val rowFlip = if (row % 2 == 0) 0f else 0.5f
                    val sideFlip = if (sideSign < 0) 0.5f else 0f
                    (rowFlip + sideFlip) % 1f
                }
            }
        }

        fun wrapAngle(a: Float): Float {
            val twoPi = (2.0 * PI).toFloat()
            var r = a % twoPi
            if (r > PI) r -= twoPi
            if (r < -PI) r += twoPi
            return r
        }
    }
}
