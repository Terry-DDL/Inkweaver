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
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.touch.LifePlayer
import dev.inkweaver.app.touch.Obstacle
import dev.inkweaver.app.touch.Stage
import java.io.File
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-59: seen from where the person stands, the face is on them, and nobody is walked through. A friendly body lets
 * itself be reached and a shy one gives way (IW-115). What has no legs tells rest, near and within reach by its outline.
 * Each run draws new bodies; `PRESENCE_SEED` draws the same ones again. With `SKIN_DUMP` set, the four stages are
 * written out to be drawn.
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
        var across = false
        /** While the person walked straight through: how near the surface came to the upright of their body. */
        var passed = 99f
        /** Whether it walks on legs, which answer by standing and stepping rather than by the whole shape. */
        var legged = false
        /** True for a body with a size of its own: only the lens then limits how near it is (IW-66). */
        var real = false
        var reached = false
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

    /** The nearest of the posed surface to the upright of a person at [hx], [hz], seen from above. */
    private fun gap(life: CreatureLife, poses: List<FloatArray>, hx: Float, hz: Float): Float {
        val c = cos(life.yaw); val s = sin(life.yaw)
        val squash = life.squashY.coerceIn(0.6f, 1.45f)
        val wide = life.scaleMul / sqrt(squash)
        var near = 99f * 99f
        for (p in poses) for (i in p.indices step 3) {
            if (p[i + 1] * life.scaleMul * squash + life.offsetY > HEAD_HIGH) continue
            val x = p[i] * wide; val z = p[i + 2] * wide
            val dx = x * c + z * s + life.offsetX - hx
            val dz = -x * s + z * c + life.offsetZ - hz
            near = min(near, dx * dx + dz * dz)
        }
        return sqrt(near)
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
        val seen = Seen(name, life.long && !life.restsAcross, ArrayList(), ArrayList(), ArrayList(), 0f, 0f)
        seen.across = life.restsAcross
        seen.legged = rig.skeleton != null
        val hasHead = drive.walking?.spec?.head != null
        val indices = meshes.map { it.indices }
        seen.real = d.life?.stature != null
        fun poses() = binds.keys.map { drive.pose[it]!! }

        var far = 9.5f
        var passX = 0f; var passZ = 0f
        var t = 0f; var lastY = 0f
        fun head() = floatArrayOf(passX + cos(bearing) * far, 1.65f, passZ + sin(bearing) * far)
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
            // A body on legs turns its head on its neck.
            val turned = -(rig.bend?.headYaw ?: 0f) + drive.stanceTurn - (if (hasHead) drive.walking?.neckTurn ?: 0f else 0f)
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
            // At reach, stop at the first answer. Pursuing a retreating body would turn this into the brisk pass.
            while (far > 0f && guard++ < 2400 &&
                (life.stage.ordinal < stage.ordinal || (stage != Stage.REACH && apart() > to()))
            ) {
                far -= 0.5f * dt
                step()
            }
            repeat(150) { step() }
            // Judge the settled gaze after the answer and any planted-foot turn, while still recording the live outline.
            var quiet = 0; var frames = 0
            while (quiet < 240 && frames++ < 3600) {
                step()
                val turning = drive.walking?.let { it.toTurn > 0.02f || abs(it.turn) > 0.02f } == true
                quiet = if (life.word == null && !life.performing && !turning) quiet + 1 else 0
                if (frames % 30 == 0) judgeView()
            }
            judgeView()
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
        val cameUp = life.stage == Stage.REACH
        come({ life.reachEdge - 0.4f }, Stage.REACH)
        shot("reach")
        if (life.stage == Stage.REACH) measure()
        val reach = answers[Stage.REACH].orEmpty()
        val near = answers[Stage.NEAR].orEmpty().ifEmpty { reach }
        watched = {}
        /** An answer is told by the moment of it that shows most. */
        near.maxOfOrNull { differ(rest, it) }?.let { seen.differs += it }
        seen.reached = reach.isNotEmpty()
        if (seen.reached) {
            // Where it had come up to them already, near and reach are one.
            seen.differs += if (cameUp) 1f else reach.maxOf { r -> near.maxOf { differ(it, r) } }
            seen.differs += reach.maxOf { differ(rest, it) }
        }
        // Some wary bodies keep the visitor outside reach. The separate approach check tests who allows it.

        // On from 7 m straight through the middle and out on the other side, at an easy walking pace.
        fun walk(to: Float) {
            while (far > to) {
                far -= 1.2f * dt; step()
                val h = head()
                seen.passed = min(seen.passed, gap(life, poses(), h[0], h[2]))
            }
        }
        life.reset(); drive.rest(); far = 7f; lastY = 0f
        repeat(if (seen.real) 240 else 120) { step() }
        // The pass follows a line through the reached body, with room outside its notice range to establish the pace.
        passX = life.offsetX; passZ = life.offsetZ
        far = maxOf(7f, life.noticeEdge + life.span)
        repeat(120) { step() }
        walk(-maxOf(7f, life.span))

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

    @Test
    fun itLowersItsBodyWhenThereIsNoRoomForASideStep() {
        val seed = newSeed()
        val rng = Random(seed)
        repeat(12) {
            val radius = 0.25f + rng.nextFloat() * 0.75f
            val temper = LifeTemper(fear = 0f, curiosity = 1f, anger = 0f, play = 0f)
            val plan = LifePlan(temper = temper)
            // A narrow passage the body already fills, with a wall on either side.
            val wall = 3f
            val sides = listOf(-1f, 1f).map { side ->
                Obstacle(0f, side * (wall + 0.6f * radius), wall)
            }
            val still = LifePlayer(plan, radius = radius, obstacles = sides, seed = seed)
            val pressed = LifePlayer(plan, radius = radius, obstacles = sides, seed = seed)
            val start = radius + 0.4f
            repeat(240) {
                still.advance(dt, start, 0f)
                pressed.advance(dt, start, 0f)
            }
            var lowered = 0f
            val stride = 1.2f * dt
            repeat((start / stride).toInt()) { frame ->
                still.advance(dt, start, 0f)
                pressed.advance(dt, start - (frame + 1) * stride, 0f)
                lowered = max(lowered, still.squashY - pressed.squashY)
            }
            assertTrue("seed $seed, radius $radius, vertical scale dropped by $lowered", lowered > 0.1f)
        }
    }

    private fun judge(all: List<Seen>) {
        val bad = ArrayList<String>()
        for (s in all) {
            // One that rests across has only its neck to turn: it looks at them, not squarely.
            if (s.faceOff.any { it > if (s.across) 45f else 15f }) bad += "${s.name} face off ${s.faceOff.map { it.toInt() }}"
            // It comes with its front, not aslant (IW-105).
            if (s.long && s.axisOff.any { it > 30f }) bad += "${s.name} axis off ${s.axisOff.map { it.toInt() }}"
            if (!s.legged && s.differs.any { it < 0.15f }) bad += "${s.name} outlines differ ${s.differs.map { "%.2f".format(it) }}"
            if (s.size > 1.121f) bad += "${s.name} size ${s.size}"
            if (s.nearest < if (s.real) 0.45f else 1.5f) bad += "${s.name} came ${s.nearest} m near"
            if (s.wide > 70f) bad += "${s.name} fills ${s.wide} deg"
            if (s.passed < THEIR_BODY) bad += "${s.name} walked into: ${s.passed}"
        }
        println(
            "PRESENCE ${all.size} bodies, ${all.count { it.long }} long, worst face ${all.maxOf { it.faceOff.max() }} deg, " +
                "nearest ${all.minOf { it.nearest }} m, widest ${all.maxOf { it.wide }} deg, passing ${all.minOf { it.passed }} m, " +
                "reach answers ${all.count { it.reached }}, " +
                "long near-reach ${all.filter { it.long }.mapNotNull { it.differs.getOrNull(1) }.minOrNull()}, " +
                "least near-reach ${all.mapNotNull { it.differs.getOrNull(1) }.minOrNull()}, size ${all.maxOf { it.size }}, rise per frame ${all.maxOf { it.lift }}",
        )
        bad.forEach { println("BAD $it") }
        assertTrue("No reach answers in the sample", all.any { it.reached })
        assertTrue("${bad.size} of ${all.size}: " + bad.take(30).joinToString("; "), bad.isEmpty())
    }

    @Test
    fun storedBodiesAreSeenForWhatTheyDo() {
        val dump = System.getenv("SKIN_DUMP")?.let { File(it) }
        // What flies goes round over the person, not up to them on the ground (FlightTest).
        val all = listOf("shelled", "cat", "bird", "fish", "winged", "long").map { name ->
            name to (DesignParser.parse(File("src/test/resources/ai/answer-$name.json").readText()) as DesignResult.Success).design
        }.filterNot { CreatureLife.flies(it.second) }.parallelStream().map { (name, d) ->
            watch(name, d, (PI / 2).toFloat(), dump = dump)
        }.collect(Collectors.toList())
        for (s in all) println("SEEN ${s.name} long=${s.long} face=${s.faceOff.map { it.toInt() }} axis=${s.axisOff.map { it.toInt() }} differs=${s.differs}")
        judge(all)
    }

    @Test
    fun twoHundredRandomBodiesAreSeenForWhatTheyDo() = randomBodies(sized = false)

    @Test
    fun twoHundredRandomBodiesAtTheirOwnSizeAreSeenForWhatTheyDo() = randomBodies(sized = true)

    private val coarse = FormLimits(sculptureTriangles = 1200, sculptureStep = 0.08f, fieldCells = 12_000, fieldSamples = 500_000)

    private fun newSeed(): Long = (System.getenv("PRESENCE_SEED")?.toLong() ?: (System.nanoTime() % 1_000_000L))
        .also { println("PRESENCE_SEED $it") }

    private fun randomBodies(sized: Boolean) {
        val seed = newSeed()
        val all = bodies(seed, if (sized) Random(seed + 7) else null).parallelStream()
            .map { (name, d, bearing) -> watch("$name seed $seed", d, bearing, coarse) }.collect(Collectors.toList())
        judge(all)
    }

    /**
     * IW-186: any being, at random places before a person who looks some way, then turns and steps aside, stays before
     * them with face or side to them, also after three touches.
     */
    @Test
    fun itStaysWithThePersonWhereverTheyLook() {
        val seed = newSeed()
        val rng = Random(seed)
        val bad = ArrayList<String>()
        val kinds = listOf(WorldKind.PINE, WorldKind.ROCK, WorldKind.PEONY, WorldKind.REED, WorldKind.BUTTERFLY, WorldKind.FERN)
        repeat(60) { n ->
            val temper = LifeTemper(rng.nextFloat(), rng.nextFloat(), rng.nextFloat(), rng.nextFloat())
            val things = kinds.filter { rng.nextBoolean() }.map {
                val a = rng.nextFloat() * 6.28f
                val r = 3f + rng.nextFloat() * 9f
                Obstacle(cos(a) * r, sin(a) * r, 0.4f, it)
            }.ifEmpty { listOf(Obstacle(9f, 9f, 0.4f, WorldKind.PINE)) }
            val radius = 0.2f + rng.nextFloat() * 0.5f
            val player = LifePlayer(
                LifePlan(temper = temper, stature = 0.3f + rng.nextFloat() * 1.3f), radius = radius, obstacles = things,
                seed = rng.nextLong(), legs = rng.nextInt(13),
            )
            player.span = radius
            var look = rng.nextFloat() * 6.28f
            val off = 3.5f + rng.nextFloat() * 3f
            var hx = -cos(look) * off
            var hz = -sin(look) * off
            val turn = (if (rng.nextBoolean()) 1f else -1f) * (1f + rng.nextFloat() * 2f)
            var t = 0f
            var frame = 0
            var backSec = 0f
            while (frame < 60 * 30) {
                frame++
                t = frame / 30f
                if (frame == 25 * 30) look += turn
                if (t > 25f && t < 27f) { hx += cos(look + 1.57f) * 0.02f; hz += sin(look + 1.57f) * 0.02f }
                player.lookX = cos(look); player.lookZ = sin(look)
                if (frame == 12 * 30 || frame == 14 * 30 || frame == 16 * 30) player.triggerTouch(hx, hz)
                player.advance(1f / 30f, hx, hz)
                val turned = abs(LifePlayer.wrapAngle(player.heading - atan2(hz - player.posZ, hx - player.posX))) > 1.75f
                backSec = if (turned && player.speedNow <= 0.15f && !player.performing) backSec + 1f / 30f else 0f
                if (frame % 30 != 0 || t.toInt() !in listOf(10, 20, 24, 40, 50, 60)) continue
                val d = hypot(player.posX - hx, player.posZ - hz)
                val aside = abs(LifePlayer.wrapAngle(atan2(player.posZ - hz, player.posX - hx) - look))
                val back = abs(LifePlayer.wrapAngle(player.heading - atan2(hz - player.posZ, hx - player.posX)))
                val far = maxOf(5.6f, player.minHeadDist + 1.5f, player.comeDist(hx, hz) + 1.5f)
                val going = player.speedNow > 0.15f || player.performing
                // A turn takes a moment; a back that stays turned is one.
                // In a visit other rules hold the body; it is only not to be gone.
                val alone = player.own?.active == true
                if (d > 8f || alone && (d > far || d < 0.8f || aside > 0.5f || backSec > 3f)) {
                    bad += "being $n t=${t.toInt()} d=%.1f aside=%.2f back=%.2f going=$going".format(d, aside, back) +
                        " own=${player.own?.active} walk=${player.own?.walking} word=${player.own?.word} goal=%.1f,%.1f at=%.1f,%.1f head=%.1f,%.1f min=%.1f".format(player.own?.goalX, player.own?.goalZ, player.posX, player.posZ, hx, hz, player.comeDist(hx, hz))
                }
            }
        }
        bad.forEach { println("BAD $it") }
        assertTrue("seed $seed: ${bad.size} of 360: ${bad.take(20)}", bad.size <= 4)
    }

    /** Somebody walks up gently to each, and later briskly straight through: who is friendly is reached, who is shy is not. */
    @Test
    fun aFriendlyOneLetsItselfBeReachedAndAShyOneGivesWay() {
        val seed = newSeed()
        val rng = Random(seed + 13)
        // Every other one is friendly or curious, the rest are wary.
        val tempers = List(200) { n ->
            val low = rng.nextFloat() * 0.3f
            val high = 0.7f + rng.nextFloat() * 0.3f
            if (n % 2 == 0) LifeTemper(fear = low, curiosity = high, anger = low * rng.nextFloat(), play = rng.nextFloat())
            else LifeTemper(fear = high, curiosity = low, anger = low * rng.nextFloat(), play = low)
        }
        val all = bodies(seed, Random(seed + 7), tempers).mapIndexed { n, (name, d, bearing) ->
            Triple("$name friendly=${n % 2 == 0} seed $seed", d, bearing) to (n % 2 == 0)
        }
        val bad = all.parallelStream().map { (body, friendly) -> approach(body.first, body.second, body.third, friendly) }
            .collect(Collectors.toList()).filterNotNull()
        bad.forEach { println("BAD $it") }
        assertTrue("${bad.size} of ${all.size}: " + bad.take(30).joinToString("; "), bad.size * 20 < all.size)
    }

    private fun approach(name: String, d: FormDesign, bearing: Float, friendly: Boolean): String? {
        val sc = Sculptor.build(d.parts, 0xffffff, coarse)!!
        var gy = 9f; var rad = 0.2f
        for (i in sc.mesh.positions.indices step 3) {
            gy = min(gy, sc.mesh.positions[i + 1])
            rad = max(rad, hypot(sc.mesh.positions[i], sc.mesh.positions[i + 2]))
        }
        val front = BodyFront.angle(d)
        val faceOff = BodyFront.faceAngle(d)?.let { CreatureLife.wrapAngle(it - front) } ?: 0f
        val rig = PartRig.create(d, groundY = gy, frontAngle = front)!!
        val binds = linkedMapOf(0 to rig.bindSmooth(sc.mesh.positions, indices = sc.mesh.indices))
        val life = CreatureLife(d, rad * 0.85f, emptyList(), 1L, legCount = rig.legCount, frontAngle = front)
        val drive = RigDrive(PreparedPartRig(rig, binds))
        val poses = listOf(drive.pose[0]!!)
        var far = 9.5f
        var t = 0f
        /** The person stands [far] from [atX], [atZ] on the line of [bearing]. */
        var atX = 0f
        var atZ = 0f
        fun hx() = atX + cos(bearing) * far
        fun hz() = atZ + sin(bearing) * far
        fun step() {
            t += dt
            life.advance(t, floatArrayOf(hx(), 1.65f, hz())); drive.update(dt, life)
        }
        fun air() = gap(life, poses, hx(), hz())
        // Let the body take its own size and place, then start on the chosen bearing with room to approach.
        repeat(240) { step() }
        atX = life.offsetX; atZ = life.offsetZ
        far = life.span + life.noticeEdge
        repeat(480) { step() }
        val startX = life.offsetX; val startZ = life.offsetZ
        var nearest = 99f
        // The visitor sees the changing outline. Pause at hand's reach, and close the gap again if a head turns
        // away or a foot is set down. The walk ends at the original body if it keeps retreating.
        var stable = 0
        var way = if (friendly) hypot(hx() - startX, hz() - startZ) else (air() - HAND_REACH).coerceAtLeast(0f)
        var frames = ceil(way / (GENTLE_PACE * dt)).toInt() + HOLD_FRAMES
        var quiet = 0
        var gap = air()
        var steppingBack = false
        while (frames-- > 0 && quiet < HOLD_FRAMES) {
            steppingBack = friendly && (gap < HAND_NEAR || (steppingBack && gap < HAND_REACH))
            val stride = when {
                steppingBack -> -GENTLE_PACE * dt
                way > 0f && (!friendly || gap > HAND_REACH) -> minOf(GENTLE_PACE * dt, way)
                else -> 0f
            }
            far -= stride
            way -= stride.coerceAtLeast(0f)
            step()
            gap = air()
            nearest = min(nearest, gap)
            stable = if (gap in HAND_NEAR..HAND_FAR) stable + 1 else 0
            quiet = if (stride == 0f && (!friendly || stable > 0)) quiet + 1 else 0
        }
        val held = air()
        val toward = kotlin.math.atan2(hz() - life.offsetZ, hx() - life.offsetX)
        val neck = drive.walking?.takeIf { it.spec.head != null }?.neckTurn ?: 0f
        val turned = -(rig.bend?.headYaw ?: 0f) + drive.stanceTurn - neck
        val off = abs(CreatureLife.wrapAngle(front - life.yaw + turned + faceOff - toward)) * 57.3f
        val moved = hypot(life.offsetX - startX, life.offsetZ - startZ)

        // Start the next walk outside the outline with a clear runway, including for the longest bodies.
        far += life.span + life.noticeEdge
        repeat(480) { step() }
        atX = life.offsetX; atZ = life.offsetZ
        far = life.span + life.noticeEdge
        repeat(120) { step() }
        var passed = 99f
        val past = -life.span - 3f
        while (far > past) { far -= 1.2f * dt; step(); passed = min(passed, air()) }
        val why = buildList {
            if (friendly && stable < 60) add("could not hold hand's reach")
            if (friendly && nearest < THEIR_BODY) add("was walked up into")
            if (!friendly && held < 0.9f) add("let them close")
            if (off > 25f) add("looked past them")
            if (passed < THEIR_BODY) add("walked through")
        }.takeIf { it.isNotEmpty() }?.joinToString()
        return why?.let { "$name $it (moved $moved, held $held, nearest $nearest, passed $passed, face ${off.toInt()})" }
    }

    /** New bodies from the dice: long or round, with or without legs and head, the face turned anywhere. */
    private fun bodies(seed: Long, statures: Random?, tempers: List<LifeTemper>? = null): List<Triple<String, FormDesign, Float>> {
        val rng = Random(seed)
        val coarse = FormLimits(sculptureTriangles = 1200, sculptureStep = 0.08f, fieldCells = 12_000, fieldSamples = 500_000)
        return (0 until 200).map { n ->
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
            val drawn = LifeTemper(rng.nextFloat(), rng.nextFloat(), rng.nextFloat(), rng.nextFloat())
            val temper = tempers?.get(n) ?: drawn
            val d = FormDesign(
                "r$n", "", DesignKind.CREATURE, null, Skin(SkinPattern.NONE, 0x8090a0, 0xd0a040, 0f), parts, eyes,
                WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
                life = rng.nextFloat().let { size ->
                    val stature = statures?.let { dev.inkweaver.app.form.randomStature(it) }
                    LifePlan(
                        size = stature?.let { dev.inkweaver.app.form.LifeParser.sizeOf(it) } ?: size, temper = temper,
                        bond = dev.inkweaver.app.form.randomBond(Random(seed * 31 + n), own = stature != null)
                            .let { if (tempers == null) it else it.copy(answers = emptyMap()) },
                        stature = stature,
                        motion = stature?.let { dev.inkweaver.app.form.MotionParams() },
                    )
                },
            )
            Triple("r$n(long=$long,head=$head,legs=$legs)", d, rng.nextFloat() * 2f * PI.toFloat())
        }
    }

    private companion object {
        /** Half the breadth of the person's body, and how high it goes. */
        const val HOLD_FRAMES = 360
        const val GENTLE_PACE = 0.35f
        const val HAND_REACH = 0.5f
        const val HAND_NEAR = 0.4f
        const val HAND_FAR = 0.6f
        const val THEIR_BODY = 0.15f
        const val HEAD_HIGH = 1.75f
    }
}
