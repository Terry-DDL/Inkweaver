package dev.inkweaver.app.form

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

sealed class DesignResult {
    class Success(val design: FormDesign) : DesignResult()
    class Failure(val reason: Reason) : DesignResult()

    enum class Reason {
        /** The reply is longer than the input limit. */
        TOO_LARGE,

        /** No JSON object at all, for example a refusal written as text. */
        NO_JSON,

        /** The reply stopped before the object was complete. */
        TRUNCATED,

        /** The object is not valid JSON. */
        MALFORMED,

        /** Nested deeper than any design needs. */
        TOO_DEEP,

        /** Valid JSON without `parts`, `details` or `world`. */
        NOT_A_DESIGN,

        /** A design in which nothing usable was left to build. */
        EMPTY,
    }
}

/** Turns an untrusted AI reply into a [FormDesign]. Never throws on bad content. */
object DesignParser {
    const val MAX_CHARS = 1_000_000
    const val MAX_PARTS = 90
    const val MAX_LIMB_NODES = 24
    const val MAX_DETAILS = 170
    const val MAX_LINE_POINTS = 20
    const val MAX_FAN_TIPS = 26
    const val MAX_SCATTER = 12
    const val MAX_PLACE = 40
    /** The first subject and at most this many further ones. */
    const val MAX_OTHERS = 3

    private const val MAX_NAME = 40
    private const val MAX_STORY = 200
    private const val MAX_STARTS = 16
    /** A further subject stays inside the ring on which the person walks. */
    private const val AT_REACH = 4f

    private const val DEFAULT_PIGMENT = 0x7a4a30
    private const val INK = 0x1b1714
    private val PALETTE = mapOf(
        "ink" to INK, "ivory" to 0xe9dfc6, "gold" to 0xb98a35, "red" to 0xd03824,
        "blue" to 0x2b5f8c, "green" to 0x2f7f63, "white" to 0xf2eee2,
    )

    fun parse(reply: String): DesignResult = parse(reply, stand = true)

    /** The own being of a drawing, which is no AI's answer: it gets no eyes that were not drawn. */
    internal fun parseOwn(reply: String): DesignResult = parse(reply, stand = true, answer = false)

    /** [stand] false leaves the answer as it came, without [Anatomy], so that a test can compare the two. */
    internal fun parse(reply: String, stand: Boolean, answer: Boolean = true): DesignResult {
        if (reply.length > MAX_CHARS) return DesignResult.Failure(DesignResult.Reason.TOO_LARGE)
        // Prose around the object may itself contain braces, so try a few starting points.
        var failure = DesignResult.Reason.NO_JSON
        var from = 0
        repeat(MAX_STARTS) {
            val start = reply.indexOf('{', from)
            if (start < 0) return DesignResult.Failure(failure)
            val reader = JsonReader(reply, start)
            try {
                val root = reader.read() as Map<*, *>
                if (root["parts"] is List<*> || root["details"] is List<*> || root["world"] is Map<*, *>) {
                    val read = Settings.enforce(design(root), rest(root["rest"]))
                    val stood = if (stand) SoundBody.settle(read).let { Face.endear(SoundBody.join(SoundBody.shod(it, Anatomy.standAll(it)))) } else read
                    val design = if (stand && answer) SoundBody.awaken(stood) else stood
                    val empty = design.parts.all { it is Ball && it.cut } && design.details.isEmpty() && design.others.isEmpty() &&
                        design.world.scatter.isEmpty() && design.world.place.isEmpty()
                    return if (empty) DesignResult.Failure(DesignResult.Reason.EMPTY) else DesignResult.Success(design)
                }
                failure = DesignResult.Reason.NOT_A_DESIGN
                from = reader.position
            } catch (e: JsonError) {
                when (e.problem) {
                    // An answer that was cut off keeps every whole part, detail and section before the cut.
                    JsonError.Problem.TRUNCATED -> return closedBeforeCut(reply, start)?.let { parse(it) as? DesignResult.Success }
                        ?: DesignResult.Failure(DesignResult.Reason.TRUNCATED)
                    JsonError.Problem.TOO_DEEP -> return DesignResult.Failure(DesignResult.Reason.TOO_DEEP)
                    JsonError.Problem.SYNTAX -> failure = DesignResult.Reason.MALFORMED
                }
                from = start + 1
            }
        }
        return DesignResult.Failure(failure)
    }

