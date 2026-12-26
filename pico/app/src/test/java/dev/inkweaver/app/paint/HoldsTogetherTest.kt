package dev.inkweaver.app.paint

import dev.inkweaver.app.form.*
import java.io.File
import java.util.Random
import kotlin.math.*
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-162: it stays one being when it moves. Beings nobody drew go through every act under the real motor. What sits on
 * the head keeps its place on the head, every detail keeps its place on the skin, and a long body neither folds into
 * itself nor stands up as a whole. Everything is measured on the posed skin.
 */
class HoldsTogetherTest {
    private class Piece(val a: P3, val b: P3, val r: Float)
    private class Head(val size: Float, val pieces: List<Piece>, val away: P3, val centre: P3)

    /** A being of chance: a long legless body or a round one on legs, a head with horns and whiskers, or two. */
    private class Made(val design: FormDesign, val heads: List<Head>, val spine: List<P3>, val thick: Float, val legless: Boolean)

    private fun made(seed: Long): Made {
        val rng = Random(seed)
        fun f(a: Float, b: Float) = a + rng.nextFloat() * (b - a)
        val front = f(-PI.toFloat(), PI.toFloat())
        val c = cos(front); val s = sin(front)
        fun rot(x: Float, y: Float, z: Float) = P3(x * c - z * s, y, x * s + z * c)
        fun limb(vararg p: Pair<P3, Float>, move: PartMove? = null) =
            Limb(p.flatMap { listOf(it.first.x, it.first.y, it.first.z, it.second) }.toFloatArray(), blend = 0.08f, mirror = false, move = move)
        val legs = if (rng.nextBoolean()) 0 else 2 * (1 + rng.nextInt(4))
        val long = legs == 0
        val half = if (long) f(1.4f, 2.4f) else f(0.5f, 1f)
        val thick = if (long) f(0.14f, 0.26f) else f(0.25f, 0.42f)
        val y = if (long) thick + 0.03f else f(0.7f, 1.2f)
        val parts = ArrayList<Part>()
        val wave = f(0.05f, 0.45f); val rise = if (long) f(0f, 0.35f) else 0f
        val spine = (0..8).map { k ->
            val u = k / 8f
            rot((u - 0.5f) * 2f * half, y + rise * sin(u * 3.1f), if (long) wave * sin(u * 7f) else 0f)
        }
        parts += limb(*spine.mapIndexed { k, p -> p to thick * (0.6f + 0.4f * sin((k + 1) / 10f * PI.toFloat())) }.toTypedArray())
        val pairs = legs / 2
        for (pair in 0 until pairs) {
            val x = if (pairs == 1) 0f else half * 0.8f * (2f * pair / (pairs - 1f) - 1f)
            for (side in floatArrayOf(1f, -1f)) {
                parts += limb(rot(x, y, side * thick * 0.6f) to 0.12f, rot(x + 0.1f, y * 0.5f, side * (thick + 0.08f)) to 0.09f, rot(x, 0.08f, side * (thick + 0.1f)) to 0.08f, move = PartMove.STEP)
            }
        }
        val heads = ArrayList<Head>()
        val details = ArrayList<Detail>()
        val count = if (rng.nextInt(5) == 0) 2 else 1
        for (h in 0 until count) {
            val end = if (h == 0) 1f else -1f
            val r = thick * f(1.05f, 1.6f)
            val tip = if (h == 0) spine.last() else spine.first()
            val up = f(0f, 0.5f)
            val centre = rot(end * (half + r * 0.7f), tip.y + up, 0f)
            val away = rot(end, 0f, 0f)
            parts += limb(tip to thick * 0.6f, centre to r * 0.6f)
            parts += Ball(centre, P3(r, r, r), blend = 0.08f, cut = false, mirror = false)
            val pieces = arrayListOf(Piece(centre, centre, r))
            fun at(dx: Float, dy: Float, dz: Float) = rot(end * (half + r * 0.7f) + end * dx * r, centre.y + dy * r, dz * r)
            // Horns or ears of two joints, both sides; a muzzle; sometimes a stalk with a knob at its end.
            val tall = f(1.2f, 2.6f)
            for (side in floatArrayOf(1f, -1f)) {
                val a = at(0f, 0.7f, side * 0.5f); val b = at(-0.2f, 1.2f, side * 0.7f); val e = at(-0.6f, tall, side * 0.8f)
                parts += limb(a to r * 0.22f, b to r * 0.16f, e to r * 0.08f)
                pieces += Piece(a, b, r * 0.22f); pieces += Piece(b, e, r * 0.16f)
            }
            if (rng.nextBoolean()) {
                val a = at(0.7f, -0.2f, 0f); val b = at(1.6f, -0.4f, 0f)
                parts += limb(a to r * 0.45f, b to r * 0.25f)
                pieces += Piece(a, b, r * 0.45f)
            }
            if (rng.nextBoolean()) {
                val a = at(0.2f, 0.8f, 0f); val b = at(0.5f, 1.9f, 0f)
                parts += limb(a to r * 0.14f, b to r * 0.1f)
                parts += Ball(b, P3(r * 0.25f, r * 0.25f, r * 0.25f), blend = 0.04f, cut = false, mirror = false)
                pieces += Piece(a, b, r * 0.14f); pieces += Piece(b, b, r * 0.25f)
            }
            for (side in floatArrayOf(1f, -1f)) {
                val eye = at(0.75f, 0.2f, side * 0.6f)
                details += Eye(eye, r * 0.2f, rot(end * 0.8f, 0f, side * 0.6f), 0x302010, false)
                details += Line(listOf(at(0.7f, 0.5f, side * 0.4f), at(0.75f, 0.6f, side * 0.65f), at(0.6f, 0.5f, side * 0.85f)), 0.02f, 0x101010, false)
                details += Line(listOf(at(0.9f, -0.2f, side * 0.3f), at(1.1f, -0.3f, side * 1.3f), at(0.9f, 0f, side * 1.8f)), 0.016f, 0xc0a040, false)
            }
            heads += Head(2f * r, pieces, away, centre)
        }
        val d = FormDesign(
            "made_$seed", "", DesignKind.CREATURE, null, Skin(SkinPattern.NONE, 0x8090a0, 0xd0a040, 0f),
            parts, details, WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
        )
        return Made(d, heads, spine, thick, long)
    }

