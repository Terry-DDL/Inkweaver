package dev.inkweaver.app.sound

import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.paint.PaintedWorld
import kotlin.math.hypot
import kotlin.math.max

/**
 * What is heard in a painted world. Pure data: it names the sound files but plays nothing. The PICO Spatial SDK plays
 * them (see `docs/sound-design.md`). The same world always gives the same plan, so a scene sounds the same each time.
 *
 * The plan has an [ambient] bed and a [middle] layer all around the listener, up to [MAX_POINTS] quiet [points] that
 * belong to things in the picture, and the [rare] single sounds of the place. All of it comes from the setting, ground,
 * mood and things of the world. Event sounds are named once in [SoundEvent].
 */
class SoundPlan internal constructor(
    /** The bed: wind or water all around. */
    val ambient: AmbientLoop,
    val points: List<PointSound>,
    /** A second, quieter layer of another length that drifts against the bed. */
    val middle: MiddleLoop = MiddleLoop.NONE,
    /** Single sounds that come now and then; empty where the world is still. */
    val rare: List<SoundEvent> = emptyList(),
    /** Material and temper of the drawn being, for its voice. */
    val traits: VoiceTraits = VoiceTraits(),
    /** The mood of the world: the music under it is quieter in a storm or at night. */
    val mood: Mood? = null,
) {
    companion object {
        /** At most this many point sounds: with the two layers they leave room for calls and single sounds. */
        const val MAX_POINTS = 2

        /** The listener stands here at first; point gains fall off with distance from it. */
        private const val HOME_Z = 7f
        private const val NEAR = 6f
        private const val FAR = 22f

        fun of(world: PaintedWorld, life: LifePlan? = null): SoundPlan {
            val points = pickPoints(world)
            val reeds = world.fields.any { PointVoice.ofField(it.name) == PointVoice.REED_WATER }
            val openSea = world.setting == Setting.WATER && !reeds
            return Scape.of(world.setting, world.ground, world.mood, openSea).let {
                SoundPlan(it.ambient, points, it.middle, it.rare, VoiceTraits(life?.material, life?.temper), world.mood)
            }
        }

        /**
         * Chooses the point sounds from the things the world already contains, nearest to the first viewpoint first, so
         * a crowded far edge never drowns a near reed. Deterministic: sorted by distance then by a stable key.
         */
        private fun pickPoints(world: PaintedWorld): List<PointSound> {
            val found = ArrayList<PointSound>()
            // Clusters of moving items: fish and jellyfish under water murmur, a lantern chimes faintly, birds sing.
            for (mover in world.movers) {
                val voice = PointVoice.of(mover.kind) ?: continue
                val (x, y, z) = centroid(mover.items.map { Triple(it.x, it.y, it.z) }) ?: continue
                found.add(point(voice, x, y, z, mover.items.size))
            }
            // Plant beds that stand for water or rustling leaves, grouped by what they are.
            val beds = HashMap<PointVoice, MutableList<FloatArray>>()
            for (field in world.fields) {
                val voice = PointVoice.ofField(field.name) ?: continue
                val list = beds.getOrPut(voice) { ArrayList() }
                var i = 0
                while (i < field.copies.size) {
                    list.add(floatArrayOf(field.copies[i], field.copies[i + 1], field.copies[i + 2]))
                    i += 5
                }
            }
            for ((voice, copies) in beds) {
                val (x, y, z) = centroid(copies.map { Triple(it[0], it[1], it[2]) }) ?: continue
                found.add(point(voice, x, y, z, copies.size))
            }
            return found.sortedWith(compareBy({ dist(it.x, it.y, it.z) }, { it.file.ordinal }))
                .distinctBy { it.file }
                .take(MAX_POINTS)
        }

        private fun point(voice: PointVoice, x: Float, y: Float, z: Float, weight: Int): PointSound {
            val d = dist(x, y, z)
            val near = (1f - (d - NEAR) / (FAR - NEAR)).coerceIn(0.12f, 1f)
            val many = (0.6f + 0.1f * weight).coerceAtMost(1f)
            return PointSound(voice.file, x, y, z, (voice.gain * near * many).coerceIn(0f, 1f))
        }

        private fun dist(x: Float, y: Float, z: Float) = hypot(hypot(x, HOME_Z - z), y)

        private fun centroid(ps: List<Triple<Float, Float, Float>>): Triple<Float, Float, Float>? {
            if (ps.isEmpty()) return null
            var x = 0f; var y = 0f; var z = 0f
            for (p in ps) { x += p.first; y += p.second; z += p.third }
            val n = ps.size.toFloat()
            return Triple(x / n, y / n, z / n)
        }
    }
}

/** The bed that surrounds the listener. */
enum class AmbientLoop(val file: String) {
    MEADOW("audio/meadow.wav"),
    LAKE("audio/lake.wav"),
    SNOW("audio/snow.wav"),
    SAND("audio/sand.wav"),
    DEEP_WATER("audio/deep_water.wav"),
    SEA("audio/sea.wav"),
    STORM("audio/storm.wav"),
    NIGHT_AIR("audio/night_air.wav"),
    SNOWFALL("audio/snowfall.wav"),
    /** Among clouds the air is still. There is no loop; the plan names it so the caller can stay silent on purpose. */
    SILENCE("");

