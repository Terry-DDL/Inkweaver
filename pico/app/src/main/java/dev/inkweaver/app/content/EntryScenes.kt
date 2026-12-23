package dev.inkweaver.app.content

import dev.inkweaver.app.ai.AiDesigner
import dev.inkweaver.app.ai.AiResult
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.paint.PreparedKitScene
import dev.inkweaver.app.paint.UploadTask
import dev.inkweaver.app.paint.WorldSceneController
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.isActive

/** Builds the worlds that a drawing leads to: the person's own, and the one the AI makes of it. Both use the seed of the drawing. */
internal class EntryScenes(private val worlds: WorldSceneController, private val designer: AiDesigner) {
    /** The AI's world when its answer is known already, otherwise the person's own. */
    suspend fun first(strokes: List<InkStroke>): PreparedKitScene? {
        val known = designer.remembered(StrokeToFormAdapter.toFormStrokes(strokes))
        return known?.let { completed(it, strokes) } ?: own(strokes)
    }

    suspend fun own(strokes: List<InkStroke>): PreparedKitScene? = worlds.prepareDrawingScene(strokes, cancel())

    suspend fun answer(strokes: List<InkStroke>): AiResult = designer.design(StrokeToFormAdapter.toFormStrokes(strokes))

    /** The second world of one entry. */
    fun second(strokes: List<InkStroke>) = object : SecondWorld<PreparedKitScene> {
        override suspend fun prepare(design: FormDesign) = completed(design, strokes)?.also { worlds.prepareNearGroundSafely(it) }
        override fun mount(scene: PreparedKitScene): ArrayDeque<UploadTask> = worlds.mountNext(scene)
        override fun commit() = worlds.commitNext()
        override fun drop() = worlds.dropNext()
        override fun free(scene: PreparedKitScene) = scene.recycleUnusedBitmaps()
    }

    private suspend fun completed(design: FormDesign, strokes: List<InkStroke>) =
        worlds.prepareDesignScene(design, StrokeToFormAdapter.computeDrawingSeed(strokes), cancel())

    private suspend fun cancel(): CancelCheck = coroutineContext.let { c -> CancelCheck { !c.isActive } }
}
