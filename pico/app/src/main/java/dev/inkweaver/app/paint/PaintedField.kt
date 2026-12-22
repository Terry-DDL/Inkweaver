package dev.inkweaver.app.paint

/**
 * One small plant mesh shown many times with a single instanced draw. A copy cannot have its own colour, so sunny,
 * shaded and distant plants are separate fields. [copies] holds x, y, z, yaw and scale per copy: scale, turn by yaw
 * around y as for a [PaintedMover], then move. Fields are opaque; draw them after the opaque batches.
 */
class PaintedField(val name: String, val batch: PaintedBatch, val copies: FloatArray) {
    init { require(copies.isNotEmpty() && copies.size % STRIDE == 0) }

    val count: Int get() = copies.size / STRIDE

    /** Every copy counted. */
    val triangles: Int get() = batch.triangles * count

    companion object {
        /** Floats per copy. */
        const val STRIDE = 5
    }
}
