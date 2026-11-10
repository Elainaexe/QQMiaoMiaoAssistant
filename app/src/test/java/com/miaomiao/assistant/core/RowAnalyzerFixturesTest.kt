package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.AppConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Captured from 日志/miaomiao_history_20261002_*.txt; add a case for each fixed row bug. */
class RowAnalyzerFixturesTest {
    @Test fun chineseCommaInActualConversationNameIsNotAnAsciiFieldSeparator() {
        val name = "测试群，名字里有逗号"
        val row = RowAnalyzer.analyze(RowAnalyzer.Input(emptyList(), listOf("$name, ,2条未读,测试正文,10:33"))).row!!
        assertEquals(name, row.name)
        assertEquals(2, row.unreadCount)
        assertEquals("测试正文", row.preview)
    }
    private data class Fixture(
        val source: String,
        val input: RowAnalyzer.Input,
        val name: String,
        val unread: Int,
        val rejection: String? = null,
        val channel: String? = null
    )

    private val fixtures = listOf(
        Fixture(
            "200505:94", RowAnalyzer.Input(
                texts = emptyList(), descs = listOf("彳亍, ,2条未读,在干嘛,20:01")
            ), "彳亍", 2
        ),
        Fixture(
            "213446:21", RowAnalyzer.Input(
                texts = listOf("折叠频道"),
                descs = listOf("JK漫展Lolita三坑穿搭频道, ,2条未读,宝宝: [图片]怎么样,11:42"),
                className = "ViewGroup", viewId = "oaq", bounds = "[0,796][1080,973]"
            ), "JK漫展Lolita三坑穿搭频道", 2, channel = "会话名含「频道」"
        ),
        Fixture(
            "213446:25", RowAnalyzer.Input(
                texts = emptyList(),
                descs = listOf("<\$ÿĀ\u0011\u0010>死馆群二<\$ÿĀ\u0011\u0010>~【伊伊】, ,10条未读,消息,21:30")
            ), "<\$ÿĀ\u0011\u0010>死馆群二<\$ÿĀ\u0011\u0010>~【伊伊】", 10
        ),
        Fixture(
            "194133: channel neighbor", RowAnalyzer.Input(
                texts = listOf("折叠频道"),
                descs = listOf("伊蕾娜, ,顺子: 继续推哪个嘛,12:57")
            ), "伊蕾娜", 0
        ),
        Fixture(
            "20261005: folded channel structure", RowAnalyzer.Input(
                texts = listOf("折叠频道"),
                descs = listOf("伊蕾娜的闲聊档案, ,1条未读,你好,08:00"),
                className = "android.view.ViewGroup", viewId = "com.tencent.mobileqq:id/oaq",
                bounds = "[0,765][1080,942]"
            ), "伊蕾娜的闲聊档案", 1, channel = "行属于折叠频道分组"
        ),
        Fixture(
            "194133: service row", RowAnalyzer.Input(
                texts = emptyList(), descs = listOf("QQ游戏中心, ,活动通知,19:39")
            ), "QQ游戏中心", 0, rejection = "会话名含「游戏中心」"
        ),
        Fixture(
            "20261005: public account row", RowAnalyzer.Input(
                texts = emptyList(), descs = listOf("公众号, ,好友动态,08:20")
            ), "公众号", 0, rejection = "会话名含「公众号」"
        )
    )

    @Test fun realRowsKeepTheirIdentityAndEvidence() {
        fixtures.forEach { fixture ->
            val result = RowAnalyzer.analyze(fixture.input)
            val row = result.row ?: error("${fixture.source}: row disappeared")
            assertEquals(fixture.source, fixture.name.take(40), row.name)
            assertEquals(fixture.source, fixture.unread, row.unreadCount)
            assertEquals(fixture.source, fixture.rejection, result.rejection?.reason)
            assertEquals(fixture.source, fixture.channel, row.channelVerdict?.reason)
        }
        val privateRow = RowAnalyzer.analyze(fixtures[0].input).row!!
        assertEquals("在干嘛", privateRow.preview)
        assertTrue(privateRow.nameFromDescription)
        assertTrue(privateRow.identityText.startsWith("彳亍,"))
        assertEquals(VerdictSource.NAME, RowAnalyzer.analyze(fixtures.last().input).rejection?.source)
    }

    @Test fun missingDescriptionNameRemainsVisibleToRuntimeDiagnostics() {
        val row = RowAnalyzer.analyze(RowAnalyzer.Input(listOf("可见文字"), emptyList())).row!!
        assertEquals("可见文字", row.name)
        assertFalse(row.nameFromDescription)
    }

