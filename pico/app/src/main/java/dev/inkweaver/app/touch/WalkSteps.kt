package dev.inkweaver.app.touch

import dev.inkweaver.app.touch.Walker.Companion.ROLL
import dev.inkweaver.app.touch.Walker.Companion.TOE
import kotlin.math.sin
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import dev.inkweaver.app.touch.Walker.Companion.G
import dev.inkweaver.app.touch.Walker.Companion.REACHED
import dev.inkweaver.app.touch.Walker.Companion.SETTLED
import dev.inkweaver.app.touch.Walker.Companion.smooth
import dev.inkweaver.app.touch.Walker.Companion.wrap
import dev.inkweaver.app.touch.Walker.Foot

// When every foot lifts, where it comes down and how it gets there.

/** Lifts, swings and sets down the feet. */
internal fun Walker.steps(dt: Float, leg: Float, aloft: Boolean, fleeing: Boolean, stones: List<Obstacle>) {
    if (aloft) {
        // Each foot comes under the body in the time its leg takes to fold, and is there when it has.
        val fold = foldIn(dt)
        val share = if (tucked >= 1f) 1f else fold / (1f - tucked + fold)
        for (f in feet) {
            f.swinging = false; f.fromPitch = 0f; f.heading = heading; f.load = 1f
            f.lift -= f.lift * share; f.pitch -= f.pitch * share
            f.x += (worldX(f.homeX, f.homeZ, x, heading) - f.x) * share
            f.z += (worldZ(f.homeX, f.homeZ, z, heading) - f.z) * share
        }
        return
    }
    val natural = sqrt(G * leg)
    val quick = natural / leg
    // What the feet have to walk, along the way and round the middle.
    val v = speed + 0.7f * abs(turn) * round * size
    val relative = speed / natural
    // Walk, trot, run, each with room before it goes back.
    val fast = if (gait.runs) 0.9f else 1.1f
    gear = when {
        relative > fast || (fleeing && gait.runs && relative > 0.5f * fast) || (gear == 2 && relative > fast - 0.15f) -> 2
        relative > 0.5f || (gear >= 1 && relative > 0.4f) -> 1
        else -> 0
    }
    // One gait flows into the next over about one cycle.
    pace += (gear - pace).coerceIn(-max(rate, 0.3f * quick) * dt, max(rate, 0.3f * quick) * dt)
    running = if (gait.runs) ((pace - 0.5f) / 1.5f).coerceIn(0f, 1f) else 0f
    for (f in feet) f.run = running
    val duty = gait.duty(pace, relative / 0.36f)
    val swing = 1f - duty
    // Steps grow with speed as those of living beings do (Alexander: stride = 2.3 L Fr^0.3), as long as the leg allows.
    val stride = min(2.3f * leg * (v * v / (G * leg)).pow(0.3f), 1.5f * stroke * size / duty).coerceAtLeast(0.2f * leg)
    val moving = going || v > 0.02f * natural
    val astray = feet.any { !it.swinging && astray(it) > SETTLED * spec.legLength }
    val busy = moving || astray || feet.any { it.swinging }
    val slowest = 0.2f * quick
    val wantRate = if (busy) max(v / stride, slowest) else 0f
    if (busy && rate == 0f) start()
    rate = if (rate == 0f || !busy) wantRate else rate + (wantRate - rate) * min(1f, 4f * quick * dt)
    phase = Gait.frac(phase + rate * dt)
    stepping.to(if (busy) 1f else 0f, 2f * quick, dt)

    // A foot that lifted in the gait before still swings by its rule.
    val rule = gait.mustStand(pace)
    if (rule <= owed || feet.count { !it.swinging } >= rule) owed = rule
    for ((i, f) in feet.withIndex()) {
        val w = Gait.frac(phase - gait.offset(i, pace))
        if (!f.swinging) {
            // In a run a leg is stretched far back in every stride: that alone is no reason to leave its turn.
            val far = off(f, x, z, heading) > Gait.mix(0.8f, 0.9f, running) * f.free
            val wants = astray(f) > SETTLED * spec.legLength || v > 0.05f * natural
            f.stood += rate * dt
            if (rate > 0f && wants && f.stood > 0.5f * duty && (w < 0.7f * swing || far) && mayLift(i)) {
                f.swinging = true; f.s = 0f; f.fromPitch = f.pitch
                owed = min(owed, gait.mustStand(pace))
                f.fromX = f.x; f.fromZ = f.z; f.fromHeading = f.heading
            }
        }
        if (f.swinging) swing(f, dt, leg, duty, stones)
        // The weight goes over before a foot lifts and comes back after it lands.
        val stood = ((w - swing) / duty).coerceIn(0f, 1f)
        if (!f.swinging) {
            // The ankle rolls: at the end of the stand the heel comes up over the toe.
            val late = if (w >= swing) smooth((stood - 0.65f) / 0.35f) else if (f.stood > 0.5f * duty) 1f else 0f
            val want = if (rate == 0f) 0f else -ROLL * late * stepping.at
            f.pitch += (want - f.pitch) * min(1f, max(10f * rate, 4f * quick) * dt)
            f.lift = TOE * leg * sin(-f.pitch)
        }
        val carries = if (f.swinging) 0f else if (rate == 0f) 1f else smooth(stood / 0.2f) * smooth((1f - stood) / 0.2f)
        f.load += (carries - f.load) * min(1f, max(8f * rate, 2f * quick) * dt)
    }
}

