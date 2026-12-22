package dev.inkweaver.app.content

/**
 * Converts canonical 2D paper strokes (metres, +X right, +Y up) into the flat
 * sheet-unit arrays expected by `dev.inkweaver.app.form.FormEngine.inflate`
 * (+X right, +Y down).
 *
 * Non-finite samples and empty strokes are dropped safely.
 */
object StrokeToFormAdapter {
    /**
     * `Inflater` enforces a minimum sheet span of `40` units so dots and tiny marks
     * stay well-conditioned. Scaling metres by `1000` makes `1 mm = 1 sheet unit`,
     * so a `1.0 m x 0.52 m` sheet becomes `1000 x 520` units and small strokes
     * retain full precision without hitting artificial inflation cliffs.
     */
    const val SHEET_UNITS_PER_METER: Float = 1000f

    fun toFormStrokes(strokes: List<InkStroke>): List<FloatArray> =
        toFormStrokesFromPoints(strokes.map { it.points })

    fun toFormStrokesFromPoints(strokes: List<List<PaperPoint>>): List<FloatArray> {
        if (strokes.isEmpty()) return emptyList()
        val result = ArrayList<FloatArray>(strokes.size)
        for (stroke in strokes) {
            if (stroke.isEmpty()) continue
            var finiteCount = 0
            for (pt in stroke) {
                if (pt.x.isFinite() && pt.y.isFinite()) finiteCount++
            }
            if (finiteCount == 0) continue
            val packed = FloatArray(finiteCount * 2)
            var out = 0
            for (pt in stroke) {
                if (!pt.x.isFinite() || !pt.y.isFinite()) continue
                packed[out++] = (pt.x - FreeInkState.PAPER_MIN_X) * SHEET_UNITS_PER_METER
                // Paper Y increases upward; FormEngine sheet Y increases downward.
                packed[out++] = (FreeInkState.PAPER_MAX_Y - pt.y) * SHEET_UNITS_PER_METER
            }
            result.add(packed)
        }
        return result
    }

    /**
     * Computes a deterministic positive seed from quantized finite paper strokes so
     * the same drawing always produces the exact same `PaintedWorld`.
     */
    fun computeDrawingSeed(strokes: List<InkStroke>): Long {
        var hash = -3750763034362895579L // FNV-1a 64-bit offset basis
        val prime = 1099511628211L
        for (stroke in strokes) {
            hash = (hash xor 0xFFL) * prime
            for (pt in stroke.points) {
                if (!pt.x.isFinite() || !pt.y.isFinite()) continue
                val qx = (pt.x * SHEET_UNITS_PER_METER).toInt().toLong()
                val qy = (pt.y * SHEET_UNITS_PER_METER).toInt().toLong()
                hash = (hash xor qx) * prime
                hash = (hash xor qy) * prime
            }
        }
        val positive = hash and 0x7FFF_FFFF_FFFF_FFFFL
        return if (positive == 0L) 1L else positive
    }
}
