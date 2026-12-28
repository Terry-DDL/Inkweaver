package dev.inkweaver.app.paint

import android.content.Context
import android.util.Log
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.content.VisitStory
import dev.inkweaver.app.content.InkStroke
import dev.inkweaver.app.content.Vec3
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.stoneFootprint
import dev.inkweaver.app.form.STONE_ASIDE_M
import dev.inkweaver.app.form.STONE_AHEAD_M
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Land
import dev.inkweaver.app.touch.InkBlock
import dev.inkweaver.app.touch.InkLine
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.touch.LifeWorldFx
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.sound.SoundEvent
import dev.inkweaver.app.touch.TouchEvent
import dev.inkweaver.app.touch.TouchState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Read-only body state snapshot used exclusively by debug visitor logs (IW-111). */
class DebugBodySnapshot(
    val x: Float,
    val y: Float,
    val z: Float,
    val scale: Float,
    val radius: Float,
    val minFootY: Float,
    val feetWorld: FloatArray,
    val moving: Boolean,
)

/**
 * Shows the world that stands on the stage together with the shared sky and ground. For a short time it also holds the next
 * world, which is mounted out of view and takes the place of the first one while everything is ink.
 */
class WorldSceneController {
    val rootEntity = Entity().apply {
        setName("InkweaverWorldRoot")
        PaintedBatchRenderer.setTransform(this, scale = Vector3(0.0001f))
    }

    private val kitOriginOffset = Vector3(0f, 0f, -7f)
    /** Pure-Kotlin copy of [kitOriginOffset] so [dev.inkweaver.app.sound.WorldSound] shares the single origin. */
    val originOffset: Vec3 = Vec3(kitOriginOffset.x, kitOriginOffset.y, kitOriginOffset.z)
    private val drawOrderGroup = DrawOrderGroup.create()
    /** Where the sheet waits (IW-201): beside [rootEntity], drawn before any world. */
    internal val paperPlace = PaperPlace(drawOrderGroup, kitOriginOffset)
    private val environment = SharedEnvironment(rootEntity, drawOrderGroup, kitOriginOffset)

    private val scenes = SceneBuilder(environment)
    private val making = TheMaking(rootEntity, drawOrderGroup).also { it.holderAt(kitOriginOffset) }
    /** True while the world is still being made: the paper place stays around it. */
    var isBeingMade = false; private set
    /** What is left of the making's own shapes once it is over, and when it was last made. */
    private var makingLeft = 0f
    private var madeAt = 0f
    private var standing: MountedWorld? = null
    private var next: MountedWorld? = null
    /** One listener, told the moment a touch is reported, so a report-only touch still reaches IW-16B and the sound. */
    private var touchListener: (TouchEvent) -> Unit = {}
    private val touch = TouchState { touchListener(it) }

    /** Told where and with which voice a living subject calls out (IW-30), in world-local metres. */
    private var voiceListener: (Vec3, dev.inkweaver.app.form.Voice) -> Unit = { _, _ -> }

    /** Told when any subject emits a shaped `LifeVoice` call (IW-40). */
    private var subjectVoiceListener: (Vec3, dev.inkweaver.app.form.LifeVoice, Float, Float) -> Unit = { _, _, _, _ -> }

    /** Told when any subject emits a shaped motor foley cue (IW-40). */
    private var motionSoundListener: (Vec3, dev.inkweaver.app.sound.SoundCue) -> Unit = { _, _ -> }

    /** Told when a painted life effect plays an optional one-shot sound (IW-34). */
    private var lifeFxSoundListener: (SoundEvent) -> Unit = {}

    /** The collider-entity name prefix the stage's tap gesture targets (IW-16A). */
    val touchColliderPrefix: String get() = TouchColliders.NAME

    /** Sets the one listener for reported touches (IW-16A). IW-16B and the sound attach here. */
    fun onTouch(listener: (TouchEvent) -> Unit) { touchListener = listener }

