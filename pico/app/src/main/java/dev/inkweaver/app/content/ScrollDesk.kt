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

internal enum class SheetPanel { SHOWN, UNSEEN, AWAY }

/**
 * Where the sheet's panel is. While a sheet opens or comes back it stands unseen in its place already, so that the
 * first pen-down is drawn from its first point.
 */
internal fun sheetPanel(step: DeskStep, proxyActive: Boolean, worldOpacity: Float, comingBack: Boolean, drawnSince: Boolean, swift: Boolean = false): SheetPanel = when {
    comingBack && worldOpacity <= 0.5f -> if (drawnSince) SheetPanel.SHOWN else SheetPanel.UNSEEN
    proxyActive || worldOpacity > 0.005f -> SheetPanel.AWAY
    step == DeskStep.OPEN || step == DeskStep.STAMPED -> SheetPanel.SHOWN
    // While a touched scroll is being exchanged there is no sheet to draw on until the next one unrolls.
    swift && step != DeskStep.OPENING -> SheetPanel.AWAY
    else -> SheetPanel.UNSEEN
}

/** What is on one sheet: the person's lines, the story's and the seals' marks. Kept while the app runs; no pictures. */
internal data class SheetKept(
    val strokes: List<InkStroke> = emptyList(),
    val story: List<InkStroke> = emptyList(),
    val marks: List<SealMark> = emptyList(),
) {
    val blank get() = strokes.isEmpty()
    /** It carries the second seal: finished, nothing is drawn on it any more. */
    val sealed get() = marks.any { it.kind == SealKind.SECOND }
}

/** A rolled sheet that lies on the desk, finished or only begun. */
internal data class Lying(val id: Int, val kept: SheetKept)

/**
 * The course of one scroll after another, and those that lie on the desk. A sheet leaves by itself once its story is
 * told ([stamp]), or because another is touched ([take]); while a touched one is on its way nothing else is heeded.
 */
internal class ScrollDesk {
    var step = DeskStep.OPENING
        private set
    var elapsed = 0f
        private set
    /** Begun and finished sheets on the desk, in the order they were put there. */
    var shelf = emptyList<Lying>()
        private set
    /** The one that comes from the desk and is to lie open now; null for a blank one. */
    var incoming: Lying? = null
        private set
    /** A touched scroll is on its way. */
    var swift = false
        private set
    private var leaving: SheetKept? = null
    private var wanted: Int? = null
    private var from = DeskLayout.blankSlot(DeskLayout.BLANKS - 1)
    private var nextId = 0

    /** The blank pile is one short: its top one is on the way. */
    val blankAway get() = if (step == DeskStep.OPENING) incoming == null else step == DeskStep.LEAVING && leaving?.blank == true

    /** The scroll in flight carries a seal. */
    val flightSealed get() = if (step == DeskStep.OPENING) incoming?.kept?.sealed == true else leaving?.sealed == true

    /** The sheet has the person's seal: it will join the finished ones. It stays if no [picture] of it can be made. */
    fun stamp(sheet: SheetKept, picture: () -> Boolean = { true }): Boolean {
        if (step != DeskStep.OPEN || !picture()) return false
        leave(DeskStep.STAMPED, sheet, null, touched = false)
        return true
    }

    /** The open sheet goes to its place and the scroll [id] of the desk comes, or a blank one when null. */
    fun take(id: Int?, sheet: SheetKept, picture: () -> Boolean = { true }): Boolean {
        if (step != DeskStep.OPEN) return false
        if (id == null && sheet.blank) return false
        if (id != null && shelf.none { it.id == id }) return false
        if (!picture()) return false
        leave(DeskStep.ROLLING, sheet, id, touched = true)
        return true
    }

    private fun leave(first: DeskStep, sheet: SheetKept, next: Int?, touched: Boolean) {
        leaving = sheet
        wanted = next
        swift = touched
        enter(first)
    }

