package dev.inkweaver.app.content

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Log
import androidx.compose.runtime.withFrameNanos
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureParameter
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.PreparedMeshData
import dev.inkweaver.app.paint.WorldTextures
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** The character each seal carries. */
internal val SealKind.sign: String get() = if (this == SealKind.FIRST) "\u5165" else "\u6B78"

/** Writes [sign] with its middle at [cx], [cy], [high] tall. */
internal fun Canvas.drawSign(sign: String, cx: Float, cy: Float, high: Float, color: Int) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = high
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    }
    drawText(sign, cx, cy - (paint.ascent() + paint.descent()) * 0.5f, paint)
}

/**
 * The carved stone seals and the other small things that are touched: the water bowl and the rolled story scroll. Each is a group whose base is at its origin.
 */
internal class DeskSeals {
    private val drawOrder = DrawOrderGroup.create()
    private val meshes = ArrayList<MeshResource>()
    private val materials = ArrayList<UnlitMaterial>()
    private val textures = ArrayList<TextureResource>()
    private val sampler by lazy { WorldTextures.makeClampSampler() }
    private val painting = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val skins = HashMap<SealKind, UnlitMaterial>()

    /** A seal's stone, and the soft light round its foot while it is pointed at. */
    class Stone(val entity: Entity, private val light: Entity, private val lightInk: UnlitMaterial) {
        /** Not there at all until the seal is pointed at. */
        fun glow(share: Float) {
            light.enabled = share > 0.02f
            lightInk.setOpacity(share.coerceIn(0f, 1f))
        }
    }

    /** The seal of [kind]: the red one enters, the jade one returns. */
    fun stone(kind: SealKind): Stone {
        val group = Entity().apply { setName("InkSeal$kind") }
        add(group, "SealStone$kind", data(SealModels.mesh(kind)), Vector3(0f, 0f, 0f), material = stoneSkin(kind))
        val lightInk = unlit()
        val light = Entity().apply { setName("SealLightHolder") }.also { group.addChild(it) }
        add(
            light, "SealLight",
            PaperDeskProp.buildDiscY(HALF_M * 1.7f, 0.001f, 0xffd98a, 0xffe9b8, segs = 24), Vector3(0f, 0.001f, 0f),
            material = lightInk,
        )
        light.enabled = false
        return Stone(group, light, lightInk)
    }

    /** A piece of the broken jade seal: its entity's origin is the piece's middle, [home] is where that sat in the whole. */
    class Piece(val entity: Entity, val home: Vector3)

    /** The jade seal in its pieces, for breaking it: hang them in a group standing where the seal stood. */
    suspend fun shards(): List<Piece> {
        val skin = stoneSkin(SealKind.SECOND)
        // Cut beside the main thread and uploaded one piece a frame: all at once held it for seconds.
        val broken = withContext(Dispatchers.Default) { SealModels.shards() }
        return allOrNone { made ->
            broken.mapIndexed { i, shard ->
                withFrameNanos { }
                val group = Entity().apply { setName("InkSealPiece$i") }.also { made += it }
                val (x, y, z) = shard.centre
                add(group, "SealShard$i", data(shard.mesh, x, y, z), Vector3(0f, 0f, 0f), material = skin)
                val home = Vector3(x, y, z)
                PaintedBatchRenderer.setTransform(group, pos = home)
                Piece(group, home)
            }
        }
    }

    /** Builds over several frames; where it is cancelled or fails, what it had made so far is destroyed. */
    private inline fun <T> allOrNone(build: (MutableList<Entity>) -> T): T {
        val made = ArrayList<Entity>()
        var done = false
        try {
            return build(made).also { done = true }
        } finally {
            if (!done) made.forEach { it.destroy() }
        }
    }

    /** The lines of light on the jade seal before it breaks; stands where the seal stands. */
    class Cracks(val entity: Entity, private val steps: List<Entity>) {
        /** Grown to [k] of the way, 0 to 1. */
        fun show(k: Float) {
            val at = if (k <= 0f) -1 else (k.coerceAtMost(1f) * steps.size).toInt().coerceAtMost(steps.size - 1)
            steps.forEachIndexed { i, step -> step.enabled = i == at }
        }
    }

    suspend fun cracks(): Cracks {
        val grown = withContext(Dispatchers.Default) { (1..CRACK_STEPS).map { SealModels.cracks(it / CRACK_STEPS.toFloat()) } }
        return allOrNone { made -> crackSteps(grown, Entity().apply { setName("InkSealCracks") }.also { made += it }) }
    }