    /** Sets the one listener for a living subject's call (IW-30), carrying where it is and which voice to play. */
    fun onCreatureVoice(listener: (Vec3, dev.inkweaver.app.form.Voice) -> Unit) { voiceListener = listener }

    /** Sets the listener for any subject's shaped `LifeVoice` call (IW-40). */
    fun onSubjectVoice(listener: (Vec3, dev.inkweaver.app.form.LifeVoice, Float, Float) -> Unit) { subjectVoiceListener = listener }

    /** Sets the listener for shaped motor sound cues positioned at the subject (IW-40). */
    fun onMotionSound(listener: (Vec3, dev.inkweaver.app.sound.SoundCue) -> Unit) { motionSoundListener = listener }

    /** Sets the one listener for painted life-FX sounds (IW-34). */
    fun onLifeFxSound(listener: (SoundEvent) -> Unit) { lifeFxSoundListener = listener }

    /** Debug only: triggers one painted world FX cue by [LifeAction] name on the standing world. */
    fun triggerLifeFx(actionName: String, timeSec: Float): Boolean {
        if (!worldStands()) return false
        val action = LifeAction.entries.firstOrNull { it.name.equals(actionName, ignoreCase = true) } ?: return false
        // A word of the body (rear, coil, fly...) is danced by the subject itself (IW-50).
        if (LifeWorldFx.durationOf(action) == null) return standing?.playStep(LifeStep(action, secs = 4f)) == true
        return standing?.triggerLifeFx(action, timeSec) == true
    }

    /** Debug only: freezes the standing world's [PartRig] at walk/motion [phase] in `[0, 1)`. */
    fun setDebugWalkPhase(phase: Float?) { standing?.setDebugWalkPhase(phase) }

    /** True when the standing world's subject moves under [CreatureLife] (so voice owns its touch call). */
    val creatureMoves: Boolean get() = standing?.creatureMoves == true

    /** Read-only pose magnitude for detecting the first visible frame of reaction after touch. */
    fun subjectPoseKey(): Float = standing?.subjectPoseKey() ?: 0f

    private fun wireCreatureVoice(world: MountedWorld) {
        world.onLifeFxSound { lifeFxSoundListener(it) }
        world.onSubjectVoice { lv, size, gainScale, at ->
            // A further subject says where it is; the first is asked for.
            val p = world.creaturePlace()
            val place = if (at != null) Vec3(at[0], at[1], at[2]) else if (p == null) Vec3(0f, 0f, 0f) else Vec3(p.x, p.y, p.z)
            subjectVoiceListener(place, lv, size, gainScale)
        }
        world.onMotionSound { cue ->
            val p = world.creaturePlace()
            motionSoundListener(if (p == null) Vec3(0f, 0f, 0f) else Vec3(p.x, p.y, p.z), cue)
        }
        val voice = world.creatureVoice ?: return
        world.onCreatureVoice {
            val p = world.creaturePlace()
            voiceListener(if (p == null) Vec3(0f, 0f, 0f) else Vec3(p.x, p.y, p.z), voice)
        }
    }

    private var rimShift = floatArrayOf(0f, 0f)
    private var onSummit = false

    /**
     * Above the clouds the person cannot go past the rim: the world goes with them (IW-255b). The shift is kept
     * while there is no head, eases out as the world is gathered back and ends with the world.
     */
    fun holdAtRim(head: FloatArray?) {
        val land = standing?.terrain
        val moved = SkyPlan.rimShift(land, head, rimShift, entering = !onSummit)
        if (land?.summit == true && head != null && head[0].isFinite() && head[2].isFinite()) onSummit = true
        if (moved[0] == rimShift[0] && moved[1] == rimShift[1]) return
        rimShift = moved
        rootEntity.components[TransformComponent::class.java]
            ?.setPosition(Vector3(walkOffset.x + moved[0], walkOffset.y, walkOffset.z + moved[1]))
    }

