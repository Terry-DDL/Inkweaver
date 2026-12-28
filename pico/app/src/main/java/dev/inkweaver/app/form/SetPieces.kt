package dev.inkweaver.app.form

import dev.inkweaver.app.form.WorldKind.*

/** One thing in a set piece. [x] is to the right as seen from the middle of the world, [z] toward the middle, in metres. */
internal class Prop(val kind: WorldKind, val x: Float, val z: Float, val scale: Float = 1f, val turn: Float = 0f, val y: Float = 0f)

/** Things that belong together and are placed as one. With a [path], stepping stones lead to it. */
internal class SetPiece(val name: String, val path: Boolean, val props: List<Prop>)

/** The composed scenes of each ground. The first one of a list gets the best place in the first view. */
internal object SetPieces {
    internal const val TABLE = 0.44f
    /** The deck of the stilts, and the floor of a pavilion that stands on it. */
    internal const val DECK = 0.6f
    private const val FLOOR = DECK + 0.32f

    private fun piece(name: String, vararg props: Prop, path: Boolean = false) = SetPiece(name, path, props.toList())

    /** Compact pieces for the space beside the visitor, using the same meshes as the rest of the world. */
    fun nearAnswers(world: WorldPlan): List<List<Prop>> = when {
        world.ground == Ground.CLOUD || world.setting == Setting.AIR -> listOf(
            listOf(Prop(LANTERN, 0f, 0f, 0.75f, y = 1.05f)),
            listOf(Prop(CRANE, 0f, 0f, 0.53f, y = 1.95f)),
        )
        world.setting == Setting.UNDERWATER -> listOf(
            listOf(
                Prop(SMALL_FISH, -0.26f, 0f, 0.48f, y = 1.24f),
                Prop(SMALL_FISH, 0f, -0.24f, 0.48f, y = 1.36f),
                Prop(SMALL_FISH, 0.26f, 0f, 0.48f, y = 1.29f),
                Prop(SMALL_FISH, 0f, 0.24f, 0.48f, y = 1.16f),
            ),
            listOf(Prop(GIANT_CLAM, 0f, 0f, 0.65f)),
        )
        // Over water nothing that lives in it hangs in the air: the flower lies on it and the second answer flies.
        world.ground == Ground.WATER -> listOf(
            listOf(Prop(LOTUS, 0f, 0f, 0.55f)),
            listOf(Prop(CRANE, 0f, 0f, 0.53f, y = 1.95f)),
        )
        else -> listOf(
            listOf(Prop(LOW_TABLE, 0f, 0f, 0.82f), Prop(GUQIN, 0f, 0f, 0.82f, y = TABLE * 0.82f)),
            listOf(Prop(PLUM, 0f, 0f, 0.34f)),
        )
    }

    /** The guqin on its table, with a seat in front, incense beside it and a tree and a rock behind. */
    private fun guqin(tree: WorldKind, flower: WorldKind) = piece(
        "guqin", Prop(LOW_TABLE, 0f, 0.35f), Prop(GUQIN, 0f, 0.35f, y = TABLE), Prop(CUSHION, 0.05f, 1.1f, 1.1f),
        Prop(INCENSE_BURNER, -1.15f, 0.45f, 1.6f), Prop(tree, -1.35f, -1.35f, 0.95f, 0.6f), Prop(SCHOLAR_ROCK, 1.55f, -0.7f, 0.85f),
        Prop(flower, 0.95f, -0.35f, 0.9f), Prop(flower, 2.15f, -0.1f, 0.8f, 2f), path = true,
    )

    private val TEA = piece(
        "tea", Prop(LOW_TABLE, 0f, 0f), Prop(TEA_SET, 0.05f, 0f, 1.15f, 0.2f, TABLE), Prop(CUSHION, -1.2f, 0.1f), Prop(CUSHION, 1.2f, 0.05f, 1f, 1f),
        Prop(STONE_LANTERN, 1.75f, -0.8f), Prop(YOUNG_BAMBOO, -1.4f, -0.95f, 1.25f), Prop(YOUNG_BAMBOO, -0.7f, -1.25f, 1.1f, 2f), Prop(FERN, 0.75f, -0.95f),
    )

