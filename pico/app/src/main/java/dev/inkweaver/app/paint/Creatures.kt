package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer

/** Crane, butterfly, dragonfly and songbird, facing +z around their own origin. Wings bend in 3D and take PlacePlan light. */
internal object Creatures {
    private const val WHITE = 0xf6f1e4
    private const val IVORY = 0xe8e1d2
    private const val BLACK = 0x22252b
    private const val SLATE = 0x353b45

    /**
     * Red-crowned crane in calm gliding flight: streamlined teardrop body with black tertial bustle,
     * graceful S-arched neck, crimson crown, trailing legs, and cambered gull-bent wings with splayed dark primaries.
     */
    fun crane(b: ItemBuilder) = with(b) {
        val bodySides = pick(6, 5, 4, 3)
        solid(dark = -0.08f, line = 0f) {
            // Streamlined gliding torso (+z chest to -z black tertial tail bustle).
            val body = arrayOf(
                floatArrayOf(0f, 0.032f, 0.25f, 0f, 0f, 0f),
                floatArrayOf(0f, 0.030f, 0.14f, 0.068f, 0.056f, 0.062f),
                floatArrayOf(0f, 0.018f, -0.02f, 0.078f, 0.060f, 0.062f),
                floatArrayOf(0f, 0.008f, -0.17f, 0.058f, 0.044f, 0.040f),
                floatArrayOf(0f, 0.010f, -0.29f, 0.038f, 0.024f, 0.018f),
                floatArrayOf(0f, 0.016f, -0.37f, 0f, 0f, 0f),
            )
            loftAlongZ(body, bodySides) { n, up, _ ->
                when {
                    n >= 4 -> color(BLACK)
                    n == 3 && up > 0.1f -> color(SLATE)
                    up > 0.2f -> color(WHITE)
                    else -> color(IVORY)
                }
            }
            // Graceful S-curved neck flowing out of the chest, dipping slightly and lifting into the head.
            tube(
                floatArrayOf(0f, 0.032f, 0.21f, 0f, 0.018f, 0.36f, 0f, 0.056f, 0.50f, 0f, 0.076f, 0.62f),
                pick(4, 3, 2, 2),
                pick(4, 4, 3, 3),
            ) { t ->
                color(if (t < 0.22f) WHITE else if (t < 0.72f) BLACK else WHITE)
                0.030f - 0.014f * t
            }
            // Head, crimson crown and slender tapered bill.
            color(WHITE); ball(0f, 0.080f, 0.64f, 0.024f, 0.021f, 0.034f, pick(3, 2, 2, 2), 4)
            if (level < 3) {
                color(0xcf3a26); ball(0f, 0.098f, 0.646f, 0.015f, 0.010f, 0.020f, 2, 4)
            }
            color(0x7c6b3a); tube(floatArrayOf(0f, 0.078f, 0.662f, 0f, 0.071f, 0.785f), 1, 3) { 0.0085f * (1.1f - it) }
            // Tucked long trailing legs (slender 6-tri spindles keep silhouette crisp at 10 m).
            color(BLACK)
            for (x in floatArrayOf(-0.020f, 0.020f)) spindle(x, -0.004f, -0.24f, x * 1.15f, -0.028f, -0.71f, 0.0075f, 0.35f)
            // Subtle curved black tail bustle fan behind the rump.
            for (side in floatArrayOf(1f, -1f)) {
                val tx = floatArrayOf(0.012f, 0.068f)
                val ty = floatArrayOf(0.016f, 0.022f)
                val tf = floatArrayOf(-0.24f, -0.32f)
                val tb = floatArrayOf(-0.37f, -0.43f)
                curvedWing(side, tx, ty, tf, tb, floatArrayOf(0.004f, 0f), intArrayOf(BLACK), intArrayOf(SLATE))
            }
            // Cambered gull-arched wings: rise cleanly to the wrist, sweep back and bend softly toward dark splayed primaries.
            val fine = level < 2
            val wx = if (fine) floatArrayOf(0.04f, 0.25f, 0.48f, 0.69f, 0.83f) else floatArrayOf(0.04f, 0.32f, 0.60f, 0.82f)
            val wy = if (fine) floatArrayOf(0.035f, 0.145f, 0.205f, 0.155f, 0.088f) else floatArrayOf(0.035f, 0.175f, 0.180f, 0.092f)
            val wf = if (fine) floatArrayOf(0.18f, 0.235f, 0.195f, 0.085f, -0.045f) else floatArrayOf(0.18f, 0.225f, 0.125f, -0.040f)
            val wb = if (fine) floatArrayOf(-0.14f, -0.165f, -0.185f, -0.195f, -0.175f) else floatArrayOf(-0.14f, -0.170f, -0.190f, -0.175f)
            val wc = if (fine) floatArrayOf(0.032f, 0.044f, 0.038f, 0.020f, 0.006f) else floatArrayOf(0.032f, 0.042f, 0.024f, 0.006f)
            val fTint = if (fine) intArrayOf(WHITE, WHITE, WHITE, WHITE, IVORY) else intArrayOf(WHITE, WHITE, WHITE, IVORY)
            val mTint = if (fine) intArrayOf(WHITE, WHITE, WHITE, IVORY, BLACK) else intArrayOf(WHITE, WHITE, IVORY, BLACK)
            val mdTint = if (fine) intArrayOf(SLATE, BLACK, BLACK, BLACK, BLACK) else intArrayOf(SLATE, BLACK, BLACK, BLACK)
            val bTint = if (fine) intArrayOf(BLACK, BLACK, BLACK, BLACK, BLACK) else intArrayOf(BLACK, BLACK, BLACK, BLACK)
            for (side in floatArrayOf(1f, -1f)) {
                curvedWing(side, wx, wy, wf, wb, wc, fTint, bTint, midTint = mTint, midRatio = 0.48f, midDarkTint = mdTint)
                if (level < 3) cranePrimaries(side)
            }
        }
    }

