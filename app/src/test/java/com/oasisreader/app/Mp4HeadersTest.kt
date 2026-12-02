package com.oasisreader.app

import com.oasisreader.app.audio.Mp4Headers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Mp4HeadersTest {
    private fun box(type: String, body: ByteArray): ByteArray {
        val n = 8 + body.size
        return byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()) + type.toByteArray(Charsets.ISO_8859_1) + body
    }

    private fun has(b: ByteArray, s: String) = String(b, Charsets.ISO_8859_1).contains(s)

    @Test fun psshInsideMoovBecomesFree() {
        val moov = box("moov", box("mvhd", ByteArray(100)) + box("trak", ByteArray(40)) + box("mvex", ByteArray(48)) + box("pssh", ByteArray(674)) + box("pssh", ByteArray(75)))
        // "pssh" in the sound data must stay as it is
        val file = box("ftyp", "mp42".toByteArray() + ByteArray(4)) + moov + box("moof", ByteArray(16)) + box("mdat", "xxpsshxx".toByteArray())
        val before = file.size
        assertEquals(2, Mp4Headers.dropProtectionHeaders(file))
        assertEquals(before, file.size)
        val text = String(file, Charsets.ISO_8859_1)
        assertEquals(text.indexOf("pssh"), text.indexOf("xxpsshxx") + 2)   // only the one in mdat is left
        assertTrue(has(file, "mvex"))
    }

    @Test fun otherFilesAreLeftAlone() {
        val mp3 = "ID3".toByteArray() + ByteArray(40) + "moov....pssh".toByteArray()
        val copy = mp3.copyOf()
        assertEquals(0, Mp4Headers.dropProtectionHeaders(mp3))
        assertTrue(mp3.contentEquals(copy))
        assertEquals(0, Mp4Headers.dropProtectionHeaders(ByteArray(4)))
    }

    @Test fun plainFileHasNothingToRename() {
        val file = box("ftyp", "M4A ".toByteArray() + ByteArray(4)) + box("moov", box("mvhd", ByteArray(100)) + box("trak", ByteArray(40)))
        assertEquals(0, Mp4Headers.dropProtectionHeaders(file))
        assertFalse(has(file, "free"))
    }

    @Test fun headCutInsideMoovDoesNotOverrun() {
        val moov = box("moov", box("mvhd", ByteArray(100)) + box("pssh", ByteArray(30)) + box("trak", ByteArray(4000)))
        val file = (box("ftyp", "mp42".toByteArray() + ByteArray(4)) + moov).copyOf(200)
        assertEquals(1, Mp4Headers.dropProtectionHeaders(file))
    }

    /** Reads [file] in pieces of at most [step] bytes, like a network source. */
    private fun reader(file: ByteArray, step: Int = 10_000): (ByteArray, Int, Int) -> Int {
        var pos = 0
        return { b, off, len ->
            if (pos >= file.size) -1 else {
                val n = minOf(len, step, file.size - pos)
                System.arraycopy(file, pos, b, off, n); pos += n; n
            }
        }
    }

    @Test fun bigMoovPsshAtItsEndBecomesFree() {
        // like 십각관의 살인 [006]: ftyp 36, moov 142,913 with the two pssh at its end
        val moov = box("moov", box("mvhd", ByteArray(100)) + box("trak", ByteArray(142_000)) + box("pssh", ByteArray(73)) + box("pssh", ByteArray(686)))
        val file = box("ftyp", "iso6".toByteArray() + ByteArray(24)) + moov + box("moof", ByteArray(16)) + box("mdat", ByteArray(50_000))
        assertTrue(moov.size > Mp4Headers.HEAD)
        assertEquals(36L + moov.size, Mp4Headers.moovEnd(file))
        val head = Mp4Headers.readHead(reader(file))
        assertEquals(36 + moov.size, head.size)
        assertFalse(has(head, "pssh"))
        assertEquals(2, Regex("free").findAll(String(head, Charsets.ISO_8859_1)).count())
        // the rest of the file follows unchanged
        assertTrue(head.copyOfRange(0, 36).contentEquals(file.copyOfRange(0, 36)))
    }

    @Test fun smallMoovReadsHeadOnly() {
        val moov = box("moov", box("mvhd", ByteArray(100)) + box("pssh", ByteArray(30)) + box("trak", ByteArray(400)))
        val file = box("ftyp", "mp42".toByteArray() + ByteArray(4)) + moov + box("moof", ByteArray(16)) + box("mdat", ByteArray(100_000))
        val head = Mp4Headers.readHead(reader(file))
        assertEquals(Mp4Headers.HEAD, head.size)
        assertFalse(has(head, "pssh"))
        val copy = file.copyOf(Mp4Headers.HEAD)
        assertEquals(1, Mp4Headers.dropProtectionHeaders(copy))
        assertTrue(head.contentEquals(copy))
    }

    @Test fun shortFileIsReadWhole() {
        val file = box("ftyp", "M4A ".toByteArray() + ByteArray(4)) + box("moov", box("mvhd", ByteArray(100)))
        assertTrue(Mp4Headers.readHead(reader(file, 7)).contentEquals(file))
    }

    @Test fun moovOverLimitKeepsHeadOnly() {
        val big = Mp4Headers.MAX_HEAD + 100
        val file = ByteArray(Mp4Headers.HEAD + 10)
        val ftyp = box("ftyp", "mp42".toByteArray() + ByteArray(4))
        System.arraycopy(ftyp, 0, file, 0, ftyp.size)
        val at = ftyp.size
        file[at] = (big ushr 24).toByte(); file[at + 1] = (big ushr 16).toByte(); file[at + 2] = (big ushr 8).toByte(); file[at + 3] = big.toByte()
        "moov".toByteArray().copyInto(file, at + 4)
        assertEquals(at.toLong() + big, Mp4Headers.moovEnd(file))
        assertEquals(Mp4Headers.HEAD, Mp4Headers.readHead(reader(file)).size)
    }

    @Test fun moovEndNotFound() {
        val file = box("ftyp", "mp42".toByteArray() + ByteArray(4)) + box("mdat", ByteArray(100)) + box("moov", ByteArray(10))
        assertEquals(-1L, Mp4Headers.moovEnd(file))
        assertEquals(-1L, Mp4Headers.moovEnd("ID3".toByteArray() + ByteArray(40)))
    }
}
