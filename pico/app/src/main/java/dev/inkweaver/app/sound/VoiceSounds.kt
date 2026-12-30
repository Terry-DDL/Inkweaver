package dev.inkweaver.app.sound

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.Box
import dev.inkweaver.app.form.LegGuard
import dev.inkweaver.app.form.LifeDefaults
import dev.inkweaver.app.form.LifeTemper
import dev.inkweaver.app.form.LifeVoice
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Part
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.SubjectMaterial
import dev.inkweaver.app.form.Voice
import dev.inkweaver.app.form.VoiceFamily
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The one-shot sound for each sound family (IW-33/IW-40) and legacy [Voice]. Every non-silent family, including
 * non-living voices (`BELL`, `WOOD`, `STRING`, `WATER`, `WIND`), resolves to a gentle sound shaped by pitch and size.
 */
object VoiceSounds {
    private val AUTHORED = setOf(
        VoiceFamily.MEOW, VoiceFamily.BARK, VoiceFamily.CHIRP, VoiceFamily.NEIGH, VoiceFamily.MOO,
        VoiceFamily.ROAR, VoiceFamily.GROWL, VoiceFamily.HISS, VoiceFamily.SQUEAK,
        VoiceFamily.GRUNT, VoiceFamily.BLEAT, VoiceFamily.CROAK, VoiceFamily.SONG,
    )

    /** Longest variant of each living call, in seconds, from the file headers. */
    private val FILE_SECONDS = mapOf(
        SoundEvent.VOICE_CAT to 0.549833f,
        SoundEvent.VOICE_DOG to 0.650000f,
        SoundEvent.VOICE_BIRD to 1.400000f,
        SoundEvent.VOICE_HORSE to 1.235167f,
        SoundEvent.VOICE_COW to 1.610917f,
        SoundEvent.VOICE_ROAR to 2.064542f,
        SoundEvent.VOICE_GROWL to 2.199958f,
        SoundEvent.VOICE_HISS to 0.900000f,
        SoundEvent.VOICE_SQUEAK to 0.400000f,
        SoundEvent.VOICE_BLEAT to 0.709708f,
        SoundEvent.VOICE_CROAK to 1.000000f,
        SoundEvent.VOICE_SONG to 3.400000f,
        SoundEvent.VOICE_GRUNT to 0.480000f,
    )

    fun fileSeconds(event: SoundEvent): Float = FILE_SECONDS[event] ?: 0f

    fun eventFor(family: VoiceFamily): SoundEvent? = when (family) {
        VoiceFamily.MEOW -> SoundEvent.VOICE_CAT
        VoiceFamily.BARK -> SoundEvent.VOICE_DOG
        VoiceFamily.CHIRP -> SoundEvent.VOICE_BIRD
        VoiceFamily.NEIGH -> SoundEvent.VOICE_HORSE
        VoiceFamily.MOO -> SoundEvent.VOICE_COW
        VoiceFamily.ROAR -> SoundEvent.VOICE_ROAR
        VoiceFamily.GROWL -> SoundEvent.VOICE_GROWL
        VoiceFamily.HISS -> SoundEvent.VOICE_HISS
        VoiceFamily.SQUEAK -> SoundEvent.VOICE_SQUEAK
        VoiceFamily.GRUNT -> SoundEvent.VOICE_GRUNT
        VoiceFamily.BLEAT -> SoundEvent.VOICE_BLEAT
        VoiceFamily.CROAK -> SoundEvent.VOICE_CROAK
        VoiceFamily.SONG -> SoundEvent.VOICE_SONG
        VoiceFamily.BELL -> SoundEvent.CHIME
        VoiceFamily.WOOD -> SoundEvent.FX_WOOD
        VoiceFamily.STRING -> SoundEvent.GUQIN_PLUCK
        VoiceFamily.WATER -> SoundEvent.BUBBLE
        VoiceFamily.WIND -> SoundEvent.FX_WHOOSH
        VoiceFamily.NONE -> null
    }

    /** The call stored on [voice]. Size no longer chooses another event. */
    fun eventFor(voice: LifeVoice, size: Float): SoundEvent? {
        if (size.isNaN()) return null
        return eventFor(voice.family)
    }

    /** Shapes a [LifeVoice] call with volume scale and SDK playback speed from `size` + `voice.pitch`. */
    fun callCue(voice: LifeVoice, size: Float = 0.4f, gainScale: Float = 1f): SoundCue? =
        cue(eventFor(voice, size), voice, size, gainScale)

    /** The same for a mounted call: its stored event, not looked up again. */
    fun callCue(call: MountedVoice, size: Float, gainScale: Float): SoundCue? =
        cue(call.event.takeUnless { size.isNaN() }, call.voice, size, gainScale)

