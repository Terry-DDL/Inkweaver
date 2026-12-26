package dev.inkweaver.app.paint

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What flies lives in the air (IW-130): the head flies a smooth path round, down to and away from the person, and
 * the body follows the same path behind it. Places are metres in the scene; [length] is the body's own, from which
 * every speed, height and distance comes.
 */
internal class Flight(private val length: Float) {
    enum class Way { CIRCLE, COME, LOOK }

    var way = Way.CIRCLE; private set
    /** The head. */
    var x = 0f; private set
    var y = 0f; private set
    var z = 0f; private set
    var heading = 0f; private set
    /** Lean into the turn, radians. */
    var bank = 0f; private set
    var speed = 0f; private set

    private val cruise = 0.6f + 0.25f * length
    private val radius = 1.2f + 0.7f * length
    private val high = 1.9f + 0.3f * length
    private val stand = 1.3f + 0.2f * length
    /** So near to the person no part of it comes at their height. */
    val room = 0.6f + 0.08f * length

    /** How far the body and its legs reach down below the head; it passes over people that much higher. */
    var hang = 0f
    private var clock = 0f
    private var since = 0f
    private var personX = 0f
    private var personY = EYES
    private var personZ = 0f
    private var known = false
    private var closing = 0f
    private var frontX = 0f
    private var frontZ = 1f
    private var hurried = false

    private val step = length / 48f
    private val trail = FloatArray(TRAIL * 3)
    private var newest = 0
    private var points = 0

    /** Takes over a body whose head is at [hx], [hy], [hz], facing [h]: it lies straight behind the head. */
    fun start(hx: Float, hy: Float, hz: Float, h: Float) {
        x = hx; y = hy; z = hz; heading = h
        points = 0; newest = 0
        for (i in TRAIL - 1 downTo 0) push(hx - cos(h) * step * i, hy, hz - sin(h) * step * i)
        way = Way.CIRCLE; since = 0f; clock = 0f; speed = 0f; bank = 0f; known = false; closing = 0f; hurried = false
    }

    private fun push(a: Float, b: Float, c: Float) {
        newest = (newest + 1) % TRAIL
        trail[newest * 3] = a; trail[newest * 3 + 1] = b; trail[newest * 3 + 2] = c
        points = min(TRAIL, points + 1)
    }

    /** [present]: somebody is there, their eyes at [px], [py], [pz]; else it circles about [homeX], [homeZ]. */
    fun step(dt: Float, present: Boolean, px: Float, py: Float, pz: Float, homeX: Float, homeZ: Float) {
        if (dt <= 0f) return
        clock += dt; since += dt
        val ax = if (present) px else homeX
        val az = if (present) pz else homeZ
        val away = hypot(x - ax, z - az)
        if (present && known) {
            val towards = hypot(x - personX, z - personZ) - hypot(x - px, z - pz)
            // A jump of the tracked head is not a walk.
            val walked = if (hypot(px - personX, pz - personZ) > 1f) 0f else towards / dt
            closing += (walked - closing) * (1f - exp(-4f * dt))
        }
        personX = ax; personZ = az; personY = if (present) py.coerceIn(0.6f, 2.2f) else EYES
        known = present

        if (present && closing > HURRY && away < stand + 2f && way != Way.CIRCLE) {
            way = Way.CIRCLE; since = 0f; hurried = true
        }
        val lap = max(6f, (2f * PI.toFloat() * radius / cruise) * 0.75f)
        if (way == Way.CIRCLE && since > lap && present && closing < HURRY / 2) {
            way = Way.COME; since = 0f; hurried = false
            // In front of them: on the side of its drawing, where they were looking.
            var fx = homeX - ax; var fz = homeZ - az
            if (hypot(fx, fz) < 0.5f) { fx = x - ax; fz = z - az }
            val d = hypot(fx, fz).coerceAtLeast(1e-3f)
            frontX = fx / d; frontZ = fz / d
        } else if (way == Way.LOOK && since > LOOK_SEC) {
            way = Way.CIRCLE; since = 0f
        }

        val tx: Float; var ty: Float; val tz: Float
        if (way == Way.CIRCLE) {
            val a = atan2(z - az, x - ax) + 0.7f
            tx = ax + cos(a) * radius; tz = az + sin(a) * radius
            ty = max(high, personY + 0.5f + hang) + 0.2f * sin(clock * 0.7f)
        } else {
            tx = ax + frontX * stand; tz = az + frontZ * stand
            ty = personY
        }
        // Somebody under or in it: all of it goes up over them.
        val crowded = present && crowds(px, pz)
        if (crowded) ty = max(ty, personY + 0.6f + hang)
        val dx = tx - x; val dz = tz - z
        val flat = hypot(dx, dz)
        if (way == Way.COME && flat < 0.45f && abs(ty - y) < 0.3f) { way = Way.LOOK; since = 0f }

        val looking = way == Way.LOOK
        val wantHeading = if (looking) atan2(az - z, ax - x) else atan2(dz, dx)
        val most = max(1.2f, cruise / (0.3f * length + 0.3f))
        val turn = (CreatureLife.wrapAngle(wantHeading - heading) * 2.5f).coerceIn(-most, most)
        heading = CreatureLife.wrapAngle(heading + turn * dt)
        bank += ((if (looking) 0f else -turn * 0.3f).coerceIn(-0.4f, 0.4f) - bank) * (1f - exp(-3f * dt))

        val wantSpeed = when (way) {
            Way.CIRCLE -> cruise * if (hurried) 1.5f else 1f
            Way.COME -> min(cruise, 0.3f + flat * 0.8f)
            Way.LOOK -> 0f
        }
        speed += (wantSpeed - speed).coerceIn(-2f * dt, 2f * dt)
        var mx = cos(heading) * speed * dt
        var mz = sin(heading) * speed * dt
        if (looking && flat > 1e-3f) {
            // Hovering, it keeps its place before them, and drifts after them when they go.
            val go = min(cruise, flat * 1.5f) * dt / flat
            mx += dx * go; mz += dz * go
        }
        val climb = if (hurried || crowded) 1.8f else 0.9f
        val my = ((ty - y) * 1.5f).coerceIn(-climb, climb) * dt
        var nx = x + mx; val ny = y + my; var nz = z + mz
        if (present && ny < personY + 0.6f) {
            val d = hypot(nx - ax, nz - az)
            val least = room + 0.2f
            if (d < least && d > 1e-3f) {
                val out = min(least - d, 3f * dt) / d
                nx += (nx - ax) * out; nz += (nz - az) * out
            }
        }
        val gone = sqrt((nx - x) * (nx - x) + (ny - y) * (ny - y) + (nz - z) * (nz - z))
        val forward = (nx - x) * cos(heading) + (nz - z) * sin(heading)
        if (looking || forward <= 0.3f * gone) {
            // Sideways or back: the whole path comes along, or the body would fold onto it.
            for (i in 0 until TRAIL) {
                trail[i * 3] += nx - x; trail[i * 3 + 1] += ny - y; trail[i * 3 + 2] += nz - z
            }
        }
        else if (crowded || hurried && ny < max(high, personY + 0.5f + hang) - 0.3f) {
            // Swinging up out of somebody's way, all of it rises together: no tail is left hanging in front of them.
            for (i in 0 until TRAIL) trail[i * 3 + 1] += ny - y
        }
        x = nx; y = ny; z = nz
        if (looking) settle(1f - exp(-SETTLE * dt))
        val lx = trail[newest * 3] - x; val ly = trail[newest * 3 + 1] - y; val lz = trail[newest * 3 + 2] - z
        if (lx * lx + ly * ly + lz * lz >= step * step) push(x, y, z)
    }

