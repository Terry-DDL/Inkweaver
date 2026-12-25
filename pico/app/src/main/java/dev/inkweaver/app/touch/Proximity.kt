package dev.inkweaver.app.touch

import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max

/** Distance zones with hysteresis around any thing (IW-47). No kinds, pure geometry. */
enum class ProximityZone { FAR, NOTICED, NEAR, REACH }

/**
 * Current proximity of the person (head, and optional hands) to one thing at ([x], [y], [z]) with body radius [radius].
 * All fields update smoothly without allocations so scenery and rules can react continuously every frame.
 */
class ProximityState(
    var x: Float = 0f,
    var y: Float = 0f,
    var z: Float = 0f,
    var radius: Float = 0f,
) {
    /** Metres from the nearest probe (head or hand) to the thing's surface (`>= 0`). */
    var distance = Float.MAX_VALUE; private set

    /** Smoothed approach speed in m/s (positive when moving closer, negative when leaving). */
    var approachSpeed = 0f; private set

    /** Unit horizontal vector from the thing toward the person (used to bend away from the person). */
    var sideX = 0f; private set
    var sideZ = 1f; private set

    /** Continuous closeness in `0..1` (`0` at/beyond `noticedEdge`, `1` at/inside `reachEdge`), smoothstepped. */
    var weight = 0f; private set

    /** Seconds spent continuously in the current [zone]. */
    var dwell = 0f; private set

    var zone = ProximityZone.FAR; private set
    var prevZone = ProximityZone.FAR; private set

    /** True when the person just entered [ProximityZone.NEAR] or [ProximityZone.REACH] from further away. */
    val enteredNear: Boolean get() = prevZone.ordinal < ProximityZone.NEAR.ordinal && zone.ordinal >= ProximityZone.NEAR.ordinal

    /** True when the person just left [ProximityZone.NEAR]/[ProximityZone.REACH] back to [ProximityZone.NOTICED]/[ProximityZone.FAR]. */
    val leftNear: Boolean get() = prevZone.ordinal >= ProximityZone.NEAR.ordinal && zone.ordinal < ProximityZone.NEAR.ordinal

    /** True when the person just stepped inside [ProximityZone.REACH]. */
    val enteredReach: Boolean get() = prevZone != ProximityZone.REACH && zone == ProximityZone.REACH

    /** True while approaching fast inside [ProximityZone.NEAR] or [ProximityZone.REACH]. */
    val rushing: Boolean get() = zone.ordinal >= ProximityZone.NEAR.ordinal && approachSpeed >= Proximity.RUSH_SPEED

    private var hasPrev = false

    /**
     * Updates this reading from [head] and optional [hands] (each `[x, y, z]` in world-local metres).
     * Zone edges scale gently with [radius] so a tiny plant and a large building feel natural.
     */
    fun update(dtRaw: Float, head: FloatArray?, hands: List<FloatArray> = emptyList()) {
        val dt = if (dtRaw.isFinite()) dtRaw.coerceIn(0f, 0.1f) else 0f
        prevZone = zone
        if (head == null && hands.isEmpty()) {
            distance = Float.MAX_VALUE
            approachSpeed = if (dt > 0f) approachSpeed * exp(-SPEED_DAMP * dt) else 0f
            weight = 0f
            zone = ProximityZone.FAR
            dwell = if (zone == prevZone) dwell + dt else 0f
            hasPrev = false
            return
        }
        var bestDist = Float.MAX_VALUE
        var bx = x; var bz = z + 1f
        fun consider(px: Float, py: Float, pz: Float) {
            val dx = px - x
            val dy = py - y
            val dz = pz - z
            val center = hypot(hypot(dx, dz), dy)
            val surf = max(0f, center - radius)
            if (surf < bestDist) {
                bestDist = surf
                bx = dx; bz = dz
            }
        }
        // The person is an upright body from ground (0) to head height, not just a point at eye level (IW-51).
        if (head != null) consider(head[0], y.coerceIn(0f, head[1].coerceAtLeast(0f)), head[2])
        for (h in hands) consider(h[0], h[1], h[2])

        val flat = hypot(bx, bz)
        if (flat > 1e-4f) {
            sideX = bx / flat
            sideZ = bz / flat
        }
        if (hasPrev && dt > 1e-4f) {
            val inst = ((distance - bestDist) / dt).coerceIn(-8f, 8f)
            val alpha = 1f - exp(-SPEED_DAMP * dt)
            approachSpeed += (inst - approachSpeed) * alpha
        } else {
            approachSpeed = 0f
        }
        distance = bestDist
        hasPrev = true

        val reach = Proximity.reachEdge(radius)
        val near = Proximity.nearEdge(radius)
        val noticed = Proximity.noticedEdge(radius)
        val h = Proximity.HYSTERESIS

        zone = when (zone) {
            ProximityZone.REACH -> when {
                bestDist <= reach + h -> ProximityZone.REACH
                bestDist <= near + h -> ProximityZone.NEAR
                bestDist <= noticed + h -> ProximityZone.NOTICED
                else -> ProximityZone.FAR
            }
            ProximityZone.NEAR -> when {
                bestDist <= reach -> ProximityZone.REACH
                bestDist <= near + h -> ProximityZone.NEAR
                bestDist <= noticed + h -> ProximityZone.NOTICED
                else -> ProximityZone.FAR
            }
            ProximityZone.NOTICED -> when {
                bestDist <= reach -> ProximityZone.REACH
                bestDist <= near -> ProximityZone.NEAR
                bestDist <= noticed + h -> ProximityZone.NOTICED
                else -> ProximityZone.FAR
            }
            ProximityZone.FAR -> when {
                bestDist <= reach -> ProximityZone.REACH
                bestDist <= near -> ProximityZone.NEAR
                bestDist <= noticed -> ProximityZone.NOTICED
                else -> ProximityZone.FAR
            }
        }
        dwell = if (zone == prevZone) dwell + dt else 0f
        val raw = if (noticed <= reach) 1f else ((noticed - bestDist) / (noticed - reach)).coerceIn(0f, 1f)
        weight = raw * raw * (3f - 2f * raw)
    }

    fun reset() {
        distance = Float.MAX_VALUE
        approachSpeed = 0f
        weight = 0f
        dwell = 0f
        zone = ProximityZone.FAR
        prevZone = ProximityZone.FAR
        hasPrev = false
    }

    private companion object {
        const val SPEED_DAMP = 6f
    }
}

