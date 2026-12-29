package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind

/** Where an item stands, so mountains and rocks take the character of their world. */
internal enum class WorldHabitat { LAND, DESERT, SEA }

/** The mesh of every world item, at scale 1. */
internal object WorldKit {
    const val COARSEST = 3

    fun variants(kind: WorldKind) = when (kind) {
        WorldKind.MOUNTAIN -> 4
        WorldKind.HOUSE -> HouseCraft.VARIANTS
        WorldKind.PINE, WorldKind.PLUM, WorldKind.WILLOW, WorldKind.BAMBOO, WorldKind.ROCK, WorldKind.REED,
        WorldKind.LOTUS, WorldKind.CLOUD,
        WorldKind.KELP, WorldKind.SEA_GRASS, WorldKind.CORAL, WorldKind.SEA_FAN, WorldKind.PLATE_CORAL,
        WorldKind.TUBE_SPONGE, WorldKind.SEAWEED, WorldKind.COLUMN, WorldKind.JAR, WorldKind.SCHOLAR_ROCK,
        WorldKind.PEONY, WorldKind.AZALEA, WorldKind.FERN, WorldKind.YOUNG_BAMBOO, WorldKind.BERRY_SHRUB -> 3
        WorldKind.DUNE, WorldKind.POPLAR, WorldKind.BANNER -> 3
        WorldKind.SILVER_GRASS, WorldKind.TAMARISK, WorldKind.CAMEL -> 2
        else -> 1
    }

    /** These move once the scene runs, so they are not merged into the still picture. */
    fun moves(kind: WorldKind) = kind == WorldKind.CRANE || kind == WorldKind.BUTTERFLY || kind == WorldKind.LANTERN ||
        kind.schooling || kind == WorldKind.JELLYFISH || kind == WorldKind.BUBBLES || kind == WorldKind.DRAGONFLY || kind == WorldKind.SONGBIRD

    /** The copies of the mesh that make one item. Bubbles are a column of single pearls, so that each can rise on its own. */
    fun copies(item: WorldItem): List<WorldItem> = if (item.kind == WorldKind.BUBBLES) BubbleColumn.pearls(item) else listOf(item)

    /** These bend in the current, so they get batches without rocks and corals. */
    fun sways(kind: WorldKind) = kind == WorldKind.KELP || kind == WorldKind.SEA_GRASS || kind == WorldKind.SEAWEED

