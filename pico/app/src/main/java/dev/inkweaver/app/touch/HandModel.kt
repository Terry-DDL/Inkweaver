package dev.inkweaver.app.touch

import dev.inkweaver.app.form.P3
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.PaintTexture
import dev.inkweaver.app.paint.PaintedBatch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A single watertight control cage. The finger loops share palm edges before subdivision. */
internal object HandModel {
    private val zero = P3(0f, 0f, 0f)
    private val light = P3(-0.38f, 0.85f, 0.36f).unit()!!
    private val ink = P3(0.095f, 0.061f, 0.046f)
    private val template = HandPose.fromPointer(HandRay(zero, P3(0f, 0f, -1f)), 0.5f, false)!!
    private val surface = mutableListOf<IntArray>().let { faces -> Subdivision(cage(template, faces).size, faces) }
    // The first two ten-vertex bands belong to the cloth. Subdivide the dye with the geometry.
    private val cloth = surface.smooth(List(surface.cageSize) { i -> P3(if (i < 20) 1f else 0f, 0f, 0f) })
    internal val skinTriangles get() = surface.indices.size / 3
    private val inkIndices = IntArray(surface.indices.size) { i ->
        val slot = i % 3
        surface.vertexCount + surface.indices[if (slot == 0) i else i + if (slot == 1) 1 else -1]
    }
    private val indices = surface.indices + inkIndices

    fun mesh(pose: HandPose): PaintedBatch {
        val skin = surface.smooth(cage(pose))
        val normals = normals(skin, surface.indices)
        val width = (pose.joints[22] - pose.joints[7]).length()
        val rim = skin.indices.map { skin[it] + normals[it] * (width * 0.010f) }
        val colors = FloatArray(skin.size * 8)
        for (i in skin.indices) {
            val wash = 0.72f + 0.28f * (normals[i].dot(light) * 0.5f + 0.5f)
            val pigment = mix(P3(0.88f, 0.65f, 0.49f), P3(0.75f, 0.76f, 0.65f), cloth[i].x)
            setColor(colors, i, pigment * wash)
            setColor(colors, i + skin.size, ink)
        }
        return batch(skin + rim, colors, indices)
    }

    /** The shaft passes through the pinch midpoint. Tapered bristles point toward the writing surface. */
    /** Where the brush in this hand ends. */
    fun brushTip(pose: HandPose, long: Float = 1f): P3 {
        val frame = handFrame(pose.side, pose.joints)!!
        return pose.pinchPoint + brushAxis(pose, frame) * (BRUSH_TIP * frame.width * long)
    }

    /** The handle rises out past the thumb while the bristles lean into the writing surface. */
    private fun brushAxis(pose: HandPose, frame: HandFrame) =
        (pose.palmNormal + frame.forward * 0.56f + frame.across * 0.65f).unit()!!

    const val BRUSH_TIP = 1.16f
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

