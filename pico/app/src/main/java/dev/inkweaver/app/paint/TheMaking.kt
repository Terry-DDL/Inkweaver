package dev.inkweaver.app.paint

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.content.smoothstep
import dev.inkweaver.app.form.Land
import dev.inkweaver.app.paint.WorldInMaking.Part
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Vertex-coloured triangles of one ink shape. Pure Kotlin. */
internal class InkShape {
    val positions = ArrayList<Vector3>()
    val colors = ArrayList<Color4>()
    val indices = ArrayList<Int>()
    /** One for each point, only for a shape that shows a picture. */
    val uvs = ArrayList<Vector2>()
    val triangles: Int get() = indices.size / 3

    fun point(x: Float, y: Float, z: Float, rgb: FloatArray, alpha: Float): Int {
        positions += Vector3(x, y, z)
        colors += Color4(rgb[0], rgb[1], rgb[2], alpha)
        return positions.size - 1
    }

    fun tri(a: Int, b: Int, c: Int) { indices += a; indices += b; indices += c }
    fun quad(a: Int, b: Int, c: Int, d: Int) { tri(a, b, c); tri(a, c, d) }

    fun data(): PreparedMeshData {
        var x = 0.01f; var y = 0.01f; var z = 0.01f
        for (p in positions) { x = maxOf(x, kotlin.math.abs(p.x)); y = maxOf(y, kotlin.math.abs(p.y)); z = maxOf(z, kotlin.math.abs(p.z)) }
        return PreparedMeshData(
            MeshModel(positions = positions, triangleIndices = indices, normals = null, uv0 = uvs.takeIf { it.size == positions.size }, colors = colors),
            BoundingBox(Vector3.ZERO, Vector3(x, y, z)),
        )
    }
}

/** A drawn ink mesh that is shown only while it can be seen. */
internal class InkPiece(
    name: String, shape: InkShape, order: DrawOrderGroup, at: Int, parent: Entity,
    picture: TextureResource? = null, sampler: MaterialTextureSampler? = null,
) {
    private val mesh: MeshResource = PaintedBatchRenderer.uploadMesh(shape.data(), "inkweaver_$name")
    private val material: UnlitMaterial =
        PaintedBatchRenderer.makeMaterial(picture, sampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f)
    private var opacity = 0f
    val triangles = shape.triangles
    val entity: Entity = ModelEntity(mesh, material).apply {
        setName(name)
        components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(order, at)
        components[ModelComponent::class.java]?.isVisible = false
    }.also { parent.addChild(it) }
    val shown: Boolean get() = opacity > 0f

    fun show(alpha: Float, pos: Vector3 = Vector3.ZERO, scale: Vector3 = Vector3.ONE) {
        val a = if (alpha < 0.004f) 0f else alpha.coerceAtMost(1f)
        if ((a > 0f) != (opacity > 0f)) entity.components[ModelComponent::class.java]?.isVisible = a > 0f
        if (a != opacity) material.setOpacity(a)
        opacity = a
        // Only what has moved is written.
        if (a > 0f && !placedAt(pos, scale)) PaintedBatchRenderer.setTransform(entity, pos = pos, scale = scale)
    }

    private val placed = FloatArray(6) { Float.NaN }

    private fun placedAt(pos: Vector3, scale: Vector3): Boolean {
        val now = floatArrayOf(pos.x, pos.y, pos.z, scale.x, scale.y, scale.z)
        if (now.contentEquals(placed)) return true
        now.copyInto(placed)
        return false
    }

    fun release() { material.close(); mesh.close() }
}

/**
 * What the world is made with while the AI works (IW-223): ink running out over the paper, rings at each blow, a wash up
 * the sky, great brush strokes that become ridges, mist, birds, a waterfall and a far gate. All in the world's metres;
 * the person stands at (0, 0, [PERSON_Z]) and looks toward -z.
 */
internal class TheMaking(root: Entity, private val order: DrawOrderGroup) {
    private val holder = Entity().apply { setName("TheMaking") }.also { root.addChild(it) }
    private val pieces = ArrayList<InkPiece>()

