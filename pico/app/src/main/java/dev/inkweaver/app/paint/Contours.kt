package dev.inkweaver.app.paint

import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.Fan
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.SculptField
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A shell around a mesh with flipped winding. With back faces culled only its edge shows, as a brushed line.
 * When [basePositions] and [extrudeVectors] are present, the outline thickness can follow live viewing distance (IW-77).
 */
class Contour(
    val positions: FloatArray,
    val indices: IntArray,
    val basePositions: FloatArray? = null,
    val extrudeVectors: FloatArray? = null,
    val refDistance: Float = 0f,
    val trueSize: Float = 0f,
)

object Contours {
    /** Line width per metre of viewing distance for scenery: about two pixels at any distance. */
    const val WIDTH = 0.0024f

    /** Finer calligraphic width per metre for subjects seen eye-to-eye down to 0.7 m (IW-77). */
    const val WIDTH_SUBJECT = 0.00145f

    /** Maximum outline width as a fraction of a subject's true world size (never as thick as a finger). */
    const val MAX_SIZE_FRAC = 0.0042f

    private const val MAX_DISTANCE_SCALE = 1.95f

    internal fun hasMotionRig(design: FormDesign): Boolean =
        design.effectiveLife().let { it.moves || it.motion != null } ||
            design.parts.any { it is Limb && it.move != null } ||
            design.details.any { it is Fan && it.move != null } ||
            design.nature.moves || design.kind == DesignKind.CREATURE

    /** The ink already painted on the skin moves with it through folds without exposing a second surface. */
    internal fun useHull(design: FormDesign?, forMotion: Boolean): Boolean =
        !forMotion || design == null || CreatureLife.rigid(design) || !hasMotionRig(design)

    /** Target world outline width in metres for a viewing distance and body size. */
    fun worldWidth(distMeters: Float, trueSize: Float, scale: Float = 1f): Float {
        val d = distMeters.coerceIn(0.55f, 8.0f)
        val cap = if (trueSize > 0.05f) trueSize * MAX_SIZE_FRAC else 0.014f
        return (d * WIDTH_SUBJECT * scale).coerceIn(0.00055f, max(0.0007f, cap))
    }

    /** Relative outline thickness multiplier when viewing a contour baked at [refDist] from [distMeters]. */
    fun distanceScale(distMeters: Float, refDist: Float, trueSize: Float): Float {
        if (refDist <= 0.05f) return 1f
        val base = worldWidth(refDist, trueSize).coerceAtLeast(1e-5f)
        val now = worldWidth(distMeters, trueSize)
        return (now / base).coerceIn(0.32f, MAX_DISTANCE_SCALE)
    }

    /** Returns a copy of [batch] with its contour shell scaled for [distMeters], or [batch] unchanged if not a dynamic contour. */
    fun batchAtDistance(batch: PaintedBatch, distMeters: Float): PaintedBatch {
        val base = batch.contourBase ?: return batch
        val ext = batch.contourExtrude ?: return batch
        val k = distanceScale(distMeters, batch.contourRefDist, batch.contourTrueSize)
        val out = FloatArray(base.size) { base[it] + ext[it] * k }
        return PaintedBatch(
            batch.texture, batch.layer, out, batch.uvs, batch.colors, batch.inkColors,
            batch.indices, batch.transparent, batch.twoSided, batch.sways, batch.subject,
            batch.contourRefDist, batch.contourTrueSize, base, ext,
        )
    }

