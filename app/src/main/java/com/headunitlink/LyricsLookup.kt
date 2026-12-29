package com.headunitlink

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import java.net.URLEncoder
import kotlin.math.abs

/** Asks LRCLIB for one song and keeps only the recording closest in length. */
class LyricsLookup(private val open: (URL) -> URLConnection) {

    fun find(title: String, artist: String, seconds: Int): JSONObject {
        if (title.isBlank()) return JSONObject()
        val query = listOf("track_name" to title, "artist_name" to artist).filter { it.second.isNotBlank() }
            .joinToString("&") { "${it.first}=${URLEncoder.encode(it.second.take(MAX_TEXT), "UTF-8")}" }
        val conn = open(URL("https://lrclib.net/api/search?$query")) as HttpURLConnection
        try {
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            // Set so the platform default, which names the phone model, is not sent.
            conn.setRequestProperty("User-Agent", "Android")
            val code = conn.responseCode
            if (code in 400..499 && code != 408 && code != 429) return JSONObject()
            if (code != 200) throw IOException("HTTP $code")
            return closest(JSONArray(conn.inputStream.use { it.reader(Charsets.UTF_8).readText() }), seconds)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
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
