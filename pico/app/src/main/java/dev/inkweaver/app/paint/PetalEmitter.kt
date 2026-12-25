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

        /** Subtle warm golden fireflies gently rising across the meadow/reeds on night worlds (IW-69 Point 5). */
        fun enqueueFireflies(
            queue: MutableList<UploadTask>,
            group: BatchGroup,
            onReady: (PetalEmitter) -> Unit,
        ) {
            queue += UploadTask("fireflies_mount") {
                try {
                val r = 0.055f
                val pos = listOf(Vector3(0f, r, 0f), Vector3(r, 0f, 0f), Vector3(0f, -r, 0f), Vector3(-r, 0f, 0f), Vector3(0f, 0f, r))
                val col = List(5) { Color4(1f, 0.90f, 0.48f, if (it == 0 || it == 4) 0.98f else 0.70f) }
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
                    birthRateFull = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.CONSTANT, 6.5f, 6.5f)
                    emitterShape = ParticleEmitterShape(
                        type = ParticleEmitterShapeType.BOX,
                        size = Vector3(9.5f, 1.8f, 9.5f),
                        emissionLocation = ParticleEmissionLocation.VOLUME,
                        radialSpan = 0f,
                        torusInnerRadius = 0f,
                    )
                    mainSimulation.maxParticleCount = 36
                    mainSimulation.material.blendingMode = ParticleBlendingMode.ALPHA
                    mainSimulation.startColor = ParticleColorVaryingProperty(
                        ParticleVaryingPropertyType.RANDOM,
                        colorFromRgb(0xfff0a6),
                        colorFromRgb(0xffc04d),
                    )
                    mainSimulation.particleType = ParticleType.MESH
                    mainSimulation.mesh = mesh
                    mainSimulation.startSize = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, 1.0f, 1.85f)
                    mainSimulation.startSpeed = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, 0.05f, 0.14f)
                    mainSimulation.lifetime = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, 5.5f, 9.0f)
                    mainSimulation.acceleration = Vector3(0.02f, 0.03f, -0.02f)
                    mainSimulation.emitSpreadingAngle = 85f
                }
                val ent = Entity().apply {
                    setName("NightFirefliesEmitter")
                    components[ParticleComponent::class.java] = particle
                }
                PaintedBatchRenderer.setTransform(ent, pos = Vector3(0f, 1.25f, 1.2f))
                group.rootEntity.addChild(ent)
                group.entities += ent
                onReady(PetalEmitter(ent, particle))
                } catch (t: Throwable) {
                    android.util.Log.w("InkweaverWorld", "fireflies_mount skipped: ${t.javaClass.simpleName}: ${t.message}")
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
