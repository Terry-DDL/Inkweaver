package dev.inkweaver.app.paint

import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Debug-switched visual samples for `Setting.AIR` (`Ground.CLOUD`) so the owner can choose beside the original (IW-141).
 * Always defaults to [TODAY] in both debug and release builds unless explicitly switched via debug intent extra.
 */
enum class AirSample {
    /** Existing air world unchanged. */
    TODAY,
    /** Direction A: rolling layered sea of clouds, peaks & tree tops rising out of them, thin slow-moving mist. */
    SEA_OF_CLOUDS,
    /** Direction B: standing on a small green mountain top with rock & pine, sea of clouds all around and below. */
    PEAK_ABOVE_CLOUDS,
    ;

    companion object {
        @Volatile var active: AirSample = TODAY

        fun parse(raw: String?): AirSample = when (raw?.trim()?.lowercase()) {
            "a", "sea", "clouds", "sea_of_clouds" -> SEA_OF_CLOUDS
            "b", "peak", "peak_above_clouds" -> PEAK_ABOVE_CLOUDS
            else -> TODAY
        }
    }
}

/** Geometry and drifting mist produced by [SkyPlan] for one air world. */
internal class SkyResult(
    /** Opaque meshes (e.g. summit peak, cliff rocks, emerging peaks & tree trunks) that write depth. */
    val opaqueBatches: List<PaintedBatch>,
    /** Transparent cloud-sea deck, sculpted cloud banks, and far/mid mist drawn after ridges and before tree foliage. */
    val underBatches: List<PaintedBatch>,
    /** Transparent low foreground drifting mist wisps drawn after foliage so lower trunks dissolve softly into mist. */
    val overBatches: List<PaintedBatch>,
    /** Slowly drifting thin mist ribbons fed to the SDK's `ParticleComponent` via [PetalEmitter]. */
    val mistDrift: PetalFall?,
) {
    val triangles: Int =
        opaqueBatches.sumOf { it.triangles } + underBatches.sumOf { it.triangles } + overBatches.sumOf { it.triangles }
}

/**
 * Coloured Chinese painting (blue-green mineral style) cloud-sea and summit-above-clouds geometry for `Setting.AIR` samples (IW-141).
 * Reuses [HillMist], [WorldKit] rocks/pines/mountains/clouds, [Placer], and [PetalFall] (`ParticleComponent`).
 */
internal object SkyPlan {
    private const val TURN = 2f * PI.toFloat()
    private const val VIEWER_X = 0f
    private const val VIEWER_Z = 7f
    private val BUILDINGS = setOf(WorldKind.PAGODA, WorldKind.PAVILION, WorldKind.HOUSE)
    private val TREES = setOf(WorldKind.PINE, WorldKind.PLUM, WorldKind.OLD_TREE, WorldKind.WILLOW, WorldKind.POPLAR, WorldKind.BAMBOO)

    // Mineral pigments shared with Chinese blue-green landscape painting.
    private val AZURITE_DEEP = Painter.rgb(0x164566)
    private val AZURITE = Painter.rgb(0x246288)
    private val MALACHITE_DEEP = Painter.rgb(0x1e5c48)
    private val MALACHITE = Painter.rgb(0x3a8762)
    private val MOSS_SUN = Painter.rgb(0x88ae5e)
    private val OCHRE = Painter.rgb(0xd4bc8e)
    private val CLIFF_STONE = Painter.rgb(0xb2ae9c)
    private val CLOUD_BELLY = Painter.rgb(0x6e91a2)
    private val VALLEY_DEEP = Painter.rgb(0x1d4b60)
    private val VALLEY_MIST = Painter.rgb(0x3c6f78)

    fun isActive(ground: Ground, sample: AirSample = AirSample.active): Boolean =
        ground == Ground.CLOUD && sample != AirSample.TODAY

    /**
     * Adjusts grounded items' vertical placement so trees, rocks, buildings, and mountains emerge naturally out of the
     * rolling sea of clouds instead of standing flat on a white plane. Leaves airborne items and [AirSample.TODAY] untouched.
     */
    fun adjustItem(item: WorldItem, sample: AirSample = AirSample.active): WorldItem {
        if (sample == AirSample.TODAY || item.kind.airborne) return item
        val distViewer = hypot(item.x - VIEWER_X, item.z - VIEWER_Z)
        return when (sample) {
            AirSample.SEA_OF_CLOUDS -> when {
                item.kind in TREES -> item.copy(y = item.y - 1.25f * item.scale)
                item.kind == WorldKind.ROCK -> item.copy(y = item.y - 0.16f * item.scale)
                item.kind == WorldKind.MOUNTAIN -> item.copy(y = item.y - 0.60f)
                item.kind in BUILDINGS -> item.copy(y = item.y + 0.20f)
                else -> item
            }
            AirSample.PEAK_ABOVE_CLOUDS -> {
                if (distViewer < 5.0f) return item
                when {
                    item.kind in TREES -> item.copy(y = item.y - 2.35f)
                    item.kind == WorldKind.ROCK -> item.copy(y = item.y - 1.95f)
                    item.kind == WorldKind.MOUNTAIN -> item.copy(y = item.y - 2.10f)
                    item.kind in BUILDINGS -> item.copy(y = item.y - 0.45f)
                    else -> item.copy(y = item.y - 1.80f)
                }
            }
            AirSample.TODAY -> item
        }
    }

    /** Organic radius of the green mountain top around the viewer at `(0, 7)` for Direction B. */
    internal fun summitRimRadius(angle: Float, seed: Long): Float {
        val phase = (seed and 0xfffL) * 0.013f
        val wave = 0.32f * sin(angle * 3f + phase) + 0.20f * cos(angle * 5f - phase * 1.3f) + 0.10f * sin(angle * 7f + phase * 0.7f)
        // Compact gently straight ahead toward -z (angle ≈ -PI/2) so the rocky cliff drop opens generously over the cloud sea.
        val frontPull = -0.52f * max(0f, -sin(angle))
        return (3.60f + wave + frontPull).coerceIn(2.65f, 4.25f)
    }

