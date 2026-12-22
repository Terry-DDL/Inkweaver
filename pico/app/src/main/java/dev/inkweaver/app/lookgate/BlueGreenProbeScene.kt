package dev.inkweaver.app.lookgate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureParameter
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.SamplerMagFilter
import com.pico.spatial.core.ecs.resource.SamplerMinFilter
import com.pico.spatial.core.ecs.resource.SamplerWrapMode
import com.pico.spatial.core.ecs.resource.TextureCreateOption
import com.pico.spatial.core.ecs.resource.TextureEncoding
import com.pico.spatial.core.ecs.resource.TextureMipmapMode
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val TAG = "BlueGreenLookGate"

/**
 * IW-10A 20-minute SDK probe verifying on PICO Spatial SDK 6.3.4 / Emulator 6.3.1:
 * 1. Whether [UnlitMaterial] displays [MeshModel.colors] (left quad: no texture; middle quad:
 *    with warm white grain texture; right quad: textured reference swatch with no vertex colors).
 * 2. Whether [MaterialCullingMode.FRONT] on an enlarged shell renders a clean dark ink contour halo.
 * 3. Whether an r = 82 m sky dome renders without far-plane clipping (warm silk background #F3DFC0).
 */
internal class BlueGreenProbeScene {
    val rootEntity: Entity = Entity().apply {
        setName("BlueGreenProbeRoot")
    }

    private val ownedMeshes = ArrayList<MeshResource>()
    private val ownedMaterials = ArrayList<UnlitMaterial>()
    private val ownedTextures = ArrayList<TextureResource>()

    fun initialize(context: Context) {
        val clampSampler = MaterialTextureSampler().apply {
            sWrapMode = SamplerWrapMode.CLAMP_TO_EDGE
            tWrapMode = SamplerWrapMode.CLAMP_TO_EDGE
            minFilter = SamplerMinFilter.LINEAR_MIPMAP_LINEAR
            magFilter = SamplerMagFilter.LINEAR
        }

        // Far-clip test: concentric sky rings from r = 90 down to r = 12 (different colors so we read the exact far clip!)
        // Outer -> Inner: 90m red, 65m purple, 50m blue, 38m teal, 28m ochre, 20m olive, 14m warm silk
        val ringSpecs = listOf(
            Triple(90f, 0xFFFF0000.toInt(), "r90_red"),
            Triple(65f, 0xFF8800AA.toInt(), "r65_purple"),
            Triple(50f, 0xFF1F6F93.toInt(), "r50_azurite"),
            Triple(38f, 0xFF2F7F73.toInt(), "r38_malachite"),
            Triple(28f, 0xFFCFA56A.toInt(), "r28_ochre"),
            Triple(20f, 0xFF6AA57C.toInt(), "r20_sage"),
            Triple(14f, 0xFFF3DFC0.toInt(), "r14_silk"),
        )
        // Render as vertical bands in front of the viewer at exact distances!
        ringSpecs.forEachIndexed { idx, (dist, argb, label) ->
            val xOff = -2.4f + idx * 0.8f
            val bandTex = trackTex(createSolidTexture(argb, "probe_dist_$label"))
            val bandMat = trackMat(
                UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                    setBaseColor(Color4(1f, 1f, 1f, 1f))
                    setBaseColorTextureParameter(MaterialTextureParameter(bandTex, clampSampler))
                    setCullingMode(MaterialCullingMode.NONE)
                    setApplyToneMapping(false)
                }
            )
            // Scale width/height proportionally to distance so all strips look the same angular size
            val s = dist / 10f
            val bandMesh = trackMesh(buildQuadrantQuadMesh("probe_band_$label", 0.5f * s, null, null, null, null))
            rootEntity.addChild(
                ModelEntity(bandMesh, bandMat).apply {
                    setName("ProbeDist_$label")
                    components[TransformComponent::class.java]?.setPosition(Vector3(xOff * s, 2.35f + (dist - 14f) * 0.08f, -dist))
                }
            )
        }

