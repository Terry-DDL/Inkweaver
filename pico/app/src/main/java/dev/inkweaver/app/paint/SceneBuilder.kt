package dev.inkweaver.app.paint

import dev.inkweaver.app.touch.TouchKind
import dev.inkweaver.app.touch.TouchNumbers
import dev.inkweaver.app.touch.TouchShape
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.pico.spatial.core.ecs.resource.TextureResource
import dev.inkweaver.app.content.InkStroke
import dev.inkweaver.app.content.StrokeToFormAdapter
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.InflatedDrawing
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.sound.SoundPlan
import dev.inkweaver.app.touch.TouchTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.isActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** What only a world under water has. */
class PreparedSea internal constructor(
    internal val light: PreparedSeaLight,
    /** The subject hangs in the water and does not rest on the seabed. */
    val floats: Boolean,
    /** The pearl batch for the bubbles that rise where the seabed is touched (IW-16A). */
    internal val pearl: PreparedBatchModels?,
)

/** Background-prepared world + sculpture assets ready for 1-mesh-per-task upload. */
class PreparedKitScene(
    val ground: Ground,
    val groundKey: GroundTextureKey,
    val light: SkyLight,
    val palette: MoodPalette,
    /** Toward the sun or moon of this world. */
    val sunDir: FloatArray,
    val batches: List<PreparedBatchModels>,
    val fields: List<PreparedFieldModels>,
    val movers: List<PreparedMoverModels>,
    val shadows: PreparedBatchModels?,
    /** The subject's own contact shadow (IW-30C), mounted on a root that follows a living subject. */
    val subjectShadow: PreparedBatchModels?,
    val petals: PreparedPetalEmitter?,
    skinBitmap: Bitmap?,
    skyBitmaps: WorldTextures.SkyBitmaps?,
    groundBitmaps: WorldTextures.GroundBitmaps?,
    val reflColorData: PreparedMeshData?,
    val reflInkData: PreparedMeshData?,
    val nearGround: NearGroundPicture,
    /** Set under water. */
    val sea: PreparedSea?,
    /** The answer that this world shows, or null for the person's own drawing. */
    val design: FormDesign?,
    /** Where the things of this world stand; the story of the visit draws them. */
    val layout: dev.inkweaver.app.form.WorldLayout? = null,
    /** The touchable things of this world, in pure data (IW-16A). */
    val touchTargets: List<TouchTarget>,
    /** Round footprints of the placed items and filling, so a living subject keeps clear of them (IW-30). */
    val obstacles: List<dev.inkweaver.app.touch.Obstacle>,
    /** The living subject's own footprint half-width, or 0 when it does not move (IW-30). */
    val subjectRadius: Float,
    /** The drawing seed, so the creature's behaviour is the same each time this world is entered (IW-30). */
    val seed: Long,
    /** Precomputed procedural rig and skin bindings for movable `Limb`/`Fan` parts (IW-35), or null when rigid. */
    val partRig: PreparedPartRig? = null,
    /** The further subjects of the drawing (IW-43). */
    val others: List<PreparedSubject> = emptyList(),
    /** The subject's rules and the items that can move (IW-43). */
    internal val acts: PreparedActs = PreparedActs(null, IntArray(0), emptyList(), emptyMap()),
    /** What is heard in this world, computed in the background alongside the geometry. */
    val soundPlan: SoundPlan,
    val totalTris: Int,
    val buildMs: Long,
    /** Grass that goes with the person, and the mesh of each of its rings (IW-204). */
    internal val carpet: Pair<Carpet, List<PreparedBatchModels>>? = null,
    /** The ground of a composed world, where it rises and falls (IW-53); null where it is level. */
    internal val land: LandData? = null,
    /** The shape of that land, for whatever has to stand on it later. */
    val terrain: dev.inkweaver.app.form.Land? = null,
    internal val nearOutlines: List<Pair<TouchTarget, PreparedBatchModels>> = emptyList(),
) : RecyclableScene {
    @Volatile var skinBitmap: Bitmap? = skinBitmap; private set
    @Volatile var skyBitmaps: WorldTextures.SkyBitmaps? = skyBitmaps; private set
    @Volatile var groundBitmaps: WorldTextures.GroundBitmaps? = groundBitmaps; private set

    private val skinTexRef = java.util.concurrent.atomic.AtomicReference<TextureResource?>(null)
    private val skyTexRef = java.util.concurrent.atomic.AtomicReference<WorldTextures.UploadedTexPair?>(null)
    private val groundTexRef = java.util.concurrent.atomic.AtomicReference<WorldTextures.UploadedTexPair?>(null)
    private val seaNetTexRef = java.util.concurrent.atomic.AtomicReference<TextureResource?>(null)

    private val landRef = java.util.concurrent.atomic.AtomicReference<LandMeshes?>(null)
    /** The land on the GPU, when it went up ahead; the caller owns it from here. */
    internal fun takeLandMeshes(): LandMeshes? = landRef.getAndSet(null)

    fun skyTexturesPresent(): Boolean = skyTexRef.get() != null
    fun groundTexturesPresent(): Boolean = groundTexRef.get() != null
    fun takeSkinTexture(): TextureResource? = skinTexRef.getAndSet(null)
    fun takeSkyTextures(): WorldTextures.UploadedTexPair? = skyTexRef.getAndSet(null)
    fun takeGroundTextures(): WorldTextures.UploadedTexPair? = groundTexRef.getAndSet(null)
    fun takeSeaNetTexture(): TextureResource? = seaNetTexRef.getAndSet(null)

    /**
     * Pre-uploads all immutable meshes and textures owned by this scene, several at a time. Because every container is
     * already registered here before uploading begins, [recycleUnusedBitmaps] is the single cleanup owner on cancel,
     * failure, or eviction: this returns or throws only when no upload is still running.
     */
    internal suspend fun preupload(cancel: CancelCheck) {
        val check = { cancel.check() }
        val jobs = ArrayList<() -> Unit>()
        fun both(models: PreparedBatchModels, name: String) { jobs.add { models.preupload(name, check) } }
        fun colour(models: PreparedBatchModels, name: String) { jobs.add { models.preuploadColorOnly(name, check) } }
        for ((idx, pm) in batches.withIndex()) both(pm, "b_$idx")
        for ((idx, pf) in fields.withIndex()) both(pf.models, "fld_$idx")
        for ((idx, mv) in movers.withIndex()) {
            both(mv.models, "mv_$idx")
            mv.nearOutline?.let { colour(it, "near_mover_$idx") }
        }
        for ((idx, entry) in nearOutlines.withIndex()) colour(entry.second, "near_item_$idx")
        carpet?.second?.forEachIndexed { idx, models -> colour(models, "carpet_$idx") }
        shadows?.let { both(it, "shd") }
        subjectShadow?.let { both(it, "shd_subject") }
        sea?.pearl?.let { both(it, "touch_bubbles") }
        land?.let { data -> jobs.add { check(); landRef.set(LandMeshes.ahead(data)) } }
        skinBitmap?.let { bmp ->
            jobs.add {
                check()
                val tex = WorldTextures.uploadBitmap(bmp, "inkweaver_skin_c")
                skinBitmap = null
                skinTexRef.getAndSet(tex)?.close()
            }
        }
        skyBitmaps?.let { sb ->
            jobs.add {
                check()
                val sc = WorldTextures.uploadBitmap(sb.color, "inkweaver_sky_c")
                val sm = try {
                    check()
                    WorldTextures.uploadBitmap(sb.ink, "inkweaver_sky_m")
                } catch (t: Throwable) { sc.close(); throw t }
                skyBitmaps = null
                skyTexRef.getAndSet(WorldTextures.UploadedTexPair(sc, sm, sb.upperHemisphere))?.close()
            }
        }
        groundBitmaps?.let { gb ->
            jobs.add {
                check()
                val gc = WorldTextures.uploadBitmap(gb.color, "inkweaver_gnd_c", premultiplied = false)
                val gm = try {
                    check()
                    WorldTextures.uploadBitmap(gb.ink, "inkweaver_gnd_m", premultiplied = false)
                } catch (t: Throwable) { gc.close(); throw t }
                groundBitmaps = null
                groundTexRef.getAndSet(WorldTextures.UploadedTexPair(gc, gm))?.close()
            }
        }
        sea?.light?.let { light ->
            light.net?.let { net ->
                jobs.add { check(); seaNetTexRef.getAndSet(WorldTextures.uploadBitmap(net, "inkweaver_sea_net", premultiplied = false))?.close() }
            }
            jobs.add { light.preupload(check) }
        }
        sideBySide(jobs)
    }

    override fun recycleUnusedBitmaps() {
        for (b in batches) b.closeMeshes()
        for (f in fields) f.models.closeMeshes()
        for (m in movers) {
            m.models.closeMeshes()
            m.nearOutline?.closeMeshes()
        }
        for ((_, outline) in nearOutlines) outline.closeMeshes()
        shadows?.closeMeshes()
        subjectShadow?.closeMeshes()
        skinTexRef.getAndSet(null)?.close()
        skyTexRef.getAndSet(null)?.close()
        groundTexRef.getAndSet(null)?.close()
        seaNetTexRef.getAndSet(null)?.close()
        landRef.getAndSet(null)?.close()
        carpet?.second?.forEach { it.closeMeshes() }
        skinBitmap?.takeIf { !it.isRecycled }?.recycle(); skinBitmap = null
        skyBitmaps?.color?.takeIf { !it.isRecycled }?.recycle()
        skyBitmaps?.ink?.takeIf { !it.isRecycled }?.recycle()
        skyBitmaps = null
        groundBitmaps?.recycle(); groundBitmaps = null
        nearGround.recycle()
        sea?.pearl?.closeMeshes()
        sea?.light?.closeTextures()
        sea?.light?.net?.takeIf { !it.isRecycled }?.recycle()
    }
}

