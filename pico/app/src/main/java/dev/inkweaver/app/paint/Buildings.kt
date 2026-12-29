package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.paint.StandingBrush.PLASTER_EAVE
import dev.inkweaver.app.paint.StandingBrush.PLASTER_FOOT
import dev.inkweaver.app.paint.StandingBrush.PLASTER_LIT
import dev.inkweaver.app.paint.StandingBrush.STONE_BASE
import dev.inkweaver.app.paint.StandingBrush.STONE_TOP
import dev.inkweaver.app.paint.StandingBrush.WOOD_CEDAR
import dev.inkweaver.app.paint.StandingBrush.WOOD_EAVE_SHADE
import dev.inkweaver.app.paint.StandingBrush.WOOD_LACQUER
import dev.inkweaver.app.paint.StandingBrush.WOOD_OCHRE
import dev.inkweaver.app.paint.StandingBrush.WOOD_ROSEWOOD
import dev.inkweaver.app.paint.StandingBrush.WOOD_WALNUT
import dev.inkweaver.app.paint.StandingBrush.eaveShadedBox
import dev.inkweaver.app.paint.StandingBrush.eaveShadedColumn
import dev.inkweaver.app.paint.StandingBrush.mixColor
import dev.inkweaver.app.paint.StandingBrush.shadedBox
import dev.inkweaver.app.paint.StandingBrush.shadedColumn
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Pavilion, house, pagoda, bridge, boat and lantern: varied lacquer/cedar timber, eave-shaded plaster and curved azurite tiles. */
internal object Buildings {
    private const val TURN = 2 * PI.toFloat()
    private const val PAVILION_LAMP_Y = 1.76f
    private const val PAVILION_LAMP_Z = 0.88f
    private const val SPILL_REACH = 2f
    private val SPILL_RGB = Painter.rgb(0xeeb262).map { Painter.linear(it) }

    internal class Window(
        val x: Float, val y: Float, val z: Float, val halfWidth: Float, val halfHeight: Float, val yaw: Float = 0f,
        val lit: Boolean = true, val panes: Int = 1,
    ) {
        fun paper(mesh: MeshBuffer, detailed: Boolean) = with(mesh) {
            fun point(u: Float, v: Float): Int {
                val across = u * halfWidth
                return vertex(x + cos(yaw) * across, y + v * halfHeight, z - sin(yaw) * across)
            }
            val cells = if (detailed && lit) panes else 1
            val step = 2f / cells
            for (row in 0 until cells) for (col in 0 until cells) {
                val u = -1f + col * step
                val v = -1f + row * step
                val bias = Noise.value(x * 5f + col * 2f, y * 7f + row * 3f, z * 9f) - 0.5f
                color(if (lit) Openings.paperGlow(bias * 0.10f) else 0xc9bca0)
                val a = point(u, v); val b = point(u + step, v)
                val c = point(u + step, v + step); val d = point(u, v + step)
                val weight = 0.98f - 0.30f * kotlin.math.abs(v + step * 0.5f + 0.22f) + bias * 0.14f
                color(if (lit) Openings.paperGlow(weight) else 0xded2b5)
                val heart = point(u + step * (0.5f + bias * 0.22f), v + step * 0.39f)
                triangle(a, b, heart); triangle(b, c, heart); triangle(c, d, heart); triangle(d, a, heart)
            }
        }

        fun lattice(mesh: MeshBuffer) = with(mesh) {
            color(WOOD_WALNUT)
            val depth = 0.012f
            val beam = minOf(0.014f, halfWidth * 0.09f)
            val sx = x + sin(yaw) * depth
            val sz = z + cos(yaw) * depth
            fun strip(u: Float, v: Float, w: Float, h: Float) {
                fun p(a: Float, b: Float) = vertex(sx + cos(yaw) * (u + a), y + v + b, sz - sin(yaw) * (u + a))
                val a = p(-w, -h); val b = p(w, -h); val c = p(w, h); val d = p(-w, h)
                triangle(a, b, c); triangle(a, c, d)
            }
            for (k in 1 until panes) {
                val u = halfWidth * (2f * k / panes - 1f)
                val v = halfHeight * (2f * k / panes - 1f)
                strip(u, 0f, beam, halfHeight)
                strip(0f, v, halfWidth, beam)
            }
        }
    }

