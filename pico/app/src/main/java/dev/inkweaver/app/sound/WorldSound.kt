package dev.inkweaver.app.sound

import android.util.Log
import com.pico.spatial.core.ecs.AmbientAudioComponent
import com.pico.spatial.core.ecs.ChannelAudioComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.LoadType
import com.pico.spatial.core.ecs.ObjectAudioComponent
import com.pico.spatial.core.ecs.audio.AmbientOrientationMode
import com.pico.spatial.core.ecs.audio.AudioGroupResourcePlayMode
import com.pico.spatial.core.ecs.audio.AudioInterpolatorType
import com.pico.spatial.core.ecs.audio.AudioPlayerController
import com.pico.spatial.core.ecs.audio.Directivity
import com.pico.spatial.core.ecs.audio.DistanceAttenuationMode
import com.pico.spatial.core.ecs.resource.AudioAsset
import com.pico.spatial.core.ecs.resource.AudioGroupResource
import com.pico.spatial.core.ecs.resource.AudioResource
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.content.Vec3
import dev.inkweaver.app.paint.PaintedBatchRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "InkweaverSound"

/**
 * Converts a [PointSound] from `PaintedWorld` coordinates (where the sculpture is at the origin and
 * the listener begins at `(0, 0, +7)`) into stage coordinates using the world's placement offset
 * (`kitOriginOffset` in `WorldSceneController`, `(0, 0, -7)`).
 */
internal fun planPointToStage(point: PointSound, worldOriginOffset: Vec3): Vec3 = Vec3(
    x = point.x + worldOriginOffset.x,
    y = point.y + worldOriginOffset.y,
    z = point.z + worldOriginOffset.z,
)

/** Thin handle over a loaded SDK audio resource or group so unit tests run without native calls. */
internal interface SoundAssetHandle {
    val label: String
    fun close()
}

/** Thin handle over an SDK `AudioPlayerController`. */
internal interface SoundControllerHandle {
    val isPlaying: Boolean
    fun setLoop(loop: Boolean)
    fun setVolume(volume: Float)
    fun fade(targetVolume: Float, durationMs: Long)
    fun play()
    fun pause()
    fun resume()
    fun stop()
    fun close()
}

/** Thin handle over a sound-emitting SDK entity. */
internal interface SoundEntityHandle {
    fun setPosition(pos: Vec3)
    fun setComponentVolume(volume: Float)
    fun prepare(asset: SoundAssetHandle): SoundControllerHandle?
    fun destroy()
}

/** Abstracts all PICO Spatial SDK audio calls so [WorldSound] stays testable on the JVM. */
internal interface SoundBackend {
    fun loadAsset(name: String, assetPath: String): SoundAssetHandle
    fun createGroup(name: String, members: List<SoundAssetHandle>): SoundAssetHandle
    fun createAmbientEntity(name: String): SoundEntityHandle
    fun createPointEntity(name: String, pos: Vec3, gain: Float): SoundEntityHandle
    fun createEventEntity(name: String): SoundEntityHandle
    fun attachToStage(entity: SoundEntityHandle) {}
    fun attachToWorld(entity: SoundEntityHandle) {}
    fun logInfo(message: String)
    fun logWarn(message: String)
}

/**
 * Single owner of every `AudioResource`, `AudioGroupResource`, `AudioPlayerController`, and sound
 * entity in the app. Nothing else in Inkweaver touches SDK audio APIs.
 *
 * Resource loading runs off the main thread in [preload] after shared picture assets are ready;
 * playback control, fades (via `AudioPlayerController.fade`), and release run on the main thread.
 */
