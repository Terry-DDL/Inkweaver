package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Filler
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.SetPieces
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldKitTest {
    private val preview = File("build/paint-preview")

    @Test
    fun everyKindBuildsAtEveryLevelInsideItsReach() {
        for (kind in WorldKind.entries) for (variant in 0 until WorldKit.variants(kind)) {
            var last = Int.MAX_VALUE
            for (level in 0..WorldKit.COARSEST) {
                val label = "$kind $variant level $level"
                val scale = if (kind == WorldKind.MOUNTAIN) 8f else 1f
                // As close to the viewer's ring as the layout allows.
                val x = WorldLayout.RING_OUTER + kind.reach * scale
                val batches = PaintedWorld.item(kind, variant, level, scale, x)
                for (b in batches) {
                    checkBatch(label, b)
                    for (i in b.positions.indices step 3) {
                        val r = hypot(b.positions[i] - x, b.positions[i + 2])
                        assertTrue("$label reaches $r", r <= kind.reach * scale)
                    }
                }
                val total = batches.sumOf { it.triangles }
                assertTrue("$label $total after $last", total <= last)
                last = total
                if (level == 0) writePaintObj(File(preview, "kinds/${kind.name.lowercase()}-$variant.obj"), PaintedWorld.item(kind, variant, 0, if (kind == WorldKind.MOUNTAIN) 14f else 1f))
            }
            assertTrue("$kind stays cheap when simplified: $last", last <= 520)
        }
    }

    @Test
    fun solidsFaceOutAndContoursFaceIn() {
        for (kind in WorldKind.entries) for (variant in 0 until WorldKit.variants(kind)) for (b in PaintedWorld.item(kind, variant, 0)) {
            if (b.texture == PaintTexture.GRAIN && !b.twoSided && kind != WorldKind.LOTUS) assertTrue("$kind", volume(b.positions, b.indices) > 0)
            if (b.texture == PaintTexture.SOLID) assertTrue("$kind contour", volume(b.positions, b.indices) < 0)
        }
    }

    /** The layout trusts these numbers when it closes gaps, and sets things on top of each other. */
    @Test
    fun heightsInTheLayoutAreThoseOfTheMeshes() {
        fun top(kind: WorldKind, variant: Int, near: Float = 9f, includeContour: Boolean = true) =
            PaintedWorld.item(kind, variant, 0).filter { includeContour || it.texture != PaintTexture.SOLID }.maxOf { b ->
                (b.positions.indices step 3).filter { hypot(b.positions[it], b.positions[it + 2]) < near }.maxOfOrNull { b.positions[it + 1] } ?: 0f
            }
        // A mesh of bubbles is only one pearl of the column.
        for (kind in WorldKind.entries - WorldKind.BUBBLES) for (v in 0 until WorldKit.variants(kind)) assertTrue("$kind $v is ${top(kind, v)} m high", top(kind, v) >= kind.height - 0.01f)
        assertEquals(Garden.TABLE, SetPieces.TABLE, 0f)
        // Measure the solid table top excluding the outer ink contour shell (IW-65 contour padding is ~0.021 m).
        assertEquals(Garden.TABLE, top(WorldKind.LOW_TABLE, 0, includeContour = false), 0.02f)
        assertEquals(Homestead.DECK, SetPieces.DECK, 0f)
        for ((kind, y) in Filler.PERCHES) assertEquals("a bird on $kind", top(kind, 0, 0.25f), y, 0.06f)
    }

    @Test
    fun variantsDiffer() {
        for (kind in WorldKind.entries) if (WorldKit.variants(kind) > 1) {
            val shapes = List(WorldKit.variants(kind)) { v -> PaintedWorld.item(kind, v, 0).flatMap { it.positions.asList() } }
            assertEquals("$kind", shapes.size, shapes.toSet().size)
        }
    }

    @Test
    fun everyRidgeStyleHasAnInterestingSkylineAllRound() {
        for (style in Ridge.entries) for (seed in 1L..12L) {
            val ranges = Ridges.build(style, MoodPalette.DAWN, seed)
            assertEquals(5, ranges.size)
            assertTrue("$style", ranges.sumOf { it.triangles } <= Ridges.TRIANGLES)
            ranges.forEach { checkBatch("$style ridge", it) }
            val distance = ranges.map { hypot(it.positions[0], it.positions[2]) }
            assertEquals("farthest first", distance.sortedDescending(), distance)

            // Highest elevation in each of 72 directions, seen from the middle.
            val sky = FloatArray(72)
            for (b in ranges) for (i in b.positions.indices step 3) {
                val x = b.positions[i]; val z = b.positions[i + 2]
                val at = ((atan2(x, -z) / (2 * PI) + 1) * 72).toInt() % 72
                sky[at] = maxOf(sky[at], b.positions[i + 1] / hypot(x, z))
            }
            // Any quarter of the view must rise and fall by a visible amount.
            for (from in 0 until 72 step 6) {
                val part = List(18) { sky[(from + it) % 72] }
                val swing = part.max() - part.min()
                assertTrue("$style $seed is flat at ${from * 5} degrees: $swing", swing > if (style == Ridge.DUNES) 0.03f else 0.055f)
            }
            if (seed == 7L) writePaintObj(File(preview, "ridge-${style.name.lowercase()}.obj"), ranges)
        }
    }

    @Test
    fun everyMoodHasFiveProgressivelyMistedRanges() {
        val palettes = Mood.entries.map { MoodPalette.of(it) } + MoodPalette.of(Mood.DAWN, Setting.UNDERWATER)
        for ((pIdx, palette) in palettes.withIndex()) {
            val paper = Painter.rgb(palette.paper).map { Painter.linear(it) }
            for (seed in listOf(3L, 17L, 42L)) {
                val style = Ridge.entries[(pIdx + seed.toInt()) % Ridge.entries.size]
                val ranges = Ridges.build(style, palette, seed)
                assertEquals("${palette.mood} $style", 5, ranges.size)
                assertTrue("${palette.mood} $style budget", ranges.sumOf { it.triangles } <= Ridges.TRIANGLES)
                val meanDistToMist = ranges.map { batch ->
                    var sum = 0.0; var n = 0
                    for (i in batch.colors.indices step 4) {
                        if (batch.colors[i + 3] > 0.5f) {
                            sum += abs(batch.colors[i] - paper[0]) + abs(batch.colors[i + 1] - paper[1]) + abs(batch.colors[i + 2] - paper[2])
                            n++
                        }
                    }
                    assertTrue("opaque ridge vertices expected", n > 0)
                    sum / n
                }
                for (i in 0 until meanDistToMist.size - 1) {
                    assertTrue(
                        "${palette.mood} $style seed=$seed range $i (${meanDistToMist[i]}) must be paler into mist than range ${i + 1} (${meanDistToMist[i + 1]})",
                        meanDistToMist[i] < meanDistToMist[i + 1],
                    )
                }
            }
        }
    }

    /** Paint that stands off the rock of a drawn peak shows against the sky as straw. */
    @Test
    fun inkOnAMountainLiesOnItsRock() {
        val random = kotlin.random.Random(267)
        repeat(12) {
            val seed = random.nextLong(1, 1_000_000)
            val variant = random.nextInt(WorldKit.variants(WorldKind.MOUNTAIN))
            val level = random.nextInt(3)
            val mesh = WorldKit.build(WorldKind.MOUNTAIN, variant, level, seed, WorldHabitat.LAND, drawn = true)
            var worst = 0f
            for (leaf in mesh.foliage) for (v in leaf.inks.indices) {
                // Water is a sheet of its own width; only the dark brush marks are measured.
                if (leaf.inks[v] < 0.5f) continue
                val point = FloatArray(3) { leaf.positions[v * 3 + it] }
                val off = mesh.pieces.minOf { piece ->
                    val p = piece.mesh.positions
                    val t = piece.mesh.indices
                    (t.indices step 3).minOf { i -> distanceToTriangle(point, p, t[i] * 3, t[i + 1] * 3, t[i + 2] * 3) }
                }
                worst = maxOf(worst, off)
            }
            assertTrue("variant $variant level $level seed $seed: ink stands $worst of the height off the rock", worst < 0.012f)
        }
    }

    private fun distanceToTriangle(q: FloatArray, p: FloatArray, a: Int, b: Int, c: Int): Float {
        fun dot(u: FloatArray, v: FloatArray) = u[0] * v[0] + u[1] * v[1] + u[2] * v[2]
        val ab = FloatArray(3) { p[b + it] - p[a + it] }
        val ac = FloatArray(3) { p[c + it] - p[a + it] }
        val aq = FloatArray(3) { q[it] - p[a + it] }
        fun away(v: Float, w: Float) = FloatArray(3) { aq[it] - ab[it] * v - ac[it] * w }.let { kotlin.math.sqrt(dot(it, it)) }
        // Inside the face if the foot of the perpendicular is; otherwise the nearest of the three edges.
        val d00 = dot(ab, ab); val d01 = dot(ab, ac); val d11 = dot(ac, ac); val d20 = dot(aq, ab); val d21 = dot(aq, ac)
        val area = d00 * d11 - d01 * d01
        if (area > 1e-12f) {
            val v = (d11 * d20 - d01 * d21) / area
            val w = (d00 * d21 - d01 * d20) / area
            if (v >= 0f && w >= 0f && v + w <= 1f) return away(v, w)
        }
        val onAb = (d20 / d00.coerceAtLeast(1e-12f)).coerceIn(0f, 1f)
        val onAc = (d21 / d11.coerceAtLeast(1e-12f)).coerceIn(0f, 1f)
        val onBc = ((d21 - d20 - d01 + d00) / (d00 - 2f * d01 + d11).coerceAtLeast(1e-12f)).coerceIn(0f, 1f)
        return minOf(away(onAb, 0f), away(0f, onAc), away(1f - onBc, onBc))
    }
}
