package dev.inkweaver.app.content

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.paint.InkPiece
import dev.inkweaver.app.paint.InkShape
import dev.inkweaver.app.paint.PaperPlaceTones
import dev.inkweaver.app.paint.WorldInMaking
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** Where the paper of the way in is [s] seconds after it was struck, and [out] of its way off (0..1). Pure Kotlin. */
internal object ScrollMotion {
    /** The ring of paper stands this far from the eye; the sheet starts nearer, at its own place. */
    const val RADIUS = 1.75f
    val START_SCALE = -ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.z / RADIUS
    /** Half of the sheet's own angle, in radians. */
    val HALF_SHEET = atan2(ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f, -ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.z)

    private const val OFF_AT = 0.12f
    const val ROD_SECONDS = 1.6f
    /** The rods meet behind the person. */
    const val CLOSED_AT = OFF_AT + ROD_SECONDS

    /** How big the scroll is about the eye: it dents, springs, and draws back to [RADIUS]. Never nearer than at first. */
    fun scale(s: Float): Float {
        val spring = 0.07f * exp(-s / 0.18f) * abs(sin(s * 16f))
        return START_SCALE + (1f - START_SCALE) * smoothstep(0.02f, 0.22f, s) + spring
    }

    /** How far round, from straight ahead to each side, the paper has unrolled: fast off, and a spring at the end. */
    fun front(s: Float): Float {
        if (s >= CLOSED_AT) {
            val t = s - CLOSED_AT
            return PI.toFloat() - 0.14f * exp(-t / 0.2f) * abs(sin(t * 13f))
        }
        val u = 1f - ((s - OFF_AT) / ROD_SECONDS).coerceIn(0f, 1f)
        return HALF_SHEET + (PI.toFloat() - HALF_SHEET) * (1f - u * u * sqrt(u))
    }

    private fun sqrt(x: Float) = kotlin.math.sqrt(x)

    /** The wave the paper makes behind the rods, as a share of the radius at the angle [a]. */
    fun wave(a: Float, s: Float): Float {
        val behind = front(s) - a
        if (behind <= 0f || a <= HALF_SHEET) return 0f
        return 0.07f * sin(behind * 9f) * exp(-behind * 1.8f) * exp(-(s - CLOSED_AT).coerceAtLeast(0f) / 0.35f) * smoothstep(HALF_SHEET, HALF_SHEET + 0.4f, a)
    }

    /** How far the [layer]th range (0 the farthest) has stood up. It begins to leave the paper while the world is awaited. */
    fun standing(layer: Int, s: Float, out: Float): Float {
        val early = 0.05f * (1f - exp(-(s - CLOSED_AT - 0.4f * layer).coerceAtLeast(0f) / 4f))
        val from = 0.14f * layer
        return early + (1f - early) * smoothstep(from, from + 0.65f, out)
    }

    /** How much of the paper at the angle [a] is left: it tears away from the middle. */
    fun paperLeft(a: Float, out: Float): Float {
        val at = 0.2f + 0.68f * a / PI.toFloat()
        return 1f - ((out - at) / 0.12f).coerceIn(0f, 1f)
    }
}

/**
 * Into the scroll (IW-227): two rods run round to behind the person with the painted paper between them; its ranges
 * stand up from it one behind another and become the ranges of the ink world, and the paper tears away from the middle.
 * Everything is built about the eye, so that growing it moves it away without changing how it looks.
 */
internal class ScrollWayIn(private val sampler: MaterialTextureSampler) {
    private val eyeY = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.y
    private val order = DrawOrderGroup.create()
    val holder = Entity().apply { setName("InkScroll") }
    private val pieces = ArrayList<InkPiece>()
    private val halfHigh = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.5f / ScrollMotion.START_SCALE
    private val step = PI.toFloat() / PER_SIDE

