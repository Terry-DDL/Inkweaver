package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Seeded desert stratified sandstone formations (IW-67): Danxia/Yardang rock towers, carved natural
 * arches, layered mesas, and wind-undercut spires with distinct geological strata and ink chisel strokes.
 */
internal object DesertRock {
    private const val TURN = 2f * PI.toFloat()

    // Silk-Road / Dunhuang mineral palette: cream sandstone, mineral ochre, terracotta, deep umber seams, cool slate shadow.
    private val SAND_FOOT = Painter.rgb(0xead9b4)
    private val CREAM_STONE = Painter.rgb(0xe8cfa0)
    private val OCHRE_BAND = Painter.rgb(0xd49c56)
    private val TERRACOTTA = Painter.rgb(0xb45e3c)
    private val UMBER_SEAM = Painter.rgb(0x5e3728)
    private val COOL_UNDERCUT = Painter.rgb(0x6d6c72)

    enum class Character { ARCH, TOWERS, STRATA_MESA, LEANING_SPIRE }

    /**
     * Near/mid desert landmark (`WorldKind.MOUNTAIN` in desert habitat), normalized to height ~1 at scale 1
     * and radius <= 1.25f. Scale is height in metres (e.g. 14 m).
     */
    fun mountain(b: ItemBuilder, variant: Int, seed: Long) = with(b) {
        val d = Dice(abs((seed * 6364136223846793005L + variant * 1337L + 701L) % 2_000_000_000L) + 19L)
        val character = Character.entries[Math.floorMod(variant, Character.entries.size)]
        val yaw = d.range(-0.38f, 0.38f)
        val side = if ((Math.floorMod(seed + variant, 2L)) == 0L) 1f else -1f
        val cy = cos(yaw); val sy = sin(yaw)
        fun rotX(lx: Float, lz: Float) = lx * cy + lz * sy
        fun rotZ(lx: Float, lz: Float) = -lx * sy + lz * cy

        val strataCount = d.range(6.5f, 9.5f)
        val strataPhase = d.range(0f, TURN)

        solid(dark = 0.02f, line = pick(0.58f, 0.50f, 0.40f, 0f)) {
            when (character) {
                Character.ARCH -> {
                    // Great stratified sandstone arch bridging two stepped piers + flanking sentinel tower.
                    val span = d.range(0.54f, 0.64f)
                    val archH = d.range(0.92f, 1.02f)
                    val ctrl = floatArrayOf(
                        rotX(-span * 1.00f, 0.04f), 0.14f, rotZ(-span * 1.00f, 0.04f),
                        rotX(-span * 0.96f, 0.03f), archH * 0.34f, rotZ(-span * 0.96f, 0.03f),
                        rotX(-span * 0.84f, 0.01f), archH * 0.66f, rotZ(-span * 0.84f, 0.01f),
                        rotX(-span * 0.44f, -0.04f), archH * 0.95f, rotZ(-span * 0.44f, -0.04f),
                        rotX(side * 0.06f, -0.05f), archH, rotZ(side * 0.06f, -0.05f),
                        rotX(span * 0.48f, -0.02f), archH * 0.91f, rotZ(span * 0.48f, -0.02f),
                        rotX(span * 0.82f, 0.04f), archH * 0.56f, rotZ(span * 0.82f, 0.04f),
                        rotX(span * 0.94f, 0.06f), archH * 0.28f, rotZ(span * 0.94f, 0.06f),
                        rotX(span * 0.96f, 0.06f), 0.14f, rotZ(span * 0.96f, 0.06f),
                    )
                    val first = vertexCount
                    tube(ctrl, pick(22, 15, 10, 7), pick(12, 9, 7, 5)) { t ->
                        val hEst = sin(t * PI.toFloat()).coerceAtLeast(0f) * archH
                        paintStrataColor(hEst, strataCount, strataPhase, seed)
                        val mid = sin(t * PI.toFloat()).coerceAtLeast(0f)
                        val foot = (1f - mid).pow(1.5f) * 0.12f
                        val cap = 0.032f * strataStep(hEst * strataCount * TURN + strataPhase)
                        (0.20f + foot - 0.06f * mid + cap).coerceAtLeast(0.11f)
                    }
                    // Grounded stratified talus pedestals enclosing both arch feet cleanly at y = 0.
                    addStratifiedTower(
                        rotX(-span * 0.98f, 0.04f), rotZ(-span * 0.98f, 0.04f),
                        height = 0.34f, rBase = 0.44f, rTop = 0.28f,
                        undercut = 0.05f, leanX = 0f, leanZ = 0f,
                        rings = pick(7, 5, 4, 3), sides = pick(12, 9, 7, 5),
                        strataCount = strataCount, strataPhase = strataPhase, seed = seed + 11L,
                    )
                    addStratifiedTower(
                        rotX(span * 0.94f, 0.06f), rotZ(span * 0.94f, 0.06f),
                        height = 0.32f, rBase = 0.42f, rTop = 0.26f,
                        undercut = 0.05f, leanX = 0f, leanZ = 0f,
                        rings = pick(7, 5, 4, 3), sides = pick(12, 9, 7, 5),
                        strataCount = strataCount, strataPhase = strataPhase, seed = seed + 19L,
                    )
                    // Flanking stratified tower rising beside the thicker pier.
                    addStratifiedTower(
                        rotX(-side * (span + 0.22f), 0.18f), rotZ(-side * (span + 0.22f), 0.18f),
                        height = d.range(0.68f, 0.84f), rBase = 0.30f, rTop = 0.21f,
                        undercut = 0.22f, leanX = side * 0.04f, leanZ = 0f,
                        rings = pick(13, 9, 6, 5), sides = pick(16, 12, 9, 6),
                        strataCount = strataCount, strataPhase = strataPhase + 0.5f, seed = seed + 31L,
                    )
                    if (level < 3) {
                        addStratifiedTower(
                            rotX(side * (span + 0.22f), -0.16f), rotZ(side * (span + 0.22f), -0.16f),
                            height = d.range(0.42f, 0.56f), rBase = 0.26f, rTop = 0.18f,
                            undercut = 0.16f, leanX = -side * 0.03f, leanZ = 0.02f,
                            rings = pick(10, 7, 5, 4), sides = pick(12, 9, 7, 5),
                            strataCount = strataCount, strataPhase = strataPhase + 1.1f, seed = seed + 67L,
                        )
                    }
                    sculptStrataRelief(first, strataCount, strataPhase, rough = 0.046f, seed = seed, maxReach = 1.24f)
                }

                Character.TOWERS -> {
                    // Cluster of 3-4 monumental wind-carved Yardang sandstone towers of staggered heights.
                    val first = vertexCount
                    addStratifiedTower(
                        rotX(-side * 0.16f, -0.06f), rotZ(-side * 0.16f, -0.06f),
                        height = 1.0f, rBase = 0.38f, rTop = 0.20f,
                        undercut = 0.34f, leanX = side * 0.05f, leanZ = -0.03f,
                        rings = pick(16, 11, 8, 5), sides = pick(18, 14, 10, 7),
                        strataCount = strataCount, strataPhase = strataPhase, seed = seed,
                    )
                    addStratifiedTower(
                        rotX(side * 0.44f, 0.10f), rotZ(side * 0.44f, 0.10f),
                        height = d.range(0.72f, 0.86f), rBase = 0.30f, rTop = 0.16f,
                        undercut = 0.38f, leanX = -side * 0.04f, leanZ = 0.04f,
                        rings = pick(14, 10, 7, 5), sides = pick(16, 12, 9, 6),
                        strataCount = strataCount * 1.05f, strataPhase = strataPhase + 0.7f, seed = seed + 41L,
                    )
                    addStratifiedTower(
                        rotX(-side * 0.58f, 0.18f), rotZ(-side * 0.58f, 0.18f),
                        height = d.range(0.50f, 0.64f), rBase = 0.28f, rTop = 0.16f,
                        undercut = 0.26f, leanX = side * 0.03f, leanZ = 0.02f,
                        rings = pick(11, 8, 6, 4), sides = pick(14, 10, 8, 6),
                        strataCount = strataCount, strataPhase = strataPhase + 1.4f, seed = seed + 83L,
                    )
                    if (level < 3) {
                        addStratifiedTower(
                            rotX(side * 0.12f, 0.42f), rotZ(side * 0.12f, 0.42f),
                            height = d.range(0.36f, 0.48f), rBase = 0.26f, rTop = 0.14f,
                            undercut = 0.22f, leanX = 0f, leanZ = 0.03f,
                            rings = pick(9, 7, 5, 4), sides = pick(12, 9, 7, 5),
                            strataCount = strataCount, strataPhase = strataPhase + 2.1f, seed = seed + 127L,
                        )
                    }
                    sculptStrataRelief(first, strataCount, strataPhase, rough = 0.038f, seed = seed, maxReach = 1.24f)
                }

                Character.STRATA_MESA -> {
                    // Broad layered Danxia mesa-butte with stepped strata cliffs + carved side arch buttress.
                    val first = vertexCount
                    addStratifiedTower(
                        rotX(-side * 0.10f, -0.05f), rotZ(-side * 0.10f, -0.05f),
                        height = 1.0f, rBase = 0.78f, rTop = 0.54f,
                        undercut = 0.14f, leanX = side * 0.04f, leanZ = 0f,
                        rings = pick(16, 11, 8, 5), sides = pick(24, 18, 12, 8),
                        strataCount = strataCount * 1.15f, strataPhase = strataPhase, seed = seed,
                        aspectZ = 0.64f,
                    )
                    // Carved side window arch stepping down off the mesa flank.
                    val archCtrl = floatArrayOf(
                        rotX(side * 0.34f, 0.08f), 0.66f, rotZ(side * 0.34f, 0.08f),
                        rotX(side * 0.64f, 0.12f), 0.60f, rotZ(side * 0.64f, 0.12f),
                        rotX(side * 0.84f, 0.16f), 0.34f, rotZ(side * 0.84f, 0.16f),
                        rotX(side * 0.88f, 0.18f), 0.14f, rotZ(side * 0.88f, 0.18f),
                    )
                    tube(archCtrl, pick(14, 10, 7, 5), pick(10, 8, 6, 5)) { t ->
                        paintStrataColor((1f - t) * 0.66f, strataCount, strataPhase, seed + 17L)
                        0.15f + 0.07f * t
                    }
                    addStratifiedTower(
                        rotX(side * 0.88f, 0.18f), rotZ(side * 0.88f, 0.18f),
                        height = 0.28f, rBase = 0.32f, rTop = 0.22f,
                        undercut = 0.05f, leanX = 0f, leanZ = 0f,
                        rings = pick(5, 4, 3, 3), sides = pick(10, 8, 6, 5),
                        strataCount = strataCount, strataPhase = strataPhase, seed = seed + 29L,
                    )
                    if (level < 3) {
                        addStratifiedTower(
                            rotX(-side * 0.68f, 0.22f), rotZ(-side * 0.68f, 0.22f),
                            height = d.range(0.46f, 0.60f), rBase = 0.30f, rTop = 0.20f,
                            undercut = 0.20f, leanX = -side * 0.03f, leanZ = 0f,
                            rings = pick(10, 7, 5, 4), sides = pick(14, 10, 8, 6),
                            strataCount = strataCount, strataPhase = strataPhase + 0.9f, seed = seed + 53L,
                        )
                    }
                    sculptStrataRelief(first, strataCount, strataPhase, rough = 0.042f, seed = seed, maxReach = 1.24f)
                }

                Character.LEANING_SPIRE -> {
                    // Wind-sculpted overhanging hoodoo spire + lower arched shoulder rock.
                    val first = vertexCount
                    addStratifiedTower(
                        rotX(-side * 0.12f, -0.04f), rotZ(-side * 0.12f, -0.04f),
                        height = 1.0f, rBase = 0.44f, rTop = 0.32f,
                        undercut = 0.42f, leanX = side * 0.24f, leanZ = -0.04f,
                        rings = pick(16, 11, 8, 5), sides = pick(18, 14, 10, 7),
                        strataCount = strataCount, strataPhase = strataPhase, seed = seed,
                        aspectZ = 0.78f,
                    )
                    val spurCtrl = floatArrayOf(
                        rotX(side * 0.18f, 0.12f), 0.48f, rotZ(side * 0.18f, 0.12f),
                        rotX(side * 0.56f, 0.14f), 0.44f, rotZ(side * 0.56f, 0.14f),
                        rotX(side * 0.76f, 0.12f), 0.26f, rotZ(side * 0.76f, 0.12f),
                        rotX(side * 0.82f, 0.10f), 0.14f, rotZ(side * 0.82f, 0.10f),
                    )
                    tube(spurCtrl, pick(12, 9, 6, 4), pick(9, 7, 6, 4)) { t ->
                        paintStrataColor((1f - t) * 0.48f, strataCount, strataPhase, seed + 23L)
                        0.15f + 0.07f * t
                    }
                    addStratifiedTower(
                        rotX(side * 0.82f, 0.10f), rotZ(side * 0.82f, 0.10f),
                        height = 0.26f, rBase = 0.30f, rTop = 0.20f,
                        undercut = 0.05f, leanX = 0f, leanZ = 0f,
                        rings = pick(5, 4, 3, 3), sides = pick(10, 8, 6, 5),
                        strataCount = strataCount, strataPhase = strataPhase, seed = seed + 39L,
                    )
                    if (level < 3) {
                        addStratifiedTower(
                            rotX(-side * 0.60f, 0.20f), rotZ(-side * 0.60f, 0.20f),
                            height = d.range(0.54f, 0.68f), rBase = 0.32f, rTop = 0.21f,
                            undercut = 0.28f, leanX = -side * 0.08f, leanZ = 0.02f,
                            rings = pick(11, 8, 6, 4), sides = pick(14, 10, 8, 6),
                            strataCount = strataCount, strataPhase = strataPhase + 1.3f, seed = seed + 71L,
                        )
                    }
                    sculptStrataRelief(first, strataCount, strataPhase, rough = 0.044f, seed = seed, maxReach = 1.24f)
                }
            }
        }
    }

