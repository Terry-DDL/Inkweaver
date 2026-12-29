package dev.inkweaver.app.paint

import dev.inkweaver.app.form.ActKind
import dev.inkweaver.app.form.Bounds
import dev.inkweaver.app.form.BuiltForm
import dev.inkweaver.app.form.BuiltSubject
import dev.inkweaver.app.form.moved
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormLimits
import dev.inkweaver.app.form.FormMesh
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.InflatedDrawing
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Scatter
import dev.inkweaver.app.form.SculptField
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Settings
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.SubjectMaterial
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.WorldPlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.hypot

class PaintLimits(
    /**
     * Whole picture among clouds, counting every copy of a moving item. Only a sculpture that nearly fills this
     * by itself can exceed it, so build the form with [FORM].
     */
    val triangles: Int = 120_000,
    /** On dry land and under water, everything except the fields. */
    val land: Int = 125_000,
    /** On dry land and under water, all copies of all fields, on top of [land]. */
    val fields: Int = 60_000,
    /** Whole picture on water. */
    val water: Int = 185_000,
    /** Reeds and lotus on water, taken out of [water]. */
    val shore: Int = 35_000,
) {
    init { require(triangles >= 20_000 && land >= 20_000 && fields >= 0 && shore in 0..water / 2) }

    companion object {
        /** Pass these to the form engine, so finer subject clay (IW-65) still fits the headset limits. */
        val FORM = FormLimits(
            sculptureTriangles = 28_000,
            detailTriangles = 12_000,
            sculptureStep = 0.016f,
            fieldCells = 1_800_000,
            fieldSamples = 65_000_000,
        )
    }
}

/** One mesh around its own origin, shown once at each of [items]: turn by yaw around y, scale, then move to x, y, z. */
class PaintedMover(
    val kind: WorldKind, val batch: PaintedBatch, val items: List<WorldItem>,
    internal val nearOutline: PaintedBatch? = null,
    /** One rendered copy to follow for each placement from the drawing. */
    internal val drawnAnchors: List<Int> = emptyList(),
)

/** The vertices [from] until [to] of [batch] that one standing item added. */
class ItemRange(val batch: PaintedBatch, val from: Int, val to: Int)

/** A further subject in the picture: [x], [z] is where it stands, [reach] how wide it is about its own middle. */
class PaintedSubject(val design: FormDesign, val x: Float, val z: Float, val reach: Float)

