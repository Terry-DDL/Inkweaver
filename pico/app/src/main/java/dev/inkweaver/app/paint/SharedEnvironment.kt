package dev.inkweaver.app.paint

import android.graphics.Rect
import android.graphics.Paint
import android.graphics.Canvas
import android.graphics.Bitmap
import android.content.Context
import android.content.res.Resources
import android.util.Log
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureParameter
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.content.smoothstep
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.SkyLight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val ENV_TAG = "InkweaverWorld"

/**
 * Pure-Kotlin continuous weight schedule for the ground disc and 5 soft irregular bloom rings.
 * Full coloured ground ([EnvironmentOrder.GROUND_COLOR]) fades smoothly IN over the ink ground and rings before
 * they fade down to `0`, guaranteeing zero single-frame jumps anywhere on `[0, 1]`.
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
            return GroundBloomWeights(inkWeight = underFade, colorWeight = colorW, ringWeights = rings)
        }
    }
}

/** Background-prepared shared textures, default DAWN/SUN sky, DAWN/WATER ground, and ripples. */
class SharedAssets(
    val bitmaps: WorldTextures.SharedBitmaps,
    val meshes: List<PreparedMeshData>,
    val rippleDiscMesh: PreparedMeshData,
    val defaultSky: WorldTextures.SkyBitmaps,
    val defaultGround: WorldTextures.GroundBitmaps,
    val ripples: WorldTextures.RippleBitmaps,
    val nearGroundMeshes: List<PreparedMeshData>,
)

/**
 * Owns shared static textures (`GRAIN`, `NEEDLES`, `WILLOW`, `MIST`, ripples), sky dome,
 * ground disc, near ground, and 5 soft bloom rings kept warm across Enter/Return cycles.
 */
