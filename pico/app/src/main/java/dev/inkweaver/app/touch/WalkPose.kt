package dev.inkweaver.app.touch

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import dev.inkweaver.app.touch.Walker.Companion.G
import dev.inkweaver.app.touch.Walker.Companion.TURN
import dev.inkweaver.app.touch.Walker.Companion.STRAIGHT
import dev.inkweaver.app.touch.Walker.Companion.UPRIGHT
import dev.inkweaver.app.touch.Walker.Companion.smooth
import dev.inkweaver.app.touch.Walker.Companion.wrap
import dev.inkweaver.app.touch.Walker.Foot

// Trunk, head, legs and what hangs, posed from the feet.

/** Height, sideways shift, roll and yaw of the hips over a part of the trunk, from the feet that carry it. */
internal fun Walker.carry(dt: Float, quick: Float, leg: Float, ankles: Array<FloatArray>, aloft: Boolean) {
    val rows = gait.row.maxOrNull() ?: 0
    val moving = stepping.at
    val soft = Gait.mix(0.9f, -0.6f, smooth(pace)) // a walking body vaults over its legs, a trotting one sinks into them
    var balance = 0f
    var all = 0f
    for (end in 0..1) {
        var weight = 0.25f
        var up = 0f
        var side = 0f
        var ahead = 0f
        var sinks = 0f
        var ups = 0f
        var count = 0
        for ((i, f) in feet.withIndex()) {
            // With many rows the trunk is one beam over all of them; with two, each end stands on its own legs.
            if (rows == 1 && gait.row[i] != end) continue
            val a = ankles[i]
            val hip = f.leg.hip
            val right = hip[2] > spec.pivotZ + 1e-3f
            val left = hip[2] < spec.pivotZ - 1e-3f
            count++
            sinks = max(sinks, f.sink)
            ahead += (if (right) 1f else if (left) -1f else 0f) * (a[0] - f.homeX)
            val aside = hypot(a[0] - f.hipX, a[2] - f.hipZ)
            val rise = a[1] - f.lift / size - f.leg.ankle[1]
            ups += rise
            val home = hypot(f.homeX - hip[0], f.homeZ - hip[2])
            val middle = f.leg.hip[1] - f.leg.ankle[1] + (f.rise + f.gap) * f.up - f.sink
            val strut = middle * middle + home * home
            up += f.load * soft * (sqrt(max(strut - aside * aside, 0.1f * strut)) - middle)
            side += f.load * (a[2] - f.homeZ + 0.3f * (f.homeZ - spec.pivotZ))
            balance += f.load * (if (right) 1f else if (left) -1f else 0f)
            all += f.load
            weight += f.load
        }
        if (aloft || count == 0) { low[end] = 0f; continue }
        low[end] = ups / count - sinks * moving + moving * up / weight
        // The quicker the steps, the less time to lean over each of them.
        val shift = (moving * side / weight * (1f - 0.4f * pace)).coerceIn(-0.1f * leg, 0.1f * leg)
        val yaw = (0.25f * moving * ahead / count / leg).coerceIn(-0.12f, 0.12f)
        (if (end == 0) swayRear else swayFront).to(shift, 1.6f * quick, dt)
        (if (end == 0) yawRear else yawFront).to(yaw, 2f * quick, dt)
    }
    roll.to(if (all > 0f) 0.05f * moving * balance / max(all, 1f) else 0f, 2f * quick, dt)
    pose(low, dt, quick)
}

