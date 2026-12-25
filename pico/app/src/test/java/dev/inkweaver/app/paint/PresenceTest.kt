package dev.inkweaver.app.paint

import java.util.stream.Collectors
import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.DetailBuilder
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormLimits
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeTemper
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.Part
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Sculptor
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.touch.Stage
import java.io.File
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-59: seen from where the person stands, the face is on them, a long body stands across, and rest, near and within
 * reach are told apart by the outline. With `SKIN_DUMP` set, each body's four stages are written out to be drawn.
 */
class PresenceTest {
    private val dt = 1f / 60f
    private val grid = 320

    private class Seen(
        val name: String, val long: Boolean, val faceOff: MutableList<Float>, val axisOff: MutableList<Float>,
        val differs: MutableList<Float>, var size: Float, var lift: Float,
    ) {
        /** How near the surface came to the head through its own steps, and how wide the outline got, in degrees. */
        var nearest = 99f
        var wide = 0f
        /** While the person walked straight through: the surface at its nearest, and the room left outside the body. */
        var passed = 99f
        var outside = 99f
        /** True for a body with a size of its own: only the lens then limits how near it is (IW-66). */
        var real = false
    }

    /** The outline as the person has it: across the line to them and up, filled. */
    private fun outline(meshes: List<IntArray>, poses: List<FloatArray>, life: CreatureLife, hx: Float, hz: Float): BooleanArray {
        val out = BooleanArray(grid * grid)
        // The picture grows and shrinks with a body of its own size.
        val cell = 0.025f * life.scale
        val c = cos(life.yaw); val s = sin(life.yaw)
        var lx = hx - life.offsetX; var lz = hz - life.offsetZ
        val l = hypot(lx, lz); lx /= l; lz /= l
        val squash = life.squashY.coerceIn(0.6f, 1.45f)
        val wide = life.scaleMul / sqrt(squash)
        for ((m, idx) in meshes.withIndex()) {
            val p = poses[m]
            val u = FloatArray(p.size / 3); val v = FloatArray(p.size / 3)
            for (i in u.indices) {
                val x = p[i * 3] * wide; val z = p[i * 3 + 2] * wide
                val wx = x * c + z * s; val wz = -x * s + z * c
                u[i] = (wx * lz - wz * lx) / cell + grid / 2
                v[i] = (p[i * 3 + 1] * life.scaleMul * squash + life.offsetY) / cell + grid / 4
            }
            for (t in idx.indices step 3) fill(out, u[idx[t]], v[idx[t]], u[idx[t + 1]], v[idx[t + 1]], u[idx[t + 2]], v[idx[t + 2]])
        }
        return out
    }

    private fun fill(out: BooleanArray, ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float) {
        val area = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
        if (abs(area) < 1e-6f) return
        for (y in max(0, min(ay, min(by, cy)).toInt())..min(grid - 1, max(ay, max(by, cy)).toInt())) {
            for (x in max(0, min(ax, min(bx, cx)).toInt())..min(grid - 1, max(ax, max(bx, cx)).toInt())) {
                val px = x + 0.5f; val py = y + 0.5f
                val a = ((bx - px) * (cy - py) - (by - py) * (cx - px)) / area
                val b = ((cx - px) * (ay - py) - (cy - py) * (ax - px)) / area
                if (a >= 0f && b >= 0f && a + b <= 1f) out[y * grid + x] = true
            }
        }
    }

    private fun differ(a: BooleanArray, b: BooleanArray): Float {
        var not = 0; var area = 0
        for (i in a.indices) { if (a[i] != b[i]) not++; if (a[i]) area++ }
        return not.toFloat() / area.coerceAtLeast(1)
    }