internal class SharedEnvironment(
    private val rootEntity: Entity,
    private val drawOrderGroup: DrawOrderGroup,
    private val kitOriginOffset: Vector3,
) {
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
    private var wetRingTex: TextureResource? = null
    var heartGlowTex: TextureResource? = null; private set
    private var rippleColorTex: TextureResource? = null
    private var rippleInkTex: TextureResource? = null

    var xuanPixels: IntArray = IntArray(0); private set
    var xuanW: Int = 0; private set
    var xuanH: Int = 0; private set

    val nearGround = NearGround(rootEntity, drawOrderGroup, kitOriginOffset)

    private class SkyTexture(val resource: TextureResource, val upperHemisphere: Boolean = false)

    /** By palette, because one mood has another sky over the desert and under water. */
    private val sky = SurfacePictures<SkyKey, SkyTexture>(
        showInk = { bindSky(skyInkMat, it) },
        showColor = { bindSky(skyColorMat, it) },
        showCover = { bindSky(skyColorMat, it) },
        close = { it.resource.close() },
    )
    private val groundDisc = SurfacePictures<GroundTextureKey, TextureResource>(
        showInk = { bind(groundInkMat, it, clampSampler) },
        showColor = { bind(groundColorMat, it, clampSampler); bind(groundColorOpaqueMat, it, clampSampler); for (ring in groundRings) bind(ring.mat, it, clampSampler) },
        showCover = { bind(groundColorMat, it, clampSampler); bind(groundColorOpaqueMat, it, clampSampler) },
        close = { it.close() },
    )
    val skyKey: SkyKey? get() = sky.key
    val groundKey: GroundTextureKey? get() = groundDisc.key

    private var skyInkEnt: Entity? = null
    private var skyColorEnt: Entity? = null
    private var skyInkMat: UnlitMaterial? = null
    private var skyColorMat: UnlitMaterial? = null
    private var celest: Disc? = null
    private var nextCelest: Disc? = null
    private var celestKey: SkyKey? = null
    private var nextCelestKey: SkyKey? = null
    private var cloudHighEnt: Entity? = null
    private var cloudLowEnt: Entity? = null
    private var cloudHighMat: UnlitMaterial? = null
    private var cloudLowMat: UnlitMaterial? = null
    private var cloudHighTris = 0
    private var cloudLowTris = 0
    private var cloudBaseHigh = 0f
    private var cloudBaseLow = 0f
    private var cloudsAllowed = true

    private var groundInkEnt: Entity? = null
    private var groundColorEnt: Entity? = null
    private var groundColorOpaqueEnt: Entity? = null
    private var groundInkMat: UnlitMaterial? = null
    private var groundColorMat: UnlitMaterial? = null
    private var groundColorOpaqueMat: UnlitMaterial? = null

    private var rippleInkEnt: Entity? = null
    private var rippleColorEnt: Entity? = null
    private var rippleInkMat: UnlitMaterial? = null
    private var rippleColorMat: UnlitMaterial? = null
    private var wetRingEnt: Entity? = null
    private var wetRingMat: UnlitMaterial? = null

    private data class SoftRing(val entity: Entity, val mat: UnlitMaterial, var triangles: Int)
    private val groundRings = ArrayList<SoftRing>()

    /** The level meshes of the disc and the rings, to go back to after a world with hills. */
    private var levelDisc: MeshResource? = null
    private val levelRings = ArrayList<MeshResource>()
    private var levelDiscTris = 0
    private val levelRingTris = ArrayList<Int>()

    /** The hills of the mounted world, and of the one that comes next (IW-53). */
    private var land: LandMeshes? = null
    private var nextLand: LandMeshes? = null
    /** What the ground's meshes show: [land], or in the second half of a handover already [nextLand]. */
    private var shownLand: LandMeshes? = null
    private var hillHeight = 1f
    private var ripplesShown = false
    private var skyTris = 0
    private var groundDiscTris = 0
    private var rippleTris = 0

    var isReady: Boolean = false; private set
    var waterRingOverlayTris: Int = 0; private set

    @Volatile private var skyResources: Resources? = null

    fun buildSky(
        key: SkyKey, xuanPixels: IntArray, xuanW: Int, xuanH: Int, dir: FloatArray,
    ): WorldTextures.SkyBitmaps {
        val color = skyResources?.let { WorldTextures.decodeSky(it, key) }
        return try {
            val built = WorldTextures.buildSkyBitmaps(key.palette.mood, key.light, key.palette, xuanPixels, xuanW, xuanH, sunDir = dir, paintedColor = color)
            val resources = skyResources
            if (key.sea != null && resources != null) built.withSea(resources, key) else built
        } catch (t: Throwable) {
            color?.recycle()
            throw t
        }
    }

    /** The sky and, below the horizon, the sea of cloud, in one picture of the whole sphere. */
    private fun WorldTextures.SkyBitmaps.withSea(resources: Resources, key: SkyKey): WorldTextures.SkyBitmaps {
        val size = SeaSky.of(color.width, upperHemisphere)
        val wide = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        Canvas(wide).drawBitmap(color, null, Rect(0, 0, size.width, size.skyBottom), Paint(Paint.FILTER_BITMAP_FLAG))
        WorldTextures.drawSea(resources, key, wide)
        color.recycle()
        return WorldTextures.SkyBitmaps(wide, ink)
    }

    suspend fun prepare(context: Context): SharedAssets = withContext(Dispatchers.Default) {
        skyResources = context.resources
        val shared = WorldTextures.prepareSharedBitmaps(context)
        val skyDome = WorldSkyGround.buildSkyDome()
        val discMesh = WorldSkyGround.buildGroundDisc()
        val rings = WorldSkyGround.buildBloomRings()
        val cloudHigh = WorldSkyGround.buildCloudLayer(
            radius = 122f, minY = 26f, maxY = 56f, count = 20, seed = 313L,
            minWidth = 46f, maxWidth = 76f, minHeight = 14f, maxHeight = 22f,
        )
        val cloudLow = WorldSkyGround.buildCloudLayer(
            radius = 96f, minY = 14f, maxY = 34f, count = 24, seed = 419L,
            minWidth = 34f, maxWidth = 58f, minHeight = 10f, maxHeight = 16f,
        )
        val defaultPalette = MoodPalette.of(Mood.DAWN)
        SharedAssets(
            bitmaps = shared,
            meshes = listOf(skyDome, discMesh) + rings + listOf(cloudHigh, cloudLow),
            rippleDiscMesh = WorldSkyGround.buildNearRippleDisc(),
            defaultSky = buildSky(defaultSkyKey(), shared.xuanPixels, shared.xuanW, shared.xuanH, SkyPanorama.DAWN.direction()),
            defaultGround = WorldTextures.buildGroundBitmaps(
                Ground.WATER, defaultPalette, light = SkyPanorama.DAWN.direction(), sky = SkyPanorama.DAWN,
            ),
            ripples = WorldTextures.buildNearRippleBitmaps(),
            nearGroundMeshes = NearGround.prepareMeshes(),
        )
    }

    fun buildUploadQueue(assets: SharedAssets): ArrayDeque<UploadTask> {
        val shared = assets.bitmaps
        val meshes = assets.meshes
        val queue = ArrayDeque<UploadTask>(32)
        xuanPixels = shared.xuanPixels; xuanW = shared.xuanW; xuanH = shared.xuanH
        repeatSampler = WorldTextures.makeRepeatSampler()
        repeatUClampVSampler = WorldTextures.makeRepeatUClampVSampler()
        clampSampler = WorldTextures.makeClampSampler()

        queue += UploadTask("tex_grain") { grainTex = trackTex(WorldTextures.uploadBitmap(shared.grain, "inkweaver_grain")) }
        queue += UploadTask("tex_needles") { needlesTex = trackTex(WorldTextures.uploadBitmap(shared.needles, "inkweaver_needles", premultiplied = false)) }
        queue += UploadTask("tex_willow") { willowTex = trackTex(WorldTextures.uploadBitmap(shared.willow, "inkweaver_willow", premultiplied = false)) }
        queue += UploadTask("tex_mist") { mistTex = trackTex(WorldTextures.uploadBitmap(shared.mist, "inkweaver_mist", premultiplied = false)) }
        queue += UploadTask("tex_wet_ring") { wetRingTex = trackTex(WorldTextures.uploadBitmap(shared.wetRing, "inkweaver_wet_ring", premultiplied = false)) }
        queue += UploadTask("tex_heart_glow") { heartGlowTex = trackTex(WorldTextures.uploadBitmap(shared.heartGlow, "inkweaver_heart_glow", premultiplied = false)) }
        queue += UploadTask("tex_ripple_c") { rippleColorTex = trackTex(WorldTextures.uploadBitmap(assets.ripples.color, "inkweaver_ripple_c", premultiplied = false)) }
        queue += UploadTask("tex_ripple_m") { rippleInkTex = trackTex(WorldTextures.uploadBitmap(assets.ripples.ink, "inkweaver_ripple_m", premultiplied = false)) }

        queue += UploadTask("mesh_sky") {
            skyTris = meshes[0].model.triangleIndices.size / 3
            val mesh = trackMesh(PaintedBatchRenderer.uploadMesh(meshes[0], "inkweaver_sky"))
            skyInkMat = trackMat(PaintedBatchRenderer.makeMaterial(null, repeatUClampVSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f))
            skyColorMat = trackMat(PaintedBatchRenderer.makeMaterial(null, repeatUClampVSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f))
            skyInkEnt = addEnt("SkyInk", mesh, skyInkMat!!, EnvironmentOrder.SKY_INK)
            skyColorEnt = addEnt("SkyCol", mesh, skyColorMat!!, EnvironmentOrder.SKY_COLOR)
        }
        queue += UploadTask("mesh_clouds") {
            if (meshes.size >= 9) {
                cloudHighTris = meshes[7].model.triangleIndices.size / 3
                cloudLowTris = meshes[8].model.triangleIndices.size / 3
                val highMesh = trackMesh(PaintedBatchRenderer.uploadMesh(meshes[7], "inkweaver_clouds_high"))
                val lowMesh = trackMesh(PaintedBatchRenderer.uploadMesh(meshes[8], "inkweaver_clouds_low"))
                cloudHighMat = trackMat(PaintedBatchRenderer.makeMaterial(mistTex, clampSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f))
                cloudLowMat = trackMat(PaintedBatchRenderer.makeMaterial(mistTex, clampSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f))
                cloudHighEnt = addEnt("CloudsHigh", highMesh, cloudHighMat!!, EnvironmentOrder.CLOUDS)
                cloudLowEnt = addEnt("CloudsLow", lowMesh, cloudLowMat!!, EnvironmentOrder.CLOUDS)
            }
        }
        enqueueSky(queue, defaultSkyKey(), assets.defaultSky)
        queue += UploadTask("tex_sky_pair") { sky.settle(); updateCelestial(defaultSkyKey()) }
        queue += UploadTask("mesh_ground") {
            groundDiscTris = meshes[1].model.triangleIndices.size / 3
            val mesh = trackMesh(PaintedBatchRenderer.uploadMesh(meshes[1], "inkweaver_ground").also { it.toGlobal() })
            levelDisc = mesh
            levelDiscTris = groundDiscTris
            groundInkMat = trackMat(PaintedBatchRenderer.makeMaterial(null, clampSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f))
            groundColorMat = trackMat(PaintedBatchRenderer.makeMaterial(null, clampSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f))
            groundColorOpaqueMat = trackMat(PaintedBatchRenderer.makeMaterial(null, clampSampler, BlendingMode.OPAQUE, MaterialCullingMode.NONE, true, 1f))
            groundInkEnt = addEnt("GroundInk", mesh, groundInkMat!!, EnvironmentOrder.GROUND_INK).also { PaintedBatchRenderer.setTransform(it, pos = kitOriginOffset) }
            groundColorEnt = addEnt("GroundCol", mesh, groundColorMat!!, EnvironmentOrder.GROUND_COLOR).also { PaintedBatchRenderer.setTransform(it, pos = kitOriginOffset) }
            groundColorOpaqueEnt = addEnt("GroundColOpaque", mesh, groundColorOpaqueMat!!, EnvironmentOrder.GROUND_COLOR).also { PaintedBatchRenderer.setTransform(it, pos = kitOriginOffset) }
        }
        queue += UploadTask("mesh_ripples") {
            rippleTris = assets.rippleDiscMesh.model.triangleIndices.size / 3
            val mesh = trackMesh(PaintedBatchRenderer.uploadMesh(assets.rippleDiscMesh, "inkweaver_ripples"))
            rippleInkMat = trackMat(PaintedBatchRenderer.makeMaterial(rippleInkTex, clampSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f))
            rippleColorMat = trackMat(PaintedBatchRenderer.makeMaterial(rippleColorTex, clampSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f))
            rippleInkEnt = addEnt("RippleInk", mesh, rippleInkMat!!, EnvironmentOrder.RIPPLE_INK).also { PaintedBatchRenderer.setTransform(it, pos = kitOriginOffset) }
            rippleColorEnt = addEnt("RippleCol", mesh, rippleColorMat!!, EnvironmentOrder.RIPPLE_COLOR).also { PaintedBatchRenderer.setTransform(it, pos = kitOriginOffset) }
            val ringMesh = trackMesh(PaintedBatchRenderer.uploadMesh(WorldSkyGround.buildWetRingQuad(), "inkweaver_wet_ring_quad"))
            wetRingMat = trackMat(PaintedBatchRenderer.makeMaterial(wetRingTex, clampSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f))
            wetRingEnt = addEnt("WetEdgeWaveRing", ringMesh, wetRingMat!!, EnvironmentOrder.SEA_SURFACE).also { PaintedBatchRenderer.setTransform(it, pos = kitOriginOffset, scale = Vector3(0.01f, 1f, 0.01f)) }
        }
        var ringTris = assets.rippleDiscMesh.model.triangleIndices.size / 3
        for (i in 0 until 5) {
            val data = meshes[2 + i]
            val rTris = data.model.triangleIndices.size / 3
            ringTris += rTris
            queue += UploadTask("mesh_gring_$i") {
                val rMesh = trackMesh(PaintedBatchRenderer.uploadMesh(data, "inkweaver_gring_$i").also { it.toGlobal() })
                val rMat = trackMat(PaintedBatchRenderer.makeMaterial(null, clampSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f))
                val rEnt = addEnt("GroundRing_$i", rMesh, rMat, EnvironmentOrder.FIRST_RING + i)
                PaintedBatchRenderer.setTransform(rEnt, pos = kitOriginOffset)
                groundRings += SoftRing(rEnt, rMat, rTris)
                levelRings += rMesh
                levelRingTris += rTris
            }
        }
        enqueueGround(queue, GroundTextureKey.of(Ground.WATER, Mood.DAWN, null, 0L, hasPatches = false, light = SkyPanorama.DAWN.direction()), assets.defaultGround)
        queue += UploadTask("tex_gnd_pair") { groundDisc.settle() }
        nearGround.enqueueMeshes(queue, assets.nearGroundMeshes)
        queue += UploadTask("shared_done") {
            waterRingOverlayTris = ringTris
            isReady = true
            Log.i(ENV_TAG, "shared_ready ring_overlay_tris=$waterRingOverlayTris prewarmed=DAWN/SUN/WATER")
        }
        return queue
    }

    /** Attaches pre-uploaded sky and ground textures immediately (owned by [SurfacePictures]), or queues bitmap uploads. */
    fun enqueuePictures(queue: ArrayDeque<UploadTask>, prepared: PreparedKitScene) {
        dropNextLand()
        prepared.land?.let { data -> queue += UploadTask("mesh_land") { nextLand = LandMeshes.upload(data) } }
        val preSky = prepared.takeSkyTextures()
        val sc = preSky?.takeColor()
        val sm = preSky?.takeInk()
        if (preSky != null && sc != null && sm != null) {
            sky.addColor(SkyTexture(sc, preSky.upperHemisphere))
            sky.addInk(skyKeyOf(prepared), SkyTexture(sm))
        } else {
            sc?.close(); sm?.close()
            prepared.skyBitmaps?.let { enqueueSky(queue, skyKeyOf(prepared), it) }
        }
        val sunKey = skyKeyOf(prepared)
        queue += UploadTask("mesh_sun") { prepareNextCelestial(sunKey) }
        val preGnd = prepared.takeGroundTextures()
        val gc = preGnd?.takeColor()
        val gm = preGnd?.takeInk()
        if (gc != null && gm != null) {
            groundDisc.addColor(gc)
            groundDisc.addInk(prepared.groundKey, gm)
        } else {
            gc?.close(); gm?.close()
            prepared.groundBitmaps?.let { enqueueGround(queue, prepared.groundKey, it) }
        }
    }

    private fun skyKeyOf(scene: PreparedKitScene) = SkyKey.of(
        scene.palette, scene.light, scene.sunDir,
        SkyPanorama.of(scene.palette.mood, scene.light, scene.layout?.setting),
        scene.layout?.takeIf { it.land.summit }?.let { CloudSea.of(scene.palette.mood) },
    )

    private fun defaultSkyKey() = SkyKey.of(MoodPalette.of(Mood.DAWN), SkyLight.SUN, SkyPanorama.DAWN.direction(), SkyPanorama.DAWN)

    private fun enqueueSky(queue: ArrayDeque<UploadTask>, key: SkyKey, bitmaps: WorldTextures.SkyBitmaps) {
        queue += UploadTask("tex_sky_c") {
            sky.addColor(SkyTexture(WorldTextures.uploadBitmap(bitmaps.color, "inkweaver_sky_c"), bitmaps.upperHemisphere))
        }
        queue += UploadTask("tex_sky_m") { sky.addInk(key, SkyTexture(WorldTextures.uploadBitmap(bitmaps.ink, "inkweaver_sky_m"))) }
    }

    private fun enqueueGround(queue: ArrayDeque<UploadTask>, key: GroundTextureKey, bitmaps: WorldTextures.GroundBitmaps) {
        queue += UploadTask("tex_gnd_c") { groundDisc.addColor(WorldTextures.uploadBitmap(bitmaps.color, "inkweaver_gnd_c", premultiplied = false)) }
        queue += UploadTask("tex_gnd_m") { groundDisc.addInk(key, WorldTextures.uploadBitmap(bitmaps.ink, "inkweaver_gnd_m", premultiplied = false)) }
    }

    /** The uploaded sky and ground take over. */
    fun settle() {
        sky.settle()
        sky.key?.let { updateCelestial(it) }
        groundDisc.settle()
        show(nextLand)
        if (land !== nextLand) land?.close()
        land = nextLand
        nextLand = null
        standHills(1f)
    }

    /**
     * Gives the ground the shape of [next], or makes it level again. Hills write depth, so that they hide what stands
     * behind them.
     */
    private fun show(next: LandMeshes?) {
        if (next === shownLand) return
        val disc = next?.disc ?: levelDisc ?: return
        for (e in listOfNotNull(groundInkEnt, groundColorEnt, groundColorOpaqueEnt)) e.components[ModelComponent::class.java]?.mesh = disc
        // Keep ground discs writing depth when hills exist so ridges occlude items behind them (IW-53).
        groundInkMat?.setDepthWrite(next != null)
        groundColorMat?.setDepthWrite(next != null)
        groundDiscTris = next?.discTriangles ?: levelDiscTris
        groundRings.forEachIndexed { i, ring ->
            ring.entity.components[ModelComponent::class.java]?.mesh = next?.rings?.get(i) ?: levelRings[i]
            ring.triangles = next?.ringTriangles?.get(i) ?: levelRingTris[i]
        }
        nearGround.drape(next?.near, next?.nearTriangles)
        shownLand = next
    }

    /**
     * Two shapes of ground cannot be faded into each other, so the old hills sink, the meshes change while all is level,
     * and the new hills rise: never a jump in one frame (IW-213).
     */
    private fun blendHills(handover: Float) {
        if (handover <= 0f || (land == null && nextLand == null)) {
            show(land)
            standHills(1f)
            return
        }
        val k = smoothstep(0f, 1f, handover)
        show(if (k < 0.5f) land else nextLand)
        standHills(hillHeight(k))
    }

    private fun standHills(height: Float) {
        if (height == hillHeight) return
        hillHeight = height
        val flat = Vector3(1f, height, 1f)
        for (e in listOfNotNull(groundInkEnt, groundColorEnt, groundColorOpaqueEnt) + groundRings.map { it.entity }) {
            PaintedBatchRenderer.setTransform(e, pos = kitOriginOffset, scale = flat)
        }
        nearGround.standHills(height)
    }

    private fun dropNextLand() {
        // The meshes on show must not be the ones that go.
        show(land)
        standHills(1f)
        nextLand?.close()
        nextLand = null
    }

    /** One sun or moon disc on the GPU, in ink and in colour. */
    private class Disc(
        val ink: Entity, val color: Entity, val inkMat: UnlitMaterial, val colorMat: UnlitMaterial,
        private val meshes: List<MeshResource>, val triangles: Int,
    ) {
        fun close() {
            ink.destroy(true); color.destroy(true)
            meshes.forEach { it.close() }
            inkMat.close(); colorMat.close()
        }
    }

    private fun makeDisc(key: SkyKey): Disc? {
        val mood = key.palette.mood
        val dir = if (key.toward.isEmpty()) SkyCelestial.sunDirFor(mood) else key.toward.toFloatArray()
        val inkData = SkyCelestial.buildDisc(mood, key.light, key.palette, inkOnly = true, dir = dir) ?: return null
        val colData = SkyCelestial.buildDisc(mood, key.light, key.palette, inkOnly = false, dir = dir, paintedColor = key.panorama?.discColor) ?: return null
        val inkMesh = PaintedBatchRenderer.uploadMesh(inkData, "inkweaver_celest_m")
        val colorMesh = PaintedBatchRenderer.uploadMesh(colData, "inkweaver_celest_c")
        val inkMat = PaintedBatchRenderer.makeMaterial(null, null, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f)
        val colorMat = PaintedBatchRenderer.makeMaterial(null, null, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f)
        return Disc(
            addEnt("CelestInk", inkMesh, inkMat, EnvironmentOrder.CELESTIAL_INK),
            addEnt("CelestCol", colorMesh, colorMat, EnvironmentOrder.CELESTIAL_COLOR),
            inkMat, colorMat, listOf(inkMesh, colorMesh), colData.model.triangleIndices.size / 3,
        )
    }

    /** The disc of the world that comes, unseen until the change of worlds brings it in. */
    private fun prepareNextCelestial(key: SkyKey) {
        dropNextCelestial()
        if (key == celestKey) return
        nextCelestKey = key
        nextCelest = makeDisc(key)?.also { setOpacity(it.ink, it.inkMat, 0f); setOpacity(it.color, it.colorMat, 0f) }
    }

    private fun dropNextCelestial() {
        nextCelest?.close()
        nextCelest = null
        nextCelestKey = null
    }

    /** The disc of [key] takes over (IW-32D). */
    private fun updateCelestial(key: SkyKey) {
        if (key == celestKey) return
        val disc = if (key == nextCelestKey) nextCelest.also { nextCelest = null; nextCelestKey = null } else makeDisc(key)
        celest?.close()
        celest = disc
        celestKey = key
    }

    /** Forgets what was uploaded for a world that will not come. */
    fun dropNext() {
        sky.dropNext()
        dropNextCelestial()
        groundDisc.dropNext()
        nearGround.dropNext()
        dropNextLand()
    }

    fun resolveTexture(pt: PaintTexture, isInk: Boolean, activeSkinTex: TextureResource?): TextureResource? = when (pt) {
        PaintTexture.GRAIN -> grainTex
        PaintTexture.SKIN -> if (isInk) grainTex else (activeSkinTex ?: grainTex)
        PaintTexture.NEEDLES -> needlesTex
        PaintTexture.WILLOW -> willowTex
        PaintTexture.MIST -> mistTex
        PaintTexture.SOLID -> null
    }

    fun resolveSampler(pt: PaintTexture): MaterialTextureSampler? = when (pt) {
        PaintTexture.GRAIN, PaintTexture.SKIN -> repeatSampler
        PaintTexture.NEEDLES, PaintTexture.WILLOW, PaintTexture.MIST -> clampSampler
        PaintTexture.SOLID -> null
    }

    /**
     * Shows sky and ground at bloom [p] and opacity [w]. While the bloom is at 0, [handover] brings in the ink of the next sky
     * and ground, and [next] is the ground of the next world.
     */
    fun apply(p: Float, w: Float, ground: Ground?, handover: Float = 0f, next: Ground? = null, inColour: Boolean = false) {
        val k = smoothstep(0.0f, 1.0f, handover)
        if (handover > 0f) { sky.cover(inColour); groundDisc.cover(inColour) }
        blendHills(handover)
        // In colour the next pictures lie in the ink layers, and the old colours go off them.
        val skyOver = inColour && handover > 0f && sky.hasNext
        val groundOver = inColour && handover > 0f && groundDisc.hasNext
        // Sky washes ahead of the sun; during colour-to-colour late handover both blend smoothly across the entire time.
        val skyK = if (handover > 0f) {
            if (sky.hasNext) (if (inColour) Metamorphosis.colourSkyBlend(handover) else k) else 0f
        } else Metamorphosis.skyWash(p)
        // The sun comes LAST during initial bloom (IW-82).
        val sunK = if (inColour && handover > 0f) Metamorphosis.colourSkyBlend(handover) else if (handover > 0f) 0f else Metamorphosis.sunWarmth(p)
        setOpacity(skyInkEnt, skyInkMat, if (skyOver || skyK < 0.995f) w else 0f)
        setOpacity(skyColorEnt, skyColorMat, if (skyOver) (1f - skyK) * w else if (skyK > 0.005f) skyK * w else 0f)
        // Where the next world has its light elsewhere, the old disc goes out there before the new one comes in here.
        val turn = if (handover > 0f && nextCelestKey != null) { if (inColour) Metamorphosis.colourSkyBlend(handover) else k } else 0f
        val sunOut = Metamorphosis.sunLeaving(turn) * w
        val sunIn = Metamorphosis.sunArriving(turn) * w
        celest?.let {
            setOpacity(it.ink, it.inkMat, if (!inColour && sunK < 0.995f) sunOut else 0f)
            setOpacity(it.color, it.colorMat, if (inColour) sunOut else if (sunK > 0.005f) sunK * sunOut else 0f)
        }
        nextCelest?.let {
            setOpacity(it.ink, it.inkMat, if (!inColour) sunIn else 0f)
            setOpacity(it.color, it.colorMat, if (inColour) sunIn else 0f)
        }
        // Two slow drifting cloud depths behind mountains (hidden underwater where palette.water != null).
        val pal = sky.key?.palette
        cloudsAllowed = pal?.water == null
        val paintedClouds = if (sky.key?.panorama != null) 1f else 0f
        val incomingClouds = if (nextCelestKey?.panorama != null) 1f else 0f
        val painted = if (sky.hasNext && handover > 0f) Painter.mix(paintedClouds, incomingClouds, skyK) else paintedClouds * skyK
        val cloudTint = (1f - 0.94f * painted) * when (pal?.mood) {
            Mood.STORM -> 0.50f
            Mood.NIGHT -> 0.34f
            else -> 1f
        }
        cloudBaseHigh = if (cloudsAllowed) (0.42f * cloudTint * (0.45f + 0.55f * skyK) * w) else 0f
        cloudBaseLow = if (cloudsAllowed) (0.56f * cloudTint * (0.45f + 0.55f * skyK) * w) else 0f
        setOpacity(cloudHighEnt, cloudHighMat, cloudBaseHigh)
        setOpacity(cloudLowEnt, cloudLowMat, cloudBaseLow)

        // Update moving wet-edge pigment wave ring across ground (O(1) scale + opacity).
        val ringR = if (inColour && handover > 0f) Metamorphosis.colourWaveRadius(handover) else if (handover > 0f) 0.1f else Metamorphosis.waveRadius(p)
        val ringAlpha = (if (inColour && handover > 0f) Metamorphosis.colourWetRingOpacity(handover) else if (handover > 0f) 0f else Metamorphosis.wetRingOpacity(p)) * w
        val ringScale = (ringR / 0.80f).coerceAtLeast(0.05f)
        wetRingEnt?.let { ent ->
            setOpacity(ent, wetRingMat, ringAlpha)
            if (ringAlpha > 0.005f) PaintedBatchRenderer.setTransform(ent, pos = kitOriginOffset, scale = Vector3(ringScale, 1f, ringScale))
        }

        val gw = GroundBloomWeights.compute(p)
        setOpacity(groundInkEnt, groundInkMat, if (groundOver) w else gw.inkWeight * w)
        val discOpacity = (if (groundOver) 1f - k else if (handover > 0f) (if (groundDisc.hasNext) k else 0f) else gw.colorWeight) * w
        val useOpaqueGround = discOpacity >= 0.995f && (ground == Ground.GRASS || ground == Ground.SAND || ground == Ground.SNOW)
        setOpacity(groundColorEnt, groundColorMat, if (useOpaqueGround) 0f else discOpacity)
        groundColorOpaqueEnt?.components?.get(ModelComponent::class.java)?.isVisible = useOpaqueGround
        groundRings.forEachIndexed { idx, ring ->
            setOpacity(ring.entity, ring.mat, gw.ringWeights.getOrElse(idx) { 0f } * w * if (groundOver) 1f - k else 1f)
        }

        val solidDry = ground == Ground.GRASS || ground == Ground.SAND || ground == Ground.SNOW
        nearGround.apply(p, w, k, solidDry, inColour && handover > 0f)
        val water = (if (ground == Ground.WATER) 1f - k else 0f) + (if (next == Ground.WATER) k else 0f)
        val ripK = smoothstep(0.06f, 0.36f, p)
        ripplesShown = water > 0f
        setOpacity(rippleInkEnt, rippleInkMat, if (ripK < 0.995f) water * w else 0f)
        setOpacity(rippleColorEnt, rippleColorMat, if (ripK > 0.005f) water * ripK * w else 0f)
    }

    /** While the world is being made: only [ground] and [skyK] of ground and sky are there yet. After [apply], in every frame. */
    fun unmade(ground: Float, skyK: Float, w: Float) {
        setOpacity(skyInkEnt, skyInkMat, skyK * w)
        celest?.let { setOpacity(it.ink, it.inkMat, skyK * w) }
        setOpacity(cloudHighEnt, cloudHighMat, cloudBaseHigh * skyK)
        setOpacity(cloudLowEnt, cloudLowMat, cloudBaseLow * skyK)
        setOpacity(groundInkEnt, groundInkMat, ground * w)
        nearGround.apply(0f, ground * w, 0f, false, false)
        setOpacity(rippleInkEnt, rippleInkMat, if (ripplesShown) ground * w else 0f)
    }

    /** Rotates the two sky cloud layers slowly at distinct speeds so depth reads clearly over time. */
    fun advanceClouds(timeSec: Float) {
        if (!cloudsAllowed) return
        cloudHighEnt?.let { PaintedBatchRenderer.setTransform(it, eulerDeg = com.pico.spatial.core.math.EulerAngles(0f, (timeSec * HIGH_CLOUD_DEG_PER_SEC) % 360f, 0f)) }
        cloudLowEnt?.let { PaintedBatchRenderer.setTransform(it, eulerDeg = com.pico.spatial.core.math.EulerAngles(0f, (timeSec * LOW_CLOUD_DEG_PER_SEC) % 360f, 0f)) }
    }

    fun accumulateDrawn(addIfVisible: (Entity?, Int) -> Unit) {
        addIfVisible(skyInkEnt, skyTris)
        addIfVisible(skyColorEnt, skyTris)
        addIfVisible(cloudHighEnt, cloudHighTris)
        addIfVisible(cloudLowEnt, cloudLowTris)
        for (disc in listOfNotNull(celest, nextCelest)) {
            addIfVisible(disc.ink, disc.triangles)
            addIfVisible(disc.color, disc.triangles)
        }
        addIfVisible(groundInkEnt, groundDiscTris)
        addIfVisible(groundColorEnt, groundDiscTris)
        addIfVisible(groundColorOpaqueEnt, groundDiscTris)
        for (r in groundRings) addIfVisible(r.entity, r.triangles)
        nearGround.accumulateDrawn(addIfVisible)
        addIfVisible(rippleInkEnt, rippleTris)
        addIfVisible(rippleColorEnt, rippleTris)
        addIfVisible(wetRingEnt, 2)
    }

    fun release() {
        dropNextLand()
        land?.close()
        land = null
        shownLand = null
        hillHeight = 1f
        levelDisc = null
        levelRings.clear()
        levelRingTris.clear()
        nearGround.release()
        sky.release()
        groundDisc.release()
        dropNextCelestial()
        celest?.close()
        celest = null
        celestKey = null
        sharedMaterials.forEach { it.close() }; sharedMaterials.clear()
        sharedMeshes.forEach { it.close() }; sharedMeshes.clear()
        sharedTextures.forEach { it.close() }; sharedTextures.clear()
        groundRings.clear()
        isReady = false
    }

    private fun bindSky(material: UnlitMaterial?, sky: SkyTexture) {
        val uvIndex = if (sky.upperHemisphere) 1 else 0
        material?.setBaseColorTextureParameter(MaterialTextureParameter(sky.resource, repeatUClampVSampler!!, uvIndex))
    }

    private fun bind(material: UnlitMaterial?, texture: TextureResource, sampler: MaterialTextureSampler?) {
        material?.setBaseColorTextureParameter(MaterialTextureParameter(texture, sampler!!))
    }

    private fun addEnt(name: String, mesh: MeshResource, mat: UnlitMaterial, order: Int): Entity =
        ModelEntity(mesh, mat).apply {
            setName(name)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, order)
            components[ModelComponent::class.java]?.isVisible = false
        }.also { rootEntity.addChild(it) }

    private fun setOpacity(ent: Entity?, mat: UnlitMaterial?, opacity: Float) {
        if (ent == null || mat == null) return
        val o = opacity.coerceIn(0f, 1f)
        ent.components[ModelComponent::class.java]?.isVisible = o > 0.005f
        mat.setOpacity(o)
    }

    private fun trackMesh(m: MeshResource): MeshResource = m.also { sharedMeshes += it }
    private fun trackTex(t: TextureResource): TextureResource = t.also { sharedTextures += it }
    private fun trackMat(m: UnlitMaterial): UnlitMaterial = m.also { sharedMaterials += it }

    companion object {
        const val HIGH_CLOUD_DEG_PER_SEC = 0.55f
        const val LOW_CLOUD_DEG_PER_SEC = 1.45f
    }
}

/** How high the hills stand at [k] of the way from one world's ground to the next: whole at both ends, level in the middle. */
internal fun hillHeight(k: Float): Float = kotlin.math.abs(1f - 2f * k.coerceIn(0f, 1f)).coerceAtLeast(0.001f)
