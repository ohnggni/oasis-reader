package com.oasisreader.app

import com.oasisreader.app.ai.AiEnd
import com.oasisreader.app.ai.AiReply
import com.oasisreader.app.ai.BookQuestion
import com.oasisreader.app.ai.ChapterSummarizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookQuestionTest {
    @Test fun theQuestionGoesWithTheStoryTheTextAndTheTalk() {
        val p = BookQuestion.prompt("줄거리", "본문", listOf(BookQuestion.Turn("누구?", "철수.")), "어디?")
        assertEquals(
            "[여기까지 줄거리]\n줄거리\n\n[지금 장에서 읽은 데까지]\n본문\n\n[앞서 나눈 질문과 답]\n질문: 누구?\n답: 철수.\n\n[새 질문]\n어디?",
            p.user,
        )
        for (word in listOf("한국어", "근거해서만", "읽은 데까지는 안 나와요", "짐작", "짧게")) assertTrue(word, word in p.system)
        assertTrue("알고 있는 다른 내용을 쓰지 않고" in p.system)
    }

    @Test fun whatIsNotThereIsNotSent() {
        assertEquals("[새 질문]\n왜?", BookQuestion.prompt("", "", emptyList(), "왜?").user)
        assertEquals("[지금 장에서 읽은 데까지]\n첫 장\n\n[새 질문]\n왜?", BookQuestion.prompt("", "첫 장", emptyList(), "왜?").user)
    }

    @Test fun onlyTheLastSixTurnsGoAlong() {
        val talk = (1..9).map { BookQuestion.Turn("q$it", "a$it") }
        val user = BookQuestion.prompt("", "", talk, "새것").user
        assertTrue("q3" !in user)
        for (i in 4..9) assertTrue("q$i" in user && "a$i" in user)
        assertTrue(user.indexOf("q4") < user.indexOf("q9"))
    }

    @Test fun aVeryLongChapterSendsItsEnd() {
        val usual = "가".repeat(120)
        assertEquals(usual, BookQuestion.tail(usual, max = 100))
        val lines = (1..30).joinToString("\n") { "$it".padEnd(9, '.') }
        val end = BookQuestion.tail(lines, max = 100)
        assertTrue(lines.endsWith(end))
        assertTrue(end.length in 80..100)
        assertEquals(9, end.substringBefore('\n').length)   // starts with a whole paragraph
        val one = "가".repeat(500)
        assertEquals(100, BookQuestion.tail(one, max = 100).length)
        val emoji = "😀".repeat(100)
        assertEquals(98, BookQuestion.tail(emoji, max = 99).length)   // not half a character
    }

    @Test fun nothingReadIsLeftBetweenTheStoryAndTheTextSent() {
        assertTrue(!BookQuestion.isCut("가".repeat(120), max = 100))
        assertTrue(BookQuestion.isCut("가".repeat(121), max = 100))
        assertTrue(BookQuestion.reaches(told = 0, now = 120, max = 100))   // sent whole
        assertTrue(BookQuestion.reaches(told = 300, now = 380, max = 100))
        assertTrue(!BookQuestion.reaches(told = 300, now = 381, max = 100))
        // whatever is sent starts at or before where a story that reaches ends
        val text = (1..60).joinToString("\n") { "$it".padEnd(9, '.') }
        for (told in 0..text.length step 7) {
            if (BookQuestion.reaches(told, text.length, max = 100)) assertTrue(text.length - BookQuestion.tail(text, max = 100).length <= told)
        }
    }

    @Test fun answersThatCannotBeShown() {
        fun why(r: AiReply) = try {
            BookQuestion.answer(r)
        } catch (e: ChapterSummarizer.Failed) {
            e.message
        }
        assertEquals("답", why(AiReply("답", 1, 1, AiEnd.DONE)))
        assertEquals("이 질문에는 답해 주지 않았습니다", why(AiReply("일부", 1, 1, AiEnd.REFUSED)))
        assertEquals("답이 끝나기 전에 잘렸습니다", why(AiReply("", 1, 1, AiEnd.CUT)))
        assertEquals("빈 답이 왔습니다", why(AiReply("", 1, 1, AiEnd.DONE)))
    }
}