    /** Three splayed dark primary flight-feather fingers curving outward and slightly upward at the crane wingtip. */
    private fun MeshBuffer.cranePrimaries(side: Float) {
        val tips = arrayOf(
            // rootX, rootY, rootZ0, rootZ1, tipX, tipY, tipZ
            floatArrayOf(0.74f, 0.130f, 0.015f, -0.055f, 0.855f, 0.105f, -0.045f),
            floatArrayOf(0.76f, 0.118f, -0.050f, -0.120f, 0.848f, 0.094f, -0.125f),
            floatArrayOf(0.74f, 0.112f, -0.115f, -0.178f, 0.815f, 0.088f, -0.205f),
        )
        for (p in tips) {
            color(BLACK)
            val a = vertex(p[0] * side, p[1], p[2])
            val b = vertex(p[0] * side, p[1] - 0.004f, p[3])
            color(SLATE)
            val c = vertex(p[4] * side, p[5], p[6])
            if (side > 0f) triangle(a, c, b) else triangle(a, b, c)
        }
    }

    /**
     * Butterfly with gently arching, bending forewings and scalloped hindwings (24 tris total, same as baseline).
     * Wings rise from the slender spindle body and bend softly outward/downward toward warm cinnabar-gold tips.
     */
    fun butterfly(b: ItemBuilder) = with(b) {
        solid(dark = 0.08f, line = 0f) {
            // 6-triangle slender closed spindle body (saves 6 tris vs capped tube so all 4 wings can bend in 3D).
            color(BLACK)
            spindle(0f, 0.002f, 0.036f, 0f, -0.002f, -0.040f, 0.0055f, 0.36f)
            val fx = floatArrayOf(0.005f, 0.050f, 0.096f)
            val fy = floatArrayOf(0.003f, 0.036f, 0.034f)
            val ff = floatArrayOf(0.022f, 0.056f, 0.042f)
            val fb = floatArrayOf(-0.004f, -0.006f, -0.012f)
            val fc = floatArrayOf(0.002f, 0.008f, 0.002f)

            val hx = floatArrayOf(0.004f, 0.042f, 0.072f)
            val hy = floatArrayOf(0.002f, 0.022f, 0.014f)
            val hf = floatArrayOf(0.002f, -0.008f, -0.028f)
            val hb = floatArrayOf(-0.022f, -0.052f, -0.072f)
            val hc = floatArrayOf(0.001f, 0.005f, 0f)

            for (side in floatArrayOf(1f, -1f)) {
                curvedWing(
                    side, fx, fy, ff, fb, fc,
                    intArrayOf(BLACK, 0xd84c28, 0xc43a24),
                    intArrayOf(0x3a2420, 0xf2b952, 0xe07834),
                )
                // Soft rounded outer wingtip lobe (1 tri per forewing -> 5 tris per forewing).
                color(0xd84c28)
                val t0 = vertex(0.096f * side, 0.034f, 0.042f)
                color(0xf4c868)
                val t1 = vertex(0.108f * side, 0.026f, 0.014f)
                color(0xe07834)
                val t2 = vertex(0.096f * side, 0.034f, -0.012f)
                if (side > 0f) triangle(t0, t1, t2) else triangle(t0, t2, t1)

                curvedWing(
                    side, hx, hy, hf, hb, hc,
                    intArrayOf(BLACK, 0xf2c25c, 0xe07a34),
                    intArrayOf(0x3a2420, 0xe4883c, 0xc84628),
                )
            }
        }
    }

