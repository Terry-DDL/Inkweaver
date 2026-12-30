package dev.inkweaver.app.touch

import dev.inkweaver.app.content.smoothstep
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.paint.ActBox
import dev.inkweaver.app.paint.RoarWave
import dev.inkweaver.app.sound.SoundEvent
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Pure-Kotlin state and timing for the seven painted world effects triggered by `LifePlayer.worldFx` (IW-34).
 *
 * Enforces:
 * - Petals fall every time they are chosen.
 * - Painted, unhurried fade-in / fade-out curves (never sharp flashing pops).
 * - Instant, complete [reset] on Return, Reset, handover, or release.
 */
class LifeWorldFx {

    data class ActiveFx(
        val action: LifeAction,
        val startSec: Float,
        val durationSec: Float,
        val x: Float,
        val y: Float,
        val z: Float,
        val radius: Float,
        var progress: Float = 0f,
        var strength: Float = 0f,
        /** Started from one place (a part or an item), not from the whole subject. */
        val local: Boolean = false,
        /** Bubbles become drops that fall; mist becomes dust that stays low. */
        val falls: Boolean = false,
        internal val glowFrom: Float = 0f,
        /** A shower that the person chose: it fills the world. */
        val great: Boolean = false,
    )

    private val active = HashMap<LifeAction, ActiveFx>(7)
    fun isActive(action: LifeAction): Boolean = action in active
    fun activeOf(action: LifeAction): ActiveFx? = active[action]
    fun anyActive(): Boolean = active.isNotEmpty()

    /**
     * Starts [action] centred at ([x], [y], [z]) with subject [radius] at clock [nowSec].
     * Returns true if the effect started (false for non-FX actions).
     */
    fun trigger(
        action: LifeAction, x: Float, y: Float, z: Float, radius: Float, nowSec: Float,
        local: Boolean = false, falls: Boolean = false, great: Boolean = false,
    ): Boolean {
        val dur = durationOf(action) ?: return false
        val r = radius.coerceIn(if (local) 0.2f else 0.4f, 4.0f)
        val previous = active[action]
        // A light shower adds nothing to a great one that is still falling.
        if (previous != null && previous.great && !great && nowSec - previous.startSec < dur) return false
        val from = if (action == LifeAction.GLOW && previous != null) {
            shineStrength(nowSec - previous.startSec, previous.glowFrom)
        } else 0f
        active[action] = ActiveFx(action, nowSec, dur, x, y, z, r, strength = from, local = local, falls = falls, glowFrom = from, great = great)
        return true
    }

    /** Advances all active effects to [nowSec], removing finished ones. */
    fun advance(nowSec: Float) {
        val it = active.entries.iterator()
        while (it.hasNext()) {
            val fx = it.next().value
            val elapsed = nowSec - fx.startSec
            if (elapsed >= fx.durationSec) {
                it.remove()
                continue
            }
            if (elapsed < 0f) {
                fx.progress = 0f
                fx.strength = 0f
                continue
            }
            val p = (elapsed / fx.durationSec).coerceIn(0f, 1f)
            fx.progress = p
            fx.strength = if (fx.action == LifeAction.GLOW) shineStrength(elapsed, fx.glowFrom) else strengthAt(fx.action, p)
        }
    }

    /** Clears every active effect at once (called on Return / Reset / handover / release). */
    fun reset() {
        active.clear()
    }

    /** Extracted bright/warm vertices for the painted lantern/window glow shell (pure Kotlin). */
    class GlowSelection(
        val positions: FloatArray,
        val normals: FloatArray,
        val indices: IntArray,
        val centerX: Float,
        val centerY: Float,
        val centerZ: Float,
        val radius: Float,
        val matchedBrightFaces: Boolean,
    )