    private fun hut(vararg more: Prop) = piece("hut", Prop(HUT, 0f, -0.3f, 1f, 0.12f), *more)

    private val GRASS = listOf(
        guqin(PLUM, PEONY),
        piece(
            "pond", Prop(POND, 0f, 0f), Prop(BRIDGE, 0f, -0.15f, 0.92f, 0.45f), Prop(LOTUS, -0.95f, 0.85f, 0.62f), Prop(LOTUS, 1.05f, 0.55f, 0.55f, 2f), Prop(LOTUS, -0.75f, -0.95f, 0.6f, 4f),
            Prop(IRIS, -1.95f, 0.95f, 1.05f), Prop(IRIS, 2.1f, -0.75f, 1.15f, 1f), Prop(SILVER_GRASS, 0.9f, -2.1f),
        ),
        piece("grove", Prop(BAMBOO, -1.7f, -0.9f), Prop(BAMBOO, 1.9f, -1.3f, 0.9f, 2f), Prop(GATE, 0.35f, 0.35f, 0.85f), Prop(FENCE, -2.15f, 0.5f, 1f, 0.2f), Prop(FENCE, 2.75f, 0.35f, 1f, -0.25f), Prop(FERN, -1.1f, 0.75f), path = true),
        piece("peony rock", Prop(SCHOLAR_ROCK, 0f, -0.2f, 1.15f), Prop(PEONY, -1.05f, 0.3f, 1.15f), Prop(PEONY, 0.95f, 0.45f, 1.05f, 2f), Prop(PEONY, 0.1f, 0.85f, 0.85f, 4f), Prop(AZALEA, 1.6f, -0.35f, 1.2f), Prop(FERN, -0.6f, 0.95f, 0.8f)),
        TEA,
        piece("lantern", Prop(STONE_LANTERN, 0f, 0f, 1.2f), Prop(ROCK, -1.15f, -0.45f, 0.5f), Prop(AZALEA, 0.95f, -0.45f, 1.1f), Prop(FERN, -0.65f, 0.45f, 0.9f), Prop(IRIS, 0.65f, 0.4f, 0.9f), path = true),
        hut(Prop(WOODPILE, 1.95f, 0.1f, 1f, 0.3f), Prop(JAR, 1.35f, 0.75f), Prop(FENCE, -2.35f, 0.65f, 1f, 0.3f), Prop(PEONY, -1.35f, 0.85f), Prop(SILVER_GRASS, 2.3f, -0.95f)),
    )

