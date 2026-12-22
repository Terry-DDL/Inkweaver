package dev.inkweaver.app.lookgate

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureParameter
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI

private const val TAG = "BlueGreenLookGate"

/**
 * Full PICO Spatial SDK 6.3.4 scene for IW-10A ("Can PICO show this look?").
 *
 * Rendering strategy (verified by SDK probe on Emulator 6.3.1):
 * - `UnlitMaterial` with `applyToneMapping = false`.
 * - Linearized `MeshModel.colors` carry stepped painted wash, height gradient, cunfa rock shade,
 *   and distance mist fade; sRGB textures carry crisp scales, silk weave, mineral grain, ridge
 *   silhouettes, hoof water ripples, and pine needle clusters.
 * - Ink contours use flipped-winding enlarged shells along position-welded smooth normals with
 *   `MaterialCullingMode.BACK` so only back faces draw.
 * - Explicit [DrawOrderGroup] ordering keeps sky -> far/mid/near ridges -> water -> opaque ->
 *   foreground transparent layers clean with zero fighting.
 * - 3.0-second outward colour bloom crossfades in staggered rings:
 *   Qilin sculpture -> 3 concentric water rings -> near rocks/pines/reeds/near mountain ->
 *   near ridge -> mid ridge -> far ridge -> woven-silk sky & cinnabar sun.
 */
internal data class PreparedLookAssets(
    val qilin: QilinSculptureData,
    val world: BlueGreenWorldData,
    val bitmaps: PreparedBlueGreenBitmaps,
    val meshBuildMs: Long,
)

internal class BlueGreenLookScene {
    companion object {
        /** Builds all meshes and CPU bitmaps off the main thread to avoid Android ANR. */
        fun prepareAssets(context: Context): PreparedLookAssets {
            val tMesh = SystemClock.elapsedRealtime()
            val qilin = QilinSculptureBuilder.build()
            val world = BlueGreenWorldBuilder.build()
            val meshBuildMs = SystemClock.elapsedRealtime() - tMesh
            val bitmaps = BlueGreenTextureSet.prepareBitmaps(context)
            return PreparedLookAssets(qilin, world, bitmaps, meshBuildMs)
        }
    }
    val rootEntity: Entity = Entity().apply {
        setName("BlueGreenLookRoot")
    }

    private val drawOrderGroup: DrawOrderGroup = DrawOrderGroup.create()
    private val ownedMeshes = ArrayList<MeshResource>()
    private val ownedMaterials = ArrayList<UnlitMaterial>()
    private var textures: BlueGreenTextureSet? = null

    private data class BloomPair(
        val mono: Entity,
        val color: Entity,
        val fadeOverlay: Entity?,
        val fadeMat: UnlitMaterial?,
        val startT: Float,
        val endT: Float,
    )

    private data class WaterRingOverlay(
        val entity: Entity,
        val mat: UnlitMaterial,
        val startT: Float,
        val endT: Float,
    )

    private val bloomPairs = ArrayList<BloomPair>()
    private val waterOverlays = ArrayList<WaterRingOverlay>()
    private var waterMonoEntity: Entity? = null
    private var waterColorEntity: Entity? = null
    private var waterColorMat: UnlitMaterial? = null
    private var mistEntity: Entity? = null

    private var sculptureTris = 0
    private var steadyWorldTris = 0
    private var totalSteadyTris = 0
    private var peakBloomTris = 0
    private var steadyDrawCalls = 0
    private var bloomPeakDrawCalls = 0
    private var lastAppliedProgress = -1f
    private var initialized = false

