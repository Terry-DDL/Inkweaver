package dev.inkweaver.app.ai

import dev.inkweaver.app.form.JsonReader
import dev.inkweaver.app.form.strokes
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.assertTrue

/** Drawings with a real answer in `resources/ai`. */
internal val ANSWERED = listOf("cat", "fish", "bird", "house", "flower", "land")

internal fun resource(name: String): String =
    checkNotNull(AnswersTest::class.java.getResource("/ai/$name")) { "Missing $name" }.readText()

internal fun drawing(name: String): List<FloatArray> =
    if (name in listOf("cat", "house", "flower")) ownStrokes(name) else strokes(name)

private fun ownStrokes(name: String) = (JsonReader(resource("strokes-$name.json")).read() as List<*>).map { stroke ->
    (stroke as List<*>).flatMap { it as List<*> }.map { (it as Double).toFloat() }.toFloatArray()
}

/** Stands in for the Android bitmap: a PNG signature, then the lines themselves. */
internal fun testPicture(lines: List<FloatArray>): ByteArray =
    byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10) +
        lines.joinToString("|") { it.joinToString() }.toByteArray()

/** The real bridge script with its fixture instead of the AI. */
internal class FakeBridge(delaySeconds: Double) : Closeable {
    private val process = ProcessBuilder(
        "python3", "-B", File("../../tools/ai-bridge/bridge.py").path, "--fake", "--port", "0", "--delay", "$delaySeconds",
    ).redirectErrorStream(true).start()
    private val output = process.inputStream.bufferedReader()
    val url: String

    init {
        val line = output.readLine().orEmpty()
        url = checkNotNull(Regex("http://127\\.0\\.0\\.1:\\d+").find(line)) { "The bridge did not start: $line" }.value
    }

    /** The next line that the bridge prints, one for every request. */
    fun nextLine(): String = output.readLine()

    override fun close() {
        process.destroy()
        assertTrue("the bridge stops", process.waitFor(5, TimeUnit.SECONDS))
    }
}

/** Reads each request in full, then lets [answer] do what a broken or slow service would do. */
internal class StubService(private val answer: (Socket, Int) -> Unit) : Closeable {
    private val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
    private val count = AtomicInteger()
    val requests: Int get() = count.get()
    val url = "http://127.0.0.1:${server.localPort}"

    init {
        thread(isDaemon = true) {
            try {
                while (true) {
                    val socket = server.accept()
                    thread(isDaemon = true) { serve(socket) }
                }
            } catch (_: SocketException) {
                // Closed by the test.
            }
        }
    }

    private fun serve(socket: Socket) = socket.use {
        try {
            val head = StringBuilder()
            val input = it.getInputStream()
            while (!head.endsWith("\r\n\r\n")) head.append(input.read().also { b -> check(b >= 0) }.toChar())
            val length = checkNotNull(Regex("(?i)content-length: (\\d+)").find(head)).groupValues[1].toInt()
            input.readNBytes(length)
            answer(it, count.incrementAndGet())
        } catch (_: SocketException) {
            // The client hung up, as some tests want.
        }
    }

    override fun close() = server.close()

    companion object {
        fun reply(status: Int, body: String): (Socket, Int) -> Unit = { socket, _ -> send(socket, status, body) }

        fun send(socket: Socket, status: Int, body: String) {
            val bytes = body.toByteArray()
            socket.getOutputStream().run {
                write("HTTP/1.1 $status X\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                write(bytes)
                flush()
            }
        }
    }
}
