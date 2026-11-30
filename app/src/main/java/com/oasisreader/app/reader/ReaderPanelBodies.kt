package com.oasisreader.app.reader

import android.webkit.WebView
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oasisreader.app.data.FontManager
import com.oasisreader.app.data.FontOption

/** The ☀ 화면 panel: brightness, page colours, screen-on and bar auto-hide, volume keys. */
@Composable
internal fun ColumnScope.ScreenPanelBody(
    brightness: Float, onBrightness: (Float) -> Unit,
    theme: ReaderTheme, onTheme: (ReaderTheme) -> Unit,
    keepOn: Boolean, onKeepOn: (Boolean) -> Unit,
    autoHide: Boolean, onAutoHide: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    BrightnessPanel(value = brightness, onChange = onBrightness)
    ThemeRow(theme, onTheme)
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        com.oasisreader.app.ui.PanelSwitch("화면 켜짐 유지", null, keepOn, onKeepOn, Modifier.weight(1f))
        com.oasisreader.app.ui.PanelSwitch("바 자동 숨김", null, autoHide, onAutoHide, Modifier.weight(1f))
    }
    // 🔊 볼륨 버튼으로 쪽 넘기기 (the same setting as in 설정, easier to find here)
    var volKeys by remember { mutableStateOf(com.oasisreader.app.ui.PageKeys.volumeKeys(context)) }
    com.oasisreader.app.ui.PanelSwitch("🔊 볼륨 버튼으로 쪽 넘기기", null, volKeys, { volKeys = it; com.oasisreader.app.ui.PageKeys.setVolumeKeys(context, it) })
}

/** The 가 글자 panel: font, weight, size, line height, the book's own design. */
@Composable
internal fun ColumnScope.TextPanelBody(
    prefs: ReaderPrefs, fonts: FontManager, webView: () -> WebView?,
    fontId: String, fontBusy: String?, fontProgress: Float,
    onPickFont: (FontOption) -> Unit, onAddFont: () -> Unit, onRemoveFont: (FontOption) -> Unit,
    weight: Int, onWeight: (Int) -> Unit,
    fontPx: Int, onFontPx: (Int) -> Unit,
    lineHeight: Int, onLineHeight: (Int) -> Unit,
    publisherStyle: Boolean, onPublisherStyle: (Boolean) -> Unit,
    liftHeads: Boolean, onLiftHeads: (Boolean) -> Unit,
    onReload: () -> Unit, onSaveDefaults: () -> Unit, onReset: () -> Unit,
) {
    FontPanel(
        fonts = fonts,
        selectedId = fontId,
        busyId = fontBusy,
        progress = fontProgress,
        onPick = onPickFont,
        onAdd = onAddFont,
        onRemove = onRemoveFont,
    )
    SizePanel(
        weight = weight,
        onWeight = { w ->
            onWeight(w); prefs.weight = w
            webView()?.evaluateJavascript("Reader.setWeight($w)", null)
        },
        value = fontPx,
        onChange = { v ->
            if (v != fontPx) {
                onFontPx(v); prefs.fontPx = v
                webView()?.evaluateJavascript("Reader.setFont($v)", null)
            }
        },
        lineHeight = lineHeight,
        onLineHeight = { lh ->
            onLineHeight(lh); prefs.lineHeight = lh
            webView()?.evaluateJavascript("Reader.setLineHeight(${lh / 10f})", null)
        },
    )
    com.oasisreader.app.ui.PanelSwitch("책 디자인 사용 (제목·문단 모양)", null, publisherStyle, {
        onPublisherStyle(it); prefs.publisherStyle = it; onReload()
    })
    com.oasisreader.app.ui.PanelSwitch("작은 소제목 키우기", null, liftHeads, {
        onLiftHeads(it); prefs.liftHeads = it; onReload()
    })
    com.oasisreader.app.ui.BookSettingsRow(prefs.hasOwn, onSaveDefaults, onReset)
}

/** The ▤ 쪽 panel: view mode, spreads, page turn, margins, what the bars show. */
@Composable
internal fun ColumnScope.PagePanelBody(
    prefs: ReaderPrefs, webView: () -> WebView?,
    mode: ReaderMode, onMode: (ReaderMode) -> Unit,
    spreadMode: Int, onSpreadMode: (Int) -> Unit,
    turnStyle: com.oasisreader.app.ui.TurnStyle, turnSpeed: com.oasisreader.app.ui.TurnSpeed,
    onTurnStyle: (com.oasisreader.app.ui.TurnStyle) -> Unit, onTurnSpeed: (com.oasisreader.app.ui.TurnSpeed) -> Unit,
    mTop: Int, mBottom: Int, mLeft: Int, mRight: Int, onMargins: (Int, Int, Int, Int) -> Unit,
    readingChrome: ReadingChrome, onChrome: (ReadingChrome) -> Unit,
    onSaveDefaults: () -> Unit, onReset: () -> Unit,
) {
    com.oasisreader.app.ui.PanelChoice("보기", listOf("책처럼 넘기기", "스크롤"), if (mode == ReaderMode.PAGE) 0 else 1) { i ->
        onMode(if (i == 0) ReaderMode.PAGE else ReaderMode.SCROLL)
    }
    if (mode == ReaderMode.PAGE) com.oasisreader.app.ui.PanelChoice("두 쪽 보기", SPREAD_LABELS, spreadMode) { i ->
        onSpreadMode(i); prefs.spreadMode = i
    }
    if (mode == ReaderMode.PAGE) com.oasisreader.app.ui.TurnStylePicker(
        current = turnStyle, speed = turnSpeed,
        onPick = { st ->
            onTurnStyle(st); prefs.turnStyle = st
            webView()?.evaluateJavascript("Reader.setTurn('${st.id}')", null)
        },
        onSpeed = { sp -> onTurnSpeed(sp); prefs.turnSpeed = sp },
    )
    MarginPanel(
        top = mTop, bottom = mBottom, left = mLeft, right = mRight,
        onChange = { t, b, l, r ->
            onMargins(t, b, l, r)
            prefs.marginTop = t; prefs.marginBottom = b; prefs.marginLeft = l; prefs.marginRight = r
        },
    )
    ChromeSwitches(readingChrome, onChange = onChrome)
    com.oasisreader.app.ui.BookSettingsRow(prefs.hasOwn, onSaveDefaults, onReset)
}