    fun initializeFromPrepared(prepared: PreparedLookAssets, initialProgress: Float, enableBloomOverlays: Boolean = false) {
        if (initialized) return
        val tTotal = SystemClock.elapsedRealtime()

        val qilin = prepared.qilin
        val world = prepared.world
        val meshBuildMs = prepared.meshBuildMs

        val tex = BlueGreenTextureSet.uploadPrepared(prepared.bitmaps)
        textures = tex

        val qilinYawDeg = (QilinSculptureBuilder.WORLD_YAW_RAD * 180f / PI.toFloat())
        val qilinPos = Vector3(
            QilinSculptureBuilder.WORLD_POS.x,
            QilinSculptureBuilder.WORLD_POS.y,
            QilinSculptureBuilder.WORLD_POS.z,
        )

        // 0. Sky dome (r = 82 m, opaque with default depthWrite = true so SDK renders cleanly behind world)
        val skyMesh = trackMesh(toMeshResource(world.skyDome, "iw10_sky_dome", includeColors = false))
        val skyMono = addModelEntity(
            name = "SkyMono",
            mesh = skyMesh,
            mat = makeTexMat(tex.skyMono, tex.repeatUClampV, BlendingMode.OPAQUE, MaterialCullingMode.NONE),
            order = 0,
        )
        val skyColorOpaque = addModelEntity(
            name = "SkyColorOpaque",
            mesh = skyMesh,
            mat = makeTexMat(tex.skyColor, tex.repeatUClampV, BlendingMode.OPAQUE, MaterialCullingMode.NONE),
            order = 1,
        )
        val skyFadeMat = if (enableBloomOverlays) {
            makeTexMat(tex.skyColor, tex.repeatUClampV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f)
        } else null
        val skyFade = if (skyFadeMat != null) {
            addModelEntity(name = "SkyColorFade", mesh = skyMesh, mat = skyFadeMat, order = 2)
        } else null
        bloomPairs += BloomPair(skyMono, skyColorOpaque, skyFade, skyFadeMat, startT = 0.72f, endT = 1.00f)

        // 1..3. Three mountain ridge rings (far -> mid -> near, order 10..18)
        val ridgeBloomWindows = listOf(
            0.46f to 0.74f, // near ridge (idx 0)
            0.56f to 0.84f, // mid ridge (idx 1)
            0.64f to 0.94f, // far ridge (idx 2)
        )
        val ridgeOrders = intArrayOf(16, 13, 10)
        for (i in 0 until 3) {
            val rMesh = trackMesh(toMeshResource(world.ridgeRings[i], "iw10_ridge_$i", includeColors = false))
            val rMono = addModelEntity(
                name = "RidgeMono_$i",
                mesh = rMesh,
                mat = makeTexMat(tex.ridgesMono[i], tex.repeatUClampV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false),
                order = ridgeOrders[i],
            )
            val rColor = addModelEntity(
                name = "RidgeColor_$i",
                mesh = rMesh,
                mat = makeTexMat(tex.ridgesColor[i], tex.repeatUClampV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false),
                order = ridgeOrders[i] + 1,
            )
            val (sT, eT) = ridgeBloomWindows[i]
            bloomPairs += BloomPair(rMono, rColor, null, null, startT = sT, endT = eT)
        }

        // 4. Water disc (mono base + 3 expanding concentric color rings for bloom + steady full water disc)
        val waterMesh = trackMesh(toMeshResource(world.waterDisc, "iw10_water_disc", includeColors = false))
        val wMono = addModelEntity(
            name = "WaterMono",
            mesh = waterMesh,
            mat = makeTexMat(tex.waterMono, tex.clampUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false),
            order = 20,
        )
        waterMonoEntity = wMono

        val wColorMat = makeTexMat(tex.waterColor, tex.clampUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false)
        val wColor = addModelEntity(
            name = "WaterColorFull",
            mesh = waterMesh,
            mat = wColorMat,
            order = 21,
        )
        waterColorEntity = wColor
        waterColorMat = wColorMat

        if (enableBloomOverlays) {
            val waterWindows = listOf(0.08f to 0.30f, 0.20f to 0.48f, 0.34f to 0.66f)
            for (i in world.waterBloomRings.indices) {
                val ringMesh = trackMesh(toMeshResource(world.waterBloomRings[i], "iw10_water_ring_$i", includeColors = false))
                val ringMat = makeTexMat(tex.waterColor, tex.clampUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false)
                val ringEnt = addModelEntity(
                    name = "WaterBloomRing_$i",
                    mesh = ringMesh,
                    mat = ringMat,
                    order = 22 + i,
                )
                val (sT, eT) = waterWindows[i]
                waterOverlays += WaterRingOverlay(ringEnt, ringMat, sT, eT)
            }
        }

        // 5. Opaque scene geometry (Qilin, near mountain, pine trunks, rocks, reeds)
        // Qilin sculpture (blooms FIRST: 0.00 -> 0.26)
        bloomPairs += addPaintedPair(
            baseName = "QilinBody",
            mono = qilin.bodyMono,
            color = qilin.bodyColor,
            tex = tex.qilinBodyColor,
            monoTex = tex.qilinBodyMono,
            sampler = tex.repeatUV,
            culling = MaterialCullingMode.BACK,
            order = 30,
            startT = 0.00f,
            endT = 0.26f,
            pos = qilinPos,
            yawDeg = qilinYawDeg,
            fadeOffset = if (enableBloomOverlays) 0.0025f else 0f,
        )

        bloomPairs += addPaintedPair(
            baseName = "QilinDetail",
            mono = qilin.detailsMono,
            color = qilin.detailsColor,
            tex = tex.detailAtlasColor,
            monoTex = tex.detailAtlasMono,
            sampler = tex.clampUV,
            culling = MaterialCullingMode.NONE,
            order = 33,
            startT = 0.04f,
            endT = 0.28f,
            pos = qilinPos,
            yawDeg = qilinYawDeg,
            fadeOffset = if (enableBloomOverlays) 0.0025f else 0f,
        )

        bloomPairs += addContourPair(
            baseName = "QilinContour",
            mono = qilin.contourMono,
            color = qilin.contourColor,
            order = 36,
            startT = 0.00f,
            endT = 0.26f,
            pos = qilinPos,
            yawDeg = qilinYawDeg,
        )

        // Rocks (blooms with near ring: 0.24 -> 0.50)
        bloomPairs += addPaintedPair(
            baseName = "Rocks",
            mono = world.rocksMono,
            color = world.rocksColor,
            tex = tex.mineralGrain,
            monoTex = tex.mineralGrain,
            sampler = tex.repeatUV,
            culling = MaterialCullingMode.BACK,
            order = 38,
            startT = 0.24f,
            endT = 0.50f,
            fadeOffset = if (enableBloomOverlays) 0.004f else 0f,
        )
        bloomPairs += addContourPair(
            baseName = "RocksContour",
            mono = world.rocksContourMono,
            color = world.rocksContourColor,
            order = 41,
            startT = 0.24f,
            endT = 0.50f,
        )

        // Pine trunks + contours (0.28 -> 0.54)
        bloomPairs += addPaintedPair(
            baseName = "PineTrunks",
            mono = world.pineTrunksMono,
            color = world.pineTrunksColor,
            tex = tex.mineralGrain,
            monoTex = tex.mineralGrain,
            sampler = tex.repeatUV,
            culling = MaterialCullingMode.BACK,
            order = 43,
            startT = 0.28f,
            endT = 0.54f,
            fadeOffset = if (enableBloomOverlays) 0.003f else 0f,
        )
        bloomPairs += addContourPair(
            baseName = "PineTrunksContour",
            mono = world.pineTrunksContourMono,
            color = world.pineTrunksContourColor,
            order = 46,
            startT = 0.28f,
            endT = 0.54f,
        )

        // Reeds (0.22 -> 0.44)
        bloomPairs += addPaintedPair(
            baseName = "Reeds",
            mono = world.reedsMono,
            color = world.reedsColor,
            tex = tex.mineralGrain,
            monoTex = tex.mineralGrain,
            sampler = tex.repeatUV,
            culling = MaterialCullingMode.BACK,
            order = 48,
            startT = 0.22f,
            endT = 0.44f,
            fadeOffset = if (enableBloomOverlays) 0.002f else 0f,
        )

        // Near mountain + contour (0.34 -> 0.62)
        bloomPairs += addPaintedPair(
            baseName = "NearMountain",
            mono = world.nearMountainMono,
            color = world.nearMountainColor,
            tex = tex.mineralGrain,
            monoTex = tex.mineralGrain,
            sampler = tex.repeatUV,
            culling = MaterialCullingMode.NONE,
            order = 51,
            startT = 0.34f,
            endT = 0.62f,
            fadeOffset = if (enableBloomOverlays) 0.015f else 0f,
        )
        bloomPairs += addContourPair(
            baseName = "NearMountainContour",
            mono = world.nearMountainContourMono,
            color = world.nearMountainContourColor,
            order = 54,
            startT = 0.34f,
            endT = 0.62f,
        )

        // 6. Transparent foreground details (pine needle fans & mist wisps)
        val needlesMesh = trackMesh(toMeshResource(world.pineNeedles, "iw10_pine_needles", includeColors = false))
        val needlesMono = addModelEntity(
            name = "PineNeedlesMono",
            mesh = needlesMesh,
            mat = makeTexMat(tex.pineNeedleMono, tex.clampUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false),
            order = 60,
        )
        val needlesColor = addModelEntity(
            name = "PineNeedlesColor",
            mesh = needlesMesh,
            mat = makeTexMat(tex.pineNeedleColor, tex.clampUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false),
            order = 61,
        )
        bloomPairs += BloomPair(needlesMono, needlesColor, null, null, startT = 0.30f, endT = 0.56f)

        val mistMesh = trackMesh(toMeshResource(world.mistWisps, "iw10_mist_wisps", includeColors = false))
        mistEntity = addModelEntity(
            name = "MistWisps",
            mesh = mistMesh,
            mat = makeTexMat(tex.mistWisp, tex.clampUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0.58f),
            order = 64,
        )

        // Compute exact budgets for IW-10A reporting
        sculptureTris = qilin.totalTris
        steadyWorldTris = world.steadyWorldTris
        totalSteadyTris = sculptureTris + steadyWorldTris
        peakBloomTris = if (enableBloomOverlays) totalSteadyTris * 2 + world.waterBloomOverlayTris else totalSteadyTris
        steadyDrawCalls = bloomPairs.size + 2 // water + mist
        bloomPeakDrawCalls = if (enableBloomOverlays) bloomPairs.size * 2 + 4 else steadyDrawCalls

        initialized = true
        applyBloomProgress(initialProgress)

        val totalBuildMs = SystemClock.elapsedRealtime() - tTotal
        Log.i(
            TAG,
            "scene_initialized total_build_ms=$totalBuildMs mesh_build_ms=$meshBuildMs texture_build_ms=${tex.buildTimeMs} " +
                "sculpture_tris=$sculptureTris (body=${qilin.bodyTris},details=${qilin.detailTris},contour=${qilin.contourTris}) " +
                "world_tris=$steadyWorldTris total_steady_tris=$totalSteadyTris bloom_peak_tris=$peakBloomTris " +
                "steady_draw_calls=$steadyDrawCalls bloom_peak_draw_calls=$bloomPeakDrawCalls",
        )
    }

