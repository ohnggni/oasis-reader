package com.oasisreader.app.ai

import android.content.Context
import com.oasisreader.app.data.SecureStore
import java.time.LocalDate

/**
 * The preference file of AI 연결 and every key in it (3.2): the chosen service, each service's
 * model, the 직접 입력 address and each service's tokens this month. The API keys are not here — they are in
 * [SecureStore], one per service. Like `read_aloud`, this file is not in [com.oasisreader.app.data.Backup]'s list.
 */
object AiPrefs {
    const val NAME = "ai"

    const val SERVICE = "service"
    const val CUSTOM_URL = "custom_url"
    const val REMOVED_KEY = "ai_key_meta"
    const val REMOVED_MODEL = "model_meta"

    /** One count for all services, as first built: whose it was cannot be told, so it is dropped. */
    val OLD_TOTAL = listOf("token_month", "tokens")

    fun modelOf(s: AiService) = "model_${s.id}"
    fun monthOf(s: AiService) = "token_month_${s.id}"
    fun tokensOf(s: AiService) = "tokens_${s.id}"

    fun of(c: Context) = c.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    // ── settings ──

    fun key(c: Context, s: AiService): String? = SecureStore(c.applicationContext).get(s.secureName)?.takeIf { it.isNotBlank() }
    /** The service last saved, with or without a key. */
    fun service(c: Context): AiService? = AiService.of(of(c).getString(SERVICE, null))
    fun model(c: Context, s: AiService): String = of(c).getString(modelOf(s), null).orEmpty()
    fun customUrl(c: Context): String = of(c).getString(CUSTOM_URL, null).orEmpty()

    /** The saved service with its key; null = 꺼짐. */
    fun active(c: Context): AiConfig? {
        val s = service(c) ?: return null
        val key = key(c, s) ?: return null
        return AiConfig(s, key, model(c, s), customUrl(c))
    }

    fun save(c: Context, config: AiConfig) {
        SecureStore(c.applicationContext).put(config.service.secureName, config.key.trim().ifEmpty { null })
        val e = of(c).edit()
            .putString(SERVICE, config.service.id)
            .putString(modelOf(config.service), config.model.trim())
        if (config.service == AiService.CUSTOM) e.putString(CUSTOM_URL, config.customUrl.trim())
        e.apply()
    }

    /** 지우기: only this service's key. Its model and address stay. */
    fun forgetKey(c: Context, s: AiService) = SecureStore(c.applicationContext).put(s.secureName, null)

    /**
     * Removes what this version no longer reads (run at app start; nothing happens once it is gone):
     * the key and model of Meta, which is not offered any more — a phone that had chosen it shows
     * 꺼짐 — and the old all-services token count.
     */
    fun dropLeftovers(c: Context) {
        SecureStore(c.applicationContext).put(REMOVED_KEY, null)
        val p = of(c)
        val old = (OLD_TOTAL + REMOVED_MODEL).filter { p.contains(it) }
        if (old.isNotEmpty()) p.edit().apply { old.forEach { remove(it) } }.apply()
    }

    // ── this month's tokens of each service, as it reported them to this phone ──

    /** The count that stands for [month]: a count stored under another month is over. */
    fun countIn(month: String, storedMonth: String?, stored: Long): Long = if (storedMonth == month) stored else 0L

    fun accumulate(month: String, storedMonth: String?, stored: Long, more: Long): Long =
        countIn(month, storedMonth, stored) + more.coerceAtLeast(0)

    /** "yyyy-MM". */
    private fun thisMonth() = LocalDate.now().toString().take(7)

    /** [values] with [more] tokens of [service] counted in [month]: only that service's pair changes. */
    fun counted(values: Map<String, Any?>, service: AiService, month: String, more: Long): Map<String, Any> {
        val total = accumulate(month, values[monthOf(service)] as? String, values[tokensOf(service)] as? Long ?: 0L, more)
        return mapOf(monthOf(service) to month, tokensOf(service) to total)
    }

    fun tokensThisMonth(c: Context, service: AiService): Long {
        val p = of(c)
        return countIn(thisMonth(), p.getString(monthOf(service), null), p.getLong(tokensOf(service), 0))
    }

    @Synchronized
    fun addTokens(c: Context, service: AiService, more: Long) {
        val p = of(c)
        val e = p.edit()
        counted(p.all, service, thisMonth(), more).forEach { (name, value) ->
            if (value is Long) e.putLong(name, value) else e.putString(name, value as String)
        }
        e.apply()
    }
}
