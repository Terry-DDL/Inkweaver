package dev.inkweaver.app.form

/** A validated design. Every number is finite and clamped, and every list is capped. See docs/form-design.md. */
class FormDesign(
    val name: String,
    val story: String,
    val kind: DesignKind,
    /** Suggested viewing distance in metres, or null when the design gave none. */
    val viewDistance: Float?,
    val skin: Skin,
    val parts: List<Part>,
    val details: List<Detail>,
    val world: WorldPlan,
    /** How the drawn thing moves and answers a touch (IW-30). Defaulted by [Nature.of] when the design gave none. */
    val nature: Nature = Nature.STILL,
    /** AI-invented step-list behaviour (IW-33), or null to fall back to [LifeDefaults.forKind]. */
    val life: LifePlan? = null,
    /** Optional declared leg count from the design (`0..40`, IW-39). */
    val declaredLegs: Int? = null,
    /** Further subjects of the same drawing, each with its own parts, life and rules (IW-43). They have none themselves. */
    val others: List<FormDesign> = emptyList(),
    /** Where a further subject stands: added to its x and z, so that its own numbers stay about its middle. */
    val atX: Float = 0f,
    val atZ: Float = 0f,
    /** Optional 2D `(x, y)` polylines in sculpture space from the person's own drawing, painted into the skin atlas (IW-90). */
    val drawnLines: List<FloatArray> = emptyList(),
) {
    fun effectiveLife(): LifePlan = life ?: LifeDefaults.forKind(kind, nature)
}

enum class DesignKind { CREATURE, OBJECT, LANDSCAPE, ABSTRACT }

/** A living thing's temper: how it answers a touch. */
enum class Temper { SHY, FRIENDLY, CALM, FIERCE }

/** The sound it makes. NONE leaves it silent (the generic chime still plays elsewhere). */
enum class Voice { CAT, DOG, BIRD, HORSE, COW, ROAR, NONE }

/** How it moves across the world. NONE means it stays where it was placed, as things did before IW-30. */
enum class Gait { WALK, HOP, FLY, SWIM, NONE }

/**
 * What a drawn thing is and how it behaves (IW-30). The AI may send it; [DesignParser] fills any missing or unknown field
 * from the design kind and setting with [of], so a thing that said nothing keeps today's behaviour (gait NONE, calm, no
 * voice) unless it is a creature, which moves under water by swimming and on land by walking.
 */
class Nature(val temper: Temper, val voice: Voice, val gait: Gait) {
    /** True when this thing can move at all. */
    val moves: Boolean get() = gait != Gait.NONE

    companion object {
        /** Everything that does not move and makes no sound: the default for objects, landscapes and abstract designs. */
        val STILL = Nature(Temper.CALM, Voice.NONE, Gait.NONE)
    }
}

enum class SkinPattern { NONE, LEIWEN, SCALES, CLOUDS, STRIPES, FEATHERS, PLANKS }

/** Colours are 0xRRGGBB. [dark] shifts the ink tone, -0.2 to 0.4. */
class Skin(val pattern: SkinPattern, val tint: Int, val accent: Int, val dark: Float)

class P3(val x: Float, val y: Float, val z: Float)

/** Solid clay. [mirror] also creates a copy at -z. [blend] is the smooth-union radius in metres. */
sealed class Part {
    abstract val mirror: Boolean
    abstract val blend: Float
    /** Optional per-part pigment (0xRRGGBB); null falls back to the body's `skin.tint` (IW-72). */
    abstract val color: Int?
    /** Optional per-part pattern override; null inherits `skin.pattern` (IW-72). */
    abstract val pattern: SkinPattern?

    /** Short name the design gave this part, so that rules can name it (IW-43). */
    var tag: String = ""

    /** Returns a copy of this part shifted by ([dx], [dy], [dz]), preserving every other field including [tag] (IW-52). */
    fun moved(dx: Float, dy: Float, dz: Float): Part = when (this) {
        is Limb -> Limb(
            FloatArray(nodes.size) { k ->
                when (k % 4) { 0 -> nodes[k] + dx; 1 -> nodes[k] + dy; 2 -> nodes[k] + dz; else -> nodes[k] }
            },
            blend, mirror, move, color, pattern,
        )
        is Ball -> Ball(P3(center.x + dx, center.y + dy, center.z + dz), radii, cut, blend, mirror, color, pattern)
        is Box -> Box(
            P3(center.x + dx, center.y + dy, center.z + dz), half, round, yaw, blend, mirror,
            taperX, taperZ, shiftX, shiftZ, color, pattern,
        )
    }.also { it.tag = tag }
}

/** Tapered chain. [nodes] holds x, y, z, radius for each node. */
class Limb(
    val nodes: FloatArray, override val blend: Float, override val mirror: Boolean, val move: PartMove? = null,
    override val color: Int? = null, override val pattern: SkinPattern? = null,
) : Part()

/** Ellipsoid that adds clay, or carves it away when [cut]. */
class Ball(
    val center: P3, val radii: P3, val cut: Boolean,
    override val blend: Float, override val mirror: Boolean,
    override val color: Int? = null, override val pattern: SkinPattern? = null,
) : Part()

