package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.Anatomy
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.Part
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.look.SubjectStage
import java.io.File
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** A child's cat has a head larger than its body, and cheeks that bear the eyes. They are one head, not one to each eye. */
class BigHeadTest {
    @get:Rule val seed = TestSeed

    private fun design(name: String): FormDesign =
        (DesignParser.parse(File("src/test/resources/ai/$name").readText()) as DesignResult.Success).design

    @Test
    fun aHeadLargerThanItsBodyIsOneHead() {
        val faces = Anatomy.faceAttachments(design("answer-bighead.json"))
        assertEquals(1, faces.size)
        assertTrue("only ${faces.single().parts.size} parts", faces.single().parts.size >= 11)
    }

    @Test
    fun itsSkinHoldsTogetherWhileItLives() {
        val design = design("answer-bighead.json")
        val world = PaintedWorld.of(FormEngine.build(design, 7L, PaintLimits.FORM), design.skin, 7L)
        val stage = SubjectStage(design, world, seed.value)
        val random = Random(seed.value)
        val eye = floatArrayOf(0f, 1.6f, 5f)
        val skin = stage.mine.indices.filter { stage.mine[it].texture == PaintTexture.SKIN }
        var time = 0f
        for (frame in 0 until 900) {
            if (frame % 90 == 0) { eye[0] = random.nextFloat() * 8f - 4f; eye[2] = 2f + random.nextFloat() * 4f }
            time += 1f / 30f
            stage.step(1f / 30f, time, eye)
            if (frame % 15 != 0) continue
            var most = 0f
            for (n in skin) {
                val rest = stage.mine[n].positions
                val now = stage.binds[n]?.outPos ?: rest
                val faces = stage.mine[n].indices
                for (i in faces.indices) {
                    val a = faces[i] * 3
                    val b = faces[if (i % 3 == 2) i - 2 else i + 1] * 3
                    // The face and all about it; ears may give a little at their root.
                    if (rest[a + 1] < 1.5f || rest[a + 1] > 3f) continue
                    fun long(p: FloatArray): Float {
                        val x = p[a] - p[b]; val y = p[a + 1] - p[b + 1]; val z = p[a + 2] - p[b + 2]
                        return sqrt(x * x + y * y + z * z)
                    }
                    if (rest[a] < 1.5f) most = max(most, long(now) - long(rest))
                }
            }
            assertTrue("torn by $most m at $time s", most < 0.12f)
        }
    }

    private val skull = Ball(P3(0f, 1.8f, 0f), P3(1f, 1f, 1f), false, 0.1f, false)

    private fun being(eyes: List<P3>, vararg parts: Part) = FormDesign(
        "made", "", DesignKind.CREATURE, null, Skin(SkinPattern.NONE, 0x8090a0, 0xd0a040, 0f),
        parts.toList(), eyes.map { Eye(it, 0.1f, P3(-1f, 0f, 0f), 0x302010, false) },
        WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
    )

    private val twoEyes = listOf(P3(-0.93f, 2.1f, 0.3f), P3(-0.93f, 2.1f, -0.3f))

    private fun stroke(vararg n: Float, mirror: Boolean = false) = Limb(n, 0.1f, mirror)
    private fun ball(x: Float, y: Float, z: Float, rx: Float, ry: Float = rx, rz: Float = rx) =
        Ball(P3(x, y, z), P3(rx, ry, rz), false, 0.1f, false)

    private fun turned(d: FormDesign) = Anatomy.faceAttachments(d).flatMap { a -> a.parts.map { it.part } }.toSet()

    /** Legs of three short joints from the round body itself, [out] beyond its surface, and a belly under it. */
    private fun roundWithLegs(out: Float): FormDesign {
        val top = 1.8f - sqrt(1f - 0.45f * 0.45f) - out
        val legs = floatArrayOf(-0.45f, 0.45f).map { x ->
            stroke(x, top + 0.06f, 0f, 0.16f, x, 0.72f, 0f, 0.14f, x, 0.45f, 0f, 0.13f, x, 0.12f, 0f, 0.12f, mirror = false)
        }
        return being(twoEyes, skull, ball(0f, 0.8f, 0f, 0.4f), legs[0], legs[1])
    }

    @Test
    fun aLegOfSeveralJointsOutOfTheRoundThingMakesItNoHead() {
        val d = roundWithLegs(0f)
        assertTrue("the round body turns as a head", skull !in turned(d))
        assertTrue("the rig turns the round body", necks(d).all { it < 2 })
    }

    @Test
    fun aLegRootedJustOutsideTheSurfaceIsJoinedByItsThickness() {
        val d = roundWithLegs(0.1f)
        assertTrue("the round body turns as a head", skull !in turned(d))
        assertTrue("the rig turns the round body", necks(d).all { it < 2 })
    }

    @Test
    fun aBodyDrawnAsOneThickStrokeCarriesItsLargeHead() {
        val body = stroke(-0.2f, 1.1f, 0f, 0.42f, 0.3f, 0.5f, 0f, 0.45f, 1.3f, 0.42f, 0f, 0.3f)
        val muzzle = ball(-1f, 1.6f, 0f, 0.28f)
        val d = being(twoEyes, skull, muzzle, body)
        val head = turned(d)
        assertTrue("the skull does not turn", skull in head)
        assertTrue("the muzzle stays behind", muzzle in head)
        assertTrue("the body turns with the head", body !in head)
    }

