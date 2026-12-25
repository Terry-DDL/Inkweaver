package dev.inkweaver.app.paint

import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.checkClosed
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** What holds for every picture, however it changes: no hole, no NaN, within the triangle budget, colours in range. */
class LastingRulesTest {
    @Test
    fun everyStoredAnswerKeepsThem() {
        val files = listOf("ai", "anything", "form", "motion").flatMap { File("src/test/resources/$it").listFiles().orEmpty().toList() }
            .filter { it.extension == "json" }
        val read = files.parallelStream().mapToInt { file ->
            val d = (DesignParser.parse(file.readText()) as? DesignResult.Success)?.design ?: return@mapToInt 0
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            built.sculpture?.let { checkClosed(file.name, it.mesh) }
            checkWorld(file.name, PaintedWorld.of(built, d.skin, 7L))
            1
        }.sum()
        assertTrue("only $read of ${files.size} answers are read", read >= 30)
    }
}
