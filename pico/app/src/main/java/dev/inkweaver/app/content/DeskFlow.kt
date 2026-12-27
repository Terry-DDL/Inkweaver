package dev.inkweaver.app.content

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos

private const val TAG = "InkweaverFreeInk"
/** The story writes itself for four seconds, and the finished sheet then stays open for six. */
private const val HOLD_SEC = 10f

/** Joins the [ScrollDesk] to the sheet the person draws on, the desk in the room and the scroll in flight. */
internal class DeskFlow(
    private val inkState: FreeInkState,
    private val prop: PaperDeskProp,
    private val proxy: PaperProxyOverlay,
    private val brushes: InkPaperBrushes,
    private val bounds: () -> CanvasPanelBounds,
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
    /** The stroke that was washed off last, to be seen running away. */
    var washed by mutableStateOf<InkStroke?>(null)
        private set
    private var holdLeft = 0f
    private val onSheet = StoryOnSheet(inkState)
    /** Strokes that draw themselves in round the person's own lines once the sheet has come back. */
    val story: List<InkStroke> get() = onSheet.lines

    /** The sheet itself is there to be seen and touched. */
    val sheetThere: Boolean get() = step == DeskStep.OPEN || step == DeskStep.STAMPED

    /** When the desk stands in the room: the first blank scroll. */
    fun start() {
        proxy.uploadSnapshot(brushes, emptyList(), bounds())
        show()
    }

    /** Moves whatever is under way; runs as long as the stage. */
    suspend fun run() {
        var last = 0L
        while (true) {
            val now = withFrameNanos { it }
            val dt = if (last == 0L) 0f else (now - last) / 1e9f
            last = now
            if (holdLeft > 0f) {
                holdLeft -= dt.coerceAtMost(0.05f)
                if (holdLeft <= 0f) roll()
            }
            if (desk.step == DeskStep.OPEN) continue
            val before = desk.step
            if (desk.tick(dt)) changed(before) else show()
        }
    }

    /** A seal has struck the sheet; a second strike of the same seal moves its mark. */
    fun mark(mark: SealMark) {
        marks = marks.filter { it.kind != mark.kind } + mark
    }

    /** A touch of the water bowl takes the last stroke off the paper. */
    fun wash(): Boolean {
        if (desk.step != DeskStep.OPEN || ended) return false
        washed = inkState.washLast() ?: return false
        if (inkState.strokes.isEmpty()) marks = emptyList()
        return true
    }

    /** The second seal was pressed: the sheet is finished. */
    fun end() {
        ended = true
    }

    /** The finished sheet is back: it takes the second seal's [mark], stays open and then goes. */
    fun hold(mark: SealMark) {
        if (!ended || desk.step != DeskStep.OPEN) return
        mark(mark)
        onStamped()
        holdLeft = HOLD_SEC
    }

    /** A person in a hurry touches: the finished sheet rolls up, or on to the next open sheet. */
    fun skip() {
        val before = desk.step
        if (before == DeskStep.OPEN) {
            if (holdLeft > 0f) roll()
            return
        }
        desk.skip()
        changed(before)
    }

    /** The pen came down on a sheet still on its way: it lies open at once, and the stroke goes on. */
    fun penDown() {
        if (step != DeskStep.OPEN && step != DeskStep.STAMPED) skip()
    }

    /** Once the story is there: a mark it was drawn over moves to where nothing is. */
    fun clearMarks(lines: List<InkStroke>) {
        marks = marks.map { it.copy(at = freeSpot(lines, listOf(it.at) + FIRST_MARK_PLACES)) }
    }

    private fun roll() {
        holdLeft = 0f
        if (!desk.stamp { picture(inkState.strokes) }) return
        changed(DeskStep.OPEN)
    }

    /** The sheet is back from its world. */
    fun returned() = show()

    /** The visit's [lines], made for the sheet as it was at [revision], join it if it still lies open and unstamped. */
    fun tell(lines: List<InkStroke>, revision: Int) {
        if (desk.step == DeskStep.OPEN) onSheet.lay(lines, revision)
    }

    /** The sheet is off on another visit, without what the last one wrote on it. */
    fun dropStory() = onSheet.drop()

    /** The sheet as it is now, as the picture that is rolled up; false, and the old one kept, if that fails. */
    private fun picture(strokes: List<InkStroke>): Boolean =
        runCatching { proxy.uploadSnapshot(brushes, strokes, bounds(), story, marks) }
            .onFailure { Log.w(TAG, "desk picture failed: $it") }
            .isSuccess

    private fun changed(before: DeskStep) {
        val now = desk.step
        // Its picture was made before the desk moved: now there is nothing on the sheet.
        val leaves = before == DeskStep.STAMPED || (before == DeskStep.OPEN && now == DeskStep.ROLLING)
        if (leaves) {
            inkState.reset()
            marks = emptyList()
            ended = false
            washed = null
            holdLeft = 0f
            onSheet.drop()
        }
        if (now == DeskStep.OPENING) picture(emptyList())
        step = now
        show()
        Log.i(TAG, "desk step=$now finished=${desk.finished}")
    }

    private fun show() {
        val pose = desk.pose()
        prop.show(desk.step, pose, desk.finished)
        proxy.showRolled(pose?.open ?: -1f)
    }
}