    private var wash: InkPiece? = null
    private var edge: InkPiece? = null
    private var ring: InkPiece? = null
    private var skyWash: InkPiece? = null
    private val strokes = ArrayList<List<InkPiece>>()
    private val ridges = ArrayList<InkPiece>()
    private val mist = ArrayList<InkPiece>()
    private val birds = ArrayList<InkPiece>()
    private var cliff: InkPiece? = null
    private var falls: InkPiece? = null
    private var gate: InkPiece? = null
    private var shown = false
    private var land: Land? = null

    /** The land of the world that is being made: what stands near stands on it. */
    fun standOn(terrain: Land?) { land = terrain }

    private fun height(azimuthDeg: Float, radius: Float): Float =
        spot(azimuthDeg, radius, 0f).let { land?.height(it.x, it.z) ?: 0f }

    /** The world's own origin within the stage's world root. */
    fun holderAt(origin: Vector3) = PaintedBatchRenderer.setTransform(holder, pos = origin)

    fun enqueue(queue: ArrayDeque<UploadTask>) {
        queue += UploadTask("making_ground") {
            wash = piece("wash", disc(), WASH_ORDER)
            edge = piece("edge", rim(3L), EDGE_ORDER)
            ring = piece("ring", rim(11L), EDGE_ORDER)
            skyWash = piece("skywash", skyBand(), SKY_ORDER)
        }
        for (i in AZIMUTHS.indices) queue += UploadTask("making_stroke_$i") {
            strokes += List(SEGMENTS) { piece("stroke_${i}_$it", stroke(i, it), STROKE_ORDER) }
            ridges += piece("ridge_$i", ridge(31L + i, AZIMUTHS[i], 92f - i * 2f, 34f, 9f + (i % 3) * 3f), RIDGE_ORDER)
        }
        queue += UploadTask("making_small") {
            repeat(MISTS) { mist += piece("mist_$it", puff(), MIST_ORDER) }
            repeat(3) { birds += piece("birds_$it", flock(5L + it), MIST_ORDER) }
            cliff = piece("cliff", ridge(77L, FALLS_AZ, 46f, 44f, 10.5f), RIDGE_ORDER)
            falls = piece("falls", waterfall(), MIST_ORDER)
            gate = piece("gate", paifang(), RIDGE_ORDER)
        }
    }

    private fun piece(name: String, shape: InkShape, at: Int) = InkPiece("making_$name", shape, order, at, holder).also { pieces += it }