    companion object {
        const val PETAL_SECONDS = 9.5f
        internal const val GLOW_SECONDS = 2.6f
        internal const val SHINE_SECONDS = 3.6f
        /** The one peak of the swell, after its gathering. */
        internal const val SHINE_PEAK_SEC = 0.95f
        /** How much a surface at the being's feet gains in its brightest colour channel. */
        internal const val SHINE_GAIN = 1.5f

        /** Duration in seconds for each of the seven world effects, or null for non-FX actions. */
        fun durationOf(action: LifeAction): Float? = when (action) {
            LifeAction.GLOW -> SHINE_SECONDS
            LifeAction.PETALS -> PETAL_SECONDS
            LifeAction.MIST -> 4.2f
            LifeAction.SPARKS -> 1.8f
            LifeAction.BUBBLES -> 2.2f
            LifeAction.INK_RIPPLE -> 2.0f
            LifeAction.WATER_RING -> 2.8f
            else -> null
        }

        /** Optional one-shot sound paired with a world effect (kept gentle and never double-played). */
        fun soundFor(action: LifeAction): SoundEvent? = when (action) {
            LifeAction.GLOW, LifeAction.SPARKS, LifeAction.PETALS -> SoundEvent.CHIME
            LifeAction.BUBBLES, LifeAction.WATER_RING -> SoundEvent.BUBBLE
            LifeAction.MIST, LifeAction.INK_RIPPLE -> null
            else -> null
        }

        /**
         * The rows of the ink ripple's stroke from inside to outside, each a radius and how much it covers: a thin
         * stroke that is soft at both edges, so that on pale ground it never reads as a dark patch.
         */
        internal val INK_STROKE = arrayOf(floatArrayOf(0.90f, 0f), floatArrayOf(0.955f, 0.6f), floatArrayOf(1f, 0f))

        /** Painted envelope: soft brush fade-in, warm hold or breath, long unhurried wash-out. */
        fun strengthAt(action: LifeAction, progress: Float): Float {
            val p = progress.coerceIn(0f, 1f)
            return when (action) {
                LifeAction.GLOW -> shineStrength(p * SHINE_SECONDS)
                LifeAction.INK_RIPPLE, LifeAction.WATER_RING -> {
                    val rise = smoothstep(0f, 0.10f, p)
                    val fall = 1f - smoothstep(0.28f, 1f, p)
                    (rise * fall).coerceIn(0f, 1f)
                }
                LifeAction.MIST -> {
                    val rise = smoothstep(0f, 0.22f, p)
                    val fall = 1f - smoothstep(0.45f, 1f, p)
                    (rise * fall).coerceIn(0f, 1f)
                }
                LifeAction.SPARKS, LifeAction.BUBBLES -> {
                    val rise = smoothstep(0f, 0.10f, p)
                    val fall = 1f - smoothstep(0.55f, 1f, p)
                    (rise * fall).coerceIn(0f, 1f)
                }
                LifeAction.PETALS -> {
                    val rise = smoothstep(0f, 0.12f, p)
                    val fall = 1f - smoothstep(0.75f, 1f, p)
                    (rise * fall).coerceIn(0f, 1f)
                }
                else -> 0f
            }
        }

        /** A gathering of half a second, one swell, a long sinking. Light still visible from before carries on. */
        internal fun shineStrength(seconds: Float, from: Float = 0f): Float {
            val rise = 0.22f * smoothstep(0f, 0.5f, seconds) + 0.78f * smoothstep(0.45f, SHINE_PEAK_SEC, seconds)
            val fall = 1f - smoothstep(SHINE_PEAK_SEC + 0.1f, SHINE_SECONDS, seconds)
            return (from + (1f - from) * rise) * fall
        }

        /** The being's own colour as light: its brightest channel full, a little warm white so that dark paint shines too. */
        internal fun shineColour(linear: FloatArray): FloatArray {
            val top = maxOf(linear[0], linear[1], linear[2], 1e-3f)
            val warm = floatArrayOf(1f, 0.82f, 0.55f)
            return FloatArray(3) { 0.72f * linear[it] / top + 0.28f * warm[it] }
        }

        /** Share of the light that still arrives [distance] metres from the being, half of it at [reach]. */
        internal fun shineFalloff(distance: Float, reach: Float): Float = 1f / (1f + (distance / reach) * (distance / reach))

        /** Metres the light carries: a larger being lights farther. */
        internal fun shineReach(radius: Float): Float = 7f + 3f * radius.coerceIn(0.2f, 4f)

        /** What a surface's own colour is multiplied by, so that light never darkens and never paints over. */
        internal fun shineTint(colour: FloatArray, amount: Float): FloatArray =
            FloatArray(3) { 1f + SHINE_GAIN * amount.coerceIn(0f, 1f) * colour[it] }

        /** How much the land gains; less than [SHINE_GAIN], so that the being stays the brightest and nothing clips. */
        private const val LAND_GAIN = 1.0f

        /**
         * What ground and scenery are multiplied by: lighter and warm whatever the being's colour, red before green
         * before blue and none far from the others, so that green stays green and never turns neon.
         */
        internal fun landTint(colour: FloatArray, amount: Float): FloatArray {
            val green = colour[1].coerceIn(0.82f, 0.9f)
            val blue = colour[2].coerceIn(0.6f, 0.75f)
            val k = LAND_GAIN * amount.coerceIn(0f, 1f)
            return floatArrayOf(1f + k, 1f + k * green, 1f + k * blue)
        }

        /**
         * How much of its opacity a glow card of radius [wide] metres keeps: one that would cover the picture thins
         * out, and so does every one where a pale card stands out hard against the world (clouds, snow, night, water).
         */
        internal fun veil(wide: Float, hardAir: Boolean): Float =
            (VEIL_ROOM / wide.coerceAtLeast(VEIL_ROOM)) * if (hardAir) 0.5f else 1f

        /** Metres of glow that lie round a small being without hiding the world behind it. */
        private const val VEIL_ROOM = 5.2f

        /** The short breath of a lamp or a window that a rule lights (ActPlayer), not the being's shine. */
        internal fun glowStrength(seconds: Float, from: Float = 0f): Float {
            val rise = smoothstep(0f, 0.30f, seconds)
            val fall = 1f - smoothstep(0.80f, GLOW_SECONDS, seconds)
            return (from + (1f - from) * rise) * fall
        }

        internal fun glowOpacity(base: Float, pulse: Float, peak: Float): Float =
            base + (peak - base).coerceAtLeast(0f) * pulse.coerceIn(0f, 1f)

        /**
         * Scans sculpture triangles and pulls out bright or warm-lit faces (windows, lamps, lanterns, pale paint)
         * for a gentle warm glow overlay pushed slightly outward along the triangle normal.
         * Falls back to a halo-only selection centred on the sculpture when no bright faces exist.
         */
        fun selectGlowTriangles(
            positions: FloatArray,
            colors: FloatArray,
            indices: IntArray,
            inflate: Float = 0.012f,
            maxTriangles: Int = 2400,
        ): GlowSelection {
            val vc = positions.size / 3
            val cc = colors.size / 4
            if (vc == 0 || cc < vc || indices.size < 3) {
                return GlowSelection(FloatArray(0), FloatArray(0), IntArray(0), 0f, 0.9f, 0f, 0.7f, false)
            }
            var bx = 0f; var by = 0f; var bz = 0f
            var bMinX = Float.MAX_VALUE; var bMinY = Float.MAX_VALUE; var bMinZ = Float.MAX_VALUE
            var bMaxX = -Float.MAX_VALUE; var bMaxY = -Float.MAX_VALUE; var bMaxZ = -Float.MAX_VALUE
            for (i in 0 until vc) {
                val x = positions[i * 3]; val y = positions[i * 3 + 1]; val z = positions[i * 3 + 2]
                bx += x; by += y; bz += z
                if (x < bMinX) bMinX = x; if (x > bMaxX) bMaxX = x
                if (y < bMinY) bMinY = y; if (y > bMaxY) bMaxY = y
                if (z < bMinZ) bMinZ = z; if (z > bMaxZ) bMaxZ = z
            }
            bx /= vc; by /= vc; bz /= vc
            val bodyRadius = (hypot(bMaxX - bMinX, hypot(bMaxY - bMinY, bMaxZ - bMinZ)) * 0.5f).coerceIn(0.4f, 4.0f)

            val selected = ArrayList<Int>(minOf(indices.size, maxTriangles * 3))
            var sx = 0f; var sy = 0f; var sz = 0f
            var brightVerts = 0
            var tri = 0
            while (tri + 2 < indices.size && selected.size / 3 < maxTriangles) {
                val i0 = indices[tri]; val i1 = indices[tri + 1]; val i2 = indices[tri + 2]
                if (i0 < vc && i1 < vc && i2 < vc) {
                    val s0 = isGlowVertex(colors, i0)
                    val s1 = isGlowVertex(colors, i1)
                    val s2 = isGlowVertex(colors, i2)
                    if (s0 || s1 || s2) {
                        selected += i0; selected += i1; selected += i2
                        for (v in intArrayOf(i0, i1, i2)) {
                            sx += positions[v * 3]; sy += positions[v * 3 + 1]; sz += positions[v * 3 + 2]
                            brightVerts++
                        }
                    }
                }
                tri += 3
            }

            if (selected.isEmpty()) {
                return GlowSelection(FloatArray(0), FloatArray(0), IntArray(0), bx, by, bz, bodyRadius, false)
            }

            val outTris = selected.size / 3
            val outPos = FloatArray(outTris * 9)
            val outNorm = FloatArray(outTris * 9)
            val outIdx = IntArray(outTris * 3) { it }
            for (t in 0 until outTris) {
                val i0 = selected[t * 3]; val i1 = selected[t * 3 + 1]; val i2 = selected[t * 3 + 2]
                val x0 = positions[i0 * 3]; val y0 = positions[i0 * 3 + 1]; val z0 = positions[i0 * 3 + 2]
                val x1 = positions[i1 * 3]; val y1 = positions[i1 * 3 + 1]; val z1 = positions[i1 * 3 + 2]
                val x2 = positions[i2 * 3]; val y2 = positions[i2 * 3 + 1]; val z2 = positions[i2 * 3 + 2]
                val ux = x1 - x0; val uy = y1 - y0; val uz = z1 - z0
                val vx = x2 - x0; val vy = y2 - y0; val vz = z2 - z0
                var nx = uy * vz - uz * vy
                var ny = uz * vx - ux * vz
                var nz = ux * vy - uy * vx
                val nl = sqrt(nx * nx + ny * ny + nz * nz)
                if (nl > 1e-6f) { nx /= nl; ny /= nl; nz /= nl } else { nx = 0f; ny = 1f; nz = 0f }
                val base = t * 9
                outPos[base] = x0 + nx * inflate; outPos[base + 1] = y0 + ny * inflate; outPos[base + 2] = z0 + nz * inflate
                outPos[base + 3] = x1 + nx * inflate; outPos[base + 4] = y1 + ny * inflate; outPos[base + 5] = z1 + nz * inflate
                outPos[base + 6] = x2 + nx * inflate; outPos[base + 7] = y2 + ny * inflate; outPos[base + 8] = z2 + nz * inflate
                for (k in 0..2) {
                    outNorm[base + k * 3] = nx; outNorm[base + k * 3 + 1] = ny; outNorm[base + k * 3 + 2] = nz
                }
            }
            val cx = if (brightVerts > 0) sx / brightVerts else bx
            val cy = if (brightVerts > 0) sy / brightVerts else by
            val cz = if (brightVerts > 0) sz / brightVerts else bz
            return GlowSelection(outPos, outNorm, outIdx, cx, cy, cz, bodyRadius, true)
        }

        /** Linear RGBA check: bright cream/white OR warm lantern gold/amber/vermilion. */
        private fun isGlowVertex(colors: FloatArray, index: Int): Boolean {
            val r = colors[index * 4]
            val g = colors[index * 4 + 1]
            val b = colors[index * 4 + 2]
            val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
            val warm = r > 0.32f && g > 0.14f && r > b * 1.45f
            return lum >= 0.42f || warm
        }
    }
}

