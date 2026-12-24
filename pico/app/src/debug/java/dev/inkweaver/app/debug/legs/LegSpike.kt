package dev.inkweaver.app.debug.legs

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.PrimitiveType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.content.SpatialView
import dev.inkweaver.app.debug.DebugWorldActivity
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.FormLimits
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.paint.BatchBuffer
import dev.inkweaver.app.paint.Brush
import dev.inkweaver.app.paint.Contours
import dev.inkweaver.app.paint.MoodPalette
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.PaintTexture
import dev.inkweaver.app.paint.Paint
import dev.inkweaver.app.paint.PaintedBatch
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.Painter
import dev.inkweaver.app.paint.Pigment
import dev.inkweaver.app.paint.WorldTextures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "InkweaverLegSpike"
private val VIEWER = floatArrayOf(0f, 1.6f, 7f)

/** One dynamic `RawMesh` pair (slot 0 = mutable `POSITION`, slots 1/2 = static `UV0`/`COLOR`). */
private class DynamicPart(
    val name: String,
    val binding: LegRig.SkinBinding,
    val mesh: MeshResource,
    val material: UnlitMaterial,
    val entity: ModelEntity,
) {
    fun uploadPositions() {
        val pos = binding.outPos
        check(mesh.updateRawMeshVertexBuffer(0) { buf -> buf.asFloatBuffer().put(pos); true })
    }

    fun release() {
        entity.destroy(true)
        material.close()
        mesh.close()
    }
}

private fun createDynamicMesh(batch: PaintedBatch, bounds: BoundingBox, name: String): MeshResource {
    val vc = batch.positions.size / 3
    val ic = batch.indices.size
    val useShort = vc <= 65536
    val desc = RawMeshDescriptorBuilder().use { b ->
        b.streamLayout(RawMeshStreamLayout(bufferSlot = 0, stride = 12))
            .streamLayout(RawMeshStreamLayout(bufferSlot = 1, stride = 8))
            .streamLayout(RawMeshStreamLayout(bufferSlot = 2, stride = 16))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, streamLayoutIndex = 0))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0, MeshVertexAttributeType.FLOAT2, streamLayoutIndex = 1))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.FLOAT4, streamLayoutIndex = 2))
            .vertexCount(vc)
            .indexCount(ic)
            .indexType(if (useShort) MeshIndexSizeType.UNSIGNED_SHORT else MeshIndexSizeType.UNSIGNED_INT)
            .isDynamic(true)
            .boundingBox(bounds)
            .addSubMesh(0, ic, 0, "main", PrimitiveType.TRIANGLES)
            .build()
    }
    return desc.use { d ->
        RawMesh.create(d).use { raw ->
            check(raw.populateVertexBuffer(0) { it.asFloatBuffer().put(batch.positions); true })
            check(raw.populateVertexBuffer(1) { it.asFloatBuffer().put(batch.uvs); true })
            check(raw.populateVertexBuffer(2) { it.asFloatBuffer().put(batch.colors); true })
            check(
                raw.populateIndicesBuffer { buf ->
                    if (useShort) {
                        val sb = buf.asShortBuffer()
                        for (i in batch.indices.indices) sb.put(i, batch.indices[i].toShort())
                    } else {
                        buf.asIntBuffer().put(batch.indices)
                    }
                    true
                },
            )
            MeshResource.createWithRawMesh(raw, name)
        }
    }
}