    val silent: Boolean get() = file.isEmpty()
}

/** The layer over the bed. */
enum class MiddleLoop(val file: String) {
    LEAVES("audio/leaves.wav"),
    REEDS("audio/reeds.wav"),
    WAVES("audio/waves.wav"),
    RAIN("audio/rain.wav"),
    NIGHT("audio/night.wav"),
    NONE("");

    val silent: Boolean get() = file.isEmpty()
}

/** Which layers a kind of place has. Pure rules over setting, ground and mood, so any drawing gets one. */
internal class Scape(val ambient: AmbientLoop, val middle: MiddleLoop, val rare: List<SoundEvent>) {
    companion object {
        fun of(setting: Setting?, ground: Ground, mood: Mood, openSea: Boolean): Scape {
            val night = mood == Mood.NIGHT
            val water = ground == Ground.WATER
            return when {
                setting == Setting.UNDERWATER ->
                    Scape(AmbientLoop.DEEP_WATER, MiddleLoop.NONE, listOf(SoundEvent.BUBBLE))
                mood == Mood.STORM ->
                    Scape(AmbientLoop.STORM, MiddleLoop.RAIN, listOf(SoundEvent.THUNDER, SoundEvent.GUST))
                // Falling snow swallows everything.
                mood == Mood.SNOW -> Scape(AmbientLoop.SNOWFALL, MiddleLoop.NONE, emptyList())
                ground == Ground.SNOW ->
                    Scape(AmbientLoop.SNOW, MiddleLoop.NONE, listOf(SoundEvent.GUST))
                ground == Ground.CLOUD ->
                    Scape(AmbientLoop.SILENCE, MiddleLoop.NONE, listOf(SoundEvent.GUST, SoundEvent.GUQIN_PHRASE))
                openSea -> Scape(
                    AmbientLoop.SEA, MiddleLoop.WAVES,
                    if (night) listOf(SoundEvent.DROP, SoundEvent.GUQIN_PHRASE) else listOf(SoundEvent.FAR_BIRD, SoundEvent.GUST),
                )
                night -> Scape(
                    if (water) AmbientLoop.LAKE else AmbientLoop.NIGHT_AIR,
                    MiddleLoop.NIGHT,
                    if (ground == Ground.SAND) listOf(SoundEvent.GUST, SoundEvent.GUQIN_PHRASE)
                    else listOf(SoundEvent.FROG, SoundEvent.DROP, SoundEvent.GUQIN_PHRASE),
                )
                water -> Scape(
                    AmbientLoop.LAKE, MiddleLoop.REEDS,
                    listOf(SoundEvent.DROP, SoundEvent.FAR_BIRD, SoundEvent.GUQIN_PHRASE),
                )
                ground == Ground.SAND ->
                    Scape(AmbientLoop.SAND, MiddleLoop.NONE, listOf(SoundEvent.GUST, SoundEvent.GUQIN_PHRASE))
                else -> Scape(
                    AmbientLoop.MEADOW, MiddleLoop.LEAVES,
                    listOf(SoundEvent.FAR_BIRD, SoundEvent.GUST, SoundEvent.GUQIN_PHRASE),
                )
            }
        }
    }
}

/**
 * One quiet sound that belongs to a thing in the picture, placed at [x], [y], [z] in metres with the listener's first
 * place as the origin, and a [gain] from 0 to 1. Played through the SDK's object (mono) audio.
 */
class PointSound(val file: PointFile, val x: Float, val y: Float, val z: Float, val gain: Float)

/** The looping files a point sound may use. Mono. */
enum class PointFile(val file: String) {
    WATER("audio/lake.wav"),
    DEEP("audio/deep_water.wav"),
    RUSTLE("audio/leaves.wav"),
    CHIME("audio/chimes.wav"),
}

/** Maps a thing in the world to the point sound it makes, and how loud it is at most. */
private enum class PointVoice(val file: PointFile, val gain: Float) {
    REED_WATER(PointFile.WATER, 0.6f),
    LEAF_RUSTLE(PointFile.RUSTLE, 0.35f),
    DEEP_MURMUR(PointFile.DEEP, 0.5f),
    LANTERN_CHIME(PointFile.CHIME, 0.3f);

    companion object {
        /** A moving item's voice, or none if it should stay silent. */
        fun of(kind: WorldKind): PointVoice? = when (kind) {
            WorldKind.LANTERN -> LANTERN_CHIME
            WorldKind.JELLYFISH, WorldKind.SMALL_FISH -> DEEP_MURMUR
            else -> null
        }

        /** A plant field's voice, matched on stable words in its name. */
        fun ofField(name: String): PointVoice? {
            val n = name.lowercase()
            return when {
                "lotus" in n || "reed" in n -> REED_WATER
                "coral" in n || "anemone" in n -> DEEP_MURMUR
                "grass" in n || "lawn" in n || "weed" in n || "feather" in n -> LEAF_RUSTLE
                else -> null
            }
        }
    }
}
