package dev.inkweaver.app.form

import dev.inkweaver.app.paint.BodyBend
import dev.inkweaver.app.paint.CreatureLife
import dev.inkweaver.app.paint.CreaturePreviewTest
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.PaintLimits
import dev.inkweaver.app.paint.PaintedWorld
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

class AnatomyTest {
    private fun read(text: String, stand: Boolean = true): FormDesign =
        (DesignParser.parse(text, stand) as DesignResult.Success).design

    private fun stored(): List<Pair<String, String>> = listOf("ai", "anything", "form", "interact", "motion", "bond")
        .flatMap { dir -> File("src/test/resources/$dir").listFiles()!!.sorted() }
        .map { it.name to it.readText() }
        .filter { DesignParser.parse(it.second) is DesignResult.Success }

    /** Degrees between where the eyes look and where the body goes, or null without a face that looks anywhere. */
    private fun neck(d: FormDesign): Float? {
        var x = 0f; var z = 0f
        for (e in d.details.filterIsInstance<Eye>()) {
            x += e.look.x * (if (e.mirror) 2 else 1); z += if (e.mirror) 0f else e.look.z
        }
        if (hypot(x, z) < 0.2f) return null
        return abs(CreatureLife.wrapAngle(atan2(z, x) - BodyFront.angle(d))) * CreatureLife.RAD_TO_DEG
    }

    /** The most that any short last piece of a standing leg reaches backward, when the body is seen from the side. */
    private fun backward(d: FormDesign): Float {
        val a = BodyFront.angle(d)
        val fx = kotlin.math.cos(a)
        if (abs(fx) < 0.9f) return 0f
        // A side view: the eyes sit toward the front, not in the middle as on a crab or a person.
        val eyes = d.details.filterIsInstance<Eye>()
        if (eyes.isEmpty() || eyes.map { it.center.x }.average() * fx < 0.3) return 0f
        var worst = 0f
        for (p in d.parts) {
            if (p !is Limb || p.move == PartMove.FLAP || p.nodes.size < 12) continue
            val n = p.nodes
            val ys = (0 until n.size / 4).map { n[it * 4 + 1] }
            if (ys.min() >= 0.3f || ys.max() - ys.min() <= 0.35f) continue
            val down = ys.first() >= ys.last()
            val end = if (down) n.size - 4 else 0
            val before = if (down) n.size - 8 else 4
            val length = (1 until ys.size).sumOf { i ->
                hypot(hypot(n[i * 4] - n[i * 4 - 4], n[i * 4 + 1] - n[i * 4 - 3]), n[i * 4 + 2] - n[i * 4 - 2]).toDouble()
            }
            val piece = hypot(hypot(n[end] - n[before], n[end + 1] - n[before + 1]), n[end + 2] - n[before + 2])
            if (piece <= 0.45f * length) worst = maxOf(worst, -(n[end] - n[before]) * fx)
        }
        return worst
    }

    private fun limb(vararg n: Float, extra: String = "") =
        """{"k":"limb","b":0.1,$extra"p":[${n.toList().chunked(4).joinToString(",") { it.joinToString(",", "[", "]") }}]}"""
    private fun ball(x: Float, y: Float, z: Float, rx: Float, ry: Float, rz: Float, extra: String = "") =
        """{"k":"ball","b":0.1,$extra"c":[$x,$y,$z],"s":[$rx,$ry,$rz]}"""
    private fun eye(x: Float, y: Float, z: Float, dx: Float, dz: Float, extra: String = "") =
        """{"k":"eye",$extra"c":[$x,$y,$z],"r":0.08,"d":[$dx,0,$dz]}"""
    private fun answer(parts: List<String>, details: List<String>) =
        """{"name":"Made Up","kind":"creature","parts":[${parts.joinToString(",")}],"details":[${details.joinToString(",")}]}"""

