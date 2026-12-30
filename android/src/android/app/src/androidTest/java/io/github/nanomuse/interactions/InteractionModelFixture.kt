// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.interactions

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import okio.buffer
import okio.source
import org.json.JSONArray
import org.json.JSONObject

/** A scripted Chat Completions endpoint bound only to the emulator's loopback. */
internal class InteractionModelFixture : Closeable {
    private val listener = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    val baseUrl = "http://127.0.0.1:${listener.localPort}"
    val requests = CopyOnWriteArrayList<JSONObject>()
    private val serverError = AtomicReference<Exception>()
    private val handler = AtomicReference<(JSONObject) -> Reply>({
        error("Unexpected Chat Completions request: $it")
    })
    private val worker = thread(name = "interaction-fixture-model", isDaemon = true) {
        while (!listener.isClosed) {
            try {
                listener.accept().use { serve(it) }
            } catch (e: Exception) {
                if (!listener.isClosed) serverError.compareAndSet(null, e)
            }
        }
    }

    fun respondWith(dispatch: (JSONObject) -> Reply) {
        handler.set(dispatch)
    }

    fun checkHealthy() {
        serverError.get()?.let { throw AssertionError("Local model fixture failed", it) }
    }

    override fun close() {
        listener.close()
        worker.join(6_000)
        check(!worker.isAlive) { "Local model fixture did not stop" }
        checkHealthy()
    }

    private fun serve(socket: Socket) {
        socket.soTimeout = 5_000
        val input = socket.source().buffer()
        val requestLine = input.readUtf8LineStrict(8_192)
        var length = 0L
        while (true) {
            val header = input.readUtf8LineStrict(8_192)
            if (header.isEmpty()) break
            if (header.substringBefore(':').equals("Content-Length", ignoreCase = true)) {
                length = header.substringAfter(':').trim().toLong()
            }
        }
        check(length in 0..1_048_576)
        val body = input.readUtf8(length)
        val reply = when (requestLine.substringBeforeLast(' ')) {
            "GET /v1/models" -> Reply(
                "200 OK", "application/json",
                JSONObject().put("object", "list").put(
                    "data", JSONArray().put(JSONObject().put("id", MODEL_ID).put("object", "model")),
                ).toString(),
            )
            "POST /v1/chat/completions" -> {
                val request = JSONObject(body)
                requests.add(request)
                handler.get()(request)
            }
            else -> error("Unexpected local fixture request: $requestLine")
        }
        val payload = reply.body.toByteArray(Charsets.UTF_8)
        val responseHeaders = "HTTP/1.1 ${reply.status}\r\n" +
            "Content-Type: ${reply.contentType}\r\nContent-Length: ${payload.size}\r\n" +
            "Connection: close\r\n\r\n"
        socket.getOutputStream().apply {
            write(responseHeaders.toByteArray(Charsets.US_ASCII))
            write(payload)
            flush()
        }
    }

    data class Tool(val id: String, val name: String, val arguments: JSONObject = JSONObject())
    data class Reply(val status: String, val contentType: String, val body: String)

    companion object {
        const val MODEL_ID = "interaction-fixture"

        fun text(text: String): Reply =
            stream(JSONObject().put("role", "assistant").put("content", text), "stop")

        fun tools(vararg tools: Tool): Reply {
            val calls = JSONArray()
            tools.forEachIndexed { index, tool ->
                calls.put(JSONObject().put("index", index).put("id", tool.id).put("type", "function")
                    .put("function", JSONObject().put("name", tool.name)
                        .put("arguments", tool.arguments.toString())))
            }
            return stream(JSONObject().put("role", "assistant").put("tool_calls", calls), "tool_calls")
        }

        fun interrupted(text: String): Reply =
            stream(JSONObject().put("role", "assistant").put("content", text), finish = null)

        private fun stream(delta: JSONObject, finish: String?): Reply {
            fun chunk(part: JSONObject, reason: Any): String {
                val choice = JSONObject().put("index", 0).put("delta", part).put("finish_reason", reason)
                return JSONObject().put("id", "fixture-chunk").put("object", "chat.completion.chunk")
                    .put("model", MODEL_ID).put("choices", JSONArray().put(choice)).toString()
            }
            val initial = "data: ${chunk(delta, JSONObject.NULL)}\n\n"
            val terminal = finish?.let { "data: ${chunk(JSONObject(), it)}\n\ndata: [DONE]\n\n" }.orEmpty()
            return Reply("200 OK", "text/event-stream", initial + terminal)
        }
    }
}