    /**
     * Vertices at the same place are joined first and share one normal, so hard edges leave no gap in the line.
     *
     * Brush thickness responds to light, gravity, and joint concavity (IW-65): thick below and in the shade,
     * thin or broken in the light, and suppressed inside concave joints and detail-body junctions so outlines
     * never double at joints.
     *
     * @param width scales the line. Fine pieces use less than 1, so that ink does not swallow them.
     * @param field optional sculpture SDF; enables light-break retraction and joint/junction suppression.
     * @param isDetail true when outlining a separate detail mesh attached to [field].
     * @param refDistance optional reference viewing distance in world metres for subjects (IW-77).
     * @param worldScale true world scale (`stature / drawnLongest`) so extrusion converts cleanly to design units.
     * @param trueSize true world size of the body in metres (caps outline width so small bodies never get finger-thick lines).
     */
    fun of(
        positions: FloatArray,
        normals: FloatArray,
        indices: IntArray,
        viewer: FloatArray,
        width: Float = 1f,
        field: SculptField? = null,
        isDetail: Boolean = false,
        refDistance: Float? = null,
        worldScale: Float = 1f,
        trueSize: Float = 0f,
        light: FloatArray = Painter.LIGHT,
    ): Contour {
        val weld = weld(positions)
        val count = weld.count
        val place = FloatArray(count * 3)
        val sum = FloatArray(count * 3)
        val spare = FloatArray(count * 3)
        for (i in weld.of.indices) for (k in 0..2) {
            place[weld.of[i] * 3 + k] = positions[i * 3 + k]
            spare[weld.of[i] * 3 + k] = normals[i * 3 + k]
        }
        // Unit triangle normals weighted by corner angle, so that dense tessellation on one side does not tilt the sum.
        for (t in indices.indices step 3) for (c in 0..2) {
            val a = weld.of[indices[t + c]] * 3
            val b = weld.of[indices[t + (c + 1) % 3]] * 3
            val d = weld.of[indices[t + (c + 2) % 3]] * 3
            val ux = place[b] - place[a]; val uy = place[b + 1] - place[a + 1]; val uz = place[b + 2] - place[a + 2]
            val vx = place[d] - place[a]; val vy = place[d + 1] - place[a + 1]; val vz = place[d + 2] - place[a + 2]
            val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
            val n = length(nx, ny, nz)
            if (n < 1e-12f) continue
            val angle = atan2(n, ux * vx + uy * vy + uz * vz)
            sum[a] += nx / n * angle; sum[a + 1] += ny / n * angle; sum[a + 2] += nz / n * angle
        }

        // Normalize smooth vertex normals first so we can measure local concavity at joints.
        val unitN = FloatArray(count * 3)
        for (i in 0 until count) {
            val o = i * 3
            var n = if (length(sum[o], sum[o + 1], sum[o + 2]) > 0.05f) sum else spare
            var l = length(n[o], n[o + 1], n[o + 2])
            if (l < 1e-6f) { n = UP; l = 1f }
            val at = if (n === UP) 0 else o
            unitN[o] = n[at] / l; unitN[o + 1] = n[at + 1] / l; unitN[o + 2] = n[at + 2] / l
        }

        // Concave creases have neighbouring vertices rising above the local tangent plane (`dot(p_j - p_i, n_i) > 0`).
        val concaveSum = FloatArray(count)
        val concaveDeg = IntArray(count)
        val room = if (field != null || refDistance != null) FloatArray(count) { Float.POSITIVE_INFINITY } else null
        for (t in indices.indices step 3) {
            val v0 = weld.of[indices[t]]; val v1 = weld.of[indices[t + 1]]; val v2 = weld.of[indices[t + 2]]
            if (v0 == v1 || v1 == v2 || v0 == v2) continue
            addConcavity(v0, v1, place, unitN, concaveSum, concaveDeg)
            addConcavity(v1, v2, place, unitN, concaveSum, concaveDeg)
            addConcavity(v2, v0, place, unitN, concaveSum, concaveDeg)
            if (room != null) {
                val longest = maxOf(edgeLength(place, v0, v1), edgeLength(place, v1, v2), edgeLength(place, v2, v0))
                if (longest <= 1e-6f) continue
                // A quarter of the smallest altitude leaves room for both sides of the triangle to move.
                val clearance = area(place, v0, v1, v2) / (2f * longest)
                limit(v0, v1, place, unitN, clearance, room)
                limit(v1, v2, place, unitN, clearance, room)
                limit(v2, v0, place, unitN, clearance, room)
            }
        }

        val lx = light[0]; val ly = light[1]; val lz = light[2]
        val retracted = BooleanArray(count)
        val trackDynamic = refDistance != null && refDistance > 0.05f
        val baseCopy = if (trackDynamic) place.copyOf() else null
        val extrudeVecs = if (trackDynamic) FloatArray(count * 3) else null
        val invScale = 1f / worldScale.coerceAtLeast(0.05f)
        for (i in 0 until count) {
            val o = i * 3
            val nx = unitN[o]; val ny = unitN[o + 1]; val nz = unitN[o + 2]
            val x = place[o]; val y = place[o + 1]; val z = place[o + 2]
            val distance = length(viewer[0] - x, viewer[1] - y, viewer[2] - z)

            // Thick below and in the shade; thin or broken in the light.
            val lightDot = nx * lx + ny * ly + nz * lz
            val below = smoothstep(0.20f, -0.62f, ny)
            val shade = smoothstep(0.30f, -0.55f, lightDot)
            val litTop = smoothstep(0.14f, 0.72f, lightDot) * smoothstep(-0.08f, 0.48f, ny)
            val brush = Noise.value(x * 2.1f + 9f, y * 2.1f, z * 2.1f - 3f)
            val heavy = max(below, shade)
            var press = (0.58f + 0.92f * heavy + (brush - 0.5f) * 0.42f) * (1f - litTop * 0.86f)

            // Never double at joints: suppress inside concave folds and where details enter the body.
            val meanConcave = if (concaveDeg[i] > 0) concaveSum[i] / concaveDeg[i] else 0f
            var jointKeep = 1f - smoothstep(0.055f, 0.22f, meanConcave)
            if (field != null) {
                if (isDetail) {
                    val sdf = field.sample(x, y, z)
                    jointKeep *= smoothstep(0.015f, 0.095f, sdf)
                } else {
                    val probe = 0.085f
                    val occ = ((probe - field.sample(x + nx * probe, y + ny * probe, z + nz * probe)) / probe).coerceIn(0f, 1f)
                    jointKeep *= (1f - smoothstep(0.32f, 0.72f, occ))
                }
            }
            press *= jointKeep

            val baseW = if (trackDynamic) {
                worldWidth(refDistance!!, trueSize, width) * invScale
            } else {
                max(distance, 1f) * WIDTH * width
            }
            // For subjects (`field != null`), retract slightly inside the solid where the line breaks in light or at joints.
            val broken = field != null && (press < 0.16f || (litTop > 0.36f && brush < 0.62f))
            retracted[i] = broken
            val limit = (room?.get(i) ?: Float.POSITIVE_INFINITY) / if (trackDynamic) MAX_DISTANCE_SCALE else 1f
            val w = when {
                broken && trackDynamic -> 0f
                broken -> -min(0.0006f, limit)
                else -> min(baseW * press.coerceAtLeast(0.05f), limit)
            }
            val ex = nx * w; val ey = ny * w; val ez = nz * w
            if (extrudeVecs != null) {
                extrudeVecs[o] = ex; extrudeVecs[o + 1] = ey; extrudeVecs[o + 2] = ez
            }
            place[o] = x + ex; place[o + 1] = y + ey; place[o + 2] = z + ez
        }
        val out = IntArray(indices.size)
        var m = 0
        for (t in indices.indices step 3) {
            val a = weld.of[indices[t]]; val b = weld.of[indices[t + 1]]; val c = weld.of[indices[t + 2]]
            // Skip invisible contour triangles whose vertices all broke/retracted inside light or concave joints.
            if (retracted[a] && retracted[b] && retracted[c]) continue
            if (a == b || b == c || a == c || area(place, a, b, c) < 1e-9f) continue
            out[m++] = a; out[m++] = c; out[m++] = b
        }
        return Contour(place, out.copyOf(m), baseCopy, extrudeVecs, refDistance ?: 0f, trueSize)
    }

