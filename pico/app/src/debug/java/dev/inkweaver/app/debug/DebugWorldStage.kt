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
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.content.SpatialView
import dev.inkweaver.app.content.InkStroke
import dev.inkweaver.app.content.PaperPoint
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Nature
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Temper
import dev.inkweaver.app.form.Scatter
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.PreparedKitScene
import dev.inkweaver.app.paint.WorldSceneController
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private const val TAG = "InkweaverDebugWorld"
private const val EYE = 1.6f

@Composable
fun DebugWorldStage() {
    val context = LocalContext.current
    val design = DebugWorldActivity.designName
    val designFile = DebugWorldActivity.designFile
    val drawing = DebugWorldActivity.drawingName
    val moodOv = DebugWorldActivity.moodOverride
    val groundOv = DebugWorldActivity.groundOverride
    val lightOv = DebugWorldActivity.lightOverride
    val orbitDeg = DebugWorldActivity.orbitDeg
    val setting = Setting.entries.firstOrNull { it.name.equals(DebugWorldActivity.settingOverride, ignoreCase = true) } ?: Setting.LAND
    val pitchDeg = DebugWorldActivity.pitchDeg
    val lookAway = DebugWorldActivity.lookAway
    val inkOnly = DebugWorldActivity.inkOnly
    val stressCycles = DebugWorldActivity.stressCycles
    val enterBench = DebugWorldActivity.enterBench
    val rev = DebugWorldActivity.launchRevision

    val controller = remember { WorldSceneController() }
    var viewAttached by remember { mutableStateOf(false) }
    var mounted by remember { mutableStateOf(false) }
    var moverTime by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(rev) {
        mounted = false
        moverTime = 0f
        val startMs = SystemClock.elapsedRealtime()
        val sharedAssets = controller.prepareSharedAssets(context)
        val sharedPrepMs = SystemClock.elapsedRealtime() - startMs
        val sq = controller.buildSharedUploadQueue(sharedAssets)
        var maxMs = 0L
        var slowest = "none"
        var sDrainMs = 0L
        val sSlow = ArrayList<String>()
        val sUpStart = SystemClock.elapsedRealtime()
        while (sq.isNotEmpty()) {
            withFrameNanos { }
            val (nm, ns) = PaintedBatchRenderer.drainQueueStep(sq, budgetMs = 18L, maxMs, slowest) { name, dt ->
                sDrainMs += dt
                if (dt > 30L) sSlow += "$name:$dt"
            }
            maxMs = nm
            slowest = ns
        }
        val sharedUpMs = SystemClock.elapsedRealtime() - sUpStart
        Log.i(TAG, "shared_timing prep_ms=$sharedPrepMs upload_ms=$sharedUpMs drain_ms=$sDrainMs frame_wait_ms=${sharedUpMs - sDrainMs} max_ms=$maxMs slowest=$slowest slow=[${sSlow.joinToString(",")}]")
        while (!viewAttached) {
            withFrameNanos { }
        }

        val hasEnvOverride = !moodOv.isNullOrBlank() || !groundOv.isNullOrBlank() || !lightOv.isNullOrBlank()
        val buildScene: suspend () -> PreparedKitScene? = { when {
            !design.isNullOrBlank() || !designFile.isNullOrBlank() -> {
                val json = if (!designFile.isNullOrBlank()) {
                    java.io.File(context.getExternalFilesDir(null), designFile).readText()
                } else {
                    context.assets.open("form/design-$design.json").bufferedReader().use { it.readText() }
                }
                when (val parsed = DesignParser.parse(json)) {
                    is DesignResult.Success -> {
                        // One switch per temper (IW-30): force the living subject's temper for a debug run.
                        val temper = Temper.entries.firstOrNull { it.name.equals(DebugWorldActivity.temperOverride, ignoreCase = true) }
                        val base = if (temper == null) parsed.design else FormDesign(
                            parsed.design.name, parsed.design.story, parsed.design.kind, parsed.design.viewDistance,
                            parsed.design.skin, parsed.design.parts, parsed.design.details, parsed.design.world,
                            Nature(temper, parsed.design.nature.voice, parsed.design.nature.gait),
                            parsed.design.life, parsed.design.declaredLegs,
                        )
                        val composeOv = DebugWorldActivity.composeOverride
                        val overridden = if (hasEnvOverride || composeOv != null) {
                            val mood = Mood.entries.firstOrNull { it.name.equals(moodOv, ignoreCase = true) } ?: base.world.mood
                            val ground = Ground.entries.firstOrNull { it.name.equals(groundOv, ignoreCase = true) } ?: base.world.ground
                            val light = SkyLight.entries.firstOrNull { it.name.equals(lightOv, ignoreCase = true) } ?: base.world.light
                            val ridge = if (ground == Ground.SAND) Ridge.DUNES else base.world.ridge
                            val worldPlan = WorldPlan(
                                mood = mood,
                                ground = ground,
                                ridge = ridge,
                                light = light,
                                scatter = base.world.scatter,
                                place = base.world.place,
                                setting = base.world.setting,
                                space = composeOv ?: base.world.space,
                                landmark = base.world.landmark,
                            )
                            FormDesign(
                                name = base.name,
                                story = base.story,
                                kind = base.kind,
                                viewDistance = base.viewDistance,
                                skin = base.skin,
                                parts = base.parts,
                                details = base.details,
                                world = worldPlan,
                                nature = base.nature,
                                life = base.life,
                                declaredLegs = base.declaredLegs,
                            )
                        } else base
                        controller.prepareDesignScene(overridden, seed = 101L)
                    }
                    is DesignResult.Failure -> {
                        Log.e(TAG, "Failed to parse design-$design.json: ${parsed.reason}")
                        null
                    }
                }
            }
            hasEnvOverride -> {
                val mood = Mood.entries.firstOrNull { it.name.equals(moodOv, ignoreCase = true) } ?: Mood.DAWN
                val ground = Ground.entries.firstOrNull { it.name.equals(groundOv, ignoreCase = true) } ?: Ground.WATER
                val light = SkyLight.entries.firstOrNull { it.name.equals(lightOv, ignoreCase = true) }
                    ?: if (mood == Mood.NIGHT) SkyLight.MOON else SkyLight.SUN
                val testDesign = FormDesign(
                    name = "Preview",
                    story = "",
                    kind = DesignKind.LANDSCAPE,
                    viewDistance = null,
                    skin = Skin(SkinPattern.NONE, 0xEFE4CF, 0x2A2220, 0f),
                    parts = emptyList(),
                    details = emptyList(),
                    world = WorldPlan(
                        mood = mood,
                        ground = ground,
                        ridge = if (ground == Ground.SAND) Ridge.DUNES else Ridge.PEAKS,
                        light = light,
                        scatter = listOf(Scatter(WorldKind.PINE, 6), Scatter(WorldKind.ROCK, 6), Scatter(WorldKind.CRANE, 4)),
                        place = emptyList(),
                        space = DebugWorldActivity.composeOverride,
                    ),
                )
                controller.prepareDesignScene(testDesign, seed = 42L)
            }
            !drawing.isNullOrBlank() -> controller.prepareDrawingScene(sampleDrawingStrokes(drawing), setting = setting)
            else -> controller.prepareDrawingScene(sampleDrawingStrokes("animal"), setting = setting)
        } }

        if (enterBench) {
            // Alternate land and sea inside each run so sky and ground upload fresh like a first Enter from the default DAWN/WATER environment.
            for (builtAhead in listOf(true, false)) {
                for (run in 1..3) {
                    for (c in listOf("land", "carp")) {
                        val json = context.assets.open("form/design-$c.json").bufferedReader().use { it.readText() }
                        val parsed = (DesignParser.parse(json) as DesignResult.Success).design
                        var prePrepared: PreparedKitScene? = null
                        var preNearMs = 0L
                        if (builtAhead) {
                            prePrepared = controller.prepareDesignScene(parsed, seed = 101L)
                            if (prePrepared != null) {
                                val tN = SystemClock.elapsedRealtime()
                                controller.prepareNearGround(prePrepared)
                                preNearMs = SystemClock.elapsedRealtime() - tN
                            }
                            repeat(10) { withFrameNanos { } }
                        }
                        val enterStart = SystemClock.elapsedRealtime()
                        val prep = prePrepared ?: controller.prepareDesignScene(parsed, seed = 101L)
                        var cMax = 0L; var cSlow = "none"; var cDrain = 0L; var cFrames = 0
                        val slowList = ArrayList<String>()
                        val allTasks = ArrayList<Pair<String, Long>>()
                        val upStart = SystemClock.elapsedRealtime()
                        if (prep != null) {
                            val skySz = if (prep.skyBitmaps == null && prep.skyTexturesPresent()) "pre" else prep.skyBitmaps?.let { "${it.color.width}x${it.color.height}" } ?: "cached"
                            val gndSz = if (prep.groundBitmaps == null && prep.groundTexturesPresent()) "pre" else prep.groundBitmaps?.let { "${it.color.width}x${it.color.height}" } ?: "cached"
                            val skinSz = prep.skinBitmap?.let { "${it.width}x${it.height}" } ?: "pre/none"
                            val nearReady = prep.nearGround.isReady
                            val q = controller.beginMountScene(prep)
                            while (q.isNotEmpty()) {
                                cFrames++
                                withFrameNanos { }
                                val (nm, ns) = PaintedBatchRenderer.drainQueueStep(q, budgetMs = 18L, cMax, cSlow) { name, dt ->
                                    cDrain += dt
                                    allTasks += name to dt
                                    if (dt > 30L) slowList += "$name:$dt"
                                }
                                cMax = nm; cSlow = ns
                            }
                            val upWall = SystemClock.elapsedRealtime() - upStart
                            controller.applyState(bloomProgress = 1f, worldOpacity = 1f, swellScaleZ = 1f)
                            withFrameNanos { }
                            val solidMs = SystemClock.elapsedRealtime() - enterStart
                            if (run == 2) {
                                val top = allTasks.sortedByDescending { it.second }.take(15).joinToString(",") { "${it.first}:${it.second}" }
                                val byCat = allTasks.groupBy { (n, _) ->
                                    when {
                                        n.startsWith("tex_") -> "tex"
                                        n.contains("_inst_") -> "inst"
                                        n.endsWith("_mount") -> "mount"
                                        n.startsWith("sea_") -> "sea"
                                        n.startsWith("b_") || n.startsWith("fld_") || n.startsWith("mv_") || n.startsWith("shd_") -> "mesh"
                                        else -> "other"
                                    }
                                }.mapValues { (_, list) -> "${list.size}:${list.sumOf { it.second }}ms" }
                                Log.i(TAG, "bench_profile case=$c built_ahead=$builtAhead cats=$byCat top=[$top]")
                            }
                            Log.i(
                                TAG,
                                "bench case=$c built_ahead=$builtAhead run=$run enter_ms=$solidMs build_ms=${prep.buildMs} " +
                                    "pre_near_ms=$preNearMs up_ms=$upWall drain_ms=$cDrain wait_ms=${upWall - cDrain} frames=$cFrames " +
                                    "tris=${prep.totalTris} sky=$skySz gnd=$gndSz skin=$skinSz near_in_q=$nearReady max_ms=$cMax slowest=$cSlow " +
                                    "slow=[${slowList.joinToString(",")}]",
                            )
                        }
                        controller.releaseDynamicWorld()
                        controller.applyState(bloomProgress = 0f, worldOpacity = 0f, swellScaleZ = 0.04f)
                        repeat(10) { withFrameNanos { } }
                    }
                }
            }
            Log.i(TAG, "bench_complete")
            return@LaunchedEffect
        }

        if (stressCycles > 0) {
            Log.i(TAG, "stress_baseline_ready")
            repeat(60) { withFrameNanos { } }
            for (cycle in 1..stressCycles) {
                val cStart = SystemClock.elapsedRealtime()
                val prep = buildScene()
                var cMax = 0L
                var cSlow = "none"
                if (prep != null) {
                    controller.prepareNearGround(prep)
                    val q = controller.beginMountScene(prep)
                    while (q.isNotEmpty()) {
                        withFrameNanos { }
                        val (nm, ns) = PaintedBatchRenderer.drainQueueStep(q, budgetMs = 18L, cMax, cSlow)
                        cMax = nm
                        cSlow = ns
                    }
                }
                controller.applyState(bloomProgress = 1f, worldOpacity = 1f, swellScaleZ = 1f)
                withFrameNanos { }
                val solidMs = SystemClock.elapsedRealtime() - cStart
                controller.releaseDynamicWorld()
                controller.applyState(bloomProgress = 0f, worldOpacity = 0f, swellScaleZ = 0.04f)
                withFrameNanos { }
                Log.i(
                    TAG,
                    "stress_cycle=$cycle/$stressCycles enter_to_solid_ms=$solidMs max_main_block_ms=$cMax slowest=$cSlow",
                )
                if (cycle == 1 || cycle == 5 || cycle == 10) {
                    Log.i(TAG, "stress_mem_checkpoint=$cycle")
                    repeat(90) { withFrameNanos { } }
                }
            }
            Log.i(TAG, "stress_complete cycles=$stressCycles")
            return@LaunchedEffect
        }

        val prepared = buildScene()
        if (prepared != null) {
            val paintMs = SystemClock.elapsedRealtime()
            controller.prepareNearGround(prepared)
            Log.i(TAG, "near_ground_paint_ms=${SystemClock.elapsedRealtime() - paintMs} scene_build_ms=${prepared.buildMs}")
            val wq = controller.beginMountScene(prepared)
            while (wq.isNotEmpty()) {
                withFrameNanos { }
                val (nm, ns) = PaintedBatchRenderer.drainQueueStep(wq, budgetMs = 18L, maxMs, slowest)
                maxMs = nm
                slowest = ns
            }
        }
        // Sweep bloom 0 -> 1 to measure TRUE peak drawn triangles and draw calls during bloom.
        for (i in 0..50) {
            controller.applyState(bloomProgress = i / 50f, worldOpacity = 1f, swellScaleZ = 1f)
        }
        controller.applyState(bloomProgress = if (inkOnly) 0f else 1f, worldOpacity = 1f, swellScaleZ = 1f)
        controller.setWalkOffset(-DebugWorldActivity.sideMetres, 0f, 0f)
        controller.setOrbitView(orbitDeg, lookAway)
        controller.setDebugWalkPhase(DebugWorldActivity.walkPhase)
        if (DebugWorldActivity.downDeg != 0f || DebugWorldActivity.upMetres != 0f) {
            controller.setWalkView(-DebugWorldActivity.sideMetres, -DebugWorldActivity.upMetres, 0f, 0f, DebugWorldActivity.downDeg)
        }
        if (pitchDeg != 0f) {
            // Tips the world toward a standing viewer, around the eyes.
            val a = -pitchDeg * PI.toFloat() / 180f
            PaintedBatchRenderer.setTransform(controller.rootEntity, Vector3(0f, EYE * (1f - cos(a)), -EYE * sin(a)), EulerAngles(-pitchDeg, 0f, 0f))
        }
        mounted = true
        val totalMs = SystemClock.elapsedRealtime() - startMs
        Log.i(
            TAG,
            "debug_mounted design=$design drawing=$drawing mood=$moodOv ground=$groundOv light=$lightOv " +
                "orbit_deg=$orbitDeg look_away=$lookAway steady_tris=${controller.activeSteadyTris} " +
                "peak_bloom_tris=${controller.activePeakBloomTris} steady_draws=${controller.activeDrawCalls} " +
                "peak_draws=${controller.activePeakDrawCalls} max_main_block_ms=$maxMs slowest=$slowest cold_start_ms=$totalMs",
        )
        // Gently animate movers while viewed. A debug `touch` extra fires one touch once the world stands (IW-16A).
        var lastNanos = 0L
        var touchFired = false
        var fxFired = false
        var frames = 0
        var since = 0L
        while (true) {
            val now = withFrameNanos { it }
            // Frame time of this run on this machine, for before-and-after comparisons (IW-204).
            if (since == 0L) since = now
            if (++frames == 300) {
                Log.i(TAG, "debug_frame_ms=${(now - since) / 300 / 1e6f}")
                frames = 0; since = now
            }
            if (lastNanos != 0L) {
                moverTime += ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
            }
            lastNanos = now
            if (!fxFired && moverTime > DebugWorldActivity.lifeFxAt) {
                DebugWorldActivity.lifeFxName?.let { fx ->
                    if (controller.triggerLifeFx(fx, moverTime)) {
                        Log.i(TAG, "debug_life_fx $fx at=$moverTime wall=${System.currentTimeMillis()}")
                        fxFired = true
                    }
                }
            }
            if (!touchFired && moverTime > 0.2f) {
                DebugWorldActivity.touchKind?.let { kind ->
                    val p = DebugWorldActivity.touchPos
                    controller.reportTouchOfKind(kind, moverTime, p?.get(0), p?.get(1), p?.get(2))?.let {
                        Log.i(TAG, "debug_touch $it pos=${p?.joinToString(",") ?: "target"} at=$moverTime")
                        touchFired = true
                    }
                }
            }
        }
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
                // No HMD here: stand the person at the home place in stage metres (0, 1.6, 0) and convert it the same way
                // the real stage does, so a touched creature turns to face the camera (IW-16A).
                var head = controller.stageToSubjectLocal(Vector3(0f, 1.6f, 0f))?.let { floatArrayOf(it.x, it.y, it.z) }
                val approachDist = DebugWorldActivity.approachDist
                if (approachDist > 0f && head != null) {
                    val home = -controller.originOffset.z
                    val u = ((moverTime - 3.5f) / 3.5f).coerceIn(0f, 1f)
                    val s = u * u * (3f - 2f * u)
                    val far = home + (approachDist - home) * s
                    val rad = orbitDeg * (PI.toFloat() / 180f)
                    head = floatArrayOf(-far * sin(rad), 1.6f, far * cos(rad))
                    PaintedBatchRenderer.setTransform(
                        controller.rootEntity,
                        Vector3(home * sin(rad), 0f, home * cos(rad) - far),
                        EulerAngles(0f, orbitDeg, 0f),
                    )
                } else if (DebugWorldActivity.walkScript && head != null) {
                    // The camera cannot walk, so the world is carried under it: what is seen is what the walker would see.
                    val home = controller.stageToSubjectLocal(Vector3(0f, 1.6f, 0f))!!.z
                    head = if (DebugWorldActivity.judgeScript) judgeHead(moverTime) else scriptedHead(moverTime)
                    val far = hypot(head[0], head[2])
                    val angle = atan2(head[0], head[2])
                    PaintedBatchRenderer.setTransform(
                        controller.rootEntity, Vector3(-home * sin(angle), 0f, home * cos(angle) - far),
                        EulerAngles(0f, -angle * 180f / PI.toFloat(), 0f),
                    )
                }
                // The camera looks along -z: a point a metre ahead of the head tells which way, as the real stage does.
                head = head?.let { h ->
                    val from = controller.stageToSubjectLocal(Vector3(0f, 1.6f, 0f))
                    val ahead = controller.stageToSubjectLocal(Vector3(0f, 1.6f, -1f))
                    if (from == null || ahead == null) h else floatArrayOf(h[0], h[1], h[2], ahead.x - from.x, ahead.z - from.z)
                }
                controller.animate(moverTime, head = head)
            }
        },
    )
}