internal fun Walker.pose(low: FloatArray, dt: Float, quick: Float) {
    val t = spec.trunk
    val height = legHeight
    val long = abs(t[t.size - 3] - t[0])
    val amount = smooth(poseAmount)
    when (pose) {
        Stand.SIT -> low[0] -= min(0.65f * height, spec.rearSlope * long) * amount
        Stand.LIE -> for (e in 0..1) low[e] -= 0.7f * height * amount
        Stand.CROUCH -> for (e in 0..1) low[e] -= 0.35f * height * amount
        Stand.REAR -> low[1] += min(0.55f * max(long, height), spec.rearSlope * long) * amount
        Stand.UP -> {}
    }
    // One end higher than the other tips the trunk: over a short one that swings the body like a lever, so only so
    // far; what is left of the movement, both ends make together.
    val span = max(long, 2f * round).coerceAtLeast(spec.legLength)
    val pitchRoom = GESTURE_PITCH * long * (long / span)
    val over = (gestureFront - gestureRear).let { it - it.coerceIn(-pitchRoom, pitchRoom) }
    low[0] += gestureRear + 0.5f * over
    low[1] += gestureFront - 0.5f * over
    // Legs together, the whole body gathers and springs; in pairs, it rocks. Only while it goes.
    val cycle = sin(TURN * phase) * stepping.at * height
    low[0] += cycle * BOUND * (bounding + rocking)
    low[1] += cycle * BOUND * (bounding - rocking)
    // Got up, each end stands as high as its own legs let it.
    for (e in 0..1) low[e] += riseEnd[e] * stood
    // A leg folds only so far: the posture ends there.
    for (f in feet) if ((poseAmount > 0f || gestureFront < 0f || gestureRear < 0f) && !raised(f)) {
        val least = f.rise * stood + lowest(f.leg, hypot(f.homeX - f.leg.hip[0], f.homeZ - f.leg.hip[2]), f.stretched) - (f.leg.hip[1] - f.leg.ankle[1]) + 0.08f * f.length
        val end = if (f.leg.hip[0] <= 0.5f * (t[0] + t[t.size - 3])) 0 else 1
        low[end] = max(low[end], min(least, 0f))
    }
    // Torso pitch carries the ends of the body and every foot beyond them.
    val bodyQuick = min(quick, sqrt(G / (max(spec.legLength, long) + 2f * round)))
    dyRear.to(low[0], 9f * bodyQuick, dt)
    dyFront.to(low[1], 9f * bodyQuick, dt)
}

/** Trunk, neck, head, legs and what hangs, from the feet. */
internal fun Walker.build(dt: Float, leg: Float, ground: (Float, Float) -> Float, aloft: Boolean) {
    val quick = sqrt(G / leg)
    // Where each foot is, in the body's own space.
    val c = cos(heading)
    val s = sin(heading)
    for (i in feet.indices) {
        val f = feet[i]
        val dx = (f.x - x) / size
        val dz = (f.z - z) / size
        val ankle = ankles[i]
        ankle[0] = dx * c + dz * s + spec.pivotX
        ankle[1] = f.leg.ankle[1] - f.gap * f.up + (ground(f.x, f.z) + f.lift) / size
        ankle[2] = -dx * s + dz * c + spec.pivotZ
    }
    carry(dt, quick, spec.legLength, ankles, aloft)
    bend.to((turn / quick * 0.5f).coerceIn(-0.35f, 0.35f), 1.5f * quick, dt)
    give = 0f
    // The folded pose has moving footholds. Recompute the hip correction from their current positions.
    if (folds && risen < 1f) rise.fill(0f)
    val often = max(rate, 0.5f * sqrt(G / (leg * size)))
    // Nobody bounces on the spot: the flight dies with the speed.
    val flying = running * stepping.at * smooth((speed / sqrt(G * leg * size) - 0.35f) / 0.6f)
    hop = if (flying == 0f) 0f
    else (flying * G / (often * often) / size * Gait.mix(gait.bounce(phase, 1), gait.bounce(phase, 2), (pace - 1f).coerceIn(0f, 1f)))
        .coerceIn(-0.08f * leg, 0.12f * leg)
    trunk()
    if (!aloft && flight < 0f) {
        // It begins to come down before a leg comes to its end, so that it never drops.
        // At a run a foot stands only a short time: it looks no farther ahead than that.
        val soon = (0.4f - 0.28f * running) / quick
        val need = feet.indices.maxOfOrNull { tooHigh(feet[it], ankles[it], 0f) } ?: 0f
        val next = feet.indices.maxOfOrNull { tooHigh(feet[it], ankles[it], soon) } ?: 0f
        give = max(need, giving.to(next, 8f * quick, dt)).let { if (it < 1e-4f * spec.legLength) 0f else it }
        // Nor does it sink so low that a leg cannot fold enough.
        if (give > 0f) trunk()
        // What lifts one end moves the hips of the other a little: twice more is enough.
        else for (again in 0 until 3) if (rise(ankles)) trunk() else break
        stoodLow = give
    } else if (aloft && tucked < 1f && stoodLow > 0f) {
        // Off the ground it straightens as the legs fold, not at once.
        give = stoodLow * (1f - smooth(tucked))
        trunk()
    }
    head(dt, quick)
    for ((i, f) in feet.withIndex()) legBones(i, f, ankles[i], aloft, ground, quick, dt)
}

