package dev.inkweaver.app.paint

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.content.InkStroke
import dev.inkweaver.app.content.StrokeToFormAdapter
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private const val TAG = "InkweaverWorld"

/**
 * Pure-Kotlin continuous weight schedule for the ground disc and 5 soft irregular bloom rings.
 *
 * Guarantees:
 * - At `p <= 0.06`: pure ink ground (`ink = 1, color = 0, rings = 0`).
 * - From `0.06` to `0.80`: 5 soft rings soak outward over the ink ground.
 * - From `0.66` to `0.90`: full coloured ground (`order = 8`, strictly above ink & rings) smoothly
 *   fades IN `0 -> 1` so both sides of every handoff match identically.
 * - From `0.90` to `0.98`: ink ground and rings (already 100% occluded by full colour) fade smoothly
 *   down to `0` so no weight has a step jump anywhere on `[0, 1]`.
 */
data class GroundBloomWeights(
    val inkWeight: Float,
    val colorWeight: Float,
    val ringWeights: FloatArray,
) {
    companion object {
        val RING_WINDOWS: List<Pair<Float, Float>> = listOf(
            0.06f to 0.28f,
            0.18f to 0.42f,
            0.30f to 0.54f,
            0.42f to 0.66f,
            0.54f to 0.78f,
        )

        fun compute(progress: Float): GroundBloomWeights {
            val p = progress.coerceIn(0f, 1f)
            val colorW = smoothstep(0.66f, 0.90f, p)
            val underFade = 1f - smoothstep(0.90f, 0.98f, p)
            val rings = FloatArray(RING_WINDOWS.size) { i ->
                val (a, b) = RING_WINDOWS[i]
                smoothstep(a, b, p) * underFade
            }
            return GroundBloomWeights(
                inkWeight = underFade,
                colorWeight = colorW,
                ringWeights = rings,
            )
        }

        private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
            val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }
    }
}

/** Background-prepared world + sculpture assets ready for 1-mesh-per-task upload. */
class PreparedKitScene(
    val mood: Mood,
    val ground: Ground,
    val light: SkyLight,
    val palette: MoodPalette,
    val batches: List<PreparedBatchModels>,
    val movers: List<PreparedMoverModels>,
    val skinBitmap: Bitmap?,
    val skyBitmaps: WorldTextures.SkyBitmaps?,
    val groundBitmaps: WorldTextures.GroundBitmaps?,
    val reflColorData: PreparedMeshData?,
    val reflInkData: PreparedMeshData?,
    val totalTris: Int,
    val buildMs: Long,
) {
    fun recycleUnusedBitmaps() {
        skinBitmap?.takeIf { !it.isRecycled }?.recycle()
        skyBitmaps?.color?.takeIf { !it.isRecycled }?.recycle()
        skyBitmaps?.ink?.takeIf { !it.isRecycled }?.recycle()
        groundBitmaps?.color?.takeIf { !it.isRecycled }?.recycle()
        groundBitmaps?.ink?.takeIf { !it.isRecycled }?.recycle()
    }
}

/**
 * Owns the PICO Spatial scene backed directly by `PaintedWorld` from the painted world kit.
 *
 * - Keeps shared static textures (`GRAIN`, `NEEDLES`, `WILLOW`, `MIST`) and sky/ground geometry
 *   warm across Enter/Return cycles.
 * - Swaps the dynamic `PaintedWorld` batch group cleanly on every Enter, supporting cancellation
 *   during building or bloom with zero leaks.
 * - Uses 5 overlapping soft-feathered irregular ground bloom rings so colour soaks outward like
 *   ink on silk, and a faint depth-fading reflection on `Ground.WATER`.
 */
class WorldSceneController {
    val rootEntity = Entity().apply {
        setName("InkweaverWorldRoot")
        PaintedBatchRenderer.setTransform(this, scale = Vector3(0.0001f))
    }

    /** World content sits at `(0, 0, -7)` so the kit's origin sculpture is 7 m ahead of the viewer. */
    private val kitOriginOffset = Vector3(0f, 0f, -7f)
    private val drawOrderGroup = DrawOrderGroup.create()

    private val sharedMeshes = ArrayList<MeshResource>()
    private val sharedTextures = ArrayList<TextureResource>()
    private val sharedMaterials = ArrayList<UnlitMaterial>()

    private var repeatSampler: MaterialTextureSampler? = null
    private var repeatUClampVSampler: MaterialTextureSampler? = null
    private var clampSampler: MaterialTextureSampler? = null

    private var grainTex: TextureResource? = null
    private var needlesTex: TextureResource? = null
    private var willowTex: TextureResource? = null
    private var mistTex: TextureResource? = null
    private var rippleColorTex: TextureResource? = null
    private var rippleInkTex: TextureResource? = null

    private var xuanPixels: IntArray = IntArray(0)
    private var xuanW: Int = 0
    private var xuanH: Int = 0