    /** @param level 0 is the finest and [COARSEST] the cheapest. The outline stays the same shape. */
    fun build(
        kind: WorldKind,
        variant: Int,
        level: Int,
        seed: Long = variant.toLong() * 9973L + kind.ordinal * 131L + 7L,
        habitat: WorldHabitat = WorldHabitat.LAND,
        /** Somebody drew this item; a drawn mountain is painted as a great peak. */
        drawn: Boolean = false,
        waterfall: Boolean = false,
    ): ItemMesh {
        require(variant in 0 until variants(kind) && level in 0..COARSEST)
        val b = ItemBuilder(level)
        when (kind) {
            WorldKind.OLD_TREE -> OldTree.build(b)
            WorldKind.PINE -> Trees.pine(b, variant, seed)
            WorldKind.PLUM -> Trees.plum(b, variant, seed)
            WorldKind.WILLOW -> Trees.willow(b, variant, seed)
            WorldKind.BAMBOO -> Trees.bamboo(b, variant)
            WorldKind.REED -> Trees.reed(b, variant)
            WorldKind.LOTUS -> Trees.lotus(b, variant)
            WorldKind.ROCK -> when (habitat) {
                WorldHabitat.SEA -> Reef.piercedRock(b, variant, seed)
                WorldHabitat.DESERT -> DesertRock.rock(b, variant, seed)
                WorldHabitat.LAND -> Terrain.rock(b, variant)
            }
            WorldKind.MOUNTAIN -> when (habitat) {
                WorldHabitat.DESERT -> DesertRock.mountain(b, variant, seed)
                else -> Terrain.mountain(b, variant, seed, drawn, waterfall)
            }
            WorldKind.CLOUD -> Terrain.cloud(b, variant)
            WorldKind.PAVILION -> Buildings.pavilion(b)
            WorldKind.HOUSE -> HouseCraft.house(b, variant)
            WorldKind.PAGODA -> Buildings.pagoda(b)
            WorldKind.BRIDGE -> Buildings.bridge(b)
            WorldKind.BOAT -> Buildings.boat(b)
            WorldKind.LANTERN -> Buildings.lantern(b)
            WorldKind.CRANE -> Creatures.crane(b)
            WorldKind.BUTTERFLY -> Creatures.butterfly(b)
            WorldKind.KELP -> Underwater.kelp(b, variant, seed)
            WorldKind.SEA_GRASS -> Underwater.seaGrass(b, variant)
            WorldKind.CORAL -> Underwater.coral(b, variant, seed)
            WorldKind.SEA_FAN -> Underwater.seaFan(b, variant, seed)
            WorldKind.PLATE_CORAL -> Underwater.plateCoral(b, variant, seed)
            WorldKind.STARFISH -> Underwater.starfish(b)
            WorldKind.SMALL_FISH -> Fishes.small(b)
            WorldKind.JELLYFISH -> Underwater.jellyfish(b)
            WorldKind.BUBBLES -> Underwater.pearl(b)
            WorldKind.STRIPED_FISH -> Fishes.striped(b)
            WorldKind.KOI -> Fishes.koi(b)
            WorldKind.REEF_ARCH -> Reef.arch(b, seed)
            WorldKind.GIANT_CLAM -> Reef.clam(b)
            WorldKind.TUBE_SPONGE -> Reef.sponge(b, variant, seed)
            WorldKind.COLUMN -> Reef.column(b, variant)
            WorldKind.SEAWEED -> Shrubs.seaweed(b, variant)
            WorldKind.PEONY -> Shrubs.peony(b, variant)
            WorldKind.AZALEA -> Shrubs.azalea(b, variant)
            WorldKind.FERN -> Shrubs.fern(b, variant)
            WorldKind.IRIS -> Shrubs.iris(b)
            WorldKind.YOUNG_BAMBOO -> Shrubs.youngBamboo(b, variant)
            WorldKind.SILVER_GRASS -> Shrubs.silverGrass(b, variant)
            WorldKind.BERRY_SHRUB -> Shrubs.berries(b, variant)
            WorldKind.STONE_LANTERN -> Garden.stoneLantern(b)
            WorldKind.SCHOLAR_ROCK -> Garden.scholarRock(b, variant, seed)
            WorldKind.GATE -> Garden.gate(b)
            WorldKind.FENCE -> Garden.fence(b)
            WorldKind.JAR -> Garden.jar(b, variant)
            WorldKind.LOW_TABLE -> Garden.table(b)
            WorldKind.CUSHION -> Garden.cushion(b)
            WorldKind.TEA_SET -> Garden.tea(b)
            WorldKind.INCENSE_BURNER -> Garden.incense(b)
            WorldKind.GUQIN -> Garden.guqin(b)
            WorldKind.HUT -> Homestead.hut(b)
            WorldKind.WOODPILE -> Homestead.woodpile(b)
            WorldKind.FISHING_NET -> Homestead.net(b)
            WorldKind.DRIFTWOOD -> Homestead.driftwood(b)
            WorldKind.JETTY -> Homestead.jetty(b)
            WorldKind.STILTS -> Homestead.stilts(b)
            WorldKind.POND -> Ponds.pond(b)
            WorldKind.FROZEN_POND -> Ponds.frozen(b)
            WorldKind.SONGBIRD -> Creatures.songbird(b)
            WorldKind.DRAGONFLY -> Creatures.dragonfly(b)
            WorldKind.DUNE -> Desert.dune(b, variant, seed)
            WorldKind.SPRING -> Desert.spring(b)
            WorldKind.BEACON -> Desert.beacon(b)
            WorldKind.GROTTO -> Desert.grotto(b)
            WorldKind.POPLAR -> DesertPlants.poplar(b, variant)
            WorldKind.TAMARISK -> DesertPlants.tamarisk(b, variant)
            WorldKind.CAMEL_THORN -> DesertPlants.thorn(b)
            WorldKind.CAMEL -> Caravan.camel(b, variant)
            WorldKind.CART -> Caravan.cart(b)
            WorldKind.BANNER -> Caravan.banner(b, variant)
            WorldKind.BUNDLE -> Caravan.bundle(b)
            WorldKind.CAMPFIRE -> Caravan.campfire(b)
        }
        val mesh = b.build(kind.reach, kind.height)
        if (kind == WorldKind.HOUSE) HouseCraft.weather(mesh, variant, seed)
        return if (kind == WorldKind.MOUNTAIN && habitat == WorldHabitat.DESERT && drawn && waterfall) {
            Mountains.desertWaterfall(mesh, level)
        } else mesh
    }
}
