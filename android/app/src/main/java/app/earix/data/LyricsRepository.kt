package app.earix.data

import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import uniffi.earix_ffi.LyricsTimeline

/**
 * Synced lyrics from LRCLIB (lrclib.net), the open lyrics database the reference
 * app also supports. Returns `null` when nothing is matched — never an invented
 * lyric sheet. LRC parsing and active-line lookup happen in Rust.
 */
class LyricsRepository {
    private val client =
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()

    suspend fun load(title: String, artist: String, durationMs: Long?): LyricsTimeline? =
        withContext(Dispatchers.IO) {
            val url =
                buildString {
                    append("https://lrclib.net/api/get?track_name=")
                    append(URLEncoder.encode(title, "UTF-8"))
                    append("&artist_name=")
                    append(URLEncoder.encode(artist, "UTF-8"))
                    if (durationMs != null && durationMs > 0) {
                        append("&duration=")
                        append(durationMs / 1000)
                    }
                }
            val request =
                Request.Builder().url(url).header("User-Agent", "Earix/0.1 (Android)").build()
            runCatching {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val body = response.body?.string() ?: return@use null
                    val json = JSONObject(body)
                    val synced = json.optString("syncedLyrics").takeIf { it.isNotBlank() }
                    val plain = json.optString("plainLyrics").takeIf { it.isNotBlank() }
                    when {
                        synced != null -> LyricsTimeline.parse(synced, 0L, durationMs)
                        plain != null -> LyricsTimeline.unsynced(plain)
                        else -> null
                    }
                }
            }.getOrNull()
        }
}