    // Cached sky & ground textures keyed by (mood, light, ground)
    private var skyKey: Pair<Mood, SkyLight>? = null
    private var groundKey: Pair<Ground, Mood>? = null
    private var activeGround: Ground = Ground.WATER
    private var skyColorTex: TextureResource? = null
    private var skyInkTex: TextureResource? = null
    private var groundColorTex: TextureResource? = null
    private var groundInkTex: TextureResource? = null

    private var skyInkEnt: Entity? = null
    private var skyColorEnt: Entity? = null
    private var skyInkMat: UnlitMaterial? = null
    private var skyColorMat: UnlitMaterial? = null

    private var groundInkEnt: Entity? = null
    private var groundColorEnt: Entity? = null
    private var groundInkMat: UnlitMaterial? = null
    private var groundColorMat: UnlitMaterial? = null

    private var rippleInkEnt: Entity? = null
    private var rippleColorEnt: Entity? = null
    private var rippleInkMat: UnlitMaterial? = null
    private var rippleColorMat: UnlitMaterial? = null

    private data class SoftRing(val entity: Entity, val mat: UnlitMaterial, val startT: Float, val endT: Float, val triangles: Int)
    private val groundRings = ArrayList<SoftRing>()
    private var skyTris: Int = 0
    private var groundDiscTris: Int = 0
    private var rippleTris: Int = 0

    // Dynamic world batch group (replaced on every Enter / Return)
    private var activeGroup: BatchGroup? = null
    private var activeSkinTex: TextureResource? = null
    private var reflInkEnt: Entity? = null
    private var reflColorEnt: Entity? = null
    private var reflInkMat: UnlitMaterial? = null
    private var reflColorMat: UnlitMaterial? = null
    private var activeReflTris: Int = 0
    private var sculptureSwellRoot: Entity? = null

    var isSharedReady: Boolean = false
        private set
    var activeSteadyTris: Int = 0
        private set
    var activeDrawCalls: Int = 0
        private set
    var waterRingOverlayTris: Int = 0
        private set
    var activePeakBloomTris: Int = 0
        private set
    var activePeakDrawCalls: Int = 0
        private set

    private var lastBloomProgress = -1f
    private var lastWorldOpacity = -1f
    private var worldVisible = false

    /** Container for background-prepared shared assets + pre-warmed default sky/ground/ripple. */
    class SharedAssets(
        val bitmaps: WorldTextures.SharedBitmaps,
        val meshes: List<PreparedMeshData>,
        val rippleDiscMesh: PreparedMeshData,
        val defaultSky: WorldTextures.SkyBitmaps,
        val defaultGround: WorldTextures.GroundBitmaps,
        val ripples: WorldTextures.RippleBitmaps,
    )

    /** Prepares shared textures, default DAWN/SUN sky, DAWN/WATER ground, and ripples off main thread. */
    suspend fun prepareSharedAssets(context: Context): SharedAssets =
        withContext(Dispatchers.Default) {
            val shared = WorldTextures.prepareSharedBitmaps(context)
            val skyDome = WorldSkyGround.buildSkyDome()
            val groundDisc = WorldSkyGround.buildGroundDisc()
            val rings = listOf(
                WorldSkyGround.buildSoftGroundRing(innerR = 0f, outerR = 6.5f, featherIn = 0f, featherOut = 3.2f, irregularAmp = 0.8f),
                WorldSkyGround.buildSoftGroundRing(innerR = 3.5f, outerR = 13.5f, featherIn = 2.8f, featherOut = 4.2f, irregularAmp = 1.6f),
                WorldSkyGround.buildSoftGroundRing(innerR = 9.5f, outerR = 26.0f, featherIn = 3.8f, featherOut = 6.0f, irregularAmp = 2.8f),
                WorldSkyGround.buildSoftGroundRing(innerR = 20.0f, outerR = 52.0f, featherIn = 5.5f, featherOut = 10.0f, irregularAmp = 5.0f),
                WorldSkyGround.buildSoftGroundRing(innerR = 42.0f, outerR = WorldSkyGround.GROUND_RADIUS, featherIn = 12.0f, featherOut = 18.0f, irregularAmp = 6.0f),
            )
            val rippleDisc = WorldSkyGround.buildNearRippleDisc()
            val defaultPalette = MoodPalette.of(Mood.DAWN)
            val defaultSky = WorldTextures.buildSkyBitmaps(
                Mood.DAWN, SkyLight.SUN, defaultPalette,
                shared.xuanPixels, shared.xuanW, shared.xuanH,
            )
            val defaultGround = WorldTextures.buildGroundBitmaps(Ground.WATER, defaultPalette)
            val ripples = WorldTextures.buildNearRippleBitmaps()
            SharedAssets(
                bitmaps = shared,
                meshes = listOf(skyDome, groundDisc) + rings,
                rippleDiscMesh = rippleDisc,
                defaultSky = defaultSky,
                defaultGround = defaultGround,
                ripples = ripples,
            )
        }

