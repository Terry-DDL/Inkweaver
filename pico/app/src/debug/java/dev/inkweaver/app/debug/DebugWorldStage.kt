package dev.inkweaver.app.debug

import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.pico.spatial.ui.foundation.content.SpatialView
import dev.inkweaver.app.content.InkStroke
import dev.inkweaver.app.content.PaperPoint
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.WorldSceneController
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val TAG = "InkweaverDebugWorld"

@Composable
fun DebugWorldStage() {
    val context = LocalContext.current
    val design = DebugWorldActivity.designName
    val drawing = DebugWorldActivity.drawingName
    val orbitDeg = DebugWorldActivity.orbitDeg
    val stressCycles = DebugWorldActivity.stressCycles
    val rev = DebugWorldActivity.launchRevision

    val controller = remember { WorldSceneController() }
    var mounted by remember { mutableStateOf(false) }
    var viewAttached by remember { mutableStateOf(false) }
    var bloomProgress by remember { mutableFloatStateOf(1f) }

    LaunchedEffect(rev) {
        mounted = false
        bloomProgress = 1f
        val startMs = SystemClock.elapsedRealtime()
        val worldAssets = controller.prepareWorldAssets(context)
        val worldQ = controller.buildWorldUploadQueue(worldAssets)
        var maxMs = 0L
        var slowest = "none"
        while (worldQ.isNotEmpty()) {
            withFrameNanos { }
            val (nm, ns) = PaintedBatchRenderer.drainQueueStep(worldQ, budgetMs = 18L, maxMs, slowest)
            maxMs = nm
            slowest = ns
        }

        if (stressCycles > 0) {
            val testStrokes = sampleDrawingStrokes(drawing ?: "animal")
            for (cycle in 1..stressCycles) {
                val cStart = SystemClock.elapsedRealtime()
                val prep = controller.prepareInflatedDrawing(testStrokes)
                var cMax = 0L
                var cSlow = "none"
                if (prep != null) {
                    val q = controller.beginSwapSculpture(prep)
                    while (q.isNotEmpty()) {
                        withFrameNanos { }
                        val (nm, ns) = PaintedBatchRenderer.drainQueueStep(q, budgetMs = 18L, cMax, cSlow)
                        cMax = nm
                        cSlow = ns
                    }
                }
                controller.setWorldVisible(true, 1f)
                controller.applyBloomProgress(1f)
                withFrameNanos { }
                val solidMs = SystemClock.elapsedRealtime() - cStart
                controller.releaseSculpture()
                controller.setWorldVisible(false, 0.04f)
                System.gc()
                withFrameNanos { }
                val heapMb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024L * 1024L)
                Log.i(TAG, "stress_cycle=$cycle/$stressCycles enter_to_solid_ms=$solidMs max_main_block_ms=$cMax slowest=$cSlow used_heap_mb=$heapMb")
            }
            Log.i(TAG, "stress_complete cycles=$stressCycles")
            return@LaunchedEffect
        }

        val sculpAssets = when {
            !design.isNullOrBlank() -> {
                val json = context.assets.open("form/design-$design.json").bufferedReader().use { it.readText() }
                when (val parsed = DesignParser.parse(json)) {
                    is DesignResult.Success -> controller.prepareDesign(parsed.design)
                    is DesignResult.Failure -> {
                        Log.e(TAG, "Failed to parse design-$design.json: ${parsed.reason}")
                        null
                    }
                }
            }
            !drawing.isNullOrBlank() -> {
                controller.prepareInflatedDrawing(sampleDrawingStrokes(drawing))
            }
            else -> controller.prepareInflatedDrawing(sampleDrawingStrokes("animal"))
        }

        if (sculpAssets != null && sculpAssets.models.isNotEmpty()) {
            val sq = controller.beginSwapSculpture(sculpAssets)
            while (sq.isNotEmpty()) {
                withFrameNanos { }
                val (nm, ns) = PaintedBatchRenderer.drainQueueStep(sq, budgetMs = 18L, maxMs, slowest)
                maxMs = nm
                slowest = ns
            }
        }
        while (!viewAttached) {
            withFrameNanos { }
        }
        controller.setWorldVisible(true, 1f)
        controller.setOrbitAroundSculptureDegrees(orbitDeg)
        controller.applyBloomProgress(1f)
        mounted = true
        val totalMs = SystemClock.elapsedRealtime() - startMs
        Log.i(
            TAG,
            "debug_mounted design=$design drawing=$drawing orbit_deg=$orbitDeg " +
                "sculp_tris=${controller.currentSculptureTris} world_tris=${controller.steadyWorldTris} " +
                "steady_tris=${controller.totalSteadyTris} peak_bloom_tris=${controller.totalPeakBloomTris} " +
                "max_main_block_ms=$maxMs slowest=$slowest cold_start_ms=$totalMs",
        )
    }

    DisposableEffect(Unit) {
        onDispose { controller.release() }
    }

    SpatialView(
        modifier = Modifier.fillMaxSize(),
        initial = { content, _ ->
            content.addEntity(controller.rootEntity)
            viewAttached = true
        },
        update = { _, _ ->
            if (mounted) {
                controller.applyBloomProgress(bloomProgress)
            }
        },
    )
}