    private val seconds get() = when {
        !swift -> step.seconds
        step == DeskStep.OPENING -> SWIFT_OPEN_SEC
        else -> SWIFT_SEC
    }

    /** True when the step changed, which may be several times less than once a frame. */
    fun tick(dtSec: Float): Boolean {
        if (step == DeskStep.OPEN) return false
        elapsed += dtSec.coerceIn(0f, 0.05f)
        if (elapsed < seconds) return false
        when (step) {
            DeskStep.STAMPED -> enter(DeskStep.ROLLING)
            DeskStep.ROLLING -> enter(DeskStep.LEAVING)
            DeskStep.LEAVING -> { arrive(); fetch(); enter(DeskStep.OPENING) }
            else -> { swift = false; enter(DeskStep.OPEN) }
        }
        return true
    }

    /** At once to an open sheet, but not past a scroll that was touched. A stamped scroll still joins the finished ones. */
    fun skip() {
        if (step == DeskStep.OPEN || swift) return
        if (step != DeskStep.OPENING) { arrive(); fetch() }
        enter(DeskStep.OPEN)
    }

    /** A blank sheet is on its way while the old one still rolls off: a pen may take it already. */
    val blankComing: Boolean get() = wanted == null && (step == DeskStep.ROLLING || step == DeskStep.LEAVING)

    /** The pen came down on the sheet that is unrolling: it lies open at once, also one that was touched. */
    fun hurry() {
        if (step == DeskStep.OPENING || blankComing) swift = false
        skip()
    }

    private fun arrive() {
        val sheet = leaving?.takeUnless { it.blank }
        leaving = null
        if (sheet == null) return
        shelf = shelf + Lying(nextId++, sheet)
        // Only finished ones are ever let go: a begun one would be a lost drawing.
        while (shelf.count { it.kept.sealed } > DeskLayout.FINISHED) {
            val oldest = shelf.first { it.kept.sealed && it.id != wanted }
            shelf = shelf - oldest
        }
    }

    private fun fetch() {
        val at = shelf.indexOfFirst { it.id == wanted }
        incoming = shelf.getOrNull(at)
        from = if (incoming == null) DeskLayout.blankSlot(DeskLayout.BLANKS - 1) else DeskLayout.finishedSlot(at, shelf.size)
        incoming?.let { shelf = shelf - it }
        wanted = null
    }

    private fun enter(next: DeskStep) {
        step = next
        elapsed = 0f
    }

