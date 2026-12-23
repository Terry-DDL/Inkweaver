package dev.inkweaver.app.paint

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.pico.spatial.core.ecs.resource.TextureResource
import dev.inkweaver.app.content.InkStroke
import dev.inkweaver.app.content.StrokeToFormAdapter
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.sound.SoundPlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What only a world under water has. */
class PreparedSea internal constructor(internal val light: PreparedSeaLight, /** The subject hangs in the water and does not rest on the seabed. */ val floats: Boolean)

/** Background-prepared world + sculpture assets ready for 1-mesh-per-task upload. */
class PreparedKitScene(
    val ground: Ground,
    val groundKey: GroundTextureKey,
    val light: SkyLight,
    val palette: MoodPalette,
    val batches: List<PreparedBatchModels>,
    val fields: List<PreparedFieldModels>,
    val movers: List<PreparedMoverModels>,
    val shadows: PreparedBatchModels?,
    val petals: PreparedPetalEmitter?,
    val skinBitmap: Bitmap?,
    val skyBitmaps: WorldTextures.SkyBitmaps?,
    val groundBitmaps: WorldTextures.GroundBitmaps?,
    val reflColorData: PreparedMeshData?,
    val reflInkData: PreparedMeshData?,
    val nearGround: NearGroundPicture,
    /** Set under water. */
    val sea: PreparedSea?,
    /** The answer that this world shows, or null for the person's own drawing. */
    val design: FormDesign?,
    /** What is heard in this world, computed in the background alongside the geometry. */
    val soundPlan: SoundPlan,
    val totalTris: Int,
    val buildMs: Long,
    skinTexture: TextureResource? = null,
    val skyTextures: WorldTextures.UploadedTexPair? = null,
    val groundTextures: WorldTextures.UploadedTexPair? = null,
) {
    private val skinTexRef = java.util.concurrent.atomic.AtomicReference<TextureResource?>(skinTexture)
    fun takeSkinTexture(): TextureResource? = skinTexRef.getAndSet(null)

    fun recycleUnusedBitmaps() {
        for (b in batches) b.closeMeshes()
        for (f in fields) f.models.closeMeshes()
        for (m in movers) m.models.closeMeshes()
        shadows?.closeMeshes()
        skinTexRef.getAndSet(null)?.close()
        skyTextures?.close()
        groundTextures?.close()
        skinBitmap?.takeIf { !it.isRecycled }?.recycle()
        skyBitmaps?.color?.takeIf { !it.isRecycled }?.recycle()
        skyBitmaps?.ink?.takeIf { !it.isRecycled }?.recycle()
        groundBitmaps?.recycle()
        nearGround.recycle()
        sea?.light?.closeTextures()
        sea?.light?.net?.takeIf { !it.isRecycled }?.recycle()
    }
}

/** Builds whole worlds in the background. It leaves out the sky and ground pictures that [environment] already shows. */
internal class SceneBuilder(private val environment: SharedEnvironment) {
    suspend fun drawing(
        strokes: List<InkStroke>,
        cancel: CancelCheck = CancelCheck.NEVER,
        setting: Setting = Setting.LAND,
    ): PreparedKitScene? = withContext(Dispatchers.Default) {
        runWorldBuildSafely("drawing", { Log.w("InkweaverWorld", it) }) {
            val t0 = SystemClock.elapsedRealtime()
            val formStrokes = StrokeToFormAdapter.toFormStrokes(strokes)
            if (formStrokes.isEmpty()) return@runWorldBuildSafely null
            val seed = StrokeToFormAdapter.computeDrawingSeed(strokes)
            cancel.check()
            val drawing = FormEngine.inflate(formStrokes, PaintLimits.FORM, cancel) ?: return@runWorldBuildSafely null
            cancel.check()
            prepareFromWorld(
                PaintedWorld.of(drawing, seed, PaintLimits(), cancel, setting = setting),
                skin = null,
                source = strokes,
                seed = seed,
                cancel = cancel,
                startMs = t0,
            )
        }
    }

