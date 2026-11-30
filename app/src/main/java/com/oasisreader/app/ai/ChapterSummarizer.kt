package com.oasisreader.app.ai

/** The words and the order of requests of 이 장 요약 and 여기까지 줄거리. No Android and no network: [ask] does that. */
object ChapterSummarizer {
    /** An answer that cannot be shown; the message is the short Korean reason. */
    class Failed(message: String, val refused: Boolean = false) : Exception(message)

    /** [lang]: the language the answer is written in (per book, ✨ AI › 답 언어). */
    fun rules(lang: TranslateLang) =
        "${lang.label}로, 주어진 글의 내용만 요약합니다. 이 뒤에 이어질 내용을 짐작하거나 덧붙이지 않습니다. " +
            "3~6문장으로, 등장인물과 사건을 중심으로 씁니다. 머리말이나 인사말 없이 요약만 씁니다."

    fun whole(text: String, lang: TranslateLang = TranslateLang.DEFAULT) = AiPrompt("책의 한 장을 요약합니다. ${rules(lang)}", text)

    fun piece(text: String, number: Int, total: Int, lang: TranslateLang = TranslateLang.DEFAULT) =
        AiPrompt("책의 한 장을 ${total}조각으로 나눈 것 가운데 ${number}번째 조각을 요약합니다. ${rules(lang)}", text)

    fun combine(parts: List<String>, lang: TranslateLang = TranslateLang.DEFAULT) = AiPrompt(
        "책의 한 장을 차례대로 나눠 요약한 글들을 하나의 요약으로 합칩니다. ${rules(lang)}",
        parts.mapIndexed { i, p -> "[${i + 1}]\n$p" }.joinToString("\n\n"),
    )

    /**
     * One request for a chapter of usual length. A longer one is summarized piece by piece and
     * those summaries once more into one. [progress] is told which request is running (1-based)
     * out of how many, only when there is more than one.
     */
    suspend fun summarize(
        text: String,
        ask: suspend (AiPrompt) -> AiReply,
        progress: (Int, Int) -> Unit = { _, _ -> },
        lang: TranslateLang = TranslateLang.DEFAULT,
    ): String {
        val pieces = ChapterText.split(text)
        if (pieces.size == 1) return answer(ask(whole(pieces[0], lang)))
        val total = pieces.size + 1
        val parts = pieces.mapIndexed { i, p ->
            progress(i + 1, total)
            answer(ask(piece(p, i + 1, pieces.size, lang)))
        }
        progress(total, total)
        return answer(ask(combine(parts, lang)))
    }

    // ── 여기까지 줄거리 ──

    /** About this many chapter summaries are shortened into one before they are all put together. */
    const val GROUP = 40

    // a model may know the book: what it knows beyond the given text would give the story away
    fun soFar(lang: TranslateLang) =
        "${lang.label}로, 주어진 글의 내용만 씁니다. 주어진 글에 대해 알고 있는 다른 내용을 쓰지 않고, " +
            "이 뒤에 이어질 내용을 짐작하거나 덧붙이지 않습니다. " +
            "5-10문장으로, 등장인물과 사건을 중심으로 씁니다. 머리말이나 인사말 없이 줄거리만 씁니다."

    fun shorten(summaries: List<String>, lang: TranslateLang = TranslateLang.DEFAULT) = AiPrompt(
        "책의 장 요약들을 차례대로 받아 하나의 줄거리로 줄입니다. ${soFar(lang)}",
        summaries.joinToString("\n\n"),
    )

    /** [earlier]: summaries of what came before, in order. [here]: the current chapter up to the reader's place. */
    fun story(earlier: List<String>, here: String, lang: TranslateLang = TranslateLang.DEFAULT) = AiPrompt(
        "책의 처음부터 지금 읽은 데까지의 줄거리를 씁니다. ${soFar(lang)}",
        listOfNotNull(
            earlier.takeIf { it.isNotEmpty() }?.let { "[앞부분 요약]\n" + it.joinToString("\n\n") },
            here.takeIf { it.isNotBlank() }?.let { "[지금 장에서 읽은 데까지]\n$it" },
        ).joinToString("\n\n"),
    )

    /** [items] in order, in as few groups of at most [size] as hold them, of nearly equal length. */
    fun <T> groups(items: List<T>, size: Int = GROUP): List<List<T>> {
        if (items.isEmpty()) return emptyList()
        val n = (items.size + size - 1) / size
        return List(n) { items.subList(items.size * it / n, items.size * (it + 1) / n) }
    }

    /**
     * The story from the earlier chapters' summaries and the current chapter's text so far. More
     * than [GROUP] summaries are shortened group by group first; a long current chapter is
     * summarized first, as 이 장 요약 does.
     */
    suspend fun storySoFar(
        earlier: List<String>, here: String, ask: suspend (AiPrompt) -> AiReply, lang: TranslateLang = TranslateLang.DEFAULT,
    ): String {
        if (earlier.isEmpty() && here.isBlank()) throw Failed("아직 읽은 내용이 없습니다")
        val now = if (ChapterText.split(here).size > 1) summarize(here, ask, lang = lang) else here
        var parts = earlier
        while (parts.size > GROUP) parts = groups(parts).map { answer(ask(shorten(it, lang))) }
        return answer(ask(story(parts, now, lang)))
    }

    private fun answer(r: AiReply): String = when {
        r.end == AiEnd.REFUSED -> throw Failed("이 내용은 요약해 주지 않았습니다", refused = true)
        r.text.isNotBlank() -> r.text
        r.end == AiEnd.CUT -> throw Failed("답이 끝나기 전에 잘렸습니다")
        else -> throw Failed("빈 답이 왔습니다")
    }
}