    private fun cue(ev: SoundEvent?, voice: LifeVoice, size: Float, gainScale: Float): SoundCue? {
        if (ev == null) return null
        val sizePitch = SoundTuning.PITCH_SMALL + (SoundTuning.PITCH_LARGE - SoundTuning.PITCH_SMALL) * size.coerceIn(0f, 1f)
        val speed = (sizePitch * (1f + voice.pitch.coerceIn(-1f, 1f) * SoundTuning.VOICE_PITCH_RANGE))
            .coerceIn(SoundTuning.PITCH_MIN, SoundTuning.PITCH_MAX)
        val vol = (SoundTuning.eventVolume(ev) * gainScale).coerceIn(0.05f, 0.85f)
        return SoundCue(event = ev, volume = vol, speed = speed)
    }

    /** Resolves the call once and keeps its word, its sound and whether it offers itself. */
    fun mount(
        voice: LifeVoice,
        size: Float,
        legs: Int,
        winged: Boolean,
        water: Boolean,
        living: Boolean,
        thickOverLength: Float = 0f,
        legOverLength: Float = Float.POSITIVE_INFINITY,
    ): MountedVoice = of(resolve(voice, size, legs, winged, water, living, thickOverLength, legOverLength), living)

    /** Wraps a call that is already resolved. Does not choose again. */
    fun of(voice: LifeVoice, living: Boolean = true): MountedVoice {
        val event = eventFor(voice.family)
        return MountedVoice(
            voice = voice,
            event = event,
            word = event?.let(::signWord),
            offersItself = living && event?.name?.startsWith("VOICE_") == true,
        )
    }

    /**
     * The one place a call is chosen. An authored animal family stays, and a thing keeps whatever it was given. A
     * living being with no animal call takes one from its size, legs and proportions, and that choice is stored.
     */
    fun resolve(
        voice: LifeVoice,
        size: Float,
        legs: Int,
        winged: Boolean,
        water: Boolean,
        living: Boolean,
        thickOverLength: Float = 0f,
        legOverLength: Float = Float.POSITIVE_INFINITY,
    ): LifeVoice {
        if (!living || voice.family in AUTHORED) return voice.copy(legs = -1)
        val carried = voice.copy(
            legs = if (voice.legs >= 0) voice.legs else legs.coerceAtLeast(0),
            winged = voice.winged || winged,
            water = voice.water || water || voice.family == VoiceFamily.WATER,
        )
        return carried.copy(family = familyOf(kindCall(carried, size, thickOverLength, legOverLength)), legs = -1)
    }

    fun signWord(event: SoundEvent): String = when (event) {
        SoundEvent.VOICE_CAT -> "Meow"
        SoundEvent.VOICE_DOG -> "Bark"
        SoundEvent.VOICE_BIRD -> "Sing"
        SoundEvent.VOICE_HORSE -> "Neigh"
        SoundEvent.VOICE_COW -> "Moo"
        SoundEvent.VOICE_ROAR -> "Roar"
        SoundEvent.VOICE_GROWL -> "Growl"
        SoundEvent.VOICE_HISS -> "Hiss"
        SoundEvent.VOICE_SQUEAK -> "Squeak"
        SoundEvent.VOICE_BLEAT -> "Bleat"
        SoundEvent.VOICE_CROAK -> "Croak"
        SoundEvent.VOICE_SONG -> "Song"
        SoundEvent.VOICE_GRUNT -> "Grunt"
        else -> "Call"
    }

    private fun kindCall(
        voice: LifeVoice,
        size: Float,
        thickOverLength: Float,
        legOverLength: Float,
    ): SoundEvent {
        val s = size.coerceIn(0f, 1f)
        if (voice.water) return if (s >= 0.7f) SoundEvent.VOICE_SONG else SoundEvent.VOICE_CROAK
        if (voice.winged) return SoundEvent.VOICE_BIRD
        val legs = voice.legs
        val stout = legs >= 4 && thickOverLength >= 0.5f && legOverLength.isFinite() && legOverLength <= thickOverLength
        if (stout) return SoundEvent.VOICE_GRUNT
        return when {
            legs >= 4 && s >= 0.7f -> SoundEvent.VOICE_ROAR
            legs >= 4 && s >= 0.55f -> SoundEvent.VOICE_GRUNT
            legs >= 4 && s >= 0.40f -> SoundEvent.VOICE_BLEAT
            legs >= 4 && s >= 0.22f -> SoundEvent.VOICE_GROWL
            legs >= 4 -> SoundEvent.VOICE_SQUEAK
            legs >= 2 && s >= 0.75f -> SoundEvent.VOICE_ROAR
            legs >= 2 && s >= 0.45f -> SoundEvent.VOICE_DOG
            legs >= 2 -> SoundEvent.VOICE_CAT
            s >= 0.7f -> SoundEvent.VOICE_ROAR
            s >= 0.4f -> SoundEvent.VOICE_GROWL
            else -> SoundEvent.VOICE_HISS
        }
    }