    /**
     * Hovering, the body comes to lie level behind the head in a crescent, so that its length is seen beside the
     * face and not where the way down left it.
     */
    private fun settle(share: Float) {
        val round = length / 2f
        val fx = cos(heading); val fz = sin(heading)
        var far = 0f
        var ax = x; var ay = y; var az = z
        for (n in 0 until points) {
            val i = (newest - n + TRAIL) % TRAIL * 3
            val bx = trail[i]; val by = trail[i + 1]; val bz = trail[i + 2]
            far += sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay) + (bz - az) * (bz - az))
            ax = bx; ay = by; az = bz
            val a = min(far / round, PI.toFloat())
            val back = round * sin(a)
            val side = round * (1f - cos(a))
            trail[i] += (x - fx * back - fz * side - bx) * share
            trail[i + 1] += (y - by) * share
            trail[i + 2] += (z - fz * back + fx * side - bz) * share
        }
    }

    /** True where the head or the body behind it, one length of it, is about the person at [px], [pz]. */
    private fun crowds(px: Float, pz: Float): Boolean {
        // Early enough to be up before a quick walker arrives, but not so early that looking at them counts.
        val near = min(room + 1f, stand - 0.3f)
        if (hypot(x - px, z - pz) < near) return true
        for (n in 0 until min(points, (length / step).toInt() + 1)) {
            val i = (newest - n + TRAIL) % TRAIL * 3
            if (hypot(trail[i] - px, trail[i + 2] - pz) < near) return true
        }
        return false
    }

    /**
     * Where the body lies [s] metres behind the head, into [out]: the flown path with one long wave running down it,
     * nothing of it at the head, so that the eyes stay level. It keeps clear of the person.
     */
    fun behind(s: Float, out: FloatArray) {
        var ax = x; var ay = y; var az = z
        var left = s
        var found = false
        for (n in 0 until points) {
            val i = (newest - n + TRAIL) % TRAIL * 3
            val bx = trail[i]; val by = trail[i + 1]; val bz = trail[i + 2]
            val d = sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay) + (bz - az) * (bz - az))
            if (d >= left && d > 1e-5f) {
                val t = left / d
                ax += (bx - ax) * t; ay += (by - ay) * t; az += (bz - az) * t
                found = true
                break
            }
            left -= d
            ax = bx; ay = by; az = bz
        }
        if (!found) { ax -= cos(heading) * left; az -= sin(heading) * left }
        val free = (s / (0.3f * length)).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
        val phase = 2f * PI.toFloat() * (s / (0.9f * length) - clock * WAVE_HZ)
        ay += 0.08f * length * free * sin(phase)
        val side = 0.035f * length * free * cos(phase)
        ax -= sin(heading) * side; az += cos(heading) * side
        if (known && ay < personY + 0.3f + hang) {
            val d = hypot(ax - personX, az - personZ)
            if (d < room && d > 1e-3f) { ax = personX + (ax - personX) * room / d; az = personZ + (az - personZ) * room / d }
        }
        out[0] = ax; out[1] = ay; out[2] = az
    }

    companion object {
        private const val TRAIL = 96
        private const val EYES = 1.5f
        /** Metres a second: somebody coming faster than this is rushing at it. */
        private const val HURRY = 0.9f
        private const val LOOK_SEC = 7f
        private const val WAVE_HZ = 0.4f
        /** A second: how fast a hovering body settles. */
        private const val SETTLE = 1f
    }
}
