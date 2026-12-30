package dev.inkweaver.app.sound

import com.pico.spatial.core.ecs.Entity
import dev.inkweaver.app.content.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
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
 * Who closes a sound: the entity of a single sound is destroyed when it ends, its asset lives on (it is made global
 * as it loads) and is closed here alone, once, in [release].
 *
 * Resource loading runs off the main thread in [preload];
 * playback control, SDK fades (`AudioPlayerController.fade`), and release run on the main thread.
 */
class WorldSound internal constructor(
    private val worldOriginOffset: Vec3,
    private val backend: SoundBackend,
    private val random: Random = Random.Default,
    private val musicTable: Map<MusicPlace, MusicPiece> = MusicPlan.PIECES,
    private val nanoTime: () -> Long = System::nanoTime,
    private val newWayIn: Boolean = SoundTuning.NEW_WAY_IN,
) {
    private companion object {
        val STRIKES = listOf(SoundEvent.SEAL_STRIKE, SoundEvent.WAY_SEAL)
        /** The long sounds of the way in: they end when the world opens or the way is given up. */
        val WAY_LONG = listOf(SoundEvent.WAY_PAPER, SoundEvent.WAY_WAIT)
    }

    /** Creates a [WorldSound] backed by the PICO Spatial SDK. */
    constructor(worldOriginOffset: Vec3) : this(worldOriginOffset, PicoSoundBackend())

    private class PendingCall(val cue: SoundCue, val place: Vec3, var remainingSec: Float, val voice: Boolean = false)

    private class LoadedAssets(
        val ambient: Map<AmbientLoop, SoundAssetHandle>,
        val middles: Map<MiddleLoop, SoundAssetHandle>,
        val points: Map<PointFile, SoundAssetHandle>,
        val events: Map<SoundEvent, List<SoundAssetHandle>>,
        val music: Map<MusicPiece, List<SoundAssetHandle>>,
    )

    private class ActiveLoop<K>(
        val key: K,
        val entity: SoundEntityHandle,
        val controller: SoundControllerHandle,
    )

    private class FadingLoop(
        val label: String,
        val key: Any,
        val controller: SoundControllerHandle,
        var remainingSec: Float,
    )

    private class ActiveMotion(
        val label: String,
        val entity: SoundEntityHandle,
        val controller: SoundControllerHandle,
        var remainingSec: Float,
        val voice: Boolean = false,
    )

    private val ambientResources = HashMap<AmbientLoop, SoundAssetHandle>()
    private val middleResources = HashMap<MiddleLoop, SoundAssetHandle>()
    private val pointResources = HashMap<PointFile, SoundAssetHandle>()
    private val eventResources = HashMap<SoundEvent, List<SoundAssetHandle>>()
    private val pendingStrikes = HashMap<SoundEvent, Long>()
    private val lastVariant = HashMap<SoundEvent, Int>()
    private val controllerVariant = HashMap<SoundEvent, Int>()
    private val ownedResources = ArrayList<SoundAssetHandle>()

    /** The one music layer beside the sounds (IW-222); it plays the pieces of [MusicPlan]. */
    private val music = MusicLayer(backend, random, musicTable) {
        backend.createAmbientEntity("InkweaverSoundMusic").also { backend.attachToStage(it) }
    }.also { it.onStandInPhrase = ::playStandInPhrase }

    private var ambientEntity: SoundEntityHandle? = null
    private var eventEntity: SoundEntityHandle? = null
    private val pendingCalls = ArrayList<PendingCall>()
    private var middleEntity: SoundEntityHandle? = null
    private var activeMiddle: ActiveLoop<MiddleLoop>? = null
    /** Seconds until the middle layer comes in, and until the next single sound; null while neither is due. */
    private var middleDueSec: Float? = null
    private var rareDueSec: Float? = null
    /** Seconds until the things close by, and the wide bed, of a world that just opened are heard. */
    private var nearDueSec: Float? = null
    private var farDueSec: Float? = null
    private var noteRingsSec = 0f
    /** Seconds after Return until the finished one-shots are closed; null while there is nothing to clear. */
    private var clearAfterReturnSec: Float? = null
    private val pointEntities = HashMap<PointFile, SoundEntityHandle>()
    private val eventControllers = HashMap<SoundEvent, SoundControllerHandle>()
    private val activeMotions = ArrayList<ActiveMotion>() // FIFO: index 0 is oldest.

    private var activeAmbient: ActiveLoop<AmbientLoop>? = null
    private val activePoints = HashMap<PointFile, ActiveLoop<PointFile>>()
    private val fadingOut = ArrayList<FadingLoop>()

    private var pendingPlan: SoundPlan? = null
    private var activePlan: SoundPlan? = null

    private var preloadStarted = false
    private var strikesLoaded = false
    private var loaded = false
    private var released = false
    private var foreground = true

    /** Diagnostic counts for lifecycle tests and emulator logs. */
    val openResourceCount: Int get() = ownedResources.size
    val openMotionCount: Int get() = activeMotions.size
    val openControllerCount: Int
        get() = loopCount + fadingOut.size + eventControllers.size + activeMotions.size
    /** Number of currently playing controllers across ambient, points, events, and motion foley (capped at [SoundTuning.MAX_ACTIVE_PLAYERS]). */
    val activePlayerCount: Int
        get() = loopCount +
            eventControllers.values.count { it.isPlaying } +
            music.playerCount +
            activeMotions.size
    private val loopCount: Int
        get() = (if (activeAmbient != null) 1 else 0) + (if (activeMiddle != null) 1 else 0) + activePoints.size
    val isLoaded: Boolean get() = loaded

    /** The piece of music in the air now, the number of its players, and of pieces sounding at once (diagnostics, tests). */
    val activeMusicPiece: MusicPiece? get() = music.audiblePiece
    val musicPlayerCount: Int get() = music.playerCount
    val musicPieceCount: Int get() = music.pieceCount
    val activeMiddleLoop: MiddleLoop? get() = activeMiddle?.key
    val activeAmbientLoop: AmbientLoop? get() = activeAmbient?.key
    val activePointFiles: Set<PointFile> get() = activePoints.keys.toSet()

    /** Attaches sound entities: ambient & events to stage root, point sources to the world root. */
    fun attachTo(addStageChild: (Entity) -> Unit, addWorldChild: (Entity) -> Unit) {
        backend.setAttachCallbacks(addStageChild, addWorldChild)
        ambientEntity?.let(backend::attachToStage)
        middleEntity?.let(backend::attachToStage)
        music.entity?.let(backend::attachToStage)
        eventEntity?.let(backend::attachToStage)
        for (p in activePoints.values) backend.attachToWorld(p.entity)
    }

    /** Call from the stage thread. Strike assets are available while the rest of the audio is still loading. */
    suspend fun preload() = preloadOn(Dispatchers.IO)

    /** Synchronous preload helper for unit tests running with a fake [SoundBackend]. */
    internal fun preloadNow() = runBlocking { preloadOn(Dispatchers.Unconfined) }

    private suspend fun preloadOn(dispatcher: CoroutineDispatcher) {
        if (preloadStarted || loaded || released) return
        preloadStarted = true
        // The caller retains ownership even if cancellation prevents withContext from returning its result.
        val unadopted = ArrayList<SoundAssetHandle>()
        suspend fun <T> loadBatch(build: ((String, String) -> SoundAssetHandle?) -> T): T =
            withContext(dispatcher) {
                build { name, path ->
                    ensureActive()
                    tryLoad(name, path)?.also(unadopted::add)
                }
            }
        fun adoptBatch() {
            ownedResources.addAll(unadopted)
            unadopted.clear()
        }

        try {
            if (!strikesLoaded) {
                val strikes = loadBatch { load -> loadEvents(STRIKES, load) }
                if (released) return
                eventResources.putAll(strikes)
                adoptBatch()
                strikesLoaded = true
                flushStrikes()
            }
            val rest = loadBatch { load -> loadRemainingAssets(load, unadopted) }
            if (released) return
            adoptBatch()
            applyLoaded(rest)
        } finally {
            unadopted.asReversed().forEach(::closeSafely)
            preloadStarted = false
        }
    }

    private fun loadEvents(
        events: Iterable<SoundEvent>,
        load: (String, String) -> SoundAssetHandle?,
    ): Map<SoundEvent, List<SoundAssetHandle>> = buildMap {
        for (ev in events) {
            val variants = ev.files.mapIndexedNotNull { i, f -> load("ev_${ev.name.lowercase()}_$i", "asset://$f") }
            if (variants.isNotEmpty()) put(ev, variants)
        }
    }

    private fun loadRemainingAssets(
        load: (String, String) -> SoundAssetHandle?,
        unadopted: MutableList<SoundAssetHandle>,
    ): LoadedAssets {
        val ambient = AmbientLoop.entries.filterNot { it.silent }.mapNotNull { loop ->
            load("amb_${loop.name.lowercase()}", "asset://${loop.file}")?.let { loop to it }
        }.toMap()
        val middles = MiddleLoop.entries.filterNot { it.silent }.mapNotNull { loop ->
            load("mid_${loop.name.lowercase()}", "asset://${loop.file}")?.let { loop to it }
        }.toMap()
        val points = PointFile.entries.mapNotNull { file ->
            load("pt_${file.name.lowercase()}", "asset://${file.file}")?.let { file to it }
        }.toMap()
        val events = loadEvents(SoundEvent.entries.filterNot { it in STRIKES }, load)
        // Each side of the loop crossfade needs its own resource.
        val musicAssets = buildMap {
            for (piece in MusicPlan.filePieces(musicTable)) {
                val first = load("mus_${piece.name.lowercase()}_0", "asset://${piece.file}") ?: continue
                val second = load("mus_${piece.name.lowercase()}_1", "asset://${piece.file}")
                if (second == null) {
                    unadopted.remove(first)
                    closeSafely(first)
                } else {
                    put(piece, listOf(first, second))
                }
            }
        }
        return LoadedAssets(ambient, middles, points, events, musicAssets)
    }

    private fun applyLoaded(built: LoadedAssets) {
        ambientResources.putAll(built.ambient)
        middleResources.putAll(built.middles)
        pointResources.putAll(built.points)
        eventResources.putAll(built.events)
        music.setAssets(built.music)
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
        clearAfterReturnSec = null
        silenceWorld()
        music.setPlace(MusicPlace.WAIT)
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
        music.setMood(plan.mood)
        music.setPlace(MusicPlace.WORLD)
        if (!foreground) return
        if (newWayIn) {
            // One string at the first colour, left to ring; then the world from near to far.
            fadeEvent(SoundEvent.WAY_PAPER, SoundTuning.WAY_PAPER_FADE_MS)
            fadeEvent(SoundEvent.WAY_WAIT, SoundTuning.WAY_WAIT_FADE_MS)
            play(SoundEvent.WAY_NOTE)
            noteRingsSec = SoundTuning.WAY_NOTE_RINGS_SEC
            nearDueSec = SoundTuning.WORLD_NEAR_SEC
            middleDueSec = SoundTuning.WORLD_NEAR_SEC
            rareDueSec = SoundTuning.WORLD_VOICE_SEC
            farDueSec = SoundTuning.WORLD_FAR_SEC
        } else {
            // The bed and the things come first; the middle layer a little after, as the colours reach the near ground.
            startMissingWorldLoops(plan, middleAfterSec = SoundTuning.MIDDLE_DELAY_SEC)
            rareDueSec = SoundTuning.RARE_FIRST_SEC + random.nextFloat() * SoundTuning.RARE_SPREAD_SEC
            // One string at the first colour, then the wave.
            play(SoundEvent.GUQIN_PLUCK)
            play(SoundEvent.BLOOM)
        }
    }

    private fun fadeEvent(event: SoundEvent, durationMs: Long) {
        val controller = eventControllers.remove(event) ?: return
        val label = "ev_${event.name.lowercase()}"
        if (controller.isPlaying) fadeOutAndQueue(label, event, controller, durationMs) else stopAndClose(label, controller)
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
        music.setMood(newPlan.mood)
        if (!foreground) {
            retireWorldLoops()
            return
        }

        // Ambient loop: keep playing unbroken if unchanged, otherwise cross-fade.
        val currentAmb = activeAmbient
        if (currentAmb?.key != newPlan.ambient) {
            if (currentAmb != null) {
                activeAmbient = null
                fadeOutAndQueue(
                    label = "amb_${currentAmb.key.name.lowercase()}",
                    key = currentAmb.key,
                    controller = currentAmb.controller,
                    durationMs = SoundTuning.CROSSFADE_MS,
                )
            }
            startAmbient(newPlan.ambient, SoundTuning.CROSSFADE_MS)
        } else {
            backend.logInfo("sound_keep label=amb_${currentAmb.key.name.lowercase()} ${counts()}")
        }

        val currentMid = activeMiddle
        if (currentMid?.key != newPlan.middle) {
            middleDueSec = null
            if (currentMid != null) {
                activeMiddle = null
                fadeOutAndQueue(
                    label = "mid_${currentMid.key.name.lowercase()}",
                    key = currentMid.key,
                    controller = currentMid.controller,
                    durationMs = SoundTuning.CROSSFADE_MS,
                )
            }
            startMiddle(newPlan.middle, SoundTuning.CROSSFADE_MS)
        }
        if (rareDueSec == null) rareDueSec = SoundTuning.RARE_FIRST_SEC

        // Point sounds: keep matching files alive at their new position and gain; cross-fade others.
        val nextByFile = newPlan.points.associateBy { it.file }
        val toRemove = activePoints.keys.filter { it !in nextByFile }
        for (file in toRemove) {
            val old = activePoints.remove(file) ?: continue
            fadeOutAndQueue(
                label = "pt_${file.name.lowercase()}",
                key = file,
                controller = old.controller,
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
        middleDueSec = null
        rareDueSec = null
        forgetOpening()
        music.setPlace(MusicPlace.DESK)
        activeMiddle?.let {
            activeMiddle = null
            fadeOutAndQueue("mid_${it.key.name.lowercase()}", it.key, it.controller, SoundTuning.MIDDLE_FADE_OUT_MS)
        }
        activeAmbient?.let {
            activeAmbient = null
            backend.logInfo("sound_vol label=amb_${it.key.name.lowercase()} vol=${it.controller.volume} target=${SoundTuning.AMBIENT_VOLUME}")
            fadeOutAndQueue(
                label = "amb_${it.key.name.lowercase()}",
                key = it.key,
                controller = it.controller,
                durationMs = SoundTuning.AMBIENT_FADE_OUT_MS,
            )
        }
        val pts = activePoints.values.toList()
        activePoints.clear()
        for (p in pts) {
            backend.logInfo("sound_vol label=pt_${p.key.name.lowercase()} vol=${p.controller.volume} target=${SoundTuning.POINT_MASTER_GAIN}")
            fadeOutAndQueue(
                label = "pt_${p.key.name.lowercase()}",
                key = p.key,
                controller = p.controller,
                durationMs = SoundTuning.POINT_FADE_OUT_MS,
            )
        }
        stopAllMotions()
        stopAllEvents(keep = SoundTuning.heard(SoundEvent.SEAL_STRIKE, newWayIn))
        play(SoundEvent.RETURN)
        // Once the longest fade of the world is over, nothing of it stays open.
        clearAfterReturnSec = SoundTuning.AMBIENT_FADE_OUT_MS / 1000f
    }

    /** Plays any one-shot [SoundEvent] through `ChannelAudioComponent`. An event never overlaps itself. */
    fun play(event: SoundEvent) {
        if (released) return
        val heard = SoundTuning.heard(event, newWayIn) ?: return
        if (heard in STRIKES) {
            pendingStrikes[heard] = nanoTime()
            flushStrikes()
        } else if (foreground && loaded) {
            playOneShot(heard)
        }
    }

    private fun flushStrikes() {
        if (pendingStrikes.isEmpty()) return
        val pending = pendingStrikes.iterator()
        while (pending.hasNext()) {
            val (event, firedAt) = pending.next()
            if (strikeExpired(firedAt)) {
                pending.remove()
            } else if (foreground && strikesLoaded) {
                pending.remove()
                playOneShot(event, firedAt)
            }
        }
    }

    private fun strikeExpired(firedAt: Long) = nanoTime() - firedAt > SoundTuning.STRIKE_CUE_MAX_DELAY_NS

    private fun playOneShot(event: SoundEvent, firedAt: Long? = null) {
        val variant = nextVariant(event) ?: return
        val asset = eventResources.getValue(event)[variant]
        evictOldestIfFull()
        val entity = eventEntity ?: backend.createEventEntity("InkweaverSoundEvents").also {
            eventEntity = it
            backend.attachToStage(it)
        }
        val label = "ev_${event.name.lowercase()}"
        cancelFadingFor(event)
        var controller = eventControllers[event]
        if (controller != null && controllerVariant[event] != variant) {
            eventControllers.remove(event)
            stopAndClose(label, controller)
            controller = null
        }
        if (controller == null) {
            controller = entity.prepare(asset) ?: run {
                backend.logWarn("sound_prepare_failed label=$label")
                return
            }
            eventControllers[event] = controller
            controllerVariant[event] = variant
        }
        if (controller.isPlaying) controller.stop()
        controller.setLoop(false)
        val wander = if (event.pitched) 0f else (random.nextFloat() * 2f - 1f) * SoundTuning.EVENT_SPEED_WANDER
        controller.setPlaybackSpeed(1f + wander)
        controller.setVolume(SoundTuning.eventVolume(event).coerceIn(0f, 1f))
        if (firedAt != null && strikeExpired(firedAt)) return
        controller.play()
        backend.logInfo("sound_start label=$label variant=$variant ${counts()}")
    }

    /** A variant of [event] that is not the one heard last, or null when none loaded. */
    private fun nextVariant(event: SoundEvent): Int? {
        val n = eventResources[event]?.size ?: return null
        if (n == 1) return 0
        val last = lastVariant[event]
        var i = random.nextInt(if (last == null) n else n - 1)
        if (last != null && i >= last) i++
        lastVariant[event] = i
        return i
    }

    /**
     * Plays a shaped spatial one-shot [cue] from [place] (world-local metres, converted to stage coordinates).
     * Enforces [SoundTuning.MAX_ACTIVE_PLAYERS] by retiring the oldest motion that is not a call. A call is never pushed out.
     */
    fun playMotionSound(cue: SoundCue, place: Vec3, voice: Boolean = false) {
        if (released || !foreground || !loaded) return
        music.stepBack()
        if (!evictOldestIfFull()) return
        playPlaced(
            "mot", cue,
            Vec3(place.x + worldOriginOffset.x, place.y + worldOriginOffset.y, place.z + worldOriginOffset.z),
            seconds = 1.2f,
            voice = voice,
        )
    }

    /** One spatial one-shot at [stagePos], closed when it ends or after [seconds]. */
    private fun playPlaced(kind: String, cue: SoundCue, stagePos: Vec3, seconds: Float, voice: Boolean = false) {
        val variant = nextVariant(cue.event) ?: return
        val asset = eventResources.getValue(cue.event)[variant]
        val label = "${kind}_${cue.event.name.lowercase()}"
        val countedOnce = voice && cue.event.name.startsWith("VOICE_")
        val componentGain = if (countedOnce) 1f else cue.volume.coerceIn(0f, 1f)
        val entity = backend.createPointEntity("InkweaverSound_$label", stagePos, componentGain)
        if (countedOnce) entity.setSoundRadius(SoundTuning.CALL_SOUND_RADIUS)
        backend.attachToWorld(entity)
        val ctrl = entity.prepare(asset) ?: run {
            entity.destroy()
            backend.logWarn("sound_prepare_failed label=$label")
            return
        }
        ctrl.setLoop(false)
        ctrl.setPlaybackSpeed(cue.speed.coerceIn(SoundTuning.PITCH_MIN, SoundTuning.PITCH_MAX))
        ctrl.setVolume(cue.volume.coerceIn(0f, 1f))
        ctrl.play()
        val hold = if (countedOnce) voiceHold(cue, ctrl.durationMs) else seconds
        activeMotions += ActiveMotion(label, entity, ctrl, remainingSec = hold, voice = countedOnce)
        backend.logInfo("sound_motion label=$label spd=${"%.2f".format(cue.speed)} vol=${"%.2f".format(cue.volume)} ${counts()}")
    }

    /** Long enough for the file at this speed, and never shorter than the old one-shot. */
    private fun voiceHold(cue: SoundCue, reportedMs: Long): Float {
        val table = VoiceSounds.fileSeconds(cue.event)
        val reported = reportedMs / 1000f
        val file = when {
            table > 0f && reported in 0.05f..8f -> maxOf(table, reported)
            table > 0f -> table
            reported in 0.05f..8f -> reported
            else -> 0f
        }
        val speed = cue.speed.coerceIn(SoundTuning.PITCH_MIN, SoundTuning.PITCH_MAX)
        return if (file > 0f) maxOf(1.2f, file / speed + 0.15f) else 1.2f
    }

    /**
     * A single sound of the place, from a random side, when one is due. It never pushes another sound out: when the
     * players are busy it simply does not come this time.
     */
    private fun playRare(plan: SoundPlan) {
        // The phrases that come now and then fall silent while a piece of another key plays.
        val phraseOk = noteRingsSec <= 0f && music.audiblePiece?.sameKeyAsGuqin != false
        val event = plan.rare.filter { phraseOk || it != SoundEvent.GUQIN_PHRASE }.randomOrNull(random) ?: return
        if (activePlayerCount >= SoundTuning.MAX_ACTIVE_PLAYERS) return
        val angle = random.nextFloat() * 2f * PI.toFloat()
        val radius = 2f + 2.5f * random.nextFloat()
        val place = Vec3(radius * cos(angle), random.nextFloat() * 2f, radius * sin(angle))
        val wander = if (event.pitched) 0f else (random.nextFloat() * 2f - 1f) * SoundTuning.EVENT_SPEED_WANDER
        playPlaced("rare", SoundCue(event, SoundTuning.eventVolume(event), 1f + wander), place, SoundTuning.RARE_LONGEST_SEC)
    }

    /** One phrase of the stand-in music: a guqin phrase from a random side, quiet, with [volume] 0 to 1. */
    private fun playStandInPhrase(volume: Float) {
        if (released || !foreground || !loaded || activePlayerCount >= SoundTuning.MAX_ACTIVE_PLAYERS) return
        val angle = random.nextFloat() * 2f * PI.toFloat()
        val place = Vec3(3f * cos(angle), 1f, 3f * sin(angle))
        playPlaced("music", SoundCue(SoundEvent.GUQIN_PHRASE, volume, 1f), place, SoundTuning.MUSIC_STAND_IN_PHRASE_SEC)
    }

    /** The paper lies open at the desk: the desk music begins about two seconds later. */
    fun setPaperOpen(open: Boolean) = music.setPaperOpen(open)

    /** The pen is down: the desk music gives way. */
    fun setStroking(down: Boolean) = music.setStroking(down)

    /**
     * Calls with a subject's [LifeVoice] (living or a bell, wood, strings, water, wind) from [place]: the voice is
     * composed from family, pitch, size, material and the feeling its temper gives this call.
     */
    fun playSubjectVoice(voice: dev.inkweaver.app.form.LifeVoice, size: Float, gainScale: Float, place: Vec3) {
        if (released || !foreground || !loaded) return
        val traits = (activePlan ?: pendingPlan)?.traits ?: VoiceTraits()
        val feeling = VoiceSounds.feelingFor(traits.temper, gainScale)
        val layers = VoiceSounds.compose(voice, size, gainScale, traits.material, feeling)
        if (layers.isEmpty()) return
        // A new call takes the place of what was still to come of the last one.
        pendingCalls.clear()
        var first = true
        for (layer in layers) {
            val living = layer.cue.event.name.startsWith("VOICE_")
            val later = PendingCall(layer.cue, place, layer.delaySec, living)
            if (layer.delaySec <= 0f) {
                if (first) playMotionSound(layer.cue, place, living) else playExtra(later)
            } else {
                pendingCalls += later
            }
            first = false
        }
    }

    /** A further part of a call: heard only if a player is free. */
    private fun playExtra(call: PendingCall) {
        if (activePlayerCount < SoundTuning.MAX_ACTIVE_PLAYERS) playMotionSound(call.cue, call.place, call.voice)
    }

    /** The call of a legacy [dev.inkweaver.app.form.Voice]. */
    fun playCreatureVoice(voice: dev.inkweaver.app.form.Voice, place: Vec3) {
        val life = dev.inkweaver.app.form.LifeVoice(dev.inkweaver.app.form.LifeDefaults.voiceFrom(voice))
        playSubjectVoice(life, 0.4f, 1f, place)
    }

    /** Advances cleanup timers for fading loops and finished motion one-shots. */
    fun tick(dtSec: Float) {
        if (released) return
        val dt = dtSec.coerceAtLeast(0f)
        flushStrikes()
        music.tick(dt)
        noteRingsSec = (noteRingsSec - dt).coerceAtLeast(0f)
        var i = fadingOut.size - 1
        while (i >= 0) {
            val f = fadingOut[i]
            f.remainingSec -= dt
            if (f.remainingSec <= 0f) {
                fadingOut.removeAt(i)
                stopAndClose(f.label, f.controller)
            }
            i--
        }
        nearDueSec?.let {
            nearDueSec = it - dt
            if (it - dt <= 0f && foreground) {
                nearDueSec = null
                activePlan?.points?.filter { p -> p.file !in activePoints }?.forEach { p -> startPoint(p, SoundTuning.POINT_FADE_IN_MS) }
            }
        }
        farDueSec?.let {
            farDueSec = it - dt
            if (it - dt <= 0f && foreground) {
                farDueSec = null
                if (activeAmbient == null) activePlan?.let { plan -> startAmbient(plan.ambient, SoundTuning.AMBIENT_FADE_IN_MS) }
            }
        }
        middleDueSec?.let {
            middleDueSec = it - dt
            // It waits for a free player, so the change never sounds more than the cap at once.
            if (it - dt <= 0f && foreground && activePlayerCount < SoundTuning.MAX_ACTIVE_PLAYERS) {
                middleDueSec = null
                activePlan?.let { plan -> startMiddle(plan.middle, SoundTuning.MIDDLE_FADE_IN_MS) }
            }
        }
        rareDueSec?.let {
            val plan = activePlan
            if (plan != null && foreground && loaded) {
                rareDueSec = it - dt
                if (it - dt <= 0f) {
                    rareDueSec = SoundTuning.RARE_GAP_SEC + random.nextFloat() * SoundTuning.RARE_SPREAD_SEC
                    playRare(plan)
                }
            }
        }
        if (foreground && pendingCalls.isNotEmpty()) {
            for (call in pendingCalls) call.remainingSec -= dt
            val due = pendingCalls.filter { it.remainingSec <= 0f }
            pendingCalls.removeAll(due)
            due.forEach(::playExtra)
        }
        clearAfterReturnSec?.let {
            clearAfterReturnSec = (it - dt).coerceAtLeast(0f)
            if (it - dt <= 0f) closeFinishedEvents()
        }
        var m = activeMotions.size - 1
        while (m >= 0) {
            val am = activeMotions[m]
            am.remainingSec -= dt
            val finished = if (am.voice) am.remainingSec <= 0f else am.remainingSec <= 0f || !am.controller.isPlaying
            if (finished) {
                activeMotions.removeAt(m)
                stopAndClose(am.label, am.controller)
                am.entity.destroy()
            }
            m--
        }
    }

    /** Keeps the app silent while in the background and restores active world loops on resume. */
    fun setForeground(isForeground: Boolean) {
        if (released || foreground == isForeground) return
        foreground = isForeground
        music.setForeground(isForeground)
        if (!isForeground) {
            activeAmbient?.controller?.pause()
            activeMiddle?.controller?.pause()
            for (p in activePoints.values) p.controller.pause()
            stopFadingOut()
            stopAllMotions()
            stopAllEvents()
            backend.logInfo("sound_pause ${counts()}")
        } else {
            val plan = activePlan
            if (plan != null) {
                activeAmbient?.controller?.resume()
                activeMiddle?.controller?.resume()
                for (p in activePoints.values) p.controller.resume()
                startMissingWorldLoops(plan)
            }
            flushStrikes()
            backend.logInfo("sound_resume ${counts()}")
        }
    }

    /** Immediately stops and closes all active/fading world loop and motion controllers. */
    fun silenceWorld() {
        pendingPlan = null
        activePlan = null
        middleDueSec = null
        rareDueSec = null
        forgetOpening()
        music.setPlace(MusicPlace.DESK)
        retireWorldLoops()
        stopAllMotions()
        // A way in that was given up takes its paper with it; the blow of the seal stays.
        for (event in WAY_LONG) fadeEvent(event, 0L)
    }

    private fun forgetOpening() {
        nearDueSec = null
        farDueSec = null
        noteRingsSec = 0f
    }

    /** Releases every controller, resource, and sound entity exactly once. Idempotent. */
    fun release() {
        if (released) return
        released = true
        pendingStrikes.clear()
        music.release()
        silenceWorld()
        val evs = eventControllers.entries.toList()
        eventControllers.clear()
        for ((ev, ctrl) in evs) {
            stopAndClose("ev_${ev.name.lowercase()}", ctrl)
        }
        val resources = ownedResources.toList()
        ownedResources.clear()
        ambientResources.clear()
        middleResources.clear()
        pointResources.clear()
        eventResources.clear()
        for (res in resources.asReversed()) {
            closeSafely(res)
        }
        ambientEntity?.destroy(); ambientEntity = null
        middleEntity?.destroy(); middleEntity = null
        eventEntity?.destroy(); eventEntity = null
        val pts = pointEntities.values.toList()
        pointEntities.clear()
        for (e in pts) e.destroy()
        backend.logInfo("sound_release ${counts()}")
    }

    private fun startMissingWorldLoops(plan: SoundPlan, middleAfterSec: Float = 0f) {
        nearDueSec = null
        farDueSec = null
        if (activeAmbient == null) startAmbient(plan.ambient, SoundTuning.AMBIENT_FADE_IN_MS)
        if (activeMiddle == null) {
            if (middleAfterSec > 0f) {
                middleDueSec = middleAfterSec
            } else if (middleDueSec == null) {
                startMiddle(plan.middle, SoundTuning.MIDDLE_FADE_IN_MS)
            }
        }
        for (p in plan.points) {
            if (p.file !in activePoints) startPoint(p, SoundTuning.POINT_FADE_IN_MS)
        }
    }

    private fun retireWorldLoops() {
        activeMiddle?.let {
            activeMiddle = null
            stopAndClose("mid_${it.key.name.lowercase()}", it.controller)
        }
        activeAmbient?.let {
            activeAmbient = null
            stopAndClose("amb_${it.key.name.lowercase()}", it.controller)
        }
        val pts = activePoints.values.toList()
        activePoints.clear()
        for (p in pts) {
            stopAndClose("pt_${p.key.name.lowercase()}", p.controller)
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
        activeAmbient = ActiveLoop(loop, entity, ctrl)
        backend.logInfo("sound_start label=amb_${loop.name.lowercase()} fade_ms=$fadeInMs ${counts()}")
    }

    private fun startMiddle(loop: MiddleLoop, fadeInMs: Long) {
        if (loop.silent) return
        cancelFadingFor(loop)
        val asset = middleResources[loop] ?: return
        val entity = middleEntity ?: backend.createAmbientEntity("InkweaverSoundMiddle").also {
            middleEntity = it
            backend.attachToStage(it)
        }
        val ctrl = entity.prepare(asset) ?: run {
            backend.logWarn("sound_prepare_failed label=mid_${loop.name.lowercase()}")
            return
        }
        ctrl.setLoop(true)
        ctrl.setVolume(0f)
        ctrl.play()
        ctrl.fade(SoundTuning.MIDDLE_VOLUME.coerceIn(0f, 1f), fadeInMs)
        activeMiddle = ActiveLoop(loop, entity, ctrl)
        backend.logInfo("sound_start label=mid_${loop.name.lowercase()} fade_ms=$fadeInMs ${counts()}")
    }

    private fun startPoint(point: PointSound, fadeInMs: Long) {
        cancelFadingFor(point.file)
        val asset = pointResources[point.file] ?: return
        val stagePos = planPointToStage(point, worldOriginOffset)
        val gain = point.gain.coerceIn(0f, 1f)
        val entity = pointEntities[point.file]?.also {
            it.setPosition(stagePos)
            it.setComponentVolume(gain)
        } ?: backend.createPointEntity("InkweaverSoundPt_${point.file.name}", stagePos, gain).also {
            pointEntities[point.file] = it
            backend.attachToWorld(it)
        }
        val ctrl = entity.prepare(asset) ?: run {
            backend.logWarn("sound_prepare_failed label=pt_${point.file.name.lowercase()}")
            return
        }
        ctrl.setLoop(true)
        ctrl.setVolume(0f)
        ctrl.play()
        ctrl.fade(SoundTuning.POINT_MASTER_GAIN.coerceIn(0f, 1f), fadeInMs)
        activePoints[point.file] = ActiveLoop(point.file, entity, ctrl)
        backend.logInfo("sound_start label=pt_${point.file.name.lowercase()} gain=$gain fade_ms=$fadeInMs ${counts()}")
    }

    private fun fadeOutAndQueue(
        label: String,
        key: Any,
        controller: SoundControllerHandle,
        durationMs: Long,
    ) {
        if (durationMs <= 0L) {
            stopAndClose(label, controller)
            return
        }
        controller.fade(0f, durationMs)
        fadingOut += FadingLoop(label, key, controller, durationMs / 1000f)
        backend.logInfo("sound_fade_out label=$label fade_ms=$durationMs ${counts()}")
    }

    /** Retires any still-fading controller for [key] so each `AudioResource` keeps at most one controller. */
    private fun cancelFadingFor(key: Any) {
        var i = fadingOut.size - 1
        while (i >= 0) {
            val f = fadingOut[i]
            if (f.key == key) {
                fadingOut.removeAt(i)
                stopAndClose(f.label, f.controller)
            }
            i--
        }
    }

    private fun stopFadingOut() {
        val pending = fadingOut.toList()
        fadingOut.clear()
        for (f in pending) {
            stopAndClose(f.label, f.controller)
        }
    }

    /** Frees a player for a new motion. A call already playing is never the one pushed out. */
    private fun evictOldestIfFull(): Boolean {
        while (activePlayerCount >= SoundTuning.MAX_ACTIVE_PLAYERS) {
            val oldest = activeMotions.indexOfFirst { !it.voice }
            if (oldest >= 0) {
                val motion = activeMotions.removeAt(oldest)
                stopAndClose(motion.label, motion.controller)
                motion.entity.destroy()
                continue
            }
            val playingEv = eventControllers.entries.firstOrNull { it.value.isPlaying } ?: return false
            playingEv.value.stop()
        }
        return true
    }

    private fun stopAllMotions() {
        pendingCalls.clear()
        val list = activeMotions.toList()
        activeMotions.clear()
        for (am in list) {
            stopAndClose(am.label, am.controller)
            am.entity.destroy()
        }
    }

    private fun stopAllEvents(keep: SoundEvent? = null) {
        for ((ev, ctrl) in eventControllers) {
            if (ev != keep && ctrl.isPlaying) {
                ctrl.stop()
                backend.logInfo("sound_stop label=ev_${ev.name.lowercase()} ${counts()}")
            }
        }
    }

    /** Closes the players of events that have ended; one still sounding is looked at again in the next tick. */
    private fun closeFinishedEvents() {
        val finished = eventControllers.filterValues { !it.isPlaying }
        for ((ev, ctrl) in finished) {
            eventControllers.remove(ev)
            stopAndClose("ev_${ev.name.lowercase()}", ctrl)
        }
        if (eventControllers.isEmpty()) clearAfterReturnSec = null
    }

    private fun stopAndClose(label: String, controller: SoundControllerHandle) {
        val vol = runCatching { controller.volume }.getOrDefault(-1f)
        runCatching { controller.stop() }
        backend.logInfo("sound_stop label=$label vol=$vol")
        runCatching { controller.close() }
        backend.logInfo("sound_close label=$label ${counts()}")
    }

    private fun tryLoad(name: String, assetPath: String): SoundAssetHandle? = try {
        val asset = backend.loadAsset(name, assetPath)
        try {
            asset.toGlobal()
        } catch (t: Throwable) {
            closeSafely(asset)
            throw t
        }
        asset
    } catch (t: CancellationException) {
        throw t
    } catch (t: Throwable) {
        backend.logWarn("sound_load_failed file=$assetPath reason=${t.message ?: t.javaClass.simpleName}")
        null
    }

    private fun closeSafely(asset: SoundAssetHandle) {
        runCatching { asset.close() }
        backend.logInfo("sound_close_res label=${asset.label}")
    }

    private fun counts(): String = "open_controllers=$openControllerCount open_resources=$openResourceCount"
}