    /**
     * A body seen from the side with its head toward [side] and its face from the front, as a child draws it.
     * [legs] 0, 2, 4 or 6, their toes turned as [toes] says; a long body is a snake's.
     */
    private fun animal(side: Float, legs: Int, toes: Float, half: Float, size: Float, neckUp: Float, wings: Boolean): String {
        val y = if (legs == 0) 0.4f else 1.4f
        val hx = side * (half + 0.45f)
        val hy = y + neckUp
        val r = size
        val parts = mutableListOf(
            limb(-half, y, 0f, 0.42f, 0f, y, 0f, 0.46f, half, y, 0f, 0.4f),
            ball(hx, hy, 0f, r, r * 0.85f, r * 0.8f),
            ball(hx, hy - r * 0.3f, r * 0.8f, r * 0.35f, r * 0.25f, r * 0.3f),
            limb(hx - r * 0.55f, hy + r * 0.6f, 0f, r * 0.3f, hx - r * 0.75f, hy + r * 1.4f, 0f, r * 0.1f),
            limb(hx + r * 0.55f, hy + r * 0.6f, 0f, r * 0.3f, hx + r * 0.75f, hy + r * 1.4f, 0f, r * 0.1f),
        )
        if (legs > 0) parts += limb(side * half * 0.8f, y, 0f, 0.3f, hx - side * 0.1f, hy - r * 0.3f, 0f, r * 0.6f)
        val at = when (legs) { 2 -> listOf(0f); 4 -> listOf(-0.8f, 0.8f); 6 -> listOf(-0.8f, 0f, 0.8f); else -> emptyList() }
        for (a in at) {
            val x = a * half
            parts += limb(x, y - 0.1f, 0.3f, 0.2f, x, 0.7f, 0.32f, 0.14f, x, 0.18f, 0.32f, 0.11f, x + toes * 0.14f, 0.08f, 0.36f, 0.1f, extra = """"m":1,""")
        }
        parts += limb(-side * half, y, 0f, 0.14f, -side * (half + 0.6f), y + 0.3f, 0f, 0.08f, -side * (half + 0.9f), y + 0.8f, 0f, 0.05f)
        if (wings) parts += limb(0f, y + 0.3f, 0.35f, 0.15f, -side * 0.5f, y + 1f, 0.9f, 0.05f, extra = """"m":1,"move":"flap",""")
        val front = hy + r * 0.15f
        val details = listOf(
            eye(hx - r * 0.4f, front, r * 0.8f, -0.15f, 1f), eye(hx + r * 0.4f, front, r * 0.8f, 0.15f, 1f),
            """{"k":"line","r":0.02,"p":[[${hx - r * 0.4f},${hy - r * 0.3f},${r}],[${hx - r * 1.5f},${hy - r * 0.2f},${r * 0.9f}]]}""",
            """{"k":"line","r":0.02,"p":[[${hx + r * 0.4f},${hy - r * 0.3f},${r}],[${hx + r * 1.5f},${hy - r * 0.2f},${r * 0.9f}]]}""",
        )
        return answer(parts, details)
    }

    /** A new seed at each run, so that no rule can hold for one drawing only; ANATOMY_SEED repeats a run. */
    private val seed = System.getenv("ANATOMY_SEED")?.toLong() ?: (System.nanoTime() and 0xffffff)

    private class Being(
        val name: String, val text: String, val heads: Int, val facing: Boolean, val legs: Int, val neck: Boolean,
    )