private fun buildCatSpikeParts(context: Context, jsonText: String): Triple<LegRig, List<Pair<String, Pair<PaintedBatch, Boolean>>>, TextureResource?> {
    val parsed = DesignParser.parse(jsonText) as DesignResult.Success
    val design = parsed.design
    val built = FormEngine.build(design, seed = 101L, limits = FormLimits())
    val palette = MoodPalette.of(Mood.DUSK, Setting.LAND, Ground.GRASS)
    val painter = Painter(palette)

    val sculp = built.sculpture!!
    val minY = run {
        var m = Float.MAX_VALUE
        var i = 1
        while (i < sculp.mesh.positions.size) {
            if (sculp.mesh.positions[i] < m) m = sculp.mesh.positions[i]
            i += 3
        }
        m
    }
    val rig = LegRig(design, groundY = minY)

    // Body colour (real SKIN stripes texture!) + body ink shell (exact contour).
    val bodyColorBuf = BatchBuffer(PaintTexture.SKIN, PaintLayer.SCULPTURE, transparent = false, twoSided = false)
    val bodyPaint = painter.paint(sculp.mesh.positions, sculp.mesh.normals, Pigment.Light, VIEWER, brush = Brush(design.skin.dark))
    bodyColorBuf.addMetric(sculp.mesh.positions, sculp.mesh.normals, sculp.mesh.indices, bodyPaint)
    val bodyColorBatch = bodyColorBuf.build()!!

    val lineCol = floatArrayOf(0.10f, 0.10f, 0.11f)
    val bodyContour = Contours.of(sculp.mesh.positions, sculp.mesh.normals, sculp.mesh.indices, VIEWER, 1f)
    val bodyInkBuf = BatchBuffer(PaintTexture.SOLID, PaintLayer.SCULPTURE, transparent = false, twoSided = false)
    bodyInkBuf.addPlain(bodyContour.positions, null, bodyContour.indices, painter.line(bodyContour.positions, lineCol, VIEWER))
    val bodyInkBatch = bodyInkBuf.build()!!

    // Details (eyes, whiskers, collar, spikes, fans, curls) — colour + ink shell.
    val detColorBuf = BatchBuffer(PaintTexture.GRAIN, PaintLayer.SCULPTURE, transparent = false, twoSided = false)
    val detInkBuf = BatchBuffer(PaintTexture.SOLID, PaintLayer.SCULPTURE, transparent = false, twoSided = false)
    for (d in built.details) {
        val m = d.mesh
        val p = painter.paint(m.positions, m.normals, Pigment.Each(m.colors), VIEWER, brush = Brush(shade = if (d.eyes) 0.25f else 1f))
        detColorBuf.addMetric(m.positions, m.normals, m.indices, p)
        val c = Contours.of(m.positions, m.normals, m.indices, VIEWER, 0.8f)
        detInkBuf.addPlain(c.positions, null, c.indices, painter.line(c.positions, lineCol, VIEWER))
    }
    val rawList = ArrayList<Pair<String, Pair<PaintedBatch, Boolean>>>()
    rawList += "body_color" to (bodyColorBatch to true)
    rawList += "body_ink" to (bodyInkBatch to true)
    detColorBuf.build()?.let { rawList += "details_color" to (it to false) }
    detInkBuf.build()?.let { rawList += "details_ink" to (it to false) }

    val skinBmp = WorldTextures.buildSkinBitmap(design.skin)
    val skinTex = WorldTextures.uploadBitmap(skinBmp, "spike_cat_skin")
    skinBmp.recycle()
    return Triple(rig, rawList, skinTex)
}

/** Builds a clean light studio floor with crisp 0.25 m ruler ticks so foot sliding is obvious in stills. */
private fun makeGroundRuler(parent: Entity, y: Float, resources: MutableList<AutoCloseable>) {
    val floorBuf = BatchBuffer(PaintTexture.SOLID, PaintLayer.SCULPTURE, transparent = false, twoSided = true)
    val halfW = 3.5f; val halfD = 1.8f
    fun quad(x0: Float, z0: Float, x1: Float, z1: Float, yy: Float, r: Float, g: Float, b: Float) {
        val pos = floatArrayOf(x0, yy, z0, x1, yy, z0, x1, yy, z1, x0, yy, z1)
        val col = floatArrayOf(r, g, b, 1f, r, g, b, 1f, r, g, b, 1f, r, g, b, 1f)
        val idx = intArrayOf(0, 2, 1, 0, 3, 2)
        floorBuf.addPlain(pos, null, idx, Paint(col, col))
    }
    quad(-halfW, -halfD, halfW, halfD, y, 0.72f, 0.74f, 0.70f)
    // Ruler stripes every 0.25 m along X (alternating dark tick marks at 0.5 m / 0.25 m).
    var x = -3.0f
    var k = 0
    while (x <= 3.01f) {
        val w = if (k % 2 == 0) 0.018f else 0.009f
        val c = if (k % 2 == 0) 0.12f else 0.35f
        quad(x - w, -halfD, x + w, halfD, y + 0.004f, c, c, c)
        x += 0.25f; k++
    }
    val batch = floorBuf.build()!!
    val bounds = BoundingBox(Vector3(0f, y, 0f), Vector3(halfW, 0.1f, halfD))
    val mesh = createDynamicMesh(batch, bounds, "spike_floor")
    val mat = PaintedBatchRenderer.makeMaterial(null, null, BlendingMode.OPAQUE, MaterialCullingMode.NONE, depthWrite = true, opacity = 1f)
    val ent = ModelEntity(mesh, mat).apply { setName("spike_floor") }
    parent.addChild(ent)
    resources += mesh; resources += mat
}

