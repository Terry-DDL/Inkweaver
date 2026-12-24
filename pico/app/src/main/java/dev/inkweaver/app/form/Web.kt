package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The surface between neighbouring ribs of a [Fan] with `web` above 0: ribs as thin tubes and a thin closed skin from
 * the root towards the tips, sagging a little between two ribs. It only knows roots and tips, never what they stand for.
 */
internal object Web {
    private const val HALF_THICK = 0.008f
    private const val SAG = 0.16f

    /** Tips in the order in which they are joined. [closed] joins the last one to the first. */
    class Order(val tips: List<P3>, val closed: Boolean, val bulge: P3)

    /**
     * The ribs surround the root when, seen along the flattest axis of their directions, they go all the way round
     * without a wide gap. Then they are sorted by that angle. Otherwise the order of the design stays.
     */
    fun order(root: P3, tips: List<P3>): Order {
        val dirs = tips.map { unitOrZero(it.x - root.x, it.y - root.y, it.z - root.z) }
        var mx = 0f; var my = 0f; var mz = 0f
        for (d in dirs) { mx += d.x / dirs.size; my += d.y / dirs.size; mz += d.z / dirs.size }
        // The surface swells away from where the ribs point, like a dome. A flat ring stays flat.
        val bulge = P3(-mx, -my, -mz)
        if (tips.size < 3) return Order(tips, false, bulge)
        val c = Array(3) { FloatArray(3) }
        for (d in dirs) {
            val v = floatArrayOf(d.x - mx, d.y - my, d.z - mz)
            for (i in 0..2) for (j in 0..2) c[i][j] += v[i] * v[j]
        }
        val (values, axes) = eigen(c)
        val low = values.indices.minBy { values[it] }
        val n = P3(axes[0][low], axes[1][low], axes[2][low])
        val a = unitOrZero(n, if (abs(n.y) < 0.9f) P3(0f, 1f, 0f) else P3(1f, 0f, 0f))
        val b = cross(n, a)
        var saa = 0f; var sbb = 0f; var sab = 0f
        val angle = FloatArray(dirs.size) { i ->
            val u = dot(dirs[i], a); val v = dot(dirs[i], b)
            saa += u * u; sbb += v * v; sab += u * v
            atan2(v, u)
        }
        val half = sqrt((saa - sbb) * (saa - sbb) / 4 + sab * sab)
        val flatness = ((saa + sbb) / 2 - half) / max((saa + sbb) / 2 + half, 1e-6f)
        val sorted = dirs.indices.sortedBy { angle[it] }
        var gap = angle[sorted.first()] + 2 * PI.toFloat() - angle[sorted.last()]
        for (i in 1 until sorted.size) gap = max(gap, angle[sorted[i]] - angle[sorted[i - 1]])
        val widest = min(0.75f * PI.toFloat(), 4 * PI.toFloat() / tips.size)
        val closed = flatness > 0.2f && gap <= widest + 0.01f
        return Order(if (closed) sorted.map { tips[it] } else tips, closed, bulge)
    }

    /** A point of the rib to [tip], 0 at the root and 1 at the tip. */
    fun rib(root: P3, tip: P3, order: Order, u: Float): P3 {
        val dx = tip.x - root.x; val dy = tip.y - root.y; val dz = tip.z - root.z
        val length = sqrt(dx * dx + dy * dy + dz * dz)
        val arch = sin(u * PI).toFloat() * length * 0.1f
        // Closed surfaces swell outwards, open ones curve upwards like the blades.
        val toward = if (order.closed) order.bulge else P3(0f, 0.6f, 0f)
        val along = if (length > 1e-4f) (toward.x * dx + toward.y * dy + toward.z * dz) / (length * length) else 0f
        return P3(
            root.x + dx * u + (toward.x - dx * along) * arch,
            root.y + dy * u + (toward.y - dy * along) * arch,
            root.z + dz * u + (toward.z - dz * along) * arch,
        )
    }

    fun triangles(tips: Int, rows: Int, columns: Int) = tips * rows * columns * 4