    /** Height of the sculpted mountain peak around `(0, 7)` in Direction B. Level mossy cap inside rim, steep crags outside. */
    internal fun summitHeight(x: Float, z: Float, seed: Long): Float {
        val dx = x - VIEWER_X
        val dz = z - VIEWER_Z
        val r = hypot(dx, dz)
        val a = atan2(dz, dx)
        val rim = summitRimRadius(a, seed)
        val shift = (seed and 0x7ffL) * 0.037f
        val micro = (Noise.value(x * 0.65f + shift, 1.4f, z * 0.65f) - 0.5f) * 0.14f
        if (r <= rim * 0.72f) {
            return (micro * 0.28f).coerceIn(-0.04f, 0.05f)
        }
        if (r <= rim) {
            val t = Painter.step(rim * 0.72f, rim, r)
            val lip = 0.09f * sin(t * PI.toFloat())
            return (lip + micro * (0.4f + 0.6f * t) - 0.16f * t * t).coerceIn(-0.24f, 0.16f)
        }
        val out = (r - rim) / 4.6f
        val crag = (Noise.value(x * 0.44f + shift, 3.7f, z * 0.44f) - 0.5f) * 0.90f
        val ledge = 0.22f * sin(out * 9.5f + a * 2f)
        return (-0.16f - 6.8f * out.pow(1.26f) + (crag + ledge) * Painter.step(0f, 0.42f, out)).coerceIn(-7.4f, 0.12f)
    }

    /** Sweeping layered cloud-bank density field in `[0, 1]` with curved overlapping bands and misty channels. */
    private fun cloudBankField(x: Float, z: Float, shift: Float): Float {
        val warpX = Noise.cloud(x * 0.08f + shift, 1.3f, z * 0.09f) * 3.2f
        val warpZ = Noise.cloud(x * 0.08f - 4.1f, 3.7f + shift, z * 0.09f) * 2.8f
        val wx = x + warpX
        val wz = z + warpZ
        // Repeating curved cloud-bank waves so multiple sunlit banks and shaded troughs always appear across depth.
        val bands = 0.5f + 0.5f * sin(wz * 0.64f + Noise.cloud(wx * 0.11f, 2.5f + shift, wz * 0.11f) * 2.8f)
        val macro = Noise.cloud(wx * 0.105f + shift, 2.1f, wz * 0.115f)
        val puff = Noise.cloud((x - warpZ * 0.35f) * 0.20f, 5.4f + shift, (z + warpX * 0.35f) * 0.21f)
        return (bands * 0.44f + macro * 0.34f + puff * 0.22f).coerceIn(0f, 1f)
    }

    /** Continuous 3D elevation of the rolling cloud-sea deck at `(x, z)`. */
    internal fun cloudDeckY(x: Float, z: Float, seed: Long, sample: AirSample): Float {
        val shift = (seed and 0xfffL) * 0.071f + 13.7f
        val r = hypot(x, z)
        val rViewer = hypot(x - VIEWER_X, z - VIEWER_Z)
        val field = cloudBankField(x, z, shift)
        val wave = (field - 0.44f) * 2.0f
        val farFade = 1f - Painter.step(64f, 102f, r) * 0.55f
        return when (sample) {
            AirSample.SEA_OF_CLOUDS -> {
                // Float comfortably above rolling cloud crests (~2.4 m below eye near viewer), rising gently into midground banks.
                val nearDrop = (1f - Painter.step(3.0f, 18.0f, rViewer)) * 0.85f
                val midRise = Painter.step(12f, 38f, r) * 0.85f * (1f - Painter.step(56f, 96f, r))
                -0.12f + midRise - nearDrop + wave * (0.90f + 0.40f * Painter.step(8f, 30f, r)) * farFade
            }
            AirSample.PEAK_ABOVE_CLOUDS -> {
                // Sea of clouds sits clearly below the mountain summit, swelling outward toward distant peaks.
                val farClimb = Painter.step(18f, 64f, r) * 1.10f
                -1.72f + farClimb + wave * (0.98f + 0.38f * Painter.step(12f, 38f, r)) * farFade
            }
            AirSample.TODAY -> 0f
        }
    }

    fun build(
        world: WorldLayout,
        painter: Painter,
        palette: MoodPalette,
        seed: Long,
        cancel: CancelCheck,
        sample: AirSample = AirSample.active,
    ): SkyResult? {
        if (!isActive(world.ground, sample)) return null
        cancel.check()
        val dice = Dice(seed * 41L + if (sample == AirSample.SEA_OF_CLOUDS) 17L else 73L)
        val sun = world.plan.lightDir
        val opaqueOut = Batches()
        val underOut = ArrayList<PaintedBatch>()
        val overOut = ArrayList<PaintedBatch>()

        // 1. Far mountain-foot mist rings (reusing HillMist, which PaintedWorld skips for Ground.CLOUD).
        underOut += HillMist.band(58f, seed + 11L, painter, palette)
        underOut += HillMist.band(38f, seed + 29L, painter, palette)

        // 2. Continuous undulating 3D sea-of-clouds deck covering r = 0..108 m.
        buildCloudSeaDeck(palette, sun, seed, sample, cancel)?.let { underOut += it }

        // 3. Layered 3D rolling cloud banks (soft-edged sculpted billows + painted MIST cloud-edge banks).
        val (bankMeshes, bankMistUnder, bankMistOver) = buildRollingBanks(world, palette, sun, seed, sample, dice, cancel)
        bankMeshes?.let { underOut += it }
        bankMistUnder?.let { underOut += it }
        bankMistOver?.let { overOut += it }

        // 4. Direction-specific landscape craft.
        when (sample) {
            AirSample.SEA_OF_CLOUDS -> {
                addSeaEmergents(world, painter, palette, seed, dice, opaqueOut, overOut, cancel)
            }
            AirSample.PEAK_ABOVE_CLOUDS -> {
                buildSummitPeak(palette, sun, seed, opaqueOut, cancel)
                addSummitRocksAndPines(world, painter, palette, seed, dice, opaqueOut, cancel)
                addBuildingIslets(world, painter, palette, opaqueOut, cancel)
            }
            AirSample.TODAY -> Unit
        }

        // 5. Split opaque vs transparent foliage produced by WorldKit rocks/pines/mountains added above.
        val builtExtras = opaqueOut.build()
        val extraOpaque = builtExtras.filter { !it.transparent }
        val extraTransparent = builtExtras.filter { it.transparent }
        val finalOver = extraTransparent + overOut

        // 6. Slowly drifting thin mist ribbons using the SDK's ParticleComponent (via PetalFall / PetalEmitter).
        val mistDrift = buildMistDrift(palette, sample)

        return SkyResult(
            opaqueBatches = extraOpaque,
            underBatches = underOut,
            overBatches = finalOver,
            mistDrift = mistDrift,
        )
    }