    /**
     * Drives the outward colour bloom (`0f` = pure ink on paper, `1f` = full blue-green mineral colour).
     * Cleanly swaps to the single opaque layer at endpoints so steady state has minimal overdraw and draw calls.
     */
    fun applyBloomProgress(progress: Float) {
        if (!initialized) return
        val p = progress.coerceIn(0f, 1f)
        if (kotlin.math.abs(p - lastAppliedProgress) < 0.002f && lastAppliedProgress >= 0f) return
        lastAppliedProgress = p

        for (pair in bloomPairs) {
            val k = InkPaintMath.smoothstep(pair.startT, pair.endT, p)
            when {
                k <= 0.005f -> {
                    setEntityVisible(pair.mono, true, 1f)
                    setEntityVisible(pair.color, false, 0f)
                    setEntityVisible(pair.fadeOverlay, false, 0f)
                }
                k >= 0.995f -> {
                    setEntityVisible(pair.mono, false, 0f)
                    setEntityVisible(pair.color, true, 1f)
                    setEntityVisible(pair.fadeOverlay, false, 0f)
                }
                pair.fadeOverlay != null && pair.fadeMat != null -> {
                    // Zero-Z-fighting transparent offset shell crossfade over opaque mono base
                    setEntityVisible(pair.mono, true, 1f)
                    setEntityVisible(pair.color, false, 0f)
                    pair.fadeMat.setOpacity(k)
                    setEntityVisible(pair.fadeOverlay, true, k)
                }
                else -> {
                    // Already-transparent layer pair (ridges, pine needles)
                    setEntityVisible(pair.mono, true, 1f - k * 0.85f)
                    setEntityVisible(pair.color, true, k)
                }
            }
        }

        // Water disc crossfades via 3 expanding concentric rings from the Qilin's hooves!
        when {
            p <= 0.05f -> {
                setEntityVisible(waterMonoEntity, true, 1f)
                setEntityVisible(waterColorEntity, false, 0f)
                waterOverlays.forEach { setEntityVisible(it.entity, false, 0f) }
            }
            p >= 0.72f -> {
                setEntityVisible(waterMonoEntity, false, 0f)
                setEntityVisible(waterColorEntity, true, 1f)
                waterOverlays.forEach { setEntityVisible(it.entity, false, 0f) }
            }
            else -> {
                setEntityVisible(waterMonoEntity, true, 1f)
                setEntityVisible(waterColorEntity, false, 0f)
                for (ring in waterOverlays) {
                    val rk = InkPaintMath.smoothstep(ring.startT, ring.endT, p)
                    ring.mat.setOpacity(rk)
                    setEntityVisible(ring.entity, rk > 0.01f, rk)
                }
            }
        }
        waterColorMat?.setOpacity(1f)
        setEntityVisible(mistEntity, true, 0.55f + 0.15f * p)
    }