class WorldSound internal constructor(
    private val worldOriginOffset: Vec3,
    private val backend: SoundBackend,
) {
    /** Creates a [WorldSound] backed by the PICO Spatial SDK. */
    constructor(worldOriginOffset: Vec3) : this(worldOriginOffset, PicoSoundBackend())

    private class LoadedAssets(
        val ambient: Map<AmbientLoop, SoundAssetHandle>,
        val points: Map<PointFile, SoundAssetHandle>,
        val events: Map<SoundEvent, SoundAssetHandle>,
        val allResources: List<SoundAssetHandle>,
    )

    private class ActiveLoop<K>(
        val key: K,
        val entity: SoundEntityHandle,
        val controller: SoundControllerHandle,
        val isPoint: Boolean,
        val ownsEntity: Boolean,
    )

    private class FadingLoop(
        val label: String,
        val key: Any,
        val controller: SoundControllerHandle,
        val entity: SoundEntityHandle?,
        val ownsEntity: Boolean,
        var remainingSec: Float,
    )

    private val ambientResources = HashMap<AmbientLoop, SoundAssetHandle>()
    private val pointResources = HashMap<PointFile, SoundAssetHandle>()
    private val eventResources = HashMap<SoundEvent, SoundAssetHandle>()
    private val ownedResources = ArrayList<SoundAssetHandle>()

    private var ambientEntity: SoundEntityHandle? = null
    private var eventEntity: SoundEntityHandle? = null
    private val eventControllers = HashMap<SoundEvent, SoundControllerHandle>()

    private var activeAmbient: ActiveLoop<AmbientLoop>? = null
    private val activePoints = HashMap<PointFile, ActiveLoop<PointFile>>()
    private val fadingOut = ArrayList<FadingLoop>()

    private var pendingPlan: SoundPlan? = null
    private var activePlan: SoundPlan? = null

    private var preloadStarted = false
    private var loaded = false
    private var released = false
    private var foreground = true

    /** Diagnostic counts for lifecycle tests and emulator logs. */
    val openResourceCount: Int get() = ownedResources.size
    val openControllerCount: Int
        get() = (if (activeAmbient != null) 1 else 0) + activePoints.size + fadingOut.size + eventControllers.size
    val isLoaded: Boolean get() = loaded
    val activeAmbientLoop: AmbientLoop? get() = activeAmbient?.key
    val activePointFiles: Set<PointFile> get() = activePoints.keys.toSet()

    /** Attaches sound entities: ambient & events to stage root, point sources to the world root. */
    fun attachTo(addStageChild: (Entity) -> Unit, addWorldChild: (Entity) -> Unit) {
        val pico = backend as? PicoSoundBackend ?: return
        pico.attachCallbacks(addStageChild, addWorldChild)
        ambientEntity?.let(backend::attachToStage)
        eventEntity?.let(backend::attachToStage)
        for (p in activePoints.values) backend.attachToWorld(p.entity)
    }

    /** Loads all audio files in the background after shared picture assets finish uploading. */
    suspend fun preload() {
        if (preloadStarted || released) return
        preloadStarted = true
        val built = withContext(Dispatchers.IO) { loadAllAssets() }
        withContext(Dispatchers.Main.immediate) {
            if (released) {
                built.allResources.forEach { closeSafely(it) }
                return@withContext
            }
            applyLoaded(built)
        }
    }

    /** Synchronous preload helper for unit tests running with a fake [SoundBackend]. */
    internal fun preloadNow() {
        if (preloadStarted || released) return
        preloadStarted = true
        applyLoaded(loadAllAssets())
    }

    private fun loadAllAssets(): LoadedAssets {
        val all = ArrayList<SoundAssetHandle>()
        val ambient = HashMap<AmbientLoop, SoundAssetHandle>()
        for (loop in AmbientLoop.entries) {
            if (loop.silent) continue
            tryLoad("amb_${loop.name.lowercase()}", "asset://${loop.file}")?.let {
                ambient[loop] = it
                all += it
            }
        }
        val points = HashMap<PointFile, SoundAssetHandle>()
        for (pf in PointFile.entries) {
            tryLoad("pt_${pf.name.lowercase()}", "asset://${pf.file}")?.let {
                points[pf] = it
                all += it
            }
        }
        val events = HashMap<SoundEvent, SoundAssetHandle>()
        for (ev in SoundEvent.entries) {
            if (ev.files.size == 1) {
                tryLoad("ev_${ev.name.lowercase()}", "asset://${ev.file}")?.let {
                    events[ev] = it
                    all += it
                }
            } else {
                val members = ArrayList<SoundAssetHandle>(ev.files.size)
                for ((idx, f) in ev.files.withIndex()) {
                    tryLoad("ev_${ev.name.lowercase()}_$idx", "asset://$f")?.let {
                        members += it
                        all += it
                    }
                }
                if (members.isNotEmpty()) {
                    tryCreateGroup("grp_${ev.name.lowercase()}", members)?.let {
                        events[ev] = it
                        all += it
                    }
                }
            }
        }
        return LoadedAssets(ambient, points, events, all)
    }

    private fun applyLoaded(built: LoadedAssets) {
        ambientResources.putAll(built.ambient)
        pointResources.putAll(built.points)
        eventResources.putAll(built.events)
        ownedResources.addAll(built.allResources)
        loaded = true
        backend.logInfo(
            "sound_preloaded resources=${ownedResources.size} ambient=${ambientResources.size} " +
                "points=${pointResources.size} events=${eventResources.size}",
        )
    }

    /** Called when Enter starts. Clears any previous world audio and plays [SoundEvent.ENTER]. */
    fun onEnter(plan: SoundPlan? = null) {
        if (released) return
        silenceWorld()
        pendingPlan = plan
        play(SoundEvent.ENTER)
    }

    /** Updates the plan for the entering world before bloom starts. */
    fun setPlan(plan: SoundPlan) {
        if (released) return
        if (activePlan == null) pendingPlan = plan
    }

    /** Called when the timeline moves from `SWELL_AND_HOLD` into `BLOOMING`. */
    fun onBloom() {
        if (released) return
        val plan = pendingPlan ?: return
        pendingPlan = null
        activePlan = plan
        if (!foreground) return
        startAmbient(plan.ambient, SoundTuning.AMBIENT_FADE_IN_MS)
        for (p in plan.points) {
            startPoint(p, SoundTuning.POINT_FADE_IN_MS)
        }
        play(SoundEvent.BLOOM)
    }

    /**
     * Called when `AiCompletion` commits the second world. Keeps the same ambient loop running
     * without a break; cross-fades when the loop changes.
     */
    fun onWorldCommitted(newPlan: SoundPlan) {
        if (released) return
        if (activePlan == null) {
            pendingPlan = newPlan
            return
        }
        val oldPlan = activePlan
        activePlan = newPlan
        if (!foreground) {
            retireWorldLoops()
            return
        }

        // Ambient loop: keep playing unbroken if unchanged, otherwise cross-fade.
        val currentAmb = activeAmbient
        if (currentAmb?.key != newPlan.ambient) {
            if (currentAmb != null) {
                fadeOutAndQueue(
                    label = "amb_${currentAmb.key.name.lowercase()}",
                    key = currentAmb.key,
                    controller = currentAmb.controller,
                    entity = null,
                    ownsEntity = false,
                    durationMs = SoundTuning.CROSSFADE_MS,
                )
                activeAmbient = null
            }
            startAmbient(newPlan.ambient, SoundTuning.CROSSFADE_MS)
        } else {
            backend.logInfo("sound_keep label=amb_${currentAmb.key.name.lowercase()} ${counts()}")
        }

        // Point sounds: keep matching files alive at their new position and gain; cross-fade others.
        val nextByFile = newPlan.points.associateBy { it.file }
        val toRemove = activePoints.keys.filter { it !in nextByFile }
        for (file in toRemove) {
            val old = activePoints.remove(file) ?: continue
            fadeOutAndQueue(
                label = "pt_${file.name.lowercase()}",
                key = file,
                controller = old.controller,
                entity = old.entity,
                ownsEntity = old.ownsEntity,
                durationMs = SoundTuning.CROSSFADE_MS,
            )
        }
        for (point in newPlan.points) {
            val existing = activePoints[point.file]
            if (existing != null) {
                existing.entity.setPosition(planPointToStage(point, worldOriginOffset))
                existing.entity.setComponentVolume(point.gain.coerceIn(0f, 1f))
                backend.logInfo("sound_move label=pt_${point.file.name.lowercase()} ${counts()}")
            } else {
                startPoint(point, SoundTuning.CROSSFADE_MS)
            }
        }
        if (oldPlan?.ambient != newPlan.ambient) {
            backend.logInfo("sound_crossfade from=${oldPlan?.ambient} to=${newPlan.ambient} ${counts()}")
        }
    }

    /** Called when Return begins from any active phase. Fades out world loops and plays [SoundEvent.RETURN]. */
    fun onReturn() {
        if (released) return
        pendingPlan = null
        activePlan = null
        activeAmbient?.let {
            fadeOutAndQueue(
                label = "amb_${it.key.name.lowercase()}",
                key = it.key,
                controller = it.controller,
                entity = null,
                ownsEntity = false,
                durationMs = SoundTuning.AMBIENT_FADE_OUT_MS,
            )
            activeAmbient = null
        }
        val pts = activePoints.values.toList()
        activePoints.clear()
        for (p in pts) {
            fadeOutAndQueue(
                label = "pt_${p.key.name.lowercase()}",
                key = p.key,
                controller = p.controller,
                entity = p.entity,
                ownsEntity = p.ownsEntity,
                durationMs = SoundTuning.POINT_FADE_OUT_MS,
            )
        }
        play(SoundEvent.RETURN)
    }

    /** Called on Reset from any phase. Silences everything immediately with no lingering sounds. */
    fun onReset() {
        if (released) return
        silenceWorld()
        stopAllEvents()
    }

    /** Plays any one-shot [SoundEvent] through `ChannelAudioComponent`. Brush never overlaps itself. */
    fun play(event: SoundEvent) {
        if (released || !foreground || !loaded) return
        val asset = eventResources[event] ?: return
        val entity = eventEntity ?: backend.createEventEntity("InkweaverSoundEvents").also {
            eventEntity = it
            backend.attachToStage(it)
        }
        val controller = eventControllers[event] ?: entity.prepare(asset)?.also {
            eventControllers[event] = it
        } ?: run {
            backend.logWarn("sound_prepare_failed label=ev_${event.name.lowercase()}")
            return
        }
        // Stop any prior playback so the same event (including BRUSH) never plays twice at once.
        if (controller.isPlaying) controller.stop()
        controller.setLoop(false)
        controller.setVolume(SoundTuning.eventVolume(event).coerceIn(0f, 1f))
        controller.play()
        backend.logInfo("sound_start label=ev_${event.name.lowercase()} ${counts()}")
    }

    /** Advances cleanup timers for controllers fading out after a cross-fade or Return. */
    fun tick(dtSec: Float) {
        if (released || fadingOut.isEmpty()) return
        val dt = dtSec.coerceAtLeast(0f)
        var i = fadingOut.size - 1
        while (i >= 0) {
            val f = fadingOut[i]
            f.remainingSec -= dt
            if (f.remainingSec <= 0f) {
                fadingOut.removeAt(i)
                retire(f.label, f.controller, f.entity, f.ownsEntity)
            }
            i--
        }
    }

    /** Keeps the app silent while in the background and restores active world loops on resume. */
    fun setForeground(isForeground: Boolean) {
        if (released || foreground == isForeground) return
        foreground = isForeground
        if (!isForeground) {
            activeAmbient?.controller?.pause()
            for (p in activePoints.values) p.controller.pause()
            stopFadingOut()
            stopAllEvents()
            backend.logInfo("sound_pause ${counts()}")
        } else {
            val plan = activePlan
            if (plan != null) {
                if (activeAmbient != null) {
                    activeAmbient?.controller?.resume()
                } else {
                    startAmbient(plan.ambient, SoundTuning.AMBIENT_FADE_IN_MS)
                }
                if (activePoints.isNotEmpty()) {
                    for (p in activePoints.values) p.controller.resume()
                } else {
                    for (pt in plan.points) startPoint(pt, SoundTuning.POINT_FADE_IN_MS)
                }
            }
            backend.logInfo("sound_resume ${counts()}")
        }
    }

    /** Immediately stops and closes all active and fading world loop controllers. */
    fun silenceWorld() {
        pendingPlan = null
        activePlan = null
        retireWorldLoops()
    }

    private fun retireWorldLoops() {
        activeAmbient?.let {
            activeAmbient = null
            retire("amb_${it.key.name.lowercase()}", it.controller, null, false)
        }
        val pts = activePoints.values.toList()
        activePoints.clear()
        for (p in pts) {
            retire("pt_${p.key.name.lowercase()}", p.controller, p.entity, p.ownsEntity)
        }
        stopFadingOut()
    }

    /** Releases every controller, resource, and sound entity exactly once. Idempotent. */
    fun release() {
        if (released) return
        released = true
        silenceWorld()
        val evs = eventControllers.entries.toList()
        eventControllers.clear()
        for ((ev, ctrl) in evs) {
            stopAndClose("ev_${ev.name.lowercase()}", ctrl)
        }
        val resources = ownedResources.toList()
        ownedResources.clear()
        ambientResources.clear()
        pointResources.clear()
        eventResources.clear()
        for (res in resources.asReversed()) {
            closeSafely(res)
        }
        ambientEntity?.destroy(); ambientEntity = null
        eventEntity?.destroy(); eventEntity = null
        backend.logInfo("sound_release ${counts()}")
    }

    private fun startAmbient(loop: AmbientLoop, fadeInMs: Long) {
        if (loop.silent) return
        cancelFadingFor(loop)
        val asset = ambientResources[loop] ?: return
        val entity = ambientEntity ?: backend.createAmbientEntity("InkweaverSoundAmbient").also {
            ambientEntity = it
            backend.attachToStage(it)
        }
        val ctrl = entity.prepare(asset) ?: run {
            backend.logWarn("sound_prepare_failed label=amb_${loop.name.lowercase()}")
            return
        }
        ctrl.setLoop(true)
        ctrl.setVolume(0f)
        ctrl.play()
        ctrl.fade(SoundTuning.AMBIENT_VOLUME.coerceIn(0f, 1f), fadeInMs)
        activeAmbient = ActiveLoop(loop, entity, ctrl, isPoint = false, ownsEntity = false)
        backend.logInfo("sound_start label=amb_${loop.name.lowercase()} fade_ms=$fadeInMs ${counts()}")
    }

    private fun startPoint(point: PointSound, fadeInMs: Long) {
        cancelFadingFor(point.file)
        val asset = pointResources[point.file] ?: return
        val stagePos = planPointToStage(point, worldOriginOffset)
        val gain = point.gain.coerceIn(0f, 1f)
        val entity = backend.createPointEntity("InkweaverSoundPt_${point.file.name}", stagePos, gain)
        backend.attachToWorld(entity)
        val ctrl = entity.prepare(asset) ?: run {
            entity.destroy()
            backend.logWarn("sound_prepare_failed label=pt_${point.file.name.lowercase()}")
            return
        }
        ctrl.setLoop(true)
        ctrl.setVolume(0f)
        ctrl.play()
        ctrl.fade(SoundTuning.POINT_MASTER_GAIN.coerceIn(0f, 1f), fadeInMs)
        activePoints[point.file] = ActiveLoop(point.file, entity, ctrl, isPoint = true, ownsEntity = true)
        backend.logInfo("sound_start label=pt_${point.file.name.lowercase()} gain=$gain fade_ms=$fadeInMs ${counts()}")
    }

    private fun fadeOutAndQueue(
        label: String,
        key: Any,
        controller: SoundControllerHandle,
        entity: SoundEntityHandle?,
        ownsEntity: Boolean,
        durationMs: Long,
    ) {
        if (durationMs <= 0L) {
            retire(label, controller, entity, ownsEntity)
            return
        }
        controller.fade(0f, durationMs)
        fadingOut += FadingLoop(label, key, controller, entity, ownsEntity, durationMs / 1000f)
        backend.logInfo("sound_fade_out label=$label fade_ms=$durationMs ${counts()}")
    }

    /** Retires any still-fading controller for [key] so each `AudioResource` keeps at most one controller. */
    private fun cancelFadingFor(key: Any) {
        var i = fadingOut.size - 1
        while (i >= 0) {
            val f = fadingOut[i]
            if (f.key == key) {
                fadingOut.removeAt(i)
                retire(f.label, f.controller, f.entity, f.ownsEntity)
            }
            i--
        }
    }

    private fun stopFadingOut() {
        val pending = fadingOut.toList()
        fadingOut.clear()
        for (f in pending) {
            retire(f.label, f.controller, f.entity, f.ownsEntity)
        }
    }

    private fun stopAllEvents() {
        for ((ev, ctrl) in eventControllers) {
            if (ctrl.isPlaying) {
                ctrl.stop()
                backend.logInfo("sound_stop label=ev_${ev.name.lowercase()} ${counts()}")
            }
        }
    }

    private fun retire(label: String, controller: SoundControllerHandle, entity: SoundEntityHandle?, ownsEntity: Boolean) {
        stopAndClose(label, controller)
        if (ownsEntity) entity?.destroy()
    }

    private fun stopAndClose(label: String, controller: SoundControllerHandle) {
        runCatching { controller.stop() }
        backend.logInfo("sound_stop label=$label")
        runCatching { controller.close() }
        backend.logInfo("sound_close label=$label ${counts()}")
    }

    private fun tryLoad(name: String, assetPath: String): SoundAssetHandle? = try {
        backend.loadAsset(name, assetPath)
    } catch (t: Throwable) {
        backend.logWarn("sound_load_failed file=$assetPath reason=${t.message ?: t.javaClass.simpleName}")
        null
    }

    private fun tryCreateGroup(name: String, members: List<SoundAssetHandle>): SoundAssetHandle? = try {
        backend.createGroup(name, members)
    } catch (t: Throwable) {
        backend.logWarn("sound_group_failed name=$name reason=${t.message ?: t.javaClass.simpleName}")
        null
    }

    private fun closeSafely(asset: SoundAssetHandle) {
        runCatching { asset.close() }
        backend.logInfo("sound_close_res label=${asset.label}")
    }

    private fun counts(): String = "open_controllers=$openControllerCount open_resources=$openResourceCount"
}

