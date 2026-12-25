package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldKind
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The open sand of the painted desert. Most of it stays calm: one wind has combed it into long ripples. Plants and
 * stones gather only at the foot of something, and flowers only at the water.
 */
internal class DesertSand(private val light: GroundLight, private val sow: Sowing) {
    fun plant() = with(sow) {
        pave(bed("flat stones", Stones.slab(Stones.CHALK, Stones.OCHRE)))
        ripples()
        groups()
        distance()
    }

    private fun Sowing.ripples() {
        val waves = bed("ripples, sun", Stones.ripple(Stones.WARM)) to bed("ripples, shade", Stones.ripple(Stones.COOL))
        // Rows across the wind. They come and go, and bend a little together.
        var row = -REACH
        while (row < REACH) {
            cancel.check()
            var along = -REACH + dice.range(0f, 1.5f)
            while (along < REACH) {
                val s = dice.range(0.75f, 1.05f)
                val (x, z) = Wind.place(along, row, shift)
                if (hypot(x, z).let { it > 2.5f && it < REACH } && patch(x, z, 20f) > 0.64f) put(light.pick(waves, x, z, dice), x, z, s, Wind.heading(x, z, shift))
                along += 1.9f * s
            }
            row += 0.36f + 0.022f * abs(row)
        }
    }

    /** Small things that lean on larger ones. */
    private fun Sowing.groups() {
        val gravel = bed("gravel", Stones.gravel()); val straw = bed("straw tufts", Grasses.tuft(DesertPlants.STRAW)); val thorn = bed("thorn", DesertPlants.thorn()); val dry = bed("dry stems", Grasses.dryStems())
        val gold = bed("chrysanthemum", ShorePlants.chrysanthemum()); val vine = bed("bindweed", ShorePlants.bindweed()); val reeds = bed("reeds", Grasses.reedBed())
        for (i in items) {
            val r = hypot(i.x, i.z)
            if (i.kind.airborne || i.kind == WorldKind.DUNE || r > 24f || i.y > 0.1f) continue
            if (i.kind == WorldKind.SPRING) {
                drift(i.x, i.z, i.reach * 1.05f, 110) { x, z -> if (dice.next() < 0.6f) put(gold, x, z, dice.range(0.8f, 1.25f)) else put(vine, x, z, dice.range(0.9f, 1.3f)) }
                drift(i.x, i.z, i.reach, 34) { x, z -> put(reeds, x, z, dice.range(0.55f, 0.95f)) }
                continue
            }
            // Most small plants stand in clear sand. Only what is broad and near gathers stones and straw.
            if (i.core < 0.4f || r > 15f) { drift(i.x, i.z, 0.5f, 1) { x, z -> put(straw, x, z, dice.range(0.7f, 1.1f)) }; continue }
            val wide = i.core * 1.35f + 0.35f
            drift(i.x, i.z, wide, 4) { x, z -> put(gravel, x, z, dice.range(0.7f, 1.35f)) }
            drift(i.x, i.z, wide, 7) { x, z -> put(straw, x, z, dice.range(0.75f, 1.3f)) }
            drift(i.x, i.z, wide * 1.2f, 2) { x, z -> put(thorn, x, z, dice.range(0.8f, 1.3f)) }
            drift(i.x, i.z, wide * 1.2f, 2) { x, z -> put(dry, x, z, dice.range(0.7f, 1.2f)) }
        }
        // IW-64 PM #2: one sweeping desert drift near the lower-left foreground leading toward the subject; right stays calm sand.
        for ((idx, spot) in listOf(-2.25f to 3.95f, -1.8f to 3.1f, -1.5f to 2.4f).withIndex()) {
            val (fx, fz) = spot
            drift(fx, fz, 0.85f, 9) { x, z -> if (hypot(x, z) < 5.15f) put(gravel, x, z, dice.range(0.75f, 1.45f)) }
            drift(fx, fz, 0.9f, 16) { x, z -> if (hypot(x, z) < 5.15f) put(straw, x, z, dice.range(0.85f, 1.45f)) }
            drift(fx, fz, 0.8f, 6) { x, z -> if (hypot(x, z) < 5.15f) put(if (idx == 0) thorn else dry, x, z, dice.range(0.85f, 1.35f)) }
            drift(fx, fz, 0.75f, 8) { x, z -> if (hypot(x, z) < 5.15f) put(if (idx == 1) gold else vine, x, z, dice.range(0.9f, 1.35f)) }
        }
        // A few groups on their own inside the ring and on it.
        for (n in 0 until ISLANDS) {
            val a = shift + n * 2.4f; val r = 3.2f + (n * 5 % ISLANDS) * 0.55f; val x = cos(a) * r; val z = sin(a) * r
            drift(x, z, 0.45f, 5) { px, pz -> put(gravel, px, pz, dice.range(0.6f, 1.2f)) }
            drift(x, z, 0.4f, 5) { px, pz -> put(if (n % 3 == 0) vine else straw, px, pz, dice.range(0.7f, 1.1f)) }
        }
        // Calm middle-distance clusters behind the person (+z) and to the left (-x) so 360-degree views hold depth (IW-74 PM #3).
        val midSpots = listOf(
            -11.5f to 3.2f, -14.2f to -2.5f, -12.8f to 9.0f, -9.2f to 13.5f,
            -3.5f to 14.8f, 3.8f to 15.2f, 9.6f to 13.0f, -16.5f to 5.4f,
            -10.5f to -8.5f, 1.2f to 18.0f, -6.5f to 17.5f,
        )
        for ((idx, spot) in midSpots.withIndex()) {
            val (mx, mz) = spot
            drift(mx, mz, 1.35f, 7) { px, pz -> put(gravel, px, pz, dice.range(0.9f, 1.65f)) }
            drift(mx, mz, 1.55f, 12) { px, pz -> put(straw, px, pz, dice.range(0.9f, 1.5f)) }
            drift(mx, mz, 1.25f, 4) { px, pz -> put(if (idx % 2 == 0) thorn else dry, px, pz, dice.range(0.95f, 1.55f)) }
            if (idx % 3 == 0) drift(mx, mz, 0.9f, 4) { px, pz -> put(vine, px, pz, dice.range(0.9f, 1.35f)) }
        }
    }

    private fun Sowing.distance() {
        val far = bed("distant tufts", Grasses.distant(DesertPlants.STRAW), 0.12f, thinFirst = true)
        scatter(420, { between(15f, 44f) }) { x, z -> if (patch(x, z) > 0.6f) put(far, x, z, dice.range(0.7f, 1.1f) * (1 + hypot(x, z) * 0.01f)) }
    }

    private companion object {
        const val REACH = 19f
        const val ISLANDS = 11
    }
}

/** The one wind of a desert. The ripples of the fields and the lines of the painted ground both follow it. */
internal object Wind {
    private const val ALONG = 0.32f

    /** Direction of a ripple at a place, as an angle around y from +x toward +z. */
    fun angle(x: Float, z: Float, shift: Float) = ALONG + (Noise.value(x * 0.09f + shift, 5.5f, z * 0.09f) - 0.5f) * 1.5f

    /** The same as the yaw of a mesh that lies along local x. */
    fun heading(x: Float, z: Float, shift: Float) = -angle(x, z, shift)

    /** World x and z of a point [along] a row of ripples and [across] the rows. */
    fun place(along: Float, across: Float, shift: Float): Pair<Float, Float> {
        val c = cos(ALONG); val s = sin(ALONG); val q = across + 0.55f * sin(along * 0.4f + shift)
        return along * c - q * s to along * s + q * c
    }
}
