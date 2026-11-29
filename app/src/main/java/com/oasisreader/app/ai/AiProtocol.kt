package com.oasisreader.app.ai

import com.oasisreader.app.data.Http
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** What to ask: the instruction, and the text it is about. */
data class AiPrompt(val system: String, val user: String)

/** How an answer ended: whole, cut off at a length limit, or not given. */
enum class AiEnd { DONE, CUT, REFUSED }

data class AiReply(val text: String, val inputTokens: Long, val outputTokens: Long, val end: AiEnd) {
    val tokens: Long get() = inputTokens + outputTokens
}

/**
 * The three request shapes and their answers, as the services document them (3.2). Nothing here
 * touches the network or Android; [AiClient] sends what these build.
 *
 * - OpenAI 호환 Chat Completions: OpenAI, 직접 입력
 * - Anthropic Messages
 * - Gemini generateContent
 */
object AiProtocol {
    const val ANTHROPIC_VERSION = "2026-10-21"

    /** Anthropic wants a ceiling on every request; a model's thinking counts toward it too. */
    const val ANTHROPIC_MAX_TOKENS = 8192

    private val JSON = "application/json".toMediaType()

    /** A typed address as a base URL: https:// when no scheme is given, no slash or endpoint at the end. */
    fun customBase(url: String): String {
        var u = url.trim().trimEnd('/')
        if (u.isEmpty()) return ""
        if (!u.contains("://")) u = "https://$u"
        return u.removeSuffix("/chat/completions").removeSuffix("/models").trimEnd('/')
    }

    fun base(config: AiConfig): String =
        if (config.service == AiService.CUSTOM) customBase(config.customUrl) else config.service.base

    private fun builder(config: AiConfig, url: String): Request.Builder {
        val b = Request.Builder().url(url).header("User-Agent", "OGReader")
        val key = config.key.trim()
        return when (config.service.wire) {
            AiWire.OPENAI_CHAT -> b.header("Authorization", "Bearer $key")
            AiWire.ANTHROPIC -> b.header("x-api-key", key).header("anthropic-version", ANTHROPIC_VERSION)
            AiWire.GEMINI -> b.header("x-goog-api-key", key)
        }
    }

    // ── asking ──

    fun askRequest(config: AiConfig, prompt: AiPrompt): Request {
        val model = config.model.trim()
        val url = when (config.service.wire) {
            AiWire.OPENAI_CHAT -> "${base(config)}/chat/completions"
            AiWire.ANTHROPIC -> "${base(config)}/messages"
            AiWire.GEMINI -> "${base(config)}/models/${model.removePrefix("models/")}:generateContent"
        }
        val body = when (config.service.wire) {
            AiWire.OPENAI_CHAT -> buildJsonObject {
                put("model", model)
                putJsonArray("messages") {
                    // OpenAI's newer models call the instruction "developer"; compatible servers know "system"
                    addJsonObject { message(if (config.service == AiService.OPENAI) "developer" else "system", prompt.system) }
                    addJsonObject { message("user", prompt.user) }
                }
            }
            AiWire.ANTHROPIC -> buildJsonObject {
                put("model", model)
                put("max_tokens", ANTHROPIC_MAX_TOKENS)
                put("system", prompt.system)
                putJsonArray("messages") { addJsonObject { message("user", prompt.user) } }
            }
            AiWire.GEMINI -> buildJsonObject {
                putJsonObject("systemInstruction") { parts(prompt.system) }
                putJsonArray("contents") {
                    addJsonObject {
                        put("role", "user")
                        parts(prompt.user)
                    }
                }
            }
        }
        // bytes, not a String: OkHttp would add "; charset=utf-8", which some compatible servers refuse
        return builder(config, url).post(body.toString().toByteArray(Charsets.UTF_8).toRequestBody(JSON)).build()
    }

    private fun JsonObjectBuilder.message(role: String, content: String) {
        put("role", role)
        put("content", content)
    }

    private fun JsonObjectBuilder.parts(text: String) {
        putJsonArray("parts") { addJsonObject { put("text", text) } }
    }

