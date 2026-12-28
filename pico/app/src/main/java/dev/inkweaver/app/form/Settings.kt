package dev.inkweaver.app.form

import kotlin.math.max
import kotlin.math.min

/**
 * Makes the world fit the subject, whatever the reply says. Without a setting nothing changes. Kinds that do not
 * belong are swapped for the one that plays the same part there, or left out. See docs/form-design.md.
 */
object Settings {
    private const val EYE = 1.6f

    /** Open water between a floating subject and the seabed. */
    private const val SEABED_GAP = 0.6f

    /** Open air below a floating subject. */
    private const val AIR_GAP = 1.2f

    private const val TOP = 14f
    private const val BOTTOM = -0.3f

    /** @param rest whether the subject stands on the seabed. Null lets creatures float and everything else rest. */
    fun enforce(design: FormDesign, rest: Boolean? = null): FormDesign {
        val w = design.world
        val setting = w.setting ?: return design
        /** The rules written for any entry that becomes [kind]. */
        fun rulesOf(kind: WorldKind) = w.scatter.firstOrNull { it.rules.isNotEmpty() && swap(setting, it.kind) == kind }?.rules.orEmpty()
        val world = WorldPlan(
            w.mood, ground(setting, w), w.ridge,
            if (setting == Setting.UNDERWATER) SkyLight.NONE else w.light,
            // Two kinds may become the same one, and then grow together.
            w.scatter.mapNotNull { s -> swap(setting, s.kind)?.let { it to s.count } }.groupBy({ it.first }, { it.second })
                .map { (kind, counts) -> Scatter(kind, min(counts.sum(), DesignParser.most(kind)), rulesOf(kind)) },
            w.place.mapNotNull { p -> placed(setting, p.kind)?.let {
                Placement(it, p.x, p.z, scale(p, it), p.rules, waterfall = it == WorldKind.MOUNTAIN && p.waterfall)
            } },
            setting,
            w.space,
            w.landmark?.let { swap(setting, it) },
        )
        val lift = lift(design, setting, rest ?: (design.kind != DesignKind.CREATURE), stands(design))
        return FormDesign(
            design.name, design.story, design.kind, design.viewDistance, design.skin,
            if (lift == 0f) design.parts else design.parts.map { it.lifted(lift) },
            if (lift == 0f) design.details else design.details.map { it.lifted(lift) },
            world,
            design.nature,
            design.life,
            design.declaredLegs,
            design.others.map { enforce(it, rest) },
            design.atX,
            design.atZ,
            if (lift == 0f || design.drawnLines.isEmpty()) design.drawnLines else design.drawnLines.map { line ->
                FloatArray(line.size) { idx -> if (idx % 2 == 1) line[idx] + lift else line[idx] }
            },
        )
    }

    private fun ground(setting: Setting, w: WorldPlan) = when (setting) {
        Setting.UNDERWATER -> Ground.SAND
        Setting.WATER -> Ground.WATER
        Setting.AIR -> Ground.CLOUD
        Setting.LAND -> when (w.ground) {
            Ground.WATER, Ground.CLOUD -> if (w.mood == Mood.SNOW) Ground.SNOW else Ground.GRASS
            else -> w.ground
        }
    }

    /** A thing with its own place was drawn: in the air it is never left out. */
    private fun placed(setting: Setting, kind: WorldKind) =
        swap(setting, kind) ?: if (setting != Setting.AIR) null else if (kind.marine) WorldKind.ROCK else kind

    /** The kind to show instead of [kind], or null to leave it out. */
    internal fun swap(setting: Setting, kind: WorldKind): WorldKind? = when (setting) {
        Setting.UNDERWATER -> when (kind) {
            WorldKind.PINE, WorldKind.PLUM, WorldKind.WILLOW, WorldKind.BAMBOO, WorldKind.POPLAR -> WorldKind.KELP
            WorldKind.REED, WorldKind.LOTUS -> WorldKind.SEA_GRASS
            WorldKind.MOUNTAIN -> WorldKind.ROCK
            WorldKind.CRANE, WorldKind.BUTTERFLY -> WorldKind.SMALL_FISH
            WorldKind.LANTERN -> WorldKind.JELLYFISH
            WorldKind.PEONY, WorldKind.AZALEA, WorldKind.FERN, WorldKind.IRIS, WorldKind.YOUNG_BAMBOO, WorldKind.SILVER_GRASS,
            WorldKind.BERRY_SHRUB, WorldKind.TAMARISK -> WorldKind.SEAWEED
            WorldKind.SCHOLAR_ROCK -> WorldKind.ROCK
            WorldKind.PAVILION, WorldKind.HOUSE, WorldKind.PAGODA, WorldKind.BRIDGE, WorldKind.BOAT, WorldKind.CLOUD,
            WorldKind.STONE_LANTERN, WorldKind.GATE, WorldKind.HUT, WorldKind.CAMEL, WorldKind.BEACON, WorldKind.CART, WorldKind.BANNER -> null
            else -> kind
        }
        Setting.LAND, Setting.WATER, Setting.AIR -> when (kind) {
            WorldKind.LOTUS -> when (setting) { Setting.WATER -> kind; Setting.LAND -> WorldKind.REED; else -> null }
            WorldKind.REED -> kind.takeIf { setting != Setting.AIR }
            WorldKind.BRIDGE -> kind.takeIf { setting != Setting.AIR }
            WorldKind.BOAT -> kind.takeIf { setting == Setting.WATER }
            WorldKind.CAMEL, WorldKind.BEACON, WorldKind.CART -> kind.takeIf { setting == Setting.LAND }
            WorldKind.KELP -> if (setting == Setting.WATER) WorldKind.REED else WorldKind.BAMBOO
            WorldKind.SEA_GRASS -> WorldKind.REED.takeIf { setting != Setting.AIR }
            WorldKind.SEAWEED -> WorldKind.FERN
            WorldKind.CORAL, WorldKind.SEA_FAN, WorldKind.PLATE_CORAL, WorldKind.REEF_ARCH, WorldKind.TUBE_SPONGE -> WorldKind.ROCK
            WorldKind.SMALL_FISH, WorldKind.STRIPED_FISH, WorldKind.KOI -> if (setting == Setting.LAND) WorldKind.BUTTERFLY else WorldKind.CRANE
            WorldKind.JELLYFISH -> WorldKind.LANTERN
            WorldKind.STARFISH, WorldKind.BUBBLES, WorldKind.GIANT_CLAM -> null
            else -> kind
        }
    }

