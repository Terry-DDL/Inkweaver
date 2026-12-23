package dev.inkweaver.app.sound

import com.pico.spatial.core.ecs.Entity
import dev.inkweaver.app.content.Vec3
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

/**
 * Single owner of every sound asset, controller, and entity in the app.
 *
 * Resource loading runs off the main thread in [preload] after shared picture assets are ready;
 * playback control, SDK fades (`AudioPlayerController.fade`), and release run on the main thread.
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
        backend.setAttachCallbacks(addStageChild, addWorldChild)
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
                built.allResources.asReversed().forEach { closeSafely(it) }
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
        // If the world bloomed before loading finished, start its loops now.
        val plan = activePlan
        if (plan != null && foreground) {
            startMissingWorldLoops(plan)
        }
    }

    /** Called when Enter starts. Clears any previous world audio and plays [SoundEvent.ENTER]. */
    fun onEnter() {
        if (released) return
        silenceWorld()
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
        startMissingWorldLoops(plan)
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

    /** Called when Return (or Reset) begins from any active phase. Fades out loops and plays [SoundEvent.RETURN]. */
    fun onReturn() {
        if (released) return
        pendingPlan = null
        activePlan = null
        activeAmbient?.let {
            backend.logInfo("sound_vol label=amb_${it.key.name.lowercase()} vol=${it.controller.volume} target=${SoundTuning.AMBIENT_VOLUME}")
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
            backend.logInfo("sound_vol label=pt_${p.key.name.lowercase()} vol=${p.controller.volume} target=${SoundTuning.POINT_MASTER_GAIN}")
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
                activeAmbient?.controller?.resume()
                for (p in activePoints.values) p.controller.resume()
                startMissingWorldLoops(plan)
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

    private fun startMissingWorldLoops(plan: SoundPlan) {
        if (activeAmbient == null) startAmbient(plan.ambient, SoundTuning.AMBIENT_FADE_IN_MS)
        for (p in plan.points) {
            if (p.file !in activePoints) startPoint(p, SoundTuning.POINT_FADE_IN_MS)
        }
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
        activeAmbient = ActiveLoop(loop, entity, ctrl, ownsEntity = false)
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
        activePoints[point.file] = ActiveLoop(point.file, entity, ctrl, ownsEntity = true)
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
        val vol = runCatching { controller.volume }.getOrDefault(-1f)
        runCatching { controller.stop() }
        backend.logInfo("sound_stop label=$label vol=$vol")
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
