package dev.inkweaver.app.gate

import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.BuiltForm
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.FormMesh
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.paint.Batches
import dev.inkweaver.app.paint.CreatureLife
import dev.inkweaver.app.paint.FrontFacesTest
import dev.inkweaver.app.paint.FullWorldTest
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.PaintLimits
import dev.inkweaver.app.paint.PaintedWorld
import dev.inkweaver.app.paint.Painter
import dev.inkweaver.app.paint.PartRig
import dev.inkweaver.app.paint.PlacePlan
import dev.inkweaver.app.paint.Placed
import dev.inkweaver.app.paint.Placer
import dev.inkweaver.app.paint.PreparedPartRig
import dev.inkweaver.app.paint.RigDrive
import dev.inkweaver.app.paint.WorldKit
import dev.inkweaver.app.paint.Skeleton
import dev.inkweaver.app.touch.Walker
import dev.inkweaver.app.touch.shortest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Every number is "more is worse" and zero is good. */
internal typealias Numbers = LinkedHashMap<String, Float>

/** The world is painted only when a measure asks for it: the fast lanes measure bodies without one. */
internal class GateBuild(val design: FormDesign, val built: BuiltForm, painted: Lazy<PaintedWorld>, val bodyMs: Float, val worldMs: Float) {
    val world by painted
    /** Where each of the worst moves was: frame, moment and followed point. */
    val trace = ArrayList<String>()
}

internal object GateMeasures {
        /** So much on top of 10 % is noise, or too small to be seen. */
        val SLACK = mapOf("jerkCm" to 0.5f, "stepCm" to 0.5f, "brakePct" to 0.5f, "trembleHz" to 0.2f, "footSlide" to 0.05f,
            "floatPct" to 1f, "sunkCm" to 1f, "inLensCm" to 2f, "tooCloseCm" to 5f, "wanderM" to 0.5f, "sizeOffPct" to 1f,
            "bodyMs" to 100f, "worldMs" to 150f)

    fun build(d: FormDesign): GateBuild {
        val start = System.nanoTime()
        val built = FormEngine.build(d, 7L, PaintLimits.FORM)
        val middle = System.nanoTime()
        val world = PaintedWorld.of(built, d.skin, 7L)
        return GateBuild(d, built, lazyOf(world), (middle - start) / 1e6f, (System.nanoTime() - middle) / 1e6f)
    }

    private fun meshesOf(b: GateBuild): List<FormMesh> = listOfNotNull(b.built.sculpture?.mesh) + b.built.details.map { it.mesh }

    private class Bounds(meshes: List<FormMesh>) {
        val lo = FloatArray(3) { 1e9f }
        val hi = FloatArray(3) { -1e9f }
        init {
            for (m in meshes) for (i in m.positions.indices) {
                lo[i % 3] = min(lo[i % 3], m.positions[i]); hi[i % 3] = max(hi[i % 3], m.positions[i])
            }
        }
        val longest get() = max(0.1f, maxOf(hi[0] - lo[0], hi[1] - lo[1], hi[2] - lo[2]))
    }

    fun body(b: GateBuild, out: Numbers, eyes: Boolean = true) {
        val meshes = meshesOf(b)
        val bounds = Bounds(meshes)
        out["nan"] = meshes.sumOf { m -> m.positions.count { !it.isFinite() } + m.normals.count { !it.isFinite() } }.toFloat()
        out["triangles"] = meshes.sumOf { it.triangleCount }.toFloat()
        val skin = b.built.sculpture?.mesh ?: return
        out["skinTriangles"] = skin.triangleCount.toFloat()
        out["holes"] = openEdges(skin).toFloat()
        out["loose"] = loose(skin, b, bounds.longest * 0.03f).toFloat()
        if (eyes && b.design.details.any { it is Eye }) {
            val seen = FrontFacesTest().measureIrisVisibility(b.design)
            // The rule of FrontFacesTest: each iris 70 % visible, skin over at most 12 %, the pair within 10 %.
            out["eyesHidden"] = seen.count { it.first < 0.70f || it.second > 0.12f }.toFloat() +
                (if (seen.size == 2 && abs(seen[0].first - seen[1].first) > 0.10f) 1f else 0f)
        }
    }

