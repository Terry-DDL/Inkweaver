package dev.inkweaver.app.paint

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import dev.inkweaver.app.content.InkStroke
import dev.inkweaver.app.content.StrokeToFormAdapter
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.touch.ItemInput
import dev.inkweaver.app.touch.SchoolInput
import dev.inkweaver.app.touch.TouchTarget
import dev.inkweaver.app.touch.TouchTargets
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
    /** The touchable things of this world, in pure data (IW-16A). */
    val touchTargets: List<TouchTarget>,
    val totalTris: Int,
    val buildMs: Long,
) {
    fun recycleUnusedBitmaps() {
        skinBitmap?.takeIf { !it.isRecycled }?.recycle()
        skyBitmaps?.color?.takeIf { !it.isRecycled }?.recycle()
        skyBitmaps?.ink?.takeIf { !it.isRecycled }?.recycle()
        groundBitmaps?.recycle()
        nearGround.recycle()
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
            PreparedSea(SeaLight.prepare(world.palette, seed), floats = subjectFloats(world))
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
            sea = sea,
            design = source as? FormDesign,
            touchTargets = buildTouchTargets(world, preparedMovers, source as? FormDesign),
            totalTris = world.triangles,
            buildMs = SystemClock.elapsedRealtime() - startMs,
        )
    }

    /** The touchable things of [world], in pure data. The school source is the index into [movers] (the mount order). */
    private fun buildTouchTargets(world: PaintedWorld, movers: List<PreparedMoverModels>, design: FormDesign?): List<TouchTarget> {
        val schools = movers.mapIndexedNotNull { index, m ->
            if (!m.kind.schooling || m.items.isEmpty()) null
            else SchoolInput(index, FloatArray(m.items.size) { m.items[it].x }, FloatArray(m.items.size) { m.items[it].z }, FloatArray(m.items.size) { m.items[it].y })
        }
        val items = world.worldItems.mapNotNull { i ->
            val isTree = i.kind == WorldKind.OLD_TREE; val isGuqin = i.kind == WorldKind.GUQIN
            if (isTree || isGuqin) ItemInput(isTree, isGuqin, i.x, i.y + i.reach * 0.5f, i.z, i.reach) else null
        }
        val subjectY = if (world.setting == Setting.UNDERWATER && world.batches.any { it.layer == PaintLayer.SCULPTURE }) {
            world.batches.filter { it.layer == PaintLayer.SCULPTURE }.flatMap { b -> (1 until b.positions.size step 3).map { b.positions[it] } }.average().toFloat()
        } else 1.2f
        return TouchTargets.build(
            subjectReach = world.sculptureReach,
            subjectY = subjectY,
            isCreature = design?.kind == DesignKind.CREATURE,
            schools = schools,
            items = items,
            hasSeabed = world.setting == Setting.UNDERWATER,
        )
    }
}

/** Whether the lowest point of the sculpture is clearly above the ground. */
internal fun subjectFloats(world: PaintedWorld): Boolean {
    val low = world.batches.filter { it.layer == PaintLayer.SCULPTURE }.minOfOrNull { b -> (1 until b.positions.size step 3).minOf { b.positions[it] } }
    return low != null && low > 0.3f
}
