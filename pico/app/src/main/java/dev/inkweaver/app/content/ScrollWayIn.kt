package dev.inkweaver.app.content

import android.util.Log
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.EulerAngles
import dev.inkweaver.app.paint.PaintedBatchRenderer
import kotlin.math.sign
import dev.inkweaver.app.paint.InkPiece
import dev.inkweaver.app.paint.InkShape
import dev.inkweaver.app.paint.PaperPlaceTones
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * The course of the cocoon (IW-240): the two upright rods of the hand scroll glide apart from the sheet, meet behind the
 * person and go round five times, ever faster, one winding rising, the other sinking. Angles are in radians about the
 * eye, `side` 0 goes right and up, 1 left and down; `a` is how far a rod has come round. Pure Kotlin.
 */
internal object CocoonMotion {
    /** The wound paper stands this far from the eye; the sheet starts nearer, at its own place. */
    const val RADIUS = 1.75f
    private val DISTANCE = -ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.z
    val START_SCALE = DISTANCE / RADIUS
    /** Half of the sheet's own angle. */
    val HALF_SHEET = atan2(ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f, DISTANCE)
    /** Half of the sheet's height as an angle: the band begins as high as the sheet. */
    val SHEET_BAND = atan2(ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.5f, DISTANCE)
    /** Half the height of a rod of the hand scroll, knobs and all: it stands on the desk's ledge. */
    val ROD_HALF_HIGH = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.506f + 0.017f
    const val ROD_RADIUS = 0.016f
    /** A rod stands this far before the sheet. */
    const val ROD_FORWARD = 0.006f

    /** The two rods part and meet behind. */
    const val GLIDE_SECONDS = 1.2f
    val TURN_SECONDS = floatArrayOf(1.8f, 1.3f, 0.9f, 0.6f, 0.4f)
    const val TURNS = 5
    const val WIND_SECONDS = 6.2f
    private val PIF = PI.toFloat()
    private val TAU = 2f * PIF
    val END_ANGLE = PIF + TURNS * TAU

    /** Half the angle of the wound band, and how far it climbs in one turn: each turn lies over a third of the last. */
    val BAND_HALF = ScrollPainting.HEIGHT_M * 0.5f / RADIUS
    val CLIMB = BAND_HALF * 4f / 3f

    private val times = FloatArray(TURNS + 2).also {
        it[1] = GLIDE_SECONDS
        for (i in 0 until TURNS) it[i + 2] = it[i + 1] + TURN_SECONDS[i]
    }
    private val angles = FloatArray(TURNS + 2) { if (it == 0) HALF_SHEET else PIF + (it - 1) * TAU }
    /** One smooth curve through the knots that never goes back. */
    private val slopes = FloatArray(TURNS + 2).also {
        fun secant(i: Int) = (angles[i + 1] - angles[i]) / (times[i + 1] - times[i])
        for (i in 1..TURNS) it[i] = 2f / (1f / secant(i - 1) + 1f / secant(i))
        it[TURNS + 1] = secant(TURNS) * 0.5f
    }

    /** The sheet draws back to [RADIUS] while the rods set off. */
    fun scale(s: Float): Float = START_SCALE + (1f - START_SCALE) * smoothstep(0f, GLIDE_SECONDS, s)

    /** How far round each rod has come [s] seconds after the seal. */
    fun angle(s: Float): Float {
        if (s <= 0f) return HALF_SHEET
        if (s >= times[TURNS + 1]) return END_ANGLE
        var i = 0
        while (s > times[i + 1]) i++
        val h = times[i + 1] - times[i]
        val u = (s - times[i]) / h
        val u2 = u * u
        val u3 = u2 * u
        return (2f * u3 - 3f * u2 + 1f) * angles[i] + (u3 - 2f * u2 + u) * h * slopes[i] +
            (-2f * u3 + 3f * u2) * angles[i + 1] + (u3 - u2) * h * slopes[i + 1]
    }

