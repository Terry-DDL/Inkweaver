package dev.inkweaver.app.touch

import dev.inkweaver.app.form.Bond
import dev.inkweaver.app.form.BondMove
import dev.inkweaver.app.form.BondWord
import dev.inkweaver.app.form.Situation
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/** What one body is, as far as acting with a person needs it, in metres from its own middle. */
class Frame {
    /** The farthest surface, forward, to the side and upward; 0 while nobody measured it. */
    var front = 0f
    var across = 0f
    var top = 0f
    /** How far the drawn surface reaches in each direction from the front, at the drawing's size; [scale] times that now. */
    var around: FloatArray? = null
    var scale = 1f
    /** The reach at [angle] from the front, or NaN while nobody measured it. */
    fun reach(angle: Float): Float {
        val a = around ?: return Float.NaN
        val at = Math.floorMod(Math.round(angle / (2.0 * PI) * a.size).toInt(), a.size)
        return scale * maxOf(a[at], a[(at + 1) % a.size], a[(at + a.size - 1) % a.size])
    }
    /** How far the drawn surface reaches along [angle] from the front, however far to the side that part lies. */
    fun support(angle: Float): Float {
        val a = around ?: return Float.NaN
        var most = 0f
        for (i in a.indices) most = maxOf(most, a[i] * cos(angle - (i * 2.0 * PI / a.size).toFloat()))
        return scale * most
    }
    /** The radius of its footprint. */
    var radius = 0f
    /** True when it stands there at a size of its own, not at that of the drawing (IW-66). */
    var real = false
    /** How long the distances around it are: 1 for a body of 3 m or more, or of the drawing's size; less for a small one. */
    var gauge = 1f
    /** The gap its hard floor already leaves between the surface and the person. */
    var clear = 1.5f
}

/**
 * The running relationship (IW-63): the law of distance, the trust that grows during the visit, the situations the
 * person makes and the words the body answers them with. It only wishes; [LifePlayer] moves. No kind of animal here.
 */
class Relationship(val bond: Bond, private val frame: Frame) {
    /** A body of the drawing's size never comes nearer than 1.5 m, whatever the bond says. */
    private val daring: Float get() = if (frame.real) bond.space.dare else maxOf(1.5f, bond.space.dare)
    /** 0 wary to 1 at ease: gentle nearness raises it, rushing lowers it. */
    var trust = START_TRUST; private set
    var word: BondWord? = null; private set
    var situation: Situation? = null; private set

    // The wishes of this frame.
    var velX = 0f; private set
    var velZ = 0f; private set
    /** The nearest the middle may be to the person just now, and whether that is close contact. */
    var floor = 0f; private set
    var contact = false; private set
    /** The heading the body should take, or NaN while it watches the person as usual. */
    var faceTo = Float.NaN; private set
    var height = 1f; private set
    var tip = 0f; private set
    var lean = 0f; private set
    var spread = 0f; private set
    /** Leaning a flank over, + toward the body's right. */
    var flank = 0f; private set
    var pitch = 0f; private set
    var lift = 0f; private set
    var lookAside = 0f; private set
    var still = false; private set
    var call = false; private set
    var wave = false; private set

    private var moves: List<BondMove> = emptyList()
    private var index = 0
    private var t = 0f
    private var settle = 0f
    private var startAngle = 0f
    private var startDist = 0f
    private var lag = Float.NaN
    private var chasing = false
    private var side = 1f
    private var sideSec = 0f
    private var stillSec = 0f
    private var goneSec = 0f
    private var theirPace = 0f
    private var behindSec = 0f
    private var was = 0
    private var wasRushing = false
    private var wasStaying = false
    private var wasBehind = false
    private var hasLeft = false
    private var leaving = false
    private var cried = false
    private val turns = IntArray(Situation.entries.size)

    fun reset() {
        trust = START_TRUST; word = null; situation = null; moves = emptyList(); index = 0; t = 0f; settle = 0f
        lag = Float.NaN; chasing = false; side = 1f; sideSec = 0f; stillSec = 0f; behindSec = 0f; goneSec = 0f; theirPace = 0f
        was = 0; wasRushing = false; wasStaying = false; wasBehind = false; hasLeft = false; leaving = false
        turns.fill(0); quiet()
        velX = 0f; velZ = 0f; floor = 0f
    }