@Composable
fun LegSpikeStage() {
    val context = LocalContext.current
    val rev = DebugWorldActivity.launchRevision
    val phaseArg = DebugWorldActivity.legPhase
    val viewMode = DebugWorldActivity.legView ?: "side"

    val root = remember { Entity().apply { setName("LegSpikeRoot") } }
    var attached by remember { mutableStateOf(false) }

    val heldParts = remember { ArrayList<DynamicPart>() }
    val heldCloseables = remember { ArrayList<AutoCloseable>() }

    DisposableEffect(Unit) {
        onDispose {
            heldParts.forEach { it.release() }; heldParts.clear()
            heldCloseables.forEach { runCatching { it.close() } }; heldCloseables.clear()
        }
    }

    LaunchedEffect(rev) {
        while (!attached) withFrameNanos { }
        heldParts.forEach { it.release() }; heldParts.clear()
        heldCloseables.forEach { runCatching { it.close() } }; heldCloseables.clear()

        val jsonText = withContext(Dispatchers.IO) {
            context.assets.open("form/design-cat-spike.json").bufferedReader().use { it.readText() }
        }
        val (rig, rawList, skinTex) = withContext(Dispatchers.Default) { buildCatSpikeParts(context, jsonText) }
        skinTex?.let { heldCloseables += it }

        val bounds = BoundingBox(Vector3(0f, 1.5f, 0f), Vector3(4.5f, 3.5f, 3.5f))
        var totalVerts = 0
        for ((name, pair) in rawList) {
            val (batch, smooth) = pair
            val binding = withContext(Dispatchers.Default) {
                if (smooth) rig.bindSmooth(batch.positions) else rig.bindRigidNearest(batch.positions)
            }
            totalVerts += binding.vertexCount
            val mesh = createDynamicMesh(batch, bounds, "spike_$name")
            val isSkin = name == "body_color"
            val mat = PaintedBatchRenderer.makeMaterial(
                tex = if (isSkin) skinTex else null,
                sampler = if (isSkin) WorldTextures.makeRepeatSampler() else null,
                blending = BlendingMode.OPAQUE,
                culling = MaterialCullingMode.BACK,
                depthWrite = true,
                opacity = 1f,
            )
            val ent = ModelEntity(mesh, mat).apply { setName("spike_$name") }
            root.addChild(ent)
            heldParts += DynamicPart(name, binding, mesh, mat, ent)
        }
        makeGroundRuler(root, rig.groundY, heldCloseables)

        // Position cat clearly in front of the viewer (side view = facing -x, front view = rotated +90° Y so head faces viewer).
        val yawDeg = if (viewMode == "front") 90f else 0f
        val zDist = if (viewMode == "front") -5.2f else -5.4f
        PaintedBatchRenderer.setTransform(root, Vector3(0f, 0.25f, zDist), EulerAngles(0f, yawDeg, 0f))
        Log.i(TAG, "leg_spike_ready bones=${rig.bones.size} total_verts=$totalVerts parts=${heldParts.joinToString(",") { "${it.name}:${it.binding.vertexCount}" }} view=$viewMode phase=$phaseArg")

        if (phaseArg != null) {
            withContext(Dispatchers.Default) {
                rig.poseAt(phaseArg)
                for (dp in heldParts) dp.binding.deform(rig.boneMats)
            }
            val tUp = SystemClock.elapsedRealtimeNanos()
            for (dp in heldParts) dp.uploadPositions()
            val upMs = (SystemClock.elapsedRealtimeNanos() - tUp) / 1e6
            Log.i(TAG, "leg_spike_frozen phase=$phaseArg view=$viewMode upload_ms=%.2f".format(upMs))
            return@LaunchedEffect
        }

        // Live walk loop (1 step/s), measuring exact background skin + main-thread upload ms/frame!
        var lastNanos = 0L
        var phase = 0f
        var frameCount = 0
        var sumSkinMs = 0.0; var sumUpMs = 0.0; var maxTotalMs = 0.0
        while (true) {
            val now = withFrameNanos { it }
            if (lastNanos != 0L) phase = (phase + ((now - lastNanos) / 1e9f).coerceIn(0f, 0.05f)) % 1f
            lastNanos = now

            val t0 = SystemClock.elapsedRealtimeNanos()
            withContext(Dispatchers.Default) {
                rig.poseAt(phase)
                for (dp in heldParts) dp.binding.deform(rig.boneMats)
            }
            val t1 = SystemClock.elapsedRealtimeNanos()
            for (dp in heldParts) dp.uploadPositions()
            val t2 = SystemClock.elapsedRealtimeNanos()

            val skinMs = (t1 - t0) / 1e6
            val upMs = (t2 - t1) / 1e6
            val totMs = skinMs + upMs
            sumSkinMs += skinMs; sumUpMs += upMs; if (totMs > maxTotalMs) maxTotalMs = totMs
            frameCount++
            if (frameCount == 60) {
                Log.i(TAG, "leg_spike_perf frames=60 verts=$totalVerts avg_skin_ms=%.2f avg_upload_ms=%.2f avg_total_ms=%.2f max_total_ms=%.2f".format(sumSkinMs / 60, sumUpMs / 60, (sumSkinMs + sumUpMs) / 60, maxTotalMs))
                frameCount = 0; sumSkinMs = 0.0; sumUpMs = 0.0; maxTotalMs = 0.0
            }
        }
    }

    SpatialView(
        modifier = Modifier.fillMaxSize(),
        initial = { content, _ ->
            // Mild slate sky backdrop so ochre cat and dark ink shell stand out clearly.
            content.addEntity(root)
            attached = true
        },
        update = { _, _ -> },
    )
}
