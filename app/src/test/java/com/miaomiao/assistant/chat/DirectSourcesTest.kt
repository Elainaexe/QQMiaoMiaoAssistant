package com.miaomiao.assistant.chat

import org.junit.Assert.*
import org.junit.Test

class DirectSourcesTest {
    @Test fun finalToolResultsEnrichCitationsWithoutDuplicatingLinks() {
        val first = DirectChatPolicy.chunk("""{"choices":[{"delta":{"annotations":[{"url_citation":{"url":"https://www.example.com/post","title":"引用"}}]}}]}""").sources
        val final = DirectChatPolicy.chunk("""{"choices":[{"delta":{"server_tool_calls":[{"calls":[{"status":"completed","sources":[{"url":"https://www.example.com/post","title":"完整标题","snippet":"搜索返回的摘要","site_name":"示例站","published_at":"2026-11-23T00:00:00Z"},{"url":"javascript:alert(1)","title":"坏链接"}]},{"status":"failed","page":{"url":"https://bad.example/"}}]}]}}]}""").sources
        val merged = DirectSources.merge(first, final)
        assertEquals(1, merged.size)
        assertEquals("完整标题", merged.single().title)
        assertEquals("搜索返回的摘要", merged.single().snippet)
        assertEquals("示例站", DirectSources.site(merged.single()))
        assertEquals("2026/11/23", DirectSources.date(merged.single()))
        assertEquals("example.com", DirectSources.host(merged.single()))
        assertEquals(merged, DirectSources.merge(merged, first.map { it.copy(title = it.url) }))
    }
    @Test fun oldSourcesRemainUsableAndMetadataIsBounded() {
        val old = DirectSource("旧标题", "https://www.example.com/a")
        assertEquals("example.com", DirectSources.site(old))
        assertEquals("", DirectSources.date(old))
        assertNull(DirectSources.read(mapOf("url" to "https://user:secret@example.com")))
        val long = DirectSources.read(mapOf("url" to old.url, "snippet" to "x".repeat(900)))!!
        assertEquals(400, long.snippet.length)
        val many = (1..150).map { DirectSource("站点", "https://example.com/$it") }
        assertEquals(100, DirectSources.merge(emptyList(), many).size)
    }
}