    private fun quiet() {
        contact = false; faceTo = Float.NaN; height = 1f; tip = 0f; lean = 0f; spread = 0f; flank = 0f; pitch = 0f
        lift = 0f; lookAside = 0f; still = false; call = false; wave = false
    }

    /** The nearest the middle comes outside close contact, and the distance it likes, both from its middle. */
    fun dare(floorAt: Float): Float = floorAt + (daring - frame.clear).coerceAtLeast(0f) * (1.25f - 0.5f * trust)
    /** The same before any trust is won or lost: where arm's length is measured from. */
    fun usualDare(floorAt: Float): Float = floorAt + (daring - frame.clear).coerceAtLeast(0f)
    fun keep(floorAt: Float, span: Float): Float = maxOf(dare(floorAt), maxOf(span, frame.radius) + bond.space.keep * (1.3f - 0.6f * trust))

    /**
     * One frame. [approach] is how fast the person comes toward it, [walking] how fast they move at all. [busy] while a
     * touch answer or a flight runs: then only the law of distance speaks.
     */
    fun advance(
        dt: Float, x: Float, z: Float, heading: Float, headX: Float, headZ: Float, approach: Float, walking: Float,
        floorAt: Float, standAt: Float, span: Float, notice: Float, busy: Boolean,
    ) {
        val wasTouching = contact
        quiet()
        val d = hypot(headX - x, headZ - z)
        val toward = atan2(headZ - z, headX - x)
        lag = if (lag.isNaN()) d else lag + (d - lag) * (1f - exp(-dt / DELAY_SEC))
        val dareAt = dare(floorAt)
        val keepAt = keep(floorAt, span)
        floor = dareAt
        // Coming out of close contact it is still close until it has moved off.
        contact = wasTouching && d < dareAt - 0.1f
        val there = d < notice

        // Trust: standing near and coming softly raise it, rushing takes it away.
        if (approach > Mind.RUSH) trust -= RUSH_COSTS * dt
        else if (there && walking < SOFT) trust += GAINS * dt * if (d < keepAt + 1f) 1f else 0.3f
        trust = trust.coerceIn(0f, 1f)

        notice(dt, x, z, heading, headX, headZ, d, dareAt, keepAt, approach, walking, notice)

        // The law of distance: it yields when the person comes into the room its temper keeps and comes after them when they go.
        var away = 0f
        // Only while they come: once they stand, it stands too.
        if (there && approach > COMING && lag < standAt) {
            away = bond.space.give * minOf(GIVE_MOST, approach * 0.7f + (standAt - lag) * 0.3f)
        }
        goneSec = if (approach < -GOING) goneSec + dt else 0f
        val stops = maxOf(keepAt, dareAt + OUTSIDE * frame.gauge)
        if (goneSec > HESITATES && d > stops) { chasing = true; theirPace = -approach }
        if (chasing && (d <= stops + 0.2f || d > notice + 3f)) chasing = false
        // Never as fast as they go: the gap opens, and it closes it after them.
        if (chasing) away = -bond.space.follow * minOf(FOLLOW_MOST, theirPace * 0.8f, (lag - stops).coerceAtLeast(0f) * 0.9f)
        sideSec += dt
        if (sideSec > SIDE_SEC) { sideSec = 0f; side = -side }
        val back = toward + PI.toFloat() + side * bond.space.side * SIDE_TURN * if (away < 0f) -1f else 1f
        velX = cos(back) * away
        velZ = sin(back) * away

        if (!busy) perform(dt, x, z, heading, headX, headZ, d, toward, dareAt, keepAt, walking)
        else { moves = emptyList(); word = null }
        // Toward someone who is coming it does not go.
        if (approach > COMING) {
            val inward = velX * cos(toward) + velZ * sin(toward)
            if (inward > 0f) { velX -= cos(toward) * inward; velZ -= sin(toward) * inward }
        }
    }