    private fun watch(name: String, d: FormDesign, bearing: Float, limits: FormLimits = FormLimits(), dump: File? = null): Seen {
        val sc = Sculptor.build(d.parts, 0xffffff, limits)!!
        val groups = DetailBuilder.build(d.details, sc, limits)
        var gy = 9f; var rad = 0.2f
        for (i in sc.mesh.positions.indices step 3) {
            gy = min(gy, sc.mesh.positions[i + 1])
            rad = max(rad, hypot(sc.mesh.positions[i], sc.mesh.positions[i + 2]))
        }
        val front = BodyFront.angle(d)
        val faceOff = BodyFront.faceAngle(d)?.let { CreatureLife.wrapAngle(it - front) } ?: 0f
        val rig = PartRig.create(d, groundY = gy, frontAngle = front)!!
        val meshes = listOf(sc.mesh) + groups.map { it.mesh }
        val skin = rig.bindSmooth(sc.mesh.positions, indices = sc.mesh.indices)
        val binds = LinkedHashMap<Int, PartRig.SkinBinding>()
        binds[0] = skin
        groups.forEachIndexed { i, g -> binds[i + 1] = rig.bindDetailsByComponent(g.mesh.positions, g.mesh.indices, skinBind = skin) }
        val life = CreatureLife(d, rad * 0.85f, emptyList(), 1L, legCount = rig.legCount, frontAngle = front)
        val drive = RigDrive(PreparedPartRig(rig, binds))
        val seen = Seen(name, life.long, ArrayList(), ArrayList(), ArrayList(), 0f, 0f)
        val indices = meshes.map { it.indices }
        seen.real = d.life?.stature != null
        fun poses() = binds.keys.map { drive.pose[it]!! }

        var far = 9.5f
        var t = 0f; var lastY = 0f
        fun head() = floatArrayOf(cos(bearing) * far, 1.65f, sin(bearing) * far)
        /** Called after every step, to catch the answer while it is being given (IW-68: it does not stay). */
        var watched: () -> Unit = {}
        fun step() {
            t += dt
            life.advance(t, head()); drive.update(dt, life)
            watched()
            seen.size = max(seen.size, life.scaleMul / life.scale)
            seen.lift = max(seen.lift, life.offsetY - lastY); lastY = life.offsetY
        }
        fun apart() = hypot(head()[0] - life.offsetX, head()[2] - life.offsetZ)
        /** The posed surface as the person has it: its nearest point, how far it reaches, how wide it looks. */
        fun surface(h: FloatArray): FloatArray {
            val c = cos(life.yaw); val s = sin(life.yaw)
            val squash = life.squashY.coerceIn(0.6f, 1.45f)
            val wide = life.scaleMul / sqrt(squash)
            val to = kotlin.math.atan2(life.offsetZ - h[2], life.offsetX - h[0])
            var near = 99f; var out = 0f; var a0 = 9f; var a1 = -9f
            for (p in poses()) for (i in p.indices step 3) {
                val x = p[i] * wide; val z = p[i + 2] * wide
                val wx = x * c + z * s + life.offsetX; val wz = -x * s + z * c + life.offsetZ
                val wy = p[i + 1] * life.scaleMul * squash + life.offsetY
                near = min(near, sqrt((wx - h[0]) * (wx - h[0]) + (wy - h[1]) * (wy - h[1]) + (wz - h[2]) * (wz - h[2])))
                out = max(out, hypot(wx - life.offsetX, wz - life.offsetZ))
                val a = CreatureLife.wrapAngle(kotlin.math.atan2(wz - h[2], wx - h[0]) - to)
                a0 = min(a0, a); a1 = max(a1, a)
            }
            return floatArrayOf(near, out, (a1 - a0) * 57.3f)
        }
        fun judgeView() {
            val v = surface(head())
            // Close contact is meant to be nearer, but never into the lens.
            if (life.contact) assertTrue("$name touches at ${v[0]} ${life.word}", v[0] >= if (seen.real) 0.45f else 0.3f)
            else { seen.nearest = min(seen.nearest, v[0]); seen.wide = max(seen.wide, v[2]) }
        }
        val dumpLines = StringBuilder()
        fun shot(label: String): BooleanArray {
            val h = head()
            dumpLines.append("$label|${life.offsetX} ${life.offsetY} ${life.offsetZ} ${life.yaw} ${life.scaleMul} ${life.squashY} ${h[0]} ${h[2]}|")
            dumpLines.appendLine(poses().joinToString(";") { it.joinToString(" ") })
            return outline(indices, poses(), life, h[0], h[2])
        }
        /** How far the face and the long axis are off the line to them. */
        fun measure() {
            val toward = kotlin.math.atan2(head()[2] - life.offsetZ, head()[0] - life.offsetX)
            val heading = front - life.yaw
            // A long body has no neck turn of its own: its whole front curves.
            val turned = -(rig.bend?.headYaw ?: 0f) + drive.stanceTurn
            seen.faceOff += abs(CreatureLife.wrapAngle(heading + faceOff + turned - toward)) * 57.3f
            val axis = abs(CreatureLife.wrapAngle(heading - toward)) * 57.3f
            seen.axisOff += min(axis, 180f - axis)
        }
        var stageNow = life.stage; var since = 0f
        val answers = HashMap<Stage, ArrayList<BooleanArray>>()
        watched = {
            if (life.stage != stageNow) { stageNow = life.stage; since = t }
            // The first time in a stage, a few moments of what it does about it.
            val moments = answers.getOrPut(stageNow) { ArrayList() }
            if (t - since > 0.6f + 0.4f * moments.size && moments.size < 5) moments += outline(indices, poses(), life, head()[0], head()[2])
        }
        fun come(to: () -> Float, stage: Stage) {
            var guard = 0
            // A body that comes up on its own changes no stage: the person still has to step closer.
            while ((apart() > to() || life.stage.ordinal < stage.ordinal) && guard++ < 1200) { far -= dt; step() }
            repeat(150) { step() }
            // What the bond says is acted out first; face and outline are judged after 4 s of simply watching (a long front sweeps back slowly).
            var quiet = 0; var frames = 0
            while (quiet < 240 && frames++ < 3600) {
                step()
                quiet = if (life.word == null && !life.performing) quiet + 1 else 0
                if (frames % 30 == 0) judgeView()
            }
            judgeView()
            // A body may have come up to them by itself, never farther on than that.
            assertTrue("$name is ${life.stage}, not $stage", life.stage == stage || (stage == Stage.NEAR && life.stage == Stage.REACH))
        }

        /** A body of its own size walks up to them; then they step back to where it only just could notice them. */
        fun settleIn() {
            repeat(240) { step() }
            if (!seen.real) return
            var guard = 0
            while (apart() < life.noticeEdge + 2.5f && guard++ < 1200) { far += dt; step() }
            repeat(360) { step() }
        }
        if (seen.real) settleIn() else repeat(120) { step() }
        val rest = shot("rest")
        come({ 6.4f.coerceAtLeast(life.nearEdge + 0.5f) }, Stage.NOTICED)
        shot("noticed"); measure()
        come({ life.nearEdge - 0.1f }, Stage.NEAR)
        shot("near"); measure()
        val near = answers[Stage.NEAR].orEmpty().ifEmpty { answers.getValue(Stage.REACH) }
        val cameUp = life.stage == Stage.REACH
        come({ life.reachEdge - 0.4f }, Stage.REACH)
        shot("reach"); measure()
        val reach = answers.getValue(Stage.REACH)
        watched = {}
        /** An answer is told by the moment of it that shows most. */
        seen.differs += near.maxOf { differ(rest, it) }
        // Where it had come up to them already, near and reach are one.
        seen.differs += if (cameUp) 1f else reach.maxOf { r -> near.maxOf { differ(it, r) } }
        seen.differs += reach.maxOf { differ(rest, it) }

        // On from 7 m straight through the middle and out on the other side, at an easy walking pace.
        fun walk(to: Float) {
            while (far > to) {
                far -= 1.2f * dt; step()
                val h = head()
                val v = surface(h)
                seen.passed = min(seen.passed, v[0])
                seen.outside = min(seen.outside, apart() - v[1])
            }
        }
        life.reset(); drive.rest(); far = 7f; lastY = 0f
        repeat(if (seen.real) 240 else 120) { step() }
        walk(-7f)

        if (dump != null) {
            dump.mkdirs()
            File(dump, "m_$name.txt").writeText(
                meshes.withIndex().joinToString("\n") { (i, m) -> "${if (i == 0) d.skin.tint else groups[i - 1].color} ${m.indices.joinToString(" ")}" },
            )
            File(dump, "p_$name.txt").writeText(dumpLines.toString())
        }
        return seen
    }

