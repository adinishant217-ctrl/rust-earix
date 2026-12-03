package app.earix.data

/** One validated track read from a playlist file. */
data class ImportedTrack(
    val videoId: String,
    val title: String,
    val artist: String,
    val durationMs: Long?,
)

data class PlaylistImportResult(
    val tracks: List<ImportedTrack>,
    val rejected: Int,
    val duplicates: Int,
    val truncated: Boolean,
)

/**
 * Reads a playlist file into queue-ready tracks.
 *
 * The supported formats are the two that exist in the wild and need no network
 * lookup: M3U/M3U8 (`#EXTINF` for the title and duration, YouTube URLs or bare
 * video ids as entries) and a plain newline-separated list of the same.
 *
 * Validation is strict on purpose:
 *  - an entry only counts when it contains an eleven-character YouTube id, in a
 *    `watch?v=`, `youtu.be`, `shorts` or `embed` URL or on its own;
 *  - repeated ids collapse to one, so a shuffled or re-exported file cannot
 *    double a queue;
 *  - ids already in the current queue are skipped, which is what preserves the
 *    queue the user already has;
 *  - the list is capped, so a hostile or accidental huge file cannot exhaust
 *    memory.
 *
 * A line this parser does not understand is counted as rejected, never guessed
 * at: an import report that says "12 added, 3 skipped" is honest, while a silent
 * best-effort would not be.
 */
object PlaylistImport {
    const val MAX_TRACKS: Int = 2_000

    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

    fun parse(
        text: String,
        knownIds: Set<String> = emptySet(),
    ): PlaylistImportResult {
        if (text.isBlank()) return PlaylistImportResult(emptyList(), 0, 0, false)

        val tracks = mutableListOf<ImportedTrack>()
        val seen = HashSet<String>(knownIds)
        var rejected = 0
        var duplicates = 0
        var truncated = false

        var pendingTitle: String? = null
        var pendingDurationMs: Long? = null

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            if (line.startsWith("#EXTINF", ignoreCase = true)) {
                val meta = parseExtInf(line)
                pendingTitle = meta.first
                pendingDurationMs = meta.second
                continue
            }
            if (line.startsWith("#")) {
                // #EXTM3U, #EXTALB, comments, blank directives.
                continue
            }

            val videoId = videoIdOf(line)
            if (videoId == null) {
                rejected++
                pendingTitle = null
                pendingDurationMs = null
                continue
            }

            if (!seen.add(videoId)) {
                duplicates++
                pendingTitle = null
                pendingDurationMs = null
                continue
            }

            if (tracks.size >= MAX_TRACKS) {
                truncated = true
                break
            }

            val title = pendingTitle
            val artist = ""
            tracks +=
                ImportedTrack(
                    videoId = videoId,
                    title = title ?: videoId,
                    artist = artist,
                    durationMs = pendingDurationMs,
                )
            pendingTitle = null
            pendingDurationMs = null
        }

        return PlaylistImportResult(tracks, rejected, duplicates, truncated)
    }

    /** `#EXTINF:213,Artist - Title` → (title, 213_000). */
    private fun parseExtInf(line: String): Pair<String?, Long?> {
        val payload = line.substringAfter(':', "")
        // `-1` is the standard "unknown" marker in an EXTINF line.
        val seconds = payload.substringBefore(',').trim().toLongOrNull()?.takeIf { it > 0 }
        val rawTitle = payload.substringAfter(',', "").trim()
        if (rawTitle.isEmpty()) return null to seconds?.times(1_000)
        val separator = rawTitle.indexOf(" - ")
        return if (separator > 0) {
            val artist = rawTitle.substring(0, separator).trim()
            val title = rawTitle.substring(separator + 3).trim()
            // Keep the title only; the artist is already part of it in the file
            // and the queue's artist field is filled from resolution metadata.
            (title.ifBlank { artist }).ifBlank { null } to seconds?.times(1_000)
        } else {
            rawTitle to seconds?.times(1_000)
        }
    }

    /** The eleven-character id in a supported YouTube URL or a bare id. */
    fun videoIdOf(value: String): String? {
        val trimmed = value.trim()
        if (VIDEO_ID.matches(trimmed)) return trimmed

        val withoutScheme = trimmed.substringAfter("://", trimmed)
        val authority = withoutScheme.substringBefore('/').substringBefore('?')
        val host = authority.substringAfter('@').substringBefore(':').lowercase()
        // A `v=` query on somebody else's site is not a YouTube track.
        val youtubeHost =
            host == "youtube.com" ||
                host.endsWith(".youtube.com") ||
                host == "youtu.be" ||
                host.endsWith(".youtu.be")
        if (!youtubeHost) return null

        val path = withoutScheme.substringAfter('/', "")
        val fromQuery = queryParam(trimmed, "v")
        if (fromQuery != null && VIDEO_ID.matches(fromQuery)) return fromQuery

        if (host == "youtu.be" || host.endsWith(".youtu.be")) {
            val id = path.substringBefore('?').substringBefore('&')
            if (VIDEO_ID.matches(id)) return id
        }
        for (prefix in listOf("shorts/", "embed/", "v/", "live/")) {
            if (path.startsWith(prefix)) {
                val id = path.removePrefix(prefix).substringBefore('?').substringBefore('&')
                if (VIDEO_ID.matches(id)) return id
            }
        }
        return null
    }

    private fun queryParam(
        url: String,
        name: String,
    ): String? {
        val query = url.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return null
        return query
            .split('&')
            .firstOrNull { it.substringBefore('=') == name }
            ?.substringAfter('=', "")
            ?.substringBefore('&')
    }
}
