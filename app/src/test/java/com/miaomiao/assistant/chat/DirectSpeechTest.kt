package com.miaomiao.assistant.chat

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicReference

class DirectSpeechTest {
    private val settings = DirectChatClient.Settings("https://api.deepseek.com", "fixture-key", "deepseek-flash", "off", "low")
    private fun wave() = File.createTempFile("asr-fixture", ".wav").apply { writeBytes(DirectWave.header(6400) + ByteArray(6400)) }
    private fun connector(server: DirectChatClientTest.LocalServer): (String) -> HttpURLConnection = { url ->
        URL("http://127.0.0.1:" + server.port + URI(url).path).openConnection() as HttpURLConnection
    }

    @Test fun pcmHeaderDescribesSixteenKhzMonoAudioWithTheActualLength() {
        val header = DirectWave.header(6400)
        val values = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(44, header.size); assertEquals(6436, values.getInt(4))
        assertEquals(16_000, values.getInt(24)); assertEquals(32_000, values.getInt(28))
        assertEquals(1, values.getShort(22).toInt()); assertEquals(16, values.getShort(34).toInt()); assertEquals(6400, values.getInt(40))
    }

    @Test fun speechUploadUsesTheRecognitionEndpointAndReturnsTextWithoutCallingChat() {
        val observed = AtomicReference<DirectChatClientTest.Request>()
        val file = wave()
        try {
            DirectChatClientTest.LocalServer { request, out ->
                observed.set(request)
                val body = """{"text":"  识别后由我确认发送  ","duration_ms":200}""".toByteArray(Charsets.UTF_8)
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray())
                out.write(body)
            }.use { server ->
                assertEquals("识别后由我确认发送", DirectSpeechApi(connector(server)).transcribe(settings, file) { true })
                assertTrue(observed.get().path.startsWith("POST /v1/tools/asr "))
                assertEquals("Bearer fixture-key", observed.get().headers["authorization"])
                assertTrue(observed.get().body.contains("name=\"file\""))
                assertTrue(observed.get().body.contains("Content-Type: audio/wav"))
                assertTrue(observed.get().body.contains("RIFF"))
                assertFalse(observed.get().body.contains("messages"))
            }
        } finally { file.delete() }
    }

    @Test fun cancellationOrDisabledNetworkingPreventsRecordingUpload() {
        val client = DirectSpeechApi { throw AssertionError("Should not connect") }
        assertTrue(runCatching { client.transcribe(settings, File("not-used")) { false } }.exceptionOrNull() is CancellationException)
        client.cancel()
        assertTrue(runCatching { client.transcribe(settings, File("not-used")) { true } }.exceptionOrNull() is CancellationException)
    }

    @Test fun thirdPartyConnectionDoesNotSendAudioToTheOfficialService() {
        val client = DirectSpeechApi { throw AssertionError("Should not connect") }
        assertTrue(runCatching { client.transcribe(settings.copy(base = "https://example.com"), File("not-used")) { true } }
            .exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun serverFailureIsReadableAndDoesNotExposeTheResponseBody() {
        val file = wave()
        try {
            DirectChatClientTest.LocalServer { _, out ->
                out.write("HTTP/1.1 429 Limited\r\nContent-Length: 18\r\nConnection: close\r\n\r\nprivate-error-body".toByteArray())
            }.use { server ->
                val problem = runCatching { DirectSpeechApi(connector(server)).transcribe(settings, file) { true } }.exceptionOrNull()
                assertTrue(problem is IllegalStateException)
                assertTrue(problem!!.message.orEmpty().contains("请求过多"))
                assertFalse(problem.message.orEmpty().contains("private-error-body"))
            }
        } finally { file.delete() }
    }
}