/** What a call or an arrival throws up, by what lies there. Colours are linear; [blades] is null where nothing grows. */
internal enum class Litter(
    /** Three shades of the small pieces, and their size against a cherry petal. */
    val pieces: Array<FloatArray>,
    val size: Float,
    val dust: FloatArray,
    val blades: FloatArray?,
    /** The outline of each of the three kinds of piece, for all that falls, flies or lies. */
    val shapes: Array<FloatArray> = Array(3) { PetalShape.PETAL },
) {
    MEADOW(arrayOf(floatArrayOf(0.95f, 0.78f, 0.82f), floatArrayOf(0.90f, 0.48f, 0.60f), floatArrayOf(0.76f, 0.28f, 0.42f)), 1f, floatArrayOf(0.66f, 0.55f, 0.34f), floatArrayOf(0.13f, 0.30f, 0.06f)),
    SAND(arrayOf(floatArrayOf(0.78f, 0.62f, 0.36f), floatArrayOf(0.60f, 0.44f, 0.23f), floatArrayOf(0.40f, 0.28f, 0.15f)), 0.4f, floatArrayOf(0.72f, 0.58f, 0.34f), floatArrayOf(0.42f, 0.31f, 0.11f), Array(3) { PetalShape.GRAIN }),
    SNOW(arrayOf(floatArrayOf(0.96f, 0.98f, 1f), floatArrayOf(0.82f, 0.88f, 0.95f), floatArrayOf(0.68f, 0.77f, 0.90f)), 0.5f, floatArrayOf(0.88f, 0.92f, 0.97f), null, Array(3) { PetalShape.FLAKE }),
    /** Under the sea: bubbles, grains of sand and bits of weed. */
    SEA(arrayOf(floatArrayOf(0.80f, 0.93f, 0.92f), floatArrayOf(0.68f, 0.55f, 0.33f), floatArrayOf(0.44f, 0.34f, 0.19f)), 0.45f, floatArrayOf(0.56f, 0.50f, 0.34f), floatArrayOf(0.09f, 0.19f, 0.07f), arrayOf(PetalShape.ROUND, PetalShape.GRAIN, PetalShape.WEED)),
    /** On the water: drops and spray. */
    WATER(arrayOf(floatArrayOf(0.90f, 0.97f, 0.97f), floatArrayOf(0.66f, 0.85f, 0.88f), floatArrayOf(0.40f, 0.66f, 0.72f)), 0.4f, floatArrayOf(0.82f, 0.91f, 0.92f), null, Array(3) { PetalShape.DROP }),
    /** In the air: wisps of cloud. */
    CLOUD(arrayOf(floatArrayOf(0.95f, 0.95f, 0.96f), floatArrayOf(0.86f, 0.88f, 0.92f), floatArrayOf(0.76f, 0.80f, 0.88f)), 0.5f, floatArrayOf(0.90f, 0.91f, 0.93f), null, Array(3) { PetalShape.WISP });

    companion object {
        fun of(ground: Ground, underWater: Boolean): Litter = when {
            underWater -> SEA
            ground == Ground.SAND -> SAND
            ground == Ground.SNOW -> SNOW
            ground == Ground.WATER -> WATER
            ground == Ground.CLOUD -> CLOUD
            else -> MEADOW
        }
    }
}

