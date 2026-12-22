package dev.inkweaver.app.form

import org.junit.Assert.assertEquals
import org.junit.Test

class FormEngineTest {
    /** The eye floats well in front of the body, so only details that were given the sculpture can settle it. */
    @Test
    fun buildSettlesEyesOnTheSculpture() {
        val source = design("beast")
        val body = Ball(P3(0f, 1.5f, 0f), P3(0.8f, 0.8f, 0.8f), false, 0.1f, false)
        val eye = Eye(P3(0f, 1.5f, 1.3f), 0.1f, P3(0f, 0f, 1f), 0xe0a030, false)
        val built = FormEngine.build(
            FormDesign("", "", DesignKind.CREATURE, null, source.skin, listOf(body), listOf(eye), source.world), 7,
        )
        val b = built.details.single { it.eyes }.mesh.bounds
        val depth = built.sculpture!!.field.sample((b.minX + b.maxX) / 2, (b.minY + b.maxY) / 2, (b.minZ + b.maxZ) / 2)
        assertEquals("a quarter of the eye is sunk in", -eye.radius / 4, depth, 0.01f)
    }
}
