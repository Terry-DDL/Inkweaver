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
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * The course of the paper (IW-368). The sheet with the drawing is the middle of the first ribbon; it grows out of both
 * its sides round the person, two ribbons cross it slanting, soft ribbons glide by for as long as the wait lasts, and
 * sheet and ribbon melt into the room from far away toward the middle. Times are seconds after the seal, angles radians
 * about the person, 0 ahead. Pure Kotlin.
 */
internal object CocoonMotion {
    /** How far before the person the sheet hangs; a cylinder of [RADIUS] goes through its two upright edges. */
    val AHEAD = -ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.z
    private val HALF_WIDE = ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f
    val HALF_HIGH = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.5f
    val RADIUS = hypot(HALF_WIDE, AHEAD)
    val EDGE = atan2(HALF_WIDE, AHEAD)
    private const val ALL_ROUND = PI.toFloat()

    /** Half the height of a rod of the hand scroll, knobs and all: it stands on the desk's ledge. */
    val ROD_HALF_HIGH = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.506f + 0.017f
    const val ROD_RADIUS = 0.016f
    /** A rod stands this far before the sheet. */
    const val ROD_FORWARD = 0.006f

    /** As long as the first sound of the winding; a softer one follows once. */
    const val WIND_SECONDS = 6.2f

    const val FIRST_FROM = 0.55f
    /** The first turn takes this long to cross the view; it starts gently. */
    const val FIRST_SECONDS = 1.25f
    private const val VIEW_EDGE = 0.9f

    /** How far round the two ends of the first ribbon are. */
    fun firstHead(s: Float): Float {
        val p = ((s - FIRST_FROM) / FIRST_SECONDS).coerceAtLeast(0f)
        return (EDGE + (VIEW_EDGE - EDGE) * p.pow(1.7f)).coerceAtMost(ALL_ROUND)
    }

    /** The second turn: 0 slants from above and goes right, 1 from below and goes left. */
    val SECOND_FROM = floatArrayOf(2.22f, 2.38f)
    const val SECOND_ARC = 2.2f
    private const val SECOND_START = -1.2f
    private const val SECOND_SPEED = 2.7f
    /** Fall of a slanting ribbon for each metre along it. */
    const val SECOND_SLOPE = 0.42f
    private val SECOND_MIDDLE = floatArrayOf(2f, -1.4f)

    /** How far ribbon [i] has come, along its own way from behind (below zero) across the view. */
    fun secondHead(i: Int, s: Float): Float =
        if (s < SECOND_FROM[i]) -SECOND_ARC else (SECOND_START + SECOND_SPEED * (s - SECOND_FROM[i])).coerceAtMost(SECOND_ARC)

    /** The middle of slanting ribbon [i] over the middle of the sheet, at azimuth [az]. */
    fun secondHeight(i: Int, az: Float): Float = SECOND_MIDDLE[i] * HALF_HIGH - SECOND_SLOPE * RADIUS * az

    fun secondLeft(i: Int, s: Float): Float = 1f - smoothstep(0.99f, 2.2f, s - SECOND_FROM[i] - 0.31f)

    /** How much of a piece that begins at [from] and is [long] stands, once the head of its ribbon is at [head]. */
    fun laid(head: Float, from: Float, long: Float): Float {
        val behind = ((head - from) / long).coerceIn(0f, 1f)
        // Faint while the head is still in the piece: beyond the rod no paper should show.
        return behind * behind * behind
    }

    const val MELT_FROM = 3.6f
    private const val MELT_ACROSS = 1f
    private const val MELT_EACH = 1.4f
    const val MELTED = MELT_FROM + MELT_ACROSS + MELT_EACH

    /** What is left of sheet and first ribbon at [az]: the farthest goes first, the middle last. */
    fun meltLeft(az: Float, s: Float): Float {
        val from = MELT_FROM + (1f - (abs(az) / ALL_ROUND).coerceAtMost(1f)) * MELT_ACROSS
        return 1f - smoothstep(from, from + MELT_EACH, s)
    }

    /** The paper has become the room: the drawing floats by itself. */
    fun calm(s: Float): Float = smoothstep(4.4f, MELTED, s)

    /** The soft ribbons from the third turn on: so many meshes, used again and again. */
    const val SOFT = 8
    private val QUICK_BORN = floatArrayOf(3.14f, 3.24f, 3.66f, 3.92f, 4.16f, 4.38f, 4.58f, 4.78f, 4.98f)
    private const val QUIET_EVERY = 0.7f
    const val SOFT_ARC = 1.9f

