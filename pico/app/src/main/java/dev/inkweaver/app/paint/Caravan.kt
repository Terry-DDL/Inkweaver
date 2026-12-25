package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.paint.FoliageBuilder.Companion.blend
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** What travels through the painted desert or was left behind there: camels, bundles, a fire, an old cart and banners. */
internal object Caravan {
    private const val TURN = 2 * PI.toFloat()
    private fun rgb(c: Int) = Painter.rgb(c)

    private const val FUR = 0xc89962
    private const val FUR_LIT = 0xd9b07c
    private const val FUR_BELLY = 0xa87c50
    private const val MANE = 0x7e5236

    /**
     * A Bactrian camel facing local +x: variant 0 rests calmly on the sand with folded legs;
     * variant 1 stands in a measured stride with woven Silk Road saddlecloth and cinched cargo packs.
     */
    fun camel(b: ItemBuilder, variant: Int) = with(b) {
        val lies = variant == 0
        val y = if (lies) 0.45f else 1.26f
        val bodySides = pick(12, 9, 7, 5)
        val round = pick(8, 6, 5, 4)
        solid(line = if (level < 2) 0.7f else 0f) {
            // Contoured Bactrian torso: deep chest, ribcage, slightly tucked flank, rounded haunch.
            val torso = arrayOf(
                floatArrayOf(0.72f, y + 0.04f, 0f, 0f, 0f, 0f),
                floatArrayOf(0.50f, y + 0.02f, 0f, 0.34f, 0.36f, 0.42f),
                floatArrayOf(0.16f, y + 0.04f, 0f, 0.40f, 0.39f, 0.41f),
                floatArrayOf(-0.20f, y + 0.03f, 0f, 0.37f, 0.38f, 0.34f),
                floatArrayOf(-0.52f, y + 0.03f, 0f, 0.32f, 0.36f, 0.28f),
                floatArrayOf(-0.74f, y + 0.02f, 0f, 0.22f, 0.24f, 0.20f),
                floatArrayOf(-0.84f, y + 0.01f, 0f, 0f, 0f, 0f),
            )
            loftAlongX(torso, bodySides) { _, up, _ ->
                color(if (up > 0.35f) FUR_LIT else if (up > -0.30f) FUR else FUR_BELLY)
            }
            // Twin integrated shaggy humps with organic lean (front leans gently forward, rear slightly taller).
            hump(0.28f, y + 0.24f, 0.24f, 0.22f, 0.44f, +0.055f, pick(5, 4, 4, 3), pick(10, 8, 6, 4))
            hump(-0.28f, y + 0.24f, 0.24f, 0.21f, 0.47f, -0.050f, pick(5, 4, 4, 3), pick(10, 8, 6, 4))
            // Sweeping deep U-neck rising from the chest to the poll.
            val neckTopY = if (lies) y + 0.72f else y + 0.70f
            tube(
                floatArrayOf(
                    0.54f, y - 0.04f, 0f,
                    0.88f, y - 0.14f, 0.015f,
                    1.12f, y + 0.18f, 0.03f,
                    1.12f, neckTopY, 0.04f,
                ),
                pick(9, 7, 5, 3),
                round,
            ) { t ->
                color(if (t < 0.25f) FUR_BELLY else FUR)
                0.24f - 0.125f * t
            }
            // Sculpted camel head: crown, brow ridge, slender tapered Roman nose (stays cleanly within reach 1.5 m).
            val headY = neckTopY + 0.08f
            val head = arrayOf(
                floatArrayOf(1.44f, headY - 0.06f, 0.048f, 0f, 0f, 0f),
                floatArrayOf(1.37f, headY - 0.05f, 0.046f, 0.072f, 0.072f, 0.062f),
                floatArrayOf(1.25f, headY - 0.01f, 0.044f, 0.095f, 0.110f, 0.092f),
                floatArrayOf(1.13f, headY + 0.02f, 0.042f, 0.112f, 0.128f, 0.108f),
                floatArrayOf(1.03f, headY + 0.01f, 0.040f, 0.078f, 0.088f, 0.075f),
                floatArrayOf(0.98f, headY - 0.01f, 0.038f, 0f, 0f, 0f),
            )
            loftAlongX(head, round) { n, up, _ ->
                color(if (n <= 1) 0xdcb888 else if (up > 0.55f) MANE else FUR)
            }
        }
        solid(line = if (level < 2) 0.55f else 0f) {
            val headY = (if (lies) y + 0.72f else y + 0.70f) + 0.08f
            if (level < 3) {
                // Shaggy throat ruff hugging the dip of the neck, small tucked ears, and curved tufted tail.
                color(MANE)
                tube(
                    floatArrayOf(0.78f, y - 0.24f, 0.01f, 1.02f, y - 0.12f, 0.025f, 1.20f, y + 0.20f, 0.035f, 1.19f, y + 0.54f, 0.04f),
                    pick(7, 5, 3),
                    pick(5, 4, 4),
                ) { 0.072f * (1.05f - 0.35f * it) }
                for (z in floatArrayOf(-0.065f, 0.145f)) {
                    spindle(1.06f, headY + 0.08f, z, 1.02f, headY + 0.165f, z + (if (z > 0) 0.02f else -0.02f), 0.026f, 0.45f, 4)
                }
                tube(
                    floatArrayOf(-0.78f, y + 0.06f, 0f, -0.94f, y - 0.14f, 0.04f, -0.98f, y - 0.42f, 0.07f, -0.93f, y - 0.52f, 0.08f),
                    pick(5, 4, 3),
                    4,
                ) { t ->
                    color(if (t > 0.65f) MANE else FUR_BELLY)
                    0.028f + if (t > 0.72f) 0.026f else 0f
                }
            }
            // Articulated desert legs tapering through knee/hock into broad cushioned pads seated at y = 0.
            color(FUR, 0.94f)
            val legSteps = pick(7, 5, 4, 2)
            val legSides = pick(6, 5, 4, 3)
            if (lies) {
                for (z in floatArrayOf(-0.29f, 0.29f)) {
                    tube(floatArrayOf(0.42f, 0.32f, z, 0.66f, 0.12f, z * 1.18f, 0.24f, 0.06f, z * 1.24f), legSteps, legSides) { 0.12f - 0.05f * it }
                    tube(floatArrayOf(-0.42f, 0.33f, z, -0.24f, 0.12f, z * 1.32f, -0.70f, 0.06f, z * 1.26f), legSteps, legSides) { 0.14f - 0.07f * it }
                }
            } else {
                // Front legs: shoulder -> subtle forward knee -> slender cannon -> broad cushioned desert footpad.
                for (z in floatArrayOf(-0.19f, 0.19f)) {
                    val step = if (z > 0) 0.10f else -0.08f
                    tube(
                        floatArrayOf(0.45f, y - 0.12f, z, 0.48f + step * 0.4f, 0.66f, z, 0.46f + step * 0.85f, 0.30f, z, 0.48f + step, 0.02f, z),
                        legSteps,
                        legSides,
                    ) { t ->
                        when {
                            t > 0.90f -> 0.098f
                            t in 0.40f..0.55f -> 0.092f
                            else -> 0.155f - 0.095f * t
                        }
                    }
                }
                // Hind legs: muscular thigh -> backward camel hock -> forward-swept cannon -> broad footpad.
                for (z in floatArrayOf(-0.19f, 0.19f)) {
                    val step = if (z > 0) -0.09f else 0.08f
                    tube(
                        floatArrayOf(-0.50f, y - 0.08f, z, -0.62f + step * 0.3f, 0.64f, z, -0.54f + step * 0.8f, 0.30f, z, -0.50f + step, 0.02f, z),
                        legSteps,
                        legSides,
                    ) { t ->
                        when {
                            t > 0.90f -> 0.098f
                            t in 0.38f..0.54f -> 0.095f
                            else -> 0.165f - 0.105f * t
                        }
                    }
                }
            }
        }
        // Draped woven Silk Road saddlecloth lit by PlacePlan (two-sided openSolid, zero contour bloat).
        openSolid(dark = 0.05f) {
            val segs = pick(5, 4, 3, 2)
            val cols = if (level < 3) 6 else 3
            for (s in floatArrayOf(-1f, 1f)) {
                drapeCloth(s, y, -0.56f, 0.54f, segs, cols, level < 2)
            }
        }
        // Balanced cinched Silk Road cargo rolls seated snugly along the flanks so the twin humps stand clear.
        if (!lies) solid(line = if (level < 2) 0.65f else 0f) {
            for (s in floatArrayOf(-1f, 1f)) {
                cinchedRoll(round, -0.02f, y - 0.04f, s * 0.49f, 0.38f, 0.15f, 0x2a7680, 0xe8ce94)
                if (level < 3) cinchedRoll(round, -0.02f, y + 0.18f, s * 0.40f, 0.32f, 0.105f, 0xd48436, 0x9c3626)
            }
        }
        // Dark eyes and crimson woven desert halter.
        if (level < 2) solid(line = 0f) {
            val headY = (if (lies) y + 0.72f else y + 0.70f) + 0.08f
            color(0x221a18)
            for (z in floatArrayOf(-0.055f, 0.145f)) dot(1.24f, headY + 0.04f, z, 0.020f)
            color(0xb83826)
            for (z in floatArrayOf(-0.042f, 0.132f)) {
                spindle(1.26f, headY - 0.075f, z, 1.29f, headY + 0.04f, z, 0.011f, 0.5f, 3)
            }
        }
    }

