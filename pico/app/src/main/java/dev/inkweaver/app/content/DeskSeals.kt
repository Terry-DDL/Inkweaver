package dev.inkweaver.app.content

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Log
import androidx.compose.runtime.withFrameNanos
import com.pico.spatial.core.ecs.OpacityControllerComponent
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

    private val glowInk by lazy {
        PaintedBatchRenderer.makeMaterial(
            tex = null, sampler = null, blending = BlendingMode.TRANSPARENT,
            culling = MaterialCullingMode.BACK, depthWrite = false, opacity = 1f,
        ).also { materials += it }
    }

    /**
     * The light of what comes next, in the shape of the thing itself ([glowShell]): hang it where the thing's mesh hangs.
     * [width] is in that mesh's metres; [desk] is the group the desk is painted in. Off until it is its turn.
     */
    fun light(name: String, positions: FloatArray, indices: IntArray, width: Float, desk: DrawOrderGroup): Entity {
        val shell = glowShell(positions, indices, width)
        val count = shell.alphas.size
        val at = List(count) { Vector3(shell.positions[it * 3], shell.positions[it * 3 + 1], shell.positions[it * 3 + 2]) }
        val model = MeshModel(
            positions = at, triangleIndices = shell.indices.toList(), normals = null, uv0 = List(count) { Vector2(0f, 0f) },
            colors = List(count) {
                // Linear colours: a pale gold line, amber round it, so that it also shows on the beige desk.
                if (shell.alphas[it] >= GLOW_LINE_ALPHA) Color4(1f, 0.72f, 0.22f, shell.alphas[it]) else Color4(1f, 0.4f, 0.04f, shell.alphas[it])
            },
        )
        val group = Entity().apply { setName("InkNextGlow$name") }
        add(group, "NextGlow$name", PreparedMeshData(model, BoundingBox(Vector3.ZERO, Vector3(1f, 1f, 1f))), Vector3(0f, 0f, 0f), material = glowInk, order = 97)
        // Painted after the desk, which would otherwise paint over what stands before it.
        group.getChildren().forEach { it.components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(desk, 99) }
        group.enabled = false
        return group
    }

    /** It pulses clearly and never goes out; [arrived] is 0 when its turn begins. */
    fun breathe(seconds: Float, arrived: Float) {
        glowInk.setOpacity(arrived * pulse(seconds))
    }

    /** The celadon water bowl, painted with the desk's [skin]. */
    fun bowl(skin: UnlitMaterial): Entity {
        val group = Entity().apply { setName("InkWaterBowl") }
        add(group, "Bowl", DeskCraft.bowl(DeskLayout.BOWL_X), Vector3(0f, 0f, 0f), material = skin)
        return group
    }

    /** The shapes the lights of the bowl and of the rolled story go round. */
    fun bowlShape(): Pair<FloatArray, IntArray> = shape(DeskCraft.bowl(DeskLayout.BOWL_X))

    fun rolledShape(long: Float): Pair<FloatArray, IntArray> =
        shape(PaperDeskProp.buildCylinderX(0.03f * long + 0.012f, 0.0195f, 0, 0, segs = 16))

    private fun shape(data: PreparedMeshData): Pair<FloatArray, IntArray> {
        val at = data.model.positions
        return FloatArray(at.size * 3) { val p = at[it / 3]; when (it % 3) { 0 -> p.x; 1 -> p.y; else -> p.z } } to
            data.model.triangleIndices!!.toIntArray()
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
    }
}

/** A thing and all that hangs on it, [share] of the way there: at 0 it is not drawn at all. */
internal fun Entity.there(share: Float) {
    val part = share.coerceIn(0f, 1f)
    enabled = part > 0.02f
    if (components[OpacityControllerComponent::class.java]?.opacity != part) {
        components[OpacityControllerComponent::class.java] = OpacityControllerComponent(part)
    }
}

/** Stands a small thing at [x], [y], [z], tipped by [pitch], turned by [yaw] and leaned by [roll] degrees. */
internal fun Entity.stand(x: Float, y: Float, z: Float, pitch: Float = 0f, yaw: Float = 0f, roll: Float = 0f, scale: Float = 1f) {
    PaintedBatchRenderer.setTransform(this, pos = Vector3(x, y, z), eulerDeg = EulerAngles(pitch, yaw, roll), scale = Vector3(scale, scale, scale))
}