    /** The height of the band's middle at [a]: level until the two have met behind, then it climbs or sinks evenly. */
    fun middle(side: Int, a: Float): Float {
        val climbed = CLIMB * (a - PIF).coerceAtLeast(0f) / TAU
        return if (side == 0) climbed else -climbed
    }

    /** Half the height of the band at [a]. */
    fun half(side: Int, a: Float): Float = SHEET_BAND + (BAND_HALF - SHEET_BAND) * smoothstep(HALF_SHEET, PIF, a)

    /**
     * How strong the paper is at the middle and at the edges, [turns] times round: each turn paler than the last, and
     * without a step, where the two halves of the circle meet straight ahead.
     */
    fun core(turns: Float): Float = 1f - 0.03f * (turns - 0.5f).coerceIn(0f, TURNS - 0f)
    fun edge(turns: Float): Float = 0.75f * (1f - 0.1f * (turns - 0.5f).coerceIn(0f, TURNS - 0f))

    /**
     * How far the paper [turns] times round has drawn back into depth when the whole has drawn back [out]: the newest
     * first, piece after piece, so that no hard edge stands in the picture.
     */
    fun drawnBack(turns: Float, out: Float): Float {
        val from = 0.54f * (1f - (turns / (TURNS + 0.5f)).coerceIn(0f, 1f))
        return smoothstep(from, from + 0.46f, out)
    }
}

/** One wooden rod of the hand scroll, upright about its own middle: the same wood on the desk and on its way round. */
internal fun scrollRod(): InkShape = InkShape().apply {
    val wood = PaperPlaceTones.linear(0x4A2C1E)
    val light = PaperPlaceTones.linear(0x8A5A38)
    val knob = PaperPlaceTones.linear(0x1F1410)
    val high = CocoonMotion.ROD_HALF_HIGH - 0.022f
    val n = 12
    fun drum(r: Float, y0: Float, y1: Float, lit: FloatArray, dark: FloatArray) {
        for (k in 0 until n) {
            val a = k * 2f * PI.toFloat() / n; val b = (k + 1) * 2f * PI.toFloat() / n
            val rgb = if (k < n / 3) lit else dark
            quad(point(cos(a) * r, y0, sin(a) * r, rgb, 1f), point(cos(b) * r, y0, sin(b) * r, rgb, 1f), point(cos(b) * r, y1, sin(b) * r, rgb, 1f), point(cos(a) * r, y1, sin(a) * r, rgb, 1f))
        }
        for (y in floatArrayOf(y0, y1)) {
            val centre = point(0f, y, 0f, dark, 1f)
            val rim = (0..n).map { point(cos(it * 2f * PI.toFloat() / n) * r, y, sin(it * 2f * PI.toFloat() / n) * r, dark, 1f) }
            for (k in 0 until n) tri(centre, rim[k], rim[k + 1])
        }
    }
    drum(CocoonMotion.ROD_RADIUS, -high, high, light, wood)
    drum(CocoonMotion.ROD_RADIUS * 1.5f, high, high + 0.022f, wood, knob)
    drum(CocoonMotion.ROD_RADIUS * 1.5f, -high - 0.022f, -high, wood, knob)
}

/**
 * The cocoon itself. Everything is built about the eye, so that growing it moves it away without changing how it looks.
 * The band is in [GROUPS] stretches that end behind the person: the sheet's parting, then one for each turn. A stretch
 * is shown piece by piece behind its rod, and in one once it is whole.
 */
internal class ScrollWayIn(private val sampler: MaterialTextureSampler) {
    private val eyeY = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.y
    val order: DrawOrderGroup = DrawOrderGroup.create()
    val holder = Entity().apply { setName("InkScroll") }
    private val pieces = ArrayList<InkPiece>()

    private class Stretch(val turns: Float, val from: Int, count: Int) {
        val parts = arrayOfNulls<InkPiece>(count)
        var paper: InkPiece? = null
        var edges: InkPiece? = null
    }

    private var stretches: List<Stretch> = emptyList()
    private var rods = emptyList<InkPiece>()
    private var threads = emptyList<InkPiece>()
    private var texture: TextureResource? = null
    private var failed = false

