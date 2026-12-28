package dev.inkweaver.app.content

import android.util.Log
import dev.inkweaver.app.ai.AiDesigner
import dev.inkweaver.app.ai.AiResult
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.LocalDesign
import dev.inkweaver.app.paint.PreparedKitScene
import dev.inkweaver.app.paint.UploadTask
import dev.inkweaver.app.paint.deliverOrRecycle
import dev.inkweaver.app.paint.WorldSceneController
import dev.inkweaver.app.paint.RecyclableScene
import dev.inkweaver.app.paint.runWorldBuildSafely
import dev.inkweaver.app.sound.SoundPlan
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** A scene that belongs to somebody from the moment it is built, also while nobody has come to take it. */
internal class Owned<S : RecyclableScene> {
    var scene: S? = null

    /** Run it on the thread of [free]. */
    fun CoroutineScope.build(block: suspend () -> S?): Deferred<S?> = async { block()?.also { scene = it } }

    fun free() {
        scene?.recycleUnusedBitmaps()
        scene = null
    }
}

/** Builds the worlds that a drawing leads to: the person's own, and the one the AI makes of it. Both use the seed of the drawing. */
internal class EntryScenes(
    private val worlds: WorldSceneController,
    private val designer: AiDesigner,
    private val onWorldCommitted: (SoundPlan) -> Unit = {},
) {
    /** The AI's world when its answer is known already, otherwise the person's own world, the drawn being in it. */
    suspend fun first(strokes: List<InkStroke>): PreparedKitScene? {
        val known = designer.remembered(StrokeToFormAdapter.toFormStrokes(strokes))
        // A remembered design that cannot be built is asked for like a new drawing, and so ends in the person's own version.
        return known?.let { answered(it, strokes, "remembered") } ?: own(strokes)
    }

    /** The world of an answer, or null when it cannot be built. */
    suspend fun answered(design: FormDesign, strokes: List<InkStroke>, stage: String = "answered"): PreparedKitScene? =
        runWorldBuildSafely(stage, { Log.w("InkweaverFreeInk", it) }) { completed(design, strokes) }

    suspend fun own(strokes: List<InkStroke>): PreparedKitScene? = worlds.prepareDrawingScene(strokes, cancel())

    suspend fun answer(strokes: List<InkStroke>): AiResult = designer.design(StrokeToFormAdapter.toFormStrokes(strokes))

    /** The answer the app still has for [strokes]; never a call, which costs money. */
    suspend fun kept(strokes: List<InkStroke>): AiResult =
        designer.remembered(StrokeToFormAdapter.toFormStrokes(strokes))?.let { AiResult.Designed(it) }
            ?: AiResult.Unavailable(AiResult.Reason.OFFLINE)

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
        override suspend fun prepareOwn(): PreparedKitScene? {
            var built: PreparedKitScene? = null
            return deliverOrRecycle({ built?.recycleUnusedBitmaps() }) {
                own(strokes)?.also { built = it; worlds.prepareNearGroundSafely(it) }
            }
        }
    }

    private suspend fun completed(design: FormDesign, strokes: List<InkStroke>) =
        worlds.prepareDesignScene(design, StrokeToFormAdapter.computeDrawingSeed(strokes), cancel())

    private suspend fun cancel(): CancelCheck = coroutineContext.let { c -> CancelCheck { !c.isActive } }
}