    /** Softly tapered shaggy camel hump with natural forward or backward lean. */
    private fun MeshBuffer.hump(x: Float, y0: Float, rx: Float, rz: Float, h: Float, lean: Float, rings: Int, sides: Int) {
        lathe(
            rings + 1,
            sides,
            { n, _ ->
                val t = 1f - n.toFloat() / rings
                color(if (t > 0.62f) MANE else if (t > 0.35f) FUR else FUR_LIT)
            },
        ) { n, a ->
            val u = n.toFloat() / rings // 0 at peak, 1 at base
            val rad = sin(u * PI.toFloat() * 0.62f)
            val ht = cos(u * PI.toFloat() * 0.5f)
            val cx = x + lean * ht
            floatArrayOf(cx + cos(a) * rx * rad, y0 + ht * h, -sin(a) * rz * rad)
        }
    }

    /** Curved Silk Road tapestry saddlecloth draping smoothly around the torso flank with woven bands & tasseled hem. */
    private fun MeshBuffer.drapeCloth(side: Float, y: Float, x0: Float, x1: Float, segs: Int, cols: Int, tassels: Boolean) {
        val xs = FloatArray(cols) { k -> x0 + (x1 - x0) * k / (cols - 1) }
        val grid = Array(segs + 1) { IntArray(cols) }
        for (i in 0..segs) {
            val v = i.toFloat() / segs
            val a = v * 1.28f
            val wave = sin(v * PI.toFloat()) * 0.025f
            for (k in 0 until cols) {
                val u = k.toFloat() / (cols - 1)
                val c = when {
                    i == segs || k == 0 || k == cols - 1 -> 0xead6aa
                    k in 2..3 && i in 1 until segs -> 0x1c4e84
                    i == segs - 1 -> 0xd9a63e
                    else -> 0xb43422
                }
                color(c)
                val out = 0.032f + wave + if (i == segs) 0.015f else 0f
                val px = xs[k]
                val py = y + 0.01f + cos(a) * (0.40f + out) - (1f - kotlin.math.abs(u * 2f - 1f)) * 0.04f * (1f - v)
                val pz = side * sin(a) * (0.40f + out)
                grid[i][k] = vertex(px, py, pz)
            }
        }
        for (i in 0 until segs) {
            for (k in 0 until cols - 1) {
                val p = grid[i][k]; val q = grid[i][k + 1]; val r = grid[i + 1][k + 1]; val t = grid[i + 1][k]
                if (side > 0f) { triangle(p, r, q); triangle(p, t, r) } else { triangle(p, q, r); triangle(p, r, t) }
            }
        }
        if (tassels) {
            // Subtle woven fringe tassels along the lower edge.
            color(0xdfb04a)
            for (k in 0 until cols - 1) {
                val a = grid[segs][k]; val b = grid[segs][k + 1]
                val xm = (xs[k] + xs[k + 1]) * 0.5f
                val tip = vertex(xm, y - 0.07f + cos(1.28f) * 0.44f, side * sin(1.28f) * 0.45f)
                if (side > 0f) triangle(a, tip, b) else triangle(a, b, tip)
            }
        }
    }

