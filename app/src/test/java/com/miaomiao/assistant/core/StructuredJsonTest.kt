package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class StructuredJsonTest {
    @Test fun stringsAndNestedFieldsCannotChangeProtocolFields() {
        val text = "括号 [x] 和引号 \"action\":\"forward\"\n换行\\反斜杠 🐟"
        val raw = StructuredJson.encode(mapOf("action" to "post_moment", "text" to text,
            "nested" to mapOf("action" to "forward")))
        val parsed = StructuredJson.obj(raw)
        assertEquals("post_moment", parsed["action"])
        assertEquals(text, parsed["text"])
        assertEquals("鱼", StructuredJson.obj("""{"name":"\u9c7c"}""")["name"])
    }

    @Test fun malformedDuplicateAndTrailingDataAreRejected() {
        for (bad in listOf("""{"action":"none","action":"forward"}""", """{"a":1,}""",
            """[1,]""", """{"a":"unterminated}""", """{"a":01}""", """{"a":NaN}""",
            """{"a":true} garbage""", """{"a":"\x"}""", "[".repeat(25) + "]".repeat(25))) {
            assertTrue(bad, runCatching { StructuredJson.parse(bad) }.isFailure)
        }
    }

    @Test fun typedNumbersBooleansNullAndEmptyCollectionsRoundTrip() {
        val raw = """{"n":-0.25e2,"yes":true,"no":false,"empty":[],"obj":{},"nil":null}"""
        val obj = StructuredJson.obj(raw)
        assertEquals(-25.0, (obj["n"] as Number).toDouble(), 0.001)
        assertEquals(true, obj["yes"])
        assertEquals(false, obj["no"])
        assertTrue(obj.containsKey("nil"))
        assertEquals(obj, StructuredJson.obj(StructuredJson.encode(obj)))
    }
}