    /** The worst of each measure over every act: off and off head in head sizes, radius in thicknesses. */
    private class Worst {
        var head = 0f; var seat = 0f; var radius = 99f; var lifted = 0f
        var headIn = ""; var seatIn = ""; var radiusIn = ""; var liftedIn = ""
    }

    private fun distance(p: FloatArray, i: Int, q: FloatArray, j: Int): Float {
        val x = p[i] - q[j]; val y = p[i + 1] - q[j + 1]; val z = p[i + 2] - q[j + 2]
        return sqrt(x * x + y * y + z * z)
    }

    /** The first vertex of each connected piece of a mesh, and all of its vertices. */
    private fun components(n: Int, indices: IntArray): Collection<List<Int>> {
        val parent = IntArray(n) { it }
        fun find(x0: Int): Int { var x = x0; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x }
        for (t in 0 until indices.size / 3) for (k in 1..2) {
            val a = find(indices[t * 3]); val b = find(indices[t * 3 + k])
            if (a != b) parent[b] = a
        }
        return (0 until n).groupBy { find(it) }.values
    }

    private fun run(design: FormDesign, heads: List<Head>, spine: List<P3>, thick: Float, legless: Boolean, seed: Long): Worst? {
        val limits = FormLimits(sculptureTriangles = 2500, sculptureStep = 0.06f, fieldCells = 30_000, fieldSamples = 900_000)
        val sculpt = Sculptor.build(design.parts, 0xffffff, limits) ?: return null
        val meshes = listOf(sculpt.mesh) + DetailBuilder.build(design.details, sculpt).map { it.mesh }
        val frontAngle = BodyFront.angle(design)
        val rig = PartRig.create(design, groundY = sculpt.mesh.bounds.minY, frontAngle = frontAngle) ?: return null
        val binds = LinkedHashMap<Int, PartRig.SkinBinding>()
        binds[0] = rig.bindSmooth(sculpt.mesh.positions, indices = sculpt.mesh.indices)
        for (k in 1 until meshes.size) binds[k] = rig.bindDetailsByComponent(meshes[k].positions, meshes[k].indices, skinBind = binds[0])
        val rest = meshes.map { it.positions }
        val skin = rest[0]

        // What sits on each head, on the side away from the neck: skin and details alike.
        class Spot(val mesh: Int, val at: Int)
        val onHead = heads.map { h ->
            val found = ArrayList<Spot>()
            for ((k, m) in rest.withIndex()) for (i in m.indices step 3) {
                val x = m[i]; val y = m[i + 1]; val z = m[i + 2]
                val ahead = (x - h.centre.x) * h.away.x + (z - h.centre.z) * h.away.z
                if (ahead < -0.1f * h.size) continue
                if (h.pieces.any { p ->
                        val ux = p.b.x - p.a.x; val uy = p.b.y - p.a.y; val uz = p.b.z - p.a.z
                        val t = (((x - p.a.x) * ux + (y - p.a.y) * uy + (z - p.a.z) * uz) / max(ux * ux + uy * uy + uz * uz, 1e-8f)).coerceIn(0f, 1f)
                        sqrt((x - p.a.x - ux * t).pow(2) + (y - p.a.y - uy * t).pow(2) + (z - p.a.z - uz * t).pow(2)) < p.r + 0.02f
                    }) found += Spot(k, i)
            }
            val step = max(1, found.size / 160)
            found.filterIndexed { n, _ -> n % step == 0 }
        }
        // Each detail's seat: where it comes nearest to the skin.
        class Seat(val mesh: Int, val at: Int, val skin: Int, val was: Float)
        val seats = ArrayList<Seat>()
        for (k in 1 until meshes.size) for (verts in components(rest[k].size / 3, meshes[k].indices)) {
            var best = Seat(k, 0, 0, Float.MAX_VALUE)
            for (n in verts.indices step max(1, verts.size / 40)) for (j in skin.indices step 3) {
                val d = distance(rest[k], verts[n] * 3, skin, j)
                if (d < best.was) best = Seat(k, verts[n] * 3, j, d)
            }
            seats += best
        }
        // The body's middle line, held by the skin around each place along it.
        val along = ArrayList<P3>()
        for (k in 0 until spine.size - 1) for (t in 0..2) {
            val a = spine[k]; val b = spine[k + 1]; val u = t / 3f
            along += P3(a.x + (b.x - a.x) * u, a.y + (b.y - a.y) * u, a.z + (b.z - a.z) * u)
        }
        val around = Array(along.size) { ArrayList<Int>() }
        if (legless) for (i in skin.indices step 3) {
            var best = -1; var far = thick * 1.3f
            for ((n, p) in along.withIndex()) {
                val d = sqrt((skin[i] - p.x).pow(2) + (skin[i + 1] - p.y).pow(2) + (skin[i + 2] - p.z).pow(2))
                if (d < far) { far = d; best = n }
            }
            if (best >= 0) around[best].add(i)
        }
        fun line(p: FloatArray) = around.filter { it.size >= 3 }.map { list ->
            floatArrayOf((list.sumOf { p[it].toDouble() } / list.size).toFloat(), (list.sumOf { p[it + 1].toDouble() } / list.size).toFloat(), (list.sumOf { p[it + 2].toDouble() } / list.size).toFloat())
        }
        /** The radius of the circle through three places a thickness and a half apart. */
        fun radii(l: List<FloatArray>): List<Float> {
            fun gap(a: FloatArray, b: FloatArray) = sqrt((a[0] - b[0]).pow(2) + (a[1] - b[1]).pow(2) + (a[2] - b[2]).pow(2))
            return l.indices.map { i ->
                var a = i; var b = i
                while (a > 0 && gap(l[a], l[i]) < 1.5f * thick) a--
                while (b < l.size - 1 && gap(l[b], l[i]) < 1.5f * thick) b++
                val x = gap(l[a], l[i]); val y = gap(l[i], l[b]); val z = gap(l[a], l[b])
                if (a == i || b == i) 99f else {
                    val q = (x + y + z) / 2
                    val area = sqrt(max(0f, q * (q - x) * (q - y) * (q - z)))
                    if (area > 1e-6f) x * y * z / (4f * area) else if (z < max(x, y)) 0f else 99f
                }
            }
        }
        val drawnLine = line(skin)
        val drawnRadius = radii(drawnLine)

        val worst = Worst()
        val drive = RigDrive(PreparedPartRig(rig, binds), 0f, 0f)
        val face = BodyFrame(frontAngle)
        val dt = 1f / 30f
        val acts = listOf(
            LifeAction.REAR, LifeAction.COIL, LifeAction.FLATTEN, LifeAction.SPREAD, LifeAction.STRETCH, LifeAction.CROUCH,
            LifeAction.LOOK, LifeAction.TURN_AWAY, LifeAction.NOD, LifeAction.SHAKE, LifeAction.SWAY, LifeAction.CIRCLE,
        )
        for ((n, act) in acts.withIndex()) {
            drive.rest()
            val life = CreatureLife(design, max(0.6f, sculpt.mesh.bounds.maxX - sculpt.mesh.bounds.minX) / 2, emptyList(), seed + n, legCount = rig.legCount, frontAngle = frontAngle)
            var t = 0f
            for (frame in 0 until 150) {
                // Somebody near, first ahead of it, then well to one side.
                val round = frontAngle + if (frame < 75) 0.2f else 1.4f * (if (n % 2 == 0) 1f else -1f)
                val eye = floatArrayOf(cos(round) * 3.5f, 1.6f, sin(round) * 3.5f)
                if (frame == 10) life.play(LifeStep(act, far = 1.5f, strength = 1f, secs = 3.5f))
                t += dt
                life.advance(t, eye)
                val c = cos(-life.yaw); val s = sin(-life.yaw)
                val dx = eye[0] - life.offsetX; val dz = eye[2] - life.offsetZ
                drive.update(dt, life, localHead = floatArrayOf((dx * c + dz * s) / life.scale, (eye[1] - life.offsetY) / life.scale, (dz * c - dx * s) / life.scale))
                if (frame % 5 != 4) continue
                val posed = meshes.indices.map { binds[it]!!.outPos }
                for ((h, spots) in heads.zip(onHead)) {
                    // Against three places spread over the head: it is one solid thing.
                    for (ref in listOf(0, spots.size / 3, spots.size * 2 / 3)) {
                        val a = spots.getOrNull(ref) ?: continue
                        for (b in spots) {
                            val off = abs(distance(posed[a.mesh], a.at, posed[b.mesh], b.at) - distance(rest[a.mesh], a.at, rest[b.mesh], b.at)) / h.size
                            if (off > worst.head) { worst.head = off; worst.headIn = "$act frame $frame mesh ${b.mesh}" }
                        }
                    }
                }
                val size = heads.firstOrNull()?.size ?: (2f * thick)
                for (seat in seats) {
                    val off = (distance(posed[seat.mesh], seat.at, posed[0], seat.skin) - seat.was) / size
                    if (off > worst.seat) { worst.seat = off; worst.seatIn = "$act frame $frame mesh ${seat.mesh}" }
                }
                if (!legless) continue
                val now = line(posed[0])
                for ((i, r) in radii(now).withIndex()) {
                    // As tight as it was drawn is its own shape.
                    val share = r / min(thick, drawnRadius[i])
                    if (share < worst.radius) { worst.radius = share; worst.radiusIn = "$act frame $frame place $i" }
                }
                // The rear two thirds stay on the ground: counted from the end farthest from the face.
                val ahead = FloatArray(now.size) { face.toCanonX(drawnLine[it][0], drawnLine[it][2]) }
                val lo = ahead.min(); val hi = ahead.max()
                for (i in now.indices) {
                    if (ahead[i] > lo + (hi - lo) * 0.6f || (heads.size > 1 && ahead[i] < lo + (hi - lo) * 0.4f)) continue
                    val lift = (now[i][1] - drawnLine[i][1]) / thick
                    if (lift > worst.lifted) { worst.lifted = lift; worst.liftedIn = "$act frame $frame place $i" }
                }
            }
        }
        return worst
    }