    /**
     * Converts a point in stage metres into the standing world's own metres (origin at the sculpture), for touch (IW-16A).
     * The sculpture sits at the origin of the mounted world's root, which is offset from [rootEntity] by [kitOriginOffset];
     * both the head and the touched place go through here, so they share one frame. Null when no world stands.
     */
    fun stageToSubjectLocal(point: Vector3): Vector3? =
        if (!worldVisible) null else standing?.root?.convertPositionFrom(point, null)

    /** The ground of the standing world round a place of the stage: its height, what it is, and whether it is free. */
    class Footing(
        val y: Float, val top: Float, val underWater: Boolean, val sand: Boolean, val clear: Boolean,
        /** Nothing stands there, however steep it is. */
        val free: Boolean,
    )

    private val STEEP_M = 0.15f

    /** The world that now stands and is seen, or null: what was measured on one holds only for it. */
    val standingKey: Any? get() = standing?.takeIf { worldVisible }

    /** The ground under a thing [wide] metres round at [x], [z] of the stage, or null while no world stands. */
    fun footing(x: Float, z: Float, wide: Float): Footing? {
        val world = standing?.takeIf { worldVisible } ?: return null
        val local = world.root.convertPositionFrom(Vector3(x, 0f, z), null) ?: return null
        val low = world.terrain?.lowest(local.x, local.z, wide) ?: 0f
        val high = world.terrain?.highest(local.x, local.z, wide) ?: 0f
        val at = world.root.convertPositionTo(Vector3(local.x, low, local.z), null) ?: return null
        val top = world.root.convertPositionTo(Vector3(local.x, high, local.z), null) ?: return null
        // Free of what stands there, and level enough that the ground does not swallow one side.
        val free = world.obstacles.none {
            it.kind?.airborne != true && it.kind?.schooling != true &&
                kotlin.math.hypot(local.x - it.x, local.z - it.z) < (it.kind?.let { kind -> stoneFootprint(kind, it.radius) } ?: it.radius) + wide
        }
        return Footing(at.y, top.y, world.underWater, world.ground == Ground.SAND, free && high - low <= STEEP_M, free)
    }

    /** The place of the standing world that its layout keeps free for the stone, over the floor of the stage. */
    fun stoneHome(): Vector3? {
        val world = standing?.takeIf { worldVisible } ?: return null
        return world.root.convertPositionTo(Vector3(STONE_ASIDE_M, 0f, WorldLayout.VIEWER_Z - STONE_AHEAD_M), null)
    }

    /**
     * Reports a touch on the standing world's first target of [kindName] (the enum name), at [x]/[y]/[z] when given or
     * at the target's own place: for a hand that strokes the being, and for the emulator's debug commands.
     */
    fun reportTouchOfKind(kindName: String, timeSec: Float, x: Float? = null, y: Float? = null, z: Float? = null): String? {
        if (!worldStands()) return null
        val target = standing?.firstTouchTarget(kindName) ?: return null
        standing?.tapped(target, x ?: target.x, y ?: target.y, z ?: target.z, timeSec)
        return touch.report(target, x ?: target.x, y ?: target.y, z ?: target.z, timeSec)?.target?.kind?.name
    }

    /**
     * Debug only: touches the nearest thing whose name starts with [name] (a world kind, a plant field or "SUB0"),
     * and says where it was, or null. [list] is what stands.
     */
    fun debugTouchNamed(name: String, timeSec: Float): String? {
        val world = standing?.takeIf { worldStands() } ?: return null
        val (found, at) = world.debugPlaces().filter { it.first.startsWith(name, ignoreCase = true) }
            .minByOrNull { (x, p) -> p[0] * p[0] + p[1] * p[1] + if (p[1] > 0f && !x.startsWith("SUB")) 10_000f else 0f } ?: return null
        val sub = if (found.startsWith("SUB")) found.removePrefix("SUB").toInt() else -1
        world.debugTouch(sub, at[0], at[1], timeSec)
        return "$found at=%.1f,%.1f".format(at[0], at[1])
    }

