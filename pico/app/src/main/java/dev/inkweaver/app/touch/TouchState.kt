package dev.inkweaver.app.touch

/**
 * Holds the one touch that is being answered and decides when a touch is allowed. Pure Kotlin, so the "when" and the "one
 * event" rules can be tested on the JVM. The SDK layer feeds it the world clock and whether the world stands.
 *
 * Movement reads [active] every frame. A one-shot listener is told the moment a touch is reported, so a reaction that
 * lasts no time (tree, guqin, a non-creature subject) still reaches IW-16B and the sound, which [active] alone would miss.
 */
class TouchState(private val onTouch: (TouchEvent) -> Unit = {}) {
    /** The touch now being answered, or null. Movement reads it. */
    var active: TouchEvent? = null
        private set

    /** Only true while the world stands still and whole. Enter, the AI change, Return and Reset set it false. */
    private var standing = false

    /** The world is whole and still from now on, or it is not. Leaving the standing state ends any running reaction. */
    fun setStanding(standing: Boolean) {
        this.standing = standing
        if (!standing) active = null
    }

    /**
     * Reports a touch, once. It is taken only while the world stands and the same thing is not still reacting, so a second tap on
     * it is ignored until the first is done. On success the listener is told at once. Returns the event, or null when refused.
     */
    fun report(target: TouchTarget, x: Float, y: Float, z: Float, nowSec: Float): TouchEvent? {
        if (!standing) return null
        val current = active
        // What one has drawn answers every touch at once (IW-250).
        if (current != null && current.target == target && target.kind != TouchKind.CREATURE && target.kind != TouchKind.SUBJECT && TouchReaction.isRunning(current.target.kind, nowSec - current.atSec)) return null
        val event = TouchEvent(target, x, y, z, nowSec)
        active = event
        onTouch(event)
        return event
    }

    /** Lets go of a reaction that has finished, so the item rests again. Call it each frame with the world clock. */
    fun settle(nowSec: Float) {
        val current = active ?: return
        if (!TouchReaction.isRunning(current.target.kind, nowSec - current.atSec)) active = null
    }
}