    /**
     * Undulating 3D sea of clouds painted in the manner of coloured Chinese painting:
     * luminous sunlit silk-ivory crests, celadon-slate rolling flanks, and deep misty blue-green mountain valleys in troughs.
     */
    private fun buildCloudSeaDeck(
        palette: MoodPalette,
        sun: FloatArray,
        seed: Long,
        sample: AirSample,
        cancel: CancelCheck,
    ): PaintedBatch? {
        val segU = 72
        val segR = 28
        val maxR = 108f
        val shift = (seed and 0xfffL) * 0.071f + 13.7f
        val paper = Painter.rgb(palette.paper)
        val top = Painter.rgb(palette.top)
        val sunCol = Painter.rgb(palette.sun)
        val tone = Painter.rgb(palette.tone)
        val inkPaper = Painter.rgb(palette.inkPaper)

        val sunHoriz = hypot(sun[0], sun[2]).coerceAtLeast(1e-5f)
        val sx = sun[0] / sunHoriz
        val sz = sun[2] / sunHoriz

        val crest = FloatArray(3) { Painter.mix(paper[it], 1f, 0.86f) * Painter.mix(0.92f, 1.0f, tone[it]) }
        val warmRim = FloatArray(3) { Painter.mix(crest[it], Painter.mix(sunCol[it], 1f, 0.56f), 0.30f).coerceIn(0f, 1f) }
        val flank = FloatArray(3) { Painter.mix(CLOUD_BELLY[it] * tone[it], Painter.mix(top[it], paper[it], 0.35f), 0.45f) }
        val valleyDeep = FloatArray(3) { Painter.mix(VALLEY_DEEP[it] * tone[it], paper[it], 0.16f) }
        val valleyMid = FloatArray(3) { Painter.mix(VALLEY_MIST[it] * tone[it], paper[it], 0.26f) }

        val verts = (segR + 1) * (segU + 1)
        val pos = FloatArray(verts * 3)
        val uvs = FloatArray(verts * 2)
        val col = FloatArray(verts * 4)
        val ink = FloatArray(verts * 4)

        val buf = BatchBuffer(PaintTexture.GRAIN, PaintLayer.MIDDLE, transparent = true, twoSided = true)
        var vi = 0
        for (ir in 0..segR) {
            if (ir % 6 == 0) cancel.check()
            val t = ir.toFloat() / segR
            val r = maxR * (0.24f * t + 0.76f * t * t)
            val outerFade = 1f - Painter.step(74f, maxR, r)
            val distMist = Painter.step(40f, 102f, r) * 0.52f
            for (iu in 0..segU) {
                val a = iu.toFloat() / segU * TURN
                val x = cos(a) * r
                val z = sin(a) * r
                val y = cloudDeckY(x, z, seed, sample)
                pos[vi * 3] = x; pos[vi * 3 + 1] = y; pos[vi * 3 + 2] = z
                uvs[vi * 2] = x * 0.14f; uvs[vi * 2 + 1] = z * 0.14f

                val eps = 1.4f
                val ySun = cloudDeckY(x + sx * eps, z + sz * eps, seed, sample)
                val litSlope = ((y - ySun) * 1.45f + 0.50f).coerceIn(0f, 1f)
                val density = cloudBankField(x, z, shift)

                // Crisp separation between sunlit billowing cloud banks and narrower misty mountain-valley troughs.
                val bank = Painter.step(0.28f, 0.56f, density)
                val highCrest = Painter.step(0.50f, 0.76f, density * 0.64f + litSlope * 0.36f)
                val ridgeInGap = Painter.step(0.28f, 0.72f, Noise.value(x * 0.11f + shift, 8.2f, z * 0.11f))

                val bankAlpha = Painter.mix(0.92f, 1.0f, bank) * outerFade
                val inkDark = ((1f - bank) * 0.44f + (1f - highCrest) * 0.14f) * (1f - distMist * 0.65f)
                for (k in 0..2) {
                    val vCol = Painter.mix(valleyDeep[k], valleyMid[k], ridgeInGap)
                    val cloudBody = Painter.mix(flank[k], crest[k], Painter.step(0.30f, 0.74f, density * 0.52f + litSlope * 0.48f))
                    val sunLift = Painter.mix(cloudBody, warmRim[k], highCrest * 0.65f)
                    val mixed = Painter.mix(vCol, sunLift, bank)
                    val hazy = Painter.mix(mixed, paper[k], distMist)
                    col[vi * 4 + k] = Painter.linear(hazy)
                    ink[vi * 4 + k] = Painter.linear(Painter.mix(inkPaper[k] * 0.97f, Painter.INK[k], inkDark))
                }
                col[vi * 4 + 3] = bankAlpha
                ink[vi * 4 + 3] = bankAlpha
                vi++
            }
        }
        val paint = Paint(col, ink)
        val stride = segU + 1
        for (i in 0 until verts) buf.vertex(pos, i, uvs[i * 2], uvs[i * 2 + 1], paint)
        for (ir in 0 until segR) {
            for (iu in 0 until segU) {
                val a = ir * stride + iu
                val b = a + 1
                val c = a + stride
                val d = c + 1
                buf.triangle(a, b, c)
                buf.triangle(b, d, c)
            }
        }
        return buf.build()
    }