    /** What is still to be uploaded, in the order it will be seen. */
    private val waiting = ArrayDeque<() -> Unit>()

    val painted: Boolean get() = !failed && stretches.isNotEmpty()
    /** The rods are out on their way, so that the desk has none. */
    val rodsOut: Boolean get() = holder.selfEnabled && rods.any { it.shown }

    init {
        holder.enabled = false
        upload {
            rods = List(2) { piece("rod_$it", scrollRod(), ROD_ORDER) }
            threads = List(THREADS) { piece("thread_$it", thread(31L + it), THREAD_ORDER) }
        }
    }

    /** Loads the paper's picture once, then queues the winding bands for upload. */
    fun paint(loadPicture: () -> TextureResource) {
        if (failed || painted) return
        upload { texture = loadPicture() }
        val picture = texture ?: return
        val all = ArrayList<Stretch>()
        for (group in 0 until GROUPS) for (side in 0..1) {
            val from = if (group == 0) 0 else PER_TURN / 2 + (group - 1) * PER_TURN
            val count = if (group == 0) PER_TURN / 2 else PER_TURN
            // Each later turn lies over the one before.
            val at = PAPER_ORDER + 2 * group + side
            val name = "${side}_$group"
            val stretch = Stretch((from + count * 0.5f) / PER_TURN, from, count).also { all += it }
            for (i in 0 until count) waiting.add {
                stretch.parts[i] = piece("part_${name}_$i", band(side, from + i, from + i + 1, paper = true, edges = group > 0), at, picture)
            }
            waiting.add { stretch.paper = piece("paper_$name", band(side, from, from + count, paper = true, edges = false), at, picture) }
            if (group > 0) waiting.add { stretch.edges = piece("edges_$name", band(side, from, from + count, paper = false, edges = true), at, picture) }
        }
        stretches = all
    }

    /** Uploads up to [many] pieces. True when prebuilding is complete or the flat sheet must take over. */
    fun build(many: Int): Boolean {
        upload { repeat(many) { waiting.removeFirstOrNull()?.invoke() } }
        return failed || painted && waiting.isEmpty()
    }

    private inline fun upload(action: () -> Unit) {
        if (failed) return
        try {
            action()
        } catch (failure: Exception) {
            failed = true
            holder.enabled = false
            waiting.clear()
            Log.w("ScrollWayIn", "Could not upload the cocoon", failure)
        }
    }

