package dev.inkweaver.app.form

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.look.SUBJECT_FORM_LIMITS
import dev.inkweaver.app.look.SUBJECT_PAINT_LIMITS
import dev.inkweaver.app.look.SubjectStage
import dev.inkweaver.app.look.subjectOnlyDesign
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.PaintedWorld
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import org.junit.Test

class DisturbedAnswersTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    @Test
    fun disturbedAnswersStayFiniteAndWithinBudget() {
        val seed = System.getProperty("inkweaver.fuzz.seed")?.toInt() ?: TestSeed.int
        val count = System.getProperty("inkweaver.fuzz.count")?.toInt() ?: 24
        require(count > 0)
        println("Disturbed answers seed=$seed count=$count")

        val fixtures = listOf("bird", "cat", "dragon", "fish", "flower", "house", "long", "shelled", "winged")
        val sources = fixtures.associateWith { label ->
            checkNotNull(javaClass.getResource("/ai/answer-$label.json")).readText()
        }
        val pool = fixtures.map { label ->
            val design = parse(sources.getValue(label), stand = false)
            BaseAnswer(label, design, design.details.any { it is Eye })
        }
        val donors = pool.filter { it.hadEyes && it.design.parts.count { p -> p !is Ball || !p.cut } >= 2 }
        val order = pool.indices.shuffled(Random(seed.toLong() * 31 + 7))
        val workers = ForkJoinPool(2)
        val failures = ConcurrentLinkedQueue<String>()
        val completed = AtomicInteger()
        try {
            workers.submit {
                (0 until count).toList().parallelStream().forEach { index ->
                    val caseSeed = seed + index
                    var description = "case $index ($caseSeed)"
                    try {
                        val (base, disturbed, mutations) = disturbAnswer(caseSeed, index, pool, donors, order) {
                            parse(withMalformedPart(sources.getValue(it.label), caseSeed), stand = false)
                        }
                        description += ", ${base.label} [$mutations]"
                        // The jury and parser use this same repair order before building.
                        val settled = SoundBody.settle(disturbed)
                        val stood = Face.endear(SoundBody.join(SoundBody.shod(settled, Anatomy.standAll(settled))))
                        verifyMeshes(subjectOnlyDesign(SoundBody.awaken(stood)), caseSeed.toLong())
                    } catch (failure: Exception) {
                        val location = failure.stackTrace.firstOrNull { it.className.startsWith("dev.inkweaver.") }
                        failures += "$description: ${failure.javaClass.simpleName}: ${failure.message} at $location"
                    }
                    val done = completed.incrementAndGet()
                    if (count > 100 && (done % 100 == 0 || done == count)) {
                        println("Disturbed answers seed=$seed completed=$done/$count failures=${failures.size}")
                    }
                }
            }.get()
        } finally {
            workers.shutdown()
        }
        check(failures.isEmpty()) {
            "Seed $seed: ${failures.size} of $count failed\n" + failures.sorted().take(20).joinToString("\n")
        }
    }

    private fun withMalformedPart(answer: String, seed: Int): String {
        val entry = when (Random(seed).nextInt(4)) {
            0 -> "null"
            1 -> """{"k":"limb","p":[[],null]}"""
            2 -> """{"k":"ball","c":[0,"not a number",0]}"""
            else -> """{"k":"box","c":[]}"""
        }
        val open = checkNotNull(Regex(""""parts"\s*:\s*\[""").find(answer))
        return answer.replaceRange(open.range, "${open.value}$entry,")
    }

    @Test
    fun narrowFaceWithCutMouthCanBePainted() {
        val design = parse(
            """{"kind":"creature","parts":[
              {"k":"ball","c":[0,0.4,0],"s":[0.3,0.4,0.3]},
              {"k":"cut","c":[0.27,0.32,0],"s":[0.13,0.03,0.1]}
            ],"details":[{"k":"eye","c":[0.27,0.46,0.034],"d":[1,0,0],"r":0.025,"m":true}]}""",
            stand = false,
        )
        verifyMeshes(subjectOnlyDesign(design), 176L)
    }

    @Test
    fun thinFeatherFanCanBeBuilt() {
        val design = parse(
            """{"kind":"creature","skin":{"pattern":"feathers"},"parts":[
              {"k":"ball","c":[0,0.4,0],"s":[0.28,0.4,0.24]}
            ],"details":[
              {"k":"fan","o":[0,0.5,0.18],"tips":[[0.16,0.55,0.5],[-0.1,0.5,0.47]],"w":0.03,"move":"flap"}
            ]}""",
            stand = false,
        )
        verifyMeshes(subjectOnlyDesign(design), 176L)
    }

    @Test
    fun unbuildablePartsLeaveTheRestVisible() {
        val design = parse(
            """{"kind":"object","parts":[
              {"k":"ball","c":[-1,0.4,0],"s":[0.3,0.4,0.3]},
              {"k":"ball","c":[1,0.12,0],"s":[0.1,0.1,0.1],"b":0},
              {"k":"cut","c":[1,0.12,0],"s":[0.2,0.2,0.2],"b":0},
              {"k":"limb","p":[[],null]}
            ],"details":[{"k":"fan","o":[0,0,0],"tips":[]}]}""",
            stand = false,
        )
        check(design.parts.size == 3 && design.details.isEmpty())
        val painted = verifyMeshes(subjectOnlyDesign(design), 176L)
        val body = painted.batches.filter { it.layer == PaintLayer.SCULPTURE && it.contourBase == null }
        check(body.isNotEmpty() && body.all { batch -> batch.positions.indices.step(3).all { batch.positions[it] < 0f } })
    }

    private fun parse(answer: String, stand: Boolean): FormDesign {
        val result = DesignParser.parse(answer, stand = stand)
        check(result is DesignResult.Success) { "Could not parse answer: $result" }
        return result.design
    }

    private fun verifyMeshes(design: FormDesign, seed: Long): PaintedWorld {
        val form = FormEngine.build(design, seed, SUBJECT_FORM_LIMITS)
        val sculptures = listOfNotNull(form.sculpture) + form.others.mapNotNull { it.sculpture }
        val details = form.details + form.others.flatMap { it.details }
        check(sculptures.sumOf { it.mesh.triangleCount } <= SUBJECT_FORM_LIMITS.sculptureTriangles) { "Sculpture triangle limit" }
        check(details.sumOf { it.mesh.triangleCount } <= SUBJECT_FORM_LIMITS.detailTriangles) { "Detail triangle limit" }
        for (mesh in sculptures.map { it.mesh } + details.map { it.mesh }) {
            check(mesh.positions.all { it.isFinite() } && mesh.normals.all { it.isFinite() } && mesh.colors.all { it.isFinite() }) {
                "Non-finite form mesh"
            }
        }

        val painted = PaintedWorld.of(form, design.skin, seed, SUBJECT_PAINT_LIMITS)
        val limit = when (painted.ground) {
            Ground.CLOUD -> SUBJECT_PAINT_LIMITS.triangles
            Ground.WATER -> SUBJECT_PAINT_LIMITS.water
            else -> SUBJECT_PAINT_LIMITS.land + SUBJECT_PAINT_LIMITS.fields
        }
        check(painted.triangles <= limit) { "Painted triangle limit: ${painted.triangles} > $limit" }
        val batches = painted.batches + painted.movers.map { it.batch } +
            listOfNotNull(painted.shadows, painted.subjectShadow) + painted.subjectShadows
        for (mesh in batches) {
            check(mesh.positions.all { it.isFinite() } && mesh.uvs.all { it.isFinite() } &&
                mesh.colors.all { it.isFinite() } && mesh.inkColors.all { it.isFinite() }) { "Non-finite painted mesh" }
        }

        val stage = SubjectStage(design, painted, seed)
        stage.step(1f / 30, 1f / 30, floatArrayOf(0f, 1.6f, 5f))
        check(stage.mine.indices.all { i -> stage.localPositions(i).all { it.isFinite() } }) { "Non-finite posed mesh" }
        return painted
    }
}