    /**
     * A made-up being: 0 to 12 legs, long or short, thick or thin, one, two or no heads, with or without neck, tail and
     * wings, the face along the body, to the viewer or between, everything a little crooked and unequal.
     */
    private fun being(rng: Random, i: Int): Being {
        fun f(a: Float, b: Float) = a + rng.nextFloat() * (b - a)
        val facing = rng.nextInt(8) == 0
        val side = if (rng.nextBoolean()) 1f else -1f
        val scale = f(0.6f, 1.6f)
        val legs = if (facing) 2 else rng.nextInt(13)
        val half = f(0.7f, 1.4f) * scale
        val thick = f(0.28f, 0.5f) * scale
        val legLength = if (legs == 0) 0f else f(0.5f, 1.3f) * scale
        val y = legLength + thick * 0.7f
        fun j() = f(-0.03f, 0.03f) * scale
        val parts = ArrayList<String>(); val details = ArrayList<String>()
        if (facing) parts += limb(0f, y, 0f, thick, j(), y + half, 0f, thick * 1.1f)
        else parts += limb(-half, y + j(), 0f, thick, 0f, y + j(), 0f, thick * 1.05f, half, y + j(), 0f, thick * 0.95f)
        val heads = if (facing) 1 else intArrayOf(0, 1, 1, 1, 1, 2)[rng.nextInt(6)]
        val neck = rng.nextInt(4) != 0
        // The face looks between the front of the body (0) and the viewer (a quarter turn).
        val angle = if (rng.nextBoolean()) (Math.PI / 2).toFloat() else f(0f, (Math.PI / 2).toFloat())
        val r = f(0.55f, 0.95f) * thick
        repeat(heads) { n ->
            val hx = if (facing) j() else side * (half + if (neck) r + thick * 0.6f else r * 0.7f)
            val hy = (if (facing) y + half + thick + r * 0.6f else y + (if (neck) thick + r else r * 0.3f)) + n * r * 2.6f
            val lx = if (facing) 0f else side * kotlin.math.cos(angle)
            val lz = if (facing) 1f else kotlin.math.sin(angle)
            // [a] ahead of the face, [b] to its side.
            fun x(a: Float, b: Float) = hx + a * lx - b * lz
            fun z(a: Float, b: Float) = a * lz + b * lx
            parts += ball(hx, hy, 0f, r, r * 0.9f, r)
            parts += ball(x(r * 0.8f, 0f), hy - r * 0.3f, z(r * 0.8f, 0f), r * 0.35f, r * 0.28f, r * 0.35f)
            if (neck && !facing) {
                parts += limb(side * half * 0.8f, y, 0f, r * 0.7f, hx - side * r * 0.3f, hy - r * 0.3f, 0f, r * 0.55f)
            }
            for (ear in listOf(-1f, 1f)) {
                parts += limb(
                    x(0f, ear * r * 0.55f), hy + r * 0.6f, z(0f, ear * r * 0.55f), r * 0.28f,
                    x(0f, ear * r * 0.75f) + j(), hy + r * f(1.2f, 1.6f), z(0f, ear * r * 0.75f), r * 0.1f,
                )
                details += eye(x(r * 0.8f, ear * r * 0.4f) + j(), hy + r * 0.2f + j(), z(r * 0.8f, ear * r * 0.4f), lx, lz)
            }
        }
        for (k in 0 until legs) {
            val x = if (facing) (if (k == 0) -1f else 1f) * thick * 0.6f else
                -half * 0.85f + 1.7f * half * ((k / 2) / maxOf(1, (legs - 1) / 2).toFloat())
            val z = if (facing) 0f else thick * 0.6f * (if (k % 2 == 0) 1f else -1f)
            val toe = (if (rng.nextInt(3) == 0) -1f else 1f) * thick * 0.35f
            val tx = if (facing) x else x + side * toe
            val tz = if (facing) thick * 0.4f else z
            parts += limb(
                x, y, z, thick * 0.4f, x + j(), y * 0.55f, z, thick * 0.28f,
                x + j(), thick * 0.3f, z, thick * 0.22f, tx, thick * 0.18f, tz, thick * 0.2f,
            )
        }
        if (rng.nextBoolean() && !facing) {
            parts += limb(-side * half, y, 0f, thick * 0.3f, -side * (half + f(0.4f, 1f)), y + f(0f, 0.8f), j(), thick * 0.1f)
        }
        if (rng.nextInt(4) == 0 && !facing) {
            parts += limb(0f, y + thick * 0.6f, thick * 0.7f, thick * 0.3f, -side * half * 0.5f, y + thick * 2.5f, thick * 2f, thick * 0.1f, extra = """"m":1,"move":"flap",""")
        }
        return Being("made$i(seed=$seed)", answer(parts, details), heads, facing, legs, neck)
    }

    private fun beings(n: Int = 200): List<Being> {
        println("ANATOMY seed=$seed")
        val rng = Random(seed)
        return List(n) { being(rng, it) }
    }

    private fun madeUp() = beings().map { it.name to it.text }

    @Test
    fun oddBeingsAreSafe() {
        for (b in beings()) {
            val before = read(b.text, false); val after = Anatomy.standAll(before)
            if (b.facing || b.heads == 0) assertSame(b.name, before, Anatomy.stand(before))
            assertEquals(b.name, before.parts.size, after.parts.size)
            assertEquals(b.name, before.details.size, after.details.size)
            for (p in after.parts) if (p is Limb) assertTrue(b.name, p.nodes.all { it.isFinite() })
        }
    }

