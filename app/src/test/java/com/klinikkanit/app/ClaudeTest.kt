package com.klinikkanit.app

import com.klinikkanit.app.data.AssistantDraft
import com.klinikkanit.app.data.ClaudeAccess
import com.klinikkanit.app.data.ClaudeModel
import com.klinikkanit.app.data.ClaudeService
import com.klinikkanit.app.data.ServiceException
import com.klinikkanit.app.domain.Article
import com.klinikkanit.app.domain.Assistant
import com.klinikkanit.app.domain.Quote
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** İstek biçimi ve yanıt işleme; gerçek Claude API'sine istek göndermez. */
class ClaudeTest {
    private val server = MockWebServer()
    private var model = ClaudeModel.OPUS

    @Before fun start() = server.start()
    @After fun stop() = server.close()

    private fun service() = ClaudeService(
        OkHttpClient(),
        object : ClaudeAccess {
            override val claudeKey = "test-key"
            override val claudeModel get() = model
        },
        server.url("/"),
    )

    private fun reply(json: String, stop: String = "end_turn") = server.enqueue(
        MockResponse(body = """{"stop_reason":"$stop","content":[{"type":"thinking","thinking":""},{"type":"text","text":${JsonPrimitive(json)}}]}"""),
    )

    @Test fun `yanit istegi ve ayristirma`() = runBlocking {
        reply("""{"coverage":"partial","sections":[{"heading":"Doz","statements":[{"text":"İfade 5 mg.","sources":[1]}]}],"summary":[{"text":"Öz.","sources":[1]}]}""")
        val article = Article(pmid = "T1", title = "Sample", journal = "Test J", year = 2024)
        val draft = service().answer("doz?", listOf("önceki soru"), listOf(Quote("Give 5 mg.", article, "Özet")))
        assertEquals(AssistantDraft.Coverage.PARTIAL, draft.coverage)
        assertEquals(listOf(Assistant.Draft("İfade 5 mg.", listOf(1), "Doz"), Assistant.Draft("Öz.", listOf(1), Assistant.SUMMARY)), draft.statements)

        val request = server.takeRequest()
        assertEquals("/v1/messages", request.url.encodedPath)
        assertEquals("test-key", request.headers["x-api-key"])
        assertEquals("2026-10-21", request.headers["anthropic-version"])
        val body = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals("claude-opus-5-6", body["model"]!!.jsonPrimitive.content)
        assertEquals("json_schema", body["output_config"]!!.jsonObject["format"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("default", body["fallbacks"]!!.jsonPrimitive.content)
        assertTrue("[1] Test J 2024" in request.body!!.utf8())
    }

    @Test fun `haiku icin yedek model istenmez`() = runBlocking {
        model = ClaudeModel.HAIKU
        reply("""{"items":[{"id":1,"tr":"iki"},{"id":0,"tr":"bir"}]}""")
        assertEquals(listOf("bir", "iki", null), service().translate(listOf("one", "two", "three")))
        val request = server.takeRequest()
        assertNull(request.headers["anthropic-beta"])
        assertFalse("fallbacks" in request.body!!.utf8())
    }

    @Test fun `arama plani yalnizca duz terim icerir`() = runBlocking {
        reply("""{"use_open_report":true,"query":["vancomycin[ti] OR","hemodialysis"," "]}""")
        val plan = service().plan("soru", emptyList(), currentTopic = null)
        assertEquals(listOf("vancomycin ti", "hemodialysis"), plan.query)
        assertFalse(plan.useCurrent) // açık rapor yokken kullanılamaz
    }

    @Test fun `semaya uymayan yanit atilir ve bir kez yeniden denenir`() = runBlocking {
        reply("""{"items":[{"id":0""", stop = "schema_enforcement_failed")
        reply("""{"items":[{"id":0,"tr":"bir"}]}""")
        assertEquals(listOf("bir"), service().translate(listOf("one")))
        assertEquals(2, server.requestCount)
    }

    @Test fun `ret ve gecersiz anahtar acikca bildirilir`() {
        reply("", stop = "refusal")
        assertTrue(assertThrows(ServiceException::class.java) { runBlocking { service().translate(listOf("x")) } }.message!!.contains("güvenlik süzgeci"))
        server.enqueue(MockResponse(code = 401, body = "{}"))
        assertTrue(assertThrows(ServiceException::class.java) { runBlocking { service().translate(listOf("x")) } }.message!!.contains("anahtarı geçersiz"))
    }
}
