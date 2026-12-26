package dev.inkweaver.app.paint

import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.paint.FoliageBuilder.Companion.blend
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Paints the ground that the viewer walks on, stroke by stroke. It follows the world: grass where the grass grows, petals
 * under the blossom trees and around the flowers, trodden earth along the paths. The colours at its edge are those of
 * the large ground picture, into which it fades. On water and clouds only the marks are painted and the rest is clear.
 */
internal class GroundPainting(
    private val layout: WorldLayout, private val fields: List<PaintedField>, private val light: GroundLight?, private val palette: MoodPalette,
    seed: Long, private val cancel: CancelCheck,
) {
    private val dice = Dice(seed * 23 + 9)
    private val shift = dice.range(0f, 300f)
    private val tone = Painter.rgb(palette.tone)
    private val canvas = GroundCanvas(SIZE, WIDTH, FloatArray(3) { Painter.rgb(palette.inkPaper)[it] * 0.97f }, cancel)
    private val sea = palette.water != null

    fun paint(): GroundPicture {
        when {
            sea -> { base(SEABED); ripples(4200, rgb(0x8d8a5c), rgb(0xf1e7b8)); roots(); stones(5200); shells(420) }
            layout.ground == Ground.GRASS -> { base(GRASS); moss(); roots(); paths(rgb(0xcdb37c), rgb(0x7a6a48)); grass(30000); clover(2600); stones(900); petals(); closeUp(sand = false) }
            layout.ground == Ground.SAND -> { base(SAND); wind(); roots(); paths(rgb(0xf8ecd0), rgb(0xb08d66)); stones(2200, DRY_STONES, 0.6f); petals(); closeUp(sand = true) }
            layout.ground == Ground.SNOW -> { base(SNOW); drifts(); roots(); paths(rgb(0xc4d3e2), rgb(0x7f9ab8)); stubble(3600, 0x8a7350, 0x5f6a58); tracks(); petals() }
            layout.ground == Ground.WATER -> { ripples(1700, rgb(0x2a6a70), rgb(0xe4f1e4)); pads(); petals() }
            else -> when (AirSample.active) {
                AirSample.TODAY -> { billows(); petals() }
                AirSample.SEA_OF_CLOUDS -> cloudSea()
                AirSample.PEAK_ABOVE_CLOUDS -> peakAboveClouds()
            }
        }
        return canvas.finish { x, z -> hypot(x, z).let { r -> if (r < FADE - WAVER) 1f else 1 - Painter.step(FADE, WIDTH / 2 - WAVER, r + (Noise.value(x * 0.9f + shift, 2f, z * 0.9f) * 2 - 1) * WAVER) } }
    }

    private fun rgb(c: Int) = Painter.rgb(c)

    /** The colour of a mark at a place: the tone of the mood, sun or shade, or the water in front of it. */
    private fun lit(c: FloatArray, x: Float, z: Float): FloatArray {
        val out = FloatArray(3)
        if (sea) { val k = haze(x, z); val w = rgb(checkNotNull(palette.water).level); for (i in 0..2) out[i] = Painter.mix(c[i] * tone[i], w[i], k); return out }
        val s = light?.sun(x, z) ?: 1f
        for (i in 0..2) out[i] = c[i] * tone[i] * Painter.mix(0.8f, 1f, s)
        return out
    }

    private fun haze(x: Float, z: Float) = seaHaze(hypot(x, z))

    // --- the first wash ---

    /** Colour of a ground, the colour of its darker washes, and how far the washes stretch along x. */
    internal class Base(ground: Int, wash: Int, val stretch: Float, val deep: Float) {
        private val ground = Painter.rgb(ground)
        private val wash = Painter.rgb(wash)

        /** Writes the sRGB colour at a place and returns how dark its wash is. */
        fun at(x: Float, z: Float, shift: Float, out: FloatArray): Float {
            val slow = Noise.cloud(x * 0.22f + shift, 1f, z * 0.22f * stretch); val fine = Noise.value(x * 1.6f, 4f + shift, z * 1.6f * stretch)
            val k = (Painter.step(0.4f, 0.8f, slow) * 0.75f + (fine - 0.3f).coerceAtLeast(0f) * 0.35f) * deep
            for (i in 0..2) out[i] = Painter.mix(ground[i], wash[i], k)
            return k
        }
    }

    private fun base(of: Base) {
        val tint = FloatArray(3)
        canvas.wash { x, z, out ->
            val k = of.at(x, z, shift, out)
            if (sea) { val c = lit(out, x, z); c.copyInto(out) } else light?.tint(x, z, tint)?.let { for (i in 0..2) out[i] *= it[i] }
            out[3] = k * WASH_INK + (1 - (light?.ink(x, z) ?: 1f)) * 0.8f
        }
    }

    // --- marks ---

    private inline fun scatter(count: Int, from: Float = 0f, at: (x: Float, z: Float) -> Unit) = repeat(count) {
        val a = dice.range(0f, TURN); val r = sqrt(dice.range((from / REACH).let { it * it }, 1f)) * REACH
        at(cos(a) * r, sin(a) * r)
    }

    private fun near(x: Float, z: Float) = hypot(x, z) < REACH

    /** Fans of short strokes, denser and darker where grass gathers. Their direction drifts slowly like combed hair. */
    private fun grass(count: Int) = scatter(count) { x, z ->
        val thick = Noise.value(x * 0.55f + shift, 1.3f, z * 0.62f)
        if (thick > dice.range(0.1f, 0.6f) && !trodden(x, z, 0.42f)) {
            val sunny = (light?.sun(x, z) ?: 1f) + dice.range(-0.18f, 0.18f) > 0.5f
            val g = if (sunny) Grasses.SUNNY else Grasses.SHADED
            val aim = Noise.value(x * 0.2f, 6f, z * 0.2f + shift) * 9f + dice.range(-0.5f, 0.5f)
            for (k in -1..1) {
                val dark = dice.next() < 0.3f
                val c = lit(if (dark) blend(g.foot, g.line, 0.4f) else blend(g.body, g.tip, dice.range(0f, 0.75f)), x, z)
                canvas.stroke(x + k * 0.02f, z, aim + k * 0.42f, dice.range(0.09f, 0.24f), dice.range(0.014f, 0.032f), c, if (dark) 0.75f else dice.range(0.15f, 0.42f), dice.range(0.45f, 0.85f), dice.range(-0.03f, 0.03f))
            }
        }
    }

    /** Round leaves in threes, and tiny flowers among them. */
    private fun clover(count: Int) = scatter(count) { x, z ->
        val gather = Noise.value(x * 0.7f, 8.3f + shift, z * 0.7f)
        if (gather > 0.52f && !trodden(x, z, 0.45f)) {
            val a = dice.range(0f, TURN); val s = dice.range(0.03f, 0.05f)
            val c = lit(blend(Grasses.SHADED.body, Grasses.SUNNY.tip, dice.range(0.1f, 0.7f)), x, z); val under = lit(Grasses.SHADED.foot, x, z)
            for (k in 0..2) (a + k * TURN / 3).let { b -> canvas.dab(x + cos(b) * s * 0.75f + 0.006f, z + sin(b) * s * 0.75f + 0.008f, b, s * 1.2f, s, under, 0.7f, 0.6f); canvas.dab(x + cos(b) * s * 0.7f, z + sin(b) * s * 0.7f, b, s * 1.1f, s * 0.9f, c, 0.25f, 0.95f) }
            if (dice.next() < 0.22f) { val f = lit(rgb(BLOOMS[(gather * 40).toInt() % BLOOMS.size]), x, z); for (k in 0..4) (a + k * TURN / 5).let { b -> canvas.dab(x + cos(b) * 0.02f, z + sin(b) * 0.02f, b, 0.03f, 0.02f, f, 0.1f, 1f) }; canvas.dab(x, z, 0f, 0.018f, 0.018f, lit(rgb(0xf2c23c), x, z), 0.5f, 1f) }
        }
    }

    /** Soft cushions of blue and yellow green with a speckled edge. */
    private fun moss() = repeat(46) { n ->
        val a = n * 2.4f + shift; val r = sqrt((n + 0.5f) / 46) * REACH; val x = cos(a) * r; val z = sin(a) * r; val c = lit(rgb(if (n % 3 == 0) 0x3f7f6c else if (n % 3 == 1) 0x8fae4c else 0x4f8a4c), x, z)
        canvas.dab(x, z, dice.range(0f, 3f), dice.range(0.9f, 2f), dice.range(0.6f, 1.1f), c, 0.24f, 0.4f, 0.8f)
        repeat(26) { val b = dice.range(0f, TURN); val q = dice.range(0.25f, 1.1f); canvas.dab(x + cos(b) * q, z + sin(b) * q * 0.7f, b, 0.045f, 0.035f, c, 0.5f, 0.6f) }
    }

    /** A dark wash where each small plant stands, and a few petals of the flowers around it. */
    private fun roots() {
        for (f in fields) {
            val fallen = PETALS[f.name]?.map(::rgb)
            val shade = if (layout.ground == Ground.SNOW) rgb(0x9db4cc) else if (sea) rgb(0x5a6b52) else if (layout.ground == Ground.SAND) rgb(0xb0906c) else rgb(0x2f5f4a)
            val stains = f.name !in FLAT
            for (i in f.copies.indices step PaintedField.STRIDE) {
                val x = f.copies[i]; val z = f.copies[i + 2]; val s = f.copies[i + 4]
                if (!near(x, z)) continue
                if (stains) canvas.dab(x + 0.03f, z + 0.02f, i * 0.7f, 0.26f * s, 0.17f * s, lit(shade, x, z), 0.5f, 0.2f, 0.8f)
                if (fallen != null) repeat(3) { n -> val a = dice.range(0f, TURN); val r = dice.range(0.08f, 0.4f); petal(x + cos(a) * r, z + sin(a) * r, fallen[n % fallen.size]) }
            }
        }
    }

    private fun petal(x: Float, z: Float, c: FloatArray, size: Float = 1f) {
        val a = dice.range(0f, TURN); val long = dice.range(0.03f, 0.05f) * size
        canvas.dab(x + 0.008f, z + 0.008f, a, long, long * 0.62f, lit(rgb(0x3c5a4c), x, z), 0.55f, 0.4f)
        canvas.dab(x, z, a, long, long * 0.6f, lit(c, x, z), dice.range(0.12f, 0.45f), 0.95f)
    }

    /** Carpets under the blossom trees, and leaves under bamboo and willow. */
    private fun petals() {
        val gold = listOf(rgb(0xf2b83a), rgb(0xd98a24), rgb(0xfbe08a))
        val rose = listOf(rgb(0xf6b8c4), rgb(0xfbe0e0), rgb(0xe07f98)); val leaves = listOf(rgb(0xc99a3e), rgb(0x9a5b30), rgb(0xd8c070))
        for (i in layout.items) {
            val count = when (i.kind) { WorldKind.OLD_TREE -> 1300; WorldKind.PLUM -> 420; WorldKind.POPLAR -> 260; WorldKind.BAMBOO, WorldKind.WILLOW -> 160; else -> 0 }
            val (x, z) = OldTree.foot(i); val of = if (count == 160) leaves else if (count == 260) gold else rose
            repeat(count) { n -> val a = dice.range(0f, TURN); val r = i.reach * 1.15f * sqrt(dice.next()) * dice.range(0.6f, 1f); val px = x + cos(a) * r; val pz = z + sin(a) * r; if (near(px, pz)) petal(px, pz, of[n % 3], 1.25f) }
        }
        // The wind has carried some of them everywhere.
        if (layout.items.any { it.kind == WorldKind.OLD_TREE || it.kind == WorldKind.PLUM }) scatter(500) { x, z -> petal(x, z, rose[(dice.next() * 3).toInt()], 1.15f) }
    }

    private fun stones(count: Int, tints: IntArray = STONES, size: Float = 1f) = scatter(count, 1f) { x, z ->
        val gather = Noise.value(x * 0.6f + shift, 7.7f, z * 0.6f)
        if (gather > dice.range(0.35f, 0.8f)) {
            val a = dice.range(0f, TURN); val s = dice.range(0.025f, 0.085f) * size; val c = rgb(tints[(dice.next() * tints.size).toInt()])
            canvas.dab(x + 0.012f, z + 0.012f, a, s * 1.25f, s, lit(blend(c, rgb(0x2a3040), 0.65f), x, z), 0.8f, 0.75f)
            canvas.dab(x, z, a, s * 1.1f, s * 0.82f, lit(c, x, z), 0.3f, 1f)
            canvas.dab(x - s * 0.15f, z - s * 0.15f, a, s * 0.5f, s * 0.35f, lit(blend(c, rgb(0xffffff), 0.6f), x, z), 0.05f, 0.7f, 0.5f)
        }
    }

    private fun shells(count: Int) = scatter(count, 2.5f) { x, z ->
        val a = dice.range(0f, TURN); val c = rgb(if (dice.next() < 0.5f) 0xe9a08c else 0xf3cf9a)
        for (k in -3..3) canvas.stroke(x, z, a + k * 0.24f, 0.075f, 0.022f, lit(if (k % 2 == 0) rgb(0xfff4e0) else c, x, z), if (k % 2 == 0) 0.05f else 0.55f, 0.95f)
    }

    /**
     * What one wind has drawn on the desert: long soft dunes a hand high, then thousands of fine lines that run beside
     * each other and end in calm places.
     */
    private fun wind() {
        val shade = rgb(0xc9a98a); val pale = rgb(0xfff8e4); val line = rgb(0xbd9870)
        scatter(150) { x, z ->
            val a = Wind.angle(x, z, shift); val long = dice.range(2.2f, 4.5f); val wide = dice.range(0.35f, 0.8f)
            canvas.dab(x, z, a, long, wide, lit(shade, x, z), 0.1f, 0.15f, 0.9f)
            canvas.dab(x + sin(a) * wide * 0.5f, z - cos(a) * wide * 0.5f, a, long * 0.9f, wide * 0.6f, lit(pale, x, z), 0f, 0.4f, 0.9f)
        }
        var row = -REACH
        while (row < REACH) {
            var along = -REACH + dice.range(0f, 1f)
            while (along < REACH) {
                val (x, z) = Wind.place(along, row, shift); val long = dice.range(0.8f, 2.1f)
                val calm = Noise.value(x * 0.30f + shift, 3.1f, z * 0.30f)
                if (near(x, z) && calm > 0.44f) {
                    val a = Wind.angle(x, z, shift)
                    // Smooth low-frequency bend field so neighbouring sand ripples curve together instead of flipping.
                    val bendField = Noise.value(x * 0.18f + shift, 4.7f, z * 0.18f) * 2f - 1f
                    val bend = (0.045f * bendField + 0.032f * sin(along * 0.42f + row * 0.25f + shift)) * long
                    val strong = Painter.step(0.44f, 0.78f, calm)
                    canvas.stroke(x, z, a, long, dice.range(0.030f, 0.052f), lit(line, x, z), 0.24f * strong, 0.24f * strong, bend)
                    canvas.stroke(x + sin(a) * 0.036f, z - cos(a) * 0.036f, a, long, 0.044f, lit(pale, x, z), 0f, 0.26f * strong, bend)
                }
                along += long * dice.range(0.68f, 1.02f)
            }
            row += dice.range(0.095f, 0.155f)
        }
    }

    /** Fine lines with a pale crest beside each. On land and water they circle the subject; in the sea one smooth current bends them together. */
    private fun ripples(count: Int, line: FloatArray, crest: FloatArray) {
        for (n in 0 until count) {
            val r = sqrt(dice.range(0.02f, 1f)) * REACH; val ring = if (sea) r else (r / 0.21f).toInt() * 0.21f
            val a = dice.range(0f, TURN); val x = cos(a) * ring; val z = sin(a) * ring
            if (Noise.value(x * 0.36f + shift, 3.1f, z * 0.36f) < (if (sea) 0.32f else 0.26f)) continue
            val long = if (sea) dice.range(0.45f, 1.35f) else dice.range(0.55f, 1.45f)
            val aim = if (sea) 1.4f + 0.5f * Noise.value(x * 0.28f, 2f, z * 0.28f + shift) else a + PI.toFloat() / 2 + long / (2 * ring)
            // Continuous bend noise ensures neighbouring sea strokes curve in the same direction instead of flipping.
            val bend = if (sea) (Noise.value(x * 0.20f + shift, 5.2f, z * 0.20f) * 2f - 1f) * 0.075f * long else -long * long / (8 * ring)
            canvas.stroke(x, z, aim, long, 0.036f, lit(line, x, z), 0.40f, 0.44f, bend)
            canvas.stroke(x + cos(a) * 0.03f, z + sin(a) * 0.03f, aim, long, 0.032f, lit(crest, x, z), 0f, 0.56f, bend)
        }
    }

    /** Soft wind-blown powder washes on snow, avoiding narrow streak lines. */
    private fun drifts() = scatter(260) { x, z ->
        val aim = 0.25f + Noise.value(x * 0.16f + shift, 1f, z * 0.16f) * 0.65f
        val long = dice.range(1.4f, 3.2f)
        val wide = dice.range(0.32f, 0.72f)
        val cool = dice.next() < 0.55f
        canvas.dab(x, z, aim, long, wide, lit(if (cool) rgb(0xd8e6f4) else rgb(0xffffff), x, z), if (cool) 0.06f else 0f, dice.range(0.16f, 0.26f), 0.92f)
    }

    /** Pairs of short stalks in two colours. */
    private fun stubble(count: Int, one: Int, two: Int) = scatter(count) { x, z ->
        if (Noise.value(x * 0.5f + shift, 5f, z * 0.5f) > 0.45f) { val a = dice.range(0f, TURN); for (k in 0..1) canvas.stroke(x, z, a + k * 0.7f, dice.range(0.05f, 0.13f), 0.013f, lit(rgb(if (k == 0) one else two), x, z), 0.65f, 0.8f) }
    }

    /** Small birds have crossed the snow. */
    private fun tracks() = repeat(9) { n ->
        var a = n * 2.4f + shift; var x = cos(a) * (3f + n); var z = sin(a) * (3f + n); val c = rgb(0x7d97b4)
        a += dice.range(1f, 2.4f)
        repeat(34) { k ->
            a += dice.range(-0.12f, 0.12f); x += cos(a) * 0.13f; z += sin(a) * 0.13f
            val side = if (k % 2 == 0) 0.035f else -0.035f; val px = x - sin(a) * side; val pz = z + cos(a) * side
            for (t in -1..1) canvas.stroke(px, pz, a + t * 0.6f, 0.06f, 0.014f, lit(c, px, pz), 0.6f, 0.85f)
        }
    }

    /** Lily pads just under the surface, and petals on it. */
    private fun pads() {
        for (i in layout.items) if (i.kind == WorldKind.LOTUS || i.kind == WorldKind.IRIS) repeat(5) {
            val a = dice.range(0f, TURN); val r = dice.range(0.5f, 1.8f); val x = i.x + cos(a) * r; val z = i.z + sin(a) * r; val s = dice.range(0.16f, 0.42f)
            if (near(x, z)) { canvas.dab(x, z, a, s, s * 0.9f, lit(rgb(0x1f5a52), x, z), 0.6f, 0.75f); canvas.dab(x, z, a, s * 0.9f, s * 0.8f, lit(rgb(if (it % 2 == 0) 0x5f9a68 else 0x3f8468), x, z), 0.3f, 0.8f) }
        }
        scatter(260) { x, z -> petal(x, z, rgb(if (dice.next() < 0.5f) 0xf6c4cc else 0xfdf0ea), 1.4f) }
    }

    /** Sweeping continuous sea-of-clouds washes with sunlit crests, slate valleys, and airy misty gaps (no isolated spots). */
    private fun billows() {
        val ivory = rgb(0xfdfaf4)
        val warm = rgb(0xf5efe4)
        val slate = rgb(0x7c95b3)
        val mist = rgb(0xb8cae0)
        val deep = rgb(0x4c6582)
        val toSun = layout.plan.lightDir
        val level = hypot(toSun[0], toSun[2]).coerceAtLeast(1e-6f)
        val sunX = toSun[0] / level * 1.4f
        val sunZ = toSun[2] / level * 1.4f
        // Continuous domain-warped fBM cloud banks so sunlit rims flow seamlessly into shadowed valleys.
        canvas.wash { x, z, out ->
            val warpX = Noise.cloud(x * 0.09f + shift, 1.7f, z * 0.11f) * 3.8f
            val warpZ = Noise.cloud(x * 0.09f - 3.2f, 4.1f + shift, z * 0.11f) * 3.4f
            val macro = Noise.cloud((x + warpX) * 0.11f + shift, 2.3f, (z + warpZ) * 0.14f)
            val mid = Noise.cloud((x - warpZ * 0.5f) * 0.23f, 5.1f + shift, (z + warpX * 0.4f) * 0.26f)
            val fine = Noise.value(x * 0.48f + shift, 7.3f, z * 0.52f)
            val height = (macro * 0.56f + mid * 0.30f + fine * 0.14f).coerceIn(0f, 1f)
            // Sample slightly toward the sun for gentle sunlit crest shading.
            val litMacro = Noise.cloud((x + sunX + warpX) * 0.11f + shift, 2.3f, (z + sunZ + warpZ) * 0.14f)
            val slope = ((macro - litMacro) * 3.4f + 0.5f).coerceIn(0f, 1f)
            val bank = Painter.step(0.36f, 0.66f, height)
            val crest = Painter.step(0.55f, 0.80f, height * 0.72f + slope * 0.28f)
            val valleyR = Painter.mix(deep[0], slate[0], Painter.step(0.18f, 0.48f, height))
            val valleyG = Painter.mix(deep[1], slate[1], Painter.step(0.18f, 0.48f, height))
            val valleyB = Painter.mix(deep[2], slate[2], Painter.step(0.18f, 0.48f, height))
            val bodyR = Painter.mix(mist[0], warm[0], bank)
            val bodyG = Painter.mix(mist[1], warm[1], bank)
            val bodyB = Painter.mix(mist[2], warm[2], bank)
            out[0] = Painter.mix(Painter.mix(valleyR, bodyR, bank), ivory[0], crest * 0.72f)
            out[1] = Painter.mix(Painter.mix(valleyG, bodyG, bank), ivory[1], crest * 0.72f)
            out[2] = Painter.mix(Painter.mix(valleyB, bodyB, bank), ivory[2], crest * 0.72f)
            out[3] = (1f - bank) * 0.28f + (1f - crest) * 0.08f
        }
        // Broad horizontal translucent wisps layered softly across the banks (never discrete oval dots).
        repeat(42) { n ->
            val a = n * 2.4f + shift * 0.7f
            val r = sqrt((n + 0.5f) / 42f) * REACH
            val x = cos(a) * r; val z = sin(a) * r
            val density = Noise.cloud(x * 0.11f + shift, 2.3f, z * 0.14f)
            if (density < 0.42f) return@repeat
            val aim = (Noise.value(x * 0.12f, 2.9f + shift, z * 0.12f) - 0.5f) * 0.65f
            val long = dice.range(5.5f, 10.5f)
            val wide = dice.range(1.3f, 2.6f)
            val shade = if (n % 3 == 0) slate else ivory
            val strength = if (n % 3 == 0) dice.range(0.10f, 0.16f) else dice.range(0.14f, 0.24f)
            canvas.dab(x, z, aim, long, wide, lit(shade, x, z), if (n % 3 == 0) 0.12f else 0f, strength, 0.96f)
        }
    }

    /** Direction A: Chinese painted sea of clouds — warm silk-ivory banks sweeping over misty blue-green mountain depths. */
    private fun cloudSea() {
        val paper = rgb(palette.paper)
        val top = rgb(palette.top)
        val sunCol = rgb(palette.sun)
        val ivory = FloatArray(3) { Painter.mix(paper[it], 1f, 0.86f) * tone[it] }
        val warm = FloatArray(3) { Painter.mix(ivory[it], Painter.mix(sunCol[it], 1f, 0.54f), 0.28f) }
        val celadon = FloatArray(3) { Painter.mix(rgb(0x6e91a2)[it] * tone[it], Painter.mix(top[it], paper[it], 0.36f), 0.44f) }
        val valleyDeep = FloatArray(3) { Painter.mix(rgb(0x1d4b60)[it] * tone[it], paper[it], 0.16f) }
        val valleyMist = FloatArray(3) { Painter.mix(rgb(0x3c6f78)[it] * tone[it], paper[it], 0.26f) }
        val toSun = layout.plan.lightDir
        val level = hypot(toSun[0], toSun[2]).coerceAtLeast(1e-6f)
        val sunX = toSun[0] / level * 1.5f
        val sunZ = toSun[2] / level * 1.5f
        canvas.wash { x, z, out ->
            val warpX = Noise.cloud(x * 0.085f + shift, 1.7f, z * 0.10f) * 4.2f
            val warpZ = Noise.cloud(x * 0.085f - 3.2f, 4.1f + shift, z * 0.10f) * 3.8f
            val macro = Noise.cloud((x + warpX) * 0.10f + shift, 2.3f, (z + warpZ) * 0.13f)
            val mid = Noise.cloud((x - warpZ * 0.5f) * 0.22f, 5.1f + shift, (z + warpX * 0.4f) * 0.24f)
            val density = (macro * 0.62f + mid * 0.38f).coerceIn(0f, 1f)
            val litMacro = Noise.cloud((x + sunX + warpX) * 0.10f + shift, 2.3f, (z + sunZ + warpZ) * 0.13f)
            val slope = ((macro - litMacro) * 3.2f + 0.52f).coerceIn(0f, 1f)
            val bank = Painter.step(0.36f, 0.66f, density)
            val crest = Painter.step(0.54f, 0.80f, density * 0.68f + slope * 0.32f)
            val depth = Painter.step(0.22f, 0.72f, Noise.value(x * 0.16f + shift, 8.1f, z * 0.16f))
            for (k in 0..2) {
                val valley = Painter.mix(valleyDeep[k], valleyMist[k], depth)
                val body = Painter.mix(celadon[k], ivory[k], Painter.step(0.32f, 0.76f, density * 0.6f + slope * 0.4f))
                val sunLift = Painter.mix(body, warm[k], crest * 0.6f)
                out[k] = Painter.mix(valley, sunLift, bank)
            }
            out[3] = (1f - bank) * 0.34f + (1f - crest) * 0.08f
        }
        repeat(48) { n ->
            val a = n * 2.4f + shift * 0.7f
            val r = sqrt((n + 0.5f) / 48f) * REACH
            val x = cos(a) * r; val z = sin(a) * r
            val aim = (Noise.value(x * 0.11f, 2.9f + shift, z * 0.11f) - 0.5f) * 0.7f
            val long = dice.range(5.2f, 9.8f)
            val wide = dice.range(1.4f, 2.8f)
            val c = if (n % 3 == 0) celadon else if (n % 3 == 1) warm else ivory
            canvas.dab(x, z, aim, long, wide, c, if (n % 3 == 0) 0.14f else 0f, dice.range(0.16f, 0.28f), 0.96f)
        }
    }

    /** Direction B: mossy green mountain summit cap under the viewer `(0, 7)` surrounded by misty cloud-sea depths. */
    private fun peakAboveClouds() {
        cloudSea()
        val vx = 0f
        val vz = 7f
        val mossA = rgb(0x3f7f5c)
        val mossB = rgb(0x6f9e5a)
        val stone = rgb(0xa8a492)
        repeat(36) { n ->
            val a = n * 2.4f + shift * 0.4f
            val r = sqrt((n + 0.5f) / 36f) * 3.4f
            val x = vx + cos(a) * r
            val z = vz + sin(a) * r
            val c = lit(if (n % 4 == 0) stone else if (n % 2 == 0) mossA else mossB, x, z)
            canvas.dab(x, z, dice.range(0f, TURN), dice.range(0.8f, 1.8f), dice.range(0.6f, 1.3f), c, 0.28f, 0.72f, 0.75f)
        }
        repeat(420) {
            val a = dice.range(0f, TURN)
            val r = sqrt(dice.next()) * 3.3f
            val x = vx + cos(a) * r
            val z = vz + sin(a) * r
            val aim = Noise.value(x * 0.35f, 6f, z * 0.35f + shift) * 6f + dice.range(-0.4f, 0.4f)
            val c = lit(if (it % 3 == 0) mossA else mossB, x, z)
            canvas.stroke(x, z, aim, dice.range(0.09f, 0.22f), dice.range(0.016f, 0.030f), c, 0.38f, 0.72f, dice.range(-0.02f, 0.02f))
        }
    }

    private fun paths(earth: FloatArray, edge: FloatArray) {
        for (p in layout.paths) for (i in p.points.indices step 2) {
            val x = p.points[i]; val z = p.points[i + 1]
            if (!near(x, z)) continue
            repeat(3) { val a = dice.range(0f, TURN); canvas.dab(x + cos(a) * 0.14f, z + sin(a) * 0.14f, a, p.width * dice.range(0.9f, 1.25f), p.width * dice.range(0.7f, 0.9f), lit(earth, x, z), 0.1f, 0.5f, 0.45f) }
            val j = if (i + 3 < p.points.size) i else i - 2
            val aim = atan2(p.points[j + 3] - p.points[j + 1], p.points[j + 2] - p.points[j])
            for (side in floatArrayOf(-1f, 1f)) repeat(3) {
                val off = side * p.width * dice.range(0.42f, 0.56f); val along = dice.range(-0.25f, 0.25f)
                canvas.stroke(x - sin(aim) * off + cos(aim) * along, z + cos(aim) * off + sin(aim) * along, aim + dice.range(-0.2f, 0.2f), dice.range(0.12f, 0.35f), 0.025f, lit(edge, x, z), 0.6f, 0.6f)
            }
        }
    }

    private fun trodden(x: Float, z: Float, half: Float) = layout.paths.any { p -> (p.points.indices step 2).any { hypot(p.points[it] - x, p.points[it + 1] - z) < p.width * half } }

    /**
     * Close-up craft inside the first 3.6 m around the feet and approach (IW-69 Point 4):
     * soft moss cushions, tiny pebbles, miniature blooms, and delicate paw prints leading toward the subject.
     */
    private fun closeUp(sand: Boolean) {
        val mossOne = rgb(0x3f7f6c); val mossTwo = rgb(0x6b9a52)
        val printTint = if (sand) rgb(0xa8825d) else rgb(0x3a5442)
        val smallTints = if (sand) DRY_STONES else STONES
        if (!sand) {
            // Pressed calm clearing ring immediately around the origin so small beings read cleanly.
            canvas.dab(0f, 0f, dice.range(0f, TURN), 1.05f, 0.92f, lit(rgb(0x88a46a), 0f, 0f), 0.14f, 0.22f, 0.8f)
            // Soft velvet moss pockets tucked into the first 3.6 m around the subject.
            repeat(18) { n ->
                val a = n * 2.4f + shift * 0.5f; val r = 1.15f + sqrt((n + 0.5f) / 18f) * 2.45f
                val x = cos(a) * r; val z = sin(a) * r
                val c = lit(if (n % 2 == 0) mossOne else mossTwo, x, z)
                canvas.dab(x, z, dice.range(0f, TURN), dice.range(0.26f, 0.58f), dice.range(0.18f, 0.42f), c, 0.22f, 0.42f, 0.78f)
            }
            // Tiny crisp blooms for close inspection when looking down at small creatures.
            repeat(140) {
                val a = dice.range(0f, TURN); val r = 1.0f + sqrt(dice.next()) * 3.1f
                val x = cos(a) * r; val z = sin(a) * r
                val f = lit(rgb(BLOOMS[it % BLOOMS.size]), x, z)
                for (k in 0..4) (a + k * TURN / 5).let { b ->
                    canvas.dab(x + cos(b) * 0.015f, z + sin(b) * 0.015f, b, 0.022f, 0.014f, f, 0.12f, 0.95f)
                }
                canvas.dab(x, z, 0f, 0.012f, 0.012f, lit(rgb(0xf2c23c), x, z), 0.42f, 1f)
            }
        }
        // Fine micro-pebbles close to the feet (stand a 0.5 m look-down check).
        repeat(560) {
            val a = dice.range(0f, TURN); val r = 0.7f + sqrt(dice.next()) * 4.4f
            val x = cos(a) * r; val z = sin(a) * r
            val s = dice.range(0.014f, 0.044f); val c = rgb(smallTints[it % smallTints.size])
            canvas.dab(x + 0.006f, z + 0.006f, a, s * 1.25f, s * 0.95f, lit(blend(c, rgb(0x2a3040), 0.58f), x, z), 0.7f, 0.65f)
            canvas.dab(x, z, a, s, s * 0.78f, lit(c, x, z), 0.28f, 0.95f)
        }
        // Small ground rises (shaded flank + sunlit lip), damp shore/path edge washes, fallen petals, and gnarled rootlets inside the first 5 m.
        val riseDark = if (sand) rgb(0xc29e74) else rgb(0x4b6a48)
        val riseTop = if (sand) rgb(0xf8e7c5) else rgb(0x93ae71)
        val rootInk = if (sand) rgb(0x8e6b48) else rgb(0x4d3a2c)
        repeat(16) { n ->
            val a = n * 2.4f + shift * 0.9f; val r = 1.6f + sqrt((n + 0.5f) / 16f) * 3.5f
            val x = cos(a) * r; val z = sin(a) * r
            val aim = dice.range(0f, TURN); val lw = dice.range(0.55f, 1.25f); val ww = lw * dice.range(0.45f, 0.72f)
            canvas.dab(x - 0.08f, z + 0.08f, aim, lw, ww, lit(riseDark, x, z), 0.28f, 0.22f, 0.85f)
            canvas.dab(x + 0.06f, z - 0.06f, aim, lw * 0.76f, ww * 0.72f, lit(riseTop, x, z), 0.04f, 0.22f, 0.82f)
        }
        // Delicate roots reaching across the approach and near edges of stones.
        repeat(22) { n ->
            val a = n * 2.1f + shift * 0.3f; val r = 1.8f + dice.next() * 3.2f
            val x = cos(a) * r; val z = sin(a) * r
            val aim = a + dice.range(0.4f, 1.8f); val len = dice.range(0.18f, 0.42f)
            canvas.stroke(x, z, aim, len, dice.range(0.014f, 0.028f), lit(rootInk, x, z), 0.58f, 0.62f, dice.range(-0.08f, 0.08f))
            canvas.stroke(x + cos(aim) * len * 0.5f, z + sin(aim) * len * 0.5f, aim + dice.range(-0.55f, 0.55f), len * 0.55f, 0.013f, lit(rootInk, x, z), 0.52f, 0.48f, dice.range(-0.04f, 0.04f))
        }
        // Fallen petals scattered loosely across the first 5 m so look-down views feel lived-in.
        val nearPetals = if (sand) listOf(rgb(0xf4c8d4), rgb(0xf4d282), rgb(0xfdf0d8)) else listOf(rgb(0xf6b8c4), rgb(0xfcf2ea), rgb(0xb8c6f2))
        repeat(90) { n ->
            val a = dice.range(0f, TURN); val r = 1.15f + sqrt(dice.next()) * 3.9f
            petal(cos(a) * r, sin(a) * r, nearPetals[n % nearPetals.size], if (sand) 1.05f else 1.2f)
        }
        // Subtle damp shoreline border where paths skirt lower ground on the viewer's side.
        if (!sand) {
            for (k in 0 until 14) {
                val t = k / 13f
                val sx = -1.6f + t * 3.8f
                val sz = 3.6f + sin(t * 3.4f + shift) * 0.55f
                canvas.dab(sx, sz, t * 0.8f, 0.68f, 0.24f, lit(rgb(0x4f7868), sx, sz), 0.26f, 0.16f, 0.9f)
            }
        }
        // Gentle wandering trail of small paw prints leading from the approach (0, 5.2) toward the subject clearing (0, 1.2).
        for (k in 0 until 16) {
            val t = k / 15f
            val pz = 5.0f - t * 3.9f
            val px = sin(t * 4.2f) * 0.24f + if (k % 2 == 0) -0.09f else 0.09f
            val aim = -PI.toFloat() / 2f + cos(t * 4.2f) * 0.18f
            val pad = lit(printTint, px, pz)
            canvas.dab(px, pz, aim, 0.052f, 0.044f, pad, 0.55f, 0.36f, 0.7f)
            for (toe in -1..1) {
                val tx = px + cos(aim + toe * 0.55f) * 0.048f
                val tz = pz + sin(aim + toe * 0.55f) * 0.048f
                canvas.dab(tx, tz, aim, 0.020f, 0.016f, pad, 0.55f, 0.34f, 0.7f)
            }
        }
    }

    companion object {
        /** Pixels, metres and metres per pixel: 1.6 cm. */
        const val SIZE = 2048
        const val WIDTH = 32f
        private const val BILLOWS = 140
        private const val TURN = 2 * PI.toFloat()
        private const val REACH = 15.6f
        /** How dark a wash is in ink. */
        internal const val WASH_INK = 0.34f

        /** How much water lies before the seabed at [r] metres. */
        internal fun seaHaze(r: Float) = 0.04f + 0.3f * Painter.step(5f, 24f, r)

        /** From here on the picture fades into the large one. */
        private const val FADE = 12f
        /** How far the edge wanders in and out. */
        private const val WAVER = 1.2f

        private val GRASS = Base(0x7f9e66, 0x4f7f54, 1.6f, 0.8f)
        private val SAND = Base(0xf0d2a2, 0xe2c290, 1.25f, 0.14f)
        private val SNOW = Base(0xf3f8ff, 0xb4cae0, 1.5f, 0.55f)
        internal val SEABED = Base(0xd2c9a6, 0xb8af8e, 1.15f, 0.22f)

        private val STONES = intArrayOf(0x6b8798, 0xe3d3b6, 0xa9775a, 0x8b9a94, 0xc9b596)
        private val DRY_STONES = intArrayOf(0xc9a67a, 0xe8dcc4, 0xb0a89c, 0xd2b68e)

        private val BLOOMS = intArrayOf(0xfff6ea, 0xf3b0c0, 0xb8c6f2, 0xf7dd86)

        /** What falls from the flowers of a field, by its name. */
        internal val PETALS = mapOf(
            "daisy" to intArrayOf(0xfffaf0, 0xf6ead0), "cup" to intArrayOf(0xd8402a, 0xf08a6a), "spike" to intArrayOf(0x5f78c4, 0x9fb0e4), "star" to intArrayOf(0xa9bfea, 0xe4ecfa),
            "iris" to intArrayOf(0x5a5fb8, 0xa892dc), "chrysanthemum" to intArrayOf(0xf0bc3c, 0xfdf3da), "bindweed" to intArrayOf(0xf3a3bb, 0xdc5c8a),
        ).mapValues { it.value.toList() }
        /** Fields that lie flat and leave no stain. */
        private val FLAT = setOf("ripples, sun", "ripples, shade", "fallen petals", "snow heap")
    }
}