    /** Builds the 1-upload-per-task queue for shared textures, sky dome, ripples, and soft ground rings. */
    fun buildSharedUploadQueue(assets: SharedAssets): ArrayDeque<UploadTask> {
        val shared = assets.bitmaps
        val meshes = assets.meshes
        val queue = ArrayDeque<UploadTask>(32)
        xuanPixels = shared.xuanPixels
        xuanW = shared.xuanW
        xuanH = shared.xuanH

        repeatSampler = WorldTextures.makeRepeatSampler()
        repeatUClampVSampler = WorldTextures.makeRepeatUClampVSampler()
        clampSampler = WorldTextures.makeClampSampler()

        queue += UploadTask("tex_grain") { grainTex = trackTex(WorldTextures.uploadBitmap(shared.grain, "iw11c_grain", global = true)) }
        queue += UploadTask("tex_needles") { needlesTex = trackTex(WorldTextures.uploadBitmap(shared.needles, "iw11c_needles", global = true, premultiplied = false)) }
        queue += UploadTask("tex_willow") { willowTex = trackTex(WorldTextures.uploadBitmap(shared.willow, "iw11c_willow", global = true, premultiplied = false)) }
        queue += UploadTask("tex_mist") { mistTex = trackTex(WorldTextures.uploadBitmap(shared.mist, "iw11c_mist", global = true, premultiplied = false)) }
        queue += UploadTask("tex_ripple_c") { rippleColorTex = trackTex(WorldTextures.uploadBitmap(assets.ripples.color, "iw11c_ripple_c", global = true, premultiplied = false)) }
        queue += UploadTask("tex_ripple_m") { rippleInkTex = trackTex(WorldTextures.uploadBitmap(assets.ripples.ink, "iw11c_ripple_m", global = true, premultiplied = false)) }

        queue += UploadTask("mesh_sky") {
            skyTris = meshes[0].model.triangleIndices.size / 3
            val mesh = trackMesh(PaintedBatchRenderer.uploadMesh(meshes[0], "iw11c_sky"))
            val im = trackMat(PaintedBatchRenderer.makeMaterial(null, repeatUClampVSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f))
            val cm = trackMat(PaintedBatchRenderer.makeMaterial(null, repeatUClampVSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f))
            skyInkMat = im; skyColorMat = cm
            skyInkEnt = addSharedEnt("SkyInk", mesh, im, order = 0)
            skyColorEnt = addSharedEnt("SkyCol", mesh, cm, order = 1)
        }
        queue += UploadTask("tex_sky_default_c") {
            skyColorTex?.close()
            skyColorTex = WorldTextures.uploadBitmap(assets.defaultSky.color, "iw11c_sky_c")
            skyColorMat?.setBaseColorTextureParameter(com.pico.spatial.core.ecs.resource.MaterialTextureParameter(skyColorTex!!, repeatUClampVSampler!!))
        }
        queue += UploadTask("tex_sky_default_m") {
            skyInkTex?.close()
            skyInkTex = WorldTextures.uploadBitmap(assets.defaultSky.ink, "iw11c_sky_m")
            skyInkMat?.setBaseColorTextureParameter(com.pico.spatial.core.ecs.resource.MaterialTextureParameter(skyInkTex!!, repeatUClampVSampler!!))
            skyKey = Mood.DAWN to SkyLight.SUN
        }
        queue += UploadTask("mesh_ground") {
            groundDiscTris = meshes[1].model.triangleIndices.size / 3
            val mesh = trackMesh(PaintedBatchRenderer.uploadMesh(meshes[1], "iw11c_ground"))
            val im = trackMat(PaintedBatchRenderer.makeMaterial(null, clampSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f))
            val cm = trackMat(PaintedBatchRenderer.makeMaterial(null, clampSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f))
            groundInkMat = im; groundColorMat = cm
            groundInkEnt = addSharedEnt("GroundInk", mesh, im, order = 2)
            // Keep full coloured ground strictly above ink (2) and all 5 soft rings (3..7).
            groundColorEnt = addSharedEnt("GroundCol", mesh, cm, order = 8)
        }
        queue += UploadTask("mesh_ripples") {
            rippleTris = assets.rippleDiscMesh.model.triangleIndices.size / 3
            val mesh = trackMesh(PaintedBatchRenderer.uploadMesh(assets.rippleDiscMesh, "iw11c_ripples"))
            val im = trackMat(PaintedBatchRenderer.makeMaterial(rippleInkTex, clampSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f))
            val cm = trackMat(PaintedBatchRenderer.makeMaterial(rippleColorTex, clampSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f))
            rippleInkMat = im; rippleColorMat = cm
            rippleInkEnt = addSharedEnt("RippleInk", mesh, im, order = 11).also { PaintedBatchRenderer.setTransform(it, pos = kitOriginOffset) }
            rippleColorEnt = addSharedEnt("RippleCol", mesh, cm, order = 12).also { PaintedBatchRenderer.setTransform(it, pos = kitOriginOffset) }
        }
        val ringWindows = GroundBloomWeights.RING_WINDOWS
        var ringTris = assets.rippleDiscMesh.model.triangleIndices.size / 3
        for (i in 0 until 5) {
            val data = meshes[2 + i]
            val rTris = data.model.triangleIndices.size / 3
            ringTris += rTris
            queue += UploadTask("mesh_gring_$i") {
                val rMesh = trackMesh(PaintedBatchRenderer.uploadMesh(data, "iw11c_gring_$i"))
                val rMat = trackMat(PaintedBatchRenderer.makeMaterial(null, clampSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f))
                val rEnt = addSharedEnt("GroundRing_$i", rMesh, rMat, order = 3 + i)
                PaintedBatchRenderer.setTransform(rEnt, pos = kitOriginOffset)
                groundRings += SoftRing(rEnt, rMat, ringWindows[i].first, ringWindows[i].second, rTris)
            }
        }
        queue += UploadTask("tex_gnd_default_c") {
            groundColorTex?.close()
            groundColorTex = WorldTextures.uploadBitmap(assets.defaultGround.color, "iw11c_gnd_c", premultiplied = false)
            groundColorMat?.setBaseColorTextureParameter(com.pico.spatial.core.ecs.resource.MaterialTextureParameter(groundColorTex!!, clampSampler!!))
            for (ring in groundRings) {
                ring.mat.setBaseColorTextureParameter(com.pico.spatial.core.ecs.resource.MaterialTextureParameter(groundColorTex!!, clampSampler!!))
            }
        }
        queue += UploadTask("tex_gnd_default_m") {
            groundInkTex?.close()
            groundInkTex = WorldTextures.uploadBitmap(assets.defaultGround.ink, "iw11c_gnd_m", premultiplied = false)
            groundInkMat?.setBaseColorTextureParameter(com.pico.spatial.core.ecs.resource.MaterialTextureParameter(groundInkTex!!, clampSampler!!))
            groundKey = Ground.WATER to Mood.DAWN
        }
        queue += UploadTask("shared_done") {
            waterRingOverlayTris = ringTris
            isSharedReady = true
            Log.i(TAG, "shared_ready ring_overlay_tris=$waterRingOverlayTris prewarmed=DAWN/SUN/WATER")
        }
        return queue
    }