    fun born(k: Int): Float = if (k < QUICK_BORN.size) QUICK_BORN[k] else QUICK_BORN.last() + QUIET_EVERY * (k - QUICK_BORN.lastIndex)
    fun life(k: Int): Float = if (k < SOFT) 1.35f else 4f
    private fun speed(k: Int): Float = if (k < 2) 4f else if (k < SOFT) 5f else 0.8f

    /** The ribbon that mesh [slot] shows at [s]; below zero none yet. */
    fun ribbonIn(slot: Int, s: Float): Int {
        var k = if (s < QUICK_BORN.last()) QUICK_BORN.count { it <= s } - 1
        else QUICK_BORN.lastIndex + ((s - QUICK_BORN.last()) / QUIET_EVERY).toInt()
        while (k >= 0 && k % SOFT != slot) k--
        return k
    }

    /** How strong ribbon [k] is at [s]: it comes and goes softly, each paler than the one before, then all alike. */
    fun softAlpha(k: Int, s: Float): Float {
        if (k < 0) return 0f
        val p = (s - born(k)) / life(k)
        if (p <= 0f || p >= 1f) return 0f
        val most = if (k < 2) 0.9f else if (k < SOFT) 0.78f - 0.06f * (k - 2) else 0.4f
        return most * smoothstep(0f, 0.25f, p) * (1f - smoothstep(0.55f, 1f, p))
    }

    /** Where the middle of ribbon [k] is; they come from changing sides. */
    fun softAz(k: Int, s: Float): Float = (if (k % 2 == 0) 1f else -1f) * (-SOFT_ARC + speed(k) * (s - born(k)))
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
 * The paper itself, built about the person. A fixed number of meshes however long the wait: the columns of the sheet, the
 * pieces of the ribbon that grows out of it, the two slanting ribbons, the soft ones and the four rods.
 */
internal class ScrollWayIn(private val sampler: MaterialTextureSampler) {
    private val centreY = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.y
    val order: DrawOrderGroup = DrawOrderGroup.create()
    val holder = Entity().apply { setName("InkScroll") }
    private val pieces = ArrayList<InkPiece>()

    /** A piece of paper: where it lies on its ribbon, and the mesh. */
    private class Part(val ribbon: Int, val from: Float, val piece: InkPiece)

