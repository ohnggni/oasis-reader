package com.oasisreader.app.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.oasisreader.app.ui.OgMenu
import com.oasisreader.app.ui.PanelDropdown
import com.oasisreader.app.ui.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private fun open(c: Context, url: String) {
    runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** 설정 › 읽기 › AI 연결: the service, its key and model, a free connection test, and its tokens this month. */
@Composable
fun AiSetupDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var service by remember { mutableStateOf(AiPrefs.service(ctx) ?: AiService.OPENAI) }
    var key by remember { mutableStateOf(AiPrefs.key(ctx, service).orEmpty()) }
    var model by remember { mutableStateOf(AiPrefs.model(ctx, service)) }
    var url by remember { mutableStateOf(AiPrefs.customUrl(ctx)) }
    var kept by remember { mutableStateOf(AiPrefs.key(ctx, service) != null) }
    var models by remember { mutableStateOf(emptyList<String>()) }
    var menu by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var test by remember { mutableStateOf<Job?>(null) }
    val used = remember(service) { AiPrefs.tokensThisMonth(ctx, service) }

    val ready = key.isNotBlank() && (service != AiService.CUSTOM || url.isNotBlank())

    /** What was asked about changed: an answer on its way, the list and the status are stale. */
    fun stale() {
        test?.cancel(); test = null
        models = emptyList(); menu = false; status = null
    }

    fun load(thenOpen: Boolean) {
        if (!ready) return
        test?.cancel()
        val asked = AiConfig(service, key.trim(), model.trim(), url.trim())
        status = "확인하는 중…"
        test = scope.launch {
            try {
                val list = AiClient.models(asked)
                models = list
                if (list.isEmpty()) status = "모델 목록이 없습니다"
                else {
                    status = "✅ 연결됐습니다 · 모델 ${list.size}개"
                    if (model.isBlank()) model = AiProtocol.recommended(asked.service, list) ?: list.first()
                    menu = thenOpen
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                models = emptyList()
                status = if (e is AiHttpError && e.status == 404) "모델 목록이 없습니다"
                else "⚠️ " + AiClient.reason(asked.service, e)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("AI 연결") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("서비스", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.width(12.dp))
                    PanelDropdown(service.label, AiService.entries.map { it.label }, { i ->
                        val s = AiService.entries[i]
                        if (s != service) {
                            stale()
                            service = s
                            val k = AiPrefs.key(ctx, s)
                            key = k.orEmpty(); kept = k != null
                            model = AiPrefs.model(ctx, s)
                        }
                    })
                }
                OutlinedTextField(
                    value = key, onValueChange = { key = it.trim(); stale() },
                    label = { Text("키") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = model, onValueChange = { model = it },
                    label = { Text("모델") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),   // no autocorrect on a model name
                    trailingIcon = {
                        Box {
                            IconButton(
                                enabled = ready,
                                onClick = { if (models.isEmpty()) load(thenOpen = true) else menu = true },
                                modifier = Modifier.semantics { contentDescription = "모델 목록" },
                            ) { Text("▾") }
                            OgMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                val suggested = AiProtocol.recommended(service, models)
                                models.forEach { m ->
                                    DropdownMenuItem(
                                        text = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(m, Modifier.weight(1f, fill = false))
                                                if (m == suggested) Text(
                                                    "추천", style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.padding(start = 8.dp),
                                                )
                                            }
                                        },
                                        onClick = { model = m; menu = false },
                                    )
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (service == AiService.CUSTOM) OutlinedTextField(
                    value = url, onValueChange = { url = it.trim(); stale() },
                    label = { Text("주소") }, placeholder = { Text("https://…/v1") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("책 내용 일부가 이 서비스로 보내져요.", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = ready, onClick = { load(thenOpen = false) }) { Text("연결 시험") }
                    TextButton(enabled = kept, onClick = {
                        stale()
                        AiPrefs.forgetKey(ctx, service)
                        key = ""; kept = false
                        status = "키를 지웠습니다"
                    }) { Text("지우기") }
                }
                status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                HorizontalDivider(thickness = 0.5.dp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("이번 달 ${"%,d".format(used)}토큰", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    service.usageUrl?.let { page -> TextButton(onClick = { open(ctx, page) }) { Text("사용량 페이지") } }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = ready, onClick = {
                AiPrefs.save(ctx, AiConfig(service, key, model, url))
                onDismiss()
            }) { Text("저장") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}
