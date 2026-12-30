package com.headunitlink

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.Socket

class LinkTest {
    private fun song(seconds: Double, words: String?) = JSONObject().put("duration", seconds).put("syncedLyrics", words ?: JSONObject.NULL)

    @Test fun `keeps the closest timed recording`() {
        val all = JSONArray(listOf(song(100.0, "a"), song(201.0, null), song(210.0, "b")))
        assertEquals("b", LyricsLookup.closest(all, 200).getString("synced"))
        assertEquals("a", LyricsLookup.closest(all, 0).getString("synced"))
        assertFalse(LyricsLookup.closest(JSONArray(), 200).has("synced"))
    }

    private fun netEase(vararg songs: Triple<String, String, Double>) = JSONObject().put("result", JSONObject().put("songs",
        JSONArray(songs.mapIndexed { i, (name, singer, seconds) -> JSONObject().put("id", i).put("name", name)
            .put("duration", (seconds * 1000).toLong()).put("artists", JSONArray().put(JSONObject().put("name", singer))) })))

    @Test fun `netease results must be the same song`() {
        val answer = netEase(Triple("新地球", "林俊杰", 285.0), Triple("明日坐标", "别人", 270.0), Triple("明日坐标 (Live)", "林俊杰", 281.0), Triple("明日坐标", "某人", 285.5))
        assertEquals(listOf(3L, 2L), NetEase.matches(answer, "明日坐标", "林俊杰", 285).map { it.id })
        assertEquals(listOf(2L), NetEase.matches(answer, "明日坐标", "林俊杰", 0).map { it.id })
        assertEquals(1, NetEase.matches(netEase(Triple("泡沫", "G.E.M.邓紫棋", 258.0)), "泡沫", "邓紫棋", 260).size)
        assertTrue(NetEase.matches(JSONObject(), "x", "y", 1).isEmpty())
    }

    @Test fun `netease words must be timed`() {
        fun answer(words: String) = JSONObject().put("lrc", JSONObject().put("lyric", words))
        assertNotNull(NetEase.words(answer("[00:01.00]词")))
        for (none in listOf("", "词", "[00:01.00]", "[00:05.00]纯音乐，请欣赏")) assertNull(none, NetEase.words(answer(none)))
        assertNull(NetEase.words(JSONObject()))
    }

    @Test fun `the phone fetches from lyrics sites only`() {
        val lookup = LyricsLookup { throw IOException("opened") }
        for (bad in listOf("http://lrclib.net/", "https://example.com/", "https://lrclib.net.example.com/", "https://lrclib.net:8443/", "https://lrclib.net@example.com/", "file:///x"))
            assertEquals(bad, "not a lyrics site", assertThrows(IOException::class.java) { lookup.fetch(bad) }.message)
        assertEquals("opened", assertThrows(IOException::class.java) { lookup.fetch("https://lrclib.net/api/search?q=x") }.message)
    }

    @Test fun `only near addresses are served`() {
        for (near in listOf("127.0.0.1", "192.168.49.1", "10.0.0.5", "fe80::1")) assertTrue(near, LinkServer.isNear(InetAddress.getByName(near)))
        for (far in listOf("8.8.8.8", "2001:4860:4860::8888")) assertFalse(far, LinkServer.isNear(InetAddress.getByName(far)))
    }

    private fun withServer(allowed: Boolean = true, check: (LinkServer, () -> Socket, (Int) -> Unit) -> Unit) {
        var level = 54
        val server = LinkServer(0, { allowed }, { level }, { title, _, seconds, _ ->
            if (title == "bad") throw IOException("x")
            JSONObject().put("duration", seconds.toDouble()).put("synced", "[00:01.00]$title")
        }, { JSONObject().put("status", 200).put("body", it) }, { title, _, _, wanted ->
            when (title) {
                "slow" -> { while (wanted()) Thread.sleep(5); throw java.util.concurrent.CancellationException() }
                "unsure" -> throw com.headunitlink.lyrics.LyricsSearch.Unsure(IOException("429"))
                else -> JSONObject().put("found", title != "none").put("words", "[00:01.00]$title")
            }
        }, { })
        val port = server.start()
        try { check(server, { Socket("127.0.0.1", port).apply { soTimeout = 3000 } }, { level = it }) } finally { server.stop() }
    }

    @Test fun `sends battery and answers requests`() = withServer { server, connect, setLevel ->
        connect().use { socket ->
            val lines = socket.getInputStream().bufferedReader()
            assertEquals(54, JSONObject(lines.readLine()).getInt("battery"))
            setLevel(53); server.sendBattery()
            assertEquals(53, JSONObject(lines.readLine()).getInt("battery"))
            socket.getOutputStream().write("{\"id\":7,\"title\":\"晴天\",\"seconds\":260}\n".toByteArray())
            val reply = JSONObject(lines.readLine())
            assertEquals(7, reply.getInt("id")); assertEquals("[00:01.00]晴天", reply.getString("synced"))
            socket.getOutputStream().write("{\"id\":9,\"url\":\"u\"}\n".toByteArray())
            assertEquals("u", JSONObject(lines.readLine()).getString("body"))
            socket.getOutputStream().write("{\"id\":8,\"title\":\"bad\"}\n".toByteArray())
            assertEquals("IOException", JSONObject(lines.readLine()).getString("error"))
        }
    }

    @Test fun `searches for the car and drops skipped songs`() = withServer { _, connect, _ ->
        connect().use { socket ->
            val lines = socket.getInputStream().bufferedReader()
            lines.readLine()
            fun ask(id: Int, title: String, kind: String = "now") = socket.getOutputStream().write("{\"id\":$id,\"search\":\"$kind\",\"title\":\"$title\"}\n".toByteArray())
            for (id in 1..6) ask(id, "slow") // More than there are threads.
            ask(7, "晴天")
            val replies = (1..7).map { JSONObject(lines.readLine()) }.associateBy { it.getInt("id") }
            assertEquals("[00:01.00]晴天", replies[7]!!.getString("words"))
            for (id in 1..6) assertTrue(replies[id]!!.has("error"))
            ask(8, "none"); assertFalse(JSONObject(lines.readLine()).getBoolean("found"))
            ask(9, "unsure"); assertTrue(JSONObject(lines.readLine()).getBoolean("unsure"))
            ask(10, "x", "later"); ask(11, "y")
            assertEquals(setOf("[00:01.00]x", "[00:01.00]y"), (1..2).map { JSONObject(lines.readLine()).getString("words") }.toSet())
        }
    }

    @Test fun `a new connection replaces the old and strangers are closed`() {
        withServer { _, connect, _ ->
            connect().use { old -> old.getInputStream().bufferedReader().readLine()
                connect().use { new ->
                    assertNotNull(new.getInputStream().bufferedReader().readLine())
                    assertTrue(try { old.getInputStream().read() < 0 } catch (_: java.net.SocketException) { true })
                }
            }
        }
        withServer(allowed = false) { _, connect, _ ->
            connect().use { assertTrue(try { it.getInputStream().read() < 0 } catch (_: java.net.SocketException) { true }) }
        }
    }

    @Test fun `overlong lines end the connection`() {
        assertNull(LinkServer.readLine(ByteArray(10_000) { 'a'.code.toByte() }.inputStream()))
        assertEquals("ab", LinkServer.readLine("ab\ncd".byteInputStream()))
    }
}