    /** Everything at [t] seconds of the making, [weight] of it left. */
    fun advance(t: Float, weight: Float) {
        if (weight <= 0f) { hide(); return }
        shown = true
        val front = WorldInMaking.front(t)
        val ground = WorldInMaking.groundShare(t)
        val still = t >= WorldInMaking.END && t < WorldInMaking.END + 0.01f
        wash?.show((1f - ground) * weight * if (front > 0.1f) 0.9f else 0f, at(0f, 0f, 0f), Vector3(front, 1f, front))
        edge?.show((1f - smoothstep(55f, 88f, front)) * weight * if (front > 0.1f) 1f else 0f, at(0f, 0.01f, 0f), Vector3(front, 1f, front))

        // The dust ring of the latest blow runs over the ground.
        val blow = WorldInMaking.BLOWS.lastOrNull { it.atSec <= t }
        val since = blow?.let { t - it.atSec } ?: 9f
        val r = 2f + 38f * since
        ring?.show(if (still || blow == null || blow.part == Part.GROUND) 0f else blow.strength * (1f - since / 1.3f) * 0.7f * weight, at(0f, 0.04f, 0f), Vector3(r, 1f, r))

        val up = WorldInMaking.rise(t, WorldInMaking.at(Part.SKY_WASH), 2.2f, 0f)
        skyWash?.show(up * (1f - WorldInMaking.skyShare(t)) * weight, at(0f, 0f, 0f), Vector3(1f, up.coerceAtLeast(0.01f), 1f))

        var puffs = 0
        fun pour(since: Float, az: Float, radius: Float, height: Float, size: Float) {
            if (since < 0f) return
            for (k in 0 until 3) {
                val piece = mist.getOrNull(puffs++) ?: return
                val u = (since / 3.5f).coerceIn(0f, 1f)
                val a = az + (k - 1) * 9f + u * (k - 1) * 4f
                val s = size * (0.45f + 0.9f * u) * (1f + 0.04f * sin(since * 0.7f + k))
                piece.show((smoothstep(0f, 0.4f, since) * (0.85f - 0.55f * u)) * weight, spot(a, radius - 3f, height * (1f - 0.75f * u) + 0.4f * k), Vector3(s, s * 0.45f, s))
            }
        }

        for ((i, parts) in strokes.withIndex()) {
            val since2 = t - WorldInMaking.at(Part.SKY_STROKE, i)
            val drawn = (since2 / 0.7f).coerceIn(0f, 1f) * SEGMENTS
            val sink = smoothstep(1.0f, 2.2f, since2)
            // It crosses the sky, hangs, then comes down into the place of its ridge.
            val squash = 1f - 0.85f * sink
            val down = -STROKE_HIGH * squash * sink + 3f * sink
            for ((k, part) in parts.withIndex()) {
                val on = since2 >= 0f && k < drawn
                part.show(if (on) (1f - smoothstep(1.7f, 2.4f, since2)) * weight else 0f, at(0f, down, 0f), Vector3(1f, squash, 1f))
            }
            val h = WorldInMaking.rise(t, WorldInMaking.at(Part.SKY_STROKE, i) + 1.4f, 1.3f, 1.4f)
            val tr = WorldInMaking.tremble(t, 60f)
            ridges.getOrNull(i)?.show(smoothstep(0f, 0.4f, h) * weight, at(tr * 0.4f, 0f, 0f), Vector3(1f, (h * (1f + 0.04f * tr)).coerceAtLeast(0.01f), 1f))
        }
        // Mist pours off the newest heights.
        val newest = WorldInMaking.BLOWS.lastOrNull { (it.part == Part.SKY_STROKE && it.atSec + 1.6f <= t) || (it.part == Part.RANGE && it.atSec + 0.5f <= t) }
        if (newest != null) {
            if (newest.part == Part.RANGE) pour(t - newest.atSec - 0.5f, (newest.index - 1) * 38f, 48f - newest.index * 9f, 9f, 9f)
            else pour(t - newest.atSec - 1.6f, AZIMUTHS[newest.index], 80f, 10f, 14f)
        }
        while (puffs < MISTS) mist.getOrNull(puffs++)?.show(0f)

        for ((i, flock) in birds.withIndex()) {
            val since3 = t - WorldInMaking.at(Part.BIRDS, i)
            // Each flock crosses on its own slow path, and its period fits no other.
            val az = -50f + 40f * i + 55f * sin(since3 * (0.11f + 0.037f * i))
            val high = 9f + 5f * i + 1.5f * sin(since3 * 0.53f)
            val beat = 1f + 0.35f * sin(since3 * (7.3f + i))
            flock.show(if (since3 < 0f) 0f else smoothstep(0f, 2f, since3) * weight, spot(az, 34f + 6f * i, high), Vector3(1f, beat, 1f))
        }

        val c = WorldInMaking.rise(t, WorldInMaking.at(Part.WATERFALL), 1.4f, 1.2f)
        cliff?.show(smoothstep(0f, 0.3f, c) * weight, at(WorldInMaking.tremble(t, 46f) * 0.25f, height(FALLS_AZ, 46f), 0f), Vector3(1f, c.coerceAtLeast(0.01f), 1f))
        val pourDown = smoothstep(0f, 1.6f, t - WorldInMaking.at(Part.WATERFALL) - 1.2f)
        falls?.show(pourDown * weight * (0.85f + 0.15f * sin(t * 9f)), spot(FALLS_AZ, 45f, FALLS_TOP + height(FALLS_AZ, 46f)), Vector3(1f, pourDown.coerceAtLeast(0.01f), 1f))
        val g = WorldInMaking.rise(t, WorldInMaking.at(Part.GATE), 1.8f, 1.1f)
        gate?.show(smoothstep(0f, 0.3f, g) * weight, spot(GATE_AZ, 34f, height(GATE_AZ, 34f)), Vector3(1f, g.coerceAtLeast(0.01f), 1f))
    }

