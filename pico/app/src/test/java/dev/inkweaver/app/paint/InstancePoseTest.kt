package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InstancePoseTest {

    @Test
    fun convertsPackedFieldCopiesIntoPoses() {
        val copies = floatArrayOf(
            1f, 2f, 3f, 0.5f, 1.2f,
            -4f, 0f, 5f, -1.0f, 0.7f,
        )
        val poses = InstancePose.fromFieldCopies(copies)
        assertEquals(2, poses.size)
        assertEquals(InstancePose(1f, 2f, 3f, 0.5f, 1.2f), poses[0])
        assertEquals(InstancePose(-4f, 0f, 5f, -1.0f, 0.7f), poses[1])
        assertTrue(InstancePose.fromFieldCopies(FloatArray(0)).isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMalformedFieldCopyBuffer() {
        InstancePose.fromFieldCopies(floatArrayOf(1f, 2f, 3f))
    }

    @Test
    fun convertsWorldItemsIntoPoses() {
        val items = listOf(WorldItem(kind = WorldKind.CRANE, x = 8f, y = 4f, z = -2f, scale = 1.5f, yaw = 0.25f))
        val poses = InstancePose.fromWorldItems(items)
        assertEquals(listOf(InstancePose(8f, 4f, -2f, 0.25f, 1.5f)), poses)
    }
}
