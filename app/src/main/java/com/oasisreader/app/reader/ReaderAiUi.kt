package com.oasisreader.app.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oasisreader.app.ui.Text

/**
 * ✨ AI's answer in a card at the bottom, like Aa's (90): the page above is not dimmed. A tap on the
 * page or back closes it — except while it is being made, so a stray tap does not throw away a
 * request (✕ and 취소 do that).
 */
@Composable
internal fun BoxScope.ReaderAiCard(ai: ReaderAi, barColor: Color, chrome: Color) {
    val card = ai.card ?: return
    val context = LocalContext.current
    BackHandler { ai.close() }
    Box(Modifier.fillMaxSize().swallowTouch { if (ai.card?.busy != true) ai.close() })
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = barColor.copy(alpha = if (com.oasisreader.app.ui.theme.ThemeMode.eink) 1f else 0.96f), contentColor = chrome,
        border = com.oasisreader.app.ui.theme.einkBorder(), shadowElevation = 6.dp,
        modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(10.dp).fillMaxWidth(),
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
            if (card.busy) {
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "요약 중…" + (card.step?.let { " $it" } ?: ""),
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { ai.cancel() }) { Text("취소") }
                }
            } else {
                card.toMake?.let { n ->
                    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "앞 장 요약 ${n}개를 새로 만들어요",
                            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { ai.make() }) { Text("만들기") }
                    }
                }
                card.error?.let {
                    Text(
                        "⚠️ $it", style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(end = 10.dp, bottom = 6.dp),
                    )
                }
                card.text?.let {
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(end = 10.dp)) {
                        // the text to read: full strength, not the bars' muted colour
                        Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        card.note?.let { n -> Text(n, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
                    }
                }
                if (card.toMake == null) Row(Modifier.fillMaxWidth().padding(end = 6.dp), horizontalArrangement = Arrangement.End) {
                    card.text?.let { t -> TextButton(onClick = { copyToClipboard(context, t) }) { Text("복사") } }
                    TextButton(onClick = { ai.again() }) { Text("다시") }
                }
            }
        }
    }
}
