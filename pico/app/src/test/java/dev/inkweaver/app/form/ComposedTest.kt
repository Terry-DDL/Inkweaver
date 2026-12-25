package dev.inkweaver.app.form

import java.io.File
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-46: every way of composing keeps one largest landmark ahead and a third of the circle open. */
class ComposedTest {
    @After fun off() { WorldLayout.composition = null }

    @Test
    fun everyWayHasOneLandmarkAheadAndOpenSides() {
        for (name in listOf("design-beast", "design-carp", "design-bird", "design-wreck")) {
            val design = (DesignParser.parse(File("src/test/resources/form/$name.json").readText()) as DesignResult.Success).design
            for (way in Composition.entries) {
                WorldLayout.composition = way
                val layout = WorldLayout.of(design, 7L)
                val big = layout.items.filter { !it.kind.airborne && !it.kind.schooling }.maxByOrNull { it.scale * if (it.kind == WorldKind.MOUNTAIN) 1f else 3f }!!
                assertTrue("$name $way: landmark ahead at ${big.x}, ${big.z}", big.z < -10f && kotlin.math.abs(big.x) > 0.5f)
                // Seen from the middle, the widest stretch with nothing tall within 40 m.
                val ways = layout.items.filter { !it.kind.airborne && !it.kind.schooling && it.kind.height * it.scale >= 1f && hypot(it.x, it.z) < 40f }
                    .map { atan2(it.z, it.x) }.sorted()
                var open = if (ways.isEmpty()) 2f * PI.toFloat() else ways.first() + 2f * PI.toFloat() - ways.last()
                for (i in 1 until ways.size) open = maxOf(open, ways[i] - ways[i - 1])
                assertTrue("$name $way: widest open ${open * 57.3f} degrees", open > 100f / 57.3f)
                assertTrue("$name $way: one path to the landmark", layout.paths.size == 1)
            }
        }
    }
}