/**
 * How far the trunk must come down for a standing leg; softly from [STRAIGHT] on, so that no knee snaps straight.
 * [soon] is how many seconds it looks ahead.
 */
internal fun Walker.tooHigh(f: Foot, now: FloatArray, soon: Float): Float {
    // Raised forelegs do not carry weight. The grounded hind legs still limit the pose.
    if (raised(f)) return 0f
    // It comes and goes with the weight of the leg: none in the middle of the swing.
    val landing = soon > 0f && f.swinging && f.s > 0.5f
    val counts = if (landing) smooth(4f * f.s - 2f) else counts(f)
    if (counts == 0f) return 0f
    val hip = posedPoint
    moveInto(f.leg.trunkPiece, f.leg.hip[0], f.leg.hip[1], f.leg.hip[2], hip)
    // Where the foot will be under the body then: the body goes on and turns, the foot stays.
    val c = cos(heading)
    val s = sin(heading)
    // Of a foot that comes down it asks where it will stand.
    val dx = (f.toX - x) / size
    val dz = (f.toZ - z) / size
    val ax = if (landing) dx * c + dz * s + spec.pivotX else now[0]
    val ay = if (landing) now[1] - f.lift / size else now[1]
    val az = if (landing) -dx * s + dz * c + spec.pivotZ else now[2]
    val backX = turn * (az - spec.pivotZ) - (velX * c + velZ * s) / size
    val backZ = -turn * (ax - spec.pivotX) - (velZ * c - velX * s) / size
    val aside = hypot(ax + backX * soon - hip[0], az + backZ * soon - hip[2])
    val up = hip[1] - ay
    val d = hypot(aside, up)
    // While rising, a leg can only bear weight at its current length.
    val length = (f.leg.upper + f.leg.lower) * f.stretched
    if (d <= STRAIGHT * length) return 0f
    val long = soften(d, length)
    return counts * (up - sqrt(max(long * long - aside * aside, 0.1f * length * length))).coerceAtLeast(0f)
}

internal fun Walker.rise(ankles: Array<FloatArray>): Boolean {
    val middle = 0.5f * (spec.trunk[0] + spec.trunk[spec.trunk.size - 3])
    val rows = gait.row.maxOrNull() ?: 0
    var rear = 0f
    var front = 0f
    for ((i, f) in feet.withIndex()) {
        val need = tooLow(f, ankles[i])
        if (rows == 0 || f.leg.hip[0] <= middle) rear = max(rear, need)
        if (rows == 0 || f.leg.hip[0] > middle) front = max(front, need)
    }
    rise[0] += rear
    rise[1] += front
    return rear > 0f || front > 0f
}

