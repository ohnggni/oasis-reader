package com.oasisreader.app.remote

import android.content.Context
import com.oasisreader.app.data.Server
import com.oasisreader.app.data.OpdsClient
import com.oasisreader.app.data.RemoteAddress
import com.oasisreader.app.data.BookMeta
import com.oasisreader.app.data.Sidecar
import com.oasisreader.app.data.Sidecars
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream

/** One entry of a file-server folder. [path] is absolute in that server's own namespace. */
data class RemoteFile(val name: String, val path: String, val isDir: Boolean, val size: Long = -1, val mtime: Long = 0) {
    val isBook get() = !isDir && Remote.isBookName(name)
}

/**
 * A file server (TODO 29): WebDAV · SFTP · SMB · FTP/FTPS. Blocking calls — run them on
 * Dispatchers.IO. One instance = one connection; close it when done.
 */
interface RemoteFs : Closeable {
    /** The folder the server address points at (where browsing starts). */
    val root: String

    fun list(path: String): List<RemoteFile>

    /**
     * Receives [path] into [part], going on from part.length() (a broken download resumes).
     * Returns false when [stop] said so (the part stays).
     */
    fun download(path: String, part: File, onProgress: (Long, Long) -> Unit, stop: () -> Boolean): Boolean

    /**
     * Reads [path] from byte [offset] (오디오북 스트리밍, metadata.json, 장 표시). [RemoteRead.total] is the
     * whole file's size (-1 when unknown). Closing the read frees what it holds (not the connection).
     */
    fun openRead(path: String, offset: Long): RemoteRead
}

/** An open read of a file-server file, from [start]. */
class RemoteRead(val input: InputStream, val total: Long, val start: Long, private val onClose: () -> Unit = {}) : Closeable {
    override fun close() { try { input.close() } finally { onClose() } }