    /** The standing world as a ground to draw on: its root, its hills, what stands there and where the being is. */
    internal class LineGround(val root: Entity, val land: Land, val things: List<InkBlock>, val beingX: Float, val beingZ: Float)

    private var lineThings: Pair<Any, List<InkBlock>>? = null

    internal fun lineGround(): LineGround? {
        val world = standing?.takeIf { worldStands() } ?: return null
        val things = lineThings?.takeIf { it.first === world }?.second ?: world.obstacles
            .filter { it.kind?.airborne != true && it.kind?.schooling != true }
            .map { InkBlock(it.x, it.z, it.kind?.core ?: it.radius) }
            .also { lineThings = world to it }
        val being = world.creaturePlace()
        return LineGround(world.root, world.terrain ?: Land.FLAT, things, being?.x ?: 0f, being?.z ?: 0f)
    }

    internal fun follow(line: InkLine, personX: Float, personZ: Float) {
        if (worldStands()) standing?.follow(line, personX, personZ)
    }

    /** Calls the standing being over to the person; taken only when it is free to answer. */
    fun beckon() {
        if (worldStands()) standing?.beckon()
    }

    fun debugNames(): String =
        standing?.debugPlaces()?.groupingBy { it.first }?.eachCount()?.toString().orEmpty()

    val isSharedReady: Boolean get() = environment.isReady
    val waterRingOverlayTris: Int get() = environment.waterRingOverlayTris
    var activeSteadyTris: Int = 0; private set
    var activeDrawCalls: Int = 0; private set
    var activePeakBloomTris: Int = 0; private set
    var activePeakDrawCalls: Int = 0; private set

    private var lastBloomProgress = -1f
    private var lastWorldOpacity = -1f
    private var lastHandover = 0f
    private var lastGather = 0f
    private var colourChange = false
    private val FADE_STEP = 0.015f
    private var lastHead: FloatArray? = null
    private var worldVisible = false

    suspend fun prepareSharedAssets(context: Context): SharedAssets = environment.prepare(context)

    fun buildSharedUploadQueue(assets: SharedAssets): ArrayDeque<UploadTask> = environment.buildUploadQueue(assets).also(making::enqueue)

    suspend fun prepareDrawingScene(strokes: List<InkStroke>, cancel: CancelCheck = CancelCheck.NEVER, setting: Setting = Setting.LAND, body: Boolean = true): PreparedKitScene? =
        scenes.drawing(strokes, cancel, setting, body)

    suspend fun prepareDesignScene(design: FormDesign, seed: Long = 101L, cancel: CancelCheck = CancelCheck.NEVER): PreparedKitScene? =
        scenes.design(design, seed, cancel)

    fun beginMountScene(prepared: PreparedKitScene): ArrayDeque<UploadTask> {
        releaseDynamicWorld()
        val world = MountedWorld(environment, drawOrderGroup, kitOriginOffset, prepared)
        rootEntity.addChild(world.root)
        standing = world
        wireCreatureVoice(world)
        val queue = queueFor(prepared)
        environment.enqueuePictures(queue, prepared)
        queue += UploadTask("tex_env_pair") { environment.settle() }
        environment.nearGround.expect(world.nearGround)
        world.enqueue(queue, prepared) { enqueueNearGround(queue, prepared.nearGround) }
        queue += UploadTask("world_finalize") {
            activePeakBloomTris = 0; activePeakDrawCalls = 0
            redraw()
            applyState(bloomProgress = 0f, worldOpacity = 0f, swellScaleZ = MountedWorld.FLAT)
            val (tris, draws) = computeDrawnStats()
            activeSteadyTris = tris; activeDrawCalls = draws
        }
        return queue
    }

    private fun queueFor(prepared: PreparedKitScene) = ArrayDeque<UploadTask>(prepared.batches.size * 3 + prepared.fields.size * 3 + prepared.movers.size * 3 + 16)

