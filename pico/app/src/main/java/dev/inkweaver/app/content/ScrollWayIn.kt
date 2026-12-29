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
import dev.inkweaver.app.paint.InkPiece
import dev.inkweaver.app.paint.InkShape
import dev.inkweaver.app.paint.PaperPlaceTones
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * The course of the thin paper (IW-316): raw paper goes round the person as long as the world is on its way. Three
 * turns, each a ring that never stops, and behind them the sum of all turns before. Angles are in radians about the
 * eye. Pure Kotlin.
 */
internal object CocoonMotion {
    /** The paper stands this far from the eye; the sheet, the desk and its seals are nearer and stay in front. */
    const val RADIUS = 1.75f
    /** Half the height of a rod of the hand scroll, knobs and all: it stands on the desk's ledge. */
    val ROD_HALF_HIGH = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.506f + 0.017f
    const val ROD_RADIUS = 0.016f
    /** A rod stands this far before the sheet. */
    const val ROD_FORWARD = 0.006f

    /** As long as the first sound of the winding; a softer one follows once. */
    const val WIND_SECONDS = 6.2f
    /** One turn of each ring. None fits into another or into whole seconds, so the picture never repeats. */
    val TURN_SECONDS = floatArrayOf(1.43f, 1.57f, 1.73f)
    private val TAU = 2f * PI.toFloat()

    /** How far ring [turn] has gone round [s] seconds after the seal: evenly, without an end. */
    fun turned(turn: Int, s: Float): Float = TAU * (s / TURN_SECONDS[turn] + turn / 3f)

    /** Every turn adds a little white to the sum behind, which never closes. */
    const val VEIL_MOST = 0.4f
    fun veil(s: Float): Float = VEIL_MOST * (1f - exp(-s.coerceAtLeast(0f) / 6f))

    /** The ink hills in the paper: clearer with every turn and never finished, for nobody knows the world yet. */
    const val HILLS_MOST = 0.5f
    fun hills(s: Float): Float = HILLS_MOST *
        (0.6f * (1f - exp(-s.coerceAtLeast(0f) / 10f)) + 0.4f * (s / EnterWorldTimeline.LONGEST_WAIT_SECONDS).coerceIn(0f, 1f))

    /**
     * What is left of the hills in the paper once the true world stands [world] clear behind it. They go no faster
     * than the true outlines come: they start to go so late that what they lose is never more than the outlines gain.
     */
    fun hillsLeft(s: Float, world: Float): Float {
        val from = EnterWorldTimeline.INK_WAIT_MOST - HILLS_MOST
        return hills(s) * (1f - ((world - from) / HILLS_MOST).coerceIn(0f, 1f))
    }

    const val RING_ALPHA = 0.42f
    /** The rings come one after another. */
    fun ring(turn: Int, s: Float): Float = RING_ALPHA * smoothstep(turn * 0.5f, turn * 0.5f + 1f, s)

    /** A ring's strength along itself, 0 its leading edge: full behind the edge, then lost in the sum. */
    fun along(u: Float): Float = smoothstep(0f, 0.04f, u) * (1f - smoothstep(0.45f, 0.95f, u))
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
 * The thin paper itself, built about the eye. A fixed number of meshes however long the wait: the sum of the old turns,
 * the faint hills in it, and three rings that go on turning.
 */
internal class ScrollWayIn(private val sampler: MaterialTextureSampler) {
    private val eyeY = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.y
    val order: DrawOrderGroup = DrawOrderGroup.create()
    val holder = Entity().apply { setName("InkScroll") }
    private val pieces = ArrayList<InkPiece>()

    private var veil: InkPiece? = null
    private var hills: InkPiece? = null
    private var rings = emptyList<InkPiece>()
    private var texture: TextureResource? = null
    private var failed = false

    /** What is still to be uploaded. */
    private val waiting = ArrayDeque<() -> Unit>()

    val painted: Boolean get() = !failed && texture != null

    init { holder.enabled = false }

    /** Loads the paper's picture once, then queues the meshes for upload. */
    fun paint(loadPicture: () -> TextureResource) {
        if (failed || painted) return
        upload { texture = loadPicture() }
        val picture = texture ?: return
        waiting.add { veil = piece("veil", veilShape(), PAPER_ORDER, picture) }
        waiting.add { hills = piece("hills", hillShape(), PAPER_ORDER + 1, picture) }
        waiting.add { rings = List(RINGS) { piece("ring_$it", ringShape(it), PAPER_ORDER + 2 + it, picture) } }
    }

