package dev.inkweaver.app.touch

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.paint.PaintedBatch
import java.io.File
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class HandShapeTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val shapes = listOf(
        "rest" to HandShape.REST, "point" to HandShape.POINT, "open" to HandShape.OPEN,
        "brush" to HandShape.BRUSH, "pinch" to HandShape.PINCH, "palmup" to HandShape.PALM_UP,
    )

    private fun pose(shape: HandShape, side: HandSide, random: Random, pressed: Boolean = false): HandPose {
        val ray = HandRay(P3(0f, 1.6f, 0f), P3(random.nextFloat() - 0.5f, random.nextFloat() * 0.6f - 0.3f, -1f).unit()!!)
        return HandPose.fromPointer(ray, 0.3f + random.nextFloat(), pressed, side, shape = shape)!!
    }

    private fun skin(batch: PaintedBatch) = List(batch.positions.size / 9) {
        P3(batch.positions[it * 3], batch.positions[it * 3 + 1], batch.positions[it * 3 + 2])
    }

    private fun toBone(p: P3, a: P3, b: P3): Float {
        val ab = b - a
        val t = ((p - a).dot(ab) / ab.dot(ab)).coerceIn(0f, 1f)
        return (p - (a + ab * t)).length()
    }

    @Test fun theSkinEndsAtEveryFingerTipOfAnyShapeBetweenTwo() {
        val random = Random(TestSeed.value)
        repeat(80) {
            val side = HandSide.entries.random(random)
            val shape = shapes.random(random).second.blend(shapes.random(random).second, random.nextFloat())
            val pose = pose(shape, side, random)
            val points = skin(HandModel.mesh(pose))
            for (chain in FINGER_CHAINS) {
                val tip = pose.joints[chain.last()]
                val along = (tip - pose.joints[chain[chain.size - 2]]).unit()!!
                val rest = HandModel.rest(side)
                val near = points.filterIndexed { v, _ ->
                    (0..3).sumOf { k -> if (rest.bones[v * 4 + k] in chain.takeLast(2)) rest.weights[v * 4 + k].toDouble() else 0.0 } > 0.5
                }
                val reach = near.maxOf { (it - tip).dot(along) }
                assertTrue("seed ${TestSeed.value} reach $reach", reach in -0.004f..0.003f)
            }
        }
    }

    @Test fun theFingerTipAndTheBrushTipAreWhereThePointerSays() {
        val random = Random(TestSeed.value)
        repeat(40) {
            val from = P3(0f, 1.6f, 0f)
            val way = P3(random.nextFloat() - 0.5f, random.nextFloat() - 0.5f, -1f).unit()!!
            for (side in HandSide.entries) {
                val point = HandPose.fromPointer(HandRay(from, way), 0.8f, false, side)!!
                assertTrue((point[HandJoint.INDEX_TIP] - (from + way * 0.8f)).length() < 1e-4f)
                val press = HandPose.fromPointer(HandRay(from, way), 0.8f, true, side)!!
                assertTrue((press.pinchPoint - (from + way * 0.8f)).length() < 1e-4f)
                val tip = HandModel.brushTip(press)
                val brush = HandModel.brush(press)
                assertTrue((0 until brush.positions.size / 3).minOf { i ->
                    (P3(brush.positions[i * 3], brush.positions[i * 3 + 1], brush.positions[i * 3 + 2]) - tip).length()
                } < 0.004f)
            }
        }
    }

    /** Skin of one finger must stay outside the flesh of every other one, seen from the joints. */
    @Test fun noFingerGoesThroughAnother() {
        val random = Random(TestSeed.value)
        for (side in HandSide.entries) {
            val rest = HandModel.rest(side)
            // The finger each vertex belongs to, beyond its first joint; the palm and the webs belong to none.
            val finger = IntArray(rest.count) { v ->
                FINGER_CHAINS.indexOfFirst { chain ->
                    val outer = chain.drop(if (chain.size == 4) 1 else 2)
                    (0..3).sumOf { k -> if (rest.bones[v * 4 + k] in outer) rest.weights[v * 4 + k].toDouble() else 0.0 } > 0.8
                }
            }
            val shown = shapes + shapes.flatMap { a ->
                shapes.map { b -> "${a.first}-${b.first}" to a.second.blend(b.second, random.nextFloat()) }
            }
            val faults = shown.mapNotNull { (name, shape) ->
                val pose = pose(shape, side, random)
                val points = skin(HandModel.mesh(pose))
                var worst = 0f
                var where = ""
                for ((other, chain) in FINGER_CHAINS.withIndex()) {
                    val bones = chain.drop(if (chain.size == 4) 1 else 2)
                    for (i in 0 until bones.size - 1) {
                        val a = pose.joints[bones[i]]
                        val b = pose.joints[bones[i + 1]]
                        for (v in points.indices) {
                            if (finger[v] < 0 || finger[v] == other) continue
                            val deep = THICK_M - toBone(points[v], a, b)
                            if (deep > worst) {
                                worst = deep
                                where = "${finger[v]} into $other"
                            }
                        }
                    }
                }
                if (worst > 0f) "$name $where ${worst * 1000} mm" else null
            }
            assertTrue("seed ${TestSeed.value} $side $faults", faults.isEmpty())
        }
    }

    /** For looking at the six from outside the app: written only when asked for. */
    @Test fun writesTheSixForLooking() {
        val folder = System.getenv("HAND_DUMP") ?: return
        for ((name, shape) in shapes) {
            val pose = HandPose.fromPointer(HandRay(P3(0f, 0f, 0f), P3(0f, 0f, -1f)), 1f, false, shape = shape)!!
            val wrist = pose[HandJoint.WRIST]
            val mesh = HandModel.mesh(pose)
            val brush = if (name == "brush") HandModel.brush(pose) else null
            File(folder, "$name.obj").writeText(buildString {
                for (p in skin(mesh)) (p - wrist).let { appendLine("v ${it.x} ${it.y} ${it.z}") }
                for (i in 0 until HandModel.skinTriangles) appendLine("f ${mesh.indices[i * 3]} ${mesh.indices[i * 3 + 1]} ${mesh.indices[i * 3 + 2]}")
                brush?.let { b ->
                    for (i in 0 until b.positions.size / 3) appendLine("b ${b.positions[i * 3] - wrist.x} ${b.positions[i * 3 + 1] - wrist.y} ${b.positions[i * 3 + 2] - wrist.z}")
                    for (i in b.indices.indices step 3) appendLine("g ${b.indices[i]} ${b.indices[i + 1]} ${b.indices[i + 2]}")
                }
            })
        }
    }

    private companion object {
        /** Less than half a finger, so that only going into one counts, not lying against it. */
        const val THICK_M = 0.005f
    }
}
