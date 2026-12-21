package dev.inkweaver.app.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import dev.inkweaver.app.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::mainApp)
    }
}
