package dev.inkweaver.app.form

/** A kind of place a being may go to by itself (IW-73). Never a particular thing: the world says where it is. */
enum class OwnPlace { WATER, TREE, FLOWER, ROCK, SHADE, LIGHT, OPEN, HIGH, FLYER, PERSON, HOME }

/** What every body can do there with what it has. */
enum class OwnWord {
    SNIFF, BOW, ROLL_OVER, POUNCE, DANCE, STALK, PACE, ROAR, SIT, LIE, GROOM, SCRATCH, YAWN, SLEEP,
    DRINK, DIG, LOOK_UP, LISTEN, FOLLOW, SPLASH, RUB_ON, HIDE_BEHIND, BASK;

    val lively: Boolean get() = this == DANCE || this == POUNCE || this == ROLL_OVER || this == BOW || this == SPLASH || this == FOLLOW || this == DIG
    val restful: Boolean get() = this == SIT || this == LIE || this == SLEEP || this == BASK || this == GROOM || this == LISTEN
}

/** One thing it does for itself: where, and one to three words. */
data class OwnEntry(val at: OwnPlace, val does: List<OwnWord>)

object OwnLives {
    const val MAX_ENTRIES = 6
    const val MAX_WORDS = 3

    /** `[{"at":place,"do":[word,..]}]`; unknown places and words are skipped. */
    fun parse(raw: Any?): List<OwnEntry> {
        val out = ArrayList<OwnEntry>()
        for (item in (raw as? List<*>).orEmpty()) {
            if (out.size >= MAX_ENTRIES) break
            val m = item as? Map<*, *> ?: continue
            val at = name(m["at"])?.let { w -> OwnPlace.entries.find { it.name == w } } ?: continue
            val does = (m["do"] as? List<*> ?: listOf(m["do"])).mapNotNull(::word).take(MAX_WORDS)
            if (does.isNotEmpty()) out += OwnEntry(at, does)
        }
        return out
    }

    private fun name(raw: Any?): String? = (raw as? String)?.trim()?.uppercase(java.util.Locale.ROOT)

    private fun word(raw: Any?): OwnWord? {
        val w = name(if (raw is Map<*, *>) raw["do"] else raw) ?: return null
        // The words of nearness to a person go to a thing instead.
        return when (w) {
            "NUZZLE", "RUB", "LEAN" -> OwnWord.RUB_ON
            "LUNGE" -> OwnWord.POUNCE
            else -> OwnWord.entries.find { it.name == w }
        }
    }

    /** For an answer without one: the five that fit its temper best. */
    fun derive(temper: LifeTemper): List<OwnEntry> {
        val t = temper
        fun entry(score: Float, at: OwnPlace, vararg does: OwnWord) = score to OwnEntry(at, does.toList())
        val all = listOf(
            entry(0.45f + t.curiosity, OwnPlace.FLOWER, OwnWord.SNIFF, OwnWord.LOOK_UP),
            entry(0.75f, OwnPlace.WATER, OwnWord.DRINK, OwnWord.LOOK_UP),
            entry(0.2f + t.curiosity + 0.5f * t.play, OwnPlace.FLYER, OwnWord.FOLLOW, OwnWord.LOOK_UP),
            entry(0.3f + 1.2f * t.play, OwnPlace.OPEN, OwnWord.DANCE, OwnWord.POUNCE),
            entry(0.1f + t.play, OwnPlace.WATER, OwnWord.SPLASH, OwnWord.SIT),
            entry(0.2f + 1.3f * t.fear, OwnPlace.TREE, OwnWord.HIDE_BEHIND, OwnWord.LISTEN),
            entry(0.1f + 1.4f * t.anger, OwnPlace.OPEN, OwnWord.PACE, OwnWord.ROAR),
            entry(0.3f + t.anger, OwnPlace.ROCK, OwnWord.RUB_ON, OwnWord.SCRATCH),
            entry(0.55f, OwnPlace.SHADE, OwnWord.LIE, OwnWord.YAWN),
            entry(0.5f, OwnPlace.LIGHT, OwnWord.BASK, OwnWord.GROOM),
            entry(0.4f + 0.5f * t.curiosity, OwnPlace.ROCK, OwnWord.DIG, OwnWord.LISTEN),
        )
        return all.sortedByDescending { it.first }.map { it.second }.distinctBy { it.at }.take(5)
    }
}