    /**
     * Builds layered 3D pillowy cloud banks with feathered edges (`GRAIN`, transparent) plus soft painted `MIST` wisp
     * banks sweeping across foreground, midground, and tightly wrapping every grounded item's lower trunk/base.
     */
    private fun buildRollingBanks(
        world: WorldLayout,
        palette: MoodPalette,
        sun: FloatArray,
        seed: Long,
        sample: AirSample,
        dice: Dice,
        cancel: CancelCheck,
    ): Triple<PaintedBatch?, PaintedBatch?, PaintedBatch?> {
        val domes = BatchBuffer(PaintTexture.GRAIN, PaintLayer.MIDDLE, transparent = true, twoSided = true)
        val mistUnder = BatchBuffer(PaintTexture.MIST, PaintLayer.MIDDLE, transparent = true, twoSided = true)
        val mistOver = BatchBuffer(PaintTexture.MIST, PaintLayer.NEAR, transparent = true, twoSided = true)

        val paper = Painter.rgb(palette.paper)
        val top = Painter.rgb(palette.top)
        val sunCol = Painter.rgb(palette.sun)
        val tone = Painter.rgb(palette.tone)
        val inkPaper = Painter.rgb(palette.inkPaper)
        val sunHoriz = hypot(sun[0], sun[2]).coerceAtLeast(1e-5f)
        val sx = sun[0] / sunHoriz
        val sz = sun[2] / sunHoriz

        val domeTop = FloatArray(3) { Painter.mix(paper[it], 1f, 0.88f) * Painter.mix(0.92f, 1.0f, tone[it]) }
        val domeWarm = FloatArray(3) { Painter.mix(domeTop[it], Painter.mix(sunCol[it], 1f, 0.54f), 0.30f) }
        val domeShade = FloatArray(3) { Painter.mix(CLOUD_BELLY[it] * tone[it], Painter.mix(top[it], paper[it], 0.36f), 0.42f) }

        fun addCloudDome(cx: Float, cy: Float, cz: Float, rx: Float, ry: Float, rz: Float, yaw: Float, peakAlpha: Float) {
            val segU = 14
            val segV = 4
            val cYaw = cos(yaw); val sYaw = sin(yaw)
            val dist = hypot(cx - VIEWER_X, cz - VIEWER_Z)
            val haze = Painter.step(34f, 96f, dist) * 0.50f
            val base = domes.vertexCount
            val pTmp = FloatArray(3)
            val cTmp = FloatArray(4)
            val iTmp = FloatArray(4)
            val single = Paint(cTmp, iTmp)

            pTmp[0] = cx; pTmp[1] = cy + ry; pTmp[2] = cz
            for (k in 0..2) {
                val c = Painter.mix(domeWarm[k], paper[k], haze)
                cTmp[k] = Painter.linear(c)
                iTmp[k] = Painter.linear(Painter.mix(inkPaper[k], 1f, 0.28f))
            }
            cTmp[3] = peakAlpha; iTmp[3] = peakAlpha
            val apex = domes.vertex(pTmp, 0, cx * 0.15f, cz * 0.15f, single)

            for (iv in 1..segV) {
                val v = iv.toFloat() / segV
                val elev = (1f - v) * (PI.toFloat() * 0.5f)
                val sinR = cos(elev)
                val cosY = sin(elev)
                val ringAlpha = peakAlpha * (1f - v).pow(1.4f)
                for (iu in 0 until segU) {
                    val u = iu.toFloat() / segU * TURN
                    val lobe = 1f + 0.22f * sin(u * 2f + cx * 0.3f) + 0.14f * cos(u * 3f - cz * 0.25f)
                    val lx = cos(u) * rx * sinR * lobe
                    val lz = sin(u) * rz * sinR * lobe
                    val wx = cx + lx * cYaw - lz * sYaw
                    val wz = cz + lx * sYaw + lz * cYaw
                    val wy = cy + ry * cosY * (0.84f + 0.16f * lobe)
                    pTmp[0] = wx; pTmp[1] = wy; pTmp[2] = wz

                    val nx = (wx - cx) / max(rx, 0.1f)
                    val nz = (wz - cz) / max(rz, 0.1f)
                    val lit = ((nx * sx + nz * sz) * 0.42f + cosY * 0.68f + 0.18f).coerceIn(0f, 1f)
                    val inkTone = (1f - lit) * 0.26f
                    for (k in 0..2) {
                        val body = Painter.mix(domeShade[k], domeTop[k], Painter.step(0.18f, 0.82f, lit))
                        val warm = Painter.mix(body, domeWarm[k], (lit * cosY).coerceIn(0f, 1f) * 0.55f)
                        cTmp[k] = Painter.linear(Painter.mix(warm, paper[k], haze))
                        iTmp[k] = Painter.linear(Painter.mix(inkPaper[k] * 0.98f, Painter.INK[k], inkTone))
                    }
                    cTmp[3] = ringAlpha; iTmp[3] = ringAlpha
                    domes.vertex(pTmp, 0, wx * 0.14f, wz * 0.14f, single)
                }
            }
            for (iu in 0 until segU) {
                val next = (iu + 1) % segU
                domes.triangle(apex, base + 1 + next, base + 1 + iu)
                for (iv in 1 until segV) {
                    val r0 = base + 1 + (iv - 1) * segU
                    val r1 = r0 + segU
                    domes.triangle(r0 + iu, r0 + next, r1 + next)
                    domes.triangle(r0 + iu, r1 + next, r1 + iu)
                }
            }
        }

        fun addMistWisp(target: BatchBuffer, cx: Float, cy: Float, cz: Float, width: Float, height: Float, alpha: Float, warm: Float) {
            val dx = VIEWER_X - cx
            val dz = VIEWER_Z - cz
            val dist = hypot(dx, dz).coerceAtLeast(1e-4f)
            val tx = -dz / dist * (width * 0.5f)
            val tz = dx / dist * (width * 0.5f)
            val hh = height * 0.5f
            val haze = Painter.step(26f, 92f, dist) * 0.55f
            val pos = floatArrayOf(
                cx - tx, cy - hh, cz - tz,
                cx + tx, cy - hh, cz + tz,
                cx + tx, cy + hh, cz + tz,
                cx - tx, cy + hh, cz - tz,
            )
            val uv = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
            val col = FloatArray(16)
            val ink = FloatArray(16)
            for (v in 0..3) {
                val isTop = v >= 2
                for (k in 0..2) {
                    val tint = if (isTop) Painter.mix(domeTop[k], domeWarm[k], warm) else Painter.mix(domeShade[k], domeTop[k], 0.26f)
                    col[v * 4 + k] = Painter.linear(Painter.mix(tint, paper[k], haze))
                    ink[v * 4 + k] = Painter.linear(Painter.mix(inkPaper[k], if (isTop) 1f else Painter.INK[k], if (isTop) 0.42f else 0.14f))
                }
                col[v * 4 + 3] = alpha
                ink[v * 4 + 3] = alpha
            }
            target.addPlain(pos, uv, intArrayOf(0, 1, 2, 0, 2, 3), Paint(col, ink))
        }

        // A. Rolling layered 3D cloud-bank domes arranged in three natural depth tiers around the world.
        val tiers = when (sample) {
            AirSample.SEA_OF_CLOUDS -> listOf(
                Triple(14, 4.8f..17.5f, 0.85f..1.55f),
                Triple(12, 18.5f..38.0f, 1.50f..2.60f),
                Triple(9, 40.0f..68.0f, 2.20f..3.50f),
            )
            AirSample.PEAK_ABOVE_CLOUDS -> listOf(
                Triple(10, 7.2f..18.5f, 0.95f..1.60f),
                Triple(12, 19.5f..39.0f, 1.50f..2.50f),
                Triple(9, 41.0f..68.0f, 2.10f..3.30f),
            )
            AirSample.TODAY -> emptyList()
        }
        val startAngle = dice.range(0f, TURN)
        for ((tierIdx, tier) in tiers.withIndex()) {
            cancel.check()
            val (count, radRange, hRange) = tier
            for (n in 0 until count) {
                val a = startAngle + (n + dice.range(-0.22f, 0.22f)) * TURN / count + tierIdx * 0.55f
                val r = dice.range(radRange.start, radRange.endInclusive)
                val cx = cos(a) * r
                val cz = sin(a) * r
                val dViewer = hypot(cx - VIEWER_X, cz - VIEWER_Z)
                if (sample == AirSample.SEA_OF_CLOUDS && dViewer < 2.6f) continue
                if (sample == AirSample.PEAK_ABOVE_CLOUDS && dViewer < 4.8f) continue

                val deckY = cloudDeckY(cx, cz, seed, sample)
                val ry = dice.range(hRange.start, hRange.endInclusive)
                val rx = ry * dice.range(3.6f, 5.4f)
                val rz = ry * dice.range(2.2f, 3.5f)
                val yaw = a + PI.toFloat() * 0.5f + dice.range(-0.30f, 0.30f)
                val baseY = deckY - ry * 0.25f
                addCloudDome(cx, baseY, cz, rx, ry, rz, yaw, peakAlpha = if (tierIdx == 0) 0.90f else 0.94f)

                // Soft painted MIST bank feathering the sunlit top edge and shaded foot of each rolling cloud bank.
                val wispY = baseY + ry * 0.52f
                val wispTarget = if (tierIdx == 0 && sample == AirSample.SEA_OF_CLOUDS) mistOver else mistUnder
                addMistWisp(wispTarget, cx, wispY, cz, width = rx * 2.1f, height = ry * 1.95f, alpha = 0.70f, warm = 0.60f)
                if (tierIdx <= 1) {
                    val ox = dice.range(-rx * 0.45f, rx * 0.45f)
                    val oz = dice.range(-rz * 0.35f, rz * 0.35f)
                    addMistWisp(mistUnder, cx + ox, wispY - ry * 0.22f, cz + oz, width = rx * 1.75f, height = ry * 1.55f, alpha = 0.56f, warm = 0.22f)
                }
            }
        }

        // B. Wrap soft layered cloud banks tightly around every grounded world item so lower trunks/bases vanish into mist.
        for (raw in world.items) {
            if (raw.kind.airborne) continue
            val item = adjustItem(raw, sample)
            val dViewer = hypot(item.x - VIEWER_X, item.z - VIEWER_Z)
            if (sample == AirSample.PEAK_ABOVE_CLOUDS && dViewer < 5.0f) continue
            val deckY = cloudDeckY(item.x, item.z, seed, sample)
            val wrapY = when {
                item.kind == WorldKind.MOUNTAIN -> deckY + 1.5f
                item.kind in BUILDINGS -> deckY + if (sample == AirSample.SEA_OF_CLOUDS) 1.05f else 0.75f
                item.kind in TREES -> deckY + if (sample == AirSample.SEA_OF_CLOUDS) 1.20f else 0.65f
                else -> deckY + 0.45f
            }
            val span = when {
                item.kind == WorldKind.MOUNTAIN -> item.scale * 1.45f
                item.kind in BUILDINGS -> 9.5f * item.scale
                item.kind in TREES -> 6.8f * item.scale
                else -> 4.8f * item.scale
            }.coerceIn(4.5f, 22f)
            val tall = (span * 0.28f).coerceIn(1.4f, 4.6f)
            val inv = 1f / dViewer.coerceAtLeast(1f)
            val fx = (VIEWER_X - item.x) * inv
            val fz = (VIEWER_Z - item.z) * inv
            val pull = min(1.4f, span * 0.18f)
            val target = if (dViewer < 28f && item.kind in TREES && sample == AirSample.SEA_OF_CLOUDS) mistOver else mistUnder
            addMistWisp(target, item.x + fx * pull, wrapY, item.z + fz * pull, width = span, height = tall, alpha = 0.78f, warm = 0.55f)
            addMistWisp(mistUnder, item.x - fx * pull * 0.7f, wrapY + tall * 0.16f, item.z - fz * pull * 0.7f, width = span * 1.25f, height = tall * 1.15f, alpha = 0.60f, warm = 0.25f)
        }

        // C. Staggered layered cloud-bank curtains across the entire foreground & midground so edges read as soft painted banks.
        val rows = if (sample == AirSample.SEA_OF_CLOUDS) {
            listOf(
                Triple(4.2f, 7, 1.15f),
                Triple(7.8f, 8, 1.55f),
                Triple(13.0f, 8, 2.10f),
                Triple(21.0f, 8, 2.75f),
                Triple(31.0f, 8, 3.30f),
            )
        } else {
            listOf(
                Triple(7.8f, 6, 1.60f),
                Triple(14.5f, 7, 2.25f),
                Triple(24.0f, 8, 2.95f),
            )
        }
        for ((rowIdx, row) in rows.withIndex()) {
            val (dist, count, tall) = row
            for (n in 0 until count) {
                val a = (n + 0.5f + (rowIdx % 2) * 0.45f) * TURN / count + dice.range(-0.18f, 0.18f)
                val r = dist * dice.range(0.88f, 1.14f)
                val cx = VIEWER_X + cos(a) * r
                val cz = VIEWER_Z + sin(a) * r
                val cy = cloudDeckY(cx, cz, seed, sample) + tall * dice.range(0.18f, 0.42f)
                val width = tall * dice.range(3.6f, 5.2f)
                val target = if (rowIdx <= 1 && sample == AirSample.SEA_OF_CLOUDS) mistOver else mistUnder
                addMistWisp(target, cx, cy, cz, width = width, height = tall, alpha = if (rowIdx == 0) 0.68f else 0.74f, warm = 0.62f)
            }
        }

        // D. In Direction B, ring the lower cliff skirt below the viewer's green summit with soft lapping clouds.
        if (sample == AirSample.PEAK_ABOVE_CLOUDS) {
            val ringCount = 10
            for (n in 0 until ringCount) {
                val a = n * TURN / ringCount + dice.range(-0.18f, 0.18f)
                val rCliff = summitRimRadius(a, seed) + dice.range(2.4f, 4.0f)
                val cx = VIEWER_X + cos(a) * rCliff
                val cz = VIEWER_Z + sin(a) * rCliff
                val cy = cloudDeckY(cx, cz, seed, sample) + dice.range(0.15f, 0.60f)
                addMistWisp(mistUnder, cx, cy, cz, width = dice.range(6.2f, 9.8f), height = dice.range(1.6f, 2.4f), alpha = 0.76f, warm = 0.55f)
            }
        }

        return Triple(domes.build(), mistUnder.build(), mistOver.build())
    }