    /** Uploads [prepared] beside the standing world. Nothing of it is in view until [applyState] is given a handover. */
    fun mountNext(prepared: PreparedKitScene): ArrayDeque<UploadTask> {
        dropNext()
        val world = MountedWorld(environment, drawOrderGroup, kitOriginOffset, prepared).also { it.hide() }
        rootEntity.addChild(world.root)
        next = world
        val queue = queueFor(prepared)
        environment.enqueuePictures(queue, prepared)
        world.enqueue(queue, prepared) {
            val pre = prepared.nearGround.takeTextures()
            if (pre != null) environment.nearGround.enqueueNextUploaded(queue, prepared.nearGround.key, pre)
            else prepared.nearGround.take()?.let { environment.nearGround.enqueueNext(queue, prepared.nearGround.key, it) }
        }
        return queue
    }

    /** The next world stands alone from now on, still in ink, and the old one is released. */
    fun commitNext() {
        val world = next ?: return
        environment.settle()
        environment.nearGround.take(world.nearGround)
        val old = standing
        standing = world
        wireCreatureVoice(world)
        next = null
        world.standAlone()
        // In ink after a change in ink, in all colours after one in colour.
        val bloom = lastBloomProgress.coerceIn(0f, 1f)
        // As much in view as before: an unseen change must not flash for a frame.
        val seen = lastWorldOpacity.coerceIn(0f, 1f)
        redraw()
        applyState(bloomProgress = bloom, worldOpacity = seen, swellScaleZ = 1f)
        old?.let(::remove)
    }

    /** Forgets the next world, at any point before [commitNext]. The standing one is whole again. */
    fun dropNext() {
        val world = next ?: return
        next = null
        environment.dropNext()
        standing?.standAlone()
        redraw()
        remove(world)
    }

    private fun remove(world: MountedWorld) {
        rootEntity.removeChild(world.root)
        // What was kept for drawing on it goes with it.
        if (lineThings?.first === world) lineThings = null
        world.release()
    }

    /** The next [applyState] sets everything again. */
    private fun redraw() {
        lastBloomProgress = -1f; lastWorldOpacity = -1f; lastHandover = 0f; lastGather = 0f
    }

    /** Paints the near ground of [prepared] in the background, unless its picture is still on the GPU. */
    suspend fun prepareNearGround(prepared: PreparedKitScene) {
        if (!environment.nearGround.holds(prepared.nearGround.key)) prepared.nearGround.prepare()
    }

    /** The same for a world that can stand without it. A fault is logged. */
    suspend fun prepareNearGroundSafely(prepared: PreparedKitScene) {
        runWorldBuildSafely("near_ground", { Log.w("InkweaverWorld", it) }) { prepareNearGround(prepared) }
    }

    /** Uploads the near ground if it is painted. Call it again when [prepareNearGround] ends after the world was mounted. */
    fun enqueueNearGround(queue: ArrayDeque<UploadTask>, picture: NearGroundPicture) {
        val pre = picture.takeTextures()
        if (pre != null) {
            environment.nearGround.enqueueUploaded(queue, picture.key, pre)
        } else {
            picture.take()?.let { environment.nearGround.enqueuePictures(queue, picture.key, it) }
        }
    }

    fun releaseDynamicWorld() {
        dropNext()
        environment.dropNext()
        standing?.let(::remove)
        standing = null
        touch.setStanding(false)
        making.hide()
        makingLeft = 0f
        isBeingMade = false
        activeSteadyTris = 0; activeDrawCalls = 0
        walkOffset = Vector3.ZERO
        walkYawDeg = 0f
        onSummit = false
        if (rimShift[0] != 0f || rimShift[1] != 0f) {
            rimShift = floatArrayOf(0f, 0f)
            rootEntity.components[TransformComponent::class.java]?.setPosition(Vector3(0f, 0f, 0f))
        }
        redraw()
    }

