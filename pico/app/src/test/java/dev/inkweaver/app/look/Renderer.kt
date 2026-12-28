package dev.inkweaver.app.look

import dev.inkweaver.app.paint.WorldLight
import dev.inkweaver.app.paint.PaintTexture
import dev.inkweaver.app.paint.PaintedBatch
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** A picture in memory: three bytes per pixel, rows from the top. */
class Picture(val w: Int, val h: Int, val rgb: ByteArray = ByteArray(w * h * 3) { 90 }) {
    fun put(other: Picture, x: Int, y: Int) {
        for (row in 0 until other.h) System.arraycopy(other.rgb, row * other.w * 3, rgb, ((y + row) * w + x) * 3, other.w * 3)
    }
}

/**
 * The one software renderer for pictures of the app's own meshes: perspective, depth, skin, grain, see-through sheets.
 * Colours are linear, as the app's batches carry them.
 */
class Renderer(private val w: Int, private val h: Int, private val eye: FloatArray, target: FloatArray, fovDeg: Float) {
    private val lin = FloatArray(w * h * 3)
    private val depth = FloatArray(w * h) { Float.POSITIVE_INFINITY }
    private val f: FloatArray
    private val r: FloatArray
    private val u: FloatArray
    private val focal = (h * 0.5f) / tan(fovDeg * Math.PI.toFloat() / 360f)

    init {
        var x = target[0] - eye[0]; var y = target[1] - eye[1]; var z = target[2] - eye[2]
        val l = sqrt(x * x + y * y + z * z).coerceAtLeast(1e-6f)
        x /= l; y /= l; z /= l
        f = floatArrayOf(x, y, z)
        val rl = sqrt(x * x + z * z).coerceAtLeast(1e-6f)
        r = floatArrayOf(-z / rl, 0f, x / rl)
        u = floatArrayOf(r[1] * z - r[2] * y, r[2] * x - r[0] * z, r[0] * y - r[1] * x)
    }

    /** Sky from [top] through [horizon] down to the horizon line, [below] under it; all sRGB 0 to 1. */
    fun sky(top: FloatArray, horizon: FloatArray, below: FloatArray) {
        for (y in 0 until h) {
            // The height of this row's view ray.
            val v = (h * 0.5f - y - 0.5f) / focal
            val up = f[1] + u[1] * v
            val k = sqrt((up * 1.6f).coerceIn(0f, 1f))
            val c = FloatArray(3) { WorldLight.srgbToLinear(if (up < 0f) below[it] else horizon[it] + (top[it] - horizon[it]) * k) }
            for (x in 0 until w) c.copyInto(lin, (y * w + x) * 3)
        }
    }