    private suspend fun crackSteps(grown: List<SealMesh>, group: Entity): Cracks {
        val light = unlit().also { it.setBaseColor(Color4(1f, 0.97f, 0.82f, 1f)) }
        val steps = (1..CRACK_STEPS).map { i ->
            val step = Entity().apply { setName("InkSealCrack$i") }.also { group.addChild(it) }
            withFrameNanos { }
            val lines = grown[i - 1]
            // The first step may hold no line yet, and the engine takes no empty mesh.
            if (lines.indices.isNotEmpty()) add(step, "SealCrack$i", data(lines), Vector3(0f, 0f, 0f), material = light, order = 98)
            step.enabled = false
            step
        }
        return Cracks(group, steps)
    }

    /** The print of the seal of [kind] on paper, [px] square. */
    fun mark(kind: SealKind, px: Int = 256): Bitmap =
        Bitmap.createBitmap(SealModels.mark(kind, px), px, px, Bitmap.Config.ARGB_8888)

    /** The stone of [kind]: one plain colour at once, its painting as soon as it is done beside the main thread. */
    private fun stoneSkin(kind: SealKind): UnlitMaterial = skins.getOrPut(kind) {
        val material = PaintedBatchRenderer.makeMaterial(
            tex = null, sampler = null, blending = BlendingMode.OPAQUE,
            culling = MaterialCullingMode.BACK, depthWrite = true, opacity = 1f,
        ).also { materials += it }
        val plain = SealModels.plain(kind)
        material.setBaseColor(Color4((plain shr 16 and 255) / 255f, (plain shr 8 and 255) / 255f, (plain and 255) / 255f, 1f))
        painting.launch {
            try {
                val px = SealModels.TEXTURE_PX
                val bitmap = withContext(Dispatchers.Default) {
                    Bitmap.createBitmap(SealModels.texture(kind), px, px, Bitmap.Config.ARGB_8888)
                }
                val texture = try {
                    WorldTextures.uploadBitmap(bitmap, "inkweaver_seal_stone_$kind")
                } finally {
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
                textures += texture
                material.setBaseColorTextureParameter(MaterialTextureParameter(texture, sampler))
                material.setBaseColor(Color4(1f, 1f, 1f, 1f))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w("DeskSeals", "Could not paint $kind seal", failure)
            }
        }
        material
    }

    /** [mesh] as the engine takes it, moved so that [x], [y], [z] is its origin. */
    private fun data(mesh: SealMesh, x: Float = 0f, y: Float = 0f, z: Float = 0f): PreparedMeshData {
        val p = mesh.positions
        val count = p.size / 3
        val at = List(count) { Vector3(p[it * 3] - x, p[it * 3 + 1] - y, p[it * 3 + 2] - z) }
        val uv = List(count) { Vector2(mesh.uvs[it * 2], mesh.uvs[it * 2 + 1]) }
        val model = MeshModel(positions = at, triangleIndices = mesh.indices.toList(), normals = null, uv0 = uv, colors = List(count) { Color4(1f, 1f, 1f, 1f) })
        return PreparedMeshData(model, BoundingBox(Vector3.ZERO, Vector3(BOUND_M, BOUND_M, BOUND_M)))
    }

    /** A soft warm ring of light round what comes next, turned to the person; its middle leaves the thing clear. */
    class Halo(val entity: Entity, private val ink: UnlitMaterial) {
        /** At [at] seen from [eyes], [wide] metres to each side; it breathes slowly and never goes out. */
        fun show(at: Vector3, eyes: Vector3, wide: Float, seconds: Float, arrived: Float) {
            val dx = eyes.x - at.x; val dy = eyes.y - at.y; val dz = eyes.z - at.z
            val long = hypot(hypot(dx, dz), dy).coerceAtLeast(0.01f)
            // Well before the thing, so that the light does not dip into what it stands on; as large to the eye as there.
            val before = minOf(wide * 2.6f / long, 0.4f)
            entity.enabled = true
            entity.stand(
                at.x + dx * before, at.y + dy * before, at.z + dz * before,
                pitch = atan2(-dy, hypot(dx, dz)) * DEG, yaw = atan2(dx, dz) * DEG, scale = wide * (1f - before),
            )
            ink.setOpacity(arrived * (0.72f + 0.28f * sin(seconds * 2f * PI.toFloat() / BREATH_S)))
        }
    }

    /** [desk] is the group the desk is painted in. */
    fun halo(desk: DrawOrderGroup): Halo {
        val group = Entity().apply { setName("InkNextGlow") }
        val sides = 32
        val points = arrayListOf(Vector3(0f, 0f, 0f))
        val colors = arrayListOf(Color4(1f, 0.8f, 0.4f, 0f))
        val rings = listOf(0.4f to 0.12f, 0.68f to 0.75f, 1f to 0f)
        for ((r, a) in rings) for (i in 0 until sides) {
            val t = i * 2f * PI.toFloat() / sides
            points += Vector3(cos(t) * r, sin(t) * r, 0f)
            colors += Color4(1f, 0.72f, 0.3f, a)
        }
        val faces = ArrayList<Int>()
        for (i in 0 until sides) {
            val j = (i + 1) % sides
            faces.addAll(listOf(0, 1 + i, 1 + j))
            for (ring in 0 until rings.lastIndex) {
                val a = 1 + ring * sides; val b = a + sides
                faces.addAll(listOf(a + i, b + i, b + j, a + i, b + j, a + j))
            }
        }
        val model = MeshModel(positions = points, triangleIndices = faces, normals = null, uv0 = points.map { Vector2(0f, 0f) }, colors = colors)
        val ink = PaintedBatchRenderer.makeMaterial(
            tex = null, sampler = null, blending = BlendingMode.TRANSPARENT,
            culling = MaterialCullingMode.NONE, depthWrite = false, opacity = 1f,
        ).also { materials += it }
        add(group, "NextGlow", PreparedMeshData(model, BoundingBox(Vector3.ZERO, Vector3(1f, 1f, 1f))), Vector3(0f, 0f, 0f), material = ink, order = 97)
        // Painted after the desk, which would otherwise paint over what stands before it.
        group.getChildren().forEach { it.components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(desk, 99) }
        group.enabled = false
        return Halo(group, ink)
    }

    fun bowl(): Entity {
        val group = Entity().apply { setName("InkWaterBowl") }
        add(group, "BowlFoot", PaperDeskProp.buildDiscY(0.022f, 0.008f, 0x6d7f86, 0x9fb0b4, segs = 24), Vector3(0f, 0.004f, 0f))
        add(group, "BowlWall", PaperDeskProp.buildDiscY(0.038f, 0.022f, 0xaebdbd, 0xe7ebe4, segs = 24), Vector3(0f, 0.019f, 0f))
        add(group, "BowlWater", PaperDeskProp.buildDiscY(0.031f, 0.002f, 0x3f6f7a, 0x8fbcc0, segs = 24), Vector3(0f, 0.031f, 0f))
        return group
    }

    /** The story scroll rolled up, its paper [long] times its shortest. */
    fun rolledScroll(long: Float = 1f): Entity {
        val group = Entity().apply { setName("InkRolledStory") }
        add(group, "StoryPaper", PaperDeskProp.buildCylinderX(0.03f * long, 0.018f, 0xb9ac92, 0xf0e6d2, segs = 16), Vector3(0f, 0f, 0f))
        add(group, "StoryTie", PaperDeskProp.buildCylinderX(0.006f, 0.0195f, 0x7a2419, 0xb33626, segs = 16), Vector3(0f, 0f, 0f))
        add(group, "StoryKnobL", PaperDeskProp.buildKnobX(sign = -1f, baseR = 0.012f), Vector3(-0.03f * long, 0f, 0f))
        add(group, "StoryKnobR", PaperDeskProp.buildKnobX(sign = 1f, baseR = 0.012f), Vector3(0.03f * long, 0f, 0f))
        return group
    }

    private fun unlit() = PaintedBatchRenderer.makeMaterial(
        tex = null, sampler = null, blending = BlendingMode.TRANSPARENT,
        culling = MaterialCullingMode.BACK, depthWrite = true, opacity = 1f,
    ).also { materials += it }

    private fun add(
        group: Entity,
        name: String,
        data: PreparedMeshData,
        at: Vector3,
        material: UnlitMaterial = unlit(),
        order: Int = 96,
    ) {
        val mesh = PaintedBatchRenderer.uploadMesh(data, "inkweaver_seal_$name").also { meshes += it }
        val entity = ModelEntity(mesh, material).apply {
            setName(name)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrder, order)
        }
        PaintedBatchRenderer.setTransform(entity, pos = at)
        group.addChild(entity)
    }

    fun release() {
        painting.cancel()
        skins.clear()
        materials.forEach { it.close() }; materials.clear()
        meshes.forEach { it.close() }; meshes.clear()
        textures.forEach { it.close() }; textures.clear()
    }

    companion object {
        /** Half the width of a stone: 5.5 cm. */
        const val HALF_M = 0.0275f
        private const val BOUND_M = 0.13f
        private const val CRACK_STEPS = 8
        private const val BREATH_S = 2.8f
        private const val DEG = (180.0 / PI).toFloat()
    }
}

/** Stands a small thing at [x], [y], [z], tipped by [pitch], turned by [yaw] and leaned by [roll] degrees. */
internal fun Entity.stand(x: Float, y: Float, z: Float, pitch: Float = 0f, yaw: Float = 0f, roll: Float = 0f, scale: Float = 1f) {
    PaintedBatchRenderer.setTransform(this, pos = Vector3(x, y, z), eulerDeg = EulerAngles(pitch, yaw, roll), scale = Vector3(scale, scale, scale))
}