    internal val hutWindow = Window(0.46f, 0.88f, 0.81f, 0.25f, 0.22f, panes = 4)
    private val houseWindows = listOf(-1f, 1f).flatMap { z ->
        listOf(-1f, 1f).map { x -> Window(x, 1.2f, z * 1.025f, 0.34f, 0.36f, if (z > 0f) 0f else TURN / 2, x != z, panes = 4) }
    }

    internal fun radialWindow(face: Int, r: Float, y: Float, wide: Float, high: Float, lit: Boolean = true, turn: Float = 0f, panes: Int = 1): Window {
        val yaw = face * TURN / 6 + TURN / 4 + turn
        return Window(sin(yaw) * r, y, cos(yaw) * r, wide, high, yaw, lit, panes)
    }

    private val pagodaWindows = buildList {
        var y = 0.2f
        for (floor in 0 until 5) {
            val s = 1 - 0.135f * floor
            val r = 0.95f * s * cos(TURN / 12) + 0.024f
            add((1..5 step 2).map {
                val lit = floor == 0 || (floor == 2 && it != 3)
                radialWindow(it, r, y + 0.45f, 0.15f * s, 0.3f * s, lit, turn = TURN / 12, panes = 2)
            })
            y += 1.36f - 0.06f * floor
        }
    }

    /** The unshaded pieces of these items are their paper only. */
    fun ItemBuilder.windows(windows: List<Window>) {
        val lit = windows.filter { it.lit }
        val quiet = windows.filterNot { it.lit }
        if (lit.isNotEmpty()) solid(shade = 0f, line = 0f) { lit.forEach { it.paper(this, level < 2) } }
        if (quiet.isNotEmpty()) solid(line = 0f) { quiet.forEach { it.paper(this, false) } }
    }

    private class Lamp(val x: Float, val y: Float, val z: Float, val yaw: Float? = null)

    internal fun lighting(kind: WorldKind, palette: MoodPalette, place: (FloatArray) -> FloatArray): PaperLighting? {
        fun fromWindows(windows: List<Window>) = windows.filter { it.lit }.map { Lamp(it.x, it.y, it.z, it.yaw) }
        val lamps = when (kind) {
            WorldKind.HOUSE -> fromWindows(houseWindows)
            WorldKind.HUT -> fromWindows(listOf(hutWindow))
            WorldKind.PAGODA -> fromWindows(pagodaWindows.flatten())
            WorldKind.PAVILION -> listOf(Lamp(0f, PAVILION_LAMP_Y, PAVILION_LAMP_Z))
            WorldKind.STONE_LANTERN -> listOf(Lamp(0f, Garden.LANTERN_PAPER_Y, 0f))
            else -> return null
        }
        val strength = when {
            WorldLight.isNight(palette) -> 1f
            WorldLight.isDusk(palette) -> 0.7f
            else -> 0f
        }
        val worldLamps = if (strength == 0f) emptyList() else lamps.map { lamp ->
            val yaw = lamp.yaw
            val position = place(floatArrayOf(lamp.x, lamp.y, lamp.z))
            val f = yaw?.let { place(floatArrayOf(lamp.x + sin(it), lamp.y, lamp.z + cos(it))) }
            val dx = if (f == null) 0f else f[0] - position[0]
            val dz = if (f == null) 0f else f[2] - position[2]
            val d = sqrt(dx * dx + dz * dz).coerceAtLeast(1e-6f)
            PaperLighting.Source(position[0], position[1], position[2], dx / d, dz / d)
        }
        return PaperLighting(strength, worldLamps)
    }