    /** Upper-hemisphere sky texture and its distant disc, sampled along the camera rays. */
    internal fun panorama(image: Picture, offsetU: Float, light: FloatArray, disc: FloatArray, radius: Float) {
        val turn = 2f * PI.toFloat()
        val linear = FloatArray(256) { WorldLight.srgbToLinear(it / 255f) }
        val sphere = 140f // WorldSkyGround.SKY_RADIUS, also used for parallax on PICO.
        val eyeSquared = eye.sumOf { it.toDouble() * it }.toFloat()
        for (y in 0 until h) for (x in 0 until w) {
            val a = (x + 0.5f - w * 0.5f) / focal
            val b = (h * 0.5f - y - 0.5f) / focal
            val invLen = 1f / sqrt(1f + a * a + b * b)
            val dx = (f[0] + a * r[0] + b * u[0]) * invLen
            val dy = (f[1] + b * u[1]) * invLen
            val dz = (f[2] + a * r[2] + b * u[2]) * invLen
            val eyeRay = eye[0] * dx + eye[1] * dy + eye[2] * dz
            val hit = sqrt(sphere * sphere - eyeSquared + eyeRay * eyeRay) - eyeRay
            val tx = eye[0] + dx * hit; val ty = (eye[1] + dy * hit) / sphere; val tz = eye[2] + dz * hit
            val longitude = atan2(tz, tx) / turn - offsetU
            // Twice as high as an upper half is a whole sphere, down to the nadir.
            val whole = 2 * image.h >= image.w
            val elevation = asin(ty.coerceIn(if (whole) -1f else 0f, 1f))
            val ix = floor(longitude * image.w).toInt().mod(image.w)
            val iy = ((1f - elevation / (turn * 0.25f)) * if (whole) image.h / 2 else image.h).toInt().coerceIn(0, image.h - 1)
            val pixel = (iy * image.w + ix) * 3
            val dist = dev.inkweaver.app.paint.SkyCelestial.CELESTIAL_DIST
            val rayLight = dx * light[0] + dy * light[1] + dz * light[2]
            val plane = (dist - eye[0] * light[0] - eye[1] * light[1] - eye[2] * light[2]) / rayLight
            val ox = eye[0] + plane * dx - light[0] * dist
            val oy = eye[1] + plane * dy - light[1] * dist
            val oz = eye[2] + plane * dz - light[2] * dist
            val d = sqrt(ox * ox + oy * oy + oz * oz) / dist
            val glow = if (rayLight > 0f) 1f - dev.inkweaver.app.paint.Painter.step(radius * 0.84f, radius * 1.17f, d) else 0f
            val out = (y * w + x) * 3
            for (k in 0..2) {
                val sky = linear[image.rgb[pixel + k].toInt() and 255]
                lin[out + k] = sky + (disc[k] - sky) * glow
            }
        }
    }

    /** [texture] gives linear r, g, b, a at u, v; without one the vertex colours stand alone. */
    fun draw(b: PaintedBatch, texture: ((Float, Float, FloatArray) -> Unit)?) {
        val p = b.positions
        val n = p.size / 3
        val sx = FloatArray(n); val sy = FloatArray(n); val sz = FloatArray(n)
        for (i in 0 until n) {
            val dx = p[i * 3] - eye[0]; val dy = p[i * 3 + 1] - eye[1]; val dz = p[i * 3 + 2] - eye[2]
            val z = dx * f[0] + dy * f[1] + dz * f[2]
            sz[i] = z
            if (z > NEAR) {
                sx[i] = w * 0.5f + (dx * r[0] + dy * r[1] + dz * r[2]) / z * focal
                sy[i] = h * 0.5f - (dx * u[0] + dy * u[1] + dz * u[2]) / z * focal
            }
        }
        val idx = b.indices
        val order = (0 until idx.size / 3).let { all ->
            if (!b.transparent) all.toList() else all.sortedByDescending { sz[idx[it * 3]] + sz[idx[it * 3 + 1]] + sz[idx[it * 3 + 2]] }
        }
        val tex = FloatArray(4)
        val c = b.colors
        for (t in order) {
            val i0 = idx[t * 3]; val i1 = idx[t * 3 + 1]; val i2 = idx[t * 3 + 2]
            if (sz[i0] <= NEAR || sz[i1] <= NEAR || sz[i2] <= NEAR) continue
            val x0 = sx[i0]; val y0 = sy[i0]; val x1 = sx[i1]; val y1 = sy[i1]; val x2 = sx[i2]; val y2 = sy[i2]
            val area = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0)
            // The screen's y points down, so a front face has a negative area here.
            if (area == 0f || (!b.twoSided && area > 0f)) continue
            val left = max(0, floor(min(x0, min(x1, x2))).toInt()); val right = min(w - 1, ceil(max(x0, max(x1, x2))).toInt())
            val high = max(0, floor(min(y0, min(y1, y2))).toInt()); val low = min(h - 1, ceil(max(y0, max(y1, y2))).toInt())
            val q0 = 1f / sz[i0]; val q1 = 1f / sz[i1]; val q2 = 1f / sz[i2]
            val inv = 1f / area
            for (py in high..low) for (px in left..right) {
                val qx = px + 0.5f; val qy = py + 0.5f
                var a = ((x1 - qx) * (y2 - qy) - (y1 - qy) * (x2 - qx)) * inv
                var d = ((x2 - qx) * (y0 - qy) - (y2 - qy) * (x0 - qx)) * inv
                var e = 1f - a - d
                if (a < -1e-5f || d < -1e-5f || e < -1e-5f) continue
                val z = 1f / (a * q0 + d * q1 + e * q2)
                val cell = py * w + px
                if (z >= depth[cell]) continue
                a *= q0 * z; d *= q1 * z; e *= q2 * z
                var cr = a * c[i0 * 4] + d * c[i1 * 4] + e * c[i2 * 4]
                var cg = a * c[i0 * 4 + 1] + d * c[i1 * 4 + 1] + e * c[i2 * 4 + 1]
                var cb = a * c[i0 * 4 + 2] + d * c[i1 * 4 + 2] + e * c[i2 * 4 + 2]
                var alpha = a * c[i0 * 4 + 3] + d * c[i1 * 4 + 3] + e * c[i2 * 4 + 3]
                if (texture != null) {
                    texture(a * b.uvs[i0 * 2] + d * b.uvs[i1 * 2] + e * b.uvs[i2 * 2], a * b.uvs[i0 * 2 + 1] + d * b.uvs[i1 * 2 + 1] + e * b.uvs[i2 * 2 + 1], tex)
                    cr *= tex[0]; cg *= tex[1]; cb *= tex[2]; alpha *= tex[3]
                }
                val o = cell * 3
                val k = if (b.transparent) alpha.coerceIn(0f, 1f) else 1f
                lin[o] += (cr - lin[o]) * k; lin[o + 1] += (cg - lin[o + 1]) * k; lin[o + 2] += (cb - lin[o + 2]) * k
                if (!b.transparent) depth[cell] = z
            }
        }
    }

    fun picture() = Picture(w, h, ByteArray(w * h * 3) { (WorldLight.linearToSrgb(lin[it]) * 255f + 0.5f).toInt().coerceIn(0, 255).toByte() })

    private companion object {
        const val NEAR = 0.05f
    }
}