/** How far the trunk must come up for a leg that cannot fold that far, or not without its knee in the ground. */
internal fun Walker.tooLow(f: Foot, ankle: FloatArray): Float {
    if (raised(f)) return 0f
    val hip = posedPoint
    moveInto(f.leg.trunkPiece, f.leg.hip[0], f.leg.hip[1], f.leg.hip[2], hip)
    val aside = hypot(ankle[0] - hip[0], ankle[2] - hip[2])
    val up = hip[1] - ankle[1]
    val ground = counts(f) * (lowest(f.leg, aside, f.stretched) - up).coerceAtLeast(0f)
    if (!folds || risen >= 1f) return ground
    // Open the drawn fold by raising the hip while the foot keeps its place.
    val drawn = min(BodySpec.distance(f.leg.hip, f.leg.ankle), 0.8f * f.length)
    val standing = sqrt(max(0f, drawn * drawn - aside * aside)) - up
    return max(ground, standing)
}

/** The least height of a hip over its ankle, [aside] of it: the bones fold no more, or the knee is on the ground. */
internal fun Walker.lowest(l: BodySpec.Leg, aside: Float, k: Float): Float {
    val upper = l.upper * k
    val lower = l.lower * k
    fun fits(up: Float): Boolean {
        val d = hypot(aside, up)
        if (d < 1.03f * abs(upper - lower) || d < 1e-4f) return false
        val along = (upper * upper + d * d - lower * lower) / (2f * d)
        val out = sqrt(max(upper * upper - along * along, 0f))
        return l.ankle[1] + up - along * up / d + out * max(aside / d - UPRIGHT, 0f) >= kneeFloor(l)
    }
    var no = 0f
    var yes = 0.9f * (upper + lower)
    repeat(12) { val mid = 0.5f * (no + yes); if (fits(mid)) yes = mid else no = mid }
    return yes
}

internal fun Walker.kneeFloor(l: BodySpec.Leg) = min(l.knee[1], 0.08f * spec.legLength)

internal fun Walker.counts(f: Foot) = if (f.swinging) smooth(abs(2f * f.s - 1f)) else 1f

/** The length a leg takes when [d] is asked: all of it up to [STRAIGHT], then ever less, never the whole leg. */
internal fun Walker.soften(d: Float, length: Float): Float {
    val soft = STRAIGHT * length
    if (d <= soft) return d
    val left = (0.999f - STRAIGHT) * length
    return soft + left * (1f - exp(-(d - soft) / left))
}

