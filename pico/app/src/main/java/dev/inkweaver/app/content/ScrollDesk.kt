package dev.inkweaver.app.content

import kotlin.math.PI
import kotlin.math.sin

/** What the sheet is doing. Only in [OPEN] is there a sheet to draw on. */
internal enum class DeskStep(val seconds: Float) {
    /** A blank scroll rises from its pile and unrolls. */
    OPENING(3.0f),
    OPEN(0f),
    /** The stamp is seen for a moment. */
    STAMPED(1.0f),
    ROLLING(1.0f),
    /** To the finished ones when stamped, else down behind the desk. */
    LEAVING(0.9f),
}

/**
 * The rolled scroll in flight, from the middle of the sheet in metres. [along] turns it from lying across (`0`) to
 * pointing away from the person (`1`); [open] is how much of the sheet hangs out of it, or -1 when none is shown.
 */
internal data class RollPose(val x: Float, val y: Float, val z: Float, val along: Float, val length: Float, val open: Float)

/** The course of one scroll after another. A touch ([skip]) ends whatever is under way. */
internal class ScrollDesk {
    var step = DeskStep.OPENING
        private set
    var elapsed = 0f
        private set
    /** Stamped scrolls since the app started. */
    var finished = 0
        private set
    private var stamped = false

    /** The sheet has the person's seal: it will join the finished ones. It stays if no [picture] of it can be made. */
    fun stamp(picture: () -> Boolean = { true }): Boolean = leave(DeskStep.STAMPED, stamped = true, picture)

    /** Put away without a stamp. */
    fun putAway(picture: () -> Boolean = { true }): Boolean = leave(DeskStep.ROLLING, stamped = false, picture)

    private fun leave(first: DeskStep, stamped: Boolean, picture: () -> Boolean): Boolean {
        if (step != DeskStep.OPEN || !picture()) return false
        this.stamped = stamped
        enter(first)
        return true
    }

    /** True when the step changed, which may be several times less than once a frame. */
    fun tick(dtSec: Float): Boolean {
        if (step == DeskStep.OPEN) return false
        elapsed += dtSec.coerceIn(0f, 0.05f)
        if (elapsed < step.seconds) return false
        when (step) {
            DeskStep.STAMPED -> enter(DeskStep.ROLLING)
            DeskStep.ROLLING -> enter(DeskStep.LEAVING)
            DeskStep.LEAVING -> { arrive(); enter(DeskStep.OPENING) }
            else -> enter(DeskStep.OPEN)
        }
        return true
    }

    /** At once to an open sheet. A stamped scroll still joins the finished ones. */
    fun skip() {
        if (step == DeskStep.OPEN) return
        if (step != DeskStep.OPENING) arrive()
        enter(DeskStep.OPEN)
    }

    private fun arrive() {
        if (stamped) finished++
        stamped = false
    }

    private fun enter(next: DeskStep) {
        step = next
        elapsed = 0f
    }

    /** Where the scroll in flight is now, or null when there is none. */
    fun pose(): RollPose? {
        val top = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.5f
        val h = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M
        return when (step) {
            DeskStep.OPENING -> if (elapsed < RISE_SEC) {
                between(DeskLayout.blankSlot(DeskLayout.BLANKS - 1), RollPose(0f, top, ROLL_Z, 0f, 1f, -1f), elapsed / RISE_SEC)
            } else {
                val open = smoothstep(RISE_SEC + HOVER_SEC, DeskStep.OPENING.seconds, elapsed)
                RollPose(0f, top - open * h, ROLL_Z, 0f, 1f, open)
            }
            DeskStep.ROLLING -> {
                val open = 1f - smoothstep(0f, DeskStep.ROLLING.seconds, elapsed)
                RollPose(0f, top - open * h, ROLL_Z, 0f, 1f, open)
            }
            DeskStep.LEAVING -> between(
                RollPose(0f, top, ROLL_Z, 0f, 1f, -1f),
                if (stamped) DeskLayout.arrivalSlot(finished) else DeskLayout.AWAY,
                elapsed / DeskStep.LEAVING.seconds,
            )
            else -> null
        }
    }

