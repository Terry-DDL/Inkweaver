package dev.inkweaver.app.paint

import com.pico.spatial.core.ecs.BoundingBox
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
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3

/** Background-prepared mesh and palette data for [PetalFall] particles. */
class PreparedPetalEmitter(
    val meshData: PreparedMeshData,
    val center: Vector3,
    val boxSize: Vector3,
    val colorMin: Color4,
    val colorMax: Color4,
)

/** One thing that falls or drifts: how much of it, where it comes from and how it moves. */
private class Fall(
    val taskName: String,
    val entityName: String,
    val birthRate: Float,
    val maxCount: Int,
    val box: Vector3,
    val center: Vector3,
    val colorMin: Color4,
    val colorMax: Color4,
    val size: ClosedFloatingPointRange<Float>,
    val speed: ClosedFloatingPointRange<Float>,
    val life: ClosedFloatingPointRange<Float>,
    val accel: Vector3,
    val spread: Float,
)

/**
 * Owns the SDK `ParticleComponent` entity of blossom petals drifting down under the old tree.
 * Rain, snow, and fireflies are rendered exclusively by [WeatherCurtain].
 */
internal class PetalEmitter(private val component: ParticleComponent) {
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
            val fall = Fall(
                "petals_mount", "PetalFallEmitter", birthRate = 5.5f, maxCount = 48,
                box = prepared.boxSize, center = prepared.center, colorMin = prepared.colorMin, colorMax = prepared.colorMax,
                size = 0.85f..1.35f, speed = 0.06f..0.18f, life = 6.0f..9.0f,
                accel = Vector3(0.05f, -0.14f, 0.03f), spread = 25f,
            )
            mount(queue, group, fall, onReady) { PaintedBatchRenderer.uploadMesh(prepared.meshData, "inkweaver_petal") }
        }

        /** Slow horizontally drifting thin mist ribbons across an air world's cloud sea (IW-141). */
        fun enqueueMist(
            queue: MutableList<UploadTask>,
            group: BatchGroup,
            prepared: PreparedPetalEmitter,
            onReady: (PetalEmitter) -> Unit,
        ) {
            val drift = Fall(
                "air_mist_mount", "AirMistDriftEmitter", birthRate = 2.6f, maxCount = 28,
                box = prepared.boxSize, center = prepared.center, colorMin = prepared.colorMin, colorMax = prepared.colorMax,
                size = 0.85f..1.55f, speed = 0.06f..0.16f, life = 7.5f..12.0f,
                accel = Vector3(0.025f, 0.004f, 0.01f), spread = 18f,
            )
            mount(queue, group, drift, onReady) { PaintedBatchRenderer.uploadMesh(prepared.meshData, "inkweaver_air_mist") }
        }

        /** Adds the upload of one [fall]. A failure leaves it out and the world stands without it. */
        private fun mount(
            queue: MutableList<UploadTask>,
            group: BatchGroup,
            fall: Fall,
            onReady: (PetalEmitter) -> Unit,
            upload: () -> MeshResource,
        ) {
            queue += UploadTask(fall.taskName) {
                try {
                    val mesh = upload().also { group.meshes += it }
                    fun number(range: ClosedFloatingPointRange<Float>) =
                        ParticleFloatVaryingProperty(ParticleVaryingPropertyType.RANDOM, range.start, range.endInclusive)
                    val particle = ParticleComponent().apply {
                        isEmitting = false
                        isLoop = true
                        birthRateFull = ParticleFloatVaryingProperty(ParticleVaryingPropertyType.CONSTANT, fall.birthRate, fall.birthRate)
                        emitterShape = ParticleEmitterShape(
                            type = ParticleEmitterShapeType.BOX,
                            size = fall.box,
                            emissionLocation = ParticleEmissionLocation.VOLUME,
                            radialSpan = 0f,
                            torusInnerRadius = 0f,
                        )
                        mainSimulation.maxParticleCount = fall.maxCount
                        mainSimulation.material.blendingMode = ParticleBlendingMode.ALPHA
                        mainSimulation.startColor =
                            ParticleColorVaryingProperty(ParticleVaryingPropertyType.RANDOM, fall.colorMin, fall.colorMax)
                        mainSimulation.particleType = ParticleType.MESH
                        mainSimulation.mesh = mesh
                        mainSimulation.startSize = number(fall.size)
                        mainSimulation.startSpeed = number(fall.speed)
                        mainSimulation.lifetime = number(fall.life)
                        mainSimulation.acceleration = fall.accel
                        mainSimulation.emitSpreadingAngle = fall.spread
                    }
                    val ent = Entity().apply { setName(fall.entityName); components[ParticleComponent::class.java] = particle }
                    PaintedBatchRenderer.setTransform(ent, pos = fall.center)
                    group.rootEntity.addChild(ent)
                    group.entities += ent
                    onReady(PetalEmitter(particle))
                } catch (t: Throwable) {
                    android.util.Log.w("InkweaverWorld", "${fall.taskName} skipped: ${t.javaClass.simpleName}: ${t.message}")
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
