package com.oasisreader.app

import com.oasisreader.app.data.HttpException
import com.oasisreader.app.data.Kavita
import com.oasisreader.app.data.KavitaApi
import com.oasisreader.app.data.OpdsClient
import com.oasisreader.app.data.Server
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread

/** What goes over the wire to a Kavita server, against a small stand-in on this machine. */
class KavitaHttpTest {
    private val key = "0123456789abcdef0123456789abcdef"

    private class Asked(val method: String, val path: String, val headers: Map<String, String>, val body: String)
    private class Answer(val code: Int, val body: String = "", val headers: Map<String, String> = emptyMap())

    /** One request per connection, answered by [answer]. */
    private class Stub(answer: (Asked) -> Answer) : AutoCloseable {
        private val socket = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
        val port = socket.localPort
        val base = "http://127.0.0.1:$port"
        val asked: MutableList<Asked> = Collections.synchronizedList(ArrayList())

        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    val c = runCatching { socket.accept() }.getOrNull() ?: break
                    c.use { s ->
                        val input = s.getInputStream()
                        fun line(): String {
                            val out = java.io.ByteArrayOutputStream()
                            while (true) { val b = input.read(); if (b < 0 || b == '\n'.code) break; if (b != '\r'.code) out.write(b) }
                            return out.toString("UTF-8")
                        }
                        val (method, path) = line().split(' ').let { it[0] to it[1] }
                        val headers = HashMap<String, String>()
                        while (true) { val l = line(); if (l.isEmpty()) break; headers[l.substringBefore(':').lowercase()] = l.substringAfter(':').trim() }
                        val n = headers["content-length"]?.toInt() ?: 0
                        val body = ByteArray(n).also { var at = 0; while (at < n) at += input.read(it, at, n - at) }
                        val q = Asked(method, path, headers, String(body, Charsets.UTF_8))
                        asked.add(q)
                        val a = answer(q)
                        val bytes = a.body.toByteArray(Charsets.UTF_8)
                        val head = "HTTP/1.1 ${a.code} x\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n" +
                            a.headers.entries.joinToString("") { "${it.key}: ${it.value}\r\n" } + "\r\n"
                        s.getOutputStream().apply { write(head.toByteArray()); write(bytes); flush() }
                    }
                }
            }
        }

        override fun close() = socket.close()
    }

    private val open = ArrayList<Stub>()
    private fun stub(answer: (Asked) -> Answer) = Stub(answer).also { open += it }
    @After fun closeAll() = open.forEach { it.close() }

    private fun server(base: String) = Server("s1", "n", base, "", key, "", Kavita.KIND)

    @Test fun keyInTheHeaderAndThePagedList() = runBlocking {
        val s = stub { q ->
            if (q.path.startsWith("/api/Series/all-v2")) Answer(
                200, """[{"id":2,"name":"a","libraryId":1}]""",
                mapOf("Pagination" to """{"currentPage":1,"itemsPerPage":50,"totalItems":60,"totalPages":2}"""),
            ) else Answer(200, "\"0.8.9\"")
        }
        val api = KavitaApi(server(s.base))
        val p = api.series("1", "a", "added_desc", 1)
        assertEquals(60, p.total)
        assertTrue(p.hasMore)
        val q = s.asked.single()
        assertEquals("POST", q.method)
        assertEquals("/api/Series/all-v2?PageNumber=1&PageSize=50", q.path)
        assertEquals(key, q.headers["x-api-key"])
        assertTrue(q.body.contains(""""sortOptions":{"sortField":2,"isAscending":false}"""))
        assertEquals("0.8.9", api.version())
        assertEquals("/api/Plugin/version?apiKey=$key", s.asked.last().path)
    }

    /** An older Kavita: 401 to the header, so the key is traded for a token once. */
    @Test fun olderServersGetAToken() = runBlocking {
        val s = stub { q ->
            when {
                q.path.startsWith("/api/Plugin/authenticate") -> Answer(200, """{"username":"u","token":"tok"}""")
                q.headers["authorization"] == "Bearer tok" -> Answer(200, """[{"id":1,"name":"만화"}]""")
                else -> Answer(401)
            }
        }
        assertEquals(listOf("만화"), KavitaApi(server(s.base)).libraries().map { it.name })
        assertEquals(3, s.asked.size)
        assertEquals("POST", s.asked[1].method)
        assertEquals("/api/Plugin/authenticate?apiKey=$key&pluginName=OGReader", s.asked[1].path)
    }

    @Test fun wrongKeyIsSaidPlainly(): Unit = runBlocking {
        val s = stub { Answer(401) }
        try { KavitaApi(server(s.base)).libraries(); fail() } catch (e: HttpException) {
            assertEquals(401, e.status)
            assertEquals("Auth Key가 틀렸거나 만료되었습니다 (401)", e.message)
        }
        assertEquals(2, s.asked.size)   // asked once, tried to trade the key once, no more
    }

    @Test fun coverRequestGetsTheKeyInTheAddressToo() = runBlocking {
        val s = stub { Answer(200, "picture") }
        val api = KavitaApi(server(s.base))
        assertEquals("picture", String(api.coverBytes("${s.base}/api/Image/series-cover?seriesId=1&apiKey=${Kavita.KEY_MARK}")))
        assertEquals("/api/Image/series-cover?seriesId=1&apiKey=$key", s.asked.single().path)
        assertEquals(key, s.asked.single().headers["x-api-key"])
    }

    @Test fun anotherHostNeverGetsTheKey() = runBlocking {
        val other = stub { Answer(200, "picture") }
        val s = stub { Answer(302, headers = mapOf("Location" to "http://localhost:${other.port}/x")) }
        assertEquals("picture", String(KavitaApi(server(s.base)).coverBytes("${s.base}/api/Image/series-cover?seriesId=1")))
        assertEquals(key, s.asked.single().headers["x-api-key"])
        assertNull(other.asked.single().headers["x-api-key"])
        // an address kept without the key, pointing elsewhere, stays without it
        val opds = OpdsClient(server(s.base))
        opds.bytes("http://localhost:${other.port}/api/opds/${Kavita.KEY_MARK}")
        assertEquals("/api/opds/${Kavita.KEY_MARK}", other.asked.last().path)
        assertNull(other.asked.last().headers["x-api-key"])
    }

    @Test fun keptAddressesGetTheKeyBackAndDownloadsSayWhy(): Unit = runBlocking {
        val s = stub { q -> if (q.path.contains("Download")) Answer(403) else Answer(200, "ok") }
        val opds = OpdsClient(server(s.base))
        assertEquals("ok", String(opds.bytes("${Kavita.opdsRoot(s.base)}/series/1")))
        assertEquals("/api/opds/$key/series/1", s.asked.single().path)
        val to = File.createTempFile("kavita", ".bin")
        try {
            opds.download("${s.base}/api/Download/chapter?chapterId=3", to) { _, _ -> }
            fail()
        } catch (e: HttpException) {
            assertEquals("받기 권한이 없는 계정입니다 (403)", e.message)
        } finally {
            to.delete()
        }
        assertEquals(key, s.asked.last().headers["x-api-key"])
    }
}