/** The petals that have landed: they lie where the first shower of this visit let them fall, until [clear]. */
internal class SettledPetals {
    var x = 0f
        private set
    var z = 0f
        private set
    var share = 0f
        private set

    /** A shower whose middle is [atX], [atZ] has run to [progress]; more lie as the first ones arrive. */
    fun fall(atX: Float, atZ: Float, progress: Float) {
        if (share <= 0f) { x = atX; z = atZ }
        share = maxOf(share, smoothstep(0.2f, 0.75f, progress))
    }

    fun clear() { share = 0f }
}

/**
 * The outline of one small piece that falls: a middle and ten points round it, so that every shape shares one mesh
 * layout. [PETAL] is a cherry petal: rounded, a notch at its tip, curved like a shallow bowl.
 */
internal object PetalShape {
    /** Along and across the petal, in halves of its length, and how far it lifts; the first is its middle. */
    val PETAL = floatArrayOf(
        0f, 0f, 0f,
        -1f, 0f, 0.10f, -0.55f, 0.48f, 0.14f, 0.10f, 0.80f, 0.24f, 0.70f, 0.70f, 0.32f, 1f, 0.34f, 0.36f,
        0.70f, 0f, 0.20f,
        1f, -0.34f, 0.36f, 0.70f, -0.70f, 0.32f, 0.10f, -0.80f, 0.24f, -0.55f, -0.48f, 0.14f,
    )
    const val VERTICES = 11
    const val TRIANGLES = 10

