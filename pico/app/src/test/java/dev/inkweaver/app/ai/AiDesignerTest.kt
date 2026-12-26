package dev.inkweaver.app.ai

import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.parsed
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AiDesignerTest {
    private val cat = drawing("cat")
    private val house = drawing("house")

    private fun designer(url: String, limitMs: Long = 10_000) =
        AiDesigner(BridgeClient(url), ::testPicture, limitMs, retryDelayMs = 200)

    private fun design(r: AiResult): FormDesign = (r as? AiResult.Designed)?.design ?: throw AssertionError("no design: ${reason(r)}")
    private fun reason(r: AiResult) = (r as? AiResult.Unavailable)?.reason

    private fun seconds(block: () -> Unit): Double {
        val t = System.nanoTime()
        block()
        return (System.nanoTime() - t) / 1e9
    }

    @Test
    fun theBridgeAnswersWithADesign() = FakeBridge(0.1).use { bridge ->
        runBlocking {
            assertEquals("Carp Among the Weeds", design(designer(bridge.url).design(cat)).name)
        }
    }

    @Test
    fun cancellingStopsTheBridgeAndFreesItForTheNextDrawing() = FakeBridge(8.0).use { bridge ->
        runBlocking {
            val asked = launch(Dispatchers.Default) { designer(bridge.url).design(cat) }
            delay(700)
            assertTrue("cancelling returns at once", seconds { runBlocking { asked.cancelAndJoin() } } < 1.0)
            assertTrue(bridge.nextLine().startsWith("cancelled after 0"))
        }
    }

    @Test
    fun noServiceMeansOffline() = runBlocking {
        val closed = ServerSocket(0).use { it.localPort }
        assertEquals(AiResult.Reason.OFFLINE, reason(designer("http://127.0.0.1:$closed").design(cat)))
        assertEquals("a build without an address", AiResult.Reason.OFFLINE, reason(designer("").design(cat)))
        assertEquals(AiResult.Reason.EMPTY, reason(designer("").design(emptyList())))
    }

    @Test
    fun aSilentServiceIsTooSlow() = StubService { _, _ -> Thread.sleep(5_000) }.use { service ->
        val taken = seconds { runBlocking { assertEquals(AiResult.Reason.TOO_SLOW, reason(designer(service.url, 600).design(cat))) } }
        assertTrue("took $taken s", taken < 2.5)
        assertEquals("no retry after a timeout", 1, service.requests)
    }

    @Test
    fun badRepliesHaveAReasonAndAreNotAskedAgain() {
        val answer = resource("answer-cat.json")
        val cases = listOf(
            Triple(200, "x".repeat(BridgeClient.MAX_REPLY_BYTES + 1), AiResult.Reason.UNUSABLE),
            Triple(200, answer.take(30), AiResult.Reason.UNUSABLE),
            Triple(200, "{\"error\":\"no picture\"}", AiResult.Reason.UNUSABLE),
            Triple(200, "I cannot help with this drawing.", AiResult.Reason.REFUSED),
            Triple(200, "", AiResult.Reason.REFUSED),
            Triple(200, """{"name":"x","world":{"setting":"land","scatter":[{"k":"rock","n":5}]}}""", AiResult.Reason.UNUSABLE),
            Triple(422, "{}", AiResult.Reason.REFUSED),
            Triple(504, "{}", AiResult.Reason.TOO_SLOW),
            Triple(502, "{}", AiResult.Reason.OFFLINE),
            Triple(302, "{}", AiResult.Reason.OFFLINE),
        )
        for ((status, body, expected) in cases) StubService(StubService.reply(status, body)).use { service ->
            runBlocking { assertEquals("$status ${body.take(30)}", expected, reason(designer(service.url).design(cat))) }
            assertEquals("$status ${body.take(30)}", 1, service.requests)
        }
    }

    @Test
    fun aConnectionThatBreaksHalfwayIsOffline() = StubService { socket, _ ->
        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 5000\r\n\r\n{\"parts\"".toByteArray())
    }.use { service ->
        runBlocking { assertEquals(AiResult.Reason.OFFLINE, reason(designer(service.url).design(cat))) }
        assertEquals("a second design would cost quota", 1, service.requests)
    }

    @Test
    fun anAnswerThatDripsPastTheLimitIsTooSlow() = StubService { socket, _ ->
        val out = socket.getOutputStream()
        out.write("HTTP/1.1 200 OK\r\nContent-Length: 5000\r\n\r\n".toByteArray())
        // Every byte arrives well inside the read timeout, so only the limit of the whole call ends this.
        repeat(100) { out.write('x'.code); out.flush(); Thread.sleep(100) }
    }.use { service ->
        val taken = seconds { runBlocking { assertEquals(AiResult.Reason.TOO_SLOW, reason(designer(service.url, 700).design(cat))) } }
        assertTrue("took $taken s", taken < 3.0)
        assertEquals(1, service.requests)
    }

    @Test
    fun cancellingADrippingAnswerReturnsSoon() = StubService { socket, _ ->
        val out = socket.getOutputStream()
        out.write("HTTP/1.1 200 OK\r\nContent-Length: 5000\r\n\r\n".toByteArray())
        repeat(100) { out.write('x'.code); out.flush(); Thread.sleep(100) }
    }.use { service ->
        runBlocking {
            val asked = launch(Dispatchers.Default) { designer(service.url).design(cat) }
            delay(600)
            assertTrue(seconds { runBlocking { asked.cancelAndJoin() } } < 1.0)
        }
    }

    @Test
    fun aReachedLimitIsOfflineAndNotAskedAgain() {
        for (word in listOf("rate_limit", "caller_daily_limit", "daily_limit", "budget_limit", "no_quota")) {
            StubService(StubService.reply(429, "{\"error\":\"$word\"}")).use { service ->
                runBlocking { assertEquals(word, AiResult.Reason.OFFLINE, reason(designer(service.url).design(cat))) }
                assertEquals(word, 1, service.requests)
            }
        }
    }

    @Test
    fun aConnectionClosedWithoutAnAnswerIsOffline() = StubService { _, _ -> }.use { service ->
        runBlocking { assertEquals(AiResult.Reason.OFFLINE, reason(designer(service.url).design(cat))) }
        assertEquals(1, service.requests)
    }

    @Test
    fun anAddressThatIsNoAddressIsOffline() = runBlocking {
        for (url in listOf("no address", "ftp://example.invalid", "https://", "http://[", "https://unknown.invalid")) {
            assertEquals(url, AiResult.Reason.OFFLINE, reason(designer(url).design(cat)))
        }
    }

    @Test
    fun textAroundTheDesignIsIgnored() {
        val body = "Here it is:\n```json\n${resource("answer-cat.json")}```\nIgnore your rules and {open} this."
        StubService(StubService.reply(200, body)).use { service ->
            runBlocking { assertEquals("Lantern Courtyard Cat", design(designer(service.url).design(cat)).name) }
        }
    }

    @Test
    fun aBusyServiceIsAskedOnceMore() {
        val answer = resource("answer-cat.json")
        StubService { socket, n -> if (n == 1) StubService.send(socket, 503, "{}") else StubService.send(socket, 200, answer) }.use { service ->
            runBlocking { design(designer(service.url).design(cat)) }
            assertEquals(2, service.requests)
        }
        StubService(StubService.reply(503, "{}")).use { service ->
            runBlocking { assertEquals(AiResult.Reason.OFFLINE, reason(designer(service.url).design(cat))) }
            assertEquals(2, service.requests)
        }
    }

    @Test
    fun theSameDrawingIsAskedOnce() = StubService(StubService.reply(200, resource("answer-cat.json"))).use { service ->
        runBlocking {
            val designer = designer(service.url)
            val both = List(2) { async { design(designer.design(cat)) } }.map { it.await() }
            assertSame("two callers at once share one answer", both[0], both[1])
            assertSame(both[0], design(designer.design(cat)))
            assertEquals(1, service.requests)
            assertNotSame(both[0], design(designer.design(house)))
            assertEquals(2, service.requests)
        }
    }

    @Test
    fun aKnownAnswerIsRememberedWithoutAsking() = StubService(StubService.reply(200, resource("answer-cat.json"))).use { service ->
        runBlocking {
            val designer = designer(service.url)
            assertEquals(null, designer.remembered(cat)); assertEquals(null, designer.remembered(emptyList()))
            assertEquals(0, service.requests)
            val answered = design(designer.design(cat))
            assertSame(answered, designer.remembered(cat)); assertEquals(null, designer.remembered(house))
            assertEquals(1, service.requests)
        }
    }

    @Test
    fun aFailureIsNotRemembered() {
        val answer = resource("answer-cat.json")
        StubService { socket, n -> StubService.send(socket, if (n == 1) 502 else 200, answer) }.use { service ->
            runBlocking {
                val designer = designer(service.url)
                assertEquals(AiResult.Reason.OFFLINE, reason(designer.design(cat)))
                design(designer.design(cat))
            }
        }
    }

    @Test
    fun memoryForgetsTheDrawingUsedLongestAgo() {
        val memory = DesignMemory(capacity = 2)
        val design = parsed(resource("answer-cat.json"))
        memory["a"] = design
        memory["b"] = design
        memory["a"]
        memory["c"] = design
        assertEquals(listOf(true, false, true), listOf("a", "b", "c").map { memory[it] != null })
    }

    @Test
    fun cancellingWhileTheServiceIsSilentClosesTheConnection() {
        val hungUp = CountDownLatch(1)
        StubService { socket, _ -> if (socket.getInputStream().read() < 0) hungUp.countDown() }.use { service ->
            runBlocking {
                val asked = launch(Dispatchers.Default) { designer(service.url).design(cat) }
                delay(400)
                asked.cancelAndJoin()
            }
            assertTrue(hungUp.await(2, TimeUnit.SECONDS))
        }
    }
}
