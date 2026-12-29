package dev.inkweaver.app.touch

import dev.inkweaver.app.form.P3
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.PaintTexture
import dev.inkweaver.app.paint.PaintedBatch
import dev.inkweaver.app.paint.Painter
import java.io.DataInputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The generic hand of the WebXR input profiles (MIT, see docs/third-party.md), skinned on 26 joint positions.
 * Written by tools/art/hand_mesh.py; joint and vertex numbers are its.
 */
internal object HandModel {
    private val light = P3(-0.38f, 0.85f, 0.36f).unit()!!
    private val ink = P3(0.095f, 0.061f, 0.046f)
    /** A pale warm yellow with a brown line, chosen by the owner. Given as sRGB, kept as linear colour. */
    private val tone = linear(0xF7E0AD)
    private val edge = linear(0x805C33)
    private const val SEE = 0.62f
    /** How much less the skin lets through where it turns away from the eyes. */
    private const val RIM = 0.10f
    private const val EDGE_SEE = 0.75f
    private const val OUTLINE = 0.022f
    private const val FADE_M = 0.055f

    private fun linear(hex: Int) = Painter.rgb(hex).let { P3(Painter.linear(it[0]), Painter.linear(it[1]), Painter.linear(it[2])) }

    /** The skin as it was modelled. */
    internal class Rest(
        val vertices: FloatArray, val bones: IntArray, val weights: FloatArray, val faces: IntArray,
        val joints: List<P3>, val axes: List<P3>,
    ) {
        val count = vertices.size / 3
        val width = (joints[HandJoint.LITTLE_PROXIMAL.ordinal] - joints[HandJoint.INDEX_PROXIMAL.ordinal]).length()
        val frames = FloatArray(26 * STRIDE)
        /** Every vertex along, out of the back of and beside each of its four bones. */
        val local = FloatArray(count * 12)
        /** 0 at the open end behind the wrist, 1 from a little before it. */
        val fade: FloatArray

        init {
            val forward = requireNotNull(handFrame(HandSide.RIGHT, joints)) { "hand file" }.forward
            val wrist = joints[HandJoint.WRIST.ordinal]
            val along = FloatArray(count) {
                (P3(vertices[it * 3], vertices[it * 3 + 1], vertices[it * 3 + 2]) - wrist).dot(forward)
            }
            val end = along.min()
            fade = FloatArray(count) {
                val t = ((along[it] - end) / FADE_M).coerceIn(0f, 1f)
                t * t * (3f - 2f * t)
            }
        }

        /** The skin's frames depend on which hand it is, so they are taken for its own side. */
        fun bind(hand: HandSide) = apply {
            frames(hand, joints, frames)
            for (v in 0 until count) for (k in 0..3) {
                val f = bones[v * 4 + k] * STRIDE
                val x = vertices[v * 3] - frames[f]
                val y = vertices[v * 3 + 1] - frames[f + 1]
                val z = vertices[v * 3 + 2] - frames[f + 2]
                for (axis in 0..2) {
                    local[v * 12 + k * 3 + axis] =
                        x * frames[f + 3 + axis * 3] + y * frames[f + 4 + axis * 3] + z * frames[f + 5 + axis * 3]
                }
            }
        }
    }

    private val rests: List<Rest> by lazy {
        val stream = requireNotNull(HandModel::class.java.getResourceAsStream("/hand/hands.bin")) { "no hand file" }
        DataInputStream(stream.buffered()).use { data ->
            // The file holds the right hand first; the list goes by HandSide, left first.
            val right = read(data).bind(HandSide.RIGHT)
            listOf(read(data).bind(HandSide.LEFT), right)
        }
    }

    internal fun rest(side: HandSide) = rests[side.ordinal]

    private fun read(data: DataInputStream): Rest {
        val count = data.readInt()
        val triangles = data.readInt()
        val vertices = FloatArray(count * 3) { data.readFloat() }
        val bones = IntArray(count * 4)
        val weights = FloatArray(count * 4)
        for (v in 0 until count) {
            for (k in 0..3) bones[v * 4 + k] = data.readByte().toInt()
            for (k in 0..3) weights[v * 4 + k] = data.readFloat()
        }
        val faces = IntArray(triangles * 3) { data.readShort().toInt() }
        fun point() = P3(data.readFloat(), data.readFloat(), data.readFloat())
        val joints = List(26) { point() }
        return Rest(vertices, bones, weights, faces, joints, List(26 * 3) { point() })
    }

