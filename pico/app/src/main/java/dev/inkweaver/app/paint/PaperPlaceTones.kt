package dev.inkweaver.app.paint

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import com.pico.spatial.core.math.Color4
import dev.inkweaver.app.content.CocoonMotion
import dev.inkweaver.app.content.ContractToWorldTransform
import dev.inkweaver.app.content.smoothstep
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** The tones of the waiting place: ink on rice paper, all of the paper paler than the sheet. */
internal object PaperPlaceTones {
    /** The sheet is 0xF0E6D2: all the paper round it is darker than that. */
    const val HORIZON = 0xE3DCCA
    const val ZENITH = 0xCFC9BA
    const val FLOOR = 0xD2CBB9

    /** Ink, thinned by its alpha on the paper. */
    const val INK = 0x45433D
    /** The darkest of the near cliffs and pines. What is drawn on the sheet is darker still. */
    const val DEEP = 0x34322D
    /** Bare paper where it stands out: the sun, a crane. */
    const val WHITE = 0xEBE3D0
    /** One tiny touch in the whole circle. */
    const val CINNABAR = 0xA63A2A

    /** Linear r, g, b of the way from [a] to [b]. */
    fun linear(a: Int, b: Int = a, k: Float = 0f): FloatArray {
        val x = Painter.rgb(a); val y = Painter.rgb(b)
        return FloatArray(3) { Painter.linear(x[it] + (y[it] - x[it]) * k) }
    }

    /** The sky at this direction, with the faint clouding of rice paper. */
    fun skyLinear(x: Float, y: Float, z: Float): FloatArray {
        val length = sqrt(x * x + y * y + z * z).coerceAtLeast(0.001f)
        val c = linear(HORIZON, ZENITH, smoothstep(0.05f, 0.9f, y / length))
        val grain = 1f + 0.07f * (Noise.cloud(x / length * 11f, y / length * 11f, z / length * 11f) - 0.5f)
        return FloatArray(3) { c[it] * grain }
    }

    /** Quiet underfoot, and the same as the horizon where it meets it. */
    fun floorLinear(x: Float, z: Float): FloatArray = linear(FLOOR, HORIZON, smoothstep(4f, 60f, sqrt(x * x + z * z)))

    fun sky(x: Float, y: Float, z: Float): Color4 = skyLinear(x, y, z).let { Color4(it[0], it[1], it[2], 1f) }

    fun floor(x: Float, z: Float): Color4 = floorLinear(x, z).let { Color4(it[0], it[1], it[2], 1f) }

    /** Seconds in which the land soaks into the paper. */
    const val ARRIVAL = 3f

    /** The land soaks in by so many steps of direction, from behind the sheet to behind the person. */
    const val BANDS = 6
    private const val BAND_AFTER = 0.24f
    private const val PART_SHARE = 0.4f
    private const val SOAK = ARRIVAL - (BANDS - 1) * BAND_AFTER - 1.4f * PART_SHARE

    /** The band of a direction, `0` ahead where the sheet stands. */
    fun band(x: Float, z: Float): Int = (abs(atan2(x, -z)) / PI.toFloat() * BANDS).toInt().coerceIn(0, BANDS - 1)

    /**
     * How much of [part] is there in [band], [time] seconds after the sheet stood open: outward from behind it,
     * and in each direction from the horizon inwards.
     */
    fun arrival(part: InkPart, band: Int, time: Float): Float {
        val from = when (part) {
            InkPart.FAR -> 0f
            InkPart.MIDDLE, InkPart.MIST -> 0.6f
            InkPart.WATER, InkPart.CRANES -> 1f
            InkPart.NEAR, InkPart.BOAT -> 1.4f
        } * PART_SHARE + band * BAND_AFTER
        return smoothstep(from, from + SOAK, time)
    }

    /**
     * How much of the land is seen beside the arrival, and of the sheet's border and shade. On the way in both are
     * gone before the sheet begins to grow, [waySec] seconds after the seal; on the way back they come in as the
     * desk does, [desk].
     */
    fun landShare(desk: Float, waySec: Float, returning: Boolean): Float {
        val share = desk.coerceIn(0f, 1f)
        return if (returning) share else minOf(share, 1f - smoothstep(0.05f, CocoonMotion.FIRST_FROM, waySec))
    }

    const val MASK_COLUMNS = 16
    /** Behind the paper of the way in, which is curved about the person on [CocoonMotion.RADIUS]. */
    private const val MASK_BEHIND = 0.004f

    /**
     * Where the sheet's outline lies, as the person sees the flat sheet, on a curve just behind all its paper:
     * [across] from -1 at the left edge to 1 at the right, [side] -1 below and 1 above.
     */
    fun mask(across: Float, side: Float): FloatArray {
        val az = across * CocoonMotion.EDGE
        val r = CocoonMotion.RADIUS + MASK_BEHIND
        val high = CocoonMotion.HALF_HIGH * r * cos(az) / CocoonMotion.AHEAD
        return floatArrayOf(sin(az) * r, ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.y + side * high, -cos(az) * r)
    }

    /** How much of its ink a range keeps in the world where a drawing waits: more than on paper, still soft. */
    const val SOFT = 0.6f

    /** [batch] with its ink taken part of the way to the ink paper of [palette]. */
    fun soften(batch: PaintedBatch, palette: MoodPalette): PaintedBatch {
        val paper = Painter.rgb(palette.inkPaper).let { c -> FloatArray(3) { Painter.linear(c[it]) } }
        val ink = batch.inkColors.copyOf()
        for (i in ink.indices) if (i % 4 != 3) ink[i] = paper[i % 4] + (ink[i] - paper[i % 4]) * SOFT
        return PaintedBatch(
            texture = batch.texture, layer = batch.layer, transparent = batch.transparent, positions = batch.positions,
            uvs = batch.uvs, colors = batch.colors, inkColors = ink, indices = batch.indices,
            twoSided = batch.twoSided, subject = batch.subject, sways = batch.sways,
        )
    }
}

/**
 * Calls [frame] once a [tick] with the seconds for which the land has been [seen], until [over]. While it is not
 * seen, nothing wakes and no time passes, so that everything goes on from where one left it.
 */
internal suspend fun whileSeen(seen: StateFlow<Boolean>, over: () -> Boolean, nanos: () -> Long, tick: suspend () -> Unit, frame: (Float) -> Unit) {
    var time = 0f
    var last: Long? = null
    while (!over()) {
        if (!seen.value) {
            seen.first { it }
            last = null
            continue
        }
        val now = nanos()
        // A process that slept does not make up for it.
        last?.let { time += ((now - it) / 1e9f).coerceIn(0f, LONGEST_STEP) }
        last = now
        frame(time)
        tick()
    }
}

/** Seconds. A tick that is late in a busy app counts; a process that slept does not. */
private const val LONGEST_STEP = 1f
