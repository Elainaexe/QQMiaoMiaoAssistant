package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

/** Synthetic JVM measurements only. Device accessibility calls and network time are excluded. */
class PageScanPerformanceTest {
    private class ObservedNodes(private val source: List<ChatPageReader.Node>) : AbstractList<ChatPageReader.Node>() {
        var reads = 0
        var searches = 0
        override val size: Int get() = source.size
        override fun get(index: Int): ChatPageReader.Node { reads++; return source[index] }
        override fun indexOf(element: ChatPageReader.Node): Int { searches++; return source.indexOf(element) }
    }
    private fun page(): List<ChatPageReader.Node> {
        val nodes = mutableListOf(
            ChatPageReader.Node(ChatPageReader.Bounds(168, 158, 718, 211), text = "测试群"),
            ChatPageReader.Node(ChatPageReader.Bounds(30, 21000, 800, 21500), editable = true),
            ChatPageReader.Node(ChatPageReader.Bounds(0, 2500, 1080, 20900),
                className = "android.widget.ListView", leaf = false)
        )
        repeat(1500) {
            nodes.add(ChatPageReader.Node(ChatPageReader.Bounds(0, 0, 0, 0), leaf = false))
        }
        repeat(60) { i ->
            val y = 5000 + i * 240
            val parent = nodes.size
            nodes.add(ChatPageReader.Node(ChatPageReader.Bounds(0, y, 1080, y + 230),
                leaf = false, parentIndex = 2))
            nodes.add(ChatPageReader.Node(ChatPageReader.Bounds(20, y + 10, 100, y + 100),
                description = "成员${i}的头像", parentIndex = parent))
            val nested = nodes.size
            nodes.add(ChatPageReader.Node(ChatPageReader.Bounds(110, y + 10, 800, y + 220),
                leaf = false, parentIndex = parent))
            nodes.add(ChatPageReader.Node(ChatPageReader.Bounds(140, y + 90, 700, y + 200),
                text = "测试正文$i", resourceId = "com.tencent.mobileqq:id/mjn", parentIndex = nested))
        }
        return nodes
    }

    @Test fun syntheticLargePageBenchmark() {
        val nodes = page()
        repeat(6) { ChatPageReader.read(nodes, 1080, 23440) }
        val times = LongArray(15) {
            val start = System.nanoTime()
            val result = ChatPageReader.read(nodes, 1080, 23440)!!
            assertEquals(60, result.bubbles.size)
            assertEquals("成员59", result.bubbles.last().sender)
            System.nanoTime() - start
        }.sorted()
        println("PAGE_SCAN_BENCHMARK nodes=${nodes.size} bubbles=60 medianNs=${times[7]} p90Ns=${times[13]}")
    }

    @Test fun indexedAttributionDoesNotRescanThePageForEachBody() {
        val nodes = ObservedNodes(page())
        val children = nodes.groupBy { it.parentIndex }
        val index = GroupSpeakerPolicy.PageIndex(nodes, 1080, 23440)
        val bodies = nodes.filter { it.resourceId == "com.tencent.mobileqq:id/mjn" }
        nodes.reads = 0
        for ((i, body) in bodies.withIndex()) {
            assertEquals("成员$i", GroupSpeakerPolicy.pageSenderEvidence(body, body.text, nodes,
                1080, 23440, false, children, index).name)
        }
        assertEquals(0, nodes.searches)
        assertTrue("Attribution revisited ${nodes.reads} page nodes", nodes.reads < bodies.size * 20)
    }

    @Test fun equalNodeValuesRetainSeparateTreePositionsAndAPageIndexNeverLeaks() {
        val first = ChatPageReader.Node(ChatPageReader.Bounds(0, 0, 10, 10))
        val second = first.copy()
        assertEquals(first, second)
        val index = GroupSpeakerPolicy.PageIndex(listOf(first, second), 1080, 2344)
        assertEquals(0, index.position(first))
        assertEquals(1, index.position(second))
        assertEquals(-1, index.position(first.copy()))
        val next = GroupSpeakerPolicy.PageIndex(listOf(second), 1080, 2344)
        assertEquals(-1, next.position(first))
        assertEquals(0, next.position(second))
    }
}
