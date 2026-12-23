package dev.inkweaver.app.touch

/** What a touch can land on. Movement and, later, sound read the [TouchEvent] that carries it. */
enum class TouchKind {
    /** The drawing itself, when it is a creature: it turns toward the person. */
    CREATURE,

    /** The drawing itself, when it is not a creature: the touch is reported only. */
    SUBJECT,

    /** One school of fish under water: it darts apart and gathers again. */
    SCHOOL,

    /** The old tree: reported only; Claude Code adds falling petals. */
    OLD_TREE,

    /** A painted guqin: reported only; Claude Code adds the strings. */
    GUQIN,

    /** The seabed under water: bubbles rise from the touched place. */
    SEABED,
}

/** The shape of an invisible collider, kept simple so collision stays cheap (no mesh colliders). */
enum class TouchShape { BOX, SPHERE, CAPSULE }

/**
 * One touchable thing of the finished world, in pure data. [x], [y], [z] is its centre in the world's local metres and
 * [radius] its simple half-size. A [TouchShape.CAPSULE] stands [radius] wide and [height] tall. [source] is the index of
 * the mover (for [TouchKind.SCHOOL]) or -1, so a reaction can find the copies it moves.
 */
data class TouchTarget(
    val kind: TouchKind,
    val x: Float,
    val y: Float,
    val z: Float,
    val radius: Float,
    val height: Float,
    val shape: TouchShape,
    val source: Int = -1,
)

/** A touch, reported once. [x], [y], [z] is where it landed, in the world's local metres. */
data class TouchEvent(
    val target: TouchTarget,
    val x: Float,
    val y: Float,
    val z: Float,
    /** Seconds on the world clock when the touch was reported, so a reaction can run as a pure function of time. */
    val atSec: Float,
)