    /**
     * Direction A: adds seeded emerging blue-green peaks and pine crowns rising out of open stretches of the cloud sea
     * so peaks and tree tops emerge across the view for any seed or design, each collared in painted mist.
     */
    private fun addSeaEmergents(
        world: WorldLayout,
        painter: Painter,
        palette: MoodPalette,
        seed: Long,
        dice: Dice,
        out: Batches,
        overOut: MutableList<PaintedBatch>,
        cancel: CancelCheck,
    ) {
        val count = 8
        val baseAngle = dice.range(0f, TURN)
        val mistCollar = BatchBuffer(PaintTexture.MIST, PaintLayer.NEAR, transparent = true, twoSided = true)
        val paper = Painter.rgb(palette.paper)
        val top = Painter.rgb(palette.top)
        val tone = Painter.rgb(palette.tone)
        val inkPaper = Painter.rgb(palette.inkPaper)
        val ivory = FloatArray(3) { Painter.mix(paper[it], 1f, 0.85f) * tone[it] }
        val shade = FloatArray(3) { Painter.mix(CLOUD_BELLY[it] * tone[it], top[it], 0.4f) }

        for (n in 0 until count) {
            cancel.check()
            val a = baseAngle + n * TURN / count + dice.range(-0.20f, 0.20f)
            val r = dice.range(13.5f, 30.0f)
            val x = cos(a) * r
            val z = sin(a) * r
            val dViewer = hypot(x - VIEWER_X, z - VIEWER_Z)
            if (dViewer < 8.0f) continue
            if (world.items.any { !it.kind.airborne && hypot(it.x - x, it.z - z) < 4.8f }) continue
            val deckY = cloudDeckY(x, z, seed, AirSample.SEA_OF_CLOUDS)
            val kind = when (n % 3) {
                0 -> WorldKind.MOUNTAIN
                1 -> WorldKind.PINE
                else -> WorldKind.ROCK
            }
            val scale = when (kind) {
                WorldKind.MOUNTAIN -> dice.range(4.2f, 6.4f)
                WorldKind.PINE -> dice.range(0.90f, 1.30f)
                else -> dice.range(1.7f, 2.7f)
            }
            val y = when (kind) {
                WorldKind.MOUNTAIN -> deckY - scale * 0.42f
                WorldKind.PINE -> deckY - 1.75f * scale
                else -> deckY - 0.28f * scale
            }
            val item = WorldItem(kind, x, y, z, dice.range(0f, TURN), scale)
            val detail = if (kind == WorldKind.MOUNTAIN) 2 else 1
            val variant = n % WorldKit.variants(kind)
            Placer(Placed(item, variant, r), painter, palette, out).add(WorldKit.build(kind, variant, detail))

            // Soft painted mist collar hugging the emergent peak or tree-top waist.
            val dx = VIEWER_X - x; val dz = VIEWER_Z - z
            val dist = hypot(dx, dz).coerceAtLeast(1f)
            val w = (if (kind == WorldKind.MOUNTAIN) scale * 1.45f else 5.8f * scale).coerceIn(4.8f, 11.5f)
            val h = (w * 0.28f).coerceIn(1.3f, 2.8f)
            val tx = -dz / dist * (w * 0.5f); val tz = dx / dist * (w * 0.5f)
            val cx = x + dx / dist * 0.8f; val cz = z + dz / dist * 0.8f
            val cy = deckY + h * 0.35f
            val pos = floatArrayOf(
                cx - tx, cy - h * 0.5f, cz - tz,
                cx + tx, cy - h * 0.5f, cz + tz,
                cx + tx, cy + h * 0.5f, cz + tz,
                cx - tx, cy + h * 0.5f, cz - tz,
            )
            val uv = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
            val col = FloatArray(16); val ink = FloatArray(16)
            for (v in 0..3) {
                val isTop = v >= 2
                for (k in 0..2) {
                    col[v * 4 + k] = Painter.linear(if (isTop) ivory[k] else shade[k])
                    ink[v * 4 + k] = Painter.linear(Painter.mix(inkPaper[k], 1f, if (isTop) 0.4f else 0.15f))
                }
                col[v * 4 + 3] = 0.74f; ink[v * 4 + 3] = 0.74f
            }
            mistCollar.addPlain(pos, uv, intArrayOf(0, 1, 2, 0, 2, 3), Paint(col, ink))
        }
        mistCollar.build()?.let { overOut += it }
    }