    private fun openEdges(m: FormMesh): Int {
        val ix = m.indices
        val edges = HashSet<Long>(ix.size * 2)
        fun next(i: Int) = ix[if (i % 3 == 2) i - 2 else i + 1].toLong()
        for (i in ix.indices) edges.add((ix[i].toLong() shl 32) or next(i))
        return ix.indices.count { !edges.contains((next(it) shl 32) or ix[it].toLong()) }
    }

    /** Shells of the skin and pieces of details that reach neither the biggest shell nor another attached piece. */
    private fun loose(skin: FormMesh, b: GateBuild, near: Float): Int {
        val taken = HashSet<Long>()
        fun key(x: Int, y: Int, z: Int) = ((x + 4096L) shl 26) or ((y + 4096L) shl 13) or (z + 4096L)
        fun cell(v: Float) = floor(v / near).toInt()
        fun add(p: FloatArray, v: Int) { taken.add(key(cell(p[v * 3]), cell(p[v * 3 + 1]), cell(p[v * 3 + 2]))) }
        fun touches(p: FloatArray, v: Int): Boolean {
            val x = cell(p[v * 3]); val y = cell(p[v * 3 + 1]); val z = cell(p[v * 3 + 2])
            for (i in -1..1) for (j in -1..1) for (k in -1..1) if (key(x + i, y + j, z + k) in taken) return true
            return false
        }
        // A walker's legs are shells of their own (IW-114): a shell of the skin is loose only if it reaches no other.
        val shells = pieces(skin).sortedByDescending { it.size }
        for (v in shells.firstOrNull().orEmpty()) add(skin.positions, v)
        var waiting = ArrayList<Pair<FloatArray, List<Int>>>()
        for (shell in shells.drop(1)) waiting.add(skin.positions to shell)
        for (group in b.built.details) if (!group.eyes) for (piece in pieces(group.mesh)) waiting.add(group.mesh.positions to piece)
        while (true) {
            val (attached, apart) = waiting.partition { (p, vs) -> vs.any { touches(p, it) } }
            if (attached.isEmpty()) break
            for ((p, vs) in attached) for (v in vs) add(p, v)
            waiting = ArrayList(apart)
        }
        return waiting.size
    }

    private fun pieces(m: FormMesh): List<List<Int>> {
        val parent = IntArray(m.vertexCount) { it }
        fun find(v: Int): Int { var x = v; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x }
        for (t in m.indices.indices step 3) for (k in 1..2) {
            val a = find(m.indices[t]); val c = find(m.indices[t + k])
            if (a != c) parent[c] = a
        }
        return (0 until m.vertexCount).groupBy { find(it) }.values.toList()
    }

    /** Heights of each kind of thing about its own foot, at scale 1. */
    private val heights = java.util.concurrent.ConcurrentHashMap<WorldKind, FloatArray>()
    private val floats = setOf(WorldKind.CLOUD, WorldKind.CRANE, WorldKind.BUTTERFLY, WorldKind.DRAGONFLY, WorldKind.BOAT, WorldKind.LOTUS, WorldKind.LANTERN,
        WorldKind.BUBBLES, WorldKind.SMALL_FISH, WorldKind.STRIPED_FISH, WorldKind.KOI, WorldKind.JELLYFISH)

    private fun heightOf(kind: WorldKind) = heights.getOrPut(kind) {
        var lo = 1e9f; var hi = -1e9f
        for (b in PaintedWorld.item(kind, 0, 0)) for (i in 1 until b.positions.size step 3) { lo = min(lo, b.positions[i]); hi = max(hi, b.positions[i]) }
        floatArrayOf(lo, hi)
    }

