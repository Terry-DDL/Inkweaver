package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.touch.TouchKind
import dev.inkweaver.app.touch.TouchTarget
import kotlin.math.sqrt

/** A warm pass over the outline shell of a visitor-side prop or mover. */
internal object NearOutline {
    val visitor = floatArrayOf(0f, 1.65f, WorldLayout.VIEWER_Z)
    private val gold = Painter.rgb(0xc99b57)

    fun buffer(layer: PaintLayer, sways: Boolean = false) =
        BatchBuffer(PaintTexture.SOLID, layer, transparent = true, sways = sways)

    fun add(
        out: BatchBuffer, painter: Painter, positions: FloatArray, normals: FloatArray,
        indices: IntArray, viewer: FloatArray, line: Float,
    ) {
        val shell = Contours.of(positions, normals, indices, viewer, if (line > 0f) line else 0.85f, light = painter.light)
        val faces = if (line > 0f) shell.indices else shellFaces(shell.indices)
        if (faces.isNotEmpty()) out.addPlain(shell.positions, null, faces, painter.line(shell.positions, gold, viewer))
    }

    /** Ignore doubled, zero-thickness faces, which would otherwise color a sheet's whole face. */
    fun shellFaces(welded: IntArray): IntArray {
        val faces = HashSet<Triple<Int, Int, Int>>()
        val doubled = HashSet<Triple<Int, Int, Int>>()
        fun key(i: Int): Triple<Int, Int, Int> {
            val a = welded[i]; val b = welded[i + 1]; val c = welded[i + 2]
            val lo = minOf(a, b, c); val hi = maxOf(a, b, c)
            return Triple(lo, a + b + c - lo - hi, hi)
        }
        for (i in welded.indices step 3) {
            val key = key(i)
            if (!faces.add(key)) doubled += key
        }
        if (doubled.isEmpty()) return welded
        val kept = IntArray(welded.size)
        var n = 0
        for (i in welded.indices step 3) if (key(i) !in doubled) {
            kept[n++] = welded[i]; kept[n++] = welded[i + 1]; kept[n++] = welded[i + 2]
        }
        return kept.copyOf(n)
    }

    /** Bring the color pass just in front of the ink without expanding its silhouette. */
    fun depthOffset(x: Float, y: Float, z: Float, eye: FloatArray): FloatArray {
        val dx = eye[0] - x; val dy = eye[1] - y; val dz = eye[2] - z
        val gain = Contours.WIDTH * 0.6f / sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.01f)
        return floatArrayOf(dx * gain, dy * gain, dz * gain)
    }

    fun matches(target: TouchTarget, item: WorldItem): Boolean =
        item.nearAnswer != null && target.nearCue?.scenery == item.kind && target.x == item.x && target.z == item.z

    fun members(target: TouchTarget, kind: WorldKind, items: List<WorldItem>): List<Int> {
        if (kind != target.nearCue?.scenery) return emptyList()
        if (target.kind != TouchKind.SCHOOL) return items.indices.filter { matches(target, items[it]) }
        val anchor = target.members.firstOrNull()?.let(items::getOrNull) ?: return emptyList()
        return if (anchor.nearAnswer != null && anchor.x == target.anchorX && anchor.z == target.anchorZ) {
            target.members.toList()
        } else emptyList()
    }
}
