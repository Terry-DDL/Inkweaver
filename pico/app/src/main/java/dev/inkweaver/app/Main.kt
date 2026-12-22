package dev.inkweaver.app

import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultStage
import com.pico.spatial.ui.foundation.dsl.Immersion
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.Stage
import dev.inkweaver.app.content.HomeStage
import dev.inkweaver.app.lookgate.BlueGreenLookStage
import dev.inkweaver.app.platform.BlueGreenLookActivity

fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        DefaultStage {
            PicoTheme {
                HomeStage()
            }
        }
        Stage(
            id = "BlueGreenLookGate",
            immersion = Immersion(100, 100, 100),
            targetActivity = BlueGreenLookActivity::class.java,
        ) {
            PicoTheme {
                BlueGreenLookStage()
            }
        }
    }