    fun hide() {
        if (!shown) return
        shown = false
        for (p in pieces) p.show(0f)
    }

    fun accumulateDrawn(add: (Entity?, Int) -> Unit) { for (p in pieces) if (p.shown) add(p.entity, p.triangles) }

    fun release() {
        pieces.forEach { it.release() }; pieces.clear()
        strokes.clear(); ridges.clear(); mist.clear(); birds.clear()
        holder.destroy(true)
        shown = false
    }

    private fun at(x: Float, y: Float, z: Float) = Vector3(x, y, z + PERSON_Z)

    /** [azimuthDeg] from straight ahead, to the right positive. */
    private fun spot(azimuthDeg: Float, radius: Float, y: Float): Vector3 {
        val a = azimuthDeg * RAD
        return Vector3(sin(a) * radius, y, PERSON_Z - cos(a) * radius)
    }

    private fun disc(): InkShape = InkShape().apply {
        val tone = PaperPlaceTones.linear(0xA79E8D)
        val pale = PaperPlaceTones.linear(0xC4BCA9)
        val centre = point(0f, 0.012f, 0f, pale, 0.75f)
        for (i in 0..AROUND) {
            val a = i * 2f * PI.toFloat() / AROUND
            point(sin(a) * 0.82f, 0.012f, cos(a) * 0.82f, pale, 0.8f)
            point(sin(a) * 0.985f, 0.012f, cos(a) * 0.985f, tone, 0.95f)
        }
        for (i in 0 until AROUND) {
            val k = centre + 1 + i * 2
            tri(centre, k, k + 2)
            quad(k, k + 1, k + 3, k + 2)
        }
    }

    /** The wet edge: a ragged dark band just at radius 1. */
    private fun rim(seed: Long): InkShape = InkShape().apply {
        val ink = PaperPlaceTones.linear(0x2E2A26)
        val random = Random(seed)
        val out = FloatArray(AROUND) { 1f + random.nextFloat() * 0.07f }
        for (i in 0..AROUND) {
            val a = i * 2f * PI.toFloat() / AROUND
            val o = out[i % AROUND]
            point(sin(a) * 0.93f, 0.016f, cos(a) * 0.93f, ink, 0f)
            point(sin(a) * 0.99f, 0.016f, cos(a) * 0.99f, ink, 0.85f)
            point(sin(a) * o, 0.016f, cos(a) * o, ink, 0f)
        }
        for (i in 0 until AROUND) {
            val k = i * 3
            quad(k, k + 1, k + 4, k + 3)
            quad(k + 1, k + 2, k + 5, k + 4)
        }
    }

    /** The wash that climbs the sky: many long dry strokes, thick low down and thinner above. */
    private fun skyBand(): InkShape = InkShape().apply {
        val random = Random(5L)
        val tones = listOf(PaperPlaceTones.linear(0x9A9D96), PaperPlaceTones.linear(0x7F8884), PaperPlaceTones.linear(0xB4B2A6))
        repeat(90) {
            val rise = random.nextFloat()
            val y = 5f + 46f * rise * rise
            val from = random.nextFloat() * 360f
            val span = 14f + 30f * random.nextFloat()
            val half = 0.3f + 1.5f * random.nextFloat()
            val tone = tones[random.nextInt(tones.size)]
            val dense = (0.16f + 0.3f * random.nextFloat()) * (1f - 0.5f * rise)
            val bow = (random.nextFloat() - 0.5f) * 5f
            var before = -1
            for (s in 0..10) {
                val u = s / 10f
                val a = (from + span * u) * RAD
                val press = sin(PI.toFloat() * u)
                val mid = y + bow * press
                val x = sin(a) * 108f; val z = cos(a) * 108f
                val low = point(x, mid - half * press, z, tone, 0f)
                point(x, mid + (random.nextFloat() - 0.5f) * 0.4f, z, tone, dense * press)
                point(x, mid + half * press * 0.6f, z, tone, 0f)
                if (before >= 0) {
                    quad(before, low, low + 1, before + 1)
                    quad(before + 1, low + 1, low + 2, before + 2)
                }
                before = low
            }
        }
    }

