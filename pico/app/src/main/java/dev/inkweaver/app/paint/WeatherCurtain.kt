package dev.inkweaver.app.paint

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lightweight procedural weather curtains (rain streaks, drifting snow, night fireflies) animated directly by
 * transform offsets in [MountedWorld.animate]. Renders reliably on both headsets and emulators where
 * `ParticleComponent` mesh particles may stay invisible or sub-pixel.
 */
internal class WeatherCurtain private constructor(
    private val layers: List<Layer>,
) {
    private class Layer(
        val entity: Entity,
        val material: UnlitMaterial,
        val cycleSec: Float,
        val fallY: Float,
        val driftX: Float,
        val swayX: Float,
        val swayFreq: Float,
        val baseOpacity: Float,
        val phase: Float,
    )

    private var visible = false

    fun setVisible(show: Boolean, opacity: Float = 1f) {
        visible = show && opacity > 0.01f
        for (l in layers) {
            l.entity.components[ModelComponent::class.java]?.isVisible = visible
            if (visible) l.material.setOpacity((l.baseOpacity * opacity).coerceIn(0f, 1f))
        }
    }

    fun animate(timeSec: Float) {
        if (!visible) return
        for (l in layers) {
            val u = ((timeSec / l.cycleSec) + l.phase) % 1f
            val y = (0.5f - u) * l.fallY
            val x = (u - 0.5f) * l.driftX + if (l.swayX > 0f) sin(timeSec * l.swayFreq + l.phase * 6.28f) * l.swayX else 0f
            PaintedBatchRenderer.setTransform(l.entity, pos = Vector3(x, y, 0f))
        }
    }

    companion object {
        fun enqueueRain(queue: MutableList<UploadTask>, group: BatchGroup, drawOrderGroup: DrawOrderGroup, onReady: (WeatherCurtain) -> Unit) {
            queue += UploadTask("weather_rain_curtain") {
                val nearMesh = PaintedBatchRenderer.uploadMesh(buildRainMesh(count = 135, seed = 701L, zMin = 2.4f, zMax = 5.6f, xSpan = 8.8f, ySpan = 7.4f, width = 0.0042f, lenMin = 0.38f, lenMax = 0.72f, slant = 0.16f, tipAlpha = 0.38f), "inkweaver_rain_curtain_near").also { group.meshes += it }
                val farMesh = PaintedBatchRenderer.uploadMesh(buildRainMesh(count = 160, seed = 809L, zMin = -5.5f, zMax = 2.2f, xSpan = 16.0f, ySpan = 9.0f, width = 0.0062f, lenMin = 0.52f, lenMax = 0.92f, slant = 0.22f, tipAlpha = 0.24f), "inkweaver_rain_curtain_far").also { group.meshes += it }
                val layers = listOf(
                    makeLayer(group, drawOrderGroup, "RainCurtainNearA", nearMesh, cycleSec = 0.62f, fallY = 4.2f, driftX = 0.92f, swayX = 0f, swayFreq = 0f, baseOpacity = 0.90f, phase = 0.0f),
                    makeLayer(group, drawOrderGroup, "RainCurtainNearB", nearMesh, cycleSec = 0.62f, fallY = 4.2f, driftX = 0.92f, swayX = 0f, swayFreq = 0f, baseOpacity = 0.82f, phase = 0.5f),
                    makeLayer(group, drawOrderGroup, "RainCurtainFar", farMesh, cycleSec = 0.92f, fallY = 5.2f, driftX = 1.15f, swayX = 0f, swayFreq = 0f, baseOpacity = 0.80f, phase = 0.25f),
                )
                onReady(WeatherCurtain(layers))
            }
        }

        fun enqueueSnow(queue: MutableList<UploadTask>, group: BatchGroup, drawOrderGroup: DrawOrderGroup, onReady: (WeatherCurtain) -> Unit) {
            queue += UploadTask("weather_snow_curtain") {
                val nearMesh = PaintedBatchRenderer.uploadMesh(buildFlakeMesh(count = 75, seed = 911L, zMin = 1.2f, zMax = 5.4f, xSpan = 8.5f, ySpan = 6.2f, rMin = 0.024f, rMax = 0.044f, color = 0xfafcff, alpha = 0.88f), "inkweaver_snow_curtain_near").also { group.meshes += it }
                val farMesh = PaintedBatchRenderer.uploadMesh(buildFlakeMesh(count = 95, seed = 977L, zMin = -5.5f, zMax = 1.4f, xSpan = 15.0f, ySpan = 7.6f, rMin = 0.032f, rMax = 0.056f, color = 0xe8f0f9, alpha = 0.62f), "inkweaver_snow_curtain_far").also { group.meshes += it }
                val layers = listOf(
                    makeLayer(group, drawOrderGroup, "SnowCurtainNear", nearMesh, cycleSec = 6.8f, fallY = 3.2f, driftX = 0.6f, swayX = 0.35f, swayFreq = 0.9f, baseOpacity = 0.95f, phase = 0.0f),
                    makeLayer(group, drawOrderGroup, "SnowCurtainFar", farMesh, cycleSec = 9.4f, fallY = 3.8f, driftX = -0.4f, swayX = 0.45f, swayFreq = 0.65f, baseOpacity = 0.82f, phase = 0.45f),
                )
                onReady(WeatherCurtain(layers))
            }
        }

        fun enqueueFireflies(queue: MutableList<UploadTask>, group: BatchGroup, drawOrderGroup: DrawOrderGroup, onReady: (WeatherCurtain) -> Unit) {
            queue += UploadTask("weather_firefly_curtain") {
                val meshA = PaintedBatchRenderer.uploadMesh(buildFlakeMesh(count = 26, seed = 613L, zMin = 0.4f, zMax = 4.9f, xSpan = 7.2f, ySpan = 2.6f, rMin = 0.022f, rMax = 0.036f, color = 0xfff08a, alpha = 0.92f, yBase = 0.5f), "inkweaver_fireflies_a").also { group.meshes += it }
                val meshB = PaintedBatchRenderer.uploadMesh(buildFlakeMesh(count = 22, seed = 647L, zMin = -2.2f, zMax = 4.2f, xSpan = 9.0f, ySpan = 3.0f, rMin = 0.018f, rMax = 0.032f, color = 0xffcf54, alpha = 0.80f, yBase = 0.7f), "inkweaver_fireflies_b").also { group.meshes += it }
                val layers = listOf(
                    makeLayer(group, drawOrderGroup, "FirefliesA", meshA, cycleSec = 14f, fallY = 0.25f, driftX = 0.0f, swayX = 0.35f, swayFreq = 0.85f, baseOpacity = 0.95f, phase = 0.1f),
                    makeLayer(group, drawOrderGroup, "FirefliesB", meshB, cycleSec = 18f, fallY = -0.22f, driftX = 0.0f, swayX = 0.42f, swayFreq = 0.62f, baseOpacity = 0.88f, phase = 0.6f),
                )
                onReady(WeatherCurtain(layers))
            }
        }

        private fun makeLayer(
            group: BatchGroup,
            drawOrderGroup: DrawOrderGroup,
            name: String,
            mesh: MeshResource,
            cycleSec: Float,
            fallY: Float,
            driftX: Float,
            swayX: Float,
            swayFreq: Float,
            baseOpacity: Float,
            phase: Float,
        ): Layer {
            val mat = PaintedBatchRenderer.makeMaterial(
                tex = null,
                sampler = null,
                blending = BlendingMode.TRANSPARENT,
                culling = MaterialCullingMode.NONE,
                depthWrite = false,
                opacity = 0f,
            ).also { group.materials += it }
            val ent = ModelEntity(mesh, mat).apply {
                setName(name)
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, EnvironmentOrder.WORLD + 120)
                components[ModelComponent::class.java]?.isVisible = false
            }
            group.rootEntity.addChild(ent)
            group.entities += ent
            return Layer(ent, mat, cycleSec, fallY, driftX, swayX, swayFreq, baseOpacity, phase)
        }

        internal fun buildRainMesh(
            count: Int,
            seed: Long,
            zMin: Float,
            zMax: Float,
            xSpan: Float,
            ySpan: Float,
            width: Float,
            lenMin: Float,
            lenMax: Float,
            slant: Float,
            tipAlpha: Float,
        ): PreparedMeshData {
            val d = Dice(seed)
            val pos = ArrayList<Vector3>(count * 4)
            val col = ArrayList<Color4>(count * 4)
            val uv = ArrayList<Vector2>(count * 4)
            val idx = ArrayList<Int>(count * 6)
            for (i in 0 until count) {
                val x = d.range(-xSpan * 0.5f, xSpan * 0.5f)
                val y = d.range(0.1f, ySpan)
                val z = d.range(zMin, zMax)
                val len = d.range(lenMin, lenMax)
                val dx = slant * len
                val hw = width * d.range(0.8f, 1.25f)
                val base = pos.size
                pos += Vector3(x - hw, y, z)
                pos += Vector3(x + hw, y, z)
                pos += Vector3(x + dx + hw, y - len, z)
                pos += Vector3(x + dx - hw, y - len, z)
                val top = Color4(0.82f, 0.89f, 0.96f, 0.0f)
                val tip = Color4(0.76f, 0.85f, 0.95f, tipAlpha * d.range(0.70f, 1.0f))
                col += top; col += top; col += tip; col += tip
                repeat(4) { uv += Vector2(0.5f, 0.5f) }
                idx += base; idx += base + 2; idx += base + 1
                idx += base; idx += base + 3; idx += base + 2
            }
            return PreparedMeshData(
                model = MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col),
                bounds = BoundingBox(Vector3(0f, ySpan * 0.5f, (zMin + zMax) * 0.5f), Vector3(xSpan, ySpan, (zMax - zMin) + 2f)),
            )
        }

        internal fun buildFlakeMesh(
            count: Int,
            seed: Long,
            zMin: Float,
            zMax: Float,
            xSpan: Float,
            ySpan: Float,
            rMin: Float,
            rMax: Float,
            color: Int,
            alpha: Float,
            yBase: Float = 0.4f,
        ): PreparedMeshData {
            val d = Dice(seed)
            val segments = 8
            val cr = ((color shr 16) and 0xFF) / 255f
            val cg = ((color shr 8) and 0xFF) / 255f
            val cb = (color and 0xFF) / 255f
            val pos = ArrayList<Vector3>(count * (segments + 1))
            val col = ArrayList<Color4>(count * (segments + 1))
            val uv = ArrayList<Vector2>(count * (segments + 1))
            val idx = ArrayList<Int>(count * segments * 3)
            for (i in 0 until count) {
                val x = d.range(-xSpan * 0.5f, xSpan * 0.5f)
                val y = d.range(yBase, yBase + ySpan)
                val z = d.range(zMin, zMax)
                val r = d.range(rMin, rMax)
                val c = pos.size
                val a = alpha * d.range(0.65f, 1.0f)
                pos += Vector3(x, y, z)
                col += Color4(cr, cg, cb, a)
                uv += Vector2(0.5f, 0.5f)
                for (k in 0 until segments) {
                    val ang = k * (2f * PI.toFloat() / segments)
                    pos += Vector3(x + cos(ang) * r, y + sin(ang) * r, z)
                    col += Color4(cr, cg, cb, 0.0f)
                    uv += Vector2(0.5f, 0.5f)
                }
                for (k in 0 until segments) {
                    val n = (k + 1) % segments
                    idx += c; idx += c + 1 + k; idx += c + 1 + n
                }
            }
            return PreparedMeshData(
                model = MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col),
                bounds = BoundingBox(Vector3(0f, yBase + ySpan * 0.5f, (zMin + zMax) * 0.5f), Vector3(xSpan, ySpan, (zMax - zMin) + 2f)),
            )
        }
    }
}
