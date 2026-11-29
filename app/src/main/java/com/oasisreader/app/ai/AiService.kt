package com.oasisreader.app.ai

/** How a service is talked to. */
enum class AiWire { OPENAI_CHAT, ANTHROPIC, GEMINI }

/**
 * The five services (3.2). [id] goes into prefs and into the SecureStore name of the key, so it
 * never changes. [base] is empty for 직접 입력 (the reader types the address). [usageUrl] is the
 * service's own console page for the account's use (Meta documents no page of its own for that,
 * so it is the console's first page).
 */
enum class AiService(val id: String, val label: String, val wire: AiWire, val base: String, val usageUrl: String?) {
    OPENAI("openai", "OpenAI", AiWire.OPENAI_CHAT, "https://api.openai.com/v1", "https://platform.openai.com/analytics/usage"),
    ANTHROPIC("anthropic", "Claude", AiWire.ANTHROPIC, "https://api.anthropic.com/v1", "https://platform.claude.com/usage"),
    GEMINI("gemini", "Gemini", AiWire.GEMINI, "https://generativelanguage.googleapis.com/v1beta", "https://aistudio.google.com/usage"),
    META("meta", "Meta", AiWire.OPENAI_CHAT, "https://api.meta.ai/v1", "https://dev.meta.ai/"),
    CUSTOM("custom", "직접 입력", AiWire.OPENAI_CHAT, "", null);

    /** The name this service's key is kept under in SecureStore. */
    val secureName: String get() = "ai_key_$id"

    companion object {
        fun of(id: String?): AiService? = entries.firstOrNull { it.id == id }
    }
}

/** Everything one call needs. [customUrl] is read only for 직접 입력. */
data class AiConfig(val service: AiService, val key: String, val model: String, val customUrl: String = "")