    /** A bubble. */
    val ROUND = around(0.7f, 0.7f) { 1f }
    /** A grain of sand: small and with corners. */
    val GRAIN = around(0.75f, 0.6f) { if (it % 3 == 0) 1f else if (it % 3 == 1) 0.6f else 0.8f }
    /** A flake of snow: soft and a little ragged all round, never a pointed star. */
    val FLAKE = around(0.75f, 0.75f) { if (it % 2 == 0) 1f else 0.82f }
    /** A drop: round below, drawn to a point above. */
    val DROP = around(0.8f, 0.5f) { if (it == 5) 1.5f else 1f }
    /** A bit of weed: long and narrow. */
    val WEED = around(1.3f, 0.22f) { if (it % 2 == 0) 1f else 0.7f }
    /** A wisp of cloud: long and soft. */
    val WISP = around(1.2f, 0.45f) { if (it % 2 == 0) 1f else 0.85f }

    /** Ten flat points in the order of the petal's, from its near end; [reach] is how far point k goes. */
    private fun around(long: Float, wide: Float, reach: (Int) -> Float): FloatArray {
        val out = FloatArray(VERTICES * 3)
        for (k in 0 until TRIANGLES) {
            val a = PI.toFloat() - k * 2f * PI.toFloat() / TRIANGLES
            out[(k + 1) * 3] = cos(a) * long * reach(k)
            out[(k + 1) * 3 + 1] = sin(a) * wide * reach(k)
        }
        return out
    }