    /** The answer in a successful response body. Throws when the body is not JSON of that shape. */
    fun readReply(wire: AiWire, body: String): AiReply {
        val root = Http.json.parseToJsonElement(body) as? JsonObject ?: throw IllegalStateException("not an object")
        return when (wire) {
            AiWire.OPENAI_CHAT -> {
                val choice = root.arr("choices").firstOrNull() as? JsonObject ?: throw IllegalStateException("no choices")
                val message = choice.obj("message")
                // a string; a few compatible servers send a list of text parts
                val content = message?.get("content")
                val text = (content as? JsonArray)?.joinToString("") { (it as? JsonObject)?.str("text").orEmpty() }
                    ?: content.text().orEmpty()
                val finish = choice.str("finish_reason")
                val end = when {
                    !message?.str("refusal").isNullOrEmpty() || finish == "content_filter" -> AiEnd.REFUSED
                    finish == "length" -> AiEnd.CUT
                    else -> AiEnd.DONE
                }
                val usage = root.obj("usage")
                AiReply(text.trim(), usage.num("prompt_tokens"), usage.num("completion_tokens"), end)
            }
            AiWire.ANTHROPIC -> {
                if (root["content"] !is JsonArray) throw IllegalStateException("no content")
                val text = root.arr("content").filterIsInstance<JsonObject>()
                    .filter { it.str("type") == "text" }.joinToString("") { it.str("text").orEmpty() }
                val end = when (root.str("stop_reason")) {
                    "refusal" -> AiEnd.REFUSED
                    "max_tokens", "model_context_window_exceeded" -> AiEnd.CUT
                    else -> AiEnd.DONE
                }
                val usage = root.obj("usage")
                AiReply(text.trim(), usage.num("input_tokens"), usage.num("output_tokens"), end)
            }
            AiWire.GEMINI -> {
                val candidate = root.arr("candidates").firstOrNull() as? JsonObject
                val blocked = root.obj("promptFeedback")?.str("blockReason") != null
                if (candidate == null && !blocked) throw IllegalStateException("no candidates")
                val text = candidate?.obj("content")?.arr("parts").orEmpty().filterIsInstance<JsonObject>()
                    .filter { (it["thought"] as? JsonPrimitive)?.content != "true" }
                    .joinToString("") { it.str("text").orEmpty() }
                val end = when (candidate?.str("finishReason")) {
                    "MAX_TOKENS" -> AiEnd.CUT
                    "SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII" -> AiEnd.REFUSED
                    else -> if (candidate == null) AiEnd.REFUSED else AiEnd.DONE
                }
                val usage = root.obj("usageMetadata")
                AiReply(text.trim(), usage.num("promptTokenCount"), usage.num("candidatesTokenCount"), end)
            }
        }
    }

    // ── the model list (costs no tokens; also the key test) ──