/** The ☰ panel: the grid of places to go and things to do with this book. */
@Composable
internal fun ColumnScope.NavPanelBody(
    hasBook: Boolean, aloud: Boolean, bookmarkCount: Int, finished: Boolean, canOrigin: Boolean, canAi: Boolean,
    onSummary: () -> Unit, onStory: () -> Unit, onAsk: () -> Unit,
    translating: Boolean, onTranslate: () -> Unit,
    ahead: Boolean, onAhead: () -> Unit, onAgain: () -> Unit,
    langLabel: String, onLang: () -> Unit,
    answerLabel: String = "", onAnswerLang: () -> Unit = {},
    reopenAi: Int = 0,   // 110: changed after the language is picked — ✨ AI's menu opens again (to turn it on)
    onToc: () -> Unit, onSearch: () -> Unit, onAloud: () -> Unit, onMarks: () -> Unit, onHighlights: () -> Unit,
    onExport: () -> Unit, onFinished: (Boolean) -> Unit, onNext: () -> Unit, onFolder: () -> Unit,
) {
    fun T(e: String, l: String, f: () -> Unit) = com.oasisreader.app.ui.PanelTile(e, l, f)
    var aiMenu by remember { mutableStateOf(false) }
    // only a change while the panel is open reopens it, not the value it is opened with
    var reopened by remember { androidx.compose.runtime.mutableIntStateOf(reopenAi) }
    androidx.compose.runtime.LaunchedEffect(reopenAi) {
        if (reopenAi != reopened) { reopened = reopenAi; aiMenu = true }
    }
    com.oasisreader.app.ui.PanelGrid(buildList {
        if (hasBook) add(T("📑", "목차", onToc))
        if (hasBook) add(T("🔍", "검색", onSearch))
        if (hasBook) add(T("🔊", if (aloud) "읽기 끝" else "소리 읽기", onAloud))
        add(T("🔖", if (bookmarkCount == 0) "책갈피" else "책갈피 $bookmarkCount", onMarks))
        add(T("🖍️", "하이라이트", onHighlights))
        add(T("📝", "내보내기", onExport))
        add(T(if (finished) "↩️" else "✅", if (finished) "읽음 취소" else "다 읽음") { onFinished(finished) })
        add(T("⏭️", "다음 권", onNext))
        if (canOrigin) add(T("📂", "있던 폴더", onFolder))
        // ✨ AI/번역: only with a key saved, on an EPUB or text book
        if (canAi) add(
            com.oasisreader.app.ui.PanelTile(
                "✨", "AI/번역",
                menu = {
                    com.oasisreader.app.ui.OgMenu(expanded = aiMenu, onDismissRequest = { aiMenu = false }) {
                        // AI: the language the answers are written in, first
                        androidx.compose.material3.DropdownMenuItem(
                            text = { com.oasisreader.app.ui.Text("🔤 답 언어 · $answerLabel") },
                            onClick = { aiMenu = false; onAnswerLang() },
                        )
                        for ((label, open) in listOf("이 장 요약" to onSummary, "여기까지 줄거리" to onStory, "묻기" to onAsk)) {
                            androidx.compose.material3.DropdownMenuItem(
                                text = { com.oasisreader.app.ui.Text(label) },
                                onClick = { aiMenu = false; open() },
                            )
                        }
                        // 110 번역해서 읽기 (this book) — apart from the AI answers above
                        androidx.compose.material3.HorizontalDivider()
                        // the language first: what it is translated into is chosen before it is turned on
                        androidx.compose.material3.DropdownMenuItem(
                            text = { com.oasisreader.app.ui.Text("🔤 번역 언어 · $langLabel") },
                            onClick = { aiMenu = false; onLang() },
                        )
                        androidx.compose.material3.DropdownMenuItem(
                            text = { com.oasisreader.app.ui.Text("🌏 번역해서 읽기") },
                            trailingIcon = { androidx.compose.material3.Switch(checked = translating, onCheckedChange = null) },
                            onClick = { aiMenu = false; onTranslate() },
                        )
                        if (translating) {
                            androidx.compose.material3.DropdownMenuItem(
                                text = { com.oasisreader.app.ui.Text("⏭ 다음 장 미리 번역") },
                                trailingIcon = { androidx.compose.material3.Switch(checked = ahead, onCheckedChange = null) },
                                onClick = { onAhead() },
                            )
                            androidx.compose.material3.DropdownMenuItem(
                                text = { com.oasisreader.app.ui.Text("🔁 이 장 다시 번역") },
                                onClick = { aiMenu = false; onAgain() },
                            )
                        }
                    }
                },
                onClick = { aiMenu = true },
            ),
        )
    })
}