    /** Origin, along, up (out of the back), beside and length of the bone that starts at each joint. */
    private const val STRIDE = 13

    private fun frames(side: HandSide, joints: List<P3>, out: FloatArray) {
        val hand = handFrame(side, joints)!!
        fun put(joint: Int, along: P3, up: P3, length: Float) {
            val o = joints[joint]
            val beside = along.cross(up)
            val f = joint * STRIDE
            out[f] = o.x; out[f + 1] = o.y; out[f + 2] = o.z
            out[f + 3] = along.x; out[f + 4] = along.y; out[f + 5] = along.z
            out[f + 6] = up.x; out[f + 7] = up.y; out[f + 8] = up.z
            out[f + 9] = beside.x; out[f + 10] = beside.y; out[f + 11] = beside.z
            out[f + 12] = length
        }
        val back = hand.normal * -1f
        put(HandJoint.WRIST.ordinal, hand.forward, back, 0f)
        for (chain in FINGER_CHAINS) {
            var along = hand.forward
            var up = back
            for ((k, joint) in chain.withIndex()) {
                val bone = if (k + 1 < chain.size) joints[chain[k + 1]] - joints[joint] else null
                val next = bone?.unit() ?: along
                // Carried from bone to bone by the smallest turn, so that a finger bent right round does not flip.
                val cos = along.dot(next)
                if (cos > -0.99f) {
                    val about = along.cross(next)
                    up = up * cos + about.cross(up) + about * (about.dot(up) / (1f + cos))
                }
                up = up.reject(next).unit() ?: back.reject(next).unit() ?: hand.across.reject(next).unit()!!
                along = next
                put(joint, along, up, bone?.length() ?: 0f)
            }
        }
    }

    /**
     * One hand's skin, moved in place: the same batch every time. Three layers of the surface are drawn in turn:
     * depth alone, so that only the front of the see-through hand is coloured; the colour; and, turned inside out
     * and a little larger, the darker outline.
     */
    class Skin {
        private var side: HandSide? = null
        private var batch: PaintedBatch? = null
        private val frames = FloatArray(26 * STRIDE)
        private var normals = FloatArray(0)

        /** [eyes] is where the skin is seen from; without it there is no rim. */
        fun mesh(pose: HandPose, eyes: P3? = null): PaintedBatch {
            val rest = rest(pose.side)
            val out = batch?.takeIf { side == pose.side } ?: empty(rest).also {
                batch = it
                side = pose.side
                normals = FloatArray(rest.count * 3)
            }
            frames(pose.side, pose.joints, frames)
            val width = (pose.joints[HandJoint.LITTLE_PROXIMAL.ordinal] - pose.joints[HandJoint.INDEX_PROXIMAL.ordinal]).length()
            val wide = width / rest.width
            val p = out.positions
            for (v in 0 until rest.count) {
                var x = 0f
                var y = 0f
                var z = 0f
                for (k in 0..3) {
                    val weight = rest.weights[v * 4 + k]
                    if (weight == 0f) continue
                    val f = rest.bones[v * 4 + k] * STRIDE
                    val modelled = rest.frames[f + 12]
                    val long = if (modelled > 0f) frames[f + 12] / modelled else wide
                    val a = rest.local[v * 12 + k * 3] * long
                    val b = rest.local[v * 12 + k * 3 + 1] * wide
                    val c = rest.local[v * 12 + k * 3 + 2] * wide
                    x += weight * (frames[f] + frames[f + 3] * a + frames[f + 6] * b + frames[f + 9] * c)
                    y += weight * (frames[f + 1] + frames[f + 4] * a + frames[f + 7] * b + frames[f + 10] * c)
                    z += weight * (frames[f + 2] + frames[f + 5] * a + frames[f + 8] * b + frames[f + 11] * c)
                }
                p[v * 3] = x
                p[v * 3 + 1] = y
                p[v * 3 + 2] = z
            }
            normals(rest, p)
            val colors = out.colors
            for (v in 0 until rest.count) {
                val i = v * 3
                val wash = 0.80f + 0.20f * ((normals[i] * light.x + normals[i + 1] * light.y + normals[i + 2] * light.z) * 0.5f + 0.5f)
                val rim = if (eyes == null) 0f else {
                    val x = eyes.x - p[i]
                    val y = eyes.y - p[i + 1]
                    val z = eyes.z - p[i + 2]
                    val far = sqrt(x * x + y * y + z * z).coerceAtLeast(1e-6f)
                    val turned = 1f - abs(normals[i] * x + normals[i + 1] * y + normals[i + 2] * z) / far
                    turned.coerceIn(0f, 1f).let { it * it }
                }
                val alpha = (SEE + RIM * rim) * rest.fade[v]
                set(colors, v, tone, wash, 0f)
                set(colors, v + rest.count, tone, wash, alpha)
                set(colors, v + rest.count * 2, edge, 1f, EDGE_SEE * rest.fade[v])
                for (axis in 0..2) {
                    p[rest.count * 3 + i + axis] = p[i + axis]
                    p[rest.count * 6 + i + axis] = p[i + axis] + normals[i + axis] * width * OUTLINE
                }
            }
            return out
        }