/**
 * A person for runs without head tracking, in the subject's own metres (`walk_script`): stands 7 m away until 8 s,
 * walks round until 18 s, comes slowly until 28 s, steps back until 34 s, then rushes in and stays.
 */
private fun scriptedHead(t: Float): FloatArray {
    fun ramp(from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)
    val angle = 1.4f * sin(2f * PI.toFloat() * ramp(8f, 18f))
    val far = 7f - 4.5f * ramp(18f, 28f) + 4f * ramp(30f, 34f) - 4.5f * ramp(36f, 37.5f)
    return floatArrayOf(far * sin(angle), 1.6f, far * cos(angle))
}

/** Walks up until 9 s, stands until 20 s, walks a quarter round until 28 s, stands, and leaves from 36 s. */
private fun judgeHead(t: Float): FloatArray {
    fun ramp(from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)
    val angle = 1.6f * ramp(20f, 28f)
    val far = 7f - 4.5f * ramp(3f, 9f) + 6.5f * ramp(36f, 43f)
    // The view is carried round with them and always faces the home place, so that is where they look.
    return floatArrayOf(far * sin(angle), 1.6f, far * cos(angle), -sin(angle), -cos(angle))
}

internal fun sampleDrawingStrokes(kind: String): List<InkStroke> {
    var nextId = 1L
    fun stroke(vararg pts: Pair<Float, Float>) = InkStroke(nextId++, pts.map { PaperPoint(it.first, it.second) })
    fun oval(cx: Float, cy: Float, rx: Float, ry: Float, n: Int = 20): InkStroke =
        InkStroke(
            nextId++,
            (0..n).map { i ->
                val a = (i.toFloat() / n) * 2f * PI.toFloat()
                PaperPoint(cx + cos(a) * rx, cy + sin(a) * ry)
            },
        )

    return when (kind) {
        "fish" -> listOf(
            oval(-0.04f, 0.0f, 0.24f, 0.11f, 24),
            stroke(0.19f to 0.0f, 0.34f to 0.12f, 0.31f to 0.0f, 0.34f to -0.12f, 0.19f to 0.0f),
            stroke(-0.05f to 0.10f, 0.05f to 0.19f, 0.12f to 0.09f),
            stroke(-0.18f to 0.03f, -0.17f to 0.035f),
            stroke(-0.11f to 0.05f, -0.09f to 0.0f, -0.11f to -0.05f),
        )
        else -> listOf(
            oval(0.02f, 0.0f, 0.20f, 0.10f, 22),
            oval(-0.20f, 0.10f, 0.09f, 0.075f, 18),
            stroke(-0.24f to 0.16f, -0.22f to 0.24f, -0.18f to 0.17f),
            stroke(-0.17f to 0.16f, -0.14f to 0.23f, -0.12f to 0.15f),
            stroke(-0.10f to -0.07f, -0.11f to -0.22f),
            stroke(-0.04f to -0.08f, -0.03f to -0.22f),
            stroke(0.11f to -0.07f, 0.10f to -0.22f),
            stroke(0.17f to -0.06f, 0.19f to -0.22f),
            stroke(0.21f to 0.04f, 0.30f to 0.13f, 0.33f to 0.08f),
            stroke(-0.23f to 0.12f, -0.225f to 0.12f),
        )
    }
}