    suspend fun design(
        design: FormDesign,
        seed: Long = 101L,
        cancel: CancelCheck = CancelCheck.NEVER,
    ): PreparedKitScene? = withContext(Dispatchers.Default) {
        runWorldBuildSafely("design", { Log.w("InkweaverWorld", it) }) {
            val t0 = SystemClock.elapsedRealtime()
            val built = FormEngine.build(design, seed, PaintLimits.FORM, cancel)
            cancel.check()
            prepareFromWorld(PaintedWorld.of(built, design.skin, seed, PaintLimits(), cancel), design.skin, source = design, seed = seed, cancel = cancel, startMs = t0)
        }
    }

    private fun prepareFromWorld(
        world: PaintedWorld,
        skin: Skin?,
        source: Any,
        seed: Long,
        cancel: CancelCheck,
        startMs: Long,
    ): PreparedKitScene {
        val plan = MeadowMount.assignDrawOrders(
            batches = world.batches,
            isTransparent = { it.transparent },
            fields = world.fields,
            movers = world.movers,
            hasShadows = world.shadows != null,
        )
        val preparedBatches = ArrayList<PreparedBatchModels>(world.batches.size)
        for ((b, order) in plan.opaque) {
            cancel.check(); preparedBatches += PaintedBatchRenderer.prepareModels(b, order)
        }
        val preparedFields = MeadowMount.prepareFields(plan.fields) { cancel.check() }
        for ((b, order) in plan.transparent) {
            cancel.check(); preparedBatches += PaintedBatchRenderer.prepareModels(b, order)
        }
        val preparedMovers = plan.movers.map { (m, order) ->
            cancel.check()
            PreparedMoverModels(
                m.kind, m.items, PaintedBatchRenderer.prepareModels(m.batch, order),
                turns = if (world.palette.water != null && m.kind.schooling) MoverAnimator.schoolTurns(InstancePose.fromWorldItems(m.items)) else null,
            )
        }
        val preparedShadows = if (world.shadows != null && plan.shadowOrder != null) {
            cancel.check()
            PaintedBatchRenderer.prepareModels(world.shadows, plan.shadowOrder)
        } else null
        val skinBmp = if (skin != null && skin.pattern != SkinPattern.NONE) {
            cancel.check(); WorldTextures.buildSkinBitmap(skin)
        } else null
        val skyBmp = if (environment.skyKey != (world.palette to world.light)) {
            cancel.check()
            if (world.palette.water != null) WaterPictures.surround(world.palette)
            else WorldTextures.buildSkyBitmaps(world.mood, world.light, world.palette, environment.xuanPixels, environment.xuanW, environment.xuanH)
        } else null
        val gKey = GroundTextureKey.of(world.ground, world.mood, world.setting, seed, world.patches != null)
        val groundBmp = if (environment.groundKey != gKey) {
            cancel.check()
            if (world.palette.water != null) WaterPictures.seabed(world.palette) else WorldTextures.buildGroundBitmaps(world.ground, world.palette, world.patches)
        } else null
        val sculpBody = if (world.ground == Ground.WATER) {
            world.batches.firstOrNull { it.layer == PaintLayer.SCULPTURE && !it.transparent && it.texture != PaintTexture.SOLID }
        } else null
        val sea = if (world.palette.water != null) {
            cancel.check()
            val preparedSeaLight = SeaLight.prepare(world.palette, seed)
            PreparedSea(preparedSeaLight, floats = subjectFloats(world))
        } else null
        var skinTex: TextureResource? = null
        var skyTex: WorldTextures.UploadedTexPair? = null
        var groundTex: WorldTextures.UploadedTexPair? = null
        var seaNetTex: TextureResource? = null
        val uploadedBatches = ArrayList<PreparedBatchModels>(preparedBatches.size + preparedFields.size + preparedMovers.size + 1)
        try {
            // Pre-upload immutable meshes and textures off the main thread so Enter and AI handovers never stall.
            for ((idx, pm) in preparedBatches.withIndex()) {
                pm.preupload("b_$idx") { cancel.check() }
                uploadedBatches += pm
            }
            for ((idx, pf) in preparedFields.withIndex()) {
                pf.models.preupload("fld_$idx") { cancel.check() }
                uploadedBatches += pf.models
            }
            for ((idx, mv) in preparedMovers.withIndex()) {
                mv.models.preupload("mv_$idx") { cancel.check() }
                uploadedBatches += mv.models
            }
            preparedShadows?.let { sh ->
                sh.preupload("shd") { cancel.check() }
                uploadedBatches += sh
            }
            if (skinBmp != null) {
                cancel.check()
                skinTex = WorldTextures.uploadBitmap(skinBmp, "inkweaver_skin_c")
            }
            if (skyBmp != null) {
                cancel.check()
                val sc = WorldTextures.uploadBitmap(skyBmp.color, "inkweaver_sky_c")
                val sm = try {
                    cancel.check()
                    WorldTextures.uploadBitmap(skyBmp.ink, "inkweaver_sky_m")
                } catch (t: Throwable) { sc.close(); throw t }
                skyTex = WorldTextures.UploadedTexPair(sc, sm)
            }
            if (groundBmp != null) {
                cancel.check()
                val gc = WorldTextures.uploadBitmap(groundBmp.color, "inkweaver_gnd_c", premultiplied = false)
                val gm = try {
                    cancel.check()
                    WorldTextures.uploadBitmap(groundBmp.ink, "inkweaver_gnd_m", premultiplied = false)
                } catch (t: Throwable) { gc.close(); throw t }
                groundTex = WorldTextures.UploadedTexPair(gc, gm)
            }
            if (sea != null) {
                cancel.check()
                seaNetTex = WorldTextures.uploadBitmap(sea.light.net, "inkweaver_sea_net", premultiplied = false)
            }
        } catch (t: Throwable) {
            for (pm in uploadedBatches) pm.closeMeshes()
            skinTex?.close()
            skyTex?.close()
            groundTex?.close()
            seaNetTex?.close()
            skinBmp?.takeIf { !it.isRecycled }?.recycle()
            skyBmp?.color?.takeIf { !it.isRecycled }?.recycle()
            skyBmp?.ink?.takeIf { !it.isRecycled }?.recycle()
            groundBmp?.recycle()
            sea?.light?.net?.takeIf { !it.isRecycled }?.recycle()
            throw t
        }
        val finalSea = sea?.let { PreparedSea(PreparedSeaLight(it.light.net, it.light.caustics, it.light.surface, it.light.shafts, seaNetTex), it.floats) }
        return PreparedKitScene(
            ground = world.ground,
            groundKey = gKey,
            light = world.light,
            palette = world.palette,
            batches = preparedBatches,
            fields = preparedFields,
            movers = preparedMovers,
            shadows = preparedShadows,
            petals = world.petals?.let { PetalEmitter.prepare(it) },
            skinBitmap = if (skinTex != null) null else skinBmp,
            skyBitmaps = if (skyTex != null) null else skyBmp,
            groundBitmaps = if (groundTex != null) null else groundBmp,
            reflColorData = sculpBody?.let { WorldSkyGround.buildFaintReflection(it, inkOnly = false) },
            reflInkData = sculpBody?.let { WorldSkyGround.buildFaintReflection(it, inkOnly = true) },
            nearGround = NearGroundPicture(NearGroundKey(source, seed, gKey), world::paintGround),
            sea = finalSea,
            design = source as? FormDesign,
            soundPlan = SoundPlan.of(world),
            totalTris = world.triangles,
            buildMs = SystemClock.elapsedRealtime() - startMs,
            skinTexture = skinTex,
            skyTextures = skyTex,
            groundTextures = groundTex,
        )
    }
}

/** Whether the lowest point of the sculpture is clearly above the ground. */
internal fun subjectFloats(world: PaintedWorld): Boolean {
    val low = world.batches.filter { it.layer == PaintLayer.SCULPTURE }.minOfOrNull { b -> (1 until b.positions.size step 3).minOf { b.positions[it] } }
    return low != null && low > 0.3f
}