/** The trunk joints: where they would be, then each piece at its own length from the one before. */
internal fun Walker.trunk() {
    val t = spec.trunk
    val n = spec.trunkPieces
    val rearX = t[0]
    val span = (t[n * 3] - rearX).let { if (abs(it) < 0.05f) 1f else it }
    val breath = 0.006f * spec.legLength * sin(2.1f * clock)
    var px = 0f
    var py = 0f
    var pz = 0f
    fun share(j: Int) = ((t[j * 3] - rearX) / span).coerceIn(0f, 1f)
    var flex = 0f
    var nod = 0f
    if (gait.row.maxOrNull() == 1) {
        val rear = gait.row.indexOfFirst { it == 0 }
        val from = gait.offset(rear, pace)
        val duty = gait.duty(pace, 1f)
        // The back rounds as the hind legs come forward under it and stretches as they push off behind.
        flex = 0.07f * min(abs(span), spec.legLength) * running * stepping.at * cos(TURN * (phase - from - (1f - duty) + 0.07f))
        // The chest and pelvis nod as they travel. When the feet only turn the body, the cycle can restart
        // on a different foot, so the carrying pose above supplies the sway without a travelling nod.
        val travelling = (hypot(aimX.at, aimZ.at) / (0.36f * sqrt(G * spec.legLength * size))).coerceIn(0f, 1f)
        nod = 0.014f * spec.legLength * (1f - running) * stepping.at * travelling * sin(2f * TURN * (phase - from))
    }
    fun up(j: Int) = t[j * 3 + 1] + Gait.mix(dyRear.at + rise[0] - nod, dyFront.at + rise[1] + nod, share(j)) - give + hop + air - crouched + tilted * (share(j) - 0.5f) +
        flex * sin(PI.toFloat() * share(j)) + if (j == n) breath else 0f
    fun aside(j: Int) = t[j * 3 + 2] + Gait.mix(swayRear.at, swayFront.at, share(j)) + gestureSide * share(j)
    for (j in 0..n) {
        if (j == 0) { px = t[0]; py = up(0); pz = aside(0) } else {
            val rx = t[j * 3] - t[j * 3 - 3]
            val ry = up(j) - up(j - 1)
            // In a turn the front points into it; the hips go with the leg that is ahead.
            val u = 0.5f * (share(j) + share(j - 1))
            val yaw = bend.at * (u - 0.5f) - Gait.mix(yawRear.at, yawFront.at, u)
            val rz = aside(j) - aside(j - 1) + rx * yaw
            // Who speeds up leans into it, as far as the trunk stands upright.
            val qx = rx + ry * 0.7f * lean.at
            val len = drawnOut * sqrt((t[j * 3] - t[j * 3 - 3]).pow(2) + (t[j * 3 + 1] - t[j * 3 - 2]).pow(2) + (t[j * 3 + 2] - t[j * 3 - 1]).pow(2))
            val l = sqrt(qx * qx + ry * ry + rz * rz).coerceAtLeast(1e-5f)
            px += qx / l * len; py += ry / l * len; pz += rz / l * len
        }
        spine[j * 3] = px; spine[j * 3 + 1] = py; spine[j * 3 + 2] = pz
    }
    for (j in 0 until n) {
        // Pelvis and shoulders turn and tilt against each other.
        val u = if (n < 2) 0f else j / (n - 1f)
        val a = roll.at * (1f - 1.6f * u)
        val yaw = Gait.mix(yawRear.at, if (gait.row.all { it == 0 }) -yawRear.at else yawFront.at, u)
        place(
            j, t, j * 3, spine, j * 3,
            t[j * 3 + 3] - t[j * 3], t[j * 3 + 4] - t[j * 3 + 1], t[j * 3 + 5] - t[j * 3 + 2], 0f, 0f, 1f,
            spine[j * 3 + 3] - spine[j * 3], spine[j * 3 + 4] - spine[j * 3 + 1], spine[j * 3 + 5] - spine[j * 3 + 2], yaw, sin(a), cos(a),
            along = drawnOut, deep = 1f - Walker.NARROW_UP * narrows * smooth(risen), wide = 1f - 0.7f * Walker.NARROW_UP * narrows * smooth(risen),
        )
    }
}

/** The most a gesture tips the trunk, as height over its own length. */
private const val GESTURE_PITCH = 0.45f

/** How far a bounding or rocking body goes up and down, in leg heights. */
private const val BOUND = 0.22f

/** How high over the root of its neck a head is held by one that has got up, in neck lengths. */
private const val RAISED = 0.35f

/** How far one neck bends up or down, in radians: about 25 degrees. */
private const val NECK_BEND = 0.436f