    private fun familyOf(event: SoundEvent): VoiceFamily = when (event) {
        SoundEvent.VOICE_CAT -> VoiceFamily.MEOW
        SoundEvent.VOICE_DOG -> VoiceFamily.BARK
        SoundEvent.VOICE_BIRD -> VoiceFamily.CHIRP
        SoundEvent.VOICE_HORSE -> VoiceFamily.NEIGH
        SoundEvent.VOICE_COW -> VoiceFamily.MOO
        SoundEvent.VOICE_ROAR -> VoiceFamily.ROAR
        SoundEvent.VOICE_GROWL -> VoiceFamily.GROWL
        SoundEvent.VOICE_GRUNT -> VoiceFamily.GRUNT
        SoundEvent.VOICE_BLEAT -> VoiceFamily.BLEAT
        SoundEvent.VOICE_CROAK -> VoiceFamily.CROAK
        SoundEvent.VOICE_SONG -> VoiceFamily.SONG
        SoundEvent.VOICE_HISS -> VoiceFamily.HISS
        SoundEvent.VOICE_SQUEAK -> VoiceFamily.SQUEAK
        else -> VoiceFamily.NONE
    }

    /**
     * The feeling of one call, from the being's temper and how it was asked: an idle call is calm, a touch (full gain)
     * or someone coming near wakes its temper.
     */
    fun feelingFor(temper: LifeTemper?, gainScale: Float): Feeling {
        if (gainScale <= SoundTuning.IDLE_CALL_GAIN) return Feeling.CALM
        val t = temper ?: LifeTemper()
        val touched = gainScale > SoundTuning.NEAR_CALL_GAIN
        // A touch is closer than a step nearer, so less anger is enough.
        val anger = t.anger + if (touched) 0.1f else 0f
        return when {
            anger >= 0.6f && anger >= t.fear -> Feeling.ANGRY
            t.fear >= 0.55f && t.fear > t.curiosity -> Feeling.AFRAID
            t.curiosity >= 0.4f -> Feeling.CURIOUS
            else -> Feeling.CALM
        }
    }

    /**
     * A voice for anything: the family's sound at the speed of the being's size and pitch, said the way it feels, over a
     * quiet touch of what it is made of. No list of names. The first layer is the voice itself; the rest may be left out.
     */
    fun compose(
        voice: LifeVoice,
        size: Float,
        gainScale: Float,
        material: SubjectMaterial?,
        feeling: Feeling,
    ): List<VoiceLayer> {
        val body = callCue(voice, size, gainScale) ?: return emptyList()
        fun shaped(cue: SoundCue, speed: Float, volume: Float) = SoundCue(
            cue.event,
            (cue.volume * volume).coerceIn(0.03f, 0.85f),
            (cue.speed * speed).coerceIn(SoundTuning.PITCH_MIN, SoundTuning.PITCH_MAX),
        )
        val layers = ArrayList<VoiceLayer>()
        for ((delay, speed, volume) in feeling.calls) layers += VoiceLayer(shaped(body, speed, volume), delay)
        // Anger adds a growl to an animal's call only, never to the sound of a thing.
        if (feeling == Feeling.ANGRY && body.event != SoundEvent.VOICE_GROWL && body.event.name.startsWith("VOICE_")) {
            layers.add(1, VoiceLayer(shaped(body.copy(event = SoundEvent.VOICE_GROWL), 0.85f, 0.6f), 0f))
        }
        val touch = when (material) {
            SubjectMaterial.WOOD, SubjectMaterial.SHELL -> SoundEvent.FX_WOOD
            SubjectMaterial.METAL -> SoundEvent.FX_METAL
            SubjectMaterial.STONE -> SoundEvent.FX_STONE
            SubjectMaterial.PAPER, SubjectMaterial.AIR -> SoundEvent.FX_WHOOSH
            SubjectMaterial.WATER -> SoundEvent.BUBBLE
            SubjectMaterial.SOFT, null -> null
        }
        if (touch != null && touch != body.event) {
            layers.add(1, VoiceLayer(shaped(body.copy(event = touch), 1f, 0.35f), 0f))
        }
        return layers
    }

    /** The sound a legacy [Voice] plays, or null when silent. */
    fun eventFor(voice: Voice): SoundEvent? = eventFor(LifeDefaults.voiceFrom(voice))

