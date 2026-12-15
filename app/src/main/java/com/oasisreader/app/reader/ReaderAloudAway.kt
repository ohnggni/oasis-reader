package com.oasisreader.app.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oasisreader.app.ui.Text
import kotlinx.coroutines.delay

/** 142: the pure parts of the buttons that show when the view was moved away from the sentence being read. */
internal object AloudAway {
    /** 여기부터 starts by itself when the gauge has run for this long. */
    const val GAUGE_MS = 3000

    /** ↩ 읽던 곳 stays this long after 여기부터. */
    const val BACK_MS = 10_000L

    /** The sentence [i] of [items] as [ReaderAloud]'s fromHere finds it again: its text and its place in the chapter. */
    fun matchOf(items: List<String>, i: Int): Pair<String, Float>? =
        items.getOrNull(i)?.let { it to (i.toFloat() / items.size).coerceIn(0f, 1f) }

    /** The gauge runs only while the buttons are shown and not held, and the voice is reading (paused: the buttons wait). */
    fun gaugeRuns(away: Int, hold: Boolean, playing: Boolean): Boolean = away == 1 && !hold && playing
}

/**
 * 142: after the view was moved off the sentence being read — ◔ 여기부터 (a ring runs down 3 s, then the
 * reading goes on from the first sentence on the view; a tap does it at once) and ↩ 읽던 곳 (back to the
 * sentence). After 여기부터, ↩ stays 10 s, in case it was not meant.
 */
@Composable
internal fun AloudAwayButtons(al: ReaderAloud, fill: Color, hold: Boolean, modifier: Modifier = Modifier) {
    val back = al.backMatch
    if (al.away == 0 && back == null) return
    val eink = com.oasisreader.app.ui.theme.ThemeMode.eink
    LaunchedEffect(back) { if (back != null) { delay(AloudAway.BACK_MS); if (al.backMatch === back) al.backMatch = null } }
    val colors = MaterialTheme.colorScheme
    val border = BorderStroke(0.75.dp, colors.outlineVariant.copy(alpha = if (eink) 1f else 0.5f))
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Pill(fill, border, eink, "읽던 곳으로 돌아가기", onClick = { al.goBack() }) {
            Text("↩ 읽던 곳", fontSize = 13.sp, color = colors.onSurface)
        }
        if (al.away != 0) {
            val runs = AloudAway.gaugeRuns(al.away, hold, al.readAloud.playing)
            val progress = remember { Animatable(0f) }
            var left by remember { mutableIntStateOf(AloudAway.GAUGE_MS / 1000) }
            LaunchedEffect(runs) {
                progress.snapTo(0f); left = AloudAway.GAUGE_MS / 1000
                if (!runs) return@LaunchedEffect
                if (eink) {   // no animation on an E-INK screen: 3 · 2 · 1
                    for (n in AloudAway.GAUGE_MS / 1000 downTo 1) { left = n; delay(1000) }
                } else progress.animateTo(1f, tween(AloudAway.GAUGE_MS, easing = LinearEasing))
                al.confirmAway()
            }
            Pill(fill, border, eink, "여기부터 읽기", onClick = { al.confirmAway() }) {
                val ink = colors.primary
                if (eink && runs) Text("$left", fontSize = 14.sp, color = ink)
                else Canvas(Modifier.size(18.dp)) {
                    val w = 2.2.dp.toPx()
                    val box = Size(size.width - w, size.height - w)
                    val tl = Offset(w / 2, w / 2)
                    drawArc(ink.copy(alpha = 0.25f), 0f, 360f, false, tl, box, style = Stroke(w))
                    // the ring empties clockwise from the top while the gauge runs; a full ring when it waits
                    drawArc(ink, -90f, 360f * (1f - progress.value), false, tl, box, style = Stroke(w, cap = StrokeCap.Round))
                }
                Spacer(Modifier.width(6.dp))
                Text("여기부터", fontSize = 13.sp, color = colors.onSurface)
            }
        }
    }
}

@Composable
private fun Pill(fill: Color, border: BorderStroke, eink: Boolean, label: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = fill.copy(alpha = if (eink) 1f else 0.94f),
        border = border,
        shadowElevation = if (eink) 0.dp else 3.dp,
        modifier = Modifier.semantics { contentDescription = label },
    ) {
        Row(Modifier.height(38.dp).clickable(onClick = onClick).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) { content() }
    }
}