    /** Rest places along a desert road, in the colours of old murals. */
    private val SAND = listOf(
        piece(
            "crescent spring", Prop(SPRING, 0f, 0.2f), Prop(PAVILION, -0.5f, -2.1f, 0.78f), Prop(POPLAR, 2.35f, -1.55f, 0.95f), Prop(WILLOW, -2.95f, -1.35f, 0.72f, 1f),
            Prop(REED, 2.35f, 0.15f, 1.15f), Prop(REED, -2.3f, 0.1f, 1.1f, 2f), Prop(IRIS, 1.55f, -0.6f, 1.1f),
        ),
        piece("poplars", Prop(POPLAR, -1.35f, -0.55f, 1.1f), Prop(POPLAR, 1.45f, -0.95f, 0.95f, 2f), Prop(POPLAR, 0.35f, 0.85f, 0.62f, 4f), Prop(DRIFTWOOD, -0.65f, 1.35f, 0.85f, 0.3f), Prop(CAMEL_THORN, 1.75f, 0.75f, 1.1f)),
        piece("beacon", Prop(BEACON, 0f, -0.3f, 1.05f), Prop(BANNER, 1.95f, 0.15f, 1f, 0.2f), Prop(JAR, -1.55f, 1f, 0.95f), Prop(TAMARISK, -2.05f, 0.1f, 1.1f), Prop(CAMEL_THORN, 1.35f, 1.15f), path = true),
        piece(
            "caravan", Prop(CAMEL, -1.35f, -0.35f, 1f, 0.35f), Prop(CAMEL, 1.55f, -0.75f, 1.05f, -0.3f), Prop(CAMPFIRE, 0.25f, 1.05f, 1.15f), Prop(BUNDLE, -0.55f, 0.85f, 1.05f, 0.5f),
            Prop(BUNDLE, 1.3f, 0.75f, 0.95f, -0.4f), Prop(BANNER, 0.15f, -1.35f, 1.05f, 0.1f),
        ),
        piece("painted grotto", Prop(GROTTO, 0f, -0.4f, 1.1f), Prop(BANNER, -2.55f, 0.75f, 0.95f, 0.1f), Prop(BANNER, 2.5f, 0.75f, 0.95f, 0.1f), Prop(JAR, 1.35f, 1.15f, 0.9f), Prop(TAMARISK, -1.6f, 1.25f, 0.9f), path = true),
        piece("old cart", Prop(CART, 0f, 0f, 1.1f, 0.5f), Prop(JAR, 1.75f, 0.75f, 1.05f), Prop(JAR, 2.1f, 0.05f, 0.85f, 2f), Prop(TAMARISK, -1.75f, -0.75f, 1.2f), Prop(SILVER_GRASS, 1.1f, -1.35f, 1.1f)),
        guqin(POPLAR, TAMARISK),
    )

    private val SNOW = listOf(
        piece("plum and lantern", Prop(PLUM, -0.9f, -0.7f, 1.05f), Prop(STONE_LANTERN, 0.9f, 0.3f, 1.2f), Prop(BERRY_SHRUB, 0.15f, 0.5f), Prop(BERRY_SHRUB, 1.7f, -0.25f, 1.15f, 2f), path = true),
        piece("frozen pond", Prop(FROZEN_POND, 0f, 0f), Prop(BRIDGE, 0f, -0.2f, 0.92f, -0.4f), Prop(SILVER_GRASS, -2.05f, 0.85f), Prop(SILVER_GRASS, 2.15f, -0.65f, 1.1f, 2f), Prop(BERRY_SHRUB, 1.95f, 1.1f)),
        hut(Prop(WOODPILE, 1.95f, 0.1f, 1.1f, 0.3f), Prop(FENCE, -2.35f, 0.65f, 1f, 0.3f), Prop(BERRY_SHRUB, -1.35f, 0.85f), Prop(JAR, 1.35f, 0.75f)),
        guqin(PLUM, BERRY_SHRUB),
        piece("winter gate", Prop(GATE, 0f, 0f), Prop(YOUNG_BAMBOO, -1.75f, -0.35f, 1.3f), Prop(YOUNG_BAMBOO, 1.8f, -0.45f, 1.2f, 2f), Prop(FENCE, 2.5f, 0.1f, 1f, -0.15f), Prop(BERRY_SHRUB, -1.55f, 0.6f)),
        piece("winter rock", Prop(SCHOLAR_ROCK, 0f, -0.2f, 1.15f), Prop(BERRY_SHRUB, -1f, 0.35f, 1.15f), Prop(BERRY_SHRUB, 0.95f, 0.4f, 1f, 2f), Prop(SILVER_GRASS, 1.35f, -0.45f)),
    )

