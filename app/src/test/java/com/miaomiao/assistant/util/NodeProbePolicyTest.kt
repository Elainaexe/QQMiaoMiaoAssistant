package com.miaomiao.assistant.util

import org.junit.Assert.*
import org.junit.Test

class NodeProbePolicyTest {
    @Test fun smallMenuIsReportedAsSmallRatherThanAutomaticallyFailed() {
        val menu = "QQ 节点快照 时间=1 包名=com.tencent.mobileqq\n" + (0..12).joinToString("\n") { "#$it p=0 d=0 菜单" } + "\n节点数=13；达到上限=false"
        assertTrue(NodeProbePolicy.captureAdvice(menu).contains("13 个节点"))
        assertTrue(NodeProbePolicy.captureAdvice(menu).contains("不代表失败"))
        assertTrue(NodeProbePolicy.captureAdvice(menu + "\n采集异常=#2:Exception").contains("读取失败"))
    }

    @Test fun bundlesPreserveEverySampleButKeepTheActiveRootSeparate() {
        val primary = "当前 QQ 菜单"
        val first = primary + NodeProbePolicy.PRIMARY_END + "背景 QQ"
        val bundle = NodeProbePolicy.bundle(listOf(first, "第二次 QQ", "第三次 QQ"))
        assertEquals(primary, NodeProbePolicy.primary(bundle))
        assertTrue(bundle.contains("背景 QQ"))
        assertTrue(bundle.contains("第二次 QQ"))
        assertTrue(bundle.contains("第三次 QQ"))
    }
    @Test fun deepLeafDescriptionsSurviveHistoryExportWithoutTruncation() {
        val report = (0..950).joinToString("\n") { index ->
            "#$index p=${index - 1} d=$index text=\"\" desc=\"${if (index == 950) "发表说说" else "容器"}\" b=[0,0][100,100]"
        }
        val chunks = NodeProbePolicy.historyChunks(report)
        val lines = chunks.mapIndexed { i, part -> "QQ 节点探针 ${i + 1}/${chunks.size}：$part" }
        assertTrue(chunks.size > 1)
        assertTrue(lines.all { HistoryLogPolicy.line(it) == it })
        val persisted = HistoryLogPolicy.tail(lines.asSequence())
        assertTrue(persisted.joinToString("").contains("发表说说"))
        assertEquals(report.replace("\n", " ↵ "), chunks.joinToString(""))
    }

    @Test fun newlinesAndQuotesCannotSpoofAnotherNodeAndEmojiIsNotSplit() {
        assertEquals("他说\\\"发送\\\"\\n下一行", NodeProbePolicy.field("他说\"发送\"\n下一行"))
        val shortened = NodeProbePolicy.field("字".repeat(179) + "🐋", 180)
        assertFalse(shortened.dropLast(1).last().isHighSurrogate())
        val chunks = NodeProbePolicy.historyChunks("字".repeat(2999) + "🐋" + "字".repeat(4000))
        assertTrue(chunks.none { it.last().isHighSurrogate() || it.first().isLowSurrogate() })
    }
}