    fun modelsRequest(config: AiConfig, pageToken: String? = null): Request {
        val url = when (config.service.wire) {
            AiWire.OPENAI_CHAT -> "${base(config)}/models"
            AiWire.ANTHROPIC -> "${base(config)}/models?limit=1000"
            AiWire.GEMINI -> "${base(config)}/models?pageSize=1000" +
                (pageToken?.let { "&pageToken=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "")
        }
        return builder(config, url).get().build()
    }

    /** Gemini's list comes in pages; null on the last one (and for the other services). */
    fun nextPage(body: String): String? =
        (Http.json.parseToJsonElement(body) as? JsonObject)?.str("nextPageToken")?.takeIf { it.isNotEmpty() }

    /** One listed model, with what is needed to filter and order. */
    private class Listed(val id: String, val created: Long)

    /**
     * The model names to offer from one or more list bodies: only ones that can be asked for a
     * text answer, newest first where the service says which is newer. [recommended] picks the
     * one to fill in when no model is chosen yet.
     */
    fun readModels(service: AiService, bodies: List<String>): List<String> {
        val roots = bodies.map { Http.json.parseToJsonElement(it) as? JsonObject ?: throw IllegalStateException("not an object") }
        if (service.wire == AiWire.GEMINI) {
            val ids = roots.flatMap { it.arr("models") }.filterIsInstance<JsonObject>()
                .filter { m -> m.arr("supportedGenerationMethods").any { it.text() == "generateContent" } }
                .mapNotNull { it.str("name")?.removePrefix("models/") }
                .filterNot { id -> GEMINI_NOT_TEXT.any { it in id } }
                .distinct()
            return ids.sortedByDescending { geminiVersion(it) }   // stable: the service's order within a version
        }
        val listed = roots.flatMap { it.arr("data") }.filterIsInstance<JsonObject>()
            .mapNotNull { m -> m.str("id")?.let { Listed(it, m.num("created")) } }
            .distinctBy { it.id }
        return when (service) {
            AiService.OPENAI -> listed.filter { openAiChats(it.id) }.sortedByDescending { it.created }.map { it.id }
            else -> listed.map { it.id }   // Anthropic lists newest first; a custom server is taken as it is
        }
    }

    /** Names that mark an OpenAI model Chat Completions cannot answer with text. */
    private val OPENAI_NOT_CHAT = listOf(
        "embedding", "tts", "whisper", "transcribe", "image", "dall-e", "audio", "realtime", "moderation",
        "gpt-live", "sora", "instruct", "babbage", "davinci",
        // listed as Responses API only on their model pages
        "codex", "deep-research",
    )
    private val OPENAI_PRO = Regex("-pro(-|$)")   // Responses API only, too

    fun openAiChats(id: String): Boolean = OPENAI_NOT_CHAT.none { it in id } && !OPENAI_PRO.containsMatchIn(id)

    private val GEMINI_NOT_TEXT = listOf("-tts", "-image", "embedding")

    private fun geminiVersion(id: String): Double =
        Regex("^gemini-(\\d+(?:\\.\\d+)?)").find(id)?.groupValues?.get(1)?.toDoubleOrNull() ?: -1.0

    // ── the model to suggest ──

    /** A snapshot of one day: "-2026-10-01" at the end. The name without it is the one that moves on. */
    private val DATED = Regex("-20\\d{2}-\\d{2}-\\d{2}$")

    /** OpenAI's small, cheap families, the preferred one first. */
    private val OPENAI_SMALL = listOf("luna", "nano", "mini")

    /**
     * The model of [models] (as [readModels] ordered them) to suggest: the service's small, quick
     * one, told by its name — names change too often to be written here. Null when no name fits, and
     * for 직접 입력.
     */
    fun recommended(service: AiService, models: List<String>): String? = when (service) {
        AiService.ANTHROPIC -> models.firstOrNull { "haiku" in it }   // listed newest first
        AiService.OPENAI -> OPENAI_SMALL.firstNotNullOfOrNull { family ->
            val these = models.filter { family in it }   // newest first
            these.firstOrNull { !DATED.containsMatchIn(it) } ?: these.firstOrNull()
        }
        AiService.GEMINI -> {
            val lite = models.filter { "flash-lite" in it }
            val settled = lite.filterNot { "preview" in it || "exp" in it }
            // the first of the highest version
            settled.ifEmpty { lite }.maxByOrNull { geminiVersion(it) }
        }
        AiService.CUSTOM -> null
    }

    // ── errors ──

    /** A short Korean reason for an HTTP error answer. */
    fun reason(service: AiService, status: Int, body: String): String = when {
        status == 401 || status == 403 -> "키가 맞지 않거나 권한이 없습니다"
        // Gemini answers a wrong key with 400
        status == 400 && ("API_KEY_INVALID" in body || "API key not valid" in body) -> "키가 맞지 않거나 권한이 없습니다"
        status == 402 || status == 429 -> "한도를 넘었거나 요금 설정이 필요합니다"
        status == 404 -> if (service == AiService.CUSTOM) "모델이나 주소가 없습니다" else "모델이 없습니다"
        status == 400 -> "요청을 받아 주지 않았습니다"
        else -> "서버 문제($status)"
    }

    // ── reading JSON ──

    private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.str(name: String): String? = this[name].text()
    private fun JsonObject.obj(name: String): JsonObject? = this[name] as? JsonObject
    private fun JsonObject.arr(name: String): List<JsonElement> = this[name] as? JsonArray ?: emptyList()
    private fun JsonObject?.num(name: String): Long = (this?.get(name) as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
}
