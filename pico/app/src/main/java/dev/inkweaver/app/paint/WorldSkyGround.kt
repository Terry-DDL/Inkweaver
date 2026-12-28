package dev.inkweaver.app.paint

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.WorldLayout
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Generates sky dome, ground plane, soft irregular ink-soak bloom rings, and faint
 * depth-fading water reflection geometry for the painted world.
 */
object WorldSkyGround {
    const val SKY_RADIUS = 140f
    const val GROUND_RADIUS = 120f
    const val RIPPLE_RADIUS = 12f

    /** Inward-facing sky dome sphere with equirectangular UVs (`v = 0` nadir, `v = 1` zenith). */
    fun buildSkyDome(segU: Int = 48, segV: Int = 24): PreparedMeshData {
        val pos = ArrayList<Vector3>((segU + 1) * (segV + 1))
        val uv = ArrayList<Vector2>((segU + 1) * (segV + 1))
        val idx = ArrayList<Int>(segU * segV * 6)
        for (iv in 0..segV) {
            val v = iv.toFloat() / segV
            val phi = (1f - v) * PI.toFloat()
            val y = cos(phi) * SKY_RADIUS
            val sp = sin(phi) * SKY_RADIUS
            for (iu in 0..segU) {
                val u = iu.toFloat() / segU
                val theta = u * PI.toFloat() * 2f
                pos.add(Vector3(cos(theta) * sp, y, sin(theta) * sp))
                uv.add(Vector2(u, v))
            }
        }
        val stride = segU + 1
        for (iv in 0 until segV) {
            for (iu in 0 until segU) {
                val a = iv * stride + iu
                val b = a + 1
                val c = a + stride
                val d = c + 1
                // Inward-facing winding
                idx.add(a); idx.add(c); idx.add(b)
                idx.add(b); idx.add(c); idx.add(d)
            }
        }
        return PreparedMeshData(
            // The painted image ends at the horizon. Negative V samples its edge via CLAMP_TO_EDGE.
            model = MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv,
                uv1 = uv.map { Vector2(it.x, 2f * it.y - 1f) }, colors = null),
            bounds = BoundingBox(Vector3.ZERO, Vector3(SKY_RADIUS, SKY_RADIUS, SKY_RADIUS)),
        )
    }

    /**
     * One depth ring of softly feathered horizontal ink-wash cloud ribbons that reuse the shared `MIST` texture.
     * Each puff faces inward toward the origin so two concentric rings can rotate smoothly at different speeds
     * behind the mountains and subject.
     */
    fun buildCloudLayer(
        radius: Float,
        minY: Float,
        maxY: Float,
        count: Int,
        seed: Long,
        minWidth: Float,
        maxWidth: Float,
        minHeight: Float,
        maxHeight: Float,
    ): PreparedMeshData {
        val d = Dice(seed)
        val pos = ArrayList<Vector3>(count * 4)
        val uv = ArrayList<Vector2>(count * 4)
        val idx = ArrayList<Int>(count * 6)
        for (i in 0 until count) {
            val theta = (i.toFloat() / count) * 2f * PI.toFloat() + d.range(-0.14f, 0.14f)
            val r = radius + d.range(-6f, 6f)
            val cy = d.range(minY, maxY)
            val hw = d.range(minWidth, maxWidth) * 0.5f
            val hh = d.range(minHeight, maxHeight) * 0.5f
            val cx = cos(theta) * r
            val cz = sin(theta) * r
            // Tangent axis perpendicular to radial line so every puff faces the viewer inside the dome.
            val tx = -sin(theta) * hw
            val tz = cos(theta) * hw
            val base = pos.size
            pos += Vector3(cx - tx, cy - hh, cz - tz)
            pos += Vector3(cx + tx, cy - hh, cz + tz)
            pos += Vector3(cx + tx, cy + hh, cz + tz)
            pos += Vector3(cx - tx, cy + hh, cz - tz)
            uv += Vector2(0f, 0f)
            uv += Vector2(1f, 0f)
            uv += Vector2(1f, 1f)
            uv += Vector2(0f, 1f)
            idx += base; idx += base + 2; idx += base + 1
            idx += base; idx += base + 3; idx += base + 2
        }
        return PreparedMeshData(
            model = MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = null),
            bounds = BoundingBox(Vector3(0f, (minY + maxY) * 0.5f, 0f), Vector3(radius + maxWidth, maxY - minY + maxHeight, radius + maxWidth)),
        )
    }

    /** Flat ground disc centered at origin (`y = -0.02f`). */
    fun buildGroundDisc(segU: Int = 64, segR: Int = 10, y: Float = -0.02f, land: Land = Land.FLAT, light: FloatArray = Painter.LIGHT): PreparedMeshData =
        buildSoftGroundRing(
            innerR = 0f,
            outerR = GROUND_RADIUS,
            featherIn = 0f,
            featherOut = 0f,
            irregularAmp = 0f,
            segU = segU,
            segR = segR,
            y = y,
            land = land,
            light = light,
        )

    /** The five soft rings that carry the colour outward. */
    fun buildBloomRings(land: Land = Land.FLAT, light: FloatArray = Painter.LIGHT): List<PreparedMeshData> = listOf(
        buildSoftGroundRing(0f, 6.5f, 0f, 3.2f, 0.8f, land = land, light = light),
        buildSoftGroundRing(3.5f, 13.5f, 2.8f, 4.2f, 1.6f, land = land, light = light),
        buildSoftGroundRing(9.5f, 26.0f, 3.8f, 6.0f, 2.8f, land = land, light = light),
        buildSoftGroundRing(20.0f, 52.0f, 5.5f, 10.0f, 5.0f, land = land, light = light),
        buildSoftGroundRing(42.0f, GROUND_RADIUS, 12.0f, 18.0f, 6.0f, land = land, light = light),
    )

    /**
     * Soft-feathered overlapping ground ring with an irregular organic perimeter so colour
     * soaks outward like ink on silk (no hard-edged disc rings).
     */
    fun buildSoftGroundRing(
        innerR: Float,
        outerR: Float,
        featherIn: Float,
        featherOut: Float,
        irregularAmp: Float,
        segU: Int = 160,
        segR: Int = 8,
        y: Float = -0.015f,
        /** Half the width of the picture that lies on it. */
        uvRadius: Float = GROUND_RADIUS,
        /** With hills the mesh follows them, is sampled like every other ground mesh and is drawn from far to near. */
        land: Land = Land.FLAT,
        light: FloatArray = Painter.LIGHT,
    ): PreparedMeshData {
        if (land.summit) return summitRing(innerR, outerR, featherIn, featherOut, y, uvRadius, land)
        val radii = radii(innerR, outerR, segR, land)
        val around = if (land.flat) segU else LAND_SEG_U
        val rows = radii.size - 1
        val pos = ArrayList<Vector3>((around + 1) * (rows + 1))
        val uv = ArrayList<Vector2>((around + 1) * (rows + 1))
        val col = ArrayList<Color4>((around + 1) * (rows + 1))
        val idx = ArrayList<Int>(around * rows * 6)
        for (ir in 0..rows) {
            val baseR = radii[ir]
            for (iu in 0..around) {
                val fu = iu.toFloat() / around
                val ang = fu * PI.toFloat() * 2f
                val wobble = if (irregularAmp > 0f) {
                    (sin(ang * 3f + 0.7f) * 0.50f + sin(ang * 7f - 1.4f) * 0.32f + sin(ang * 11f + 2.3f) * 0.18f) * irregularAmp
                } else 0f
                val r = (baseR + wobble * (if (ir == 0 && innerR <= 0f) 0f else 1f)).coerceAtLeast(0f)
                val x = cos(ang) * r
                val z = sin(ang) * r
                val high = land.height(x, z)
                pos.add(Vector3(x, y + high, z))
                uv.add(Vector2(x / (uvRadius * 2f) + 0.5f, 0.5f - z / (uvRadius * 2f)))

                var alpha = 1f
                if (featherIn > 0f) {
                    val dIn = ((r - innerR) / featherIn).coerceIn(0f, 1f)
                    alpha *= dIn * dIn * (3f - 2f * dIn)
                }
                if (featherOut > 0f) {
                    val dOut = ((outerR - r) / featherOut).coerceIn(0f, 1f)
                    alpha *= dOut * dOut * (3f - 2f * dOut)
                }
                val shade = shade(land, x, z, light)
                col.add(Color4(shade, shade, shade, alpha))
            }
        }
        val stride = around + 1
        for (step in 0 until rows) {
            val ir = if (land.flat) step else rows - 1 - step
            for (iu in 0 until around) {
                val a = ir * stride + iu
                val b = a + 1
                val c = a + stride
                val d = c + 1
                idx.add(a); idx.add(c); idx.add(b)
                idx.add(b); idx.add(c); idx.add(d)
            }
        }
        return PreparedMeshData(
            model = MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col),
            bounds = BoundingBox(Vector3(0f, y, 0f), Vector3(outerR + irregularAmp, if (land.flat) 0.1f else Land.LIMIT, outerR + irregularAmp)),
        )
    }

    private const val LAND_SEG_U = 128

    /** Where the rows of a summit lie, as shares of the way to the rim and then down the fall. */
    private val SUMMIT_TOP = floatArrayOf(0f, 0.2f, 0.4f, 0.55f, 0.65f, 0.75f, 0.85f, 0.93f, 1f)
    private val SUMMIT_FALL = floatArrayOf(0.12f, 0.3f, 0.6f, 1f)

    /**
     * The part of a summit that lies between [innerR] and [outerR] metres from the middle of the stage. The summit is
     * built about the person, so that its rim is a row of the mesh; a triangle that reaches into the range is kept.
     */
    private fun summitRing(innerR: Float, outerR: Float, featherIn: Float, featherOut: Float, y: Float, uvRadius: Float, land: Land): PreparedMeshData {
        val rows = SUMMIT_TOP.size + SUMMIT_FALL.size - 1
        val pos = ArrayList<Vector3>(); val uv = ArrayList<Vector2>(); val col = ArrayList<Color4>()
        val far = ArrayList<Float>()
        for (ir in 0..rows) for (iu in 0..LAND_SEG_U) {
            val ang = iu.toFloat() / LAND_SEG_U * PI.toFloat() * 2f
            val rim = land.edge(ang)
            val r = if (ir < SUMMIT_TOP.size) rim * SUMMIT_TOP[ir] else rim + (land.end(ang) - rim) * SUMMIT_FALL[ir - SUMMIT_TOP.size]
            val x = cos(ang) * r
            val z = WorldLayout.VIEWER_Z + sin(ang) * r
            pos.add(Vector3(x, y + land.height(x, z), z))
            uv.add(Vector2(x / (uvRadius * 2f) + 0.5f, 0.5f - z / (uvRadius * 2f)))
            val out = hypot(x, z)
            far.add(out)
            var alpha = 1f
            if (featherIn > 0f) ((out - innerR) / featherIn).coerceIn(0f, 1f).let { alpha *= it * it * (3f - 2f * it) }
            if (featherOut > 0f) ((outerR - out) / featherOut).coerceIn(0f, 1f).let { alpha *= it * it * (3f - 2f * it) }
            col.add(Color4(1f, 1f, 1f, alpha))
        }
        val idx = ArrayList<Int>()
        fun keep(a: Int, b: Int, c: Int) {
            if (maxOf(far[a], far[b], far[c]) <= innerR || minOf(far[a], far[b], far[c]) >= outerR) return
            idx.add(a); idx.add(b); idx.add(c)
        }
        val stride = LAND_SEG_U + 1
        // Far rows first, as the person sees them.
        for (ir in rows - 1 downTo 0) for (iu in 0 until LAND_SEG_U) {
            val a = ir * stride + iu
            keep(a, a + stride, a + 1)
            keep(a + 1, a + stride, a + stride + 1)
        }
        // A range that lies wholly beyond the summit still needs a triangle: the device refuses an empty mesh.
        if (idx.isEmpty()) repeat(3) { idx.add(0) }
        val reach = pos.maxOf { hypot(it.x, it.z) }
        return PreparedMeshData(
            model = MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col),
            bounds = BoundingBox(Vector3(0f, y, 0f), Vector3(reach, Land.FALL, reach)),
        )
    }

    /** Even steps, and with hills one metre wide where the ground is not level. */
    private fun radii(inner: Float, outer: Float, steps: Int, land: Land): FloatArray {
        if (land.flat) return FloatArray(steps + 1) { inner + (outer - inner) * (it.toFloat() / steps) }
        val out = sortedSetOf(inner, outer)
        var r = land.level
        while (r <= Land.END) { if (r > inner && r < outer) out.add(r); r += 1f }
        for (far in floatArrayOf(84f, 102f)) if (far > inner && far < outer) out.add(far)
        return out.toFloatArray()
    }

    /**
     * The ground picture has no light of its own on a slope, so slopes facing [light] brighten slightly and
     * slopes turning away fall into shade. Level ground stays white.
     */
    private fun shade(land: Land, x: Float, z: Float, light: FloatArray): Float {
        if (land.flat || land.summit) return 1f
        val dx = land.height(x + 0.5f, z) - land.height(x - 0.5f, z)
        val dz = land.height(x, z + 0.5f) - land.height(x, z - 0.5f)
        // Normal of heightfield is (-dx, 1, -dz); dot with Painter.LIGHT horizontal gives sun-facing slope.
        val facing = -(dx * light[0] + dz * light[2])
        val shade = 1f + (facing * 0.24f).coerceIn(-0.14f, 0.06f)
        return shade.coerceIn(0.84f, 1.06f)
    }

    /** Dedicated thin ripple overlay disc centered around the sculpture (`radius = 12 m`). */
    fun buildNearRippleDisc(
        radius: Float = RIPPLE_RADIUS,
        y: Float = -0.010f,
        segU: Int = 64,
        segR: Int = 6,
    ): PreparedMeshData {
        val pos = ArrayList<Vector3>((segU + 1) * (segR + 1))
        val uv = ArrayList<Vector2>((segU + 1) * (segR + 1))
        val idx = ArrayList<Int>(segU * segR * 6)
        for (ir in 0..segR) {
            val r = radius * (ir.toFloat() / segR)
            for (iu in 0..segU) {
                val ang = (iu.toFloat() / segU) * PI.toFloat() * 2f
                val x = cos(ang) * r
                val z = sin(ang) * r
                pos.add(Vector3(x, y, z))
                uv.add(Vector2(x / (radius * 2f) + 0.5f, 0.5f - z / (radius * 2f)))
            }
        }
        val stride = segU + 1
        for (ir in 0 until segR) {
            for (iu in 0 until segU) {
                val a = ir * stride + iu
                val b = a + 1
                val c = a + stride
                val d = c + 1
                idx.add(a); idx.add(c); idx.add(b)
                idx.add(b); idx.add(c); idx.add(d)
            }
        }
        return PreparedMeshData(
            model = MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = null),
            bounds = BoundingBox(Vector3(0f, y, 0f), Vector3(radius, 0.05f, radius)),
        )
    }

    /** Flat 3D quad facing `+Z` for fading the Xuan paper smoothly without panel cutouts. */
    fun buildPaperProxyQuad(widthM: Float, heightM: Float): PreparedMeshData {
        val hw = widthM * 0.5f
        val hh = heightM * 0.5f
        val pos = listOf(
            Vector3(-hw, -hh, 0f),
            Vector3(hw, -hh, 0f),
            Vector3(hw, hh, 0f),
            Vector3(-hw, hh, 0f),
        )
        // TextureResource UVs are bottom-up: v = 0 is bottom row, v = 1 is top row.
        val uv = listOf(
            Vector2(0f, 0f),
            Vector2(1f, 0f),
            Vector2(1f, 1f),
            Vector2(0f, 1f),
        )
        val idx = listOf(0, 1, 2, 0, 2, 3)
        return PreparedMeshData(
            model = MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = null),
            bounds = BoundingBox(Vector3.ZERO, Vector3(hw, hh, 0.02f)),
        )
    }

    /** Flat unit-radius horizontal quad used for the moving IW-82 wet-edge pigment wave ring. */
    fun buildWetRingQuad(y: Float = 0.015f): PreparedMeshData {
        val pos = listOf(Vector3(-1f, y, -1f), Vector3(1f, y, -1f), Vector3(1f, y, 1f), Vector3(-1f, y, 1f))
        val uv = listOf(Vector2(0f, 0f), Vector2(1f, 0f), Vector2(1f, 1f), Vector2(0f, 1f))
        val idx = listOf(0, 2, 1, 0, 3, 2)
        return PreparedMeshData(
            model = MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = null),
            bounds = BoundingBox(Vector3(0f, y, 0f), Vector3(1.1f, 0.05f, 1.1f)),
        )
    }

    /** Small soft vertical glow quad centred at origin for the IW-82 heart/eye first-colour spark. */
    fun buildHeartGlowQuad(radius: Float = 0.65f): PreparedMeshData {
        val pos = listOf(
            Vector3(-radius, -radius, 0f), Vector3(radius, -radius, 0f),
            Vector3(radius, radius, 0f), Vector3(-radius, radius, 0f),
        )
        val uv = listOf(Vector2(0f, 0f), Vector2(1f, 0f), Vector2(1f, 1f), Vector2(0f, 1f))
        val idx = listOf(0, 1, 2, 0, 2, 3)
        return PreparedMeshData(
            model = MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = null),
            bounds = BoundingBox(Vector3.ZERO, Vector3(radius, radius, 0.05f)),
        )
    }

    /**
     * Faint mirrored water reflection of the sculpture's main `PaintedBatch`, fading smoothly
     * with depth (`alpha = 0.18 * exp(-depth * 1.4)` -> invisible past `~1.8 m`).
     */
    fun buildFaintReflection(source: PaintedBatch, inkOnly: Boolean): PreparedMeshData? {
        val vc = source.positions.size / 3
        if (vc == 0 || source.indices.isEmpty()) return null
        val pos = ArrayList<Vector3>(vc)
        val uv = ArrayList<Vector2>(vc)
        val col = ArrayList<Color4>(vc)
        val src = if (inkOnly) source.inkColors else source.colors
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE

        for (i in 0 until vc) {
            val x = source.positions[i * 3]
            val sy = source.positions[i * 3 + 1]
            val z = source.positions[i * 3 + 2]
            val y = -sy * 0.88f - 0.03f
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
            pos.add(Vector3(x, y, z))
            uv.add(Vector2(0.5f, 0.5f))

            val depth = abs(y).coerceAtLeast(0f)
            val fade = (1f - (depth / 2.2f).coerceIn(0f, 1f)).let { it * it }
            // Broken horizontal wave-stroke bands so the subject reflects as painted ink ripples (IW-69 Point 5).
            val waveBreak = (0.45f + 0.55f * sin(depth * 14f + x * 2.2f)).coerceIn(0.15f, 1f)
            val alpha = (0.28f * exp(-depth * 1.05f).toFloat() * fade * waveBreak).coerceIn(0f, 0.28f)
            val r = src[i * 4] * 0.62f + 0.10f
            val g = src[i * 4 + 1] * 0.68f + 0.12f
            val b = src[i * 4 + 2] * 0.72f + 0.14f
            col.add(Color4(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f), alpha))
        }
        // Flip winding because Y is mirrored
        val idx = ArrayList<Int>(source.indices.size)
        var t = 0
        while (t + 2 < source.indices.size) {
            idx.add(source.indices[t])
            idx.add(source.indices[t + 2])
            idx.add(source.indices[t + 1])
            t += 3
        }
        return PreparedMeshData(
            model = MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col),
            bounds = BoundingBox(
                Vector3((minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f),
                Vector3(((maxX - minX) * 0.5f).coerceAtLeast(0.05f), ((maxY - minY) * 0.5f).coerceAtLeast(0.05f), ((maxZ - minZ) * 0.5f).coerceAtLeast(0.05f)),
            ),
        )
    }
}
