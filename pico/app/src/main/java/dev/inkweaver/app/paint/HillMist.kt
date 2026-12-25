package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Low bands of mist between the ranges of hills, cutting across the foot of the mountains (IW-64 PM #4). */
internal object HillMist {
    private const val COUNT = 13

    /** A broken ring of wisps at [radius], as one transparent batch. */
    fun band(radius: Float, seed: Long, painter: Painter, palette: MoodPalette): List<PaintedBatch> {
        val d = Dice(seed * 19 + radius.toLong())
        val out = Batches()
        for (n in 0 until COUNT) {
            val a = 2 * PI.toFloat() * (n + d.range(-0.28f, 0.28f)) / COUNT
            val scale = radius * d.range(0.038f, 0.056f)
            val item = WorldItem(WorldKind.CLOUD, cos(a) * radius, scale * 0.42f, sin(a) * radius, 0f, scale)
            Placer(Placed(item, n % WorldKit.variants(item.kind), 0f), painter, palette, out).add(WorldKit.build(item.kind, n % 3, WorldKit.COARSEST))
        }
        return out.build()
    }
}
