package dev.inkweaver.app.paint

import android.content.Context
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.content.InkStroke
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.FormDesign
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Holds the world that stands on the stage, and shows it together with the shared sky and ground. */
class WorldSceneController {
    val rootEntity = Entity().apply {
        setName("InkweaverWorldRoot")
        PaintedBatchRenderer.setTransform(this, scale = Vector3(0.0001f))
    }

    private val kitOriginOffset = Vector3(0f, 0f, -7f)
    private val drawOrderGroup = DrawOrderGroup.create()
    private val environment = SharedEnvironment(rootEntity, drawOrderGroup, kitOriginOffset)

    private val scenes = SceneBuilder(environment)
    private var standing: MountedWorld? = null

    val isSharedReady: Boolean get() = environment.isReady
    val waterRingOverlayTris: Int get() = environment.waterRingOverlayTris
    var activeSteadyTris: Int = 0; private set
    var activeDrawCalls: Int = 0; private set
    var activePeakBloomTris: Int = 0; private set
    var activePeakDrawCalls: Int = 0; private set

    private var lastBloomProgress = -1f
    private var lastWorldOpacity = -1f
    private var worldVisible = false

    suspend fun prepareSharedAssets(context: Context): SharedAssets = environment.prepare(context)

    fun buildSharedUploadQueue(assets: SharedAssets): ArrayDeque<UploadTask> = environment.buildUploadQueue(assets)

    suspend fun prepareDrawingScene(strokes: List<InkStroke>, cancel: CancelCheck = CancelCheck.NEVER): PreparedKitScene? =
        scenes.drawing(strokes, cancel)

    suspend fun prepareDesignScene(design: FormDesign, seed: Long = 101L, cancel: CancelCheck = CancelCheck.NEVER): PreparedKitScene? =
        scenes.design(design, seed, cancel)

    fun beginMountScene(prepared: PreparedKitScene): ArrayDeque<UploadTask> {
        releaseDynamicWorld()
        val world = MountedWorld(environment, drawOrderGroup, kitOriginOffset, prepared.ground)
        rootEntity.addChild(world.root)
        standing = world
        val queue = ArrayDeque<UploadTask>(prepared.batches.size * 3 + prepared.fields.size * 3 + prepared.movers.size * 3 + 12)
        environment.enqueueTextureUpdates(queue, prepared)
        environment.nearGround.expect(prepared.nearGround.key)
        world.enqueue(queue, prepared) { enqueueNearGround(queue, prepared.nearGround) }
        queue += UploadTask("world_finalize") {
            activePeakBloomTris = 0; activePeakDrawCalls = 0
            lastBloomProgress = -1f; lastWorldOpacity = -1f
            applyState(bloomProgress = 0f, worldOpacity = 0f, swellScaleZ = MountedWorld.FLAT)
            val (tris, draws) = computeDrawnStats()
            activeSteadyTris = tris; activeDrawCalls = draws
        }
        return queue
    }

    /** Paints the near ground of [prepared] in the background, unless its picture is still on the GPU. */
    suspend fun prepareNearGround(prepared: PreparedKitScene) {
        if (!environment.nearGround.holds(prepared.nearGround.key)) prepared.nearGround.prepare()
    }

    /** Uploads the near ground if it is painted. Call it again when [prepareNearGround] ends after the world was mounted. */
    fun enqueueNearGround(queue: ArrayDeque<UploadTask>, picture: NearGroundPicture) {
        picture.take()?.let { environment.nearGround.enqueuePictures(queue, picture.key, it) }
    }

    fun releaseDynamicWorld() {
        standing?.let { rootEntity.removeChild(it.root); it.release() }
        standing = null
        activeSteadyTris = 0; activeDrawCalls = 0
        lastBloomProgress = -1f; lastWorldOpacity = -1f
    }

    fun applyState(bloomProgress: Float, worldOpacity: Float, swellScaleZ: Float) {
        if (!environment.isReady) return
        val w = worldOpacity.coerceIn(0f, 1f)
        val p = bloomProgress.coerceIn(0f, 1f)
        val shouldShow = w > 0.005f
        if (shouldShow != worldVisible) {
            worldVisible = shouldShow
            PaintedBatchRenderer.setTransform(rootEntity, scale = if (shouldShow) Vector3.ONE else Vector3(0.0001f))
        }
        if (!shouldShow) {
            standing?.letPetalsFall(false)
            lastWorldOpacity = w; lastBloomProgress = p; return
        }

        standing?.swell(swellScaleZ)
        if (abs(p - lastBloomProgress) < 0.002f && abs(w - lastWorldOpacity) < 0.002f) return
        lastBloomProgress = p; lastWorldOpacity = w

        environment.apply(p, w, standing?.ground)
        standing?.apply(p, w)

        val (drawnTris, drawnCalls) = computeDrawnStats()
        if (drawnTris > activePeakBloomTris) activePeakBloomTris = drawnTris
        if (drawnCalls > activePeakDrawCalls) activePeakDrawCalls = drawnCalls
        if (p >= 0.995f && w >= 0.995f) { activeSteadyTris = drawnTris; activeDrawCalls = drawnCalls }
    }

    fun computeDrawnStats(): Pair<Int, Int> {
        if (!worldVisible) return 0 to 0
        var tris = 0; var calls = 0
        val addIfVisible: (Entity?, Int) -> Unit = { ent, t ->
            if (ent?.components?.get(ModelComponent::class.java)?.isVisible == true) { tris += t; calls += 1 }
        }
        environment.accumulateDrawn(addIfVisible)
        standing?.accumulateDrawn(addIfVisible)
        return tris to calls
    }

    /** Everything that moves by itself while the world stands. */
    fun animate(timeSec: Float) {
        environment.nearGround.advance(timeSec)
        if (lastWorldOpacity > 0.01f) standing?.animate(timeSec)
    }

    fun setOrbitView(orbitDeg: Float, lookAway: Boolean) {
        if (lookAway) {
            PaintedBatchRenderer.setTransform(rootEntity, Vector3.ZERO, EulerAngles(0f, 180f, 0f), Vector3.ONE)
            return
        }
        if (orbitDeg == 0f) {
            PaintedBatchRenderer.setTransform(rootEntity, Vector3.ZERO, EulerAngles(0f, 0f, 0f), Vector3.ONE)
            return
        }
        val rad = orbitDeg * (PI.toFloat() / 180f)
        val qz = kitOriginOffset.z
        PaintedBatchRenderer.setTransform(rootEntity, Vector3(-qz * sin(rad), 0f, qz * (1f - cos(rad))), EulerAngles(0f, orbitDeg, 0f), Vector3.ONE)
    }

    fun release() {
        releaseDynamicWorld()
        environment.release()
        worldVisible = false
        rootEntity.destroy(true)
    }
}
