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

        private fun colorFromRgb(hex: Int): Color4 = Color4(
            ((hex shr 16) and 0xFF) / 255f,
            ((hex shr 8) and 0xFF) / 255f,
            (hex and 0xFF) / 255f,
            1f,
        )
    }
}