    /** [handover] runs from 0 to 1 while the next world takes over. [worldGather] pulls returning world toward the paper sheet (IW-82). */
    fun applyState(
        bloomProgress: Float,
        worldOpacity: Float,
        swellScaleZ: Float,
        handover: Float = 0f,
        inColour: Boolean = false,
        worldGather: Float = 0f,
        // The frame loop places the sculpture after both the transition and the motion have advanced.
        deferPlacement: Boolean = false,
    ) {
        if (!environment.isReady) return
        val w = worldOpacity.coerceIn(0f, 1f)
        val p = bloomProgress.coerceIn(0f, 1f)
        val g = worldGather.coerceIn(0f, 1f)
        val h = if (next == null) 0f else handover.coerceIn(0f, 1f)
        val shouldShow = w > 0.005f
        if (shouldShow != worldVisible || abs(g - lastGather) > 0.004f) {
            worldVisible = shouldShow
            lastGather = g
            val s = if (!shouldShow) 0.0001f else (1f - 0.84f * g).coerceAtLeast(0.08f)
            val gx = (walkOffset.x + rimShift[0]) * (1f - g)
            val gy = walkOffset.y * (1f - g) + 1.45f * g
            val gz = (walkOffset.z + rimShift[1]) * (1f - g) + 4.4f * g
            PaintedBatchRenderer.setTransform(
                rootEntity,
                pos = Vector3(gx, gy, gz),
                eulerDeg = EulerAngles(0f, -walkYawDeg, 0f),
                scale = Vector3(s),
            )
        }
        if (!shouldShow) {
            standing?.letPetalsFall(false)
            lastWorldOpacity = w; lastBloomProgress = p; return
        }

        if (h == 0f) standing?.swell(swellScaleZ)
        if (abs(p - lastBloomProgress) < 0.002f && abs(w - lastWorldOpacity) < 0.002f && h == lastHandover) {
            if (!deferPlacement) standing?.placeSculpture()
            return
        }
        lastBloomProgress = p; lastWorldOpacity = w; lastHandover = h
        colourChange = inColour && h > 0f

        environment.apply(p, w, standing?.ground, h, next?.ground, inColour)
        if (h == 0f) {
            standing?.apply(p, w)
        } else if (inColour) {
            standing?.let { old -> next?.standWhere(old) }
            standing?.leaveInColour(h, p, w)
            next?.arriveInColour(h, p, w)
        } else {
            standing?.leave(h, w, swellScaleZ)
            next?.arrive(h, w, swellScaleZ)
        }

        if (!deferPlacement) {
            standing?.placeSculpture()
            if (h > 0f) next?.placeSculpture()
        }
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
        making.accumulateDrawn(addIfVisible)
        if (lastHandover > 0f) next?.accumulateDrawn(addIfVisible)
        return tris to calls
    }

    /** Debug walk offset and view yaw applied to [rootEntity] so picture and head override move together (IW-47/IW-51). */
    private var walkOffset = Vector3.ZERO
    private var walkYawDeg = 0f

    /** Sets the world-root translation that mimics the person walking in debug builds (unused in release). */
    fun setWalkOffset(x: Float, y: Float, z: Float) = setWalkView(x, y, z, 0f)

    /** Sets the world-root translation and yaw so the viewer stands at `(x, y, z)` looking along `yawDeg` (IW-51). */
    fun setWalkView(x: Float, y: Float, z: Float, yawDeg: Float, downDeg: Float = 0f) {
        walkYawDeg = yawDeg
        val rad = (-yawDeg) * (PI.toFloat() / 180f)
        val c = cos(rad); val s = sin(rad)
        val rx = x * c + z * s
        val rz = -x * s + z * c
        // Looking down turns the world up about the eyes, which stay where the stage has them.
        val d = downDeg * (PI.toFloat() / 180f)
        // The stage has the eyes 1.65 m over its origin.
        val dy = y - 1.65f
        walkOffset = if (downDeg == 0f) Vector3(rx, y, rz)
        else Vector3(rx, 1.65f + dy * cos(d) - rz * sin(d), dy * sin(d) + rz * cos(d))
        PaintedBatchRenderer.setTransform(
            rootEntity,
            pos = walkOffset,
            eulerDeg = if (downDeg == 0f) EulerAngles(0f, -yawDeg, 0f) else turnThenTilt(-yawDeg, downDeg),
            scale = if (worldVisible) Vector3.ONE else Vector3(0.0001f),
        )
    }