    /**
     * The object from [start], ended after its last whole element: a whole entry of a list, or a whole section. Null when
     * nothing was finished. Nothing is kept of an element that has a list of its own open, so that no part is half there.
     */
    private fun closedBeforeCut(text: String, start: Int): String? {
        val open = StringBuilder()
        var quoted = false
        var skip = false
        var end = 0
        var closers = ""
        for (i in start until text.length) {
            val c = text[i]
            when {
                skip -> skip = false
                quoted -> if (c == '\\') skip = true else if (c == '"') quoted = false
                c == '"' -> quoted = true
                c == '{' || c == '[' -> open.append(c)
                c == '}' || c == ']' -> {
                    if (open.isNotEmpty()) open.setLength(open.length - 1)
                    val lists = open.count { it == '[' }
                    if (open.isNotEmpty() && (lists == 0 || (lists == 1 && open.last() == '['))) {
                        end = i + 1
                        closers = open.reversed().map { if (it == '{') '}' else ']' }.joinToString("")
                    }
                }
            }
        }
        return if (end == 0) null else text.substring(start, end) + closers
    }

    /** A further subject, or null where it has nothing solid to show. It shares the world and, unless it says, the skin. */
    private fun other(v: Any?, whole: Map<*, *>): FormDesign? {
        val o = v as? Map<*, *> ?: return null
        val skin = o["skin"] ?: whole["skin"]
        val made = design(o.filterKeys { it != "subjects" } + mapOf("skin" to skin, "world" to whole["world"]))
        if (made.parts.all { it is Ball && it.cut } && made.details.isEmpty()) return null
        val at = o["at"] as? List<*>
        return FormDesign(
            made.name, made.story, made.kind, null, made.skin, made.parts, made.details, made.world, made.nature, made.life,
            made.declaredLegs,
            atX = num(at?.getOrNull(0), -AT_REACH, AT_REACH, 0f),
            atZ = num(at?.getOrNull(1), -AT_REACH, AT_REACH, 0f),
        )
    }

    private fun design(o: Map<*, *>): FormDesign {
        val skin = o["skin"] as? Map<*, *> ?: emptyMap<Any, Any>()
        val world = o["world"] as? Map<*, *> ?: emptyMap<Any, Any>()
        val setting = Setting.entries.find { it.name.lowercase(Locale.ROOT) == world["setting"] }
        // Without a setting the underwater kinds are unknown words, as they were before settings existed.
        fun known(kind: WorldKind) = setting != null || !kind.marine
        val name = text(o["name"], MAX_NAME)
        val story = text(o["story"], MAX_STORY)
        val kind = choice(o["kind"], DesignKind.ABSTRACT)
        val rawParts = entries(o["parts"], MAX_PARTS, ::part)
        val declaredLegs = finite(o["legs"])?.roundToInt()?.coerceIn(0, LegGuard.MAX_LEGS)
        val normalizedParts = LegGuard.normalize(declaredLegs, rawParts)
        val legged = normalizedParts.any { it is Limb && (it.move == PartMove.STEP || (it.move == null && LegGuard.isLeg(it))) }
        val parsedNature = nature(o["nature"], kind, setting, legged)
        val details = entries(o["details"], MAX_DETAILS, ::detail)
        val tags = (normalizedParts.map { it.tag } + details.map { it.tag }).filterTo(HashSet()) { it.isNotEmpty() }
        val mood = choice(world["mood"], Mood.DAWN)
        return FormDesign(
            name = name,
            story = story,
            kind = kind,
            viewDistance = finite(o["dist"])?.coerceIn(5.6f, 11f),
            skin = Skin(
                pattern = choice(skin["pattern"], SkinPattern.NONE),
                tint = color(skin["tint"], DEFAULT_PIGMENT),
                accent = color(skin["accent"], DEFAULT_PIGMENT),
                dark = num(skin["dark"], -0.2f, 0.4f, 0f),
            ),
            parts = normalizedParts,
            details = details,
            world = WorldPlan(
                mood = mood,
                ground = choice(world["ground"], Ground.WATER),
                ridge = choice(world["ridge"], Ridge.PEAKS),
                light = lightOf(mood, choice(world["light"], SkyLight.SUN)),
                scatter = entries(world["scatter"], MAX_SCATTER) { o -> scatter(o)?.takeIf { known(it.kind) } },
                place = entries(world["place"], MAX_PLACE) { o -> placement(o)?.takeIf { known(it.kind) } },
                setting = setting,
                space = Composition.parse(world["space"] as? String),
                landmark = worldKind(world["landmark"])?.takeIf { known(it) },
            ),
            nature = parsedNature,
            life = LifeParser.parse(o["life"], kind, parsedNature, setting, normalizedParts, tags),
            declaredLegs = declaredLegs,
            others = (o["subjects"] as? List<*>).orEmpty().asSequence().mapNotNull { other(it, o) }.take(MAX_OTHERS).toList(),
        )
    }