    private val middle = ArrayList<Part>()
    private val first = ArrayList<Part>()
    private val second = ArrayList<Part>()
    private val soft = ArrayList<InkPiece>()
    private val rods = ArrayList<InkPiece>()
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
        for (c in 0 until COLUMNS) waiting.add {
            val from = -CocoonMotion.EDGE + c * MIDDLE_LONG
            middle += Part(0, from, piece("sheet_$c", sheetShape(from), MIDDLE_ORDER, picture))
        }
        for (side in 0..1) for (i in 0 until FIRST_PIECES) waiting.add {
            val from = CocoonMotion.EDGE + i * FIRST_LONG
            first += Part(side, from, piece("first_${side}_$i", firstShape(if (side == 0) 1f else -1f, from), FIRST_ORDER, picture))
        }
        for (ribbon in 0..1) for (i in 0 until SECOND_PIECES) waiting.add {
            val from = -CocoonMotion.SECOND_ARC + i * SECOND_LONG
            second += Part(ribbon, from, piece("second_${ribbon}_$i", secondShape(ribbon, from), SECOND_ORDER + ribbon, picture))
        }
        repeat(CocoonMotion.SOFT) { slot -> waiting.add { soft += piece("soft_$slot", softShape(slot), SOFT_ORDER, picture) } }
        repeat(4) { i -> waiting.add { rods += piece("rod_$i", scrollRod(), if (i < 2) MIDDLE_ORDER + 1 else SECOND_ORDER + 2, null) } }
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
            Log.w("ScrollWayIn", "Could not upload the paper", failure)
        }
    }

    /** [s] seconds after the seal, the whole as strong as [cover]; before a clear [world] the paper goes. */
    fun show(s: Float, cover: Float, world: Float) {
        val strength = cover * (1f - smoothstep(0f, 0.8f, world))
        val visible = strength > 0.004f && painted
        if (holder.selfEnabled != visible) holder.enabled = visible
        if (!visible) return
        build(1)
        val centre = Vector3(0f, centreY, 0f)
        for (part in middle) {
            part.piece.show(CocoonMotion.meltLeft(part.from + MIDDLE_LONG * 0.5f, s) * strength, centre)
        }
        val head = CocoonMotion.firstHead(s)
        for (part in first) {
            val laid = CocoonMotion.laid(head, part.from, FIRST_LONG)
            part.piece.show(laid * CocoonMotion.meltLeft(part.from + FIRST_LONG * 0.5f, s) * strength, centre)
        }
        for (part in second) {
            val laid = CocoonMotion.laid(CocoonMotion.secondHead(part.ribbon, s), part.from, SECOND_LONG)
            part.piece.show(laid * CocoonMotion.secondLeft(part.ribbon, s) * strength, centre)
        }
        for ((slot, piece) in soft.withIndex()) {
            val k = CocoonMotion.ribbonIn(slot, s)
            piece.show(CocoonMotion.softAlpha(k, s) * strength)
            if (piece.shown) PaintedBatchRenderer.setTransform(
                piece.entity,
                pos = centre,
                eulerDeg = EulerAngles(0f, -CocoonMotion.softAz(k, s) * DEG, 0f),
            )
        }
        for ((i, rod) in rods.withIndex()) showRod(rod, i, s, strength)
    }

    /** Two rods lead the two ends of the first ribbon; two more lead the slanting ones, leaning as they do. */
    private fun showRod(rod: InkPiece, i: Int, s: Float, strength: Float) {
        val level = i < 2
        val side = i % 2
        val way = if (side == 0) 1f else -1f
        val head = if (level) CocoonMotion.firstHead(s) else CocoonMotion.secondHead(side, s)
        val az = head * way
        val there = if (level) smoothstep(0.35f, CocoonMotion.FIRST_FROM, s) * (1f - smoothstep(1.8f, 2.4f, head))
        else smoothstep(0f, 0.1f, s - CocoonMotion.SECOND_FROM[side]) * (1f - smoothstep(1.5f, CocoonMotion.SECOND_ARC, head))
        rod.show(there * strength)
        if (!rod.shown) return
        val r = CocoonMotion.RADIUS - CocoonMotion.ROD_FORWARD
        // At the start the two stand at the sheet's own edges.
        PaintedBatchRenderer.setTransform(
            rod.entity,
            pos = Vector3(sin(az) * r, centreY + if (level) 0f else CocoonMotion.secondHeight(side, az), -cos(az) * r),
            eulerDeg = EulerAngles(0f, -az * DEG, if (level) 0f else -atan2(CocoonMotion.SECOND_SLOPE, 1f) * DEG),
        )
    }

    fun release() {
        holder.enabled = false
        pieces.forEach { it.release() }; pieces.clear()
        middle.clear(); first.clear(); second.clear(); soft.clear(); rods.clear()
        waiting.clear()
        texture?.close()
        texture = null
    }

    private fun piece(name: String, shape: InkShape, at: Int, picture: TextureResource?) =
        InkPiece("scroll_$name", shape, order, at, holder, picture, picture?.let { sampler }).also { pieces += it }

    /** The paper's picture goes there and back, sheet after sheet, so that it has no seam anywhere. */
    private fun mirrored(along: Float): Float {
        val t = (along / WIDE + 0.5f).mod(2f)
        return if (t <= 1f) t else 2f - t
    }

    /** One place across a ribbon: [y] over the middle of the sheet, [along] the paper in metres from its middle. */
    private fun InkShape.paper(x: Float, y: Float, z: Float, along: Float, v: Float, tint: Float, alpha: Float): Int {
        uvs += Vector2(mirrored(along), v)
        return point(x, y, z, floatArrayOf(tint, tint, tint), alpha)
    }

    /**
     * Paper from column to column: its body, one thin dark line along the upper and one along the lower edge, and a soft
     * shade under the lower one. [at] gives the place of column `c` at a height over the ribbon's middle.
     */
    private fun InkShape.band(columns: Int, along: (Int) -> Float, high: (Int) -> Float, tint: (Int) -> Float, at: (Int, Float) -> Vector3) {
        val half = CocoonMotion.HALF_HIGH
        // Height in halves, place in the picture, darkness, strength.
        val rows = listOf(
            floatArrayOf(-half - SHADE, 0f, 0.25f, 0f), floatArrayOf(-half, 0f, 0.25f, 0.13f),
            floatArrayOf(-half, 0f, 0.1f, 0.5f), floatArrayOf(-half + LINE, 0f, 0.1f, 0.5f),
            floatArrayOf(-half + LINE, 0f, 1f, 1f), floatArrayOf(half - LINE, 1f, 1f, 1f),
            floatArrayOf(half - LINE, 1f, 0.1f, 0.5f), floatArrayOf(half, 1f, 0.1f, 0.5f),
        )
        val made = (0..columns).map { c ->
            rows.map { (h, v, dark, alpha) ->
                val p = at(c, high(c) + h)
                paper(p.x, p.y, p.z, along(c), 1f - v, dark * tint(c), alpha)
            }
        }
        for (c in 0 until columns) for (row in listOf(0, 2, 4, 6)) {
            quad(made[c][row], made[c + 1][row], made[c + 1][row + 1], made[c][row + 1])
        }
    }

    /** The light falls off a little away from the sheet, without a step at its edges. */
    private fun light(az: Float): Float = 1f - 0.07f * smoothstep(CocoonMotion.EDGE, 1.2f, abs(az))

    /** A column of the sheet itself, on the same curve as all that grows out of it. */
    private fun sheetShape(from: Float): InkShape = InkShape().apply {
        val az = { c: Int -> from + MIDDLE_LONG * c / FIRST_COLUMNS }
        band(FIRST_COLUMNS, { az(it) * CocoonMotion.RADIUS }, { 0f }, { 1f }) { c, y ->
            Vector3(sin(az(c)) * CocoonMotion.RADIUS, y, -cos(az(c)) * CocoonMotion.RADIUS)
        }
    }

    /** A piece of the first ribbon, going [way] from the sheet's edge round the person. */
    private fun firstShape(way: Float, from: Float): InkShape = InkShape().apply {
        val az = { c: Int -> from + FIRST_LONG * c / FIRST_COLUMNS }
        val along = { c: Int -> way * CocoonMotion.RADIUS * az(c) }
        band(FIRST_COLUMNS, along, { 0f }, { light(az(it)) }) { c, y ->
            Vector3(way * sin(az(c)) * CocoonMotion.RADIUS, y, -cos(az(c)) * CocoonMotion.RADIUS)
        }
    }

    /** A piece of a slanting ribbon, a little before the first one and behind the sheet. */
    private fun secondShape(ribbon: Int, from: Float): InkShape = InkShape().apply {
        val way = if (ribbon == 0) 1f else -1f
        val az = { c: Int -> way * (from + SECOND_LONG * c / SECOND_COLUMNS) }
        val r = CocoonMotion.RADIUS - 0.02f - 0.01f * ribbon
        band(SECOND_COLUMNS, { az(it) * r }, { CocoonMotion.secondHeight(ribbon, az(it)) }, { light(az(it)) }) { c, y ->
            Vector3(sin(az(c)) * r, y, -cos(az(c)) * r)
        }
    }

    /** A soft ribbon about its own middle, slanting; the later slots are wider and softer. */
    private fun softShape(slot: Int): InkShape = InkShape().apply {
        val random = Random(368L + slot)
        val up = if (slot % 2 == 0) 1f else -1f
        val rise = (if ((slot / 2) % 2 == 0) 1f else -1f) * (0.3f + 0.32f * random.nextFloat())
        val middle = up * (1f + 1.2f * random.nextFloat()) * CocoonMotion.HALF_HIGH
        val half = (0.8f + 0.55f * random.nextFloat()) * CocoonMotion.HALF_HIGH
        val soft = 0.15f + 0.75f * slot / CocoonMotion.SOFT
        val r = CocoonMotion.RADIUS + 0.02f + 0.01f * slot
        val rows = listOf(-1f to 0f, -1f + soft to 1f, 1f - soft to 1f, 1f to 0f)
        val columns = (0..SOFT_COLUMNS).map { c ->
            val u = 2f * c / SOFT_COLUMNS - 1f
            val az = u * CocoonMotion.SOFT_ARC
            val ends = 1f - smoothstep(0.55f, 1f, abs(u))
            rows.map { (h, alpha) ->
                paper(sin(az) * r, middle + rise * r * sin(az) + h * half, -cos(az) * r, az * r, (1f - h) * 0.5f, 1f, alpha * ends)
            }
        }
        for (c in 0 until SOFT_COLUMNS) for (row in 0 until rows.size - 1) {
            quad(columns[c][row], columns[c + 1][row], columns[c + 1][row + 1], columns[c][row + 1])
        }
    }

    private companion object {
        val WIDE = ContractToWorldTransform.PAPER_PANEL_WIDTH_M
        const val COLUMNS = 4
        val MIDDLE_LONG = 2f * CocoonMotion.EDGE / COLUMNS
        const val FIRST_PIECES = 24
        val FIRST_LONG = (PI.toFloat() - CocoonMotion.EDGE) / FIRST_PIECES
        const val FIRST_COLUMNS = 3
        const val SECOND_PIECES = 28
        const val SECOND_LONG = 2f * CocoonMotion.SECOND_ARC / SECOND_PIECES
        const val SECOND_COLUMNS = 3
        const val SOFT_COLUMNS = 32
        const val LINE = 0.0032f
        const val SHADE = 0.03f
        // Whatever crosses goes behind the sheet and all that grows out of it: else a step would show at its edges.
        const val SOFT_ORDER = 100
        const val SECOND_ORDER = 101
        const val FIRST_ORDER = 106
        const val MIDDLE_ORDER = 111
        const val DEG = (180.0 / PI).toFloat()
    }
}