    private var paper: List<InkPiece> = emptyList()
    private var layers: List<InkPiece> = emptyList()
    private val rods = List(2) { piece("rod_$it", rod(), 116) }
    private val seal = piece("seal_ring", sealRing(), 117)

    val painted: Boolean get() = paper.isNotEmpty()

    /** Where the seal struck, for the red ring. */
    var struck: Vector3? = null

    /** The paper and its ranges, once their picture is on the GPU. */
    fun paint(picture: TextureResource) {
        if (painted) return
        paper = List(2 * PER_SIDE) { piece("paper_$it", sheet(it % 2, it / 2), 110, picture) }
        layers = List(ScrollPainting.LAYERS * 2) { piece("layer_$it", range(it % 2, it / 2), 111 + it / 2, picture) }
    }

    /**
     * The way in [s] seconds after the strike and [out] of its way off; [s] below zero and nothing of it is there.
     * [gone] is how far the world's own range has taken the place of each painted one.
     */
    fun show(s: Float, out: Float, fade: Float, gone: (Int) -> Float) {
        if (s < 0f || !painted) { pieces.forEach { it.show(0f) }; return }
        val k = ScrollMotion.scale(s)
        val front = ScrollMotion.front(s)
        val closed = s >= ScrollMotion.CLOSED_AT
        for ((i, part) in paper.withIndex()) {
            val from = (i / 2) * step
            val mid = from + step * 0.5f
            val there = from < ScrollMotion.HALF_SHEET || closed || mid < front
            val left = ScrollMotion.paperLeft(mid, out)
            // A torn piece falls outwards and down.
            val torn = 1f - left
            val r = k * (1f + ScrollMotion.wave(mid, s) + 0.45f * torn)
            part.show(if (there) left * fade else 0f, Vector3(0f, eyeY - 0.35f * torn * torn, 0f), Vector3(r, k, r))
        }
        for ((i, layer) in layers.withIndex()) {
            val n = i / 2
            val up = ScrollMotion.standing(n, s, out)
            val far = 1f + (DEPTH[n] - 1f) * up
            val high = 1f + (DEPTH[n] * TALLER - 1f) * up
            // The vertices are heights from the eye; standing, the foot of the range comes down to the ground.
            val foot = (ScrollPainting.FOOT[n] * 2f - 1f) * halfHigh
            val footY = (eyeY + foot) * (1f - up)
            val there = out > 0f || s > ScrollMotion.CLOSED_AT + 0.4f * n
            layer.show(if (there) (1f - gone(n)) * fade else 0f, Vector3(0f, footY - foot * high, 0f), Vector3(k * far, high, k * far))
        }
        val rodThere = smoothstep(0.04f, 0.14f, s) * (1f - smoothstep(0.8f, 0.95f, out)) * fade
        for ((i, rod) in rods.withIndex()) {
            // Side by side where they meet, not one in the other.
            val a = minOf(front, PI.toFloat() - 0.025f) * if (i == 0) 1f else -1f
            val r = ScrollMotion.RADIUS * k * 0.985f
            rod.show(rodThere, Vector3(sin(a) * r, eyeY, -cos(a) * r), Vector3(k))
        }
        val run = (s / 0.9f).coerceIn(0f, 1f)
        val grow = 0.08f + 1.25f * (1f - (1f - run) * (1f - run))
        val from = struck ?: Vector3(0f, eyeY, -ScrollMotion.RADIUS * k + 0.02f)
        seal.show((1f - smoothstep(0.35f, 0.9f, s)) * fade, from, Vector3(grow, grow, 1f))
    }

    fun release() {
        pieces.forEach { it.release() }; pieces.clear()
        paper = emptyList(); layers = emptyList()
    }

    private fun piece(name: String, shape: InkShape, at: Int, picture: TextureResource? = null) =
        InkPiece("scroll_$name", shape, order, at, holder, picture, sampler).also { pieces += it }

