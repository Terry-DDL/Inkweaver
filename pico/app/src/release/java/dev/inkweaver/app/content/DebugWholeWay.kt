package dev.inkweaver.app.content

import androidx.compose.runtime.Composable
import dev.inkweaver.app.paint.WorldSceneController
import dev.inkweaver.app.sound.WorldSound

private val NO_HEAD_OVERRIDE: () -> FloatArray? = { null }

internal fun logDebugSealPlacement(cxDp: Float, cyDp: Float, panelW: Float, panelH: Float) = Unit

@Composable
@Suppress("UNUSED_PARAMETER")
internal fun rememberDebugWholeWay(
    inkState: FreeInkState,
    isEntered: Boolean,
    sharedReady: Boolean,
    moverTimeSec: () -> Float,
    worldSound: WorldSound,
    worldController: WorldSceneController,
    isAiReady: () -> Boolean,
    rawHmdHead: () -> FloatArray?,
    hmdStatus: () -> String,
    onEnter: () -> Unit,
    onReturn: () -> Unit,
    onDesk: (String) -> Unit,
): () -> FloatArray? = NO_HEAD_OVERRIDE
