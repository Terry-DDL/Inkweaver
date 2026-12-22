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
)

enum class DesignKind { CREATURE, OBJECT, LANDSCAPE, ABSTRACT }

enum class SkinPattern { NONE, LEIWEN, SCALES, CLOUDS, STRIPES, FEATHERS, PLANKS }

/** Colours are 0xRRGGBB. [dark] shifts the ink tone, -0.2 to 0.4. */
class Skin(val pattern: SkinPattern, val tint: Int, val accent: Int, val dark: Float)

class P3(val x: Float, val y: Float, val z: Float)

/** Solid clay. [mirror] also creates a copy at -z. [blend] is the smooth-union radius in metres. */
sealed class Part {
    abstract val mirror: Boolean
    abstract val blend: Float
}

/** Tapered chain. [nodes] holds x, y, z, radius for each node. */
class Limb(val nodes: FloatArray, override val blend: Float, override val mirror: Boolean) : Part()

/** Ellipsoid that adds clay, or carves it away when [cut]. */
class Ball(
    val center: P3, val radii: P3, val cut: Boolean,
    override val blend: Float, override val mirror: Boolean,
) : Part()

/** Rounded box. [half] is half extents and [yaw] is in degrees. */
class Box(
    val center: P3, val half: P3, val round: Float, val yaw: Float,
    override val blend: Float, override val mirror: Boolean,
) : Part()

/** Crisp separate piece. [color] is 0xRRGGBB. */
sealed class Detail {
    abstract val color: Int
    abstract val mirror: Boolean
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
 * footprint used between items, so foliage may touch but trunks and walls may not.
 */
enum class WorldKind(val reach: Float, val core: Float) {
    PINE(3.2f, 1.6f),
    PLUM(2.8f, 1.4f),
    WILLOW(2.8f, 1.4f),
    BAMBOO(2f, 1.4f),
    ROCK(2.2f, 1.3f),
    REED(0.8f, 0.3f),
    LOTUS(1.2f, 0.75f),

    /** Scale is height in metres. The skirt is nearly flat, so neighbouring mountains may merge there. */
    MOUNTAIN(1.3f, 1f),
    PAVILION(2.4f, 2.1f),
    HOUSE(2.8f, 2.4f),
    PAGODA(1.9f, 1.9f),
    BRIDGE(2.5f, 2.5f),
    BOAT(1.75f, 1.75f),
    LANTERN(0.3f, 0.4f),
    CLOUD(8f, 3f),
    CRANE(0.9f, 0.9f),
    BUTTERFLY(0.12f, 0.12f),

    KELP(1.6f, 0.5f),
    SEA_GRASS(0.7f, 0.3f),
    CORAL(1.1f, 0.7f),
    SEA_FAN(1.2f, 0.7f),
    PLATE_CORAL(1.1f, 0.8f),
    STARFISH(0.35f, 0.3f),
    SMALL_FISH(0.3f, 0.2f),
    JELLYFISH(0.5f, 0.5f),

    /** A loose column that rises from the seabed. */
    BUBBLES(0.4f, 0.4f),

    /** The old blossom tree. The layout adds one by itself; a design cannot ask for it. */
    OLD_TREE(4.3f, 2.4f),
    ;

    /** Clouds, flyers and swimmers float above the ground items and do not compete with them for floor space. */
    val airborne: Boolean
        get() = this == CLOUD || this == CRANE || this == BUTTERFLY || this == SMALL_FISH || this == JELLYFISH || this == BUBBLES

    /** Lives only under water. */
    val marine: Boolean get() = this in KELP..BUBBLES
}

class Scatter(val kind: WorldKind, val count: Int)
class Placement(val kind: WorldKind, val x: Float, val z: Float, val scale: Float)

class WorldPlan(
    val mood: Mood,
    val ground: Ground,
    val ridge: Ridge,
    val light: SkyLight,
    val scatter: List<Scatter>,
    val place: List<Placement>,
    /** Null when the design named none, which leaves the world exactly as it was asked for. */
    val setting: Setting? = null,
) {
    /** Ground where an old tree can stand, with grass or snow around it. */
    internal val hasMeadow: Boolean get() = setting != Setting.UNDERWATER && (ground == Ground.GRASS || ground == Ground.SNOW)
}