/**
 * The drawing itself (IW-368): the same ink as on the sheet, before the person all the time, and the seal's mark, which
 * stays on the sheet and goes with it.
 */
internal class HeartLines(private val sampler: MaterialTextureSampler, private val order: DrawOrderGroup) {
    val holder = Entity().apply { setName("InkHeart") }
    private val lines = ArrayList<InkPiece>(2)
    private var stamp: InkPiece? = null
    private val textures = ArrayList<TextureResource>(2)
    private var centre = Vector3.ZERO

    /** A quad as large as the sheet, its own middle at [middle] in the sheet's metres. */
    private fun sheet(middle: Vector2): InkShape = InkShape().apply {
        val hw = ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f
        val hh = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.5f
        for ((x, y) in listOf(-hw to -hh, hw to -hh, hw to hh, -hw to hh)) {
            point(x - middle.x, y - middle.y, 0f, floatArrayOf(1f, 1f, 1f), 1f)
            uvs += Vector2((x + hw) / (2f * hw), (y + hh) / (2f * hh))
        }
        quad(0, 1, 2, 3)
    }

    /** The picture shows the lines alone on a sheet, centred on [middle] in the sheet's metres. */
    fun take(middle: Vector2, loadPicture: () -> TextureResource): Boolean {
        dropLines()
        centre = Vector3(middle.x, middle.y, 0f)
        return guarded {
            val picture = loadPicture().also { textures += it }
            repeat(2) { lines += InkPiece("heart_line_$it", sheet(middle), order, 121 - it, holder, picture, sampler) }
        }
    }