    /** Orbits the entire scene around the Qilin at (0, 0, -7) so emulator views stay inside guardian bounds. */
    fun setOrbitAroundQilinDegrees(deg: Float) {
        if (deg == 0f) {
            rootEntity.components[TransformComponent::class.java]?.apply {
                setPosition(Vector3.ZERO)
                setEulerAngles(EulerAngles(0f, 0f, 0f))
            }
            return
        }
        val rad = deg * (PI.toFloat() / 180f)
        val c = kotlin.math.cos(rad)
        val s = kotlin.math.sin(rad)
        val qz = QilinSculptureBuilder.WORLD_POS.z // -7f
        // Rotate world around (0, 0, qz): p' = R*(p - pivot) + pivot -> offset = pivot - R*pivot
        val tx = -qz * s
        val tz = qz * (1f - c)
        rootEntity.components[TransformComponent::class.java]?.apply {
            setPosition(Vector3(tx, 0f, tz))
            setEulerAngles(EulerAngles(0f, deg, 0f))
        }
    }

    fun release() {
        ownedMaterials.forEach { it.close() }
        ownedMaterials.clear()
        ownedMeshes.forEach { it.close() }
        ownedMeshes.clear()
        textures?.close()
        textures = null
        bloomPairs.clear()
        waterOverlays.clear()
        rootEntity.destroy(true)
        initialized = false
    }

