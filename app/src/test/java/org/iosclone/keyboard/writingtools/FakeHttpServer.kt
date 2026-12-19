package org.iosclone.keyboard.writingtools

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** Minimal HTTP/1.1 test server: one request per connection, records method/path/headers/body. */
class FakeHttpServer(private val handler: (Request) -> Response) : Closeable {
    data class Request(val method: String, val path: String, val headers: Map<String, String>, val body: String)
    data class Response(val code: Int, val body: String = "", val headers: Map<String, String> = emptyMap())

    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = socket.localPort
    val baseUrl: String get() = "http://127.0.0.1:$port"

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (_: Exception) { break }
                thread(isDaemon = true) {
                    try { client.use { handle(it) } } catch (_: Exception) {}
                }
            }
        }
    }

    private fun handle(client: Socket) {
        val input = client.getInputStream().bufferedReader(Charsets.UTF_8)
        val requestLine = input.readLine() ?: return
        val parts = requestLine.split(" ")
        val method = parts.getOrElse(0) { "" }
        val path = parts.getOrElse(1) { "" }.substringBefore('?')
        var length = 0
        val headers = LinkedHashMap<String, String>()
        while (true) {
            val line = input.readLine() ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            headers[name] = headers[name]?.let { "$it, $value" } ?: value
            if (name == "content-length") length = value.toIntOrNull() ?: 0
        }
        val body = if (length > 0) {
            val buf = CharArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(buf, read, length - read)
                if (n < 0) break
                read += n
            }
            String(buf, 0, read)
        } else ""
        val response = try {
            handler(Request(method, path, headers, body))
        } catch (_: Exception) {
            Response(500, "handler error")
        }
        val bytes = response.body.toByteArray(Charsets.UTF_8)
        val head = StringBuilder("HTTP/1.1 ${response.code} OK\r\n")
        for ((k, v) in response.headers) head.append(k).append(": ").append(v).append("\r\n")
        head.append("Content-Type: application/json\r\n")
        head.append("Content-Length: ").append(bytes.size).append("\r\n")
        head.append("Connection: close\r\n\r\n")
        val out = client.getOutputStream()
        out.write(head.toString().toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    override fun close() {
        try { socket.close() } catch (_: Exception) {}
    }
}