    /** A point of the ring at the angle [a] to the [side] (0 right, 1 left), [h] up the band, with its place in the picture. */
    private fun InkShape.at(side: Int, a: Float, h: Float, alpha: Float, radius: Float = ScrollMotion.RADIUS): Int {
        val signed = if (side == 0) a else -a
        val along = (a / PI.toFloat()).coerceIn(0f, 1f)
        val x = if (side == 0) along else 1f - along
        uvs += Vector2(x, (if (side == 0) 0.5f else 0f) + h * 0.5f)
        return point(sin(signed) * radius, (h * 2f - 1f) * halfHigh, -cos(signed) * radius, WHITE, alpha)
    }

    /** One strip of paper; its long edges are ragged and fit those of its neighbours. */
    private fun sheet(side: Int, n: Int): InkShape = InkShape().apply {
        val rows = 7
        fun edge(k: Int, row: Int): Float =
            if (k == 0 || k == PER_SIDE) k * step else k * step + (Random(k * 131L + row * 17L + side).nextFloat() - 0.5f) * step * 0.7f
        val columns = (0..2).map { c ->
            (0..rows).map { row ->
                val a = edge(n, row) + (edge(n + 1, row) - edge(n, row)) * c / 2f
                at(side, a, row.toFloat() / rows, 1f)
            }
        }
        for (c in 0 until 2) for (row in 0 until rows) quad(columns[c][row], columns[c + 1][row], columns[c + 1][row + 1], columns[c][row + 1])
    }

    /** The painted range [layer] of one side, cut along its crest and losing itself towards its foot. */
    private fun range(side: Int, layer: Int): InkShape = InkShape().apply {
        val n = 160
        val foot = ScrollPainting.FOOT[layer]
        for (k in 0..n) {
            val a = PI.toFloat() * k / n
            val x = if (side == 0) k.toFloat() / n else 1f - k.toFloat() / n
            val crest = ScrollPainting.crest(side, layer, x)
            val r = ScrollMotion.RADIUS - 0.004f * (layer + 1)
            at(side, a, foot, 0f, r)
            at(side, a, foot + (crest - foot) * 0.55f, 0.85f, r)
            at(side, a, crest + 0.006f, 1f, r)
        }
        for (k in 0 until n) {
            val i = k * 3
            quad(i, i + 3, i + 4, i + 1)
            quad(i + 1, i + 4, i + 5, i + 2)
        }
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
        drum(0.032f, -high, high, light, wood)
        drum(0.046f, high, high + 0.04f, wood, knob)
        drum(0.046f, -high - 0.04f, -high, wood, knob)
    }

    /** The red-black ring that runs out from the strike, a quarter metre in radius. */
    private fun sealRing(): InkShape = InkShape().apply {
        val red = PaperPlaceTones.linear(0xA32A1E)
        val ink = PaperPlaceTones.linear(0x1E1612)
        val n = 48
        for (k in 0..n) {
            val a = k * 2f * PI.toFloat() / n
            val ragged = 1f + 0.05f * sin(a * 9f) + 0.03f * sin(a * 23f)
            val x = cos(a) * 0.25f * ragged; val y = sin(a) * 0.25f * ragged
            point(x * 0.78f, y * 0.78f, 0f, red, 0f)
            point(x * 0.92f, y * 0.92f, 0f, red, 0.95f)
            point(x, y, 0f, ink, 0.9f)
            point(x * 1.06f, y * 1.06f, 0f, ink, 0f)
        }
        for (k in 0 until n) {
            val i = k * 4
            for (r in 0..2) quad(i + r, i + r + 1, i + r + 5, i + r + 4)
        }
    }

    private companion object {
        const val PER_SIDE = 24
        /** How many times farther than the paper each range stands, far to near, and how much taller than that. */
        val DEPTH = floatArrayOf(30f, 21f, 13f)
        const val TALLER = 1.1f
        val WHITE = floatArrayOf(1f, 1f, 1f)
    }
}