    /** Drawn vertical span `[bottom, top]` of [item] in [w], reading its placed mesh rather than the flat template. */
    private fun placedSpan(w: PaintedWorld, item: WorldItem, flat: FloatArray): FloatArray {
        val ranges = w.itemRanges[item]
        if (!ranges.isNullOrEmpty()) {
            var lo = Float.POSITIVE_INFINITY; var hi = Float.NEGATIVE_INFINITY
            for (r in ranges) for (v in r.from until r.to) {
                val y = r.batch.positions[v * 3 + 1]
                if (y < lo) lo = y; if (y > hi) hi = y
            }
            if (lo <= hi) return floatArrayOf(lo, hi)
        }
        val lo = item.y + flat[0] * item.scale
        val hi = item.y + flat[1] * item.scale
        // Beyond ACT_RING, itemRanges is empty: check the placed mesh if the flat template appears above the ground.
        if (!w.land.flat && !WorldKit.moves(item.kind) && lo > w.land.height(item.x, item.z) + 0.2f) {
            val out = Batches()
            Placer(Placed(item, 0, 0f), Painter(w.palette), w.palette, out, composed = true, land = w.land)
                .add(WorldKit.build(item.kind, 0, WorldKit.COARSEST))
            var plo = Float.POSITIVE_INFINITY; var phi = Float.NEGATIVE_INFINITY
            for (b in out.build()) for (i in 1 until b.positions.size step 3) {
                val y = b.positions[i]
                if (y < plo) plo = y; if (y > phi) phi = y
            }
            if (plo <= phi) return floatArrayOf(plo, phi)
        }
        return floatArrayOf(lo, hi)
    }

    fun world(b: GateBuild, out: Numbers) {
        val w = b.world
        var buried = 0
        val standing = ArrayList<Triple<WorldItem, Float, Float>>()
        val grounds = ArrayList<Float>()
        for (item in w.worldItems) {
            val flat = heightOf(item.kind)
            val (lo, hi) = flat
            if (hi < lo) continue
            val ground = w.land.height(item.x, item.z)
            val top = item.y + hi * item.scale
            // More hidden than shown, over the middle of its footprint and a ring around it: a slope may hide one side.
            val shows = (top >= ground + 0.02f).compareTo(false) + (0 until 8).count {
                top >= w.land.height(item.x + cos(it * PI.toFloat() / 4) * item.core, item.z + sin(it * PI.toFloat() / 4) * item.core) + 0.02f
            }
            if (hi > 0.05f && shows < 3) buried++
            if (item.kind !in floats) {
                val (bot, drawnTop) = placedSpan(w, item, flat)
                standing.add(Triple(item, bot, drawnTop))
                grounds.add(ground)
            }
        }
        // What stands stands on the ground or on a grounded thing that carries it.
        val grounded = BooleanArray(standing.size) { i -> standing[i].second <= grounds[i] + 0.2f }
        var changed = true
        while (changed) {
            changed = false
            for (i in standing.indices) if (!grounded[i]) {
                val (item, bot, _) = standing[i]
                val carried = standing.indices.any { j ->
                    if (j == i || !grounded[j]) return@any false
                    val (host, hBot, hTop) = standing[j]
                    hypot(item.x - host.x, item.z - host.z) < host.core && hBot <= bot + 0.05f && bot <= hTop + 0.2f
                }
                if (carried) { grounded[i] = true; changed = true }
            }
        }
        out["inAir"] = grounded.count { !it }.toFloat()
        out["buried"] = buried.toFloat()
        val still = w.batches.filter { it.layer != PaintLayer.RIDGES && it.layer != PaintLayer.SCULPTURE }
        out["covered"] = try { FullWorldTest().clear("gate", w, still); 0f } catch (e: AssertionError) { 1f }
        // One light (the rule of OneLightTest): the plan's one direction, ahead and above, shadows away from it.
        val sun = w.sunDir
        var wrong = 0
        if (!PlacePlan.of(7L, w.mood).lightDir.contentEquals(sun)) wrong++
        if (sun[1] <= 0.1f || sun[2] >= 0f) wrong++
        w.subjectShadow?.positions?.let { at ->
            var x = 0f
            for (i in at.indices step 3) x += at[i]
            if (at.isNotEmpty() && x / (at.size / 3) * sun[0] > 0f) wrong++
        }
        out["light"] = wrong.toFloat()
        out["worldTriangles"] = w.triangles.toFloat()
        out["overTriangles"] = max(0, w.triangles - w.limit()).toFloat()
        out["batches"] = w.batchCount.toFloat()
    }