    /**
     * Direction B: sculpted green mountain top centered under the viewer `(0, 0, 7.0)` with mossy meadow cap
     * and stepped ochre/malachite/azurite shan-shui cliff walls dropping below the sunken cloud sea.
     */
    private fun buildSummitPeak(
        palette: MoodPalette,
        sun: FloatArray,
        seed: Long,
        out: Batches,
        cancel: CancelCheck,
    ) {
        val segU = 44
        val segR = 14
        val maxOut = 8.4f
        val tone = Painter.rgb(palette.tone)
        val paper = Painter.rgb(palette.paper)
        val inkPaper = Painter.rgb(palette.inkPaper)
        val shift = (seed and 0x7ffL) * 0.037f

        val sunLen = sqrt(sun[0] * sun[0] + sun[1] * sun[1] + sun[2] * sun[2]).coerceAtLeast(1e-5f)
        val lx = sun[0] / sunLen; val ly = sun[1] / sunLen; val lz = sun[2] / sunLen

        val verts = 1 + segR * segU
        val pos = FloatArray(verts * 3)
        val col = FloatArray(verts * 4)
        val ink = FloatArray(verts * 4)
        val uv = FloatArray(verts * 2)

        fun shadeVertex(idx: Int, x: Float, y: Float, z: Float, isCliff: Float, rimFrac: Float) {
            val eps = 0.20f
            val hx = summitHeight(x + eps, z, seed) - summitHeight(x - eps, z, seed)
            val hz = summitHeight(x, z + eps, seed) - summitHeight(x, z - eps, seed)
            var nx = -hx; var ny = 2f * eps; var nz = -hz
            val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
            nx /= nl; ny /= nl; nz /= nl

            val ndl = (nx * lx + ny * ly + nz * lz).coerceIn(0f, 1f)
            val light = 0.62f + 0.44f * ndl
            val patch = Noise.value(x * 0.65f + shift, 2.3f, z * 0.65f)
            val fine = Noise.value(x * 1.9f - shift, 5.1f, z * 1.9f)
            val strata = Noise.value(x * 0.9f, y * 1.4f + shift, z * 0.9f)

            val mossMix = Painter.step(0.20f, 0.82f, patch * 0.55f + fine * 0.25f + ndl * 0.20f)
            val mossR = Painter.mix(MALACHITE_DEEP[0], MOSS_SUN[0], mossMix)
            val mossG = Painter.mix(MALACHITE_DEEP[1], MOSS_SUN[1], mossMix)
            val mossB = Painter.mix(MALACHITE_DEEP[2], MOSS_SUN[2], mossMix)

            val rimStone = Painter.step(0.76f, 1.02f, rimFrac) * (1f - Painter.step(1.06f, 1.45f, rimFrac))
            val stoneR = Painter.mix(CLIFF_STONE[0], OCHRE[0], strata)
            val stoneG = Painter.mix(CLIFF_STONE[1], OCHRE[1], strata)
            val stoneB = Painter.mix(CLIFF_STONE[2], OCHRE[2], strata)

            val depthT = Painter.step(-0.3f, -4.6f, y)
            val cliffR = Painter.mix(Painter.mix(MALACHITE[0], AZURITE[0], depthT), AZURITE_DEEP[0], depthT * 0.55f)
            val cliffG = Painter.mix(Painter.mix(MALACHITE[1], AZURITE[1], depthT), AZURITE_DEEP[1], depthT * 0.55f)
            val cliffB = Painter.mix(Painter.mix(MALACHITE[2], AZURITE[2], depthT), AZURITE_DEEP[2], depthT * 0.55f)

            val baseR = Painter.mix(Painter.mix(mossR, stoneR, rimStone * 0.58f), Painter.mix(cliffR, stoneR, 0.22f * (1f - depthT)), isCliff)
            val baseG = Painter.mix(Painter.mix(mossG, stoneG, rimStone * 0.58f), Painter.mix(cliffG, stoneG, 0.22f * (1f - depthT)), isCliff)
            val baseB = Painter.mix(Painter.mix(mossB, stoneB, rimStone * 0.58f), Painter.mix(cliffB, stoneB, 0.22f * (1f - depthT)), isCliff)

            val footMist = Painter.step(-2.4f, -6.2f, y) * 0.55f
            val rLit = Painter.mix((baseR * tone[0] * light).coerceIn(0f, 1f), paper[0], footMist)
            val gLit = Painter.mix((baseG * tone[1] * light).coerceIn(0f, 1f), paper[1], footMist)
            val bLit = Painter.mix((baseB * tone[2] * light).coerceIn(0f, 1f), paper[2], footMist)

            val inkDark = (0.18f + 0.34f * isCliff + 0.22f * (1f - ndl)) * (1f - footMist * 0.7f)
            col[idx * 4] = Painter.linear(rLit)
            col[idx * 4 + 1] = Painter.linear(gLit)
            col[idx * 4 + 2] = Painter.linear(bLit)
            col[idx * 4 + 3] = 1f
            ink[idx * 4] = Painter.linear(Painter.mix(inkPaper[0] * 0.96f, Painter.INK[0], inkDark))
            ink[idx * 4 + 1] = Painter.linear(Painter.mix(inkPaper[1] * 0.96f, Painter.INK[1], inkDark))
            ink[idx * 4 + 2] = Painter.linear(Painter.mix(inkPaper[2] * 0.96f, Painter.INK[2], inkDark))
            ink[idx * 4 + 3] = 1f
        }

        val cy0 = summitHeight(VIEWER_X, VIEWER_Z, seed)
        pos[0] = VIEWER_X; pos[1] = cy0; pos[2] = VIEWER_Z
        uv[0] = VIEWER_X * 0.35f; uv[1] = VIEWER_Z * 0.35f
        shadeVertex(0, VIEWER_X, cy0, VIEWER_Z, isCliff = 0f, rimFrac = 0f)

        var vi = 1
        for (ir in 1..segR) {
            if (ir % 4 == 0) cancel.check()
            val t = ir.toFloat() / segR
            for (iu in 0 until segU) {
                val a = iu.toFloat() / segU * TURN
                val rim = summitRimRadius(a, seed)
                val r = if (t <= 0.56f) rim * (t / 0.56f) else rim + (maxOut - rim) * ((t - 0.56f) / 0.44f)
                val x = VIEWER_X + cos(a) * r
                val z = VIEWER_Z + sin(a) * r
                val y = summitHeight(x, z, seed)
                val rimFrac = r / rim
                val isCliff = Painter.step(0.90f, 1.15f, rimFrac)
                pos[vi * 3] = x; pos[vi * 3 + 1] = y; pos[vi * 3 + 2] = z
                uv[vi * 2] = x * 0.35f + y * 0.18f; uv[vi * 2 + 1] = z * 0.35f - y * 0.18f
                shadeVertex(vi, x, y, z, isCliff, rimFrac)
                vi++
            }
        }

        val buf = out.of(PaintTexture.GRAIN, PaintLayer.NEAR, clear = false, open = true)
        val base = buf.vertexCount
        val paint = Paint(col, ink)
        for (i in 0 until verts) buf.vertex(pos, i, uv[i * 2], uv[i * 2 + 1], paint)
        for (iu in 0 until segU) {
            val next = (iu + 1) % segU
            buf.triangle(base, base + 1 + next, base + 1 + iu)
            for (ir in 1 until segR) {
                val r0 = base + 1 + (ir - 1) * segU
                val r1 = r0 + segU
                buf.triangle(r0 + iu, r0 + next, r1 + next)
                buf.triangle(r0 + iu, r1 + next, r1 + iu)
            }
        }
    }

