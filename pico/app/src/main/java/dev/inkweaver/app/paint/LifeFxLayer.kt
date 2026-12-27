package dev.inkweaver.app.paint

import dev.inkweaver.app.content.ContractToWorldTransform
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.touch.LifeWorldFx
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Renders the seven painted `LifePlayer.worldFx` cues using only existing textures, meshes, and `UnlitMaterial`
 * transparency (IW-34). All entities start hidden and cost nothing while idle; [clear] hides everything instantly on Return.
 */
internal class LifeFxLayer(
    private val group: BatchGroup,
    private val swellRoot: Entity,
    private val drawOrderGroup: DrawOrderGroup,
    private val environment: SharedEnvironment,
    private val palette: MoodPalette,
    private val subjectRadius: Float,
    private val glowRgb: Int = 0xffd27a,
    private val translucent: Boolean = false,
) {
    private val glowLinear = Painter.rgb(glowRgb).let { c -> FloatArray(3) { Painter.linear(c[it]) } }
    private val haloLinear = Painter.rgb(glowRgb).let { c -> FloatArray(3) { Painter.linear(Painter.mix(c[it], 1f, 0.22f)) } }
    private val state = LifeWorldFx()
    private val fxRoot = Entity().apply { setName("LifeFxRoot") }.also { group.rootEntity.addChild(it) }

    // 1. GLOW: warm bright-face shell on swellRoot + 2 tight soft halos hugging subject/windows (never colouring sky).
    private var glowEnt: Entity? = null
    private var glowMat: UnlitMaterial? = null
    private var glowTris = 0
    private val glowHalos = ArrayList<Entity>(2)
    private var glowHaloMat: UnlitMaterial? = null
    private var glowCenter = Vector3(0f, 0.9f, 0f)
    private var glowRadius = 0.8f

    // 2. PETALS: short fluttering blossom burst reusing FoliageBuilder.petal (capped at 2 bursts per world).
    private val petals = ArrayList<Entity>(PETAL_COUNT)
    private var petalMat: UnlitMaterial? = null
    private var petalTris = 0

    // 3. MIST: 5 wide, soft, slow ink-wash mist puffs using existing mistTex.
    private val mistPuffs = ArrayList<Entity>(MIST_COUNT)
    private var mistMat: UnlitMaterial? = null

    // 4. SPARKS: 16 warm vermilion/gold ink flecks drifting upward like painted embers.
    private val sparks = ArrayList<Entity>(SPARK_COUNT)
    private var sparkMat: UnlitMaterial? = null

    // 5. BUBBLES: 12 pale painted pearl beads rising gently in a loose spiral (land AND sea).
    private val bubbles = ArrayList<Entity>(BUBBLE_COUNT)
    private var bubbleMat: UnlitMaterial? = null

    // 6. INK_RIPPLE: 2 concentric brush-stroked ink rings flat on the ground.
    private val inkRings = ArrayList<Entity>(2)
    private var inkRingMat: UnlitMaterial? = null

    // 7. WATER_RING: 3 thin concentric brush rings flat on the pond surface, like painted lake ripples.
    private val waterRings = ArrayList<Entity>(WATER_RING_COUNT)
    private val waterRingMats = ArrayList<UnlitMaterial>(WATER_RING_COUNT)

    private var quadTris = 0
    private var ringTris = 0
    private var speckTris = 0
    private var bubbleTris = 0

    fun enqueue(queue: ArrayDeque<UploadTask>, sculptureBatches: List<PreparedBatchModels>) {
        // Never select glow triangles from a SKIN batch (whose vertex colors are white Pigment.Light) or from a
        // dynamically skinned mesh (which would leave a frozen static shell torn away from waving limbs/tentacles, IW-81).
        val staticColored = sculptureBatches.firstOrNull {
            !it.isDynamic && !it.batch.transparent && it.batch.texture != PaintTexture.SKIN && it.batch.texture != PaintTexture.SOLID
        }
        val glowSel = staticColored?.let {
            LifeWorldFx.selectGlowTriangles(it.batch.positions, it.batch.colors, it.batch.indices, inflate = 0.022f)
        }
        if (glowSel != null && glowSel.matchedBrightFaces) {
            glowCenter = Vector3(glowSel.centerX, glowSel.centerY, glowSel.centerZ)
            glowRadius = glowSel.radius
        } else {
            val anyBody = sculptureBatches.firstOrNull { it.batch.texture != PaintTexture.SOLID } ?: sculptureBatches.firstOrNull()
            val pos = anyBody?.batch?.positions
            if (pos != null && pos.size >= 3) {
                var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
                var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
                for (i in pos.indices step 3) {
                    val x = pos[i]; val y = pos[i + 1]; val z = pos[i + 2]
                    if (x < minX) minX = x; if (x > maxX) maxX = x
                    if (y < minY) minY = y; if (y > maxY) maxY = y
                    if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
                }
                glowCenter = Vector3((minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f)
                val dx = (maxX - minX) * 0.5f; val dy = (maxY - minY) * 0.5f; val dz = (maxZ - minZ) * 0.5f
                glowRadius = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz).coerceIn(0.45f, 3.0f)
            } else {
                glowRadius = subjectRadius.coerceIn(0.6f, 3.0f)
            }
        }

        queue += UploadTask("fx_glow") {
            val mat = makeFxMat(null, null, depthWrite = false).also { glowMat = it }
            if (glowSel != null && glowSel.indices.isNotEmpty()) {
                val mesh = uploadSimpleMesh(glowSel.positions, glowSel.normals, glowSel.indices, glowLinear, 0.75f, "inkweaver_fx_glow")
                glowTris = glowSel.indices.size / 3
                glowEnt = addModel("FxGlowOverlay", mesh, mat, EnvironmentOrder.LIGHT_SHAFTS - 4, parent = swellRoot)
            }
            val mistTex = environment.resolveTexture(PaintTexture.MIST, false, null)
            val haloMat = makeFxMat(mistTex, environment.resolveSampler(PaintTexture.MIST), depthWrite = false).also { glowHaloMat = it }
            val quadMesh = uploadSoftQuad(haloLinear, 0.85f, "inkweaver_fx_halo")
            quadTris = 2
            repeat(2) { i ->
                glowHalos += addModel("FxGlowHalo_$i", quadMesh, haloMat, EnvironmentOrder.LIGHT_SHAFTS - 3, parent = swellRoot)
            }
        }

        queue += UploadTask("fx_petals") {
            val white = Painter.rgb(0xffffff)
            val petalBatch = FoliageBuilder.make(1) { petal(0f, 0f, 0f, 0f, 0.095f, 0.028f, white, white) }
                .batch(Painter(palette), haze = 0f, toned = false)
            petalTris = petalBatch.indices.size / 3
            val pMat = makeFxMat(null, null, depthWrite = false).also { petalMat = it }
            val paleMesh = uploadTintedCopy(petalBatch, PETAL_PALE_LINEAR, 0.95f, "inkweaver_fx_petal_pale")
            val pinkMesh = uploadTintedCopy(petalBatch, PETAL_PINK_LINEAR, 0.95f, "inkweaver_fx_petal_pink")
            val deepMesh = uploadTintedCopy(petalBatch, PETAL_DEEP_LINEAR, 0.95f, "inkweaver_fx_petal_deep")
            repeat(PETAL_COUNT) { i ->
                val m = when (i % 3) { 0 -> paleMesh; 1 -> pinkMesh; else -> deepMesh }
                petals += addModel("FxPetal_$i", m, pMat, EnvironmentOrder.LIGHT_SHAFTS - 1, parent = fxRoot)
            }
        }

        queue += UploadTask("fx_mist_sparks_bubbles") {
            val mistTex = environment.resolveTexture(PaintTexture.MIST, false, null)
            val mMat = makeFxMat(mistTex, environment.resolveSampler(PaintTexture.MIST), depthWrite = false).also { mistMat = it }
            val mistQuad = uploadSoftQuad(MIST_LINEAR, 0.96f, "inkweaver_fx_mist")
            repeat(MIST_COUNT) { i ->
                mistPuffs += addModel("FxMist_$i", mistQuad, mMat, EnvironmentOrder.LIGHT_SHAFTS - 2, parent = fxRoot)
            }

            val sMat = makeFxMat(null, null, depthWrite = false).also { sparkMat = it }
            val sBuf = MeshBuffer().apply { color(0xFFFFFF); ball(0f, 0f, 0f, 0.044f, 0.064f, 0.044f, 4, 6) }.build(dropDegenerate = true)!!
            val sMesh = uploadSimpleMesh(sBuf.positions, sBuf.normals, sBuf.indices, SPARK_LINEAR, 0.98f, "inkweaver_fx_spark")
            speckTris = sBuf.indices.size / 3
            repeat(SPARK_COUNT) { i ->
                sparks += addModel("FxSpark_$i", sMesh, sMat, EnvironmentOrder.LIGHT_SHAFTS - 1, parent = fxRoot)
            }

            val bMat = makeFxMat(null, null, depthWrite = false).also { bubbleMat = it }
            val bBuf = MeshBuffer().apply { color(0xFFFFFF); ball(0f, 0f, 0f, 0.072f, 0.068f, 0.072f, 6, 9) }.build(dropDegenerate = true)!!
            val bMesh = uploadSimpleMesh(bBuf.positions, bBuf.normals, bBuf.indices, BUBBLE_LINEAR, 0.72f, "inkweaver_fx_bubble")
            bubbleTris = bBuf.indices.size / 3
            repeat(BUBBLE_COUNT) { i ->
                bubbles += addModel("FxBubble_$i", bMesh, bMat, EnvironmentOrder.LIGHT_SHAFTS - 1, parent = fxRoot)
            }
        }

        queue += UploadTask("fx_rings") {
            val irMat = makeFxMat(null, null, depthWrite = false).also { inkRingMat = it }
            val irMesh = uploadBrushRing(INK_RING_LINEAR, innerR = 0.74f, outerR = 1.0f, wobble = 0.055f, name = "inkweaver_fx_inkring")
            val wrMesh = uploadBrushRing(WATER_RING_LINEAR, innerR = 0.84f, outerR = 1.0f, wobble = 0.032f, name = "inkweaver_fx_waterring")
            ringTris = RING_SEGMENTS * 2
            repeat(INK_RING_COUNT) { i ->
                inkRings += addModel("FxInkRing_$i", irMesh, irMat, EnvironmentOrder.LIGHT_SHAFTS - 5, parent = fxRoot)
            }
            repeat(WATER_RING_COUNT) { i ->
                val wrMat = makeFxMat(null, null, depthWrite = false).also { waterRingMats += it }
                waterRings += addModel("FxWaterRing_$i", wrMesh, wrMat, EnvironmentOrder.WORLD + 1, parent = fxRoot)
            }
        }
    }

    /** Triggers [action] at subject position ([x], [y], [z]). Returns true if started. */
    fun trigger(action: LifeAction, x: Float, y: Float, z: Float, nowSec: Float): Boolean =
        state.trigger(action, x, y, z, subjectRadius, nowSec)

    /** Starts [action] at one place of size [radius]. Past the petal cap, petals become sparks so the answer stays. */
    fun triggerAt(action: LifeAction, x: Float, y: Float, z: Float, radius: Float, nowSec: Float, falls: Boolean = false): Boolean =
        state.trigger(action, x, y, z, radius, nowSec, local = true, falls = falls) ||
            (action == LifeAction.PETALS && state.trigger(LifeAction.SPARKS, x, y - 0.5f, z, radius, nowSec, local = true))

    /** [person] is the person's head and [being] the subject's x, z and reach, both in the world's own metres. */
    fun animate(nowSec: Float, person: FloatArray? = null, being: () -> FloatArray? = { null }) {
        if (!state.anyActive()) return
        state.advance(nowSec)

        // 1. GLOW: subject-hued luminous shell (static bright faces) + tight soft halo (never peach-washing translucent bodies, IW-81).
        val glow = state.activeOf(LifeAction.GLOW)
        if (glow != null) {
            val s = glow.strength
            setEntVisible(glowEnt, s > 0.01f)
            glowMat?.setOpacity(s * if (translucent) 0.34f else 0.56f)
            glowHaloMat?.setOpacity(s * if (translucent) 0.38f else 0.42f)
            val pulse = 1f + 0.14f * sin(glow.progress * PI.toFloat())
            glowHalos.forEachIndexed { idx, ent ->
                setEntVisible(ent, s > 0.01f)
                val sc = glowRadius * (if (idx == 0) 0.90f else 1.32f) * pulse
                val zOff = if (idx == 0) 0.25f else -0.15f
                PaintedBatchRenderer.setTransform(
                    ent,
                    pos = Vector3(glowCenter.x, glowCenter.y, glowCenter.z + zOff),
                    eulerDeg = EulerAngles(0f, (idx - 0.5f) * 10f, idx * 14f),
                    scale = Vector3(sc, sc * 0.82f, 1f),
                )
            }
        } else {
            setEntVisible(glowEnt, false)
            glowMat?.setOpacity(0f)
            glowHaloMat?.setOpacity(0f)
            glowHalos.forEach { setEntVisible(it, false) }
        }

        // 2. PETALS: blossom burst scaled in count, petal size, and spread by creature radius (capped at 2 bursts).
        val pet = state.activeOf(LifeAction.PETALS)
        if (pet != null) {
            val p = pet.progress
            val sizeK = pet.radius.coerceIn(0.6f, 2.8f)
            val activePetals = (20 + (sizeK * 14f).toInt()).coerceIn(16, PETAL_COUNT)
            petalMat?.setOpacity(pet.strength * 0.98f)
            petals.forEachIndexed { i, ent ->
                if (i >= activePetals || pet.strength <= 0.01f) { setEntVisible(ent, false); return@forEachIndexed }
                setEntVisible(ent, true)
                val ang = (i.toFloat() / activePetals) * 2f * PI.toFloat() + i * 0.37f
                val startDelay = (i % 6) * 0.04f
                val lp = ((p - startDelay) / (1f - startDelay)).coerceIn(0f, 1f)
                val spread = (0.35f + lp * (1.15f + (i % 4) * 0.24f)) * pet.radius
                val sway = sin(lp * PI.toFloat() * 3f + i * 1.1f) * 0.14f * sizeK
                val y = ((if (pet.local) pet.y else glowCenter.y) + pet.radius * 0.95f + (i % 4) * 0.22f * sizeK) - lp * (1.65f + (i % 3) * 0.26f) * sizeK.coerceAtLeast(0.9f)
                val sc = (0.72f + (i % 3) * 0.18f) * sizeK.coerceIn(0.75f, 1.35f) * (1f - 0.22f * lp)
                PaintedBatchRenderer.setTransform(
                    ent,
                    pos = Vector3(pet.x + cos(ang) * spread + sway, y.coerceAtLeast(0.10f), pet.z + sin(ang) * spread * 0.72f + 0.22f),
                    eulerDeg = EulerAngles(lp * 210f + i * 23f, lp * 150f + i * 37f, sin(lp * 9f + i) * 50f),
                    scale = Vector3(sc, sc, sc),
                )
            }
        } else {
            petalMat?.setOpacity(0f)
            petals.forEach { setEntVisible(it, false) }
        }

        // 3. MIST: soft cloud-wash bands across the ground, or a rising curling plume when emitted from a part (IW-133).
        val mist = state.activeOf(LifeAction.MIST)
        if (mist != null) {
            val plume = mist.local && !mist.falls
            mistMat?.setOpacity(mist.strength * if (plume) 0.68f else 0.44f)
            val body = being()
            val eyeX = person?.getOrNull(0) ?: ContractToWorldTransform.REFERENCE_EYE_WORLD.x
            val eyeZ = person?.getOrNull(2) ?: ContractToWorldTransform.REFERENCE_EYE_WORLD.z
            // No puff stands nearer to the person than the being: it goes back along the line of sight.
            fun place(ent: Entity, x: Float, y: Float, z: Float, sx: Float, sy: Float, yawDeg: Float, rollDeg: Float) {
                val back = body?.let { behindBeing(x, z, eyeX, eyeZ, it[0], it[1], it[2]) }
                val k = back?.get(0) ?: 1f
                PaintedBatchRenderer.setTransform(
                    ent,
                    pos = Vector3(eyeX + (x - eyeX) * k, y, eyeZ + (z - eyeZ) * k),
                    eulerDeg = EulerAngles(0f, back?.get(1) ?: yawDeg, rollDeg),
                    scale = Vector3(sx * k, sy * k, 1f),
                )
            }
            mistPuffs.forEachIndexed { i, ent ->
                setEntVisible(ent, mist.strength > 0.01f)
                if (plume) {
                    val delay = i * 0.08f
                    val lp = ((mist.progress - delay) / (1f - delay)).coerceIn(0f, 1f)
                    val sway = sin(lp * PI.toFloat() * 2f + i * 1.15f) * (0.07f + lp * 0.16f)
                    val rise = 0.12f + lp * (0.85f + i * 0.18f)
                    val sc = mist.radius.coerceIn(0.18f, 0.45f) * (1.45f + lp * 1.95f)
                    place(ent, mist.x + sway, mist.y + rise, mist.z + 0.12f + (i % 3 - 1) * 0.06f, sc, sc * 0.82f, (i - 2) * 5f, sin(lp * 3f + i) * 10f)
                } else {
                    val t = (i - (MIST_COUNT - 1) * 0.5f)
                    val spreadX = t * (0.65f + mist.progress * 0.35f) * mist.radius
                    val rise = if (mist.falls) 0.08f + mist.progress * 0.2f else 0.45f + mist.progress * 0.55f + (i % 2) * 0.22f
                    val sc = mist.radius * (3.6f + mist.progress * 1.35f + (i % 2) * 0.55f)
                    place(ent, mist.x + spreadX, mist.y + rise, mist.z + 0.35f + (i % 3 - 1) * 0.35f, sc, sc * 0.42f, t * 4f, 0f)
                }
            }
        } else {
            mistMat?.setOpacity(0f)
            mistPuffs.forEach { setEntVisible(it, false) }
        }

        // 4. SPARKS
        val spark = state.activeOf(LifeAction.SPARKS)
        if (spark != null) {
            sparkMat?.setOpacity(spark.strength * 0.98f)
            val p = spark.progress
            sparks.forEachIndexed { i, ent ->
                setEntVisible(ent, spark.strength > 0.01f)
                val ang = (i.toFloat() / SPARK_COUNT) * 2f * PI.toFloat() + i * 0.37f
                val radial = (0.32f + p * (1.15f + (i % 3) * 0.30f)) * spark.radius
                val y = spark.y + 0.65f + p * (1.55f + (i % 4) * 0.28f) - p * p * 0.45f
                val sc = (1.15f - 0.50f * p) * (0.9f + (i % 3) * 0.22f)
                PaintedBatchRenderer.setTransform(
                    ent,
                    pos = Vector3(spark.x + cos(ang) * radial, y, spark.z + sin(ang) * radial * 0.8f),
                    eulerDeg = EulerAngles(p * 95f, i * 33f, p * 50f),
                    scale = Vector3(sc, sc * 1.3f, sc),
                )
            }
        } else {
            sparkMat?.setOpacity(0f)
            sparks.forEach { setEntVisible(it, false) }
        }

        // 5. BUBBLES: translucent pearl beads rising around the sides and above the subject.
        val bub = state.activeOf(LifeAction.BUBBLES)
        if (bub != null) {
            bubbleMat?.setOpacity(bub.strength * 0.72f)
            val p = bub.progress
            bubbles.forEachIndexed { i, ent ->
                setEntVisible(ent, bub.strength > 0.01f)
                val ang = (i.toFloat() / BUBBLE_COUNT) * 2f * PI.toFloat() + p * 1.5f
                val r = (0.65f + (i % 3) * 0.22f + p * 0.28f) * bub.radius
                val delay = (i % 5) * 0.055f
                val localP = ((p - delay) / (1f - delay)).coerceIn(0f, 1f)
                val y = if (bub.falls) maxOf(0.05f, bub.y - localP * localP * (bub.y + 0.2f))
                    else bub.y + 0.35f + localP * (2.25f + (i % 3) * 0.32f)
                val sc = (0.72f + (i % 4) * 0.24f) * (0.75f + 0.38f * sin(localP * PI.toFloat()))
                PaintedBatchRenderer.setTransform(
                    ent,
                    pos = Vector3(bub.x + cos(ang) * r, y, bub.z + sin(ang) * r * 0.75f),
                    scale = Vector3(sc, sc * 0.96f, sc),
                )
            }
        } else {
            bubbleMat?.setOpacity(0f)
            bubbles.forEach { setEntVisible(it, false) }
        }

        // 6. INK_RIPPLE: sumi-e ink rings scaled in count and reach from creature radius, clearly above grass/shadow.
        val irFx = state.activeOf(LifeAction.INK_RIPPLE)
        val irActive = if (irFx != null) (2 + (irFx.radius * 0.8f).toInt()).coerceIn(2, INK_RING_COUNT) else 0
        animateRings(irFx, inkRings, inkRingMat, y = 0.085f, baseAlpha = 0.96f, maxMul = 3.0f, baseMul = 0.85f, activeCount = irActive)

        // 7. WATER_RING: concentric painted lake ripples scaled in count and reach from creature radius.
        val wr = state.activeOf(LifeAction.WATER_RING)
        if (wr == null) {
            waterRingMats.forEach { it.setOpacity(0f) }
            waterRings.forEach { setEntVisible(it, false) }
        } else {
            val wrActive = (2 + (wr.radius * 0.85f).toInt()).coerceIn(2, WATER_RING_COUNT)
            waterRings.forEachIndexed { i, ent ->
                if (i >= wrActive) {
                    waterRingMats.getOrNull(i)?.setOpacity(0f)
                    setEntVisible(ent, false)
                    return@forEachIndexed
                }
                val delay = i * 0.18f
                val p = ((wr.progress - delay) / (1f - delay)).coerceIn(0f, 1f)
                val vis = p > 0.005f && p < 0.995f
                setEntVisible(ent, vis)
                val fade = (1f - p) * (1f - p * 0.25f) * kotlin.math.min(1f, p * 6f)
                waterRingMats.getOrNull(i)?.setOpacity(fade * 0.86f)
                val scale = wr.radius * (0.85f + p * 3.15f)
                PaintedBatchRenderer.setTransform(
                    ent,
                    pos = Vector3(wr.x, 0.075f, wr.z),
                    eulerDeg = EulerAngles(0f, i * 53f, 0f),
                    scale = Vector3(scale, 1f, scale),
                )
            }
        }
    }

    private fun animateRings(
        fx: LifeWorldFx.ActiveFx?,
        rings: List<Entity>,
        mat: UnlitMaterial?,
        y: Float,
        baseAlpha: Float,
        maxMul: Float,
        baseMul: Float = 0.60f,
        activeCount: Int = rings.size,
    ) {
        if (fx == null) {
            mat?.setOpacity(0f)
            rings.forEach { setEntVisible(it, false) }
            return
        }
        mat?.setOpacity(fx.strength * baseAlpha)
        rings.forEachIndexed { i, ent ->
            if (i >= activeCount) { setEntVisible(ent, false); return@forEachIndexed }
            val p = ((fx.progress - i * 0.18f) / (1f - i * 0.18f)).coerceIn(0f, 1f)
            val vis = fx.strength > 0.01f && p > 0.005f
            setEntVisible(ent, vis)
            val scale = fx.radius * (baseMul + p * maxMul)
            PaintedBatchRenderer.setTransform(
                ent,
                pos = Vector3(fx.x, y, fx.z),
                eulerDeg = EulerAngles(0f, i * 47f, 0f),
                scale = Vector3(scale, 1f, scale),
            )
        }
    }

    /** Hides everything immediately on Return, Reset, or handover (leaves burst counter intact while world stays). */
    fun clear() {
        state.reset()
        setEntVisible(glowEnt, false); glowMat?.setOpacity(0f)
        glowHaloMat?.setOpacity(0f); glowHalos.forEach { setEntVisible(it, false) }
        petalMat?.setOpacity(0f); petals.forEach { setEntVisible(it, false) }
        mistMat?.setOpacity(0f); mistPuffs.forEach { setEntVisible(it, false) }
        sparkMat?.setOpacity(0f); sparks.forEach { setEntVisible(it, false) }
        bubbleMat?.setOpacity(0f); bubbles.forEach { setEntVisible(it, false) }
        inkRingMat?.setOpacity(0f); inkRings.forEach { setEntVisible(it, false) }
        waterRingMats.forEach { it.setOpacity(0f) }; waterRings.forEach { setEntVisible(it, false) }
    }

    fun release() {
        clear()
        state.resetAll()
        glowEnt = null; glowMat = null; glowHaloMat = null; glowHalos.clear()
        petalMat = null; petals.clear()
        mistMat = null; mistPuffs.clear()
        sparkMat = null; sparks.clear()
        bubbleMat = null; bubbles.clear()
        inkRingMat = null; inkRings.clear()
        waterRingMats.clear(); waterRings.clear()
    }

    fun accumulateDrawn(addIfVisible: (Entity?, Int) -> Unit) {
        addIfVisible(glowEnt, glowTris)
        glowHalos.forEach { addIfVisible(it, quadTris) }
        petals.forEach { addIfVisible(it, petalTris) }
        mistPuffs.forEach { addIfVisible(it, quadTris) }
        sparks.forEach { addIfVisible(it, speckTris) }
        bubbles.forEach { addIfVisible(it, bubbleTris) }
        inkRings.forEach { addIfVisible(it, ringTris) }
        waterRings.forEach { addIfVisible(it, ringTris) }
    }

    private fun makeFxMat(
        tex: com.pico.spatial.core.ecs.resource.TextureResource?,
        sampler: com.pico.spatial.core.ecs.resource.MaterialTextureSampler?,
        depthWrite: Boolean,
    ): UnlitMaterial = PaintedBatchRenderer.makeMaterial(
        tex, sampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = depthWrite, opacity = 0f,
    ).also { group.materials += it }

    private fun addModel(name: String, mesh: MeshResource, mat: UnlitMaterial, order: Int, parent: Entity): Entity =
        ModelEntity(mesh, mat).apply {
            setName(name)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, order)
            components[ModelComponent::class.java]?.isVisible = false
            parent.addChild(this)
            group.entities += this
        }

    private fun setEntVisible(ent: Entity?, visible: Boolean) {
        ent?.components?.get(ModelComponent::class.java)?.isVisible = visible
    }

    private fun uploadTintedCopy(source: PaintedBatch, linearRgb: FloatArray, alpha: Float, name: String): MeshResource {
        val vc = source.positions.size / 3
        val rgba = FloatArray(vc * 4) { k -> when (k % 4) { 0 -> linearRgb[0]; 1 -> linearRgb[1]; 2 -> linearRgb[2]; else -> alpha } }
        val batch = PaintedBatch(PaintTexture.SOLID, PaintLayer.SCULPTURE, source.positions, source.uvs, rgba, rgba, source.indices, transparent = true)
        val prep = PaintedBatchRenderer.prepareModels(batch, EnvironmentOrder.LIGHT_SHAFTS - 1)
        return PaintedBatchRenderer.uploadBatchRawMesh(prep, isInk = false, name = name).also { group.meshes += it }
    }

    private fun uploadSimpleMesh(
        positions: FloatArray,
        normals: FloatArray,
        indices: IntArray,
        linearRgb: FloatArray,
        alpha: Float,
        name: String,
    ): MeshResource {
        val vc = positions.size / 3
        val rgba = FloatArray(vc * 4)
        for (i in 0 until vc) {
            rgba[i * 4] = linearRgb[0]
            rgba[i * 4 + 1] = linearRgb[1]
            rgba[i * 4 + 2] = linearRgb[2]
            rgba[i * 4 + 3] = alpha
        }
        val buf = BatchBuffer(PaintTexture.SOLID, PaintLayer.SCULPTURE, transparent = true)
        buf.addMetric(positions, normals, indices, Paint(rgba, rgba))
        val prep = PaintedBatchRenderer.prepareModels(buf.build()!!, EnvironmentOrder.LIGHT_SHAFTS - 2)
        return PaintedBatchRenderer.uploadBatchRawMesh(prep, isInk = false, name = name).also { group.meshes += it }
    }

    private fun uploadSoftQuad(linearRgb: FloatArray, alpha: Float, name: String): MeshResource {
        val pos = floatArrayOf(-0.5f, -0.5f, 0f, 0.5f, -0.5f, 0f, 0.5f, 0.5f, 0f, -0.5f, 0.5f, 0f)
        val uvs = floatArrayOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f)
        val idx = intArrayOf(0, 1, 2, 0, 2, 3)
        val rgba = FloatArray(16) { k -> when (k % 4) { 0 -> linearRgb[0]; 1 -> linearRgb[1]; 2 -> linearRgb[2]; else -> alpha } }
        val batch = PaintedBatch(PaintTexture.MIST, PaintLayer.SCULPTURE, pos, uvs, rgba, rgba, idx, transparent = true)
        val prep = PaintedBatchRenderer.prepareModels(batch, EnvironmentOrder.LIGHT_SHAFTS - 2)
        return PaintedBatchRenderer.uploadBatchRawMesh(prep, isInk = false, name = name).also { group.meshes += it }
    }

    private fun uploadBrushRing(linearRgb: FloatArray, innerR: Float, outerR: Float, wobble: Float, name: String): MeshResource {
        val n = RING_SEGMENTS
        val pos = FloatArray(n * 2 * 3)
        val uvs = FloatArray(n * 2 * 2)
        val col = FloatArray(n * 2 * 4)
        val idx = IntArray(n * 6)
        for (i in 0 until n) {
            val a = (i.toFloat() / n) * 2f * PI.toFloat()
            val c = cos(a); val s = sin(a)
            val w = 1f + wobble * sin(a * 5f + 0.6f) + wobble * 0.5f * cos(a * 9f)
            val inkFade = 0.72f + 0.28f * sin(a * 3f + 1.1f)
            val vi = i * 2
            pos[vi * 3] = c * innerR * w; pos[vi * 3 + 1] = 0f; pos[vi * 3 + 2] = s * innerR * w
            pos[(vi + 1) * 3] = c * outerR * w; pos[(vi + 1) * 3 + 1] = 0f; pos[(vi + 1) * 3 + 2] = s * outerR * w
            uvs[vi * 2] = i.toFloat() / n; uvs[vi * 2 + 1] = 0f
            uvs[(vi + 1) * 2] = i.toFloat() / n; uvs[(vi + 1) * 2 + 1] = 1f
            for (k in 0..1) {
                val base = (vi + k) * 4
                col[base] = linearRgb[0]; col[base + 1] = linearRgb[1]; col[base + 2] = linearRgb[2]
                col[base + 3] = if (k == 0) 0.30f * inkFade else 0.96f * inkFade
            }
            val next = ((i + 1) % n) * 2
            val bi = i * 6
            idx[bi] = vi; idx[bi + 1] = vi + 1; idx[bi + 2] = next + 1
            idx[bi + 3] = vi; idx[bi + 4] = next + 1; idx[bi + 5] = next
        }
        val batch = PaintedBatch(PaintTexture.SOLID, PaintLayer.SCULPTURE, pos, uvs, col, col, idx, transparent = true)
        val prep = PaintedBatchRenderer.prepareModels(batch, EnvironmentOrder.WORLD + 1)
        return PaintedBatchRenderer.uploadBatchRawMesh(prep, isInk = false, name = name).also { group.meshes += it }
    }

    companion object {
        const val PETAL_COUNT = 48
        const val MIST_COUNT = 5

        /**
         * For a puff at [x], [z]: how much farther from the eye it has to stand to lie behind the whole of the being at
         * [bx], [bz] with reach [reach] (1 where it already does), and the yaw in degrees that lays it across that view.
         */
        fun behindBeing(x: Float, z: Float, eyeX: Float, eyeZ: Float, bx: Float, bz: Float, reach: Float): FloatArray {
            val far = kotlin.math.hypot(bx - eyeX, bz - eyeZ).coerceAtLeast(0.05f)
            val ux = (bx - eyeX) / far; val uz = (bz - eyeZ) / far
            val along = ((x - eyeX) * ux + (z - eyeZ) * uz).coerceAtLeast(0.3f)
            return floatArrayOf(maxOf(1f, (far + reach) / along), kotlin.math.atan2(-ux, -uz) * 180f / PI.toFloat())
        }
        const val INK_RING_COUNT = 4
        const val WATER_RING_COUNT = 4
        const val SPARK_COUNT = 16
        const val BUBBLE_COUNT = 12
        const val RING_SEGMENTS = 64

        // Linear-space Chinese painted pigments.
        val PETAL_PALE_LINEAR = floatArrayOf(0.95f, 0.78f, 0.82f)
        val PETAL_PINK_LINEAR = floatArrayOf(0.90f, 0.48f, 0.60f)
        val PETAL_DEEP_LINEAR = floatArrayOf(0.76f, 0.28f, 0.42f)
        val MIST_LINEAR = floatArrayOf(0.90f, 0.94f, 0.93f)
        val SPARK_LINEAR = floatArrayOf(1.00f, 0.68f, 0.16f)
        val BUBBLE_LINEAR = floatArrayOf(0.78f, 0.92f, 0.90f)
        val INK_RING_LINEAR = floatArrayOf(0.03f, 0.05f, 0.04f)
        val WATER_RING_LINEAR = floatArrayOf(0.86f, 0.95f, 0.93f)
    }
}