/** The head stays quiet in space while the body walks under it: the neck takes up what the chest does. */
internal fun Walker.head(dt: Float, quick: Float) {
    val lead = bend.at * 0.8f
    val a = -headTurn
    for ((i, attachment) in spec.heads.withIndex()) {
        val head = attachment.center
        val chest = attachment.root
        val now = posedPoint
        moveInto(attachment.trunkPiece, chest[0], chest[1], chest[2], now)
        val up = headUp[i].to(now[1] - chest[1], quick, dt)
        val dx = head[0] - chest[0]
        val dy = head[1] - chest[1]
        val dz = head[2] - chest[2]
        var rx = dx * cos(lead) - (dz - 0.6f * (now[2] - chest[2])) * sin(lead)
        var rz = dx * sin(lead) + (dz - 0.6f * (now[2] - chest[2])) * cos(lead)
        val len = BodySpec.distance(head, chest)
        // The head stays behind a chest that rises or drops only as far as a neck bends: it never hangs from it.
        val most = len * sin(NECK_BEND)
        var ry = dy + (up - (now[1] - chest[1])).coerceIn(-most, most)
        // A head drawn resting low comes up with the body.
        if (folds) ry += smooth(risen) * (RAISED * len - dy).coerceIn(0f, most)
        // Gestures use the same range as the neck's other pitch motion.
        val pitch = gestureHead.coerceIn(-NECK_BEND, NECK_BEND)
        val nx = rx * cos(pitch) + ry * sin(pitch)
        ry = ry * cos(pitch) - rx * sin(pitch)
        rx = nx
        val scale = len / sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-5f)
        rx *= scale; ry *= scale; rz *= scale
        if (attachment.lowestY.isFinite()) {
            // The head turns only in yaw. Keep its underside above the floor by pitching at the neck root.
            val floor = minOf(0f, spec.ground, attachment.lowestY)
            val clear = (floor - attachment.lowestY + head[1] - now[1]).coerceAtMost(len)
            if (ry < clear) {
                val along = sqrt((len * len - clear * clear).coerceAtLeast(0f))
                val azimuth = kotlin.math.atan2(rz, rx)
                rx = along * cos(azimuth); rz = along * sin(azimuth); ry = clear
            }
        }
        val neck = spec.neckBone + 2 * i
        if (len > 1e-5f) {
            place(neck, chest, 0, now, 0, dx, dy, dz, 0f, 0f, 1f, rx, ry, rz, 0f, 0f, 1f)
        } else {
            val from = attachment.trunkPiece * 12
            bones.copyInto(bones, neck * 12, from, from + 12)
        }
        now[0] += rx; now[1] += ry; now[2] += rz
        place(neck + 1, head, 0, now, 0, 1f, 0f, 0f, 0f, 0f, 1f, cos(a), 0f, sin(a), -sin(a), 0f, cos(a))
    }
}


