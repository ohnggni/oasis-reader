package com.oasisreader.app.ai

/** The words and the order of requests of 이 장 요약. No Android and no network: [ask] does that. */
object ChapterSummarizer {
    /** An answer that cannot be shown; the message is the short Korean reason. */
    class Failed(message: String) : Exception(message)

    private const val RULES =
        "한국어로, 주어진 글의 내용만 요약합니다. 이 뒤에 이어질 내용을 짐작하거나 덧붙이지 않습니다. " +
            "3~6문장으로, 등장인물과 사건을 중심으로 씁니다. 머리말이나 인사말 없이 요약만 씁니다."

    fun whole(text: String) = AiPrompt("책의 한 장을 요약합니다. $RULES", text)

    fun piece(text: String, number: Int, total: Int) =
        AiPrompt("책의 한 장을 ${total}조각으로 나눈 것 가운데 ${number}번째 조각을 요약합니다. $RULES", text)

    fun combine(parts: List<String>) = AiPrompt(
        "책의 한 장을 차례대로 나눠 요약한 글들을 하나의 요약으로 합칩니다. $RULES",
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
    ): String {
        val pieces = ChapterText.split(text)
        if (pieces.size == 1) return answer(ask(whole(pieces[0])))
        val total = pieces.size + 1
        val parts = pieces.mapIndexed { i, p ->
            progress(i + 1, total)
            answer(ask(piece(p, i + 1, pieces.size)))
        }
        progress(total, total)
        return answer(ask(combine(parts)))
    }

    private fun answer(r: AiReply): String = when {
        r.end == AiEnd.REFUSED -> throw Failed("이 내용은 요약해 주지 않았습니다")
        r.text.isNotBlank() -> r.text
        r.end == AiEnd.CUT -> throw Failed("답이 끝나기 전에 잘렸습니다")
        else -> throw Failed("빈 답이 왔습니다")
    }
}
