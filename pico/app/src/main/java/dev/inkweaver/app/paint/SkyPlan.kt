package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.sceneryPocket
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.PI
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

    /** Whether [item] needs ground to stand on. What flies or floats does not. */
    internal fun grounded(item: WorldItem) = !item.kind.airborne && !WorldKit.moves(item.kind)

    /** How far from its place the foot of [item] reaches. */
    internal fun foot(item: WorldItem) = when {
        item.kind in TREES -> item.core // Branches may overhang the rim, but the trunk and roots need ground.
        item.kind == WorldKind.ROCK || item.kind.core >= 1f -> item.reach
        else -> item.core
    }

    /**
     * Whether [item] may be in a world with this [land]: it has ground under all of its foot, or it flies, or it was
     * drawn and stands in the sea of cloud. A mountain that nobody drew is never there.
     */
    internal fun onSummit(item: WorldItem, land: Land): Boolean {
        if (!land.summit) return true
        // No lantern hangs close before the person above the clouds (IW-255b).
        if (item.kind == WorldKind.LANTERN && item.nearAnswer != null) return false
        if (item.adrift || !grounded(item)) return true
        if (item.kind == WorldKind.MOUNTAIN) return false
        // The place at the right hand stays free for the stone.
        return land.onTop(item.x, item.z, foot(item)) && (item.drawnScenery || !sceneryPocket(item.x, item.z, foot(item)))
    }

    /** Keep the centre past the rim and the top visible over it at the visitor's eye height. */
    internal fun clearSummitRim(item: WorldItem, land: Land): WorldItem {
        val ahead = VIEWER_Z - item.z
        val bearing = atan2(item.x, ahead.coerceAtLeast(0.01f))
        val rim = land.edge(bearing - PI.toFloat() / 2f)
        val height = if (item.kind == WorldKind.MOUNTAIN) item.scale else item.kind.height * item.scale
        val top = item.y + height * item.heightScale
        val clear = rim * max(1f, (VIEWER_Y - top) / VIEWER_Y) + 0.01f
        if (ahead > 0f && hypot(item.x, ahead) >= clear) return item
        return item.copy(x = sin(bearing) * clear, z = VIEWER_Z - cos(bearing) * clear)
    }

    /** How short of the rim the person is held. */
    private const val RIM_KEPT = 0.4f
    private const val RIM_SIDES = 720

    /**
     * How far the world has to be moved for a person at [head] (layout metres with the world already moved by [was]),
     * so that they never stand past the rim of a summit: x and z. It stays [was] while the person is short of the rim,
     * while there is no head, and without a summit. When the person is [entering] past the rim, the summit is laid
     * around them instead: its middle comes to where they stand. Past the rim the world goes to the nearest place of the rim, so
     * that it never moves farther than the person did.
     */
    internal fun rimShift(land: Land?, head: FloatArray?, was: FloatArray, entering: Boolean = false): FloatArray {
        if (land == null || !land.summit || head == null || !head[0].isFinite() || !head[2].isFinite()) return was
        val dx = head[0]; val dz = head[2] - VIEWER_Z
        if (hypot(dx, dz) <= land.edge(atan2(dz, dx)) - RIM_KEPT) return was
        if (entering) return floatArrayOf(was[0] + dx, was[1] + dz)
        var nearX = dx; var nearZ = dz; var least = Float.MAX_VALUE
        var ax = land.edge(0f) - RIM_KEPT; var az = 0f
        for (i in 1..RIM_SIDES) {
            val a = i * (2f * PI.toFloat() / RIM_SIDES)
            val r = land.edge(a) - RIM_KEPT
            val bx = cos(a) * r; val bz = sin(a) * r
            val sx = bx - ax; val sz = bz - az
            val t = (((dx - ax) * sx + (dz - az) * sz) / (sx * sx + sz * sz)).coerceIn(0f, 1f)
            val x = ax + sx * t; val z = az + sz * t
            val far = hypot(dx - x, dz - z)
            if (far < least) { least = far; nearX = x; nearZ = z }
            ax = bx; az = bz
        }
        return floatArrayOf(was[0] + dx - nearX, was[1] + dz - nearZ)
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
