package com.oasisreader.app.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oasisreader.app.ui.Text

/**
 * ✨ AI's answer in a card at the bottom, like Aa's (90): the page above is not dimmed. Back
 * closes it, and so does a tap on the page when nothing would be lost ([ReaderAi.tapOutside]).
 */
@Composable
internal fun BoxScope.ReaderAiCard(ai: ReaderAi, barColor: Color, chrome: Color) {
    val card = ai.card ?: return
    BackHandler { ai.close() }
    Box(Modifier.fillMaxSize().swallowTouch { ai.tapOutside() })
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = barColor.copy(alpha = if (com.oasisreader.app.ui.theme.ThemeMode.eink) 1f else 0.96f), contentColor = chrome,
        border = com.oasisreader.app.ui.theme.einkBorder(), shadowElevation = 6.dp,
        modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(10.dp).fillMaxWidth(),
    ) {
        Column(
            Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.5f).dp)
                .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    card.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { ai.close() }, modifier = Modifier.semantics { contentDescription = "닫기" }) {
                    Text("✕", color = chrome)
                }
            }
            if (card.kind == ReaderAi.Kind.ASK) AskBody(ai, card, chrome)
            else AnswerBody(ai, card)
        }
    }
}

/** 이 장 요약 and 여기까지 줄거리: one answer with 복사 · 다시. */
@Composable
private fun ColumnScope.AnswerBody(ai: ReaderAi, card: ReaderAi.Card) {
    val context = LocalContext.current
    if (card.busy) return Making(ai, card)
    card.toMake?.let { AskToMake(ai, it) }
    card.error?.let { Problem(it) }
    card.text?.let {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(end = 10.dp)) {
            // the text to read: full strength, not the bars' muted colour
            Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            card.note?.let { n -> Note(n) }
        }
    }
    if (card.toMake == null) Row(Modifier.fillMaxWidth().padding(end = 6.dp), horizontalArrangement = Arrangement.End) {
        card.text?.let { t -> TextButton(onClick = { copyToClipboard(context, t) }) { Text("복사") } }
        TextButton(onClick = { ai.again() }) { Text("다시") }
    }
}

/** 묻기: the answers pile up above the question field. */
@Composable
private fun ColumnScope.AskBody(ai: ReaderAi, card: ReaderAi.Card, chrome: Color) {
    val focus = LocalFocusManager.current
    val scroll = rememberScrollState()
    // the newest is at the bottom: follow it as it comes (and when the keyboard takes room)
    LaunchedEffect(scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    if (card.talk.isNotEmpty() || card.asking != null) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(scroll).padding(end = 10.dp)) {
            card.talk.forEach { turn ->
                Question(turn.question, chrome)
                Text(turn.answer, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            }
            card.note?.let { Note(it) }
            card.asking?.let { Question(it, chrome) }
        }
    }
    if (card.busy) Making(ai, card)
    card.toMake?.let { AskToMake(ai, it) }
    card.error?.let { Problem(it) }
    val send = { focus.clearFocus(); ai.send() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = ai.draft, onValueChange = { ai.draft = it }, enabled = !card.busy, singleLine = true,
            placeholder = { Text("질문") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }),
            modifier = Modifier.weight(1f).padding(top = 6.dp),
        )
        TextButton(onClick = send, enabled = !card.busy && ai.draft.isNotBlank()) { Text("보내기") }
    }
}

@Composable
private fun Question(text: String, color: Color) = Text(
    text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = color,
    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
)

@Composable
private fun Making(ai: ReaderAi, card: ReaderAi.Card) {
    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(
            // 묻기 shows a count only while it makes chapter summaries
            (if (card.kind == ReaderAi.Kind.ASK && card.step == null) "답하는 중…" else "요약 중…") +
                (card.step?.let { " $it" } ?: ""),
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { ai.cancel() }) { Text("취소") }
    }
}

@Composable
private fun AskToMake(ai: ReaderAi, count: Int) {
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("앞 장 요약 ${count}개를 새로 만들어요", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        TextButton(onClick = { ai.make() }) { Text("만들기") }
    }
}

@Composable
private fun Problem(reason: String) = Text(
    "⚠️ $reason", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 10.dp, bottom = 6.dp),
)

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