    internal class PaperLighting(private val strength: Float, private val sources: List<Source>) {
        class Source(val x: Float, val y: Float, val z: Float, val fx: Float, val fz: Float) {
            fun falloff(px: Float, py: Float, pz: Float): Float {
                val dx = px - x; val dy = py - y; val dz = pz - z
                val reach = (1f - (dx * dx + dy * dy + dz * dz) / (SPILL_REACH * SPILL_REACH)).coerceAtLeast(0f)
                val forward = if (fx == 0f && fz == 0f) 1f else Painter.step(-0.12f, 0.44f, dx * fx + dz * fz)
                return reach * reach * forward
            }
        }

        fun paint(
            painter: Painter, piece: Piece, pigment: Pigment, positions: FloatArray, normals: FloatArray,
            viewer: FloatArray, local: FloatArray,
        ): Paint {
            if (piece.brush.shade == 0f) {
                val paper = Painter.rgb(0xdacdb1)
                val colors = piece.mesh.colors
                val tint = Pigment.Each(FloatArray(colors.size) { i ->
                    Painter.mix(paper[i % 3] * (0.88f + 0.12f * colors[i / 3 * 3 + 1]), colors[i], strength)
                })
                return painter.paint(positions, normals, tint, viewer, local, Brush(shade = 1f - strength, scenery = 1f))
            }
            val paint = painter.paint(positions, normals, pigment, viewer, local, piece.brush)
            if (sources.isEmpty()) return paint
            for (i in positions.indices step 3) {
                val ny = normals[i + 1]
                if (kotlin.math.abs(ny) < 0.1f) continue
                val x = positions[i]; val y = positions[i + 1]; val z = positions[i + 2]
                val light = sources.maxOf { it.falloff(x, y, z) * ((it.y - y) * ny).coerceIn(0f, 1f) } * strength * 0.19f
                for (k in 0..2) {
                    val j = i / 3 * 4 + k
                    paint.color[j] += (1f - paint.color[j]) * SPILL_RGB[k] * light
                }
            }
            return paint
        }

        /** A feathered ground wash, following terrain like the contact shadow. */
        fun ground(out: Batches, layer: PaintLayer, land: Land) {
            for (lamp in sources) {
                val y = land.height(lamp.x, lamp.z)
                val dy = lamp.y - y
                if (dy !in 0f..<SPILL_REACH) continue
                val radius = sqrt(SPILL_REACH * SPILL_REACH - dy * dy)
                val cx = lamp.x + lamp.fx * radius * 0.44f
                val cz = lamp.z + lamp.fz * radius * 0.44f
                val extent = radius * if (lamp.fx == 0f && lamp.fz == 0f) 1f else 0.56f
                val sides = 8
                val positions = FloatArray((1 + sides * 2) * 3)
                val color = FloatArray((1 + sides * 2) * 4)
                val ink = FloatArray(color.size)
                val triangles = IntArray(sides * 9)
                for (i in 0..sides * 2) {
                    val a = (i - 1) % sides * TURN / sides
                    val r = when (i) { 0 -> 0f; in 1..sides -> extent * 0.52f; else -> extent }
                    val x = cx + r * cos(a); val z = cz + r * sin(a)
                    val h = land.height(x, z)
                    positions[i * 3] = x; positions[i * 3 + 1] = h + 0.026f; positions[i * 3 + 2] = z
                    for (k in 0..2) color[i * 4 + k] = SPILL_RGB[k]
                    if (i <= sides && land.onTop(x, z)) {
                        color[i * 4 + 3] = lamp.falloff(x, h, z) * strength * if (i == 0) 0.39f else 0.24f
                    }
                }
                for (i in 1..sides) {
                    val next = i % sides + 1
                    intArrayOf(0, i, next, i, i + sides, next + sides, i, next + sides, next)
                        .copyInto(triangles, (i - 1) * 9)
                }
                if (color[3] > 0f) out.of(PaintTexture.GRAIN, layer, clear = true, open = true)
                    .addPlain(positions, null, triangles, Paint(color, ink))
            }
        }
    }