    /** The scale of a mountain is its height, so it needs another one as a rock of the same width. */
    private fun scale(p: Placement, to: WorldKind) =
        if (p.kind == WorldKind.MOUNTAIN && to == WorldKind.ROCK) min(p.scale, 12f) * WorldKind.MOUNTAIN.reach / WorldKind.ROCK.reach else p.scale

    /** How far the whole subject moves up. Negative moves it down. */
    /** A body with legs, or one that the answer says is carried by the ground, stands on it in every setting. */
    private fun stands(d: FormDesign): Boolean {
        if (d.kind != DesignKind.CREATURE) return false
        d.life?.motion?.let { return it.carry == MotionCarry.GROUND && hasLegs(d) }
        if (d.nature.gait == Gait.SWIM || d.nature.gait == Gait.FLY) return false
        return hasLegs(d)
    }

    private fun hasLegs(d: FormDesign) = d.parts.any { it is Limb && (it.move == PartMove.STEP || (it.move == null && LegGuard.isLeg(it))) }

    private fun lift(d: FormDesign, setting: Setting, rest: Boolean, stands: Boolean): Float {
        val solid = Span()
        val points = Span()
        for (p in d.parts) when (p) {
            is Limb -> for (i in p.nodes.indices step 4) { solid.add(p.nodes[i + 1], p.nodes[i + 3]); points.add(p.nodes[i + 1], 0f) }
            is Ball -> { if (!p.cut) solid.add(p.center.y, p.radii.y); points.add(p.center.y, 0f) }
            is Box -> { solid.add(p.center.y, p.half.y); points.add(p.center.y, 0f) }
        }
        for (t in d.details) {
            val r = when (t) { is Eye -> t.radius; is Orb -> t.radius; is Curl -> t.radius; is Spike -> 0f; is Line -> t.radius; is Fan -> 0f }
            t.heights { solid.add(it, r); points.add(it, 0f) }
        }
        if (solid.low > solid.high) return 0f
        // Feet on the ground, whether they were drawn above it or below.
        if (stands && (setting == Setting.UNDERWATER || setting == Setting.AIR)) return (-solid.low).coerceIn(min(0f, BOTTOM - points.low), max(0f, TOP - points.high))
        return lift(solid, points, setting, rest)
    }

    /** The same for a finished drawing, which floats under water like a creature. */
    internal fun lift(meshes: List<FormMesh>, setting: Setting?): Float {
        if (setting == null || meshes.isEmpty()) return 0f
        val all = Span()
        for (m in meshes) { all.add(m.bounds.minY, 0f); all.add(m.bounds.maxY, 0f) }
        return lift(all, all, setting, rest = false)
    }

    private fun lift(solid: Span, points: Span, setting: Setting, rest: Boolean): Float {
        val want = when (setting) {
            Setting.UNDERWATER ->
                // Something that rests must not hover, and may be sunk a little into the sand.
                if (rest) min(0f, -solid.low) else max(EYE - (solid.low + solid.high) / 2, SEABED_GAP - solid.low)
            Setting.AIR -> max(0f, AIR_GAP - solid.low)
            else -> 0f
        }
        // Every point keeps the limits of the format, so a very tall subject moves less.
        return want.coerceIn(min(0f, BOTTOM - points.low), max(0f, TOP - points.high))
    }

    private class Span {
        var low = Float.MAX_VALUE
        var high = -Float.MAX_VALUE
        fun add(y: Float, r: Float) { low = min(low, y - r); high = max(high, y + r) }
    }

    private inline fun Detail.heights(use: (Float) -> Unit) {
        when (this) {
            is Eye -> use(center.y)
            is Orb -> use(center.y)
            is Curl -> use(center.y)
            is Spike -> { use(base.y); use(tip.y) }
            is Line -> for (p in points) use(p.y)
            is Fan -> { use(root.y); for (t in tips) use(t.y) }
        }
    }

    private fun P3.up(d: Float) = P3(x, y + d, z)

    private fun Part.lifted(d: Float): Part = moved(0f, d, 0f)

    private fun Detail.lifted(d: Float): Detail = when (this) {
        is Eye -> Eye(center.up(d), radius, look, color, mirror)
        is Spike -> Spike(base.up(d), tip.up(d), radius, color, mirror)
        is Line -> Line(points.map { it.up(d) }, radius, color, mirror)
        is Fan -> Fan(root.up(d), tips.map { it.up(d) }, width, color, mirror, move, web)
        is Curl -> Curl(center.up(d), radius, yaw, roll, color, mirror)
        is Orb -> Orb(center.up(d), radius, color, mirror)
    }.also { it.tag = tag }
}
