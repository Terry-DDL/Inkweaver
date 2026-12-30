package dev.inkweaver.app.paint

import dev.inkweaver.app.form.LifeTemper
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
internal class Flight(bodyLength: Float, temper: LifeTemper = LifeTemper()) {
    /** A body of no length, or of no number, flies like a very small one: every step of the path divides by it. */
    private val length = if (bodyLength.isFinite()) max(bodyLength, SHORTEST) else SHORTEST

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
    /** Rigid things never come down to look; they keep flying before the visitor. */
    var visits = true

    private val cruise = 0.6f + 0.25f * length
    private val radius = 1.2f + 0.7f * length
    private val high = 1.9f + 0.3f * length
    private val visitPace = (0.65f + 0.6f * temper.curiosity + 0.3f * temper.play) / (1f + 0.45f * temper.fear)
    /** How far in front of the person the head's end stops to look at them; from the size of the face. */
    var stand = 1.3f + 0.2f * length; private set
    /** So near to the person no part of it comes at their height. */
    var room = 0.6f + 0.08f * length; private set

    /** A body that winds with its whole length, [long] of 0 to 1, keeps all of itself farther from the person. */
    fun keep(long: Float) { room = max(0.6f + 0.08f * length, LONG_ROOM * long) }

    /** How far the body and its legs reach down below the head; it passes over people that much higher. */
    var hang = 0f
    /** Metres: how high the eyes are over the head's end and how far ahead of it. */
    var eyeUp = 0f
    var eyeAhead = 0f
    /** Metres: the height or breadth of the head, whichever is more, and how far the snout is ahead of the eyes. */
    var face = 0f
    var snout = 0f
    /** Metres: the lowest the head's end may come, and the lowest drawn point above the body's own ground. */
    var floor = 0f
    var low = 0f
    /** Metres: how high the whole body is and how long, for how far off it is seen whole. */
    var tall = 0f
    var wide = 0f
    private var close = 0f
    private var still = 0f
    private var stir = 0f
    private var visited = false
    private var fronted = false
    private var routeX = 0f
    private var routeZ = 0f
    private var meetX = 0f
    private var meetZ = 0f
    private var lostFor = 0f
    private var returning = false
    private var clock = 0f
    private var since = 0f
    private var personX = 0f
    private var personY = EYES
    private var personZ = 0f
    private var known = false
    private var closing = 0f
    private var approaching = 0f
    private var left = false
    private var frontX = 0f
    private var frontZ = 1f
    private var hurried = false
    /** Seconds it still gives all its attention to somebody who has come up to it. */
    private var heed = 0f

    private val step = length / 48f
    private val trail = FloatArray(TRAIL * 3)
    private var newest = 0
    private var points = 0
    private val viewCenter = FloatArray(3)

    /** Takes over a body whose head is at [hx], [hy], [hz], facing [h]: it lies straight behind the head. */
    fun start(hx: Float, hy: Float, hz: Float, h: Float) {
        x = hx; y = hy; z = hz; heading = h
        points = 0; newest = 0
        for (i in TRAIL - 1 downTo 0) push(hx - cos(h) * step * i, hy, hz - sin(h) * step * i)
        way = Way.CIRCLE; since = 0f; clock = 0f; speed = 0f; bank = 0f; known = false; closing = 0f; hurried = false; heed = 0f; approaching = 0f; left = false
        still = 0f; stir = 0f; visited = false; fronted = false; lostFor = 0f; returning = false
    }

    private fun push(a: Float, b: Float, c: Float) {
        newest = (newest + 1) % TRAIL
        trail[newest * 3] = a; trail[newest * 3 + 1] = b; trail[newest * 3 + 2] = c
        points = min(TRAIL, points + 1)
    }

