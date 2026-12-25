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
import kotlin.math.floor
import kotlin.math.sin

/**
 * Single weather renderer (rain streaks, drifting snow, night fireflies) animated directly by
 * transform offsets in [MountedWorld.animate].
 *
 * Rain and snow use a seamless 3-copy conveyor spanning exactly `(driftX, -fallY)` per cycle so
 * wrapping from `u -> 1^-` to `u = 0` swaps tiles invisibly at identical world positions (no jump).
 * Fireflies use continuous `sin`/`cos` drift with zero wrapping.
 */
internal class WeatherCurtain private constructor(
    private val layers: List<Layer>,
) {
    private class Layer(
        val entities: List<Entity>,
        val material: UnlitMaterial,
        val cycleSec: Float,
        val fallY: Float,
        val driftX: Float,
        val swayX: Float,
        val swayY: Float,
        val swayFreq: Float,
        val baseOpacity: Float,
        val phase: Float,
        val bobOnly: Boolean,
    )

    private var visible = false

    fun setVisible(show: Boolean, opacity: Float = 1f) {
        visible = show && opacity > 0.01f
        for (l in layers) {
            for (e in l.entities) e.components[ModelComponent::class.java]?.isVisible = visible
            if (visible) l.material.setOpacity((l.baseOpacity * opacity).coerceIn(0f, 1f))
        }
    }

    fun animate(timeSec: Float) {
        if (!visible) return
        for (l in layers) {
            if (l.bobOnly) {
                val x = sin(timeSec * l.swayFreq + l.phase * 6.283185f) * l.swayX
                val y = cos(timeSec * l.swayFreq * 0.71f + l.phase * 4.1f) * l.swayY
                PaintedBatchRenderer.setTransform(l.entities[0], pos = Vector3(x, y, 0f))
            } else {
                val raw = timeSec / l.cycleSec + l.phase
                val u = raw - floor(raw)
                val sway = if (l.swayX > 0f) sin(timeSec * l.swayFreq + l.phase * 6.283185f) * l.swayX else 0f
                val offsets = cycleOffsets(u, l.fallY, l.driftX)
                for (i in l.entities.indices) {
                    val o = offsets[i]
                    PaintedBatchRenderer.setTransform(l.entities[i], pos = Vector3(o[0] + sway, o[1], 0f))
                }
            }
        }
    }

    companion object {
        /**
         * Returns 3 tile `(x, y)` offsets spaced by exactly `(driftX, -fallY)`.
         * As `u` wraps from `1 - eps` to `0`, tiles `(0, 1)` move onto the exact spots `(1, 2)` just left,
         * and the entering tile `(0)` spawns strictly above the top of the frame (`y = +fallY`).
         */
        internal fun cycleOffsets(u: Float, fallY: Float, driftX: Float): Array<FloatArray> {
            val f = u - floor(u)
            return arrayOf(
                floatArrayOf((f - 1f) * driftX, (1f - f) * fallY),
                floatArrayOf(f * driftX, -f * fallY),
                floatArrayOf((f + 1f) * driftX, (-f - 1f) * fallY),
            )
        }

        fun enqueueRain(queue: MutableList<UploadTask>, group: BatchGroup, drawOrderGroup: DrawOrderGroup, onReady: (WeatherCurtain) -> Unit) {
            queue += UploadTask("weather_rain_curtain") {
                val nearMesh = PaintedBatchRenderer.uploadMesh(
                    buildRainMesh(
                        count = 140, seed = 701L, zMin = 2.4f, zMax = 5.6f, xSpan = 9.2f, bandHeight = 8.0f,
                        width = 0.0042f, lenMin = 0.38f, lenMax = 0.72f, slant = 0.16f, tipAlpha = 0.40f,
                    ),
                    "inkweaver_rain_curtain_near",
                ).also { group.meshes += it }
                val farMesh = PaintedBatchRenderer.uploadMesh(
                    buildRainMesh(
                        count = 165, seed = 809L, zMin = -5.5f, zMax = 2.2f, xSpan = 16.0f, bandHeight = 9.2f,
                        width = 0.0062f, lenMin = 0.52f, lenMax = 0.92f, slant = 0.22f, tipAlpha = 0.25f,
                    ),
                    "inkweaver_rain_curtain_far",
                ).also { group.meshes += it }
                val layers = listOf(
                    makeConveyorLayer(group, drawOrderGroup, "RainNear", nearMesh, cycleSec = 0.88f, fallY = 8.0f, driftX = 1.28f, swayX = 0f, swayFreq = 0f, baseOpacity = 0.90f, phase = 0.0f),
                    makeConveyorLayer(group, drawOrderGroup, "RainFar", farMesh, cycleSec = 1.28f, fallY = 9.2f, driftX = 2.02f, swayX = 0f, swayFreq = 0f, baseOpacity = 0.80f, phase = 0.37f),
                )
                onReady(WeatherCurtain(layers))
            }
        }

        fun enqueueSnow(queue: MutableList<UploadTask>, group: BatchGroup, drawOrderGroup: DrawOrderGroup, onReady: (WeatherCurtain) -> Unit) {
            queue += UploadTask("weather_snow_curtain") {
                val nearMesh = PaintedBatchRenderer.uploadMesh(
                    buildFlakeMesh(
                        count = 80, seed = 911L, zMin = 1.6f, zMax = 5.4f, xSpan = 9.0f, bandHeight = 6.8f,
                        rMin = 0.024f, rMax = 0.044f, color = 0xfafcff, alpha = 0.88f, yBase = 0.0f,
                    ),
                    "inkweaver_snow_curtain_near",
                ).also { group.meshes += it }
                val farMesh = PaintedBatchRenderer.uploadMesh(
                    buildFlakeMesh(
                        count = 100, seed = 977L, zMin = -5.5f, zMax = 1.5f, xSpan = 15.0f, bandHeight = 8.0f,
                        rMin = 0.032f, rMax = 0.056f, color = 0xe8f0f9, alpha = 0.64f, yBase = 0.0f,
                    ),
                    "inkweaver_snow_curtain_far",
                ).also { group.meshes += it }
                val layers = listOf(
                    makeConveyorLayer(group, drawOrderGroup, "SnowNear", nearMesh, cycleSec = 13.5f, fallY = 6.8f, driftX = 0.85f, swayX = 0.38f, swayFreq = 0.82f, baseOpacity = 0.95f, phase = 0.0f),
                    makeConveyorLayer(group, drawOrderGroup, "SnowFar", farMesh, cycleSec = 19.0f, fallY = 8.0f, driftX = -0.60f, swayX = 0.45f, swayFreq = 0.58f, baseOpacity = 0.82f, phase = 0.45f),
                )
                onReady(WeatherCurtain(layers))
            }
        }

        fun enqueueFireflies(queue: MutableList<UploadTask>, group: BatchGroup, drawOrderGroup: DrawOrderGroup, onReady: (WeatherCurtain) -> Unit) {
            queue += UploadTask("weather_firefly_curtain") {
                val meshA = PaintedBatchRenderer.uploadMesh(
                    buildFlakeMesh(count = 26, seed = 613L, zMin = 0.4f, zMax = 4.9f, xSpan = 7.2f, bandHeight = 2.6f, rMin = 0.022f, rMax = 0.036f, color = 0xfff08a, alpha = 0.92f, yBase = 0.5f),
                    "inkweaver_fireflies_a",
                ).also { group.meshes += it }
                val meshB = PaintedBatchRenderer.uploadMesh(
                    buildFlakeMesh(count = 22, seed = 647L, zMin = -2.2f, zMax = 4.2f, xSpan = 9.0f, bandHeight = 3.0f, rMin = 0.018f, rMax = 0.032f, color = 0xffcf54, alpha = 0.80f, yBase = 0.7f),
                    "inkweaver_fireflies_b",
                ).also { group.meshes += it }
                val layers = listOf(
                    makeBobLayer(group, drawOrderGroup, "FirefliesA", meshA, swayX = 0.36f, swayY = 0.16f, swayFreq = 0.72f, baseOpacity = 0.95f, phase = 0.1f),
                    makeBobLayer(group, drawOrderGroup, "FirefliesB", meshB, swayX = 0.44f, swayY = 0.19f, swayFreq = 0.51f, baseOpacity = 0.88f, phase = 0.6f),
                )
                onReady(WeatherCurtain(layers))
            }
        }

        private fun makeConveyorLayer(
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
            val mat = makeMat(group)
            val entities = List(3) { i -> makeEntity(group, drawOrderGroup, "${name}_$i", mesh, mat) }
            return Layer(entities, mat, cycleSec, fallY, driftX, swayX, 0f, swayFreq, baseOpacity, phase, bobOnly = false)
        }

        private fun makeBobLayer(
            group: BatchGroup,
            drawOrderGroup: DrawOrderGroup,
            name: String,
            mesh: MeshResource,
            swayX: Float,
            swayY: Float,
            swayFreq: Float,
            baseOpacity: Float,
            phase: Float,
        ): Layer {
            val mat = makeMat(group)
            val ent = makeEntity(group, drawOrderGroup, name, mesh, mat)
            return Layer(listOf(ent), mat, 1f, 0f, 0f, swayX, swayY, swayFreq, baseOpacity, phase, bobOnly = true)
        }

        private fun makeMat(group: BatchGroup): UnlitMaterial = PaintedBatchRenderer.makeMaterial(
            tex = null,
            sampler = null,
            blending = BlendingMode.TRANSPARENT,
            culling = MaterialCullingMode.NONE,
            depthWrite = false,
            opacity = 0f,
        ).also { group.materials += it }

        private fun makeEntity(group: BatchGroup, drawOrderGroup: DrawOrderGroup, name: String, mesh: MeshResource, mat: UnlitMaterial): Entity =
            ModelEntity(mesh, mat).apply {
                setName(name)
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, EnvironmentOrder.WORLD + 120)
                components[ModelComponent::class.java]?.isVisible = false
            }.also {
                group.rootEntity.addChild(it)
                group.entities += it
            }

        internal fun buildRainMesh(
            count: Int,
            seed: Long,
            zMin: Float,
            zMax: Float,
            xSpan: Float,
            bandHeight: Float,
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
                val len = d.range(lenMin, lenMax)
                // Keep every streak strictly inside [0, bandHeight] so tiled copies align cleanly without edge clipping.
                val y = d.range(len, bandHeight)
                val z = d.range(zMin, zMax)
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
                bounds = BoundingBox(Vector3(0f, bandHeight * 0.5f, (zMin + zMax) * 0.5f), Vector3(xSpan + 2f, bandHeight, (zMax - zMin) + 2f)),
            )
        }

        internal fun buildFlakeMesh(
            count: Int,
            seed: Long,
            zMin: Float,
            zMax: Float,
            xSpan: Float,
            bandHeight: Float,
            rMin: Float,
            rMax: Float,
            color: Int,
            alpha: Float,
            yBase: Float = 0.0f,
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
                val r = d.range(rMin, rMax)
                val x = d.range(-xSpan * 0.5f, xSpan * 0.5f)
                val y = d.range(yBase + r, yBase + (bandHeight - r).coerceAtLeast(r + 0.05f))
                val z = d.range(zMin, zMax)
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
                bounds = BoundingBox(Vector3(0f, yBase + bandHeight * 0.5f, (zMin + zMax) * 0.5f), Vector3(xSpan + 2f, bandHeight, (zMax - zMin) + 2f)),
            )
        }
    }
}