/** PICO Spatial SDK implementation kept private inside [WorldSound.kt] so nothing else imports SDK audio. */
private class PicoSoundBackend : SoundBackend {
    private var addStage: ((Entity) -> Unit)? = null
    private var addWorld: ((Entity) -> Unit)? = null

    fun attachCallbacks(stage: (Entity) -> Unit, world: (Entity) -> Unit) {
        addStage = stage
        addWorld = world
    }

    override fun loadAsset(name: String, assetPath: String): SoundAssetHandle {
        val res = AudioResource.load(name = name, path = assetPath, loadType = LoadType.FROM_ASSETS)
        return PicoAssetHandle(name, res)
    }

    override fun createGroup(name: String, members: List<SoundAssetHandle>): SoundAssetHandle {
        val resources = members.mapNotNull { (it as? PicoAssetHandle)?.asset as? AudioResource }
        val group = AudioGroupResource(name, resources, AudioGroupResourcePlayMode.RANDOM)
        return PicoAssetHandle(name, group)
    }

    override fun createAmbientEntity(name: String): SoundEntityHandle {
        val entity = Entity().apply {
            setName(name)
            components[AmbientAudioComponent::class.java] = AmbientAudioComponent(
                volume = 1f,
                ambientOrientationMode = AmbientOrientationMode.ORIENTATION_ONLY,
            )
        }
        return PicoEntityHandle(entity, isPoint = false)
    }