    /**
     * Direction B: places angular cliffside rocks and gnarled cliff pines along the lower-left and lower-right rocky
     * shoulders of the viewer's mountain top, leaving the dawn sun, subject, and central cloud-sea vista unobstructed.
     */
    private fun addSummitRocksAndPines(
        world: WorldLayout,
        painter: Painter,
        palette: MoodPalette,
        seed: Long,
        dice: Dice,
        out: Batches,
        cancel: CancelCheck,
    ) {
        val rockSpecs = listOf(
            Triple(-128f, 0.96f, 0.52f),
            Triple(-112f, 1.00f, 0.36f),
            Triple(-64f, 0.98f, 0.44f),
            Triple(-48f, 0.94f, 0.56f),
            Triple(145f, 0.96f, 0.60f),
        )
        for ((idx, spec) in rockSpecs.withIndex()) {
            cancel.check()
            val a = (spec.first + dice.range(-4f, 4f)) * (PI.toFloat() / 180f)
            val r = summitRimRadius(a, seed) * spec.second
            val x = VIEWER_X + cos(a) * r
            val z = VIEWER_Z + sin(a) * r
            val scale = spec.third * dice.range(0.92f, 1.10f)
            val y = summitHeight(x, z, seed) - 0.16f * scale
            val item = WorldItem(WorldKind.ROCK, x, y, z, dice.range(0f, TURN), scale)
            val variant = idx % WorldKit.variants(WorldKind.ROCK)
            Placer(Placed(item, variant, r), painter, palette, out).add(WorldKit.build(WorldKind.ROCK, variant, 1))
        }

        // Gnarled cliff pines clinging on the outer left & right rocky shoulders so they frame the overlook without hiding the sun or sky.
        val pineSpecs = listOf(
            Triple(-131f, 1.07f, 0.50f),
            Triple(-44f, 1.10f, 0.44f),
        )
        for ((idx, spec) in pineSpecs.withIndex()) {
            cancel.check()
            val a = (spec.first + dice.range(-3f, 3f)) * (PI.toFloat() / 180f)
            val r = summitRimRadius(a, seed) * spec.second
            val x = VIEWER_X + cos(a) * r
            val z = VIEWER_Z + sin(a) * r
            if (world.items.any { !it.kind.airborne && hypot(it.x - x, it.z - z) < 2.2f }) continue
            val scale = spec.third * dice.range(0.95f, 1.06f)
            val y = summitHeight(x, z, seed) - 0.50f
            val yaw = if (idx == 0) 0.55f else -2.55f
            val item = WorldItem(WorldKind.PINE, x, y, z, yaw, scale)
            val variant = idx % WorldKit.variants(WorldKind.PINE)
            Placer(Placed(item, variant, r), painter, palette, out).add(WorldKit.build(WorldKind.PINE, variant, 1))
        }
    }

