package dev.inkweaver.app.touch

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.P3
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class HandModelTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    @Test fun bothHandsStayWeldedAndWithinBudgetAcrossPosesAndSizes() {
        val random = Random(TestSeed.value)
        for (side in HandSide.entries) {
        var firstIndices: IntArray? = null
        for (gesture in TestGesture.entries) repeat(6) {
            val points = handJoints(
                gesture, side, random.nextBoolean(),
                tilt = random.nextFloat() * 2.6f - 1.3f,
                scale = 0.66f + random.nextFloat() * 0.82f,
            ).map { p ->
                p + P3(random.nextFloat() - 0.5f, random.nextFloat() - 0.5f, random.nextFloat() - 0.5f) * 0.002f
            }
            val pose = HandPoseFilter(side).sample(points, 0)!!
            val mesh = HandModel.mesh(pose)
            assertTrue(mesh.triangles in 1..6000)
            assertTrue(mesh.positions.all { it.isFinite() })
            firstIndices?.let { assertArrayEquals(it, mesh.indices) }
            firstIndices = mesh.indices
            val edges = mutableMapOf<Pair<Int, Int>, Int>()
            val direction = mutableMapOf<Pair<Int, Int>, Int>()
            val surface = mesh.indices.take(HandModel.skinTriangles * 3)
            for (i in surface.indices step 3) {
                val ids = surface.subList(i, i + 3)
                assertEquals(3, ids.toSet().size)
                for (j in 0..2) {
                    val a = ids[j]
                    val b = ids[(j + 1) % 3]
                    assertTrue(a in 0 until mesh.positions.size / 9)
                    val key = minOf(a, b) to maxOf(a, b)
                    edges[key] = (edges[key] ?: 0) + 1
                    direction[key] = (direction[key] ?: 0) + if (a < b) 1 else -1
                }
            }
            assertTrue(edges.values.all { it == 2 })
            assertTrue(direction.values.all { it == 0 })
            assertEquals(mesh.positions.size / 9, surface.toSet().size)
        }
        }
    }

    @Test fun movingAndCurlingFingerMovesSkinNearTipAndBrushFollowsPinch() {
        val open = handJoints(TestGesture.OPEN)
        val pinching = handJoints(TestGesture.PINCH)
        val a = HandPoseFilter(HandSide.RIGHT).sample(open, 0)!!
        val b = HandPoseFilter(HandSide.RIGHT).sample(pinching, 0)!!
        val skin = HandModel.mesh(b)
        val nearestTip = skin.positions.toList().chunked(3).take(skin.positions.size / 9).minOf {
            (P3(it[0], it[1], it[2]) - pinching[10]).length()
        }
        assertTrue(nearestTip < 0.008f)
        assertFalse(HandModel.mesh(a).positions.contentEquals(skin.positions))

        val offset = P3(0.3f, -0.05f, -0.16f)
        val translated = HandPoseFilter(HandSide.RIGHT).sample(pinching.map { it + offset }, 0)!!
        val brush = HandModel.brush(b)
        val moved = HandModel.brush(translated)
        assertTrue(brush.triangles + skin.triangles <= 6300)
        for (i in brush.positions.indices step 3) {
            val delta = P3(moved.positions[i] - brush.positions[i], moved.positions[i + 1] - brush.positions[i + 1], moved.positions[i + 2] - brush.positions[i + 2])
            assertTrue((delta - offset).length() < 1e-5f)
        }
    }

    @Test fun skinIsWarmAndSeeThroughWithABrownLineAndAStrongerRim() {
        val random = Random(TestSeed.value)
        for (side in HandSide.entries) for (gesture in TestGesture.entries) {
            val points = handJoints(gesture, side, random.nextBoolean(), tilt = random.nextFloat() * 2.6f - 1.3f)
            val pose = HandPoseFilter(side).sample(points, 0)!!
            val away = P3(random.nextFloat() - 0.5f, random.nextFloat() - 0.5f, random.nextFloat() - 0.5f).unit()!!
            val mesh = HandModel.mesh(pose, pose[HandJoint.WRIST] + away * 0.5f)
            val count = mesh.positions.size / 9
            val rgba = List(count * 3) { v -> FloatArray(4) { mesh.colors[v * 4 + it] } }
            val fill = rgba.subList(count, count * 2)
            val line = rgba.subList(count * 2, count * 3)
            for (c in fill + line) if (c[3] > 0f) assertTrue(c[0] > c[1] && c[1] > c[2])
            // Pale and yellow: far lighter than a grey of the old kind.
            assertTrue(fill.all { it[0] > 0.7f && it[1] > 0.55f && it[2] < 0.45f })
            assertTrue(line.all { it[0] < 0.25f })
            assertEquals(0.75f, line.maxOf { it[3] }, 1e-4f)
            // The middle is what faces the eyes, the rim what turns from them: found from the alpha, bounded by the numbers.
            assertTrue(fill.all { it[3] <= 0.72f + 1e-4f })
            assertTrue(fill.maxOf { it[3] } > 0.70f)
            val whole = fill.indices.filter { line[it][3] > 0.75f - 1e-4f }
            assertEquals(0.62f, whole.minOf { fill[it][3] }, 0.005f)
            assertTrue(fill.indices.all { fill[it][3] <= line[it][3] })
        }
    }
}
