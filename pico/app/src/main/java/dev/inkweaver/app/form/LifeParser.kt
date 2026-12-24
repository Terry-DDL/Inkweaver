package dev.inkweaver.app.form

import java.util.Locale

/**
 * Untrusted parser for the optional `life` object in a design JSON (IW-33).
 * Unknown words are skipped, numbers are clamped, lists are cut to safe caps, and non-moving kinds drop place steps.
 */
object LifeParser {
    const val MAX_STEPS = 6
    const val MAX_TOUCH_LISTS = 3
    const val MAX_MOOD_CHARS = 80

    fun parse(raw: Any?, kind: DesignKind, nature: Nature): LifePlan? {
        val o = raw as? Map<*, *> ?: return null
        val canWalk = kind == DesignKind.CREATURE && nature.moves
        val mood = (o["mood"] as? String)?.trim()?.take(MAX_MOOD_CHARS).orEmpty()
        val size = num(o["size"], 0f, 1f, 0.4f)
        val idle = parseSteps(o["idle"], canWalk)
        val near = parseSteps(o["near"], canWalk)
        val touch = (o["touch"] as? List<*>).orEmpty()
            .take(MAX_TOUCH_LISTS)
            .mapNotNull { entry ->
                val list = parseSteps(entry, canWalk)
                list.ifEmpty { null }
            }
        val voice = parseVoice(o["voice"])
        if (idle.isEmpty() && near.isEmpty() && touch.isEmpty()) return LifeDefaults.forKind(kind, nature)
        return LifePlan(mood = mood, size = size, idle = idle, near = near, touch = touch, voice = voice)
    }

    fun parseMove(raw: Any?): PartMove? {
        val s = (raw as? String)?.lowercase(Locale.ROOT)?.trim() ?: return null
        return PartMove.entries.find { it.name.lowercase(Locale.ROOT) == s }
    }

    private fun parseSteps(raw: Any?, canWalk: Boolean): List<LifeStep> {
        val list = raw as? List<*> ?: return emptyList()
        val out = ArrayList<LifeStep>(minOf(list.size, MAX_STEPS))
        for (item in list) {
            if (out.size >= MAX_STEPS) break
            val m = item as? Map<*, *> ?: continue
            val word = (m["do"] as? String)?.lowercase(Locale.ROOT)?.trim() ?: continue
            val action = LifeAction.entries.find { it.name.lowercase(Locale.ROOT) == word } ?: continue
            if (!canWalk && action in LifePlan.PLACE_MOVES) continue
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

    private fun num(raw: Any?, lo: Float, hi: Float, default: Float): Float {
        val d = when (raw) {
            is Number -> raw.toDouble()
            else -> return default
        }
        if (!d.isFinite()) return default
        return d.toFloat().coerceIn(lo, hi)
    }
}
