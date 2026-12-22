package dev.inkweaver.app.form

/** Budgets. Exceeding one lowers the resolution or drops the smallest details; it never fails the build. */
class FormLimits(
    /** Body and marks of the inflated drawing together. */
    val inflatedTriangles: Int = 12_000,
    val sculptureTriangles: Int = 30_000,
    val detailTriangles: Int = 15_000,
    /** Finest grid steps, in metres. */
    val inflateStep: Float = 0.034f,
    val sculptureStep: Float = 0.022f,
    /** Grid cells in the sculpture field, which bounds memory. */
    val fieldCells: Int = 1_100_000,
    /** Distance evaluations while filling the field, which bounds time. */
    val fieldSamples: Int = 40_000_000,
    val worldItems: Int = 400,
) {
    init {
        require(inflatedTriangles >= 1000 && sculptureTriangles >= 1000 && detailTriangles >= 0)
        require(inflateStep >= 0.005f && sculptureStep >= 0.005f)
        require(fieldCells >= 10_000 && fieldSamples >= 100_000 && worldItems >= 0)
    }
}

/** Everything needed to show one design. [sculpture] is null for a pure landscape. */
class BuiltForm(val sculpture: Sculpture?, val details: List<DetailGroup>, val world: WorldLayout)

/**
 * Entry point. All functions are pure and thread-safe. Call them off the main thread and pass a
 * [CancelCheck]; cancelling throws [java.util.concurrent.CancellationException].
 */
object FormEngine {
    /** Shown at once while the AI is thinking, and kept when it is unavailable. */
    fun inflate(
        strokes: List<FloatArray>,
        limits: FormLimits = FormLimits(),
        cancel: CancelCheck = CancelCheck.NEVER,
    ): InflatedDrawing? = Inflater.build(strokes, limits, cancel)

    fun build(
        design: FormDesign,
        seed: Long,
        limits: FormLimits = FormLimits(),
        cancel: CancelCheck = CancelCheck.NEVER,
    ): BuiltForm {
        val sculpture = Sculptor.build(design.parts, design.skin.tint, limits, cancel)
        val details = DetailBuilder.build(design.details, sculpture, limits, cancel)
        val meshes = listOfNotNull(sculpture?.mesh) + details.map { it.mesh }
        return BuiltForm(sculpture, details, WorldLayout.of(design, seed, meshes, limits, cancel))
    }
}
