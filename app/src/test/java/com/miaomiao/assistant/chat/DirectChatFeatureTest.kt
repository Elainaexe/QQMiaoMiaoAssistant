package com.miaomiao.assistant.chat

import org.junit.Assert.*
import org.junit.Test
import com.miaomiao.assistant.core.StructuredJson
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class DirectChatFeatureTest {
    private val attachment = DirectAttachment("id", "练习.pdf", "application/pdf", 5, "local.pdf")
    private val settings = DirectChatClient.Settings("https://api.deepseek.com", "local-fixture-key", "deepseek-flash", "off", "low")
    private fun connector(server: DirectChatClientTest.LocalServer): (String) -> HttpURLConnection = { url ->
        URL("http://127.0.0.1:" + server.port + URI(url).path).openConnection() as HttpURLConnection
    }
    private fun respond(out: java.io.OutputStream, body: ByteArray, type: String = "application/json") {
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray())
        out.write(body)
    }

    @Test fun oldMobileModelAliasesResolveToFileCapableDirectChatWithoutChangingTheReplyModel() {
        for (legacy in listOf("deepseek-chat", "deepseek-reasoner", "gpt-4o-mini", "")) {
            assertEquals("deepseek-flash", DirectChatConnection.effectiveModel("https://api.deepseek.com", "", legacy))
        }
        assertEquals("deepseek-v4-pro", DirectChatConnection.effectiveModel("https://api.deepseek.com", "", "deepseek-v4-pro"))
        assertEquals("custom-model", DirectChatConnection.effectiveModel("https://example.com/v1", "", "custom-model"))
        assertEquals("chosen", DirectChatConnection.effectiveModel("https://api.deepseek.com", "chosen", "deepseek-chat"))
    }

    @Test fun pinSortKeepsPinnedConversationsAboveNewerUnpinnedWithoutChangingTheirTimestamps() {
        val list = listOf(DirectConversation("old", updatedAt = 1, pinned = true), DirectConversation("new", updatedAt = 20),
            DirectConversation("pin2", updatedAt = 10, pinned = true))
        assertEquals(listOf("pin2", "old", "new"), DirectChatPolicy.ordered(list).map { it.id })
        assertEquals(1L, list.first().updatedAt)
    }

    @Test fun completeContextCarriesDocumentAndReadUrlSignaturesWithoutReplayingFailedAnswers() {
        val signature = """[{"index":0,"calls":[{"type":"deepseek_read_url","signature":"opaque"}]}]"""
        val messages = listOf(DirectMessage("u", "user", "读文件", attachments = listOf(attachment)),
            DirectMessage("a", "assistant", "答案", serverToolCalls = signature),
            DirectMessage("bad-u", "user", "错误问题"), DirectMessage("bad-a", "assistant", "失败", status = "error"),
            DirectMessage("next", "user", "继续"))
        val selected = DirectChatPolicy.turns(messages, "next")
        val wire = DirectChatPolicy.wire(selected) { mapOf("type" to "file", "file_id" to "file-api-test") }
        assertEquals(3, wire.size)
        val parts = wire.first()["content"] as List<*>
        assertEquals("file-api-test", (parts.last() as Map<*, *>)["file_id"])
        assertEquals(StructuredJson.parse(signature), wire[1]["server_tool_calls"])
        assertFalse(StructuredJson.encode(wire).contains("错误问题"))
    }

    @Test fun contextNeverExceedsTwentyDocumentReferencesAndKeepsCurrentAttachments() {
        val messages = (1..3).flatMap { i -> listOf(DirectMessage("u$i", "user", "问题$i", attachments = List(9) { attachment.copy(id = "$i-$it") }),
            DirectMessage("a$i", "assistant", "回答$i")) } + DirectMessage("current", "user", "当前", attachments = List(9) { attachment })
        val selected = DirectChatPolicy.turns(messages, "current")
        assertEquals(18, selected.sumOf { it.attachments.size })
        assertEquals("current", selected.last().id)
    }

    @Test fun citationsOnlyAcceptUsableHttpLinksAndRetainTheFinalServerMetadata() {
        val raw = """{"choices":[{"delta":{"content":"答案","title":"对话标题","server_tool_calls":[{"index":0}],"annotations":[{"url_citation":{"url":"https://example.com/a","title":"来源"}},{"url_citation":{"url":"javascript:alert(1)","title":"坏链接"}},{"url_citation":{"url":"https://user:secret@example.com/","title":"坏凭据"}}]},"finish_reason":"stop"}]}"""
        val chunk = DirectChatPolicy.chunk(raw)
        assertEquals(listOf(DirectSource("来源", "https://example.com/a")), chunk.sources)
        assertEquals("对话标题", chunk.title)
        assertEquals("""[{"index":0}]""", chunk.serverToolCalls)
        assertEquals("正在搜索或读取网页…", DirectChatPolicy.chunk("""{"choices":[{"server_tool_event":{"type":"call_started"}}]}""").progress)
    }

    @Test fun uploadSendsPurposeBeforeFileAndOnlyReusesTheIdForTheSameAccountAndLifetime() {
        val requests = AtomicInteger(); val body = AtomicReference<String>()
        val file = File.createTempFile("chat-fixture", ".pdf").apply { writeText("%PDF-fixture") }
        try {
            DirectChatClientTest.LocalServer { request, out ->
                body.set(request.body); val n = requests.incrementAndGet()
                respond(out, """{"id":"file-api-$n","expires_at":4102444800} """.toByteArray())
            }.use { server ->
                val client = DirectChatClient(connector(server))
                val uploaded = client.upload(settings, attachment, file) { true }
                assertTrue(body.get().indexOf("name=\"purpose\"") < body.get().indexOf("name=\"file\""))
                assertTrue(body.get().contains("rich_layout_recognition"))
                assertTrue(body.get().contains("86400"))
                assertEquals(uploaded, client.upload(settings, uploaded, file) { true })
                assertEquals(1, requests.get())
                client.upload(settings.copy(key = "another-fixture-key"), uploaded, file) { true }
                assertEquals(2, requests.get())
                client.upload(settings, uploaded.copy(expiresAt = 0), file) { true }
                assertEquals(3, requests.get())
            }
        } finally { file.delete() }
    }

    @Test fun officialSearchAndVisionRequestUsesDocumentedToolsAndKeepsTheSelectedThinkingMode() {
        val requestBody = AtomicReference<String>()
        DirectChatClientTest.LocalServer { request, out ->
            requestBody.set(request.body)
            respond(out, """{"choices":[{"message":{"content":"回答"},"finish_reason":"stop"}]}""".toByteArray())
        }.use { server ->
            val client = DirectChatClient(connector(server))
            val wire = listOf(mapOf<String, Any>("role" to "user", "content" to listOf(mapOf("type" to "file", "file_id" to "file-api-123"))))
            client.runWithContent(settings, listOf("user" to "读图片并查询"), { true }, wire, search = true, generateTitle = true) {}
            val body = StructuredJson.obj(requestBody.get())
            assertEquals("disabled", (body["thinking"] as Map<*, *>)["type"])
            assertEquals(2, (body["tools"] as List<*>).size)
            assertEquals(true, (body["title"] as Map<*, *>)["enabled"])
            assertEquals("deepseek-flash", body["model"])
            assertTrue(requestBody.get().contains("file-api-123"))
            client.runWithContent(settings.copy(thinking = "auto"), listOf("user" to "你好"), { true }) {}
            assertEquals("disabled", (StructuredJson.obj(requestBody.get())["thinking"] as Map<*, *>)["type"])
        }
    }

    @Test fun purposeDistinguishesDocumentsFromSpreadsheetsAndImages() {
        assertEquals("rich_layout_recognition", DirectChatPolicy.filePurpose("讲义.PDF"))
        assertEquals("rich_layout_recognition", DirectChatPolicy.filePurpose("演示.pptx"))
        assertEquals("user_data", DirectChatPolicy.filePurpose("数据.xlsx"))
        assertEquals("user_data", DirectChatPolicy.filePurpose("图片.jpg"))
        assertFalse(DirectChatPolicy.flash("https://api.deepseek.com", "deepseek-v4-pro"))
    }

}