    /** Where the scroll in flight is now, or null when there is none. */
    fun pose(): RollPose? {
        val top = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.5f
        val h = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M
        val rise = if (swift) SWIFT_RISE_SEC else RISE_SEC
        return when (step) {
            DeskStep.OPENING -> if (elapsed < rise) {
                between(from, RollPose(0f, top, ROLL_Z, 0f, 1f, -1f), elapsed / rise)
            } else {
                val open = smoothstep(rise + if (swift) 0f else HOVER_SEC, seconds, elapsed)
                RollPose(0f, top - open * h, ROLL_Z, 0f, 1f, open)
            }
            DeskStep.ROLLING -> {
                val open = 1f - smoothstep(0f, seconds, elapsed)
                RollPose(0f, top - open * h, ROLL_Z, 0f, 1f, open)
            }
            DeskStep.LEAVING -> between(
                RollPose(0f, top, ROLL_Z, 0f, 1f, -1f),
                if (leaving?.blank != false) DeskLayout.blankSlot(DeskLayout.BLANKS - 1)
                else DeskLayout.finishedSlot(shelf.size, shelf.size + 1),
                elapsed / seconds,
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
        /** A touched scroll: two and a half seconds from the touch to the other open sheet. */
        const val SWIFT_SEC = 0.65f
        const val SWIFT_RISE_SEC = 0.6f
        const val SWIFT_OPEN_SEC = 1.2f
    }
}

/** Where things lie on the desk, from the middle of the sheet in metres. */
internal object DeskLayout {
    private val w = ContractToWorldTransform.PAPER_PANEL_WIDTH_M
    private val h = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M

    /** Top of the writing ledge under the sheet, and of the table that carries it. */
    val LEDGE_TOP = -h * 0.506f - 0.017f
    val TABLE_TOP = LEDGE_TOP - 0.022f
    const val TABLE_HALF_W = 1.06f
    const val ROLL_R = 0.019f
    /** A rolled scroll on the desk, as a share of the sheet's width. */
    const val SMALL = 0.28f
    /** Half the length of a rod of the open sheet, and so of a rolled scroll in flight. */
    val ROD_HALF_M = w * 0.522f
    const val BLANKS = 5
    /** At most this many finished scrolls are kept; the oldest goes. */
    const val FINISHED = 12
    /** Scrolls side by side at full spacing; with more, the older ones lie closer. */
    const val ROOM = 12
    const val GAP = 0.043f
    private const val PILE_Z = 0.08f
    private val LEFT = -(w * 0.535f + 0.20f)
    private val RIGHT = w * 0.535f + 0.04f

    val SEAL_X = -w * 0.30f
    /** The second seal stands beside the first, the water bowl at the sheet's left. */
    val SECOND_SEAL_X = SEAL_X + 0.11f
    val BOWL_X = SEAL_X - 0.135f
    const val SEAL_Z = 0.085f
    /** The one flat panel before the desk, on which everything there is touched. */
    const val PADS_Z = SEAL_Z + 0.04f

    /** Three below and two on them; [i] below [BLANKS]. */
    fun blankSlot(i: Int): RollPose {
        val upper = i >= 3
        val x = LEFT + if (upper) (i - 3) * GAP + GAP * 0.5f else i * GAP
        return RollPose(x, TABLE_TOP + ROLL_R + if (upper) ROLL_R * 1.7f else 0f, PILE_Z, 1f, SMALL, -1f)
    }

    /** Place of scroll [i] of [n] on the finished side, oldest first. Beyond [ROOM] the older ones lie closer together. */
    fun finishedSlot(i: Int, n: Int): RollPose {
        val newest = ROOM / 2
        val x = when {
            n <= ROOM -> i * GAP
            i >= n - newest -> (ROOM - (n - i)) * GAP
            else -> i * (ROOM - newest) * GAP / (n - newest)
        }
        return RollPose(RIGHT + x, TABLE_TOP + ROLL_R, PILE_Z, 1f, SMALL, -1f)
    }

    /** A flat place on the pads' panel: its middle and size in metres. */
    data class Pad(val x: Float, val y: Float, val wide: Float, val high: Float) {
        val left get() = x - wide * 0.5f
        val right get() = x + wide * 0.5f
        val top get() = y + high * 0.5f
        val bottom get() = y - high * 0.5f
    }

    /** Where on the pads' panel a scroll at [at], [wide] across, is seen by one who sits or stands before the sheet. */
    fun padOver(at: RollPose, wide: Float = GAP): Pad {
        val centre = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
        val eye = ContractToWorldTransform.REFERENCE_EYE_WORLD
        val eyeY = eye.y - centre.y
        val eyeZ = eye.z - centre.z
        fun share(z: Float) = (eyeZ - PADS_Z) / (eyeZ - z)
        fun height(y: Float, z: Float) = eyeY + (y - eyeY) * share(z)
        val half = ROD_HALF_M * at.length
        // The far end of the roll is seen highest, the near end lowest.
        val high = height(at.y + ROLL_R, at.z - half)
        val low = height(at.y - ROLL_R, at.z + half)
        return Pad(at.x * share(at.z), (high + low) * 0.5f, wide * share(at.z), high - low)
    }
}

/** A place on the canvas in shares of its width and height. */
internal data class PaperSpot(val u: Float, val v: Float)