    /**
     * [present]: somebody is there, their eyes at [px], [py], [pz]; else it circles about [homeX], [homeZ]. Their head
     * is turned toward [lookX], [lookZ]; both zero where that is not known.
     */
    fun step(dt: Float, present: Boolean, px: Float, py: Float, pz: Float, homeX: Float, homeZ: Float, lookX: Float = 0f, lookZ: Float = 0f) {
        if (dt <= 0f) return
        clock += dt; since += dt
        // Whoever is there is flown before, also by what visits nobody: round its home it would pass over their head.
        val company = present
        val ax = if (present) px else homeX
        val az = if (present) pz else homeZ
        val away = hypot(x - ax, z - az)
        if (present && known) {
            val towards = hypot(x - personX, z - personZ) - hypot(x - px, z - pz)
            // A jump of the tracked head is not a walk.
            val walked = if (hypot(px - personX, pz - personZ) > 1f) 0f else towards / dt
            closing += (walked - closing) * (1f - exp(-4f * dt))
            val moved = hypot(px - personX, pz - personZ)
            stir += ((if (moved > 1f) 0f else moved / dt) - stir) * (1f - exp(-3f * dt))
        }
        still = if (present && stir < STILL) still + dt else 0f
        if (still > 0f) left = false
        val looked = hypot(lookX, lookZ) > 1e-3f
        val gaze = atan2(lookZ, lookX)
        val outOfSight = company && looked && !visible(x, z, ax, az, gaze) && run {
            // From the flank a long body can still be in view while its head is outside the picture.
            behind(length * 0.5f, viewCenter)
            !visible(viewCenter[0], viewCenter[2], ax, az, gaze)
        }
        // While its arc lies aside of their look, a swing through the picture does not make up for the time it was gone.
        val aside = looked && abs(CreatureLife.wrapAngle(atan2(frontZ, frontX) - gaze)) > IN_VIEW
        lostFor = if (outOfSight) lostFor + dt else if (aside) lostFor else 0f
        if (!outOfSight) returning = false
        if (company && !fronted) {
            var fx = homeX - px; var fz = homeZ - pz
            if (hypot(fx, fz) < 0.5f) { fx = x - px; fz = z - pz }
            setRoute(px, pz, if (looked) lookX else fx, if (looked) lookZ else fz)
            fronted = true
        }
        // Only sustained loss of view sets a new course. A gaze that follows the flyer leaves its path alone.
        if (lostFor > LOST_MOMENT && !returning) {
            setRoute(px, pz, if (looked) lookX else x - px, if (looked) lookZ else z - pz)
            way = Way.CIRCLE; since = 0f; heed = 0f; returning = true
        }
        if (System.getProperty("fdbg") != null && (clock * 60).toInt() % 30 == 0) println("FDBG way=$way lost=$lostFor out=$outOfSight ret=$returning head=${abs(CreatureLife.wrapAngle(atan2(z - az, x - ax) - gaze))} d=$away front=${abs(CreatureLife.wrapAngle(atan2(frontZ, frontX) - gaze))} still=$still")
        personX = ax; personZ = az; personY = if (present) py.coerceIn(0.6f, 2.2f) else EYES
        known = present

        // So far off the whole of it fills no more than two thirds of the picture.
        val whole = min(max(TALL_FAR * tall, WIDE_FAR * wide), FARTHEST - ARC_MARGIN - 0.5f)
        // Where its eyes can be: at theirs, or as low as its own shape lets them.
        val lookY = max(floor, personY - eyeUp)
        val eyes = maxOf(NEAREST, FACE_FAR * face, snout + 0.8f, (lookY + eyeUp - personY) / LEVEL)
        val face = max(eyes + eyeAhead, room + 0.2f)
        stand = max(face, whole)
        // Standing back to be seen whole does not make somebody farther off crowd it.
        close = min(room + 1f, face - 0.3f)
        // The ring it flies is all in front of them.
        // Its near side is no nearer than where it stops to look.
        var ahead = max(1.5f + 1.1f * length, stand / 0.55f)
        var ring = 0.45f * ahead
        // Before somebody whose look is known it flies an arc before them: wide across, shallow, and never far off.
        val arc = company && looked
        var deep = ring
        if (arc) {
            ahead = max(min(ahead, ARC_AHEAD), whole)
            ring = min(ring, ahead * ARC_WIDE)
            deep = minOf(ring, FARTHEST - ARC_MARGIN - ahead, max(SHALLOWEST, ahead - whole))
        }

        heed = max(0f, heed - dt)
        val lap = max(6f, (2f * PI.toFloat() * ring / cruise) * 0.75f)
        val rest = if (visited) lap / visitPace else 1f
        val coming = closing in HEED..HURRY && closing > 0.65f * stir
        // Walking straight at it, for more than the first moment of a rush, asks for its eyes whenever it happens.
        approaching = if (coming && closing > STRAIGHT * stir) approaching + dt else 0f
        val walksUp = approaching > APPROACH
        if (company && visits && !returning && way == Way.CIRCLE && (walksUp && !left || since > rest && (coming || still > PATIENCE))) {
            setRoute(px, pz, if (looked) lookX else frontX, if (looked) lookZ else frontZ)
            println("FDBG come walks=$walksUp since=$since still=$still coming=$coming left=$left")
            way = Way.COME; since = 0f; hurried = false
            if (coming) heed = HEED_SEC
        }
        if (walksUp && way != Way.CIRCLE) heed = HEED_SEC
        // Coming nearer is not walking away.
        val walkedAway = !(walksUp && !left) && hypot(px - meetX, pz - meetZ) > MEET_STEP
        val rushing = present && closing > HURRY && away < stand + 2f
        if (rushing) {
            heed = 0f
            if (!hurried || way != Way.CIRCLE) since = 0f
            way = Way.CIRCLE; hurried = true
        } else if (way == Way.LOOK && (since > LOOK_SEC || walkedAway || !present) ||
            way == Way.COME && (!present || stir > STILL && !coming && heed <= 0f)
        ) {
            // Who walks off from a visit and goes on walking is not coming up to it again.
            if (way == Way.LOOK && walkedAway) left = true
            // After a visit it flies where they look now, not where they looked before it came.
            if (way == Way.LOOK && looked && !walkedAway) setRoute(px, pz, lookX, lookZ)
            way = Way.CIRCLE; since = 0f; heed = 0f
        }

        val tx: Float; var ty: Float; val tz: Float
        if (way == Way.CIRCLE) {
            val cx = if (company) routeX + frontX * ahead else homeX
            val cz = if (company) routeZ + frontZ * ahead else homeZ
            val round = if (company) ring else radius
            if (arc) {
                // Along the sight line and across it.
                val along = (x - cx) * frontX + (z - cz) * frontZ
                val across = (z - cz) * frontX - (x - cx) * frontZ
                val a = atan2(across / ring, along / deep) + 0.7f
                val u = if (returning) 0f else cos(a) * deep
                val v = if (returning) 0f else sin(a) * ring
                tx = cx + frontX * u - frontZ * v; tz = cz + frontZ * u + frontX * v
            } else {
                val a = atan2(z - cz, x - cx) + 0.7f
                tx = cx + cos(a) * round; tz = cz + sin(a) * round
            }
            // The middle of the body at their eyes or a little above, and clear of the ground.
            val up = if (present) maxOf(personY + LIFT + hang - tall / 2f, hang + CLEAR, floor) else max(high, personY + 0.5f + hang)
            ty = up + BOB * sin(clock * 0.7f)
        } else {
            tx = routeX + frontX * stand; tz = routeZ + frontZ * stand
            // There, it moves its head a little.
            ty = lookY + 0.04f * sin(clock * 1.7f)
        }
        // Somebody under or in it: all of it goes up over them.
        val crowded = present && (rushing || crowds(px, pz))
        if (crowded) ty = max(ty, personY + 0.6f + hang)
        val dx = tx - x; val dz = tz - z
        val flat = hypot(dx, dz)
        if (way == Way.COME && flat < 0.45f && abs(ty - y) < 0.3f) {
            way = Way.LOOK; since = 0f; visited = true; meetX = px; meetZ = pz
        }

        val looking = way == Way.LOOK
        val heeding = heed > 0f && way != Way.CIRCLE
        val wantHeading = if (looking || heeding) atan2(az - z, ax - x) + 0.08f * sin(clock * 0.9f) else atan2(dz, dx)
        // A head turns to who is there faster than a flying body banks round.
        val most = max(if (heeding) HEED_TURN else 1.2f, cruise / (0.3f * length + 0.3f))
        val turn = (CreatureLife.wrapAngle(wantHeading - heading) * 2.5f).coerceIn(-most, most)
        heading = CreatureLife.wrapAngle(heading + turn * dt)
        bank += ((if (looking) 0f else -turn * 0.3f).coerceIn(-0.4f, 0.4f) - bank) * (1f - exp(-3f * dt))

        val wantSpeed = if (returning) max(1.5f * cruise, RETURN_SPEED) else when (way) {
            Way.CIRCLE -> cruise * if (hurried) 1.5f else 1f
            Way.COME -> min(cruise, 0.3f + flat * 0.8f)
            Way.LOOK -> 0f
        }
        speed += (wantSpeed - speed).coerceIn(-2f * dt, 2f * dt)
        var mx = cos(heading) * speed * dt
        var mz = sin(heading) * speed * dt
        // Its face is on them: it comes by drifting there and does not fly on past the way it looks.
        if (heeding) { mx = 0f; mz = 0f }
        if ((looking || heeding) && flat > 1e-3f) {
            // Hovering, it settles over the place where it came to meet them.
            val go = min(cruise, flat * 1.5f) * dt / flat
            mx += dx * go; mz += dz * go
        }
        val climb = if (hurried || crowded) 1.8f else 0.9f
        val my = ((ty - y) * 1.5f).coerceIn(-climb, climb) * dt
        var nx = x + mx; val ny = y + my; var nz = z + mz
        // Rushed at, it also starts back, as far as it stands to look, until all of it is over their heads.
        val startled = hurried && ny < personY + 0.6f + hang
        if (present && (startled || ny < personY + 0.6f)) {
            val d = hypot(nx - ax, nz - az)
            val least = if (startled) stand else room + 0.2f
            if (d < least && d > 1e-3f) {
                val out = min(least - d, 3f * dt) / d
                nx += (nx - ax) * out; nz += (nz - az) * out
            }
        }
        // It does not fly out of the arc: at its edge it slides along. One already outside only comes nearer to it.
        if (arc) {
            val direction = atan2(frontZ, frontX)
            val bearing = CreatureLife.wrapAngle(atan2(nz - routeZ, nx - routeX) - direction)
            val d = hypot(nx - routeX, nz - routeZ)
            val was = CreatureLife.wrapAngle(atan2(z - routeZ, x - routeX) - direction)
            val widest = max(ARC_EDGE, abs(was) - BACK_RATE * dt)
            val farthest = max(FARTHEST - ARC_MARGIN, hypot(x - routeX, z - routeZ) - RETURN_SPEED * dt)
            if (d > BY_THEM && (abs(bearing) > widest || d > farthest)) {
                val at = direction + bearing.coerceIn(-widest, widest)
                val r = min(d, farthest)
                nx = routeX + cos(at) * r; nz = routeZ + sin(at) * r
            }
        }
        val gone = sqrt((nx - x) * (nx - x) + (ny - y) * (ny - y) + (nz - z) * (nz - z))
        val forward = (nx - x) * cos(heading) + (nz - z) * sin(heading)
        if (looking || heeding || forward <= 0.3f * gone) {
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
        if (looking || heeding) settle(1f - exp(-SETTLE * dt))
        val lx = trail[newest * 3] - x; val ly = trail[newest * 3 + 1] - y; val lz = trail[newest * 3 + 2] - z
        if (lx * lx + ly * ly + lz * lz >= step * step) push(x, y, z)
    }

    /**
     * Its signs are out: it slows to a stop and hovers there, the wings going on. Where it looks far past whoever is
     * there ([px] null for nobody), all of it turns gently about its middle, [back] metres behind the head, until it
     * shows them its face a little from the side.
     */
    fun hover(dt: Float, px: Float?, pz: Float, back: Float) {
        if (dt <= 0f) return
        clock += dt
        speed += (-speed).coerceIn(-2f * dt, 2f * dt)
        bank += -bank * (1f - exp(-3f * dt))
        val mx = cos(heading) * speed * dt
        val mz = sin(heading) * speed * dt
        val my = HOVER_BOB * cos(clock * HOVER_PACE) * HOVER_PACE * dt
        x += mx; y += my; z += mz
        for (i in 0 until TRAIL) { trail[i * 3] += mx; trail[i * 3 + 1] += my; trail[i * 3 + 2] += mz }
        if (px == null) return
        val cx = x - cos(heading) * back; val cz = z - sin(heading) * back
        val off = CreatureLife.wrapAngle(atan2(pz - cz, px - cx) - heading)
        val turn = (off - off.coerceIn(-HOVER_ASIDE, HOVER_ASIDE)).coerceIn(-HOVER_TURN * dt, HOVER_TURN * dt)
        if (turn == 0f) return
        val c = cos(turn); val s = sin(turn)
        heading = CreatureLife.wrapAngle(heading + turn)
        val hx = x - cx; val hz = z - cz
        x = cx + hx * c - hz * s; z = cz + hx * s + hz * c
        for (i in 0 until TRAIL) {
            val tx = trail[i * 3] - cx; val tz = trail[i * 3 + 2] - cz
            trail[i * 3] = cx + tx * c - tz * s
            trail[i * 3 + 2] = cz + tx * s + tz * c
        }
    }

    private fun setRoute(x: Float, z: Float, dx: Float, dz: Float) {
        routeX = x; routeZ = z
        val d = hypot(dx, dz)
        if (d > 1e-3f) { frontX = dx / d; frontZ = dz / d }
    }

    private fun visible(x: Float, z: Float, px: Float, pz: Float, gaze: Float): Boolean {
        val d = hypot(x - px, z - pz)
        val off = abs(CreatureLife.wrapAngle(atan2(z - pz, x - px) - gaze))
        // Right by them it is big enough to be seen farther to the side, out to about the edge of what the eyes take in.
        return d <= FARTHEST && (off <= IN_VIEW || d <= BY_THEM && off <= BY_THEM_VIEW)
    }

    /**
     * Hovering, the body comes to lie level behind the head in a crescent, so that its length is seen beside the
     * face and not where the way down left it.
     */
    private fun settle(share: Float) {
        val round = length / 2f
        val fx = cos(heading); val fz = sin(heading)
        // Behind and above the face, and high enough that nothing under it is in the ground.
        val lift = max(0f, hang - y - low) + LYING * length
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
            trail[i + 1] += (y + lift * min(1f, far / (0.4f * length)) - by) * share
            trail[i + 2] += (z - fz * back + fx * side - bz) * share
        }
    }

