package dev.inkweaver.app.ai

import android.content.Context
import dev.inkweaver.app.R
import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Either a design, or the reason why the person's own inflated drawing stays. */
sealed class AiResult {
    class Designed(val design: FormDesign) : AiResult()
    class Unavailable(val reason: Reason) : AiResult()

    enum class Reason {
        /** Nothing usable is drawn. */
        EMPTY,

        /** No service, no connection, or the service itself failed. */
        OFFLINE,
        TOO_SLOW,

        /** The AI answered, but not with a design. */
        REFUSED,

        /** The design is broken, too large or has nothing to build. */
        UNUSABLE,
    }
}

/**
 * Asks the AI to complete a drawing. Keep one instance for as long as the stage lives, because it remembers
 * the latest designs. Safe to call from any thread. Every failure is an [AiResult]; only cancelling throws.
 */
class AiDesigner(
    private val client: BridgeClient,
    private val picture: (List<FloatArray>) -> ByteArray = DrawingPicture::png,
    private val limitMs: Long = LIMIT_MS,
    private val retryDelayMs: Long = 1_000,
) {
    private val memory = DesignMemory()
    private val oneAtATime = Mutex()

    /** @param strokes the same sheet strokes that `FormEngine.inflate` takes. */
    suspend fun design(strokes: List<FloatArray>): AiResult = withContext(Dispatchers.Default) {
        val lines = PictureFrame.lines(strokes) ?: return@withContext unavailable(AiResult.Reason.EMPTY)
        val png = picture(lines)
        val key = memory.key(png)
        memory[key]?.let { return@withContext AiResult.Designed(it) }
        if (!client.configured) return@withContext unavailable(AiResult.Reason.OFFLINE)
        withTimeoutOrNull(limitMs) {
            oneAtATime.withLock {
                // The same drawing may have been answered while this call was waiting.
                memory[key]?.let { AiResult.Designed(it) } ?: ask(png).also {
                    if (it is AiResult.Designed) memory[key] = it.design
                }
            }
        } ?: unavailable(AiResult.Reason.TOO_SLOW)
    }

    /** The design that [design] would answer from memory, or null. It never asks. */
    suspend fun remembered(strokes: List<FloatArray>): FormDesign? = withContext(Dispatchers.Default) {
        PictureFrame.lines(strokes)?.let { memory[memory.key(picture(it))] }
    }

    private suspend fun ask(png: ByteArray): AiResult {
        var reply = client.ask(png)
        if (reply is BridgeReply.NotReached) {
            delay(retryDelayMs)
            reply = client.ask(png)
        }
        return when (reply) {
            is BridgeReply.Answer -> read(reply.text)
            is BridgeReply.Failed -> unavailable(reply.reason)
            BridgeReply.NotReached -> unavailable(AiResult.Reason.OFFLINE)
        }
    }

    private fun read(text: String): AiResult = when (val parsed = DesignParser.parse(text)) {
        // A world with nobody in it is no answer to a drawing, unless the drawing is a landscape.
        is DesignResult.Success -> if (parsed.design.isEmptyOfLife()) unavailable(AiResult.Reason.UNUSABLE) else AiResult.Designed(parsed.design)
        is DesignResult.Failure -> unavailable(
            if (parsed.reason == DesignResult.Reason.NO_JSON) AiResult.Reason.REFUSED else AiResult.Reason.UNUSABLE,
        )
    }

    private fun FormDesign.isEmptyOfLife() =
        kind != DesignKind.LANDSCAPE && parts.none { !(it is Ball && it.cut) } && details.isEmpty() && others.isEmpty()

    private fun unavailable(reason: AiResult.Reason) = AiResult.Unavailable(reason)

    companion object {
        /** A rich answer may take over a minute. After this the being made on the device takes its place. */
        const val LIMIT_MS = 120_000L

        /** Uses the service address of this build. */
        fun of(context: Context) = AiDesigner(BridgeClient(context.getString(R.string.ai_bridge_url)))
    }
}