    /**
     * Thickness against length, and the longest leg against that same length.
     * Legs and wings are left out of the body, so a long stride is not counted as a thick trunk.
     */
    fun proportions(parts: List<Part>): BodyProportions {
        var legCount = 0
        var longestLeg = 0f
        for (part in parts) {
            if (!LegGuard.isLeg(part)) continue
            val limb = part as Limb
            legCount += if (limb.mirror) 2 else 1
            val length = chainLength(limb)
            if (length > longestLeg) longestLeg = length
        }
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        var any = false
        fun expand(x0: Float, x1: Float, y0: Float, y1: Float, z0: Float, z1: Float, mirror: Boolean) {
            minX = minOf(minX, x0); maxX = maxOf(maxX, x1)
            minY = minOf(minY, y0); maxY = maxOf(maxY, y1)
            minZ = minOf(minZ, z0); maxZ = maxOf(maxZ, z1)
            if (mirror) {
                minZ = minOf(minZ, -z1); maxZ = maxOf(maxZ, -z0)
            }
            any = true
        }
        for (part in parts) {
            if (LegGuard.isLeg(part)) continue
            when (part) {
                is Limb -> {
                    if (part.move == PartMove.FLAP || part.move == PartMove.WAG) continue
                    var i = 0
                    while (i + 3 < part.nodes.size) {
                        val r = part.nodes[i + 3]
                        val x = part.nodes[i]; val y = part.nodes[i + 1]; val z = part.nodes[i + 2]
                        expand(x - r, x + r, y - r, y + r, z - r, z + r, part.mirror)
                        i += 4
                    }
                }
                is Ball -> if (!part.cut) {
                    val c = part.center
                    expand(
                        c.x - part.radii.x, c.x + part.radii.x,
                        c.y - part.radii.y, c.y + part.radii.y,
                        c.z - part.radii.z, c.z + part.radii.z,
                        part.mirror,
                    )
                }
                is Box -> {
                    val yaw = part.yaw * (PI.toFloat() / 180f)
                    val c = abs(cos(yaw)); val s = abs(sin(yaw))
                    val ex = part.half.x * c + part.half.z * s
                    val ez = part.half.x * s + part.half.z * c
                    val o = part.center
                    expand(o.x - ex, o.x + ex, o.y - part.half.y, o.y + part.half.y, o.z - ez, o.z + ez, part.mirror)
                }
            }
        }
        if (!any) return BodyProportions(0f, Float.POSITIVE_INFINITY, legCount)
        val spans = floatArrayOf(
            (maxX - minX).coerceAtLeast(0f),
            (maxY - minY).coerceAtLeast(0f),
            (maxZ - minZ).coerceAtLeast(0f),
        )
        spans.sort()
        val length = spans[2].coerceAtLeast(1e-3f)
        val legOver = if (legCount == 0 || longestLeg <= 0f) Float.POSITIVE_INFINITY else longestLeg / length
        return BodyProportions(spans[1] / length, legOver, legCount)
    }

    private fun chainLength(limb: Limb): Float {
        val n = limb.nodes.size / 4
        if (n < 2) return 0f
        var length = 0f
        for (i in 1 until n) {
            val a = (i - 1) * 4
            val b = i * 4
            val dx = limb.nodes[b] - limb.nodes[a]
            val dy = limb.nodes[b + 1] - limb.nodes[a + 1]
            val dz = limb.nodes[b + 2] - limb.nodes[a + 2]
            length += hypot(dx, hypot(dy, dz))
        }
        return length
    }
}

/** How thick a body is against its length, and how long its longest leg is against that length. */
/**
 * The one call of a being, made once at mounting. The sign, its picture, the mouth, the sound and the
 * roar strength read this and do not choose again.
 */
class MountedVoice(
    val voice: LifeVoice,
    val event: SoundEvent?,
    val word: String?,
    /** A living call may be added when the being did not already author one. */
    val offersItself: Boolean,
) {
    var gain: Float = 1f
        internal set

    val silent: Boolean get() = event == null
}

data class BodyProportions(val thickOverLength: Float, val legOverLength: Float, val legs: Int)

/** How a being feels as it calls: its calls as (seconds after, speed, volume) of the plain call. */
enum class Feeling(val calls: List<Triple<Float, Float, Float>>) {
    CALM(listOf(Triple(0f, 0.95f, 0.85f))),
    /** Asks twice, the second higher. */
    CURIOUS(listOf(Triple(0f, 1f, 0.8f), Triple(0.45f, 1.13f, 0.9f))),
    /** Short, high and quiet, again and again. */
    AFRAID(listOf(Triple(0f, 1.18f, 0.65f), Triple(0.2f, 1.25f, 0.5f), Triple(0.43f, 1.21f, 0.4f))),
    /** Low and strong. */
    ANGRY(listOf(Triple(0f, 0.84f, 1.2f))),
}

/** One part of a composed call. */
data class VoiceLayer(val cue: SoundCue, val delaySec: Float)

/** What the voice needs to know of the being beside its family, pitch and size. */
data class VoiceTraits(val material: SubjectMaterial? = null, val temper: LifeTemper? = null)