    /** Which new situation the person has just made, the most pressing first. */
    private fun notice(
        dt: Float, x: Float, z: Float, heading: Float, headX: Float, headZ: Float, d: Float,
        dareAt: Float, keepAt: Float, approach: Float, walking: Float, notice: Float,
    ) {
        // Arm's length, coming, seen: each well before the next, so that a big body's approach is told step by step too.
        val g = frame.gauge
        val arm = maxOf(dareAt + ARM * maxOf(g, 0.6f), 2.8f * g)
        val coming = maxOf((keepAt + 1.2f * g).coerceIn(4.5f * maxOf(g, 0.55f), NEARBY), dareAt + STEP_APART * maxOf(g, 0.5f))
        val at = when {
            d < arm -> 3
            d < coming -> 2
            d < notice -> 1
            else -> 0
        }
        val rushing = approach > Mind.RUSH && at > 0
        stillSec = if (walking < 0.15f && at >= 2) stillSec + dt else 0f
        val staying = stillSec > STAY_SEC
        val rel = abs(LifePlayer.wrapAngle(atan2(headZ - z, headX - x) - heading))
        behindSec = if (at >= 2 && walking > 0.15f && rel > BEHIND) behindSec + dt else 0f
        val behind = behindSec > 0.25f
        val going = approach < -GOING && was > 0

        var now: Situation? = null
        if (rushing && !wasRushing) now = Situation.RUSHES
        else if (at == 3 && was < 3) now = Situation.REACH
        else if (at >= 2 && was < 2) now = if (hasLeft) Situation.RETURNS else Situation.COMES
        else if (going && !leaving && at < 3) now = Situation.LEAVES
        else if (behind && !wasBehind) now = Situation.BEHIND
        else if (staying && !wasStaying) now = Situation.STAYS
        else if (at >= 1 && was == 0) now = if (hasLeft) Situation.RETURNS else Situation.SEES

        if (now == Situation.LEAVES) { hasLeft = true; leaving = true }
        if (approach > GOING) leaving = false
        wasRushing = rushing; wasStaying = staying; wasBehind = behind
        // A little slack, so that swaying on an edge does not ask twice.
        val edge = when (was) { 3 -> arm; 2 -> coming; else -> notice }
        was = if (at >= was || d > edge + HELD * maxOf(g, 0.5f)) at else was
        if (now != null) begin(now, x, z, headX, headZ, d)
    }

    private fun begin(now: Situation, x: Float, z: Float, headX: Float, headZ: Float, d: Float) {
        val lists = bond.answers[now]
            ?: (if (now == Situation.RETURNS) bond.answers[Situation.COMES] else null)
            ?: return
        situation = now
        moves = lists[turns[now.ordinal]++ % lists.size]
        index = 0; settle = 0f
        start(x, z, headX, headZ, d)
    }

    private fun start(x: Float, z: Float, headX: Float, headZ: Float, d: Float) {
        t = 0f; cried = false
        startAngle = atan2(z - headZ, x - headX)
        startDist = d
        word = moves.getOrNull(index)?.word
        // Someone it does not trust is only sniffed at.
        if (trust < TRUST_TO_TOUCH && (word == BondWord.NUZZLE || word == BondWord.RUB || word == BondWord.LEAN)) word = BondWord.SNIFF
    }