    /**
     * Near desert rock (`WorldKind.ROCK` in desert habitat, reach <= 2.2f, height >= 0.5f):
     * variant 0 = natural sandstone mini-arch, variant 1 = twin stratified hoodoo towers,
     * variant 2 = stratified Danxia slab outcrop with undercut ledges.
     */
    fun rock(b: ItemBuilder, variant: Int, seed: Long) = with(b) {
        val d = Dice(abs((seed * 2654435761L + variant * 911L + 313L) % 2_000_000_000L) + 13L)
        val yaw = d.range(-0.45f, 0.45f)
        val cy = cos(yaw); val sy = sin(yaw)
        fun rotX(lx: Float, lz: Float) = lx * cy + lz * sy
        fun rotZ(lx: Float, lz: Float) = -lx * sy + lz * cy
        val strataCount = d.range(5.5f, 8.0f)
        val strataPhase = d.range(0f, TURN)

        solid(dark = 0.04f, line = pick(0.62f, 0.52f, 0.42f, 0f)) {
            val first = vertexCount
            when (variant % 3) {
                0 -> {
                    // Carved stratified desert sandstone arch with open window.
                    val span = d.range(0.92f, 1.12f)
                    val h = d.range(1.25f, 1.55f)
                    val ctrl = floatArrayOf(
                        rotX(-span * 0.96f, 0.05f), 0.24f, rotZ(-span * 0.96f, 0.05f),
                        rotX(-span * 0.92f, 0.02f), h * 0.36f, rotZ(-span * 0.92f, 0.02f),
                        rotX(-span * 0.82f, -0.02f), h * 0.64f, rotZ(-span * 0.82f, -0.02f),
                        rotX(-span * 0.44f, 0.04f), h * 0.94f, rotZ(-span * 0.44f, 0.04f),
                        rotX(0.08f, 0f), h, rotZ(0.08f, 0f),
                        rotX(span * 0.50f, -0.04f), h * 0.88f, rotZ(span * 0.50f, -0.04f),
                        rotX(span * 0.82f, 0.04f), h * 0.52f, rotZ(span * 0.82f, 0.04f),
                        rotX(span * 0.90f, 0.06f), h * 0.30f, rotZ(span * 0.90f, 0.06f),
                        rotX(span * 0.92f, 0.06f), 0.24f, rotZ(span * 0.92f, 0.06f),
                    )
                    tube(ctrl, pick(18, 12, 8, 6), pick(10, 8, 6, 5)) { t ->
                        val hNorm = sin(t * PI.toFloat()).coerceAtLeast(0f)
                        paintStrataColor(hNorm, strataCount, strataPhase, seed)
                        val foot = (1f - hNorm).pow(1.4f) * 0.14f
                        (0.28f + foot - 0.08f * hNorm + 0.032f * strataStep(hNorm * strataCount * TURN)).coerceAtLeast(0.15f)
                    }
                    addStratifiedTower(
                        rotX(-span * 0.95f, 0.05f), rotZ(-span * 0.95f, 0.05f),
                        height = h * 0.40f, rBase = 0.56f, rTop = 0.38f,
                        undercut = 0.05f, leanX = 0f, leanZ = 0f,
                        rings = pick(6, 5, 4, 3), sides = pick(10, 8, 6, 5),
                        strataCount = strataCount, strataPhase = strataPhase, seed = seed + 13L,
                    )
                    addStratifiedTower(
                        rotX(span * 0.91f, 0.06f), rotZ(span * 0.91f, 0.06f),
                        height = h * 0.36f, rBase = 0.52f, rTop = 0.36f,
                        undercut = 0.05f, leanX = 0f, leanZ = 0f,
                        rings = pick(6, 5, 4, 3), sides = pick(10, 8, 6, 5),
                        strataCount = strataCount, strataPhase = strataPhase, seed = seed + 29L,
                    )
                    if (level < 3) {
                        addStratifiedTower(
                            rotX(-span * 0.85f, 0.48f), rotZ(-span * 0.85f, 0.48f),
                            height = h * 0.55f, rBase = 0.42f, rTop = 0.28f,
                            undercut = 0.20f, leanX = 0.05f, leanZ = 0f,
                            rings = pick(9, 7, 5, 4), sides = pick(12, 9, 7, 5),
                            strataCount = strataCount, strataPhase = strataPhase + 0.6f, seed = seed + 17L,
                        )
                    }
                }
                1 -> {
                    // Twin wind-carved stratified sandstone towers / hoodoos.
                    val h1 = d.range(1.45f, 1.85f)
                    val h2 = h1 * d.range(0.58f, 0.76f)
                    addStratifiedTower(
                        rotX(-0.36f, -0.06f), rotZ(-0.36f, -0.06f),
                        height = h1, rBase = 0.56f, rTop = 0.32f,
                        undercut = 0.36f, leanX = 0.10f, leanZ = -0.04f,
                        rings = pick(14, 10, 7, 5), sides = pick(16, 12, 9, 6),
                        strataCount = strataCount, strataPhase = strataPhase, seed = seed,
                    )
                    addStratifiedTower(
                        rotX(0.58f, 0.16f), rotZ(0.58f, 0.16f),
                        height = h2, rBase = 0.46f, rTop = 0.26f,
                        undercut = 0.30f, leanX = -0.08f, leanZ = 0.05f,
                        rings = pick(11, 8, 6, 4), sides = pick(14, 10, 8, 6),
                        strataCount = strataCount, strataPhase = strataPhase + 0.8f, seed = seed + 37L,
                    )
                }
                else -> {
                    // Layered overhanging Danxia cliff slab with deep horizontal strata shelves.
                    val h = d.range(1.05f, 1.40f)
                    addStratifiedTower(
                        0f, 0f,
                        height = h, rBase = 1.05f, rTop = 0.72f,
                        undercut = 0.26f, leanX = 0.18f, leanZ = 0.04f,
                        rings = pick(14, 10, 7, 5), sides = pick(20, 14, 10, 7),
                        strataCount = strataCount * 1.1f, strataPhase = strataPhase, seed = seed,
                        aspectZ = 0.62f,
                    )
                }
            }
            sculptStrataRelief(first, strataCount, strataPhase, rough = 0.060f, seed = seed, maxReach = 2.12f)
        }
    }

