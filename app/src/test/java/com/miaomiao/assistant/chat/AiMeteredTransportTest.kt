package com.miaomiao.assistant.chat

import com.miaomiao.assistant.core.usage.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class AiMeteredTransportTest {
    private val messages = listOf("system" to "系统", "user" to "你好")
    private fun settings(server: DirectChatClientTest.LocalServer) = DirectChatClient.Settings("http://127.0.0.1:${server.port}/v1","test-key","model","off","low")

    @Test fun usageOnlyFinalStreamFrameSettlesOnceAfterContentAndCountsCachedTokens() {
        var raw: String? = null
        val meter=AiUsageMeter({raw},{raw=it;true})
        val price=AiPriceTable.Price("0.5","2","8")
        DirectChatClientTest.LocalServer { request,out ->
            assertTrue(request.body.contains("include_usage"))
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n" +
                "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"},\"finish_reason\":\"stop\"}]}\n\n" +
                "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":1000,\"completion_tokens\":100,\"total_tokens\":1100,\"prompt_tokens_details\":{\"cached_tokens\":800}}}\n\n" +
                "data: [DONE]\n\n").toByteArray())
        }.use { server ->
            val client=DirectChatClient(budget={ _,_,_,_ ->
                val t=meter.reserve(AiUsageKind.DIRECT_CHAT,price,100_000,1_000_000).ticket!!
                AiUsageSession({meter.sent(t)},{usage,code -> meter.settle(t,usage,code);Unit})
            })
            assertEquals("stop",client.run(settings(server),messages,{true}) {})
            val d=meter.today()
            assertEquals(1600L,d.costMicros); assertEquals(800L,d.cacheHit); assertEquals(1L,d.requests); assertEquals(0L,d.reserved)
        }
    }

    @Test fun budgetRejectionHappensBeforeOpeningAnyConnection() {
        val opened=AtomicInteger()
        val client=DirectChatClient(connect={ opened.incrementAndGet(); error("must not connect") },budget={_,_,_,_->error("今日金额不足")})
        val error=runCatching { client.run(DirectChatClient.Settings("https://example.com/v1","key","m","off","low"),messages,{true}) {} }.exceptionOrNull()
        assertEquals("今日金额不足",error?.message); assertEquals(0,opened.get())
    }

    @Test fun missingUsageInSuccessfulStreamKeepsSeparateAllowance() {
        var raw: String?=null; val meter=AiUsageMeter({raw},{raw=it;true})
        DirectChatClientTest.LocalServer { _,out ->
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n\r\n" +
                "{\"choices\":[{\"message\":{\"content\":\"回答\"},\"finish_reason\":\"stop\"}]}").toByteArray())
        }.use { server ->
            DirectChatClient(budget={_,_,_,_->
                val t=meter.reserve(AiUsageKind.DIRECT_CHAT,AiPriceTable.Price("1","1","1"),1000,10000).ticket!!
                AiUsageSession({meter.sent(t)},{u,c->meter.settle(t,u,c);Unit})
            }).run(settings(server),messages,{true}) {}
            assertEquals(0L,meter.today().costMicros); assertEquals(1000L,meter.today().uncertainMicros)
            assertEquals(1L,meter.today().unknownUsage)
        }
    }

    @Test fun receivedUsageStillSettlesWhenConsumerCancelsAfterResponse() {
        var raw: String?=null; val meter=AiUsageMeter({raw},{raw=it;true})
        DirectChatClientTest.LocalServer { _,out ->
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n\r\n" +
                "{\"usage\":{\"prompt_tokens\":100,\"completion_tokens\":20},\"choices\":[{\"message\":{\"content\":\"回答\"},\"finish_reason\":\"stop\"}]}").toByteArray())
        }.use { server ->
            val client=DirectChatClient(budget={_,_,_,_->
                val t=meter.reserve(AiUsageKind.DIRECT_CHAT,AiPriceTable.Price("1","1","1"),1000,10000).ticket!!
                AiUsageSession({meter.sent(t)},{u,c->meter.settle(t,u,c);Unit})
            })
            assertTrue(runCatching { client.run(settings(server),messages,{true}) { throw java.util.concurrent.CancellationException() } }.isFailure)
            assertEquals(120L,meter.today().costMicros); assertEquals(0L,meter.today().reserved)
        }
    }
}