    /**
     * The winding [s] seconds after the seal, [out] of it drawn back into depth; [s] below zero and nothing of it is
     * there. [rodS] is where the rods stand, [melt] how far the turns have melted into one. [waiting] is how strongly
     * the fine threads go on while the world is not up yet.
     */
    fun show(s: Float, out: Float, fade: Float, waiting: Float = 0f, rodS: Float = s, melt: Float = 0f) {
        val visible = s >= 0f && painted
        if (holder.selfEnabled != visible) holder.enabled = visible
        if (!visible) return
        build(PER_FRAME_SEEN)
        if (!painted) return
        val k = CocoonMotion.scale(s)
        val a = CocoonMotion.angle(s)
        val centre = Vector3(0f, eyeY, 0f)
        for (stretch in stretches) {
            val back = CocoonMotion.drawnBack(stretch.turns, out)
            val alpha = (1f - back) * fade
            val r = k * (1f + 4f * back * back)
            val size = Vector3(r, r, r)
            val done = a >= (stretch.from + stretch.parts.size) * STEP - 0.01f
            stretch.paper?.show(if (done) alpha else 0f, centre, size)
            stretch.edges?.show(if (done) alpha * (1f - 0.7f * melt) else 0f, centre, size)
            // The band's head is where its rod is.
            for ((i, part) in stretch.parts.withIndex()) {
                val n = stretch.from + i
                val there = !done && ((n + 0.5f) * STEP <= a || (n + 1) * STEP <= CocoonMotion.HALF_SHEET + STEP)
                part?.show(if (there) alpha else 0f, centre, size)
            }
        }
        for ((side, rod) in rods.withIndex()) showRod(rod, side, rodS, out)
        val random = Random(5L)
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

    /** From its place on the sheet, without a jump, to the head of its band. Wood neither fades in nor out. */
    private fun showRod(rod: InkPiece, side: Int, s: Float, out: Float) {
        val a = CocoonMotion.angle(s)
        val gone = CocoonMotion.drawnBack(CocoonMotion.END_ANGLE / TAU, out) >= 1f
        rod.show(if (gone) 0f else 1f)
        if (gone) return
        val parted = smoothstep(0f, CocoonMotion.GLIDE_SECONDS, s)
        // Side by side where they meet, not one in the other.
        val az = (if (side == 0) a else -a) + (if (side == 0) -0.012f else 0.012f) * parted
        val el = CocoonMotion.middle(side, a).coerceIn(-1.45f, 1.45f)
        val distance = -ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.z - CocoonMotion.ROD_FORWARD
        val onSheet = kotlin.math.hypot(distance, ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f)
        val r = onSheet + (CocoonMotion.RADIUS * 0.975f - onSheet) * parted
        // The first place is exactly the desk's.
        val bearing = if (s <= 0f) az.sign * atan2(ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f, distance) else az
        val grown = r / onSheet
        val long = grown * CocoonMotion.half(side, a) / CocoonMotion.SHEET_BAND
        PaintedBatchRenderer.setTransform(
            rod.entity,
            pos = Vector3(sin(bearing) * cos(el) * r, eyeY + sin(el) * r, -cos(bearing) * cos(el) * r),
            eulerDeg = EulerAngles(el * DEG, -bearing * DEG, 0f),
            scale = Vector3(grown, long, grown),
        )
    }

    fun release() {
        holder.enabled = false
        pieces.forEach { it.release() }; pieces.clear()
        stretches = emptyList()
        waiting.clear()
        texture?.close()
        texture = null
    }

    private fun piece(name: String, shape: InkShape, at: Int, picture: TextureResource? = null) =
        InkPiece("scroll_$name", shape, order, at, holder, picture, sampler).also { pieces += it }

    /**
     * The wound band from the rod's angle `first * STEP` to `end * STEP`. Its inner edge, towards the turn before, casts
     * a soft shadow on that turn and catches a thin line of light ([edges]); across the rest lies the painting, thinner
     * with each turn.
     */
    private fun band(side: Int, first: Int, end: Int, paper: Boolean, edges: Boolean): InkShape = InkShape().apply {
        val turned = if (side == 0) 1f else -1f
        val inward = if (side == 0) 1f else -1f
        for (n in first until end) {
            val group = if (n < PER_TURN / 2) 0 else 1 + (n - PER_TURN / 2) / PER_TURN
            val level = if (group <= 1) 0 else 1
            // No piece reaches across the back of the person, where the painting's two ends meet.
            val middleAz = (turned * (n + 0.5f) * STEP + PI.toFloat()).mod(TAU) - PI.toFloat()
            val whole = turned * (n + 0.5f) * STEP - middleAz
            fun cross(rows: List<FloatArray>) {
                val columns = (0..COLUMNS).map { c ->
                    // The two halves lie a hair over one another straight ahead, so that no seam stands there.
                    val a = if (n == 0 && c == 0) -0.003f else (n + c.toFloat() / COLUMNS) * STEP
                    val az = turned * a
                    val x = (0.5f + (az - whole) / TAU).coerceIn(0f, 1f)
                    val half = CocoonMotion.half(side, a)
                    // A later turn lies a hair inside the earlier one.
                    val r = CocoonMotion.RADIUS - 0.004f * a / TAU - 0.002f * side
                    // What an edge casts and catches grows as the band leaves the sheet's own half.
                    val lit = smoothstep(PI.toFloat() * 0.5f, PI.toFloat() * 1.5f, a)
                    rows.map { row ->
                        val (h, tint, strength, kind) = row
                        val el = (CocoonMotion.middle(side, a) + inward * half * h).coerceIn(-1.45f, PI.toFloat() * 0.5f)
                        val up = if (side == 0) (h + 1f) * 0.5f else (1f - h) * 0.5f
                        uvs += Vector2(x, ScrollPainting.v(level, up.coerceIn(0f, 1f)))
                        val alpha = when (kind.toInt()) {
                            PLAIN -> strength * CocoonMotion.core(a / TAU)
                            FRAYED -> CocoonMotion.edge(a / TAU)
                            else -> strength * lit
                        }
                        point(sin(az) * cos(el) * r, sin(el) * r, -cos(az) * cos(el) * r, floatArrayOf(tint, tint * 0.97f, tint * 0.92f), alpha)
                    }
                }
                for (c in 0 until COLUMNS) for (row in 0 until rows.size - 1) {
                    quad(columns[c][row], columns[c + 1][row], columns[c + 1][row + 1], columns[c][row + 1])
                }
            }
            if (paper) cross(PAPER_ROWS)
            if (edges) { cross(SHADOW_ROWS); cross(LIGHT_ROWS) }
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
            val r = CocoonMotion.RADIUS - 0.04f
            for (h in floatArrayOf(-half, half)) point(sin(az) * cos(el + h) * r, sin(el + h) * r, -cos(az) * cos(el + h) * r, silk, 0.7f * sin(u * PI.toFloat()))
        }
        for (i in 0 until n) quad(i * 2, i * 2 + 2, i * 2 + 3, i * 2 + 1)
    }

    private companion object {
        const val PER_TURN = 12
        const val PER_FRAME_SEEN = 4
        const val GROUPS = CocoonMotion.TURNS + 1
        const val COLUMNS = 3
        val STEP = 2f * PI.toFloat() / PER_TURN
        const val THREADS = 5
        const val PAPER_ORDER = 104
        const val THREAD_ORDER = 116
        const val ROD_ORDER = 119
        const val DEG = (180.0 / PI).toFloat()
        val TAU = 2f * PI.toFloat()

        const val PLAIN = 0
        const val FRAYED = 1
        const val CAST = 2
        /** Across the band from the inner edge (-1) to the outer: height, tint, strength, kind. */
        fun row(h: Float, tint: Float, strength: Float, kind: Int) = floatArrayOf(h, tint, strength, kind.toFloat())
        val PAPER_ROWS = listOf(-1f, -0.66f, -0.33f, 0f, 0.33f, 0.66f).map { row(it, 1f, 1f, PLAIN) } + listOf(row(1f, 1f, 1f, FRAYED))
        /** On the turn below: dark at the edge, gone a third of the band's half further. */
        val SHADOW_ROWS = listOf(row(-1.32f, 0.12f, 0f, CAST), row(-1.14f, 0.12f, 0.16f, CAST), row(-1f, 0.1f, 0.5f, CAST))
        val LIGHT_ROWS = listOf(row(-1f, 1.3f, 1f, CAST), row(-0.955f, 1.3f, 0.9f, CAST), row(-0.91f, 1.1f, 0f, CAST))
    }
}

/**
 * The person's lines, the heart of the wait (IW-227): they lift off the paper, hang still before the person as wet
 * ink, and go to where the being appears.
 */
internal class HeartLines(private val sampler: MaterialTextureSampler, private val order: DrawOrderGroup) {
    val holder = Entity().apply { setName("InkHeart") }
    private val lines = ArrayList<InkPiece>(3)
    private var texture: TextureResource? = null
    private var centre = Vector3.ZERO

    /** The picture shows the lines alone on a sheet, centred on [middle] in the sheet's metres. */
    fun take(middle: Vector2, loadPicture: () -> TextureResource): Boolean {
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
        return try {
            val picture = loadPicture().also { texture = it }
            repeat(3) { lines += InkPiece("heart_line_$it", quad, order, 122 - it, holder, picture, sampler) }
            true
        } catch (failure: Exception) {
            release()
            Log.w("HeartLines", "Could not upload the floating ink", failure)
            false
        }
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
        for (line in lines) {
            line.entity.destroy(true)
            line.release()
        }
        lines.clear()
        texture?.close()
        texture = null
    }
}
