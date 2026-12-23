package dev.inkweaver.app.paint

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    /** The answer that this world shows, or null for the person's own drawing. */
    val design: FormDesign?,
    val totalTris: Int,
    val buildMs: Long,
) {
    fun recycleUnusedBitmaps() {
        skinBitmap?.takeIf { !it.isRecycled }?.recycle()
        skyBitmaps?.color?.takeIf { !it.isRecycled }?.recycle()
        skyBitmaps?.ink?.takeIf { !it.isRecycled }?.recycle()
        groundBitmaps?.recycle()
        nearGround.recycle()
    }
}

/** Builds whole worlds in the background. It leaves out the sky and ground pictures that [environment] already shows. */
internal class SceneBuilder(private val environment: SharedEnvironment) {
    suspend fun drawing(
        strokes: List<InkStroke>,
        cancel: CancelCheck = CancelCheck.NEVER,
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
                PaintedWorld.of(drawing, seed, PaintLimits(), cancel, setting = Setting.LAND),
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
            val built = FormEngine.build(design.withoutSea(), seed, PaintLimits.FORM, cancel)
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
            PreparedMoverModels(m.kind, m.items, PaintedBatchRenderer.prepareModels(m.batch, order))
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
            WorldTextures.buildSkyBitmaps(world.mood, world.light, world.palette, environment.xuanPixels, environment.xuanW, environment.xuanH)
        } else null
        val gKey = GroundTextureKey.of(world.ground, world.mood, world.setting, seed, world.patches != null)
        val groundBmp = if (environment.groundKey != gKey) {
            cancel.check(); WorldTextures.buildGroundBitmaps(world.ground, world.palette, world.patches)
        } else null
        val sculpBody = if (world.ground == Ground.WATER) {
            world.batches.firstOrNull { it.layer == PaintLayer.SCULPTURE && !it.transparent && it.texture != PaintTexture.SOLID }
        } else null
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
            skinBitmap = skinBmp,
            skyBitmaps = skyBmp,
            groundBitmaps = groundBmp,
            reflColorData = sculpBody?.let { WorldSkyGround.buildFaintReflection(it, inkOnly = false) },
            reflInkData = sculpBody?.let { WorldSkyGround.buildFaintReflection(it, inkOnly = true) },
            nearGround = NearGroundPicture(NearGroundKey(source, seed, gKey), world::paintGround),
            design = source as? FormDesign,
            totalTris = world.triangles,
            buildMs = SystemClock.elapsedRealtime() - startMs,
        )
    }
}