    /** A turn by [yawDeg] and then a tilt by [downDeg] about the stage's side, as the engine's angles (yaw outermost). */
    private fun turnThenTilt(yawDeg: Float, downDeg: Float): EulerAngles {
        val a = yawDeg * (PI.toFloat() / 180f); val d = downDeg * (PI.toFloat() / 180f)
        val deg = 180f / PI.toFloat()
        return EulerAngles(
            kotlin.math.asin(sin(d) * cos(a)) * deg,
            kotlin.math.atan2(sin(a), cos(d) * cos(a)) * deg,
            kotlin.math.atan2(sin(d) * sin(a), cos(d)) * deg,
        )
    }

    /** Current subject position in this world's local metres (origin when still). */
    fun subjectPlace(): Vec3 {
        val p = standing?.creaturePlace()
        return if (p == null) Vec3(0f, 0f, 0f) else Vec3(p.x, p.y, p.z)
    }

    /** Lets the story of the visit see the being of the world that stands. */
    fun tellStory(visit: VisitStory) {
        standing?.takeIf { worldVisible }?.tellStory(visit)
    }

    /** True once the being has gone to its place and had its first show. */
    fun subjectSettled(): Boolean = standing?.settled ?: true

    /**
     * Where the standing being is over the floor and how far it reaches (stage x, z, radius), and where it has a head
     * also that head's x, height, z and radius.
     */
    fun subjectStageSpan(): FloatArray? {
        val world = standing?.takeIf { worldVisible } ?: return null
        val body = world.bodyPlace()
        val at = world.root.convertPositionTo(Vector3(body[0], 0f, body[1]), null) ?: return null
        val span = floatArrayOf(at.x, at.z, body[2])
        val head = world.headPlace() ?: return span
        val h = world.root.convertPositionTo(Vector3(head[0], head[1], head[2]), null) ?: return span
        return span + floatArrayOf(h.x, h.y, h.z, head[3])
    }

    /** Read-only live body & foot snapshot for debug telemetry (null when no world stands). */
    fun debugBodySnapshot(): DebugBodySnapshot? = standing?.debugBodySnapshot()

    /**
     * Everything that moves by itself while the world stands.
     * [head] gives the person's head in world-local metres, for the creature's turn.
     * While [waitingInk] is true the own world breathes in pure ink with zero reactions to the person (IW-49).
     */
    fun animate(
        timeSec: Float,
        head: FloatArray? = null,
        waitingInk: Boolean = false,
        makingElapsedSec: Float = 0f,
    ) {
        lastHead = head
        environment.nearGround.advance(timeSec)
        environment.advanceClouds(timeSec)
        if (lastWorldOpacity <= 0.01f) {
            touch.setStanding(false)
            standing?.setTouchActive(false)
            standing?.placeSculpture()
            return
        }
        val inHandover = lastHandover > 0f
        if (waitingInk || (inHandover && !colourChange)) {
            val weight = if (inHandover) WorldInMaking.gather(lastHandover) else 1f
            standing?.applyMaking(makingElapsedSec, weight, inHandover)
            making.advance(makingElapsedSec, weight * lastWorldOpacity)
            makingLeft = weight; madeAt = makingElapsedSec
            if (!inHandover) {
                // Sky and ground come with their step; until then there is the paper.
                environment.unmade(WorldInMaking.groundShare(makingElapsedSec), WorldInMaking.skyShare(makingElapsedSec), lastWorldOpacity)
                isBeingMade = true
            } else if (isBeingMade) {
                isBeingMade = false
            }
        } else {
            if (isBeingMade) { isBeingMade = false; redraw() }
            // Its own shapes go out in a second and not at once.
            makingLeft = (makingLeft - FADE_STEP).coerceAtLeast(0f)
            making.advance(madeAt, makingLeft * lastWorldOpacity)
            // A world on its way back to the sheet brings nothing new out of the mist.
            standing?.applyMaking(0f, 0f, inHandover = lastGather > 0f)
        }
        val standsStill = worldStands() && !waitingInk
        touch.setStanding(standsStill)
        standing?.setTouchActive(standsStill)
        if (standsStill) touch.settle(timeSec)
        standing?.animate(timeSec, touch.active.takeIf { standsStill }, if (waitingInk) null else head, suppressReactions = waitingInk)
        standing?.placeSculpture()
        if (inHandover) {
            next?.animate(timeSec, suppressReactions = true)
            next?.placeSculpture()
        }
    }