    /** The limit that applies to a world, as `checkWorld` in PaintTestSupport has it. */
    private fun PaintedWorld.limit() = PaintLimits().let {
        if (patches != null || setting == Setting.UNDERWATER) it.land + it.fields else if (ground == dev.inkweaver.app.form.Ground.WATER) it.water else it.triangles
    }

    private const val DT = 1f / 30f

    /** A person comes, goes round, stands, rushes, stands and leaves; then it has 60 s alone. */
    fun motion(b: GateBuild, out: Numbers) { motion(b, out, ALONE_FROM, 60f) { _, _, _, _ -> } }

    /**
     * The same, as long as asked; returns how far it walked on the ground, in metres. [seen] gets every frame: the
     * followed points in the world (which it may spoil, to show that a law can fail), which of them are feet, and
     * the poses of the meshes.
     */
    fun motion(b: GateBuild, out: Numbers, aloneFrom: Float, aloneSecs: Float, seen: (Int, FloatArray, BooleanArray, (Int) -> FloatArray?) -> Unit): Float {
        val d = b.design
        val meshes = meshesOf(b)
        val skin = b.built.sculpture?.mesh ?: return 0f
        val bounds = Bounds(meshes)
        val front = BodyFront.angle(d)
        val life0 = d.effectiveLife()
        val rigs = life0.moves || life0.motion != null || d.nature.moves || d.kind == DesignKind.CREATURE
        val rig = if (rigs) PartRig.create(d, groundY = bounds.lo[1], frontAngle = front) else null
        val binds = LinkedHashMap<Int, PartRig.SkinBinding>()
        if (rig != null) {
            val main = rig.bindSmooth(skin.positions, indices = skin.indices)
            meshes.forEachIndexed { i, m -> binds[i] = if (i == 0) main else rig.bindDetailsByComponent(m.positions, m.indices, skinBind = main) }
        }
        val midX = (bounds.lo[0] + bounds.hi[0]) / 2; val midZ = (bounds.lo[2] + bounds.hi[2]) / 2
        val prepared = if (rig != null) PreparedPartRig(rig, binds, shells = b.built.sculpture?.shells) else null
        val drive = RigDrive(prepared, midX, midZ)
        var radius = 0f
        for (i in skin.positions.indices step 3) radius = max(radius, hypot(skin.positions[i], skin.positions[i + 2]))
        var reach = 0f
        for (m in meshes) for (i in m.positions.indices step 3) reach = max(reach, hypot(m.positions[i] - midX, m.positions[i + 2] - midZ))
        val life = CreatureLife(d, radius * 0.85f, emptyList(), 1L, legCount = rig?.legCount ?: 0, frontAngle = front)

        // About 800 points of the body are followed: enough for every limb, and quick.
        val every = max(1, meshes.sumOf { it.vertexCount } / 800)
        val points = meshes.indices.flatMap { m -> (0 until meshes[m].vertexCount step every).map { m to it * 3 } }
        val foot = BooleanArray(points.size) { n ->
            val (m, i) = points[n]
            (rig?.legCount ?: 0) > 0 && meshes[m].positions[i + 1] < bounds.lo[1] + 0.04f * (bounds.hi[1] - bounds.lo[1])
        }
        val now = FloatArray(points.size * 3); val last = FloatArray(points.size * 3); val step = FloatArray(points.size * 3)
        val turns = IntArray(points.size)
        val planted = FloatArray(points.size)
        val rest = floatsByNature(b)
        // What each followed point hangs on: a leg, the head, a tail or wing, or the trunk.
        val spec = drive.walking?.spec
        val part = Array(points.size) { n ->
            val (m, i) = points[n]
            val weights = if (spec == null) null else binds[m]?.let { prepared?.hung?.get(it) }
            if (spec == null || weights == null) return@Array Part.TRUNK
            val share = FloatArray(Part.entries.size)
            for (k in 0 until Skeleton.SLOTS) {
                val bone = weights.bone[i / 3 * Skeleton.SLOTS + k]
                val of = when {
                    bone >= spec.firstChainBone -> Part.CHAIN
                    bone >= spec.firstLegBone -> Part.LEG
                    bone >= spec.neckBone -> Part.HEAD
                    else -> Part.TRUNK
                }
                share[of.ordinal] += weights.share[i / 3 * Skeleton.SLOTS + k]
            }
            Part.entries.maxBy { share[it.ordinal] }
        }
        // The worst step and jerk of each sort: body, leg, and coming out of the paper.
        val worst = FloatArray(6)
        val where = arrayOfNulls<String>(6)
        // For the legs: the move that is largest against what the walker allows in that frame, and that allowance.
        val legShare = FloatArray(2)
        val legMove = FloatArray(2)
        val legMay = FloatArray(2)
        val was = FloatArray(4)
        var frame = 0
        var brake = 0; var slid = 0f; var travelled = 0f; var floating = 0; var onGround = 0
        var sunk = 0f; var nearest = 1e9f; var settled = 1e9f; var wander = 0f; var nan = 0
        var bodyX = midX; var bodyZ = midZ
        var hx = midX; var hz = midZ + 7f; var around = PI.toFloat() / 2f

        fun towards(away: Float, speed: Float) {
            val cx = midX + life.offsetX; val cz = midZ + life.offsetZ
            val dx = hx - cx; val dz = hz - cz
            val k = hypot(dx, dz).coerceAtLeast(1e-3f)
            val gx = cx + dx / k * away - hx; val gz = cz + dz / k * away - hz
            val s = min(1f, speed * DT / hypot(gx, gz).coerceAtLeast(1e-4f))
            hx += gx * s; hz += gz * s
        }

        while (frame < (aloneFrom + aloneSecs) * 30) {
            frame++
            val t = frame * DT
            val size = reach * life.scale
            val alone = t >= aloneFrom
            when {
                alone -> towards(30f, 2f)
                t < 4f -> Unit
                t < 14f -> towards(size + 1.2f, 1.2f)
                t < 24f -> {
                    val cx = midX + life.offsetX; val cz = midZ + life.offsetZ
                    around = atan2(hz - cz, hx - cx) + 0.5f * DT
                    val away = size + 1.2f
                    val dx = cx + cos(around) * away - hx; val dz = cz + sin(around) * away - hz
                    val s = min(1f, 1.2f * DT / hypot(dx, dz).coerceAtLeast(1e-4f))
                    hx += dx * s; hz += dz * s
                }
                t < 28f -> towards(size + 4f, 1.2f)
                t < 30f -> towards(size + 0.3f, 3f)
                t < 40f -> Unit
                else -> towards(12f, 1.2f)
            }
            val head = floatArrayOf(hx, 1.65f, hz)
            life.advance(t, head)
            val k = life.scale
            val c = cos(-life.yaw); val s = sin(-life.yaw)
            val dx = hx - life.offsetX - midX; val dz = hz - life.offsetZ - midZ
            val local = floatArrayOf(midX + (dx * c + dz * s) / k, (1.65f - life.offsetY) / k, midZ + (dz * c - dx * s) / k)
            drive.update(DT, life, localHead = local)
            if (drive.brakeUsedThisFrame) brake++

            val cy = cos(life.yaw); val sy = sin(life.yaw)
            val pitch = Math.toRadians(life.pitchDeg.toDouble()).toFloat()
            val roll = Math.toRadians((life.rollDeg + life.rollSpinDeg).toDouble()).toFloat()
            val squash = life.squashY.coerceIn(0.6f, 1.45f)
            val wide = life.scaleMul / sqrt(squash)
            var low = 1e9f; var gap = 1e9f
            // A rolling body turns about its middle height, as MountedWorld places it.
            val spin = Math.toRadians(life.rollSpinDeg.toDouble()).toFloat()
            val axle = max(0.25f, (bounds.lo[1] + bounds.hi[1]) / 2)
            val shiftX = axle * sin(spin) * cy; val shiftY = axle * (1f - cos(spin)); val shiftZ = -axle * sin(spin) * sy
            for ((n, at) in points.withIndex()) {
                val (m, i) = at
                val p = drive.pose[m] ?: meshes[m].positions
                val px = (p[i] - midX) * wide; val py = p[i + 1] * life.scaleMul * squash; val pz = (p[i + 2] - midZ) * wide
                val rx = px * cos(roll) - py * sin(roll); val ry = px * sin(roll) + py * cos(roll)
                val qy = ry * cos(pitch) - pz * sin(pitch); val qz = ry * sin(pitch) + pz * cos(pitch)
                now[n * 3] = shiftX + midX + life.offsetX + rx * cy + qz * sy
                now[n * 3 + 1] = shiftY + life.offsetY + qy
                now[n * 3 + 2] = shiftZ + midZ + life.offsetZ + qz * cy - rx * sy
                if (!(now[n * 3] + now[n * 3 + 1] + now[n * 3 + 2]).isFinite()) nan++
                low = min(low, now[n * 3 + 1])
                // Only what is at a person's height can be in their face.
                if (now[n * 3 + 1] < 2f) gap = min(gap, hypot(now[n * 3] - hx, now[n * 3 + 2] - hz))
            }
            seen(frame, now, foot) { drive.pose[it] }
            val cx = midX + life.offsetX; val cz = midZ + life.offsetZ
            val travel = hypot(cx - bodyX, cz - bodyZ)
            bodyX = cx; bodyZ = cz
            // The first seconds, while it takes its size and walks out of the paper, are measured for jumps only.
            if (frame > 2) {
                val walker = drive.walking
                val moment = when {
                    life.emerging -> "coming out"
                    walker == null -> "moving"
                    abs(walker.turn) > 0.5f -> "turn"
                    walker.speed < 0.05f -> "stop"
                    walker.running > 0.5f -> "run"
                    else -> "walk"
                }
                val may = walker?.let { allowed(it) }
                fun note(of: Int, value: Float, n: Int) {
                    if (of == 2 || of == 3) {
                        val share = value / may!![of - 2]
                        if (share <= legShare[of - 2]) return
                        legShare[of - 2] = share; legMove[of - 2] = value; legMay[of - 2] = may[of - 2]
                    } else if (value <= worst[of]) return
                    worst[of] = value
                    where[of] = "frame $frame $moment, ${part[n].name.lowercase()} point $n at height ${"%.2f".format(now[n * 3 + 1])} m, " +
                        "${"%.1f".format(value * 100)} cm, mesh ${points[n].first} of ${meshes.size}, body moved " +
                        "${"%.0f".format(hypot(life.offsetX - was[0], life.offsetZ - was[2]) * 100)} up ${"%.0f".format((life.offsetY - was[1]) * 100)} cm, yaw ${"%.2f".format(life.yaw - was[3])}, hop ${"%.2f".format(life.hop)}" + (walker?.let { ", body ${"%.2f".format(it.speed)} m/s turn ${"%.2f".format(it.turn)} size ${"%.2f".format(life.scale)}" } ?: "")
                }
                for (n in points.indices) {
                    val i = n * 3
                    val vx = now[i] - last[i]; val vy = now[i + 1] - last[i + 1]; val vz = now[i + 2] - last[i + 2]
                    val speed = sqrt(vx * vx + vy * vy + vz * vz)
                    val before = sqrt(step[i] * step[i] + step[i + 1] * step[i + 1] + step[i + 2] * step[i + 2])
                    val of = if (life.emerging) 4 else if (part[n] == Part.LEG) 2 else 0
                    note(of, speed, n)
                    note(of + 1, speed - before, n)
                    if (speed > 0.003f && before > 0.003f && vx * step[i] + vy * step[i + 1] + vz * step[i + 2] < 0f) turns[n]++
                }
            }
            if (t > 6f) {
                if (!life.isAirborne && !rest) {
                    onGround++
                    if (low > 0.06f) floating++
                }
                sunk = max(sunk, -low)
                if (travel > 0.2f * DT) {
                    var grounded = 0
                    for (n in points.indices) {
                        val i = n * 3
                        if (foot[n] && now[i + 1] < 0.03f && last[i + 1] < 0.03f) planted[grounded++] = hypot(now[i] - last[i], now[i + 2] - last[i + 2])
                    }
                    if (grounded > 0) {
                        planted.sort(0, grounded)
                        slid += planted[grounded / 10]; travelled += travel
                    }
                }
                if (!alone) nearest = min(nearest, gap)
                if (t > 37f && t < 40f) settled = min(settled, gap)
                if (alone) wander = max(wander, hypot(life.offsetX, life.offsetZ))
            }
            was[0] = life.offsetX; was[1] = life.offsetY; was[2] = life.offsetZ; was[3] = life.yaw
            if (frame > 1) for (i in now.indices) step[i] = now[i] - last[i]
            now.copyInto(last)
        }
        val seconds = frame * DT
        out["motionNan"] = nan.toFloat()
        val names = arrayOf("stepCm", "jerkCm", "legStepCm", "legJerkCm", "emergeStepCm", "emergeJerkCm")
        for (of in names.indices) {
            out[names[of]] = (if (of == 2 || of == 3) legMove[of - 2] else worst[of]) * 100f
            where[of]?.let { b.trace += "${names[of]}: $it" }
        }
        out["legStepMayCm"] = legMay[0] * 100f
        out["legJerkMayCm"] = legMay[1] * 100f
        out["brakePct"] = brake * 100f / frame
        out["trembleHz"] = (turns.maxOrNull() ?: 0) / seconds
        out["footSlide"] = if (travelled > 0f) slid / travelled else 0f
        out["floatPct"] = if (onGround > 0) floating * 100f / onGround else 0f
        out["sunkCm"] = max(0f, sunk) * 100f
        // How far inside arm's length it comes to the person, and how much closer than the answer says it dares to.
        out["inLensCm"] = max(0f, 0.3f - nearest) * 100f
        life0.bond?.let { out["tooCloseCm"] = max(0f, it.space.dare * min(1f, (life0.stature ?: 1.5f) / 1.5f) - settled) * 100f }
        out["wanderM"] = wander
        val stature = life0.stature
        if (stature != null) out["sizeOffPct"] = abs(bounds.longest * life.scale - stature) / stature * 100f
        return travelled
    }