/**
 * The person's lines, the heart of the wait (IW-227): they lift off the paper, float before the person as thick wet
 * ink, tremble at each blow, draw ink in from all round, and go to where the being appears.
 */
internal class HeartLines(private val sampler: MaterialTextureSampler) {
    private val order = DrawOrderGroup.create()
    val holder = Entity().apply { setName("InkHeart") }
    private var lines: List<InkPiece> = emptyList()
    private var drawn: List<InkPiece> = emptyList()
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
        drawn = List(STREAMS) { InkPiece("heart_stream_$it", stream(227L + it), order, 119, holder) }
    }

    /** [s] seconds after the strike, [shudder] of the latest blow, [going] 0..1 towards [being]. */
    fun show(alpha: Float, s: Float, shudder: Float, going: Float, being: Vector3) {
        if (alpha <= 0f) { lines.forEach { it.show(0f) }; drawn.forEach { it.show(0f) }; return }
        val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
        val up = smoothstep(0.05f, 1.3f, s)
        val struck = 0.02f * exp(-s / 0.25f) * sin(s * 40f)
        val from = Vector3(c.x + centre.x, c.y + centre.y, c.z + 0.004f)
        val floating = Vector3(centre.x * 0.7f, c.y - 0.02f + 0.012f * sin(s * 1.3f), -1.45f)
        val go = smoothstep(0f, 1f, going)
        fun mix(a: Float, b: Float, k: Float) = a + (b - a) * k
        val at = Vector3(
            mix(mix(from.x, floating.x, up), being.x, go) + shudder * 0.018f + struck,
            mix(mix(from.y, floating.y, up), being.y, go) + shudder * 0.012f,
            mix(mix(from.z, floating.z, up), being.z, go),
        )
        val size = mix(1f, 1.12f, up) * (1f + 0.06f * abs(shudder)) * (1f + 0.012f * sin(s * 2.3f))
        for ((i, line) in lines.withIndex()) {
            val behind = Vector3(at.x, at.y - 0.0015f * i * up, at.z - 0.012f * i * up)
            line.show(alpha * if (i == 0) 1f else 0.75f * up, behind, Vector3(size, size, 1f))
        }
        // Ink comes from all round and goes into the lines.
        for ((i, piece) in drawn.withIndex()) {
            val phase = (s / STREAM_SECONDS + i.toFloat() / STREAMS).rem(1f)
            val reach = 1.3f - 1.2f * phase * phase
            piece.show(alpha * up * (1f - go) * sin(phase * PI.toFloat()) * 0.85f, Vector3(at.x, at.y, at.z - 0.02f), Vector3(reach, reach, 1f))
        }
    }

    fun release() {
        (lines + drawn).forEach { it.release() }
        lines = emptyList(); drawn = emptyList()
    }

    /** Drops with tails, pointing to the middle, on a ring of half a metre. */
    private fun stream(seed: Long): InkShape = InkShape().apply {
        val ink = PaperPlaceTones.linear(0x1B1815)
        val random = Random(seed)
        repeat(9) {
            val a = (it + random.nextFloat()) * 2f * PI.toFloat() / 9f
            val r = 0.34f + 0.22f * random.nextFloat()
            val w = 0.006f + 0.009f * random.nextFloat()
            val long = 0.06f + 0.1f * random.nextFloat()
            val x = cos(a); val y = sin(a)
            val head = point(x * r - y * w, y * r + x * w, 0f, ink, 0.95f)
            val other = point(x * r + y * w, y * r - x * w, 0f, ink, 0.95f)
            val nose = point(x * (r - w * 2f), y * (r - w * 2f), 0f, ink, 0.95f)
            val tail = point(x * (r + long) - y * w * 2f, y * (r + long) + x * w * 2f, 0f, ink, 0f)
            tri(head, nose, other)
            tri(head, other, tail)
        }
    }

    private companion object {
        const val STREAMS = 5
        const val STREAM_SECONDS = 2.4f
    }
}