    /** A rolled Silk Road carpet along x with rope-cinched waist, woven bands and pale fringe ends. */
    private fun MeshBuffer.cinchedRoll(sides: Int, x: Float, y: Float, z: Float, half: Float, r: Float, body: Int, band: Int, yaw: Float = 0f) {
        val stops = if (sides <= 4) ROLL_COARSE else ROLL
        val last = stops.size - 1
        lathe(
            stops.size,
            sides,
            { n, _ ->
                color(
                    when {
                        n == 0 || n == last -> 0xf0dfb8
                        stops === ROLL && (n == 5 || n == 6) -> 0x5c3c28
                        (stops === ROLL && (n in 2..3 || n in 8..9)) || (stops === ROLL_COARSE && (n == 2 || n == 3)) -> band
                        else -> body
                    },
                )
            },
        ) { n, a ->
            val q = when {
                n == 0 || n == last -> 0f
                stops === ROLL && (n == 5 || n == 6) -> r * 0.92f
                stops === ROLL && (n == 4 || n == 7) -> r * 1.03f
                else -> r
            }
            val along = stops[n] * half
            floatArrayOf(x + cos(yaw) * along + sin(yaw) * cos(a) * q, y + sin(a) * q, z - sin(yaw) * along + cos(yaw) * cos(a) * q)
        }
    }