        private fun set(colors: FloatArray, i: Int, pigment: P3, wash: Float, alpha: Float) {
            colors[i * 4] = pigment.x * wash
            colors[i * 4 + 1] = pigment.y * wash
            colors[i * 4 + 2] = pigment.z * wash
            colors[i * 4 + 3] = alpha
        }

        private fun normals(rest: Rest, p: FloatArray) {
            normals.fill(0f)
            val faces = rest.faces
            for (i in faces.indices step 3) {
                val a = faces[i] * 3
                val b = faces[i + 1] * 3
                val c = faces[i + 2] * 3
                val ux = p[b] - p[a]
                val uy = p[b + 1] - p[a + 1]
                val uz = p[b + 2] - p[a + 2]
                val vx = p[c] - p[a]
                val vy = p[c + 1] - p[a + 1]
                val vz = p[c + 2] - p[a + 2]
                val x = uy * vz - uz * vy
                val y = uz * vx - ux * vz
                val z = ux * vy - uy * vx
                for (j in 0..2) {
                    val n = faces[i + j] * 3
                    normals[n] += x
                    normals[n + 1] += y
                    normals[n + 2] += z
                }
            }
            for (n in normals.indices step 3) {
                val length = sqrt(normals[n] * normals[n] + normals[n + 1] * normals[n + 1] + normals[n + 2] * normals[n + 2])
                if (length > 0f) for (axis in 0..2) normals[n + axis] /= length
            }
        }

        private fun empty(rest: Rest): PaintedBatch {
            val faces = rest.faces
            // The outline layer is wound the other way, so that only its far side shows, round the silhouette.
            val indices = IntArray(faces.size * 3) {
                val layer = it / faces.size
                val i = it % faces.size
                val corner = i % 3
                val from = if (layer < 2 || corner == 0) i else i + if (corner == 1) 1 else -1
                faces[from] + layer * rest.count
            }
            val count = rest.count * 3
            return PaintedBatch(
                PaintTexture.SOLID, PaintLayer.SCULPTURE, FloatArray(count * 3), FloatArray(count * 2),
                FloatArray(count * 4), FloatArray(0), indices, transparent = true,
            )
        }
    }

    /** Triangles of one layer of the surface. */
    internal val skinTriangles get() = rest(HandSide.RIGHT).faces.size / 3

    fun mesh(pose: HandPose, eyes: P3? = null): PaintedBatch = Skin().mesh(pose, eyes)

    /** The shaft passes through the pinch midpoint. Tapered bristles point toward the writing surface. */
    /** Where the brush in this hand ends. */
    fun brushTip(pose: HandPose, long: Float = 1f): P3 {
        val frame = handFrame(pose.side, pose.joints)!!
        return pose.pinchPoint + brushAxis(pose, frame) * (BRUSH_TIP * frame.width * long)
    }