/** Deterministic canonical paper strokes for the 5 IW-11A verification drawings. */
internal fun sampleDrawingStrokes(kind: String): List<InkStroke> {
    var nextId = 1L
    fun stroke(vararg pts: Pair<Float, Float>) = InkStroke(nextId++, pts.map { PaperPoint(it.first, it.second) })
    fun oval(cx: Float, cy: Float, rx: Float, ry: Float, n: Int = 20): InkStroke {
        val pts = (0..n).map { i ->
            val a = (i.toFloat() / n) * 2f * PI.toFloat()
            PaperPoint(cx + cos(a) * rx, cy + sin(a) * ry)
        }
        return InkStroke(nextId++, pts)
    }

    return when (kind) {
        "fish" -> listOf(
            // Body ellipse
            oval(-0.04f, 0.0f, 0.24f, 0.11f, 24),
            // Tail fin
            stroke(0.19f to 0.0f, 0.34f to 0.12f, 0.31f to 0.0f, 0.34f to -0.12f, 0.19f to 0.0f),
            // Dorsal fin
            stroke(-0.05f to 0.10f, 0.05f to 0.19f, 0.12f to 0.09f),
            // Eye
            stroke(-0.18f to 0.03f, -0.17f to 0.035f),
            // Gill arc
            stroke(-0.11f to 0.05f, -0.09f to 0.0f, -0.11f to -0.05f),
        )
        "house" -> listOf(
            // Rolling hill behind house
            stroke(-0.42f to -0.12f, -0.25f to 0.02f, -0.08f to 0.04f, 0.08f to -0.04f, 0.42f to -0.14f),
            // House walls
            stroke(0.02f to -0.14f, 0.02f to 0.06f, 0.28f to 0.06f, 0.28f to -0.14f, 0.02f to -0.14f),
            // Pitched roof
            stroke(-0.03f to 0.06f, 0.15f to 0.20f, 0.33f to 0.06f),
            // Door
            stroke(0.12f to -0.14f, 0.12f to -0.04f, 0.18f to -0.04f, 0.18f to -0.14f),
            // Window
            stroke(0.21f to -0.01f, 0.25f to -0.01f, 0.25f to 0.03f, 0.21f to 0.03f, 0.21f to -0.01f),
        )
        "flower" -> {
            val petals = (0 until 6).map { k ->
                val a = k * (PI.toFloat() / 3f)
                oval(cos(a) * 0.11f, 0.08f + sin(a) * 0.11f, 0.065f, 0.05f, 14)
            }
            petals + listOf(
                oval(0.0f, 0.08f, 0.05f, 0.05f, 12),
                // Stem + leaf
                stroke(0.0f to 0.03f, 0.01f to -0.10f, -0.01f to -0.22f),
                stroke(0.0f to -0.11f, 0.11f to -0.06f, 0.14f to -0.13f, 0.0f to -0.13f),
            )
        }
        "scribble" -> listOf(
            stroke(
                -0.28f to -0.08f, -0.18f to 0.15f, -0.05f to -0.14f,
                0.08f to 0.18f, 0.16f to -0.12f, 0.28f to 0.11f,
                0.18f to 0.02f, -0.06f to 0.05f, -0.22f to -0.02f,
            ),
            oval(0.02f, 0.0f, 0.12f, 0.09f, 16),
        )
        else -> listOf( // "animal"
            // Rounded body
            oval(0.02f, 0.0f, 0.20f, 0.10f, 22),
            // Head
            oval(-0.20f, 0.10f, 0.09f, 0.075f, 18),
            // Ears
            stroke(-0.24f to 0.16f, -0.22f to 0.24f, -0.18f to 0.17f),
            stroke(-0.17f to 0.16f, -0.14f to 0.23f, -0.12f to 0.15f),
            // Legs
            stroke(-0.10f to -0.07f, -0.11f to -0.22f),
            stroke(-0.04f to -0.08f, -0.03f to -0.22f),
            stroke(0.11f to -0.07f, 0.10f to -0.22f),
            stroke(0.17f to -0.06f, 0.19f to -0.22f),
            // Tail
            stroke(0.21f to 0.04f, 0.30f to 0.13f, 0.33f to 0.08f),
            // Eye dot
            stroke(-0.23f to 0.12f, -0.225f to 0.12f),
        )
    }
}
