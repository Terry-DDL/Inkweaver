package dev.inkweaver.app.content

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos

private const val TAG = "InkweaverFreeInk"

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
    var seal by mutableStateOf(SheetSeal())
        private set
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
            if (desk.step == DeskStep.OPEN) continue
            val before = desk.step
            if (desk.tick(dt)) changed(before) else show()
        }
    }

    fun takeSeal() {
        if (desk.step != DeskStep.OPEN || seal.at != null) return
        seal = seal.touched(SystemClock.uptimeMillis())
        show()
        Log.i(TAG, "desk seal taken=${seal.taken}")
    }

    fun stamp(at: PaperSpot) {
        if (desk.step != DeskStep.OPEN || !canEnterWorld(inkState.strokes)) return
        if (!desk.stamp { picture(inkState.strokes, at) }) return
        seal = SheetSeal(at = at)
        onStamped()
        changed(DeskStep.OPEN)
    }

    /** A person in a hurry touches: on to the next open sheet. */
    fun skip() {
        val before = desk.step
        if (before == DeskStep.OPEN) return
        desk.skip()
        changed(before)
    }

    /** The sheet is back from its world. */
    fun returned() {
        seal = SheetSeal()
        show()
    }

    /** The visit's [lines], made for the sheet as it was at [revision], join it if it still lies open and unstamped. */
    fun tell(lines: List<InkStroke>, revision: Int) {
        if (desk.step == DeskStep.OPEN && seal.at == null) onSheet.lay(lines, revision)
    }

    /** The sheet is off on another visit, without what the last one wrote on it. */
    fun dropStory() = onSheet.drop()

    /** "New drawing": the sheet goes away as it is. An empty one stays. */
    fun putAway() {
        if (inkState.strokes.isEmpty() || !desk.putAway { picture(inkState.strokes, seal.at) }) return
        changed(DeskStep.OPEN)
    }

    /** The sheet as it is now, as the picture that is rolled up; false, and the old one kept, if that fails. */
    private fun picture(strokes: List<InkStroke>, stamp: PaperSpot?): Boolean =
        runCatching { proxy.uploadSnapshot(brushes, strokes, bounds(), story, stamp) }
            .onFailure { Log.w(TAG, "desk picture failed: $it") }
            .isSuccess

    private fun changed(before: DeskStep) {
        val now = desk.step
        // Its picture was made before the desk moved: now there is nothing on the sheet.
        val leaves = before == DeskStep.STAMPED || (before == DeskStep.OPEN && now == DeskStep.ROLLING)
        if (leaves) {
            inkState.reset()
            seal = SheetSeal()
            onSheet.drop()
        }
        if (now == DeskStep.OPENING) picture(emptyList(), null)
        step = now
        show()
        Log.i(TAG, "desk step=$now finished=${desk.finished}")
    }

    private fun show() {
        val pose = desk.pose()
        prop.show(desk.step, pose, desk.finished, seal.taken)
        proxy.showRolled(pose?.open ?: -1f)
    }
}
