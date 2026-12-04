package com.miaomiao.assistant.chat

import org.junit.Assert.*
import org.junit.Test
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger

class DirectChatClientTest {
    private val messages = listOf("system" to "测试系统", "user" to "你好")
    private fun settings(server: LocalServer) = DirectChatClient.Settings("http://127.0.0.1:" + server.port + "/v1", "local-test-key", "test-model", "off", "low")

    data class Request(val path: String, val headers: Map<String, String>, val body: String)
    /** Plain loopback socket also works with Android's restricted JVM test compilation classpath. */
    class LocalServer(val respond: (Request, OutputStream) -> Unit) : AutoCloseable {
        private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = server.localPort
        private val thread = Thread {
            while (!server.isClosed) runCatching {
                server.accept().use { socket ->
                    socket.soTimeout = 4_000
                    val input = socket.getInputStream()
                    val header = StringBuilder()
                    while (!header.endsWith("\r\n\r\n")) {
                        val ch = input.read(); require(ch >= 0 && header.length < 16_384); header.append(ch.toChar())
                    }
                    val lines = header.toString().split("\r\n")
                    val headers = lines.drop(1).filter { it.contains(':') }.associate {
                        it.substringBefore(':').lowercase() to it.substringAfter(':').trim()
                    }
                    val payload = java.io.ByteArrayOutputStream()
                    if (headers["transfer-encoding"]?.contains("chunked") == true) {
                        fun line(): String {
                            val value = StringBuilder()
                            while (!value.endsWith("\r\n")) { val ch = input.read(); require(ch >= 0); value.append(ch.toChar()) }
                            return value.toString().trim()
                        }
                        while (true) {
                            val size = line().substringBefore(';').toInt(16)
                            if (size == 0) { line(); break }
                            repeat(size) { val ch = input.read(); require(ch >= 0); payload.write(ch) }
                            require(input.read() == 13 && input.read() == 10)
                        }
                    } else {
                        val length = headers["content-length"]?.toInt() ?: 0
                        repeat(length) { val ch = input.read(); require(ch >= 0); payload.write(ch) }
                    }
                    val bytes = payload.toByteArray()
                    respond(Request(lines.first(), headers, bytes.toString(Charsets.UTF_8)), socket.getOutputStream())
                }
            }
        }.apply { isDaemon = true; start() }
        override fun close() { server.close(); thread.join(1_000) }
    }
    private fun startResponse(out: OutputStream, type: String, code: Int = 200) {
        out.write("HTTP/1.1 $code Response\r\nContent-Type: $type\r\nConnection: close\r\n\r\n".toByteArray()); out.flush()
    }

    @Test fun actualHttpStreamSendsSnapshotAndSeparatesThoughtsFromAnswer() {
        val request = AtomicReference<Request>()
        LocalServer { incoming, out ->
            request.set(incoming)
            val response = ": heartbeat\r\n\r\ndata: {\"choices\":[{\"delta\":{\"reasoning_content\":\"先想\"}}]}\r\n\r\n" +
                "data: {\"choices\":[{\"delta\":{\"content\":\"你好🐾\"}}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"
            startResponse(out, "text/event-stream; charset=utf-8")
            response.toByteArray(Charsets.UTF_8).forEach { out.write(byteArrayOf(it)); out.flush() }
        }.use { server ->
            val chunks = mutableListOf<DirectChatPolicy.Chunk>()
            assertEquals("stop", DirectChatClient().run(settings(server), messages, { true }, chunks::add))
            assertEquals("你好🐾", chunks.joinToString("") { it.content }); assertEquals("先想", chunks.joinToString("") { it.reasoning })
            assertEquals("Bearer local-test-key", request.get().headers["authorization"])
            assertTrue(request.get().path.contains("/v1/chat/completions"))
            assertTrue(request.get().body.contains("\"stream\":true")); assertTrue(request.get().body.contains("test-model"))
            assertFalse(request.get().body.contains("reasoning_content"))
        }
    }

    @Test fun jsonFallbackWorksAndHttpErrorNeverExposesServerBody() {
        val error = AtomicBoolean(false)
        LocalServer { _, out ->
            startResponse(out, "application/json", if (error.get()) 429 else 200)
            out.write((if (error.get()) "secret-server-detail" else """{"choices":[{"message":{"content":"完整回答"},"finish_reason":"stop"}]}""").toByteArray())
        }.use { server ->
            var answer = ""
            assertEquals("stop", DirectChatClient().run(settings(server), messages, { true }) { answer += it.content })
            assertEquals("完整回答", answer)
            error.set(true)
            val failure = runCatching { DirectChatClient().run(settings(server), messages, { true }) {} }.exceptionOrNull()
            assertTrue(failure!!.message.orEmpty().contains("额度")); assertFalse(failure.message.orEmpty().contains("secret"))
        }
    }

    @Test fun unexpectedDisconnectDoesNotMarkPartialContentComplete() {
        LocalServer { _, out ->
            startResponse(out, "text/event-stream")
            out.write("data: {\"choices\":[{\"delta\":{\"content\":\"半截\"}}]}\n\n".toByteArray())
        }.use { server ->
            var answer = ""
            val failure = runCatching { DirectChatClient().run(settings(server), messages, { true }) { answer += it.content } }.exceptionOrNull()
            assertEquals("半截", answer); assertNotNull(failure)
        }
    }

    @Test fun cancellationStopsARealStreamWithoutASecondRequest() {
        val got = CountDownLatch(1); val release = CountDownLatch(1)
        val calls = AtomicInteger()
        LocalServer { _, out ->
            calls.incrementAndGet()
            startResponse(out, "text/event-stream")
            out.write("data: {\"choices\":[{\"delta\":{\"content\":\"第一段\"}}]}\n\n".toByteArray()); out.flush()
            release.await(4, TimeUnit.SECONDS)
            out.write("data: [DONE]\n\n".toByteArray())
        }.use { server ->
            val call = DirectChatClient(); val completed = CountDownLatch(1); val failure = AtomicReference<Throwable>()
            try {
                Thread {
                    runCatching { call.run(settings(server), messages, { true }) { got.countDown() } }.onFailure { failure.set(it) }
                    completed.countDown()
                }.start()
                assertTrue(got.await(4, TimeUnit.SECONDS))
                call.cancel(); release.countDown()
                assertTrue(completed.await(4, TimeUnit.SECONDS)); assertNotNull(failure.get())
                assertEquals(1, calls.get())
            } finally { release.countDown(); call.cancel() }
        }
    }

    @Test fun redirectCannotForwardCredentialsToAnotherEndpoint() {
        val calls = AtomicInteger()
        LocalServer { _, out ->
            calls.incrementAndGet()
            out.write("HTTP/1.1 302 Redirect\r\nLocation: http://127.0.0.1:9/leak\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        }.use { server ->
            val failure = runCatching { DirectChatClient().run(settings(server), messages, { true }) {} }.exceptionOrNull()
            assertTrue(failure!!.message.orEmpty().contains("302"))
            assertEquals(1, calls.get())
        }
    }

    @Test fun disabledNetworkOrPriorCancellationDoesNotOpenAConnection() {
        val settings = DirectChatClient.Settings("http://127.0.0.1:9", "", "test", "off", "low")
        assertTrue(runCatching { DirectChatClient().run(settings, messages, { false }) {} }.exceptionOrNull() is java.util.concurrent.CancellationException)
        val call = DirectChatClient(); call.cancel()
        assertTrue(runCatching { call.run(settings, messages, { true }) {} }.exceptionOrNull() is java.util.concurrent.CancellationException)
    }
}
