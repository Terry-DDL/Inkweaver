package dev.inkweaver.app.paint

import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.FormMesh
import dev.inkweaver.app.form.InflatedDrawing
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Paints a person's raw [InflatedDrawing] (while waiting and when there is no AI answer) so it reads
 * as their own ink strokes come to life rather than a grey felt cushion (IW-77):
 * - Ink pass: wet-edged sumi strokes, dry-brush (`feibai`) bristle skips, soft wash halo, warm backlit Xuan paper.
 * - Colour pass: mineral watercolor pigment running outward from the strokes with wet bloom edges into paper light.
 */
internal object DrawingPainter {
    private const val ATLAS_SIZE = 512

    private data class Seg(
        val ax: Float, val ay: Float,
        val dx: Float, val dy: Float,
        val invLen2: Float,
        val tx: Float, val ty: Float,
        val strokeIdx: Int,
        val u0: Float, val u1: Float,
    )

    private class StrokeField(val segs: List<Seg>) {
        /** Writes `[dist, tangentX, tangentY, strokeIdx, alongU]` into [out]. */
        fun nearest(x: Float, y: Float, out: FloatArray) {
            var bestD2 = Float.MAX_VALUE
            var btx = 1f; var bty = 0f; var bIdx = 0; var bu = 0f
            for (i in segs.indices) {
                val s = segs[i]
                val px = x - s.ax; val py = y - s.ay
                val h = ((px * s.dx + py * s.dy) * s.invLen2).coerceIn(0f, 1f)
                val qx = px - s.dx * h; val qy = py - s.dy * h
                val d2 = qx * qx + qy * qy
                if (d2 < bestD2) {
                    bestD2 = d2; btx = s.tx; bty = s.ty; bIdx = s.strokeIdx
                    bu = s.u0 + (s.u1 - s.u0) * h
                }
            }
            out[0] = if (bestD2 < 1e20f) sqrt(bestD2) else 1f
            out[1] = btx; out[2] = bty; out[3] = bIdx.toFloat(); out[4] = bu
        }
    }

    private fun buildField(strokes: List<FloatArray>, body: FormMesh): StrokeField {
        val segs = ArrayList<Seg>()
        for ((si, s) in strokes.withIndex()) {
            val pts = s.size / 2
            if (pts < 2) {
                if (pts == 1) segs += Seg(s[0], s[1], 0.02f, 0f, 2500f, 1f, 0f, si, 0f, 1f)
                continue
            }
            var total = 0f
            for (i in 0 until pts - 1) {
                total += sqrt((s[i * 2 + 2] - s[i * 2]) * (s[i * 2 + 2] - s[i * 2]) + (s[i * 2 + 3] - s[i * 2 + 1]) * (s[i * 2 + 3] - s[i * 2 + 1]))
            }
            val invTotal = 1f / max(total, 1e-4f)
            var acc = 0f
            for (i in 0 until pts - 1) {
                val ax = s[i * 2]; val ay = s[i * 2 + 1]
                val dx = s[i * 2 + 2] - ax; val dy = s[i * 2 + 3] - ay
                val l2 = dx * dx + dy * dy
                val l = sqrt(l2)
                if (l < 1e-5f) continue
                val u0 = acc * invTotal
                acc += l
                segs += Seg(ax, ay, dx, dy, 1f / l2, dx / l, dy / l, si, u0, acc * invTotal)
            }
        }
        // Fallback when an InflatedDrawing was constructed from a raw mesh without stroke polylines: use rim edges.
        if (segs.isEmpty()) {
            val p = body.positions
            val idx = body.indices
            for (t in idx.indices step 3) {
                val a = idx[t] * 3; val b = idx[t + 1] * 3; val c = idx[t + 2] * 3
                val za = abs(p[a + 2]); val zb = abs(p[b + 2]); val zc = abs(p[c + 2])
                if (za < 0.02f && zb < 0.02f) addRimSeg(segs, p[a], p[a + 1], p[b], p[b + 1])
                if (zb < 0.02f && zc < 0.02f) addRimSeg(segs, p[b], p[b + 1], p[c], p[c + 1])
                if (zc < 0.02f && za < 0.02f) addRimSeg(segs, p[c], p[c + 1], p[a], p[a + 1])
            }
        }
        return StrokeField(segs)
    }

    private fun addRimSeg(out: MutableList<Seg>, ax: Float, ay: Float, bx: Float, by: Float) {
        val dx = bx - ax; val dy = by - ay
        val l2 = dx * dx + dy * dy
        if (l2 < 1e-6f) return
        val l = sqrt(l2)
        out += Seg(ax, ay, dx, dy, 1f / l2, dx / l, dy / l, 0, 0f, 1f)
    }