    /** Asymmetric stepped strata waveform: sharp hard caprock ledges over softer undercut seams. */
    private fun strataStep(phaseRad: Float): Float =
        (sin(phaseRad) + 0.38f * sin(phaseRad * 2f - 0.6f) + 0.16f * sin(phaseRad * 3f - 1.1f)) / 1.35f

    /**
     * A closed outward-facing stratified sandstone tower / hoodoo / mesa built via [lathe] with
     * wind-carved undercut neck, flat wind-sheared mesa crown, protruding hard caprock strata ledges,
     * and geological colour bands.
     */
    private fun MeshBuffer.addStratifiedTower(
        cx: Float, cz: Float, height: Float, rBase: Float, rTop: Float,
        undercut: Float, leanX: Float, leanZ: Float,
        rings: Int, sides: Int, strataCount: Float, strataPhase: Float, seed: Long,
        aspectZ: Float = 0.88f,
    ) {
        val sOff = (seed % 997L).toFloat() * 0.17f
        val topTiltX = (((seed * 31L) % 100L) / 100f - 0.5f) * 0.11f * height
        val topTiltZ = (((seed * 53L) % 100L) / 100f - 0.5f) * 0.07f * height
        val total = rings + 2 // ring 0 = flat mesa top center, 1..rings = stepped body, rings+1 = flat base at y=0
        lathe(total, sides, { n, _ ->
            val hFrac = when (n) {
                0 -> 1f
                total - 1 -> 0f
                else -> (1f - (n - 1).toFloat() / (rings - 1)).coerceIn(0f, 1f)
            }
            paintStrataColor(hFrac, strataCount, strataPhase, seed)
        }) { n, a ->
            when (n) {
                0 -> {
                    val tx = cx + leanX
                    val tz = cz + leanZ
                    floatArrayOf(tx, height, tz)
                }
                total - 1 -> floatArrayOf(cx, 0f, cz)
                else -> {
                    val u = (n - 1).toFloat() / (rings - 1) // 0 = mesa cap rim, 1 = sand foot at y=0
                    val hFrac = 1f - u
                    val ca = cos(a); val sa = sin(a)
                    // Flat wind-sheared caprock rim that tilts slightly like natural dipping strata, grounded cleanly at y=0.
                    val tilt = (ca * topTiltX - sa * topTiltZ) * hFrac.pow(2f)
                    val y = (height * hFrac + tilt).coerceAtLeast(0f)
                    // Wind-eroded undercut waist around mid-height + crisp stepped caprock & flared sand apron.
                    val waist = 1f - undercut * sin(u * PI.toFloat()).coerceAtLeast(0f).pow(1.55f)
                    val strataWave = strataStep(hFrac * strataCount * TURN + strataPhase)
                    val ledge = 1f + 0.12f * strataWave * Painter.step(0.02f, 0.12f, u) * Painter.step(1f, 0.86f, u)
                    // Angular faceted vertical cleavage planes rather than round turned pottery.
                    val angular = 0.80f + 0.34f * Noise.ridged(ca * 2.4f + sOff, sa * 2.4f + hFrac * 1.1f, (seed % 5000L).toInt(), 2)
                    val apron = 1f + 0.24f * Painter.step(0.76f, 1f, u)
                    val baseR = Painter.mix(rTop, rBase, u.pow(1.08f))
                    val r = baseR * waist * ledge * angular * apron
                    val sx = leanX * hFrac.pow(1.3f)
                    val sz = leanZ * hFrac.pow(1.3f)
                    floatArrayOf(cx + sx + ca * r, y, cz + sz - sa * r * aspectZ)
                }
            }
        }
    }