/** A [Box.round] below zero: the box is an elliptic drum. */
const val OVAL = -1f

/**
 * Rounded box, optionally tapering toward the top in x/z ([taperX], [taperZ] in `0..1`, `1` to an edge or point) and
 * shifting its top centre ([shiftX], [shiftZ] in local metres). [half] is bottom half extents and [yaw] is in degrees.
 */
class Box(
    val center: P3, val half: P3, val round: Float, val yaw: Float,
    override val blend: Float, override val mirror: Boolean,
    val taperX: Float = 0f, val taperZ: Float = 0f,
    val shiftX: Float = 0f, val shiftZ: Float = 0f,
    override val color: Int? = null, override val pattern: SkinPattern? = null,
) : Part() {
    /** True when this box narrows or leans toward its top (IW-48). */
    val hasTaper: Boolean get() = taperX != 0f || taperZ != 0f || shiftX != 0f || shiftZ != 0f
}

/** Crisp separate piece. [color] is 0xRRGGBB. */
sealed class Detail {
    abstract val color: Int
    abstract val mirror: Boolean
    var tag: String = ""
}

class Eye(
    val center: P3, val radius: Float, val look: P3,
    override val color: Int, override val mirror: Boolean,
) : Detail()

class Spike(
    val base: P3, val tip: P3, val radius: Float,
    override val color: Int, override val mirror: Boolean,
) : Detail()

class Line(
    val points: List<P3>, val radius: Float,
    override val color: Int, override val mirror: Boolean,
) : Detail()

class Fan(
    val root: P3, val tips: List<P3>, val width: Float,
    override val color: Int, override val mirror: Boolean,
    val move: PartMove? = null,
    /** 0 = loose blades (default); (0..1] fills a taut double-sided web between neighbouring tips. */
    val web: Float = 0f,
) : Detail()

/** Cloud spiral. [yaw] and [roll] are in degrees. */
class Curl(
    val center: P3, val radius: Float, val yaw: Float, val roll: Float,
    override val color: Int, override val mirror: Boolean,
) : Detail()

class Orb(
    val center: P3, val radius: Float,
    override val color: Int, override val mirror: Boolean,
) : Detail()

enum class Mood { DAWN, NOON, DUSK, NIGHT, STORM, SNOW }
enum class Ground { WATER, GRASS, SAND, SNOW, CLOUD }
enum class Ridge { PEAKS, HILLS, DUNES, KARST }
enum class SkyLight { SUN, MOON, NONE }

/** Where the subject lives. WATER is on the surface. See [Settings] for what each one enforces. */
enum class Setting { LAND, WATER, UNDERWATER, AIR }

/**
 * World item kinds. At scale 1, meshes must stay within [reach] metres of the item's vertical axis;
 * the layout relies on it to keep the viewer's ring and the sculpture clear. [core] is the solid
 * footprint used between items, so foliage may touch but trunks and walls may not. Every mesh is at least [height]
 * metres high; the layout uses it to see where the view is still empty. It is 0 for flat, low and floating things.
 */
enum class WorldKind(val reach: Float, val core: Float, val height: Float = 0f) {
    PINE(3.2f, 1.6f, 4f),
    PLUM(2.8f, 1.4f, 3f),
    WILLOW(2.8f, 1.4f, 3.4f),
    BAMBOO(2f, 1.4f, 3.9f),
    ROCK(2.2f, 1.3f, 0.5f),
    REED(0.8f, 0.3f, 0.7f),
    LOTUS(1.2f, 0.75f),

    /** Scale is height in metres. The skirt is nearly flat, so neighbouring mountains may merge there. */
    MOUNTAIN(1.3f, 1f, 0.8f),
    PAVILION(2.4f, 2.1f, 3.6f),
    HOUSE(2.8f, 2.4f, 3f),
    PAGODA(1.9f, 1.9f, 6.5f),
    BRIDGE(2.5f, 2.5f, 1.2f),
    BOAT(1.75f, 1.75f, 0.5f),
    LANTERN(0.3f, 0.4f),
    CLOUD(8f, 3f),
    CRANE(0.9f, 0.9f),
    BUTTERFLY(0.12f, 0.12f),

    KELP(1.6f, 0.5f, 2.2f),
    SEA_GRASS(0.7f, 0.3f),
    CORAL(1.1f, 0.7f, 0.8f),
    SEA_FAN(1.2f, 0.7f, 0.8f),
    PLATE_CORAL(1.1f, 0.8f),
    STARFISH(0.35f, 0.3f),
    SMALL_FISH(0.3f, 0.2f),
    JELLYFISH(0.5f, 0.5f),

    /** A loose column that rises from the seabed. */
    BUBBLES(0.4f, 0.4f),

    // More life under water. They swim in schools like the small fish.
    STRIPED_FISH(0.35f, 0.25f),
    KOI(0.6f, 0.4f),
    REEF_ARCH(2.3f, 1.9f, 2.2f),
    GIANT_CLAM(0.8f, 0.6f, 0.5f),
    TUBE_SPONGE(0.5f, 0.3f, 0.6f),
    SEAWEED(0.9f, 0.3f, 0.6f),