    private fun perform(dt: Float, x: Float, z: Float, heading: Float, headX: Float, headZ: Float, d: Float, toward: Float, dareAt: Float, keepAt: Float, walking: Float) {
        // Close contact is for someone who holds still enough.
        if (walking > TOUCHABLE && (word == BondWord.NUZZLE || word == BondWord.RUB || word == BondWord.LEAN)) word = BondWord.SNIFF
        if (settle > 0f) {
            settle -= dt
            if (settle <= 0f) start(x, z, headX, headZ, d)
            return
        }
        val move = moves.getOrNull(index) ?: run { word = null; return }
        val secs = when (word) { BondWord.RUB -> maxOf(move.secs, 6f); BondWord.ROAR -> maxOf(move.secs, 1.6f); BondWord.ROLL_OVER -> maxOf(move.secs, 2f); else -> move.secs }
        t += dt
        if (t > secs) {
            index++
            word = null
            if (index < moves.size) settle = SETTLE_SEC else moves = emptyList()
            return
        }
        val p = t / secs
        // In and out softly.
        val a = (minOf(t / EASE, (secs - t) / EASE, 1f).coerceAtLeast(0f)) * (0.4f + 0.6f * move.strength)
        val wide = if (frame.across > 0f) frame.across else frame.radius
        val ahead = if (frame.front > 0f) frame.front else frame.radius
        /** A small or flat body may come right to their feet; its head stays far below theirs. */
        val low = frame.real && frame.top < KNEE_HIGH
        /** Goes to [r] metres from the person at [angle] from them, never faster than [speed]. */
        fun go(angle: Float, r: Float, speed: Float) {
            val wx = headX + cos(angle) * r - x; val wz = headZ + sin(angle) * r - z
            val l = hypot(wx, wz)
            val k = if (l * HOMING > speed) speed / l else HOMING
            velX = wx * k; velZ = wz * k
        }
        /** How far the body reaches toward them the way it is turned just now. */
        val turned = heading - toward
        val reaches = abs(cos(turned)) * ahead + abs(sin(turned)) * wide
        /** Close contact: beside them and low, never into the lens. */
        fun touching(at: Float) {
            val reach = maxOf(at, reaches)
            contact = true
            val stoop = if (frame.top > CHEST) (CHEST / frame.top).coerceAtLeast(LOWEST) else 1f
            height = stoop
            floor = reach + (if (low) FEET else CLOSE * frame.gauge) + (frame.top * stoop - CHEST).coerceAtLeast(0f)
        }
        fun cry() { if (!cried) { cried = true; call = true } }
        when (word) {
            BondWord.SNIFF -> hold(BondWord.SNIFF, a, p)
            BondWord.NUZZLE -> {
                touching(ahead)
                // A low one stretches its head up to the hand and looks up at the face.
                lean = 0.08f * a; tip = (if (low) 0.1f else -0.05f) * a; pitch = 0.06f * a * sin(t * 4f)
                go(startAngle, floor + 0.1f + 0.1f * (1f + sin(t * 4f)), 0.7f)
            }
            BondWord.RUB -> {
                touching(wide)
                // Along one side, past them, and back along the other.
                val swing = if (p < 0.4f) p / 0.4f else if (p < 0.85f) 1f - 2f * (p - 0.4f) / 0.45f else -1f
                val angle = startAngle + swing * RUB_ROUND * side
                val r = if (p < 0.2f) startDist + (floor + 0.05f - startDist) * (p / 0.2f) else if (p < 0.85f) floor + 0.05f else keepAt
                // Slows where it touches, most of all at the leg.
                val atLeg = abs(swing) < 0.3f
                go(angle, r, if (hypot(headX - x, headZ - z) >= floor + 0.25f) 1.4f else if (atLeg) 0.6f else 0.9f)
                if (low) tip = 0.07f * a
                // Head first; then it turns along them and the flank follows; the tail comes last of itself.
                if (hypot(velX, velZ) > 0.2f) faceTo = atan2(velZ, velX)
                if (p < HEAD_FIRST) { lean = 0.09f * a; pitch = 0.08f * a }
                val right = if (faceTo.isNaN()) 0f else sin(LifePlayer.wrapAngle(toward - faceTo))
                flank = 0.16f * a * right * ((p - HEAD_FIRST) / 0.15f).coerceIn(0f, 1f)
                // Between the two sides it looks up at them.
                if (p > 0.4f && p < 0.55f) pitch = -0.14f * a * sin((p - 0.4f) / 0.15f * PI.toFloat())
            }
            BondWord.LEAN -> {
                touching(wide)
                go(startAngle, floor + 0.05f, 0.6f)
                faceTo = toward - side * PI.toFloat() / 2f
                flank = 0.2f * a * side
            }
            BondWord.BOW -> {
                tip = -0.13f * a; height = 1f - 0.12f * a
                lift = 0.06f * a * abs(sin(t * 6f))
            }
            BondWord.ROLL_OVER -> {
                still = true
                val q = (p * p * (3f - 2f * p))
                flank = 2f * PI.toFloat() * q
                lift = (if (frame.top > 0f) frame.top else frame.radius) * 0.5f * (1f - cos(flank))
            }
            BondWord.POUNCE -> if (p < 0.4f) {
                height = 1f - 0.25f * a; tip = -0.08f * a; pitch = 0.04f * a * sin(t * 22f)
            } else {
                val q = ((p - 0.4f) / 0.35f).coerceAtMost(1f)
                lift = 0.22f * a * sin(q * PI.toFloat()); height = 1f + 0.12f * a
                if (q < 1f) go(startAngle, maxOf(dareAt, startDist - 1.2f), 2.4f)
            }
            BondWord.DANCE -> {
                go(startAngle + 0.45f * a * sin(t * 2f), maxOf(dareAt, startDist), 2.2f)
                lift = 0.09f * a * abs(sin(t * 4f)); spread = 0.07f * a; flank = 0.18f * a * sin(t * 2f)
            }
            BondWord.STALK -> {
                height = 1f - 0.32f * a; tip = -0.07f * a; lean = 0.07f * a
                go(startAngle, dareAt, 0.35f)
            }
            BondWord.PACE -> {
                height = 1f + 0.08f * a; tip = 0.06f * a
                go(startAngle + 0.6f * sin(2f * PI.toFloat() * t / 4f), maxOf(dareAt, keepAt), 1.1f)
            }
            BondWord.LUNGE -> when {
                t < 0.4f -> { height = 1f - 0.22f * a; still = true }
                t < 0.85f -> { go(startAngle, dareAt, 2.6f); tip = -0.1f * a; lean = 0.1f * a; spread = 0.06f * a; cry() }
                else -> go(startAngle, maxOf(dareAt, startDist), 0.7f)
            }
            BondWord.ROAR -> {
                still = true
                // Gathers, then comes up with everything it has.
                if (t < 0.45f) {
                    height = 1f - 0.2f * a
                } else {
                    // Chest forward, the face kept on them: not reared away overhead.
                    height = 1f + 0.18f * a; tip = 0.05f * a; lean = 0.08f * a; spread = 0.11f * a
                    pitch = 0.025f * a * sin(t * 40f)
                    if (!cried) wave = true
                    cry()
                }
            }
            BondWord.SIT, BondWord.LIE, BondWord.GROOM, BondWord.SCRATCH, BondWord.YAWN, BondWord.SLEEP -> {
                still = true
                hold(word!!, a, p)
            }
            null -> Unit
        }
        if (still && !contact) { velX = 0f; velZ = 0f }
    }

