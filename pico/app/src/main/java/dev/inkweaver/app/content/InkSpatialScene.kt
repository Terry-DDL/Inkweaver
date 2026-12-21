package dev.inkweaver.app.content

import android.content.Context
import android.util.Log
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureParameter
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
 * Owns all PICO Spatial SDK 6.3.4 3D ECS entities for Inkweaver IW-06B:
 * - Warm Xuan-paper sky dome textured with real fiber grain from `ink_material_xuan.png`
 *   plus soft periodic distant ink-wash cloud currents.
 * - Layered subject-neutral spatial atmosphere (far, midground, floor, and peripheral
 *   foreground cloud wisps + a single batched mesh of tiny floating vermilion flecks).
 * - Three-layer user-authored spatial ink artwork driven strictly from [FreeInkEntrySnapshot]:
 *   1. `SpatialInkStrokesEntity` (opaque sumi core tubes using `ink_material_sumi.png`).
 *   2. `SpatialInkBrushRibbonEntity` (transparent feathered dry/wet edges using
 *      `ink_material_brush_edge.png`, U=REPEAT, V=CLAMP_TO_EDGE).
 *   3. `SpatialInkEchoEntity` (transparent ray-aligned smoky depth echo veil).
 * - Smooth unfold/recede transition with gentle atmospheric drift while entered.
 */
internal class InkSpatialScene {
    val enteredWorldRoot: Entity = Entity().apply {
        setName("InkEnteredWorldRoot")
        components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
    }

    private data class DriftingElement(
        val entity: Entity,
        val basePosition: Vector3,
        val amplitudeX: Float,
        val amplitudeY: Float,
        val speed: Float,
        val phaseOffset: Float,
    )

    private var textures: InkWashTextureSet? = null
    private var initialized: Boolean = false

    private val ownedMeshes = ArrayList<MeshResource>()
    private val ownedMaterials = ArrayList<UnlitMaterial>()
    private val driftingElements = ArrayList<DriftingElement>()

    private var artworkGroupEntity: Entity? = null
    private var strokesEntity: Entity? = null
    private var brushRibbonEntity: Entity? = null
    private var echoEntity: Entity? = null

    private var strokesMesh: MeshResource? = null
    private var brushRibbonMesh: MeshResource? = null
    private var echoMesh: MeshResource? = null

    private var lastAppliedEntryRevision: Int = Int.MIN_VALUE
    private var lastHadContent: Boolean = false
    private var lastHasBrushRibbon: Boolean = false
    private var lastHasEcho: Boolean = false
    private var emptyCleared: Boolean = false

    fun initialize(context: Context, initialEntry: FreeInkEntrySnapshot?) {
        if (initialized) return
        val tex = InkWashTextureSet.create(context)
        textures = tex

        // Layer 0: Warm Xuan rice-paper sky dome surrounding the stationary viewer.
        val skyMesh = trackMesh(buildSkyDomeMesh(radius = 14.0f, segmentsU = 40, segmentsV = 20))
        val skyMat = trackMaterial(
            UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColorTextureParameter(
                    MaterialTextureParameter(texture = tex.xuanSky, sampler = tex.repeatUVSampler)
                )
                setCullingMode(MaterialCullingMode.NONE)
                setApplyToneMapping(false)
            }
        )
        enteredWorldRoot.addChild(ModelEntity(skyMesh, skyMat).apply { setName("XuanSkyDome") })

        // Layer 1: Subject-neutral atmospheric cloud wisps arranged in depth (liubai framing).
        // Far frame wisps leave the central zone luminous for the user's strokes.
        addWisp(
            name = "FarWispUpperLeft",
            tex = tex,
            width = 8.6f,
            height = 4.0f,
            position = Vector3(-2.05f, 2.40f, -6.80f),
            euler = EulerAngles(0f, 12f, -6f),
            opacity = 0.76f,
            ampX = 0.08f,
            ampY = 0.03f,
            speed = 0.24f,
            phase = 0.2f,
        )
        addWisp(
            name = "FarWispLowerRight",
            tex = tex,
            width = 8.4f,
            height = 3.8f,
            position = Vector3(2.15f, 0.88f, -5.90f),
            euler = EulerAngles(0f, -14f, 5f),
            opacity = 0.72f,
            ampX = 0.09f,
            ampY = 0.025f,
            speed = 0.21f,
            phase = 2.1f,
        )

