package com.oasisreader.app.ai

import com.oasisreader.app.data.Http
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The service answered with an HTTP error. [body] is never shown or logged. */
class AiHttpError(val status: Int, val body: String) : IOException("ai $status")

/** The service answered, but not with what was expected. */
class AiBadReply(cause: Throwable? = null) : IOException("ai reply", cause)

/** Sends what [AiProtocol] builds. Cancelling the coroutine cancels the HTTP call. */
object AiClient {
    private const val MAX_PAGES = 5

    /** A model that thinks before it answers can be silent for minutes. */
    private val client by lazy { Http.client.newBuilder().readTimeout(180, TimeUnit.SECONDS).build() }

    suspend fun ask(config: AiConfig, prompt: AiPrompt): AiReply {
        val body = send(AiProtocol.askRequest(config, prompt))
        return parse { AiProtocol.readReply(config.service.wire, body) }
    }

    /** The service's models (a GET: no tokens). An empty list when it has none to say. */
    suspend fun models(config: AiConfig): List<String> {
        val bodies = ArrayList<String>()
        var page: String? = null
        do {
            val body = send(AiProtocol.modelsRequest(config, page))
            bodies += body
            page = if (config.service.wire == AiWire.GEMINI) parse { AiProtocol.nextPage(body) } else null
        } while (page != null && bodies.size < MAX_PAGES)
        return parse { AiProtocol.readModels(config.service, bodies) }
    }

    /** A short Korean reason for the reader. */
    fun reason(service: AiService, e: Throwable): String = when (e) {
        is AiHttpError -> AiProtocol.reason(service, e.status, e.body)
        is AiBadReply -> "답을 읽지 못했습니다"
        is InterruptedIOException -> "답이 너무 늦어 멈췄습니다"
        is IOException -> "인터넷에 연결할 수 없습니다"
        is IllegalArgumentException -> "주소나 키 형식이 맞지 않습니다"   // OkHttp refused to build the request
        else -> "문제가 생겼습니다"
    }

    private inline fun <T> parse(read: () -> T): T = try {
        read()
    } catch (e: Exception) {
        throw AiBadReply(e)
    }

    private suspend fun send(request: Request): String = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use { r ->
                        val text = r.body!!.string()
                        if (!r.isSuccessful) throw AiHttpError(r.code, text.take(4_000))
                        text
                    }
                }
                result.fold({ cont.resume(it) }, { cont.resumeWithException(it) })
            }
        })
    }
}
