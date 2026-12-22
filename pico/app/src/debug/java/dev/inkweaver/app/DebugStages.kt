package dev.inkweaver.app

import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.Stage
import dev.inkweaver.app.debug.DebugWorldStage

internal fun registerDebugStages(scope: SpatialAppScope) {
    scope.Stage("DebugWorldStage") {
        PicoTheme {
            DebugWorldStage()
        }
    }
}