    private fun broken(w: Worst) = listOfNotNull(
        "head ${w.head} (${w.headIn})".takeIf { w.head > MOST_OFF },
        "seat ${w.seat} (${w.seatIn})".takeIf { w.seat > MOST_OFF },
        "radius ${w.radius} (${w.radiusIn})".takeIf { w.radius < LEAST_RADIUS },
        "lifted ${w.lifted} (${w.liftedIn})".takeIf { w.lifted > MOST_LIFT },
    )

    @Test
    fun aHundredMadeUpBeingsStayOneBeingInEveryAct() {
        val first = System.getProperty("seed")?.toLong() ?: 162L
        val failed = (first until first + 100).toList().parallelStream().map { seed ->
            val m = made(seed)
            val w = run(m.design, m.heads, m.spine, m.thick, m.legless, seed) ?: return@map null
            val says = broken(w)
            if (says.isEmpty()) null else "$seed ${if (m.legless) "long" else "legs"} heads=${m.heads.size}: $says"
        }.collect(java.util.stream.Collectors.toList()).filterNotNull()
        val summary = listOf("head ", "seat ", "radius ", "lifted ").map { k -> k.trim() + "=" + failed.count { k in it } }
        assertTrue("${failed.size} of 100 broke $summary\n${failed.take(12).joinToString("\n")}", failed.isEmpty())
    }

