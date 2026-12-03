package app.earix.data

import app.earix.settings.SettingsKeys
import java.nio.charset.StandardCharsets
import java.util.zip.CRC32

/** What a backup file says about itself, before anything is restored. */
data class BackupSummary(
    val createdAtMs: Long,
    val appVersion: String,
    val settingsCount: Int,
    val historyCount: Int,
    val queueTracks: Int,
    val skippedLines: Int,
)

/** The decoded contents of a backup. Nothing here has touched storage yet. */
data class BackupPayload(
    val summary: BackupSummary,
    val settings: Map<String, String>,
    val history: List<HistoryEntry>,
    val playback: SavedPlayback?,
)

sealed interface BackupResult {
    data class Ok(val payload: BackupPayload) : BackupResult

    /** The file is not a backup this build can restore; `reason` is user-facing. */
    data class Invalid(val reason: String) : BackupResult
}

/**
 * The on-disk backup format, version 1.
 *
 * Deliberately line-based and dependency-free, like the other stores, so the
 * exact bytes can be round-tripped by a JVM test. A file is:
 *
 * ```
 * EARIX-BACKUP|1|<createdAtMs>|<appVersion>|<settings>|<history>|<playbackLines>
 * <key>|<escaped value>                       (settings lines)
 * <playedAt>|<id>|<title>|<artist>            (history lines)
 * <saved playback header and tracks>          (playback lines, may be zero)
 * crc|<hex crc32 of every line above>
 * ```
 *
 * The checksum is what makes truncation and hand-editing detectable: a restore
 * refuses a file whose body does not match it rather than importing half a
 * history. Counts are checked against the bytes that follow, so a chopped file
 * fails even if the checksum line somehow survived.
 *
 * The format never carries a field this build does not understand: unknown
 * settings keys are counted and skipped, so an older app cannot write nonsense
 * into a newer one.
 */
object BackupFormat {
    const val MAGIC: String = "EARIX-BACKUP"
    const val VERSION: Int = 1

    /** Refuse absurd files instead of trying to parse them into memory. */
    const val MAX_CHARS: Int = 1_000_000

    private const val HEADER_FIELDS = 7

    fun encode(
        createdAtMs: Long,
        appVersion: String,
        settings: Map<String, String>,
        history: List<HistoryEntry>,
        playback: SavedPlayback?,
    ): String {
        val historyLines = if (history.isEmpty()) emptyList() else HistoryStore.encode(history).lines()
        val playbackLines =
            playback
                ?.let {
                    PlaybackStateStore
                        .encode(it.tracks, it.index, it.positionMs, it.wasPlaying, it.savedAtMs)
                        .lines()
                }
                .orEmpty()

        val body =
            buildList {
                add(
                    listOf(
                        MAGIC,
                        VERSION.toString(),
                        createdAtMs.toString(),
                        PrefsCodec.escape(appVersion),
                        settings.size.toString(),
                        historyLines.size.toString(),
                        playbackLines.size.toString(),
                    ).joinToString("|"),
                )
                settings.forEach { (key, value) -> add("$key|${PrefsCodec.escape(value)}") }
                addAll(historyLines)
                addAll(playbackLines)
            }

        val joined = body.joinToString("\n")
        return joined + "\ncrc|" + crcHex(joined)
    }

    fun decode(raw: String?): BackupResult {
        if (raw.isNullOrBlank()) return BackupResult.Invalid("the file is empty")
        if (raw.length > MAX_CHARS) return BackupResult.Invalid("the file is too large to be a backup")

        val lines = raw.trim().lines()
        if (lines.size < 2) return BackupResult.Invalid("the file is not an Earix backup")

        val checksumLine = lines.last()
        if (!checksumLine.startsWith("crc|")) {
            return BackupResult.Invalid("the backup is incomplete (no checksum)")
        }
        val bodyLines = lines.dropLast(1)
        val body = bodyLines.joinToString("\n")
        if (crcHex(body) != checksumLine.removePrefix("crc|").trim()) {
            return BackupResult.Invalid("the backup is corrupted (checksum mismatch)")
        }

        val header = PrefsCodec.splitFields(bodyLines.first())
        if (header.size != HEADER_FIELDS) return BackupResult.Invalid("the backup header is malformed")
        if (header[0] != MAGIC) return BackupResult.Invalid("the file is not an Earix backup")
        val version = header[1].toIntOrNull()
            ?: return BackupResult.Invalid("the backup version is unreadable")
        if (version != VERSION) {
            return BackupResult.Invalid("backup version $version is not supported by this build")
        }

        val createdAt = header[2].toLongOrNull() ?: 0L
        val appVersion = header[3]
        val settingsCount = header[4].toIntOrNull()
            ?: return BackupResult.Invalid("the backup header is malformed")
        val historyCount = header[5].toIntOrNull()
            ?: return BackupResult.Invalid("the backup header is malformed")
        val playbackCount = header[6].toIntOrNull()
            ?: return BackupResult.Invalid("the backup header is malformed")

        if (settingsCount < 0 || historyCount < 0 || playbackCount < 0) {
            return BackupResult.Invalid("the backup header is malformed")
        }
        val available = bodyLines.size - 1
        if (settingsCount + historyCount + playbackCount > available) {
            return BackupResult.Invalid("the backup is truncated")
        }

        var cursor = 1
        var skipped = 0
        val settings = LinkedHashMap<String, String>()
        repeat(settingsCount) {
            val fields = PrefsCodec.splitFields(bodyLines[cursor++])
            val key = fields.firstOrNull().orEmpty()
            if (key.isBlank() || key !in SettingsKeys.ALL) {
                skipped++
            } else {
                settings[key] = fields.getOrElse(1) { "" }
            }
        }

        val historyLines = bodyLines.subList(cursor, cursor + historyCount)
        cursor += historyCount
        val history = HistoryStore.decode(historyLines.joinToString("\n"))
        skipped += (historyCount - history.size).coerceAtLeast(0)

        val playbackLines = bodyLines.subList(cursor, cursor + playbackCount)
        val playback =
            if (playbackCount == 0) {
                null
            } else {
                PlaybackStateStore.decode(playbackLines.joinToString("\n")).also {
                    if (it == null) skipped += playbackCount
                }
            }

        return BackupResult.Ok(
            BackupPayload(
                summary =
                    BackupSummary(
                        createdAtMs = createdAt,
                        appVersion = appVersion,
                        settingsCount = settings.size,
                        historyCount = history.size,
                        queueTracks = playback?.tracks?.size ?: 0,
                        skippedLines = skipped,
                    ),
                settings = settings,
                history = history,
                playback = playback,
            ),
        )
    }

    internal fun crcHex(body: String): String {
        val crc = CRC32()
        crc.update(body.toByteArray(StandardCharsets.UTF_8))
        return java.lang.Long.toHexString(crc.value)
    }
}
