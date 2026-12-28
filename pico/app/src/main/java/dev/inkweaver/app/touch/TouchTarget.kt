package dev.inkweaver.app.touch

import dev.inkweaver.app.form.WorldKind

enum class NearSign { STRING, PETAL, RIPPLE, SHELL, FISH, LANTERN, WING }

/** One introduction on the world clock, at the associated target's world-local position. */
data class NearCue(val scenery: WorldKind, val sign: NearSign, val atSec: Float)

/** What a touch can land on. Movement and, later, sound read the [TouchEvent] that carries it. */
enum class TouchKind {
    /** The drawing itself, when it is a creature with eyes: it turns its front toward the person. */
    CREATURE,

    /** The drawing itself otherwise: the touch is reported only. */
    SUBJECT,

    /** One school of fish under water: it darts apart and gathers again. */
    SCHOOL,

    /** The old tree: reported only; Claude Code adds falling petals. */
    OLD_TREE,

    /** A painted guqin: reported only; Claude Code adds the strings. */
    GUQIN,

    /** The seabed under water: bubbles rise from the touched place. */
    SEABED,

    /** A standing item of the scenery: the nearest thing to the touched point answers (IW-43). */
    ITEM,

    /** The ground: the nearest item or plant to the touched point answers (IW-43). */
    GROUND,
}

/** The shape of an invisible collider, kept simple so collision stays cheap (no mesh colliders). */
enum class TouchShape { BOX, SPHERE, CAPSULE }

/** A near surface of one stationary subject that has several separate pieces. */
data class TouchFace(val x: Float, val y: Float, val z: Float, val radius: Float)

/**
 * One touchable thing of the finished world, in pure data. [x], [y], [z] is its centre in the world's local metres and
 * [radius] its simple half-size. A [TouchShape.CAPSULE] stands [radius] wide and [height] tall.
 *
 * A [TouchKind.SCHOOL] target is matched to its mounted mover by [anchorX], [anchorZ] (the resting place of its first
 * member), not by a list index, because movers mount out of order. [members] are the copy indices of the school within
 * that mover, so the collider follows its fish and a reaction moves exactly them. [frontX] is +1 or -1 for a
 * [TouchKind.CREATURE]: the world-x direction its head points (from the eyes), so it can turn the short way to the person.
 */
data class TouchTarget(
    val kind: TouchKind,
    val x: Float,
    val y: Float,
    val z: Float,
    val radius: Float,
    val height: Float,
    val shape: TouchShape,
    val members: IntArray = IntArray(0),
    val anchorX: Float = 0f,
    val anchorZ: Float = 0f,
    val frontX: Float = 0f,
    /** Horizontal front angle in radians (`atan2(z, x)`). Defaults to matching [frontX] (+x or -x) for legacy callers. */
    val frontAngle: Float = if (frontX < 0f) kotlin.math.PI.toFloat() else 0f,
    val nearCue: NearCue? = null,
    /** The individual colliders that report one stationary scenery subject. */
    val faces: List<TouchFace> = emptyList(),
) {
    // data class with an array field: identity is enough for our use (one instance per target), so keep the defaults off.
    override fun equals(other: Any?) = this === other
    override fun hashCode() = System.identityHashCode(this)
}

/** A touch, reported once. [x], [y], [z] is where it landed, in the world's local metres. */
data class TouchEvent(
    val target: TouchTarget,
    val x: Float,
    val y: Float,
    val z: Float,
    /** Seconds on the world clock when the touch was reported, so a reaction can run as a pure function of time. */
    val atSec: Float,
)
