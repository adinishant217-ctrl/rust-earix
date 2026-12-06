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
import org.json.JSONArray
import org.json.JSONObject
import uniffi.earix_ffi.LyricsTimeline

sealed class LyricsLoadResult {
    data class Loaded(val timeline: LyricsTimeline) : LyricsLoadResult()
    object Empty : LyricsLoadResult()
    object Offline : LyricsLoadResult()
}

class LyricsRepository(private val localLyricsDir: File?, private val cacheDir: File?) {
    constructor(context: Context) : this(File(context.filesDir, "lyrics"), File(context.filesDir, "lyrics/cache"))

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
    ): LyricsLoadResult =
        withContext(Dispatchers.IO) {
            when (provider) {
                LyricsProvider.OFF -> LyricsLoadResult.Empty
                LyricsProvider.LOCAL -> loadLocal(videoId, durationMs)
                LyricsProvider.LRCLIB -> loadRemote(title, artist, durationMs, videoId)
            }
        }

    private fun loadLocal(videoId: String?, durationMs: Long?): LyricsLoadResult {
        val dir = localLyricsDir ?: return LyricsLoadResult.Empty
        val id = videoId?.takeIf { it.isNotBlank() } ?: return LyricsLoadResult.Empty
        if (!LYRIC_ID.matches(id)) return LyricsLoadResult.Empty
        val file = File(dir, "$id.lrc")
        if (!file.isFile) return LyricsLoadResult.Empty
        val text = runCatching { file.readText() }.getOrNull() ?: return LyricsLoadResult.Empty
        if (text.isBlank()) return LyricsLoadResult.Empty
        return runCatching {
            LyricsLoadResult.Loaded(LyricsTimeline.parse(text, 0L, durationMs))
        }.getOrElse { LyricsLoadResult.Empty }
    }

    private fun loadRemote(
        title: String,
        artist: String,
        durationMs: Long?,
        videoId: String?,
    ): LyricsLoadResult {
        val key = cacheKey(title, artist, durationMs, videoId)
        readCache(key, durationMs)?.let { return it }

        val cleanTitle = clean(title)
        val cleanArtist = clean(artist)
        return try {
            // 1. field-based search
            var result = searchAndPick(cleanTitle, cleanArtist, durationMs, fieldOnly = false)
            // 2. track-only fallback
            if (result == null) {
                result = searchAndPick(cleanTitle, "", durationMs, fieldOnly = true)
            }
            // 3. exact /api/get
            if (result == null && durationMs != null && durationMs > 0) {
                result = exactGet(cleanTitle, cleanArtist, durationMs)
            }
            when (result) {
                null -> LyricsLoadResult.Empty
                else -> {
                    val (kind, text) = result
                    val timeline =
                        if (kind == "plain") LyricsTimeline.unsynced(text) else LyricsTimeline.parse(text, 0L, durationMs)
                    writeCache(key, kind, text)
                    LyricsLoadResult.Loaded(timeline)
                }
            }
        } catch (e: Exception) {
            LyricsLoadResult.Offline
        }
    }

    private fun searchAndPick(
        title: String,
        artist: String,
        durationMs: Long?,
        fieldOnly: Boolean,
    ): Pair<String, String>? {
        val url =
            if (fieldOnly) {
                "https://lrclib.net/api/search?track_name=" + URLEncoder.encode(title, "UTF-8")
            } else {
                buildString {
                    append("https://lrclib.net/api/search?track_name=")
                    append(URLEncoder.encode(title, "UTF-8"))
                    append("&artist_name=")
                    append(URLEncoder.encode(artist, "UTF-8"))
                }
            }
        val request = Request.Builder().url(url).header("User-Agent", "Earix/0.1 (Android)").build()
        val response = client.newCall(request).execute()
        if (!response.isSuccessful) return null
        val body = response.body?.string() ?: return null
        val arr = JSONArray(body)
        if (arr.length() == 0) return null
        val best = pickBest(arr, durationMs) ?: return null
        val synced = best.optString("syncedLyrics").takeIf { it.isNotBlank() }
        val plain = best.optString("plainLyrics").takeIf { it.isNotBlank() }
        return when {
            synced != null -> "synced" to synced
            plain != null -> "plain" to plain
            else -> null
        }
    }

    private fun exactGet(title: String, artist: String, durationMs: Long): Pair<String, String>? {
        val url =
            buildString {
                append("https://lrclib.net/api/get?track_name=")
                append(URLEncoder.encode(title, "UTF-8"))
                append("&artist_name=")
                append(URLEncoder.encode(artist, "UTF-8"))
                append("&duration=")
                append(durationMs / 1000)
            }
        val request = Request.Builder().url(url).header("User-Agent", "Earix/0.1 (Android)").build()
        val response = client.newCall(request).execute()
        if (!response.isSuccessful) return null
        val body = response.body?.string() ?: return null
        val json = JSONObject(body)
        val synced = json.optString("syncedLyrics").takeIf { it.isNotBlank() }
        val plain = json.optString("plainLyrics").takeIf { it.isNotBlank() }
        return when {
            synced != null -> "synced" to synced
            plain != null -> "plain" to plain
            else -> null
        }
    }

    private fun pickBest(arr: JSONArray, durationMs: Long?): JSONObject? {
        var best: JSONObject? = null
        var bestScore: Int? = null
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val synced = obj.optString("syncedLyrics").takeIf { it.isNotBlank() }
            val plain = obj.optString("plainLyrics").takeIf { it.isNotBlank() }
            if (synced == null && plain == null) continue
            val entryDuration = obj.optDouble("duration", -1.0)
            val diff =
                if (durationMs != null && durationMs > 0 && entryDuration >= 0) {
                    kotlin.math.abs(entryDuration * 1000 - durationMs.toDouble())
                } else {
                    0.0
                }
            if (durationMs != null && durationMs > 0 && entryDuration >= 0 && diff > 30_000.0) continue
            // score: lower better; synced preferred (0 vs 1), then diff, then -id
            val id = obj.optLong("id", 0L)
            val syncRank = if (synced != null) 0 else 1
            val scoreKey = syncRank * 1_000_000_000 + diff.toInt() - (id / 1000).toInt()
            if (best == null || scoreKey < (bestScore ?: Int.MAX_VALUE)) {
                best = obj
                bestScore = scoreKey
            }
        }
        return best
    }

    private fun cacheKey(title: String, artist: String, durationMs: Long?, videoId: String?): String {
        val id = videoId?.takeIf { LYRIC_ID.matches(it) }
        return id ?: (title + "|" + artist + "|" + (durationMs ?: 0)).hashCode().toString()
    }

    private fun readCache(key: String, durationMs: Long?): LyricsLoadResult? {
        val dir = cacheDir ?: return null
        val file = File(dir, "$key.lrc")
        if (!file.isFile) return null
        val raw = runCatching { file.readText() }.getOrNull() ?: return null
        val parts = raw.split("\n", limit = 2)
        if (parts.size < 2) return null
        val kind = parts[0]
        val text = parts[1]
        return when (kind) {
            "plain" -> LyricsLoadResult.Loaded(LyricsTimeline.unsynced(text))
            "synced" ->
                runCatching { LyricsLoadResult.Loaded(LyricsTimeline.parse(text, 0L, durationMs)) }.getOrNull()
            else -> null
        }
    }

    private fun writeCache(key: String, kind: String, text: String) {
        val dir = cacheDir ?: return
        dir.mkdirs()
        runCatching { File(dir, "$key.lrc").writeText("$kind\n$text") }
    }

    private fun clean(s: String): String =
        s.replace(Regex("\\s*\\(feat[^)]*\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*ft\\.?\\s.*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("[&]"), "and")
            .trim()

    private companion object {
        val LYRIC_ID = Regex("^[A-Za-z0-9_-]{11}$")
    }
}

fun LyricsTimeline.unsynced(text: String): LyricsTimeline = LyricsTimeline.unsynced(text)