    /**
     * The light that belongs to the hour. An answer often asks for a moon at dusk: that world had neither the painted
     * sky nor shadows. Storm and snow keep what was asked for.
     */
    private fun lightOf(mood: Mood, asked: SkyLight): SkyLight = when (mood) {
        Mood.DAWN, Mood.NOON, Mood.DUSK -> SkyLight.SUN
        Mood.NIGHT -> SkyLight.MOON
        Mood.STORM, Mood.SNOW -> asked
    }

    /**
     * Reads the optional `nature` object (IW-30). Unknown or missing words fall back by [DesignKind] and [Setting]: a
     * creature is `calm`, has no voice and moves (swim under water, walk otherwise); anything else keeps gait `none` and
     * stays put. The object is untrusted, so each field is a lenient [choice] over a kind-and-setting default.
     */
    private fun nature(v: Any?, kind: DesignKind, setting: Setting?, legged: Boolean): Nature {
        val isCreature = kind == DesignKind.CREATURE
        val defaultGait = when {
            !isCreature -> Gait.NONE
            setting == Setting.UNDERWATER && !legged -> Gait.SWIM
            else -> Gait.WALK
        }
        val o = v as? Map<*, *> ?: return Nature(Temper.CALM, Voice.NONE, defaultGait)
        return Nature(
            temper = choice(o["temper"], Temper.CALM),
            voice = choice(o["voice"], Voice.NONE),
            gait = choice(o["gait"], defaultGait),
        )
    }

    private fun part(o: Map<*, *>): Part? {
        val mirror = flag(o["m"])
        val blend = num(o["b"], 0f, 0.8f, 0.12f)
        val partColor = optionalColor(o["color"])
        val partPattern = optionalChoice<SkinPattern>(o["pattern"])
        val made: Part? = when (o["k"]) {
            "limb" -> {
                val nodes = (o["p"] as? List<*>).orEmpty().asSequence().mapNotNull { raw ->
                    point(raw)?.let { floatArrayOf(it.x, it.y, it.z, num((raw as List<*>).getOrNull(3), 0.015f, 5f, 0.1f)) }
                }.take(MAX_LIMB_NODES).toList()
                if (nodes.isEmpty()) return null
                Limb(FloatArray(nodes.size * 4) { nodes[it / 4][it % 4] }, blend, mirror, LifeParser.parseMove(o["move"]), partColor, partPattern)
            }
            "ball", "cut" -> {
                val isCut = o["k"] == "cut"
                Ball(point(o["c"]) ?: return null, extents(o["s"]), isCut, blend, mirror, if (isCut) null else partColor, if (isCut) null else partPattern)
            }
            "box" -> {
                val tx = num(o["tx"], 0f, 1f, 0f)
                val tz = num(o["tz"], 0f, 1f, 0f)
                val sx = num(o["sx"], -4f, 4f, 0f)
                val sz = num(o["sz"], -4f, 4f, 0f)
                val tapered = tx != 0f || tz != 0f || sx != 0f || sz != 0f
                val boxBlend = num(o["b"], 0f, 0.8f, if (tapered) 0.03f else 0.12f)
                val boxRound = num(o["r"], 0f, 0.5f, if (tapered) 0f else 0.04f)
                Box(
                    point(o["c"]) ?: return null, extents(o["s"]),
                    boxRound, num(o["yaw"], -360f, 360f, 0f), boxBlend, mirror,
                    taperX = tx, taperZ = tz, shiftX = sx, shiftZ = sz,
                    color = partColor, pattern = partPattern,
                )
            }
            else -> null
        }
        return made?.also { it.tag = ActParser.tag(o["tag"]) }
    }