    /** Builds a user drawing via `FormEngine.inflate` + `PaintedWorld.of(drawing, seed)`. */
    suspend fun prepareDrawingScene(
        strokes: List<InkStroke>,
        cancel: CancelCheck = CancelCheck.NEVER,
    ): PreparedKitScene? = withContext(Dispatchers.Default) {
        val t0 = SystemClock.elapsedRealtime()
        val formStrokes = StrokeToFormAdapter.toFormStrokes(strokes)
        if (formStrokes.isEmpty()) return@withContext null
        val seed = StrokeToFormAdapter.computeDrawingSeed(strokes)
        cancel.check()
        val drawing = FormEngine.inflate(formStrokes, PaintLimits.FORM, cancel) ?: return@withContext null
        cancel.check()
        val world = PaintedWorld.of(drawing, seed, PaintLimits(), cancel)
        prepareFromWorld(world, skin = null, cancel = cancel, startMs = t0)
    }

    /** Builds a [FormDesign] via `FormEngine.build(..., PaintLimits.FORM)` + `PaintedWorld.of(...)`. */
    suspend fun prepareDesignScene(
        design: FormDesign,
        seed: Long = 101L,
        cancel: CancelCheck = CancelCheck.NEVER,
    ): PreparedKitScene = withContext(Dispatchers.Default) {
        val t0 = SystemClock.elapsedRealtime()
        val built = FormEngine.build(design, seed, PaintLimits.FORM, cancel)
        cancel.check()
        val world = PaintedWorld.of(built, design.skin, seed, PaintLimits(), cancel)
        prepareFromWorld(world, skin = design.skin, cancel = cancel, startMs = t0)
    }