/** The finished picture. Draw transparent batches in list order. Sky and ground are not included. */
class PaintedWorld private constructor(
    val mood: Mood, val ground: Ground, val light: SkyLight, val palette: MoodPalette,
    val batches: List<PaintedBatch>, val movers: List<PaintedMover>,
    /** Null when the design named none. The water colours of an underwater world are in [palette]. */
    val setting: Setting?,
    /** Grass, flowers, reeds, weeds and stones. Empty on clouds. */
    val fields: List<PaintedField>,
    /** Item contact shadows as one transparent batch, or null. Leaving it out changes nothing else. */
    val shadows: PaintedBatch?,
    /** The subject's own contact shadow as its own batch (IW-30C), so a living subject can carry it. Null on water. */
    val subjectShadow: PaintedBatch?,
    /** Sun and shade on dry land, or null. The ground picture must use it too. */
    val patches: GroundLight?,
    /** Petals falling from the old tree, or null where none stands. */
    val petals: PetalFall?,
    internal val layout: WorldLayout, private val seed: Long,
    /** Baked per-subject painted body and dry-brush pattern atlas, or null for drawings/landscapes (IW-65). */
    val skinPicture: SkinPicture? = null,
    /** Slow-drifting thin mist ribbons for cloud worlds, or null. */
    /** Short grass that goes with the person, or null (IW-204). */
    internal val carpet: Carpet? = null,
    /** The meshes of [carpet], one for each ring and then one for each sector of ribbons. */
    internal val carpetBatches: List<PaintedBatch> = emptyList(),
) {
    /** For each subject that is sculpted in shells (IW-114), by its number. */
    internal var movingFans: Map<Int, List<dev.inkweaver.app.form.FanGeometry>> = emptyMap()
    internal var legShells: Map<Int, dev.inkweaver.app.form.LegShells> = emptyMap()
        private set

    /**
     * The ground within 16 m of the middle in fine strokes, to lay over the large ground picture just above its height. Takes
     * a second and 32 MB, so call it once in the background and let go of the arrays after the upload.
     */
    fun paintGround(cancel: CancelCheck = CancelCheck.NEVER): GroundPicture = GroundPainting(layout, fields, patches, palette, seed, cancel, carpet != null).paint()

    /** Toward the sun or moon of this world. Everything that is lit takes it from here. */
    internal val sunDir: FloatArray get() = layout.plan.lightDir

    /** How the ground of this world rises and falls (IW-53). */
    internal val land get() = layout.land

    /** The further subjects; their meshes are the [batches] and [subjectShadows] that carry their number. */
    internal var others: List<PaintedSubject> = emptyList()
        private set
    internal var subjectShadows: List<PaintedBatch> = emptyList()
        private set
    private var firstReach: Float? = null

    /** Horizontal reach of the first sculpture, for the touch target of the subject (IW-16A). */
    internal val sculptureReach: Float get() = firstReach ?: layout.sculptureReach

    /** The optional gold contour pass of each visitor-side standing item. */
    internal var nearOutlines: Map<WorldItem, PaintedBatch> = emptyMap()
        private set

    /** Where the items near the middle lie in the merged batches, so that one of them can move by itself (IW-43). */
    internal var itemRanges: Map<WorldItem, List<ItemRange>> = emptyMap()
        private set

    /** The items in layout order, before cloud-world adjustments. */
    internal val worldItems: List<WorldItem> get() = layout.items

    internal var scenerySubject: Boolean = false
        private set

    /** Where those items were painted, for touch targets that follow the visible world. */
    internal var touchItems: List<WorldItem> = layout.items
        private set

    /** Eye mesh vertex ranges for runtime gaze tracking and blinking (IW-65). */
    internal var eyeBindings: List<EyeBatchBinding> = emptyList()
        private set

    /** Mouth mesh vertex ranges for runtime opening during calls (IW-99d). */
    internal var mouthBindings: List<MouthBatchBinding> = emptyList()
        private set

    /** Falling petals are particles and are not counted. */
    val triangles get() = batches.sumOf { it.triangles } + movers.sumOf { it.batch.triangles * it.items.size } +
        fields.sumOf { it.triangles } + (shadows?.triangles ?: 0) + (subjectShadow?.triangles ?: 0) + subjectShadows.sumOf { it.triangles }

    /** Meshes to upload, without [fields]. Moving items share one mesh per kind. */
    val batchCount get() = batches.size + movers.size + (if (shadows == null) 0 else 1) + (if (subjectShadow == null) 0 else 1)

    companion object {
        /** A person's reach, in metres. */
        private const val ARM_M = 0.6f
        /** Items nearer to the middle than this can act when touched. */
        const val ACT_RING = 30f

        /** Where the viewer stands at first. */
        private val HOME = floatArrayOf(0f, 1.6f, 7f)
        /** Height a ribbon may have per metre from the foot of what was drawn, so that a small being is seen whole. */
        private const val RIBBON_SIGHT = 0.07f

        private val DRY = setOf(Ground.GRASS, Ground.SNOW, Ground.SAND)

        /** Metres from the middle: between the two nearer ranges of hills, and in front of the nearest. */
        private const val MIST_FAR = 88f
        private const val MIST_NEAR = 56f
        private const val MIST_STAGE = 33f

        /** The same input always gives the same picture. */
        fun of(
            built: BuiltForm, skin: Skin, seed: Long,
            limits: PaintLimits = PaintLimits(), cancel: CancelCheck = CancelCheck.NEVER,
        ): PaintedWorld = runBlocking { paintDesign(built, skin, seed, limits, cancel) }

        /** The subject's skin and far ridges can be painted while the rest of the world is laid down. */
        internal suspend fun ofOnTwoCores(
            built: BuiltForm, skin: Skin, seed: Long, limits: PaintLimits, cancel: CancelCheck,
        ): PaintedWorld = coroutineScope {
            paintDesign(built, skin, seed, limits, CancelCheck { cancel.isCancelled() || !isActive }, this)
        }

        private suspend fun paintDesign(
            built: BuiltForm, skin: Skin, seed: Long, limits: PaintLimits, cancel: CancelCheck,
            worker: CoroutineScope? = null,
        ): PaintedWorld {
            val solids = ArrayList<Solid>()
            val others = built.others.map { s ->
                val own = ArrayList<Solid>()
                // The skin picture is the first subject's, so a further one carries its pattern on its own vertices.
                val skinned = s.design.skin
                fun skinOf(mesh: FormMesh) =
                    if (s.design.parts.isNotEmpty()) Pigment.Each(SkinPainter.paintVertexColors(s.design, mesh, s.sculpture?.field, cancel, seed))
                    else if (skinned.pattern == SkinPattern.NONE) Pigment.Flat(skinned.tint)
                    else Pigment.Each(WorldTextures.skinColors(skinned, mesh.positions, mesh.normals))
                s.sculpture?.let { own.add(Solid(it.mesh, PaintTexture.GRAIN, skinOf(it.mesh), Brush(skinned.dark, subject = true), 1f)) }
                for (d in s.details) {
                    val isMouth = d.mouthParts.isNotEmpty()
                    val pigment = if (d.skinned) skinOf(d.mesh) else Pigment.Each(d.mesh.colors)
                    own.add(
                        Solid(
                            d.mesh, PaintTexture.GRAIN, pigment,
                            Brush(shade = if (d.eyes) 0.25f else if (isMouth) 0.28f else 1f, subject = true),
                            line = if (d.eyes || isMouth || d.translucency != null) 0f else 0.8f,
                            detail = true,
                            eyes = d.eyes,
                            eyeParts = d.eyeParts,
                            translucency = d.translucency,
                            smoothSkin = d.smoothSkin,
                            mouthParts = d.mouthParts,
                        ),
                    )
                }
                s to own
            }
            val translucent = isTranslucentSubject(built.design)
            val bodyLine = if (translucent) 0f else 1f
            val bodyShade = if (translucent) 0.55f else 1f
            built.sculpture?.let { solids.add(Solid(it.mesh, PaintTexture.SKIN, Pigment.Light, Brush(skin.dark, shade = bodyShade, subject = true), bodyLine)) }
            for (d in built.details) {
                if (d.skinned) {
                    solids.add(Solid(d.mesh, PaintTexture.SKIN, Pigment.Light, Brush(skin.dark, shade = bodyShade, subject = true), bodyLine, detail = true))
                } else {
                    val isFoilClear = d.translucency != null
                    val isMouth = d.mouthParts.isNotEmpty()
                    // Eyes, mouths (gaze, blink, calling), and gossamer backlit wing/fin edges skip static contour shells.
                    solids.add(
                        Solid(
                            d.mesh, PaintTexture.GRAIN, Pigment.Each(d.mesh.colors),
                            Brush(shade = if (d.eyes) 0.25f else if (isMouth) 0.28f else if (translucent || isFoilClear) 0.68f else 1f, subject = true),
                            line = if (d.eyes || isMouth || translucent || isFoilClear) 0f else 0.8f,
                            detail = true, eyes = d.eyes, eyeParts = d.eyeParts,
                            translucency = d.translucency,
                            smoothSkin = d.smoothSkin,
                            mouthParts = d.mouthParts,
                        ),
                    )
                }
            }
            val shells = (listOf(built.sculpture) + built.others.map { it.sculpture })
                .mapIndexedNotNull { n, sculpture -> sculpture?.shells?.let { n to it } }.toMap()
            return assemble(
                solids, built.world, seed, limits, cancel, others,
                skinShapes = built.design?.let { SkinUv.shapesFor(it) },
                skinDesign = built.design,
                skinField = built.sculpture?.field,
                skinSpec = skin,
                worker = worker,
            ).also { w ->
                w.legShells = shells
                w.movingFans = (listOf(built.details) + built.others.map { it.details })
                    .mapIndexedNotNull { n, details -> details.flatMap { it.fans }.takeIf { it.isNotEmpty() }?.let { n to it } }.toMap()
            }
        }

        /**
         * The person's own drawing as living ink strokes on luminous backlit Xuan paper, with colour running in
         * from the strokes when it blooms (IW-77). Needs no AI design. A [setting] gives it a quiet world of
         * that kind, and lifts it off the seabed or the clouds. Without one it stands above a lake at dawn.
         */
        fun of(
            drawing: InflatedDrawing, seed: Long,
            limits: PaintLimits = PaintLimits(), cancel: CancelCheck = CancelCheck.NEVER, setting: Setting? = null,
        ): PaintedWorld {
            val meshes = listOfNotNull(drawing.body, drawing.marks).let { m -> Settings.lift(m, setting).let { d -> if (d == 0f) m else m.map { it.raised(d) } } }
            val body = drawing.body?.let { meshes.first() }
            val marks = drawing.marks?.let { meshes.last() }
            val lift = if (body != null && drawing.body != null) body.bounds.minY - drawing.body.bounds.minY else 0f
            val liftedStrokes = if (lift == 0f || drawing.strokes.isEmpty()) drawing.strokes else drawing.strokes.map { s ->
                FloatArray(s.size) { if (it % 2 == 1) s[it] + lift else s[it] }
            }
            val liftedDrawing = InflatedDrawing(body, marks, drawing.transform, liftedStrokes)
            val solids = listOfNotNull(
                body?.let { Solid(it, PaintTexture.SKIN, Pigment.Light, Brush(subject = true), 0.45f) },
                marks?.let { Solid(it, PaintTexture.GRAIN, Pigment.Flat(0x1e1a18), Brush(0.4f, subject = true), 0f) },
            )
            return runBlocking {
                assemble(
                    solids, WorldLayout.of(quiet(setting), seed, meshes, cancel = cancel), seed, limits, cancel,
                    rawDrawing = liftedDrawing,
                )
            }
        }

        /** The world around a drawing that has no design. */
        private fun quiet(setting: Setting?): FormDesign {
            fun of(mood: Mood, ground: Ground, light: SkyLight, vararg scatter: Pair<WorldKind, Int>) = FormDesign(
                "", "", DesignKind.ABSTRACT, null, Skin(SkinPattern.NONE, 0xefe4cf, 0x2a2220, 0f), emptyList(), emptyList(),
                WorldPlan(mood, ground, Ridge.PEAKS, light, scatter.map { Scatter(it.first, it.second) }, emptyList(), setting),
            )
            return when (setting) {
                null, Setting.WATER -> of(
                    Mood.DAWN, Ground.WATER, SkyLight.SUN, WorldKind.PINE to 6, WorldKind.ROCK to 8, WorldKind.REED to 26,
                    WorldKind.LOTUS to 12, WorldKind.CRANE to 5, WorldKind.CLOUD to 7,
                )
                Setting.LAND -> of(
                    Mood.DAWN, Ground.GRASS, SkyLight.SUN, WorldKind.PINE to 7, WorldKind.PLUM to 4, WorldKind.ROCK to 9,
                    WorldKind.REED to 20, WorldKind.BUTTERFLY to 6, WorldKind.CLOUD to 7,
                )
                Setting.AIR -> of(
                    Mood.DAWN, Ground.CLOUD, SkyLight.SUN, WorldKind.CLOUD to 16, WorldKind.CRANE to 9, WorldKind.PINE to 4, WorldKind.ROCK to 4,
                )
                Setting.UNDERWATER -> of(
                    Mood.NOON, Ground.SAND, SkyLight.NONE, WorldKind.KELP to 20, WorldKind.ROCK to 9, WorldKind.CORAL to 9,
                    WorldKind.SEA_FAN to 6, WorldKind.PLATE_CORAL to 6, WorldKind.SEA_GRASS to 40, WorldKind.STARFISH to 5,
                    WorldKind.SMALL_FISH to 24, WorldKind.JELLYFISH to 3, WorldKind.BUBBLES to 6,
                )
            }
        }

        /** True when a subject can leave the place where it was drawn. */
        private fun travels(design: FormDesign) = design.effectiveLife().let { it.moves || it.motion != null } || design.nature.moves

        private fun FormMesh.raised(d: Float) = FormMesh(
            FloatArray(positions.size) { if (it % 3 == 1) positions[it] + d else positions[it] }, normals, colors, indices,
            Bounds(bounds.minX, bounds.minY + d, bounds.minZ, bounds.maxX, bounds.maxY + d, bounds.maxZ),
        )

        private suspend fun assemble(
            solids: List<Solid>, world: WorldLayout, seed: Long, limits: PaintLimits, cancel: CancelCheck,
            others: List<Pair<BuiltSubject, List<Solid>>> = emptyList(),
            skinShapes: List<SkinUv.Shape>? = null,
            skinDesign: FormDesign? = null,
            skinField: SculptField? = null,
            skinSpec: Skin? = null,
            rawDrawing: InflatedDrawing? = null,
            worker: CoroutineScope? = null,
        ): PaintedWorld {
            cancel.check()
            val palette = MoodPalette.of(world.mood, world.setting, world.ground)
            val scenerySubject = skinDesign?.parts?.isEmpty() == true
            // The summit above the clouds is painted and planted as meadow.
            val ground = if (world.land.summit) Ground.GRASS else world.ground
            val sun = world.plan.lightDir
            val panorama = SkyPanorama.of(world.mood, world.light, world.setting)
            val painter = Painter(palette, deep = world.composition != null, ground = ground, light = sun,
                paintedLight = panorama != null)
            val primaryFace = skinDesign?.let { subjectFaceOf(it) }
            val sea = world.setting == Setting.UNDERWATER
            val dry = !sea && ground in DRY
            val wet = !sea && ground == Ground.WATER
            val rich = dry || sea
            val foot = Footprint(if (rich || wet) solids.map { it.mesh } else emptyList())
            // Split the subject's foot shadow into its own batch so a living subject carries it (IW-30C); at rest identical.
            val standing = others.filterNot { travels(it.first.design) }.flatMap { (s, own) -> own.map { it.mesh.moved(s.design.atX, s.design.atZ) } }
            val shadowResult = when {
                dry -> ContactShadows.of(
                    foot, world.items, ground, palette, splitSubject = true,
                    still = if (standing.isEmpty()) null else Footprint(standing),
                    land = world.land,
                    meshes = solids.map { it.mesh },
                    light = sun, longCast = panorama != null,
                )
                wet -> ContactShadows.of(
                    foot, emptyList(), ground, palette, splitSubject = true,
                    land = world.land,
                    meshes = solids.map { it.mesh },
                    light = sun, longCast = panorama != null,
                )
                else -> ContactShadows.Result(null, null)
            }
            val shadows = shadowResult.items
            val subjectShadow = shadowResult.subject
            val extraSubjects = others.mapIndexed { n, (subject, own) ->
                cancel.check()
                val out = Batches()
                val otherFace = subjectFaceOf(subject.design)
                for (s in own) {
                    val m = s.mesh
                    val paint = painter.paint(m.positions, m.normals, s.pigment, HOME, brush = s.brush, face = otherFace)
                    val isFoilClear = s.translucency != null
                    if (isFoilClear) applyFoilTranslucency(m.normals, s.translucency!!, paint, sun, WorldLight.rimTint(palette))
                    out.of(s.texture, PaintLayer.SCULPTURE, clear = isFoilClear, smoothSkin = s.smoothSkin).addMetric(m.positions, m.normals, m.indices, paint)
                    // Lines go into the same batch: each further subject then costs one draw call, not two.
                    if (s.line > 0) contour(painter, out.of(s.texture, PaintLayer.SCULPTURE), m.positions, m.normals, m.indices, HOME, s.line, field = subject.sculpture?.field, isDetail = s.detail)
                }
                // Only one that travels needs a shadow of its own; the others' lie with the items' shadows.
                val shadow = if (dry && travels(subject.design)) {
                    ContactShadows.of(Footprint(own.map { it.mesh }), emptyList(), ground, palette, splitSubject = true, meshes = if (panorama != null) own.map { it.mesh } else emptyList(),
                        light = sun, longCast = panorama != null).subject
                } else null
                val circle = subject.circle()
                Triple(PaintedSubject(subject.design, circle[0], circle[1], circle[2]), out.build().map { it.ownedBy(n + 1) }, shadow?.ownedBy(n + 1))
            }
            val mist = if (dry && !world.land.summit) listOf(MIST_FAR, MIST_NEAR).map { HillMist.band(it, seed, painter, palette) } else listOf(emptyList(), emptyList())
            // A composed place has one more band, between the stage and the landmark (IW-46).
            val veil = if (dry && !world.land.summit && world.composition != null) HillMist.band(MIST_STAGE, seed, painter, palette) else emptyList()
            val extra = veil.sumOf { it.triangles } + (shadows?.triangles ?: 0) + (subjectShadow?.triangles ?: 0) + mist.sumOf { band -> band.sumOf { it.triangles } } +
                extraSubjects.sumOf { s -> s.second.sumOf { it.triangles } + (s.third?.triangles ?: 0) }
            val kit = (if (rich) limits.land else if (wet) limits.water - limits.shore else limits.triangles) - extra
            val subjectMetrics = subjectContourMetrics(solids, skinDesign)
            val solidContours = solids.map { s ->
                cancel.check()
                if (s.line > 0) Contours.of(
                    s.mesh.positions, s.mesh.normals, s.mesh.indices, HOME, s.line,
                    field = skinField, isDetail = s.detail,
                    refDistance = subjectMetrics?.refDistance,
                    worldScale = subjectMetrics?.worldScale ?: 1f,
                    trueSize = subjectMetrics?.trueSize ?: 0f,
                    light = sun,
                ) else null
            }
            val contourCounts = IntArray(solids.size) { i -> (solidContours[i]?.indices?.size ?: 0) / 3 }
            val habitat = when {
                sea -> WorldHabitat.SEA
                dry && ground == Ground.SAND -> WorldHabitat.DESERT
                else -> WorldHabitat.LAND
            }
            // The budget treats drawn scenery as one mesh. A moving placement can expand into several copies.
            val drawnMovers = world.items.filter { it.drawnScenery && WorldKit.moves(it.kind) }
                .associateBy { it.copy(drawnScenery = false) }
            val budgetItems = world.items.map { if (it.drawnScenery && WorldKit.moves(it.kind)) it.copy(drawnScenery = false) else it }
            val plan = DetailBudget(solids, budgetItems, seed, kit, dry && ground == Ground.SNOW, cancel, contourCounts, habitat, world.takeMountainMeshes())
            val out = Batches()

            val pendingSkin = ArrayList<Pair<Solid, Paint>>()
            val pendingEyes = ArrayList<Triple<BatchBuffer, Int, dev.inkweaver.app.form.EyePart>>()
            val pendingMouths = ArrayList<Triple<BatchBuffer, Int, dev.inkweaver.app.form.MouthPart>>()
            var drawingPicture: SkinPicture? = null
            val translucentSubject = isTranslucentSubject(skinDesign)
            for ((idx, s) in solids.withIndex()) {
                cancel.check()
                val m = s.mesh
                val isClearSkin = translucentSubject && s.texture == PaintTexture.SKIN
                val isFoilClear = s.translucency != null
                val target = out.of(s.texture, PaintLayer.SCULPTURE, clear = isClearSkin || isFoilClear, smoothSkin = s.smoothSkin)
                if (rawDrawing != null && m === rawDrawing.body && s.texture == PaintTexture.SKIN) {
                    drawingPicture = DrawingPainter.paintBody(target, rawDrawing, m, palette, seed, cancel, sun)
                } else if (rawDrawing != null && m === rawDrawing.marks) {
                    target.addMetric(m.positions, m.normals, m.indices, DrawingPainter.paintMarks(m, palette, seed, sun))
                } else {
                    val paint = painter.paint(m.positions, m.normals, s.pigment, HOME, brush = s.brush, face = primaryFace)
                    if (isClearSkin) applyTranslucentBody(m.positions, m.normals, paint, HOME, s.detail)
                    if (isFoilClear) applyFoilTranslucency(m.normals, s.translucency!!, paint, sun, WorldLight.rimTint(palette))
                    if (s.texture == PaintTexture.SKIN && !skinShapes.isNullOrEmpty() && skinDesign != null && skinSpec != null) {
                        pendingSkin += s to paint
                    } else if (s.texture == PaintTexture.SKIN && !skinShapes.isNullOrEmpty()) {
                        if (s.detail) SkinUv.addDetailTo(target, m.positions, m.normals, m.indices, paint)
                        else SkinUv.addTo(target, m.positions, m.indices, paint, skinShapes)
                    } else if (s.eyes && s.eyeParts.isNotEmpty()) {
                        val baseVert = target.vertexCount
                        target.addPlain(m.positions, null, m.indices, paint)
                        for (ep in s.eyeParts) pendingEyes += Triple(target, baseVert, ep)
                    } else if (s.mouthParts.isNotEmpty()) {
                        val baseVert = target.vertexCount
                        target.addPlain(m.positions, null, m.indices, paint)
                        for (mp in s.mouthParts) pendingMouths += Triple(target, baseVert, mp)
                    } else {
                        target.addMetric(m.positions, m.normals, m.indices, paint)
                    }
                }
                val c = solidContours[idx]
                if (c != null && plan.contours(s)) {
                    out.of(PaintTexture.SOLID, PaintLayer.SCULPTURE).addContour(c, painter.line(c.positions, floatArrayOf(0.10f, 0.10f, 0.11f), HOME, c.lit))
                }
            }
            val skinTarget = if (pendingSkin.isEmpty()) null
                else out.of(PaintTexture.SKIN, PaintLayer.SCULPTURE, clear = translucentSubject)
            fun paintSkin(): SkinPicture? = drawingPicture ?: if (skinTarget != null && skinDesign != null && !skinShapes.isNullOrEmpty() && skinSpec != null) {
                cancel.check()
                SkinPainter.paintAndAdd(skinTarget, pendingSkin, skinDesign, skinField, skinShapes, skinSpec, cancel, seed)
            } else null
            val desert = dry && ground == Ground.SAND
            fun paintRidges(): List<PaintedBatch> = when {
                desert -> FarDunes.build(palette, world.plan, seed, cancel)
                // The world in which a drawing waits keeps the paper place's mountains, so that nobody has left it.
                rawDrawing != null && !sea -> Ridges.build(Ridge.PEAKS, palette, PaperPlace.SEED, plan.ridgeDetail, cancel).map { PaperPlaceTones.soften(it, palette) }
                else -> Ridges.build(world.ridge, palette, seed, plan.ridgeDetail, cancel, world.plan)
            }
            val skinWork = worker?.async { paintSkin() }
            val ridgeWork = worker?.async { paintRidges() }
            val serialSkin = if (skinWork == null) paintSkin() else null
            val added = ArrayList<Triple<WorldItem, BatchBuffer, IntRange>>()
            val nearOutlines = LinkedHashMap<WorldItem, PaintedBatch>()
            for (p in plan.items) if (!WorldKit.moves(p.item.kind)) {
                cancel.check()
                val near = p.item.drawnScenery || p.item.x * p.item.x + p.item.z * p.item.z < ACT_RING * ACT_RING
                // Item ranges never include the sculpture buffer, which may still be written by the skin painter.
                val before = if (near) out.counts(except = skinTarget) else null
                val outline: ((PaintedBatch) -> Unit)? = if (p.item.nearAnswer != null || p.item.drawnScenery && !p.item.kind.airborne) {
                    { nearOutlines[p.item] = it }
                } else null
                Placer(p, painter, palette, out, composed = world.composition != null, land = world.land).add(plan.mesh(p), outline)
                if (before != null) for ((buffer, now) in out.counts(except = skinTarget)) {
                    val was = before[buffer] ?: 0
                    if (now > was) added += Triple(p.item, buffer, was until now)
                }
            }
            val serialRidges = if (ridgeWork == null) paintRidges() else null
            val movers = plan.items.filter { WorldKit.moves(it.item.kind) }.groupBy { it.item.kind }.map { (kind, group) ->
                cancel.check()
                val pieces = plan.mesh(group.first()).pieces
                val clear = pieces.any { it.clear }
                val b = BatchBuffer(PaintTexture.GRAIN, PaintLayer.MIDDLE, transparent = clear, twoSided = !clear && kind != WorldKind.LANTERN)
                val near = group.firstOrNull { it.item.nearAnswer != null }?.item
                val warm = near?.let { NearOutline.buffer(PaintLayer.MIDDLE) }
                val viewer = near?.let {
                    val eye = NearOutline.visitor
                    floatArrayOf((eye[0] - it.x) / it.scale, (eye[1] - it.y) / it.scale, (eye[2] - it.z) / it.scale)
                }
                for (piece in pieces) {
                    val m = piece.mesh
                    if (warm != null && viewer != null && !piece.clear) {
                        NearOutline.add(warm, painter, m.positions, m.normals, m.indices, viewer, piece.line)
                    }
                    // Far enough to be out of the mist, because the same mesh serves near and far copies.
                    val paint = painter.paint(m.positions, m.normals, piece.pigment, HOME, brush = piece.brush)
                    if (piece.clear) rim(m.positions, m.normals, paint, HOME)
                    b.addMetric(m.positions, m.normals, m.indices, paint)
                }
                val drawnAnchors = ArrayList<Int>()
                val copies = buildList {
                    for (placed in group) {
                        val item = drawnMovers[placed.item] ?: placed.item
                        val pose = when {
                            kind == WorldKind.BUTTERFLY && item.drawnScenery -> clearOfRockAndFace(item, world.items)
                            sea && item.drawnScenery && kind.schooling -> MoverAnimator.faceOrbit(item)
                            kind == WorldKind.SONGBIRD && item.y == 0f -> item.copy(y = world.land.height(item.x, item.z))
                            else -> item
                        }
                        val placementCopies = WorldKit.copies(pose)
                        if (item.drawnScenery) drawnAnchors += size + placementCopies.size / 2
                        addAll(placementCopies)
                    }
                }
                PaintedMover(kind, b.build()!!, copies, warm?.build(), drawnAnchors)
            }
            val patches = if (dry) GroundLight(ground, palette, seed) else null
            // Nothing grows under a further subject either.
            val under = if (others.isEmpty() || !(rich || wet)) foot else Footprint(
                solids.map { it.mesh } + others.flatMap { (s, own) -> own.map { it.mesh.moved(s.design.atX, s.design.atZ) } },
            )
            val sow = Sowing(under, world.items, world.paths, painter, seed, cancel,
                if (sea) Seabed.CEILING else Float.MAX_VALUE, world.land, DrawnRock(plan, world.land, cancel), scenerySubject)
            when {
                sea -> Seabed(sow).plant()
                desert && patches != null -> DesertSand(patches, sow).plant()
                else -> Meadow(patches ?: GroundLight(ground, palette, seed), sow).plant(ground)
            }
            val carpet = if (!rich || ground != Ground.GRASS) null else {
                val rings = Carpet.rings()
                val height = { x: Float, z: Float -> if (world.land.flat) 0f else world.land.height(x, z) }
                val light = patches ?: GroundLight(ground, palette, seed)
                val shift = GroundPainting.shiftOf(seed)
                val paper = Painter.rgb(palette.paper)
                // The colour of the ground at a place, with the air that lies over it far off, as the ground picture has it.
                val colour = { x: Float, z: Float ->
                    val c = FloatArray(3)
                    GroundPainting.GRASS.at(x, z, shift, c)
                    val lit = light.tint(x, z); val grown = Sward.tint(x, z)
                    val air = Painter.step(15f, 95f, kotlin.math.hypot(x, z)) * 0.7f
                    for (i in 0..2) c[i] = Painter.mix(c[i] * lit[i] * grown[i], paper[i], air)
                    c
                }
                val ribbons = Ribbons.meshes(seed, { x, z -> sow.open(x, z, 0.2f) && sow.clear(x, z) > 0.6f }, { x, z -> sow.clear(x, z) * RIBBON_SIGHT }, height, light = sun.takeIf { panorama != null }, night = WorldLight.isNight(palette), colour = colour)
                // Near tiles may reach a path's edge; the larger ones keep farther off.
                Carpet(rings, listOf(0.45f, 0.75f).map { margin -> { x: Float, z: Float -> sow.open(x, z, margin) } }, height, sow::clear, ribbons)
            }
            val skinPicture = if (skinWork != null) skinWork.await() else serialSkin
            val ridges = ridgeWork?.await() ?: checkNotNull(serialRidges)
            val built = HashMap<BatchBuffer, PaintedBatch>()
            val still = ridges.take(2) + mist[0] + ridges.drop(2) + mist[1] + veil +
                out.build(built) + extraSubjects.flatMap { it.second }
            val ranges = added.mapNotNull { (item, buffer, span) -> built[buffer]?.let { item to ItemRange(it, span.first, span.last + 1) } }
                .groupBy({ it.first }, { it.second })
            val room = if (rich) limits.fields else if (wet) minOf(limits.shore, limits.water - still.sumOf { it.triangles } - movers.sumOf { it.batch.triangles * it.items.size }) else 0
            val fields = sow.fields(room)
            val petals = world.items.find { it.kind == WorldKind.OLD_TREE }?.let { PetalFall.under(it, painter, palette) }
            val eyeSpecs = pendingEyes.mapNotNull { (buf, off, ep) -> built[buf]?.let { EyeBatchBinding(it, off, ep) } }
            val mouthSpecs = pendingMouths.mapNotNull { (buf, off, mp) -> built[buf]?.let { MouthBatchBinding(it, off, mp) } }
            return PaintedWorld(world.mood, ground, world.light, palette, still, movers, world.setting, fields, shadows, subjectShadow, patches, petals, world, seed, skinPicture, carpet, carpet?.let { c -> c.rings.map { it.mesh.batch(painter, 0f) } + c.ribbons.map { it.batch(painter, 0f, toned = false) } }.orEmpty())
                .also { w ->
                    w.scenerySubject = scenerySubject
                    w.itemRanges = ranges
                    w.nearOutlines = nearOutlines
                    w.eyeBindings = eyeSpecs
                    w.mouthBindings = mouthSpecs
                    w.others = extraSubjects.map { it.first }
                    w.subjectShadows = extraSubjects.mapNotNull { it.third }
                    if (others.isNotEmpty()) w.firstReach = solids.maxOfOrNull { s ->
                        var r = 0f
                        for (i in s.mesh.positions.indices step 3) r = maxOf(r, kotlin.math.hypot(s.mesh.positions[i], s.mesh.positions[i + 2]))
                        r
                    } ?: 0f
                }
        }

        private class ContourMetrics(val refDistance: Float, val worldScale: Float, val trueSize: Float)

        /** Computes true world scale, body size, and close-approach reference distance for subject contours (IW-77). */
        /**
         * Where a drawn butterfly starts: at its drawn place, or at the nearest one from which its whole flight stays out
         * of every rock and an arm's length from the person.
         */
        private fun clearOfRockAndFace(item: WorldItem, items: List<WorldItem>): WorldItem {
            // How far MoverAnimator takes a butterfly from its place: 0.55 m each way along x and z.
            val flight = 0.55f * sqrt(2f) + item.reach
            val rocks = items.filter {
                it.kind == WorldKind.ROCK || it.kind == WorldKind.SCHOLAR_ROCK || it.kind == WorldKind.MOUNTAIN
            }
            fun clear(x: Float, z: Float) = hypot(x, z - WorldLayout.VIEWER_Z) > flight + ARM_M &&
                rocks.none { hypot(x - it.x, z - it.z) <= it.core + flight }
            for (n in 0..140) for (turn in 0 until if (n == 0) 1 else 16) {
                val a = turn * (PI / 8).toFloat()
                val x = item.x + cos(a) * n * 0.5f
                val z = item.z + sin(a) * n * 0.5f
                if (clear(x, z)) return item.copy(x = x, z = z)
            }
            return item
        }

        private fun subjectContourMetrics(solids: List<Solid>, design: FormDesign?): ContourMetrics? {
            if (design == null || solids.isEmpty()) return null
            var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
            var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
            for (s in solids) {
                val p = s.mesh.positions
                for (i in p.indices step 3) {
                    minX = minOf(minX, p[i]); maxX = maxOf(maxX, p[i])
                    minY = minOf(minY, p[i + 1]); maxY = maxOf(maxY, p[i + 1])
                    minZ = minOf(minZ, p[i + 2]); maxZ = maxOf(maxZ, p[i + 2])
                }
            }
            if (minX > maxX) return null
            val longest = maxOf(maxX - minX, maxY - minY, maxZ - minZ).coerceAtLeast(0.1f)
            val stature = design.effectiveLife().stature
            val worldScale = if (stature != null) (stature / longest).coerceIn(0.05f, 3f) else 1f
            val trueSize = longest * worldScale
            val refDist = (0.85f + 0.65f * trueSize).coerceIn(0.90f, 3.6f)
            return ContourMetrics(refDist, worldScale, trueSize)
        }

        /** Computes the geometric face zone from a design's eyes and front angle so [Painter] keeps the face clearest in all moods. */
        private fun subjectFaceOf(design: FormDesign): SubjectFace? {
            val eyes = ArrayList<FloatArray>()
            var maxEyeR = 0.05f
            for (d in design.details) if (d is dev.inkweaver.app.form.Eye) {
                if (d.radius > maxEyeR) maxEyeR = d.radius
                eyes += floatArrayOf(d.center.x, d.center.y, d.center.z)
                if (d.mirror) eyes += floatArrayOf(d.center.x, d.center.y, -d.center.z)
            }
            if (eyes.isEmpty()) return null
            var ex = 0f; var ey = 0f; var ez = 0f
            for (e in eyes) { ex += e[0]; ey += e[1]; ez += e[2] }
            ex /= eyes.size; ey /= eyes.size; ez /= eyes.size
            var spread = 0f
            for (e in eyes) {
                val dx = e[0] - ex; val dy = e[1] - ey; val dz = e[2] - ez
                val dist = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
                if (dist > spread) spread = dist
            }
            val fa = dev.inkweaver.app.form.BodyFront.angle(design)
            val fx = kotlin.math.cos(fa); val fz = kotlin.math.sin(fa)
            val faceR = maxOf(spread * 1.55f + maxEyeR * 3.0f, 0.34f).coerceAtMost(1.35f)
            return SubjectFace(ex + fx * faceR * 0.14f, ey - faceR * 0.14f, ez + fz * faceR * 0.14f, faceR, fx, fz)
        }

        /**
         * True when a subject's material and luminous/floating nature make its body translucent (IW-81):
         * e.g. glowing/floating water or luminous air beings without opaque scales or planks.
         */
        internal fun isTranslucentSubject(design: FormDesign?): Boolean {
            if (design == null) return false
            val life = design.effectiveLife()
            val mat = life.effectiveMaterial(design)
            val hasGlow = life.idle.any { it.action == LifeAction.GLOW } ||
                life.near.any { it.action == LifeAction.GLOW } ||
                life.touch.any { seq -> seq.any { it.action == LifeAction.GLOW } } ||
                life.rules.any { it.kind == ActKind.LIGHT }
            if (mat == SubjectMaterial.WATER) {
                val smoothSkin = design.skin.pattern != SkinPattern.SCALES && design.skin.pattern != SkinPattern.PLANKS
                // Floating alone is no glass: a smooth swimmer is solid.
                return hasGlow && smoothSkin
            }
            return mat == SubjectMaterial.AIR && hasGlow
        }

        /**
         * Luminous glow colour for `GLOW` and `ActKind.LIGHT` derived from the subject's own pigment (IW-81):
         * translucent or cool-hued bodies glow in a lifted pastel of their own hue instead of turning peach under amber.
         */
        internal fun subjectGlowRgb(design: FormDesign?): Int {
            if (design == null) return 0xffd27a
            val tint = Painter.rgb(design.skin.tint)
            val accent = Painter.rgb(design.skin.accent)
            val hi = maxOf(tint[0], tint[1], tint[2])
            val lo = minOf(tint[0], tint[1], tint[2])
            val sat = if (hi > 1e-4f) (hi - lo) / hi else 0f
            val coolHue = tint[2] > tint[0] * 0.92f || (tint[1] > tint[0] * 1.08f && tint[2] > 0.35f)
            if (!isTranslucentSubject(design) && (!coolHue || sat < 0.18f)) return 0xffd27a
            // Lift the subject's own tint + soft accent toward a bright bioluminescent hue.
            var r = Painter.mix(tint[0], accent[0], 0.30f)
            var g = Painter.mix(tint[1], accent[1], 0.30f)
            var b = Painter.mix(tint[2], accent[2], 0.30f)
            val m = maxOf(r, g, b).coerceAtLeast(1e-4f)
            val gain = (0.94f / m).coerceAtMost(1.8f)
            r = Painter.mix((r * gain).coerceIn(0f, 1f), 1f, 0.24f)
            g = Painter.mix((g * gain).coerceIn(0f, 1f), 1f, 0.24f)
            b = Painter.mix((b * gain).coerceIn(0f, 1f), 1f, 0.24f)
            val ri = (r * 255f + 0.5f).toInt().coerceIn(0, 255)
            val gi = (g * 255f + 0.5f).toInt().coerceIn(0, 255)
            val bi = (b * 255f + 0.5f).toInt().coerceIn(0, 255)
            return (ri shl 16) or (gi shl 8) or bi
        }

        /**
         * Fresnel-weighted translucency & gentle self-luminous lift for translucent bodies (IW-81):
         * clearer through the belly/centre so background & inner strands show through, brighter & fuller along the rim.
         */
        private fun applyTranslucentBody(
            positions: FloatArray,
            normals: FloatArray,
            paint: Paint,
            viewer: FloatArray,
            isDetail: Boolean,
        ) {
            val count = positions.size / 3
            for (i in 0 until count) {
                val o = i * 3
                val dx = viewer[0] - positions[o]
                val dy = viewer[1] - positions[o + 1]
                val dz = viewer[2] - positions[o + 2]
                val front = kotlin.math.abs(normals[o] * dx + normals[o + 1] * dy + normals[o + 2] * dz) /
                    maxOf(length(dx, dy, dz), 1e-6f)
                val edge = (1f - front).coerceIn(0f, 1f)
                val rim = edge * edge
                val alpha = if (isDetail) {
                    (0.46f + 0.36f * rim).coerceIn(0.42f, 0.84f)
                } else {
                    (0.54f + 0.32f * rim + 0.06f * Painter.step(0.6f, 1f, normals[o + 1])).coerceIn(0.50f, 0.90f)
                }
                val cOff = i * 4
                // Keep bioluminescent bodies luminous even in night/underwater moods, with soft rim glow.
                val glowLift = 1.18f + 0.26f * rim
                for (k in 0..2) {
                    paint.color[cOff + k] = (paint.color[cOff + k] * glowLift + 0.03f * rim).coerceIn(0f, 1f)
                }
                paint.color[cOff + 3] = alpha
                paint.ink[cOff + 3] = (0.55f + 0.35f * rim).coerceIn(0.50f, 0.92f)
            }
        }

        /**
         * Thin-edge backlit light transmission and alpha falloff for sculpted wing/fin webs and feather margins (IW-99c).
         * Root/arm stays firm and rich; thin outer edges glow softly with transmitted world light and let background show through.
         */
        private fun applyFoilTranslucency(
            normals: FloatArray,
            thinness: FloatArray,
            paint: Paint,
            sun: FloatArray,
            rimTint: FloatArray,
        ) {
            val count = minOf(normals.size / 3, thinness.size)
            for (i in 0 until count) {
                val thin = thinness[i].coerceIn(0f, 1f)
                val o = i * 3
                val backLight = kotlin.math.abs(normals[o] * sun[0] + normals[o + 1] * sun[1] + normals[o + 2] * sun[2])
                val transmit = thin * (0.45f + 0.55f * backLight)
                val cOff = i * 4
                for (k in 0..2) {
                    val base = paint.color[cOff + k]
                    paint.color[cOff + k] = (base * (1f + 0.36f * transmit) + rimTint[k] * 0.24f * transmit).coerceIn(0f, 1f)
                }
                paint.color[cOff + 3] = (0.90f - 0.54f * thin).coerceIn(0.32f, 0.92f)
                paint.ink[cOff + 3] = (0.84f - 0.50f * thin).coerceIn(0.28f, 0.88f)
            }
        }

        /** One item on its own, standing at x = [x]. */
        internal fun item(
            kind: WorldKind, variant: Int, level: Int, scale: Float = 1f, x: Float = 0f,
            palette: MoodPalette = MoodPalette.DAWN,
            seed: Long = variant.toLong() * 9973L + kind.ordinal * 131L + 7L,
            habitat: WorldHabitat = when {
                palette.water != null -> WorldHabitat.SEA
                palette.name.startsWith("DESERT_") -> WorldHabitat.DESERT
                else -> WorldHabitat.LAND
            },
        ): List<PaintedBatch> {
            val out = Batches()
            val placed = Placed(WorldItem(kind, x, 0f, 0f, 0f, scale), variant, 0f, seed)
            Placer(placed, Painter(palette), palette, out).add(WorldKit.build(kind, variant, level, seed, habitat))
            return out.build()
        }
    }
}