    private fun cage(pose: HandPose, faces: MutableList<IntArray>? = null): List<P3> {
        val joints = pose.joints
        val frame = handFrame(pose.side, joints)!!
        val (forward, across, _, width) = frame
        // This geometric normal gives the same winding on both hands.
        val height = forward.cross(across)
        val wrist = joints[1]
        val palm = joints[0]
        val knuckles = FINGER_KNUCKLES.map(joints::get)
        val points = mutableListOf<P3>()
        fun point(value: P3) = points.size.also { points += value }
        fun face(vararg corners: Int) { faces?.add(corners) }
        fun join(a: List<Int>, b: List<Int>, skip: Int = -1) {
            for (i in a.indices) {
                if (i == skip) continue
                val next = (i + 1) % a.size
                face(a[i], b[i], b[next], a[next])
            }
        }
        fun ring(edge: List<P3>, thickness: Float): List<Int> =
            edge.map { point(it + height * thickness) } + edge.asReversed().map { point(it - height * thickness) }

        fun straight(center: P3, span: Float) = List(5) { i -> center + across * ((i / 4f - 0.5f) * span) }
        val cuff = ring(straight(wrist - forward * (width * 0.98f), width * 1.44f), width * 0.43f)
        val sleeve = ring(straight(wrist - forward * (width * 0.12f), width * 1.18f), width * 0.30f)
        val wristRing = ring(straight(wrist, width * 0.89f), width * 0.23f)
        val mid = ring(straight(palm, width * 1.24f), width * 0.34f)
        val borders = listOf(knuckles[0] - (knuckles[1] - knuckles[0]) * 0.57f) +
            knuckles.zipWithNext { a, b -> mix(a, b, 0.5f) } +
            listOf(knuckles[3] + (knuckles[3] - knuckles[2]) * 0.55f)
        val end = ring(borders, width * 0.22f)
        for (i in 0..3) face(cuff[i], cuff[i + 1], cuff[8 - i], cuff[9 - i])
        join(cuff, sleeve)
        join(sleeve, wristRing)
        join(wristRing, mid, skip = 9)
        join(mid, end)

        fun digit(socket: List<Int>, path: List<P3>, radii: List<Float>) {
            var previous = socket
            var previousCenter = average(socket.map(points::get))
            var up = (points[socket[2]] + points[socket[3]] - points[socket[0]] - points[socket[1]]).unit() ?: height
            for (i in path.indices) {
                val center = path[i]
                val along = (center - previousCenter).unit() ?: forward
                val next = path.getOrNull(i + 1)?.let { (it - center).unit() } ?: along
                val tangent = (along + next).unit() ?: along
                up = up.reject(tangent).unit() ?: height.reject(tangent).unit()
                    ?: across.reject(tangent).unit()!!
                val side = up.cross(tangent)
                val radius = width * radii[i]
                val a = side * radius
                val b = up * radius
                val ring = listOf(point(center - a - b), point(center + a - b), point(center + a + b), point(center - a + b))
                // The socket is ordered outward. Reverse the bridge's first edge to keep shared winding.
                for (j in 0..3) {
                    val k = (j + 1) % 4
                    face(previous[j], previous[k], ring[k], ring[j])
                }
                previous = ring
                previousCenter = center
            }
            face(*previous.toIntArray())
        }

        digit(
            listOf(wristRing[9], mid[9], mid[0], wristRing[0]),
            listOf(mix(joints[2], joints[3], 0.52f), joints[3], joints[4], joints[5]),
            listOf(0.27f, 0.24f, 0.20f, 0.11f),
        )
        for ((i, knuckle) in FINGER_KNUCKLES.withIndex()) {
            val taper = if (i == 3) 0.82f else 1f
            digit(
                listOf(end[i + 1], end[i], end[9 - i], end[8 - i]),
                listOf(
                    mix(joints[knuckle], joints[knuckle + 1], 0.29f),
                    joints[knuckle + 1], joints[knuckle + 2], joints[knuckle + 3],
                ),
                listOf(0.177f, 0.158f, 0.138f, 0.079f).map { it * taper },
            )
        }
        return points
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

    private fun normals(points: List<P3>, indices: IntArray): List<P3> {
        val sum = Array(points.size) { zero }
        for (i in indices.indices step 3) {
            val a = indices[i]
            val b = indices[i + 1]
            val c = indices[i + 2]
            val normal = (points[b] - points[a]).cross(points[c] - points[a])
            sum[a] = sum[a] + normal
            sum[b] = sum[b] + normal
            sum[c] = sum[c] + normal
        }
        return sum.map { it.unit() ?: UP }
    }

    private fun average(points: List<P3>) = points.fold(zero) { sum, p -> sum + p } * (1f / points.size)

    /** One Catmull–Clark step on the same cage for every pose. Each welded edge gets one vertex. */
    private class Subdivision(val cageSize: Int, private val faces: List<IntArray>) {
        private class Edge(val a: Int, val b: Int, val firstFace: Int, var secondFace: Int = -1)

        private val edges = mutableListOf<Edge>()
        private val faceEdges: List<List<Int>>
        private val aroundFaces = List(cageSize) { mutableListOf<Int>() }
        private val aroundEdges = List(cageSize) { mutableListOf<Int>() }
        val indices: IntArray
        val vertexCount get() = cageSize + faces.size + edges.size

        init {
            val byEnds = mutableMapOf<Pair<Int, Int>, Int>()
            faceEdges = faces.mapIndexed { face, corners ->
                corners.indices.map { i ->
                    val a = corners[i]
                    val b = corners[(i + 1) % corners.size]
                    aroundFaces[a] += face
                    val key = minOf(a, b) to maxOf(a, b)
                    val existing = byEnds[key]
                    if (existing == null) {
                        val next = edges.size
                        byEnds[key] = next
                        edges += Edge(a, b, face)
                        aroundEdges[a] += next
                        aroundEdges[b] += next
                        next
                    } else {
                        val edge = edges[existing]
                        check(edge.secondFace == -1 && edge.a == b && edge.b == a)
                        edge.secondFace = face
                        existing
                    }
                }
            }
            check(edges.all { it.secondFace >= 0 })
            val triangles = mutableListOf<Int>()
            for ((f, corners) in faces.withIndex()) {
                for (i in corners.indices) {
                    val before = (i + corners.size - 1) % corners.size
                    val e0 = cageSize + faces.size + faceEdges[f][i]
                    val e1 = cageSize + faces.size + faceEdges[f][before]
                    triangles.addAll(listOf(corners[i], e0, cageSize + f, corners[i], cageSize + f, e1))
                }
            }
            indices = triangles.toIntArray()
        }

        fun smooth(points: List<P3>): List<P3> {
            val centers = faces.map { face -> average(face.map(points::get)) }
            val edgeCenters = edges.map { mix(points[it.a], points[it.b], 0.5f) }
            val corners = points.indices.map { i ->
                val n = aroundFaces[i].size
                val f = average(aroundFaces[i].map(centers::get))
                val r = average(aroundEdges[i].map(edgeCenters::get))
                (f + r * 2f + points[i] * (n - 3f)) * (1f / n)
            }
            return corners + centers + edges.mapIndexed { i, edge ->
                mix(edgeCenters[i], mix(centers[edge.firstFace], centers[edge.secondFace], 0.5f), 0.5f)
            }
        }
    }
}
