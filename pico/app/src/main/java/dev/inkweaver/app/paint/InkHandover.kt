package dev.inkweaver.app.paint

import dev.inkweaver.app.content.smoothstep

/**
 * How two worlds trade places during IW-82 Metamorphosis:
 * - Neither scenery nor bodies sink into the ground or jump in size.
 * - Old ink softens and dissolves like ink in water while the new form gathers at the exact same spot.
 * - In colour, the new world washes in cleanly over the old one along the outward pigment wave.
 * Pure Kotlin, backed by [Metamorphosis].
 */
internal object InkHandover {
    /** In ink the old land gives way only as far as the new one stands, so that no moment shows less. */
    fun leavingInk(layer: PaintLayer, k: Float): Float =
        if (layer == PaintLayer.SCULPTURE) leaving(layer, k) else 1f - arriving(layer, k)

    /** Full standing height stays constant; staggered opacity carries the transition within headset budget (IW-82). */
    fun leaving(layer: PaintLayer, k: Float): Float = Metamorphosis.oldLayerOpacity(layer, k)

    /** Full standing height stays constant; staggered opacity carries the transition within headset budget (IW-82). */
    fun arriving(layer: PaintLayer, k: Float): Float = Metamorphosis.newLayerOpacity(layer, k)

    /** In colour both bodies hold full size and dissolve/gather smoothly at the same place. */
    fun leavingBody(k: Float): Float = Metamorphosis.colourOldBodyOpacity(k)
    fun arrivingBody(k: Float): Float = Metamorphosis.colourNewBodyOpacity(k)

    /** How strong the old and new ink bodies are. Together they never leave the place empty. */
    fun oldLines(k: Float): Float = Metamorphosis.oldBodyOpacity(k)
    fun newLines(k: Float): Float = Metamorphosis.newBodyOpacity(k)

    /** Subtle drift as ink loosens into water (`1.00 -> 1.06`). */
    fun loosened(k: Float): Float = Metamorphosis.loosened(k)

    /** Lower than this an opacity layer is invisible and is hidden. */
    const val GONE = 0.004f
}