        // Midground wisps strictly behind MIN_WORLD_Z (-2.95 m).
        addWisp(
            name = "MidWispLowerLeft",
            tex = tex,
            width = 5.6f,
            height = 2.5f,
            position = Vector3(-1.85f, 1.05f, -4.15f),
            euler = EulerAngles(0f, 18f, 4f),
            opacity = 0.62f,
            ampX = 0.06f,
            ampY = 0.02f,
            speed = 0.28f,
            phase = 3.8f,
        )
        addWisp(
            name = "MidWispUpperRight",
            tex = tex,
            width = 5.8f,
            height = 2.5f,
            position = Vector3(1.95f, 2.25f, -4.55f),
            euler = EulerAngles(0f, -16f, -5f),
            opacity = 0.58f,
            ampX = 0.07f,
            ampY = 0.025f,
            speed = 0.26f,
            phase = 1.4f,
        )

        // Soft horizontal wash far below the artwork grounding spatial height.
        addWisp(
            name = "FloorMistPlane",
            tex = tex,
            width = 11.0f,
            height = 7.2f,
            position = Vector3(0f, 0.20f, -3.70f),
            euler = EulerAngles(-90f, 0f, 0f),
            opacity = 0.48f,
            ampX = 0.04f,
            ampY = 0.0f,
            speed = 0.18f,
            phase = 4.7f,
        )

        // Subtle peripheral foreground wisp framing the left edge without occluding artwork.
        addWisp(
            name = "ForegroundWispLeft",
            tex = tex,
            width = 2.1f,
            height = 1.0f,
            position = Vector3(-1.42f, 0.96f, -1.55f),
            euler = EulerAngles(0f, 26f, -8f),
            opacity = 0.34f,
            ampX = 0.03f,
            ampY = 0.015f,
            speed = 0.32f,
            phase = 5.2f,
        )