    @Test
    fun aNeckTurnsNoFartherThanItsJoints() {
        for ((name, text) in stored() + madeUp().take(60)) {
            val bend = BodyBend.create(read(text), 1f) ?: continue
            repeat(600) { bend.update(1f / 60f, 0f, 0f, 0f, 0f, 3f) }
            assertTrue("$name ${bend.headYaw}", abs(bend.headYaw) <= 0.701f)
        }
    }

    /** A person: built wholly facing the viewer. */
    private fun person() = answer(
        listOf(
            limb(0f, 1.2f, 0f, 0.3f, 0f, 2f, 0f, 0.36f), ball(0f, 2.65f, 0f, 0.38f, 0.42f, 0.36f),
            limb(-0.2f, 1.2f, 0f, 0.18f, -0.24f, 0.6f, 0f, 0.13f, -0.25f, 0.1f, 0f, 0.1f, -0.3f, 0.07f, 0.22f, 0.09f),
            limb(0.2f, 1.2f, 0f, 0.18f, 0.24f, 0.6f, 0f, 0.13f, 0.25f, 0.1f, 0f, 0.1f, 0.3f, 0.07f, 0.22f, 0.09f),
            limb(-0.3f, 1.95f, 0f, 0.13f, -0.75f, 1.5f, 0f, 0.09f), limb(0.3f, 1.95f, 0f, 0.13f, 0.75f, 1.5f, 0f, 0.09f),
        ),
        listOf(eye(-0.14f, 2.72f, 0.33f, 0f, 1f), eye(0.14f, 2.72f, 0.33f, 0f, 1f)),
    )

    private fun crab() = File("src/test/resources/motion/crab.json").readText()