    /** One part of a dry brush stroke many metres long, arched across the sky at [AZIMUTHS]. */
    private fun stroke(i: Int, part: Int): InkShape = InkShape().apply {
        val ink = PaperPlaceTones.linear(0x221F1C)
        val random = Random(100L + i)
        val span = 62f
        val lean = if (i % 2 == 0) 1f else -1f
        val hairs = 7
        for (h in 0 until hairs) {
            val offset = (h - hairs / 2) * 0.55f + random.nextFloat() * 0.3f
            val start = random.nextFloat() * 0.06f
            val dry = 0.55f + random.nextFloat() * 0.45f
            var before = -1
            for (s in 0..6) {
                val u = (part + s / 6f) / SEGMENTS
                val a = (AZIMUTHS[i] + lean * span * (u - 0.5f)) * RAD
                val press = sin(PI.toFloat() * (start + u * (1f - start)).coerceIn(0f, 1f))
                val y = STROKE_HIGH + 7f * sin(u * PI.toFloat() * 1.3f) - 5f * u + offset * (0.35f + press)
                val half = 0.12f + 0.42f * press
                val alpha = dry * (0.35f + 0.65f * press)
                val x = sin(a) * 70f; val z = -cos(a) * 70f
                val low = point(x, y - half, z, ink, alpha)
                point(x, y + half, z, ink, alpha * 0.7f)
                if (before >= 0) quad(before, low, low + 1, before + 1)
                before = low
            }
        }
    }

    /** A range in ink, its foot lost in mist, on an arc of [spanDeg] around [azimuth]. */
    private fun ridge(seed: Long, azimuth: Float, radius: Float, spanDeg: Float, height: Float): InkShape = InkShape().apply {
        val ink = PaperPlaceTones.linear(0x4A4742)
        val deep = PaperPlaceTones.linear(0x6E6B63)
        val random = Random(seed)
        val n = 40
        val heights = FloatArray(n + 1)
        val peaks = List(3) { Triple(0.15f + 0.7f * random.nextFloat(), 0.45f + 0.55f * random.nextFloat(), 0.08f + 0.14f * random.nextFloat()) }
        for (s in 0..n) {
            val u = s.toFloat() / n
            var h = 0.12f
            for ((at, tall, wide) in peaks) h = maxOf(h, tall * (1f - kotlin.math.abs(u - at) / (wide * 1.6f)))
            heights[s] = (h + (random.nextFloat() - 0.5f) * 0.09f) * height * smoothstep(0f, 0.18f, u) * smoothstep(0f, 0.18f, 1f - u)
        }
        for (s in 0..n) {
            val a = (azimuth + spanDeg * (s.toFloat() / n - 0.5f)) * RAD
            val x = sin(a) * radius; val z = PERSON_Z - cos(a) * radius
            point(x, -0.5f, z, deep, 0f)
            point(x, heights[s] * 0.45f, z, deep, 0.6f)
            point(x, heights[s], z, ink, 0.92f)
        }
        for (s in 0 until n) {
            val k = s * 3
            quad(k, k + 3, k + 4, k + 1)
            quad(k + 1, k + 4, k + 5, k + 2)
        }
    }

    /** A soft cloud of mist one metre in radius. */
    private fun puff(): InkShape = InkShape().apply {
        val white = PaperPlaceTones.linear(0xEFEADD)
        val centre = point(0f, 0f, 0f, white, 0.85f)
        val n = 20
        for (i in 0..n) {
            val a = i * 2f * PI.toFloat() / n
            point(cos(a), sin(a) * (1f + 0.18f * sin(a * 3f)), 0f, white, 0f)
        }
        for (i in 0 until n) tri(centre, centre + 1 + i, centre + 2 + i)
    }

    private fun flock(seed: Long): InkShape = InkShape().apply {
        val ink = PaperPlaceTones.linear(0x26231F)
        val random = Random(seed)
        repeat(7) {
            val x = (random.nextFloat() - 0.5f) * 7f
            val y = (random.nextFloat() - 0.5f) * 2.2f
            val s = 0.35f + random.nextFloat() * 0.35f
            val body = point(x, y, 0f, ink, 1f)
            val tail = point(x, y - 0.2f * s, 0f, ink, 1f)
            tri(body, point(x - s, y + 0.45f * s, 0f, ink, 0.7f), tail)
            tri(body, tail, point(x + s, y + 0.45f * s, 0f, ink, 0.7f))
        }
    }