    private fun edgeLength(p: FloatArray, a: Int, b: Int): Float {
        val x = a * 3
        val y = b * 3
        return length(p[x] - p[y], p[x + 1] - p[y + 1], p[x + 2] - p[y + 2])
    }

    private fun limit(a: Int, b: Int, place: FloatArray, normals: FloatArray, clearance: Float, room: FloatArray) {
        val turn = edgeLength(normals, a, b)
        // Chord length over normal change estimates the local bend radius.
        val radius = edgeLength(place, a, b) / turn.coerceAtLeast(1e-4f)
        val step = min(clearance, radius * 0.25f)
        room[a] = min(room[a], step)
        room[b] = min(room[b], step)
    }

    private fun addConcavity(a: Int, b: Int, place: FloatArray, unitN: FloatArray, sum: FloatArray, deg: IntArray) {
        val ao = a * 3; val bo = b * 3
        val dx = place[bo] - place[ao]; val dy = place[bo + 1] - place[ao + 1]; val dz = place[bo + 2] - place[ao + 2]
        val len = length(dx, dy, dz)
        if (len < 1e-5f) return
        val inv = 1f / len
        val ca = (dx * unitN[ao] + dy * unitN[ao + 1] + dz * unitN[ao + 2]) * inv
        val cb = -(dx * unitN[bo] + dy * unitN[bo + 1] + dz * unitN[bo + 2]) * inv
        if (ca > 0f) sum[a] += ca
        if (cb > 0f) sum[b] += cb
        deg[a]++; deg[b]++
    }

    private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    internal fun area(p: FloatArray, a: Int, b: Int, c: Int): Float {
        val ux = p[b * 3] - p[a * 3]; val uy = p[b * 3 + 1] - p[a * 3 + 1]; val uz = p[b * 3 + 2] - p[a * 3 + 2]
        val vx = p[c * 3] - p[a * 3]; val vy = p[c * 3 + 1] - p[a * 3 + 1]; val vz = p[c * 3 + 2] - p[a * 3 + 2]
        val x = uy * vz - uz * vy; val y = uz * vx - ux * vz; val z = ux * vy - uy * vx
        return sqrt(x * x + y * y + z * z) / 2
    }

    private class Weld(val of: IntArray, val count: Int)

    /** Gives vertices that share a position one number, with an open-addressing table. */
    private fun weld(p: FloatArray): Weld {
        val n = p.size / 3
        var size = 16
        while (size < n * 2) size *= 2
        val table = IntArray(size) { -1 }
        val of = IntArray(n)
        var count = 0
        for (i in 0 until n) {
            // Adding zero turns -0 into 0, which are equal but have different bits.
            var h = (p[i * 3] + 0f).toBits() * 73856093 xor (p[i * 3 + 1] + 0f).toBits() * 19349663 xor (p[i * 3 + 2] + 0f).toBits() * 83492791
            h = (h xor (h ushr 15)) and (size - 1)
            while (true) {
                val j = table[h]
                if (j < 0) { table[h] = i; of[i] = count++; break }
                if (p[j * 3] == p[i * 3] && p[j * 3 + 1] == p[i * 3 + 1] && p[j * 3 + 2] == p[i * 3 + 2]) { of[i] = of[j]; break }
                h = (h + 1) and (size - 1)
            }
        }
        return Weld(of, count)
    }

    private val UP = floatArrayOf(0f, 1f, 0f)
}