    /**
     * Azurite dragonfly with gently arched segmented abdomen and four slender, subtly drooping celadon wings
     * (narrow waist at the thorax widening gracefully toward softly bent tips).
     */
    fun dragonfly(b: ItemBuilder) = with(b) {
        val bodySides = pick(5, 4, 4, 4)
        solid(dark = 0.05f, line = 0f) {
            color(0x1f7f8c); ball(0f, 0.002f, 0.034f, 0.012f, 0.012f, 0.024f, 2, bodySides)
            color(0x8c2b1c); ball(0f, 0.006f, 0.064f, 0.013f, 0.011f, 0.010f, 2, pick(5, 4, 4, 3))
            // Gently arched segmented abdomen tapering to the tail.
            tube(
                floatArrayOf(0f, 0.002f, 0.018f, 0f, 0.009f, -0.045f, 0f, 0.004f, -0.105f, 0f, -0.004f, -0.136f),
                pick(4, 3, 2, 2),
                pick(4, 4, 3, 3),
            ) { t ->
                color(if ((t * 6f).toInt() % 2 == 0) 0x2a6fb4 else 0x183a58)
                0.0068f - 0.0022f * t
            }
            val fine = level < 2
            val fx = if (fine) floatArrayOf(0.010f, 0.048f, 0.098f, 0.132f) else floatArrayOf(0.010f, 0.072f, 0.130f)
            val fy = if (fine) floatArrayOf(0.008f, 0.022f, 0.024f, 0.014f) else floatArrayOf(0.008f, 0.024f, 0.014f)
            val ff = if (fine) floatArrayOf(0.044f, 0.056f, 0.060f, 0.048f) else floatArrayOf(0.044f, 0.058f, 0.048f)
            val fb = if (fine) floatArrayOf(0.034f, 0.036f, 0.036f, 0.038f) else floatArrayOf(0.034f, 0.036f, 0.038f)
            val fc = if (fine) floatArrayOf(0.001f, 0.004f, 0.004f, 0.001f) else floatArrayOf(0.001f, 0.004f, 0.001f)

            val hx = if (fine) floatArrayOf(0.010f, 0.045f, 0.090f, 0.120f) else floatArrayOf(0.010f, 0.068f, 0.118f)
            val hy = if (fine) floatArrayOf(0.006f, 0.016f, 0.015f, 0.006f) else floatArrayOf(0.006f, 0.016f, 0.006f)
            val hf = if (fine) floatArrayOf(0.028f, 0.024f, 0.014f, 0.002f) else floatArrayOf(0.028f, 0.018f, 0.002f)
            val hb = if (fine) floatArrayOf(0.018f, 0.002f, -0.010f, -0.008f) else floatArrayOf(0.018f, -0.004f, -0.008f)
            val hc = if (fine) floatArrayOf(0.001f, 0.003f, 0.003f, 0.001f) else floatArrayOf(0.001f, 0.003f, 0.001f)

            val fLead = if (fine) intArrayOf(0x3a6470, 0x9ec8c4, 0xd8eae4, 0x4a5e68) else intArrayOf(0x3a6470, 0xc4e2dc, 0x4a5e68)
            val fTrail = if (fine) intArrayOf(0xb8dcd6, 0xedf4e8, 0xf6f8ee, 0xd6e8e0) else intArrayOf(0xb8dcd6, 0xf2f6ea, 0xd6e8e0)
            for (side in floatArrayOf(1f, -1f)) {
                curvedWing(side, fx, fy, ff, fb, fc, fLead, fTrail)
                curvedWing(side, hx, hy, hf, hb, hc, fLead, fTrail)
            }
        }
    }