/** Builds whole worlds in the background. It leaves out the sky and ground pictures that [environment] already shows. */
internal class SceneBuilder(private val environment: SharedEnvironment) {
    private val SOLID_STRUCTURES = setOf(
        WorldKind.PAVILION, WorldKind.HOUSE, WorldKind.PAGODA,
        WorldKind.BRIDGE, WorldKind.ROCK, WorldKind.BOAT, WorldKind.MOUNTAIN,
    )

    suspend fun drawing(
        strokes: List<InkStroke>,
        cancel: CancelCheck = CancelCheck.NEVER,
        setting: Setting = Setting.LAND,
        body: Boolean = true,
    ): PreparedKitScene? {
        var built: PreparedKitScene? = null
        return deliverOrRecycle({ built?.recycleUnusedBitmaps() }) {
            withContext(Dispatchers.Default) {
                runWorldBuildSafely("drawing", { Log.w("InkweaverWorld", it) }) {
                    val t0 = SystemClock.elapsedRealtime()
                    val formStrokes = StrokeToFormAdapter.toFormStrokes(strokes)
                    if (formStrokes.isEmpty()) return@runWorldBuildSafely null
                    val seed = StrokeToFormAdapter.computeDrawingSeed(strokes)
                    cancel.check()
                    val drawing = FormEngine.inflate(formStrokes, PaintLimits.FORM, cancel) ?: return@runWorldBuildSafely null
                    cancel.check()
                    prepareFromWorld(
                        PaintedWorld.of(if (body) drawing else InflatedDrawing(null, null, drawing.transform, drawing.strokes), seed, PaintLimits(), cancel, setting = setting),
                        skin = null,
                        source = strokes,
                        seed = seed,
                        cancel = cancel,
                        startMs = t0,
                    ).also { built = it }
                }
            }
        }
    }