    /** The picture shows the seals alone on a sheet. */
    fun takeStamp(loadPicture: () -> TextureResource) {
        dropStamp()
        guarded {
            val picture = loadPicture().also { stampTexture = it }
            stamp = InkPiece("heart_stamp", sheet(Vector2(0f, 0f)), order, 119, holder, picture, sampler)
        }
    }

    private var stampTexture: TextureResource? = null

    private inline fun guarded(action: () -> Unit): Boolean = try {
        action()
        true
    } catch (failure: Exception) {
        release()
        Log.w("HeartLines", "Could not upload the floating ink", failure)
        false
    }

    /** [s] seconds after the seal. Once the paper has gone the lines float a little larger and breathe very slightly. */
    fun show(alpha: Float, s: Float) {
        val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
        val calm = CocoonMotion.calm(s)
        stamp?.show(alpha * (1f - calm), Vector3(c.x, c.y, c.z + 0.004f))
        val size = 1f + (0.05f + 0.006f * sin(s * 1.3f)) * calm
        val rise = (0.023f + 0.008f * sin(s * 1.1f)) * calm
        // A second skin gives the ink its body once no paper is behind it.
        for ((i, line) in lines.withIndex()) {
            val at = Vector3(c.x + centre.x, c.y + centre.y + rise, c.z + 0.004f - 0.001f * i)
            line.show(alpha * if (i == 0) 1f else calm, at, Vector3(size, size, 1f))
        }
    }

    private fun dropLines() {
        for (line in lines) {
            line.entity.destroy(true)
            line.release()
        }
        lines.clear()
        textures.forEach { it.close() }
        textures.clear()
    }

    private fun dropStamp() {
        stamp?.let { it.entity.destroy(true); it.release() }
        stamp = null
        stampTexture?.close()
        stampTexture = null
    }

    fun release() {
        dropLines()
        dropStamp()
    }
}
