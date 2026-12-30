package dev.inkweaver.app.form

import dev.inkweaver.app.sound.VoiceSounds

/** Keep the original step or rule so the caller can play it with all its authored settings. */
data class Choice(
    val word: String,
    val step: LifeStep? = null,
    val rule: ActRule? = null,
) {
    init {
        require((step == null) != (rule == null))
    }

    val action: ActKind get() = rule?.kind ?: ActKind.STEP
}

/** The first usable choice in each of travel, body movement and world effects. */
fun choicesOf(design: FormDesign, canMove: Boolean, heard: LifeVoice? = null): List<Choice> {
    val own = design.life?.takeUnless { it.isWordlessDefault() }?.let { ownChoices(design, it, canMove) }.orEmpty()
    val base = own.ifEmpty { if (canMove) anyBeing else emptyList() }
    return withCall(design, base, heard)
}

/** Resting a hand on a living being offers its call among the three signs. */
internal fun withCall(design: FormDesign, base: List<Choice>, heard: LifeVoice? = null): List<Choice> {
    val word = callWord(design, heard) ?: return base.take(3)
    val call = base.find { it.step?.action == LifeAction.CALL }
    val callChoice = (call ?: Choice(word, step = LifeStep(LifeAction.CALL))).copy(word = word)
    val others = base.filter { it.step?.action != LifeAction.CALL }
    val used = HashSet<String>()
    used += word
    val seated = ArrayList<Choice>()
    val keptWord = ArrayList<Boolean>()
    for (choice in others) {
        val next = when {
            choice.word !in used -> choice.word
            else -> {
                val cue = choice.step?.action?.cue()?.word ?: choice.rule?.cue()?.word
                if (cue != null && cue !in used) cue else "$word again"
            }
        }
        used += next
        seated += if (next == choice.word) choice else choice.copy(word = next)
        keptWord += next == choice.word
    }
    while (seated.size > 2) {
        val drop = keptWord.indexOfLast { it }.let { if (it >= 0) it else seated.lastIndex }
        seated.removeAt(drop)
        keptWord.removeAt(drop)
    }
    return seated + callChoice
}

private fun callWord(design: FormDesign, heard: LifeVoice? = null): String? {
    if (heard != null) {
        val event = VoiceSounds.eventFor(heard.family) ?: return null
        if (!event.name.startsWith("VOICE_")) return null
        return VoiceSounds.signWord(event)
    }
    val life = design.life
    val voice = life?.voice ?: LifeVoice()
    val movesItself = design.nature.moves || life?.motion != null || life?.stature != null
    val winged = design.nature.gait == Gait.FLY ||
        design.parts.any { it is Limb && it.move == PartMove.FLAP } ||
        design.details.any { it is Fan && it.move == PartMove.FLAP }
    val water = voice.family == VoiceFamily.WATER ||
        design.world.setting == Setting.WATER ||
        design.world.setting == Setting.UNDERWATER
    val body = VoiceSounds.proportions(design.parts)
    val legs = design.declaredLegs ?: body.legs
    return VoiceSounds.livingWord(
        voice, life?.size ?: 0.4f, legs, winged, water, movesItself, body.thickOverLength, body.legOverLength,
    )
}

/** What every living thing can do that says nothing of itself: a hand on it is never left without an answer. */
private val anyBeing = listOf(
    LifeStep(LifeAction.COME, far = 1.6f, speed = 0.8f, secs = 3f),
    LifeStep(LifeAction.SPIN, secs = 1.2f),
).map { Choice(it.action.cue()!!.word, step = it) }

private fun ownChoices(design: FormDesign, life: LifePlan, canMove: Boolean): List<Choice> {
    val floats by lazy { life.effectiveMotion(design).carry == MotionCarry.FLOAT }
    fun supports(action: LifeAction): Boolean = when (action) {
        // The player sends a floating subject underwater when diving is its stronger ability.
        LifeAction.FLY -> life.can?.let { it.fly > MIN_FLIGHT && (!floats || it.fly >= it.dive) } == true
        LifeAction.DIVE -> floats && (life.can?.let { it.dive > MIN_FLIGHT } ?: true)
        else -> true
    }

    val selected = linkedMapOf<ChoiceEffect, Choice>()
    fun offerStep(step: LifeStep) {
        val cue = step.action.cue() ?: return
        if (!step.hasVisibleStrength()) return
        if ((cue.effect == ChoiceEffect.WORLD || canMove) && supports(step.action)) {
            selected.putIfAbsent(cue.effect, Choice(cue.word, step = step))
        }
    }
    fun offerRule(rule: ActRule) {
        val cue = rule.cue() ?: return
        // A stationary subject can still turn a named part under its own rule.
        val localTurn = rule.kind == ActKind.TURN && rule.target.isNotEmpty()
        if ((cue.effect == ChoiceEffect.WORLD || canMove || localTurn) && rule.step?.let(::supports) != false) {
            selected.putIfAbsent(cue.effect, Choice(cue.word, rule = rule))
        }
    }

    val (touchRules, otherRules) = life.rules.partition { it.on == ActWhen.TOUCH || it.on == ActWhen.AGAIN }
    touchRules.forEach(::offerRule)
    life.touch.forEach { it.forEach(::offerStep) }
    otherRules.forEach(::offerRule)
    life.near.forEach(::offerStep)
    life.trick.forEach(::offerStep)
    life.idle.forEach(::offerStep)
    return selected.values.toList()
}

