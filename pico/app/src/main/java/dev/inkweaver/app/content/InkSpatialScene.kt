package dev.inkweaver.app.content

import android.util.Log
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val SCENE_TAG = "InkSpatialScene"

/**
 * Owns all PICO Spatial SDK 6.3.4 3D ECS entities for Inkweaver IW-05 (Free Ink):
 * - Serene, subject-neutral warm Xuan-paper sky dome and sparse distant mist planes.
 * - Dynamic multi-stroke spatial ink artwork (`SpatialInkStrokesEntity` + `SpatialInkEchoEntity`)
 *   driven strictly from the canonical [FreeInkEntrySnapshot]. No forced whale or mountain ridge.
 * - Smooth unfold/recede transition around the stationary viewer.
 */
internal class InkSpatialScene {
    val enteredWorldRoot: Entity = Entity().apply {
        setName("InkEnteredWorldRoot")
        components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
    }

    private var textures: InkWashTextureSet? = null
    private var initialized: Boolean = false

    private var artworkGroupEntity: Entity? = null
    private var strokesEntity: Entity? = null
    private var echoEntity: Entity? = null
    private var strokesMesh: MeshResource? = null
    private var echoMesh: MeshResource? = null

    private var lastAppliedEntryRevision: Int = Int.MIN_VALUE
    private var lastHadContent: Boolean = false

    fun initialize(initialEntry: FreeInkEntrySnapshot?) {
        if (initialized) return
        val tex = InkWashTextureSet.create()
        textures = tex

        // Layer 0: Warm Xuan rice-paper sky dome surrounding the stationary viewer.
        val skyMesh = buildSkyDomeMesh(radius = 14.0f, segmentsU = 36, segmentsV = 18)
        val skyMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColorTexture(tex.xuanSky)
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
        }
        enteredWorldRoot.addChild(ModelEntity(skyMesh, skyMat).apply { setName("XuanSkyDome") })