/** At the first step the cycle goes to the foot whose turn comes next. */
internal fun Walker.start() {
    val next = feet.indices.minByOrNull { Gait.frac(gait.offset(it, pace) - phase) } ?: return
    phase = gait.offset(next, pace)
}

/** A foot lifts only when enough others stand, and below a run never together with the one across from it. */
internal fun Walker.mayLift(i: Int): Boolean {
    val across = gait.partner[i]
    if (across >= 0 && pace < (if (gait.runs) 0.6f else 3f) && feet[across].swinging) return false
    return feet.count { !it.swinging } - 1 >= gait.mustStand(pace)
}

internal fun Walker.swing(f: Foot, dt: Float, leg: Float, duty: Float, stones: List<Obstacle>) {
    val beat = max(rate, 0.2f * sqrt(G / leg))
    val lasts = max((1f - duty) / beat, shortest(leg))
    val first = dt / lasts
    f.s = min(1f, f.s + first)
    // It comes down ahead of its hip, so that the body passes over it half way through its stand (Raibert);
    // before a goal no farther than the body will still go.
    val until = (1f - f.s) * lasts
    val half = 0.5f * duty / beat
    val v = max(speed, hypot(aimX.at, aimZ.at)).coerceAtLeast(1e-4f)
    fun turned(t: Float) = heading + (aimTurn.at * t).coerceIn(-toTurn, toTurn)
    fun homeX(t: Float) = worldX(f.homeX, f.homeZ, x + aimX.at * min(t, toGo / v), turned(t))
    fun homeZ(t: Float) = worldZ(f.homeX, f.homeZ, z + aimZ.at * min(t, toGo / v), turned(t))
    val atH = turned(until + half)
    val landX = homeX(until)
    val landZ = homeZ(until)
    // Never farther ahead than the leg reaches when it lands.
    val aheadX = homeX(until + half) - landX
    val aheadZ = homeZ(until + half) - landZ
    val most = min(1f, 0.9f * f.stroke * size / hypot(aheadX, aheadZ).coerceAtLeast(1e-5f))
    var tx = landX + aheadX * most
    var tz = landZ + aheadZ * most
    for (o in stones) {
        val r = o.radius + 0.05f * leg
        val d = hypot(tx - o.x, tz - o.z)
        if (d < r && r < 2f * leg) { val out = r / d.coerceAtLeast(1e-3f); tx = o.x + (tx - o.x) * out; tz = o.z + (tz - o.z) * out }
    }
    // Nor in a slow walk on the foot across from it: half as near as they stand at rest is near enough.
    val o = gait.partner[feet.indexOf(f)].let { if (it >= 0 && pace < 0.5f) feet[it] else null }
    if (o != null) {
        val r = min(0.5f * hypot(o.homeX - f.homeX, o.homeZ - f.homeZ), 0.25f * spec.legLength) * size
        val d = hypot(tx - o.x, tz - o.z)
        if (d < r) { val out = r / d.coerceAtLeast(0.1f * r); tx = o.x + (tx - o.x) * out; tz = o.z + (tz - o.z) * out }
    }
    // Whatever moved the place, the leg reaches it from where its hip will be.
    val hipX = worldX(f.leg.hip[0], f.leg.hip[2], x + aimX.at * until, turned(until))
    val hipZ = worldZ(f.leg.hip[0], f.leg.hip[2], z + aimZ.at * until, turned(until))
    val inside = min(1f, REACHED * f.reach * size / hypot(tx - hipX, tz - hipZ).coerceAtLeast(1e-5f))
    tx = hipX + (tx - hipX) * inside
    tz = hipZ + (tz - hipZ) * inside
    // A new goal turns a swinging foot aside; it does not throw it.
    val follow = if (f.s <= first) 1f else min(1f, 6f * sqrt(G / leg) * dt)
    f.toX += (tx - f.toX) * follow
    f.toZ += (tz - f.toZ) * follow
    // Along the ground the way of least jerk (Flash and Hogan), up quickly and softly down.
    val p = f.s
    val e = p * p * p * (10f - 15f * p + 6f * p * p)
    f.x = f.fromX + (f.toX - f.fromX) * e
    f.z = f.fromZ + (f.toZ - f.fromZ) * e
    f.heading = wrap(f.fromHeading + wrap(atH - f.fromHeading) * e)
    val q = p.pow(0.8f)
    val arc = 16f * q * q * (1f - q) * (1f - q)
    val far = (hypot(f.toX - f.fromX, f.toZ - f.fromZ) / leg).coerceAtMost(1f)
    f.lift = (0.06f + 0.12f * far) * leg * arc + TOE * leg * sin(-f.fromPitch) * (1f - e)
    // The toe leaves last and the heel lands first; it never points lower than the foot is high.
    f.pitch = f.fromPitch * (1f - e) - arc * (0.06f + 0.12f * far) * 3f * cos(PI.toFloat() * min(1f, 1.15f * p))
    if (f.s >= 1f) { f.swinging = false; f.lift = 0f; f.pitch = 0f; f.stood = 0f }
}
