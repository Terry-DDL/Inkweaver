package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.paint.FoliageBuilder.Companion.make
import kotlin.math.cos
import kotlin.math.sin

/** Snow that lies on the ground and on things. */
internal object Snow {
    /** A low, organic wind-blown snow drift blending softly into the snowfield with no saucer rim (IW-80). */
    fun hummock() = make(113) { d ->
        val sides = 24
        val top = vertex(0.10f, 0.072f, -0.04f, LIT, 0f)
        val spec = listOf(
            Triple(0.28f, 0.060f, 0.25f),
            Triple(0.55f, 0.036f, 0.60f),
            Triple(0.80f, 0.012f, 0.88f),
            Triple(1.00f, -0.020f, 1.00f),
        )
        val rings = spec.map { (q, y, k) ->
            IntArray(sides) { n ->
                val a = 6.2832f * n / sides
                val wobble = 1f + 0.16f * sin(a * 2 + 0.9f) + 0.09f * sin(a * 3 - 0.8f) + d.range(-0.02f, 0.02f)
                val rx = 0.92f * q * wobble
                val rz = 0.42f * q * wobble
                val dim = (0.45f - 0.45f * (cos(a) * Painter.LIGHT[0] + sin(a) * Painter.LIGHT[2])).coerceIn(0f, 1f) * (1 - k)
                vertex(cos(a) * rx, y, sin(a) * rz, FoliageBuilder.blend(FoliageBuilder.blend(LIT, FIELD, k), DIM, dim * 0.55f), 0f)
            }
        }
        for (n in 0 until sides) {
            val m = (n + 1) % sides
            triangle(top, rings[0][m], rings[0][n])
            for (k in 0 until rings.size - 1) {
                triangle(rings[k][n], rings[k][m], rings[k + 1][m])
                triangle(rings[k][n], rings[k + 1][m], rings[k + 1][n])
            }
        }
    }

    private val LIT = Painter.rgb(0xfafcfe)
    private val FIELD = Painter.rgb(0xf0f5fa)
    private val DIM = Painter.rgb(0xdbe6f2)

    private val CARRIERS = setOf(WorldKind.ROCK, WorldKind.OLD_TREE, WorldKind.PLUM, WorldKind.HOUSE, WorldKind.PAVILION, WorldKind.PAGODA,
        WorldKind.HUT, WorldKind.GATE, WorldKind.STONE_LANTERN, WorldKind.WOODPILE, WorldKind.SCHOLAR_ROCK)
    private const val WHITE = 0xf6f9fb

    /** The same item with a white layer on everything that faces the sky. */
    fun cover(kind: WorldKind, item: ItemMesh): ItemMesh {
        if (kind !in CARRIERS) return item
        val deep = if (kind == WorldKind.ROCK) 0.06f else 0.025f
        val caps = item.pieces.mapNotNull { p ->
            val m = p.mesh
            val out = MeshBuffer().apply { color(WHITE) }
            val slot = IntArray(m.vertexCount) { -1 }
            fun lifted(v: Int): Int {
                if (slot[v] < 0) slot[v] = out.vertex(m.positions[v * 3] + m.normals[v * 3] * deep, m.positions[v * 3 + 1] + deep, m.positions[v * 3 + 2] + m.normals[v * 3 + 2] * deep)
                return slot[v]
            }
            for (t in m.indices.indices step 3) {
                val corners = IntArray(3) { m.indices[t + it] }
                if (corners.sumOf { m.normals[it * 3 + 1].toDouble() } > 3 * STEEPEST && corners.all { m.positions[it * 3 + 1] > LOWEST }) {
                    out.triangle(lifted(corners[0]), lifted(corners[1]), lifted(corners[2]))
                }
            }
            out.build(dropDegenerate = true)?.let { Piece(it, Pigment.Flat(WHITE), Brush(dark = -0.2f, scenery = 1f), 0f) }
        }
        return ItemMesh(item.pieces + caps, item.sheets, item.foliage)
    }

    /** Snow slides off anything steeper than this height of the normal. */
    private const val STEEPEST = 0.62
    private const val LOWEST = 0.1f
}