    /**
     * How far a point on a leg may move in one frame, and by how much more than in the frame before, in metres: from
     * how a swinging foot goes. It covers in its swing what the body covers in a whole stride, `v / (1 - duty)` of the
     * swing's time, and at least one leg length when it steps in place. The way of least jerk is 1.875 times as fast at
     * its fastest as on average and speeds up by at most 5.77 ways a swing time squared; on top comes the lift of the
     * foot, at most 0.18 leg lengths up and down in the same time (0.65 and 5.2 leg lengths for speed and speeding up).
     */
    private fun allowed(w: Walker): FloatArray {
        val leg = w.spec.legLength * w.size
        val v = w.speed + 0.7f * abs(w.turn) * w.round * w.size
        val duty = w.gait.duty(w.pace, v / sqrt(Walker.G * leg) / 0.36f)
        val swing = max((1f - duty) / max(w.rate, 0.2f * sqrt(Walker.G / leg)), w.shortest(leg))
        val way = max(v * swing / (1f - duty), leg)
        return floatArrayOf(
            hypot(1.875f * way, 0.65f * leg) / swing * DT,
            (5.77f * way + 5.2f * leg) / (swing * swing) * DT * DT,
        )
    }

    private enum class Part { TRUNK, HEAD, LEG, CHAIN }

    private fun floatsByNature(b: GateBuild): Boolean {
        val life = b.design.effectiveLife()
        return life.effectiveMotion(b.design).carry != MotionCarry.GROUND || b.design.world.setting == Setting.UNDERWATER
    }

    private const val ALONE_FROM = 48f
}
