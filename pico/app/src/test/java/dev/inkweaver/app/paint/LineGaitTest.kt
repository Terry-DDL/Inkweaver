package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Gait
import dev.inkweaver.app.form.parsed
import kotlin.random.Random
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class LineGaitTest {
    private val seed = System.nanoTime()
    private val random = Random(seed)

    private fun design(kind: String, setting: String, gait: String?) = parsed(
        """{"kind":"$kind","parts":[{"k":"ball","c":[0,${0.4f + random.nextFloat() * 2f},0],"s":[${0.2f + random.nextFloat()},0.6,0.4]}],""" +
            (if (gait == null) "" else """"nature":{"gait":"$gait"},""") + """"world":{"setting":"$setting","ground":"grass"}}""",
    )

    @Test fun whateverCanMoveTakesALineAndOnlyWhatCannotStays() {
        repeat(40) {
            for (setting in listOf("land", "air", "underwater")) for (kind in listOf("creature", "abstract")) {
                for (gait in listOf("none", null)) {
                    assertNotEquals("seed $seed $kind $setting $gait", Gait.NONE, CreatureLife.lineGait(design(kind, setting, gait)))
                }
            }
            // A made thing stays wherever it is, in the air and under water too, unless its numbers say that it moves.
            for (setting in listOf("land", "air", "underwater")) for (gait in listOf("none", null)) {
                assertEquals("seed $seed $setting $gait", Gait.NONE, CreatureLife.lineGait(design("object", setting, gait)))
            }
            assertEquals("seed $seed", Gait.FLY, CreatureLife.lineGait(design("object", "air", "fly")))
            assertEquals("seed $seed: its own way is kept", Gait.SWIM, CreatureLife.lineGait(design("creature", "land", "swim")))
        }
    }
}
