package dev.inkweaver.app.form

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * The joints of a leg that stands, from hip to toe (IW-110). The sculpted skin and the bones both take them from here.
 * A level trunk bends its legs' joint back, an upright one bends the knee forward; wings do not decide.
 */
internal class StandingLeg private constructor(
    val kind: Kind,
    val fwdX: Float,
    val fwdZ: Float,
    val height: Float,
    val slender: Float,
    val anat: Float,
    val hasExplicitFoot: Boolean,
) {
    /** MANY is a leg of a crawler or a shell, OTHER is no standing leg. */
    enum class Kind { FRONT, HIND, UPRIGHT, LEVEL, MANY, OTHER }

    /** The joints x, y, z, radius each; null where the drawn nodes stay as they are. */
    var chain: FloatArray? = null
        private set
    /** Radius of the hock of a hind leg. */
    var hockR = 0f
        private set
    /** Which way the leg's joint stands out: +1 forward, -1 back, 0 as drawn. */
    val bend: Float get() = when (kind) {
        Kind.UPRIGHT -> 1f
        Kind.FRONT, Kind.HIND, Kind.LEVEL -> -1f
        Kind.MANY, Kind.OTHER -> 0f
    }

    companion object {
        /** How far the knee of one of many legs stands out, in leg heights: an angle of some 40 degrees at the joint. */
        private const val OUT = 0.16f

        /** An upright trunk has its legs in one row under a body that rises; every other trunk is level. */
        fun uprightTrunk(ctx: OrganicContext) = !ctx.hasFrontAndHindRows && ctx.isUpright

        fun of(p: Limb, raw: FloatArray, ctx: OrganicContext, minRadius: Float): StandingLeg {
            val rawCount = raw.size / 4
            val last = (rawCount - 1) * 4
            val firstX = raw[0]; val firstY = raw[1]; val firstZ = raw[2]; val hipR = raw[3]
            val lastX0 = raw[last]; val lastY0 = raw[last + 1]; val lastZ0 = raw[last + 2]
            val tipR = raw[last + 3]
            val standing = ctx.isStandingLeg(p)
            val many = standing && (ctx.effectiveLegCount >= 6 || (ctx.material == SubjectMaterial.SHELL && tipR < 0.11f))

            // Forward direction along the body (kept in the mirror plane z=0 for mirrored limbs so L/R never splay).
            val legFwdX: Float; val legFwdZ: Float
            if (p.mirror) {
                legFwdX = if (abs(ctx.bodyFwdX) > 0.15f) (if (ctx.bodyFwdX >= 0f) 1f else -1f) else (if (ctx.frontX >= 0f) 1f else -1f)
                legFwdZ = 0f
            } else {
                val fl = sqrt(ctx.bodyFwdX * ctx.bodyFwdX + ctx.bodyFwdZ * ctx.bodyFwdZ).coerceAtLeast(1e-5f)
                legFwdX = ctx.bodyFwdX / fl; legFwdZ = ctx.bodyFwdZ / fl
            }

            val hasExplicitFoot = standing && ctx.hasExplicitToesNear(p, lastX0, lastY0, lastZ0, tipR)
            val legH = (firstY - lastY0).coerceAtLeast(0.25f)
            // Continuous slenderness factor purely from thickness-to-length ratio (0 = heavy pillar, 1 = slender/supple).
            val thickRatio = (tipR * 0.65f + hipR * 0.35f) / legH
            val slender = 1f - smoothStep(0.115f, 0.185f, thickRatio)
            val firmMat = if (ctx.material == SubjectMaterial.STONE || ctx.material == SubjectMaterial.WOOD || ctx.material == SubjectMaterial.METAL) 0.55f else 1.0f
            val anat = slender * firmMat

            val hipAlong = (firstX - ctx.coreX) * ctx.bodyFwdX + ((if (p.mirror) 0f else firstZ) - ctx.coreZ) * ctx.bodyFwdZ
            val kind = when {
                !standing -> Kind.OTHER
                many -> Kind.MANY
                uprightTrunk(ctx) -> Kind.UPRIGHT
                !ctx.hasFrontAndHindRows -> Kind.LEVEL
                hipAlong >= ctx.legMidAlong -> Kind.FRONT
                else -> Kind.HIND
            }
            val leg = StandingLeg(kind, legFwdX, legFwdZ, legH, slender, anat, hasExplicitFoot)
            if (kind == Kind.OTHER || ctx.hasSeparateUpperLegAbove(p, firstX, firstY, firstZ, hipR)) return leg
            if (kind == Kind.MANY) {
                val side = if (p.mirror) firstZ else (firstX - ctx.coreX) * -legFwdZ + (firstZ - ctx.coreZ) * legFwdX
                val fore = ((hipAlong - ctx.legMidAlong) / legH).coerceIn(-1f, 1f)
                leg.arch(raw, minRadius, if (side < 0f) -1f else 1f, p.mirror, fore)
            } else leg.shape(raw, minRadius)
            return leg
        }

        private fun smoothStep(e0: Float, e1: Float, x: Float): Float {
            val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }
    }

    /**
     * One of many legs: thick at the hip, thinner to the foot, the knee out beyond the straight line from hip to
     * foot, hip and foot where they were drawn. The front legs' knees lean forward, the hind ones' back. A leg drawn
     * bent further than that keeps its drawn line.
     */
    private fun arch(raw: FloatArray, minRadius: Float, side: Float, mirror: Boolean, fore: Float) {
        val n = raw.size / 4
        val end = (n - 1) * 4
        val tipR = raw[end + 3]
        val hipR = max(raw[3], tipR * 1.35f)
        fun straight(a: Int, t: Float) = raw[a] + (raw[end + a] - raw[a]) * t
        var drawn = 0f
        for (i in 1 until n - 1) {
            val t = ((raw[1] - raw[i * 4 + 1]) / height).coerceIn(0f, 1f)
            val dx = raw[i * 4] - straight(0, t); val dz = raw[i * 4 + 2] - straight(2, t)
            drawn = max(drawn, sqrt(dx * dx + dz * dz))
        }
        val own = drawn > OUT * height
        val outX = if (mirror) 0f else -fwdZ * side
        val outZ = if (mirror) side else fwdX * side
        val share = floatArrayOf(0f, 0.34f, 0.62f, 0.84f, 1f)
        val out = floatArrayOf(0f, OUT * 1.2f, OUT * 1.1f, OUT * 0.5f, 0f)
        val forward = floatArrayOf(0f, OUT * 0.6f, OUT * 0.7f, OUT * 0.35f, 0f)
        val radius = floatArrayOf(hipR, hipR * 0.8f, (hipR + tipR) * 0.38f, tipR * 0.75f, tipR * 0.8f)
        val chain = FloatArray(5 * 4)
        for (j in 0 until 5) {
            val o = j * 4
            if (own) {
                // Along the drawn nodes, at the same share of the way.
                val at = share[j] * (n - 1)
                val i = at.toInt().coerceAtMost(n - 2)
                for (a in 0 until 3) chain[o + a] = raw[i * 4 + a] + (raw[i * 4 + 4 + a] - raw[i * 4 + a]) * (at - i)
            } else {
                for (a in 0 until 3) chain[o + a] = straight(a, share[j])
                chain[o] += outX * out[j] * height
                chain[o + 2] += outZ * out[j] * height
                val lean = fore * forward[j] * height
                chain[o] += fwdX * lean
                if (!mirror) chain[o + 2] += fwdZ * lean
            }
            chain[o + 3] = max(radius[j], minRadius)
        }
        this.chain = chain
    }

    private fun shape(raw0: FloatArray, minRadius: Float) {
        val rawCount = raw0.size / 4
        val rawLastIdx = (rawCount - 1) * 4
        val firstX = raw0[0]; val firstY = raw0[1]; val firstZ = raw0[2]; val hipR = raw0[3]
        val lastX0 = raw0[rawLastIdx]; val lastY0 = raw0[rawLastIdx + 1]; val lastZ0 = raw0[rawLastIdx + 2]
        val tipR = raw0[rawLastIdx + 3]
        val legFwdX = fwdX; val legFwdZ = fwdZ; val legH = height
        // Detect and strip backwards or raw foot-hook terminal node so no backward stub ever remains.
        var colEndX = lastX0; var colEndZ = lastZ0
        if (rawCount >= 3) {
            val pi = (rawCount - 2) * 4
            val pY = raw0[pi + 1]
            val sdx = lastX0 - raw0[pi]; val sdz = lastZ0 - raw0[pi + 2]
            val sDy = pY - lastY0
            val sFwd = sdx * legFwdX + sdz * legFwdZ
            val sHoriz = sqrt(sdx * sdx + sdz * sdz)
            val isHook = (sDy <= legH * 0.28f) && (sFwd < -0.01f || (!hasExplicitFoot && sHoriz > max(sDy * 0.45f, tipR * 0.35f)))
            if (isHook) {
                colEndX = raw0[pi]
                colEndZ = raw0[pi + 2]
            }
        }
        // A foot drawn as a part of its own stays where it is, so the leg ends where it was drawn (IW-165).
        val drawnEndX = colEndX; val drawnEndZ = colEndZ
        // If the whole leg column leans sharply backward, pull its ground column forward under the hip/shoulder.
        val colDx = colEndX - firstX; val colDz = colEndZ - firstZ
        val colFwd = colDx * legFwdX + colDz * legFwdZ
        val maxBack = if ((kind == Kind.FRONT)) -legH * 0.06f else -legH * 0.16f
        if (colFwd < maxBack) {
            val shift = maxBack - colFwd
            colEndX += legFwdX * shift
            colEndZ += legFwdZ * shift
        }
        // For a front leg, keep the standing line straight under the shoulder (do not drift far backward or forward).
        val colEndFwd = (colEndX - firstX) * legFwdX + (colEndZ - firstZ) * legFwdZ
        if ((kind == Kind.FRONT) && abs(colEndFwd) > legH * 0.10f) {
            val targetFwd = colEndFwd.coerceIn(-legH * 0.04f, legH * 0.08f)
            val delta = targetFwd - colEndFwd
            colEndX += legFwdX * delta
            colEndZ += legFwdZ * delta
        }

        if (hasExplicitFoot) { colEndX = drawnEndX; colEndZ = drawnEndZ }

        fun colX(u: Float) = firstX + (colEndX - firstX) * u
        fun colZ(u: Float) = firstZ + (colEndZ - firstZ) * u
        val footEntryY = if (hasExplicitFoot) lastY0 else (lastY0 + tipR * 0.22f)

        val chain = FloatArray(5 * 4)
        fun setNode(idx: Int, x: Float, y: Float, z: Float, r: Float) {
            val o = idx * 4
            chain[o] = x; chain[o + 1] = y; chain[o + 2] = z; chain[o + 3] = max(r, minRadius)
        }

        when (kind) {
            Kind.FRONT -> {
                val nose = if (hasExplicitFoot) 0f else 0.015f
                // Front leg: shoulder -> upper arm back to elbow -> straight vertical line under shoulder -> slim lower leg -> foot.
                val elbowBack = legH * (0.045f + 0.085f * anat)
                val foreR = max(tipR * 0.90f, hipR * (0.52f + 0.10f * (1f - slender)))
                val wristR = tipR * (0.72f + 0.14f * (1f - slender))
                setNode(0, firstX + legFwdX * hipR * 0.08f, firstY + hipR * 0.10f, firstZ + legFwdZ * hipR * 0.08f, hipR * 1.06f)
                setNode(1, colX(0.40f) - legFwdX * elbowBack, lastY0 + legH * 0.56f, colZ(0.40f) - legFwdZ * elbowBack, hipR * (0.64f + 0.10f * (1f - slender)))
                setNode(2, colX(0.62f) + legFwdX * legH * 0.01f, lastY0 + legH * 0.36f, colZ(0.62f) + legFwdZ * legH * 0.01f, foreR)
                setNode(3, colX(0.86f) + legFwdX * legH * 0.01f, lastY0 + legH * 0.15f, colZ(0.86f) + legFwdZ * legH * 0.01f, wristR)
                setNode(4, colEndX + legFwdX * legH * nose, footEntryY, colEndZ + legFwdZ * legH * nose, tipR * 0.80f)

            }
            Kind.HIND -> {
                // Hind leg: haunch growing out of rear trunk -> stifle forward -> hock behind -> slim lower shin -> foot.
                val stifleFwd = legH * (0.040f + 0.105f * anat)
                val hockBack = legH * (0.040f + 0.120f * anat)
                val shinBack = legH * (0.008f + 0.038f * anat)
                hockR = max(tipR * 0.88f, hipR * (0.48f + 0.10f * (1f - slender)))
                val shinR = tipR * (0.70f + 0.15f * (1f - slender))
                val stX = colX(0.35f) + legFwdX * stifleFwd; val stY = lastY0 + legH * 0.60f; val stZ = colZ(0.35f) + legFwdZ * stifleFwd
                val hkX = colX(0.68f) - legFwdX * hockBack; val hkY = lastY0 + legH * 0.31f; val hkZ = colZ(0.68f) - legFwdZ * hockBack
                setNode(0, firstX, firstY + hipR * 0.12f, firstZ, hipR * 1.12f)
                setNode(1, stX, stY, stZ, hipR * (0.72f + 0.08f * (1f - slender)))
                setNode(2, hkX, hkY, hkZ, hockR)
                setNode(3, colX(0.87f) - legFwdX * shinBack, lastY0 + legH * 0.14f, colZ(0.87f) - legFwdZ * shinBack, shinR)
                setNode(4, colEndX, footEntryY, colEndZ, tipR * 0.80f)

            }
            Kind.UPRIGHT -> {
                // Upright standing leg: hip/thigh -> knee gently forward (never backwards!) -> calf -> slim ankle -> foot.
                val kneeFwd = legH * (0.025f + 0.035f * anat)
                val calfBack = legH * (0.020f * anat)
                val ankR0 = tipR * (0.76f + 0.10f * (1f - slender))
                setNode(0, firstX, firstY + hipR * 0.06f, firstZ, hipR * 1.04f)
                setNode(1, colX(0.48f) + legFwdX * kneeFwd, lastY0 + legH * 0.50f, colZ(0.48f) + legFwdZ * kneeFwd, hipR * 0.68f)
                setNode(2, colX(0.68f) - legFwdX * calfBack, lastY0 + legH * 0.32f, colZ(0.68f) - legFwdZ * calfBack, max(tipR * 0.94f, hipR * 0.62f))
                setNode(3, colX(0.88f), lastY0 + legH * 0.13f, colZ(0.88f), ankR0)
                setNode(4, colEndX, footEntryY, colEndZ, tipR * 0.84f)
            }
            else -> {
                // Horizontal 2-legged (e.g. bird-like): plush upper thigh -> intertarsal bend back -> slim lower tarsus.
                val thighFwd = legH * (0.055f * anat)
                val hockBack = legH * (0.075f * anat)
                setNode(0, firstX + legFwdX * legH * 0.02f, firstY + hipR * 0.16f, firstZ + legFwdZ * legH * 0.02f, hipR * 1.32f)
                setNode(1, colX(0.32f) + legFwdX * thighFwd, lastY0 + legH * 0.64f, colZ(0.32f) + legFwdZ * thighFwd, hipR * 0.96f)
                setNode(2, colX(0.54f) - legFwdX * hockBack, lastY0 + legH * 0.44f, colZ(0.54f) - legFwdZ * hockBack, max(tipR * 0.84f, minRadius * 1.05f))
                setNode(3, colX(0.84f) - legFwdX * legH * 0.02f * anat, lastY0 + legH * 0.16f, colZ(0.84f) - legFwdZ * legH * 0.02f * anat, max(tipR * 0.74f, minRadius))
                setNode(4, colEndX, lastY0, colEndZ, max(tipR * 0.88f, minRadius))
            }
        }
        this.chain = chain
    }
}