    /** True while a touch is being answered or the person is within arm's reach of the subject. */
    fun isPlayedWith(): Boolean =
        touch.active != null || lastHead?.let { standing?.withinReach(it) } == true

    /** True only while one world stands whole and still: full bloom and opacity, no handover and no next world. */
    private fun worldStands(): Boolean =
        standing != null && next == null && lastHandover == 0f && lastBloomProgress >= 0.995f && lastWorldOpacity >= 0.995f

    /**
     * Reports a tap on [entity] at ([wx], [wy], [wz]) in this world's local metres (IW-16A). If the hit position could not
     * be converted (null), skips a seabed touch (whose bubbles depend on the exact place) and falls back to the target
     * centre for other targets. Taken only while the world stands and no reaction still runs.
     */
    fun reportTouch(entity: Entity?, wx: Float?, wy: Float?, wz: Float?, timeSec: Float): String? {
        if (!worldStands()) return null
        val target = standing?.touchTargetOf(entity) ?: return null
        if (wx == null || wy == null || wz == null) {
            if (target.kind == dev.inkweaver.app.touch.TouchKind.SEABED) return null
            standing?.tapped(target, target.x, target.y, target.z, timeSec)
            return touch.report(target, target.x, target.y, target.z, timeSec)?.target?.kind?.name
        }
        standing?.tapped(target, wx, wy, wz, timeSec)
        return touch.report(target, wx, wy, wz, timeSec)?.target?.kind?.name
    }

    /** The SDK's current pointer hit in world-local metres, while the world is available to play with. */
    internal fun pointAt(hit: Vector3?) {
        if (worldStands()) standing?.pointAt(hit)
    }

    internal fun stroke(hit: Vector3, timeSec: Float): Boolean = worldStands() && standing?.stroke(hit, timeSec) == true

    fun setOrbitView(orbitDeg: Float, lookAway: Boolean) {
        if (lookAway) {
            PaintedBatchRenderer.setTransform(rootEntity, walkOffset, EulerAngles(0f, 180f, 0f), Vector3.ONE)
            return
        }
        if (orbitDeg == 0f) {
            PaintedBatchRenderer.setTransform(rootEntity, walkOffset, EulerAngles(0f, 0f, 0f), Vector3.ONE)
            return
        }
        val rad = orbitDeg * (PI.toFloat() / 180f)
        val qz = kitOriginOffset.z
        PaintedBatchRenderer.setTransform(rootEntity, Vector3(walkOffset.x - qz * sin(rad), walkOffset.y, walkOffset.z + qz * (1f - cos(rad))), EulerAngles(0f, orbitDeg, 0f), Vector3.ONE)
    }

    fun release() {
        releaseDynamicWorld()
        making.release()
        environment.release()
        paperPlace.release()
        worldVisible = false
        rootEntity.destroy(true)
    }
}