    /** Up to [max] bytes (the rest of the file when smaller). */
    fun readUpTo(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (out.size() < max) {
            val n = input.read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}

/** "scheme://host:port/path" (the path may hold Korean letters and spaces as they are). */
data class Addr(val scheme: String, val host: String, val port: Int, val path: String) {
    companion object {
        fun parse(url: String, defaultPort: Int): Addr {
            val s = url.trim()
            val i = s.indexOf("://")
            val scheme = if (i > 0) s.substring(0, i).lowercase() else ""
            val rest = if (i > 0) s.substring(i + 3) else s
            val slash = rest.indexOf('/')
            val hostPort = if (slash < 0) rest else rest.substring(0, slash)
            val path = Remote.norm(if (slash < 0) "/" else rest.substring(slash))
            val c = hostPort.lastIndexOf(':')
            val (host, port) = if (c > 0 && hostPort.substring(c + 1).all { it.isDigit() } && c < hostPort.length - 1)
                hostPort.substring(0, c) to hostPort.substring(c + 1).toInt()
            else hostPort to defaultPort
            if (host.isBlank()) throw IOException("서버 주소가 비어 있습니다")
            return Addr(scheme, host, port, path)
        }
    }
}

object Remote {
    const val WEBDAV = RemoteAddress.WEBDAV
    const val SFTP = RemoteAddress.SFTP
    const val SMB = RemoteAddress.SMB
    const val FTP = RemoteAddress.FTP
    const val FTPS = RemoteAddress.FTPS
    val ALL = listOf(WEBDAV, SFTP, SMB, FTPS, FTP)

    private val BOOK_EXT = setOf("epub", "txt", "pdf", "cbz", "zip")
    fun isBookName(name: String) = name.substringAfterLast('.', "").lowercase() in BOOK_EXT

    // 소장 오디오북 (TODO 30): a folder holding these is one audiobook
    val AUDIO_EXT = setOf("mp3", "m4a", "m4b", "aac", "ogg", "oga", "opus", "flac", "wav")
    fun isAudioName(name: String) = !name.startsWith("._") && name.substringAfterLast('.', "").lowercase() in AUDIO_EXT

    fun label(proto: String) = RemoteAddress.label(proto)

    /** Address examples for the settings screen. */
    fun example(proto: String) = when (proto) {
        WEBDAV -> "https://nas.example.com/webdav/책"
        SFTP -> "sftp://nas.example.com:22/home/me/books"
        SMB -> "smb://192.168.0.10/공유폴더/책"
        FTPS -> "ftps://nas.example.com:21/books"
        else -> "ftp://192.168.0.10:21/books"
    }

    // paths and remote:// links: data.RemoteAddress
    fun norm(p: String): String = RemoteAddress.norm(p)
    fun parent(p: String): String = norm(p).substringBeforeLast('/', "").ifEmpty { "/" }
    fun child(dir: String, name: String): String = norm("$dir/$name")
    fun nameOf(p: String): String = RemoteAddress.nameOf(p)
    fun url(serverId: String, path: String) = RemoteAddress.url(serverId, path)
    fun isUrl(u: String?) = RemoteAddress.isUrl(u)
    fun parseUrl(u: String): Pair<String, String>? = RemoteAddress.parseUrl(u)

    fun open(context: Context, server: Server): RemoteFs = when (server.proto) {
        WEBDAV -> WebDavFs(server)
        SFTP -> SftpFs(context.applicationContext, server)
        SMB -> SmbFs(server)
        FTP -> FtpFs(server, tls = false)
        FTPS -> FtpFs(server, tls = true)
        else -> throw IOException("파일 서버가 아닙니다")
    }

    /** Lists a folder: a fresh connection, closed afterwards. */
    fun list(context: Context, server: Server, path: String): List<RemoteFile> =
        open(context, server).use { it.list(path) }

    /** Every book under [dir] (sub folders too when [deep]), up to [max]. [onFolder] gets each folder's whole listing. */
    fun walk(
        fs: RemoteFs, dir: String, deep: Boolean, max: Int = 2000, stop: () -> Boolean = { false },
        onFolder: (List<RemoteFile>) -> Unit = {},
    ): List<RemoteFile> {
        val out = ArrayList<RemoteFile>()
        fun go(d: String, depth: Int) {
            if (out.size >= max || stop()) return
            val items = fs.list(d)
            onFolder(items)
            items.filter { it.isBook }.forEach { if (out.size < max) out += it }
            if (deep && depth < 12) items.filter { it.isDir }.forEach { go(it.path, depth + 1) }
        }
        go(dir, 0)
        return out
    }

    /**
     * 109: the metadata file and picture beside each of [books], all in the folder [listing]
     * lists — book path → paths. Json files are opened only to look for "file_name".
     */
    fun sidecars(fs: RemoteFs, listing: List<RemoteFile>, books: List<RemoteFile>): Map<String, Sidecar> {
        val files = listing.filter { !it.isDir && !it.name.startsWith(".") }.associateBy { it.name }
        val found = Sidecars.match(books.map { it.name }, files.keys.toList()) { name ->
            val f = files.getValue(name)
            if (f.size > Sidecars.MAX_JSON) null else runCatching {
                fs.openRead(f.path, 0).use { r -> Sidecars.readAtMost(r.input, Sidecars.MAX_JSON) }
                    ?.let { BookMeta.parse(it.toString(Charsets.UTF_8))?.fileName }
            }.getOrNull()
        }
        return books.mapNotNull { b ->
            found[b.name]?.let { s -> b.path to Sidecar(s.json?.let { files[it]?.path }, s.image?.let { files[it]?.path }) }
        }.toMap()
    }

    /** Throws when the book is too big or the phone has no room for it (and a copy of it). */
    internal fun checkRoom(part: File, total: Long, start: Long) {
        if (total > OpdsClient.MAX_BOOK_BYTES) throw IOException("파일이 너무 큽니다 (${total / 1048576} MB)")
        val free = part.absoluteFile.parentFile?.usableSpace ?: Long.MAX_VALUE
        if (total > 0 && free < (total - start) * 2 + 200L * 1024 * 1024)
            throw IOException("폰 저장공간이 부족합니다 (약 ${(total * 2) / 1048576} MB 필요, ${free / 1048576} MB 남음)")
    }

    /** Copies [input] to the end of [part] (it already holds [start] bytes). */
    internal fun copyResume(input: InputStream, part: File, start: Long, total: Long, onProgress: (Long, Long) -> Unit, stop: () -> Boolean): Boolean {
        checkRoom(part, total, start)
        var done = start
        var sinceCheck = 0L
        java.io.FileOutputStream(part, start > 0).use { out ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                done += n; sinceCheck += n
                if (done > OpdsClient.MAX_BOOK_BYTES) throw IOException("파일이 너무 큽니다")
                onProgress(done, total)
                if (sinceCheck >= 512 * 1024) { sinceCheck = 0; if (stop()) return false }
            }
        }
        if (total > 0 && done < total) throw IOException("연결이 끊겼습니다")
        return true
    }
}
