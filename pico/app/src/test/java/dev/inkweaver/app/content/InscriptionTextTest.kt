package dev.inkweaver.app.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InscriptionTextTest {
    private fun shown(name: String) = InscriptionText.letters(name).joinToString("")

    @Test
    fun aNameIsCutAtWholeWordsAndKeepsItsNoun() {
        assertEquals("Cat", shown("Cat"))
        assertEquals("Brocade Carp", shown("Silkfin Brocade Carp"))
        assertEquals("Thunderstorm", shown("The Thunderstorms".dropLast(1)))
        assertEquals("one long word is cut", "Hippopotamus", shown("Hippopotamusses"))
        assertEquals("", shown(" \n\t "))
    }

    @Test
    fun anUntrustedNameIsOnlyShortPlainText() {
        for (name in listOf("a\u202Egnp.exe", "x\u0000y\nz", "\u200B\u200B", "<b>hi</b> {x}", "\uD83D\uDC08\uD83D\uDC08 cat", "e\u0301".repeat(40), "w ".repeat(500))) {
            val letters = InscriptionText.letters(name)
            assertTrue(name, letters.size <= InscriptionText.MOST)
            for (c in letters.joinToString("")) assertTrue(name, !c.isISOControl() && Character.getType(c) != Character.FORMAT.toInt())
        }
        assertEquals("an accent stays on its letter", List(12) { "e\u0301" }, InscriptionText.letters("e\u0301".repeat(40)))
    }
}
