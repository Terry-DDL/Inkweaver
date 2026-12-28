package dev.inkweaver.app.content

import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.EulerAngles
import dev.inkweaver.app.paint.PaintedBatchRenderer
import kotlin.math.pow
import dev.inkweaver.app.paint.InkPiece
import dev.inkweaver.app.paint.InkShape
import dev.inkweaver.app.paint.PaperPlaceTones
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * The course of the cocoon (IW-232): two rods carry the painted paper round and round the person, one winding slowly
 * upward, the other downward. Angles are in radians about the eye, `side` 0 goes right and up, 1 left and down. Pure Kotlin.
 */
internal object CocoonMotion {
    /** The wound paper stands this far from the eye; the sheet starts nearer, at its own place. */
    const val RADIUS = 1.75f
    val START_SCALE = -ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.z / RADIUS
    /** Half of the sheet's own angle. */
    val HALF_SHEET = atan2(ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f, -ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.z)
    /** Half of the sheet's height as an angle: the band begins as high as the sheet. */
    val SHEET_BAND = atan2(ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.5f, -ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.z)

    const val WIND_SECONDS = 6f
    const val TURNS = 3
    val END_ANGLE = TURNS * 2f * PI.toFloat()

    /** The sheet draws back to [RADIUS] while the rods set off. */
    fun scale(s: Float): Float = START_SCALE + (1f - START_SCALE) * smoothstep(0f, 1.2f, s)

    /** How far round each rod has come [s] seconds after the seal: one curve, slow, then fast, soft at the end. */
    fun angle(s: Float): Float {
        val u = (s / WIND_SECONDS).coerceIn(0f, 1f).toDouble().pow(1.15).toFloat()
        return HALF_SHEET + (END_ANGLE - HALF_SHEET) * u * u * u * (u * (u * 6f - 15f) + 10f)
    }

    /** The height of the band's middle at [a]: level for the first half turn, so that the two meet behind. */
    fun middle(side: Int, a: Float): Float {
        val turns = (a - PI.toFloat()).coerceAtLeast(0f) / (END_ANGLE - PI.toFloat())
        return if (side == 0) RISE_TO * turns else -SINK_TO * turns
    }

    /** Half the height of the band at [a]. */
    fun half(side: Int, a: Float): Float {
        val wide = if (side == 0) 0.5f else 0.3f
        return SHEET_BAND + (wide - SHEET_BAND) * smoothstep(HALF_SHEET, 2f * PI.toFloat(), a)
    }

    /**
     * How strong the paper is at the middle and at the edges, [turns] times round: each turn paler than the last, and
     * without a step, where the two halves of the circle meet straight ahead.
     */
    fun core(turns: Float): Float = 1f - 0.04f * (turns - 0.5f).coerceIn(0f, TURNS - 1f)
    fun edge(turns: Float): Float = 0.55f * (1f - 0.3f * (turns - 0.5f).coerceIn(0f, TURNS - 1f))

    /**
     * How far the paper [turns] times round has drawn back into depth when the whole has drawn back [out]: the newest
     * first, piece after piece, so that no hard edge stands in the picture.
     */
    fun drawnBack(turns: Float, out: Float): Float {
        val from = 0.54f * (1f - (turns / TURNS).coerceIn(0f, 1f))
        return smoothstep(from, from + 0.46f, out)
    }

    private const val RISE_TO = 1.8f
    private const val SINK_TO = 0.9f
}

/**
 * The cocoon itself. Everything is built about the eye, so that growing it moves it away without changing how it looks.
 */
internal class ScrollWayIn(private val sampler: MaterialTextureSampler) {
    private val eyeY = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.y
    val order: DrawOrderGroup = DrawOrderGroup.create()
    val holder = Entity().apply { setName("InkScroll") }
    private val pieces = ArrayList<InkPiece>()
    private val halfHigh = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.5f / CocoonMotion.START_SCALE

    private var paper: List<InkPiece> = emptyList()
    private val rods = List(2) { piece("rod_$it", rod(), 116) }
    private val threads = List(THREADS) { piece("thread_$it", thread(31L + it), 112) }

    val painted: Boolean get() = paper.isNotEmpty()

    /** The paper, once its picture is on the GPU. */
    fun paint(picture: TextureResource) {
        if (painted) return
        // Pieces at one distance are drawn in any order, and show as patches: each ribbon of each turn has its own place.
        paper = List(2 * SEGMENTS) { piece("paper_$it", band(it % 2, it / 2), PAPER_ORDER + 2 * (it / 2 / PER_TURN) + it % 2, picture) }
    }

