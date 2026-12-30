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
import dev.inkweaver.app.paint.WorldTextures
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random

/**
 * The course of the paper (IW-368). The sheet with the drawing is the middle of the first ribbon; it grows out of both
 * its sides round the person, two ribbons cross it slanting, more wrap round quicker and paler, soft ones glide by for as long as the wait lasts, and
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

    /**
     * How long a piece that begins at [from] and is [long] has grown, once the head of its ribbon is at [head]. It is
     * drawn out to that length, never faded: paper half there is another colour than the sheet (IW-434).
     */
    fun laid(head: Float, from: Float, long: Float): Float = ((head - from) / long).coerceIn(0f, 1f)

    /**
     * A straight line from one end of a piece of the first ribbon to the other, which a piece is drawn out along:
     * [yaw] turns the mesh's x axis onto it, [start] is where its near end lies on that axis.
     */
    class Chord(val yaw: Float, val start: Float) {
        /** The place in the mesh of a point beside the person. */
        fun inMesh(x: Float, z: Float): Pair<Float, Float> = x * cos(yaw) - z * sin(yaw) to x * sin(yaw) + z * cos(yaw)

        /** How far from the person's axis the mesh stands when [share] of it has grown: all there, not at all. */
        fun shift(share: Float): Pair<Float, Float> = (1f - share) * start * cos(yaw) to -(1f - share) * start * sin(yaw)
    }

    fun chord(way: Float, from: Float, long: Float): Chord {
        val x = way * sin(from) * RADIUS; val z = -cos(from) * RADIUS
        val yaw = atan2(z + cos(from + long) * RADIUS, way * sin(from + long) * RADIUS - x)
        return Chord(yaw, x * cos(yaw) - z * sin(yaw))
    }

    /** The winding's clock [back] seconds after the jade seal: from no further than melted, down to the bare sheet. */
    fun unwound(waySec: Float, back: Float): Float =
        minOf(waySec, MELTED) * (1f - smoothstep(0.2f, EnterWorldTimeline.SILK_RETURN_SECONDS - 0.2f, back))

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

    /** From here the ribbons come to rest and melt into one calm sheet of light paper, in so many seconds. */
    const val REST_FROM = InkAwake.FROM
    const val REST_SECONDS = 3f

    /**
     * How much of the calm sheet is there and the ribbons are gone, by the clocks of [AwakeTime]. An answer before
     * [REST_FROM] leaves the way as it was. By the seal ([back] not below zero) it goes as the winding runs backwards,
     * and from a world that already shows it never comes.
     */
    fun calmed(waySec: Float, revealSec: Float, back: Float): Float {
        if (waySec - revealSec < REST_FROM) return 0f
        val there = smoothstep(REST_FROM, REST_FROM + REST_SECONDS, waySec)
        return if (back < 0f) there else there * (1f - smoothstep(0f, 0.6f, back)) * (1f - smoothstep(0f, 0.8f, revealSec))
    }

    /**
     * The light on the calm sheet, [angle] radians away from its middle: very softly lighter there and darker towards
     * the edges of what one sees. One smooth curve, so that it can show no band.
     */
    fun calmLight(angle: Float): Float = 0.8f + 0.24f * exp(-(angle / 0.7f).pow(2))

    /** The clock of the ribbons: from [REST_FROM] on slower and slower, and it stands before they are gone. */
    fun rested(s: Float): Float {
        if (s <= REST_FROM) return s
        val p = ((s - REST_FROM) / REST_SECONDS).coerceAtMost(1f)
        return REST_FROM + REST_SECONDS * (p - p * p * 0.5f)
    }

    /** From the third turn to the sixth: each new one quicker, softer and more see through. */
    private val TURN_BORN = floatArrayOf(3.14f, 3.24f, 3.66f, 3.92f, 4.2f, 4.5f, 4.78f, 5.06f, 5.34f, 5.62f, 5.9f)
    private val TURN_MOST = floatArrayOf(0.97f, 0.96f, 0.93f, 0.9f, 0.87f, 0.83f, 0.79f, 0.75f, 0.71f, 0.67f, 0.63f)
    val TURNS = TURN_BORN.size
    /** Half the length of a ribbon that wraps or waits, as an angle. */
    const val SOFT_ARC = 2.2f

    fun turnBorn(k: Int): Float = TURN_BORN[k]
    fun turnLife(k: Int): Float = 1.5f - 0.02f * k
    /** How much of half its width fades out at each edge. */
    fun turnSoft(k: Int): Float = 0.02f + 0.45f * (k / (TURNS - 1f)).pow(1.3f)

    fun turnAlpha(k: Int, s: Float): Float {
        val p = (s - TURN_BORN[k]) / turnLife(k)
        if (p <= 0f || p >= 1f) return 0f
        return TURN_MOST[k] * smoothstep(0f, 0.18f, p) * (1f - smoothstep(0.62f, 1f, p))
    }

    /** Where the middle of turning ribbon [k] is; they come from changing sides. */
    fun turnAz(k: Int, s: Float): Float = (if (k % 2 == 0) 1f else -1f) * (-1.5f + (1.6f + 0.15f * k) * (s - TURN_BORN[k]))

    /** The ribbons of the wait: so many meshes, used again and again. */
    const val WAIT = 4
    const val WAIT_FROM = 4.8f
    private const val WAIT_EVERY = 1.2f
    const val WAIT_LIFE = 4.6f
    const val WAIT_MOST = 0.55f

    fun waitBorn(k: Int): Float = WAIT_FROM + WAIT_EVERY * k

    /** The ribbon that waiting mesh [slot] shows at [s]; below zero none yet. */
    fun ribbonIn(slot: Int, s: Float): Int {
        if (s < WAIT_FROM) return -1
        var k = ((s - WAIT_FROM) / WAIT_EVERY).toInt()
        while (k >= 0 && k % WAIT != slot) k--
        return k
    }

    fun waitAlpha(k: Int, s: Float): Float {
        if (k < 0) return 0f
        val p = (s - waitBorn(k)) / WAIT_LIFE
        if (p <= 0f || p >= 1f) return 0f
        return WAIT_MOST * smoothstep(0f, 0.2f, p) * (1f - smoothstep(0.7f, 1f, p))
    }

    fun waitAz(k: Int, s: Float): Float = (if (k % 2 == 0) 1f else -1f) * (-1.4f + 0.6f * (s - waitBorn(k)))

    /**
     * Where a point [high] over the middle of a slanting ribbon lies, for the cross cut at azimuth [az] on radius [r]: the
     * cut leans as the ribbon's rod does, so the paper's end runs along it. Gives azimuth and height over the sheet's middle.
     */
    fun leaning(ribbon: Int, az: Float, high: Float, r: Float): Pair<Float, Float> {
        val along = high / (1f + SECOND_SLOPE * SECOND_SLOPE)
        return az + SECOND_SLOPE * along / r to secondHeight(ribbon, az) + along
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
 * The grain of the calm sheet (IW-542): the sheet's own rice paper in grey, its fibres a little clearer and its broad
 * blotches faint. The picture repeats all round, and a blotch that is seen again and again would be a pattern.
 */
internal object CalmPaper {
    const val SIZE = 512
    /** The ball's radius: just beyond the sheet's corners, and short of the floor under the sheet's middle. */
    const val RADIUS = 1.45f
    private const val MEAN = 240
    private const val FIBRES = 1.5f
    private const val BLOTCHES = 0.3f
    /** What is broader than so many points either way is a blotch, not a fibre. */
    private const val REACH = 6
    /** The mean of the picture as light. */
    val MEAN_LINEAR = ((MEAN / 255f + 0.055f) / 1.055f).pow(2.4f)
    /** So many metres of paper one picture covers, before the person. */
    private const val TILE = 0.5f

    /** Makes of the paper's square picture the grain, about [MEAN]. It goes round at its edges as the picture does. */
    fun grain(argb: IntArray): IntArray {
        val side = sqrt(argb.size.toFloat()).toInt()
        val light = FloatArray(argb.size) {
            val c = argb[it]
            0.299f * (c shr 16 and 0xFF) + 0.587f * (c shr 8 and 0xFF) + 0.114f * (c and 0xFF)
        }
        val mean = light.average().toFloat()
        val broad = blurred(blurred(light, side, 1, side), side, side, 1)
        return IntArray(argb.size) {
            val v = (MEAN + FIBRES * (light[it] - broad[it]) + BLOTCHES * (broad[it] - mean)).toInt().coerceIn(0, 255)
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
    }

    /** Each point as the mean of its neighbours along one way: [step] apart in the line, the lines [next] apart. */
    private fun blurred(of: FloatArray, side: Int, step: Int, next: Int): FloatArray {
        val out = FloatArray(of.size)
        for (line in 0 until side) for (i in 0 until side) {
            var sum = 0f
            for (k in -REACH..REACH) sum += of[line * next + (i + k).mod(side) * step]
            out[line * next + i * step] = sum / (2 * REACH + 1)
        }
        return out
    }

    /**
     * Where the picture lies at a place [away] radians from the sheet's middle and [round] that line: seen from
     * straight behind, which bends no fibre. Near the far pole it is held, behind the person.
     */
    fun at(away: Float, round: Float): Vector2 {
        val far = 2f * RADIUS * tan(minOf(away, 3f) * 0.5f) / TILE
        return Vector2(far * cos(round), far * sin(round))
    }
}

/**
 * The paper itself, built about the person. A fixed number of meshes however long the wait: the columns of the sheet, the
 * pieces of the ribbon that grows out of it, one for each slanting ribbon, the turning and waiting ones and the four rods.
 */
internal class ScrollWayIn(private val sampler: MaterialTextureSampler) {
    private val centreY = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.y
    private val grainSampler by lazy { WorldTextures.makeRepeatSampler() }
    val order: DrawOrderGroup = DrawOrderGroup.create()
    val holder = Entity().apply { setName("InkScroll") }
    private val pieces = ArrayList<InkPiece>()

    /** A piece of paper: where it lies on its ribbon, the mesh, and the line it is drawn out along. */
    private class Part(val ribbon: Int, val from: Float, val piece: InkPiece, val chord: CocoonMotion.Chord? = null)

    private val middle = ArrayList<Part>()
    private val first = ArrayList<Part>()
    private val second = ArrayList<InkPiece>()
    private val turns = ArrayList<InkPiece>()
    private val waits = ArrayList<InkPiece>()
    private val rods = ArrayList<InkPiece>()
    /** One even paper all round, behind everything of the way: no edge and nothing that moves. */
    private var sheet: InkPiece? = null
    private var texture: TextureResource? = null
    private var grain: TextureResource? = null
    private var failed = false

    /** What is still to be uploaded. */
    private val waiting = ArrayDeque<() -> Unit>()

    val painted: Boolean get() = !failed && texture != null

    init { holder.enabled = false }

    /** Loads the paper's picture once, then queues the meshes for upload. */
    fun paint(loadPicture: () -> TextureResource, loadGrain: () -> TextureResource) {
        if (failed || painted) return
        upload {
            grain = loadGrain()
            texture = loadPicture()
        }
        val picture = texture ?: return
        waiting.add {
            sheet = InkPiece("scroll_calm", calmShape(), order, CALM_ORDER, holder, grain, grainSampler).also { pieces += it }
        }
        for (c in 0 until COLUMNS) waiting.add {
            val from = -CocoonMotion.EDGE + c * MIDDLE_LONG
            middle += Part(0, from, piece("sheet_$c", sheetShape(from), MIDDLE_ORDER, picture))
        }
        repeat(4) { i -> waiting.add { rods += piece("rod_$i", scrollRod(), if (i < 2) MIDDLE_ORDER + 1 else SECOND_ORDER + 2, null) } }
        for (i in 0 until FIRST_PIECES) for (side in 0..1) waiting.add {
            val from = firstFrom(i)
            val way = if (side == 0) 1f else -1f
            val long = firstFrom(i + 1) - from
            val chord = CocoonMotion.chord(way, from, long)
            first += Part(side, from, piece("first_${side}_$i", firstShape(way, from, long, chord), FIRST_ORDER, picture), chord)
        }
        for (ribbon in 0..1) waiting.add { second += piece("second_$ribbon", secondShape(ribbon), SECOND_ORDER + ribbon, picture) }
        repeat(CocoonMotion.TURNS) { k ->
            waiting.add { turns += piece("turn_$k", looseShape(k, CocoonMotion.turnSoft(k), CocoonMotion.RADIUS + 0.02f + 0.008f * k), SOFT_ORDER, picture) }
        }
        repeat(CocoonMotion.WAIT) { slot ->
            waiting.add { waits += piece("wait_$slot", looseShape(CocoonMotion.TURNS + slot, 0.4f + 0.1f * slot, CocoonMotion.RADIUS + 0.11f + 0.01f * slot), SOFT_ORDER, picture) }
        }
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

    /**
     * [s] seconds after the seal, the whole as strong as [cover]; before a clear [world] the paper goes. [calm] of the
     * ribbons has melted into the even sheet, and then those that are left stand by the clock of [CocoonMotion.rested].
     */
    fun show(s: Float, cover: Float, world: Float, calm: Float = 0f) {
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
            val long = firstLong(part.from)
            val laid = CocoonMotion.laid(head, part.from, long)
            val (x, z) = part.chord!!.shift(laid)
            part.piece.show(if (laid > 0f) CocoonMotion.meltLeft(part.from + long * 0.5f, s) * strength else 0f)
            if (part.piece.shown) {
                PaintedBatchRenderer.setTransform(
                    part.piece.entity, pos = Vector3(x, centreY, z),
                    eulerDeg = EulerAngles(0f, part.chord.yaw * DEG, 0f), scale = Vector3(laid, 1f, 1f),
                )
            }
        }
        for ((i, piece) in second.withIndex()) {
            val born = s - CocoonMotion.SECOND_FROM[i]
            piece.show(smoothstep(0f, 0.15f, born) * CocoonMotion.secondLeft(i, s) * strength)
            if (!piece.shown) continue
            // The ribbon moves whole with its head: turned about the person and lowered by its slope.
            val az = CocoonMotion.secondHead(i, s) * if (i == 0) 1f else -1f
            place(piece, centreY - CocoonMotion.SECOND_SLOPE * CocoonMotion.RADIUS * az, az)
        }
        sheet?.show(calm * strength, centre)
        val clock = if (calm > 0f) CocoonMotion.rested(s) else s
        val loose = (1f - calm) * strength
        for ((k, piece) in turns.withIndex()) {
            piece.show(CocoonMotion.turnAlpha(k, clock) * loose)
            if (piece.shown) place(piece, centreY, CocoonMotion.turnAz(k, clock))
        }
        for ((slot, piece) in waits.withIndex()) {
            val k = CocoonMotion.ribbonIn(slot, clock)
            piece.show(CocoonMotion.waitAlpha(k, clock) * loose)
            if (piece.shown) place(piece, centreY, CocoonMotion.waitAz(k, clock))
        }
        for ((i, rod) in rods.withIndex()) showRod(rod, i, s, strength)
    }

    private fun place(piece: InkPiece, y: Float, az: Float) =
        PaintedBatchRenderer.setTransform(piece.entity, pos = Vector3(0f, y, 0f), eulerDeg = EulerAngles(0f, -az * DEG, 0f))

    private fun firstFrom(i: Int): Float =
        if (i <= FIRST_NEAR) CocoonMotion.EDGE + i * NEAR_LONG
        else CocoonMotion.EDGE + FIRST_NEAR * NEAR_LONG + (i - FIRST_NEAR) * FAR_LONG

    private fun firstLong(from: Float): Float = if (from < CocoonMotion.EDGE + (FIRST_NEAR - 0.5f) * NEAR_LONG) NEAR_LONG else FAR_LONG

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
        middle.clear(); first.clear(); second.clear(); turns.clear(); waits.clear(); rods.clear()
        sheet = null
        waiting.clear()
        texture?.close()
        texture = null
        grain?.close()
        grain = null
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

    /** The light on a slanting ribbon falls off a little away from the sheet. */
    private fun light(az: Float): Float = 1f - 0.07f * smoothstep(CocoonMotion.EDGE, 1.2f, abs(az))

    /**
     * A ball of bare paper about the person, so near that nothing of the room is left behind it. Its rings lie about
     * the way to the sheet: the light of each is one, and the paper's grain is laid on from straight behind, where
     * alone it is drawn out of shape, so that it has no seam.
     */
    private fun calmShape(): InkShape = InkShape().apply {
        val paper = PaperPlaceTones.linear(PaperPlaceTones.WHITE)
        val made = (0..CALM_ROWS).map { row ->
            val away = PI.toFloat() * row / CALM_ROWS
            val light = CocoonMotion.calmLight(away) / CalmPaper.MEAN_LINEAR
            val tone = floatArrayOf(paper[0] * light, paper[1] * light, paper[2] * light)
            (0..CALM_COLUMNS).map { c ->
                val round = 2f * PI.toFloat() * c / CALM_COLUMNS
                uvs += CalmPaper.at(away, round)
                point(
                    sin(away) * cos(round) * CalmPaper.RADIUS, sin(away) * sin(round) * CalmPaper.RADIUS,
                    -cos(away) * CalmPaper.RADIUS, tone, 1f,
                )
            }
        }
        for (row in 0 until CALM_ROWS) for (c in 0 until CALM_COLUMNS) {
            quad(made[row][c], made[row][c + 1], made[row + 1][c + 1], made[row + 1][c])
        }
    }

    /** A column of the sheet itself, on the same curve as all that grows out of it. */
    private fun sheetShape(from: Float): InkShape = InkShape().apply {
        val az = { c: Int -> from + MIDDLE_LONG * c / FIRST_COLUMNS }
        band(FIRST_COLUMNS, { az(it) * CocoonMotion.RADIUS }, { 0f }, { 1f }) { c, y ->
            Vector3(sin(az(c)) * CocoonMotion.RADIUS, y, -cos(az(c)) * CocoonMotion.RADIUS)
        }
    }

    /** A piece of the first ribbon, going [way] from the sheet's edge round the person. */
    private fun firstShape(way: Float, from: Float, long: Float, chord: CocoonMotion.Chord): InkShape = InkShape().apply {
        val columns = if (long > NEAR_LONG) FIRST_COLUMNS * 3 else FIRST_COLUMNS
        val az = { c: Int -> from + long * c / columns }
        val along = { c: Int -> way * CocoonMotion.RADIUS * az(c) }
        // The same paper in the same tone as the sheet: any other light reads as a second sheet (IW-434).
        band(columns, along, { 0f }, { 1f }) { c, y ->
            val (x, z) = chord.inMesh(way * sin(az(c)) * CocoonMotion.RADIUS, -cos(az(c)) * CocoonMotion.RADIUS)
            Vector3(x, y, z)
        }
    }

    /** A slanting ribbon with its head ahead of the person, a little before the first one and behind the sheet. */
    private fun secondShape(ribbon: Int): InkShape = InkShape().apply {
        val way = if (ribbon == 0) 1f else -1f
        val r = CocoonMotion.RADIUS - 0.02f - 0.01f * ribbon
        val half = CocoonMotion.HALF_HIGH
        // Height, place in the picture, darkness, strength.
        val rows = listOf(
            floatArrayOf(-half - SHADE, 0f, 0.25f, 0f), floatArrayOf(-half, 0f, 0.25f, 0.13f),
            floatArrayOf(-half, 0f, 0.1f, 0.5f), floatArrayOf(-half + LINE, 0f, 0.1f, 0.5f),
            floatArrayOf(-half + LINE, 0f, 1f, 1f), floatArrayOf(half - LINE, 1f, 1f, 1f),
            floatArrayOf(half - LINE, 1f, 0.1f, 0.5f), floatArrayOf(half, 1f, 0.1f, 0.5f),
        )
        val made = (0..SECOND_COLUMNS).map { c ->
            val back = SECOND_LONG * c / SECOND_COLUMNS
            val cut = -way * back
            val tail = 1f - smoothstep(SECOND_LONG - 0.6f, SECOND_LONG, back)
            rows.map { (h, v, dark, alpha) ->
                val (az, y) = CocoonMotion.leaning(ribbon, cut, h, r)
                // About the head: [show] sets the height the head has come to.
                val own = y - CocoonMotion.secondHeight(ribbon, 0f)
                paper(sin(az) * r, CocoonMotion.secondHeight(ribbon, 0f) + own, -cos(az) * r, az * r, 1f - v, dark * light(cut), alpha * tail)
            }
        }
        for (c in 0 until SECOND_COLUMNS) for (row in listOf(0, 2, 4, 6)) {
            quad(made[c][row], made[c + 1][row], made[c + 1][row + 1], made[c][row + 1])
        }
    }

    /**
     * A ribbon about its own middle, slanting, at radius [r]. With little [soft]ness it has the sheet's edge, line and
     * shade; with more its edges fade into the room.
     */
    private fun looseShape(n: Int, soft: Float, r: Float): InkShape = InkShape().apply {
        val random = Random(375L + n)
        val up = if (n % 2 == 0) 1f else -1f
        val rise = (if ((n / 2) % 2 == 0) 1f else -1f) * (0.3f + 0.32f * random.nextFloat())
        // Every third one passes close behind the drawing.
        val middle = up * (if (n % 3 == 2) 0.3f else 1.1f + 1.3f * random.nextFloat()) * CocoonMotion.HALF_HIGH
        val half = (0.95f + 0.55f * random.nextFloat()) * CocoonMotion.HALF_HIGH
        val crisp = 1f - smoothstep(0.02f, 0.55f, soft)
        val fade = maxOf(LINE, soft * half)
        // Strips from one height to the next: height, darkness, strength at both ends.
        class Edge(val h: Float, val dark: Float, val alpha: Float)
        val strips = listOf(
            Edge(-half - SHADE, 0.25f, 0f) to Edge(-half, 0.25f, 0.2f * crisp),
            Edge(-half, 1f, crisp) to Edge(-half + fade, 1f, 1f),
            Edge(-half + fade, 1f, 1f) to Edge(half - fade, 1f, 1f),
            Edge(half - fade, 1f, 1f) to Edge(half, 1f, crisp),
            Edge(-half, 0.1f, 0.5f * crisp) to Edge(-half + LINE, 0.1f, 0.5f * crisp),
            Edge(half - LINE, 0.1f, 0.5f * crisp) to Edge(half, 0.1f, 0.5f * crisp),
        )
        for ((low, high) in strips) {
            val made = (0..SOFT_COLUMNS).map { c ->
                val u = 2f * c / SOFT_COLUMNS - 1f
                val az = u * CocoonMotion.SOFT_ARC
                val ends = 1f - smoothstep(0.6f, 1f, abs(u))
                listOf(low, high).map {
                    val v = (0.5f - it.h / (2f * half)).coerceIn(0f, 1f)
                    paper(sin(az) * r, middle + rise * r * sin(az) + it.h, -cos(az) * r, az * r, v, it.dark, it.alpha * ends)
                }
            }
            for (c in 0 until SOFT_COLUMNS) quad(made[c][0], made[c + 1][0], made[c + 1][1], made[c][1])
        }
    }

    private companion object {
        val WIDE = ContractToWorldTransform.PAPER_PANEL_WIDTH_M
        const val COLUMNS = 4
        val MIDDLE_LONG = 2f * CocoonMotion.EDGE / COLUMNS
        // Short pieces where the first ribbon is seen being laid, long ones behind the person.
        const val FIRST_NEAR = 7
        const val FIRST_PIECES = 12
        val NEAR_LONG = (PI.toFloat() - CocoonMotion.EDGE) / 24
        val FAR_LONG = (PI.toFloat() - CocoonMotion.EDGE - FIRST_NEAR * NEAR_LONG) / (FIRST_PIECES - FIRST_NEAR)
        const val FIRST_COLUMNS = 3
        /** Long enough that its tail is out of view when its head stops. */
        const val SECOND_LONG = 4f
        const val SECOND_COLUMNS = 48
        const val SOFT_COLUMNS = 32
        const val LINE = 0.0032f
        const val SHADE = 0.03f
        const val CALM_ORDER = 99
                const val CALM_ROWS = 24
        const val CALM_COLUMNS = 48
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
        return guarded(::dropLines) {
            val picture = loadPicture().also { textures += it }
            repeat(2) { lines += InkPiece("heart_line_$it", sheet(middle), order, 121 - it, holder, picture, sampler) }
        }
    }

    /** The picture shows the seals alone on a sheet. */
    fun takeStamp(loadPicture: () -> TextureResource) {
        dropStamp()
        guarded(::dropStamp) {
            val picture = loadPicture().also { stampTexture = it }
            stamp = InkPiece("heart_stamp", sheet(Vector2(0f, 0f)), order, 119, holder, picture, sampler)
        }
    }

    private var stampTexture: TextureResource? = null

    private inline fun guarded(drop: () -> Unit, action: () -> Unit): Boolean = try {
        action()
        true
    } catch (failure: Exception) {
        drop()
        Log.w("HeartLines", "Could not upload the floating ink", failure)
        false
    }

    /**
     * [s] seconds after the seal. Once the paper has gone the lines float a little larger and breathe very slightly.
     * [home]: how far they have settled back onto the sheet.
     */
    fun show(alpha: Float, s: Float, home: Float = 0f) {
        if (alpha <= 0.004f) {
            stamp?.show(0f)
            for (line in lines) line.show(0f)
            return
        }
        val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
        val calm = CocoonMotion.calm(s)
        stamp?.show(alpha * (1f - calm), Vector3(c.x, c.y, c.z + 0.004f))
        val size = 1f + grown(s, home)
        val rise = risen(s, home)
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

    companion object {
        /** By so much the floating lines are larger than on the sheet. */
        fun grown(s: Float, home: Float): Float = (0.05f + 0.006f * sin(s * 1.3f)) * CocoonMotion.calm(s) * (1f - home)

        /** So many metres they float above their place on the sheet. */
        fun risen(s: Float, home: Float): Float = (0.023f + 0.008f * sin(s * 1.1f)) * CocoonMotion.calm(s) * (1f - home)
    }

    fun release() {
        dropLines()
        dropStamp()
    }
}
