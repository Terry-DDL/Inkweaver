package dev.inkweaver.app.touch

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import dev.inkweaver.app.touch.Walker.Companion.G
import dev.inkweaver.app.touch.Walker.Companion.BACK
import dev.inkweaver.app.touch.Walker.Companion.HALF
import dev.inkweaver.app.touch.Walker.Companion.TURN
import dev.inkweaver.app.touch.Walker.Companion.REACHED
import dev.inkweaver.app.touch.Walker.Companion.wrap

// How fast it goes and where it turns: the body follows its goal as its legs allow.

/** The shortest swing: no quicker than a leg of its length falls forward, or than an eye can follow. */
internal fun Walker.shortest(leg: Float) = max(0.8f * sqrt(leg / G), 0.09f)

/** The speed for a way of [d]: calm for a short one, by the Froude number and by how fast these feet can step. */
internal fun Walker.cruise(d: Float, leg: Float, urgent: Int): Float {
    val natural = sqrt(G * leg)
    // Who cannot leave the ground goes no faster than its trot: more would only trip its feet.
    val gear = if (urgent >= 2 && gait.runs) 2 else if (urgent >= 1 || d > 12f * leg) 1 else 0
    // Walk at v*v/gL = 0.13, trot at 0.7, run at 2; no foot steps more often than 3, 4 or 5 times a second.
    val froude = floatArrayOf(0.36f, 0.85f, 1.6f)[gear] * natural
    val often = min(floatArrayOf(3f, 4f, 5f)[gear], floatArrayOf(0.38f, 0.5f, 0.62f)[gear] * sqrt(G / leg))
    val duty = gait.duty(gear.toFloat(), 1f)
    val beat = min(often, (1f - duty) / shortest(leg))
    return min(froude, beat * Gait.mix(1.5f, 1.25f, running) * stroke * size / duty)
}

/** The farthest foot walks a turn no faster than it walks a way. */
internal fun Walker.mostTurn(leg: Float, urgent: Int) = min(0.5f * cruise(0f, leg, urgent) / (round * size + 0.2f * leg), 2.6f)

/** The body goes toward the goal as fast as its legs allow, calmly, and turns by stepping round. */
internal fun Walker.follow(dt: Float, goalX: Float, goalZ: Float, goalHeading: Float, leg: Float, urgent: Int, stand: Stand, aloft: Boolean, retreat: Boolean, may: (Float, Float) -> Boolean) {
    if (dt <= 0f) return
    val dx = goalX - x
    val dz = goalZ - z
    val d = hypot(dx, dz)
    val natural = sqrt(G * leg)
    // Out of somebody's way, even a short way counts.
    if (d > (if (retreat) 0.15f else if (stand == Stand.UP) 0.6f else 2f) * leg) going = true
    if (d < 0.05f * leg) going = false
    val way = atan2(dz, dx)
    val length = max(abs(spec.trunk[spec.trunk.size - 3] - spec.trunk[0]), spec.legLength) * size
    // Near behind it, it steps backward rather than turning round.
    val behind = abs(wrap(way - goalHeading))
    backing = going && (retreat || d < 1.5f * length) && behind > (if (backing) 1.7f else 2.1f)
    // Far from the goal it walks the way its nose points and curves in; near it, straight there.
    val byNose = if (going && !backing && !retreat) ((d / leg - 0.8f) / 0.8f).coerceIn(0f, 1f) else 0f
    val face = if (byNose > 0f) goalHeading + wrap(way - goalHeading) * byNose else goalHeading
    var err = wrap(face - heading)
    // Right behind there is no better side: it goes on round the way it turns.
    if (abs(err) > 2.8f && err * turn < 0f) err += if (turn > 0f) TURN else -TURN
    val cruise = cruise(d, leg, urgent)
    val mostTurn = mostTurn(leg, urgent)
    val quick = natural / leg
    val wantTurn = (err * 0.5f * quick).coerceIn(-mostTurn, mostTurn) * if (abs(err) < 0.02f && !going) 0f else 1f
    turn += ((wantTurn - turn) * quick * 1.5f).coerceIn(-0.8f * quick * mostTurn, 0.8f * quick * mostTurn) * dt
    // Speed is won and lost by the push of the legs, a share of the weight, whatever the size.
    val push = G * floatArrayOf(0.12f, 0.25f, 0.4f)[urgent.coerceIn(0, if (gait.runs) 2 else 0)]
    var wanted = if (going) min(cruise, sqrt(2f * 0.5f * push * d)) else 0f
    // Backing is slow, unless it has to get out of somebody's way.
    if (backing) wanted = min(wanted, BACK[urgent.coerceIn(0, 2)] * natural)
    wanted *= Gait.mix(1f, cos(min(abs(err), HALF)).let { it * it }, byNose)
    val dir = way + wrap(heading - way) * byNose
    val ax = (wanted * cos(dir) - velX) * 3f * quick
    val az = (wanted * sin(dir) - velZ) * 3f * quick
    val cap = min(1f, push / hypot(ax, az).coerceAtLeast(1e-6f))
    val wasX = velX
    val wasZ = velZ
    velX += ax * cap * dt
    velZ += az * cap * dt
    // The body does not run away from a foot that still stands: it slows as the leg comes to its end.
    if (!aloft) {
        var share = 1f
        // Quick legs that leave the ground need less warning.
        val ease = (0.22f - 0.13f * running) / quick
        for (f in feet) if (!f.swinging) {
            val now = off(f, x, z, heading)
            val away = (off(f, x + velX * dt, z + velZ * dt, heading + turn * dt) - now) / dt
            if (away > 0f) share = min(share, max(REACHED * f.free - now, 0f) / (ease * away))
        }
        // Even then it is braked, not nailed: the knee has a little left.
        share = max(share, 1f - Gait.mix(10f, 1.2f, running) * quick * dt)
        velX *= share; velZ *= share; turn *= share
    }
    val won = (velX - wasX) * cos(heading) + (velZ - wasZ) * sin(heading)
    if (!may(x + velX * dt, z + velZ * dt)) { velX = 0f; velZ = 0f }
    lean.to((won / dt / G).coerceIn(-0.3f, 0.3f), quick, dt)
    x += velX * dt
    z += velZ * dt
    heading = wrap(heading + turn * dt)
    speed = hypot(velX, velZ)
    toGo = d
    toTurn = abs(err)
    aimX.to(velX, 3f * quick, dt); aimZ.to(velZ, 3f * quick, dt); aimTurn.to(turn, 3f * quick, dt)
}
