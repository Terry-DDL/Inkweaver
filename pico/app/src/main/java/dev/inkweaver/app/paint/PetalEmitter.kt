package dev.inkweaver.app.paint

import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ParticleComponent
import com.pico.spatial.core.ecs.particle.ParticleBlendingMode
import com.pico.spatial.core.ecs.particle.ParticleColorVaryingProperty
import com.pico.spatial.core.ecs.particle.ParticleEmissionLocation
import com.pico.spatial.core.ecs.particle.ParticleEmitterShape
import com.pico.spatial.core.ecs.particle.ParticleEmitterShapeType
import com.pico.spatial.core.ecs.particle.ParticleFloatVaryingProperty
import com.pico.spatial.core.ecs.particle.ParticleType
import com.pico.spatial.core.ecs.particle.ParticleVaryingPropertyType
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3

/** Background-prepared mesh and palette data for [PetalFall] particles. */
class PreparedPetalEmitter(
    val meshData: PreparedMeshData,
    val center: Vector3,
    val boxSize: Vector3,
    val colorMin: Color4,
    val colorMax: Color4,
)

/**
 * Owns the SDK `ParticleComponent` entity that emits slow falling blossom petals under the old
 * tree after the bloom finishes, and stops emitting immediately on Return.
 */
internal class PetalEmitter(
    private val entity: Entity,
    private val component: ParticleComponent,
) {
    private var active = false

    fun setEmitting(shouldEmit: Boolean) {
        if (active == shouldEmit) return
        active = shouldEmit
        component.isEmitting = shouldEmit
    }

    companion object {
        fun prepare(petals: PetalFall): PreparedPetalEmitter {
            val meshData = PaintedBatchRenderer.prepareModels(petals.petal, 0).toMeshData(isInk = false)
            val pale = petals.colors.firstOrNull() ?: 0xF5CAD4
            val deep = petals.colors.lastOrNull() ?: 0xDF7A96
            return PreparedPetalEmitter(
                meshData = meshData,
                // Spawn near the upper canopy of the emitter box so petals drift down gently.
                center = Vector3(petals.x, petals.y + petals.height * 0.36f, petals.z),
                boxSize = Vector3(petals.width, 0.35f, petals.depth),
                colorMin = colorFromRgb(pale),
                colorMax = colorFromRgb(deep),
            )
        }

        fun enqueue(
            queue: MutableList<UploadTask>,
            group: BatchGroup,
            prepared: PreparedPetalEmitter,
            onReady: (PetalEmitter) -> Unit,
        ) {
            queue += UploadTask("petals_mount") {
                val mesh = PaintedBatchRenderer.uploadMesh(prepared.meshData, "inkweaver_petal").also {
                    group.meshes += it
                }
                val particle = ParticleComponent().apply {
                    isEmitting = false
                    isLoop = true
                    birthRateFull = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.CONSTANT, 5.5f, 5.5f)
                    emitterShape = ParticleEmitterShape(
                        type = ParticleEmitterShapeType.BOX,
                        size = prepared.boxSize,
                        emissionLocation = ParticleEmissionLocation.VOLUME,
                        radialSpan = 0f,
                        torusInnerRadius = 0f,
                    )
                    mainSimulation.maxParticleCount = 48
                    mainSimulation.material.blendingMode = ParticleBlendingMode.ALPHA
                    mainSimulation.startColor = ParticleColorVaryingProperty(
                        ParticleVaryingPropertyType.RANDOM,
                        prepared.colorMin,
                        prepared.colorMax,
                    )
                    mainSimulation.particleType = ParticleType.MESH
                    mainSimulation.mesh = mesh
                    mainSimulation.startSize = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, 0.85f, 1.35f)
                    mainSimulation.startSpeed = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, 0.06f, 0.18f)
                    mainSimulation.lifetime = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, 6.0f, 9.0f)
                    mainSimulation.acceleration = Vector3(0.05f, -0.14f, 0.03f)
                    mainSimulation.emitSpreadingAngle = 25f
                }
                val ent = Entity().apply {
                    setName("PetalFallEmitter")
                    components[ParticleComponent::class.java] = particle
                }
                PaintedBatchRenderer.setTransform(ent, pos = prepared.center)
                group.rootEntity.addChild(ent)
                group.entities += ent
                onReady(PetalEmitter(ent, particle))
            }
        }

        /** Bright golden fireflies drifting in front of the viewer on night worlds (IW-69 / IW-78 3e). */
        fun enqueueFireflies(
            queue: MutableList<UploadTask>,
            group: BatchGroup,
            onReady: (PetalEmitter) -> Unit,
        ) {
            queue += UploadTask("fireflies_mount") {
                try {
                val r = 0.095f
                val pos = listOf(Vector3(0f, r, 0f), Vector3(r, 0f, 0f), Vector3(0f, -r, 0f), Vector3(-r, 0f, 0f), Vector3(0f, 0f, r))
                val col = List(5) { Color4(1f, 0.94f, 0.52f, if (it == 0 || it == 4) 1.0f else 0.78f) }
                val idx = listOf(0, 1, 4, 1, 2, 4, 2, 3, 4, 3, 0, 4)
                val uv = List(5) { com.pico.spatial.core.math.Vector2(0.5f, 0.5f) }
                val data = PreparedMeshData(
                    model = com.pico.spatial.core.ecs.resource.MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col),
                    bounds = com.pico.spatial.core.ecs.BoundingBox(Vector3.ZERO, Vector3(r, r, r)),
                )
                val mesh = PaintedBatchRenderer.uploadMesh(data, "inkweaver_firefly").also { group.meshes += it }
                val particle = ParticleComponent().apply {
                    isEmitting = false
                    isLoop = true
                    birthRateFull = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.CONSTANT, 11.0f, 11.0f)
                    emitterShape = ParticleEmitterShape(
                        type = ParticleEmitterShapeType.BOX,
                        size = Vector3(7.5f, 1.9f, 6.5f),
                        emissionLocation = ParticleEmissionLocation.VOLUME,
                        radialSpan = 0f,
                        torusInnerRadius = 0f,
                    )
                    mainSimulation.maxParticleCount = 56
                    mainSimulation.material.blendingMode = ParticleBlendingMode.ALPHA
                    mainSimulation.startColor = ParticleColorVaryingProperty(
                        ParticleVaryingPropertyType.RANDOM,
                        colorFromRgb(0xfff49c),
                        colorFromRgb(0xffd24a),
                    )
                    mainSimulation.particleType = ParticleType.MESH
                    mainSimulation.mesh = mesh
                    mainSimulation.startSize = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, 1.6f, 2.8f)
                    mainSimulation.startSpeed = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, 0.06f, 0.16f)
                    mainSimulation.lifetime = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, 5.0f, 8.5f)
                    mainSimulation.acceleration = Vector3(0.03f, 0.04f, -0.02f)
                    mainSimulation.emitSpreadingAngle = 85f
                }
                val ent = Entity().apply {
                    setName("NightFirefliesEmitter")
                    components[ParticleComponent::class.java] = particle
                }
                PaintedBatchRenderer.setTransform(ent, pos = Vector3(0f, 1.25f, 2.5f))
                group.rootEntity.addChild(ent)
                group.entities += ent
                onReady(PetalEmitter(ent, particle))
                } catch (t: Throwable) {
                    android.util.Log.w("InkweaverWorld", "fireflies_mount skipped: ${t.javaClass.simpleName}: ${t.message}")
                }
            }
        }

        /** Soft drifting snowflakes falling across snow worlds (IW-78 3b). */
        fun enqueueSnow(queue: MutableList<UploadTask>, group: BatchGroup, onReady: (PetalEmitter) -> Unit) {
            queue += UploadTask("snow_mount") {
                try {
                    val r = 0.048f
                    val pos = listOf(Vector3(0f, r, 0f), Vector3(r, 0f, 0f), Vector3(0f, -r, 0f), Vector3(-r, 0f, 0f), Vector3(0f, 0f, r))
                    val col = List(5) { Color4(0.96f, 0.98f, 1f, 0.92f) }
                    val idx = listOf(0, 1, 4, 1, 2, 4, 2, 3, 4, 3, 0, 4)
                    val uv = List(5) { com.pico.spatial.core.math.Vector2(0.5f, 0.5f) }
                    val data = PreparedMeshData(
                        model = com.pico.spatial.core.ecs.resource.MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col),
                        bounds = com.pico.spatial.core.ecs.BoundingBox(Vector3.ZERO, Vector3(r, r, r)),
                    )
                    val mesh = PaintedBatchRenderer.uploadMesh(data, "inkweaver_snowflake").also { group.meshes += it }
                    val particle = ParticleComponent().apply {
                        isEmitting = false
                        isLoop = true
                        birthRateFull = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.CONSTANT, 22.0f, 22.0f)
                        emitterShape = ParticleEmitterShape(
                            type = ParticleEmitterShapeType.BOX,
                            size = Vector3(12f, 1.2f, 11f),
                            emissionLocation = ParticleEmissionLocation.VOLUME,
                            radialSpan = 0f,
                            torusInnerRadius = 0f,
                        )
                        mainSimulation.maxParticleCount = 120
                        mainSimulation.material.blendingMode = ParticleBlendingMode.ALPHA
                        mainSimulation.startColor = ParticleColorVaryingProperty(
                            ParticleVaryingPropertyType.RANDOM,
                            colorFromRgb(0xf7fbff),
                            colorFromRgb(0xdce8f5),
                        )
                        mainSimulation.particleType = ParticleType.MESH
                        mainSimulation.mesh = mesh
                        mainSimulation.startSize = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, 0.9f, 1.8f)
                        mainSimulation.startSpeed = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, 0.25f, 0.55f)
                        mainSimulation.lifetime = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, 5.5f, 8.5f)
                        mainSimulation.acceleration = Vector3(0.18f, -0.32f, 0.06f)
                        mainSimulation.emitSpreadingAngle = 35f
                    }
                    val ent = Entity().apply { setName("SnowFallEmitter"); components[ParticleComponent::class.java] = particle }
                    PaintedBatchRenderer.setTransform(ent, pos = Vector3(0f, 4.2f, 2.0f))
                    group.rootEntity.addChild(ent)
                    group.entities += ent
                    onReady(PetalEmitter(ent, particle))
                } catch (t: Throwable) {
                    android.util.Log.w("InkweaverWorld", "snow_mount skipped: ${t.javaClass.simpleName}: ${t.message}")
                }
            }
        }

        /** Layered slanting silver-blue rain curtains across storm worlds: fine near layer + dense mid/far layer (IW-80). */
        fun enqueueRain(queue: MutableList<UploadTask>, group: BatchGroup, onReady: (PetalEmitter) -> Unit) {
            enqueueRainLayer(
                queue, group, taskName = "rain_near", entityName = "StormRainNear", meshName = "inkweaver_raindrop_near",
                width = 0.008f, halfHeight = 0.24f, slant = 0.09f,
                birthRate = 110f, maxCount = 220,
                boxSize = Vector3(8.5f, 0.9f, 5.5f), center = Vector3(-0.5f, 3.8f, 3.0f),
                speedMin = 0.4f, speedMax = 1.1f, lifeMin = 0.65f, lifeMax = 1.05f,
                accel = Vector3(3.2f, -10.5f, 0.05f), tipAlpha = 0.80f, onReady = onReady,
            )
            enqueueRainLayer(
                queue, group, taskName = "rain_far", entityName = "StormRainFar", meshName = "inkweaver_raindrop_far",
                width = 0.013f, halfHeight = 0.36f, slant = 0.14f,
                birthRate = 140f, maxCount = 260,
                boxSize = Vector3(16.0f, 1.2f, 12.0f), center = Vector3(-1.0f, 4.8f, 0.2f),
                speedMin = 0.5f, speedMax = 1.4f, lifeMin = 0.90f, lifeMax = 1.45f,
                accel = Vector3(3.5f, -11.0f, 0.05f), tipAlpha = 0.58f, onReady = onReady,
            )
        }

        private fun enqueueRainLayer(
            queue: MutableList<UploadTask>,
            group: BatchGroup,
            taskName: String,
            entityName: String,
            meshName: String,
            width: Float,
            halfHeight: Float,
            slant: Float,
            birthRate: Float,
            maxCount: Int,
            boxSize: Vector3,
            center: Vector3,
            speedMin: Float,
            speedMax: Float,
            lifeMin: Float,
            lifeMax: Float,
            accel: Vector3,
            tipAlpha: Float,
            onReady: (PetalEmitter) -> Unit,
        ) {
            queue += UploadTask(taskName) {
                try {
                    val pos = listOf(
                        Vector3(-width, halfHeight, 0f), Vector3(width, halfHeight, 0f),
                        Vector3(slant + width, -halfHeight, 0f), Vector3(slant - width, -halfHeight, 0f),
                    )
                    val col = listOf(
                        Color4(0.84f, 0.90f, 0.96f, 0.08f), Color4(0.84f, 0.90f, 0.96f, 0.08f),
                        Color4(0.76f, 0.85f, 0.94f, tipAlpha), Color4(0.76f, 0.85f, 0.94f, tipAlpha),
                    )
                    val idx = listOf(0, 2, 1, 0, 3, 2, 0, 1, 2, 0, 2, 3)
                    val uv = List(4) { com.pico.spatial.core.math.Vector2(0.5f, 0.5f) }
                    val data = PreparedMeshData(
                        model = com.pico.spatial.core.ecs.resource.MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col),
                        bounds = com.pico.spatial.core.ecs.BoundingBox(Vector3.ZERO, Vector3(slant + width, halfHeight, 0.05f)),
                    )
                    val mesh = PaintedBatchRenderer.uploadMesh(data, meshName).also { group.meshes += it }
                    val particle = ParticleComponent().apply {
                        isEmitting = false
                        isLoop = true
                        birthRateFull = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.CONSTANT, birthRate, birthRate)
                        emitterShape = ParticleEmitterShape(
                            type = ParticleEmitterShapeType.BOX,
                            size = boxSize,
                            emissionLocation = ParticleEmissionLocation.VOLUME,
                            radialSpan = 0f,
                            torusInnerRadius = 0f,
                        )
                        mainSimulation.maxParticleCount = maxCount
                        mainSimulation.material.blendingMode = ParticleBlendingMode.ALPHA
                        mainSimulation.startColor = ParticleColorVaryingProperty(
                            ParticleVaryingPropertyType.RANDOM,
                            colorFromRgb(0xd4e2f0),
                            colorFromRgb(0xa4b8cc),
                        )
                        mainSimulation.particleType = ParticleType.MESH
                        mainSimulation.mesh = mesh
                        mainSimulation.startSize = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, 0.95f, 1.45f)
                        mainSimulation.startSpeed = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, speedMin, speedMax)
                        mainSimulation.lifetime = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, lifeMin, lifeMax)
                        mainSimulation.acceleration = accel
                        mainSimulation.emitSpreadingAngle = 8f
                    }
                    val ent = Entity().apply { setName(entityName); components[ParticleComponent::class.java] = particle }
                    PaintedBatchRenderer.setTransform(ent, pos = center)
                    group.rootEntity.addChild(ent)
                    group.entities += ent
                    onReady(PetalEmitter(ent, particle))
                } catch (t: Throwable) {
                    android.util.Log.w("InkweaverWorld", "$taskName skipped: ${t.javaClass.simpleName}: ${t.message}")
                }
            }
        }

        private fun colorFromRgb(hex: Int): Color4 = Color4(
            ((hex shr 16) and 0xFF) / 255f,
            ((hex shr 8) and 0xFF) / 255f,
            (hex and 0xFF) / 255f,
            1f,
        )
    }
}