    fun pavilion(b: ItemBuilder) = with(b) {
        solid {
            // Grounded stone plinth (skirt extends cleanly on slopes in Placer without protruding under stilts).
            shadedColumn(0f, -0.08f, 0.16f, 0f, 1.98f, 1.94f, 6, STONE_BASE, STONE_TOP)
            shadedColumn(0f, 0.16f, 0.32f, 0f, 1.72f, 1.72f, 6, PLASTER_FOOT, PLASTER_LIT)
        }
        solid(line = 0.8f) {
            for (i in 0 until 6) {
                val a = i * TURN / 6
                val pillarBase = if (i % 2 == 0) WOOD_LACQUER else WOOD_ROSEWOOD
                val sides = pick(8, 6, 4, 3)
                // Pillars stay richly coloured below and drop into crisp eave shadow right beneath the roof.
                if (level < 2) {
                    eaveShadedColumn(cos(a) * 1.38f, 0.3f, 2.5f, -sin(a) * 1.38f, 0.085f, 0.075f, sides, pillarBase, WOOD_EAVE_SHADE, shadowStart = 0.68f, footHex = WOOD_WALNUT)
                } else {
                    shadedColumn(cos(a) * 1.38f, 0.3f, 2.5f, -sin(a) * 1.38f, 0.085f, 0.075f, sides, pillarBase, WOOD_EAVE_SHADE)
                }
            }
        }
        if (level < 3) solid(line = if (level < 2) 0.6f else 0f) {
            for (i in 0 until 6) {
                val a = (i + 0.5f) * TURN / 6
                val r = 1.38f * cos(TURN / 12)
                val x = cos(a) * r; val z = -sin(a) * r
                val yaw = a + TURN / 4
                // Deep shaded walnut frieze beam and warm honey-ochre trim tucked under the overhanging eaves.
                shadedBox(x, 2.32f, z, 0.69f, 0.09f, 0.045f, WOOD_WALNUT, WOOD_EAVE_SHADE, yaw)
                if (level < 2) { color(WOOD_OCHRE); box(x, 2.17f, z, 0.62f, 0.02f, 0.025f, yaw) }
                // The side toward the viewer stays open.
                if (i != 4) {
                    shadedBox(x, 0.78f, z, 0.66f, 0.035f, 0.04f, WOOD_CEDAR, WOOD_OCHRE, yaw)
                    if (level < 2) {
                        shadedBox(x, 0.52f, z, 0.66f, 0.025f, 0.03f, WOOD_WALNUT, WOOD_CEDAR, yaw)
                        for (k in -2..2) {
                            val tint = if (k % 2 == 0) WOOD_CEDAR else WOOD_ROSEWOOD
                            shadedBox(x + cos(yaw) * k * 0.26f, 0.55f, z - sin(yaw) * k * 0.26f, 0.018f, 0.23f, 0.018f, WOOD_WALNUT, tint, yaw)
                        }
                    }
                }
            }
        }
        solid(dark = 0.05f) { roof(2.42f, 2.26f, 1.32f, 6, pick(6, 4, 2, 2), pick(6, 4, 3, 2), lift = 0.52f) }
        ribs(2.42f, 2.26f, 1.32f, 6, lift = 0.52f)
        finial(3.74f, 0.15f)
        solid(shade = 0f, line = 0f) {
            lathe(5, pick(8, 7, 6, 5), { ring, side ->
                val light = 1f - kotlin.math.abs(ring - 2) * 0.30f
                color(Openings.paperGlow(light), if (side % 2 == 0) 0.95f else 1f)
            }) { ring, a ->
                val h = (2 - ring) * 0.08f
                val r = when (ring) { 0, 4 -> 0f; 2 -> 0.12f; else -> 0.106f }
                floatArrayOf(r * cos(a), PAVILION_LAMP_Y + h, PAVILION_LAMP_Z - r * sin(a))
            }
        }
        solid(line = 0f) {
            color(WOOD_WALNUT)
            column(0f, PAVILION_LAMP_Y + 0.14f, 2.55f, PAVILION_LAMP_Z, 0.016f, 0.012f, 4)
            val capSides = pick(6, 6, 5, 4)
            column(0f, PAVILION_LAMP_Y + 0.109f, PAVILION_LAMP_Y + 0.153f, PAVILION_LAMP_Z, 0.071f, 0.052f, capSides)
            column(0f, PAVILION_LAMP_Y - 0.161f, PAVILION_LAMP_Y - 0.111f, PAVILION_LAMP_Z, 0.046f, 0.065f, capSides)
        }
    }