    /** The old blossom tree. The layout adds one by itself; a design cannot ask for it. */
    OLD_TREE(4.3f, 2.4f, 5f),

    // Plants of middle height.
    PEONY(0.6f, 0.3f, 0.5f),
    AZALEA(0.75f, 0.4f, 0.6f),
    FERN(0.75f, 0.25f),
    IRIS(0.65f, 0.25f, 0.6f),
    YOUNG_BAMBOO(0.7f, 0.3f, 1.2f),
    SILVER_GRASS(0.85f, 0.3f, 1f),
    BERRY_SHRUB(0.7f, 0.35f, 0.6f),

    // Things that people made or set up.
    STONE_LANTERN(0.5f, 0.4f, 1.5f),
    SCHOLAR_ROCK(1f, 0.7f, 2f),
    GATE(2.1f, 1.9f, 2.8f),
    HUT(2f, 1.7f, 2.2f),
    COLUMN(0.95f, 0.5f, 0.5f),
    JAR(0.5f, 0.35f, 0.5f),
    FENCE(1.4f, 1.1f, 0.7f),
    WOODPILE(0.8f, 0.7f, 0.5f),
    FISHING_NET(1.4f, 1.1f, 1.3f),
    DRIFTWOOD(1.3f, 0.9f),
    JETTY(2.1f, 1.8f, 0.5f),
    STILTS(2.1f, 1.9f, 0.5f),
    LOW_TABLE(0.85f, 0.6f),
    CUSHION(0.4f, 0.3f),
    TEA_SET(0.4f, 0.3f),
    INCENSE_BURNER(0.4f, 0.15f),

    /** Lies on a [LOW_TABLE], strings up. A separate item, so that the person can play it later. */
    GUQIN(0.7f, 0.3f),
    POND(2.4f, 2.1f),
    FROZEN_POND(2.4f, 2.1f),

    // Small animals that sit or hover in one place.
    SONGBIRD(0.2f, 0.1f),
    DRAGONFLY(0.15f, 0.12f),

    // The painted desert.
    /** A sand dune with one lit and one shaded side. Things may stand on its low flanks, so its [core] is small. */
    DUNE(2.2f, 0.8f, 0.7f),
    /** A crescent of clear water. */
    SPRING(3.4f, 2.6f),
    POPLAR(2.6f, 1.1f, 3f),
    TAMARISK(0.85f, 0.35f, 0.9f),
    CAMEL_THORN(0.5f, 0.2f),
    /** Lies down or stands. */
    CAMEL(1.5f, 1.1f, 1.2f),
    BEACON(1.7f, 1.4f, 3f),
    GROTTO(2.7f, 2.3f, 2.6f),
    CART(1.8f, 1.3f, 0.9f),
    BANNER(1.1f, 0.15f, 2.6f),
    BUNDLE(0.6f, 0.45f),
    CAMPFIRE(0.45f, 0.35f),
    ;

    /** Clouds, flyers and swimmers float above the ground items and do not compete with them for floor space. */
    val airborne: Boolean
        get() = this == CLOUD || this == CRANE || this == BUTTERFLY || schooling || this == JELLYFISH || this == BUBBLES ||
            this == SONGBIRD || this == DRAGONFLY

    /** Swims in schools around the middle. */
    val schooling: Boolean get() = this == SMALL_FISH || this == STRIPED_FISH || this == KOI

    /** Weeds that lean with the current. They keep their yaw small. */
    val combed: Boolean get() = this == KELP || this == SEA_GRASS || this == SEAWEED

    /** Lives only under water. */
    val marine: Boolean get() = this in KELP..SEAWEED

    /** A design may ask for it by name. The rest is only useful as a part of a set piece, or added by the layout. */
    val askable: Boolean get() = this < OLD_TREE || this in PEONY..JAR || this in DESERT

    private companion object {
        val DESERT = setOf(POPLAR, TAMARISK, CAMEL, BEACON, CART, BANNER)
    }
}

class Scatter(val kind: WorldKind, val count: Int, val rules: List<ActRule> = emptyList())
class Placement(val kind: WorldKind, val x: Float, val z: Float, val scale: Float, val rules: List<ActRule> = emptyList(), val waterfall: Boolean = false)

class WorldPlan(
    val mood: Mood,
    val ground: Ground,
    val ridge: Ridge,
    val light: SkyLight,
    val scatter: List<Scatter>,
    val place: List<Placement>,
    /** Null when the design named none, which leaves the world exactly as it was asked for. */
    val setting: Setting? = null,
    /** Optional spatial composition (`peak`, `valley`, `open`); null lets the layout pick from the seed (except landscapes). */
    val space: Composition? = null,
    /** Optional distant landmark kind for a composed place. */
    val landmark: WorldKind? = null,
) {
    /** Ground where an old tree can stand, with grass or snow around it. */
    internal val hasMeadow: Boolean get() = setting != Setting.UNDERWATER && (ground == Ground.GRASS || ground == Ground.SNOW)
}
