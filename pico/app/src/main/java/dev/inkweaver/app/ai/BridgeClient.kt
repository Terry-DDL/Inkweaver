package dev.inkweaver.app.ai

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What came back over the wire. The text is untrusted and not parsed yet. */
sealed class BridgeReply {
    class Answer(val text: String) : BridgeReply()

    /** The request never reached the designer, so asking again costs no second design. */
    data object NotReached : BridgeReply()
    class Failed(val reason: AiResult.Reason) : BridgeReply()
}

/** One HTTP exchange with the design service. The contract is in docs/ai-designer.md. */
class BridgeClient(private val url: String, private val readTimeoutMs: Int = 125_000) {
    /** False in a build without a service address, such as a release build today. */
    val configured: Boolean get() = url.isNotBlank()

    /** Cancelling closes the connection, which also stops the design at the bridge. */
    suspend fun ask(png: ByteArray): BridgeReply = withContext(Dispatchers.IO) {
        // A broken address or a fault of the platform's network code is one more way of being offline.
        val connection = try {
            URL("$url/design").openConnection() as HttpURLConnection
        } catch (e: IOException) {
            return@withContext BridgeReply.Failed(AiResult.Reason.OFFLINE)
        } catch (e: RuntimeException) {
            return@withContext BridgeReply.Failed(AiResult.Reason.OFFLINE)
        }
        // Blocking reads ignore cancellation, so a second coroutine closes the connection under them.
        val closer = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                connection.disconnect()
            }
        }
        try {
            exchange(connection, png)
        } catch (e: SocketTimeoutException) {
            ensureActive()
            BridgeReply.Failed(AiResult.Reason.TOO_SLOW)
        } catch (e: IOException) {
            ensureActive()
            BridgeReply.Failed(AiResult.Reason.OFFLINE)
        } catch (e: RuntimeException) {
            ensureActive()
            BridgeReply.Failed(AiResult.Reason.OFFLINE)
        } finally {
            closer.cancel()
        }
    }

    private fun CoroutineScope.exchange(connection: HttpURLConnection, png: ByteArray): BridgeReply {
        connection.requestMethod = "POST"
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = readTimeoutMs
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "image/png")
        connection.setRequestProperty("Connection", "close")
        // A fixed length also stops the platform from quietly sending a failed POST twice.
        connection.setFixedLengthStreamingMode(png.size)
        try {
            connection.connect()
        } catch (e: IOException) {
            return BridgeReply.NotReached
        }
        connection.outputStream.use { it.write(png) }
        return when (connection.responseCode) {
            200 -> connection.inputStream.use { read(it, connection.contentLength) }
            422 -> BridgeReply.Failed(AiResult.Reason.REFUSED)
            503 -> BridgeReply.NotReached
            504 -> BridgeReply.Failed(AiResult.Reason.TOO_SLOW)
            else -> BridgeReply.Failed(AiResult.Reason.OFFLINE)
        }
    }

    /** [promised] is -1 when the service did not say how much it sends. */
    private fun CoroutineScope.read(stream: InputStream, promised: Int): BridgeReply {
        // Read piece by piece: an answer that only trickles in must still end when the call is cancelled.
        val received = ByteArrayOutputStream()
        val piece = ByteArray(8 * 1024)
        while (received.size() <= MAX_REPLY_BYTES) {
            ensureActive()
            val count = stream.read(piece)
            if (count < 0) break
            received.write(piece, 0, count)
        }
        val bytes = received.toByteArray()
        if (bytes.size > MAX_REPLY_BYTES) return BridgeReply.Failed(AiResult.Reason.UNUSABLE)
        // Not every platform reports a connection that broke halfway.
        if (bytes.size < promised) throw EOFException()
        return BridgeReply.Answer(String(bytes, Charsets.UTF_8))
    }

    companion object {
        /** A rich design is about 12 KB. */
        const val MAX_REPLY_BYTES = 256 * 1024
        /** A TLS handshake over a weak network takes seconds. Two tries still end before the stand-in is due. */
        private const val CONNECT_TIMEOUT_MS = 10_000
    }
}