    private val ROLL = floatArrayOf(-1f, -0.98f, -0.80f, -0.64f, -0.42f, -0.06f, 0.06f, 0.42f, 0.64f, 0.80f, 0.98f, 1f)
    private val ROLL_COARSE = floatArrayOf(-1f, -0.96f, -0.58f, 0.58f, 0.96f, 1f)

    /** Cinched Silk Road carpets, slumped cloth supply sack and terracotta water jar resting on y = 0. */
    fun bundle(b: ItemBuilder) = with(b) {
        val sides = pick(10, 7, 6, 4)
        solid(line = if (level < 2) 0.75f else 0f) {
            cinchedRoll(sides, 0f, 0.13f, 0.16f, 0.46f, 0.135f, 0xbf3d28, 0xe8c26a)
            cinchedRoll(sides, 0.03f, 0.13f, -0.14f, 0.44f, 0.135f, 0x225a94, 0xf0dfb8, 0.07f)
            cinchedRoll(sides, -0.02f, 0.34f, 0.02f, 0.42f, 0.125f, 0x2c8474, 0xd98432, -0.06f)
        }
        solid(line = if (level < 2) 0.65f else 0f) {
            // Slumped cinched linen supply sack with gathered neck and crimson tie cord.
            turned(
                0.20f,
                0.40f,
                pick(9, 7, 6, 4),
                floatArrayOf(
                    0f, 0.39f,
                    0.065f, 0.37f,
                    0.048f, 0.31f,
                    0.135f, 0.24f,
                    0.168f, 0.13f,
                    0.155f, 0.04f,
                    0f, 0f,
                ),
            ) { n, _ ->
                color(if (n == 2) 0x9c3626 else if (n <= 1) 0xe6d2aa else 0xd4ba8e, if (n >= 5) 0.88f else 1f)
            }
            // Terracotta desert water amphora nestled on the opposite flank.
            if (level < 3) {
                turned(
                    -0.28f,
                    0.35f,
                    pick(8, 6, 5),
                    floatArrayOf(
                        0f, 0.38f,
                        0.048f, 0.37f,
                        0.036f, 0.31f,
                        0.112f, 0.22f,
                        0.118f, 0.11f,
                        0.072f, 0.02f,
                        0f, 0f,
                    ),
                ) { n, _ ->
                    color(if (n in 1..2) 0x9c4c34 else if (n == 3) 0xc4724a else 0xae5e3c)
                }
            }
        }
    }