    /** Answers kept outside the repository are checked the same way when somebody lays them in build/hold-answers. */
    @Test
    fun keptAnswersStayOneBeing() {
        val failed = File("build/hold-answers").listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull { file ->
            val d = (DesignParser.parse(file.readText()) as DesignResult.Success).design
            val frame = BodyFrame(BodyFront.angle(d))
            val face = BodyBend.face(d, frame) ?: return@mapNotNull null
            val line = d.parts.filterIsInstance<Limb>().maxBy { it.nodes.size }.nodes
            val spine = (0 until line.size / 4).map { P3(line[it * 4], line[it * 4 + 1], line[it * 4 + 2]) }
            val thick = (0 until line.size / 4).map { line[it * 4 + 3] }.average().toFloat()
            val eyes = d.details.filterIsInstance<Eye>().map { it.center }
            val centre = P3(eyes.map { it.x }.average().toFloat(), eyes.map { it.y }.average().toFloat(), 0f)
            val away = P3(frame.toDesignX(1f, 0f), 0f, frame.toDesignZ(1f, 0f))
            val head = Head(face.size, listOf(Piece(centre, centre, face.size / 2)), away, centre)
            val w = run(d, listOf(head), spine, thick, BodyFront.long(d, BodyFront.angle(d)), 1L) ?: return@mapNotNull null
            println("HOLD ${file.name} head=${w.head} seat=${w.seat} radius=${w.radius} lifted=${w.lifted}")
            val says = broken(w)
            if (says.isEmpty()) null else "${file.name}: $says"
        }
        assertTrue(failed.joinToString("\n"), failed.isEmpty())
    }

    private companion object {
        /** No part leaves its place by more than a tenth of the head. */
        const val MOST_OFF = 0.1f
        /** The tightest curve, in thicknesses: under this the inner side passes through itself. */
        const val LEAST_RADIUS = 0.9f
        /** How high the rear of a legless body may come off the ground, in thicknesses. */
        const val MOST_LIFT = 1f
    }
}