    /** Round ridge tiles on the sweeping corners of a roof, graded from deep ink slate to sunlit tip. */
    private fun ItemBuilder.ribs(y: Float, r: Float, h: Float, corners: Int, lift: Float = 0.52f) {
        if (level > 1) return
        solid(dark = 0.05f, line = 0.7f) {
            for (i in 0 until corners) {
                val a = i * TURN / corners
                val path = FloatArray(5 * 3) {
                    val u = 0.06f + (it / 3) * 0.24f
                    val q = r * u.pow(1.18f)
                    when (it % 3) {
                        0 -> cos(a) * q
                        1 -> y + h * (1 - u.pow(0.58f)) + u.pow(2.85f) * h * lift + 0.02f
                        else -> -sin(a) * q
                    }
                }
                tube(path, pick(6, 4), 4) { t ->
                    mixColor(TILE_INK, TILE_SUN, 0.20f + 0.72f * t)
                    0.044f + 0.014f * t
                }
            }
        }
    }

    private fun ItemBuilder.finial(y: Float, r: Float) = solid(line = 0.8f) {
        shadedColumn(0f, y - 0.12f, y + 0.04f, 0f, r * 1.1f, r * 0.6f, pick(8, 6, 4, 3), WOOD_WALNUT, GOLD)
        color(0xc4452c); ball(0f, y + r, 0f, r, r * 1.05f, r, pick(6, 4, 3, 2), pick(8, 6, 5, 4))
    }

    fun house(b: ItemBuilder) = with(b) {
        solid {
            // Grounded stone plinth (extends automatically on slopes in Placer).
            shadedBox(0f, 0.06f, 0f, 1.78f, 0.14f, 1.28f, STONE_BASE, STONE_TOP)
            // Warm rice-paper plaster walls with crisp cool shadow band right under the overhanging eaves.
            eaveShadedBox(0f, 0.18f, 2.12f, 0f, 1.5f, 1f, PLASTER_LIT, PLASTER_EAVE, shadowStart = 0.62f, footHex = PLASTER_FOOT)
        }
        solid(line = 0.7f) {
            for (x in floatArrayOf(-1.5f, -0.5f, 0.5f, 1.5f)) for (z in floatArrayOf(-1f, 1f)) {
                val base = if (kotlin.math.abs(x) > 1f) WOOD_LACQUER else WOOD_CEDAR
                shadedBox(x, 0.24f, z, 0.066f, 0.07f, 0.066f, STONE_BASE, STONE_TOP)
                eaveShadedBox(x, 0.31f, 2.13f, z, 0.06f, 0.06f, base, WOOD_EAVE_SHADE, shadowStart = 0.78f)
            }
            for (z in floatArrayOf(-1.02f, 1.02f)) shadedBox(0f, 2f, z, 1.56f, 0.08f, 0.06f, WOOD_WALNUT, WOOD_EAVE_SHADE)
        }
        solid(line = if (level < 2) 0.5f else 0f) {
            // Door leaves and lattice on both long sides.
            for (z in floatArrayOf(-1f, 1f)) {
                shadedBox(-0.2f, 0.95f, z * 1.02f, 0.18f, 0.74f, 0.03f, WOOD_CEDAR, WOOD_WALNUT)
                shadedBox(0.2f, 0.95f, z * 1.02f, 0.18f, 0.74f, 0.03f, WOOD_ROSEWOOD, WOOD_WALNUT)
            }
            if (level < 2) houseWindows.forEach { it.lattice(this) }
        }
        windows(houseWindows)
        val stretch = 1.02f; val deep = 0.94f; val ridge = 0.95f; val r = 2.22f
        solid(dark = 0.05f) {
            roof(2.05f, r, 1.22f, 4, pick(8, 6, 4, 2), pick(6, 4, 3, 2), TURN / 8, stretch, deep, ridge, 0.38f)
        }
        if (level < 3) solid(dark = 0.05f, line = 0.8f) {
            tube(floatArrayOf(-1.22f, 3.46f, 0f, -0.9f, 3.28f, 0f, 0f, 3.24f, 0f, 0.9f, 3.28f, 0f, 1.22f, 3.46f, 0f), pick(10, 7, 5), pick(6, 5, 4)) { t ->
                mixColor(TILE_INK, TILE_SUN, kotlin.math.abs(t - 0.5f) * 1.5f + 0.2f)
                0.072f
            }
        }
    }