    private fun addPaintedPair(
        baseName: String,
        mono: PaintedMesh,
        color: PaintedMesh,
        tex: TextureResource,
        monoTex: TextureResource,
        sampler: MaterialTextureSampler,
        culling: MaterialCullingMode,
        order: Int,
        startT: Float,
        endT: Float,
        pos: Vector3 = Vector3.ZERO,
        yawDeg: Float = 0f,
        fadeOffset: Float = 0f,
    ): BloomPair {
        val mEnt = addModelEntity(
            name = "${baseName}Mono",
            mesh = trackMesh(toMeshResource(mono, "iw10_${baseName.lowercase()}_m", includeColors = true)),
            mat = makeTexMat(monoTex, sampler, BlendingMode.OPAQUE, culling),
            order = order,
            pos = pos,
            yawDeg = yawDeg,
        )
        val cEnt = addModelEntity(
            name = "${baseName}Color",
            mesh = trackMesh(toMeshResource(color, "iw10_${baseName.lowercase()}_c", includeColors = true)),
            mat = makeTexMat(tex, sampler, BlendingMode.OPAQUE, culling),
            order = order + 1,
            pos = pos,
            yawDeg = yawDeg,
        )
        var fadeEnt: Entity? = null
        var fadeMat: UnlitMaterial? = null
        if (fadeOffset > 0f) {
            val fMesh = trackMesh(toMeshResource(LookGateMeshUtils.buildOffsetShell(color, fadeOffset), "iw10_${baseName.lowercase()}_f", includeColors = true))
            val fMat = makeTexMat(tex, sampler, BlendingMode.TRANSPARENT, culling, depthWrite = false, opacity = 0f)
            fadeEnt = addModelEntity(
                name = "${baseName}Fade",
                mesh = fMesh,
                mat = fMat,
                order = order + 2,
                pos = pos,
                yawDeg = yawDeg,
            )
            fadeMat = fMat
        }
        return BloomPair(mEnt, cEnt, fadeEnt, fadeMat, startT, endT)
    }

    private fun addContourPair(
        baseName: String,
        mono: PaintedMesh,
        color: PaintedMesh,
        order: Int,
        startT: Float,
        endT: Float,
        pos: Vector3 = Vector3.ZERO,
        yawDeg: Float = 0f,
    ): BloomPair {
        val mEnt = addModelEntity(
            name = "${baseName}Mono",
            mesh = trackMesh(toMeshResource(mono, "iw10_${baseName.lowercase()}_m", includeColors = true)),
            mat = makeVertexColorMat(MaterialCullingMode.BACK),
            order = order,
            pos = pos,
            yawDeg = yawDeg,
        )
        val cEnt = addModelEntity(
            name = "${baseName}Color",
            mesh = trackMesh(toMeshResource(color, "iw10_${baseName.lowercase()}_c", includeColors = true)),
            mat = makeVertexColorMat(MaterialCullingMode.BACK),
            order = order + 1,
            pos = pos,
            yawDeg = yawDeg,
        )
        return BloomPair(mEnt, cEnt, null, null, startT, endT)
    }

