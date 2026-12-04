package com.oasisreader.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import com.oasisreader.app.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.oasisreader.app.data.Kavita
import com.oasisreader.app.data.Server
import com.oasisreader.app.data.ServerSettings
import com.oasisreader.app.data.OpdsClient
import kotlinx.coroutines.launch

/** Add (serverId == null) or edit one OPDS catalog. */
@Composable
fun ServerScreen(serverId: String?, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val context = LocalContext.current
    val settings = remember { ServerSettings(context.applicationContext) }
    val initial = remember {
        settings.get(serverId)
            ?: Server("", if (settings.all().isEmpty()) "내 서버" else "", "", "", "")
    }
    var name by remember { mutableStateOf(initial.name) }
    var url by remember { mutableStateOf(initial.url) }
    var user by remember { mutableStateOf(initial.username) }
    var pass by remember { mutableStateOf(initial.password) }
    var meta by remember { mutableStateOf(initial.metaUrl) }
    var metaDb by remember { mutableStateOf(initial.metaDb) }
    var proto by remember { mutableStateOf(initial.proto) }   // "" = OPDS / audiobooks; else a file server
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun current() = if (proto.isNotEmpty()) Server(
        initial.id, name.trim(), url.trim().trimEnd('/'), user.trim(), pass, "", "general", proto,
    ) else if (metaDb == Kavita.KIND) Server(
        // an OPDS address pasted whole is split: the plain address here, the key with the password
        initial.id, name.trim(), Kavita.baseAddress(url), "", Kavita.keyIn(url) ?: pass.trim(), "", metaDb,
    ) else Server(
        initial.id, name.trim(), url.trim().trimEnd('/'), user.trim(), pass,
        if (metaDb == com.oasisreader.app.data.ServerSettings.AUDIOBOOK) "" else meta.trim().trimEnd('/'), metaDb,
    )
    val remote = proto.isNotEmpty()
    val kavita = !remote && metaDb == Kavita.KIND

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopBar(if (initial.id.isEmpty()) "서버 추가" else "서버 설정", onBack = onDone) {
            if (initial.id.isNotEmpty()) EmojiButton("🗑️", "서버 삭제") { confirmDelete = true }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(20.dp)
                .widthIn(max = 560.dp),
        ) {
            Text(
                if (remote) "파일 서버(WebDAV · SFTP · SMB · FTP)의 폴더를 열어 책을 서재에 담습니다. 비밀번호는 이 폰 안에서만 암호화해서 보관합니다."
                else if (kavita) "Kavita 주소와 Auth Key(웹의 사용자 설정 → Auth Keys / OPDS)입니다. OPDS 주소를 붙여 넣으면 주소와 키로 나눠 넣습니다. 키는 이 폰 안에서만 암호화해서 보관합니다."
                else "OPDS 주소와 로그인(Basic 인증) 계정입니다. 공개 카탈로그면 아이디·비밀번호를 비워두세요. 비밀번호는 이 폰 안에서만 암호화해서 보관합니다.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = name, onValueChange = { name = it },
                label = { Text("이름 (예: 집 서버)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            // what this entry opens: a book catalog (general / adult DB of bookoasis) or bookoasis audiobooks
            val audio = !remote && metaDb == com.oasisreader.app.data.ServerSettings.AUDIOBOOK
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.horizontalScroll(rememberScrollState())) {
                Text("종류", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 12.dp))
                listOf("general" to "일반", "adult" to "성인", com.oasisreader.app.data.ServerSettings.AUDIOBOOK to "오디오북", Kavita.KIND to "Kavita").forEach { (v, label) ->
                    com.oasisreader.app.ui.OgChip(
                        selected = !remote && metaDb == v,
                        onClick = { metaDb = v; proto = ""; status = null },
                        label = { Text(label) },
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
                com.oasisreader.app.ui.OgChip(
                    selected = remote,
                    onClick = { if (!remote) proto = com.oasisreader.app.remote.Remote.WEBDAV; status = null },
                    label = { Text("🗄️ 파일 서버") },
                )
            }
            if (remote) Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp),
            ) {
                Text("방식", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 12.dp))
                com.oasisreader.app.remote.Remote.ALL.forEach { p ->
                    com.oasisreader.app.ui.OgChip(
                        selected = proto == p,
                        onClick = { proto = p; status = null },
                        label = { Text(com.oasisreader.app.remote.Remote.label(p)) },
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
            }
            if (!kavita) Text(
                if (remote) when (proto) {
                    com.oasisreader.app.remote.Remote.WEBDAV -> "NAS(시놀로지 등)·Nextcloud의 WebDAV 폴더입니다. https:// 주소면 암호화됩니다."
                    com.oasisreader.app.remote.Remote.SFTP -> "SSH로 접속하는 서버입니다(리눅스 서버, 시놀로지 등). 암호화됩니다. 처음 접속한 서버의 키를 기억하고, 키가 바뀌면 접속을 막습니다."
                    com.oasisreader.app.remote.Remote.SMB -> "윈도 공유 폴더·NAS 공유입니다. 보통 집 안 네트워크에서만 됩니다. 주소에 공유 폴더 이름까지 넣으세요. 아이디를 비우면 게스트로, 「작업그룹\\아이디」로 도메인을 줄 수 있습니다."
                    com.oasisreader.app.remote.Remote.FTPS -> "FTP + TLS(명시적 AUTH TLS)입니다. 암호화됩니다. 서버가 TLS를 지원하지 않으면 연결되지 않습니다."
                    else -> "⚠️ 일반 FTP는 아이디·비밀번호와 책이 암호화 없이 오갑니다. 집 안 네트워크에서만 쓰거나 FTPS·SFTP를 쓰세요. 아이디를 비우면 익명으로 접속합니다."
                } else when (metaDb) {
                    com.oasisreader.app.data.ServerSettings.AUDIOBOOK ->
                        "북오아시스의 오디오북 라이브러리입니다. 북오아시스 주소(OPDS 주소를 넣어도 됩니다)와 계정을 넣으세요. 목록에서 바로 듣고, 들은 위치는 북오아시스와 맞춰집니다."
                    "adult" -> "북오아시스 성인 DB 카탈로그입니다 (관리자 계정만 볼 수 있습니다)."
                    else -> "보통의 OPDS 카탈로그입니다. 북오아시스라면 일반 DB 카탈로그입니다."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, start = 4.dp),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = url,
                onValueChange = {
                    // an OPDS address pasted whole: the address here, the key into the key field
                    val key = if (kavita) Kavita.keyIn(it) else null
                    if (key != null) { url = Kavita.baseAddress(it); pass = key } else url = it
                    status = null
                },
                label = { Text(if (remote) "서버 주소 (시작할 폴더까지)" else if (audio) "북오아시스 주소" else if (kavita) "Kavita 주소" else "OPDS 주소") }, singleLine = true,
                placeholder = { Text(if (remote) com.oasisreader.app.remote.Remote.example(proto) else if (kavita) "https://kavita.example.com" else "https://book.example.com/opds") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            val plain = url.trim().startsWith("http://", ignoreCase = true)
            Text(
                if (plain && kavita) "⚠️ http:// 는 암호화되지 않습니다. 집 안 네트워크에서만 쓰세요."
                else if (plain) "⚠️ http:// 는 암호화되지 않습니다. 아이디·비밀번호와 책이 그대로 오가니 집 안 네트워크(예: 192.168.x.x)에서만 쓰세요."
                else if (remote) "예: " + com.oasisreader.app.remote.Remote.example(proto)
                else if (audio) "예: https://book.example.com"
                else if (kavita) "예: https://kavita.example.com"
                else "서버의 OPDS 카탈로그 주소입니다. 보통 서버 주소 뒤에 /opds 를 붙입니다.",
                style = MaterialTheme.typography.bodySmall,
                color = if (plain) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, start = 4.dp),
            )
            if (!kavita) Spacer(Modifier.height(12.dp))
            if (!kavita) OutlinedTextField(
                value = user, onValueChange = { user = it; status = null },
                label = { Text("아이디") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = pass, onValueChange = { pass = it; status = null },
                label = { Text(if (kavita) "Auth Key" else "비밀번호") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            if (!audio && !remote && !kavita) Spacer(Modifier.height(12.dp))
            if (!audio && !remote && !kavita) OutlinedTextField(
                value = meta, onValueChange = { meta = it; status = null },
                label = { Text("메타 API 주소 (선택)") }, singleLine = true,
                placeholder = { Text("https://meta.example.com") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            if (!audio && !remote && !kavita) Text(
                "시리즈 · 표지 · 줄거리로 된 목록용 (선택) · 설정 › 메타 API 안내",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, start = 4.dp),
            )
            // presets of the organized catalog: for a saved server with a meta API, and Kavita
            if (initial.id.isNotEmpty() && !remote && !initial.isRemote && (initial.isAudiobook || initial.isKavita || (!audio && initial.metaUrl.isNotBlank()))) {
                Spacer(Modifier.height(20.dp))
                com.oasisreader.app.meta.PresetSettings(initial, audio = initial.isAudiobook)
            }
            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    enabled = !busy && current().isComplete,
                    onClick = {
                        busy = true; status = "확인하는 중…"
                        scope.launch {
                            status = if (remote) try {
                                val s = current()
                                val (root, list) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    com.oasisreader.app.remote.Remote.open(context, s).use { it.root to it.list(it.root) }
                                }
                                "✅ 연결되었습니다 · $root · 폴더 ${list.count { it.isDir }}개 · 책 ${list.count { it.isBook }}권"
                            } catch (e: Exception) {
                                "⚠️ ${e.message ?: e.javaClass.simpleName}"
                            } else if (kavita) try {
                                val api = com.oasisreader.app.data.KavitaApi(current())
                                val version = api.version()
                                "✅ 연결되었습니다 · Kavita $version · 라이브러리 ${api.libraries().size}개"
                            } catch (e: Exception) {
                                "⚠️ ${e.message ?: e.javaClass.simpleName}"
                            } else if (audio) try {
                                val o = com.oasisreader.app.audio.BookOasisWeb.of(current()).get("/api/media/libraries", mapOf("type" to "audiobook"))
                                val n = (o["libraries"] as? kotlinx.serialization.json.JsonArray)?.size ?: 0
                                "✅ 북오아시스에 로그인했습니다 · 오디오북 카테고리 ${n}개"
                            } catch (e: Exception) {
                                "⚠️ ${e.message ?: e.javaClass.simpleName}"
                            } else try {
                                val feed = OpdsClient(current()).fetch(current().url)
                                val metaLine = if (current().metaUrl.isBlank()) "" else try {
                                    val libs = com.oasisreader.app.data.MetaApi(current()).libraries()
                                    "\n✅ 메타 API (${if (current().metaDb == "adult") "성인" else "일반"} DB) · 라이브러리 ${libs.size}개"
                                } catch (e: Exception) {
                                    "\n⚠️ 메타 API: ${e.message ?: e.javaClass.simpleName}"
                                }
                                "✅ 연결되었습니다 · ${feed.title} (${feed.entries.size}개 항목)$metaLine"
                            } catch (e: Exception) {
                                "⚠️ ${e.message ?: e.javaClass.simpleName}"
                            }
                            busy = false
                        }
                    },
                ) { Text("연결 확인") }
                Spacer(Modifier.width(12.dp))
                Button(
                    enabled = !busy && current().isComplete,
                    onClick = {
                        val s = current()
                        // SFTP: a saved (re-saved) server accepts its key afresh
                        if (s.proto == com.oasisreader.app.remote.Remote.SFTP) runCatching {
                            val a = com.oasisreader.app.remote.Addr.parse(s.url, 22)
                            com.oasisreader.app.remote.KnownHosts(context).forget("${a.host}:${a.port}")
                        }
                        settings.save(s); onDone()
                    },
                ) { Text("저장") }
            }
            status?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }

    if (confirmDelete) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("「${initial.name}」 서버를 지우시겠습니까?") },
            text = { Text("서재에 받아둔 책은 그대로 남습니다.") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { settings.delete(initial.id); confirmDelete = false; onDone() }) {
                    Text("지우기", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmDelete = false }) { Text("취소") } },
        )
    }
}

/** Every catalog, to edit them or add one more. */
@Composable
fun ServerListScreen(onBack: () -> Unit, onEdit: (String?) -> Unit, onOpen: ((String) -> Unit)? = null) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val servers = remember { ServerSettings(context.applicationContext).all() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopBar(if (onOpen != null) "어디서 받으시겠습니까?" else "서버", onBack = onBack) {
            EmojiButton("➕", "서버 추가") { onEdit(null) }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            if (servers.isEmpty()) {
                Text(
                    "등록한 서버가 없습니다. ➕로 추가하세요.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            }
            servers.forEach { s ->
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { if (onOpen != null) onOpen(s.id) else onEdit(s.id) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(if (s.isAudiobook) "🎧" else if (s.isRemote) "🗄️" else "☁️", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            listOfNotNull(
                                when { s.isRemote -> com.oasisreader.app.remote.Remote.label(s.proto); s.isAudiobook -> "🎧 오디오북"; s.isKavita -> "Kavita"; s.metaDb == "adult" -> "성인"; else -> null },
                                s.username.ifBlank { null }, s.url,
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    if (onOpen != null) EmojiButton("⚙️", "서버 설정") { onEdit(s.id) }
                }
                androidx.compose.material3.HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}