/** Choices of scenery that has rules of its own: it stays where it stands, so only effects and a turning part. */
fun choicesOfRules(rules: List<ActRule>): List<Choice> {
    val selected = linkedMapOf<ChoiceEffect, Choice>()
    for (rule in rules) {
        val cue = rule.cue() ?: continue
        if (cue.effect == ChoiceEffect.WORLD || rule.kind == ActKind.TURN && rule.target.isNotEmpty()) {
            selected.putIfAbsent(cue.effect, Choice(cue.word, rule = rule))
        }
    }
    return selected.values.toList()
}

private const val MIN_FLIGHT = 0.05f

private enum class ChoiceEffect { TRAVEL, BODY, WORLD }

private data class ChoiceCue(val effect: ChoiceEffect, val word: String)

private fun travel(word: String) = ChoiceCue(ChoiceEffect.TRAVEL, word)
private fun body(word: String) = ChoiceCue(ChoiceEffect.BODY, word)
private fun world(word: String) = ChoiceCue(ChoiceEffect.WORLD, word)

private fun LifeAction.cue(): ChoiceCue? = when (this) {
    LifeAction.COME -> travel("Come closer")
    LifeAction.PASS_BY -> travel("Pass by")
    LifeAction.LEAVE -> travel("Move away")
    LifeAction.CIRCLE -> travel("Circle")
    LifeAction.HIDE -> travel("Hide")
    LifeAction.HOME -> travel("Go home")
    LifeAction.FLY -> travel("Fly")
    LifeAction.DIVE -> travel("Dive")
    LifeAction.TURN_AWAY -> body("Turn away")
    LifeAction.CROUCH -> body("Crouch")
    LifeAction.STRETCH -> body("Stretch")
    LifeAction.HOP -> body("Hop")
    LifeAction.SHAKE -> body("Shake")
    LifeAction.NOD -> body("Nod")
    LifeAction.SWAY -> body("Sway")
    LifeAction.SPIN -> body("Spin")
    LifeAction.SWELL -> body("Grow")
    LifeAction.SHRINK -> body("Shrink")
    LifeAction.LIE_DOWN -> body("Lie down")
    LifeAction.REAR -> body("Rear up")
    LifeAction.COIL -> body("Coil")
    LifeAction.FLATTEN -> body("Flatten")
    LifeAction.SPREAD -> body("Spread out")
    LifeAction.GLOW -> world("Shine")
    LifeAction.PETALS -> world("Shed petals")
    LifeAction.INK_RIPPLE -> world("Ripple")
    LifeAction.WATER_RING -> world("Ripple")
    LifeAction.MIST -> world("Make mist")
    LifeAction.BUBBLES -> world("Blow bubbles")
    LifeAction.SPARKS -> world("Sparkle")
    // A call is sound only. Rise clears an earlier pose without a gesture of its own.
    LifeAction.LOOK, LifeAction.WAIT, LifeAction.CALL, LifeAction.RISE -> null
}

private fun LifeStep.hasVisibleStrength(): Boolean = when (action) {
    LifeAction.CROUCH, LifeAction.STRETCH, LifeAction.HOP, LifeAction.SHAKE, LifeAction.NOD,
    LifeAction.SWAY, LifeAction.SWELL, LifeAction.SHRINK, LifeAction.LIE_DOWN -> strength > 0f
    else -> true
}

private fun ActRule.cue(): ChoiceCue? {
    val cue = when (kind) {
        ActKind.TURN -> body(if (kotlin.math.abs(amount) >= 360f) "Spin" else "Turn")
        ActKind.SLIDE -> if (target.isEmpty()) travel("Slide") else body("Slide")
        ActKind.BEND -> body("Bend")
        ActKind.SWELL -> body(if (amount > 0f) "Grow" else "Shrink")
        ActKind.SHAKE -> body("Shake")
        ActKind.LIGHT -> world("Shine")
        ActKind.COLOR -> world("Change color")
        ActKind.DROPS -> return world("Drip")
        ActKind.DUST -> return world("Puff")
        ActKind.STEP -> return step?.cue()
    }
    return cue.takeIf { amount.isFinite() && amount != 0f }
}

/** LifeParser keeps a copy of legacy default steps when an explicit life block has no usable behavior. */
private fun LifePlan.isWordlessDefault(): Boolean {
    if (mood.isNotEmpty() || temper == null || rules.isNotEmpty() || trick.isNotEmpty() ||
        can != null || stature != null || own.isNotEmpty() || bond != null || heed != 0f
    ) return false
    return legacyDefaults.any {
        size == it.size && idle == it.idle && near == it.near && touch == it.touch &&
            motion == it.motion && material == it.material && temper == it.effectiveTemper()
    }
}

private val legacyDefaults = Temper.entries.map { LifeDefaults.forTemper(it) } +
    listOf(DesignKind.OBJECT, DesignKind.LANDSCAPE, DesignKind.ABSTRACT).map { LifeDefaults.forKind(it, Nature.STILL) }