    /** Paints warm alternating geological sandstone strata + pale wind-blown sand foot. */
    private fun MeshBuffer.paintStrataColor(hFrac: Float, strataCount: Float, phase: Float, seed: Long) {
        val h = hFrac.coerceIn(0f, 1f)
        val band = strataStep(h * strataCount * TURN + phase)
        val fine = sin(h * strataCount * 2.3f * TURN + phase * 1.7f + (seed % 19L))
        val footSand = Painter.step(0.24f, 0.01f, h)
        val seam = Painter.step(-0.30f, -0.82f, band + fine * 0.22f)
        val terra = Painter.step(-0.15f, 0.55f, sin(h * strataCount * 0.65f * TURN + phase * 0.5f))
        val capCream = Painter.step(0.50f, 0.90f, band)

        fun ch(k: Int): Float {
            var c = Painter.mix(OCHRE_BAND[k], TERRACOTTA[k], terra * 0.68f)
            c = Painter.mix(c, CREAM_STONE[k], capCream * 0.62f)
            c = Painter.mix(c, COOL_UNDERCUT[k], seam * 0.24f)
            c = Painter.mix(c, UMBER_SEAM[k], seam * 0.60f)
            c = Painter.mix(c, SAND_FOOT[k], footSand * 0.90f)
            return c.coerceIn(0f, 1f)
        }
        color(ch(0), ch(1), ch(2))
    }