    @Test
    fun aStartleBeginsSoftly() {
        for (size in floatArrayOf(0f, 0.4f, 1f)) {
            val p = dev.inkweaver.app.touch.LifePlayer(LifePlan(size = size), radius = 0.6f, obstacles = emptyList())
            var y = 0f; var most = 0f; var high = 0f
            p.advance(dt, 0f, 9f)
            p.triggerTouch(0f, 9f)
            repeat(60) { p.advance(dt, 0f, 9f); most = max(most, abs(p.offsetY - y)); y = p.offsetY; high = max(high, y) }
            assertTrue("$most m in a frame", most <= 0.03f)
            assertTrue("only $high m", high > 0.05f)
        }
    }

    private fun judge(all: List<Seen>) {
        val bad = ArrayList<String>()
        for (s in all) {
            if (s.faceOff.any { it > 15f }) bad += "${s.name} face off ${s.faceOff.map { it.toInt() }}"
            // It comes with its front, not aslant (IW-105).
            if (s.long && s.axisOff.any { it > 30f }) bad += "${s.name} axis off ${s.axisOff.map { it.toInt() }}"
            if (s.differs.any { it < 0.15f }) bad += "${s.name} outlines differ ${s.differs.map { "%.2f".format(it) }}"
            if (s.size > 1.121f) bad += "${s.name} size ${s.size}"
            if (s.nearest < if (s.real) 0.45f else 1.5f) bad += "${s.name} came ${s.nearest} m near"
            if (s.wide > 70f) bad += "${s.name} fills ${s.wide} deg"
            if (s.outside < 0.1f && !s.real || s.passed < if (s.real) 0.45f else 0.3f) bad += "${s.name} walked into: ${s.outside} ${s.passed}"
        }
        println(
            "PRESENCE ${all.size} bodies, ${all.count { it.long }} long, worst face ${all.maxOf { it.faceOff.max() }} deg, " +
                "nearest ${all.minOf { it.nearest }} m, widest ${all.maxOf { it.wide }} deg, passing ${all.minOf { it.passed }} m " +
                "(outside ${all.minOf { it.outside }}), long near-reach ${all.filter { it.long }.minOf { it.differs[1] }}, " +
                "least near-reach ${all.minOf { it.differs[1] }}, size ${all.maxOf { it.size }}, rise per frame ${all.maxOf { it.lift }}",
        )
        assertTrue("${bad.size} of ${all.size}: " + bad.take(30).joinToString("; "), bad.isEmpty())
    }