    private fun prepareFromWorld(
        world: PaintedWorld,
        skin: Skin?,
        cancel: CancelCheck,
        startMs: Long,
    ): PreparedKitScene {
        val opaqueBatches = world.batches.filter { !it.transparent }
        val transBatches = world.batches.filter { it.transparent }
        val preparedBatches = ArrayList<PreparedBatchModels>(world.batches.size)
        // Step draw order by 2 so every colour entity sits strictly at (inkOrder + 1).
        var order = 14
        for (b in opaqueBatches) {
            cancel.check()
            preparedBatches += PaintedBatchRenderer.prepareModels(b, order)
            order += 2
        }
        order = 44
        for (b in transBatches) {
            cancel.check()
            preparedBatches += PaintedBatchRenderer.prepareModels(b, order)
            order += 2
        }
        val preparedMovers = ArrayList<PreparedMoverModels>(world.movers.size)
        var mOrder = 76
        for (m in world.movers) {
            cancel.check()
            preparedMovers += PreparedMoverModels(m.kind, m.items, PaintedBatchRenderer.prepareModels(m.batch, mOrder))
            mOrder += 2
        }

        // Dynamic SKIN bitmap carrying 1.12 lit gain for patterned designs.
        val skinBmp = if (skin != null && skin.pattern != SkinPattern.NONE && skin.pattern != SkinPattern.NONE) {
            cancel.check()
            WorldTextures.buildSkinBitmap(skin)
        } else null

        // Rebuild sky/ground bitmaps only when mood/light/ground changed.
        val wantSkyKey = world.mood to world.light
        val skyBmp = if (skyKey != wantSkyKey) {
            cancel.check()
            WorldTextures.buildSkyBitmaps(world.mood, world.light, world.palette, xuanPixels, xuanW, xuanH)
        } else null

        val wantGroundKey = world.ground to world.mood
        val groundBmp = if (groundKey != wantGroundKey) {
            cancel.check()
            WorldTextures.buildGroundBitmaps(world.ground, world.palette)
        } else null

        // Faint depth-fading water reflection (only on Ground.WATER).
        val sculpBody = if (world.ground == Ground.WATER) {
            world.batches.firstOrNull { it.layer == PaintLayer.SCULPTURE && !it.transparent && it.texture != PaintTexture.SOLID }
        } else null
        val reflCol = sculpBody?.let { WorldSkyGround.buildFaintReflection(it, inkOnly = false) }
        val reflInk = sculpBody?.let { WorldSkyGround.buildFaintReflection(it, inkOnly = true) }

        val dt = SystemClock.elapsedRealtime() - startMs
        return PreparedKitScene(
            mood = world.mood,
            ground = world.ground,
            light = world.light,
            palette = world.palette,
            batches = preparedBatches,
            movers = preparedMovers,
            skinBitmap = skinBmp,
            skyBitmaps = skyBmp,
            groundBitmaps = groundBmp,
            reflColorData = reflCol,
            reflInkData = reflInk,
            totalTris = world.triangles,
            buildMs = dt,
        )
    }