    /** Adds horizontal chiseled strata step-relief, flattens base at y >= 0, and clamps within [maxReach]. */
    private fun MeshBuffer.sculptStrataRelief(
        first: Int, strataCount: Float, phase: Float, rough: Float, seed: Long, maxReach: Float,
    ) {
        val p = positions.data
        val sOff = (seed % 997L).toFloat() * 0.11f
        for (k in first * 3 until vertexCount * 3 step 3) {
            var x = p[k]; var y = p[k + 1]; var z = p[k + 2]
            if (y <= 0.002f) {
                p[k + 1] = 0f
            } else {
                val n = Noise.value(x * 3.2f + sOff, y * 5.0f, z * 3.2f) - 0.5f
                val strata = strataStep(y * strataCount * TURN + phase + n * 0.7f)
                val stepOut = strata * rough * 0.60f
                val len = max(sqrt(x * x + z * z), 1e-4f)
                x += (x / len) * stepOut + n * rough * 0.55f
                z += (z / len) * stepOut + (Noise.value(x * 3.2f + 9f, y * 5.0f, z * 3.2f) - 0.5f) * rough * 0.55f
            }
            val r2 = x * x + z * z
            if (r2 > maxReach * maxReach) {
                val s = maxReach / sqrt(r2)
                x *= s; z *= s
            }
            p[k] = x; p[k + 1] = y.coerceAtLeast(0f); p[k + 2] = z
        }
    }
}
