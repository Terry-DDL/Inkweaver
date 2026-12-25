package dev.inkweaver.app.form

import java.util.Locale

/**
 * Untrusted parser for the optional `life` object and `life.motion` parameters in a design JSON (IW-33/IW-39).
 * Unknown words are skipped, numbers are clamped, lists are cut to safe caps, and movement is decided by `motion` /
 * design kind rather than fixed subject lists.
 */
object LifeParser {
    const val MAX_STEPS = 6
    const val MAX_TOUCH_LISTS = 3
    const val MAX_MOOD_CHARS = 80

    fun parse(
        raw: Any?,
        kind: DesignKind,
        nature: Nature,
        setting: Setting? = null,
        parts: List<Part> = emptyList(),
        tags: Set<String> = emptySet(),
    ): LifePlan? {
        val o = raw as? Map<*, *> ?: return null
        val parsedMotion = parseMotion(o["motion"], parts, setting, nature.gait)
        // Movement is allowed for any kind with an explicit `motion` block, creatures, abstract forms, or legacy moving gait.
        val canMove = parsedMotion != null ||
            kind == DesignKind.CREATURE ||
            kind == DesignKind.ABSTRACT ||
            nature.gait != Gait.NONE
        val mood = (o["mood"] as? String)?.trim()?.take(MAX_MOOD_CHARS).orEmpty()
        val stature = num(o["stature"], MIN_STATURE, MAX_STATURE, -1f).takeIf { it >= MIN_STATURE }
        // A being with a real size sounds, walks and turns by that size.
        val size = if (stature != null) sizeOf(stature) else num(o["size"], 0f, 1f, 0.4f)
        val idle = parseSteps(o["idle"], canMove)
        val near = parseSteps(o["near"], canMove)
        val touch = (o["touch"] as? List<*>).orEmpty()
            .take(MAX_TOUCH_LISTS)
            .mapNotNull { entry ->
                val list = parseSteps(entry, canMove)
                list.ifEmpty { null }
            }
        val voice = parseVoice(o["voice"])
        val material = parseMaterial(o["material"])
        val rules = ActParser.parse(o["rules"], tags)
        val temper = (o["temper"] as? Map<*, *>)?.let {
            LifeTemper(
                num(it["fear"], 0f, 1f, 0.3f), num(it["curiosity"], 0f, 1f, 0.5f),
                num(it["anger"], 0f, 1f, 0.2f), num(it["play"], 0f, 1f, 0.3f),
            )
        }
        val can = (o["can"] as? Map<*, *>)?.let {
            val base = LifeCan.derive(
                parsedMotion ?: MotionParams.deriveFromShape(parts, setting, nature.gait),
                parts.any { p -> p is Limb && p.move == PartMove.FLAP },
                parts.any { p -> p is Limb && (p.move == PartMove.STEP || (p.move == null && LegGuard.isLeg(p))) },
            )
            LifeCan(
                num(it["fly"], 0f, 1f, base.fly), num(it["dive"], 0f, 1f, base.dive),
                num(it["gallop"], 0f, 1f, base.gallop), num(it["creep"], 0f, 1f, base.creep),
                num(it["leap"], 0f, 1f, base.leap), num(it["rear"], 0f, 1f, base.rear),
                num(it["coil"], 0f, 1f, base.coil), num(it["flat"], 0f, 1f, base.flat),
                num(it["spread"], 0f, 1f, base.spread),
            )
        }
        val trick = parseSteps(o["trick"], canMove)
        val heed = num(o["heed"], -1f, 1f, 0f)
        val own = if (canMove) OwnLives.parse(o["own"]) else emptyList()
        // A thing that cannot move has no bond.
        val bond = if (canMove) parseBond(o["bond"]) else null
        if (idle.isEmpty() && near.isEmpty() && touch.isEmpty() && parsedMotion == null && rules.isEmpty() && temper == null && can == null && trick.isEmpty() && bond == null && stature == null && own.isEmpty() && heed == 0f) {
            return LifeDefaults.forKind(kind, nature)
        }
        return LifePlan(
            mood = mood,
            size = size,
            idle = idle,
            near = near,
            touch = touch,
            voice = voice,
            motion = parsedMotion,
            material = material,
            rules = rules,
            temper = temper,
            can = can,
            trick = trick,
            bond = bond,
            stature = stature,
            heed = heed,
            own = own,
            front = o["front"] == true,
        )
    }

    const val MIN_STATURE = 0.4f
    const val MAX_STATURE = 9f

    /** 0 for the smallest being to 1 for the largest, evenly by ratio. */
    fun sizeOf(stature: Float): Float =
        (kotlin.math.ln(stature / MIN_STATURE) / kotlin.math.ln(MAX_STATURE / MIN_STATURE)).coerceIn(0f, 1f)

    const val MAX_ENTRIES = 8
    private const val MAX_MOVES = 4