    /** Weathered desert stone hearth, crossed charred logs with glowing embers and gracefully curved flame tongues. */
    fun campfire(b: ItemBuilder) = with(b) {
        val d = Dice(8419)
        val stones = pick(8, 7, 6, 4)
        solid(line = if (level < 2) 0.55f else 0f) {
            for (i in 0 until stones) {
                val a = i * TURN / stones + d.range(-0.12f, 0.12f)
                val r = d.range(0.052f, 0.076f)
                val first = vertexCount
                ball(cos(a) * 0.31f, r * 0.36f, sin(a) * 0.31f, r * 1.25f, r * 0.82f, r * 0.95f, pick(4, 3, 2, 2), pick(6, 5, 4, 4)) { up ->
                    color(if (i % 2 == 0) 0xbda688 else 0x947c64, 0.82f + 0.18f * up)
                }
                if (level < 2) roughen(first, 6f, 0.018f)
            }
            // Crossed charred firewood logs with warm ember glow near the centre.
            for (i in 0 until pick(5, 4, 3, 2)) {
                val a = i * 1.26f + 0.3f
                tube(
                    floatArrayOf(cos(a) * 0.24f, 0.03f, sin(a) * 0.24f, -cos(a) * 0.05f, 0.18f, -sin(a) * 0.05f),
                    1,
                    pick(5, 4, 3, 3),
                ) { t ->
                    color(if (t > 0.65f) 0xc94a24 else 0x4f3224)
                    0.025f * (1.05f - 0.2f * t)
                }
            }
        }
        // Gracefully S-curved layered flame tongues bending softly in the desert breeze.
        foliage(FoliageBuilder().apply {
            val tongues = pick(10, 8, 5, 4)
            for (i in 0 until tongues) {
                val a = i * 2.38f
                val r = 0.085f * (i % 3) / 2f
                val inner = i % 2 == 0
                val h = d.range(0.26f, 0.48f) * (1.12f - r * 3f)
                val x0 = cos(a) * r; val z0 = sin(a) * r
                val foot = rgb(if (inner) 0xffdf78 else 0xe6622c)
                val mid = rgb(if (inner) 0xffefaa else 0xf28d38)
                val tip = rgb(if (inner) 0xfff8d4 else 0xcf3822)
                val w = d.range(0.07f, 0.115f)
                val sx = -sin(a + 1.1f) * w * 0.5f; val sz = cos(a + 1.1f) * w * 0.5f
                val swayX = 0.055f + cos(a) * 0.02f; val swayZ = sin(a) * 0.025f
                val ink = if (inner) 0.08f else 0.45f
                val bl = vertex(x0 - sx, 0.05f, z0 - sz, foot, ink)
                val br = vertex(x0 + sx, 0.05f, z0 + sz, foot, ink)
                if (level < 2) {
                    val m1l = vertex(x0 + swayX * 0.25f - sx * 0.82f, 0.05f + h * 0.42f, z0 + swayZ * 0.3f - sz * 0.82f, mid, ink * 0.7f)
                    val m1r = vertex(x0 + swayX * 0.25f + sx * 0.82f, 0.05f + h * 0.42f, z0 + swayZ * 0.3f + sz * 0.82f, mid, ink * 0.7f)
                    val m2l = vertex(x0 + swayX * 0.85f - sx * 0.38f, 0.05f + h * 0.74f, z0 - swayZ * 0.25f - sz * 0.38f, mid, ink * 0.5f)
                    val m2r = vertex(x0 + swayX * 0.85f + sx * 0.38f, 0.05f + h * 0.74f, z0 - swayZ * 0.25f + sz * 0.38f, mid, ink * 0.5f)
                    val top = vertex(x0 + swayX * 1.15f, 0.05f + h, z0 + swayZ * 0.2f, tip, ink * 0.25f)
                    triangle(bl, br, m1r); triangle(bl, m1r, m1l)
                    triangle(m1l, m1r, m2r); triangle(m1l, m2r, m2l)
                    triangle(m2l, m2r, top)
                } else {
                    val ml = vertex(x0 + swayX * 0.35f - sx * 0.7f, 0.05f + h * 0.55f, z0 - sz * 0.7f, mid, ink * 0.6f)
                    val mr = vertex(x0 + swayX * 0.35f + sx * 0.7f, 0.05f + h * 0.55f, z0 + sz * 0.7f, mid, ink * 0.6f)
                    val top = vertex(x0 + swayX, 0.05f + h, z0, tip, ink * 0.3f)
                    triangle(bl, br, mr); triangle(bl, mr, ml); triangle(ml, mr, top)
                }
            }
        })
    }

    /** Turns everything from vertex [first] on around x and z, as if one wheel had sunk into the sand. */
    private fun MeshBuffer.sink(first: Int, roll: Float, pitch: Float, down: Float) {
        val p = positions.data; val cr = cos(roll); val sr = sin(roll); val cp = cos(pitch); val sp = sin(pitch)
        for (i in first * 3 until vertexCount * 3 step 3) {
            val y = p[i + 1] * cr - p[i + 2] * sr; val z = p[i + 1] * sr + p[i + 2] * cr; val x = p[i]
            p[i] = x * cp - y * sp; p[i + 1] = x * sp + y * cp - down; p[i + 2] = z
        }
    }

