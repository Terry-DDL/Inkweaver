package dev.inkweaver.app.form

import java.util.Locale

/** What makes a rule happen. */
enum class ActWhen { TOUCH, AGAIN, NEAR, AWAY, TIME, AFTER }

/** What a rule does to its target. [STEP] performs one of the existing [LifeAction] steps. */
enum class ActKind { TURN, SLIDE, BEND, SWELL, SHAKE, LIGHT, COLOR, DROPS, DUST, STEP }

enum class ActAxis { X, Y, Z }

/** Where a part turns or bends from, seen in the picture. AUTO reads it from the shape. */
enum class ActHinge { AUTO, START, END, CENTER, TOP, BOTTOM, LEFT, RIGHT }

/**
 * One AI-invented "when this, then that" (IW-43). [part] is the tag whose touch counts ("" is the whole thing), [target]
 * is the tag that acts. [amount] is degrees for TURN, BEND and SHAKE, metres for SLIDE, a share of the size for SWELL and
 * a strength for LIGHT and COLOR. [stay] keeps the result until the next trigger.
 */
data class ActRule(
    val on: ActWhen,
    val kind: ActKind,
    val part: String = "",
    val target: String = "",
    val amount: Float = 0f,
    val speed: Float = 1f,
    val stay: Boolean = false,
    val secs: Float = 0.4f,
    val delay: Float = 0f,
    /** Index of the earlier rule that an AFTER rule follows. */
    val after: Int = -1,
    val axis: ActAxis? = null,
    val hinge: ActHinge = ActHinge.AUTO,
    val color: Int = 0xffd27a,
    val step: LifeAction? = null,
    /** For a [ActWhen.NEAR] rule: it happens again every so many seconds while the person stays near (IW-73). */
    val every: Float = 0f,
)

/** Untrusted parser for the `rules` list. A rule that makes no sense is dropped alone; nothing here throws. */
object ActParser {
    const val MAX_RULES = 12
    private const val MAX_TAG = 16
    const val MIN_EVERY = 2f

    fun tag(raw: Any?): String = (raw as? String)?.trim()?.lowercase(Locale.ROOT)?.take(MAX_TAG).orEmpty()

    /** [tags] are the tags that exist. A rule naming another tag is dropped. */
    fun parse(raw: Any?, tags: Set<String>): List<ActRule> {
        val list = raw as? List<*> ?: return emptyList()
        val out = ArrayList<ActRule>()
        // Position in the AI's list to position among the kept rules, for "after".
        val kept = HashMap<Int, Int>()
        for ((index, item) in list.take(MAX_RULES * 2).withIndex()) {
            if (out.size >= MAX_RULES) break
            val m = item as? Map<*, *> ?: continue
            val on = word(m["on"])?.let { w -> ActWhen.entries.find { it.name.lowercase(Locale.ROOT) == w } } ?: continue
            val does = word(m["do"]) ?: continue
            var kind = ActKind.entries.find { it != ActKind.STEP && it.name.lowercase(Locale.ROOT) == does }
            var step: LifeAction? = null
            val part = tag(m["part"])
            var target = tag(m["at"]).ifEmpty { part }
            if ((part.isNotEmpty() && part !in tags) || (target.isNotEmpty() && target !in tags)) continue
            if (kind == null) {
                step = LifeAction.entries.find { it.name.lowercase(Locale.ROOT) == does } ?: continue
                // A body word aimed at a part moves that part in the closest way there is.
                val onPart = if (target.isEmpty()) null else onPart(step)
                kind = onPart ?: ActKind.STEP
                if (onPart != null) step = null
            }
            var after = -1
            if (on == ActWhen.AFTER) {
                val asked = number(m["after"])?.toInt() ?: (index - 1)
                after = kept[asked] ?: continue
            }
            val color = colorOf(m["color"])
            if (kind == ActKind.COLOR && color == null) continue
            val (low, high, usual) = range(kind)
            val amount = (number(m["amount"]) ?: usual).coerceIn(low, high)
            // Too little to be seen makes no sense either.
            if (kotlin.math.abs(amount) < kotlin.math.abs(usual) * 0.1f) continue
            kept[index] = out.size
            out += ActRule(
                on = on, kind = kind, part = part, target = target, amount = amount,
                speed = (number(m["speed"]) ?: 1f).coerceIn(0.2f, 3f),
                stay = m["stay"] == true,
                secs = (number(m["secs"]) ?: 0.4f).coerceIn(0f, 6f),
                delay = (number(m["delay"]) ?: if (on == ActWhen.TIME) 4f else 0f).coerceIn(0f, 30f),
                after = after,
                axis = word(m["axis"])?.let { w -> ActAxis.entries.find { it.name.lowercase(Locale.ROOT) == w } },
                hinge = word(m["hinge"])?.let { w -> ActHinge.entries.find { it.name.lowercase(Locale.ROOT) == w } } ?: ActHinge.AUTO,
                color = color ?: 0xffd27a,
                step = step,
                every = if (on == ActWhen.NEAR) number(m["every"])?.coerceIn(MIN_EVERY, 30f) ?: 0f else 0f,
            )
        }
        return out
    }

    /** Lowest, highest and usual [ActRule.amount] of a kind. */
    fun range(kind: ActKind): Triple<Float, Float, Float> = when (kind) {
        ActKind.TURN -> Triple(-1080f, 1080f, 80f)
        ActKind.BEND -> Triple(-100f, 100f, 35f)
        ActKind.SHAKE -> Triple(-30f, 30f, 10f)
        ActKind.SLIDE -> Triple(-1.5f, 1.5f, 0.35f)
        ActKind.SWELL -> Triple(-0.5f, 0.8f, 0.25f)
        else -> Triple(0f, 1f, 0.8f)
    }

    fun onPart(step: LifeAction): ActKind? = when (step) {
        LifeAction.SPIN -> ActKind.TURN
        LifeAction.NOD, LifeAction.SWAY -> ActKind.BEND
        LifeAction.SHAKE -> ActKind.SHAKE
        LifeAction.SWELL, LifeAction.STRETCH -> ActKind.SWELL
        LifeAction.HOP, LifeAction.RISE -> ActKind.SLIDE
        LifeAction.GLOW -> ActKind.LIGHT
        else -> null
    }

    private fun word(raw: Any?): String? = (raw as? String)?.trim()?.lowercase(Locale.ROOT)

    private fun number(raw: Any?): Float? {
        val d = when (raw) {
            is Number -> raw.toDouble()
            is String -> raw.trim().toDoubleOrNull()
            else -> null
        } ?: return null
        return if (d.isFinite()) d.coerceIn(-1e6, 1e6).toFloat() else null
    }

    private fun colorOf(raw: Any?): Int? {
        val s = word(raw) ?: return null
        return if (s.length == 7 && s[0] == '#') s.substring(1).toIntOrNull(16) else null
    }
}