    fun pagoda(b: ItemBuilder) = with(b) {
        solid { shadedColumn(0f, -0.08f, 0.2f, 0f, 1.48f, 1.4f, 6, STONE_BASE, STONE_TOP) }
        var y = 0.2f
        for (i in 0 until 5) {
            val s = 1 - 0.135f * i
            solid {
                if (level < 2) {
                    eaveShadedColumn(0f, y, y + 1.0f, 0f, 0.95f * s, 0.92f * s, 6, PLASTER_LIT, PLASTER_EAVE, shadowStart = 0.60f, footHex = PLASTER_FOOT)
                } else {
                    shadedColumn(0f, y, y + 1.0f, 0f, 0.95f * s, 0.92f * s, 6, PLASTER_LIT, PLASTER_EAVE)
                }
            }
            solid(line = if (level < 2) 0.6f else 0f) {
                for (k in 0 until 6) {
                    val a = k * TURN / 6
                    val colBase = if ((i + k) % 2 == 0) WOOD_LACQUER else WOOD_CEDAR
                    shadedColumn(cos(a) * 0.96f * s, y, y + 1.02f, -sin(a) * 0.96f * s, 0.055f, 0.055f, pick(5, 4, 3, 3), colBase, WOOD_EAVE_SHADE)
                    if (level < 2) {
                        val f = a + TURN / 12
                        val r = 0.95f * s * cos(TURN / 12)
                        if (k % 2 == 0) shadedBox(cos(f) * r, y + 0.45f, -sin(f) * r, 0.15f * s, 0.3f * s, 0.025f, WOOD_WALNUT, WOOD_EAVE_SHADE, f + TURN / 4)
                        shadedBox(cos(f) * r * 1.09f, y + 0.17f, -sin(f) * r * 1.09f, 0.5f * s, 0.022f, 0.022f, WOOD_WALNUT, WOOD_OCHRE, f + TURN / 4)
                    }
                }
                if (level < 2) pagodaWindows[i].forEach { it.lattice(this) }
            }
            windows(if (level < 2) pagodaWindows[i] else pagodaWindows[i].filter { it.lit })
            solid(dark = 0.05f) { roof(y + 0.95f, 1.72f * s, 0.62f * s, 6, pick(4, 2, 2, 1), pick(4, 3, 2, 1), lift = 0.60f) }
            y += 1.36f - 0.06f * i
        }
        solid(line = 0.8f) {
            shadedColumn(0f, y - 0.35f, y + 0.95f, 0f, 0.06f, 0.025f, pick(6, 5, 4, 3), WOOD_WALNUT, GOLD)
            if (level < 3) for (k in 0 until 3) {
                color(GOLD)
                ball(0f, y + 0.12f + k * 0.24f, 0f, 0.17f - k * 0.035f, 0.05f, 0.17f - k * 0.035f, 3, pick(6, 5, 4))
            }
        }
    }