    @Test
    fun everyFaceLooksWhereTheBodyGoes() {
        val bad = (stored() + madeUp()).mapNotNull { (name, text) ->
            val d = read(text)
            if (d.kind != DesignKind.CREATURE) return@mapNotNull null
            val a = neck(d) ?: return@mapNotNull null
            if (a < 15f) null else "$name neck=$a was=${neck(read(text, false))}"
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test
    fun everyFootPointsForward() {
        val bad = (stored() + madeUp()).mapNotNull { (name, text) ->
            val d = read(text)
            if (d.kind != DesignKind.CREATURE || backward(d) <= 0.03f) null else "$name ${backward(d)}"
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test
    fun nothingIsLostAndTheEarsArePairs() {
        for ((name, text) in stored() + madeUp()) {
            val before = read(text, false); val after = Anatomy.standAll(before)
            assertEquals(name, before.parts.size, after.parts.size)
            assertEquals(name, before.details.size, after.details.size)
        }
        for (b in beings()) {
            if (b.heads != 1 || b.facing) continue
            val d = read(b.text)
            val eyes = d.details.filterIsInstance<Eye>()
            assertEquals("${b.name} eyes level", eyes[0].center.y, eyes[1].center.y, 0.07f)
            assertEquals("${b.name} eyes paired", eyes[0].center.z, -eyes[1].center.z, 0.1f)
        }
    }

    @Test
    fun whiskersGoWithTheHead() {
        for (side in floatArrayOf(-1f, 1f)) for (size in floatArrayOf(0.34f, 0.55f)) for (legs in intArrayOf(0, 4)) {
            val d = read(animal(side, legs, -side, 0.9f, size, if (legs == 0) 0.25f else 0.5f, false))
            val tips = d.details.filterIsInstance<Line>().map { it.points.last() }
            assertEquals("whiskers to both sides", tips[0].z, -tips[1].z, 0.1f)
        }
    }

    @Test
    fun aBeingThatFacesTheViewerStaysAsItIs() {
        for (text in listOf(person(), crab())) {
            val d = read(text, false)
            assertSame(d, Anatomy.stand(d))
        }
    }

    @Test
    fun standingTwiceChangesNothingMore() {
        for ((name, text) in stored() + madeUp()) {
            val d = read(text)
            assertSame(name, d, Anatomy.stand(d))
        }
    }

    private class Watched(val tiltMean: Float, val tiltHeld: Float, val angle: Float, val neck: Float)

    /** A minute with somebody standing a few steps off to one side. */
    private fun watch(d: FormDesign, seed: Long): Watched {
        val front = BodyFront.angle(d)
        val life = CreatureLife(d, 0.8f, emptyList(), seed, frontX = if (kotlin.math.cos(front) < 0f) -1f else 1f, legCount = 4, frontAngle = front)
        val head = floatArrayOf(3f, 1.65f, 3.5f)
        val dt = 1f / 60f
        var tilt = 0f; var held = 0f; var longest = 0f; var most = 0f
        val angles = ArrayList<Float>()
        for (i in 0 until 3600) {
            life.advance(i * dt, head)
            val roll = abs(CreatureLife.wrapAngle(life.rollDeg / CreatureLife.RAD_TO_DEG)) * CreatureLife.RAD_TO_DEG
            tilt += roll
            // A body banking into a turn while it travels is not a head held aside.
            held = if (roll > 3f && life.speedNow < 0.05f && !life.isAirborne) held + dt else 0f
            longest = maxOf(longest, held)
            most = maxOf(most, abs(life.headYaw) * CreatureLife.RAD_TO_DEG)
            if (i > 600 && life.speedNow < 0.02f) {
                val to = atan2(head[2] - life.offsetZ, head[0] - life.offsetX)
                angles += abs(CreatureLife.wrapAngle(to - (front - life.yaw))) * CreatureLife.RAD_TO_DEG
            }
        }
        angles.sort()
        return Watched(tilt / 3600, longest, if (angles.isEmpty()) 0f else angles[angles.size / 2], most)
    }

    @Test
    fun inMotionItLooksAheadUprightAndComesWithItsFront() {
        val bad = ArrayList<String>()
        for ((name, text) in stored() + madeUp().take(10)) {
            val d = read(text)
            if (d.kind != DesignKind.CREATURE || neck(d) == null) continue
            val w = watch(d, 3L)
            println("WATCH $name tilt=${w.tiltMean} held=${w.tiltHeld} angle=${w.angle} neck=${w.neck}")
            if (w.tiltMean >= 3f || w.tiltHeld > 1.5f || w.angle > 30f || w.neck > 60.5f) {
                bad += "$name tilt=${w.tiltMean} held=${w.tiltHeld} angle=${w.angle} neck=${w.neck}"
            }
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    /** Before beside after, when IW105_PICTURES names a folder: from the person's place, from the front, at three quarters. */
    @Test
    fun pictures() {
        val out = System.getenv("IW105_PICTURES")?.let(::File) ?: return
        val r = CreaturePreviewTest()
        val shown = listOf(
            "cat" to File("src/test/resources/ai/answer-cat.json").readText(),
            "bird" to File("src/test/resources/ai/answer-bird.json").readText(),
            "elephant" to animal(-1f, 4, 1f, 1f, 0.55f, 0.5f, false),
            "dog" to animal(1f, 4, -1f, 0.8f, 0.42f, 0.7f, false),
            "snake" to animal(-1f, 0, 1f, 1.3f, 0.34f, 0.25f, false),
            "person" to person(),
            "crab" to crab(),
            "unseen-six-legs" to animal(1f, 6, -1f, 1.1f, 0.4f, 0.4f, false),
            "unseen-winged-two-legs" to animal(-1f, 2, 1f, 0.6f, 0.45f, 0.9f, true),
        )
        val w = 320
        for ((name, text) in shown) {
            val tiles = ArrayList<ByteArray>()
            for (stand in listOf(false, true)) {
                val d = read(text, stand)
                val world = PaintedWorld.of(FormEngine.build(d, 7L, PaintLimits.FORM), d.skin, 7L)
                val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
                val skin = world.skinPicture?.let { r.skinPictureTexture(it) }
                // The viewer stands at +z; the two other views go by the front the body has afterwards.
                val front = BodyFront.angle(read(text))
                for ((a, yaw) in listOf((Math.PI / 2).toFloat() to 0f, front to 0f, front to 40f)) {
                    tiles += r.renderView(batches, skin, a, yaw, 8f, w, w)
                }
            }
            val sheet = ByteArray(w * 3 * w * 2 * 3)
            tiles.forEachIndexed { i, t ->
                for (row in 0 until w) t.copyInto(sheet, ((i / 3 * w + row) * w * 3 + (i % 3) * w) * 3, row * w * 3, (row + 1) * w * 3)
            }
            r.writePng(File(out, "$name.png"), w * 3, w * 2, sheet)
        }
    }
}