    override fun createPointEntity(name: String, pos: Vec3, gain: Float): SoundEntityHandle {
        val entity = Entity().apply {
            setName(name)
            PaintedBatchRenderer.setTransform(this, pos = Vector3(pos.x, pos.y, pos.z))
            components[ObjectAudioComponent::class.java] = ObjectAudioComponent(
                volume = gain.coerceIn(0f, 1f),
                directivity = Directivity(
                    pattern = SoundTuning.POINT_DIRECTIVITY_PATTERN,
                    sharpness = SoundTuning.POINT_DIRECTIVITY_SHARPNESS,
                ),
                distanceAttenuationMode = DistanceAttenuationMode.INVERSE_SQUARED,
                reverbVolume = SoundTuning.POINT_REVERB_VOLUME,
            )
        }
        return PicoEntityHandle(entity, isPoint = true)
    }

    override fun createEventEntity(name: String): SoundEntityHandle {
        val entity = Entity().apply {
            setName(name)
            components[ChannelAudioComponent::class.java] = ChannelAudioComponent(volume = 1f)
        }
        return PicoEntityHandle(entity, isPoint = false)
    }

    override fun attachToStage(entity: SoundEntityHandle) {
        val ent = (entity as? PicoEntityHandle)?.entity ?: return
        addStage?.invoke(ent)
    }