    /** True where the head or the body behind it, one length of it, is about the person at [px], [pz]. */
    private fun crowds(px: Float, pz: Float): Boolean {
        // Early enough to be up before a quick walker arrives, but not so early that looking at them counts.
        val near = close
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
        // Take off from the drawn spine and bring the wave in over the first length of the flight.
        val onset = (clock * cruise / length).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
        val free = onset * (s / (0.3f * length)).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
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
        private const val SHORTEST = 0.05f
        private const val EYES = 1.5f
        private const val LONG_ROOM = 1.5f
        /** Metres a second: somebody coming faster than this is rushing at it. */
        private const val HURRY = 0.9f
        /** And from this speed they are coming up to it; how long it heeds them. */
        private const val HEED = 0.25f
        private const val HEED_SEC = 6f
        /** Coming at it within about 25 degrees of straight, for this long. */
        private const val STRAIGHT = 0.9f
        private const val APPROACH = 0.4f
        /** Radians a second: half a turn in about a second and a half. */
        private const val HEED_TURN = 2.2f
        private const val LOOK_SEC = 9f
        private const val LOST_MOMENT = 1.5f
        private const val MEET_STEP = 0.4f
        /** Farther than this off where they look, it is out of their view; and how fast it then comes back. */
        private const val IN_VIEW = 0.5f
        private const val BY_THEM_VIEW = 0.8f
        /** Metres from the person it never flies beyond; the middle of its arc, and its half breadth against that. */
        private const val FARTHEST = 7f
        private const val ARC_AHEAD = 4.5f
        private const val ARC_WIDE = 0.45f
        private const val ARC_MARGIN = 0.5f
        /** The half breadth of the arc in radians, inside 35 degrees with the body behind the head. */
        private const val ARC_EDGE = 0.45f
        private const val BY_THEM = 1f
        /** How fast, in radians a second, one that is out of the arc is drawn back into it. */
        private const val BACK_RATE = 0.8f
        private const val RETURN_SPEED = 4f
        /** Metres a second: slower than this, somebody is standing; after this long it comes. */
        private const val STILL = 0.2f
        private const val PATIENCE = 2.5f
        /** Head and neck fill about a third of the view this many face sizes off. */
        private const val FACE_FAR = 1.9f
        private const val NEAREST = 1.2f
        /** The tangent of 15 degrees: about level. */
        private const val LEVEL = 0.27f
        /** Metres of distance for each metre of height and of length, so that either fills two thirds of the picture. */
        private const val TALL_FAR = 1.44f
        private const val WIDE_FAR = 1.07f
        private const val SHALLOWEST = 0.3f
        /** Of its length: how high over the face the body lies behind it, low enough to stay in the picture. */
        private const val LYING = 0.07f
        private const val LIFT = 0.15f
        private const val CLEAR = 0.2f
        private const val BOB = 0.12f
        private const val WAVE_HZ = 0.4f
        private const val HOVER_BOB = 0.02f
        private const val HOVER_PACE = 2f
        private const val HOVER_ASIDE = 0.7f
        private const val HOVER_TURN = 0.6f
        /** A second: how fast a hovering body settles. */
        private const val SETTLE = 1f
    }
}