    /** Falling water as thin threads that wander and part, hanging from their top at (0, 0). */
    private fun waterfall(): InkShape = InkShape().apply {
        val water = PaperPlaceTones.linear(0xF4F1E8)
        val random = Random(9L)
        repeat(11) {
            val x = (random.nextFloat() - 0.5f) * 0.9f
            val top = -random.nextFloat() * random.nextFloat() * 2.5f
            val length = FALLS_TOP * (0.55f + 0.45f * random.nextFloat())
            val wide = 0.025f + 0.05f * random.nextFloat()
            val phase = random.nextFloat() * 6f
            var before = -1
            for (s in 0..10) {
                val u = s / 10f
                val at = x * (1f + 1.3f * u) + 0.14f * sin(u * 7f + phase) * u
                val thick = wide * (0.4f + 1.2f * u)
                val low = point(at - thick, top - (length + top) * u, 0f, water, (1f - u) * 0.85f + 0.05f)
                point(at + thick, top - (length + top) * u, 0f, water, (1f - u) * 0.85f + 0.05f)
                if (before >= 0) quad(before, before + 1, low + 1, low)
                before = low
            }
        }
    }

    /** A far gate of posts and two curved roofs, its foot at (0, 0). */
    private fun paifang(): InkShape = InkShape().apply {
        val ink = PaperPlaceTones.linear(0x35302B)
        val red = PaperPlaceTones.linear(0x6A3B30)
        fun bar(x0: Float, x1: Float, y0: Float, y1: Float, rgb: FloatArray, lift: Float = 0f) =
            quad(point(x0, y0 + lift, 0f, rgb, 0.95f), point(x1, y0 + lift, 0f, rgb, 0.95f), point(x1, y1 + lift, 0f, rgb, 0.95f), point(x0, y1 + lift, 0f, rgb, 0.95f))
        for (x in floatArrayOf(-3f, -1.2f, 1.2f, 3f)) bar(x - 0.16f, x + 0.16f, 0f, if (kotlin.math.abs(x) < 2f) 4.6f else 3.4f, red)
        bar(-3.2f, 3.2f, 2.9f, 3.2f, red)
        bar(-1.4f, 1.4f, 4.1f, 4.4f, red)
        fun roof(half: Float, y: Float, cx: Float) {
            bar(cx - half, cx + half, y, y + 0.28f, ink)
            bar(cx - half - 0.5f, cx - half, y, y + 0.18f, ink, 0.22f)
            bar(cx + half, cx + half + 0.5f, y, y + 0.18f, ink, 0.22f)
        }
        roof(1.6f, 4.6f, 0f); roof(0.9f, 3.4f, -2.5f); roof(0.9f, 3.4f, 2.5f)
    }

    companion object {
        const val PERSON_Z = 7f
        private const val RAD = (PI / 180.0).toFloat()
        private const val AROUND = 72
        private const val SEGMENTS = 8
        private const val MISTS = 3
        private const val STROKE_HIGH = 26f
        private const val FALLS_AZ = -34f
        private const val FALLS_TOP = 9f
        private const val GATE_AZ = 17f
        /** Where each great stroke crosses the sky: before the person first, then to the sides. */
        private val AZIMUTHS = floatArrayOf(-8f, 34f, -52f, 68f, -90f, 8f, 112f)

        private const val SKY_ORDER = EnvironmentOrder.SKY_COLOR
        private const val WASH_ORDER = EnvironmentOrder.GROUND_INK
        private const val EDGE_ORDER = EnvironmentOrder.NEAR_INK
        private const val RIDGE_ORDER = EnvironmentOrder.CAUSTICS
        private const val STROKE_ORDER = EnvironmentOrder.SEA_SURFACE
        private const val MIST_ORDER = EnvironmentOrder.MAKING
    }
}
