package com.headunitlink

import com.headunitlink.lyrics.LyricsSearch
import com.headunitlink.lyrics.Track
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import java.net.URLEncoder
import java.util.concurrent.CancellationException
import kotlin.math.abs

/** Asks LRCLIB, or NetEase when the car says so, for one song and keeps only the recording closest in length. */
class LyricsLookup(private val simplify: (String) -> String = { it }, private val open: (URL) -> URLConnection) {

    /**
     * Does the whole search, so that a slow headunit gets a few kilobytes of words instead of the pages they
     * are found in. [wanted] turns false once the song was skipped.
     */
    fun search(title: String, artist: String, seconds: Int, wanted: () -> Boolean): JSONObject {
        val words = LyricsSearch(simplify, { java.util.Base64.getMimeDecoder().decode(it) }) { url ->
            if (!wanted()) throw CancellationException()
            get(url)
        }.find(Track(title.take(MAX_TEXT), artist.take(MAX_TEXT), seconds))
        return JSONObject().put("found", words != null).apply { if (words != null) put("words", words) }
    }

    /** For musicbuffer7, which searches by itself: a page. Only the lyrics sites: the phone is no way to anywhere else. */
    fun fetch(address: String): JSONObject {
        val url = URL(address)
        if (url.protocol != "https" || url.host !in HOSTS || url.port != -1 || url.userInfo != null) throw IOException("not a lyrics site")
        val body = get(address) ?: return JSONObject().put("status", 404)
        return JSONObject().put("status", 200).put("body", body)
    }

    /** For Open Headunit before musicbuffer7. */
    fun find(title: String, artist: String, seconds: Int, source: String): JSONObject {
        if (title.isBlank()) return JSONObject()
        if (source == NETEASE) return findNetEase(title.take(MAX_TEXT), artist.take(MAX_TEXT), seconds)
        val query = listOf("track_name" to title, "artist_name" to artist).filter { it.second.isNotBlank() }
            .joinToString("&") { "${it.first}=${URLEncoder.encode(it.second.take(MAX_TEXT), "UTF-8")}" }
        return closest(JSONArray(get("https://lrclib.net/api/search?$query") ?: return JSONObject()), seconds)
    }

    private fun findNetEase(title: String, artist: String, seconds: Int): JSONObject {
        val answer = JSONObject(get(NetEase.searchUrl(title, artist)) ?: return JSONObject())
        for (song in NetEase.matches(answer, title, artist, seconds).take(NetEase.MOST_SONGS)) {
            val words = get(NetEase.lyricsUrl(song))?.let { NetEase.words(JSONObject(it)) } ?: continue
            return JSONObject().put("duration", song.durationSeconds).put("synced", words)
        }
        return JSONObject()
    }

    /** Null when the site refuses this one question. */
    private fun get(url: String): String? {
        val conn = open(URL(url)) as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            // Set so the platform default, which names the phone model, is not sent.
            conn.setRequestProperty("User-Agent", "Android")
            val code = conn.responseCode
            if (code in 400..499 && code != 408 && code != 429) return null
            if (code != 200) throw IOException("HTTP $code")
            return conn.inputStream.use { it.reader(Charsets.UTF_8).readText() }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        val HOSTS = setOf("lrclib.net", "music.163.com", "krcs.kugou.com", "lyrics.kugou.com")
        const val NETEASE = "netease"
        private const val MAX_TEXT = 200

        /** Empty when no result has timed lyrics. */
        fun closest(results: JSONArray, seconds: Int): JSONObject {
            val timed = (0 until results.length()).map { results.getJSONObject(it) }
                .filter { !it.isNull("syncedLyrics") && it.getString("syncedLyrics").isNotBlank() }
            val best = (if (seconds <= 0) timed.firstOrNull()
                else timed.minByOrNull { abs(it.optDouble("duration", 0.0) - seconds) }) ?: return JSONObject()
            return JSONObject().put("duration", best.optDouble("duration", 0.0)).put("synced", best.getString("syncedLyrics"))
        }
    }
}