    private val SEA = listOf(
        piece("arch", Prop(REEF_ARCH, 0f, -0.2f, 1.25f), Prop(CORAL, -1.35f, 0.75f, 1.1f), Prop(SEA_FAN, 1.45f, 0.75f, 1.1f, 0.2f), Prop(SEAWEED, 2.45f, -0.3f, 1.2f), Prop(PLATE_CORAL, -2.35f, 0.1f, 1.1f), Prop(TUBE_SPONGE, 0.6f, 0.6f, 0.9f)),
        piece("columns", Prop(COLUMN, -1.1f, -0.5f, 1.3f), Prop(COLUMN, 0.45f, -0.9f, 1.5f, 1f), Prop(COLUMN, 0.75f, 0.6f, 1.2f, 0.4f), Prop(JAR, -0.55f, 0.75f, 1.1f), Prop(JAR, 2.05f, -0.2f, 1f, 2f), Prop(SEAWEED, -1.95f, 0.2f, 1.1f), Prop(TUBE_SPONGE, 1.75f, 0.75f)),
        piece("coral wall", Prop(ROCK, 0f, -1f, 1.15f), Prop(PLATE_CORAL, -1.15f, -0.1f, 1.5f), Prop(PLATE_CORAL, 1.05f, -0.2f, 1.35f, 2f), Prop(SEA_FAN, 0f, 0.05f, 1.35f, 0.1f), Prop(CORAL, -0.65f, 0.8f, 1.2f), Prop(CORAL, 1.75f, 0.55f, 1.15f, 3f), Prop(TUBE_SPONGE, 0.6f, 0.8f, 1.2f), Prop(SEA_FAN, -2.05f, -0.3f, 1.15f, 0.3f)),
        piece("clam", Prop(GIANT_CLAM, 0f, 0.2f, 1.5f), Prop(TUBE_SPONGE, 1.25f, -0.45f, 1.3f), Prop(CORAL, -1.35f, -0.35f, 1.2f), Prop(SEAWEED, 0.35f, -0.95f, 1.25f), Prop(STARFISH, 0.95f, 0.8f, 1.2f)),
        piece("kelp forest", Prop(KELP, -1.35f, -0.4f, 1.15f), Prop(KELP, 0.05f, -1.05f, 1.35f, 0.2f), Prop(KELP, 1.25f, -0.5f, 1.05f, -0.2f), Prop(KELP, 0.35f, 0.35f, 0.75f, 0.1f), Prop(SEAWEED, -0.7f, 0.55f, 1.2f), Prop(SEAWEED, 1.7f, 0.45f, 1.1f, 0.3f), Prop(ROCK, -0.45f, -0.15f, 0.4f)),
        piece("sponge rocks", Prop(ROCK, -0.4f, -0.5f, 0.85f), Prop(TUBE_SPONGE, 0.95f, 0.1f, 1.5f), Prop(TUBE_SPONGE, -1.45f, 0.5f, 1.2f, 2f), Prop(SEA_FAN, 0.35f, 0.65f, 1.05f), Prop(SEAWEED, 1.55f, -0.7f, 1.3f)),
    )