    /**
     * An old Silk Road caravan cart with two high spoked wheels, arched canopy bows with sun-bleached canvas,
     * and low windswept desert sand drifts settling around the sunken wheel. Shafts point along +x.
     */
    fun cart(b: ItemBuilder) = with(b) {
        fun MeshBuffer.sunk(fill: MeshBuffer.() -> Unit) { val first = vertexCount; fill(); sink(first, 0.15f, -0.11f, 0.15f) }
        val r = 0.66f
        solid(line = if (level < 2) 0.75f else 0f) {
            sunk {
                val planks = pick(6, 5, 4, 3)
                for (i in 0 until planks) {
                    color(if (i % 2 == 0) 0xa87b50 else 0x8d633f)
                    box(-0.12f, r + 0.10f, -0.42f + 0.84f * (i + 0.5f) / planks, 0.76f, 0.026f, 0.42f / planks * 0.94f)
                }
                color(0x764f34)
                for (z in floatArrayOf(-0.44f, 0.44f)) {
                    tube(
                        floatArrayOf(-0.88f, r + 0.06f, z, 0.46f, r + 0.05f, z, 1.12f, r - 0.02f, z * 0.82f, 1.56f, r + 0.08f, z * 0.72f),
                        pick(7, 5, 4, 2),
                        pick(6, 5, 4, 3),
                    ) { 0.040f * (1.05f - 0.20f * it) }
                    box(-0.12f, r + 0.40f, z, 0.74f, 0.024f, 0.024f)
                }
                color(0x5c3c28); box(-0.05f, r, 0f, 0.044f, 0.044f, 0.68f)
                // Arched bamboo/timber Silk Road canopy hoops curving gracefully over the wagon bed.
                if (level < 3) {
                    color(0x885c3a)
                    val bowSteps = pick(7, 5, 4)
                    val bowSides = pick(4, 4, 3)
                    for (bx in floatArrayOf(-0.76f, -0.22f, 0.34f)) {
                        tube(
                            floatArrayOf(bx, r + 0.38f, -0.44f, bx, r + 0.96f, -0.34f, bx, r + 1.18f, 0f, bx, r + 0.96f, 0.34f, bx, r + 0.38f, 0.44f),
                            bowSteps,
                            bowSides,
                        ) { 0.022f }
                    }
                }
            }
        }
        // Sun-bleached woven caravan canvas draped over the rear canopy hoops, lit by PlacePlan.
        openSolid(dark = 0.05f) {
            sunk {
                val rows = pick(6, 5, 4, 3)
                val across = floatArrayOf(-1f, -0.55f, 0f, 0.55f, 1f)
                ribbon(
                    rows = rows,
                    across = across,
                    point = { t, u ->
                        val bx = -0.80f + t * 1.16f
                        val a = u * 1.38f
                        val sag = sin(t * PI.toFloat() * 2f) * 0.025f
                        floatArrayOf(bx, r + 0.54f + cos(a) * (0.64f - sag), sin(a) * 0.47f)
                    },
                    tint = { t, col ->
                        when {
                            col == 0 || col == across.lastIndex -> 0xb85234
                            t < 0.14f || t > 0.86f -> 0xd8c298
                            else -> 0xeadac0
                        }
                    },
                )
            }
        }
        solid(line = if (level < 2) 0.6f else 0f) {
            sunk {
                color(0x865c3c)
                if (level < 3) for (z in floatArrayOf(-0.44f, 0.44f)) {
                    val posts = pick(5, 4, 3)
                    for (k in 0 until posts) box(-0.78f + 1.32f * k / (posts - 1), r + 0.25f, z, 0.02f, 0.15f, 0.02f)
                }
                for (z in floatArrayOf(-0.62f, 0.62f)) {
                    val spokes = pick(10, 8, 6, 4); val rim = pick(20, 14, 12, 8); val cx = -0.05f
                    for (i in 0 until spokes / 2) { val a = i * TURN / spokes; color(0x966844); box(cx, r, z, r * 0.94f, 0.019f, 0.019f, 0f, a) }
                    val at = Array(4) { k ->
                        IntArray(rim) { i ->
                            val a = i * TURN / rim
                            val q = if (k == 0 || k == 3) r - 0.044f else r + 0.044f
                            color(if (k == 1 || k == 2) 0x66422c else 0x885c3c)
                            vertex(cx + cos(a) * q, r + sin(a) * q, z + if (k < 2) 0.038f else -0.038f)
                        }
                    }
                    for (k in 0..3) for (i in 0 until rim) {
                        val j = (i + 1) % rim; val m = (k + 1) % 4
                        triangle(at[k][i], at[m][j], at[m][i]); triangle(at[k][i], at[k][j], at[m][j])
                    }
                    color(0xb0462c); ball(cx, r, z, 0.088f, 0.088f, 0.082f, pick(4, 3, 3, 2), pick(8, 6, 5, 4))
                }
            }
        }
        // Low windswept desert sand drifts blended naturally into golden ochre sand (replaces tall pale egg-mounds).
        solid(line = 0f) {
            for ((x, z, s) in listOf(Triple(-0.12f, 0.62f, 0.78f), Triple(-0.48f, -0.54f, 0.56f), Triple(1.22f, 0.28f, 0.42f))) {
                ball(x, -0.04f, z, s, s * 0.21f, s * 0.58f, pick(5, 4, 3, 2), pick(12, 9, 7, 5)) { up ->
                    blend(rgb(0xd4b078), Desert.LIT, up.coerceIn(0f, 1f)).let { color(it[0], it[1], it[2]) }
                }
            }
        }
    }