        // Layer 1: Subject-neutral atmospheric mist planes far behind and below the artwork.
        val upperMistMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColorTexture(tex.mistBand)
            setOpacity(0.55f)
            setCullingMode(MaterialCullingMode.NONE)
            setDepthWrite(false)
            setApplyToneMapping(false)
        }
        enteredWorldRoot.addChild(
            ModelEntity(buildStaticQuadMesh("upper_mist_band", width = 14f, height = 2.8f), upperMistMat).apply {
                setName("UpperMistBand")
                components[TransformComponent::class.java]?.setPosition(Vector3(0f, 1.85f, -5.8f))
            }
        )

        val lowerMistMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColorTexture(tex.mistBand)
            setOpacity(0.50f)
            setCullingMode(MaterialCullingMode.NONE)
            setDepthWrite(false)
            setApplyToneMapping(false)
        }
        enteredWorldRoot.addChild(
            ModelEntity(buildStaticQuadMesh("lower_mist_band", width = 13f, height = 1.8f), lowerMistMat).apply {
                setName("LowerMistBand")
                components[TransformComponent::class.java]?.setPosition(Vector3(0f, 0.72f, -4.4f))
            }
        )

        val floorMistMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColorTexture(tex.mistBand)
            setOpacity(0.38f)
            setCullingMode(MaterialCullingMode.NONE)
            setDepthWrite(false)
            setApplyToneMapping(false)
        }
        enteredWorldRoot.addChild(
            ModelEntity(buildStaticQuadMesh("floor_mist_plane", width = 12f, height = 8f), floorMistMat).apply {
                setName("FloorMistPlane")
                components[TransformComponent::class.java]?.apply {
                    setPosition(Vector3(0f, 0.22f, -3.2f))
                    setEulerAngles(EulerAngles(-90f, 0f, 0f))
                }
            }
        )

        // Layer 2: User-authored spatial ink artwork group.
        val artworkGroup = Entity().apply {
            setName("SpatialArtworkGroup")
            components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
            components[TransformComponent::class.java]?.setScaleVector(Vector3(0.0001f))
        }

        val initialStrokesMesh = createPlaceholderMesh("spatial_ink_strokes")
        strokesMesh = initialStrokesMesh
        val sumiInkMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.086f, 0.090f, 0.098f, 1f))
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
        }
        val strokesModelEntity = ModelEntity(initialStrokesMesh, sumiInkMat).apply {
            setName("SpatialInkStrokesEntity")
            components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
            components[TransformComponent::class.java]?.setScaleVector(Vector3(0.0001f))
        }
        strokesEntity = strokesModelEntity
        artworkGroup.addChild(strokesModelEntity)

        val initialEchoMesh = createPlaceholderMesh("spatial_ink_echo")
        echoMesh = initialEchoMesh
        val echoMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColorTexture(tex.inkEchoWash)
            setOpacity(0.42f)
            setCullingMode(MaterialCullingMode.NONE)
            setDepthWrite(false)
            setApplyToneMapping(false)
        }
        val echoModelEntity = ModelEntity(initialEchoMesh, echoMat).apply {
            setName("SpatialInkEchoEntity")
            components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
            components[TransformComponent::class.java]?.setScaleVector(Vector3(0.0001f))
        }
        echoEntity = echoModelEntity
        artworkGroup.addChild(echoModelEntity)

        artworkGroupEntity = artworkGroup
        enteredWorldRoot.addChild(artworkGroup)

        initialized = true
        applyEnteredArtwork(initialEntry)
        applyTransition(
            enterProgress = 0f,
            paperEntity = null,
            paperBaseScale = 1f,
            enteredControlsEntity = null,
            controlsBaseScale = 1f,
        )
        Log.i(SCENE_TAG, "Initialized free-ink spatial scene")
    }

    /**
     * Rebuilds the spatial ink strokes and smoky depth-echo ribbon from the canonical
     * [FreeInkEntrySnapshot]. Passing null or an empty stroke list immediately hides
     * all artwork so Reset followed by re-entry never displays stale geometry.
     */
    fun applyEnteredArtwork(snapshot: FreeInkEntrySnapshot?) {
        if (!initialized) return

        val hasStrokes = snapshot != null && snapshot.strokes.isNotEmpty()
        if (!hasStrokes) {
            if (lastHadContent || lastAppliedEntryRevision == Int.MIN_VALUE) {
                hideEntity(strokesEntity)
                hideEntity(echoEntity)
                hideEntity(artworkGroupEntity)
                lastHadContent = false
                lastAppliedEntryRevision = snapshot?.sourceRevision ?: Int.MIN_VALUE
                Log.i(SCENE_TAG, "Cleared spatial artwork (empty snapshot)")
            }
            return
        }

        val entry = snapshot!!
        if (entry.sourceRevision == lastAppliedEntryRevision && lastHadContent) return

        val strokesData = FreeInkMeshBuilder.buildInkStrokesMesh(entry.strokes)
        if (strokesData == null) {
            hideEntity(strokesEntity)
            hideEntity(echoEntity)
            hideEntity(artworkGroupEntity)
            lastHadContent = false
            lastAppliedEntryRevision = entry.sourceRevision
            return
        }

        val currentStrokesMesh = strokesMesh
        val currentStrokesEntity = strokesEntity
        if (currentStrokesMesh != null && currentStrokesEntity != null) {
            val model = toMeshModel(strokesData)
            val bounds = toBoundingBox(strokesData)
            currentStrokesMesh.replaceWithMeshModel(model = model, bounds = bounds)
            currentStrokesEntity.components[ModelComponent::class.java]?.mesh = currentStrokesMesh
            showEntity(currentStrokesEntity)
        }

        val echoData = FreeInkMeshBuilder.buildInkWashEchoMesh(entry.strokes)
        val currentEchoMesh = echoMesh
        val currentEchoEntity = echoEntity
        if (echoData != null && currentEchoMesh != null && currentEchoEntity != null) {
            val model = toMeshModel(echoData)
            val bounds = toBoundingBox(echoData)
            currentEchoMesh.replaceWithMeshModel(model = model, bounds = bounds)
            currentEchoEntity.components[ModelComponent::class.java]?.mesh = currentEchoMesh
            showEntity(currentEchoEntity)
        } else {
            hideEntity(currentEchoEntity)
        }

        showEntity(artworkGroupEntity)
        lastAppliedEntryRevision = entry.sourceRevision
        lastHadContent = true
        Log.i(
            SCENE_TAG,
            "Applied spatial artwork rev=${entry.sourceRevision} strokes=${entry.strokes.size} " +
                "verts=${strokesData.positions.size} tris=${strokesData.indices.size / 3} " +
                "hasEcho=${echoData != null}",
        )
    }

    /**
     * Smooth unfold/recede transition around the stationary viewer:
     * `enterProgress == 0f` = Paper Edit mode; `enterProgress == 1f` = Entered Spatial Artwork mode.
     */
    fun applyTransition(
        enterProgress: Float,
        paperEntity: Entity?,
        paperBaseScale: Float,
        enteredControlsEntity: Entity?,
        controlsBaseScale: Float,
    ) {
        val t = InkMeshBuilders.smoothstep(0f, 1f, enterProgress)
        val paperOpacity = 1f - InkMeshBuilders.smoothstep(0f, 0.70f, t)
        val worldOpacity = InkMeshBuilders.smoothstep(0.12f, 0.92f, t)

        // Paper sheet stays crisp and stationary at t == 0, recedes gently on entry.
        paperEntity?.let { entity ->
            entity.components[OpacityControllerComponent::class.java]?.opacity = paperOpacity
            entity.components[TransformComponent::class.java]?.apply {
                if (t >= 0.96f) {
                    setPosition(Vector3(0f, -10f, 5f))
                    setScaleVector(Vector3(0.001f))
                } else {
                    val base = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
                    setPosition(Vector3(base.x, base.y - 0.14f * t, base.z - 0.45f * t))
                    setEulerAngles(EulerAngles(14f * t, 0f, 0f))
                    val s = paperBaseScale * (1f + 0.08f * t)
                    setScaleVector(Vector3(s))
                }
            }
        }

        // Entered Xuan-paper atmosphere unfolds around the stationary viewer.
        enteredWorldRoot.components[OpacityControllerComponent::class.java]?.opacity = worldOpacity
        enteredWorldRoot.components[TransformComponent::class.java]?.apply {
            if (t <= 0.002f) {
                setScaleVector(Vector3(0.001f))
            } else {
                setScaleVector(Vector3.ONE)
            }
        }

        // Subtle scale-in for the artwork itself when present (keeps empty state hidden).
        if (lastHadContent) {
            artworkGroupEntity?.components[TransformComponent::class.java]?.apply {
                val scale = 0.88f + 0.12f * t
                val pivotY = FreeInkSpatialMapping.ARTWORK_CENTER_Y * (1f - scale)
                val pivotZ = FreeInkSpatialMapping.ARTWORK_CENTER_Z * (1f - scale)
                setPosition(Vector3(0f, pivotY, pivotZ))
                setScaleVector(Vector3(scale))
            }
        }

        // Quiet Return / Reset control pill visible only inside the entered view.
        enteredControlsEntity?.let { ctrl ->
            val ctrlAlpha = InkMeshBuilders.smoothstep(0.62f, 0.98f, t)
            ctrl.components[OpacityControllerComponent::class.java]?.opacity = ctrlAlpha
            ctrl.components[TransformComponent::class.java]?.apply {
                if (t < 0.55f) {
                    setPosition(Vector3(0f, -10f, 5f))
                    setScaleVector(Vector3(0.001f))
                } else {
                    setPosition(Vector3(0f, 1.16f, -1.50f))
                    setScaleVector(Vector3(controlsBaseScale))
                }
            }
        }
    }

    fun release() {
        textures?.close()
        textures = null
        enteredWorldRoot.destroy(true)
        strokesMesh = null
        echoMesh = null
        strokesEntity = null
        echoEntity = null
        artworkGroupEntity = null
        initialized = false
    }

    private fun hideEntity(entity: Entity?) {
        entity?.components[OpacityControllerComponent::class.java]?.opacity = 0f
        entity?.components[TransformComponent::class.java]?.setScaleVector(Vector3(0.0001f))
    }

    private fun showEntity(entity: Entity?) {
        entity?.components[OpacityControllerComponent::class.java]?.opacity = 1f
        entity?.components[TransformComponent::class.java]?.setScaleVector(Vector3.ONE)
    }

    private fun createPlaceholderMesh(name: String): MeshResource {
        val model = MeshModel(
            positions = listOf(
                Vector3(0f, -10f, 0f),
                Vector3(0.001f, -10f, 0f),
                Vector3(0f, -10.001f, 0f),
            ),
            triangleIndices = listOf(0, 1, 2),
            uv0 = listOf(Vector2(0f, 0f), Vector2(1f, 0f), Vector2(0f, 1f)),
        )
        val bounds = BoundingBox(center = Vector3(0f, -10f, 0f), halfExtent = Vector3(0.01f))
        return MeshResource.createWithMeshModel(model = model, bounds = bounds, name = name)
    }

    private fun toMeshModel(data: BuiltMeshData): MeshModel {
        val positions = ArrayList<Vector3>(data.positions.size)
        for (p in data.positions) {
            positions.add(Vector3(p.x, p.y, p.z))
        }
        val uvs = ArrayList<Vector2>(data.uvs.size)
        for ((u, v) in data.uvs) {
            uvs.add(Vector2(u, v))
        }
        return MeshModel(positions = positions, triangleIndices = data.indices, uv0 = uvs)
    }

    private fun toBoundingBox(data: BuiltMeshData): BoundingBox {
        val cx = (data.minBounds.x + data.maxBounds.x) * 0.5f
        val cy = (data.minBounds.y + data.maxBounds.y) * 0.5f
        val cz = (data.minBounds.z + data.maxBounds.z) * 0.5f
        val hx = ((data.maxBounds.x - data.minBounds.x) * 0.5f).coerceAtLeast(0.05f)
        val hy = ((data.maxBounds.y - data.minBounds.y) * 0.5f).coerceAtLeast(0.05f)
        val hz = ((data.maxBounds.z - data.minBounds.z) * 0.5f).coerceAtLeast(0.05f)
        return BoundingBox(center = Vector3(cx, cy, cz), halfExtent = Vector3(hx, hy, hz))
    }

    private fun buildStaticQuadMesh(name: String, width: Float, height: Float): MeshResource {
        val hw = width * 0.5f
        val hh = height * 0.5f
        val positions = listOf(
            Vector3(-hw, -hh, 0f),
            Vector3(hw, -hh, 0f),
            Vector3(-hw, hh, 0f),
            Vector3(hw, hh, 0f),
        )
        val uvs = listOf(
            Vector2(0f, 1f),
            Vector2(1f, 1f),
            Vector2(0f, 0f),
            Vector2(1f, 0f),
        )
        val indices = listOf(0, 1, 2, 2, 1, 3)
        val model = MeshModel(positions = positions, triangleIndices = indices, uv0 = uvs)
        val bounds = BoundingBox(center = Vector3.ZERO, halfExtent = Vector3(hw, hh, 0.05f))
        return MeshResource.createWithMeshModel(model = model, bounds = bounds, name = name)
    }

    /** Full surrounding sphere centered near the reference eye so the viewer sits inside warm Xuan paper. */
    private fun buildSkyDomeMesh(radius: Float, segmentsU: Int, segmentsV: Int): MeshResource {
        val positions = ArrayList<Vector3>()
        val uvs = ArrayList<Vector2>()
        val indices = ArrayList<Int>()
        val centerY = ContractToWorldTransform.REFERENCE_EYE_WORLD.y

        for (v in 0..segmentsV) {
            val tv = v.toFloat() / segmentsV.toFloat()
            val phi = tv * PI.toFloat()
            val y = centerY + radius * cos(phi)
            val ringR = radius * sin(phi)
            for (u in 0..segmentsU) {
                val tu = u.toFloat() / segmentsU.toFloat()
                val theta = tu * (PI.toFloat() * 2f)
                val x = ringR * cos(theta)
                val z = ringR * sin(theta)
                positions.add(Vector3(x, y, z))
                uvs.add(Vector2(tu, tv))
            }
        }
        val stride = segmentsU + 1
        for (v in 0 until segmentsV) {
            for (u in 0 until segmentsU) {
                val i0 = v * stride + u
                val i1 = i0 + 1
                val i2 = i0 + stride
                val i3 = i2 + 1
                indices.add(i0); indices.add(i2); indices.add(i1)
                indices.add(i1); indices.add(i2); indices.add(i3)
            }
        }
        val model = MeshModel(positions = positions, triangleIndices = indices, uv0 = uvs)
        val bounds = BoundingBox(
            center = Vector3(0f, centerY, 0f),
            halfExtent = Vector3(radius, radius, radius),
        )
        return MeshResource.createWithMeshModel(model = model, bounds = bounds, name = "xuan_sky_dome")
    }
}
