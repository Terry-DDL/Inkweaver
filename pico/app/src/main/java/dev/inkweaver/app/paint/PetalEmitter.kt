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
 * Owns the SDK `ParticleComponent` entity of one slow fall: blossom petals under the old tree, fireflies, snow or rain.
 * It emits after the bloom finishes and stops immediately on Return.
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

        /** Bright golden fireflies drifting in front of the viewer on night worlds (IW-69 / IW-78 3e). */
        fun enqueueFireflies(queue: MutableList<UploadTask>, group: BatchGroup, onReady: (PetalEmitter) -> Unit) {
            val fall = Fall(
                "fireflies_mount", "NightFirefliesEmitter", birthRate = 11f, maxCount = 56,
                box = Vector3(7.5f, 1.9f, 6.5f), center = Vector3(0f, 1.25f, 2.5f),
                colorMin = colorFromRgb(0xfff49c), colorMax = colorFromRgb(0xffd24a),
                size = 1.6f..2.8f, speed = 0.06f..0.16f, life = 5.0f..8.5f,
                accel = Vector3(0.03f, 0.04f, -0.02f), spread = 85f,
            )
            mount(queue, group, fall, onReady) {
                bead(0.095f, "inkweaver_firefly") { Color4(1f, 0.94f, 0.52f, if (it == 0 || it == 4) 1.0f else 0.78f) }
            }
        }

        /** Soft drifting snowflakes falling across snow worlds (IW-78 3b). */
        fun enqueueSnow(queue: MutableList<UploadTask>, group: BatchGroup, onReady: (PetalEmitter) -> Unit) {
            val fall = Fall(
                "snow_mount", "SnowFallEmitter", birthRate = 22f, maxCount = 120,
                box = Vector3(12f, 1.2f, 11f), center = Vector3(0f, 4.2f, 2.0f),
                colorMin = colorFromRgb(0xf7fbff), colorMax = colorFromRgb(0xdce8f5),
                size = 0.9f..1.8f, speed = 0.25f..0.55f, life = 5.5f..8.5f,
                accel = Vector3(0.18f, -0.32f, 0.06f), spread = 35f,
            )
            mount(queue, group, fall, onReady) { bead(0.048f, "inkweaver_snowflake") { Color4(0.96f, 0.98f, 1f, 0.92f) } }
        }

        /** Layered slanting silver-blue rain curtains across storm worlds: fine near layer + dense mid/far layer (IW-80). */
        fun enqueueRain(queue: MutableList<UploadTask>, group: BatchGroup, onReady: (PetalEmitter) -> Unit) {
            fun layer(fall: Fall, meshName: String, width: Float, halfHeight: Float, slant: Float, tipAlpha: Float) =
                mount(queue, group, fall, onReady) { streak(width, halfHeight, slant, tipAlpha, meshName) }
            val pale = colorFromRgb(0xd4e2f0)
            val grey = colorFromRgb(0xa4b8cc)
            layer(
                Fall(
                    "rain_near", "StormRainNear", birthRate = 110f, maxCount = 220,
                    box = Vector3(8.5f, 0.9f, 5.5f), center = Vector3(-0.5f, 3.8f, 3.0f), colorMin = pale, colorMax = grey,
                    size = 0.95f..1.45f, speed = 0.4f..1.1f, life = 0.65f..1.05f, accel = Vector3(3.2f, -10.5f, 0.05f), spread = 8f,
                ),
                "inkweaver_raindrop_near", width = 0.008f, halfHeight = 0.24f, slant = 0.09f, tipAlpha = 0.80f,
            )
            layer(
                Fall(
                    "rain_far", "StormRainFar", birthRate = 140f, maxCount = 260,
                    box = Vector3(16.0f, 1.2f, 12.0f), center = Vector3(-1.0f, 4.8f, 0.2f), colorMin = pale, colorMax = grey,
                    size = 0.95f..1.45f, speed = 0.5f..1.4f, life = 0.90f..1.45f, accel = Vector3(3.5f, -11.0f, 0.05f), spread = 8f,
                ),
                "inkweaver_raindrop_far", width = 0.013f, halfHeight = 0.36f, slant = 0.14f, tipAlpha = 0.58f,
            )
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

        /** A small five-cornered grain: a firefly or a flake. */
        private fun bead(r: Float, meshName: String, color: (Int) -> Color4): MeshResource {
            val pos = listOf(Vector3(0f, r, 0f), Vector3(r, 0f, 0f), Vector3(0f, -r, 0f), Vector3(-r, 0f, 0f), Vector3(0f, 0f, r))
            val idx = listOf(0, 1, 4, 1, 2, 4, 2, 3, 4, 3, 0, 4)
            return flat(pos, idx, List(5, color), Vector3(r, r, r), meshName)
        }

        /** A slanting drop, faint at the top. */
        private fun streak(width: Float, halfHeight: Float, slant: Float, tipAlpha: Float, meshName: String): MeshResource {
            val pos = listOf(
                Vector3(-width, halfHeight, 0f), Vector3(width, halfHeight, 0f),
                Vector3(slant + width, -halfHeight, 0f), Vector3(slant - width, -halfHeight, 0f),
            )
            val col = listOf(
                Color4(0.84f, 0.90f, 0.96f, 0.08f), Color4(0.84f, 0.90f, 0.96f, 0.08f),
                Color4(0.76f, 0.85f, 0.94f, tipAlpha), Color4(0.76f, 0.85f, 0.94f, tipAlpha),
            )
            val idx = listOf(0, 2, 1, 0, 3, 2, 0, 1, 2, 0, 2, 3)
            return flat(pos, idx, col, Vector3(slant + width, halfHeight, 0.05f), meshName)
        }

        private fun flat(pos: List<Vector3>, idx: List<Int>, col: List<Color4>, extent: Vector3, meshName: String): MeshResource {
            val uv = List(pos.size) { Vector2(0.5f, 0.5f) }
            val data = PreparedMeshData(
                model = MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col),
                bounds = BoundingBox(Vector3.ZERO, extent),
            )
            return PaintedBatchRenderer.uploadMesh(data, meshName)
        }

        private fun colorFromRgb(hex: Int): Color4 = Color4(
            ((hex shr 16) and 0xFF) / 255f,
            ((hex shr 8) and 0xFF) / 255f,
            (hex and 0xFF) / 255f,
            1f,
        )
    }
}
