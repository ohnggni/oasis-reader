package com.oasisreader.app.ai

/** The words of ✨ AI › 묻기: a question about the book as far as it has been read. No Android, no network. */
object BookQuestion {
    data class Turn(val question: String, val answer: String)

    /** The last questions and answers of the card that go along with a new question. */
    const val TURNS = 6

    fun rules(lang: TranslateLang) =
        "읽는 사람의 질문에 답합니다. ${lang.label}로, 주어진 글에 근거해서만 짧게 답합니다. " +
            "읽은 데까지의 글에 나오지 않는 것을 물으면 \"${lang.notYet}\"라고만 답합니다. " +
            "주어진 글에 대해 알고 있는 다른 내용을 쓰지 않고, 이 뒤에 이어질 내용을 짐작하거나 알려 주지 않습니다."

    /** [story]: 여기까지 줄거리 (empty in the first chapter). [here]: the current chapter up to the reader's place. */
    fun prompt(story: String, here: String, talk: List<Turn>, question: String, lang: TranslateLang = TranslateLang.DEFAULT) = AiPrompt(
        rules(lang),
        listOfNotNull(
            story.takeIf { it.isNotBlank() }?.let { "[여기까지 줄거리]\n$it" },
            here.takeIf { it.isNotBlank() }?.let { "[지금 장에서 읽은 데까지]\n" + tail(it) },
            talk.takeIf { it.isNotEmpty() }?.let { all ->
                "[앞서 나눈 질문과 답]\n" + all.takeLast(TURNS).joinToString("\n\n") { "질문: ${it.question}\n답: ${it.answer}" }
            },
            "[새 질문]\n$question",
        ).joinToString("\n\n"),
    )

    /** Whether only the end of this chapter text is sent: the story must then tell its beginning. */
    fun isCut(here: String, max: Int = ChapterText.PIECE): Boolean = here.length > max + max / 5

    /**
     * Whether a story told when [told] characters of the chapter had been read still serves at
     * [now] characters: what it does not tell must all be in the text that is sent.
     */
    fun reaches(told: Int, now: Int, max: Int = ChapterText.PIECE): Boolean = now <= max + max / 5 || now - told <= max - max / 5

    /**
     * The end of a very long chapter text, about [max] characters from a paragraph's start: what
     * came before it is in the story.
     */
    fun tail(text: String, max: Int = ChapterText.PIECE): String {
        if (!isCut(text, max)) return text
        var from = text.length - max
        val line = text.indexOf('\n', from - 1)
        if (line >= 0 && line + 1 - from <= max / 5) from = line + 1
        else if (text[from].isLowSurrogate()) from++
        return text.substring(from)
    }

    /** The answer to show; throws [ChapterSummarizer.Failed] with the reason when there is none. */
    fun answer(r: AiReply): String = when {
        r.end == AiEnd.REFUSED -> throw ChapterSummarizer.Failed("이 질문에는 답해 주지 않았습니다", refused = true)
        r.text.isNotBlank() -> r.text
        r.end == AiEnd.CUT -> throw ChapterSummarizer.Failed("답이 끝나기 전에 잘렸습니다")
        else -> throw ChapterSummarizer.Failed("빈 답이 왔습니다")
    }
}