    /** Uploads up to [many] pieces. True when prebuilding is complete or there will be no paper. */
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
            Log.w("ScrollWayIn", "Could not upload the thin paper", failure)
        }
    }

    /**
     * [s] seconds of winding, the whole as strong as [cover]; [world] is how far the true world stands behind the
     * paper, which thins before it.
     */
    fun show(s: Float, cover: Float, world: Float) {
        val visible = cover > 0.004f && painted
        if (holder.selfEnabled != visible) holder.enabled = visible
        if (!visible) return
        build(1)
        val centre = Vector3(0f, eyeY, 0f)
        // The bare paper gives way to the world: white over faint ink would hide it.
        veil?.show(CocoonMotion.veil(s) * (1f - world) * cover, centre)
        // The true outlines take the place of the guessed hills.
        hills?.show(CocoonMotion.hillsLeft(s, world) * cover, centre)
        for ((i, ring) in rings.withIndex()) {
            ring.show(CocoonMotion.ring(i, s) * (1f - 0.3f * world) * cover)
            if (ring.shown) PaintedBatchRenderer.setTransform(
                ring.entity,
                pos = centre,
                eulerDeg = EulerAngles(0f, (CocoonMotion.turned(i, s).mod(TAU)) * DEG, 0f),
            )
        }
    }

    fun release() {
        holder.enabled = false
        pieces.forEach { it.release() }; pieces.clear()
        veil = null; hills = null; rings = emptyList()
        waiting.clear()
        texture?.close()
        texture = null
    }

    private fun piece(name: String, shape: InkShape, at: Int, picture: TextureResource) =
        InkPiece("scroll_$name", shape, order, at, holder, picture, sampler).also { pieces += it }

    /** One point of the paper: [h] is how far up the picture of [level] it takes. */
    private fun InkShape.paper(az: Float, el: Float, level: Int, h: Float, tint: Float, alpha: Float, r: Float): Int {
        uvs += Vector2((0.5f + az / TAU).coerceIn(0f, 1f), ScrollPainting.v(level, h))
        return point(sin(az) * cos(el) * r, sin(el) * r, -cos(az) * cos(el) * r, floatArrayOf(tint * 0.94f, tint * 0.92f, tint * 0.87f), alpha)
    }

    /** All round from below the desk to straight overhead, in rows of one kind of paper. */
    private fun InkShape.sheet(level: Int, rows: List<FloatArray>, r: Float, from: Float = -PI.toFloat(), wave: Float = 0f, shift: Float = 0f, strength: (Float) -> Float = { 1f }) {
        val columns = (0..COLUMNS).map { c ->
            val u = c.toFloat() / COLUMNS
            val az = from + TAU * u
            rows.map { (el, h, tint, alpha) -> paper(az, el + wave * sin(az + shift), level, h, tint, alpha * strength(u), r) }
        }
        for (c in 0 until COLUMNS) for (row in 0 until rows.size - 1) {
            quad(columns[c][row], columns[c + 1][row], columns[c + 1][row + 1], columns[c][row + 1])
        }
    }

    /** The sum of the old turns: bare paper. */
    private fun veilShape(): InkShape = InkShape().apply {
        sheet(1, (0..8).map { val k = it / 8f; floatArrayOf(-1.05f + (PI.toFloat() * 0.5f + 1.05f) * k, k, 1f, 1f) }, CocoonMotion.RADIUS)
    }

    /** The painted band, soft at both edges. */
    private fun hillShape(): InkShape = InkShape().apply {
        val half = atan2(ScrollPainting.HEIGHT_M * 0.5f, CocoonMotion.RADIUS)
        val rows = listOf(0f to 0f, 0.15f to 1f, 0.7f to 1f, 1f to 0f)
        sheet(0, rows.map { (k, alpha) -> floatArrayOf(half * (2f * k - 1f), k, 1f, alpha) }, CocoonMotion.RADIUS - 0.01f)
    }

    /** One turn of paper: a tilted ring with the faintest shade beside its lower edge, strongest behind its head. */
    private fun ringShape(i: Int): InkShape = InkShape().apply {
        val middle = RING_MIDDLES[i]
        val half = 0.2f
        // A wash of paper with a soft line along its lower edge: the line is what one sees travel round.
        val rows = listOf(
            floatArrayOf(middle - half - 0.05f, 0f, 0.5f, 0f), floatArrayOf(middle - half - 0.016f, 0.02f, 0.3f, 1f),
            floatArrayOf(middle - half + 0.016f, 0.05f, 1.1f, 0.85f), floatArrayOf(middle + half * 0.5f, 0.7f, 1.04f, 0.4f),
            floatArrayOf(middle + half, 1f, 1f, 0f),
        )
        // The head is where the ring begins; it leads as the ring turns.
        sheet(1, rows, CocoonMotion.RADIUS - 0.03f - 0.02f * i, from = 0f, wave = 0.17f, shift = i * 2.1f) { CocoonMotion.along(it) }
    }

    private companion object {
        const val RINGS = 3
        const val COLUMNS = 48
        val RING_MIDDLES = floatArrayOf(-0.22f, 0.16f, 0.56f)
        const val PAPER_ORDER = 104
        const val DEG = (180.0 / PI).toFloat()
        val TAU = 2f * PI.toFloat()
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
