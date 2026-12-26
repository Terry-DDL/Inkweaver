package dev.inkweaver.app.content

import dev.inkweaver.app.ai.AiDesigner
import dev.inkweaver.app.ai.AiResult
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.LocalDesign
import dev.inkweaver.app.paint.PreparedKitScene
import dev.inkweaver.app.paint.UploadTask
import dev.inkweaver.app.paint.deliverOrRecycle
import dev.inkweaver.app.paint.WorldSceneController
import dev.inkweaver.app.sound.SoundPlan
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Builds the worlds that a drawing leads to: the person's own, and the one the AI makes of it. Both use the seed of the drawing. */
internal class EntryScenes(
    private val worlds: WorldSceneController,
    private val designer: AiDesigner,
    private val onWorldCommitted: (SoundPlan) -> Unit = {},
) {
    /** The AI's world when its answer is known already, otherwise the person's own world to wait in, with nobody in it yet. */
    suspend fun first(strokes: List<InkStroke>): PreparedKitScene? {
        val known = designer.remembered(StrokeToFormAdapter.toFormStrokes(strokes))
        return known?.let { completed(it, strokes) } ?: worlds.prepareDrawingScene(strokes, cancel(), body = false)
    }

    suspend fun own(strokes: List<InkStroke>): PreparedKitScene? = worlds.prepareDrawingScene(strokes, cancel())

    suspend fun answer(strokes: List<InkStroke>): AiResult = designer.design(StrokeToFormAdapter.toFormStrokes(strokes))

    /** The being that the device makes from the strokes alone, for every day on which the AI gives none. */
    suspend fun local(strokes: List<InkStroke>): FormDesign? = cancel().let { check ->
        withContext(Dispatchers.Default) {
            LocalDesign.of(StrokeToFormAdapter.toFormStrokes(strokes), StrokeToFormAdapter.computeDrawingSeed(strokes), check)?.design
        }
    }

    /** The second world of one entry. */
    fun second(strokes: List<InkStroke>) = object : SecondWorld<PreparedKitScene> {
        private var mounted: PreparedKitScene? = null
        override suspend fun prepare(design: FormDesign): PreparedKitScene? {
            var built: PreparedKitScene? = null
            return deliverOrRecycle({ built?.recycleUnusedBitmaps() }) {
                completed(design, strokes)?.also { built = it; worlds.prepareNearGroundSafely(it) }
            }
        }
        override fun mount(scene: PreparedKitScene): ArrayDeque<UploadTask> {
            mounted = scene
            return worlds.mountNext(scene)
        }
        override fun commit() {
            worlds.commitNext()
            mounted?.let { onWorldCommitted(it.soundPlan) }
            mounted = null
        }
        override fun drop() {
            mounted = null
            worlds.dropNext()
        }
        override fun free(scene: PreparedKitScene) = scene.recycleUnusedBitmaps()
    }

    private suspend fun completed(design: FormDesign, strokes: List<InkStroke>) =
        worlds.prepareDesignScene(design, StrokeToFormAdapter.computeDrawingSeed(strokes), cancel())

    private suspend fun cancel(): CancelCheck = coroutineContext.let { c -> CancelCheck { !c.isActive } }
}
