package com.oasisreader.app.ai

import android.content.Context
import com.oasisreader.app.data.SecureStore
import java.time.LocalDate

/**
 * The preference file of AI 연결 and every key in it (3.2): the chosen service, each service's
 * model, the 직접 입력 address and this month's tokens. The API keys are not here — they are in
 * [SecureStore], one per service. Like `read_aloud`, this file is not in [com.oasisreader.app.data.Backup]'s list.
 */
object AiPrefs {
    const val NAME = "ai"

    const val SERVICE = "service"
    const val CUSTOM_URL = "custom_url"
    const val MONTH = "token_month"
    const val TOKENS = "tokens"
    const val REMOVED_KEY = "ai_key_meta"
    const val REMOVED_MODEL = "model_meta"

    fun modelOf(s: AiService) = "model_${s.id}"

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
     * Meta is no longer offered: removes the key and model a phone may still hold for it (run at app
     * start; nothing happens once they are gone). A phone that had chosen it shows 꺼짐.
     */
    fun dropRemovedService(c: Context) {
        SecureStore(c.applicationContext).put(REMOVED_KEY, null)
        val p = of(c)
        if (p.contains(REMOVED_MODEL)) p.edit().remove(REMOVED_MODEL).apply()
    }

    // ── this month's tokens, as the services reported them to this phone ──

    /** The count that stands for [month]: a count stored under another month is over. */
    fun countIn(month: String, storedMonth: String?, stored: Long): Long = if (storedMonth == month) stored else 0L

    fun accumulate(month: String, storedMonth: String?, stored: Long, more: Long): Long =
        countIn(month, storedMonth, stored) + more.coerceAtLeast(0)

    /** "yyyy-MM". */
    private fun thisMonth() = LocalDate.now().toString().take(7)

    fun tokensThisMonth(c: Context): Long {
        val p = of(c)
        return countIn(thisMonth(), p.getString(MONTH, null), p.getLong(TOKENS, 0))
    }

    @Synchronized
    fun addTokens(c: Context, more: Long) {
        val p = of(c)
        val month = thisMonth()
        val total = accumulate(month, p.getString(MONTH, null), p.getLong(TOKENS, 0), more)
        p.edit().putString(MONTH, month).putLong(TOKENS, total).apply()
    }
}
