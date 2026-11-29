package com.oasisreader.app

import com.oasisreader.app.ai.AiConfig
import com.oasisreader.app.ai.AiEnd
import com.oasisreader.app.ai.AiPrefs
import com.oasisreader.app.ai.AiPrompt
import com.oasisreader.app.ai.AiProtocol
import com.oasisreader.app.ai.AiService
import com.oasisreader.app.ai.AiWire
import com.oasisreader.app.data.Http
import kotlinx.serialization.json.JsonElement
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AiProtocolTest {
    private fun json(s: String): JsonElement = Http.json.parseToJsonElement(s)
    private fun body(r: Request): JsonElement = json(Buffer().also { r.body!!.writeTo(it) }.readUtf8())
    private val prompt = AiPrompt("요약해", "본문 \"따옴표\"\n둘째 줄")

    // ── requests ──

    @Test fun openAiRequest() {
        val r = AiProtocol.askRequest(AiConfig(AiService.OPENAI, " k1 ", "gpt-x"), prompt)
        assertEquals("POST", r.method)
        assertEquals("https://api.openai.com/v1/chat/completions", r.url.toString())
        assertEquals("Bearer k1", r.header("Authorization"))
        assertEquals("application/json", r.body!!.contentType().toString())
        assertEquals(
            json("""{"model":"gpt-x","messages":[{"role":"developer","content":"요약해"},{"role":"user","content":"본문 \"따옴표\"\n둘째 줄"}]}"""),
            body(r),
        )
    }

    @Test fun customUsesTheSystemRole() {
        val custom = AiProtocol.askRequest(AiConfig(AiService.CUSTOM, "k", "m", "http://192.168.0.2:11434/v1/"), AiPrompt("s", "u"))
        assertEquals("http://192.168.0.2:11434/v1/chat/completions", custom.url.toString())
        assertEquals("Bearer k", custom.header("Authorization"))
        assertEquals(json("""{"model":"m","messages":[{"role":"system","content":"s"},{"role":"user","content":"u"}]}"""), body(custom))
    }

    @Test fun anthropicRequest() {
        val r = AiProtocol.askRequest(AiConfig(AiService.ANTHROPIC, "k2", "claude-x"), AiPrompt("s", "u"))
        assertEquals("https://api.anthropic.com/v1/messages", r.url.toString())
        assertEquals("k2", r.header("x-api-key"))
        assertEquals("2026-10-21", r.header("anthropic-version"))
        assertNull(r.header("Authorization"))
        assertEquals(json("""{"model":"claude-x","max_tokens":8192,"system":"s","messages":[{"role":"user","content":"u"}]}"""), body(r))
    }

    @Test fun geminiRequest() {
        val r = AiProtocol.askRequest(AiConfig(AiService.GEMINI, "k3", "models/gemini-x-flash"), AiPrompt("s", "u"))
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-x-flash:generateContent", r.url.toString())
        assertEquals("k3", r.header("x-goog-api-key"))
        assertNull(r.url.query)   // the key never goes into the address
        assertEquals(
            json("""{"systemInstruction":{"parts":[{"text":"s"}]},"contents":[{"role":"user","parts":[{"text":"u"}]}]}"""),
            body(r),
        )
    }

    @Test fun customAddresses() {
        assertEquals("", AiProtocol.customBase("  "))
        assertEquals("https://openrouter.ai/api/v1", AiProtocol.customBase("openrouter.ai/api/v1/"))
        assertEquals("http://a:1/v1", AiProtocol.customBase("http://a:1/v1/chat/completions"))
        assertEquals("https://a/v1", AiProtocol.customBase("https://a/v1/models"))
    }

    // ── answers ──

    @Test fun openAiReply() {
        val r = AiProtocol.readReply(
            AiWire.OPENAI_CHAT,
            """{"id":"chatcmpl-1","object":"chat.completion","choices":[{"index":0,"message":{"role":"assistant","content":" 요약입니다. ","refusal":null},"finish_reason":"stop"}],
               "usage":{"prompt_tokens":25,"completion_tokens":19,"total_tokens":44,"completion_tokens_details":{"reasoning_tokens":3}}}""",
        )
        assertEquals("요약입니다.", r.text)
        assertEquals(25L, r.inputTokens)
        assertEquals(19L, r.outputTokens)
        assertEquals(44L, r.tokens)
        assertEquals(AiEnd.DONE, r.end)
    }

    @Test fun openAiCutAndRefused() {
        val cut = AiProtocol.readReply(AiWire.OPENAI_CHAT, """{"choices":[{"message":{"content":null},"finish_reason":"length"}]}""")
        assertEquals("", cut.text)
        assertEquals(AiEnd.CUT, cut.end)
        assertEquals(0L, cut.tokens)
        val no = AiProtocol.readReply(AiWire.OPENAI_CHAT, """{"choices":[{"message":{"content":null,"refusal":"no"},"finish_reason":"stop"}]}""")
        assertEquals(AiEnd.REFUSED, no.end)
        val parts = AiProtocol.readReply(AiWire.OPENAI_CHAT, """{"choices":[{"message":{"content":[{"type":"text","text":"가"},{"type":"text","text":"나"}]}}]}""")
        assertEquals("가나", parts.text)
    }

    @Test fun anthropicReply() {
        val r = AiProtocol.readReply(
            AiWire.ANTHROPIC,
            """{"id":"msg_1","type":"message","role":"assistant","content":[{"type":"thinking","thinking":"음","signature":"x"},{"type":"text","text":"첫 문장. "},{"type":"text","text":"둘째."}],
               "stop_reason":"end_turn","usage":{"input_tokens":2095,"output_tokens":503,"cache_read_input_tokens":0}}""",
        )
        assertEquals("첫 문장. 둘째.", r.text)
        assertEquals(2095L, r.inputTokens)
        assertEquals(503L, r.outputTokens)
        assertEquals(AiEnd.DONE, r.end)
        assertEquals(AiEnd.CUT, AiProtocol.readReply(AiWire.ANTHROPIC, """{"content":[],"stop_reason":"max_tokens"}""").end)
        assertEquals(AiEnd.REFUSED, AiProtocol.readReply(AiWire.ANTHROPIC, """{"content":[],"stop_reason":"refusal"}""").end)
    }

    @Test fun geminiReply() {
        val r = AiProtocol.readReply(
            AiWire.GEMINI,
            """{"candidates":[{"content":{"parts":[{"text":"생각","thought":true},{"text":"요약.","thoughtSignature":"x"}],"role":"model"},"finishReason":"STOP","index":0}],
               "usageMetadata":{"promptTokenCount":8,"candidatesTokenCount":5,"thoughtsTokenCount":100,"totalTokenCount":113}}""",
        )
        assertEquals("요약.", r.text)
        assertEquals(8L, r.inputTokens)
        assertEquals(5L, r.outputTokens)
        assertEquals(AiEnd.DONE, r.end)
        val blocked = AiProtocol.readReply(AiWire.GEMINI, """{"promptFeedback":{"blockReason":"SAFETY"},"usageMetadata":{"promptTokenCount":8}}""")
        assertEquals(AiEnd.REFUSED, blocked.end)
        assertEquals(8L, blocked.tokens)
        assertEquals(AiEnd.CUT, AiProtocol.readReply(AiWire.GEMINI, """{"candidates":[{"finishReason":"MAX_TOKENS"}]}""").end)
    }

    @Test fun repliesThatAreNotAnswersThrow() {
        for (wire in AiWire.entries) {
            for (bad in listOf("<html>login</html>", "[]", "{}")) {
                assertEquals("$wire $bad", true, runCatching { AiProtocol.readReply(wire, bad) }.isFailure)
            }
        }
    }

    // ── model lists ──

    @Test fun modelListRequests() {
        assertEquals("https://api.openai.com/v1/models", AiProtocol.modelsRequest(AiConfig(AiService.OPENAI, "k", "")).url.toString())
        val claude = AiProtocol.modelsRequest(AiConfig(AiService.ANTHROPIC, "k", ""))
        assertEquals("https://api.anthropic.com/v1/models?limit=1000", claude.url.toString())
        assertEquals("k", claude.header("x-api-key"))
        assertEquals("GET", claude.method)
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000&pageToken=a%2Bb",
            AiProtocol.modelsRequest(AiConfig(AiService.GEMINI, "k", ""), "a+b").url.toString(),
        )
    }

    @Test fun openAiListKeepsChatModelsNewestFirst() {
        val ids = listOf(
            "gpt-5.5", "text-embedding-3-small", "tts-1", "whisper-1", "gpt-4o-transcribe", "gpt-image-2", "dall-e-3",
            "gpt-audio-1.5", "gpt-realtime-2", "omni-moderation-latest", "gpt-live-1", "sora-2", "gpt-3.5-turbo-instruct",
            "davinci-002", "babbage-002", "gpt-5.3-codex", "o3-deep-research", "gpt-5.5-pro", "gpt-5.4-pro-2026-03-05",
        )
        val data = ids.joinToString(",") { """{"id":"$it","object":"model","created":10}""" }
        val body = """{"object":"list","data":[$data,{"id":"gpt-6-sol","created":99},{"id":"o4-mini","created":5}]}"""
        assertEquals(listOf("gpt-6-sol", "gpt-5.5", "o4-mini"), AiProtocol.readModels(AiService.OPENAI, listOf(body)))
    }

    @Test fun anthropicListKeepsItsOrder() {
        val body = """{"data":[{"type":"model","id":"claude-b"},{"type":"model","id":"claude-a"}],"has_more":false,"first_id":"claude-b","last_id":"claude-a"}"""
        assertEquals(listOf("claude-b", "claude-a"), AiProtocol.readModels(AiService.ANTHROPIC, listOf(body)))
    }

    @Test fun geminiListNeedsGenerateContentAndReadsPages() {
        val first = """{"models":[{"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent","countTokens"]},
            {"name":"models/gemini-embedding-001","supportedGenerationMethods":["embedContent"]},
            {"name":"models/gemini-3.8-flash-tts","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemma-4-31b","supportedGenerationMethods":["generateContent"]}],"nextPageToken":"p2"}"""
        val second = """{"models":[{"name":"models/gemini-3.8-flash","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-3.8-pro","supportedGenerationMethods":["generateContent"]}]}"""
        assertEquals("p2", AiProtocol.nextPage(first))
        assertNull(AiProtocol.nextPage(second))
        assertEquals(
            listOf("gemini-3.8-flash", "gemini-3.8-pro", "gemini-2.5-flash", "gemma-4-31b"),
            AiProtocol.readModels(AiService.GEMINI, listOf(first, second)),
        )
    }

    @Test fun customListIsTakenAsItIs() {
        val body = """{"data":[{"id":"nomic-embed-text"},{"id":"llama3"}]}"""
        assertEquals(listOf("nomic-embed-text", "llama3"), AiProtocol.readModels(AiService.CUSTOM, listOf(body)))
        assertEquals(emptyList<String>(), AiProtocol.readModels(AiService.CUSTOM, listOf("""{"data":[]}""")))
    }

    // ── the model to suggest ──

    private fun pick(s: AiService, vararg ids: String) = AiProtocol.recommended(s, ids.toList())

    @Test fun claudeSuggestsTheFirstHaiku() {
        assertEquals("claude-haiku-9", pick(AiService.ANTHROPIC, "claude-opus-9", "claude-haiku-9", "claude-haiku-8"))
        assertNull(pick(AiService.ANTHROPIC, "claude-opus-9", "claude-sonnet-9"))
    }

    @Test fun openAiSuggestsLunaThenNanoThenMini() {
        // the list is newest first
        assertEquals("gpt-6-luna", pick(AiService.OPENAI, "gpt-6-sol", "gpt-7-nano", "gpt-6-luna", "gpt-5.6-luna", "gpt-5-mini"))
        assertEquals("gpt-6-nano", pick(AiService.OPENAI, "gpt-6", "o5-mini", "gpt-6-nano", "gpt-5-nano"))
        assertEquals("o5-mini", pick(AiService.OPENAI, "gpt-6", "o5-mini", "gpt-5-mini"))
        assertNull(pick(AiService.OPENAI, "gpt-6", "gpt-6-sol"))
    }

    @Test fun openAiPrefersTheNameWithoutADate() {
        assertEquals("gpt-6-luna", pick(AiService.OPENAI, "gpt-6-luna-2026-10-01", "gpt-6-luna"))
        assertEquals("gpt-5.6-luna", pick(AiService.OPENAI, "gpt-6-luna-2026-10-01", "gpt-5.6-luna"))
        // only snapshots: the newest, and still before the next family
        assertEquals("gpt-6-luna-2026-10-01", pick(AiService.OPENAI, "gpt-7-nano", "gpt-6-luna-2026-10-01", "gpt-6-luna-2026-09-01"))
    }

    @Test fun geminiSuggestsTheHighestSettledFlashLite() {
        assertEquals(
            "gemini-3.1-flash-lite",
            pick(AiService.GEMINI, "gemini-4.0-flash", "gemini-4.0-flash-lite-preview", "gemini-3.5-flash-lite-exp-0801", "gemini-2.5-flash-lite", "gemini-3.1-flash-lite", "gemini-3.1-flash-lite-001", "gemini-flash-lite-latest"),
        )
        assertEquals("gemini-4.0-flash-lite-preview", pick(AiService.GEMINI, "gemini-3.5-flash-lite-exp", "gemini-4.0-flash-lite-preview"))
        assertNull(pick(AiService.GEMINI, "gemini-3.8-flash", "gemini-3.8-pro"))
    }

    @Test fun noSuggestionForATypedAddress() {
        assertNull(pick(AiService.CUSTOM, "x-mini", "x-haiku", "x-flash-lite"))
        for (s in AiService.entries) assertNull(pick(s))
    }

    // ── errors ──

    @Test fun reasons() {
        val key = "키가 맞지 않거나 권한이 없습니다"
        val limit = "한도를 넘었거나 요금 설정이 필요합니다"
        assertEquals(key, AiProtocol.reason(AiService.OPENAI, 401, ""))
        assertEquals(key, AiProtocol.reason(AiService.ANTHROPIC, 403, ""))
        // what Gemini really answers to a wrong key
        assertEquals(key, AiProtocol.reason(AiService.GEMINI, 400, """{"error":{"code":400,"status":"INVALID_ARGUMENT","details":[{"reason":"API_KEY_INVALID"}]}}"""))
        assertEquals("요청을 받아 주지 않았습니다", AiProtocol.reason(AiService.GEMINI, 400, "{}"))
        assertEquals(limit, AiProtocol.reason(AiService.OPENAI, 429, ""))
        assertEquals(limit, AiProtocol.reason(AiService.ANTHROPIC, 402, ""))
        assertEquals("모델이 없습니다", AiProtocol.reason(AiService.OPENAI, 404, ""))
        assertEquals("모델이나 주소가 없습니다", AiProtocol.reason(AiService.CUSTOM, 404, ""))
        assertEquals("서버 문제(529)", AiProtocol.reason(AiService.ANTHROPIC, 529, ""))
    }

    // ── this month's tokens ──

    @Test fun tokensAddUpWithinAMonthAndStartOverInTheNext() {
        assertEquals(10L, AiPrefs.accumulate("2026-11", null, 0, 10))
        assertEquals(25L, AiPrefs.accumulate("2026-11", "2026-11", 10, 15))
        assertEquals(7L, AiPrefs.accumulate("2026-12", "2026-11", 25, 7))
        assertEquals(25L, AiPrefs.accumulate("2026-11", "2026-11", 25, -3))
        assertEquals(25L, AiPrefs.countIn("2026-11", "2026-11", 25))
        assertEquals(0L, AiPrefs.countIn("2027-11", "2026-11", 25))
    }

    @Test fun eachServiceHasItsOwnCount() {
        val values = HashMap<String, Any?>()
        fun add(s: AiService, month: String, more: Long) = values.putAll(AiPrefs.counted(values, s, month, more))
        fun read(s: AiService, month: String) =
            AiPrefs.countIn(month, values[AiPrefs.monthOf(s)] as? String, values[AiPrefs.tokensOf(s)] as? Long ?: 0L)
        add(AiService.OPENAI, "2026-11", 100)
        add(AiService.GEMINI, "2026-11", 7)
        add(AiService.OPENAI, "2026-11", 20)
        assertEquals(120L, read(AiService.OPENAI, "2026-11"))
        assertEquals(7L, read(AiService.GEMINI, "2026-11"))
        assertEquals(0L, read(AiService.ANTHROPIC, "2026-11"))
        assertEquals(0L, read(AiService.CUSTOM, "2026-11"))
        // a new month starts that service from 0 and leaves the others' counts where they are
        add(AiService.OPENAI, "2026-12", 5)
        assertEquals(5L, read(AiService.OPENAI, "2026-12"))
        assertEquals(7L, read(AiService.GEMINI, "2026-11"))
        assertEquals(0L, read(AiService.GEMINI, "2026-12"))
    }

    @Test fun namesThatMustNotChange() {
        assertEquals("ai", AiPrefs.NAME)
        assertEquals(listOf("openai", "anthropic", "gemini", "custom"), AiService.entries.map { it.id })
        assertEquals("ai_key_gemini", AiService.GEMINI.secureName)
        assertEquals("model_gemini", AiPrefs.modelOf(AiService.GEMINI))
        assertEquals("token_month_custom", AiPrefs.monthOf(AiService.CUSTOM))
        assertEquals("tokens_openai", AiPrefs.tokensOf(AiService.OPENAI))
        assertEquals(listOf("token_month", "tokens"), AiPrefs.OLD_TOTAL)
        assertEquals(listOf("OpenAI", "Claude", "Gemini", "직접 입력"), AiService.entries.map { it.label })
        // what a phone that had the removed service still holds
        assertNull(AiService.of("meta"))
        assertEquals("ai_key_meta", AiPrefs.REMOVED_KEY)
        assertEquals("model_meta", AiPrefs.REMOVED_MODEL)
    }
}