    suspend fun design(
        design: FormDesign,
        seed: Long = 101L,
        cancel: CancelCheck = CancelCheck.NEVER,
    ): PreparedKitScene? {
        var built: PreparedKitScene? = null
        return deliverOrRecycle({ built?.recycleUnusedBitmaps() }) {
            withContext(Dispatchers.Default) {
                runWorldBuildSafely("design", { Log.w("InkweaverWorld", it) }) {
                    val t0 = SystemClock.elapsedRealtime()
                    val builtWorld = FormEngine.build(design, seed, PaintLimits.FORM, cancel)
                    cancel.check()
                    val painted = PaintedWorld.ofOnTwoCores(builtWorld, design.skin, seed, PaintLimits(), cancel)
                    prepareFromWorld(painted, design.skin, source = design, seed = seed, cancel = cancel, startMs = t0)
                        .also { built = it }
                }
            }
        }
    }

    private suspend fun prepareFromWorld(
        world: PaintedWorld,
        skin: Skin?,
        source: Any,
        seed: Long,
        cancel: CancelCheck,
        startMs: Long,
    ): PreparedKitScene = coroutineScope {
        // The pictures and the land need only the painted world: they are made beside the meshes and the rig.
        val skyKey = SkyKey.of(
            world.palette, world.light, world.sunDir, SkyPanorama.of(world.mood, world.light, world.setting),
            if (world.land.summit) CloudSea.of(world.mood) else null,
        )
        val skyWork = async {
            if (environment.skyKey == skyKey) null else {
                cancel.check()
                if (world.palette.water != null) WaterPictures.surround(world.palette)
                else environment.buildSky(skyKey, environment.xuanPixels, environment.xuanW, environment.xuanH, world.sunDir)
            }
        }
        val gKey = GroundTextureKey.of(world.ground, world.mood, world.setting, seed, world.patches != null, world.sunDir)
        val groundWork = async {
            if (environment.groundKey == gKey) null else {
                cancel.check()
                if (world.palette.water != null) WaterPictures.seabed(world.palette) else WorldTextures.buildGroundBitmaps(world.ground, world.palette, world.patches, light = world.sunDir, sky = skyKey.panorama)
            }
        }
        val landWork = async { if (world.land.flat) null else LandData.of(world.land, world.sunDir) }
        val plan = MeadowMount.assignDrawOrders(
            batches = world.batches,
            isTransparent = { it.transparent },
            fields = world.fields,
            movers = world.movers,
            hasShadows = world.shadows != null,
        )
        val preparedBatches = ArrayList<PreparedBatchModels>(world.batches.size)
        val rigSource = source as? FormDesign
        val rigCandidate = if (rigSource != null && (
                rigSource.effectiveLife().moves ||
                    rigSource.effectiveLife().motion != null ||
                    rigSource.parts.any { it is dev.inkweaver.app.form.Limb && it.move != null } ||
                    rigSource.details.any { it is dev.inkweaver.app.form.Fan && it.move != null } ||
                    rigSource.nature.moves ||
                    rigSource.kind == dev.inkweaver.app.form.DesignKind.CREATURE
                )
        ) {
            val sculpMinY = world.batches
                .filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
                .minOfOrNull { b ->
                    var m = Float.MAX_VALUE; var i = 1
                    while (i < b.positions.size) { if (b.positions[i] < m) m = b.positions[i]; i += 3 }
                    m
                } ?: 0f
            val frontAngle = dev.inkweaver.app.form.BodyFront.angle(rigSource)
            PartRig.create(rigSource, groundY = sculpMinY, frontAngle = frontAngle)
        } else null
        val rigBindings = HashMap<Int, PartRig.SkinBinding>()
        var mainSkinBind: PartRig.SkinBinding? = null
        val pendingDetails = ArrayList<Pair<Int, PaintedBatch>>()
        val batchIndexByBatch = HashMap<PaintedBatch, Int>()
        fun bindSculptureBatch(b: PaintedBatch, order: Int) {
            val dynamic = rigCandidate != null && b.layer == PaintLayer.SCULPTURE && b.subject == 0 && b.positions.isNotEmpty()
            val idx = preparedBatches.size
            batchIndexByBatch[b] = idx
            preparedBatches += PaintedBatchRenderer.prepareModels(b, order).let {
                if (dynamic) PreparedBatchModels(it.batch, it.bounds, it.order, isDynamic = true) else it
            }
            if (dynamic) {
                if (b.texture == PaintTexture.GRAIN && !b.smoothSkin) {
                    pendingDetails += idx to b
                } else {
                    // Body SKIN mesh and SOLID contour shell must share exact per-vertex smooth skin weights so ink outlines stay glued.
                    val sb = rigCandidate!!.bindSmooth(b.positions, indices = b.indices)
                    sb.onSkin = b.contourBase
                    rigBindings[idx] = sb
                    if (b.texture == PaintTexture.SKIN) mainSkinBind = sb
                }
            }
        }
        for ((b, order) in plan.opaque) {
            cancel.check()
            bindSculptureBatch(b, order)
        }
        val preparedFields = MeadowMount.prepareFields(plan.fields) { cancel.check() }
        for ((b, order) in plan.transparent) {
            cancel.check()
            bindSculptureBatch(b, order)
        }
        for ((idx, b) in pendingDetails) {
            rigBindings[idx] = rigCandidate!!.bindDetailsByComponent(b.positions, b.indices, skinBind = mainSkinBind)
                .also { it.onSkin = b.contourBase }
        }
        // What a touch can move stays writable (IW-43).
        val acts = PreparedActs.of(world, rigSource, preparedBatches.map { it.batch })
        for (i in acts.moving) preparedBatches[i].let {
            if (!it.isDynamic) preparedBatches[i] = PreparedBatchModels(it.batch, it.bounds, it.order, isDynamic = true)
        }
        cancel.check()
        val others = world.others.mapIndexed { n, other ->
            cancel.check()
            prepareSubject(n + 1, other, preparedBatches, world, plan.shadowOrder)
        }
        val preparedPartRig = if (rigCandidate != null && rigBindings.isNotEmpty()) {
            val eyeRig = EyeRig.create(world.eyeBindings, batchIndexByBatch, rigBindings, rigCandidate.frame, seed)
            val mouthRig = MouthRig.create(world.mouthBindings, batchIndexByBatch, rigBindings, rigCandidate.frame)
            PreparedPartRig(rigCandidate, rigBindings, eyeRig, world.legShells[0], world.movingFans[0].orEmpty(), mouthRig)
        } else null
        val preparedMovers = plan.movers.map { (m, order) ->
            cancel.check()
            PreparedMoverModels(
                m.kind, m.items, PaintedBatchRenderer.prepareModels(m.batch, order),
                nearOutline = m.nearOutline?.let { PaintedBatchRenderer.prepareModels(it, EnvironmentOrder.LIGHT_SHAFTS - 1) },
                turns = if (world.palette.water != null && m.kind.schooling) MoverAnimator.schoolTurns(InstancePose.fromWorldItems(m.items)) else null,
            )
        }
        val moving = HashMap<WorldItem, MoverRef>()
        for (m in preparedMovers) {
            InstancePose.fromWorldItems(m.items).forEachIndexed { i, pose -> moving[m.items[i]] = MoverRef(pose, i, m.turns?.get(i) ?: 0f) }
        }
        val preparedShadows = if (world.shadows != null && plan.shadowOrder != null) {
            cancel.check()
            PaintedBatchRenderer.prepareModels(world.shadows, plan.shadowOrder)
        } else null
        val preparedSubjectShadow = if (world.subjectShadow != null && plan.shadowOrder != null) {
            cancel.check()
            PaintedBatchRenderer.prepareModels(world.subjectShadow, plan.shadowOrder)
        } else null
        val skinBmp = world.skinPicture?.let { pic ->
            cancel.check(); WorldTextures.bitmapFromPicture(pic)
        } ?: if (skin != null && skin.pattern != SkinPattern.NONE) {
            cancel.check(); WorldTextures.buildSkinBitmap(skin)
        } else null
        val sculpBody = if (world.ground == Ground.WATER) {
            world.batches.firstOrNull { it.layer == PaintLayer.SCULPTURE && it.subject == 0 && !it.transparent && it.texture != PaintTexture.SOLID }
                ?: world.batches.firstOrNull { it.layer == PaintLayer.SCULPTURE && it.subject == 0 && it.texture != PaintTexture.SOLID }
        } else null
        val sea = if (world.palette.water != null) {
            cancel.check()
            // One pearl batch, reused for the bubbles that rise where the seabed is touched (IW-16A).
            val pearlBatch = PaintedWorld.item(WorldKind.BUBBLES, 0, WorldKit.COARSEST, palette = world.palette).maxByOrNull { it.triangles }
            if (pearlBatch == null) Log.w("InkweaverWorld", "touch bubbles skipped: BUBBLES mesh missing")
            PreparedSea(SeaLight.prepare(world.palette, seed, world.land), floats = subjectFloats(world), pearl = pearlBatch?.let { PaintedBatchRenderer.prepareModels(it, order = 0) })
        } else null
        val worldTargets = TouchWorld.targetsOf(world, source as? FormDesign)
        val nearOutlines = world.nearOutlines.mapNotNull { (item, outline) ->
            val target = worldTargets.firstOrNull { NearOutline.matches(it, item) || item.drawnScenery && it.faces.isNotEmpty() }
                ?: return@mapNotNull null
            target to PaintedBatchRenderer.prepareModels(outline, EnvironmentOrder.LIGHT_SHAFTS - 1)
        }
        val scene = PreparedKitScene(
            ground = world.ground,
            groundKey = gKey,
            light = world.light,
            layout = world.layout,
            sunDir = world.sunDir,
            palette = world.palette,
            batches = preparedBatches,
            fields = preparedFields,
            movers = preparedMovers,
            shadows = preparedShadows,
            subjectShadow = preparedSubjectShadow,
            petals = world.petals?.let { PetalEmitter.prepare(it) },
            skinBitmap = skinBmp,
            skyBitmaps = skyWork.await(),
            groundBitmaps = groundWork.await(),
            reflColorData = sculpBody?.let { WorldSkyGround.buildFaintReflection(it, inkOnly = false) },
            reflInkData = sculpBody?.let { WorldSkyGround.buildFaintReflection(it, inkOnly = true) },
            nearGround = NearGroundPicture(NearGroundKey(source, seed, gKey), world::paintGround),
            sea = sea,
            design = source as? FormDesign,
            // A drawing made only of further subjects has no first one to touch.
            touchTargets = worldTargets
                .filterNot { others.isNotEmpty() && acts.subjectBatches.isEmpty() && it.faces.isEmpty() && (it.kind == TouchKind.SUBJECT || it.kind == TouchKind.CREATURE) } +
                others.map { it.target } + PreparedActs.targets(acts, world.setting),
            others = others,
            acts = acts,
            obstacles = world.worldItems.map { dev.inkweaver.app.touch.Obstacle(it.x, it.z, if (it.kind in SOLID_STRUCTURES) it.reach else it.core, it.kind, moving[it]) },
            subjectRadius = world.sculptureReach,
            seed = seed,
            partRig = preparedPartRig,
            soundPlan = SoundPlan.of(world, (source as? FormDesign)?.life),
            totalTris = world.triangles,
            carpet = world.carpet?.let { c -> c to world.carpetBatches.map { PaintedBatchRenderer.prepareModels(it, EnvironmentOrder.WORLD + 1) } },
            buildMs = SystemClock.elapsedRealtime() - startMs,
            land = landWork.await(),
            terrain = world.land,
            nearOutlines = nearOutlines,
        )
        // Register first inside scene, then upload, so recycleUnusedBitmaps() owns every cleanup path uniformly.
        try {
            scene.preupload(cancel)
        } catch (t: Throwable) {
            scene.recycleUnusedBitmaps()
            throw t
        }
        scene
    }
}