    private fun detail(o: Map<*, *>): Detail? {
        val mirror = flag(o["m"])
        val color = color(o["color"], INK)
        val made: Detail? = when (o["k"]) {
            "eye" -> Eye(
                point(o["c"]) ?: return null, num(o["r"], 0.02f, 0.8f, 0.1f),
                direction(o["d"]) ?: P3(-1f, 0f, 0.6f), color(o["color"], DEFAULT_PIGMENT), mirror,
            )
            "spike" -> Spike(
                point(o["a"]) ?: return null, point(o["e"]) ?: return null,
                num(o["r"], 0.01f, 1.5f, 0.05f), color, mirror,
            )
            "line" -> {
                val source = points(o["p"], Int.MAX_VALUE)
                // Thin long strokes across their full length so a closing point survives the point budget.
                val p = if (source.size <= MAX_LINE_POINTS) source else List(MAX_LINE_POINTS) { i ->
                    source[(i.toLong() * (source.size - 1) / (MAX_LINE_POINTS - 1)).toInt()]
                }
                if (p.size < 2) null else Line(p, num(o["r"], 0.008f, 0.6f, 0.03f), color, mirror)
            }
            "fan" -> {
                val root = point(o["o"]) ?: return null
                val tips = points(o["tips"], MAX_FAN_TIPS)
                if (tips.isEmpty()) null else Fan(
                    root, tips, num(o["w"], 0.03f, 2f, 0.2f), color, mirror,
                    LifeParser.parseMove(o["move"]),
                    num(o["web"], 0f, 1f, 0f),
                )
            }
            "curl" -> Curl(
                point(o["c"]) ?: return null, num(o["r"], 0.04f, 2f, 0.2f),
                num(o["yaw"], -360f, 360f, 0f), num(o["roll"], -360f, 360f, 0f), color, mirror,
            )
            "orb" -> Orb(point(o["c"]) ?: return null, num(o["r"], 0.02f, 2f, 0.1f), color, mirror)
            else -> null
        }
        return made?.also { it.tag = ActParser.tag(o["tag"]) }
    }

    private fun scatter(o: Map<*, *>): Scatter? {
        val kind = worldKind(o["k"]) ?: return null
        val n = num(o["n"], 0f, most(kind).toFloat(), 0f).roundToInt()
        return if (n > 0) Scatter(kind, n, ActParser.parse(o["rules"], emptySet())) else null
    }

    /** Most copies of one kind that a scatter entry may ask for. */
    internal fun most(kind: WorldKind) = when (kind) {
        WorldKind.REED, WorldKind.LOTUS, WorldKind.SEA_GRASS -> 90
        WorldKind.SMALL_FISH -> 60
        WorldKind.KELP -> 40
        else -> 22
    }

    private fun placement(o: Map<*, *>): Placement? {
        val kind = worldKind(o["k"]) ?: return null
        val x = finite(o["x"]) ?: return null
        val z = finite(o["z"]) ?: return null
        return Placement(kind, x.coerceIn(-70f, 70f), z.coerceIn(-70f, 70f), num(o["s"], 0.2f, 30f, 1f),
            ActParser.parse(o["rules"], emptySet()), waterfall = kind == WorldKind.MOUNTAIN && flag(o["waterfall"]))
    }

