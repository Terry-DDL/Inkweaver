package dev.inkweaver.app.paint

import dev.inkweaver.app.form.SculptField
import kotlin.math.atan2
import kotlin.math.max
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
        if (batch.contourRefDist <= 0.05f) return batch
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

    internal class PoseClearance(
        private val shell: FloatArray,
        base: FloatArray,
        private val triangles: IntArray,
        private val skin: Array<FloatArray?>,
        private val offsets: IntArray,
    ) {
        val visibleIndices = triangles.copyOf()
        var revision = 0
            private set
        private val posed = FloatArray(base.size)
        private val keep = FloatArray(skin.size)
        private val hiddenFaces = BooleanArray(triangles.size / 3)
        private val normal = FloatArray(3)
        private val shellNormal = FloatArray(3)
        private val restSide = FloatArray(triangles.size)
        private val neighbours = IntArray(triangles.size) { -1 }
        init {
            val oppositeByEdge = HashMap<Long, Int>()
            fun key(a: Int, b: Int): Long = (a.toLong() shl 32) or b.toLong()
            for (at in triangles.indices step 3) for (k in 0..2) {
                val a = triangles[at + k]
                val b = triangles[at + (k + 1) % 3]
                val opposite = triangles[at + (k + 2) % 3]
                oppositeByEdge.putIfAbsent(key(a, b), opposite)
            }
            for (at in triangles.indices step 3) {
                val a = triangles[at] * 3; val b = triangles[at + 1] * 3; val c = triangles[at + 2] * 3
                cross(base, a, b, c, normal)
                restSide[at] = side(base, a)
                restSide[at + 1] = side(base, b)
                restSide[at + 2] = side(base, c)
                for (k in 0..2) {
                    val from = triangles[at + k]
                    val to = triangles[at + (k + 1) % 3]
                    neighbours[at + k] = oppositeByEdge[key(to, from)] ?: -1
                }
            }
        }

        /** Check each posed face before moving any vertex, so neighbours agree on the smaller clearance. */
        fun pullIn(positions: FloatArray = shell, actedSkin: Map<FloatArray, FloatArray>? = null) {
            keep.fill(1f)
            hiddenFaces.fill(false)
            for (v in skin.indices) skin[v]?.let { source ->
                val p = actedSkin?.get(source) ?: source
                val a = offsets[v]; val b = v * 3
                posed[b] = p[a]; posed[b + 1] = p[a + 1]; posed[b + 2] = p[a + 2]
            }
            for (t in triangles.indices step 3) {
                val u = triangles[t]; val v = triangles[t + 1]; val w = triangles[t + 2]
                if (skin[u] == null || skin[v] == null || skin[w] == null) continue
                val a = u * 3; val b = v * 3; val c = w * 3
                cross(posed, a, b, c, normal)
                cross(positions, a, b, c, shellNormal)
                val sameWinding = normal[0] * shellNormal[0] + normal[1] * shellNormal[1] + normal[2] * shellNormal[2]
                val crossed = crossed(t, a, positions) || crossed(t + 1, b, positions) || crossed(t + 2, c, positions)
                val folded = sameWinding <= 0f || crossed || inCrease(t, a, b, c, positions)
                val fraction = if (folded) {
                    0f
                } else {
                    val clearance = room(posed, a, b, c)
                    val gapSquared = maxOf(distanceSquared(positions, posed, a), distanceSquared(positions, posed, b), distanceSquared(positions, posed, c))
                    if (gapSquared <= clearance * clearance) 1f else clearance / sqrt(gapSquared)
                }
                hiddenFaces[t / 3] = fraction < 1f
                keep[u] = minOf(keep[u], fraction)
                keep[v] = minOf(keep[v], fraction)
                keep[w] = minOf(keep[w], fraction)
            }
            for (v in keep.indices) {
                val fraction = keep[v]
                if (fraction == 1f) continue
                for (i in v * 3 until v * 3 + 3) positions[i] = posed[i] + (positions[i] - posed[i]) * fraction
            }
            // Pulling a shared vertex inward can fold a neighbouring face that originally had room.
            for (t in triangles.indices step 3) {
                val u = triangles[t]; val v = triangles[t + 1]; val w = triangles[t + 2]
                if (hiddenFaces[t / 3] || minOf(keep[u], keep[v], keep[w]) == 1f) continue
                if (skin[u] == null || skin[v] == null || skin[w] == null) continue
                val a = u * 3; val b = v * 3; val c = w * 3
                cross(posed, a, b, c, normal)
                cross(positions, a, b, c, shellNormal)
                val sameWinding = normal[0] * shellNormal[0] + normal[1] * shellNormal[1] + normal[2] * shellNormal[2]
                hiddenFaces[t / 3] = sameWinding <= 0f || crossed(t, a, positions) ||
                    crossed(t + 1, b, positions) || crossed(t + 2, c, positions)
            }
            for (face in hiddenFaces.indices) {
                val t = face * 3
                val second = triangles[if (hiddenFaces[face]) t else t + 1]
                val third = triangles[if (hiddenFaces[face]) t else t + 2]
                if (visibleIndices[t + 1] != second || visibleIndices[t + 2] != third) {
                    visibleIndices[t + 1] = second
                    visibleIndices[t + 2] = third
                    revision++
                }
            }
        }

        private fun crossed(corner: Int, vertex: Int, positions: FloatArray): Boolean {
            val rest = restSide[corner]
            val now = side(posed, vertex, positions)
            return rest < 0f && now >= 0f || rest > 0f && now < 0f
        }

        /** The skin across an edge can rise in front of the hull without either face inverting. */
        private fun inCrease(t: Int, a: Int, b: Int, c: Int, positions: FloatArray): Boolean {
            // The hull reverses skin winding, so outward depth is negative.
            val outerSide = minOf(0f, side(posed, a, positions), side(posed, b, positions), side(posed, c, positions))
            for (edge in t until t + 3) {
                val neighbour = neighbours[edge]
                if (neighbour < 0 || skin[neighbour] == null) continue
                val p = neighbour * 3
                val side = normal[0] * (posed[p] - posed[a]) +
                    normal[1] * (posed[p + 1] - posed[a + 1]) + normal[2] * (posed[p + 2] - posed[a + 2])
                if (side < outerSide) return true
            }
            return false
        }

        private fun side(skin: FloatArray, i: Int, positions: FloatArray = shell) =
            normal[0] * (positions[i] - skin[i]) + normal[1] * (positions[i + 1] - skin[i + 1]) + normal[2] * (positions[i + 2] - skin[i + 2])

        private fun distanceSquared(a: FloatArray, b: FloatArray, i: Int): Float {
            val x = a[i] - b[i]; val y = a[i + 1] - b[i + 1]; val z = a[i + 2] - b[i + 2]
            return x * x + y * y + z * z
        }

        /** A quarter of the minimum altitude leaves space for both edges of a narrowing triangle. */
        private fun room(p: FloatArray, a: Int, b: Int, c: Int): Float {
            val longest = maxOf(edge(p, a, b), edge(p, b, c), edge(p, c, a))
            return length(normal[0], normal[1], normal[2]) / (4f * longest.coerceAtLeast(1e-6f))
        }

        private fun edge(p: FloatArray, a: Int, b: Int) = length(p[b] - p[a], p[b + 1] - p[a + 1], p[b + 2] - p[a + 2])

        private fun cross(p: FloatArray, a: Int, b: Int, c: Int, out: FloatArray) {
            val ux = p[b] - p[a]; val uy = p[b + 1] - p[a + 1]; val uz = p[b + 2] - p[a + 2]
            val vx = p[c] - p[a]; val vy = p[c + 1] - p[a + 1]; val vz = p[c + 2] - p[a + 2]
            out[0] = uy * vz - uz * vy
            out[1] = uz * vx - ux * vz
            out[2] = ux * vy - uy * vx
        }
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
        trackSkin: Boolean = false,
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
        val room = if (field != null || refDistance != null || trackSkin) FloatArray(count) { Float.POSITIVE_INFINITY } else null
        for (t in indices.indices step 3) {
            val v0 = weld.of[indices[t]]; val v1 = weld.of[indices[t + 1]]; val v2 = weld.of[indices[t + 2]]
            if (v0 == v1 || v1 == v2 || v0 == v2) continue
            addConcavity(v0, v1, place, unitN, concaveSum, concaveDeg)
            addConcavity(v1, v2, place, unitN, concaveSum, concaveDeg)
            addConcavity(v2, v0, place, unitN, concaveSum, concaveDeg)
            if (room != null) {
                val longest = maxOf(edgeLength(place, v0, v1), edgeLength(place, v1, v2), edgeLength(place, v2, v0))
                if (longest <= 1e-6f) continue
                val clearance = area(place, v0, v1, v2) / (2f * longest)
                limit(v0, v1, place, unitN, clearance, room)
                limit(v1, v2, place, unitN, clearance, room)
                limit(v2, v0, place, unitN, clearance, room)
            }
        }

        val lx = light[0]; val ly = light[1]; val lz = light[2]
        val retracted = BooleanArray(count)
        val trackDynamic = refDistance != null && refDistance > 0.05f
        val baseCopy = if (trackDynamic || trackSkin) place.copyOf() else null
        val extrudeVecs = baseCopy?.let { FloatArray(it.size) }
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
            val w = if (broken) -minOf(0.0006f, limit) else minOf(baseW * press.coerceAtLeast(0.05f), limit)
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
        val x = a * 3; val y = b * 3
        return length(p[x] - p[y], p[x + 1] - p[y + 1], p[x + 2] - p[y + 2])
    }

    private fun limit(a: Int, b: Int, place: FloatArray, normals: FloatArray, clearance: Float, room: FloatArray) {
        // Chord length over normal change estimates the local bend radius.
        val radius = edgeLength(place, a, b) / edgeLength(normals, a, b).coerceAtLeast(1e-4f)
        val step = minOf(clearance, radius * 0.25f)
        room[a] = minOf(room[a], step)
        room[b] = minOf(room[b], step)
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

    internal class Weld(val of: IntArray, val count: Int)

    /** Gives vertices that share a position one number, with an open-addressing table. */
    internal fun weld(p: FloatArray): Weld {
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