    @Test fun foldWordInConversationNameIsNotJunk() {
        val result = RowAnalyzer.analyze(RowAnalyzer.Input(
            emptyList(), listOf("折叠屏交流群, ,1条未读,你好,08:00")
        ))
        assertNotNull(result.row)
        assertNull(result.rejection)
    }

    @Test fun muteMenuDirectionAndPrivatePriorityAreStable() {
        val muted = RowAnalyzer.analyze(RowAnalyzer.Input(
            listOf("取消消息免打扰"), listOf("测试群, ,3条未读,你好,20:00")
        )).row!!
        val unmuted = RowAnalyzer.analyze(RowAnalyzer.Input(
            listOf("消息免打扰"), listOf("彳亍, ,2条未读,在干嘛,20:01")
        )).row!!
        assertTrue(muted.hasMute)
        assertFalse(unmuted.hasMute)
        val rows = listOf(muted, unmuted).map { RowAnalyzer.Candidate(it.name, it.muteLabel, it.hasMute) }
        assertEquals(1, RowAnalyzer.pickBestUnread(rows, AppConfig.SCOPE_PRIVATE, { true }, { true }) {
            if (it == "测试群") true else null
        })
    }

    @Test fun scopeUsesSameVerdictAsSettingsAndNeverSkipOverride() {
        val skipped = RowAnalyzer.scopeSkipReason(AppConfig.SCOPE_PRIVATE, "测试群", true, emptyList())
        assertNotNull(skipped)
        assertEquals(ReplyScopePolicy.scopeVerdict(AppConfig.SCOPE_PRIVATE, true, "测试群", emptyList()), skipped)
        assertEquals(VerdictSource.SCOPE, skipped?.source)
        assertNull(RowAnalyzer.scopeSkipReason(AppConfig.SCOPE_PRIVATE, "测试群", true, listOf("测试群")))
        assertNull(RowAnalyzer.scopeSkipReason(AppConfig.SCOPE_PRIVATE, "彳亍", null, emptyList()))
    }

    @Test fun memberCountRequiresARealHeaderLabel() {
        assertEquals(239, RowAnalyzer.parseMemberCount("群成员 239 人"))
        assertEquals(-1, RowAnalyzer.parseMemberCount("20:01"))
        assertEquals(-1, RowAnalyzer.parseMemberCount("聊天记录]"))
    }

    @Test fun snapshotRowsWithoutUnreadBadgeStillExposeImageOrCommandPreview() {
        val image = RowAnalyzer.analyze(RowAnalyzer.Input(
            listOf("折叠频道"), listOf("伊蕾娜, ,[图片],14:03")
        )).row!!
        assertEquals(0, image.unreadCount)
        assertEquals("[图片]", image.preview)
        assertNotNull(MessageDescriptionParser.nonTextPreviewReason(image.preview))
        assertEquals(VerdictSource.STRUCTURE, image.channelVerdict?.source)

        val command = RowAnalyzer.analyze(RowAnalyzer.Input(
            emptyList(), listOf("伊蕾娜, ,今日老婆,14:03")
        )).row!!
        assertEquals("今日老婆", command.preview)
        assertNotNull(MessageDescriptionParser.robotCommandReason(command.preview))
        assertNull(command.channelVerdict)
    }

    @Test fun realPrivateTextWithFoldMarkerIsStillEligible() {
        for (desc in listOf("彳亍, ,喵喵,14:03", "彳亍, ,3条未读,喵喵,14:03")) {
            val result = RowAnalyzer.analyze(RowAnalyzer.Input(listOf("折叠频道"), listOf(desc)))
            assertEquals("喵喵", result.row?.preview)
            assertNull(result.row?.channelVerdict)
            assertNull(result.rejection)
        }
    }

    @Test fun foldedMarkerWithoutChannelNodeShapeRemainsConservative() {
        val result = RowAnalyzer.analyze(RowAnalyzer.Input(
            listOf("折叠频道"), listOf("彳亍, ,喵喵,14:03")
        ))
        assertNull(result.row?.channelVerdict)
        assertNull(result.rejection)
    }

    @Test fun foldedChannelShapeDoesNotDependOnResourceId() {
        val result = RowAnalyzer.analyze(RowAnalyzer.Input(
            listOf("折叠频道"), listOf("伊蕾娜, ,1条未读,你好,14:03"),
            className = "android.view.ViewGroup", viewId = null
        ))
        assertEquals(VerdictSource.STRUCTURE, result.row?.channelVerdict?.source)
    }
}
