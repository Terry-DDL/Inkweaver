package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldKind

/** The mesh of every world item, at scale 1. */
internal object WorldKit {
    const val COARSEST = 3

    fun variants(kind: WorldKind) = when (kind) {
        WorldKind.PINE, WorldKind.PLUM, WorldKind.WILLOW, WorldKind.BAMBOO, WorldKind.ROCK, WorldKind.REED,
        WorldKind.LOTUS, WorldKind.MOUNTAIN, WorldKind.CLOUD,
        WorldKind.KELP, WorldKind.SEA_GRASS, WorldKind.CORAL, WorldKind.SEA_FAN, WorldKind.PLATE_CORAL, WorldKind.BUBBLES -> 3
        else -> 1
    }

    /** These move once the scene runs, so they are not merged into the still picture. */
    fun moves(kind: WorldKind) = kind == WorldKind.CRANE || kind == WorldKind.BUTTERFLY || kind == WorldKind.LANTERN ||
        kind == WorldKind.SMALL_FISH || kind == WorldKind.JELLYFISH

    /** @param level 0 is the finest and [COARSEST] the cheapest. The outline stays the same shape. */
    fun build(kind: WorldKind, variant: Int, level: Int): ItemMesh {
        require(variant in 0 until variants(kind) && level in 0..COARSEST)
        val b = ItemBuilder(level)
        when (kind) {
            WorldKind.OLD_TREE -> OldTree.build(b)
            WorldKind.PINE -> Trees.pine(b, variant)
            WorldKind.PLUM -> Trees.plum(b, variant)
            WorldKind.WILLOW -> Trees.willow(b, variant)
            WorldKind.BAMBOO -> Trees.bamboo(b, variant)
            WorldKind.REED -> Trees.reed(b, variant)
            WorldKind.LOTUS -> Trees.lotus(b, variant)
            WorldKind.ROCK -> Terrain.rock(b, variant)
            WorldKind.MOUNTAIN -> Terrain.mountain(b, variant)
            WorldKind.CLOUD -> Terrain.cloud(b, variant)
            WorldKind.PAVILION -> Buildings.pavilion(b)
            WorldKind.HOUSE -> Buildings.house(b)
            WorldKind.PAGODA -> Buildings.pagoda(b)
            WorldKind.BRIDGE -> Buildings.bridge(b)
            WorldKind.BOAT -> Buildings.boat(b)
            WorldKind.LANTERN -> Buildings.lantern(b)
            WorldKind.CRANE -> Creatures.crane(b)
            WorldKind.BUTTERFLY -> Creatures.butterfly(b)
            WorldKind.KELP -> Underwater.kelp(b, variant)
            WorldKind.SEA_GRASS -> Underwater.seaGrass(b, variant)
            WorldKind.CORAL -> Underwater.coral(b, variant)
            WorldKind.SEA_FAN -> Underwater.seaFan(b, variant)
            WorldKind.PLATE_CORAL -> Underwater.plateCoral(b, variant)
            WorldKind.STARFISH -> Underwater.starfish(b)
            WorldKind.SMALL_FISH -> Underwater.smallFish(b)
            WorldKind.JELLYFISH -> Underwater.jellyfish(b)
            WorldKind.BUBBLES -> Underwater.bubbles(b, variant)
        }
        return b.build(kind.reach)
    }
}