    /**
     * The winding [s] seconds after the seal, [out] of it drawn back into depth; [s] below zero and nothing of it is
     * there. [waiting] is how strongly the fine threads go on while the world is not up yet, [seed] sets them anew.
     */
    fun show(s: Float, out: Float, fade: Float, waiting: Float = 0f, seed: Int = 0) {
        if (s < 0f || !painted) { pieces.forEach { it.show(0f) }; return }
        val k = CocoonMotion.scale(s)
        val a = CocoonMotion.angle(s)
        for ((i, part) in paper.withIndex()) {
            val n = i / 2
            val back = CocoonMotion.drawnBack((n + 0.5f) / PER_TURN, out)
            // The piece at the rod comes in as the rod passes over it.
            val there = ((a - n * STEP) / STEP).coerceIn(0f, 1f)
            val ahead = if ((n + 1) * STEP <= CocoonMotion.HALF_SHEET + STEP) 1f else there
            val r = k * (1f + 4f * back * back)
            part.show(ahead * (1f - back) * fade, Vector3(0f, eyeY, 0f), Vector3(r, r, r))
        }
        val rodThere = smoothstep(0.05f, 0.4f, s) * (1f - smoothstep(4.6f, CocoonMotion.WIND_SECONDS, s)) * fade
        for ((side, rod) in rods.withIndex()) {
            // Side by side where they meet, not one in the other.
            val az = a * (if (side == 0) 1f else -1f) + if (side == 0) -0.012f else 0.012f
            val el = CocoonMotion.middle(side, a)
            val r = CocoonMotion.RADIUS * k * 0.985f
            rod.show(rodThere)
            if (rod.shown) PaintedBatchRenderer.setTransform(
                rod.entity,
                pos = Vector3(sin(az) * cos(el) * r, eyeY + sin(el) * r, -cos(az) * cos(el) * r),
                eulerDeg = EulerAngles(el * DEG, -az * DEG, 0f),
                scale = Vector3(k, k * CocoonMotion.half(side, a) / CocoonMotion.SHEET_BAND, k),
            )
        }
        val random = Random(seed * 977L + 5L)
        for ((i, piece) in threads.withIndex()) {
            val start = random.nextFloat() * 6.28f
            val speed = (0.25f + 0.35f * random.nextFloat()) * if (i % 2 == 0) 1f else -1f
            val el = (random.nextFloat() - 0.4f) * 1.1f + 0.2f * sin(s * (0.21f + 0.07f * i) + start)
            piece.show(waiting * fade * (0.6f + 0.4f * sin(s * 0.8f + start)))
            if (piece.shown) PaintedBatchRenderer.setTransform(
                piece.entity,
                pos = Vector3(0f, eyeY, 0f),
                eulerDeg = EulerAngles(el * DEG * 0.35f, (start + speed * s) * DEG, el * DEG * 0.2f),
                scale = Vector3(k, k, k),
            )
        }
    }

    fun release() {
        pieces.forEach { it.release() }; pieces.clear()
        paper = emptyList()
    }

    private fun piece(name: String, shape: InkShape, at: Int, picture: TextureResource? = null) =
        InkPiece("scroll_$name", shape, order, at, holder, picture, sampler).also { pieces += it }

    /**
     * One piece of the wound band, from the rod's angle `n * STEP` to the next; pale towards its two edges. The painting
     * belongs to the direction, not to the ribbon: layers that lie over one another show the same, and no patch.
     */
    private fun band(side: Int, n: Int): InkShape = InkShape().apply {
        val columns = 3
        val turn = n / PER_TURN
        val turned = if (side == 0) 1f else -1f
        // Which half of the circle this piece lies in; no piece reaches across from one to the other.
        val middleAz = ((turned * (n + 0.5f) * STEP).mod(TAU))
        val right = middleAz < PI.toFloat()
        val halfStart = turned * (n + 0.5f) * STEP - if (right) middleAz else middleAz - TAU
        val columnsOf = (0..columns).map { c ->
            val a = (n + c.toFloat() / columns) * STEP
            val az = turned * a
            val from = (kotlin.math.abs(az - halfStart) / PI.toFloat()).coerceIn(0f, 1f)
            val x = if (right) from else 1f - from
            val middle = CocoonMotion.middle(side, a)
            val half = CocoonMotion.half(side, a)
            // A later turn lies a hair inside the earlier one.
            val r = CocoonMotion.RADIUS - 0.004f * turn - 0.002f * side
            (0..ROWS).map { row ->
                val h = row * 2f / ROWS - 1f
                val el = (middle + half * h).coerceIn(-1.45f, PI.toFloat() * 0.5f)
                // Above and below the picture there is bare paper and mist.
                val up = (0.5f + el / (2f * CocoonMotion.SHEET_BAND)).coerceIn(0.004f, 0.996f)
                uvs += Vector2(x, (if (right) 0.5f else 0f) + up * 0.5f)
                val core = CocoonMotion.core(a / TAU)
                val alpha = core + (CocoonMotion.edge(a / TAU) - core) * smoothstep(0.6f, 1f, kotlin.math.abs(h))
                point(sin(az) * cos(el) * r, sin(el) * r, -cos(az) * cos(el) * r, WHITE, alpha)
            }
        }
        for (c in 0 until columns) for (row in 0 until ROWS) {
            quad(columnsOf[c][row], columnsOf[c + 1][row], columnsOf[c + 1][row + 1], columnsOf[c][row + 1])
        }
    }

