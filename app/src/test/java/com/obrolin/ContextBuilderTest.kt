package com.obrolin

import com.obrolin.data.db.MessageEntity
import com.obrolin.domain.ContextBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextBuilderTest {
    private fun msg(id: String, role: String, text: String, t: Long, selected: Boolean = true, status: String = "DONE") =
        MessageEntity(id = id, conversationId = "c", role = role, content = text, status = status, createdAt = t, isSelected = selected)

    private fun roles(arr: kotlinx.serialization.json.JsonArray) =
        arr.map { ((it as JsonObject)["role"] as JsonPrimitive).content }

    @Test fun trimsOldMessagesToBudget() {
        val long = "x".repeat(3_500) // ±1000 token
        val history = (1..10).flatMap { i -> listOf(msg("u$i", "user", long, i * 10L), msg("a$i", "assistant", long, i * 10L + 1)) }
        val ctx = ContextBuilder.build(null, history, emptyMap(), budget = 4_000, vision = false)
        assertTrue(ctx.trimmed)
        assertTrue(ctx.estTokens <= 4_000)
        assertEquals("user", roles(ctx.messages).first()) // giliran pertama selalu user
        assertTrue(ctx.dropped.isNotEmpty())
    }

    @Test fun summaryReplacesOldMessages() {
        val history = listOf(msg("u1", "user", "lama", 1), msg("a1", "assistant", "jawab lama", 2), msg("u2", "user", "baru", 3))
        val ctx = ContextBuilder.build("Kamu asisten.", history, emptyMap(), 16_000, false, summary = "Ringkasan X", summaryUpToId = "a1")
        val r = roles(ctx.messages)
        assertEquals(listOf("system", "user"), r)
        val sys = ((ctx.messages[0] as JsonObject)["content"] as JsonPrimitive).content
        assertTrue(sys.contains("Ringkasan X"))
    }

    @Test fun unselectedCompareAnswerIsExcluded() {
        val history = listOf(
            msg("u1", "user", "tanya", 1),
            msg("a1", "assistant", "jawaban A", 2, selected = true),
            msg("a2", "assistant", "jawaban B", 3, selected = false),
            msg("u2", "user", "lanjut", 4)
        )
        val ctx = ContextBuilder.build(null, history, emptyMap(), 16_000, false)
        val texts = ctx.messages.map { ((it as JsonObject)["content"] as JsonPrimitive).content }
        assertTrue(texts.contains("jawaban A"))
        assertTrue(!texts.contains("jawaban B"))
    }

    @Test fun errorAndEmptyAnswersAreSkipped() {
        val history = listOf(msg("u1", "user", "hai", 1), msg("a1", "assistant", "", 2, status = "ERROR"))
        val ctx = ContextBuilder.build(null, history, emptyMap(), 16_000, false)
        assertEquals(listOf("user"), roles(ctx.messages))
    }
}