    override fun attachToWorld(entity: SoundEntityHandle) {
        val ent = (entity as? PicoEntityHandle)?.entity ?: return
        addWorld?.invoke(ent)
    }

    override fun logInfo(message: String) {
        Log.i(TAG, message)
    }

    override fun logWarn(message: String) {
        Log.w(TAG, message)
    }
}

private class PicoAssetHandle(override val label: String, val asset: AudioAsset) : SoundAssetHandle {
    override fun close() {
        asset.close()
    }
}

private class PicoControllerHandle(private val ctrl: AudioPlayerController) : SoundControllerHandle {
    override val isPlaying: Boolean get() = ctrl.isPlaying()
    override fun setLoop(loop: Boolean) { ctrl.setLoop(loop) }
    override fun setVolume(volume: Float) { ctrl.setVolume(volume.coerceIn(0f, 1f)) }
    override fun fade(targetVolume: Float, durationMs: Long) {
        ctrl.fade(targetVolume.coerceIn(0f, 1f), durationMs, AudioInterpolatorType.CUBIC)
    }
    override fun play() { ctrl.play() }
    override fun pause() { ctrl.pause() }
    override fun resume() { ctrl.resume() }
    override fun stop() { ctrl.stop() }
    override fun close() { ctrl.close() }
}

private class PicoEntityHandle(val entity: Entity, private val isPoint: Boolean) : SoundEntityHandle {
    override fun setPosition(pos: Vec3) {
        PaintedBatchRenderer.setTransform(entity, pos = Vector3(pos.x, pos.y, pos.z))
    }

    override fun setComponentVolume(volume: Float) {
        if (isPoint) {
            entity.components[ObjectAudioComponent::class.java]?.volume = volume.coerceIn(0f, 1f)
        }
    }

    override fun prepare(asset: SoundAssetHandle): SoundControllerHandle? {
        val audioAsset = (asset as? PicoAssetHandle)?.asset ?: return null
        return runCatching { PicoControllerHandle(entity.prepareAudio(audioAsset)) }.getOrNull()
    }

    override fun destroy() {
        runCatching { entity.destroy(true) }
    }
}
