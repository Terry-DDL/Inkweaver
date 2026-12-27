package dev.inkweaver.app.content

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.PreparedMeshData
import dev.inkweaver.app.paint.WorldSkyGround
import dev.inkweaver.app.paint.WorldTextures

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
 * The carved stone seals and the other small things that are touched: the water bowl, the rolled story scroll and the
 * ring that runs out from a strike in the air. Each is a group whose base is at its origin.
 */
internal class DeskSeals {
    private val drawOrder = DrawOrderGroup.create()
    private val meshes = ArrayList<MeshResource>()
    private val materials = ArrayList<UnlitMaterial>()
    private val textures = ArrayList<TextureResource>()
    private val sampler by lazy { WorldTextures.makeClampSampler() }

    /** A seal's stone, and the soft light round its foot while it is pointed at. */
    class Stone(val entity: Entity, private val light: Entity, private val lightInk: UnlitMaterial) {
        /** Not there at all until the seal is pointed at. */
        fun glow(share: Float) {
            light.enabled = share > 0.02f
            lightInk.setOpacity(share.coerceIn(0f, 1f))
        }
    }

    /** A thing that fades as a whole. */
    class Fading(val entity: Entity, private val material: UnlitMaterial) {
        fun fade(opacity: Float) = material.setOpacity(opacity.coerceIn(0f, 1f))
    }

    /** The first is square and of dark red stone, the second round, tall and of pale jade. */
    fun stone(kind: SealKind): Stone {
        val group = Entity().apply { setName("InkSeal$kind") }
        val square = kind == SealKind.FIRST
        val half = HALF_M
        val high = if (square) 0.062f else 0.085f
        if (square) {
            add(group, "SealBody", PaperDeskProp.buildBox(half, high * 0.5f, half, 0x3f0d0a, 0x7c2219), Vector3(0f, high * 0.5f, 0f))
            add(group, "SealCrown", PaperDeskProp.buildBox(half * 0.62f, 0.007f, half * 0.62f, 0x3f0d0a, 0x8a2a1f), Vector3(0f, high + 0.007f, 0f))
        } else {
            add(group, "SealBody", PaperDeskProp.buildDiscY(half, high, 0x6f9479, 0xc8dfc6, segs = 24), Vector3(0f, high * 0.5f, 0f))
            add(group, "SealCrown", PaperDeskProp.buildDiscY(half * 0.62f, 0.012f, 0x86a98d, 0xdcecd8, segs = 24), Vector3(0f, high + 0.006f, 0f))
        }
        // The carved face toward the person.
        val face = half * 1.6f
        add(
            group, "SealSign",
            WorldSkyGround.buildPaperProxyQuad(face, face), Vector3(0f, high * 0.52f, half + 0.0008f),
            material = painted(carved(kind), "inkweaver_seal_sign_$kind"), order = 97,
        )
        val lightInk = unlit()
        val light = Entity().apply { setName("SealLightHolder") }.also { group.addChild(it) }
        add(
            light, "SealLight",
            PaperDeskProp.buildDiscY(half * 1.7f, 0.001f, 0xffd98a, 0xffe9b8, segs = 24), Vector3(0f, 0.001f, 0f),
            material = lightInk,
        )
        light.enabled = false
        return Stone(group, light, lightInk)
    }

    fun bowl(): Entity {
        val group = Entity().apply { setName("InkWaterBowl") }
        add(group, "BowlFoot", PaperDeskProp.buildDiscY(0.022f, 0.008f, 0x6d7f86, 0x9fb0b4, segs = 24), Vector3(0f, 0.004f, 0f))
        add(group, "BowlWall", PaperDeskProp.buildDiscY(0.038f, 0.022f, 0xaebdbd, 0xe7ebe4, segs = 24), Vector3(0f, 0.019f, 0f))
        add(group, "BowlWater", PaperDeskProp.buildDiscY(0.031f, 0.002f, 0x3f6f7a, 0x8fbcc0, segs = 24), Vector3(0f, 0.031f, 0f))
        return group
    }

    /** The story scroll rolled up: what is seen of it is its end. */
    fun rolledScroll(): Entity {
        val group = Entity().apply { setName("InkRolledStory") }
        add(group, "StoryPaper", PaperDeskProp.buildCylinderX(0.03f, 0.018f, 0xb9ac92, 0xf0e6d2, segs = 16), Vector3(0f, 0f, 0f))
        add(group, "StoryTie", PaperDeskProp.buildCylinderX(0.006f, 0.0195f, 0x7a2419, 0xb33626, segs = 16), Vector3(0f, 0f, 0f))
        add(group, "StoryKnobL", PaperDeskProp.buildKnobX(sign = -1f, baseR = 0.012f), Vector3(-0.03f, 0f, 0f))
        add(group, "StoryKnobR", PaperDeskProp.buildKnobX(sign = 1f, baseR = 0.012f), Vector3(0.03f, 0f, 0f))
        return group
    }

    /** A thin ring of radius one in the plane across the view. */
    fun ring(): Fading {
        val group = Entity().apply { setName("InkStrikeRing") }
        val bitmap = Bitmap.createBitmap(RING_PX, RING_PX, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF9FC7A8.toInt(); strokeWidth = RING_PX * 0.035f }
        Canvas(bitmap).drawCircle(RING_PX * 0.5f, RING_PX * 0.5f, RING_PX * 0.46f, paint)
        val material = painted(bitmap, "inkweaver_seal_ring")
        add(group, "Ring", WorldSkyGround.buildPaperProxyQuad(2f, 2f), Vector3(0f, 0f, 0f), material = material, order = 110)
        return Fading(group, material)
    }

    private fun carved(kind: SealKind): Bitmap {
        val square = kind == SealKind.FIRST
        val bitmap = Bitmap.createBitmap(SIGN_PX, SIGN_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val mid = SIGN_PX * 0.5f
        val high = SIGN_PX * 0.74f
        // A lit lower edge under a dark cut reads as carved.
        canvas.drawSign(kind.sign, mid + 2f, mid + 3f, high, if (square) 0xFFD98A70.toInt() else 0xFFF2FAEF.toInt())
        canvas.drawSign(kind.sign, mid, mid, high, if (square) 0xFFF4DCC0.toInt() else 0xFF1F4A33.toInt())
        return bitmap
    }

    private fun painted(bitmap: Bitmap, name: String): UnlitMaterial {
        val texture = WorldTextures.uploadBitmap(bitmap, name, premultiplied = false).also { textures += it }
        return PaintedBatchRenderer.makeMaterial(
            tex = texture, sampler = sampler, blending = BlendingMode.TRANSPARENT,
            culling = MaterialCullingMode.NONE, depthWrite = false, opacity = 1f,
        ).also { materials += it }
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
        materials.forEach { it.close() }; materials.clear()
        meshes.forEach { it.close() }; meshes.clear()
        textures.forEach { it.close() }; textures.clear()
    }

    companion object {
        /** Half the width of a stone: 5.5 cm. */
        const val HALF_M = 0.0275f
        private const val SIGN_PX = 160
        private const val RING_PX = 256
    }
}

/** Stands a small thing at [x], [y], [z], tipped by [pitch], turned by [yaw] and leaned by [roll] degrees. */
internal fun Entity.stand(x: Float, y: Float, z: Float, pitch: Float = 0f, yaw: Float = 0f, roll: Float = 0f, scale: Float = 1f) {
    PaintedBatchRenderer.setTransform(this, pos = Vector3(x, y, z), eulerDeg = EulerAngles(pitch, yaw, roll), scale = Vector3(scale, scale, scale))
}