    private val WATER = listOf(
        piece("pavilion on stilts", Prop(STILTS, 0f, 0f), Prop(PAVILION, 0f, 0f, 1f, 0f, DECK), Prop(LOW_TABLE, 0f, 0.1f, 0.9f, 0f, FLOOR), Prop(GUQIN, 0f, 0.1f, 0.9f, 0f, FLOOR + TABLE * 0.9f), Prop(LOTUS, -2.55f, 0.9f, 1.05f), Prop(LOTUS, 2.5f, 1.05f, 0.95f, 2f), Prop(IRIS, 2.45f, -0.5f, 1.2f)),
        piece("landing stage", Prop(JETTY, 0f, 0f, 1f, 0.15f), Prop(BOAT, 1.75f, 0.55f, 0.95f, 1.25f), Prop(STONE_LANTERN, -1.15f, -1.35f, 1.05f), Prop(ROCK, -1.35f, -1.35f, 0.5f), Prop(IRIS, -1.25f, 0.3f, 1.15f), Prop(LOTUS, -1.65f, 1.15f, 0.9f)),
        piece("boat among lotus", Prop(BOAT, 0f, 0f, 1.05f, 0.35f), Prop(LOTUS, -1.75f, 0.75f, 1.1f), Prop(LOTUS, 1.7f, 0.75f, 1f, 2f), Prop(LOTUS, 0.2f, 1.25f, 0.85f, 1f), Prop(LOTUS, 0.95f, -1.15f, 1.15f, 3f), Prop(REED, -1.55f, -0.9f, 1.3f), Prop(REED, 2.1f, -0.45f, 1.2f)),
        piece("fishing place", Prop(FISHING_NET, -0.9f, -0.5f, 1.15f, 0.2f), Prop(FISHING_NET, 1.4f, -0.9f, 1.05f, -0.35f), Prop(BOAT, 0.55f, 0.75f, 0.9f, -0.2f), Prop(REED, -1.95f, 0.35f, 1.3f), Prop(IRIS, 2.25f, 0.3f, 1.1f)),
        piece("water gate", Prop(GATE, 0f, 0f, 1.15f), Prop(LOTUS, -1.9f, 0.75f, 1f), Prop(LOTUS, 1.75f, 0.9f, 1.1f, 2f), Prop(IRIS, -2.1f, -0.35f, 1.1f), Prop(IRIS, 2.25f, -0.25f, 1.2f, 1f)),
        piece("hut on stilts", Prop(STILTS, 0f, 0f, 1.05f), Prop(HUT, 0f, -0.15f, 0.92f, 0f, DECK * 1.05f - 0.02f), Prop(REED, -2.25f, 0.5f, 1.3f), Prop(LOTUS, 2.3f, 0.95f, 1f), Prop(BOAT, 1.15f, 1.95f, 0.75f, 0.15f)),
        piece("islet", Prop(ROCK, 0f, -0.1f, 0.95f), Prop(SCHOLAR_ROCK, 1.05f, -0.45f, 0.85f), Prop(IRIS, -1.25f, 0.55f, 1.2f), Prop(AZALEA, 0.35f, 0.95f), Prop(LOTUS, 1.55f, 0.85f, 0.9f)),
    )

    /** Islands in a sea of clouds, from few and cheap things. */
    private val CLOUDS = listOf(
        guqin(PINE, AZALEA),
        piece("gate", Prop(GATE, 0f, 0f), Prop(ROCK, -1.75f, -0.4f, 0.5f), Prop(ROCK, 1.8f, -0.5f, 0.6f, 2f), Prop(AZALEA, 1.65f, 0.45f), Prop(FERN, -1.6f, 0.5f)),
        piece("pine rock", Prop(ROCK, 0f, 0f, 0.9f), Prop(PINE, -0.9f, -0.9f), Prop(FERN, 1.25f, 0.5f), Prop(AZALEA, -1.25f, 0.65f)),
        piece("lanterns", Prop(STONE_LANTERN, -0.75f, 0f, 1.25f), Prop(STONE_LANTERN, 0.8f, -0.3f, 1.05f), Prop(ROCK, 0.1f, -0.9f, 0.55f), Prop(FERN, 0.05f, 0.35f)),
        piece("strange rock", Prop(SCHOLAR_ROCK, 0f, 0f, 1.3f), Prop(AZALEA, -1.05f, 0.35f, 1.1f), Prop(AZALEA, 1.05f, 0.3f, 1f, 2f), Prop(FERN, 0.1f, 0.9f)),
        TEA,
    )

    fun of(world: WorldPlan): List<SetPiece> = if (world.setting == Setting.UNDERWATER) SEA else when (world.ground) {
        Ground.GRASS -> GRASS
        Ground.SAND -> SAND
        Ground.SNOW -> SNOW
        Ground.WATER -> WATER
        Ground.CLOUD -> CLOUDS
    }
}
