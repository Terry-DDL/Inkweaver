package dev.inkweaver.app.paint

import dev.inkweaver.app.form.ActAxis
import dev.inkweaver.app.form.ActHinge
import dev.inkweaver.app.form.ActKind
import dev.inkweaver.app.form.ActRule
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.cos
import kotlin.math.sin

/** The box around one thing that can act: a tagged part, the whole subject, or one item of the scenery. */
class ActBox(
    val minX: Float, val minY: Float, val minZ: Float,
    val maxX: Float, val maxY: Float, val maxZ: Float,
) {
    val cx get() = (minX + maxX) * 0.5f
    val cy get() = (minY + maxY) * 0.5f
    val cz get() = (minZ + maxZ) * 0.5f
    fun size(axis: Int): Float = when (axis) { 0 -> maxX - minX; 1 -> maxY - minY; else -> maxZ - minZ }
    val longest: Int get() = if (size(0) >= size(1) && size(0) >= size(2)) 0 else if (size(1) >= size(2)) 1 else 2
    val thinnest: Int get() = if (size(2) <= size(0) && size(2) <= size(1)) 2 else if (size(0) <= size(1)) 0 else 1
    val radius: Float get() = 0.5f * maxOf(size(0), size(1), size(2))

    /** Long and thin: the longest side is more than [SLENDER] times the middle one. */
    val slender: Boolean
        get() {
            val sorted = floatArrayOf(size(0), size(1), size(2)).apply { sort() }
            return sorted[2] > SLENDER * sorted[1].coerceAtLeast(0.02f)
        }

    companion object {
        const val SLENDER = 2.2f

        /** The box round all of [boxes]; null for none. */
        fun around(boxes: List<ActBox>): ActBox? = if (boxes.isEmpty()) null else ActBox(
            boxes.minOf { it.minX }, boxes.minOf { it.minY }, boxes.minOf { it.minZ },
            boxes.maxOf { it.maxX }, boxes.maxOf { it.maxY }, boxes.maxOf { it.maxZ },
        )

        /** Around every vertex of [positions] in [from] until [to] whose [weight] is at least half; null if none. */
        fun of(positions: FloatArray, from: Int = 0, to: Int = positions.size / 3, weight: FloatArray? = null): ActBox? {
            var ax = Float.MAX_VALUE; var ay = Float.MAX_VALUE; var az = Float.MAX_VALUE
            var bx = -Float.MAX_VALUE; var by = -Float.MAX_VALUE; var bz = -Float.MAX_VALUE
            for (v in from until to) {
                if (weight != null && weight[v] < 0.5f) continue
                val x = positions[v * 3]; val y = positions[v * 3 + 1]; val z = positions[v * 3 + 2]
                ax = minOf(ax, x); ay = minOf(ay, y); az = minOf(az, z)
                bx = maxOf(bx, x); by = maxOf(by, y); bz = maxOf(bz, z)
            }
            return if (ax > bx) null else ActBox(ax, ay, az, bx, by, bz)
        }
    }
}

/**
 * How one rule moves the points of one box, worked out from the box alone and the place of the body it belongs to
 * ([bodyX], [bodyY], [bodyZ]). Pure; [apply] changes points in place by the rule's value `v` in 0..1.
 */
class ActMotion(val rule: ActRule, val box: ActBox, bodyX: Float, bodyY: Float, bodyZ: Float) {
    private val long = box.longest
    private val thin = box.thinnest

    /** A thin flat piece, like a leaf of a door or a lid. */
    private val flat = !box.slender && box.size(thin) < 0.35f * minOf(box.size((thin + 1) % 3), box.size((thin + 2) % 3))

    /** A turning axis through the middle: what spins fully and is flat or round. */
    private val spins = rule.kind == ActKind.TURN && abs(rule.amount) >= 360f

    val axis: Int = rule.axis?.ordinal ?: when {
        spins -> if (box.slender) long else thin
        // A flat piece that stands swings like a door, one that lies lifts like a lid.
        flat && thin != 1 -> ActAxis.Y.ordinal
        flat -> ActAxis.Z.ordinal
        box.slender -> if (long == 2) ActAxis.X.ordinal else ActAxis.Z.ordinal
        else -> ActAxis.Y.ordinal
    }

    /** The side the hinge is on: the axis it is measured along, and -1 or +1 (0 in the middle). */
    private val along: Int
    private val side: Int

