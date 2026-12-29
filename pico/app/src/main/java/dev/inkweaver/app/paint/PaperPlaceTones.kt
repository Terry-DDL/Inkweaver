package dev.inkweaver.app.paint

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import com.pico.spatial.core.math.Color4
import dev.inkweaver.app.content.smoothstep
import kotlin.math.sqrt

/**
 * The order of the waiting place and of the sheet in the one draw order group they share with the world.
 * Open (IW-424): this alone does not yet keep the land behind the sheet, it is still drawn over it on the emulator.
 */
internal object PaperOrder {
    /** Sky, floor and then the parts of the land, in the order of [InkPart]: all before the world. */
    const val SKY = -20
    const val FLOOR = -19
    const val LAND = -18

    /** The sheet counts from here, past everything of a world, [EnvironmentOrder.MAKING] too. */
    const val SHEET = 300
}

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

    /** How much of [part] is there, [time] seconds after the start: from the horizon inwards. */
    fun arrival(part: InkPart, time: Float): Float {
        val from = when (part) {
            InkPart.FAR -> 0f
            InkPart.MIDDLE, InkPart.MIST -> 0.6f
            InkPart.WATER, InkPart.CRANES -> 1f
            InkPart.NEAR, InkPart.BOAT -> 1.4f
        }
        return smoothstep(from, from + ARRIVAL - 1.4f, time)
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
