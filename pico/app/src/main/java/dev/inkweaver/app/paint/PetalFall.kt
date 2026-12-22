package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldItem

/**
 * What falls from the old tree, and where. Only data: the renderer feeds it to the SDK's ParticleComponent, with
 * [petal] as the mesh of a MESH particle and the box as its emitter.
 */
class PetalFall internal constructor(
    /** One petal about 8 cm long around its own origin, white in colour and pale in ink. Multiply it by one of [colors]. */
    val petal: PaintedBatch,
    /** 0xRRGGBB in sRGB, with the tone of the mood. */
    val colors: IntArray,
    /** Centre of the box, in metres. It lies outside the viewer's ring. */
    val x: Float, val y: Float, val z: Float,
    /** Edges of the box along x, y and z. Petals start near its top and are gone at its foot, just above the ground. */
    val width: Float, val height: Float, val depth: Float,
) {
    internal companion object {
        private const val WIDE = 3.6f
        private const val TOP = 4.2f
        private val WHITE = Painter.rgb(0xffffff)

        fun under(tree: WorldItem, painter: Painter, palette: MoodPalette): PetalFall {
            val shape = FoliageBuilder.make(1) { petal(0f, 0f, 0f, 0f, 0.04f, 0.012f, WHITE, WHITE) }
            val tone = Painter.rgb(palette.tone)
            val colors = listOf(Blossoms.PALE, Blossoms.PINK, Blossoms.PINK, Blossoms.DEEP).map { c ->
                (0..2).fold(0) { all, k -> (all shl 8) or (c[k] * tone[k] * 255 + 0.5f).toInt() }
            }
            val s = tree.scale
            return PetalFall(
                shape.batch(painter, haze = 0f, toned = false), colors.toIntArray(),
                tree.x, TOP * s / 2, tree.z, WIDE * s, TOP * s, WIDE * s,
            )
        }
    }
}
