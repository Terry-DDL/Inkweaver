package dev.inkweaver.app.content

import android.util.Log
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.PrimitiveType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.ecs.resource.TextureResource
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val SCENE_TAG = "InkSpatialScene"

/**
 * Owns all PICO Spatial SDK 6.3.4 3D ECS entities for Inkweaver IW-04:
 * - Paper-edit 3D overlay (`edit3DRoot`): live 3D lifted ink tube, reference-eye-aligned
 *   depth veil ribbon, vermilion grip bead, and live 3D ridge preview.
 * - Entered landscape (`enteredWorldRoot`): warm Xuan paper sky dome, tranquil water wash,
 *   low symmetrical distant mountain range, mid mist veil, monumental hero mountain + crest
 *   stroke (driven solely by the active [StrokeFrameSnapshot] / [EntrySnapshot]), and low
 *   foreground mist band + quiet edge framing banks.
 */
internal class InkSpatialScene(
    val sampleCount: Int = WhaleStrokeState.SAMPLE_COUNT,
) {
    val edit3DRoot: Entity = Entity().apply {
        setName("InkEdit3DRoot")
        components[OpacityControllerComponent::class.java] = OpacityControllerComponent(1f)
    }

    val enteredWorldRoot: Entity = Entity().apply {
        setName("InkEnteredWorldRoot")
        components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
    }

    private var textures: InkWashTextureSet? = null
    private var initialized: Boolean = false

    // Dynamic meshes updated from a single StrokeFrameSnapshot
    private var inkTubeMesh: MeshResource? = null
    private var inkVeilMesh: MeshResource? = null
    private var previewRidgeMesh: MeshResource? = null
    private var heroMountainMesh: MeshResource? = null
    private var heroCrestMesh: MeshResource? = null

    private var gripBeadEntity: Entity? = null
    private var heroGroupEntity: Entity? = null
    private var previewGroupEntity: Entity? = null
    private var inkVeilMaterial: UnlitMaterial? = null

    // Reusable scratch buffers (zero per-frame heap allocations during drags)
    private val tubePosBuffer = FloatArray(InkMeshBuilders.tubeVertexCount(sampleCount) * 3)
    private val veilPosBuffer = FloatArray(InkMeshBuilders.veilVertexCount(sampleCount) * 3)
    private val previewPosUvBuffer = FloatArray(InkMeshBuilders.ridgeVertexCount(sampleCount) * 5)
    private val heroPosUvBuffer = FloatArray(InkMeshBuilders.ridgeVertexCount(sampleCount) * 5)
    private val heroCrestBuffer = FloatArray(InkMeshBuilders.veilVertexCount(sampleCount) * 3)
    private val previewIndicesInt = InkMeshBuilders.buildRidgeIndices(sampleCount).map { it.toInt() and 0xFFFF }
    private val heroIndicesInt = InkMeshBuilders.buildRidgeIndices(sampleCount).map { it.toInt() and 0xFFFF }
    private val previewBounds = BoundingBox(
        center = Vector3(0f, RidgeSceneMapping.PREVIEW_BASE_Y + 0.16f, RidgeSceneMapping.PREVIEW_Z),
        halfExtent = Vector3(0.55f, 0.38f, 0.16f),
    )
    private val heroBounds = BoundingBox(
        center = Vector3(0f, RidgeSceneMapping.HERO_BASE_Y + 1.8f, RidgeSceneMapping.HERO_Z),
        halfExtent = Vector3(6.2f, 3.5f, 2.5f),
    )
    private var previewCrestMesh: MeshResource? = null
    private val previewCrestBuffer = FloatArray(InkMeshBuilders.veilVertexCount(sampleCount) * 3)

    private var lastAppliedRevision: Int = -1
    private var lastHeroRevision: Int = -1

    fun initialize(initialFrame: StrokeFrameSnapshot) {
        if (initialized) return
        val tex = InkWashTextureSet.create()
        textures = tex

        // 1. Paper-edit 3D ink tube (deep sumi charcoal, opaque, double-sided).
        val tubeMesh = createDynamicPosMesh(
            name = "ink_lifted_tube",
            vertexCount = InkMeshBuilders.tubeVertexCount(sampleCount),
            indices = InkMeshBuilders.buildInkTubeIndices(sampleCount),
            bounds = BoundingBox(
                center = Vector3(0f, 1.48f, -1.17f),
                halfExtent = Vector3(0.45f, 0.25f, 0.22f),
            ),
        )
        inkTubeMesh = tubeMesh
        val inkTubeMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.11f, 0.11f, 0.10f, 1f))
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
        }
        edit3DRoot.addChild(ModelEntity(tubeMesh, inkTubeMat).apply { setName("InkTubeEntity") })

        // 2. Depth veil ribbon connecting paper anchor to lifted 3D ink point.
        // Zero silhouette error from the fixed front reference eye; reveals lift from side view.
        val veilMesh = createDynamicPosMesh(
            name = "ink_depth_veil",
            vertexCount = InkMeshBuilders.veilVertexCount(sampleCount),
            indices = InkMeshBuilders.buildStripIndices(sampleCount),
            bounds = BoundingBox(
                center = Vector3(0f, 1.48f, -1.17f),
                halfExtent = Vector3(0.45f, 0.25f, 0.22f),
            ),
        )
        inkVeilMesh = veilMesh
        val veilMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColor(Color4(0.18f, 0.27f, 0.34f, 1f))
            setOpacity(0.28f)
            setCullingMode(MaterialCullingMode.NONE)
            setDepthWrite(false)
            setApplyToneMapping(false)
        }
        inkVeilMaterial = veilMat
        edit3DRoot.addChild(ModelEntity(veilMesh, veilMat).apply { setName("InkVeilEntity") })

        // 3. Vermilion grip bead sitting directly on the lifted 3D ink curve at selectedIndex.
        val beadMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.72f, 0.23f, 0.16f, 1f))
            setApplyToneMapping(false)
        }
        val bead = ModelEntity(MeshResource.createSphere(0.014f), beadMat).apply {
            setName("InkGripBead")
        }
        gripBeadEntity = bead
        edit3DRoot.addChild(bead)

        // 4. Live 3D ridge preview hovering cleanly above the paper sheet.
        // Uses MeshModel + replaceWithMeshModel for guaranteed clean UV0 sumi-ink wash rendering.
        val previewGroup = Entity().apply { setName("LiveRidgePreviewGroup") }

        // Quiet warm Xuan rice-paper backing strip so the live ridge always reads clearly over room clutter.
        val backingMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColor(Color4(0.96f, 0.93f, 0.88f, 1f))
            setOpacity(0.90f)
            setCullingMode(MaterialCullingMode.NONE)
            setDepthWrite(false)
            setApplyToneMapping(false)
        }
        previewGroup.addChild(
            ModelEntity(
                buildStaticQuadMesh("preview_paper_backing", width = RidgeSceneMapping.PREVIEW_WIDTH_SCALE * 1.14f, height = 0.37f),
                backingMat,
            ).apply {
                components[TransformComponent::class.java]?.setPosition(
                    Vector3(0f, RidgeSceneMapping.PREVIEW_BASE_Y + 0.17f, RidgeSceneMapping.PREVIEW_Z - 0.075f)
                )
            }
        )

        val previewMesh = createInitialRidgeMeshModel("live_ridge_preview", initialFrame, isHero = false)
        previewRidgeMesh = previewMesh
        val previewMat = createWashMaterial(tex.previewInkWash, transparent = false)
        previewGroup.addChild(ModelEntity(previewMesh, previewMat).apply { setName("LiveRidgePreview") })

        val prevCrestMesh = createDynamicPosMesh(
            name = "preview_ridge_crest",
            vertexCount = InkMeshBuilders.veilVertexCount(sampleCount),
            indices = InkMeshBuilders.buildStripIndices(sampleCount),
            bounds = previewBounds,
        )
        previewCrestMesh = prevCrestMesh
        val prevCrestMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.09f, 0.10f, 0.11f, 1f))
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
        }
        previewGroup.addChild(ModelEntity(prevCrestMesh, prevCrestMat).apply { setName("PreviewCrestStroke") })

        // Subtle warm paper baseline bar directly under the preview ridge so growth reads clearly.
        val previewBaseMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColor(Color4(0.42f, 0.38f, 0.32f, 1f))
            setOpacity(0.65f)
            setApplyToneMapping(false)
        }
        val previewBase = ModelEntity(
            MeshResource.createBox(Vector3(RidgeSceneMapping.PREVIEW_WIDTH_SCALE * 1.04f, 0.004f, 0.004f)),
            previewBaseMat,
        ).apply {
            components[TransformComponent::class.java]?.setPosition(
                Vector3(0f, RidgeSceneMapping.PREVIEW_BASE_Y, RidgeSceneMapping.PREVIEW_Z + 0.02f)
            )
        }
        previewGroup.addChild(previewBase)
        previewGroupEntity = previewGroup
        edit3DRoot.addChild(previewGroup)

        // 5. Entered landscape (5-layer original Chinese ink-wash mountainscape).
        buildEnteredLandscapeLayers(tex, initialFrame)

        initialized = true
        applyEditFrame(initialFrame)
        applyHeroFrame(initialFrame)
        applyTransition(
            enterProgress = 0f,
            paperEntity = null,
            paperBaseScale = 1f,
            enteredControlsEntity = null,
            controlsBaseScale = 1f,
        )
        Log.i(SCENE_TAG, "Initialized 3D ink scene (samples=$sampleCount)")
    }

    private fun buildEnteredLandscapeLayers(tex: InkWashTextureSet, initialFrame: StrokeFrameSnapshot) {
        // Layer 0a: Warm Xuan rice-paper sky dome surrounding viewer (hides passthrough cleanly).
        val skyMesh = buildSkyDomeMesh(radius = 14.0f, segmentsU = 36, segmentsV = 18)
        val skyMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColorTexture(tex.xuanSky)
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
        }
        enteredWorldRoot.addChild(ModelEntity(skyMesh, skyMat).apply { setName("XuanSkyDome") })

        // Layer 0b: Tranquil warm parchment water plane below the mountains.
        val waterMesh = buildStaticQuadMesh(
            name = "ink_water_plane",
            width = 24f,
            height = 14f,
        )
        val waterMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColorTexture(tex.waterWash)
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
        }
        enteredWorldRoot.addChild(ModelEntity(waterMesh, waterMat).apply {
            setName("InkWaterPlane")
            components[TransformComponent::class.java]?.apply {
                setPosition(Vector3(0f, RidgeSceneMapping.HERO_BASE_Y - 0.02f, -6.2f))
                setEulerAngles(EulerAngles(-90f, 0f, 0f))
            }
        })

        // Layer 1: Low, calm, symmetrical distant mountain range (strictly lower & paler than hero peak).
        val distantMesh = buildDistantSymmetricalRangeMesh(
            name = "distant_mountains",
            zCenter = -10.8f,
            baseY = RidgeSceneMapping.HERO_BASE_Y,
            halfWidth = 10.5f,
            maxHeight = 1.60f,
        )
        val distantMat = createWashMaterial(tex.distantMountainWash, transparent = true)
        enteredWorldRoot.addChild(ModelEntity(distantMesh, distantMat).apply { setName("DistantMountains") })

        // Layer 2: Soft translucent mid-distance mist veil between distant range and hero mountain.
        val midMistMesh = buildStaticQuadMesh(name = "mid_mist_veil", width = 18f, height = 3.2f)
        val midMistMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColorTexture(tex.mistBand)
            setOpacity(0.72f)
            setCullingMode(MaterialCullingMode.NONE)
            setDepthWrite(false)
            setApplyToneMapping(false)
        }
        enteredWorldRoot.addChild(ModelEntity(midMistMesh, midMistMat).apply {
            setName("MidMistVeil")
            components[TransformComponent::class.java]?.setPosition(
                Vector3(0f, RidgeSceneMapping.HERO_BASE_Y + 1.15f, -8.5f)
            )
        })

        // Layer 3: Monumental hero mountain + crisp crest stroke (driven strictly by EntrySnapshot).
        val heroGroup = Entity().apply {
            setName("HeroMountainGroup")
            components[TransformComponent::class.java]?.setPosition(Vector3.ZERO)
        }
        val heroMesh = createInitialRidgeMeshModel("hero_mountain_ridge", initialFrame, isHero = true)
        heroMountainMesh = heroMesh
        val heroMat = createWashMaterial(tex.heroInkWash, transparent = false)
        heroGroup.addChild(ModelEntity(heroMesh, heroMat).apply { setName("HeroMountain") })

        val crestMesh = createDynamicPosMesh(
            name = "hero_ridge_crest",
            vertexCount = InkMeshBuilders.veilVertexCount(sampleCount),
            indices = InkMeshBuilders.buildStripIndices(sampleCount),
            bounds = heroBounds,
        )
        heroCrestMesh = crestMesh
        val crestMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(0.08f, 0.09f, 0.10f, 1f))
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
        }
        heroGroup.addChild(ModelEntity(crestMesh, crestMat).apply { setName("HeroCrestStroke") })
        heroGroupEntity = heroGroup
        enteredWorldRoot.addChild(heroGroup)

        // Layer 4: Low foreground mist band strictly beneath the hero ridge crest.
        val fgMistMesh = buildStaticQuadMesh(name = "fg_mist_band", width = 16f, height = 1.10f)
        val fgMistMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColorTexture(tex.mistBand)
            setOpacity(0.72f)
            setCullingMode(MaterialCullingMode.NONE)
            setDepthWrite(false)
            setApplyToneMapping(false)
        }
        enteredWorldRoot.addChild(ModelEntity(fgMistMesh, fgMistMat).apply {
            setName("ForegroundMistBand")
            components[TransformComponent::class.java]?.setPosition(
                Vector3(0f, RidgeSceneMapping.HERO_BASE_Y + 0.24f, -4.85f)
            )
        })

        // Subtle symmetrical extreme-edge foreground rock silhouettes for depth framing.
        val fgBankMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColorTexture(tex.distantMountainWash)
            setOpacity(0.55f)
            setCullingMode(MaterialCullingMode.NONE)
            setDepthWrite(false)
            setApplyToneMapping(false)
        }
        enteredWorldRoot.addChild(ModelEntity(
            buildCornerBankMesh("left_corner_bank", xCenter = -4.2f, width = 2.6f, height = 0.72f, z = -3.8f),
            fgBankMat,
        ))
        enteredWorldRoot.addChild(ModelEntity(
            buildCornerBankMesh("right_corner_bank", xCenter = 4.2f, width = 2.6f, height = 0.72f, z = -3.8f),
            fgBankMat,
        ))
    }

    /** Updates the paper-edit 3D ink tube, veil, grip bead, and live ridge preview from one frame. */
    fun applyEditFrame(frameSnapshot: StrokeFrameSnapshot) {
        if (!initialized) return
        if (frameSnapshot.revision == lastAppliedRevision) return
        lastAppliedRevision = frameSnapshot.revision

        val inkContract = frameSnapshot.frame.ink
        val sourcePaper = frameSnapshot.paperSnapshot.sourcePoints
        val ridgeContract = frameSnapshot.frame.ridge

        val inkWorld = inkContract.map(ContractToWorldTransform::inkToWorld)
        val paperWorld = sourcePaper.map(ContractToWorldTransform::paperToWorld)

        InkMeshBuilders.writeInkTubeVertices(inkWorld, tubePosBuffer)
        inkTubeMesh?.updateRawMeshVertexBuffer(bufferSlot = 0) { buffer ->
            writeFloatArray(buffer, tubePosBuffer)
        }

        InkMeshBuilders.writeDepthVeilVertices(paperWorld, inkWorld, veilPosBuffer)
        inkVeilMesh?.updateRawMeshVertexBuffer(bufferSlot = 0) { buffer ->
            writeFloatArray(buffer, veilPosBuffer)
        }

        // Keep veil soft when lifted, invisible at rest.
        val hasLift = frameSnapshot.paperSnapshot.depthsMeters.any { it > 0.002f }
        inkVeilMaterial?.setOpacity(if (hasLift) 0.40f else 0.0f)

        val selIdx = frameSnapshot.paperSnapshot.selectedIndex.coerceIn(0, inkWorld.lastIndex)
        val gripPos = inkWorld[selIdx]
        gripBeadEntity?.components[TransformComponent::class.java]?.setPosition(
            Vector3(gripPos.x, gripPos.y, gripPos.z + 0.006f)
        )

        InkMeshBuilders.writeRidgePosUvVertices(
            ridge = ridgeContract,
            baseY = RidgeSceneMapping.PREVIEW_BASE_Y,
            zCenter = RidgeSceneMapping.PREVIEW_Z,
            widthScale = RidgeSceneMapping.PREVIEW_WIDTH_SCALE,
            heightScale = RidgeSceneMapping.PREVIEW_HEIGHT_SCALE,
            frontDepth = RidgeSceneMapping.PREVIEW_FRONT_DEPTH,
            backDepth = RidgeSceneMapping.PREVIEW_BACK_DEPTH,
            outInterleaved = previewPosUvBuffer,
        )
        previewRidgeMesh?.replaceWithMeshModel(
            model = buildRidgeModelFromInterleaved(previewPosUvBuffer, previewIndicesInt),
            bounds = previewBounds,
        )

        InkMeshBuilders.writeCrestRibbonVertices(
            ridge = ridgeContract,
            baseY = RidgeSceneMapping.PREVIEW_BASE_Y,
            zCenter = RidgeSceneMapping.PREVIEW_Z + 0.008f,
            widthScale = RidgeSceneMapping.PREVIEW_WIDTH_SCALE,
            heightScale = RidgeSceneMapping.PREVIEW_HEIGHT_SCALE,
            thicknessMeters = 0.0045f,
            outPositions = previewCrestBuffer,
        )
        previewCrestMesh?.updateRawMeshVertexBuffer(bufferSlot = 0) { buffer ->
            writeFloatArray(buffer, previewCrestBuffer)
        }
    }

    /** Updates the entered hero mountain and crest stroke from an immutable [StrokeFrameSnapshot]. */
    fun applyHeroFrame(frameSnapshot: StrokeFrameSnapshot) {
        if (!initialized) return
        if (frameSnapshot.revision == lastHeroRevision) return
        lastHeroRevision = frameSnapshot.revision

        val ridgeContract = frameSnapshot.frame.ridge
        InkMeshBuilders.writeRidgePosUvVertices(
            ridge = ridgeContract,
            baseY = RidgeSceneMapping.HERO_BASE_Y,
            zCenter = RidgeSceneMapping.HERO_Z,
            widthScale = RidgeSceneMapping.HERO_WIDTH_SCALE,
            heightScale = RidgeSceneMapping.HERO_HEIGHT_SCALE,
            frontDepth = RidgeSceneMapping.HERO_FRONT_DEPTH,
            backDepth = RidgeSceneMapping.HERO_BACK_DEPTH,
            outInterleaved = heroPosUvBuffer,
        )
        heroMountainMesh?.replaceWithMeshModel(
            model = buildRidgeModelFromInterleaved(heroPosUvBuffer, heroIndicesInt),
            bounds = heroBounds,
        )

        InkMeshBuilders.writeCrestRibbonVertices(
            ridge = ridgeContract,
            baseY = RidgeSceneMapping.HERO_BASE_Y,
            zCenter = RidgeSceneMapping.HERO_Z + 0.035f,
            widthScale = RidgeSceneMapping.HERO_WIDTH_SCALE,
            heightScale = RidgeSceneMapping.HERO_HEIGHT_SCALE,
            thicknessMeters = 0.042f,
            outPositions = heroCrestBuffer,
        )
        heroCrestMesh?.updateRawMeshVertexBuffer(bufferSlot = 0) { buffer ->
            writeFloatArray(buffer, heroCrestBuffer)
        }
    }

    /**
     * Drives the restrained unfold/recede transition around the stationary viewer:
     * `enterProgress == 0f` = Paper Edit mode; `enterProgress == 1f` = Entered Landscape mode.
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
        val editOpacity = 1f - InkMeshBuilders.smoothstep(0f, 0.62f, t)
        val worldOpacity = InkMeshBuilders.smoothstep(0.12f, 0.92f, t)

        // Paper sheet recedes slightly back and settles downward as the world opens around the viewer.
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

        // Paper-edit 3D ink & live ridge preview fade gently and hide completely once entered.
        edit3DRoot.components[OpacityControllerComponent::class.java]?.opacity = editOpacity
        edit3DRoot.components[TransformComponent::class.java]?.apply {
            if (t >= 0.96f) {
                setScaleVector(Vector3(0.001f))
            } else {
                setScaleVector(Vector3.ONE)
            }
        }
        previewGroupEntity?.components[TransformComponent::class.java]?.apply {
            setPosition(Vector3(0f, 0.06f * t, -0.35f * t))
        }

        // Entered Chinese ink-wash world unfolds smoothly around the stationary viewer.
        enteredWorldRoot.components[OpacityControllerComponent::class.java]?.opacity = worldOpacity
        enteredWorldRoot.components[TransformComponent::class.java]?.apply {
            if (t <= 0.002f) {
                setScaleVector(Vector3(0.001f))
            } else {
                setScaleVector(Vector3.ONE)
            }
        }
        heroGroupEntity?.components[TransformComponent::class.java]?.apply {
            val scaleY = 0.72f + 0.28f * t
            val yOffset = RidgeSceneMapping.HERO_BASE_Y * (1f - scaleY)
            setPosition(Vector3(0f, yOffset, 0f))
            setScaleVector(Vector3(1f, scaleY, 1f))
        }

        // Quiet Return / Reset control pill visible only inside the entered landscape.
        enteredControlsEntity?.let { ctrl ->
            val ctrlAlpha = InkMeshBuilders.smoothstep(0.62f, 0.98f, t)
            ctrl.components[OpacityControllerComponent::class.java]?.opacity = ctrlAlpha
            ctrl.components[TransformComponent::class.java]?.apply {
                if (t < 0.55f) {
                    setPosition(Vector3(0f, -10f, 5f))
                    setScaleVector(Vector3(0.001f))
                } else {
                    setPosition(Vector3(0f, 0.92f, -1.35f))
                    setScaleVector(Vector3(controlsBaseScale))
                }
            }
        }
    }

    fun release() {
        textures?.close()
        textures = null
        edit3DRoot.destroy(true)
        enteredWorldRoot.destroy(true)
        inkTubeMesh = null
        inkVeilMesh = null
        previewRidgeMesh = null
        previewCrestMesh = null
        heroMountainMesh = null
        heroCrestMesh = null
        initialized = false
    }

    private fun createInitialRidgeMeshModel(
        name: String,
        frameSnapshot: StrokeFrameSnapshot,
        isHero: Boolean,
    ): MeshResource {
        val buf = if (isHero) heroPosUvBuffer else previewPosUvBuffer
        val idx = if (isHero) heroIndicesInt else previewIndicesInt
        val bounds = if (isHero) heroBounds else previewBounds
        InkMeshBuilders.writeRidgePosUvVertices(
            ridge = frameSnapshot.frame.ridge,
            baseY = if (isHero) RidgeSceneMapping.HERO_BASE_Y else RidgeSceneMapping.PREVIEW_BASE_Y,
            zCenter = if (isHero) RidgeSceneMapping.HERO_Z else RidgeSceneMapping.PREVIEW_Z,
            widthScale = if (isHero) RidgeSceneMapping.HERO_WIDTH_SCALE else RidgeSceneMapping.PREVIEW_WIDTH_SCALE,
            heightScale = if (isHero) RidgeSceneMapping.HERO_HEIGHT_SCALE else RidgeSceneMapping.PREVIEW_HEIGHT_SCALE,
            frontDepth = if (isHero) RidgeSceneMapping.HERO_FRONT_DEPTH else RidgeSceneMapping.PREVIEW_FRONT_DEPTH,
            backDepth = if (isHero) RidgeSceneMapping.HERO_BACK_DEPTH else RidgeSceneMapping.PREVIEW_BACK_DEPTH,
            outInterleaved = buf,
        )
        return MeshResource.createWithMeshModel(
            model = buildRidgeModelFromInterleaved(buf, idx),
            bounds = bounds,
            name = name,
        )
    }

    private fun buildRidgeModelFromInterleaved(
        interleaved: FloatArray,
        indices: List<Int>,
    ): MeshModel {
        val vCount = InkMeshBuilders.ridgeVertexCount(sampleCount)
        val positions = ArrayList<Vector3>(vCount)
        val uvs = ArrayList<Vector2>(vCount)
        var i = 0
        repeat(vCount) {
            positions.add(Vector3(interleaved[i], interleaved[i + 1], interleaved[i + 2]))
            uvs.add(Vector2(interleaved[i + 3], interleaved[i + 4]))
            i += 5
        }
        return MeshModel(positions = positions, triangleIndices = indices, uv0 = uvs)
    }

    private fun createWashMaterial(texture: TextureResource, transparent: Boolean): UnlitMaterial =
        UnlitMaterial.create(if (transparent) BlendingMode.TRANSPARENT else BlendingMode.OPAQUE).apply {
            setBaseColorTexture(texture)
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false)
            if (transparent) setDepthWrite(false)
        }

    private fun createDynamicPosMesh(
        name: String,
        vertexCount: Int,
        indices: ShortArray,
        bounds: BoundingBox,
    ): MeshResource {
        val descriptor = RawMeshDescriptorBuilder().use { builder ->
            builder
                .streamLayout(RawMeshStreamLayout(bufferSlot = 0, stride = 12))
                .streamAttribute(
                    RawMeshStreamAttribute(
                        attribute = MeshVertexAttribute.POSITION,
                        valueType = MeshVertexAttributeType.FLOAT3,
                    )
                )
                .vertexCount(vertexCount)
                .indexCount(indices.size)
                .indexType(MeshIndexSizeType.UNSIGNED_SHORT)
                .isDynamic(true)
                .boundingBox(bounds)
                .addSubMesh(0, indices.size, 0, name, PrimitiveType.TRIANGLES)
                .build()
        }
        return descriptor.use { desc ->
            RawMesh.create(desc).use { raw ->
                check(raw.populateVertexBuffer(0) { buf ->
                    for (i in 0 until vertexCount * 3) {
                        buf.putFloat(i * Float.SIZE_BYTES, 0f)
                    }
                    true
                })
                check(raw.populateIndicesBuffer { buf ->
                    for (i in indices.indices) {
                        buf.putShort(i * Short.SIZE_BYTES, indices[i])
                    }
                    true
                })
                MeshResource.createWithRawMesh(raw, name)
            }
        }
    }

    private fun writeFloatArray(buffer: ByteBuffer, data: FloatArray): Boolean {
        for (i in data.indices) {
            buffer.putFloat(i * Float.SIZE_BYTES, data[i])
        }
        return true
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

    /** Calm symmetrical low distant mountain layer purely for atmospheric depth. */
    private fun buildDistantSymmetricalRangeMesh(
        name: String,
        zCenter: Float,
        baseY: Float,
        halfWidth: Float,
        maxHeight: Float,
    ): MeshResource {
        val cols = 65
        val positions = ArrayList<Vector3>(cols * 2)
        val uvs = ArrayList<Vector2>(cols * 2)
        val indices = ArrayList<Int>((cols - 1) * 6)
        for (i in 0 until cols) {
            val u = i.toFloat() / (cols - 1).toFloat()
            val x = (u * 2f - 1f) * halfWidth
            // Symmetrical gentle twin shoulders dipping low in the center so hero peaks shine clearly.
            val sym = kotlin.math.abs(u - 0.5f) * 2f
            val h = maxHeight * (0.28f + 0.58f * sin(PI * sym).toFloat() * 0.65f + 0.14f * cos(sym * PI.toFloat() * 3f))
            positions.add(Vector3(x, baseY, zCenter))
            uvs.add(Vector2(u, 0f))
            positions.add(Vector3(x, baseY + h.coerceAtLeast(0.15f), zCenter))
            uvs.add(Vector2(u, 1f))
        }
        for (i in 0 until cols - 1) {
            val a0 = i * 2
            val a1 = a0 + 1
            val b0 = a0 + 2
            val b1 = a0 + 3
            indices.add(a0); indices.add(b0); indices.add(a1)
            indices.add(a1); indices.add(b0); indices.add(b1)
        }
        val model = MeshModel(positions = positions, triangleIndices = indices, uv0 = uvs)
        val bounds = BoundingBox(
            center = Vector3(0f, baseY + maxHeight * 0.5f, zCenter),
            halfExtent = Vector3(halfWidth, maxHeight, 0.2f),
        )
        return MeshResource.createWithMeshModel(model = model, bounds = bounds, name = name)
    }

    private fun buildCornerBankMesh(
        name: String,
        xCenter: Float,
        width: Float,
        height: Float,
        z: Float,
    ): MeshResource {
        val cols = 17
        val positions = ArrayList<Vector3>(cols * 2)
        val uvs = ArrayList<Vector2>(cols * 2)
        val indices = ArrayList<Int>((cols - 1) * 6)
        val baseY = RidgeSceneMapping.HERO_BASE_Y - 0.05f
        for (i in 0 until cols) {
            val u = i.toFloat() / (cols - 1).toFloat()
            val x = xCenter + (u - 0.5f) * width
            val h = height * sin(PI * u).toFloat() * sin(PI * u).toFloat()
            positions.add(Vector3(x, baseY, z))
            uvs.add(Vector2(u, 0f))
            positions.add(Vector3(x, baseY + h, z))
            uvs.add(Vector2(u, 1f))
        }
        for (i in 0 until cols - 1) {
            val a0 = i * 2
            val a1 = a0 + 1
            val b0 = a0 + 2
            val b1 = a0 + 3
            indices.add(a0); indices.add(b0); indices.add(a1)
            indices.add(a1); indices.add(b0); indices.add(b1)
        }
        val model = MeshModel(positions = positions, triangleIndices = indices, uv0 = uvs)
        val bounds = BoundingBox(
            center = Vector3(xCenter, baseY + height * 0.5f, z),
            halfExtent = Vector3(width * 0.6f, height, 0.2f),
        )
        return MeshResource.createWithMeshModel(model = model, bounds = bounds, name = name)
    }
}