    private fun addModelEntity(
        name: String,
        mesh: MeshResource,
        mat: UnlitMaterial,
        order: Int,
        pos: Vector3 = Vector3.ZERO,
        yawDeg: Float = 0f,
    ): Entity {
        val ent = ModelEntity(mesh, mat).apply {
            setName(name)
            components[OpacityControllerComponent::class.java] = OpacityControllerComponent(1f)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, order)
            components[TransformComponent::class.java]?.apply {
                setPosition(pos)
                if (yawDeg != 0f) setEulerAngles(EulerAngles(0f, yawDeg, 0f))
            }
        }
        rootEntity.addChild(ent)
        return ent
    }

    private fun setEntityVisible(entity: Entity?, visible: Boolean, opacity: Float) {
        if (entity == null) return
        entity.components[ModelComponent::class.java]?.isVisible = visible
        entity.components[OpacityControllerComponent::class.java]?.opacity = opacity
    }

    private fun makeTexMat(
        tex: TextureResource,
        sampler: MaterialTextureSampler,
        blending: BlendingMode,
        culling: MaterialCullingMode,
        depthWrite: Boolean = true,
        opacity: Float = 1f,
    ): UnlitMaterial = trackMat(
        UnlitMaterial.create(blending).apply {
            setBaseColor(Color4(1f, 1f, 1f, 1f))
            setBaseColorTextureParameter(MaterialTextureParameter(tex, sampler))
            setCullingMode(culling)
            setDepthWrite(depthWrite)
            setDepthTest(true)
            setOpacity(opacity)
            setApplyToneMapping(false)
        }
    )

    private fun makeVertexColorMat(culling: MaterialCullingMode): UnlitMaterial = trackMat(
        UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setBaseColor(Color4(1f, 1f, 1f, 1f))
            setCullingMode(culling)
            setDepthWrite(true)
            setDepthTest(true)
            setApplyToneMapping(false)
        }
    )

    private fun trackMesh(m: MeshResource): MeshResource = m.also { ownedMeshes.add(it) }
    private fun trackMat(m: UnlitMaterial): UnlitMaterial = m.also { ownedMaterials.add(it) }

    private fun toMeshResource(mesh: PaintedMesh, name: String, includeColors: Boolean): MeshResource {
        val vc = mesh.vertexCount
        val positions = ArrayList<Vector3>(vc)
        val normals = ArrayList<Vector3>(vc)
        val uvs = ArrayList<Vector2>(vc)
        val colors = if (includeColors && mesh.colors != null) ArrayList<Color4>(vc) else null

        for (i in 0 until vc) {
            positions.add(Vector3(mesh.positions[i * 3], mesh.positions[i * 3 + 1], mesh.positions[i * 3 + 2]))
            normals.add(Vector3(mesh.normals[i * 3], mesh.normals[i * 3 + 1], mesh.normals[i * 3 + 2]))
            uvs.add(Vector2(mesh.uvs[i * 2], mesh.uvs[i * 2 + 1]))
            if (colors != null && mesh.colors != null) {
                colors.add(
                    Color4(
                        mesh.colors[i * 4],
                        mesh.colors[i * 4 + 1],
                        mesh.colors[i * 4 + 2],
                        mesh.colors[i * 4 + 3],
                    )
                )
            }
        }
        val indices = ArrayList<Int>(mesh.indices.size)
        for (idx in mesh.indices) indices.add(idx)

        val (bMin, bMax) = mesh.computeBounds()
        val cx = (bMin.x + bMax.x) * 0.5f
        val cy = (bMin.y + bMax.y) * 0.5f
        val cz = (bMin.z + bMax.z) * 0.5f
        val hx = ((bMax.x - bMin.x) * 0.5f).coerceAtLeast(0.05f)
        val hy = ((bMax.y - bMin.y) * 0.5f).coerceAtLeast(0.05f)
        val hz = ((bMax.z - bMin.z) * 0.5f).coerceAtLeast(0.05f)

        val model = MeshModel(
            positions = positions,
            triangleIndices = indices,
            normals = normals,
            uv0 = uvs,
            colors = colors,
        )
        return MeshResource.createWithMeshModel(
            model = model,
            bounds = BoundingBox(Vector3(cx, cy, cz), Vector3(hx, hy, hz)),
            name = name,
        )
    }
}
