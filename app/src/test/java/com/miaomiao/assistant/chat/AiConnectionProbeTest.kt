package com.miaomiao.assistant.chat

import com.miaomiao.assistant.core.AiConnectionProbe
import com.miaomiao.assistant.core.AiTokenUsage
import com.miaomiao.assistant.core.StructuredJson
import com.miaomiao.assistant.core.usage.*
import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

class AiConnectionProbeTest {
    @Test fun realHttpProbeIsOneTokenNonStreamingAndSettlesReturnedUsageEvenWithLengthFinish() {
        var request: DirectChatClientTest.Request? = null
        var usage: AiTokenUsage? = null
        var sent=0;var finished=0
        DirectChatClientTest.LocalServer { incoming,out ->
            request=incoming
            out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n\r\n".toByteArray())
            out.write("""{"choices":[{"message":{"content":"H"},"finish_reason":"length"}],"usage":{"prompt_tokens":5,"completion_tokens":1,"total_tokens":6}}""".toByteArray())
        }.use { server ->
            val result=AiConnectionProbe().run(AiConnectionProbe.Settings("http://127.0.0.1:${server.port}/v1","probe-secret","test"),{true}) { _, max ->
                assertEquals(1L,max); AiUsageSession({sent++},{u,code -> usage=u;finished++;assertEquals(200,code)})
            }
            assertEquals(200,result.code); assertEquals(1,sent);assertEquals(1,finished)
            assertEquals(1L,usage?.completion)
            val body=StructuredJson.obj(request!!.body)
            assertEquals(1L,body["max_tokens"]);assertEquals(false,body["stream"])
            assertFalse(result.description().contains("probe-secret"))
        }
    }
    @Test fun nativeClaudeProbeUsesNativeAuthAndSettlesCacheWriteUsage() {
        var usage: AiTokenUsage? = null;var path=""
        DirectChatClientTest.LocalServer { incoming,out ->
            assertEquals("key",incoming.headers["x-api-key"]);assertNull(incoming.headers["authorization"])
            out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n\r\n".toByteArray())
            out.write("""{"content":[{"type":"text","text":"H"}],"stop_reason":"max_tokens","usage":{"input_tokens":5,"output_tokens":1,"cache_creation_input_tokens":10,"cache_creation":{"ephemeral_5m_input_tokens":10,"ephemeral_1h_input_tokens":0}}}""".toByteArray())
        }.use { server ->
            val probe=AiConnectionProbe { target -> path=target;URL("http://127.0.0.1:${server.port}/v1/messages").openConnection() as HttpURLConnection }
            assertEquals(200,probe.run(AiConnectionProbe.Settings("https://api.anthropic.com","key","claude-sonnet-4-5"),{true}) { _,_-> AiUsageSession({},{u,_->usage=u}) }.code)
            assertEquals("https://api.anthropic.com/v1/messages",path);assertEquals(10L,usage?.cacheWrite)
        }
    }
    @Test fun explicitStatusMessagesHideProviderErrorBodyAndNeverRetry() {
        for(code in listOf(401,403,404,429,500,302)) {
            var calls=0;var settled=0
            DirectChatClientTest.LocalServer { _,out ->
                calls++;out.write("HTTP/1.1 $code Error\r\nConnection: close\r\n\r\nprovider-secret-error-body".toByteArray())
            }.use { server ->
                val result=AiConnectionProbe().run(AiConnectionProbe.Settings("http://127.0.0.1:${server.port}","secret","test"),{true}) { _,_->AiUsageSession({},{_,c->settled=c}) }
                assertEquals(1,calls);assertEquals(code,settled);assertTrue(result.description().contains(code.toString()))
                assertFalse(result.description().contains("secret"))
            }
        }
    }
    @Test fun networkDisabledOrBudgetRejectedNeverOpensConnection() {
        var opened=0;var reserved=0
        val settings=AiConnectionProbe.Settings("https://api.openai.com","secret","gpt-4o-mini")
        val probe=AiConnectionProbe { opened++;error("must not open") }
        assertTrue(runCatching { probe.run(settings,{false}) { _,_->reserved++;error("budget") } }.isFailure)
        assertEquals(0,reserved)
        assertTrue(runCatching { probe.run(settings,{true}) { _,_->reserved++;error("budget") } }.isFailure)
        assertEquals(0,opened);assertEquals(1,reserved)
    }
    @Test fun missingUsageRetainsNormalBudgetReservation() {
        var raw: String?=null
        val meter=AiUsageMeter({raw},{raw=it;true})
        DirectChatClientTest.LocalServer { _,out ->
            out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n\r\n{}".toByteArray())
        }.use { server ->
            AiConnectionProbe().run(AiConnectionProbe.Settings("http://127.0.0.1:${server.port}","","test"),{true}) { _,_->
                val ticket=meter.reserve(AiUsageKind.OTHER,AiPriceTable.Price("1","2","4"),100,200).ticket!!
                AiUsageSession({meter.sent(ticket)},{u,c->meter.settle(ticket,u,c)})
            }
            assertEquals(100L,meter.today().uncertainMicros);assertEquals(1L,meter.today().unknownUsage)
        }
    }
    @Test fun invalidKeyNeverEntersHeaderErrorOrReservationAndIsNotEchoed() {
        var reserved=0
        val probe=AiConnectionProbe { error("must not connect") }
        val failure=runCatching {
            probe.run(AiConnectionProbe.Settings("https://api.openai.com","secret-first\nsecret-second","gpt-4o-mini"),{true}) { _,_->
                reserved++;error("must not reserve")
            }
        }.exceptionOrNull()
        assertEquals(0,reserved);assertTrue(failure is IllegalArgumentException)
        assertFalse(failure!!.message.orEmpty().contains("secret"))
    }

    @Test fun connectionTestsHaveTheirOwnPersistedStatisticsAndRespectTheSameDailyCap() {
        var raw: String? = null
        val meter=AiUsageMeter({raw},{raw=it;true})
        val price=AiPriceTable.Price("1","2","4")
        val ticket=meter.reserve(AiUsageKind.CONNECTION_TEST,price,100,100).ticket!!
        assertNull(meter.reserve(AiUsageKind.CONNECTION_TEST,price,1,100).ticket)
        meter.sent(ticket);meter.settle(ticket,AiTokenUsage(5,1,6),200)
        val restored=AiUsageMeter({raw},{raw=it;true})
        assertEquals(1L,restored.today().kinds["CONNECTION_TEST"])
        assertNull(restored.today().kinds["OTHER"])
        assertEquals("连接测试",AiUsageKind.CONNECTION_TEST.label)
        assertNotNull(restored.reserve(AiUsageKind.DIRECT_CHAT,price,1,100).ticket)
    }
}
