package dev.inkweaver.app.form

import org.junit.Assert.fail
import org.junit.Test

class RoughDrawingsTest {
    @Test
    fun allRoughDrawingAnswersParse() {
        assertDrawingAnswersParse("rough")
    }

    @Test
    fun allSecondSetDrawingAnswersParse() {
        assertDrawingAnswersParse("rough2")
    }

    private fun assertDrawingAnswersParse(directory: String) {
        for (index in 1..24) {
            val stem = "$directory/${index.toString().padStart(2, '0')}"
            checkNotNull(javaClass.getResource("/$stem.png")) { "$stem.png is missing" }
            val json = checkNotNull(javaClass.getResourceAsStream("/$stem.json")) {
                "$stem.json is missing"
            }.bufferedReader().use { it.readText() }
            when (val result = DesignParser.parse(json)) {
                is DesignResult.Success -> Unit
                is DesignResult.Failure -> fail("$stem.json did not parse: ${result.reason}")
            }
        }
    }
}
