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
    private val skyKeySlot = AtomicTextureKey<Pair<MoodPalette, SkyLight>>()
    private val groundKeySlot = AtomicTextureKey<GroundTextureKey>()
    val skyKey: Pair<MoodPalette, SkyLight>? get() = skyKeySlot.key
    val groundKey: GroundTextureKey? get() = groundKeySlot.key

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
        val groundDisc = WorldSkyGround.buildGroundDisc()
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
            meshes = listOf(skyDome, groundDisc) + rings,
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

        queue += UploadTask("tex_grain") { grainTex = trackTex(WorldTextures.uploadBitmap(shared.grain, "inkweaver_grain", global = true)) }
        queue += UploadTask("tex_needles") { needlesTex = trackTex(WorldTextures.uploadBitmap(shared.needles, "inkweaver_needles", global = true, premultiplied = false)) }
        queue += UploadTask("tex_willow") { willowTex = trackTex(WorldTextures.uploadBitmap(shared.willow, "inkweaver_willow", global = true, premultiplied = false)) }
        queue += UploadTask("tex_mist") { mistTex = trackTex(WorldTextures.uploadBitmap(shared.mist, "inkweaver_mist", global = true, premultiplied = false)) }
        queue += UploadTask("tex_ripple_c") { rippleColorTex = trackTex(WorldTextures.uploadBitmap(assets.ripples.color, "inkweaver_ripple_c", global = true, premultiplied = false)) }
        queue += UploadTask("tex_ripple_m") { rippleInkTex = trackTex(WorldTextures.uploadBitmap(assets.ripples.ink, "inkweaver_ripple_m", global = true, premultiplied = false)) }

        queue += UploadTask("mesh_sky") {
            skyTris = meshes[0].model.triangleIndices.size / 3
            val mesh = trackMesh(PaintedBatchRenderer.uploadMesh(meshes[0], "inkweaver_sky"))
            skyInkMat = trackMat(PaintedBatchRenderer.makeMaterial(null, repeatUClampVSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f))
            skyColorMat = trackMat(PaintedBatchRenderer.makeMaterial(null, repeatUClampVSampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f))
            skyInkEnt = addEnt("SkyInk", mesh, skyInkMat!!, EnvironmentOrder.SKY_INK)
            skyColorEnt = addEnt("SkyCol", mesh, skyColorMat!!, EnvironmentOrder.SKY_COLOR)
        }
        queue += UploadTask("tex_sky_default_pair") {
            skyKeySlot.bindPair(
                MoodPalette.of(Mood.DAWN) to SkyLight.SUN,
                bindColor = { bindSkyColor(assets.defaultSky.color) },
                bindInk = { bindSkyInk(assets.defaultSky.ink) },
            )
        }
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
        queue += UploadTask("tex_gnd_default_pair") {
            groundKeySlot.bindPair(
                GroundTextureKey.of(Ground.WATER, Mood.DAWN, null, 0L, hasPatches = false),
                bindColor = { bindGroundColor(assets.defaultGround.color) },
                bindInk = { bindGroundInk(assets.defaultGround.ink) },
            )
        }
        nearGround.enqueueMeshes(queue, assets.nearGroundMeshes)
        queue += UploadTask("shared_done") {
            waterRingOverlayTris = ringTris
            isReady = true
            Log.i(ENV_TAG, "shared_ready ring_overlay_tris=$waterRingOverlayTris prewarmed=DAWN/SUN/WATER")
        }
        return queue
    }

    fun enqueueTextureUpdates(queue: ArrayDeque<UploadTask>, prepared: PreparedKitScene) {
        prepared.skyBitmaps?.let { sky ->
            queue += UploadTask("tex_sky_pair") {
                skyKeySlot.bindPair(
                    prepared.palette to prepared.light,
                    bindColor = { bindSkyColor(sky.color) },
                    bindInk = { bindSkyInk(sky.ink) },
                )
            }
        }
        prepared.groundBitmaps?.let { gnd ->
            queue += UploadTask("tex_gnd_pair") {
                groundKeySlot.bindPair(
                    prepared.groundKey,
                    bindColor = { bindGroundColor(gnd.color) },
                    bindInk = { bindGroundInk(gnd.ink) },
                )
            }
        }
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

    fun apply(p: Float, w: Float, activeGround: Ground?) {
        val skyK = smoothstep(0.76f, 1.00f, p)
        setOpacity(skyInkEnt, skyInkMat, if (skyK < 0.995f) w else 0f)
        setOpacity(skyColorEnt, skyColorMat, if (skyK > 0.005f) skyK * w else 0f)

        val gw = GroundBloomWeights.compute(p)
        setOpacity(groundInkEnt, groundInkMat, gw.inkWeight * w)
        setOpacity(groundColorEnt, groundColorMat, gw.colorWeight * w)
        groundRings.forEachIndexed { idx, ring ->
            setOpacity(ring.entity, ring.mat, gw.ringWeights.getOrElse(idx) { 0f } * w)
        }

        nearGround.apply(p, w)
        if (activeGround == Ground.WATER) {
            val ripK = smoothstep(0.06f, 0.36f, p)
            setOpacity(rippleInkEnt, rippleInkMat, if (ripK < 0.995f) w else 0f)
            setOpacity(rippleColorEnt, rippleColorMat, if (ripK > 0.005f) ripK * w else 0f)
        } else {
            setOpacity(rippleInkEnt, rippleInkMat, 0f)
            setOpacity(rippleColorEnt, rippleColorMat, 0f)
        }
    }

    fun accumulateDrawn(addIfVisible: (Entity?, Int) -> Unit) {
        addIfVisible(skyInkEnt, skyTris)
        addIfVisible(skyColorEnt, skyTris)
        addIfVisible(groundInkEnt, groundDiscTris)
        addIfVisible(groundColorEnt, groundDiscTris)
        for (r in groundRings) addIfVisible(r.entity, r.triangles)
        nearGround.accumulateDrawn(addIfVisible)
        addIfVisible(rippleInkEnt, rippleTris)
        addIfVisible(rippleColorEnt, rippleTris)
    }

    fun release() {
        nearGround.release()
        skyKeySlot.clear()
        groundKeySlot.clear()
        skyColorTex?.close(); skyColorTex = null
        skyInkTex?.close(); skyInkTex = null
        groundColorTex?.close(); groundColorTex = null
        groundInkTex?.close(); groundInkTex = null
        sharedMaterials.forEach { it.close() }; sharedMaterials.clear()
        sharedMeshes.forEach { it.close() }; sharedMeshes.clear()
        sharedTextures.forEach { it.close() }; sharedTextures.clear()
        groundRings.clear()
        isReady = false
    }

    private fun bindSkyColor(bmp: android.graphics.Bitmap) {
        skyColorTex?.close()
        skyColorTex = WorldTextures.uploadBitmap(bmp, "inkweaver_sky_c")
        skyColorMat?.setBaseColorTextureParameter(MaterialTextureParameter(skyColorTex!!, repeatUClampVSampler!!))
    }

    private fun bindSkyInk(bmp: android.graphics.Bitmap) {
        skyInkTex?.close()
        skyInkTex = WorldTextures.uploadBitmap(bmp, "inkweaver_sky_m")
        skyInkMat?.setBaseColorTextureParameter(MaterialTextureParameter(skyInkTex!!, repeatUClampVSampler!!))
    }

    private fun bindGroundColor(bmp: android.graphics.Bitmap) {
        groundColorTex?.close()
        groundColorTex = WorldTextures.uploadBitmap(bmp, "inkweaver_gnd_c", premultiplied = false)
        groundColorMat?.setBaseColorTextureParameter(MaterialTextureParameter(groundColorTex!!, clampSampler!!))
        for (ring in groundRings) ring.mat.setBaseColorTextureParameter(MaterialTextureParameter(groundColorTex!!, clampSampler!!))
    }

    private fun bindGroundInk(bmp: android.graphics.Bitmap) {
        groundInkTex?.close()
        groundInkTex = WorldTextures.uploadBitmap(bmp, "inkweaver_gnd_m", premultiplied = false)
        groundInkMat?.setBaseColorTextureParameter(MaterialTextureParameter(groundInkTex!!, clampSampler!!))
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