    fun indices(count: Int): IntArray {
        val idx = IntArray(count * TRIANGLES * 3)
        for (n in 0 until count) for (t in 0 until TRIANGLES) {
            val at = (n * TRIANGLES + t) * 3
            idx[at] = n * VERTICES
            idx[at + 1] = n * VERTICES + 1 + (t + 1) % TRIANGLES
            idx[at + 2] = n * VERTICES + 1 + t
        }
        return idx
    }

    /** Writes petal [n] into [out]: [half] its half length, turned by [yaw] about the upright and [roll] about its own length. */
    fun put(out: FloatArray, n: Int, x: Float, y: Float, z: Float, half: Float, yaw: Float, roll: Float,
        outline: FloatArray = PETAL,
    ) {
        val cy = cos(yaw); val sy = sin(yaw)
        val cr = cos(roll); val sr = sin(roll)
        for (k in 0 until VERTICES) {
            val along = outline[k * 3] * half
            val across = outline[k * 3 + 1] * half
            val lift = outline[k * 3 + 2] * half
            val side = across * cr - lift * sr
            val up = across * sr + lift * cr
            val at = (n * VERTICES + k) * 3
            out[at] = x + along * cy - side * sy
            out[at + 1] = y + up
            out[at + 2] = z + along * sy + side * cy
        }
    }
}

/** Petals all round a place, each falling and turning by itself; the same [seed] gives the same shower. */
internal class PetalShower(val count: Int, private val seed: Int, private val litter: Litter = Litter.MEADOW) {
    private val random = kotlin.random.Random(seed)
    /** For each: x, z, share of the height at the start, fall speed, half length, yaw, yaw speed, roll speed. */
    private val own = FloatArray(count * OWN)
    val positions = FloatArray(count * PetalShape.VERTICES * 3)

    init {
        for (n in 0 until count) {
            // Even in distance, so that they are dense close by and thin far off.
            val distance = NEAR + (FAR - NEAR) * random.nextFloat()
            val round = random.nextFloat() * 2f * PI.toFloat()
            val at = n * OWN
            own[at] = cos(round) * distance
            own[at + 1] = sin(round) * distance
            own[at + 2] = random.nextFloat()
            own[at + 3] = 0.3f + 0.3f * random.nextFloat()
            own[at + 4] = 0.036f + 0.019f * random.nextFloat()
            own[at + 5] = random.nextFloat() * 2f * PI.toFloat()
            own[at + 6] = (random.nextFloat() - 0.5f) * 2f
            own[at + 7] = 1.2f + 2.6f * random.nextFloat()
        }
    }

    /**
     * Where every petal is [seconds] after the start, around [x], [z]; [left] 1 to 0 lets them vanish. Only the first
     * [shown] are seen, spread over the same room, and only those are written.
     */
    fun at(seconds: Float, x: Float, z: Float, left: Float = 1f, shown: Int = count) {
        for (n in 0 until shown) {
            val at = n * OWN
            val phase = own[at + 2]
            val down = (phase * HEIGHT + seconds * own[at + 3]) % HEIGHT
            val y = HEIGHT - down
            val there = smoothstep(0f, 0.9f, seconds - phase * 0.6f) *
                smoothstep(0f, 0.25f, down) * smoothstep(0f, 0.12f, y) * left
            val sway = 0.18f * sin(seconds * 1.6f + phase * 40f)
            PetalShape.put(
                positions, n, x + own[at] + sway, y, z + own[at + 1] + sway * 0.6f, own[at + 4] * there * litter.size,
                own[at + 5] + seconds * own[at + 6], seconds * own[at + 7] + own[at + 5], litter.shapes[(n + seed).mod(3)],
            )
        }
    }

