package dev.inkweaver.app.form

/**
 * The relationship of one drawn being with the person, written by the AI for this drawing (IW-63): a law of distance
 * that always runs, and answers to situations, told in words every body can act out with what it has.
 */
data class Bond(val space: BondSpace, val answers: Map<Situation, List<List<BondMove>>>) {
    fun has(vararg words: BondWord): Boolean = answers.values.any { list -> list.any { l -> l.any { it.word in words } } }

    companion object {
        /** For an answer without one: from how it is inclined and how big it is. */
        fun derive(temper: LifeTemper, size: Float, stature: Float? = null): Bond {
            val t = temper
            val big = (size - 0.5f).coerceAtLeast(0f)
            val space = BondSpace(
                keep = 2.2f + 2f * t.fear + 1.2f * t.anger - 0.8f * t.curiosity + big,
                give = 0.25f + 0.75f * t.fear - 0.3f * t.anger,
                follow = 0.8f * t.curiosity + 0.4f * t.play - 0.7f * t.fear,
                side = 0.6f * t.play,
                dare = 1.5f + t.fear + big,
            ).clamped().let { s ->
                // A real size: the distances of a small being are small ones.
                if (stature == null) s else {
                    val g = (stature / 3f).coerceIn(0.3f, 1.2f)
                    s.copy(keep = s.keep * g, dare = s.dare * g).clamped()
                }
            }
            fun one(word: BondWord, secs: Float = 2f, strength: Float = 0.7f) = listOf(BondMove(word, strength, secs))
            val strongest = maxOf(t.fear, t.anger, t.curiosity, t.play)
            val answers: Map<Situation, List<List<BondMove>>> = when (strongest) {
                t.curiosity -> mapOf(
                    Situation.COMES to listOf(one(BondWord.SNIFF)), Situation.REACH to listOf(one(BondWord.NUZZLE, 3f), one(BondWord.LEAN)),
                    Situation.STAYS to listOf(one(BondWord.RUB, 6f), one(BondWord.SIT, 4f)), Situation.RUSHES to listOf(one(BondWord.LIE, 1.5f)),
                )
                t.fear -> mapOf(
                    Situation.SEES to listOf(one(BondWord.SNIFF, 1f)), Situation.RUSHES to listOf(one(BondWord.LIE, 2f)),
                    Situation.STAYS to listOf(one(BondWord.GROOM, 3f), one(BondWord.SIT, 4f)), Situation.BEHIND to listOf(one(BondWord.PACE, 3f)),
                )
                t.anger -> mapOf(
                    Situation.COMES to listOf(one(BondWord.STALK, 2.5f)), Situation.RUSHES to listOf(one(BondWord.ROAR, 2.2f, 1f)),
                    Situation.REACH to listOf(one(BondWord.ROAR, 2.2f), one(BondWord.LUNGE, 1.5f)),
                    Situation.STAYS to listOf(one(BondWord.PACE, 5f), one(BondWord.YAWN, 2f)),
                )
                else -> mapOf(
                    Situation.SEES to listOf(one(BondWord.BOW, 1.5f)), Situation.COMES to listOf(one(BondWord.DANCE, 2.5f)),
                    Situation.REACH to listOf(one(BondWord.POUNCE, 1.5f), one(BondWord.ROLL_OVER, 2f)),
                    Situation.STAYS to listOf(one(BondWord.BOW, 1.5f), one(BondWord.SCRATCH, 2f)), Situation.LEAVES to listOf(one(BondWord.DANCE)),
                )
            }
            return Bond(space, answers)
        }
    }
}

/** [keep] and [dare] are metres between the person and the nearest of the body. */
data class BondSpace(
    val keep: Float = 2.5f, val give: Float = 0.4f, val follow: Float = 0.4f, val side: Float = 0.2f, val dare: Float = 1.5f,
) {
    fun clamped(): BondSpace {
        val d = dare.coerceIn(0.35f, 3f)
        return BondSpace(keep.coerceIn(maxOf(d, 0.6f), 8f), give.coerceIn(0f, 1f), follow.coerceIn(0f, 1f), side.coerceIn(0f, 1f), d)
    }
}

enum class Situation { SEES, COMES, RUSHES, REACH, STAYS, LEAVES, RETURNS, BEHIND }

enum class BondWord {
    SNIFF, NUZZLE, RUB, LEAN,
    BOW, ROLL_OVER, POUNCE, DANCE,
    STALK, PACE, LUNGE, ROAR,
    SIT, LIE, GROOM, SCRATCH, YAWN, SLEEP,
}

data class BondMove(val word: BondWord, val strength: Float = 0.7f, val secs: Float = 2f)