    /**
     * The hand with the brush, turned about the shaft until the arm comes in from the right of the person at [eyes]:
     * the thumb then lies over the shaft and the fingers close behind it. The brush itself does not move.
     */
    fun fingersOver(pose: HandPose, eyes: P3): HandPose {
        val grip = pose.pinchPoint
        val axis = (brushTip(pose) - grip).unit() ?: return pose
        val seen = (eyes - grip).let { it - axis * it.dot(axis) }.unit() ?: return pose
        // Beside the shaft as the person sees it, on the side of their right hand.
        val beside = axis.cross(seen).let { if (it.x * seen.z - it.z * seen.x >= 0f) it else it * -1f }
        val arm = (pose[HandJoint.WRIST] - grip).let { it - axis * it.dot(axis) }.unit() ?: return pose
        val to = (seen * ARM_BEFORE + beside * sqrt(1f - ARM_BEFORE * ARM_BEFORE)).unit() ?: return pose
        val c = arm.dot(to)
        val s = arm.cross(to).dot(axis)
        fun turned(v: P3) = v * c + axis.cross(v) * s + axis * (axis.dot(v) * (1f - c))
        // The palm's way goes round with the joints: the brush's way is taken from both.
        return pose.copy(joints = pose.joints.map { grip + turned(it - grip) }, palmNormal = turned(pose.palmNormal))
    }

    /** The handle rises out past the thumb while the bristles lean into the writing surface. */
    private fun brushAxis(pose: HandPose, frame: HandFrame) =
        (pose.palmNormal + frame.forward * 0.56f + frame.across * 0.65f).unit()!!

    const val BRUSH_TIP = 1.16f
    /** How far the arm comes towards the person rather than from the side: a cosine. */
    private const val ARM_BEFORE = 0.42f
    /** The handle's end, as far the other way from where it is held. */
    const val BRUSH_END = 1.65f

    fun brush(pose: HandPose, long: Float = 1f): PaintedBatch {
        val frame = handFrame(pose.side, pose.joints)!!
        val axis = brushAxis(pose, frame)
        return brushAlong(pose.pinchPoint, axis, frame.across.reject(axis).unit()!!, frame.width * long)
    }

    /** A brush held at [center] by a hand [w] wide: [axis] runs from the handle to the hairs, [across] square to it. */
    fun brushAlong(center: P3, axis: P3, across: P3, w: Float): PaintedBatch {
        val depth = axis.cross(across)
        val points = mutableListOf<P3>()
        val colors = mutableListOf<P3>()
        val faces = mutableListOf<Int>()
        val bamboo = P3(0.53f, 0.30f, 0.12f)
        val collar = P3(0.24f, 0.28f, 0.17f)
        val hair = P3(0.09f, 0.075f, 0.07f)
        val stations = listOf(
            Triple(-BRUSH_END, 0.033f, bamboo), Triple(-1.58f, 0.059f, bamboo),
            Triple(0.57f, 0.062f, bamboo), Triple(0.59f, 0.072f, collar),
            Triple(0.73f, 0.069f, collar), Triple(0.75f, 0.074f, hair),
            Triple(0.92f, 0.055f, hair), Triple(BRUSH_TIP, 0.007f, ink),
        )
        val sides = 10
        for ((row, station) in stations.withIndex()) {
            val (along, radius, pigment) = station
            for (i in 0 until sides) {
                val angle = (2.0 * PI * i / sides).toFloat()
                val radial = across * cos(angle) + depth * sin(angle)
                points += center + axis * (along * w) + radial * (radius * w)
                colors += pigment * (0.88f + 0.12f * radial.dot(light))
                val a = row * sides + i
                val b = row * sides + (i + 1) % sides
                if (row > 0) faces.addAll(listOf(a - sides, b - sides, b, a - sides, b, a))
            }
        }
        val last = points.size - sides
        for (i in 1 until sides - 1) faces.addAll(listOf(0, i + 1, i, last, last + i, last + i + 1))
        return batch(points, FloatArray(points.size * 4).also { rgba ->
            colors.forEachIndexed { i, pigment -> setColor(rgba, i, pigment) }
        }, faces.toIntArray())
    }

    private fun batch(points: List<P3>, colors: FloatArray, indices: IntArray): PaintedBatch {
        val positions = FloatArray(points.size * 3)
        points.forEachIndexed { i, p ->
            positions[i * 3] = p.x
            positions[i * 3 + 1] = p.y
            positions[i * 3 + 2] = p.z
        }
        return PaintedBatch(PaintTexture.SOLID, PaintLayer.SCULPTURE, positions, FloatArray(points.size * 2), colors, FloatArray(0), indices)
    }

    private fun setColor(colors: FloatArray, i: Int, pigment: P3) {
        colors[i * 4] = pigment.x
        colors[i * 4 + 1] = pigment.y
        colors[i * 4 + 2] = pigment.z
        colors[i * 4 + 3] = 1f
    }
}
