package com.obrolin

import com.obrolin.data.remote.ApiErrorParser
import com.obrolin.data.remote.AppError
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiErrorParserTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test fun kenari401PlainText() {
        assertTrue(ApiErrorParser.parse(401, "Unauthorized", null, json, false) is AppError.InvalidKey)
    }

    @Test fun modelNotFoundAs400() {
        val body = """{"error":{"message":"no such model","type":"invalid_request_error","code":"model_not_found"}}"""
        assertTrue(ApiErrorParser.parse(400, body, null, json, false) is AppError.ModelNotFound)
    }

    @Test fun balance402() {
        assertTrue(ApiErrorParser.parse(402, """{"error":{"code":"insufficient_balance"}}""", null, json, true) is AppError.NoBalance)
    }

    @Test fun rateLimitReadsRetryAfter() {
        val e = ApiErrorParser.parse(429, """{"retry_after": 12.2}""", null, json, true)
        assertEquals(13, (e as AppError.RateLimited).retryAfterSec)
        val h = ApiErrorParser.parse(429, "", "7", json, false)
        assertEquals(7, (h as AppError.RateLimited).retryAfterSec)
    }

    @Test fun nusagatePlanLimitNotRetried() {
        assertTrue(ApiErrorParser.parse(429, """{"error":{"code":"pass_window_cap"}}""", null, json, true) is AppError.PlanLimit)
    }
}