    fun bridge(b: ItemBuilder) = with(b) {
        fun arch(u: Float) = 1.05f * (1 - u * u)
        val planks = pick(19, 13, 9, 6)
        val plankWood = intArrayOf(0xa87446, 0x865636, 0xb88654, 0x75492e)
        solid {
            // Grounded stone abutments anchoring both bridge ends solidly onto the banks.
            for (side in floatArrayOf(-1f, 1f)) {
                shadedBox(side * 2.18f, 0.02f, 0f, 0.20f, 0.10f, 0.62f, STONE_BASE, STONE_TOP)
            }
            for (i in 0 until planks) {
                val u = i * 2f / (planks - 1) - 1
                val topHex = plankWood[i % plankWood.size]
                val slope = kotlin.math.atan(-2.1f * u / 2.3f)
                shadedBox(u * 2.18f, arch(u) + 0.02f, 0f, 2.18f / (planks - 1) * 1.02f / cos(slope), 0.055f, 0.6f, WOOD_WALNUT, topHex, 0f, slope)
            }
        }
        solid(line = 0.8f) {
            for (z in floatArrayOf(-0.6f, 0.6f)) {
                val posts = pick(9, 7, 5, 3)
                for (i in 0 until posts) {
                    val u = i * 2f / (posts - 1) - 1
                    shadedBox(u * 2.18f, arch(u) + 0.36f, z, 0.032f, 0.4f, 0.032f, WOOD_WALNUT, WOOD_LACQUER)
                    if (level < 2) { color(GOLD); dot(u * 2.18f, arch(u) + 0.8f, z, 0.05f) }
                }
                fun rail(h: Float, r: Float, hex: Int) {
                    color(hex)
                    tube(FloatArray(21) { val u = (it / 3) / 3f - 1; when (it % 3) { 0 -> u * 2.18f; 1 -> arch(u) + h; else -> z } }, pick(14, 9, 6, 4), pick(5, 4, 3, 3)) { r }
                }
                rail(0.68f, 0.042f, WOOD_LACQUER)
                if (level < 3) rail(0.36f, 0.026f, WOOD_CEDAR)
            }
        }
    }