    /** Cloth, border and a second band of a Silk Road banner. */
    private val CLOTHS = listOf(
        intArrayOf(0xc23a28, 0xecc058, 0xf6ead0),
        intArrayOf(0x1f5c98, 0xefd8a8, 0xc23a28),
        intArrayOf(0x2d8c78, 0xf0be56, 0x224c84),
    )

    /**
     * A long Silk Road swallowtail banner streaming calmly from a weathered pole with a gilded lotus finial.
     * Built with [openSolid] + [MeshBuffer.ribbon] so `PlacePlan` light illuminates every sunlit wind fold and trough.
     */
    fun banner(b: ItemBuilder, variant: Int) = with(b) {
        val poleSides = pick(6, 5, 4, 3)
        solid(line = if (level < 2) 0.65f else 0f) {
            color(0x764730)
            column(0f, -0.1f, 2.94f, 0f, 0.036f, 0.024f, poleSides)
            box(0.22f, 2.74f, 0f, 0.25f, 0.017f, 0.017f)
            // Sculpted gilded lotus-bud finial on top of the pole.
            color(GOLD)
            turned(
                0f,
                0f,
                poleSides,
                floatArrayOf(0f, 3.16f, 0.036f, 3.07f, 0.058f, 3.00f, 0.030f, 2.94f, 0f, 2.92f),
            ) { n, _ -> color(if (n == 0 || n == 1) 0xf0c862 else GOLD) }
        }
        val scheme = CLOTHS[variant]
        val body = scheme[0]; val edge = scheme[1]; val mark = scheme[2]
        // Streaming S-curved silk swallowtail pennant lit by PlacePlan.lightDir (replaces unlit foliage strip).
        openSolid(dark = 0.05f) {
            val rows = pick(12, 9, 6, 4)
            val across = if (level < 3) floatArrayOf(-1f, -0.76f, 0f, 0.76f, 1f) else floatArrayOf(-1f, 0f, 1f)
            val phase = variant * 1.9f
            ribbon(
                rows = rows,
                across = across,
                forkDepth = 0.16f,
                point = { t, u ->
                    val tc = t.coerceIn(0f, 1.2f)
                    val wave = sin(tc * 6.8f + phase)
                    val sway = cos(tc * 3.4f + phase * 0.5f)
                    val billow = (1f - u * u) * 0.06f * cos(tc * 5.2f + phase)
                    val halfW = 0.19f * (1f - 0.36f * tc)
                    val px = 0.24f + tc * (0.44f + 0.26f * tc) + u * halfW * (1f - 0.42f * tc) + 0.05f * wave * tc
                    val py = 2.72f - 1.72f * tc + 0.30f * tc * tc + u * halfW * 0.52f * tc + 0.03f * sway * tc
                    val pz = (0.24f * wave + billow) * tc + 0.08f * u * halfW
                    floatArrayOf(px, py, pz)
                },
                tint = { t, col ->
                    when {
                        col == 0 || col == across.lastIndex -> edge
                        ((t * 4.5f).toInt() and 1) == 1 && t < 0.78f -> mark
                        else -> body
                    }
                },
            )
        }
    }
}
