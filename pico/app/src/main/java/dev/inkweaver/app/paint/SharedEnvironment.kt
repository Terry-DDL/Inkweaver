package dev.inkweaver.app.paint

import android.content.Context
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
    private var rippleColorTex: TextureResource? = null
    private var rippleInkTex: TextureResource? = null

    var xuanPixels: IntArray = IntArray(0); private set
    var xuanW: Int = 0; private set
    var xuanH: Int = 0; private set

    val nearGround = NearGround(rootEntity, drawOrderGroup, kitOriginOffset)

    /** By palette, because one mood has another sky over the desert and under water. */
    private val sky = SurfacePictures<Pair<MoodPalette, SkyLight>, TextureResource>(
        showInk = { bind(skyInkMat, it, repeatUClampVSampler) },
        showColor = { bind(skyColorMat, it, repeatUClampVSampler) },
        showCover = { bind(skyColorMat, it, repeatUClampVSampler) },
        close = { it.close() },
    )
    private val groundDisc = SurfacePictures<GroundTextureKey, TextureResource>(
        showInk = { bind(groundInkMat, it, clampSampler) },
        showColor = { bind(groundColorMat, it, clampSampler); for (ring in groundRings) bind(ring.mat, it, clampSampler) },
        showCover = { bind(groundColorMat, it, clampSampler) },
        close = { it.close() },
    )
    val skyKey: Pair<MoodPalette, SkyLight>? get() = sky.key
    val groundKey: GroundTextureKey? get() = groundDisc.key

    private var skyInkEnt: Entity? = null
    private var skyColorEnt: Entity? = null
    private var skyInkMat: UnlitMaterial? = null
    private var skyColorMat: UnlitMaterial? = null
    private var celestInkEnt: Entity? = null
    private var celestColorEnt: Entity? = null
    private var celestInkMesh: MeshResource? = null
    private var celestColorMesh: MeshResource? = null
    private var celestInkMat: UnlitMaterial? = null
    private var celestColorMat: UnlitMaterial? = null
    private var celestKey: Pair<MoodPalette, SkyLight>? = null
    private var celestTris = 0

    private var groundInkEnt: Entity? = null
    private var groundColorEnt: Entity? = null
    private var groundInkMat: UnlitMaterial? = null
    private var groundColorMat: UnlitMaterial? = null

    private var rippleInkEnt: Entity? = null
    private var rippleColorEnt: Entity? = null
    private var rippleInkMat: UnlitMaterial? = null
    private var rippleColorMat: UnlitMaterial? = null

    private data class SoftRing(val entity: Entity, val mat: UnlitMaterial, val triangles: Int)
    private val groundRings = ArrayList<SoftRing>()
    private var skyTris = 0
    private var groundDiscTris = 0
    private var rippleTris = 0

    var isReady: Boolean = false; private set
    var waterRingOverlayTris: Int = 0; private set

    suspend fun prepare(context: Context): SharedAssets = withContext(Dispatchers.Default) {
        val shared = WorldTextures.prepareSharedBitmaps(context)
        val skyDome = WorldSkyGround.buildSkyDome()
        val discMesh = WorldSkyGround.buildGroundDisc()
        val rings = listOf(
            WorldSkyGround.buildSoftGroundRing(0f, 6.5f, 0f, 3.2f, 0.8f),
            WorldSkyGround.buildSoftGroundRing(3.5f, 13.5f, 2.8f, 4.2f, 1.6f),
            WorldSkyGround.buildSoftGroundRing(9.5f, 26.0f, 3.8f, 6.0f, 2.8f),
            WorldSkyGround.buildSoftGroundRing(20.0f, 52.0f, 5.5f, 10.0f, 5.0f),
            WorldSkyGround.buildSoftGroundRing(42.0f, WorldSkyGround.GROUND_RADIUS, 12.0f, 18.0f, 6.0f),
        )
        val defaultPalette = MoodPalette.of(Mood.DAWN)
        SharedAssets(
            bitmaps = shared,
            meshes = listOf(skyDome, discMesh) + rings,
            rippleDiscMesh = WorldSkyGround.buildNearRippleDisc(),
            defaultSky = WorldTextures.buildSkyBitmaps(Mood.DAWN, SkyLight.SUN, defaultPalette, shared.xuanPixels, shared.xuanW, shared.xuanH),
            defaultGround = WorldTextures.buildGroundBitmaps(Ground.WATER, defaultPalette),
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
        enqueueSky(queue, MoodPalette.of(Mood.DAWN) to SkyLight.SUN, assets.defaultSky)
        queue += UploadTask("tex_sky_pair") { sky.settle(); updateCelestial(MoodPalette.of(Mood.DAWN), SkyLight.SUN) }
        queue += UploadTask("mesh_ground") {
            groundDiscTris = meshes[1].model.triangleIndices.size / 3
            val mesh = trackMesh(PaintedBatchRenderer.uploadMesh(meshes[1], "inkweaver_ground"))
            groundInkMat = trackMat(PaintedBatchRenderer.makeMaterial(null, clampSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f))
            groundColorMat = trackMat(PaintedBatchRenderer.makeMaterial(null, clampSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f))
            groundInkEnt = addEnt("GroundInk", mesh, groundInkMat!!, EnvironmentOrder.GROUND_INK).also { PaintedBatchRenderer.setTransform(it, pos = kitOriginOffset) }
            groundColorEnt = addEnt("GroundCol", mesh, groundColorMat!!, EnvironmentOrder.GROUND_COLOR).also { PaintedBatchRenderer.setTransform(it, pos = kitOriginOffset) }
        }
        queue += UploadTask("mesh_ripples") {
            rippleTris = assets.rippleDiscMesh.model.triangleIndices.size / 3
            val mesh = trackMesh(PaintedBatchRenderer.uploadMesh(assets.rippleDiscMesh, "inkweaver_ripples"))
            rippleInkMat = trackMat(PaintedBatchRenderer.makeMaterial(rippleInkTex, clampSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f))
            rippleColorMat = trackMat(PaintedBatchRenderer.makeMaterial(rippleColorTex, clampSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f))
            rippleInkEnt = addEnt("RippleInk", mesh, rippleInkMat!!, EnvironmentOrder.RIPPLE_INK).also { PaintedBatchRenderer.setTransform(it, pos = kitOriginOffset) }
            rippleColorEnt = addEnt("RippleCol", mesh, rippleColorMat!!, EnvironmentOrder.RIPPLE_COLOR).also { PaintedBatchRenderer.setTransform(it, pos = kitOriginOffset) }
        }
        var ringTris = assets.rippleDiscMesh.model.triangleIndices.size / 3
        for (i in 0 until 5) {
            val data = meshes[2 + i]
            val rTris = data.model.triangleIndices.size / 3
            ringTris += rTris
            queue += UploadTask("mesh_gring_$i") {
                val rMesh = trackMesh(PaintedBatchRenderer.uploadMesh(data, "inkweaver_gring_$i"))
                val rMat = trackMat(PaintedBatchRenderer.makeMaterial(null, clampSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f))
                val rEnt = addEnt("GroundRing_$i", rMesh, rMat, EnvironmentOrder.FIRST_RING + i)
                PaintedBatchRenderer.setTransform(rEnt, pos = kitOriginOffset)
                groundRings += SoftRing(rEnt, rMat, rTris)
            }
        }
        enqueueGround(queue, GroundTextureKey.of(Ground.WATER, Mood.DAWN, null, 0L, hasPatches = false), assets.defaultGround)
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
        val preSky = prepared.takeSkyTextures()
        val sc = preSky?.takeColor()
        val sm = preSky?.takeInk()
        if (sc != null && sm != null) {
            sky.addColor(sc)
            sky.addInk(prepared.palette to prepared.light, sm)
        } else {
            sc?.close(); sm?.close()
            prepared.skyBitmaps?.let { enqueueSky(queue, prepared.palette to prepared.light, it) }
        }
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

    private fun enqueueSky(queue: ArrayDeque<UploadTask>, key: Pair<MoodPalette, SkyLight>, bitmaps: WorldTextures.SkyBitmaps) {
        queue += UploadTask("tex_sky_c") { sky.addColor(WorldTextures.uploadBitmap(bitmaps.color, "inkweaver_sky_c")) }
        queue += UploadTask("tex_sky_m") { sky.addInk(key, WorldTextures.uploadBitmap(bitmaps.ink, "inkweaver_sky_m")) }
    }

    private fun enqueueGround(queue: ArrayDeque<UploadTask>, key: GroundTextureKey, bitmaps: WorldTextures.GroundBitmaps) {
        queue += UploadTask("tex_gnd_c") { groundDisc.addColor(WorldTextures.uploadBitmap(bitmaps.color, "inkweaver_gnd_c", premultiplied = false)) }
        queue += UploadTask("tex_gnd_m") { groundDisc.addInk(key, WorldTextures.uploadBitmap(bitmaps.ink, "inkweaver_gnd_m", premultiplied = false)) }
    }

    /** The uploaded sky and ground take over. */
    fun settle() {
        sky.settle()
        sky.key?.let { (pal, lt) -> updateCelestial(pal, lt) }
        groundDisc.settle()
    }

    /** Rebuilds the crisp sun/moon disc mesh whenever mood or sky light changes (IW-32D). */
    private fun updateCelestial(palette: MoodPalette, light: SkyLight) {
        val nextKey = palette to light
        if (nextKey == celestKey) return
        celestKey = nextKey
        celestInkEnt?.destroy(true); celestInkEnt = null
        celestColorEnt?.destroy(true); celestColorEnt = null
        celestInkMesh?.close(); celestInkMesh = null
        celestColorMesh?.close(); celestColorMesh = null
        celestInkMat?.close(); celestInkMat = null
        celestColorMat?.close(); celestColorMat = null
        celestTris = 0
        val mood = Mood.entries.firstOrNull { MoodPalette.of(it).sun == palette.sun && MoodPalette.of(it).top == palette.top } ?: Mood.DAWN
        val inkData = SkyCelestial.buildDisc(mood, light, palette, inkOnly = true) ?: return
        val colData = SkyCelestial.buildDisc(mood, light, palette, inkOnly = false) ?: return
        celestTris = colData.model.triangleIndices.size / 3
        celestInkMesh = PaintedBatchRenderer.uploadMesh(inkData, "inkweaver_celest_m")
        celestColorMesh = PaintedBatchRenderer.uploadMesh(colData, "inkweaver_celest_c")
        celestInkMat = PaintedBatchRenderer.makeMaterial(null, null, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f)
        celestColorMat = PaintedBatchRenderer.makeMaterial(null, null, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f)
        celestInkEnt = addEnt("CelestInk", celestInkMesh!!, celestInkMat!!, EnvironmentOrder.CELESTIAL_INK)
        celestColorEnt = addEnt("CelestCol", celestColorMesh!!, celestColorMat!!, EnvironmentOrder.CELESTIAL_COLOR)
    }

    /** Forgets what was uploaded for a world that will not come. */
    fun dropNext() {
        sky.dropNext()
        groundDisc.dropNext()
        nearGround.dropNext()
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
    fun apply(p: Float, w: Float, ground: Ground?, handover: Float = 0f, next: Ground? = null) {
        val k = smoothstep(0.15f, 0.85f, handover)
        if (handover > 0f) { sky.cover(); groundDisc.cover() }
        val skyK = if (handover > 0f) (if (sky.hasNext) k else 0f) else smoothstep(0.76f, 1.00f, p)
        setOpacity(skyInkEnt, skyInkMat, if (skyK < 0.995f) w else 0f)
        setOpacity(skyColorEnt, skyColorMat, if (skyK > 0.005f) skyK * w else 0f)
        setOpacity(celestInkEnt, celestInkMat, if (skyK < 0.995f) w else 0f)
        setOpacity(celestColorEnt, celestColorMat, if (skyK > 0.005f) skyK * w else 0f)

        val gw = GroundBloomWeights.compute(p)
        setOpacity(groundInkEnt, groundInkMat, gw.inkWeight * w)
        setOpacity(groundColorEnt, groundColorMat, (if (handover > 0f) (if (groundDisc.hasNext) k else 0f) else gw.colorWeight) * w)
        groundRings.forEachIndexed { idx, ring ->
            setOpacity(ring.entity, ring.mat, gw.ringWeights.getOrElse(idx) { 0f } * w)
        }

        nearGround.apply(p, w, k)
        val water = (if (ground == Ground.WATER) 1f - k else 0f) + (if (next == Ground.WATER) k else 0f)
        val ripK = smoothstep(0.06f, 0.36f, p)
        setOpacity(rippleInkEnt, rippleInkMat, if (ripK < 0.995f) water * w else 0f)
        setOpacity(rippleColorEnt, rippleColorMat, if (ripK > 0.005f) water * ripK * w else 0f)
    }

    fun accumulateDrawn(addIfVisible: (Entity?, Int) -> Unit) {
        addIfVisible(skyInkEnt, skyTris)
        addIfVisible(skyColorEnt, skyTris)
        addIfVisible(celestInkEnt, celestTris)
        addIfVisible(celestColorEnt, celestTris)
        addIfVisible(groundInkEnt, groundDiscTris)
        addIfVisible(groundColorEnt, groundDiscTris)
        for (r in groundRings) addIfVisible(r.entity, r.triangles)
        nearGround.accumulateDrawn(addIfVisible)
        addIfVisible(rippleInkEnt, rippleTris)
        addIfVisible(rippleColorEnt, rippleTris)
    }

    fun release() {
        nearGround.release()
        sky.release()
        groundDisc.release()
        celestInkEnt?.destroy(true); celestInkEnt = null
        celestColorEnt?.destroy(true); celestColorEnt = null
        celestInkMesh?.close(); celestInkMesh = null
        celestColorMesh?.close(); celestColorMesh = null
        celestInkMat?.close(); celestInkMat = null
        celestColorMat?.close(); celestColorMat = null
        celestKey = null
        sharedMaterials.forEach { it.close() }; sharedMaterials.clear()
        sharedMeshes.forEach { it.close() }; sharedMeshes.clear()
        sharedTextures.forEach { it.close() }; sharedTextures.clear()
        groundRings.clear()
        isReady = false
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
}