        // Single batched opaque mesh of 5 tiny floating vermilion petal flecks for depth cues.
        val flecksMesh = trackMesh(buildVermilionFlecksMesh())
        val flecksMat = trackMaterial(
            UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4(0.72f, 0.25f, 0.18f, 1.0f))
                setCullingMode(MaterialCullingMode.NONE)
                setApplyToneMapping(false)
            }
        )
        val flecksBasePos = Vector3.ZERO
        val flecksEntity = ModelEntity(flecksMesh, flecksMat).apply {
            setName("VermilionFlecksEntity")
            components[TransformComponent::class.java]?.setPosition(flecksBasePos)
        }
        enteredWorldRoot.addChild(flecksEntity)
        driftingElements.add(
            DriftingElement(
                entity = flecksEntity,
                basePosition = flecksBasePos,
                amplitudeX = 0.035f,
                amplitudeY = 0.025f,
                speed = 0.35f,
                phaseOffset = 0.9f,
            )
        )

        // Layer 2: User-authored spatial ink artwork group (3 coordinated material passes).
        val artworkGroup = Entity().apply {
            setName("SpatialArtworkGroup")
            components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
            components[TransformComponent::class.java]?.setScaleVector(Vector3(0.0001f))
        }

        // Pass 1: Opaque sculpted sumi ink core using IW-06A ink_material_sumi.png.
        val initialStrokesMesh = trackMesh(createPlaceholderMesh("spatial_ink_strokes"))
        strokesMesh = initialStrokesMesh
        val sumiInkMat = trackMaterial(
            UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4(0.92f, 0.90f, 0.87f, 1.0f))
                setBaseColorTextureParameter(
                    MaterialTextureParameter(texture = tex.sumiPigment, sampler = tex.repeatUVSampler)
                )
                setCullingMode(MaterialCullingMode.NONE)
                setApplyToneMapping(false)
            }
        )
        val strokesModelEntity = ModelEntity(initialStrokesMesh, sumiInkMat).apply {
            setName("SpatialInkStrokesEntity")
            components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
            components[TransformComponent::class.java]?.setScaleVector(Vector3(0.0001f))
        }
        strokesEntity = strokesModelEntity
        artworkGroup.addChild(strokesModelEntity)

        // Pass 2: Feathered dry/wet calligraphic edge ribbon using IW-06A ink_material_brush_edge.png.
        val initialBrushMesh = trackMesh(createPlaceholderMesh("spatial_ink_brush_ribbon"))
        brushRibbonMesh = initialBrushMesh
        val brushRibbonMat = trackMaterial(
            UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
                setBaseColor(Color4(1.0f, 1.0f, 1.0f, 1.0f))
                setBaseColorTextureParameter(
                    MaterialTextureParameter(texture = tex.brushEdgeMask, sampler = tex.repeatUClampVSampler)
                )
                setOpacity(0.90f)
                setCullingMode(MaterialCullingMode.NONE)
                setDepthWrite(false)
                setDepthTest(true)
                setApplyToneMapping(false)
            }
        )
        val brushRibbonModelEntity = ModelEntity(initialBrushMesh, brushRibbonMat).apply {
            setName("SpatialInkBrushRibbonEntity")
            components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
            components[TransformComponent::class.java]?.setScaleVector(Vector3(0.0001f))
        }
        brushRibbonEntity = brushRibbonModelEntity
        artworkGroup.addChild(brushRibbonModelEntity)

        // Pass 3: Translucent ray-aligned ink-wash depth echo veil behind each multi-point stroke.
        val initialEchoMesh = trackMesh(createPlaceholderMesh("spatial_ink_echo"))
        echoMesh = initialEchoMesh
        val echoMat = trackMaterial(
            UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
                setBaseColor(Color4(1.0f, 1.0f, 1.0f, 1.0f))
                setBaseColorTextureParameter(
                    MaterialTextureParameter(texture = tex.inkEchoWash, sampler = tex.clampUVSampler)
                )
                setOpacity(0.84f)
                setCullingMode(MaterialCullingMode.NONE)
                setDepthWrite(false)
                setDepthTest(true)
                setApplyToneMapping(false)
            }
        )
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
            driftPhaseSeconds = 0f,
        )
        Log.i(
            SCENE_TAG,
            "Initialized IW-06B spatial scene (meshes=${ownedMeshes.size}, materials=${ownedMaterials.size}, " +
                "drifters=${driftingElements.size})",
        )
    }

    /**
     * Rebuilds the core sumi strokes, feathered brush-edge ribbons, and depth-echo veils from
     * the canonical [FreeInkEntrySnapshot]. Passing null or an empty stroke list immediately hides
     * all artwork so Reset followed by re-entry never displays stale geometry.
     */
    fun applyEnteredArtwork(snapshot: FreeInkEntrySnapshot?) {
        if (!initialized) return

        val hasStrokes = snapshot != null && snapshot.strokes.isNotEmpty()
        if (!hasStrokes) {
            if (lastHadContent || !emptyCleared) {
                hideEntity(strokesEntity)
                hideEntity(brushRibbonEntity)
                hideEntity(echoEntity)
                hideEntity(artworkGroupEntity)
                lastHadContent = false
                lastHasBrushRibbon = false
                lastHasEcho = false
                emptyCleared = true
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
            hideEntity(brushRibbonEntity)
            hideEntity(echoEntity)
            hideEntity(artworkGroupEntity)
            lastHadContent = false
            lastHasBrushRibbon = false
            lastHasEcho = false
            lastAppliedEntryRevision = entry.sourceRevision
            return
        }

        val currentStrokesMesh = strokesMesh
        val currentStrokesEntity = strokesEntity
        if (currentStrokesMesh != null && currentStrokesEntity != null) {
            currentStrokesMesh.replaceWithMeshModel(
                model = toMeshModel(strokesData),
                bounds = toBoundingBox(strokesData),
            )
            currentStrokesEntity.components[ModelComponent::class.java]?.mesh = currentStrokesMesh
            showEntity(currentStrokesEntity)
        }

        val brushData = FreeInkMeshBuilder.buildBrushEdgeRibbonMesh(entry.strokes)
        val currentBrushMesh = brushRibbonMesh
        val currentBrushEntity = brushRibbonEntity
        if (brushData != null && currentBrushMesh != null && currentBrushEntity != null) {
            currentBrushMesh.replaceWithMeshModel(
                model = toMeshModel(brushData),
                bounds = toBoundingBox(brushData),
            )
            currentBrushEntity.components[ModelComponent::class.java]?.mesh = currentBrushMesh
            showEntity(currentBrushEntity)
            lastHasBrushRibbon = true
        } else {
            hideEntity(currentBrushEntity)
            lastHasBrushRibbon = false
        }

        val echoData = FreeInkMeshBuilder.buildInkWashEchoMesh(entry.strokes)
        val currentEchoMesh = echoMesh
        val currentEchoEntity = echoEntity
        if (echoData != null && currentEchoMesh != null && currentEchoEntity != null) {
            currentEchoMesh.replaceWithMeshModel(
                model = toMeshModel(echoData),
                bounds = toBoundingBox(echoData),
            )
            currentEchoEntity.components[ModelComponent::class.java]?.mesh = currentEchoMesh
            showEntity(currentEchoEntity)
            lastHasEcho = true
        } else {
            hideEntity(currentEchoEntity)
            lastHasEcho = false
        }

        showEntity(artworkGroupEntity)
        emptyCleared = false
        lastAppliedEntryRevision = entry.sourceRevision
        lastHadContent = true
        Log.i(
            SCENE_TAG,
            "Applied spatial artwork rev=${entry.sourceRevision} strokes=${entry.strokes.size} " +
                "coreVerts=${strokesData.positions.size} coreTris=${strokesData.indices.size / 3} " +
                "brushTris=${(brushData?.indices?.size ?: 0) / 3} " +
                "echoTris=${(echoData?.indices?.size ?: 0) / 3}",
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
        driftPhaseSeconds: Float = 0f,
    ) {
        val t = InkMeshBuilders.smoothstep(0f, 1f, enterProgress)
        val paperOpacity = 1f - InkMeshBuilders.smoothstep(0f, 0.65f, t)
        val worldOpacity = InkMeshBuilders.smoothstep(0.06f, 0.88f, t)

        // Paper sheet stays crisp and stationary at t == 0, smoothly dissolves & recedes on entry.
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

        // Subtle atmospheric drift on mist wisps & vermilion flecks only while entered.
        if (t > 0.05f) {
            for (d in driftingElements) {
                val angle = driftPhaseSeconds * d.speed + d.phaseOffset
                val ox = sin(angle) * d.amplitudeX * t
                val oy = cos(angle * 0.7f) * d.amplitudeY * t
                d.entity.components[TransformComponent::class.java]?.setPosition(
                    Vector3(d.basePosition.x + ox, d.basePosition.y + oy, d.basePosition.z)
                )
            }
        }

        // Graceful scale-and-ink bloom for the authored artwork when present.
        if (lastHadContent) {
            val strokeReveal = InkMeshBuilders.smoothstep(0.10f, 0.78f, t)
            val veilReveal = InkMeshBuilders.smoothstep(0.22f, 0.95f, t)
            strokesEntity?.components[OpacityControllerComponent::class.java]?.opacity = strokeReveal
            if (lastHasBrushRibbon) {
                brushRibbonEntity?.components[OpacityControllerComponent::class.java]?.opacity = veilReveal
            }
            if (lastHasEcho) {
                echoEntity?.components[OpacityControllerComponent::class.java]?.opacity = veilReveal
            }
            artworkGroupEntity?.components[OpacityControllerComponent::class.java]?.opacity = strokeReveal
            artworkGroupEntity?.components[TransformComponent::class.java]?.apply {
                val scale = 0.90f + 0.10f * t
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
        for (mat in ownedMaterials) {
            mat.close()
        }
        ownedMaterials.clear()
        for (mesh in ownedMeshes) {
            mesh.close()
        }
        ownedMeshes.clear()
        driftingElements.clear()
        textures?.close()
        textures = null
        enteredWorldRoot.destroy(true)
        strokesMesh = null
        brushRibbonMesh = null
        echoMesh = null
        strokesEntity = null
        brushRibbonEntity = null
        echoEntity = null
        artworkGroupEntity = null
        emptyCleared = false
        initialized = false
    }

    private fun trackMesh(mesh: MeshResource): MeshResource {
        ownedMeshes.add(mesh)
        return mesh
    }

    private fun trackMaterial(material: UnlitMaterial): UnlitMaterial {
        ownedMaterials.add(material)
        return material
    }

    private fun addWisp(
        name: String,
        tex: InkWashTextureSet,
        width: Float,
        height: Float,
        position: Vector3,
        euler: EulerAngles,
        opacity: Float,
        ampX: Float,
        ampY: Float,
        speed: Float,
        phase: Float,
    ) {
        val mat = trackMaterial(
            UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
                setBaseColorTextureParameter(
                    MaterialTextureParameter(texture = tex.cloudWisp, sampler = tex.clampUVSampler)
                )
                setOpacity(opacity)
                setCullingMode(MaterialCullingMode.NONE)
                setDepthWrite(false)
                setApplyToneMapping(false)
            }
        )
        val mesh = trackMesh(buildStaticQuadMesh(name.lowercase(), width = width, height = height))
        val entity = ModelEntity(mesh, mat).apply {
            setName(name)
            components[TransformComponent::class.java]?.apply {
                setPosition(position)
                setEulerAngles(euler)
            }
        }
        enteredWorldRoot.addChild(entity)
        driftingElements.add(
            DriftingElement(
                entity = entity,
                basePosition = position,
                amplitudeX = ampX,
                amplitudeY = ampY,
                speed = speed,
                phaseOffset = phase,
            )
        )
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

    /** Five tiny diamond vermilion flecks scattered across outer negative space (10 tris total). */
    private fun buildVermilionFlecksMesh(): MeshResource {
        data class FleckSpec(val x: Float, val y: Float, val z: Float, val size: Float, val tilt: Float)
        val specs = listOf(
            FleckSpec(-1.46f, 1.92f, -2.55f, 0.015f, 0.45f),
            FleckSpec(-1.24f, 1.18f, -1.95f, 0.012f, -0.60f),
            FleckSpec(1.42f, 2.04f, -3.10f, 0.016f, 0.30f),
            FleckSpec(1.28f, 1.24f, -2.35f, 0.013f, -0.40f),
            FleckSpec(1.66f, 1.62f, -2.85f, 0.011f, -0.75f),
        )
        val positions = ArrayList<Vector3>(specs.size * 4)
        val uvs = ArrayList<Vector2>(specs.size * 4)
        val indices = ArrayList<Int>(specs.size * 6)
        for (spec in specs) {
            val base = positions.size
            val c = cos(spec.tilt)
            val s = sin(spec.tilt)
            val w = spec.size
            val h = spec.size * 0.52f
            fun p(lx: Float, ly: Float, lz: Float) = Vector3(
                spec.x + lx * c - ly * s,
                spec.y + lx * s + ly * c,
                spec.z + lz,
            )
            positions.add(p(-w, 0f, 0f))
            positions.add(p(0f, h, 0.004f))
            positions.add(p(w, 0f, 0f))
            positions.add(p(0f, -h, -0.004f))
            uvs.add(Vector2(0f, 0.5f))
            uvs.add(Vector2(0.5f, 1f))
            uvs.add(Vector2(1f, 0.5f))
            uvs.add(Vector2(0.5f, 0f))
            indices.add(base); indices.add(base + 1); indices.add(base + 2)
            indices.add(base); indices.add(base + 2); indices.add(base + 3)
        }
        val model = MeshModel(positions = positions, triangleIndices = indices, uv0 = uvs)
        val bounds = BoundingBox(center = Vector3(0f, 1.6f, -2.6f), halfExtent = Vector3(2.0f, 1.2f, 1.3f))
        return MeshResource.createWithMeshModel(model = model, bounds = bounds, name = "vermilion_flecks")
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
