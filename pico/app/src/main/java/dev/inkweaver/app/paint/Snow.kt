package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.paint.FoliageBuilder.Companion.make
import kotlin.math.cos
import kotlin.math.sin

/** Snow that lies on the ground and on things. */
internal object Snow {
    /** A low, soft heap. */
    fun hummock() = make(113) { d ->
        val sides = 12
        val top = vertex(0f, 0.15f, 0f, LIT, 0f)
        // The rim takes the colour of the snowfield, so that the heap grows out of it without an edge.
        val rings = listOf(Triple(0.32f, 0.115f, 0.35f), Triple(0.68f, 0.035f, 0.8f), Triple(1f, -0.02f, 1f)).map { (q, y, k) ->
            IntArray(sides) { n ->
                val a = 6.2832f * n / sides
                val r = 0.62f * q * (1 + 0.13f * sin(a * 2 + 0.7f) + d.range(-0.03f, 0.03f))
                // Blue on the side away from the light.
                val dim = (0.5f - 0.5f * (cos(a) * Painter.LIGHT[0] + sin(a) * Painter.LIGHT[2]) * 1.6f).coerceIn(0f, 1f) * (1 - k)
                vertex(cos(a) * r, y, sin(a) * r, FoliageBuilder.blend(FoliageBuilder.blend(LIT, FIELD, k), DIM, dim), 0.1f + dim * 0.3f)
            }
        }
        for (n in 0 until sides) {
            val m = (n + 1) % sides
            triangle(top, rings[0][m], rings[0][n])
            for (k in 0..1) { triangle(rings[k][n], rings[k][m], rings[k + 1][m]); triangle(rings[k][n], rings[k + 1][m], rings[k + 1][n]) }
        }
    }

    private val LIT = Painter.rgb(0xfbfcfd)
    private val FIELD = Painter.rgb(0xcfd9e5)
    private val DIM = Painter.rgb(0xb4c8e0)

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