    companion object {
        private const val OWN = 8
        const val NEAR = 0.7f
        const val FAR = 14f
        const val HEIGHT = 3.6f
    }
}

/**
 * What a roar tears up and carries: thin ragged shreds that leave the mouth, fan out before it and sink, stretched along
 * their way. Each has a soft rim of its own, so that together they never make a box or a ring. The same [seed] gives the
 * same gust. [blade] makes them narrow, as torn grass is.
 */
internal class GustShreds(val count: Int, seed: Int, private val blade: Boolean) {
    private val random = kotlin.random.Random(seed)
    private val own = FloatArray(count * OWN) { random.nextFloat() }
    val positions = FloatArray(count * VERTICES * 3)

    /** Writes where every shred is at [nowSec] as seen from the eye. */
    fun at(wave: RoarWave, nowSec: Float, eyeX: Float, eyeY: Float, eyeZ: Float) {
        positions.fill(0f)
        if (!wave.active(nowSec)) return
        val front = wave.carried(nowSec)
        val age = wave.front(nowSec) / RoarWave.SPEED
        val left = 1f - smoothstep(RoarWave.SECONDS * 0.55f, RoarWave.SECONDS, age)
        for (n in 0 until count) {
            val o = n * OWN
            val u = own[o] * 2f - 1f
            // Most of them go nearly straight ahead, a few far to the sides.
            val turn = u * sqrt(abs(u)) * HALF
            val c = cos(turn); val s = sin(turn)
            val wayX = wave.dirX * c + wave.dirZ * s
            val wayZ = wave.dirZ * c - wave.dirX * s
            val late = own[o + 1]
            val distance = (front + wave.mouth * 0.4f) * wave.torn(turn) * (1f - 0.65f * late * late)
            val near = 1f / (1f + (distance / NEAR) * (distance / NEAR))
            val long = minOf((0.35f + distance * 0.11f) * (0.6f + 0.8f * own[o + 2]), distance * 0.7f + 0.05f)
            val size = wave.strength * left * (0.35f + 0.65f * near)
            // Torn grass keeps the size of grass; dust comes apart and grows on its way.
            val half = (if (blade) minOf(long, 0.04f + 0.07f * own[o + 2]) else long * 0.6f) * (0.5f + 0.5f * size)
            val wide = if (blade) half * 0.13f else long * (0.3f + 0.2f * own[o + 3]) * size
            if (half < 1e-3f || size < 0.02f) continue
            val low = if (blade) 0.1f + 1.1f * own[o + 4] * near else 0.08f + 0.75f * own[o + 4] * own[o + 4]
            val x = wave.x + wayX * distance
            val z = wave.z + wayZ * distance
            val sink = smoothstep(0f, 1.5f + wave.mouth * 2.5f, distance)
            val y = wave.y + (low - wave.y) * sink + 0.12f * sin(age * 9f + own[o + 5] * 6f)
            // Along its way, tipped a little; across it as the eye sees it, so that it is never edge on.
            val tip = if (blade) (own[o + 6] - 0.5f) * 2.4f * (0.4f + age) else (own[o + 6] - 0.5f) * 0.3f
            val al = sqrt(1f + tip * tip)
            val ax = wayX / al; val ay = tip / al; val az = wayZ / al
            val vx = eyeX - x; val vy = eyeY - y; val vz = eyeZ - z
            var wx = ay * vz - az * vy
            var wy = az * vx - ax * vz
            var wz = ax * vy - ay * vx
            val wl = sqrt(wx * wx + wy * wy + wz * wz)
            if (wl > 1e-5f) { wx /= wl; wy /= wl; wz /= wl } else { wx = 0f; wy = 1f; wz = 0f }
            for (k in 0 until VERTICES) {
                var along = 0f
                var across = 0f
                if (k > 0) {
                    val round = (k - 1) * 2f * PI.toFloat() / (VERTICES - 1)
                    val ragged = 0.45f + 0.8f * own[o + 7 + k - 1]
                    along = cos(round) * half * ragged
                    across = sin(round) * wide * ragged
                }
                val at = (n * VERTICES + k) * 3
                positions[at] = x + ax * along + wx * across
                positions[at + 1] = y + ay * along + wy * across
                positions[at + 2] = z + az * along + wz * across
            }
        }
    }

