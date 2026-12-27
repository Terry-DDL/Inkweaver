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
 * may the phrases that come now and then sound over it.
 */
enum class MusicPiece(val file: String, val lengthSec: Float, val sameKeyAsGuqin: Boolean = false) {
    /** "Lotus Pond", BiteMe Games, CC0 1.0. Chosen by the owner for the desk. */
    LOTUS_POND("audio/music_lotus_pond.wav", 64f),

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
        MusicPlace.DESK to MusicPiece.LOTUS_POND,
        MusicPlace.WAIT to MusicPiece.LOTUS_POND,
        MusicPlace.WORLD to MusicPiece.STAND_IN,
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
    }

    private enum class State { OFF, ON, FADING_OUT, PAUSED }

    private class Voice(val piece: MusicPiece, val slots: List<Slot>) {
        var state = State.OFF
        var lead = 0
        var clock = 0f
        var crossLeft = 0f
        var outLeft = 0f
        var level = 0f

        val playing: Boolean get() = state == State.ON || state == State.FADING_OUT
        val controllers: Int get() = slots.count { it.ctrl != null && (it.ctrl?.isPlaying == true) }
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
    private var phraseDueSec = 0f

    /** The stand-in plays its guqin phrase through this, with a volume 0 to 1. Set by [WorldSound]. */
    var onStandInPhrase: (Float) -> Unit = {}

    /** The piece that is in the air, or null. */
    val audiblePiece: MusicPiece? get() = voices.values.firstOrNull { it.state == State.ON }?.piece
        ?: if (standInSounding()) MusicPiece.STAND_IN else null

    /** Number of players that are playing now (two while a loop cross-fades). */
    val playerCount: Int get() = voices.values.sumOf { it.controllers }

    /** Number of pieces whose players are playing at once, for the "never two at once" check. */
    val pieceCount: Int get() = voices.values.count { it.controllers > 0 }

    /** The paused or playing position of the desk piece, in seconds into its loop. */
    fun position(piece: MusicPiece): Float = voices[piece]?.clock ?: 0f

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
            for ((i, s) in v.slots.withIndex()) {
                val c = s.ctrl ?: continue
                if (!value) { if (c.isPlaying) c.pause() } else if (i == v.lead || v.crossLeft > 0f) c.resume()
            }
        }
    }

    fun tick(dt: Float) {
        if (released || !foreground) return
        if (holdLeft > 0f) holdLeft -= dt
        if (place == MusicPlace.DESK && paperOpen && deskDelayLeft > 0f) deskDelayLeft -= dt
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

    private fun wantsStandIn() = holdLeft <= 0f && table.getValue(place).standIn && voices.values.none { it.playing }

    private fun standInSounding() = place == MusicPlace.WORLD && wantsStandIn()

    private fun standInVolume() =
        (SoundTuning.MUSIC_STAND_IN_PHRASE * MusicPlan.level(place, mood, stroking, stepBackLeft > 0f) /
            SoundTuning.MUSIC_WORLD_LEVEL).coerceIn(0f, 1f)

    private fun wantedPiece(): MusicPiece? = when {
        !paperOpen && place == MusicPlace.DESK -> null
        place == MusicPlace.DESK && deskDelayLeft > 0f -> null
        holdLeft > 0f -> null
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
        v.outLeft = SoundTuning.MUSIC_FADE_OUT_MS / 1000f
        for (s in v.slots) s.ctrl?.takeIf { it.isPlaying }?.fade(0f, SoundTuning.MUSIC_FADE_OUT_MS)
    }

    private fun startVoice(v: Voice) {
        val level = wantedLevel()
        v.level = level
        if (v.state == State.PAUSED) {
            val c = v.slots[v.lead].ctrl
            if (c != null) {
                c.setVolume(0f)
                c.resume()
                c.fade(level, SoundTuning.MUSIC_FADE_IN_MS)
                v.state = State.ON
                backend.logInfo("music_resume piece=${v.piece.name.lowercase()} at=${"%.1f".format(v.clock)}")
                return
            }
        }
        v.clock = 0f
        v.crossLeft = 0f
        v.lead = 0
        if (!startSlot(v, v.slots[0], level, SoundTuning.MUSIC_FADE_IN_MS)) return
        v.state = State.ON
        backend.logInfo("music_start piece=${v.piece.name.lowercase()}")
    }

    private fun startSlot(v: Voice, slot: Slot, level: Float, fadeMs: Long): Boolean {
        val ent = entity ?: makeEntity().also { entity = it }
        val c = slot.ctrl ?: ent.prepare(slot.asset)?.also { slot.ctrl = it } ?: run {
            backend.logWarn("sound_prepare_failed label=mus_${v.piece.name.lowercase()}")
            return false
        }
        if (c.isPlaying) c.stop()
        c.setLoop(false)
        c.setVolume(0f)
        c.play()
        c.fade(level, fadeMs)
        return true
    }

    private fun tickVoice(v: Voice, dt: Float) {
        when (v.state) {
            State.FADING_OUT -> {
                v.outLeft -= dt
                if (v.outLeft <= 0f) {
                    // The desk piece is kept where it was; any other piece is let go.
                    if (v.piece == table.getValue(MusicPlace.DESK)) pauseVoice(v) else closeVoice(v)
                }
            }
            State.ON -> {
                v.clock += dt
                if (v.crossLeft > 0f) {
                    v.crossLeft -= dt
                    if (v.crossLeft <= 0f) v.slots[1 - v.lead].ctrl?.stop()
                }
                if (v.crossLeft <= 0f && v.clock >= v.piece.lengthSec - SoundTuning.MUSIC_CROSSFADE_MS / 1000f) crossfade(v)
            }
            else -> Unit
        }
    }

    /** The other player starts from the top while this one runs out: the loop has no joint. */
    private fun crossfade(v: Voice) {
        val old = v.slots[v.lead]
        val next = v.slots[1 - v.lead]
        if (!startSlot(v, next, v.level, SoundTuning.MUSIC_CROSSFADE_MS)) return
        old.ctrl?.fade(0f, SoundTuning.MUSIC_CROSSFADE_MS)
        v.lead = 1 - v.lead
        v.clock = 0f
        v.crossLeft = SoundTuning.MUSIC_CROSSFADE_MS / 1000f
    }

    private fun pauseVoice(v: Voice) {
        // Only the lead keeps its place; a player still running out is let go.
        v.slots[1 - v.lead].ctrl?.stop()
        v.slots[v.lead].ctrl?.pause()
        v.crossLeft = 0f
        v.state = State.PAUSED
        backend.logInfo("music_pause piece=${v.piece.name.lowercase()} at=${"%.1f".format(v.clock)}")
    }

    private fun closeVoice(v: Voice) {
        for (s in v.slots) {
            val c = s.ctrl ?: continue
            runCatching { c.stop() }
            runCatching { c.close() }
            s.ctrl = null
        }
        v.state = State.OFF
        v.clock = 0f
        v.crossLeft = 0f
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