        // Also test r = 18m sky dome vs r = 82m sky dome
        val skyTex = trackTex(createSolidTexture(0xFFE8DCC8.toInt(), "probe_sky_82m"))
        val skyMat = trackMat(
            UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4(1f, 1f, 1f, 1f))
                setBaseColorTextureParameter(MaterialTextureParameter(skyTex, clampSampler))
                setCullingMode(MaterialCullingMode.NONE)
                setDepthWrite(false)
                setApplyToneMapping(false)
            }
        )
        val skyMesh = trackMesh(buildSphereMesh(radius = 82f, segU = 32, segV = 16, name = "probe_sky_dome"))
        rootEntity.addChild(
            ModelEntity(skyMesh, skyMat).apply {
                setName("ProbeSkyDome")
                components[TransformComponent::class.java]?.setPosition(Vector3(0f, 1.62f, 0f))
            }
        )

        // Quadrant colors: TL red #FF2222, TR malachite #2F7F73, BL azurite #1F6F93, BR cinnabar #CF4A2C
        // Linearized sRGB -> linear check!
        fun lin(hex: Int): Color4 = Color4(
            Rgb.srgbToLinear(((hex ushr 16) and 0xFF) / 255f),
            Rgb.srgbToLinear(((hex ushr 8) and 0xFF) / 255f),
            Rgb.srgbToLinear((hex and 0xFF) / 255f),
            1f,
        )
        val cTL = lin(0xFF2222)
        val cTR = lin(0x2F7F73)
        val cBL = lin(0x1F6F93)
        val cBR = lin(0xCF4A2C)

        // Left quad: MeshModel.colors, NO texture
        val leftMesh = trackMesh(buildQuadrantQuadMesh("probe_left_vc", 0.7f, cTL, cTR, cBL, cBR))
        val leftMat = trackMat(
            UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4(1f, 1f, 1f, 1f))
                setCullingMode(MaterialCullingMode.NONE)
                setApplyToneMapping(false)
            }
        )
        rootEntity.addChild(
            ModelEntity(leftMesh, leftMat).apply {
                setName("ProbeLeftVertexColorNoTex")
                components[TransformComponent::class.java]?.setPosition(Vector3(-0.85f, 1.62f, -2.6f))
            }
        )

        // Middle quad: MeshModel.colors + subtle warm white grain texture
        val grainTex = trackTex(createGrainTexture(128, "probe_warm_grain"))
        val midMesh = trackMesh(buildQuadrantQuadMesh("probe_mid_vc_tex", 0.7f, cTL, cTR, cBL, cBR))
        val midMat = trackMat(
            UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4(1f, 1f, 1f, 1f))
                setBaseColorTextureParameter(MaterialTextureParameter(grainTex, clampSampler))
                setCullingMode(MaterialCullingMode.NONE)
                setApplyToneMapping(false)
            }
        )
        rootEntity.addChild(
            ModelEntity(midMesh, midMat).apply {
                setName("ProbeMiddleVertexColorWithGrainTex")
                components[TransformComponent::class.java]?.setPosition(Vector3(0f, 1.62f, -2.6f))
            }
        )

        // Right quad: NO MeshModel.colors, painted texture reference swatch
        val swatchTex = trackTex(createQuadrantSwatchTexture(128, "probe_ref_swatch"))
        val rightMesh = trackMesh(buildQuadrantQuadMesh("probe_right_tex_ref", 0.7f, null, null, null, null))
        val rightMat = trackMat(
            UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4(1f, 1f, 1f, 1f))
                setBaseColorTextureParameter(MaterialTextureParameter(swatchTex, clampSampler))
                setCullingMode(MaterialCullingMode.NONE)
                setApplyToneMapping(false)
            }
        )
        rootEntity.addChild(
            ModelEntity(rightMesh, rightMat).apply {
                setName("ProbeRightTextureReference")
                components[TransformComponent::class.java]?.setPosition(Vector3(0.85f, 1.62f, -2.6f))
            }
        )

        // Below-center culling test sphere: inner malachite (BACK culled), outer dark ink (FRONT culled)
        val innerTex = trackTex(createSolidTexture(0xFF2F7F73.toInt(), "probe_inner_malachite"))
        val outerTex = trackTex(createSolidTexture(0xFF161312.toInt(), "probe_outer_ink"))
        val innerMesh = trackMesh(buildSphereMesh(0.25f, 28, 18, "probe_sphere_inner"))
        val outerMesh = trackMesh(buildSphereMesh(0.278f, 28, 18, "probe_sphere_outer"))
        val innerMat = trackMat(
            UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4(1f, 1f, 1f, 1f))
                setBaseColorTextureParameter(MaterialTextureParameter(innerTex, clampSampler))
                setCullingMode(MaterialCullingMode.BACK)
                setApplyToneMapping(false)
            }
        )
        val outerMat = trackMat(
            UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4(1f, 1f, 1f, 1f))
                setBaseColorTextureParameter(MaterialTextureParameter(outerTex, clampSampler))
                setCullingMode(MaterialCullingMode.FRONT)
                setApplyToneMapping(false)
            }
        )
        rootEntity.addChild(
            ModelEntity(innerMesh, innerMat).apply {
                setName("ProbeSphereInnerBackCulled")
                components[TransformComponent::class.java]?.setPosition(Vector3(-0.38f, 0.85f, -2.6f))
            }
        )
        rootEntity.addChild(
            ModelEntity(outerMesh, outerMat).apply {
                setName("ProbeSphereOuterFrontCulled")
                components[TransformComponent::class.java]?.setPosition(Vector3(-0.38f, 0.85f, -2.6f))
            }
        )

        // Right comparison sphere: inner BACK culled, outer BACK culled with flipped winding (to verify winding convention too)
        val innerMat2 = trackMat(
            UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4(1f, 1f, 1f, 1f))
                setBaseColorTextureParameter(MaterialTextureParameter(innerTex, clampSampler))
                setCullingMode(MaterialCullingMode.BACK)
                setApplyToneMapping(false)
            }
        )
        val outerFlippedMesh = trackMesh(buildSphereMesh(0.278f, 28, 18, "probe_sphere_outer_flipped", flipWinding = true))
        val outerFlippedMat = trackMat(
            UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4(1f, 1f, 1f, 1f))
                setBaseColorTextureParameter(MaterialTextureParameter(outerTex, clampSampler))
                setCullingMode(MaterialCullingMode.BACK)
                setApplyToneMapping(false)
            }
        )
        rootEntity.addChild(
            ModelEntity(innerMesh, innerMat2).apply {
                setName("ProbeSphere2InnerBackCulled")
                components[TransformComponent::class.java]?.setPosition(Vector3(0.38f, 0.85f, -2.6f))
            }
        )
        rootEntity.addChild(
            ModelEntity(outerFlippedMesh, outerFlippedMat).apply {
                setName("ProbeSphere2OuterFlippedBackCulled")
                components[TransformComponent::class.java]?.setPosition(Vector3(0.38f, 0.85f, -2.6f))
            }
        )

        Log.i(
            TAG,
            "probe_initialized leftHasColors=${leftMesh.hasColors()} midHasColors=${midMesh.hasColors()} " +
                "rightHasColors=${rightMesh.hasColors()} meshes=${ownedMeshes.size} mats=${ownedMaterials.size}",
        )
    }

    fun release() {
        ownedMaterials.forEach { it.close() }
        ownedMaterials.clear()
        ownedMeshes.forEach { it.close() }
        ownedMeshes.clear()
        ownedTextures.forEach { it.close() }
        ownedTextures.clear()
        rootEntity.destroy(true)
    }

    private fun trackMesh(m: MeshResource): MeshResource = m.also { ownedMeshes.add(it) }
    private fun trackMat(m: UnlitMaterial): UnlitMaterial = m.also { ownedMaterials.add(it) }
    private fun trackTex(t: TextureResource): TextureResource = t.also { ownedTextures.add(it) }

    private fun uploadBitmap(bmp: Bitmap, name: String): TextureResource {
        val opts = TextureCreateOption().apply {
            this.name = name
            textureEncoding = TextureEncoding.SRGB
            mipmapMode = TextureMipmapMode.GENERATE_ALL
        }
        val tex = TextureResource.create(bmp, opts)
        bmp.recycle()
        return tex
    }

    private fun createSolidTexture(argb: Int, name: String): TextureResource {
        val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(argb)
        return uploadBitmap(bmp, name)
    }

    private fun createGrainTexture(size: Int, name: String): TextureResource {
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val n = ((x * 374761393 + y * 668265263) xor 0x5bd1e995) and 0xFF
                val v = 242 + (n % 14) // subtle warm-white paper grain near 1.0
                pixels[y * size + x] = Color.rgb(v.coerceAtMost(255), (v - 2).coerceAtMost(255), (v - 5).coerceAtMost(255))
            }
        }
        val bmp = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
        return uploadBitmap(bmp, name)
    }

    private fun createQuadrantSwatchTexture(size: Int, name: String): TextureResource {
        val pixels = IntArray(size * size)
        val half = size / 2
        val tl = 0xFFFF2222.toInt()
        val tr = 0xFF2F7F73.toInt()
        val bl = 0xFF1F6F93.toInt()
        val br = 0xFFCF4A2C.toInt()
        for (y in 0 until size) {
            for (x in 0 until size) {
                val color = if (y < half) {
                    if (x < half) tl else tr
                } else {
                    if (x < half) bl else br
                }
                pixels[y * size + x] = color
            }
        }
        val bmp = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
        return uploadBitmap(bmp, name)
    }

    private fun buildQuadrantQuadMesh(
        name: String,
        size: Float,
        cTL: Color4?,
        cTR: Color4?,
        cBL: Color4?,
        cBR: Color4?,
    ): MeshResource {
        val h = size * 0.5f
        val useColors = cTL != null && cTR != null && cBL != null && cBR != null
        // 4 separate sub-quads so vertex colors are sharp (no bilinear interpolation across quadrants)
        val positions = ArrayList<Vector3>(16)
        val normals = ArrayList<Vector3>(16)
        val uvs = ArrayList<Vector2>(16)
        val colors = if (useColors) ArrayList<Color4>(16) else null
        val indices = ArrayList<Int>(24)

        fun addSub(x0: Float, y0: Float, x1: Float, y1: Float, u0: Float, v0: Float, u1: Float, v1: Float, col: Color4?) {
            val base = positions.size
            positions.add(Vector3(x0, y0, 0f))
            positions.add(Vector3(x1, y0, 0f))
            positions.add(Vector3(x1, y1, 0f))
            positions.add(Vector3(x0, y1, 0f))
            repeat(4) { normals.add(Vector3(0f, 0f, 1f)) }
            uvs.add(Vector2(u0, v0))
            uvs.add(Vector2(u1, v0))
            uvs.add(Vector2(u1, v1))
            uvs.add(Vector2(u0, v1))
            if (col != null && colors != null) {
                repeat(4) { colors.add(col) }
            }
            indices.add(base); indices.add(base + 1); indices.add(base + 2)
            indices.add(base); indices.add(base + 2); indices.add(base + 3)
        }

        // Top-left, top-right, bottom-left, bottom-right
        addSub(-h, 0f, 0f, h, 0f, 0f, 0.5f, 0.5f, cTL)
        addSub(0f, 0f, h, h, 0.5f, 0f, 1f, 0.5f, cTR)
        addSub(-h, -h, 0f, 0f, 0f, 0.5f, 0.5f, 1f, cBL)
        addSub(0f, -h, h, 0f, 0.5f, 0.5f, 1f, 1f, cBR)

        val model = MeshModel(
            positions = positions,
            triangleIndices = indices,
            normals = normals,
            uv0 = uvs,
            colors = colors,
        )
        return MeshResource.createWithMeshModel(
            model = model,
            bounds = BoundingBox(Vector3.ZERO, Vector3(h, h, 0.05f)),
            name = name,
        )
    }

    private fun buildSphereMesh(
        radius: Float,
        segU: Int,
        segV: Int,
        name: String,
        flipWinding: Boolean = false,
    ): MeshResource {
        val positions = ArrayList<Vector3>()
        val normals = ArrayList<Vector3>()
        val uvs = ArrayList<Vector2>()
        val indices = ArrayList<Int>()
        for (v in 0..segV) {
            val tv = v.toFloat() / segV
            val phi = tv * PI.toFloat()
            val ny = cos(phi)
            val sinPhi = sin(phi)
            for (u in 0..segU) {
                val tu = u.toFloat() / segU
                val theta = tu * (PI.toFloat() * 2f)
                val nx = sinPhi * cos(theta)
                val nz = sinPhi * sin(theta)
                positions.add(Vector3(nx * radius, ny * radius, nz * radius))
                normals.add(Vector3(nx, ny, nz))
                uvs.add(Vector2(tu, tv))
            }
        }
        val stride = segU + 1
        for (v in 0 until segV) {
            for (u in 0 until segU) {
                val i0 = v * stride + u
                val i1 = i0 + 1
                val i2 = i0 + stride
                val i3 = i2 + 1
                // Outward CCW winding: (i0, i1, i2), (i1, i3, i2)
                if (!flipWinding) {
                    indices.add(i0); indices.add(i1); indices.add(i2)
                    indices.add(i1); indices.add(i3); indices.add(i2)
                } else {
                    indices.add(i0); indices.add(i2); indices.add(i1)
                    indices.add(i1); indices.add(i2); indices.add(i3)
                }
            }
        }
        val model = MeshModel(
            positions = positions,
            triangleIndices = indices,
            normals = normals,
            uv0 = uvs,
        )
        return MeshResource.createWithMeshModel(
            model = model,
            bounds = BoundingBox(Vector3.ZERO, Vector3(radius, radius, radius)),
            name = name,
        )
    }
}