    /** `{"space":{..},"when":[{"on":situation,"do":[{"do":word,..}]}]}`; two entries of one situation take turns. */
    fun parseBond(raw: Any?): Bond? {
        val o = raw as? Map<*, *> ?: return null
        val s = o["space"] as? Map<*, *>
        val base = BondSpace()
        val space = BondSpace(
            num(s?.get("keep"), 0.6f, 8f, base.keep), num(s?.get("give"), 0f, 1f, base.give),
            num(s?.get("follow"), 0f, 1f, base.follow), num(s?.get("side"), 0f, 1f, base.side),
            num(s?.get("dare"), 0.35f, 3f, base.dare),
        ).clamped()
        val answers = LinkedHashMap<Situation, ArrayList<List<BondMove>>>()
        var entries = 0
        for (item in (o["when"] as? List<*>).orEmpty()) {
            if (entries >= MAX_ENTRIES) break
            val m = item as? Map<*, *> ?: continue
            val on = Situation.entries.find { it.name.equals((m["on"] as? String)?.trim(), ignoreCase = true) } ?: continue
            val moves = (m["do"] as? List<*>).orEmpty().mapNotNull { entry ->
                val e = entry as? Map<*, *> ?: return@mapNotNull null
                val word = BondWord.entries.find { it.name.equals((e["do"] as? String)?.trim(), ignoreCase = true) } ?: return@mapNotNull null
                BondMove(word, num(e["strength"], 0f, 1f, 0.7f), num(e["secs"], 0.5f, 8f, 2f))
            }.take(MAX_MOVES)
            val lists = answers.getOrPut(on) { ArrayList() }
            if (moves.isEmpty() || lists.size >= 2) continue
            lists += moves
            entries++
        }
        answers.values.removeAll { it.isEmpty() }
        return if (s == null && answers.isEmpty()) null else Bond(space, answers)
    }

    /** Parses optional `life.material`, returning null for missing or unknown words. */
    fun parseMaterial(raw: Any?): SubjectMaterial? {
        val s = (raw as? String)?.lowercase(Locale.ROOT)?.trim() ?: return null
        return SubjectMaterial.entries.find { it.name.lowercase(Locale.ROOT) == s }
    }

    /** Parses optional `life.motion` numbers, filling missing fields from shape defaults. */
    fun parseMotion(
        raw: Any?,
        parts: List<Part> = emptyList(),
        setting: Setting? = null,
        legacyGait: Gait = Gait.NONE,
    ): MotionParams? {
        val m = raw as? Map<*, *> ?: return null
        val base = MotionParams.deriveFromShape(parts, setting, legacyGait)
        val carry = choice(m["carry"], base.carry)
        val waveAxis = choice(m["wave_axis"], base.waveAxis)
        val order = choice(m["order"], base.order)
        val wave = num(m["wave"], 0f, 1f, base.wave)
        val squash = num(m["squash"], 0f, 1f, base.squash)
        return MotionParams(
            carry = carry,
            wave = wave,
            waveAxis = waveAxis,
            waveLen = num(m["wave_len"], 0.25f, 4.0f, base.waveLen),
            spring = num(m["spring"], 0f, 1f, base.spring),
            stride = num(m["stride"], 0.05f, 2.5f, base.stride),
            tempo = num(m["tempo"], 0.2f, 3.0f, base.tempo),
            lift = num(m["lift"], 0f, 1.5f, base.lift),
            order = order,
            lean = num(m["lean"], 0f, 1f, base.lean),
            squash = squash,
            headingDeg = num(m["heading"], -180f, 180f, base.headingDeg),
            pulse = num(m["pulse"], 0f, 1f, MotionParams.hanging(carry, wave, order, squash)),
        ).clamped()
    }

    fun parseMove(raw: Any?): PartMove? {
        val s = (raw as? String)?.lowercase(Locale.ROOT)?.trim() ?: return null
        return PartMove.entries.find { it.name.lowercase(Locale.ROOT) == s }
    }

    private fun parseSteps(raw: Any?, canMove: Boolean): List<LifeStep> {
        val list = raw as? List<*> ?: return emptyList()
        val out = ArrayList<LifeStep>(minOf(list.size, MAX_STEPS))
        for (item in list) {
            if (out.size >= MAX_STEPS) break
            val m = item as? Map<*, *> ?: continue
            val word = (m["do"] as? String)?.lowercase(Locale.ROOT)?.trim() ?: continue
            val action = LifeAction.entries.find { it.name.lowercase(Locale.ROOT) == word } ?: continue
            if (!canMove && action in LifePlan.PLACE_MOVES) continue
            out += LifeStep(
                action = action,
                far = num(m["far"], 0f, 8f, 0f),
                speed = num(m["speed"], 0.2f, 2.5f, 1f),
                strength = num(m["strength"], 0f, 1f, 0.6f),
                times = num(m["times"], 1f, 5f, 1f).toInt(),
                secs = num(m["secs"], 0.2f, 4.0f, 0.8f),
            )
        }
        return out
    }

    private fun parseVoice(raw: Any?): LifeVoice {
        val m = raw as? Map<*, *> ?: return LifeVoice()
        val word = (m["family"] as? String)?.lowercase(Locale.ROOT)?.trim()
        val family = VoiceFamily.entries.find { it.name.lowercase(Locale.ROOT) == word } ?: VoiceFamily.NONE
        val pitch = num(m["pitch"], -1f, 1f, 0f)
        return LifeVoice(family = family, pitch = pitch)
    }

    private inline fun <reified E : Enum<E>> choice(raw: Any?, default: E): E {
        val s = (raw as? String)?.lowercase(Locale.ROOT)?.trim() ?: return default
        return enumValues<E>().find { it.name.lowercase(Locale.ROOT) == s } ?: default
    }

    private fun num(raw: Any?, lo: Float, hi: Float, default: Float): Float {
        val d = when (raw) {
            is Number -> raw.toDouble()
            is String -> raw.trim().toDoubleOrNull() ?: return default
            else -> return default
        }
        if (!d.isFinite()) return default
        return d.toFloat().coerceIn(lo, hi)
    }
}
