package dev.inkweaver.app.touch

import dev.inkweaver.app.form.BondWord
import dev.inkweaver.app.form.LifeTemper
import dev.inkweaver.app.form.OwnEntry
import dev.inkweaver.app.form.OwnPlace
import dev.inkweaver.app.form.OwnWord
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.paint.InstancePose
import dev.inkweaver.app.paint.MoverAnimator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** How it feels just now, by its slow inner clock. */
enum class OwnMood { AT_EASE, PLAYFUL, TIRED }

/**
 * The life a being has for itself (IW-73): it picks one of its [entries], finds that kind of place among the [world]'s
 * things as they really stand (read afresh each time, as seen from its home), goes there and does the words. A slow
 * clock from its temper makes it hungry for play or tired, so that the third minute differs from the first. It only
 * wishes; [LifePlayer] moves.
 */
class OwnRunner(
    private val entries: List<OwnEntry>,
    private val temper: LifeTemper,
    private val world: List<Obstacle>,
    private val wet: Boolean,
    private val meadow: Boolean,
    private val seed: Long,
    /** How near to a person who stands still it keeps, in metres; 0 for one that does not seek company. */
    private val company: Float = 0f,
) {
    private var stoodX = 0f
    private var stoodZ = 0f
    private var stoodSec = 0f
    /** The person has stood so long that it stays by them. */
    private val keeping get() = company > 0f && stoodSec > COMPANY_AFTER
    var active = false; private set
    var walking = false; private set
    /** On the way to the place, before the first word there. */
    private var going = false
    private var spotX = 0f
    private var spotZ = 0f
    var goalX = 0f; private set
    var goalZ = 0f; private set
    /** The way the body should face, or NaN to leave it. */
    var faceTo = Float.NaN; private set
    var pace = 1f; private set
    val pose = Pose()
    var lookBack = false; private set
    var ripple = false; private set
    var word: OwnWord? = null; private set
    var place: OwnPlace? = null; private set
    var mood = OwnMood.AT_EASE; private set

    private var rng = Random(seed)
    private var energy = 0f
    private var hunger = 0f
    private var clock = 0f
    private var words: List<OwnWord> = emptyList()
    private var index = 0
    private var t = 0f
    private var secs = 0f
    private var pause = 0f
    private var walkSec = 0f
    private var bestLeft = 0f
    private var stuckSec = 0f
    private var backIn = 0f
    private var side = 1f
    private var rippleIn = 0f
    /** Where the thing is it is busy with. */
    private var thingX = 0f
    private var thingZ = 0f
    private var thingRadius = 0f
    private var flyer: Obstacle? = null
    private var flyerIndex = 0
    private val done = IntArray(entries.size)
    private var count = 0

    init { reset() }

    fun reset() {
        rng = Random(seed)
        energy = 0.75f - 0.2f * temper.fear
        hunger = 0.25f + 0.3f * temper.play
        mood = OwnMood.AT_EASE; clock = 0f; count = 0; done.fill(0)
        interrupt(); pause = 0.5f
        stoodSec = 0f
    }

    /** Someone came, or an answer runs: whatever it was doing is dropped at once. */
    fun interrupt() {
        if (active || word != null || going) pause = 1.5f
        active = false; walking = false; going = false; word = null; place = null; words = emptyList(); flyer = null
        faceTo = Float.NaN; lookBack = false; ripple = false
        pose.clear()
    }

    /** Something else has the body for a moment; the plan is kept. */
    fun suspend() {
        if (word != null) { going = true; goalX = spotX; goalZ = spotZ }
        if (going) { walkSec = 0f; stuckSec = 0f; bestLeft = Float.MAX_VALUE }
        active = false; walking = false; word = null; faceTo = Float.NaN; lookBack = false; ripple = false
        pose.clear()
    }

    /** Time passes also while it is busy with someone. */
    fun rest(dt: Float, headX: Float, headZ: Float) {
        stand(dt, headX, headZ)
        feel(dt, null)
    }

    private fun stand(dt: Float, headX: Float, headZ: Float) {
        if (hypot(headX - stoodX, headZ - stoodZ) > STOOD_WITHIN) {
            stoodX = headX; stoodZ = headZ; stoodSec = 0f
        } else stoodSec += dt
    }

    fun advance(dt: Float, x: Float, z: Float, footprint: Float, headX: Float, headZ: Float, keep: Float) {
        active = true
        ripple = false
        pose.clear()
        stand(dt, headX, headZ)
        feel(dt, word)
        // It has strayed too far from someone who waits: what it was at is left, and the next thing is near them.
        if (keeping && hypot((if (going) goalX else x) - headX, (if (going) goalZ else z) - headZ) > company + 0.3f) {
            going = false; word = null; flyer = null; index = words.size; pause = 0f; faceTo = Float.NaN
        }
        pace = when (mood) { OwnMood.PLAYFUL -> 1.15f; OwnMood.TIRED -> 0.6f; OwnMood.AT_EASE -> 0.85f }
        backIn -= dt
        if (backIn < -LOOK_BACK_SEC) backIn = 5f + rng.nextFloat() * 6f
        lookBack = backIn < 0f
        walking = false
        flyer?.let { follow(it) }
        if (going) {
            walking = true
            walk(dt, x, z, headX, headZ, keep)
            return
        }
        val now = word
        if (now == null) {
            faceTo = Float.NaN
            pause -= dt
            // Between two things it looks about.
            pose.lookAside = 0.6f * sin(clock * 0.9f)
            if (pause <= 0f) if (index < words.size) begin() else choose(x, z, footprint, headX, headZ, keep)
            return
        }
        t += dt
        perform(now, dt, x, z)
        if (t >= secs) {
            word = null
            index++
            pause = if (index < words.size) 0.6f else (if (mood == OwnMood.TIRED) 3f else 1.2f) + rng.nextFloat() * 2f
            if (index >= words.size) flyer = null
        }
    }

    private fun feel(dt: Float, doing: OwnWord?) {
        clock += dt
        energy += dt * when {
            doing?.restful == true -> 0.025f
            doing?.lively == true -> -0.018f
            walking -> -0.007f
            else -> -0.002f
        }
        hunger += dt * if (doing?.lively == true) -0.04f else 0.003f + 0.01f * temper.play
        energy = energy.coerceIn(0f, 1f); hunger = hunger.coerceIn(0f, 1f)
        mood = when {
            energy < 0.35f || (mood == OwnMood.TIRED && energy < 0.6f) -> OwnMood.TIRED
            hunger > 0.6f || (mood == OwnMood.PLAYFUL && hunger > 0.3f) -> OwnMood.PLAYFUL
            else -> OwnMood.AT_EASE
        }
    }

    /** The one left longest, leaning to what it feels like; a place that is not in this world is passed over. */
    private fun choose(x: Float, z: Float, footprint: Float, headX: Float, headZ: Float, keep: Float) {
        var best = -1
        var bestScore = -Float.MAX_VALUE
        var bestSpot: FloatArray? = null
        var bestFlyer: Obstacle? = null
        // It comes back to them in between.
        if (keeping && place != OwnPlace.PERSON && rng.nextFloat() < 0.5f) {
            find(OwnPlace.PERSON, x, z, footprint, headX, headZ, keep)?.let { spot ->
                place = OwnPlace.PERSON
                words = listOf(OwnWord.LOOK_UP, OwnWord.SIT)
                index = 0
                aim(spot, null)
                return
            }
        }
        for (i in entries.indices) {
            val entry = entries[i]
            val spot = find(entry.at, x, z, footprint, headX, headZ, keep) ?: continue
            var score = (count - done[i]).toFloat() + (if (done[i] == 0) 2f else 0f) + rng.nextFloat() * 1.5f
            if (mood == OwnMood.PLAYFUL && entry.does.any { it.lively }) score += 3f
            if (mood == OwnMood.TIRED) score += if (entry.does.any { it.restful }) 4f else if (entry.does.any { it.lively }) -3f else 0f
            if (entry.at == place) score -= 5f
            // A short way is taken more readily.
            score -= 0.45f * hypot(spot[0] - x, spot[1] - z)
            if (score > bestScore) { best = i; bestScore = score; bestSpot = spot; bestFlyer = pending }
        }
        if (best < 0) { pause = 3f; return }
        val entry = entries[best]
        count++
        done[best] = count
        place = entry.at
        words = when (mood) {
            // Tired, it yawns first and lies down where it meant to play.
            OwnMood.TIRED -> listOf(OwnWord.YAWN) + entry.does.map { if (it.lively) OwnWord.LIE else it }
            OwnMood.PLAYFUL -> if (entry.does.any { it.lively }) entry.does else entry.does + OwnWord.POUNCE
            OwnMood.AT_EASE -> entry.does
        }
        index = 0
        aim(bestSpot!!, bestFlyer)
    }

    private fun aim(spot: FloatArray, met: Obstacle?) {
        side = if (rng.nextBoolean()) 1f else -1f
        goalX = spot[0]; goalZ = spot[1]; thingX = spot[2]; thingZ = spot[3]; thingRadius = spot[4]
        flyer = met
        going = true; walkSec = 0f; stuckSec = 0f; bestLeft = Float.MAX_VALUE
    }

    /** The flyer that the last [find] met, if it was one. */
    private var pending: Obstacle? = null

    /** Where to stand (x, z), and the thing there (x, z, radius); null when this world has no such place. */
    private fun find(at: OwnPlace, x: Float, z: Float, footprint: Float, headX: Float, headZ: Float, keep: Float): FloatArray? {
        pending = null
        fun spot(px: Float, pz: Float, tx: Float = px, tz: Float = pz, r: Float = 0f): FloatArray? {
            var k = (OWN_RANGE / hypot(px, pz).coerceAtLeast(OWN_RANGE))
            var gx = px * k; var gz = pz * k
            // Too near the person: as near to the place as it may come.
            val d = hypot(gx - headX, gz - headZ)
            if (d < keep) {
                val away = if (d > 1e-3f) keep / d else 1f
                gx = headX + (gx - headX) * away; gz = headZ + (gz - headZ) * away
                if (d <= 1e-3f) gz -= keep
            }
            k = hypot(gx, gz)
            // A place far from someone who waits is not taken.
            if (keeping && hypot(gx - headX, gz - headZ) > company + 0.05f) return null
            return if (k > OWN_RANGE + 0.5f) null else floatArrayOf(gx, gz, tx, tz, r)
        }
        /**
         * Beside a thing: on the side [from] a point, or else round to whichever side is free of the person. One that
         * stands farther off than it may go is looked at from the nearest it gets.
         */
        fun beside(o: Obstacle, fromX: Float, fromZ: Float): FloatArray? {
            val from = atan2(fromZ - o.z, fromX - o.x)
            val off = o.radius + footprint * 0.6f + 0.35f
            for (turn in SIDES) {
                spot(o.x + cos(from + turn) * off, o.z + sin(from + turn) * off, o.x, o.z, o.radius)?.let { return it }
            }
            return null
        }
        fun nearest(far: Float, fits: (WorldKind) -> Boolean): Obstacle? = world
            .filter { it.kind != null && fits(it.kind) && hypot(it.x, it.z) - it.radius < far }
            .minByOrNull { hypot(it.x - x, it.z - z) }
        /** Of some places about home, the one farthest from every tall thing. */
        fun clearest(reach: Float): FloatArray? {
            var best: FloatArray? = null
            var room = -1f
            repeat(16) {
                val a = rng.nextFloat() * 2f * PI.toFloat()
                val r = reach * (0.45f + 0.55f * rng.nextFloat())
                val found = spot(cos(a) * r, sin(a) * r) ?: return@repeat
                val free = world.filter { it.solid && it.kind != null }.minOfOrNull { hypot(it.x - found[0], it.z - found[1]) - it.radius } ?: 9f
                val score = minOf(free, 4f) + 0.3f * hypot(found[0] - x, found[1] - z)
                if (score > room) { room = score; best = found }
            }
            return best
        }
        val anyThing = { k: WorldKind -> !k.airborne && k != WorldKind.MOUNTAIN }
        return when (at) {
            OwnPlace.HOME -> spot(0f, 0f)
            OwnPlace.OPEN -> clearest(4f)
            OwnPlace.LIGHT -> clearest(5.5f)
            OwnPlace.WATER -> if (wet) clearest(3f) else nearest(FAR) { it in WATERY }?.let { beside(it, x, z) }
            OwnPlace.TREE -> (nearest(FAR) { it in TREES } ?: nearest(FAR) { it.height >= 2f && !it.airborne })?.let { beside(it, x, z) }
            OwnPlace.FLOWER -> (nearest(OWN_RANGE) { it in FLOWERS })?.let { beside(it, x, z) }
                // In a meadow there are flowers wherever it goes.
                ?: if (meadow) clearest(4f) else (nearest(FAR) { it in FLOWERS } ?: nearest(FAR) { it in PLANTS })?.let { beside(it, x, z) }
            OwnPlace.ROCK -> (nearest(FAR) { it in ROCKS } ?: nearest(FAR, anyThing))?.let { beside(it, x, z) }
            OwnPlace.HIGH -> (nearest(FAR) { it in ROCKS } ?: nearest(FAR, anyThing))?.let { beside(it, x, z) }
            OwnPlace.SHADE -> (nearest(FAR) { it.height >= 1.5f && !it.airborne } ?: nearest(FAR, anyThing))?.let { beside(it, it.x + 1f, it.z - 1f) }
            OwnPlace.FLYER -> nearest(FAR) { it in FLYERS }?.let { o ->
                pending = o
                flyerIndex = world.filter { it.kind == o.kind }.indexOfFirst { it === o }.coerceAtLeast(0)
                spot(o.x, o.z, o.x, o.z)
            }
            OwnPlace.PERSON -> {
                val d = hypot(headX, headZ)
                val go = if (keeping) (d - maxOf(keep, company * 0.8f)).coerceAtLeast(0f) else (d - keep - 1.5f).coerceIn(0f, 3f)
                if (d < 1e-3f) null else spot(headX / d * go, headZ / d * go, headX, headZ)
            }
        }
    }

    /** What flies or swims is where the world shows it just now, and the being goes after it. */
    private fun follow(o: Obstacle) {
        val p = MoverAnimator.computePose(o.kind!!, InstancePose(o.x, 1f, o.z, 0f, 1f), flyerIndex, clock)
        thingX = p.x; thingZ = p.z
        goalX = p.x; goalZ = p.z
    }

    private fun walk(dt: Float, x: Float, z: Float, headX: Float, headZ: Float, keep: Float) {
        walkSec += dt
        val left = hypot(goalX - x, goalZ - z)
        if (left < bestLeft - 0.05f) { bestLeft = left; stuckSec = 0f } else stuckSec += dt
        // Somebody stands there now.
        if (hypot(goalX - headX, goalZ - headZ) < keep - 0.15f) { going = false; walking = false; words = emptyList(); index = 0; pause = 1f; return }
        val near = if (flyer != null) 0.8f else CreatureNumbers.REACH_EPS + 0.1f
        // What it cannot get to it does where it is, turned toward it.
        if (left <= near || walkSec > WALK_MOST || stuckSec > STUCK_SEC) {
            going = false
            walking = false
            begin()
        }
    }

    private fun begin() {
        val next = words.getOrNull(index) ?: return
        word = next
        t = 0f; rippleIn = 0f
        spotX = goalX; spotZ = goalZ
        secs = (when (next) {
            OwnWord.SLEEP -> 8f
            OwnWord.LIE, OwnWord.BASK, OwnWord.SIT -> 5.5f
            OwnWord.DRINK, OwnWord.DIG, OwnWord.FOLLOW, OwnWord.PACE, OwnWord.GROOM, OwnWord.LISTEN, OwnWord.HIDE_BEHIND -> 4.5f
            OwnWord.YAWN, OwnWord.ROAR -> 2f
            else -> 3f
        }) * (0.8f + 0.4f * rng.nextFloat()) * if (mood == OwnMood.TIRED) 1.3f else 1f
        if (next == OwnWord.HIDE_BEHIND && thingRadius > 0f) {
            // Round to the far side of the thing, seen from whoever is about.
            val d = hypot(goalX - thingX, goalZ - thingZ)
            goalX = thingX - (goalX - thingX) * 0.3f + (goalZ - thingZ) / d.coerceAtLeast(1e-3f) * side * d
            goalZ = thingZ - (goalZ - thingZ) * 0.3f - (goalX - thingX) / d.coerceAtLeast(1e-3f) * side * d * 0.5f
        }
    }

    private fun perform(now: OwnWord, dt: Float, x: Float, z: Float) {
        val p = (t / secs).coerceIn(0f, 1f)
        val a = minOf(t / EASE, (secs - t) / EASE, 1f).coerceAtLeast(0f)
        val to = if (hypot(thingX - x, thingZ - z) > 0.2f) atan2(thingZ - z, thingX - x) else Float.NaN
        faceTo = to
        when (now) {
            OwnWord.SNIFF -> pose.hold(BondWord.SNIFF, a, t, p, side)
            OwnWord.SIT -> pose.hold(BondWord.SIT, a, t, p, side)
            OwnWord.LIE -> pose.hold(BondWord.LIE, a, t, p, side)
            OwnWord.SLEEP -> pose.hold(BondWord.SLEEP, a, t, p, side)
            OwnWord.GROOM -> { faceTo = Float.NaN; pose.hold(BondWord.GROOM, a, t, p, side) }
            OwnWord.SCRATCH -> { faceTo = Float.NaN; pose.hold(BondWord.SCRATCH, a, t, p, side) }
            OwnWord.YAWN -> pose.hold(BondWord.YAWN, a, t, p, side)
            OwnWord.DRINK -> {
                // Front low to the ground, small nods.
                pose.tip = -0.11f * a; pose.height = 1f - 0.16f * a
                pose.pitch = (0.22f + 0.07f * sin(t * 6f)) * a
            }
            OwnWord.DIG -> {
                pose.tip = -0.1f * a; pose.height = 1f - 0.1f * a; pose.pitch = (0.16f + 0.1f * sin(t * 13f)) * a
                pose.flank = 0.07f * a * sin(t * 6.5f); pose.lift = 0.04f * a * abs(sin(t * 13f))
            }
            OwnWord.LOOK_UP -> { pose.tip = 0.11f * a; pose.pitch = -0.24f * a; pose.height = 1f + 0.07f * a }
            OwnWord.LISTEN -> {
                faceTo = Float.NaN
                pose.lookAside = (if (sin(t * 2.1f) > 0f) 0.8f else -0.8f) * a * side
                pose.tip = 0.05f * a; pose.height = 1f + 0.05f * a
            }
            OwnWord.FOLLOW -> {
                if (hypot(thingX - x, thingZ - z) > 1f) { goalX = thingX; goalZ = thingZ; walking = true }
                pose.pitch = -0.16f * a; pose.tip = 0.06f * a
            }
            OwnWord.SPLASH -> {
                pose.lift = 0.2f * a * abs(sin(t * 5f)); pose.flank = 0.1f * a * sin(t * 5f)
                pose.height = 1f - 0.1f * a * abs(cos(t * 5f))
                rippleIn -= dt
                if (rippleIn <= 0f) { ripple = true; rippleIn = 1.1f }
            }
            OwnWord.RUB_ON -> {
                // Its flank against it, up and down.
                faceTo = if (to.isNaN()) Float.NaN else to + side * PI.toFloat() / 2f
                pose.flank = side * (0.12f + 0.07f * sin(t * 4f)) * a; pose.lean = 0.04f * a * sin(t * 2f)
            }
            OwnWord.HIDE_BEHIND -> {
                pose.height = 1f - 0.3f * a
                if (hypot(goalX - x, goalZ - z) > 0.3f && t < secs * 0.5f) walking = true
                // Peeps out.
                pose.lookAside = if (p > 0.55f) 0.9f * side * a else 0f
                lookBack = p > 0.55f
            }
            OwnWord.BASK -> { faceTo = Float.NaN; pose.height = 1f - 0.22f * a + 0.03f * a * sin(t * 1.5f); pose.spread = 0.08f * a; pose.flank = 0.1f * a * side }
            OwnWord.BOW -> { pose.tip = -0.13f * a; pose.height = 1f - 0.12f * a; pose.lift = 0.06f * a * abs(sin(t * 6f)) }
            OwnWord.ROLL_OVER -> {
                pose.flank = 2f * PI.toFloat() * p * p * (3f - 2f * p)
                pose.lift = 0.3f * (1f - cos(pose.flank))
                if (t + dt >= secs) pose.flank = 0f
            }
            OwnWord.POUNCE -> if (p < 0.5f) {
                pose.height = 1f - 0.25f * a; pose.tip = -0.08f * a; pose.pitch = 0.04f * a * sin(t * 22f)
            } else {
                val q = ((p - 0.5f) / 0.4f).coerceAtMost(1f)
                pose.lift = 0.3f * sin(q * PI.toFloat()); pose.height = 1f + 0.12f * a
            }
            OwnWord.DANCE -> {
                faceTo = if (to.isNaN()) clock * 1.4f * side else to + 0.9f * sin(t * 2.5f)
                pose.lift = 0.1f * a * abs(sin(t * 4f)); pose.spread = 0.07f * a; pose.flank = 0.16f * a * sin(t * 2f)
            }
            OwnWord.STALK -> { pose.height = 1f - 0.32f * a; pose.tip = -0.07f * a; pose.lean = 0.07f * a }
            OwnWord.PACE -> {
                // To and fro across where it stood.
                val swing = if ((t / 2.2f).toInt() % 2 == 0) side else -side
                val across = atan2(spotZ, spotX) + PI.toFloat() / 2f
                goalX = spotX + cos(across) * swing; goalZ = spotZ + sin(across) * swing
                walking = true
                pose.height = 1f + 0.08f * a; pose.tip = 0.06f * a; pose.flank = 0.08f * a * sin(t * 2.8f)
            }
            OwnWord.ROAR -> {
                if (p < 0.3f) pose.height = 1f - 0.2f * a
                else { pose.height = 1f + 0.18f * a; pose.spread = 0.11f * a; pose.pitch = -0.06f * a + 0.025f * a * sin(t * 40f) }
            }
        }
    }

    private companion object {
        const val OWN_RANGE = LifePlayer.OWN_LEASH - 0.2f
        /** How far from home a thing may stand and still be the place meant: it goes as near as it may. */
        val SIDES = floatArrayOf(0f, 1.2f, -1.2f, 2.4f, -2.4f, 3.14f)
        const val FAR = 30f
        const val COMPANY_AFTER = 20f
        /** A person who moves no more than this is standing still. */
        const val STOOD_WITHIN = 0.3f
        const val EASE = 0.4f
        const val LOOK_BACK_SEC = 1.3f
        const val WALK_MOST = 16f
        const val STUCK_SEC = 3f
        val TREES = setOf(WorldKind.PINE, WorldKind.PLUM, WorldKind.WILLOW, WorldKind.BAMBOO, WorldKind.YOUNG_BAMBOO, WorldKind.OLD_TREE, WorldKind.KELP)
        val FLOWERS = setOf(WorldKind.PEONY, WorldKind.AZALEA, WorldKind.IRIS, WorldKind.LOTUS, WorldKind.CORAL, WorldKind.SEA_FAN)
        val PLANTS = setOf(WorldKind.REED, WorldKind.FERN, WorldKind.SILVER_GRASS, WorldKind.SEA_GRASS, WorldKind.SEAWEED)
        val ROCKS = setOf(WorldKind.ROCK, WorldKind.REEF_ARCH, WorldKind.PLATE_CORAL)
        val WATERY = setOf(WorldKind.LOTUS, WorldKind.REED)
        val FLYERS = setOf(WorldKind.BUTTERFLY, WorldKind.SMALL_FISH, WorldKind.STRIPED_FISH, WorldKind.KOI)
    }
}
