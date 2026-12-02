package com.oasisreader.app.audio

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * Some fragmented m4a files carry protection headers (`pssh` boxes in `moov`) although their sound
 * is not encrypted. The player then treats the sound track as protected content it has no keys
 * for and skips it: the book "plays" in silence with no error (TODO 40, 휴먼카인드).
 *
 * The same file with those boxes renamed to `free` (a box every reader skips) plays normally, so
 * that is what [PlainHeaderDataSource] hands to the player: the first [HEAD] bytes of a file are
 * read up front and the `pssh` boxes inside `moov` are renamed there. When `moov` runs past [HEAD]
 * (its `pssh` boxes sit at its end), the start is read up to the end of `moov`, at most [MAX_HEAD].
 * Nothing else is touched, and a file whose samples really are encrypted still does not play.
 */
object Mp4Headers {
    const val HEAD = 64 * 1024
    const val MAX_HEAD = 8 * 1024 * 1024

    private fun u32(b: ByteArray, p: Int): Long =
        ((b[p].toLong() and 0xff) shl 24) or ((b[p + 1].toLong() and 0xff) shl 16) or ((b[p + 2].toLong() and 0xff) shl 8) or (b[p + 3].toLong() and 0xff)

    private fun isType(b: ByteArray, p: Int, t: String): Boolean =
        b[p] == t[0].code.toByte() && b[p + 1] == t[1].code.toByte() && b[p + 2] == t[2].code.toByte() && b[p + 3] == t[3].code.toByte()

    /**
     * Renames the `pssh` boxes directly inside `moov` to `free`, in place. [head] is the start of a
     * file; anything that does not begin with `ftyp` is left alone. Returns how many were renamed.
     */
    fun dropProtectionHeaders(head: ByteArray): Int {
        if (head.size < 16 || !isType(head, 4, "ftyp")) return 0
        var renamed = 0
        var p = 0L
        while (p + 8 <= head.size) {
            val at = p.toInt()
            val size = u32(head, at)
            if (size < 8) break                                   // 64-bit or to-the-end sizes: stop
            if (isType(head, at + 4, "moof") || isType(head, at + 4, "mdat")) break
            if (isType(head, at + 4, "moov")) {
                val end = minOf(p + size, head.size.toLong())
                var q = p + 8
                while (q + 8 <= end) {
                    val c = q.toInt()
                    val cs = u32(head, c)
                    if (cs < 8) break
                    if (isType(head, c + 4, "pssh")) {
                        head[c + 4] = 'f'.code.toByte(); head[c + 5] = 'r'.code.toByte()
                        head[c + 6] = 'e'.code.toByte(); head[c + 7] = 'e'.code.toByte()
                        renamed++
                    }
                    q += cs
                }
            }
            p += size
        }
        return renamed
    }

    /**
     * Where `moov` ends, following the top-level boxes from the start of [head]; -1 when it is not
     * found before `moof`, `mdat`, a 64-bit or to-the-end size, or the end of [head].
     */
    fun moovEnd(head: ByteArray): Long {
        if (head.size < 16 || !isType(head, 4, "ftyp")) return -1
        var p = 0L
        while (p + 8 <= head.size) {
            val at = p.toInt()
            val size = u32(head, at)
            if (size < 8) return -1
            if (isType(head, at + 4, "moov")) return p + size
            if (isType(head, at + 4, "moof") || isType(head, at + 4, "mdat")) return -1
            p += size
        }
        return -1
    }

    /**
     * Reads the start of a file with [read] (which returns [C.RESULT_END_OF_INPUT] at the end):
     * [HEAD] bytes, or up to the end of `moov` when that is further but within [MAX_HEAD]. The
     * `pssh` boxes in it are already renamed.
     */
    fun readHead(read: (ByteArray, Int, Int) -> Int): ByteArray {
        var buf = ByteArray(HEAD)
        var n = fill(buf, 0, read)
        if (n == HEAD) {
            val end = moovEnd(buf)
            if (end > HEAD && end <= MAX_HEAD) {
                buf = buf.copyOf(end.toInt())
                n = fill(buf, n, read)
            }
        }
        val h = if (n == buf.size) buf else buf.copyOf(n)
        dropProtectionHeaders(h)
        return h
    }

    private fun fill(buf: ByteArray, from: Int, read: (ByteArray, Int, Int) -> Int): Int {
        var n = from
        while (n < buf.size) {
            val r = read(buf, n, buf.size - n)
            if (r == C.RESULT_END_OF_INPUT) break
            n += r
        }
        return n
    }
}

/** Reads through [upstream], with the start of each file passed through [Mp4Headers.dropProtectionHeaders]. */
class PlainHeaderDataSource(private val upstream: DataSource) : DataSource {
    private var head: ByteArray? = null
    private var headPos = 0

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        head = null; headPos = 0
        val length = upstream.open(dataSpec)
        if (dataSpec.position == 0L) {
            // the headers sit at the very start; a read from the middle (a seek) has none
            head = Mp4Headers.readHead { b, off, len -> upstream.read(b, off, len) }
        }
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val h = head
        if (h != null) {
            if (headPos < h.size) {
                val n = minOf(length, h.size - headPos)
                System.arraycopy(h, headPos, buffer, offset, n)
                headPos += n
                return n
            }
            head = null
        }
        return upstream.read(buffer, offset, length)
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        head = null
        upstream.close()
    }

    class Factory(private val upstream: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = PlainHeaderDataSource(upstream.createDataSource())
    }
}
