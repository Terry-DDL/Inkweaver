package dev.inkweaver.app.touch

import dev.inkweaver.app.form.BondWord
import kotlin.math.PI
import kotlin.math.sin

/** How a body holds itself over its drawn form, as far as one word asks. */
class Pose {
    var height = 1f
    var tip = 0f
    var lean = 0f
    var spread = 0f
    var flank = 0f
    var pitch = 0f
    var lift = 0f
    var lookAside = 0f

    fun clear() { height = 1f; tip = 0f; lean = 0f; spread = 0f; flank = 0f; pitch = 0f; lift = 0f; lookAside = 0f }

    /**
     * The words a body does where it stands, by itself or before someone: [a] is how fully, [t] the seconds into it,
     * [p] how far through it, [side] +1 or -1.
     */
    fun hold(word: BondWord, a: Float, t: Float, p: Float, side: Float) {
        when (word) {
            BondWord.SNIFF -> { pitch = 0.1f * a * sin(t * 17f); lean = 0.05f * a; tip = -0.03f * a }
            BondWord.SIT -> { tip = 0.13f * a; height = 1f - 0.12f * a }
            BondWord.LIE -> height = 1f - 0.36f * a
            BondWord.GROOM -> { lookAside = 1.1f * a * side; pitch = (0.14f + 0.07f * sin(t * 9f)) * a; height = 1f - 0.08f * a }
            BondWord.SCRATCH -> { flank = 0.14f * a * side + 0.04f * a * sin(t * 28f); height = 1f - 0.14f * a }
            BondWord.YAWN -> {
                val o = a * sin(p * PI.toFloat())
                height = 1f + 0.14f * o; tip = 0.12f * o; lean = -0.04f * o; pitch = -0.1f * o
            }
            BondWord.SLEEP -> { height = 1f - 0.34f * a + 0.03f * a * sin(t * 1.3f); pitch = 0.1f * a }
            else -> Unit
        }
    }
}
