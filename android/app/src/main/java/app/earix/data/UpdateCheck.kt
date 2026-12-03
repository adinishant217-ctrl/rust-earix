package app.earix.data

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** A release as GitHub reports it. Nothing is downloaded here. */
data class ReleaseInfo(
    val tag: String,
    val url: String,
)

sealed interface UpdateResult {
    /** A newer release exists; `url` is its page, never a direct download. */
    data class Available(
        val installed: String,
        val latest: String,
        val url: String,
    ) : UpdateResult

    data class UpToDate(
        val installed: String,
        val latest: String,
        val url: String,
    ) : UpdateResult

    /** The repository exists but has published no release yet. */
    data class NoReleases(val installed: String) : UpdateResult

    data class Failed(
        val installed: String,
        val reason: String,
    ) : UpdateResult
}

/**
 * Version ordering for the tags GitHub releases use (`v0.2.0`, `1.0.0-beta.1`).
 *
 * Numeric segments are compared as numbers, missing segments count as zero, and
 * a prerelease sorts below the release it precedes. Nothing is inferred from a
 * tag that cannot be parsed: unreadable tags degrade to zero rather than
 * producing a fake "update available".
 */
object VersionOrder {
    fun compare(
        a: String,
        b: String,
    ): Int {
        val (coreA, preA) = split(a)
        val (coreB, preB) = split(b)
        val size = maxOf(coreA.size, coreB.size)
        for (i in 0 until size) {
            val left = coreA.getOrElse(i) { 0 }
            val right = coreB.getOrElse(i) { 0 }
            if (left != right) return if (left > right) 1 else -1
        }
        return when {
            preA == null && preB == null -> 0
            preA == null -> 1
            preB == null -> -1
            else -> preA.compareTo(preB).coerceIn(-1, 1)
        }
    }

    private fun split(raw: String): Pair<List<Int>, String?> {
        val trimmed = raw.trim().removePrefix("v").removePrefix("V").substringBefore('+')
        val core = trimmed.substringBefore('-')
        val prerelease = trimmed.substringAfter('-', "").ifEmpty { null }
        val parts =
            core.split('.').map { segment ->
                segment.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
            }
        return parts to prerelease
    }
}

/**
 * Minimal reader for the two fields of a GitHub release payload this app uses.
 *
 * The project has no JSON dependency, and adding one for two strings would be
 * more surface than value; this reads one string field at a time and handles the
 * escapes a URL or tag can contain. A missing or malformed field returns null,
 * which the checker reports as "unreadable" instead of inventing a version.
 */
object ReleaseJson {
    fun stringField(
        json: String,
        field: String,
    ): String? {
        val key = "\"$field\""
        var index = json.indexOf(key)
        while (index >= 0) {
            var cursor = index + key.length
            while (cursor < json.length && json[cursor].isWhitespace()) cursor++
            if (cursor < json.length && json[cursor] == ':') {
                cursor++
                while (cursor < json.length && json[cursor].isWhitespace()) cursor++
                if (cursor < json.length && json[cursor] == '"') {
                    return readString(json, cursor + 1)
                }
            }
            index = json.indexOf(key, index + key.length)
        }
        return null
    }

    private fun readString(
        json: String,
        start: Int,
    ): String? {
        val out = StringBuilder()
        var i = start
        while (i < json.length) {
            val ch = json[i]
            when {
                ch == '"' -> return out.toString()
                ch == '\\' && i + 1 < json.length -> {
                    when (val escaped = json[i + 1]) {
                        '"', '\\', '/' -> out.append(escaped)
                        'n' -> out.append('\n')
                        't' -> out.append('\t')
                        'r' -> out.append('\r')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'u' -> {
                            val hex = json.substring(i + 2, minOf(i + 6, json.length))
                            hex.toIntOrNull(16)?.let { out.append(it.toChar()) }
                            i += 4
                        }
                        else -> out.append(escaped)
                    }
                    i += 2
                }
                else -> {
                    out.append(ch)
                    i++
                }
            }
        }
        return null
    }
}

/**
 * Checks the project's own GitHub releases for a newer version.
 *
 * There is no in-app updater and none is invented here: the check reports the
 * installed and published versions, and the only action it offers is opening the
 * release page in a browser. Nothing is downloaded or installed.
 *
 * A 404 means the repository has no published release, which is reported as
 * such. Every other failure (offline, rate limit, unreadable payload) is a
 * failure with a reason, never a fabricated "up to date".
 */
class UpdateChecker(
    private val repository: String = "adinishant217-ctrl/rust-earix",
    private val installedVersion: String,
    private val client: OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build(),
) {
    suspend fun check(): UpdateResult =
        withContext(Dispatchers.IO) {
            val request =
                Request
                    .Builder()
                    .url("https://api.github.com/repos/$repository/releases/latest")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "Earix-Android/$installedVersion")
                    .build()
            runCatching {
                client.newCall(request).execute().use { response ->
                    when {
                        response.code == 404 -> UpdateResult.NoReleases(installedVersion)
                        !response.isSuccessful ->
                            UpdateResult.Failed(
                                installedVersion,
                                "GitHub answered HTTP ${response.code}",
                            )
                        else -> {
                            val body = response.body?.string().orEmpty()
                            val tag = ReleaseJson.stringField(body, "tag_name")
                            if (tag.isNullOrBlank()) {
                                UpdateResult.Failed(installedVersion, "the release listing was unreadable")
                            } else {
                                val url =
                                    ReleaseJson.stringField(body, "html_url")
                                        ?: "https://github.com/$repository/releases"
                                evaluate(installedVersion, ReleaseInfo(tag, url))
                            }
                        }
                    }
                }
            }.getOrElse { error ->
                UpdateResult.Failed(installedVersion, error.message ?: "the check could not reach GitHub")
            }
        }

    companion object {
        fun evaluate(
            installed: String,
            release: ReleaseInfo,
        ): UpdateResult =
            if (VersionOrder.compare(release.tag, installed) > 0) {
                UpdateResult.Available(installed, release.tag, release.url)
            } else {
                UpdateResult.UpToDate(installed, release.tag, release.url)
            }
    }
}
