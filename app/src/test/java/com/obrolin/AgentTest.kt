package com.obrolin

import com.obrolin.data.remote.ApiClient
import com.obrolin.data.repo.ModelParser
import com.obrolin.domain.AgentPrompts
import com.obrolin.domain.JsWrapper
import com.obrolin.domain.ToolCallAccumulator
import com.obrolin.domain.ToolStep
import com.obrolin.domain.ToolTrace
import com.obrolin.ui.chat.MdBlock
import com.obrolin.ui.chat.MdParser
import com.obrolin.ui.chat.PreviewBuilder
import com.obrolin.ui.preview.PreviewActivity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentTest {

    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test fun streamedToolCallsAreJoined() {
        val chunks = listOf(
            """{"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"run_javascript","arguments":""}}]}""",
            """{"tool_calls":[{"index":0,"function":{"arguments":"{\"code\":"}}]}""",
            """{"tool_calls":[{"index":0,"function":{"arguments":"\"1+1\"}"}}]}""",
            """{"tool_calls":[{"index":1,"id":"call_2","function":{"name":"run_javascript","arguments":"{\"code\":\"2*3\"}"}}]}"""
        )
        val acc = ToolCallAccumulator()
        chunks.forEach { c -> ApiClient.parseToolCallDeltas(obj(c)).forEach(acc::add) }
        val calls = acc.result()
        assertEquals(2, calls.size)
        assertEquals("call_1", calls[0].id)
        assertEquals("run_javascript", calls[0].name)
        assertEquals("1+1", JsWrapper.codeFrom(calls[0].arguments))
        assertEquals("2*3", JsWrapper.codeFrom(calls[1].arguments))
    }

    @Test fun noToolCallsInPlainDelta() {
        assertTrue(ApiClient.parseToolCallDeltas(obj("""{"content":"halo"}""")).isEmpty())
        assertTrue(ApiClient.parseToolCallDeltas(null).isEmpty())
    }

    @Test fun missingIdGetsGenerated() {
        val acc = ToolCallAccumulator()
        ApiClient.parseToolCallDeltas(obj("""{"tool_calls":[{"function":{"name":"run_javascript","arguments":{"code":"1"}}}]}""")).forEach(acc::add)
        val c = acc.result().single()
        assertEquals("call_0", c.id)
        assertEquals("1", JsWrapper.codeFrom(c.arguments))
    }

    @Test fun formatSandboxResult() {
        val (ok, err1) = JsWrapper.format("""{"out":"halo","value":"42","error":null}""")
        assertEquals("halo\n⇒ 42", ok)
        assertFalse(err1)
        val (bad, err2) = JsWrapper.format("""{"out":"","value":null,"error":"ReferenceError: x is not defined"}""")
        assertTrue(bad.startsWith("Error: ReferenceError"))
        assertTrue(err2)
        val (empty, _) = JsWrapper.format("""{"out":"","value":null,"error":null}""")
        assertTrue(empty.contains("console.log"))
        val long = "x".repeat(JsWrapper.MAX_OUTPUT + 100)
        val (clipped, _) = JsWrapper.format("""{"out":"$long","value":null,"error":null}""")
        assertTrue(clipped.contains("dipotong"))
    }

    @Test fun wrapperEscapesCode() {
        val w = JsWrapper.wrap("console.log(\"a\\\"b\")\n`x`", mapOf("data.csv" to "a,b\n1,2"))
        assertTrue(w.contains("(0, eval)(\"console.log(\\\"a\\\\\\\"b\\\")\\n`x`\")"))
        assertTrue(w.contains("\"data.csv\":\"a,b\\n1,2\""))
    }

    @Test fun traceRoundTrip() {
        val steps = listOf(ToolStep("run_javascript", "1+1", "⇒ 2", false, 12), ToolStep("run_javascript", "x", "Error: x", true, 3))
        assertEquals(steps, ToolTrace.decode(ToolTrace.encode(steps)))
        assertNull(ToolTrace.encode(emptyList()))
        assertTrue(ToolTrace.decode("rusak").isEmpty())
    }

    @Test fun toolDefinitionShape() {
        val t = AgentPrompts.runJsTool()
        assertEquals("\"function\"", t["type"].toString())
        val fn = t["function"] as JsonObject
        assertEquals("\"run_javascript\"", fn["name"].toString())
        assertNotNull((fn["parameters"] as JsonObject)["properties"])
        assertTrue(AgentPrompts.guide(true).contains("run_javascript"))
        assertFalse(AgentPrompts.guide(false).contains("run_javascript"))
    }

    @Test fun detectToolCallCapability() {
        assertEquals(true, ModelParser.detectToolCall(obj("""{"id":"a","tool_call":true}""")))
        assertEquals(false, ModelParser.detectToolCall(obj("""{"id":"a","tool_call":false}""")))
        assertEquals(true, ModelParser.detectToolCall(obj("""{"id":"a","supported_parameters":["tools","temperature"]}""")))
        assertNull(ModelParser.detectToolCall(obj("""{"id":"a"}""")))
    }

    @Test fun visualBlocksAndStreamingFlag() {
        val done = MdParser.parse("```chart\n{\"type\":\"bar\"}\n```")
        assertEquals(MdBlock.Code("chart", "{\"type\":\"bar\"}", closed = true), done.single())
        val streaming = MdParser.parse("Teks\n```mermaid\nflowchart TD\n A-->")
        assertFalse((streaming[1] as MdBlock.Code).closed)
    }

    @Test fun previewMergesHtmlCssJs() {
        val blocks = MdParser.parse("```html\n<p id=a>hai</p>\n```\n```css\np{color:red}\n```\n```js\nconsole.log(1)\n```")
        val doc = PreviewBuilder.build(blocks)!!
        assertTrue(doc.contains("<body>\n<p id=a>hai</p>"))
        assertTrue(doc.indexOf("<style>") < doc.indexOf("</head>"))
        assertTrue(doc.indexOf("<script>") < doc.indexOf("</body>"))
        assertNull(PreviewBuilder.build(MdParser.parse("```css\np{}\n```")))
    }

    @Test fun previewPrepareInjectsCspAndViewport() {
        val doc = PreviewActivity.prepare("<html><head><meta name=\"viewport\" content=\"width=device-width\"></head><body>x</body></html>", 390, false)
        assertTrue(doc.contains("Content-Security-Policy"))
        assertTrue(doc.contains("connect-src 'none'"))
        assertTrue(doc.contains("content=\"width=390\""))
        assertFalse(doc.contains("content=\"width=device-width\""))
        val cdn = PreviewActivity.prepare("<p>x</p>", null, true)
        assertTrue(cdn.contains("https://cdn.jsdelivr.net"))
        assertTrue(cdn.startsWith("<head>"))
    }
}
