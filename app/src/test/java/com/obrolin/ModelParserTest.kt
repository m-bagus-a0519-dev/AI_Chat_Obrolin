package com.obrolin

import com.obrolin.data.repo.ModelParser
import com.obrolin.data.repo.NusaGateCatalog
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelParserTest {
    private val kenari = """
    {"object":"list","data":[
      {"id":"claude-haiku-5-5","context_length":1000000,"endpoints":["chat"],
       "modalities":{"input":["text","image"],"output":["text"]},"tool_call":true,
       "pricing":{"input":3000000000,"output":15000000000,"currency":"IDR","free":false,"unit":"micro_idr_per_1m_tokens"}},
      {"id":"step-3-7-flash:free","endpoints":["chat"],"modalities":{"input":["text"],"output":["text"]},
       "pricing":{"input":0,"output":0,"free":true,"unit":"micro_idr_per_1m_tokens"}},
      {"id":"some-image-model","endpoints":["images"],"modalities":{"input":["text"],"output":["image"]}}
    ]}""".trimIndent()

    @Test fun kenariPricesConvertedAndNonChatSkipped() {
        val list = ModelParser.parse(Json.parseToJsonElement(kenari), "p_kenari", false, emptyMap(), emptyMap(), 0)
        assertEquals(2, list.size)
        val haiku = list.first { it.id == "claude-haiku-5-5" }
        assertEquals(3_000L, haiku.inputPricePerM)
        assertEquals(15_000L, haiku.outputPricePerM)
        assertEquals(1_000_000, haiku.contextLength)
        assertTrue(haiku.vision)
        val free = list.first { it.id.endsWith(":free") }
        assertEquals(0L, free.inputPricePerM)
        assertTrue(!free.vision)
    }

    @Test fun nusagateUsesOfficialTable() {
        val raw = """{"data":[{"id":"gpt-6-luna","pricing":{"input":0.00085}},{"id":"model-baru"}]}"""
        val fb = NusaGateCatalog.models.associateBy { it.id }
        val list = ModelParser.parse(Json.parseToJsonElement(raw), "nusagate", true, fb, emptyMap(), 0)
        assertEquals(850L, list.first { it.id == "gpt-6-luna" }.inputPricePerM)
        assertNull(list.first { it.id == "model-baru" }.inputPricePerM) // 0.00085 bukan Rp/1jt: diabaikan
    }

    @Test fun unknownProviderKeepsManualPrices() {
        val raw = """[{"id":"m1","pricing":{"prompt":"0.000001"}}]"""
        val old = mapOf("m1" to com.obrolin.data.db.ModelEntity("p", "m1", 500, 900, manual = true))
        val list = ModelParser.parse(Json.parseToJsonElement(raw), "p", false, emptyMap(), old, 0)
        assertEquals(500L, list[0].inputPricePerM)
        assertTrue(list[0].manual)
    }
}