    private fun between(from: RollPose, to: RollPose, share: Float): RollPose {
        val k = smoothstep(0f, 1f, share.coerceIn(0f, 1f))
        fun mix(a: Float, b: Float) = a + (b - a) * k
        // In an arc, up and towards the person, so that it floats and does not slide.
        val arc = sin(k * PI.toFloat())
        return RollPose(
            mix(from.x, to.x), mix(from.y, to.y) + 0.10f * arc, mix(from.z, to.z) + 0.14f * arc,
            mix(from.along, to.along), mix(from.length, to.length), -1f,
        )
    }

    private companion object {
        const val RISE_SEC = 1.2f
        const val HOVER_SEC = 0.25f
        const val ROLL_Z = 0.016f
    }
}

/** Where things lie on the desk, from the middle of the sheet in metres. */
internal object DeskLayout {
    private val w = ContractToWorldTransform.PAPER_PANEL_WIDTH_M
    private val h = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M

    /** Top of the writing ledge under the sheet, and of the table that carries it. */
    val LEDGE_TOP = -h * 0.506f - 0.017f
    val TABLE_TOP = LEDGE_TOP - 0.022f
    const val TABLE_HALF_W = 0.90f
    const val ROLL_R = 0.019f
    /** A rolled scroll on the desk, as a share of the sheet's width. */
    const val SMALL = 0.28f
    const val BLANKS = 5
    /** Finished scrolls side by side at full spacing. */
    const val ROOM = 8
    /** At most this many finished scrolls are drawn; older ones are only counted. */
    const val SHOWN = 12
    private const val GAP = 0.043f
    private const val PILE_Z = 0.08f
    private val LEFT = -(w * 0.535f + 0.20f)
    private val RIGHT = w * 0.535f + 0.04f

    val SEAL_X = -w * 0.30f
    const val SEAL_Z = 0.085f

    /** Below the table, behind it: an unfinished sheet is put there. */
    val AWAY = RollPose(0f, TABLE_TOP - 0.25f, -0.25f, 0f, SMALL, -1f)

    /** Three below and two on them; [i] below [BLANKS]. */
    fun blankSlot(i: Int): RollPose {
        val upper = i >= 3
        val x = LEFT + if (upper) (i - 3) * GAP + GAP * 0.5f else i * GAP
        return RollPose(x, TABLE_TOP + ROLL_R + if (upper) ROLL_R * 1.7f else 0f, PILE_Z, 1f, SMALL, -1f)
    }

    /** Where the next finished scroll comes down when there are [finished] already. */
    fun arrivalSlot(finished: Int): RollPose {
        val n = minOf(finished + 1, SHOWN)
        return finishedSlot(n - 1, n)
    }

    /** Place of finished scroll [i] of [n], oldest first. Beyond [ROOM] the older ones lie closer together. */
    fun finishedSlot(i: Int, n: Int): RollPose {
        val newest = ROOM / 2
        val x = when {
            n <= ROOM -> i * GAP
            i >= n - newest -> (ROOM - (n - i)) * GAP
            else -> i * (ROOM - newest) * GAP / (n - newest)
        }
        return RollPose(RIGHT + x, TABLE_TOP + ROLL_R, PILE_Z, 1f, SMALL, -1f)
    }
}

/**
 * The person's seal on the sheet that is open: taken from the desk, and only then does it stamp.
 * [at] is where it was stamped, in shares of the canvas.
 */
internal data class SheetSeal(val taken: Boolean = false, val takenAtMs: Long = 0L, val at: PaperSpot? = null) {
    /** A touch of the seal on the desk at [nowMs] takes it or puts it back; the second of a double tap does nothing. */
    fun touched(nowMs: Long): SheetSeal = when {
        at != null -> this
        !taken -> copy(taken = true, takenAtMs = nowMs)
        nowMs - takenAtMs < DOUBLE_TAP_MS -> this
        else -> copy(taken = false)
    }

    /** The finger's lift from the sheet stamps it. */
    val stamps: Boolean get() = taken && at == null

    private companion object {
        const val DOUBLE_TAP_MS = 600L
    }
}

/** A place on the canvas in shares of its width and height. */
internal data class PaperSpot(val u: Float, val v: Float)
