package dev.inkweaver.app.form

/** Budgets. Exceeding one lowers the resolution or drops the smallest details; it never fails the build. */
class FormLimits(
    /** Body and marks of the inflated drawing together. */
    val inflatedTriangles: Int = 12_000,
    val sculptureTriangles: Int = 36_000,
    val detailTriangles: Int = 16_000,
    /** Finest grid steps, in metres. */
    val inflateStep: Float = 0.034f,
    val sculptureStep: Float = 0.016f,
    /** Grid cells in the sculpture field, which bounds memory. */
    val fieldCells: Int = 2_000_000,
    /** Distance evaluations while filling the field, which bounds time. */
    val fieldSamples: Int = 70_000_000,
    val worldItems: Int = 400,
) {
    init {
        require(inflatedTriangles >= 1000 && sculptureTriangles >= 1000 && detailTriangles >= 0)
        require(inflateStep >= 0.005f && sculptureStep >= 0.005f)
        require(fieldCells >= 10_000 && fieldSamples >= 100_000 && worldItems >= 0)
    }
}

/** Everything needed to show one design. [sculpture] is null for a pure landscape. */
class BuiltForm(
    val sculpture: Sculpture?, val details: List<DetailGroup>, val world: WorldLayout,
    val others: List<BuiltSubject> = emptyList(),
    val design: FormDesign? = null,
)

/** A further subject: its meshes are about its own middle and stand at [FormDesign.atX], [FormDesign.atZ]. */
class BuiltSubject(val design: FormDesign, val sculpture: Sculpture?, val details: List<DetailGroup>) {
    val meshes: List<FormMesh> get() = listOfNotNull(sculpture?.mesh) + details.map { it.mesh }

    /** Where it stands and how far it reaches from there, seen from above: x, z, radius. */
    fun circle(): FloatArray {
        var reach = 0f
        for (m in meshes) for (i in m.positions.indices step 3) reach = maxOf(reach, kotlin.math.hypot(m.positions[i], m.positions[i + 2]))
        return floatArrayOf(design.atX, design.atZ, reach)
    }
}

/**
 * Entry point. All functions are pure and thread-safe. Call them off the main thread and pass a
 * [CancelCheck]; cancelling throws [java.util.concurrent.CancellationException].
 */
object FormEngine {
    /** The least part of the triangle budget that any subject gets. */
    private const val MIN_SHARE = 0.15f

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
        // All subjects share one budget, each by how much it is made of.
        val all = listOf(design) + design.others
        val weights = all.map { it.parts.size + it.details.size / 2f }
        val total = weights.sum().coerceAtLeast(1f)
        fun share(i: Int): FormLimits {
            if (design.others.isEmpty()) return limits
            val k = (weights[i] / total).coerceAtLeast(MIN_SHARE) / weights.map { (it / total).coerceAtLeast(MIN_SHARE) }.sum()
            return FormLimits(
                limits.inflatedTriangles, (limits.sculptureTriangles * k).toInt(), (limits.detailTriangles * k).toInt(),
                limits.inflateStep, limits.sculptureStep, limits.fieldCells, limits.fieldSamples, limits.worldItems,
            )
        }
        val built = all.mapIndexed { i, d ->
            val own = share(i)
            val fa = BodyFront.angle(d)
            val fx = kotlin.math.cos(fa)
            val fz = kotlin.math.sin(fa)
            val sculpture = Sculptor.build(
                d.parts, d.skin.tint, own, cancel,
                organic = d.kind == DesignKind.CREATURE,
                frontX = fx,
                frontZ = fz,
            )
            BuiltSubject(
                d, sculpture,
                DetailBuilder.build(
                    d.details, sculpture, own, cancel,
                    skinTint = d.skin.tint, temper = d.nature.temper,
                    frontX = fx, frontZ = fz,
                ),
            )
        }
        val first = built.first()
        val others = built.drop(1)
        val meshes = first.meshes + others.flatMap { s -> s.meshes.map { it.moved(s.design.atX, s.design.atZ) } }
        val layout = WorldLayout.of(design, seed, meshes, limits, cancel, others.map { it.circle() })
        return BuiltForm(first.sculpture, first.details, layout, others, design = design)
    }
}