    /**
     * Perched songbird sitting on y = 0: sculpted teardrop chest-to-rump body, tucked head with fine curved beak,
     * cambered folded flank wings, and a gracefully fanned, tilted feather tail.
     */
    fun songbird(b: ItemBuilder) = with(b) {
        val sides = pick(8, 6, 5, 4)
        solid(dark = 0f, line = 0.5f) {
            // Unified teardrop torso leaning gently upward from rump to plump ochre breast.
            val torso = arrayOf(
                floatArrayOf(0f, 0.122f, 0.068f, 0f, 0f, 0f),
                floatArrayOf(0f, 0.106f, 0.044f, 0.044f, 0.038f, 0.044f),
                floatArrayOf(0f, 0.088f, 0.004f, 0.050f, 0.046f, 0.048f),
                floatArrayOf(0f, 0.082f, -0.042f, 0.036f, 0.034f, 0.030f),
                floatArrayOf(0f, 0.084f, -0.078f, 0.018f, 0.016f, 0.014f),
                floatArrayOf(0f, 0.088f, -0.095f, 0f, 0f, 0f),
            )
            loftAlongZ(torso, sides) { n, up, _ ->
                when {
                    up > 0.25f || n >= 4 -> color(0x2a5c9c)
                    up > -0.35f -> color(0xe08a48)
                    else -> color(0xf6e8ce)
                }
            }
            // Perched head nestled smoothly onto the chest/nape.
            ball(0f, 0.146f, 0.048f, 0.034f, 0.034f, 0.037f, pick(5, 4, 3, 2), sides) { up ->
                if (up > 0.20f) color(0x224c88) else if (up > -0.42f) color(0xf9f0de) else color(0xe08a48)
            }
        }
        solid(line = 0f) {
            // Fine slightly decurved dark beak.
            color(0x2b2522)
            tube(
                floatArrayOf(0f, 0.144f, 0.080f, 0f, 0.141f, 0.100f, 0f, 0.133f, 0.116f),
                pick(2, 2, 1, 1),
                pick(4, 3, 3, 3),
            ) { 0.0085f * (1.12f - it) }
            if (level < 2) {
                for (s in floatArrayOf(-1f, 1f)) {
                    color(0x1c1a1a); dot(s * 0.029f, 0.152f, 0.068f, 0.0062f)
                    // Slender perched tarsus + toe anchored on y = 0.
                    color(0x3a2e28)
                    spindle(s * 0.018f, 0.050f, 0.004f, s * 0.020f, 0.003f, 0.016f, 0.0048f, 0.35f)
                    spindle(s * 0.020f, 0.004f, 0.002f, s * 0.020f, 0.004f, 0.036f, 0.0035f, 0.45f)
                }
            }
            // Folded cambered flank wings hugging the body and crossing cleanly toward dark wingtips.
            val fine = level < 2
            val wx = if (fine) floatArrayOf(0.036f, 0.052f, 0.044f, 0.016f) else floatArrayOf(0.038f, 0.050f, 0.018f)
            val wy = if (fine) floatArrayOf(0.106f, 0.096f, 0.092f, 0.098f) else floatArrayOf(0.104f, 0.094f, 0.098f)
            val wf = if (fine) floatArrayOf(0.026f, 0.010f, -0.028f, -0.072f) else floatArrayOf(0.024f, -0.015f, -0.072f)
            val wb = if (fine) floatArrayOf(-0.020f, -0.052f, -0.088f, -0.108f) else floatArrayOf(-0.025f, -0.070f, -0.108f)
            val wc = if (fine) floatArrayOf(0.012f, 0.018f, 0.012f, 0.004f) else floatArrayOf(0.012f, 0.016f, 0.004f)
            val wLead = if (fine) intArrayOf(0x285694, 0x20477e, 0x1b3b6a, 0x1a2638) else intArrayOf(0x285694, 0x1e4274, 0x1a2638)
            val wBack = if (fine) intArrayOf(0x1f457a, 0x1a3864, 0x182a48, 0x18202c) else intArrayOf(0x1f457a, 0x19325a, 0x18202c)
            // Fanned, slightly lifted V-notched songbird tail (replaces old rectangular box).
            val tx = if (fine) floatArrayOf(0.003f, 0.016f, 0.032f) else floatArrayOf(0.004f, 0.030f)
            val ty = if (fine) floatArrayOf(0.090f, 0.104f, 0.114f) else floatArrayOf(0.090f, 0.112f)
            val tf = if (fine) floatArrayOf(-0.076f, -0.096f, -0.112f) else floatArrayOf(-0.076f, -0.110f)
            val tb = if (fine) floatArrayOf(-0.146f, -0.164f, -0.172f) else floatArrayOf(-0.148f, -0.170f)
            val tc = if (fine) floatArrayOf(0.002f, 0.004f, 0.002f) else floatArrayOf(0.002f, 0.003f)
            val tLead = if (fine) intArrayOf(0x1e4074, 0x244e88, 0x2c5a98) else intArrayOf(0x1e4074, 0x2a5692)
            val tBack = if (fine) intArrayOf(0x182e54, 0x1b3864, 0x22487c) else intArrayOf(0x182e54, 0x204478)
            for (side in floatArrayOf(1f, -1f)) {
                curvedWing(side, wx, wy, wf, wb, wc, wLead, wBack)
                curvedWing(side, tx, ty, tf, tb, tc, tLead, tBack)
            }
        }
    }
}
