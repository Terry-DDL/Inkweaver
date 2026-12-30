package dev.inkweaver.app.paint

import dev.inkweaver.app.content.ContractToWorldTransform
import dev.inkweaver.app.content.smoothstep
import com.pico.spatial.core.ecs.BoundingBox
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
import dev.inkweaver.app.touch.GustShreds
import dev.inkweaver.app.touch.LifeWorldFx
import dev.inkweaver.app.touch.Litter
import dev.inkweaver.app.touch.PetalShape
import dev.inkweaver.app.touch.PetalShower
import dev.inkweaver.app.touch.SettledPetals
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Renders the seven painted `LifePlayer.worldFx` cues and the throw of a roar using only existing textures, meshes, and `UnlitMaterial`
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
    private val litter: Litter = Litter.MEADOW,
    /** Clouds, snow, night or water behind the being, where a pale card turns into a wall. */
    private val hardAir: Boolean = false,
) {
    private val glowLinear = Painter.rgb(glowRgb).let { c -> FloatArray(3) { Painter.linear(c[it]) } }
    /** The colour of the light that SHINE throws; the world's own materials take it too ([MountedWorld]). */
    val lightColour = LifeWorldFx.shineColour(glowLinear)
    /** The same light seen in the air, paler than what it falls on. */
    private val bloomColour = floatArrayOf(1f, 0.93f, 0.62f).let { warm -> FloatArray(3) { 0.3f * lightColour[it] + 0.7f * warm[it] } }
    private val state = LifeWorldFx()
    private val fxRoot = Entity().apply { setName("LifeFxRoot") }.also { group.rootEntity.addChild(it) }

    // 1. SHINE: a warm bright-face shell, a broad bloom behind the being, light on the ground and mist that lights up.
    private var glowEnt: Entity? = null
    private var glowMat: UnlitMaterial? = null
    private var glowTris = 0
    private val blooms = ArrayList<Entity>(BLOOM_COUNT)
    private val bloomMats = ArrayList<UnlitMaterial>(BLOOM_COUNT)
    private var glowCenter = Vector3(0f, 0.9f, 0f)
    private var glowRadius = 0.8f
    private var bloomTris = 0

    /** How strongly the being shines now, 0 to 1, and where it stands. */
    var light = 0f
        private set
    var lightX = 0f
        private set
    var lightZ = 0f
        private set
    val lightReach: Float get() = LifeWorldFx.shineReach(glowRadius)

    // 2. PETALS: a shower through the whole world, and those that stay lying. The same petals fly up before a roar.
    private val shower = PetalShower(SHOWER_COUNT, FALL_SEED, litter)
    private var falling: Entity? = null
    private var fallingMat: UnlitMaterial? = null
    private var fallingMesh: MeshResource? = null
    /** The light shower has a mesh of its own, no larger than what it shows. */
    private var drizzle: Entity? = null
    private var drizzleMesh: MeshResource? = null
    /** Those whose chosen showers are great ones. */
    private val heard = LinkedHashSet<CreatureLife>()
    /** What falls and lies has the colours of the ground; on a meadow the blossom's own pinks. */
    private val fallShades get() = if (litter == Litter.MEADOW) PETAL_SHADES else litter.pieces
    private val petals = ArrayList<Entity>(TOSS_COUNT)
    private var petalMat: UnlitMaterial? = null
    private val fallen = ArrayList<Entity>(LYING_PARTS)
    private var fallenMat: UnlitMaterial? = null
    private val settled = SettledPetals()
    private var petalsSince = Float.NaN
    private var petalX = 0f
    private var petalZ = 0f
    /** The dust and the torn grass of a roar, each one mesh that is moved. */
    private val dustShreds = GustShreds(DUST_COUNT, 3, blade = false)
    private val grassShreds = GustShreds(BLADE_COUNT, 4, blade = true)
    private var dust: Entity? = null
    private var dustMesh: MeshResource? = null
    private var dustMat: UnlitMaterial? = null
    private var blades: Entity? = null
    private var bladeMesh: MeshResource? = null
    private var bladeMat: UnlitMaterial? = null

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

    /** Every material of the effects themselves, so that the shine does not light its own light. */
    val fxMats = HashSet<UnlitMaterial>()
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
        val bounds = ActBox.around(sculptureBatches.mapNotNull { ActBox.of(it.batch.positions) })
        if (glowSel != null && glowSel.matchedBrightFaces) {
            glowCenter = Vector3(glowSel.centerX, glowSel.centerY, glowSel.centerZ)
            glowRadius = glowSel.radius
        } else if (bounds != null) {
            glowCenter = Vector3(bounds.cx, bounds.cy, bounds.cz)
            val dx = bounds.size(0); val dy = bounds.size(1); val dz = bounds.size(2)
            glowRadius = (0.5f * kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)).coerceIn(0.45f, 3f)
        } else {
            glowRadius = subjectRadius.coerceIn(0.6f, 3f)
        }

        queue += UploadTask("fx_glow") {
            val mat = makeFxMat(null, null, depthWrite = false).also { glowMat = it }
            if (glowSel != null && glowSel.indices.isNotEmpty()) {
                val mesh = uploadSimpleMesh(glowSel.positions, glowSel.normals, glowSel.indices, glowLinear, 0.75f, "inkweaver_fx_glow")
                glowTris = glowSel.indices.size / 3
                glowEnt = addModel("FxGlowOverlay", mesh, mat, EnvironmentOrder.LIGHT_SHAFTS - 4, parent = swellRoot)
            }
            val disc = uploadBloom("inkweaver_fx_bloom")
            val mistTex = environment.resolveTexture(PaintTexture.MIST, false, null)
            val mistSampler = environment.resolveSampler(PaintTexture.MIST)
            val wisp = uploadSoftQuad(bloomColour, 0.95f, "inkweaver_fx_wisp")
            repeat(BLOOM_COUNT) { i ->
                val wispy = i >= FIRST_WISP
                val veil = makeFxMat(if (wispy) mistTex else null, if (wispy) mistSampler else null, depthWrite = false).also { bloomMats += it }
                blooms += addModel("FxBloom_$i", if (wispy) wisp else disc, veil, EnvironmentOrder.LIGHT_SHAFTS - 3, parent = fxRoot)
            }
        }

        // In parts, each a short piece of work, so that no frame at the way in is held up.
        val handfuls = arrayOfNulls<MeshResource>(3)
        repeat(3) { n ->
            queue += UploadTask("fx_handful") {
                // Each thing a roar throws up is a handful, so that several hundred fly.
                handfuls[n] = uploadPetals("inkweaver_fx_petal_handful_$n", 100 + n, HANDFUL, 0f, 0.55f, 0f, 0.4f, tilted = true, litter.pieces, litter.size, litter.shapes)
            }
        }
        repeat(TOSS_PARTS) { part ->
            queue += UploadTask("fx_toss") {
                val pMat = petalMat ?: makeFxMat(null, null, depthWrite = false).also { petalMat = it }
                for (i in part * TOSS_COUNT / TOSS_PARTS until (part + 1) * TOSS_COUNT / TOSS_PARTS) {
                    // A handful that could not be made is left out.
                    val handful = handfuls[i % 3] ?: continue
                    petals += addModel("FxPetal_$i", handful, pMat, EnvironmentOrder.LIGHT_SHAFTS - 1, parent = fxRoot)
                }
            }
        }
        // Nothing lies on the sea floor that was never there.
        if (litter != Litter.SEA) repeat(LYING_PARTS) { n ->
            queue += UploadTask("fx_lying") {
                val fMat = fallenMat ?: makeFxMat(null, null, depthWrite = false).also { fallenMat = it }
                val mesh = uploadPetals("inkweaver_fx_petals_lying_$n", n, LYING_COUNT / LYING_PARTS, 0.8f, 11f, 0.035f, 0f,
                    tilted = false, fallShades, litter.size, litter.shapes)
                fallen += addModel("FxPetalsLying_$n", mesh, fMat, EnvironmentOrder.LIGHT_SHAFTS - 5, parent = fxRoot)
            }
        }
        queue += UploadTask("fx_dust") {
            val dMat = makeFxMat(null, null, depthWrite = false).also { dustMat = it }
            val dMesh = uploadShreds("inkweaver_fx_dust", dustShreds, litter.dust, 0.95f, 0f).also { dustMesh = it }
            dust = addModel("FxDust", dMesh, dMat, EnvironmentOrder.LIGHT_SHAFTS - 2, parent = fxRoot)
        }
        litter.blades?.let { colour ->
            queue += UploadTask("fx_blades") {
                val gMat = makeFxMat(null, null, depthWrite = false).also { bladeMat = it }
                val gMesh = uploadShreds("inkweaver_fx_blades", grassShreds, colour, 1f, 0.7f).also { bladeMesh = it }
                blades = addModel("FxBlades", gMesh, gMat, EnvironmentOrder.LIGHT_SHAFTS - 1, parent = fxRoot)
            }
        }
        queue += UploadTask("fx_petal_fall") {
            val mat = makeFxMat(null, null, depthWrite = false).also { fallingMat = it }
            shower.at(0f, 0f, 0f)
            val mesh = uploadPetalMesh("inkweaver_fx_petals_falling", shower.positions.copyOf(), FALL_SEED, dynamic = true, fallShades)
            fallingMesh = mesh
            falling = addModel("FxPetalFall", mesh, mat, EnvironmentOrder.LIGHT_SHAFTS - 1, parent = fxRoot)
            val few = shower.positions.copyOf(LIGHT_SHOWER * PetalShape.VERTICES * 3)
            val small = uploadPetalMesh("inkweaver_fx_petals_drizzle", few, FALL_SEED, dynamic = true, fallShades)
            drizzleMesh = small
            drizzle = addModel("FxPetalDrizzle", small, mat, EnvironmentOrder.LIGHT_SHAFTS - 1, parent = fxRoot)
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
            val irMesh = uploadBrushRing(INK_RING_LINEAR, LifeWorldFx.INK_STROKE, wobble = 0.055f, name = "inkweaver_fx_inkring")
            val wrMesh = uploadBrushRing(WATER_RING_LINEAR, WATER_STROKE, wobble = 0.032f, name = "inkweaver_fx_waterring")
            ringTris = RING_SEGMENTS * 2 * (LifeWorldFx.INK_STROKE.size - 1)
            repeat(INK_RING_COUNT) { i ->
                inkRings += addModel("FxInkRing_$i", irMesh, irMat, EnvironmentOrder.LIGHT_SHAFTS - 5, parent = fxRoot)
            }
            repeat(WATER_RING_COUNT) { i ->
                val wrMat = makeFxMat(null, null, depthWrite = false).also { waterRingMats += it }
                waterRings += addModel("FxWaterRing_$i", wrMesh, wrMat, EnvironmentOrder.WORLD + 1, parent = fxRoot)
            }
        }
    }

    /** The person has chosen something of [life]; a shower that follows from that choice is a great one. */
    fun hear(life: CreatureLife) {
        heard += life
    }

    private fun chosenNow(action: LifeAction) = action == LifeAction.PETALS && heard.any { it.showerChosen }

    /** Triggers [action] at subject position ([x], [y], [z]). Returns true if started. */
    fun trigger(action: LifeAction, x: Float, y: Float, z: Float, nowSec: Float, asked: Boolean = false): Boolean =
        state.trigger(action, x, y, z, subjectRadius, nowSec, great = asked || chosenNow(action))

    /** Starts [action] at one place of size [radius]. */
    fun triggerAt(action: LifeAction, x: Float, y: Float, z: Float, radius: Float, nowSec: Float, falls: Boolean = false): Boolean =
        state.trigger(action, x, y, z, radius, nowSec, local = true, falls = falls, great = chosenNow(action))

    /** [person] is the person's head and [being] the subject's x, z and reach, both in the world's own metres. */
    fun animate(nowSec: Float, person: FloatArray? = null, being: () -> FloatArray? = { null }) {
        if (!state.anyActive()) return
        state.advance(nowSec)

        // 1. SHINE
        val glow = state.activeOf(LifeAction.GLOW)
        if (glow != null) animateShine(glow, person, being()) else darken()

        // 2. PETALS
        val pet = state.activeOf(LifeAction.PETALS)
        if (pet != null) animatePetals(pet, person) else stopFalling()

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

    private fun animatePetals(pet: LifeWorldFx.ActiveFx, person: FloatArray?) {
        val eyeX = person?.getOrNull(0) ?: ContractToWorldTransform.REFERENCE_EYE_WORLD.x
        val eyeZ = person?.getOrNull(2) ?: ContractToWorldTransform.REFERENCE_EYE_WORLD.z
        // Placed once for each choice: the petals belong to the world and do not follow the head.
        if (pet.startSec != petalsSince) {
            petalsSince = pet.startSec
            petalX = eyeX; petalZ = eyeZ
        }
        val seconds = pet.progress * pet.durationSec
        val left = 1f - smoothstep(0.85f, 1f, pet.progress)
        setEntVisible(falling, pet.great && left > 0.01f)
        setEntVisible(drizzle, !pet.great && left > 0.01f)
        fallingMat?.setOpacity(1f)
        val shown = if (pet.great) shower.count else LIGHT_SHOWER
        shower.at(seconds, petalX, petalZ, left, shown)
        (if (pet.great) fallingMesh else drizzleMesh)?.updateRawMeshVertexBuffer(0) { buf ->
            buf.asFloatBuffer().put(shower.positions, 0, shown * PetalShape.VERTICES * 3); true
        }
        if (pet.great && litter != Litter.SEA) settled.fall(petalX, petalZ, pet.progress)
        fallen.forEach {
            PaintedBatchRenderer.setTransform(it, pos = Vector3(settled.x, 0f, settled.z))
            setEntVisible(it, settled.share > 0.01f)
        }
        fallenMat?.setOpacity(settled.share)
    }

    /**
     * Petals, torn [grass] and shreds of dust leave the mouth with [wave] and fan out before it, seen from [person].
     */
    fun toss(wave: RoarWave, nowSec: Float, person: FloatArray? = null, grass: Boolean = true) {
        val on = wave.active(nowSec)
        val age = if (on) wave.front(nowSec) / RoarWave.SPEED else 0f
        val whole = if (on) 1f - smoothstep(RoarWave.SECONDS * 0.6f, RoarWave.SECONDS, age) else 0f
        petalMat?.setOpacity(0.95f * whole)
        petals.forEachIndexed { i, ent ->
            // The same scatter every time: the turn by the golden angle, the lag by the golden ratio.
            val u = ((i * 0.381966f) % 1f) * 2f - 1f
            val turn = u * kotlin.math.sqrt(kotlin.math.abs(u)) * GustShreds.HALF
            val distance = (wave.carried(nowSec) + wave.mouth * 0.3f) * wave.torn(turn) * (1f - 0.5f * ((i * 0.618034f) % 1f))
            val visible = on && whole > 0.01f && i < TOSS_COUNT * wave.thrown
            setEntVisible(ent, visible)
            if (visible) {
                val c = cos(turn); val s = sin(turn)
                val x = wave.x + (wave.dirX * c + wave.dirZ * s) * distance
                val z = wave.z + (wave.dirZ * c - wave.dirX * s) * distance
                val sink = smoothstep(0f, 1.5f + wave.mouth * 2.5f, distance)
                val y = wave.y + (0.2f + (i % 5) * 0.22f - wave.y) * sink
                // A handful leaves the mouth close together and comes apart on the way.
                val apart = (0.3f + distance * 0.22f).coerceAtMost(1.8f)
                PaintedBatchRenderer.setTransform(
                    ent, pos = Vector3(x, y, z), eulerDeg = EulerAngles(0f, i * 37f + distance * 40f, 0f),
                    scale = Vector3(apart, apart, apart),
                )
            }
        }
        val eyeX = person?.getOrNull(0) ?: ContractToWorldTransform.REFERENCE_EYE_WORLD.x
        val eyeY = person?.getOrNull(1) ?: ContractToWorldTransform.REFERENCE_EYE_WORLD.y
        val eyeZ = person?.getOrNull(2) ?: ContractToWorldTransform.REFERENCE_EYE_WORLD.z
        fun move(ent: Entity?, mesh: MeshResource?, mat: UnlitMaterial?, shreds: GustShreds, there: Boolean, opacity: Float) {
            mat?.setOpacity(opacity)
            setEntVisible(ent, there && opacity > 0.01f)
            if (!there || opacity <= 0.01f) return
            shreds.at(wave, nowSec, eyeX, eyeY, eyeZ)
            mesh?.updateRawMeshVertexBuffer(0) { buf -> buf.asFloatBuffer().put(shreds.positions); true }
        }
        move(dust, dustMesh, dustMat, dustShreds, on, whole * (0.6f + 0.35f * wave.strength))
        // Weed lies under water though no meadow grows there.
        move(blades, bladeMesh, bladeMat, grassShreds, on && (grass || litter == Litter.SEA), whole * if (wave.thrown < 1f || litter == Litter.SEA) 0.45f else 1f)
    }

    /** A mesh of [shreds], [alpha] in the middle of each and [rim] times that at its edge. */
    private fun uploadShreds(name: String, shreds: GustShreds, linear: FloatArray, alpha: Float, rim: Float): MeshResource {
        val vc = shreds.count * GustShreds.VERTICES
        val col = FloatArray(vc * 4)
        for (v in 0 until vc) {
            // Some shreds are paler than others.
            val shade = 0.85f + 0.3f * ((v / GustShreds.VERTICES * 0.618034f) % 1f)
            for (c in 0..2) col[v * 4 + c] = (linear[c] * shade).coerceAtMost(1f)
            col[v * 4 + 3] = if (v % GustShreds.VERTICES == 0) alpha else alpha * rim
        }
        return uploadMoving(name, shreds.positions.copyOf(), col, GustShreds.indices(shreds.count))
    }

    private fun stopFalling() {
        setEntVisible(falling, false)
        setEntVisible(drizzle, false)
    }

    /**
     * [count] petals in the three pinks, lying flat or [tilted], scattered from [near] to [far] metres round the middle
     * and from [low] to [low] + [deep] high.
     */
    private fun uploadPetals(name: String, seed: Int, count: Int, near: Float, far: Float, low: Float, deep: Float, tilted: Boolean,
        shades: Array<FloatArray>, size: Float, shapes: Array<FloatArray>,
    ): MeshResource {
        val random = kotlin.random.Random(seed)
        val pos = FloatArray(count * PetalShape.VERTICES * 3)
        for (n in 0 until count) {
            val distance = near + (far - near) * random.nextFloat()
            val round = random.nextFloat() * 2f * PI.toFloat()
            val turn = random.nextFloat() * 2f * PI.toFloat()
            val roll = if (tilted) (random.nextFloat() - 0.5f) * 2.4f else 0f
            val half = (0.032f + 0.016f * random.nextFloat()) * size
            PetalShape.put(pos, n, cos(round) * distance, low + deep * random.nextFloat(), sin(round) * distance, half, turn, roll, shapes[(n + seed) % 3])
        }
        return uploadPetalMesh(name, pos, seed, dynamic = false, shades)
    }

    /** One mesh of petals at [positions]; each has one of the three [colours], deeper at its heart. A [dynamic] one is moved. */
    private fun uploadPetalMesh(name: String, positions: FloatArray, seed: Int, dynamic: Boolean, colours: Array<FloatArray>): MeshResource {
        val count = positions.size / (PetalShape.VERTICES * 3)
        val col = FloatArray(count * PetalShape.VERTICES * 4)
        for (n in 0 until count) {
            val pink = (n + seed) % 3
            for (k in 0 until PetalShape.VERTICES) {
                val colour = colours[if (k == 0) (pink + 1).coerceAtMost(2) else pink]
                val at = (n * PetalShape.VERTICES + k) * 4
                for (c in 0..2) col[at + c] = colour[c]
                col[at + 3] = 0.96f
            }
        }
        if (dynamic) return uploadMoving(name, positions, col, PetalShape.indices(count))
        val batch = PaintedBatch(PaintTexture.SOLID, PaintLayer.SCULPTURE, positions, FloatArray(count * PetalShape.VERTICES * 2), col, col, PetalShape.indices(count), transparent = true)
        val prep = PaintedBatchRenderer.prepareModels(batch, EnvironmentOrder.LIGHT_SHAFTS - 5)
        return PaintedBatchRenderer.uploadBatchRawMesh(prep, isInk = false, name = name).also { group.meshes += it }
    }

    private fun uploadMoving(name: String, positions: FloatArray, col: FloatArray, indices: IntArray): MeshResource {
        val batch = PaintedBatch(PaintTexture.SOLID, PaintLayer.SCULPTURE, positions, FloatArray(positions.size / 3 * 2), col, col, indices, transparent = true)
        val order = PaintedBatchRenderer.prepareModels(batch, EnvironmentOrder.LIGHT_SHAFTS - 5).order
        // Its box holds the whole of it wherever it goes in the world.
        val room = BoundingBox(Vector3(-40f, -1f, -40f), Vector3(40f, 8f, 40f))
        val prep = PreparedBatchModels(batch, room, order, isDynamic = true)
        return PaintedBatchRenderer.uploadBatchRawMesh(prep, isInk = false, name = name).also { group.meshes += it }
    }

    private fun animateShine(glow: LifeWorldFx.ActiveFx, person: FloatArray?, body: FloatArray?) {
        val s = glow.strength
        light = s
        lightX = if (glow.local) glow.x else body?.get(0) ?: glow.x
        lightZ = if (glow.local) glow.z else body?.get(1) ?: glow.z
        val height = if (glow.local) glow.y else glow.y + glowCenter.y
        setEntVisible(glowEnt, s > 0.01f)
        glowMat?.setOpacity(s * if (translucent) 0.34f else 0.56f)

        val eyeX = person?.getOrNull(0) ?: ContractToWorldTransform.REFERENCE_EYE_WORLD.x
        val eyeZ = person?.getOrNull(2) ?: ContractToWorldTransform.REFERENCE_EYE_WORLD.z
        val far = kotlin.math.hypot(lightX - eyeX, lightZ - eyeZ).coerceAtLeast(0.5f)
        val ux = (lightX - eyeX) / far
        val uz = (lightZ - eyeZ) / far
        val yaw = kotlin.math.atan2(-ux, -uz) * 180f / PI.toFloat()
        val size = glowRadius.coerceIn(0.4f, 2.5f)
        // The light opens as it swells, so it is seen to come out of the being.
        val open = 0.45f + 0.55f * s
        fun show(i: Int, amount: Float, pos: Vector3, euler: EulerAngles, scale: Vector3) {
            val ent = blooms.getOrNull(i) ?: return
            setEntVisible(ent, amount > 0.005f)
            val k = amount.coerceIn(0f, 1f)
            bloomMats[i].setOpacity(k)
            PaintedBatchRenderer.setTransform(ent, pos = pos, eulerDeg = euler, scale = scale)
        }
        /** A place [back] metres behind the being, so that the being stands before its own light. */
        fun behind(back: Float, y: Float) = Vector3(lightX + ux * back, y, lightZ + uz * back)
        val flat = EulerAngles(0f, yaw, 0f)
        val core = (1.6f + size * 1.9f) * open
        show(0, s * LifeWorldFx.veil(core, hardAir), behind(size * 0.8f, height), flat, Vector3(core, core * 0.85f, 1f))
        // Seen under an angle of some 60 degrees to each side: about half of what is before the person.
        val wide = minOf((far + size) * 1.6f, size * 2f + 3.8f) * open
        val thin = LifeWorldFx.veil(wide, hardAir)
        show(1, s * 0.65f * thin, behind(size + 1.4f, height + 0.6f), flat, Vector3(wide, wide * 0.75f, 1f))
        val pool = lightReach * open
        // Light on the ground from a being high in the air is faint.
        val up = height / lightReach
        show(2, s * (if (hardAir) 0.25f else 0.55f) / (1f + 4f * up * up), Vector3(lightX, 0.05f, lightZ), EulerAngles(-90f, 0f, 0f), Vector3(pool, pool, 1f))
        for (i in FIRST_WISP until BLOOM_COUNT) {
            val n = i - FIRST_WISP
            val side = if (n % 2 == 0) 1f else -1f
            val out = (1.2f + size + (n / 2) * 2.1f) * open
            val back = 0.8f + (n / 2) * 1.3f
            val width = (3.4f + size + (n / 2) * 1.6f) * open
            val pos = Vector3(lightX - uz * out * side + ux * back, 0.45f + maxOf(0f, height - 1.5f) + (n / 2) * 0.35f + 0.35f * glow.progress, lightZ + ux * out * side + uz * back)
            show(i, s * 0.55f * thin, pos, EulerAngles(0f, yaw, side * 6f), Vector3(width, width * 0.4f, 1f))
        }
    }

    private fun darken() {
        light = 0f
        setEntVisible(glowEnt, false)
        glowMat?.setOpacity(0f)
        blooms.forEach { setEntVisible(it, false) }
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
        stopFalling()
        petalsSince = Float.NaN
        settled.clear()
        fallen.forEach { setEntVisible(it, false) }
        setEntVisible(dust, false)
        setEntVisible(blades, false)
        darken()
        petalMat?.setOpacity(0f); petals.forEach { setEntVisible(it, false) }
        mistMat?.setOpacity(0f); mistPuffs.forEach { setEntVisible(it, false) }
        sparkMat?.setOpacity(0f); sparks.forEach { setEntVisible(it, false) }
        bubbleMat?.setOpacity(0f); bubbles.forEach { setEntVisible(it, false) }
        inkRingMat?.setOpacity(0f); inkRings.forEach { setEntVisible(it, false) }
        waterRingMats.forEach { it.setOpacity(0f) }; waterRings.forEach { setEntVisible(it, false) }
    }

    fun release() {
        clear()
        falling = null; fallingMat = null; fallingMesh = null; fallen.clear(); fallenMat = null
        dust = null; dustMesh = null; dustMat = null; blades = null; bladeMesh = null; bladeMat = null
        glowEnt = null; glowMat = null; blooms.clear(); bloomMats.clear(); fxMats.clear()
        petalMat = null; petals.clear()
        mistMat = null; mistPuffs.clear()
        sparkMat = null; sparks.clear()
        bubbleMat = null; bubbles.clear()
        inkRingMat = null; inkRings.clear()
        waterRingMats.clear(); waterRings.clear()
    }

    fun accumulateDrawn(addIfVisible: (Entity?, Int) -> Unit) {
        addIfVisible(glowEnt, glowTris)
        blooms.forEachIndexed { i, it -> addIfVisible(it, if (i < FIRST_WISP) bloomTris else QUAD_TRIS) }
        petals.forEach { addIfVisible(it, HANDFUL * PetalShape.TRIANGLES) }
        fallen.forEach { addIfVisible(it, LYING_COUNT / LYING_PARTS * PetalShape.TRIANGLES) }
        addIfVisible(falling, SHOWER_COUNT * PetalShape.TRIANGLES)
        addIfVisible(drizzle, LIGHT_SHOWER * PetalShape.TRIANGLES)
        addIfVisible(dust, DUST_COUNT * GustShreds.TRIANGLES)
        addIfVisible(blades, BLADE_COUNT * GustShreds.TRIANGLES)
        mistPuffs.forEach { addIfVisible(it, QUAD_TRIS) }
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
    ).also { group.materials += it; fxMats += it }

    /** A disc of radius 1 whose light falls off softly from the middle to nothing at the rim. */
    private fun uploadBloom(name: String): MeshResource {
        val n = BLOOM_SEGMENTS
        val rings = BLOOM_RINGS
        val vc = 1 + n * rings
        val pos = FloatArray(vc * 3)
        val col = FloatArray(vc * 4)
        val idx = ArrayList<Int>(n * (2 * rings - 1) * 3)
        fun paint(v: Int, r: Float) {
            for (c in 0..2) col[v * 4 + c] = bloomColour[c]
            // Full well out from the middle, then softly to nothing.
            col[v * 4 + 3] = 1f - smoothstep(0.15f, 1f, r)
        }
        paint(0, 0f)
        for (ring in 1..rings) for (i in 0 until n) {
            val a = i * 2f * PI.toFloat() / n
            val r = ring.toFloat() / rings
            val v = 1 + (ring - 1) * n + i
            pos[v * 3] = cos(a) * r; pos[v * 3 + 1] = sin(a) * r
            paint(v, r)
        }
        for (i in 0 until n) {
            val j = (i + 1) % n
            idx += 0; idx += 1 + i; idx += 1 + j
            for (ring in 1 until rings) {
                val a = 1 + (ring - 1) * n
                val b = a + n
                idx += a + i; idx += b + i; idx += b + j
                idx += a + i; idx += b + j; idx += a + j
            }
        }
        bloomTris = idx.size / 3
        val batch = PaintedBatch(PaintTexture.SOLID, PaintLayer.SCULPTURE, pos, FloatArray(vc * 2), col, col, idx.toIntArray(), transparent = true)
        val prep = PaintedBatchRenderer.prepareModels(batch, EnvironmentOrder.LIGHT_SHAFTS - 3)
        return PaintedBatchRenderer.uploadBatchRawMesh(prep, isInk = false, name = name).also { group.meshes += it }
    }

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

    private fun uploadBrushRing(linearRgb: FloatArray, rows: Array<FloatArray>, wobble: Float, name: String): MeshResource {
        val n = RING_SEGMENTS
        val r = rows.size
        val pos = FloatArray(n * r * 3)
        val uvs = FloatArray(n * r * 2)
        val col = FloatArray(n * r * 4)
        val idx = IntArray(n * (r - 1) * 6)
        for (i in 0 until n) {
            val a = (i.toFloat() / n) * 2f * PI.toFloat()
            val c = cos(a); val s = sin(a)
            val w = 1f + wobble * sin(a * 5f + 0.6f) + wobble * 0.5f * cos(a * 9f)
            val inkFade = 0.72f + 0.28f * sin(a * 3f + 1.1f)
            for (k in 0 until r) {
                val v = i * r + k
                pos[v * 3] = c * rows[k][0] * w; pos[v * 3 + 2] = s * rows[k][0] * w
                uvs[v * 2] = i.toFloat() / n; uvs[v * 2 + 1] = k.toFloat() / (r - 1)
                for (j in 0..2) col[v * 4 + j] = linearRgb[j]
                col[v * 4 + 3] = rows[k][1] * inkFade
            }
            for (k in 0 until r - 1) {
                val vi = i * r + k
                val next = ((i + 1) % n) * r + k
                val bi = (i * (r - 1) + k) * 6
                idx[bi] = vi; idx[bi + 1] = vi + 1; idx[bi + 2] = next + 1
                idx[bi + 3] = vi; idx[bi + 4] = next + 1; idx[bi + 5] = next
            }
        }
        val batch = PaintedBatch(PaintTexture.SOLID, PaintLayer.SCULPTURE, pos, uvs, col, col, idx, transparent = true)
        val prep = PaintedBatchRenderer.prepareModels(batch, EnvironmentOrder.WORLD + 1)
        return PaintedBatchRenderer.uploadBatchRawMesh(prep, isInk = false, name = name).also { group.meshes += it }
    }

    companion object {
        const val TOSS_COUNT = 90
        const val DUST_COUNT = 140
        const val BLADE_COUNT = 520
        const val QUAD_TRIS = 2
        const val HANDFUL = 10
        const val LYING_COUNT = 420
        const val SHOWER_COUNT = 2600
        /** Petals of a shower that nobody asked for. */
        const val LIGHT_SHOWER = 140
        /** Which kind a falling piece is, in colour and in shape alike. */
        private const val FALL_SEED = 1
        const val TOSS_PARTS = 3
        const val LYING_PARTS = 3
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
        /** The water ring as it was: faint inside, clear at its edge. */
        private val WATER_STROKE = arrayOf(floatArrayOf(0.84f, 0.30f), floatArrayOf(1f, 0.96f))
        /** Core, wide bloom, pool on the ground, then the wisps of mist. */
        const val BLOOM_COUNT = 9
        const val FIRST_WISP = 3
        const val BLOOM_SEGMENTS = 40
        const val BLOOM_RINGS = 7

        // Linear-space Chinese painted pigments.
        val PETAL_PALE_LINEAR = floatArrayOf(0.95f, 0.78f, 0.82f)
        val PETAL_PINK_LINEAR = floatArrayOf(0.90f, 0.48f, 0.60f)
        val PETAL_DEEP_LINEAR = floatArrayOf(0.76f, 0.28f, 0.42f)
        val PETAL_SHADES = arrayOf(PETAL_PALE_LINEAR, PETAL_PINK_LINEAR, PETAL_DEEP_LINEAR)
        val MIST_LINEAR = floatArrayOf(0.90f, 0.94f, 0.93f)
        val SPARK_LINEAR = floatArrayOf(1.00f, 0.68f, 0.16f)
        val BUBBLE_LINEAR = floatArrayOf(0.78f, 0.92f, 0.90f)
        val INK_RING_LINEAR = floatArrayOf(0.03f, 0.05f, 0.04f)
        val WATER_RING_LINEAR = floatArrayOf(0.86f, 0.95f, 0.93f)
    }
}