/** How many meshes go to the GPU at a time, off the main thread: each one mostly waits for its answer. */
private const val UPLOADS_AT_ONCE = 6

/** Runs all [jobs] on several threads and comes back, also with a failure, only when none is running any more. */
private suspend fun sideBySide(jobs: List<() -> Unit>) = coroutineScope {
    val next = java.util.concurrent.atomic.AtomicInteger()
    List(minOf(UPLOADS_AT_ONCE, jobs.size)) {
        async(Dispatchers.IO) {
            while (isActive) (jobs.getOrNull(next.getAndIncrement()) ?: break)()
        }
    }.awaitAll()
}

/** Makes the batches of one further subject writable and works out its rig, rules and collider. */
private fun prepareSubject(
    number: Int,
    other: PaintedSubject,
    batches: MutableList<PreparedBatchModels>,
    world: PaintedWorld,
    shadowOrder: Int?,
): PreparedSubject {
    val own = batches.indices.filter { batches[it].batch.subject == number }.toIntArray()
    for (i in own) batches[i].let { batches[i] = PreparedBatchModels(it.batch, it.bounds, it.order, isDynamic = true) }
    val meshes = own.map { batches[it].batch }
    val boxes = meshes.mapNotNull { ActBox.of(it.positions) }
    val box = ActBox(
        boxes.minOf { it.minX }, boxes.minOf { it.minY }, boxes.minOf { it.minZ },
        boxes.maxOf { it.maxX }, boxes.maxOf { it.maxY }, boxes.maxOf { it.maxZ },
    )
    val design = other.design
    val eyes = design.details.filterIsInstance<dev.inkweaver.app.form.Eye>()
    val frontAngle = dev.inkweaver.app.form.BodyFront.angle(design)
    val front = if (kotlin.math.cos(frontAngle) < -0.1f) -1f else 1f
    val rig = PartRig.create(design, groundY = box.minY, frontAngle = frontAngle)?.let { rig ->
        val bindings = HashMap<Int, PartRig.SkinBinding>()
        var subSkin: PartRig.SkinBinding? = null
        for (i in own) {
            val b = batches[i].batch
            if (b.texture != PaintTexture.GRAIN) {
                val sb = rig.bindSmooth(b.positions, indices = b.indices)
                sb.onSkin = b.contourBase
                bindings[i] = sb
                if (subSkin == null) subSkin = sb
            }
        }
        for (i in own) {
            val b = batches[i].batch
            if (b.texture == PaintTexture.GRAIN) {
                bindings[i] = rig.bindDetailsByComponent(b.positions, b.indices, skinBind = subSkin).also { it.onSkin = b.contourBase }
            }
        }
        PreparedPartRig(rig, bindings, shells = world.legShells[number], fans = world.movingFans[number].orEmpty())
    }
    val plan = SubjectActPlan.of(
        design, meshes.map { it.positions }, meshes.map { it.indices },
        BooleanArray(own.size) { meshes[it].texture == PaintTexture.SOLID },
    )
    val half = maxOf(box.size(0), box.size(2)) * 0.5f
    val radius = maxOf(TouchNumbers.MIN_RADIUS, box.radius * 0.85f)
    val target = TouchTarget(
        if (design.kind == dev.inkweaver.app.form.DesignKind.CREATURE && eyes.isNotEmpty()) TouchKind.CREATURE else TouchKind.SUBJECT,
        x = other.x + box.cx, y = box.cy, z = other.z + box.cz, radius = radius, height = radius * 2f,
        shape = TouchShape.SPHERE, frontX = front, frontAngle = frontAngle,
    )
    val shadow = world.subjectShadows.firstOrNull { it.subject == number }
    return PreparedSubject(
        design, other.x, other.z, box.cx, box.cz, maxOf(0.2f, half), own,
        if (shadow != null && shadowOrder != null) PaintedBatchRenderer.prepareModels(shadow, shadowOrder) else null,
        rig, PreparedActs(plan, own, emptyList(), emptyMap()), target,
    )
}

/** Whether the lowest point of the sculpture is clearly above the ground. */
internal fun subjectFloats(world: PaintedWorld): Boolean {
    val low = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }.minOfOrNull { b -> (1 until b.positions.size step 3).minOf { b.positions[it] } }
    return low != null && low > 0.3f
}
