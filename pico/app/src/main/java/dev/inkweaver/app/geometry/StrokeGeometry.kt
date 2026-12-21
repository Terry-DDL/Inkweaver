package dev.inkweaver.app.geometry

import java.util.Collections

/** A sample on the flat paper, in metres. Paper z is implicit (D = 2), x spans -0.5..0.5, y is up. */
data class PaperPoint(val x: Double, val y: Double)

/** A lifted ink sample in metres. z is the distance from the fixed reference eye along the viewing axis. */
data class InkPoint(val x: Double, val y: Double, val z: Double)

/**
 * One immutable result that feeds both the lifted stroke and its linked ridge.
 * [ink] and [ridge] have one entry per input sample, in input order.
 */
data class StrokeFrame(val ink: List<InkPoint>, val ridge: List<PaperPoint>)

/**
 * Pure stroke geometry from the kickoff contract. No Android, UI, rendering or screen coordinates.
 *
 * Paper z = [PAPER_Z], fixed reference eye (0, [EYE_Y], 0), second projection centre (0, [EYE_Y] - [GAP], 0).
 * For a paper point (x, y) pulled forward by axial depth d in [0, [MAX_DEPTH]] with s = (D - d) / D:
 * ink = (x * s, EYE_Y + (y - EYE_Y) * s, D - d) and ridge = (x, y + GAP * d / (D - d)).
 * The ink y is evaluated as y * s + EYE_Y * (1 - s), which is algebraically identical but exact at d = 0.
 */
object StrokeGeometry {
    const val PAPER_Z = 2.0
    const val EYE_Y = 0.3
    const val GAP = 0.6
    const val MAX_DEPTH = 0.4

    /**
     * @throws IllegalArgumentException for fewer than two samples, mismatched counts,
     * nonfinite values, or any depth outside [0, 0.4] (both endpoints are accepted).
     */
    fun shape(source: List<PaperPoint>, depths: List<Double>): StrokeFrame {
        // Snapshot first so later edits to the caller's lists cannot change validation or output.
        val points = source.toList()
        val pulls = depths.toList()
        require(points.size >= 2) { "A stroke needs at least two samples, got ${points.size}" }
        require(points.size == pulls.size) {
            "Sample count ${points.size} does not match depth count ${pulls.size}"
        }
        points.forEachIndexed { i, p ->
            require(p.x.isFinite() && p.y.isFinite()) { "Nonfinite paper point at index $i: $p" }
        }
        pulls.forEachIndexed { i, d ->
            require(d.isFinite()) { "Nonfinite depth at index $i: $d" }
            require(d in 0.0..MAX_DEPTH) { "Depth at index $i is outside [0, $MAX_DEPTH]: $d" }
        }

        val ink = ArrayList<InkPoint>(points.size)
        val ridge = ArrayList<PaperPoint>(points.size)
        for (i in points.indices) {
            val p = points[i]
            val d = pulls[i] + 0.0 // normalises -0.0 to 0.0
            val s = (PAPER_Z - d) / PAPER_Z
            ink.add(InkPoint(p.x * s, p.y * s + EYE_Y * (1.0 - s), PAPER_Z - d))
            ridge.add(PaperPoint(p.x, p.y + GAP * d / (PAPER_Z - d)))
        }
        return StrokeFrame(Collections.unmodifiableList(ink), Collections.unmodifiableList(ridge))
    }
}
