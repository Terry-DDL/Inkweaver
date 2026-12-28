package dev.inkweaver.app.content

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos

/** So long a finished sheet lies before the topmost blank scroll begins to show itself. */
private const val GLOW_AFTER_SEC = 8f
/** A pen on a finished sheet makes the blank scroll rise for so long. */
private const val NUDGE_SEC = 1f

/** What the [DeskFlow] shows: the things in the room. Apart, so that the flow can be run without them. */
internal interface DeskStage {
    /** The sheet as a picture that can be rolled and unrolled; false, and the old one kept, if that fails. */
    fun picture(sheet: SheetKept): Boolean
    fun show(desk: ScrollDesk)
    /** Every frame: the scroll [pointed] at (an id, [DeskFlow.BLANK] or null) rises a little. */
    fun lift(pointed: Int?, dtSec: Float)
    fun log(line: String)
    /** The desk went from one step to the next, to be heard. */
    fun heard(from: DeskStep, to: DeskStep) {}
}

/** Joins the [ScrollDesk] to the sheet the person draws on and to the [DeskStage]. */
internal class DeskFlow(
    private val inkState: FreeInkState,
    private val stage: DeskStage,
    private val onStamped: () -> Unit,
) {
    private val desk = ScrollDesk()

    var step by mutableStateOf(desk.step)
        private set
    /** The seals' marks on the sheet. */
    var marks by mutableStateOf(emptyList<SealMark>())
        private set
    /** True once the second seal has ended this sheet: nothing is drawn on it or washed off any more. */
    var ended by mutableStateOf(false)
        private set
    /** A finished sheet that was taken up again: it is looked at and visited, and nothing on it changes. */
    var revisit by mutableStateOf(false)
        private set
    /** True from Enter until the sheet is back. */
    var away by mutableStateOf(false)
        private set
    /** The stroke that was washed off last, to be seen running away. */
    var washed by mutableStateOf<InkStroke?>(null)
        private set
    /** The scrolls currently visible on the desk. */
    var shelf by mutableStateOf(desk.shelf)
        private set
    /** A touched scroll is on its way. */
    val swift: Boolean get() = desk.swift
    /** See [ScrollDesk.blankComing]. */
    val blankComing: Boolean get() = desk.blankComing
    /** The scroll the person points at: its id, [BLANK] or null. */
    var pointed: Int? = null
    /** Seconds the finished sheet has lain; below zero there is none. */
    private var lain = -1f
    private var nudge = 0f
    /** The topmost blank scroll shows itself. */
    var blankCalls by mutableStateOf(false)
        private set
    private val onSheet = StoryOnSheet(inkState)
    /** Strokes that draw themselves in round the person's own lines once the sheet has come back. */
    val story: List<InkStroke> get() = onSheet.lines

    /** The sheet itself is there to be seen and touched. */
    val sheetThere: Boolean get() = step == DeskStep.OPEN || step == DeskStep.STAMPED

    private val mayMoveSheet: Boolean get() = step == DeskStep.OPEN && !away && !inkState.isInteracting

    /** The first seal may strike once the pen is up and the open sheet holds a drawing. */
    val mayEnter: Boolean get() = mayMoveSheet && (!ended || revisit) && canEnterWorld(inkState.strokes)

    /** A scroll on the desk may be touched; not while the story of a sheet just ended is still on its way. */
    val mayTake: Boolean get() = mayMoveSheet && (!ended || marks.any { it.kind == SealKind.SECOND })

    /** When the desk stands in the room: the first blank scroll. */
    fun start() {
        stage.picture(SheetKept())
        show()
    }

    /** Moves whatever is under way; runs as long as the stage. */
    suspend fun run() {
        var last = 0L
        while (true) {
            val now = withFrameNanos { it }
            val dt = if (last == 0L) 0f else (now - last) / 1e9f
            last = now
            advance(dt)
        }
    }

    fun advance(dt: Float) {
        val step = dt.coerceAtMost(0.05f)
        if (lain >= 0f) lain += step
        nudge = (nudge - step).coerceAtLeast(0f)
        blankCalls = lain >= GLOW_AFTER_SEC && mayTake
        stage.lift((pointed ?: BLANK.takeIf { nudge > 0f || blankCalls }).takeIf { mayTake }, dt)
        if (desk.step == DeskStep.OPEN) return
        val before = desk.step
        if (desk.tick(dt)) changed(before) else show()
    }

    /** A touch on a scroll of the desk: the open sheet goes to its place and that one comes; null is a blank one. */
    fun take(id: Int?): Boolean {
        if (!mayTake) return false
        val sheet = onTheSheet()
        if (!desk.take(id, sheet) { stage.picture(sheet) }) return false
        changed(DeskStep.OPEN)
        return true
    }

    /** The drawing goes off to its world. */
    fun depart(): Boolean {
        if (!mayEnter) return false
        away = true
        return true
    }

    /** The world could not be made: the drawing never left. */
    fun stayed() {
        away = false
    }

    /** A seal has struck the sheet; a second strike of the same seal moves its mark. */
    fun mark(mark: SealMark) {
        if (!revisit) marks = marks.filter { it.kind != mark.kind } + mark
    }

    /** A touch of the water bowl takes the last stroke off the paper. */
    fun wash(): Boolean {
        if (desk.step != DeskStep.OPEN || ended || away) return false
        washed = inkState.washLast() ?: return false
        if (inkState.strokes.isEmpty()) marks = emptyList()
        return true
    }

    /** The second seal was pressed: the sheet is finished. */
    fun end() {
        ended = true
    }

    /** The finished sheet is back: it takes the second seal's [mark] and stays until another scroll is taken. */
    fun hold(mark: SealMark) {
        if (!ended || desk.step != DeskStep.OPEN) return
        mark(mark)
        onStamped()
        lain = 0f
    }

    /** A touch or the pen on a finished sheet shows the way on; on a sheet still on its way it hurries it. */
    fun skip() {
        val before = desk.step
        if (before == DeskStep.OPEN) {
            if (ended) nudge = NUDGE_SEC
            return
        }
        if (desk.swift) return
        desk.skip()
        changed(before)
    }

    /** The pen came down on a sheet still on its way: it lies open at once, and the stroke goes on. */
    fun penDown() {
        if (step == DeskStep.OPEN || step == DeskStep.STAMPED) return
        val before = desk.step
        desk.hurry()
        if (desk.step != before) changed(before)
    }

    /** Once the story is there: a mark it was drawn over moves to where nothing is. */
    fun clearMarks(lines: List<InkStroke>) {
        marks = marks.map { it.copy(at = freeSpot(lines, listOf(it.at) + FIRST_MARK_PLACES)) }
    }

    /** The sheet is back from its world. */
    fun returned() {
        away = false
        show()
    }

    /** The visit's [lines], made for the sheet as it was at [revision], join it if it still lies open and unstamped. */
    fun tell(lines: List<InkStroke>, revision: Int) {
        if (desk.step == DeskStep.OPEN) onSheet.lay(lines, revision)
    }

    /** The sheet is off on another visit, without what the last one wrote on it. */
    fun dropStory() = onSheet.drop()

    private fun onTheSheet(): SheetKept {
        val lines = story
        return SheetKept(inkState.captureEntrySnapshot().strokes, lines, marks)
    }

    private fun changed(before: DeskStep) {
        val now = desk.step
        // Its picture was made before the desk moved: now there is nothing on the sheet.
        val leaves = before == DeskStep.STAMPED || (before == DeskStep.OPEN && now == DeskStep.ROLLING)
        if (leaves) {
            inkState.reset()
            marks = emptyList()
            ended = false
            revisit = false
            washed = null
            lain = -1f
            onSheet.drop()
        }
        if (now == DeskStep.OPENING) lay(desk.incoming?.kept ?: SheetKept())
        step = now
        shelf = desk.shelf
        show()
        stage.heard(before, now)
        stage.log("desk step=$now lying=${desk.keptScrolls.size} finished=${desk.keptScrolls.count { it.kept.sealed }}")
    }

    /** Puts [sheet] as it was on the paper, before it is unrolled. */
    private fun lay(sheet: SheetKept) {
        if (!sheet.blank) {
            inkState.restore(sheet.strokes)
            marks = sheet.marks
            ended = sheet.sealed
            revisit = sheet.sealed
            if (sheet.sealed) lain = 0f
            onSheet.lay(sheet.story, inkState.revision)
        }
        stage.picture(sheet)
    }

    private fun show() = stage.show(desk)

    companion object {
        const val BLANK = -1
    }
}
