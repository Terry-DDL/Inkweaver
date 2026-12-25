package dev.inkweaver.app.paint

import dev.inkweaver.app.content.smoothstep

/**
 * How two worlds change places while everything is ink. The old scenery sinks into the paper from the edges inward, the old
 * body becomes the flat drawing again and loosens, the new drawing appears in the same place, rises, and its scenery grows
 * outward. Solid ink cannot fade, so scenery changes its height. Pure Kotlin.
 *
 * All values run over the handover from 0 to 1.
 */
internal object InkHandover {
    /** The part of its height at which a layer of the old world still stands. */
    fun leaving(layer: PaintLayer, k: Float): Float = when (layer) {
        PaintLayer.RIDGES -> 1f - smoothstep(0.00f, 0.44f, k)
        PaintLayer.MIDDLE -> 1f - smoothstep(0.04f, 0.46f, k)
        PaintLayer.NEAR -> 1f - smoothstep(0.10f, 0.50f, k)
        PaintLayer.SCULPTURE -> 1f - smoothstep(0.08f, 0.40f, k)
    }

    /** The same for the new world. */
    fun arriving(layer: PaintLayer, k: Float): Float = when (layer) {
        PaintLayer.SCULPTURE -> smoothstep(0.58f, 0.96f, k)
        PaintLayer.NEAR -> smoothstep(0.50f, 0.88f, k)
        PaintLayer.MIDDLE -> smoothstep(0.52f, 0.94f, k)
        PaintLayer.RIDGES -> smoothstep(0.48f, 1.00f, k)
    }

    /** In colour the old body draws into the new one, which grows from the same place. The place is never empty. */
    fun leavingBody(k: Float): Float = 1f - smoothstep(0.35f, 0.85f, k)
    fun arrivingBody(k: Float): Float = smoothstep(0.15f, 0.70f, k)

    /** How strong the lines of the old and the new flat drawing are. Together they never leave the place empty. */
    fun oldLines(k: Float): Float = 1f - smoothstep(0.44f, 0.66f, k)
    fun newLines(k: Float): Float = smoothstep(0.36f, 0.56f, k)

    /** The old strokes drift apart a little while they fade. */
    fun loosened(k: Float): Float = 1f + 0.07f * smoothstep(0.34f, 0.66f, k)

    /** Lower than this a layer is a film on the ground and is not drawn. */
    const val GONE = 0.004f
}