    /** Replaces active dynamic world batches and enqueues 1-upload-per-task queue. */
    fun beginMountScene(prepared: PreparedKitScene): ArrayDeque<UploadTask> {
        releaseDynamicWorld()
        val group = BatchGroup("KitWorld")
        PaintedBatchRenderer.setTransform(group.rootEntity, pos = kitOriginOffset)
        rootEntity.addChild(group.rootEntity)
        activeGroup = group

        val swellRoot = Entity().apply {
            setName("SculptureSwellRoot")
            PaintedBatchRenderer.setTransform(this, scale = Vector3(1f, 1f, 0.04f))
        }
        group.rootEntity.addChild(swellRoot)
        sculptureSwellRoot = swellRoot

        val queue = ArrayDeque<UploadTask>(prepared.batches.size * 3 + prepared.movers.size * 3 + 12)

        if (prepared.skyBitmaps != null) {
            queue += UploadTask("tex_sky_c") {
                skyColorTex?.close()
                skyColorTex = WorldTextures.uploadBitmap(prepared.skyBitmaps.color, "iw11c_sky_c")
                skyColorMat?.setBaseColorTextureParameter(com.pico.spatial.core.ecs.resource.MaterialTextureParameter(skyColorTex!!, repeatUClampVSampler!!))
            }
            queue += UploadTask("tex_sky_m") {
                skyInkTex?.close()
                skyInkTex = WorldTextures.uploadBitmap(prepared.skyBitmaps.ink, "iw11c_sky_m")
                skyInkMat?.setBaseColorTextureParameter(com.pico.spatial.core.ecs.resource.MaterialTextureParameter(skyInkTex!!, repeatUClampVSampler!!))
                skyKey = prepared.mood to prepared.light
            }
        }
        if (prepared.groundBitmaps != null) {
            queue += UploadTask("tex_gnd_c") {
                groundColorTex?.close()
                groundColorTex = WorldTextures.uploadBitmap(prepared.groundBitmaps.color, "iw11c_gnd_c", premultiplied = false)
                groundColorMat?.setBaseColorTextureParameter(com.pico.spatial.core.ecs.resource.MaterialTextureParameter(groundColorTex!!, clampSampler!!))
                for (ring in groundRings) {
                    ring.mat.setBaseColorTextureParameter(com.pico.spatial.core.ecs.resource.MaterialTextureParameter(groundColorTex!!, clampSampler!!))
                }
            }
            queue += UploadTask("tex_gnd_m") {
                groundInkTex?.close()
                groundInkTex = WorldTextures.uploadBitmap(prepared.groundBitmaps.ink, "iw11c_gnd_m", premultiplied = false)
                groundInkMat?.setBaseColorTextureParameter(com.pico.spatial.core.ecs.resource.MaterialTextureParameter(groundInkTex!!, clampSampler!!))
                groundKey = prepared.ground to prepared.mood
            }
        }
        activeGround = prepared.ground
        if (prepared.skinBitmap != null) {
            queue += UploadTask("tex_skin_c") {
                activeSkinTex = WorldTextures.uploadBitmap(prepared.skinBitmap, "iw11c_skin_c", global = true)
            }
        }

        val resolveTex: (PaintTexture, Boolean) -> TextureResource? = { pt, isInk ->
            when (pt) {
                PaintTexture.GRAIN -> grainTex
                PaintTexture.SKIN -> if (isInk) grainTex else (activeSkinTex ?: grainTex)
                PaintTexture.NEEDLES -> needlesTex
                PaintTexture.WILLOW -> willowTex
                PaintTexture.MIST -> mistTex
                PaintTexture.SOLID -> null
            }
        }
        val resolveSampler: (PaintTexture) -> MaterialTextureSampler? = { pt ->
            when (pt) {
                PaintTexture.GRAIN, PaintTexture.SKIN -> repeatSampler
                PaintTexture.NEEDLES, PaintTexture.WILLOW, PaintTexture.MIST -> clampSampler
                PaintTexture.SOLID -> null
            }
        }

        for ((idx, pm) in prepared.batches.withIndex()) {
            val parent = if (pm.batch.layer == PaintLayer.SCULPTURE) swellRoot else group.rootEntity
            PaintedBatchRenderer.enqueueBatch(queue, group, drawOrderGroup, pm, "b_$idx", parent, resolveTex, resolveSampler)
        }
        for ((idx, mv) in prepared.movers.withIndex()) {
            PaintedBatchRenderer.enqueueMover(queue, group, drawOrderGroup, mv, "mv_$idx", resolveTex, resolveSampler)
        }
        if (prepared.reflColorData != null && prepared.reflInkData != null) {
            var riRes: MeshResource? = null
            var rcRes: MeshResource? = null
            queue += UploadTask("refl_ink") { riRes = PaintedBatchRenderer.uploadMesh(prepared.reflInkData, "iw11c_refl_i").also { group.meshes += it } }
            queue += UploadTask("refl_col") { rcRes = PaintedBatchRenderer.uploadMesh(prepared.reflColorData, "iw11c_refl_c").also { group.meshes += it } }
            queue += UploadTask("refl_mount") {
                val ri = riRes ?: return@UploadTask
                val rc = rcRes ?: return@UploadTask
                val im = PaintedBatchRenderer.makeMaterial(null, null, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f).also { group.materials += it }
                val cm = PaintedBatchRenderer.makeMaterial(null, null, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f).also { group.materials += it }
                reflInkMat = im; reflColorMat = cm
                reflInkEnt = ModelEntity(ri, im).apply {
                    setName("ReflInk")
                    components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
                    components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, 9)
                }.also { swellRoot.addChild(it); group.entities += it }
                reflColorEnt = ModelEntity(rc, cm).apply {
                    setName("ReflCol")
                    components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
                    components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, 10)
                }.also { swellRoot.addChild(it); group.entities += it }
                activeReflTris = prepared.reflColorData.model.triangleIndices.size / 3
            }
        }
        queue += UploadTask("world_finalize") {
            activePeakBloomTris = 0
            activePeakDrawCalls = 0
            lastBloomProgress = -1f
            lastWorldOpacity = -1f
            applyState(bloomProgress = 0f, worldOpacity = 0f, swellScaleZ = 0.04f)
            val (tris, draws) = computeDrawnStats()
            activeSteadyTris = tris
            activeDrawCalls = draws
        }
        return queue
    }

    /** Releases all GPU resources for the active dynamic world & sculpture. */
    fun releaseDynamicWorld() {
        activeGroup?.let {
            rootEntity.removeChild(it.rootEntity)
            it.release()
        }
        activeGroup = null
        activeSkinTex?.close(); activeSkinTex = null
        sculptureSwellRoot = null
        reflInkEnt = null; reflColorEnt = null
        reflInkMat = null; reflColorMat = null
        activeReflTris = 0
        activeSteadyTris = 0
        activeDrawCalls = 0
        lastBloomProgress = -1f
        lastWorldOpacity = -1f
    }

    /** Applies bloom progress (`0f..1f`), global room-to-world fade (`0f..1f`), and sculpture swell. */
    fun applyState(bloomProgress: Float, worldOpacity: Float, swellScaleZ: Float) {
        if (!isSharedReady) return
        val w = worldOpacity.coerceIn(0f, 1f)
        val p = bloomProgress.coerceIn(0f, 1f)

        val shouldShow = w > 0.005f
        if (shouldShow != worldVisible) {
            worldVisible = shouldShow
            PaintedBatchRenderer.setTransform(rootEntity, scale = if (shouldShow) Vector3.ONE else Vector3(0.0001f))
        }
        if (!shouldShow) {
            lastWorldOpacity = w
            lastBloomProgress = p
            return
        }

        sculptureSwellRoot?.let {
            PaintedBatchRenderer.setTransform(it, scale = Vector3(1f, 1f, swellScaleZ.coerceIn(0.04f, 1f)))
        }

        if (kotlin.math.abs(p - lastBloomProgress) < 0.002f && kotlin.math.abs(w - lastWorldOpacity) < 0.002f) return
        lastBloomProgress = p
        lastWorldOpacity = w

        // Sky (0.76 -> 1.00)
        val skyK = smoothstep(0.76f, 1.00f, p)
        setEntOpacity(skyInkEnt, skyInkMat, if (skyK < 0.995f) w else 0f)
        setEntOpacity(skyColorEnt, skyColorMat, if (skyK > 0.005f) skyK * w else 0f)

        // Ground with continuous ring-to-full-colour crossfade (zero single-frame jumps).
        val gw = GroundBloomWeights.compute(p)
        setEntOpacity(groundInkEnt, groundInkMat, gw.inkWeight * w)
        setEntOpacity(groundColorEnt, groundColorMat, gw.colorWeight * w)
        groundRings.forEachIndexed { idx, ring ->
            val rk = gw.ringWeights.getOrElse(idx) { 0f }
            setEntOpacity(ring.entity, ring.mat, rk * w)
        }

        // Near-sculpture faint water ripples (only on Ground.WATER)
        if (activeGround == Ground.WATER) {
            val ripK = smoothstep(0.06f, 0.36f, p)
            setEntOpacity(rippleInkEnt, rippleInkMat, if (ripK < 0.995f) w else 0f)
            setEntOpacity(rippleColorEnt, rippleColorMat, if (ripK > 0.005f) ripK * w else 0f)
        } else {
            setEntOpacity(rippleInkEnt, rippleInkMat, 0f)
            setEntOpacity(rippleColorEnt, rippleColorMat, 0f)
        }

        // Reflection blooms with the sculpture (0.02 -> 0.28)
        val reflK = smoothstep(0.02f, 0.28f, p)
        setEntOpacity(reflInkEnt, reflInkMat, if (reflK < 0.995f) w else 0f)
        setEntOpacity(reflColorEnt, reflColorMat, if (reflK > 0.005f) reflK * w else 0f)

        // Kit batches staggered outward by PaintLayer
        activeGroup?.batches?.forEach { b ->
            val k = when (b.layer) {
                PaintLayer.SCULPTURE -> smoothstep(0.00f, 0.22f, p)
                PaintLayer.NEAR -> smoothstep(0.32f, 0.56f, p)
                PaintLayer.MIDDLE -> smoothstep(0.46f, 0.70f, p)
                PaintLayer.RIDGES -> smoothstep(0.58f, 0.86f, p)
            }
            PaintedBatchRenderer.applyBloom(b, k, w)
        }
        val moverK = smoothstep(0.36f, 0.68f, p)
        activeGroup?.moverInstances?.forEach { inst ->
            PaintedBatchRenderer.applyMoverBloom(inst, moverK, w)
        }

        // Track REAL drawn triangles and draw calls across every visible entity.
        val (drawnTris, drawnCalls) = computeDrawnStats()
        if (drawnTris > activePeakBloomTris) activePeakBloomTris = drawnTris
        if (drawnCalls > activePeakDrawCalls) activePeakDrawCalls = drawnCalls
        if (p >= 0.995f && w >= 0.995f) {
            activeSteadyTris = drawnTris
            activeDrawCalls = drawnCalls
        }
    }

    /** Returns the TRUE sum of drawn triangles and draw calls across all currently visible entities. */
    fun computeDrawnStats(): Pair<Int, Int> {
        if (!worldVisible) return 0 to 0
        var tris = 0
        var calls = 0
        fun addIfVisible(ent: Entity?, t: Int) {
            if (ent?.components?.get(ModelComponent::class.java)?.isVisible == true) {
                tris += t
                calls += 1
            }
        }
        addIfVisible(skyInkEnt, skyTris)
        addIfVisible(skyColorEnt, skyTris)
        addIfVisible(groundInkEnt, groundDiscTris)
        addIfVisible(groundColorEnt, groundDiscTris)
        for (r in groundRings) addIfVisible(r.entity, r.triangles)
        addIfVisible(rippleInkEnt, rippleTris)
        addIfVisible(rippleColorEnt, rippleTris)
        addIfVisible(reflInkEnt, activeReflTris)
        addIfVisible(reflColorEnt, activeReflTris)
        activeGroup?.batches?.forEach { b ->
            addIfVisible(b.inkEntity, b.triangles)
            addIfVisible(b.colorEntity, b.triangles)
            addIfVisible(b.colorOpaqueEntity, b.triangles)
        }
        activeGroup?.moverInstances?.forEach { inst ->
            addIfVisible(inst.inkEntity, inst.triangles)
            addIfVisible(inst.colorEntity, inst.triangles)
        }
        return tris to calls
    }

    /** Slowly animates cranes (circling), butterflies (fluttering), and lanterns (drifting). */
    fun updateMovers(timeSec: Float) {
        val group = activeGroup ?: return
        val w = lastWorldOpacity.coerceIn(0f, 1f)
        if (w <= 0.01f) return
        for (inst in group.moverInstances) {
            val base = inst.item
            val phase = inst.index * 1.9f
            val (px, py, pz, yaw) = when (inst.kind) {
                WorldKind.CRANE -> {
                    val r = hypot(base.x, base.z).coerceAtLeast(8f)
                    val a0 = atan2(base.z, base.x)
                    val a = a0 + timeSec * 0.08f
                    val nx = cos(a) * r
                    val nz = sin(a) * r
                    val ny = base.y + sin(timeSec * 0.7f + phase) * 0.55f
                    val nyaw = (-a * 180f / PI.toFloat())
                    floatArrayOf(nx, ny, nz, nyaw)
                }
                WorldKind.BUTTERFLY -> {
                    val nx = base.x + sin(timeSec * 0.9f + phase) * 0.6f
                    val nz = base.z + cos(timeSec * 0.7f + phase) * 0.6f
                    val ny = base.y + sin(timeSec * 1.6f + phase) * 0.35f
                    val nyaw = (atan2(cos(timeSec * 0.9f + phase), -sin(timeSec * 0.7f + phase)) * 180f / PI.toFloat())
                    floatArrayOf(nx, ny, nz, nyaw)
                }
                WorldKind.LANTERN -> {
                    val ny = base.y + sin(timeSec * 0.55f + phase) * 0.25f
                    floatArrayOf(base.x, ny, base.z, base.yaw * 180f / PI.toFloat())
                }
                else -> floatArrayOf(base.x, base.y, base.z, base.yaw * 180f / PI.toFloat())
            }
            val sc = Vector3(base.scale, base.scale, base.scale)
            val rot = EulerAngles(0f, yaw, 0f)
            val pos = Vector3(px, py, pz)
            PaintedBatchRenderer.setTransform(inst.inkEntity, pos, rot, sc)
            PaintedBatchRenderer.setTransform(inst.colorEntity, pos, rot, sc)
        }
    }

    /** Orbits the scene around the sculpture at `(0, 0, -7)` or turns `180°` away from it. */
    fun setOrbitView(orbitDeg: Float, lookAway: Boolean) {
        if (lookAway) {
            PaintedBatchRenderer.setTransform(rootEntity, pos = Vector3.ZERO, eulerDeg = EulerAngles(0f, 180f, 0f), scale = Vector3.ONE)
            return
        }
        if (orbitDeg == 0f) {
            PaintedBatchRenderer.setTransform(rootEntity, pos = Vector3.ZERO, eulerDeg = EulerAngles(0f, 0f, 0f), scale = Vector3.ONE)
            return
        }
        val rad = orbitDeg * (PI.toFloat() / 180f)
        val c = cos(rad)
        val s = sin(rad)
        val qz = kitOriginOffset.z
        val tx = -qz * s
        val tz = qz * (1f - c)
        PaintedBatchRenderer.setTransform(rootEntity, pos = Vector3(tx, 0f, tz), eulerDeg = EulerAngles(0f, orbitDeg, 0f), scale = Vector3.ONE)
    }

    fun release() {
        releaseDynamicWorld()
        skyColorTex?.close(); skyColorTex = null
        skyInkTex?.close(); skyInkTex = null
        groundColorTex?.close(); groundColorTex = null
        groundInkTex?.close(); groundInkTex = null
        sharedMaterials.forEach { it.close() }; sharedMaterials.clear()
        sharedMeshes.forEach { it.close() }; sharedMeshes.clear()
        sharedTextures.forEach { it.close() }; sharedTextures.clear()
        groundRings.clear()
        isSharedReady = false
        worldVisible = false
        rootEntity.destroy(true)
    }

    private fun addSharedEnt(name: String, mesh: MeshResource, mat: UnlitMaterial, order: Int): Entity =
        ModelEntity(mesh, mat).apply {
            setName(name)
            components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, order)
            components[ModelComponent::class.java]?.isVisible = false
        }.also { rootEntity.addChild(it) }

    private fun setEntOpacity(ent: Entity?, mat: UnlitMaterial?, opacity: Float) {
        if (ent == null || mat == null) return
        val o = opacity.coerceIn(0f, 1f)
        val vis = o > 0.005f
        ent.components[ModelComponent::class.java]?.isVisible = vis
        mat.setOpacity(o)
        ent.components[OpacityControllerComponent::class.java]?.opacity = o
    }

    private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun trackMesh(m: MeshResource): MeshResource = m.also { sharedMeshes += it }
    private fun trackTex(t: TextureResource): TextureResource = t.also { sharedTextures += it }
    private fun trackMat(m: UnlitMaterial): UnlitMaterial = m.also { sharedMaterials += it }
}