internal fun Walker.legBones(i: Int, f: Foot, ankle: FloatArray, aloft: Boolean, ground: (Float, Float) -> Float, quick: Float, dt: Float) {
    val l = f.leg
    val hip = posedPoint
    moveInto(l.trunkPiece, l.hip[0], l.hip[1], l.hip[2], hip)
    f.hipX = hip[0]; f.hipZ = hip[2]
    f.free = sqrt(max((STRAIGHT * f.length).pow(2) - (hip[1] + give - ankle[1]).pow(2), 0f))
    var tx = ankle[0]; var ty = ankle[1]; var tz = ankle[2]
    if (raised(f)) {
        val w = if (tucked > 0f) max(smooth(tucked), if (aloft) 0f else poseAmount) else poseAmount
        tx += (hip[0] + (l.ankle[0] - l.hip[0]) - tx) * w
        ty += (hip[1] + 0.75f * (l.ankle[1] - l.hip[1]) - ty) * w
        tz += (hip[2] + (l.ankle[2] - l.hip[2]) - tz) * w
    }
    val s = flight
    if (s >= 0f) {
        val xs = spec.legs.map { it.hip[0] }
        // Of one pair alone both legs push off and hang behind.
        val front = xs.max() - xs.min() > 0.1f * spec.legLength && l.hip[0] > 0.5f * (xs.max() + xs.min())
        // Way (forward, up) and length of the leg as shares: hind legs stretch back then come under, front ones tuck then reach.
        val turnTo = smooth(if (front) (s - 0.3f) / 0.35f else (s - 0.55f) / 0.4f)
        val wayX = if (front) Gait.mix(0.55f, 0.6f, turnTo) else Gait.mix(-0.85f, 0.15f, turnTo)
        val wayY = if (front) Gait.mix(-0.6f, -0.8f, turnTo) else Gait.mix(-0.5f, -1f, turnTo)
        val reach = f.length * if (front) Gait.mix(0.55f, 0.95f, turnTo) else Gait.mix(0.98f, 0.7f, turnTo)
        val far = reach / hypot(wayX, wayY)
        val w = smooth(s * 5f)
        tx += (hip[0] + wayX * far - tx) * w
        // No foot goes under the ground it left or comes to.
        ty += (max(hip[1] + wayY * far, ankle[1]) - ty) * w
        tz += (hip[2] + (l.ankle[2] - l.hip[2]) - tz) * w
    }
    var ux = tx - hip[0]
    var uy = ty - hip[1]
    var uz = tz - hip[2]
    var d = sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(1e-5f)
    ux /= d; uy /= d; uz /= d
    val k = f.stretched
    val upper = l.upper * k
    val lower = l.lower * k
    val most = (upper + lower) * 0.9995f
    if (d > most * 1.002f && !f.swinging && !raised(f) && s < 0f) overReached++
    if (f.swinging) d = Gait.mix(soften(d, f.length), d, counts(f))
    d = d.coerceIn(min(abs(upper - lower) + 1e-4f, most), most)
    val cosA = ((upper * upper + d * d - lower * lower) / (2f * upper * d)).coerceIn(-1f, 1f)
    val along = upper * cosA
    val out = upper * sin(acos(cosA))
    // The knee bends the way it was drawn, and turns aside rather than go into the ground.
    val dot = l.pole[0] * ux + l.pole[1] * uy + l.pole[2] * uz
    var px = l.pole[0] - dot * ux
    var py = l.pole[1] - dot * uy
    var pz = l.pole[2] - dot * uz
    var pl = sqrt(px * px + py * py + pz * pz)
    if (pl < 1e-4f) { px = -uy; py = ux; pz = 0f; pl = hypot(px, py).coerceAtLeast(1e-5f) }
    px /= pl; py /= pl; pz /= pl
    val floor = kneeFloor(l) + ground(f.x, f.z) / size
    // The way across both, to turn the knee toward.
    var qx = uy * pz - uz * py
    var qy = uz * px - ux * pz
    var qz = ux * py - uy * px
    val need = (floor - hip[1] - uy * along) / out.coerceAtLeast(1e-5f)
    // It chooses the way to turn while the knee is free, and keeps it while the ground pushes.
    if (py >= need && qy != 0f && f.knee.at < 0.02f) f.side = sign(qy)
    qx *= f.side; qy *= f.side; qz *= f.side
    // Round a leg that stands upright the knee turns without rising: there it keeps its side.
    val slant = hypot(py, qy).coerceAtLeast(1e-5f)
    fun turnedFor(high: Float) = if (py >= high) 0f else
        (atan2(qy, py).let { if (it < 0f) it + TURN else it } - acos((high / slant).coerceIn(-1f, 1f))) * smooth(slant / UPRIGHT)
    // It begins to turn before it touches the ground, so that it does not flip.
    val a = max(turnedFor(need), f.knee.to(turnedFor(need + 0.35f * slant), 8f * quick, dt))
    val kx = hip[0] + ux * along + (px * cos(a) + qx * sin(a)) * out
    val ky = hip[1] + uy * along + (py * cos(a) + qy * sin(a)) * out
    val kz = hip[2] + uz * along + (pz * cos(a) + qz * sin(a)) * out
    val ax = hip[0] + ux * d
    val ay = hip[1] + uy * d
    val az = hip[2] + uz * d
    val o = i * 9
    joints[o] = hip[0]; joints[o + 1] = hip[1]; joints[o + 2] = hip[2]
    joints[o + 3] = kx; joints[o + 4] = ky; joints[o + 5] = kz
    joints[o + 6] = ax; joints[o + 7] = ay; joints[o + 8] = az
    val bone = spec.firstLegBone + i * 3
    val hx = l.ankle[0] - l.hip[0]; val hy = l.ankle[1] - l.hip[1]; val hz = l.ankle[2] - l.hip[2]
    val restX = hy * l.pole[2] - hz * l.pole[1]
    val restY = hz * l.pole[0] - hx * l.pole[2]
    val restZ = hx * l.pole[1] - hy * l.pole[0]
    val nx = px * cos(a) + qx * sin(a)
    val ny = py * cos(a) + qy * sin(a)
    val nz = pz * cos(a) + qz * sin(a)
    val sideX = uy * nz - uz * ny
    val sideY = uz * nx - ux * nz
    val sideZ = ux * ny - uy * nx
    place(bone, l.hip, 0, joints, o, l.knee[0] - l.hip[0], l.knee[1] - l.hip[1], l.knee[2] - l.hip[2], restX, restY, restZ, kx - hip[0], ky - hip[1], kz - hip[2], sideX, sideY, sideZ, along = k)
    place(bone + 1, l.knee, 0, joints, o + 3, l.ankle[0] - l.knee[0], l.ankle[1] - l.knee[1], l.ankle[2] - l.knee[2], restX, restY, restZ, ax - kx, ay - ky, az - kz, sideX, sideY, sideZ, along = k)
    // The foot stays level and keeps the way it was set down.
    val turned = if (aloft) 0f else wrap(f.heading - heading)
    val tilt = if (aloft) 0f else f.pitch
    place(bone + 2, l.ankle, 0, joints, o + 6, 1f, 0f, 0f, 0f, 0f, 1f, cos(turned) * cos(tilt), sin(tilt), sin(turned) * cos(tilt), -sin(turned), 0f, cos(turned))
}