    init {
        val body = floatArrayOf(bodyX, bodyY, bodyZ)
        val centre = floatArrayOf(box.cx, box.cy, box.cz)
        val natural = when {
            flat && thin != 1 -> if (thin == 0) 2 else 0
            box.slender -> long
            else -> if (long == axis) (long + 1) % 3 else long
        }
        // The end that is nearer to the body holds the part.
        val nearer = if (body[natural] <= centre[natural]) -1 else 1
        val (a, s) = when (rule.hinge) {
            ActHinge.AUTO -> natural to if (spins || rule.kind == ActKind.SWELL || (!box.slender && !flat && rule.kind != ActKind.BEND)) 0 else nearer
            ActHinge.START -> natural to nearer
            ActHinge.END -> natural to -nearer
            ActHinge.CENTER -> natural to 0
            ActHinge.TOP -> 1 to 1
            ActHinge.BOTTOM -> 1 to -1
            ActHinge.LEFT -> 0 to -1
            ActHinge.RIGHT -> 0 to 1
        }
        along = a
        side = s
    }

    /** True inside the drum that the part fills when it spins about its middle. */
    private fun swept(x: Float, y: Float, z: Float): Boolean {
        if (side != 0) return false
        val a = axis
        val u = (a + 1) % 3; val v = (a + 2) % 3
        val d = floatArrayOf(x - box.cx, y - box.cy, z - box.cz)
        val radius = 0.5f * maxOf(box.size(u), box.size(v))
        return abs(d[a]) <= 0.5f * box.size(a) + 0.3f * radius && hypot(d[u], d[v]) <= radius
    }

    val pivotX = box.cx + if (along == 0) side * box.size(0) * 0.5f else 0f
    val pivotY = box.cy + if (along == 1) side * box.size(1) * 0.5f else 0f
    val pivotZ = box.cz + if (along == 2) side * box.size(2) * 0.5f else 0f
    private val reach = (box.size(along) * if (side == 0) 0.5f else 1f).coerceAtLeast(0.05f)

    /** Moves the point at [o] of [p] by value [v], times the share [w] that it belongs to the thing. */
    fun apply(p: FloatArray, o: Int, v: Float, share: Float) {
        if (v == 0f) return
        val x = p[o]; val y = p[o + 1]; val z = p[o + 2]
        // What goes right round sweeps a drum about its axle: hubs, spokes and caps inside it are one with it.
        val w = if (spins && swept(x, y, z)) 1f else share
        if (w <= 0f) return
        var nx = x; var ny = y; var nz = z
        when (rule.kind) {
            ActKind.TURN, ActKind.BEND, ActKind.SHAKE -> {
                var angle = rule.amount * (PI.toFloat() / 180f) * v
                if (rule.kind == ActKind.SHAKE) angle *= sin(v * PI.toFloat() * 5f)
                if (rule.kind == ActKind.BEND) {
                    val far = abs((if (along == 0) x - pivotX else if (along == 1) y - pivotY else z - pivotZ) / reach).coerceAtMost(1f)
                    angle *= far * far
                }
                val c = cos(angle); val s = sin(angle)
                val dx = x - pivotX; val dy = y - pivotY; val dz = z - pivotZ
                when (axis) {
                    0 -> { ny = pivotY + dy * c - dz * s; nz = pivotZ + dy * s + dz * c }
                    1 -> { nx = pivotX + dx * c + dz * s; nz = pivotZ - dx * s + dz * c }
                    else -> { nx = pivotX + dx * c - dy * s; ny = pivotY + dx * s + dy * c }
                }
            }
            ActKind.SLIDE -> {
                val d = rule.amount * v
                when (rule.axis) {
                    ActAxis.X -> nx += d
                    ActAxis.Z -> nz += d
                    else -> ny += d
                }
            }
            ActKind.SWELL -> {
                val k = 1f + rule.amount * v
                nx = pivotX + (x - pivotX) * k
                ny = pivotY + (y - pivotY) * k
                nz = pivotZ + (z - pivotZ) * k
            }
            else -> return
        }
        p[o] = x + (nx - x) * w
        // Nothing is pushed under the ground that was not there already.
        p[o + 1] = maxOf(y + (ny - y) * w, minOf(y, 0f))
        p[o + 2] = z + (nz - z) * w
    }

    companion object {
        /** True for the kinds that move points; the rest light, colour or let something go. */
        fun moves(kind: ActKind) = kind == ActKind.TURN || kind == ActKind.BEND || kind == ActKind.SHAKE ||
            kind == ActKind.SLIDE || kind == ActKind.SWELL
    }
}