/** Shared geometry-only zone thresholds (metres from surface). */
object Proximity {
    /** Extra distance required before stepping back out of a zone (prevents chatter on edges). */
    const val HYSTERESIS = 0.25f

    /** Approach speed (m/s) that counts as rushing past a thing. */
    const val RUSH_SPEED = 1.4f

    /** Soft wake cap: maximum scenery items/plants actively reacting at one time. */
    const val MAX_ACTIVE = 24

    fun reachEdge(radius: Float): Float = (0.75f + radius * 0.15f).coerceIn(0.7f, 1.25f)
    fun nearEdge(radius: Float): Float = (2.2f + radius * 0.35f).coerceIn(2.0f, 3.6f)
    fun noticedEdge(radius: Float): Float = (4.2f + radius * 0.55f).coerceIn(3.8f, 6.0f)

    /** Smoothly updates a damped spring offset/velocity toward [target] (for slender wake and recovery). */
    fun stepSpring(value: Float, vel: Float, target: Float, stiffness: Float, damping: Float, dt: Float): Pair<Float, Float> {
        val acc = (target - value) * stiffness - vel * damping
        val nv = vel + acc * dt
        val nx = value + nv * dt
        return if (kotlin.math.abs(nx - target) < 1e-4f && kotlin.math.abs(nv) < 1e-3f) target to 0f else nx to nv
    }

    /**
     * Picks up to [limit] nearest keys from [candidates] (list of `(distSq, key)`), keeping existing [active] keys
     * unless a candidate is clearly nearer (by at least [EVICT_GAP] m). Returns keys to evict (for smooth release)
     * and keys to add (IW-51).
     */
    fun <K> reconcileNearest(
        active: Map<K, Float>,
        candidates: List<Pair<Float, K>>,
        limit: Int = MAX_ACTIVE,
    ): Pair<List<K>, List<K>> {
        val sorted = candidates.sortedBy { it.first }
        val kept = HashMap<K, Float>(active)
        val evict = ArrayList<K>()
        val add = ArrayList<K>()
        for ((d2, key) in sorted) {
            if (key in kept) continue
            if (kept.size < limit) {
                kept[key] = d2
                add += key
            } else {
                val far = kept.maxByOrNull { it.value } ?: break
                val farD = kotlin.math.sqrt(far.value.coerceAtLeast(0f))
                val candD = kotlin.math.sqrt(d2.coerceAtLeast(0f))
                if (candD + EVICT_GAP < farD) {
                    kept.remove(far.key)
                    evict += far.key
                    kept[key] = d2
                    add += key
                } else {
                    break
                }
            }
        }
        return evict to add
    }

    private const val EVICT_GAP = 0.25f
}

/**
 * Continuous proximity response for one scenery thing (IW-47). Pure geometry and capabilities, no kind names:
 * - [slender]: bends away from the person and swings back on a damped spring behind them.
 * - [lightCapable]: grows bright smoothly with distance and fades as the person leaves.
 * - [shedCapable]: fires once when brushed ([ProximityZone.REACH]) or rushed past, re-arming when clear.
 * - [heavy]: answers only within arm's reach, fading continuously to 0 at the edge of [ProximityZone.REACH].
 */