    private fun worldKind(v: Any?): WorldKind? = WorldKind.entries.find { it.askable && it.name.lowercase(Locale.ROOT) == v }

    private inline fun <T : Any> entries(v: Any?, max: Int, crossinline read: (Map<*, *>) -> T?): List<T> =
        (v as? List<*>).orEmpty().asSequence().mapNotNull { (it as? Map<*, *>)?.let { o -> read(o) } }.take(max).toList()

    private fun points(v: Any?, max: Int): List<P3> =
        (v as? List<*>).orEmpty().asSequence().mapNotNull(::point).take(max).toList()

    /** A point needs three finite numbers. y stops just below the ground. */
    private fun point(v: Any?): P3? {
        val a = v as? List<*> ?: return null
        val x = finite(a.getOrNull(0)) ?: return null
        val y = finite(a.getOrNull(1)) ?: return null
        val z = finite(a.getOrNull(2)) ?: return null
        return P3(x.coerceIn(-14f, 14f), y.coerceIn(-0.3f, 14f), z.coerceIn(-14f, 14f))
    }

    private fun direction(v: Any?): P3? {
        val a = v as? List<*> ?: return null
        fun axis(i: Int) = num(a.getOrNull(i), -14f, 14f, 0f)
        return P3(axis(0), axis(1), axis(2)).takeIf { abs(it.x) + abs(it.y) + abs(it.z) > 1e-3f }
    }

    private fun extents(v: Any?): P3 {
        val a = v as? List<*> ?: emptyList<Any>()
        fun axis(i: Int) = num(a.getOrNull(i), 0.02f, 6f, 0.3f)
        return P3(axis(0), axis(1), axis(2))
    }

    private fun num(v: Any?, min: Float, max: Float, default: Float): Float = finite(v)?.coerceIn(min, max) ?: default

    /** Accepts a finite number, or a string that is one, since models sometimes quote numbers. */
    private fun finite(v: Any?): Float? {
        val d = when (v) {
            is Double -> v
            is String -> if (v.length <= 32 && NUMBER.matches(v)) v.toDouble() else return null
            else -> return null
        }
        // Clamp before narrowing so a finite but huge Double does not become an infinite Float.
        return if (d.isFinite()) d.coerceIn(-1e6, 1e6).toFloat() else null
    }

    private fun flag(v: Any?): Boolean = v == true || (finite(v) ?: 0f) != 0f

    /** Null for anything that is neither a flag nor a number, so that a stray word does not decide it. */
    private fun rest(v: Any?): Boolean? = v as? Boolean ?: finite(v)?.let { it != 0f }

    private fun color(v: Any?, default: Int): Int = optionalColor(v) ?: default

    private fun optionalColor(v: Any?): Int? {
        val s = (v as? String)?.takeIf { it.length <= 16 }?.lowercase(Locale.ROOT) ?: return null
        return PALETTE[s] ?: if (HEX.matches(s)) s.substring(1).toInt(16) else null
    }

    private inline fun <reified E : Enum<E>> choice(v: Any?, default: E): E =
        optionalChoice<E>(v) ?: default

    private inline fun <reified E : Enum<E>> optionalChoice(v: Any?): E? =
        enumValues<E>().find { it.name.lowercase(Locale.ROOT) == v }

    /** Single-line display text without control characters or a split surrogate pair. */
    private fun text(v: Any?, max: Int): String {
        val s = v as? String ?: return ""
        val out = StringBuilder()
        var i = 0
        while (i < s.length && out.length <= max + 1) {
            val c = s.codePointAt(i)
            i += Character.charCount(c)
            when (Character.getType(c).toByte()) {
                Character.CONTROL, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> out.append(' ')
                Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED -> Unit
                else -> out.appendCodePoint(c)
            }
        }
        return LifeParser.wholeWords(out.toString().trim(), max)
    }

    private val NUMBER = Regex("-?\\d+(\\.\\d+)?([eE][+-]?\\d+)?")
    private val HEX = Regex("#[0-9a-f]{6}")
}