    /** A fine pale thread of silk, a third of the way round, losing itself at both ends. */
    private fun thread(seed: Long): InkShape = InkShape().apply {
        val silk = PaperPlaceTones.linear(0xF6EFDD)
        val random = Random(seed)
        val span = 1.6f + random.nextFloat()
        val n = 24
        for (i in 0..n) {
            val u = i.toFloat() / n
            val az = span * u
            val half = 0.004f + 0.012f * sin(u * PI.toFloat())
            val el = 0.08f * sin(u * 5f + seed)
            val r = CocoonMotion.RADIUS - 0.02f
            for (h in floatArrayOf(-half, half)) point(sin(az) * cos(el + h) * r, sin(el + h) * r, -cos(az) * cos(el + h) * r, silk, 0.7f * sin(u * PI.toFloat()))
        }
        for (i in 0 until n) quad(i * 2, i * 2 + 2, i * 2 + 3, i * 2 + 1)
    }

    private fun rod(): InkShape = InkShape().apply {
        val wood = PaperPlaceTones.linear(0x4A2C1E)
        val light = PaperPlaceTones.linear(0x8A5A38)
        val knob = PaperPlaceTones.linear(0x1F1410)
        val high = halfHigh * 1.14f
        val n = 8
        fun drum(r: Float, y0: Float, y1: Float, lit: FloatArray, dark: FloatArray) {
            for (k in 0 until n) {
                val a = k * 2f * PI.toFloat() / n; val b = (k + 1) * 2f * PI.toFloat() / n
                val rgb = if (k < 3) lit else dark
                quad(point(cos(a) * r, y0, sin(a) * r, rgb, 1f), point(cos(b) * r, y0, sin(b) * r, rgb, 1f), point(cos(b) * r, y1, sin(b) * r, dark, 1f), point(cos(a) * r, y1, sin(a) * r, dark, 1f))
            }
        }
        drum(0.024f, -high, high, light, wood)
        drum(0.036f, high, high + 0.03f, wood, knob)
        drum(0.036f, -high - 0.03f, -high, wood, knob)
    }

    private companion object {
        const val PER_TURN = 16
        const val SEGMENTS = PER_TURN * CocoonMotion.TURNS
        val STEP = 2f * PI.toFloat() / PER_TURN
        const val THREADS = 5
        const val PAPER_ORDER = 104
        const val DEG = (180.0 / PI).toFloat()
        /** Strips across the band: enough for the picture to keep its shape where the band is higher than it. */
        const val ROWS = 12
        val TAU = 2f * PI.toFloat()
        val WHITE = floatArrayOf(1f, 1f, 1f)
    }
}

/**
 * The person's lines, the heart of the wait (IW-227): they lift off the paper, hang still before the person as wet
 * ink, and go to where the being appears.
 */
internal class HeartLines(private val sampler: MaterialTextureSampler, private val order: DrawOrderGroup) {
    val holder = Entity().apply { setName("InkHeart") }
    private var lines: List<InkPiece> = emptyList()
    private var centre = Vector3.ZERO

    /** [picture] shows the lines alone on a sheet; [middle] is where their middle lies on it, from the sheet's middle. */
    fun take(picture: TextureResource, middle: Vector2) {
        release()
        centre = Vector3(middle.x, middle.y, 0f)
        val hw = ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f
        val hh = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.5f
        val quad = InkShape().apply {
            for ((x, y) in listOf(-hw to -hh, hw to -hh, hw to hh, -hw to hh)) {
                point(x - middle.x, y - middle.y, 0f, floatArrayOf(1f, 1f, 1f), 1f)
                uvs += Vector2((x + hw) / (2f * hw), (y + hh) / (2f * hh))
            }
            quad(0, 1, 2, 3)
        }
        // Three skins one behind another give the ink its body.
        lines = List(3) { InkPiece("heart_line_$it", quad, order, 122 - it, holder, picture, sampler) }
    }

    /** [s] seconds after the seal, [going] 0..1 towards [being]. The lines hang still before the person. */
    fun show(alpha: Float, s: Float, going: Float, being: Vector3) {
        if (alpha <= 0f) { lines.forEach { it.show(0f) }; return }
        val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
        val up = smoothstep(0.1f, 2f, s)
        val from = Vector3(c.x + centre.x, c.y + centre.y, c.z + 0.004f)
        val floating = Vector3(centre.x * 0.7f, c.y - 0.02f, -1.45f)
        val go = smoothstep(0f, 1f, going)
        fun mix(a: Float, b: Float, k: Float) = a + (b - a) * k
        val at = Vector3(
            mix(mix(from.x, floating.x, up), being.x, go),
            mix(mix(from.y, floating.y, up), being.y, go),
            mix(mix(from.z, floating.z, up), being.z, go),
        )
        val size = mix(1f, 1.12f, up)
        // Thin while it waits; it fills with ink as it sets off to become the being.
        val full = smoothstep(0f, 0.35f, going)
        for ((i, line) in lines.withIndex()) {
            val behind = Vector3(at.x, at.y - 0.0015f * i * up, at.z - 0.012f * i * up)
            line.show(alpha * if (i == 0) 0.8f + 0.2f * full else (0.25f + 0.65f * full) * up, behind, Vector3(size, size, 1f))
        }
    }

    fun release() {
        lines.forEach { it.release() }
        lines = emptyList()
    }
}