    /**
     * Direction B: seats any mid-ground building (pagoda/pavilion/house) on a craggy rock peak plunging into the
     * sunken sea of clouds so it never appears to float above the clouds.
     */
    private fun addBuildingIslets(
        world: WorldLayout,
        painter: Painter,
        palette: MoodPalette,
        out: Batches,
        cancel: CancelCheck,
    ) {
        for ((idx, raw) in world.items.withIndex()) {
            if (raw.kind !in BUILDINGS) continue
            cancel.check()
            val item = adjustItem(raw, AirSample.PEAK_ABOVE_CLOUDS)
            val dViewer = hypot(item.x - VIEWER_X, item.z - VIEWER_Z)
            if (dViewer < 5.0f) continue
            val rockScale = (item.reach * 1.15f).coerceIn(2.6f, 5.2f)
            val islet = WorldItem(WorldKind.ROCK, item.x, item.y - rockScale * 0.72f, item.z, idx * 1.7f, rockScale)
            val variant = idx % WorldKit.variants(WorldKind.ROCK)
            Placer(Placed(islet, variant, dViewer), painter, palette, out).add(WorldKit.build(WorldKind.ROCK, variant, 2))
        }
    }

    /**
     * Builds slow-drifting thin mist ribbon data fed to the SDK's `ParticleComponent` via [PetalEmitter.enqueueMist].
     */
    private fun buildMistDrift(palette: MoodPalette, sample: AirSample): PetalFall {
        val tone = Painter.rgb(palette.tone)
        val paper = Painter.rgb(palette.paper)
        val top = Painter.rgb(palette.top)
        val pale = FloatArray(3) { Painter.mix(paper[it], 1f, 0.82f) * tone[it] }
        val cool = FloatArray(3) { Painter.mix(top[it], paper[it], 0.58f) * tone[it] }
        fun rgbHex(c: FloatArray) = (0..2).fold(0) { acc, k -> (acc shl 8) or (c[k].coerceIn(0f, 1f) * 255f + 0.5f).toInt() }

        val hw = 0.90f
        val hh = 0.14f
        val pos = floatArrayOf(
            -hw, 0f, 0f,
            0f, hh, 0f,
            hw, 0f, 0f,
            0f, -hh, 0f,
        )
        val uv = floatArrayOf(0f, 0.5f, 0.5f, 1f, 1f, 0.5f, 0.5f, 0f)
        val col = floatArrayOf(
            1f, 1f, 1f, 0.04f,
            1f, 1f, 1f, 0.36f,
            1f, 1f, 1f, 0.04f,
            1f, 1f, 1f, 0.24f,
        )
        val inkPaper = Painter.rgb(palette.inkPaper)
        val ink = floatArrayOf(
            inkPaper[0], inkPaper[1], inkPaper[2], 0.04f,
            inkPaper[0], inkPaper[1], inkPaper[2], 0.28f,
            inkPaper[0], inkPaper[1], inkPaper[2], 0.04f,
            inkPaper[0], inkPaper[1], inkPaper[2], 0.20f,
        )
        val batch = PaintedBatch(
            texture = PaintTexture.GRAIN,
            layer = PaintLayer.NEAR,
            positions = pos,
            uvs = uv,
            colors = col,
            inkColors = ink,
            indices = intArrayOf(0, 1, 2, 0, 2, 3),
            transparent = true,
            twoSided = true,
        )
        val boxY = if (sample == AirSample.SEA_OF_CLOUDS) 0.72f else -0.92f
        return PetalFall(
            petal = batch,
            colors = intArrayOf(rgbHex(pale), rgbHex(cool)),
            x = 0f,
            y = boxY,
            z = -1.5f,
            width = 18f,
            height = 1.4f,
            depth = 14f,
        )
    }
}
