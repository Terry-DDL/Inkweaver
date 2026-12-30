package dev.inkweaver.app.touch

import dev.inkweaver.app.TestSeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.random.Random

class HandSourceTest {
    @get:Rule val seeded = TestSeed

    /** Frames of uneven length from [from] to [to]; the times at which a new tracking is asked for. */
    private fun PointerHeal.run(random: Random, from: Long, to: Long, found: Boolean): List<Long> {
        val asked = mutableListOf<Long>()
        var now = from
        while (now < to) {
            if (due(found, now)) asked += now
            now += random.nextLong(8, 40)
        }
        return asked
    }

    @Test
    fun whatIsThereIsNeverRestarted() {
        val random = Random(TestSeed.value)
        val heal = PointerHeal()
        assertEquals(emptyList<Long>(), heal.run(random, 0, random.nextLong(10_000, 100_000), found = true))
    }

    @Test
    fun aLossIsHealedAfterAboutASecondAndAgainAtACalmPace() {
        val random = Random(TestSeed.value)
        repeat(50) {
            val heal = PointerHeal()
            val lost = random.nextLong(1, 1_000_000)
            heal.run(random, 0, lost, found = true)
            val asked = heal.run(random, lost, lost + 20_000, found = false)
            assertTrue("$asked", asked.first() - lost in 1_000..1_100)
            val gaps = asked.zipWithNext { a, b -> b - a }
            assertTrue("$gaps", gaps.size >= 8 && gaps.all { it in 2_000..2_040 })
        }
    }

    @Test
    fun aShortGapOrAReturnStartsTheCountAnew() {
        val random = Random(TestSeed.value)
        val heal = PointerHeal()
        var now = 0L
        repeat(100) {
            val gap = random.nextLong(1, 1_000)
            assertEquals(emptyList<Long>(), heal.run(random, now, now + gap, found = false))
            now += gap
            assertEquals(false, heal.due(true, now))
            now += 1
        }
        heal.run(random, now, now + 5_000, found = false)
        heal.reset()
        assertEquals(emptyList<Long>(), heal.run(random, now + 5_000, now + 5_900, found = false))
    }

    /** A tracking service that fails at random: a start can throw once it has registered, a stop before it has let go. */
    private class Service(private val random: Random) {
        val registered = mutableSetOf<Int>()
        var opened = 0
        var failing = true

        private fun fail() {
            if (failing && random.nextBoolean()) throw if (random.nextBoolean()) IllegalStateException() else LinkageError()
        }

        val tracking = OneTracking(
            open = { fail(); ++opened },
            start = { fail(); registered += it; fail() },
            stop = { fail(); registered -= it },
        )
    }

    @Test
    fun neverMoreThanOneTrackingIsRegisteredWhateverFails() {
        val random = Random(TestSeed.value)
        repeat(100) {
            val service = Service(random)
            val heal = PointerHeal()
            var now = 0L
            service.tracking.renew()
            repeat(20) {
                for (asked in heal.run(random, now, now + random.nextLong(1_000, 10_000), found = false)) {
                    service.tracking.renew()
                    assertTrue("${service.registered}", service.registered.size <= 1)
                }
                now += 10_000
                // Pause and return.
                if (service.tracking.close()) assertEquals(emptySet<Int>(), service.registered)
                assertTrue("${service.registered}", service.registered.size <= 1)
                heal.reset()
                service.tracking.renew()
                assertTrue("${service.registered}", service.registered.size <= 1)
            }
            // Once the service works again, the next try opens a fresh one and pause leaves none.
            service.failing = false
            val before = service.opened
            service.tracking.renew()
            assertEquals(setOf(before + 1), service.registered)
            assertTrue(service.tracking.close())
            assertEquals(emptySet<Int>(), service.registered)
        }
    }
}
