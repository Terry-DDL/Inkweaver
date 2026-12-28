package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.sceneryPocket
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What may stand where the sky matters: nothing tall before the sun or moon (IW-213), and in a world above the
 * clouds (IW-255) nothing anywhere but on the summit.
 */
internal object SkyPlan {
    internal const val VIEWER_X = 0f
    internal const val VIEWER_Y = 1.65f
    internal const val VIEWER_Z = 7f
    private const val SUN_CLEAR_RAD = 0.132f

    internal val BUILDINGS = setOf(WorldKind.PAGODA, WorldKind.PAVILION, WorldKind.HOUSE, WorldKind.HUT, WorldKind.GATE)
    internal val TREES = setOf(
        WorldKind.PINE, WorldKind.PLUM, WorldKind.OLD_TREE,
        WorldKind.WILLOW, WorldKind.POPLAR, WorldKind.BAMBOO, WorldKind.TAMARISK,
    )
    private val ROCKS = setOf(WorldKind.ROCK, WorldKind.SCHOLAR_ROCK)

    /**
     * Whether [item] has ground under all of its foot. What flies or floats needs none. A mountain is never on a
     * summit: the ranges beyond the cloud take its place.
     */
    internal fun onSummit(item: WorldItem, land: Land): Boolean {
        if (!land.summit) return true
        // No lantern hangs close before the person above the clouds (IW-255b).
        if (item.kind == WorldKind.LANTERN && item.nearAnswer != null) return false
        if (item.kind.airborne || WorldKit.moves(item.kind)) return true
        if (item.kind == WorldKind.MOUNTAIN) return false
        val foot = if (item.kind == WorldKind.ROCK || item.kind.core >= 1f) item.reach else item.core
        // The place at the right hand stays free for the stone.
        return land.onTop(item.x, item.z, foot) && (item.drawnScenery || !sceneryPocket(item.x, item.z, foot))
    }

    /** How short of the rim the person is held. */
    private const val RIM_KEPT = 0.4f

    /**
     * How far the world has to go with a person at [head] (layout metres with the world already moved by [was]),
     * so that they never stand past the rim of a summit: x and z. Nothing without a summit or a head.
     */
    internal fun rimShift(land: Land?, head: FloatArray?, was: FloatArray): FloatArray {
        if (land == null || !land.summit || head == null) return floatArrayOf(0f, 0f)
        val dx = head[0] + was[0] - VIEWER_X; val dz = head[2] + was[1] - VIEWER_Z
        val far = hypot(dx, dz)
        val most = land.edge(atan2(dz, dx)) - RIM_KEPT
        if (far <= most) return floatArrayOf(0f, 0f)
        val past = 1f - most / far
        return floatArrayOf(dx * past, dz * past)
    }

    internal fun sunRayFromViewer(lightDir: FloatArray): FloatArray {
        val sx = lightDir[0] * SkyCelestial.CELESTIAL_DIST - VIEWER_X
        val sy = lightDir[1] * SkyCelestial.CELESTIAL_DIST - VIEWER_Y
        val sz = lightDir[2] * SkyCelestial.CELESTIAL_DIST - VIEWER_Z
        val len = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-5f)
        return floatArrayOf(sx / len, sy / len, sz / len)
    }

    internal fun envelope(item: WorldItem): FloatArray {
        val s = item.scale; val k = item.kind
        val rad = when {
            k == WorldKind.CLOUD -> 9.2f * s
            k == WorldKind.PINE -> 3.9f * s
            k in TREES -> max(k.reach * 1.35f, 3.6f) * s
            k in BUILDINGS -> k.reach * 1.25f * s
            k in ROCKS -> max(k.reach * 1.25f, 2.3f) * s
            k == WorldKind.MOUNTAIN -> k.reach * 1.18f * s
            else -> max(k.reach * 1.2f, 0.9f) * s
        }
        val yMin = when {
            k == WorldKind.CLOUD -> item.y - 2.6f * s
            k in ROCKS -> item.y - 0.4f * s
            k == WorldKind.MOUNTAIN -> item.y
            else -> item.y - 0.2f * s
        }
        val yMax = when {
            k == WorldKind.CLOUD -> item.y + 2.6f * s
            k == WorldKind.PINE -> item.y + 6.9f * s
            k in TREES -> item.y + max(k.height * 1.6f, 6.4f) * s
            k in BUILDINGS -> item.y + max(k.height * 1.35f, 4.5f) * s
            k in ROCKS -> item.y + max(k.height * 1.45f, 1.9f) * s
            k == WorldKind.MOUNTAIN -> item.y + 1.25f * s
            else -> item.y + max(k.height * 1.4f, 1.4f) * s
        }
        return floatArrayOf(rad, yMin, yMax)
    }

    internal fun hitsSunCylinder(cx: Float, cz: Float, rad: Float, yMin: Float, yMax: Float, sunRay: FloatArray): Boolean {
        val s0 = sunRay[0]; val s1 = sunRay[1]; val s2 = sunRay[2]
        val dx = cx - VIEWER_X; val dz = cz - VIEWER_Z
        if (dx * s0 + dz * s2 < -rad - 2f) return false
        val sh2 = s0 * s0 + s2 * s2
        val sinM = sin(SUN_CLEAR_RAD)
        fun hitsAt(t: Float): Boolean {
            if (t <= 0.2f) return false
            val dH = max(0f, hypot(VIEWER_X + t * s0 - cx, VIEWER_Z + t * s2 - cz) - rad)
            val ry = VIEWER_Y + t * s1
            val dV = if (ry < yMin) yMin - ry else if (ry > yMax) ry - yMax else 0f
            return hypot(dH, dV) <= t * sinM
        }
        val tHoriz = if (sh2 > 1e-6f) ((dx * s0 + dz * s2) / sh2).coerceAtLeast(0.4f) else 0.4f
        val tSpan = (rad + 1.5f) / sqrt(sh2).coerceAtLeast(0.2f)
        val tLo = (tHoriz - tSpan).coerceAtLeast(0.4f)
        val tHi = max(tLo, tHoriz + tSpan)
        for (i in 0..4) if (hitsAt(tLo + (tHi - tLo) * (i * 0.25f))) return true
        if (s1 > 1e-4f) {
            val tMin = ((yMin - VIEWER_Y) / s1).coerceAtLeast(0.4f)
            val tMax = ((yMax - VIEWER_Y) / s1).coerceAtLeast(0.4f)
            if (hitsAt(tMin) || hitsAt(tMax) || hitsAt((tMin + tMax) * 0.5f)) return true
        }
        return false
    }
}