/**
 * Stand-ins for the see-through sheets and the grain, whose real pictures are Android bitmaps. They show place, size and
 * colour, not the brush.
 */
fun sheetTexture(kind: PaintTexture): ((Float, Float, FloatArray) -> Unit)? {
    if (kind == PaintTexture.SOLID) return null
    val grain = WorldLight.srgbToLinear(WorldLight.GRAIN_MEAN_SRGB)
    if (kind == PaintTexture.GRAIN || kind == PaintTexture.SKIN) return { _, _, out -> out[0] = grain; out[1] = grain; out[2] = grain; out[3] = 1f }
    return { x, y, out ->
        val px = x * 2f - 1f; val py = y * 2f - 1f
        val round = (1f - (px * px + py * py)).coerceIn(0f, 1f)
        out[0] = 1f; out[1] = 1f; out[2] = 1f
        out[3] = if (kind == PaintTexture.MIST) round * 0.6f else if (sin(px * 22f + py * 6f) > 0f) min(1f, round * 3f) else 0f
    }
}

fun writePng(file: File, picture: Picture) {
    val data = ByteArrayOutputStream()
    DeflaterOutputStream(data, Deflater(Deflater.BEST_SPEED)).use { z ->
        for (y in 0 until picture.h) { z.write(0); z.write(picture.rgb, y * picture.w * 3, picture.w * 3) }
    }
    val out = DataOutputStream(file.outputStream().buffered())
    fun chunk(tag: String, body: ByteArray) {
        val bytes = tag.toByteArray() + body
        out.writeInt(body.size); out.write(bytes)
        out.writeInt(CRC32().apply { update(bytes) }.value.toInt())
    }
    out.write(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))
    val head = ByteArrayOutputStream()
    DataOutputStream(head).apply { writeInt(picture.w); writeInt(picture.h); write(byteArrayOf(8, 2, 0, 0, 0)) }
    chunk("IHDR", head.toByteArray()); chunk("IDAT", data.toByteArray()); chunk("IEND", ByteArray(0))
    out.close()
}
