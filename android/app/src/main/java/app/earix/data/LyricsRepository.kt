package app.earix.data

import android.content.Context
import app.earix.settings.LyricsProvider
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import uniffi.earix_ffi.LyricsTimeline

/**
 * Synced lyrics from the provider the user selected.
 *
 * Only sources that really exist are offered:
 *  - [LyricsProvider.LRCLIB] queries LRCLIB (lrclib.net), the open database the
 *    reference app also supports;
 *  - [LyricsProvider.LOCAL] reads a sidecar `<videoId>.lrc` from
 *    `files/lyrics/`, for lyrics the user supplies;
 *  - [LyricsProvider.OFF] performs no lookup at all.
 *
 * LRC parsing, the offset and the active-line lookup stay in Rust; this class
 * only decides where the text comes from. A miss returns `null` — never an
 * invented lyric sheet.
 */
class LyricsRepository(private val localLyricsDir: File?) {
    constructor(context: Context) : this(File(context.filesDir, "lyrics"))

    private val client =
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()

    suspend fun load(
        title: String,
        artist: String,
        durationMs: Long?,
        provider: LyricsProvider = LyricsProvider.LRCLIB,
        videoId: String? = null,
    ): LyricsTimeline? =
        withContext(Dispatchers.IO) {
            when (provider) {
                LyricsProvider.OFF -> null
                LyricsProvider.LOCAL -> loadLocal(videoId, durationMs)
                LyricsProvider.LRCLIB -> loadRemote(title, artist, durationMs)
            }
        }

    private fun loadLocal(
        videoId: String?,
        durationMs: Long?,
    ): LyricsTimeline? {
        val dir = localLyricsDir ?: return null
        val id = videoId?.takeIf { it.isNotBlank() } ?: return null
        if (!LYRIC_ID.matches(id)) return null
        val file = File(dir, "$id.lrc")
        if (!file.isFile) return null
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        if (text.isBlank()) return null
        return runCatching { LyricsTimeline.parse(text, 0L, durationMs) }.getOrNull()
    }

    private fun loadRemote(
        title: String,
        artist: String,
        durationMs: Long?,
    ): LyricsTimeline? {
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
        return runCatching {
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

    private companion object {
        /** YouTube ids are 11 URL-safe characters; anything else is not a file name. */
        val LYRIC_ID = Regex("^[A-Za-z0-9_-]{11}$")
    }
}