    /**
     * Emits [drawing.body] into [target] (`PaintTexture.SKIN`) with planar UVs, backlit paper-and-ink
     * waiting vertex colours, and returns a [SkinPicture] where mineral colour runs in from the strokes.
     */
    fun paintBody(
        target: BatchBuffer,
        drawing: InflatedDrawing,
        body: FormMesh,
        palette: MoodPalette,
        seed: Long,
        cancel: CancelCheck = CancelCheck.NEVER,
        light: FloatArray = Painter.LIGHT,
    ): SkinPicture {
        val pos = body.positions
        val norm = body.normals
        val idx = body.indices
        val vc = pos.size / 3
        val b = body.bounds
        val spanX = (b.maxX - b.minX).coerceAtLeast(0.1f)
        val spanY = (b.maxY - b.minY).coerceAtLeast(0.1f)
        val maxZ = max(abs(b.maxZ), abs(b.minZ)).coerceAtLeast(0.05f)
        val pad = 0.04f
        val scaleU = 1f - 2f * pad
        val field = buildField(drawing.strokes, body)
        val night = WorldLight.isNight(palette)
        val mood = WorldLight.moodScale(palette)
        val rimTint = WorldLight.rimTint(palette)
        val paperHex = if (night) 0xcfd6e4 else 0xfaf3e2
        val paperRgb = Painter.rgb(paperHex)
        val inkPaperRgb = Painter.rgb(palette.inkPaper)
        val sumi = floatArrayOf(0.095f, 0.088f, 0.085f)

        // Vertex colours:
        // - `color` multiplies the SkinPicture atlas: luminous backlit Xuan paper with translucent rim glow (no dark grey felt!).
        // - `ink` is drawn directly while waiting: crisp wet-edged strokes, dry-brush streaks, and glowing paper light through it.
        val color = FloatArray(vc * 4)
        val ink = FloatArray(vc * 4)
        val uvOut = FloatArray(vc * 2)
        val q = FloatArray(5)
        val aim = light

        for (v in 0 until vc) {
            val o = v * 3
            val x = pos[o]; val y = pos[o + 1]; val z = pos[o + 2]
            val nx = norm[o]; val ny = norm[o + 1]; val nz = norm[o + 2]
            val u = pad + ((x - b.minX) / spanX) * scaleU
            val vv = pad + ((y - b.minY) / spanY) * scaleU
            uvOut[v * 2] = u; uvOut[v * 2 + 1] = vv

            val thinness = (1f - (abs(z) / maxZ).coerceIn(0f, 1f))
            val facing = nx * aim[0] + ny * aim[1] + nz * aim[2]
            val s = Painter.step(-0.35f, 0.65f, facing)
            // Backlit paper translucency: thin margins and sun-grazing edges glow softly with warm paper light.
            val glow = thinness * thinness * 0.14f + (1f - abs(nz)).coerceIn(0f, 1f) * 0.06f
            for (k in 0..2) {
                val baseLight = Painter.mix(0.88f, 1.00f, s)
                val lit = min(baseLight + glow * rimTint[k], 1.04f) * (if (night) min(mood[k] + 0.14f, 0.92f) else mood[k])
                color[v * 4 + k] = WorldLight.srgbToLinear(lit.coerceIn(0f, 1f))
            }
            color[v * 4 + 3] = 1f

            // Waiting ink pass: strokes with wet edges, dry brush, and warm paper light shining through.
            field.nearest(x, y, q)
            val dist = q[0]; val tx = q[1]; val ty = q[2]
            val along = x * tx + y * ty
            val across = -x * ty + y * tx
            val bristle = Noise.value(along * 7.5f + 2.3f, across * 28f + 5.1f, 1.7f)
            val edgeNoise = (Noise.cloud(x * 4.5f + 1.2f, y * 4.5f - 2.3f, 0.7f) - 0.5f) * 0.022f
            val dWarp = (dist + edgeNoise).coerceAtLeast(0f)
            // Wet-edge ink ring: darkest pooled ink along outer edge of stroke, slightly softer core, dry-brush skips.
            val coreStroke = 1f - smoothstep(0.020f, 0.048f, dWarp)
            val wetRim = smoothstep(0.014f, 0.030f, dWarp) * (1f - smoothstep(0.036f, 0.062f, dWarp))
            val drySkip = smoothstep(0.56f, 0.84f, bristle) * (0.38f + 0.45f * thinness)
            val strokeInk = ((coreStroke * 0.78f + wetRim * 0.45f) * (1f - drySkip * 0.55f)).coerceIn(0f, 0.94f)
            // Soft feathered ink wash halo bleeding out from the strokes into luminous backlit paper.
            val washReach = 0.22f + 0.14f * Noise.cloud(x * 2.3f - 1.9f, y * 2.3f + 4.1f, 3.3f)
            val halo = (1f - smoothstep(0.035f, washReach, dWarp)) * 0.28f * (1f - thinness * 0.45f)
            val paperLight = 0.95f + 0.08f * thinness + 0.04f * s
            val inkAmt = max(strokeInk, halo).coerceIn(0f, 0.94f)
            for (k in 0..2) {
                val pCol = (inkPaperRgb[k] * paperLight).coerceIn(0f, 1f)
                ink[v * 4 + k] = WorldLight.srgbToLinear(Painter.mix(pCol, sumi[k], inkAmt))
            }
            ink[v * 4 + 3] = 1f
        }

        val paint = Paint(color, ink)
        target.addPlain(pos, uvOut, idx, paint)

        // Bake the 512x512 watercolour-run-in atlas: when colour comes, mineral pigment runs in from the strokes.
        val pixels = IntArray(ATLAS_SIZE * ATLAS_SIZE)
        val paletteSet = choosePigments(seed)
        val pA = paletteSet[0]; val pB = paletteSet[1]; val pC = paletteSet[2]
        val bleedBase = (max(spanX, spanY) * 0.16f).coerceIn(0.18f, 0.52f)
        val strokeHalfW = (max(spanX, spanY) * 0.013f).coerceIn(0.022f, 0.048f)

        for (py in 0 until ATLAS_SIZE) {
            cancel.check()
            val vy = (py + 0.5f) / ATLAS_SIZE
            val wy = b.minY + ((vy - pad) / scaleU) * spanY
            val rowOff = py * ATLAS_SIZE
            for (px in 0 until ATLAS_SIZE) {
                val vx = (px + 0.5f) / ATLAS_SIZE
                val wx = b.minX + ((vx - pad) / scaleU) * spanX

                field.nearest(wx, wy, q)
                val dist = q[0]; val tx = q[1]; val ty = q[2]; val sIdx = q[3].toInt()
                val along = wx * tx + wy * ty
                val across = -wx * ty + wy * tx

                val cloud = Noise.cloud(wx * 2.2f + 3.1f, wy * 2.2f - 1.7f, (seed and 0xFF).toFloat() * 0.07f)
                val fine = Noise.value(wx * 9.5f + 5.7f, wy * 9.5f + 2.1f, 4.3f)
                val paperFiber = 0.965f + 0.055f * Noise.value(wx * 24f + 1.3f, wy * 24f - 4.7f, 2.9f)

                // Start from luminous sunlit Xuan paper light.
                var r = paperRgb[0] * paperFiber
                var g = paperRgb[1] * paperFiber
                var bl = paperRgb[2] * paperFiber

                // Mineral watercolor pigment running outward from the person's strokes into the paper.
                val reach = bleedBase * (0.58f + 0.85f * cloud)
                val dBleed = (dist + (fine - 0.5f) * 0.035f).coerceAtLeast(0f)
                val runT = 1f - smoothstep(strokeHalfW * 0.6f, reach, dBleed)
                if (runT > 0.005f) {
                    // Blend harmonious shan-shui mineral pigments smoothly across strokes.
                    val hueNoise = Noise.cloud(wx * 1.1f + sIdx * 0.7f, wy * 1.1f - 2.4f, 6.1f)
                    val m1 = smoothstep(0.28f, 0.72f, hueNoise)
                    val m2 = smoothstep(0.55f, 0.88f, cloud) * 0.45f
                    var pr = Painter.mix(Painter.mix(pA[0], pB[0], m1), pC[0], m2)
                    var pg = Painter.mix(Painter.mix(pA[1], pB[1], m1), pC[1], m2)
                    var pb = Painter.mix(Painter.mix(pA[2], pB[2], m1), pC[2], m2)
                    // Wet watercolor cauliflower rim right at the advancing front of the colour run.
                    val wetFront = smoothstep(0.08f, 0.28f, runT) * (1f - smoothstep(0.28f, 0.56f, runT))
                    pr *= (1f - wetFront * 0.18f)
                    pg *= (1f - wetFront * 0.16f)
                    pb *= (1f - wetFront * 0.12f)
                    val washAlpha = (runT * 0.76f + wetFront * 0.22f).coerceIn(0f, 0.86f)
                    r = Painter.mix(r, pr, washAlpha)
                    g = Painter.mix(g, pg, washAlpha)
                    bl = Painter.mix(bl, pb, washAlpha)
                }

                // Person's own ink strokes with wet pooled edges and dry-brush (`feibai`) bristle skips.
                val wEdge = strokeHalfW * (0.82f + 0.36f * Noise.value(along * 3.8f, across * 3.8f, sIdx * 1.3f))
                val bristle = Noise.value(along * 8.5f + sIdx * 2.1f, across * 44f + 3.7f, 1.9f)
                val edgeJit = (fine - 0.5f) * wEdge * 0.35f
                val dInk = (dist + edgeJit).coerceAtLeast(0f)
                val inStroke = 1f - smoothstep(wEdge * 0.65f, wEdge * 1.15f, dInk)
                val wetEdge = smoothstep(wEdge * 0.52f, wEdge * 0.92f, dInk) * (1f - smoothstep(wEdge * 1.00f, wEdge * 1.55f, dInk))
                val dryBrushBreak = smoothstep(0.54f, 0.82f, bristle) * (0.45f + 0.35f * smoothstep(0.4f, 0.9f, fine))
                val inkStrength = ((inStroke * 0.76f + wetEdge * 0.54f) * (1f - dryBrushBreak * 0.62f)).coerceIn(0f, 0.95f)
                if (inkStrength > 0.005f) {
                    // Rich warm-black wet ink border, slightly translucent grey-ink core.
                    val ir = sumi[0] * (1f - wetEdge * 0.25f)
                    val ig = sumi[1] * (1f - wetEdge * 0.25f)
                    val ib = sumi[2] * (1f - wetEdge * 0.22f)
                    r = Painter.mix(r, ir, inkStrength)
                    g = Painter.mix(g, ig, inkStrength)
                    bl = Painter.mix(bl, ib, inkStrength)
                }

                val ri = (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                val gi = (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                val bi = (bl.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                pixels[rowOff + px] = (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
            }
        }
        return SkinPicture(ATLAS_SIZE, ATLAS_SIZE, pixels)
    }

    /** Paints the raised calligraphic ink marks with wet edges, dry-brush breaks, and subtle mineral tint in colour. */
    fun paintMarks(marks: FormMesh, palette: MoodPalette, seed: Long, light: FloatArray = Painter.LIGHT): Paint {
        val pos = marks.positions
        val norm = marks.normals
        val vc = pos.size / 3
        val color = FloatArray(vc * 4)
        val ink = FloatArray(vc * 4)
        val paperRgb = Painter.rgb(palette.inkPaper)
        val accent = choosePigments(seed)[0]
        val aim = light
        for (v in 0 until vc) {
            val o = v * 3
            val x = pos[o]; val y = pos[o + 1]; val z = pos[o + 2]
            val nx = norm[o]; val ny = norm[o + 1]; val nz = norm[o + 2]
            val facing = (nx * aim[0] + ny * aim[1] + nz * aim[2]).coerceIn(-1f, 1f)
            val edge = (1f - abs(nz)).coerceIn(0f, 1f)
            val bristle = Noise.value(x * 16f + 1.7f, y * 16f - 2.9f, z * 12f + 0.5f)
            val dryGap = smoothstep(0.70f, 0.92f, bristle) * (0.28f + 0.22f * max(0f, facing))
            // Wet pooled edge along the stroke rim (darkest at glancing edge), subtle wet sheen on crest.
            val wetRim = edge * edge * 0.08f
            val sheen = smoothstep(0.35f, 0.90f, facing) * 0.09f
            for (k in 0..2) {
                val sumi = (0.10f - wetRim + sheen).coerceIn(0.05f, 0.24f)
                val inkC = Painter.mix(sumi, paperRgb[k] * 0.88f, dryGap)
                // In colour pass, a subtle mineral sheen bleeds along the wet ink stroke.
                val colC = Painter.mix(inkC, accent[k] * 0.42f, 0.22f * (1f - dryGap))
                ink[v * 4 + k] = WorldLight.srgbToLinear(inkC)
                color[v * 4 + k] = WorldLight.srgbToLinear(colC)
            }
            ink[v * 4 + 3] = 1f
            color[v * 4 + 3] = 1f
        }
        return Paint(color, ink)
    }

    private fun choosePigments(seed: Long): Array<FloatArray> {
        val sets = arrayOf(
            arrayOf(Painter.rgb(0x3a7ca5), Painter.rgb(0x4c9a7c), Painter.rgb(0xd89d48)), // azurite + malachite + ochre
            arrayOf(Painter.rgb(0xc85838), Painter.rgb(0xdfaa4e), Painter.rgb(0x3d7b8c)), // cinnabar + gold + mineral teal
            arrayOf(Painter.rgb(0x488f68), Painter.rgb(0x3c6f9c), Painter.rgb(0xd48e58)), // jade + indigo + warm sienna
        )
        return sets[Math.floorMod(seed, sets.size.toLong()).toInt()]
    }

    private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
