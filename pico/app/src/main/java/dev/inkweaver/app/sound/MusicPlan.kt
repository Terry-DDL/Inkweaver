package dev.inkweaver.app.sound

import dev.inkweaver.app.form.Mood
import kotlin.random.Random

/** Where the person is, as far as the music cares. */
enum class MusicPlace {
    /** The paper lies open and the person draws. The way back ends here too. */
    DESK,

    /** The ink world: the drawing has gone in and the colour has not come yet. */
    WAIT,

    /** The world in colour. */
    WORLD,
}

/**
 * One piece of music. [file] is a stereo WAV under `assets/audio/` of [lengthSec] seconds that loops. A piece without a
 * file is the [STAND_IN]: guqin phrases far apart, until the owner's real piece comes in as a file.
 * [sameKeyAsGuqin] is true only when someone has checked that the piece is in the key of the guqin phrases; only then
 * may the phrases that come now and then sound over it. A piece with a [restSec] is no loop: it is
 * played to its own end, then nothing for so long, then again from the beginning.
 */
enum class MusicPiece(
    val file: String, val lengthSec: Float, val sameKeyAsGuqin: Boolean = false, val restSec: Float = 0f,
) {
    /** "Lotus Pond", BiteMe Games, CC0 1.0. The desk's piece until 12-29; its file is no longer in the kit. */
    LOTUS_POND("audio/music_lotus_pond.wav", 64f),

    /** "Gold Thread Pathway", whole, made by the owner with Lyria for this app. */
    GOLD_THREAD("audio/music_gold_thread.wav", 120.2f, restSec = 25f),

    /** STAND-IN until the owner chooses a piece for the world. */
    STAND_IN("", 0f);

    val standIn: Boolean get() = file.isEmpty()
}

/**
 * The one table that says which piece belongs to which place, and how loud it is. Two places may share a piece; the
 * piece then goes on without a break and only its level changes. Pure data and numbers: [MusicLayer] plays it.
 */
object MusicPlan {
    val PIECES: Map<MusicPlace, MusicPiece> = mapOf(
        MusicPlace.DESK to MusicPiece.GOLD_THREAD,
        // The wait is nearly silent: the desk's piece sinks away (it is paused, and goes on at the desk again).
        MusicPlace.WAIT to if (SoundTuning.NEW_WAY_IN) MusicPiece.STAND_IN else MusicPiece.GOLD_THREAD,
        // It comes with the colour, and after [SoundTuning.MUSIC_WORLD_SEC] leaves the world to its own sounds.
        MusicPlace.WORLD to MusicPiece.GOLD_THREAD,
    )

    /** Pieces of a [table] that have a file and so need players. */
    fun filePieces(table: Map<MusicPlace, MusicPiece> = PIECES): List<MusicPiece> = table.values.filter { !it.standIn }.distinct()

    /** Under the weather: a storm or a night is quieter than a bright noon. */
    fun moodFactor(mood: Mood?): Float = when (mood) {
        Mood.DAWN -> 1.0f
        Mood.NOON -> 1.0f
        Mood.DUSK -> 0.9f
        Mood.NIGHT -> 0.7f
        Mood.STORM -> 0.5f
        Mood.SNOW -> 0.8f
        null -> 0.9f
    }

    /**
     * The level of the music at this moment, 0 to 1, before the volume of the one player. [stroking] is true while the
     * pen is down, [steppedBack] while a call of a being or a touch is still ringing.
     */
    fun level(place: MusicPlace, mood: Mood?, stroking: Boolean, steppedBack: Boolean): Float {
        val base = when (place) {
            MusicPlace.DESK -> SoundTuning.MUSIC_DESK_LEVEL * (if (stroking) SoundTuning.MUSIC_STROKE_FACTOR else 1f)
            MusicPlace.WAIT -> SoundTuning.MUSIC_DESK_LEVEL * SoundTuning.MUSIC_WAIT_FACTOR
            MusicPlace.WORLD -> SoundTuning.MUSIC_WORLD_LEVEL * moodFactor(mood)
        }
        val back = if (steppedBack && place == MusicPlace.WORLD) SoundTuning.MUSIC_STEP_BACK_FACTOR else 1f
        return (base * back).coerceIn(0f, 1f)
    }
}

/**
 * Plays [MusicPlan]: the one music layer beside the sounds, owned by [WorldSound]. It holds at most one piece in the
 * air at a time; a piece that has to give way fades out first and the next one starts after that, so two pieces never
 * sound together. A file piece loops with two players that cross-fade at the joint, so there is no seam.
 * The desk piece is only paused when the person leaves it, so the way back goes on where it was.
 */