class SceneryWake(
    val x: Float,
    val y: Float,
    val z: Float,
    val radius: Float,
    val slender: Boolean,
    val heavy: Boolean,
    val lightCapable: Boolean,
    val shedCapable: Boolean,
    val maxBendDeg: Float = 22f,
) {
    val prox = ProximityState(x, y, z, radius)

    /** Spring-driven lean angles in degrees around X and Z axes (away from person). */
    var bendX = 0f; private set
    var bendZ = 0f; private set
    private var velX = 0f
    private var velZ = 0f

    /** Continuous light intensity in `0..1`. */
    var light = 0f; private set

    /** Continuous gentle swell/stir in `0..0.08` for non-slender compact things. */
    var swell = 0f; private set

    private var shedArmed = true

    /** True while any visible continuous effect differs from rest. */
    val visible: Boolean
        get() = kotlin.math.abs(bendX) > 0.05f || kotlin.math.abs(bendZ) > 0.05f ||
            light > 0.005f || swell > 0.002f

    /**
     * Advances this response by [dtRaw] seconds. Returns `true` on the frame a shedding thing should release particles
     * (brushed inside arm's reach or rushed past).
     */
    fun advance(dtRaw: Float, head: FloatArray?, hands: List<FloatArray> = emptyList()): Boolean {
        val dt = if (dtRaw.isFinite()) dtRaw.coerceIn(0f, 0.05f) else 0f
        prox.update(dt, head, hands)
        val rushBoost = (prox.approachSpeed / Proximity.RUSH_SPEED).coerceIn(0f, 1f) * 0.45f
        val reachEdge = Proximity.reachEdge(radius)
        val nearEdge = Proximity.nearEdge(radius)

        // Heavy things ignore anything beyond arm's reach, fading linearly to 0 right at reachEdge (no jump).
        val reachContinuous = if (prox.distance >= reachEdge) 0f else ((reachEdge - prox.distance) / reachEdge).coerceIn(0f, 1f)
        val nearContinuous = if (prox.distance >= nearEdge) 0f else ((nearEdge - prox.distance) / (nearEdge - reachEdge).coerceAtLeast(0.2f)).coerceIn(0f, 1f)

        val effectiveWeight = when {
            heavy -> reachContinuous
            else -> prox.weight
        }

        // Slender: bend away from the person's side (sideX, sideZ) -> push opposite.
        val targetBX: Float
        val targetBZ: Float
        if (slender && effectiveWeight > 0f) {
            val mag = (maxBendDeg * effectiveWeight * (1f + rushBoost)).coerceAtMost(38f)
            // Lean around X tilts along Z (+angle tilts +Y toward +Z), around Z tilts along X (-angle tilts +Y toward +X).
            targetBZ = prox.sideX * mag
            targetBX = -prox.sideZ * mag
        } else {
            targetBX = 0f
            targetBZ = 0f
        }
        val (nbx, nvx) = Proximity.stepSpring(bendX, velX, targetBX, STIFFNESS, DAMPING, dt)
        val (nbz, nvz) = Proximity.stepSpring(bendZ, velZ, targetBZ, STIFFNESS, DAMPING, dt)
        bendX = nbx; velX = nvx
        bendZ = nbz; velZ = nvz

        val targetLight = if (lightCapable) effectiveWeight else 0f
        val lightAlpha = if (dt <= 0f) 0f else 1f - kotlin.math.exp(-LIGHT_RATE * dt)
        light += (targetLight - light) * lightAlpha
        if (light < 0.002f && targetLight == 0f) light = 0f

        val targetSwell = when {
            slender -> 0f
            heavy -> reachContinuous * 0.045f
            else -> nearContinuous * 0.06f
        }
        val swellAlpha = if (dt <= 0f) 0f else 1f - kotlin.math.exp(-SWELL_RATE * dt)
        swell += (targetSwell - swell) * swellAlpha
        if (swell < 0.001f && targetSwell == 0f) swell = 0f

        var shed = false
        if (shedCapable) {
            if (prox.zone == ProximityZone.FAR || prox.zone == ProximityZone.NOTICED) {
                shedArmed = true
            } else if (shedArmed && (prox.enteredReach || prox.rushing)) {
                shedArmed = false
                shed = true
            }
        }
        return shed
    }

    fun reset() {
        prox.reset()
        bendX = 0f; bendZ = 0f; velX = 0f; velZ = 0f
        light = 0f; swell = 0f; shedArmed = true
    }

    private companion object {
        const val STIFFNESS = 34f
        const val DAMPING = 7.2f
        const val LIGHT_RATE = 4.5f
        const val SWELL_RATE = 5.5f
    }
}
