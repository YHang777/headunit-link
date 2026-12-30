package com.headunitlink

import com.headunitlink.lyrics.LyricsSearch
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Waits for the headunit, one at a time; a newer connection replaces an older one. One JSON object per
 * line: {"battery":54} out, now and on every change; {"id":1,"search":"now","title":..,"artist":..,"seconds":..}
 * in, answered with the same id, "found" and "words", or "error" and "unsure". A search for "now" drops the one
 * before it, as that song was skipped; one for "later" is for a song that played without internet.
 * Older headunits send {"id":1,"url":..}, answered with "status" and "body", or the title without "search",
 * with "source":"netease" to ask there instead of LRCLIB.
 */
class LinkServer(
    private val port: Int,
    private val allowed: () -> Boolean,
    private val battery: () -> Int?,
    private val lookUp: (String, String, Int, String) -> JSONObject,
    private val fetch: (String) -> JSONObject,
    private val search: (String, String, Int, () -> Boolean) -> JSONObject,
    private val onClient: (Boolean) -> Unit
) {
    private val work = Executors.newScheduledThreadPool(4)
    @Volatile private var searching = 0
    @Volatile private var server: ServerSocket? = null
    @Volatile private var client: Socket? = null

    @Throws(IOException::class)
    fun start(): Int {
        val socket = ServerSocket().apply { reuseAddress = true; bind(java.net.InetSocketAddress(port), 2) }
        server = socket
        Thread({ accept(socket) }, "link-accept").start()
        work.scheduleWithFixedDelay({ sendBattery() }, REPEAT_SECONDS, REPEAT_SECONDS, TimeUnit.SECONDS)
        return socket.localPort
    }

    fun stop() {
        close(server)
        close(client)
        work.shutdownNow()
    }

    private fun accept(socket: ServerSocket) {
        while (!socket.isClosed) {
            val next = try { socket.accept() } catch (_: IOException) { return }
            if (!isNear(next.inetAddress) || !allowed()) { close(next); continue }
            close(client)
            client = next
            Thread({ serve(next) }, "link-client").start()
        }
    }

    private fun serve(socket: Socket) {
        try {
            // A headunit that lost power never closes; keep-alive finds that out.
            socket.keepAlive = true
            socket.tcpNoDelay = true
            onClient(true)
            sendBattery()
            val input = socket.getInputStream().buffered()
            while (true) {
                val line = readLine(input) ?: break
                val request = try { JSONObject(line) } catch (_: JSONException) { break }
                if (request.optString("search") == "now") searching = request.optInt("id")
                if (request.has("id")) work.execute { answer(socket, request) }
            }
        } catch (_: IOException) {
        } finally {
            close(socket)
            if (client === socket) { client = null; onClient(false) }
        }
    }

    private fun answer(socket: Socket, request: JSONObject) {
        val reply = try {
            if (request.has("search")) {
                val id = request.optInt("id")
                val now = request.optString("search") == "now"
                search(request.optString("title"), request.optString("artist"), request.optInt("seconds")) {
                    !socket.isClosed && (!now || searching == id)
                }
            } else if (request.has("url")) fetch(request.getString("url"))
            else lookUp(request.optString("title"), request.optString("artist"), request.optInt("seconds"),
                request.optString("source"))
        } catch (e: Exception) {
            JSONObject().put("error", e.javaClass.simpleName).put("unsure", e is LyricsSearch.Unsure)
        }
        send(socket, reply.put("id", request.optInt("id")))
    }

    fun sendBattery() {
        val socket = client ?: return
        battery()?.let { send(socket, JSONObject().put("battery", it)) }
    }

    private fun send(socket: Socket, message: JSONObject) {
        try {
            synchronized(socket) {
                socket.getOutputStream().apply { write((message.toString() + "\n").toByteArray(Charsets.UTF_8)); flush() }
            }
        } catch (_: IOException) {
            close(socket)
        }
    }

    companion object {
        const val REPEAT_SECONDS = 60L
        private const val MAX_LINE = 4096

        /** Only the local link: never an address on the internet side. */
        fun isNear(address: InetAddress): Boolean =
            address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress

        /** Null at the end or when a line is longer than any real request. */
        fun readLine(input: InputStream): String? {
            val line = java.io.ByteArrayOutputStream()
            while (line.size() <= MAX_LINE) {
                val byte = input.read()
                if (byte < 0) return null
                if (byte == '\n'.code) return line.toString("UTF-8")
                line.write(byte)
            }
            return null
        }

        private fun close(it: java.io.Closeable?) { try { it?.close() } catch (_: IOException) { } }
    }
}