internal class MusicLayer(
    private val backend: SoundBackend,
    private val random: Random,
    private val table: Map<MusicPlace, MusicPiece>,
    /** Makes (and attaches) the one entity that carries the music players, the first time one is needed. */
    private val makeEntity: () -> SoundEntityHandle,
) {
    private class Slot(val asset: SoundAssetHandle) {
        var ctrl: SoundControllerHandle? = null
        var retryLeft = 0f
        var durationMs = 0L

        fun close() {
            val controller = ctrl ?: return
            ctrl = null
            runCatching { controller.stop() }
            runCatching { controller.close() }
        }
    }

    private enum class State { OFF, ON, FADING_OUT, PAUSED }

    private class Voice(val piece: MusicPiece, val slots: List<Slot>) {
        var state = State.OFF
        var lead = 0
        var overlapping = false
        var outLeft = 0f
        /** Of a piece that is played to its end: what was left of it when last looked at. */
        var leftMs = Long.MAX_VALUE
        var level = 0f

        val playing: Boolean get() = state == State.ON || state == State.FADING_OUT
        val leadSlot: Slot get() = slots[lead]
        val otherSlot: Slot get() = slots[1 - lead]
        val controllers: Int get() = slots.count { it.ctrl?.isPlaying == true }
    }

    private val voices = HashMap<MusicPiece, Voice>()
    /** The entity that carries the players, or null before the first one starts. */
    var entity: SoundEntityHandle? = null
        private set

    private var place = MusicPlace.DESK
    private var mood: Mood? = null
    private var stroking = false
    private var paperOpen = false
    private var foreground = true
    private var released = false
    private var deskDelayLeft = SoundTuning.MUSIC_DESK_DELAY_SEC
    private var holdLeft = 0f
    private var stepBackLeft = 0f
    private var worldSec = 0f
    private var restLeft = 0f
    private var phraseDueSec = 0f

    /** The stand-in plays its guqin phrase through this, with a volume 0 to 1. Set by [WorldSound]. */
    var onStandInPhrase: (Float) -> Unit = {}

    /** The piece that is in the air, or null. */
    val audiblePiece: MusicPiece? get() = voices.values.firstOrNull { it.state == State.ON && it.controllers > 0 }?.piece
        ?: if (standInSounding()) MusicPiece.STAND_IN else null

    /** Number of players that are playing now (two while a loop cross-fades). */
    val playerCount: Int get() = voices.values.sumOf { it.controllers }

    /** Number of pieces whose players are playing at once, for the "never two at once" check. */
    val pieceCount: Int get() = voices.values.count { it.controllers > 0 }

    /** Called after loading with two assets per file piece (two players need two resources). */
    fun setAssets(assets: Map<MusicPiece, List<SoundAssetHandle>>) {
        for ((piece, list) in assets) {
            if (list.size >= 2) voices[piece] = Voice(piece, list.take(2).map(::Slot))
        }
    }

    fun setPlace(next: MusicPlace) {
        if (released || next == place) return
        val old = place
        place = next
        // The change to colour holds a short silence before the world's music comes in.
        if (next == MusicPlace.WORLD && table.getValue(old) != table.getValue(next)) holdLeft = SoundTuning.MUSIC_BLOOM_SILENCE_SEC
        if (next == MusicPlace.WORLD) phraseDueSec = SoundTuning.MUSIC_STAND_IN_FIRST_SEC
        worldSec = 0f
        restLeft = 0f
        // The colour has the piece from its first note, wherever the desk had come to.
        if (next == MusicPlace.WORLD) voices[table.getValue(next)]?.takeIf { it.state == State.PAUSED }?.let(::closeVoice)
        if (next != MusicPlace.WORLD) stepBackLeft = 0f
        applyLevel()
        reconcile()
    }

    fun setMood(value: Mood?) {
        if (mood == value) return
        mood = value
        applyLevel()
    }

    fun setStroking(value: Boolean) {
        if (stroking == value) return
        stroking = value
        applyLevel()
    }

    /** The paper has opened (or closed): the desk music begins [SoundTuning.MUSIC_DESK_DELAY_SEC] later. */
    fun setPaperOpen(open: Boolean) {
        if (paperOpen == open) return
        paperOpen = open
        if (open) deskDelayLeft = SoundTuning.MUSIC_DESK_DELAY_SEC
    }

    /** A call of the being or a touch: the world's music steps back a little for a few seconds. */
    fun stepBack() {
        if (place != MusicPlace.WORLD) return
        stepBackLeft = SoundTuning.MUSIC_STEP_BACK_SEC
        applyLevel()
    }

    fun setForeground(value: Boolean) {
        if (released || foreground == value) return
        foreground = value
        for (v in voices.values) {
            if (!v.playing) continue
            if (value) {
                resumePlayingVoice(v)
            } else {
                for (slot in v.slots) slot.ctrl?.takeIf { it.isPlaying }?.pause()
            }
        }
        if (value) reconcile()
    }

    fun tick(dt: Float) {
        if (released || !foreground) return
        if (holdLeft > 0f) holdLeft -= dt
        if (place == MusicPlace.DESK && paperOpen && deskDelayLeft > 0f) deskDelayLeft -= dt
        if (place == MusicPlace.WORLD) worldSec += dt
        if (restLeft > 0f) restLeft -= dt
        if (stepBackLeft > 0f) {
            stepBackLeft -= dt
            if (stepBackLeft <= 0f) applyLevel()
        }
        for (v in voices.values) tickVoice(v, dt)
        if (place == MusicPlace.WORLD && wantsStandIn()) {
            phraseDueSec -= dt
            if (phraseDueSec <= 0f) {
                phraseDueSec = SoundTuning.MUSIC_STAND_IN_GAP_SEC + random.nextFloat() * SoundTuning.MUSIC_STAND_IN_SPREAD_SEC
                onStandInPhrase(standInVolume())
            }
        }
        reconcile()
    }

    /** Stops and closes every player; the assets are closed by [WorldSound]. Idempotent. */
    fun release() {
        if (released) return
        released = true
        for (v in voices.values) closeVoice(v)
        entity?.destroy()
        entity = null
    }

    /** The world's own sounds have the word: its piece has been there, or it has none. */
    private fun worldQuiet() = place == MusicPlace.WORLD && worldSec >= SoundTuning.MUSIC_WORLD_SEC

    private fun wantsStandIn() = holdLeft <= 0f && (table.getValue(place).standIn || worldQuiet()) && voices.values.none { it.playing }

    private fun standInSounding() = place == MusicPlace.WORLD && wantsStandIn()

    private fun standInVolume() =
        (SoundTuning.MUSIC_STAND_IN_PHRASE * MusicPlan.level(place, mood, stroking, stepBackLeft > 0f) /
            SoundTuning.MUSIC_WORLD_LEVEL).coerceIn(0f, 1f)

    private fun wantedPiece(): MusicPiece? = when {
        !paperOpen && place == MusicPlace.DESK -> null
        place == MusicPlace.DESK && deskDelayLeft > 0f -> null
        holdLeft > 0f || restLeft > 0f || worldQuiet() -> null
        else -> table.getValue(place).takeUnless { it.standIn }
    }

    private fun wantedLevel() = MusicPlan.level(place, mood, stroking, stepBackLeft > 0f)

    /** Gives way with a fade whatever should not play now, and starts what should once the way is clear. */
    private fun reconcile() {
        if (!foreground) return
        val want = wantedPiece()
        for (v in voices.values) {
            if (v.state == State.ON && v.piece != want) fadeOut(v)
        }
        val wanted = want?.let { voices[it] } ?: return
        if (voices.values.any { it !== wanted && it.state == State.FADING_OUT }) return
        if (wanted.state == State.OFF || wanted.state == State.PAUSED) startVoice(wanted)
    }

    private fun fadeOut(v: Voice) {
        v.state = State.FADING_OUT
        // After the seal the desk's piece goes out under the rods and the paper, which take over from it.
        val ms = when {
            place == MusicPlace.WAIT && SoundTuning.NEW_WAY_IN -> SoundTuning.MUSIC_SEAL_FADE_MS
            worldQuiet() -> SoundTuning.MUSIC_WORLD_FADE_MS
            else -> SoundTuning.MUSIC_FADE_OUT_MS
        }
        v.outLeft = ms / 1000f
        for (s in v.slots) s.ctrl?.takeIf { it.isPlaying }?.fade(0f, ms)
    }

    private fun startVoice(v: Voice) {
        v.level = wantedLevel()
        if (v.state == State.PAUSED && resumeSlot(v.leadSlot)) {
            v.state = State.ON
            v.leadSlot.ctrl?.fade(v.level, SoundTuning.MUSIC_FADE_IN_MS)
            backend.logInfo("music_resume piece=${v.piece.name.lowercase()}")
            return
        }
        v.state = State.OFF
        if (!startSlot(v.leadSlot, v.level, SoundTuning.MUSIC_FADE_IN_MS)) {
            if (!startSlot(v.otherSlot, v.level, SoundTuning.MUSIC_FADE_IN_MS)) return
            v.lead = 1 - v.lead
        }
        v.state = State.ON
        backend.logInfo("music_start piece=${v.piece.name.lowercase()}")
    }

    private fun startSlot(slot: Slot, level: Float, fadeMs: Long): Boolean {
        if (slot.retryLeft > 0f) return false
        val started = runCatching {
            val ent = entity ?: makeEntity().also { entity = it }
            val c = slot.ctrl ?: ent.prepare(slot.asset)?.also { slot.ctrl = it } ?: return@runCatching false
            c.stop()
            c.setLoop(false)
            c.setVolume(0f)
            c.play()
            if (!c.isPlaying) return@runCatching false
            slot.durationMs = c.durationMs
            c.fade(level, fadeMs)
            true
        }.getOrDefault(false)
        if (!started) {
            slot.close()
            slot.retryLeft = SoundTuning.MUSIC_RETRY_SEC
            backend.logWarn("sound_start_failed label=${slot.asset.label}")
        }
        return started
    }

    private fun resumeSlot(slot: Slot): Boolean {
        val ctrl = slot.ctrl ?: return false
        val resumed = runCatching {
            ctrl.setVolume(0f)
            ctrl.resume()
            ctrl.isPlaying
        }.getOrDefault(false)
        if (!resumed) slot.close()
        return resumed
    }

    private fun resumePlayingVoice(v: Voice) {
        if (v.state == State.FADING_OUT) {
            finishFade(v)
            return
        }
        if (resumeSlot(v.leadSlot)) {
            if (v.overlapping) v.otherSlot.ctrl?.stop()
        } else if (v.overlapping && resumeSlot(v.otherSlot)) {
            v.lead = 1 - v.lead
        }
        v.overlapping = false
        val lead = v.leadSlot.ctrl
        if (lead == null) closeVoice(v) else lead.fade(v.level, SoundTuning.MUSIC_FADE_IN_MS)
    }

    private fun tickVoice(v: Voice, dt: Float) {
        for (slot in v.slots) slot.retryLeft = (slot.retryLeft - dt).coerceAtLeast(0f)
        if (!v.playing) return

        if (v.leadSlot.ctrl?.isPlaying != true) {
            v.leadSlot.close()
            if (v.overlapping && v.otherSlot.ctrl?.isPlaying == true) {
                v.lead = 1 - v.lead
                if (v.state == State.ON) v.leadSlot.ctrl?.setVolume(v.level)
            } else {
                if (v.state == State.ON && v.piece.restSec > 0f && v.leftMs <= SoundTuning.MUSIC_END_MS) restLeft = v.piece.restSec
                closeVoice(v)
            }
            v.overlapping = false
        }
        if (v.overlapping && v.otherSlot.ctrl?.isPlaying != true) {
            v.otherSlot.ctrl?.stop()
            v.overlapping = false
        }

        when (v.state) {
            State.FADING_OUT -> {
                v.outLeft -= dt
                if (v.outLeft <= 0f) finishFade(v)
            }
            State.ON -> {
                if (v.overlapping) return
                val lead = v.leadSlot.ctrl ?: return
                val duration = v.leadSlot.durationMs.takeIf { it > 0 } ?: (v.piece.lengthSec * 1000).toLong()
                val remaining = duration - lead.playbackPositionMs
                if (v.piece.restSec > 0f) {
                    v.leftMs = remaining
                } else if (remaining in 1..SoundTuning.MUSIC_CROSSFADE_MS) {
                    crossfade(v, lead, remaining)
                }
            }
            else -> Unit
        }
    }

    /** The second player starts at the actual playhead's last few seconds. */
    private fun crossfade(v: Voice, lead: SoundControllerHandle, durationMs: Long) {
        if (!startSlot(v.otherSlot, v.level, durationMs)) return
        lead.fade(0f, durationMs)
        v.lead = 1 - v.lead
        v.overlapping = true
    }

    private fun finishFade(v: Voice) {
        if (v.piece == table.getValue(MusicPlace.DESK)) {
            // Only the lead keeps its place; an outgoing loop player is let go.
            if (v.overlapping) v.otherSlot.ctrl?.stop()
            v.leadSlot.ctrl?.pause()
            v.overlapping = false
            v.state = State.PAUSED
            backend.logInfo("music_pause piece=${v.piece.name.lowercase()}")
        } else {
            closeVoice(v)
        }
    }

    private fun closeVoice(v: Voice) {
        for (slot in v.slots) slot.close()
        v.state = State.OFF
        v.overlapping = false
        v.leftMs = Long.MAX_VALUE
    }

    private fun applyLevel() {
        val level = wantedLevel()
        for (v in voices.values) {
            if (v.state != State.ON || kotlin.math.abs(level - v.level) < 0.005f) continue
            val ms = if (level < v.level) SoundTuning.MUSIC_LEVEL_DOWN_MS else SoundTuning.MUSIC_LEVEL_UP_MS
            v.slots[v.lead].ctrl?.fade(level, ms)
            v.level = level
        }
    }
}