    private val pose = Pose()

    private fun hold(word: BondWord, a: Float, p: Float) {
        pose.clear()
        pose.hold(word, a, t, p, side)
        height = pose.height; tip = pose.tip; lean = pose.lean; spread = pose.spread; flank = pose.flank; pitch = pose.pitch; lookAside = pose.lookAside
    }

    private companion object {
        const val START_TRUST = 0.3f
        const val TRUST_TO_TOUCH = 0.25f
        const val GAINS = 0.025f
        const val RUSH_COSTS = 0.4f
        const val SOFT = 0.9f
        const val DELAY_SEC = 0.35f
        const val GIVE_MOST = 0.65f
        const val FOLLOW_MOST = 1.3f
        const val GOING = 0.25f
        const val COMING = 0.15f
        const val TOUCHABLE = 0.5f
        const val HESITATES = 0.6f
        const val NEARBY = 6f
        const val SIDE_SEC = 4f
        const val SIDE_TURN = 1.2f
        const val ARM = 0.9f
        const val STAY_SEC = 4f
        const val BEHIND = 1.9f
        /** How far past an edge the person must be before a nearness is forgotten. */
        const val HELD = 0.7f
        const val STEP_APART = 2.2f
        /** A body that comes after them stops this far outside where it would give way. */
        const val OUTSIDE = 1f
        const val EASE = 0.35f
        /** Between two words the body comes down to its own form again. */
        const val SETTLE_SEC = 0.8f
        const val KNEE_HIGH = 1f
        const val FEET = 0.28f
        const val HOMING = 2.5f
        const val CHEST = 1.2f
        const val LOWEST = 0.65f
        /** The gap left to the person in close contact. */
        const val CLOSE = 0.65f
        const val RUB_ROUND = 2.3f
        const val HEAD_FIRST = 0.2f
    }
}