    /**
     * Two skins that meet along every free edge, so that the outline runs round them.
     *
     * @param web how far from the root towards the tips the surface reaches, 0 to 1.
     * @param rows steps from the root outwards. @param columns steps from one rib to the next.
     */
    fun surface(out: MeshBuffer, root: P3, order: Order, web: Float, rows: Int, columns: Int) {
        val ribs = order.tips.size
        val panels = if (order.closed) ribs else ribs - 1
        if (panels < 1) return
        val across = panels * columns + if (order.closed) 0 else 1
        val grid = Array(across) { j ->
            val panel = min(j / columns, panels - 1)
            val v = (j - panel * columns).toFloat() / columns
            val from = order.tips[panel]
            val to = order.tips[(panel + 1) % ribs]
            val edge = web * (1 - SAG * 4 * v * (1 - v))
            Array(rows + 1) { k ->
                val u = edge * k / rows
                val p = rib(root, from, order, u)
                val q = rib(root, to, order, u)
                P3(p.x + (q.x - p.x) * v, p.y + (q.y - p.y) * v, p.z + (q.z - p.z) * v)
            }
        }
        fun column(j: Int) = if (order.closed) (j + across) % across else j.coerceIn(0, across - 1)
        for (side in intArrayOf(1, -1)) {
            val first = out.vertexCount
            for (j in 0 until across) for (k in 0..rows) {
                val p = grid[j][k]
                val free = k == 0 || k == rows || (!order.closed && (j == 0 || j == across - 1))
                var n = P3(0f, 0f, 0f)
                if (!free) {
                    val at = k
                    val up = grid[j][min(at + 1, rows)]; val down = grid[j][at - 1]
                    val next = grid[column(j + 1)][at]; val last = grid[column(j - 1)][at]
                    n = unitOrZero(
                        cross(
                            P3(up.x - down.x, up.y - down.y, up.z - down.z),
                            P3(next.x - last.x, next.y - last.y, next.z - last.z),
                        ),
                    )
                }
                val t = HALF_THICK * side
                out.vertex(p.x + n.x * t, p.y + n.y * t, p.z + n.z * t)
            }
            for (j in 0 until panels * columns) for (k in 0 until rows) {
                val a = first + j * (rows + 1) + k
                val b = first + column(j + 1) * (rows + 1) + k
                // No diagonal may join two points of the free edge, where both skins would share it.
                val turn = !order.closed && j == panels * columns - 1 && k == rows - 1
                fun face(p: Int, q: Int, r: Int) = if (side > 0) out.triangle(p, q, r) else out.triangle(p, r, q)
                if (turn) {
                    face(a, a + 1, b + 1); face(a, b + 1, b)
                } else {
                    face(a, a + 1, b); face(b, a + 1, b + 1)
                }
            }
        }
    }

    private fun dot(a: P3, b: P3) = a.x * b.x + a.y * b.y + a.z * b.z

    private fun cross(a: P3, b: P3) = P3(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x)

    private fun unitOrZero(x: Float, y: Float, z: Float): P3 {
        val l = sqrt(x * x + y * y + z * z)
        return if (l < 1e-9f) P3(0f, 0f, 0f) else P3(x / l, y / l, z / l)
    }

    private fun unitOrZero(p: P3) = unitOrZero(p.x, p.y, p.z)

    /** [other] made square to [n]. */
    private fun unitOrZero(n: P3, other: P3): P3 {
        val d = dot(n, other)
        return unitOrZero(other.x - n.x * d, other.y - n.y * d, other.z - n.z * d)
    }

    /** Jacobi rotations for a symmetric 3 by 3 matrix: eigenvalues, and eigenvectors in the columns. */
    private fun eigen(m: Array<FloatArray>): Pair<FloatArray, Array<FloatArray>> {
        val a = Array(3) { m[it].copyOf() }
        val v = Array(3) { i -> FloatArray(3) { if (it == i) 1f else 0f } }
        repeat(8) {
            for ((p, q) in listOf(0 to 1, 0 to 2, 1 to 2)) {
                if (abs(a[p][q]) < 1e-9f) continue
                val turn = 0.5f * atan2(2 * a[p][q], a[q][q] - a[p][p])
                val c = kotlin.math.cos(turn); val s = sin(turn)
                for (k in 0..2) {
                    val x = a[k][p]; val y = a[k][q]
                    a[k][p] = c * x - s * y; a[k][q] = s * x + c * y
                }
                for (k in 0..2) {
                    val x = a[p][k]; val y = a[q][k]
                    a[p][k] = c * x - s * y; a[q][k] = s * x + c * y
                    val e = v[k][p]; val f = v[k][q]
                    v[k][p] = c * e - s * f; v[k][q] = s * e + c * f
                }
            }
        }
        return FloatArray(3) { a[it][it] } to v
    }
}