    fun boat(b: ItemBuilder) = with(b) {
        val n = pick(18, 12, 8, 5)
        val m = pick(7, 6, 5, 4)
        fun hull(u: Float, a: Float, inset: Float): FloatArray {
            val w = (0.44f - inset) * sqrt((1 - kotlin.math.abs(u).pow(2.4f)).coerceAtLeast(0.02f))
            val rim = 0.16f + 0.42f * u * u
            return floatArrayOf(u * (1.62f - inset), rim - sin(a) * (0.27f - inset * 0.7f), cos(a) * w)
        }
        solid(dark = 0.1f) {
            val base = vertexCount
            for (side in 0..1) for (i in 0..n) for (j in 0..m) {
                color(if (side == 0) 0x6f442c else 0xa67a50)
                hull(i * 2f / n - 1, PI.toFloat() * j / m, side * 0.06f).let { vertex(it[0], it[1], it[2]) }
            }
            val row = m + 1
            val inner = (n + 1) * row
            for (j in 0 until m) {
                val bow = base + j; val stern = base + n * row + j
                triangle(bow, bow + inner, bow + inner + 1); triangle(bow, bow + inner + 1, bow + 1)
                triangle(stern, stern + inner + 1, stern + inner); triangle(stern, stern + 1, stern + inner + 1)
            }
            for (i in 0 until n) {
                for (j in 0 until m) {
                    val a = base + i * row + j; val c = a + row
                    triangle(a, a + 1, c + 1); triangle(a, c + 1, c)
                    triangle(a + inner, c + inner + 1, a + inner + 1); triangle(a + inner, c + inner, c + inner + 1)
                }
                val a = base + i * row; val c = a + row
                triangle(a, c, c + inner); triangle(a, c + inner, a + inner)
                val e = a + m; val f = c + m
                triangle(e, f + inner, f); triangle(e, e + inner, f + inner)
            }
        }
        solid(line = 0.8f) {
            val arcs = pick(10, 7, 5, 4)
            val hoops = pick(6, 4, 3, 2)
            for (i in 0 until hoops) {
                val x0 = -0.55f + 1.1f * i / hoops; val x1 = -0.55f + 1.1f * (i + 1) / hoops
                for (s in 0..1) {
                    val r = 0.4f - s * 0.03f
                    val first = vertexCount
                    color(if (s == 1) 0x5c3e26 else if (i % 2 == 0) 0x3a6a82 else 0x568aa2)
                    for (k in 0..arcs) {
                        val a = PI.toFloat() * k / arcs
                        vertex(x0, 0.18f + sin(a) * r * 1.15f, cos(a) * r); vertex(x1, 0.18f + sin(a) * r * 1.15f, cos(a) * r)
                    }
                    for (k in 0 until arcs) {
                        val a = first + k * 2
                        if (s == 0) { triangle(a, a + 1, a + 3); triangle(a, a + 3, a + 2) } else { triangle(a, a + 3, a + 1); triangle(a, a + 2, a + 3) }
                    }
                }
            }
        }
        if (level < 3) solid(dark = 0.1f, line = 0.5f) {
            color(0x8a5a3a)
            tube(floatArrayOf(-0.95f, 1.0f, 0.12f, -1.2f, 0.42f, 0.32f, -1.42f, -0.1f, 0.5f), pick(6, 4, 3), pick(5, 4, 3)) { 0.02f + 0.02f * it }
        }
    }

    /** Glows, so it keeps its own colours and takes no shadow. Ribbed silk body with a gently swaying tassel. */
    fun lantern(b: ItemBuilder) = with(b) {
        val rings = pick(7, 5, 4, 3); val sides = pick(12, 10, 8, 6)
        solid(dark = -0.1f, shade = 0f, line = 0f) {
            // Subtle melon-ribbed silk lantern shell with warm candle heart fading to deep lacquer-red poles.
            lathe(
                rings + 1,
                sides,
                { n, s ->
                    val up = cos(PI.toFloat() * n / rings)
                    val warm = (1f - up * up).let { it * it }
                    val rib = if (s % 2 == 0) 0.94f else 1.0f
                    color(
                        Painter.mix(0.76f, 1.0f, warm) * rib,
                        Painter.mix(0.20f, 0.76f, warm) * rib,
                        Painter.mix(0.08f, 0.36f, warm) * rib,
                    )
                },
            ) { n, a ->
                val phi = PI.toFloat() * n / rings
                val sinP = sin(phi); val cosP = cos(phi)
                val flute = 1f + 0.045f * kotlin.math.abs(sin(a * (sides / 2)))
                val r = 0.21f * sinP * flute
                floatArrayOf(cos(a) * r, cosP * 0.255f, -sin(a) * r)
            }
            // Flared lacquer wooden crown and base collar.
            val capSides = pick(8, 6, 5, 4)
            color(0x7c2418)
            column(0f, 0.232f, 0.282f, 0f, 0.095f, 0.072f, capSides)
            column(0f, -0.282f, -0.232f, 0f, 0.076f, 0.095f, capSides)
            // Gently S-curved flowing silk tassel (replaces straight cone).
            tube(
                floatArrayOf(0f, -0.278f, 0f, 0.018f, -0.355f, 0.010f, -0.014f, -0.435f, -0.008f, 0.006f, -0.515f, 0.004f),
                pick(3, 2, 2, 1),
                pick(4, 4, 3, 3),
            ) { t ->
                color(if (t < 0.28f) 0xc43a24 else 0xdfa948)
                0.014f + 0.016f * sin(t * PI.toFloat() * 0.85f)
            }
        }
    }
}