internal fun Walker.identity(bone: Int) {
    val o = bone * 12
    for (k in 0 until 12) bones[o + k] = 0f
    bones[o] = 1f; bones[o + 4] = 1f; bones[o + 8] = 1f
}

/** The rigid move of one bone: from its drawn origin, way and side to the posed ones. */
internal fun Walker.place(
    bone: Int, a: FloatArray, ao: Int, b: FloatArray, bo: Int,
    rx: Float, ry: Float, rz: Float, sx: Float, sy: Float, sz: Float,
    rx2: Float, ry2: Float, rz2: Float, sx2: Float, sy2: Float, sz2: Float,
    /** How much longer, deeper and wider than drawn the bone is. */
    along: Float = 1f, deep: Float = 1f, wide: Float = 1f,
) {
    axes(from, rx, ry, rz, sx, sy, sz)
    axes(to, rx2, ry2, rz2, sx2, sy2, sz2)
    val o = bone * 12
    for (i in 0 until 3) for (j in 0 until 3) bones[o + i * 3 + j] = along * to[i] * from[j] + deep * to[3 + i] * from[3 + j] + wide * to[6 + i] * from[6 + j]
    for (i in 0 until 3) bones[o + 9 + i] = b[bo + i] - (bones[o + i * 3] * a[ao] + bones[o + i * 3 + 1] * a[ao + 1] + bones[o + i * 3 + 2] * a[ao + 2])
}

internal fun Walker.axes(out: FloatArray, x1: Float, y1: Float, z1: Float, sx: Float, sy: Float, sz: Float) {
    var l = sqrt(x1 * x1 + y1 * y1 + z1 * z1).coerceAtLeast(1e-6f)
    val ex = x1 / l
    val ey = y1 / l
    val ez = z1 / l
    var d = sx * ex + sy * ey + sz * ez
    var ax = sx - d * ex
    var ay = sy - d * ey
    var az = sz - d * ez
    l = sqrt(ax * ax + ay * ay + az * az)
    if (l < 1e-4f) {
        // A bone that points along its side: any way across will do, the same for drawn and posed.
        d = ey
        ax = -d * ex; ay = 1f - d * ey; az = -d * ez
        l = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(1e-6f)
    }
    out[0] = ex; out[1] = ey; out[2] = ez
    out[6] = ax / l; out[7] = ay / l; out[8] = az / l
    out[3] = out[7] * ez - out[8] * ey
    out[4] = out[8] * ex - out[6] * ez
    out[5] = out[6] * ey - out[7] * ex
}