    companion object {
        const val VERTICES = 9
        const val TRIANGLES = 8
        private const val OWN = 15
        /** Radians from straight ahead to the farthest shred. */
        const val HALF = 1.5f
        private const val NEAR = 7f

        fun indices(count: Int): IntArray {
            val idx = IntArray(count * TRIANGLES * 3)
            for (n in 0 until count) for (t in 0 until TRIANGLES) {
                val at = (n * TRIANGLES + t) * 3
                idx[at] = n * VERTICES
                idx[at + 1] = n * VERTICES + 1 + t
                idx[at + 2] = n * VERTICES + 1 + (t + 1) % TRIANGLES
            }
            return idx
        }
    }
}

internal class GlowFront {
    var x = 0f
    var z = 0f
    var yawDeg = 0f
}

/** Keep the quad outside the footprint, with room in front of a viewer facing the glow. */
internal fun ActBox.placeGlowFront(eyeX: Float, eyeZ: Float, out: GlowFront, x: Float = cx, z: Float = cz) {
    // A rule or a rounded mesh centroid can put its anchor beyond the footprint.
    val anchorX = x.coerceIn(minX, maxX)
    val anchorZ = z.coerceIn(minZ, maxZ)
    val dx = eyeX - anchorX
    val dz = eyeZ - anchorZ
    val distance = hypot(dx, dz)
    val viewX = if (distance > 0f) dx / distance else 0f
    val viewZ = if (distance > 0f) dz / distance else 1f
    val halfX = size(0) * 0.5f
    val halfZ = size(2) * 0.5f
    val centreX = cx - anchorX
    val centreZ = cz - anchorZ
    val farSurface = halfX * abs(viewX) + halfZ * abs(viewZ) + centreX * viewX + centreZ * viewZ
    val clearance = (radius * 0.02f).coerceIn(0.002f, 0.03f)
    // Reserve 6 cm along the sightline for near clipping and small head movements.
    val nearRoom = 0.06f
    val farRoom = distance - farSurface - clearance
    var nx = viewX
    var nz = viewZ
    var push = farSurface + clearance
    if (farRoom < 2f * nearRoom) {
        // The normal at the nearest point of the box gives a plane that still fits beside a wide face.
        val closestX = eyeX.coerceIn(minX, maxX)
        val closestZ = eyeZ.coerceIn(minZ, maxZ)
        val sideX = eyeX - closestX
        val sideZ = eyeZ - closestZ
        val sideDistance = hypot(sideX, sideZ)
        if (sideDistance > 0f) {
            val blend = smoothstep(nearRoom, 2f * nearRoom, farRoom)
            nx = sideX / sideDistance * (1f - blend) + viewX * blend
            nz = sideZ / sideDistance * (1f - blend) + viewZ * blend
            val length = hypot(nx, nz)
            val alignment = if (length > 1e-6f) (nx * viewX + nz * viewZ) / length else 0f
            if (alignment <= 1e-4f) {
                // A grazing sightline is ill-conditioned. Use the closest point on the surface.
                out.x = closestX
                out.z = closestZ
                out.yawDeg = atan2(sideX, sideZ) * 180f / PI.toFloat()
                return
            }
            nx /= length
            nz /= length
            val support = halfX * abs(nx) + halfZ * abs(nz) + centreX * nx + centreZ * nz
            val surface = support / alignment
            // Stay on the same sightline. Use the support plane itself once the gap runs out.
            push = (distance - nearRoom).coerceIn(surface, surface + clearance / alignment)
        } else {
            // At contact and inside the footprint, pin the glow to the nearest face.
            val faceX = if (eyeX <= cx) minX else maxX
            val faceZ = if (eyeZ <= cz) minZ else maxZ
            val useX = abs(faceX - eyeX) < abs(faceZ - eyeZ)
            out.x = if (useX) faceX else eyeX
            out.z = if (useX) eyeZ else faceZ
            out.yawDeg = if (useX) {
                if (eyeX <= cx) -90f else 90f
            } else {
                if (eyeZ <= cz) 180f else 0f
            }
            return
        }
    }
    out.x = anchorX + viewX * push
    out.z = anchorZ + viewZ * push
    out.yawDeg = atan2(nx, nz) * 180f / PI.toFloat()
}