    @Test
    fun anEyeThatLiesBetterOnASecondHeadStaysThere() {
        val small = ball(1.45f, 1.9f, 0f, 0.42f)
        val eyes = listOf(P3(-0.93f, 2.1f, 0.3f), P3(1.03f, 1.9f, 0f))
        val d = being(eyes, skull, small, ball(0.4f, 0.55f, 0f, 1.1f, 0.6f, 0.8f))
        assertEquals("two heads", 2, Anatomy.faceAttachments(d).size)
    }

    /** Three drawings: each leg bends at its knees elsewhere, its root sits more or less deep, and it wears a broad boot. */
    @Test
    fun broadBootsDoNotOutweighTheRootsOfTheLegs() {
        val random = Random(seed.value)
        repeat(3) {
            fun within(a: Float, b: Float) = a + random.nextFloat() * (b - a)
            val boot = within(0.26f, 0.34f)
            val legs = floatArrayOf(-0.45f, 0.45f).flatMap { x ->
                val top = 1.8f - sqrt(1f - x * x) + within(-0.04f, 0.08f)
                listOf(
                    stroke(x, top, 0f, 0.15f, x + within(-0.08f, 0.08f), within(0.6f, 0.75f), 0f, 0.13f,
                        x + within(-0.08f, 0.08f), within(0.35f, 0.5f), 0f, 0.12f, x, 0.14f, 0f, 0.12f),
                    ball(x, 0.14f, 0f, boot, 0.6f * boot, boot),
                )
            }
            val d = being(twoEyes, skull, ball(0f, 0.8f, 0f, 0.4f), *legs.toTypedArray())
            assertTrue("the round body turns as a head", skull !in turned(d))
            assertTrue("the rig turns the round body", necks(d).all { it < 2 })
        }
    }

    @Test
    fun aTallBootNearTheKneeDoesNotOwnTheHip() {
        val random = Random(seed.value)
        val hips = listOf(-1f, 1f).map { side ->
            val x = side * (0.46f + random.nextFloat() * 0.06f)
            P3(x, 1.8f - sqrt(1f - x * x) - 0.03f, random.nextFloat() * 0.08f - 0.04f)
        }
        val legs = hips.map { hip ->
            stroke(
                hip.x, hip.y, hip.z, 0.16f,
                hip.x, hip.y - 0.15f, hip.z + 0.04f, 0.15f,
                hip.x, hip.y - 0.35f, hip.z - 0.04f, 0.13f,
                hip.x, 0.11f, hip.z, 0.12f,
            )
        }
        val hipPoints = hips.flatMap { listOf(it.x, it.y, it.z) }.toFloatArray()
        val belly = ball(0f, 0.8f, 0f, 0.4f)
        for (height in listOf(0.39f, 0.42f, 0.45f)) {
            val boots = hips.map { hip -> ball(hip.x, hip.y - 0.49f, hip.z, 0.36f, height, 0.36f) }
            val d = being(twoEyes, skull, belly, *(legs + boots).toTypedArray())
            assertTrue("boot radius $height: the round body turns as a head", skull !in turned(d))
            val binding = checkNotNull(BodyBend.create(d, 1f)).bind(hipPoints)
            assertTrue("boot radius $height: a hip turns with the head", binding.head.all { it == 0f })
            assertTrue("boot radius $height: a hip tilts with the head", binding.level.all { it.all { weight -> weight == 0f } })
        }
    }

    @Test
    fun aThickArmHangingBesideItDoesNotTakeTheBodyFromALargeHead() {
        val body = stroke(-0.2f, 1.1f, 0f, 0.42f, 0.3f, 0.5f, 0f, 0.45f, 1.3f, 0.42f, 0f, 0.3f)
        val muzzle = ball(-1f, 1.6f, 0f, 0.28f)
        for (side in floatArrayOf(-1f, 1f)) {
            val arm = stroke(0.5f, 0.7f, 0.75f * side, 0.36f, 0.55f, 0.15f, 0.78f * side, 0.36f)
            val head = turned(being(twoEyes, skull, muzzle, body, arm))
            assertTrue("the skull does not turn", skull in head)
            assertTrue("the muzzle stays behind", muzzle in head)
            assertTrue("the body or the arm turns with the head", body !in head && arm !in head)
        }
    }

    /** The solids of each head the rig turns by itself. */
    private fun necks(d: FormDesign): List<Int> {
        val bend = BodyBend.create(d, -1f) ?: return emptyList()
        fun read(o: Any, name: String) = o.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(o)
        return (read(bend, "necks") as List<*>).map { (read(it!!, "head") as List<*>).size }
    }

    /** Without eyes there is no face to make a head of, wherever its long stroke starts. */
    @Test
    fun theRuleIsNotAskedWithAPointThatIsNoEye() {
        val tail = stroke(-0.2f, 1.8f, 0f, 0.2f, 1.6f, 1.0f, 0f, 0.2f, 3f, 0.6f, 0f, 0.18f, 4.4f, 0.6f, 0f, 0.12f)
        val d = being(emptyList(), skull, ball(0.3f, 0.6f, 0f, 0.45f), tail)
        assertTrue("turned without eyes: ${necks(d)}", necks(d).isEmpty())
    }
}