    @Test
    fun storedBodiesAreSeenForWhatTheyDo() {
        val dump = System.getenv("SKIN_DUMP")?.let { File(it) }
        val all = listOf("shelled", "cat", "bird", "fish", "winged", "long").parallelStream().map { name ->
            val d = (DesignParser.parse(File("src/test/resources/ai/answer-$name.json").readText()) as DesignResult.Success).design
            watch(name, d, (PI / 2).toFloat(), dump = dump)
        }.collect(Collectors.toList())
        for (s in all) println("SEEN ${s.name} long=${s.long} face=${s.faceOff.map { it.toInt() }} axis=${s.axisOff.map { it.toInt() }} differs=${s.differs}")
        judge(all)
    }

    @Test
    fun twoHundredRandomBodiesAreSeenForWhatTheyDo() = randomBodies(null)

    @Test
    fun twoHundredRandomBodiesAtTheirOwnSizeAreSeenForWhatTheyDo() = randomBodies(Random(66L))

    private fun randomBodies(statures: Random?) {
        val rng = Random(59L)
        val coarse = FormLimits(sculptureTriangles = 1200, sculptureStep = 0.08f, fieldCells = 12_000, fieldSamples = 500_000)
        // The bodies are drawn from the dice one after another, then watched side by side.
        val bodies = (0 until 200).map { n ->
            val front = rng.nextFloat() * 2f * PI.toFloat()
            val c = cos(front); val s = sin(front)
            fun at(x: Float, y: Float, z: Float) = P3(x * c - z * s, y, x * s + z * c)
            val long = rng.nextBoolean()
            val len = if (long) 0.9f + rng.nextFloat() * 0.8f else 0.5f + rng.nextFloat() * 0.3f
            val high = 0.25f + rng.nextFloat() * 0.35f
            val width = if (long) 0.2f + rng.nextFloat() * 0.2f else len * (0.8f + rng.nextFloat() * 0.3f)
            val legs = rng.nextInt(5) * 2
            val cy = if (legs == 0) high + 0.1f else high + 0.5f
            val parts = ArrayList<Part>()
            if (long && rng.nextBoolean()) {
                val nodes = FloatArray(20)
                for (k in 0 until 5) {
                    val u = k / 4f
                    val p = at(len * (1f - 2f * u), cy + 0.1f * sin(u * 3f), 0f)
                    nodes[k * 4] = p.x; nodes[k * 4 + 1] = p.y; nodes[k * 4 + 2] = p.z; nodes[k * 4 + 3] = 0.15f + 0.1f * (1f - u)
                }
                parts += Limb(nodes, 0.18f, false, null)
            } else {
                // A turned ball cannot be said, so a long one is a row of round ones.
                val r = if (long) min(width, len * 0.6f) else len
                for (k in -2..2) parts += Ball(at(k * (len - r) / 2f, cy, 0f), P3(r, high, r), false, 0.2f, false)
            }
            for (pair in 0 until legs / 2) for (side in floatArrayOf(1f, -1f)) {
                val x = if (legs == 2) 0f else (0.5f - pair / (legs / 2f - 1f)) * len
                val a = at(x, cy, side * width * 0.5f); val b = at(x, 0.08f, side * width * 0.7f)
                parts += Limb(floatArrayOf(a.x, a.y, a.z, 0.1f, b.x, b.y, b.z, 0.06f), 0.1f, false, PartMove.STEP)
            }
            val head = rng.nextBoolean()
            val hx = if (!long) len * 0.6f else len + if (head) 0.2f else -0.05f
            val hy = cy + high * if (head) 0.9f else 0.3f
            if (head) parts += Ball(at(hx, hy, 0f), P3(0.25f, 0.25f, 0.25f), false, 0.1f, false)
            // The face may be drawn turned to either side.
            val turn = if (rng.nextBoolean()) 0f else (rng.nextFloat() - 0.5f) * 1.8f
            val look = at(cos(turn), 0f, sin(turn))
            val eyes = floatArrayOf(-0.4f, 0.4f).map {
                Eye(at(hx + 0.25f * cos(turn + it), hy + 0.05f, 0.25f * sin(turn + it)), 0.05f, look, 0x202020, false)
            }
            val temper = LifeTemper(rng.nextFloat(), rng.nextFloat(), rng.nextFloat(), rng.nextFloat())
            val d = FormDesign(
                "r$n", "", DesignKind.CREATURE, null, Skin(SkinPattern.NONE, 0x8090a0, 0xd0a040, 0f), parts, eyes,
                WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
                life = rng.nextFloat().let { size ->
                    val stature = statures?.let { dev.inkweaver.app.form.randomStature(it) }
                    LifePlan(
                        size = stature?.let { dev.inkweaver.app.form.LifeParser.sizeOf(it) } ?: size, temper = temper,
                        bond = dev.inkweaver.app.form.randomBond(Random(6300L + n), own = stature != null), stature = stature,
                        motion = stature?.let { dev.inkweaver.app.form.MotionParams() },
                    )
                },
            )
            Triple("r$n(long=$long,head=$head,legs=$legs)", d, rng.nextFloat() * 2f * PI.toFloat())
        }
        judge(bodies.parallelStream().map { (name, d, bearing) -> watch(name, d, bearing, coarse) }.collect(Collectors.toList()))
    }
}
