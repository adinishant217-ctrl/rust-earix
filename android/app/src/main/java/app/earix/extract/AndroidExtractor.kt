package app.earix.extract

import android.util.Log
import dev.maxrave.pipepipe.extractor.NewPipe as PipePipe
import dev.maxrave.pipepipe.extractor.ServiceList as PipePipeServices
import dev.maxrave.pipepipe.extractor.services.youtube.YoutubeApiDecoder
import dev.maxrave.pipepipe.extractor.stream.StreamInfo as PipePipeStreamInfo
import org.schabi.newpipe.extractor.NewPipe as BravePipe
import org.schabi.newpipe.extractor.ServiceList as BraveServices
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo as BraveStreamInfo
import uniffi.earix_ffi.ExtractedStream
import uniffi.earix_ffi.Extraction
import uniffi.earix_ffi.HostExtractor
import uniffi.earix_ffi.StreamFailure

private const val TAG = "EarixExtract"

/**
 * Kotlin side of the Rust `HostExtractor`. One call per track, never per frame.
 *
 * A tier counts as failed when it throws or returns no formats; the next tier
 * then runs, in the recorded order.
 */
class AndroidExtractor(
    private val pipeDownloader: EarixDownloader,
    private val braveDownloader: EarixDownloader,
) : HostExtractor {

    fun init() {
        PipePipe.init(pipeDownloader)
        BravePipe.init(braveDownloader)
    }

    override fun extract(videoId: String): Extraction {
        val tried = mutableListOf<String>()

        tried += TierPlan.LOCAL
        pipePipe(videoId, TierPlan.LOCAL)?.let { return it }

        tried += TierPlan.REMOTE
        // Clearing the decoder sends signature and n-challenge work to api.pipepipe.dev.
        runCatching { YoutubeApiDecoder.setLocalDecoder(null) }
        pipePipe(videoId, TierPlan.REMOTE)?.let { return it }

        tried += TierPlan.BRAVE
        brave(videoId)?.let { return it }

        throw StreamFailure.TierExhausted(tried)
    }

    private fun pipePipe(videoId: String, tier: String): Extraction? =
        runCatching {
            val info =
                PipePipeStreamInfo.getInfo(
                    PipePipeServices.YouTube,
                    "https://music.youtube.com/watch?v=$videoId",
                )
            buildExtraction(
                info.audioStreams + info.videoStreams + info.videoOnlyStreams,
                tier,
            )
        }.onFailure { Log.w(TAG, "pipepipe tier failed: ${it.javaClass.simpleName} ${it.message}") }
            .getOrNull()
            ?.takeIf { it.formats.isNotEmpty() }

    private fun brave(videoId: String): Extraction? =
        runCatching {
            val info =
                BraveStreamInfo.getInfo(
                    BraveServices.YouTube,
                    "https://www.youtube.com/watch?v=$videoId",
                )
            buildExtraction(
                info.audioStreams + info.videoStreams + info.videoOnlyStreams,
                TierPlan.BRAVE,
            )
        }.onFailure { Log.w(TAG, "brave tier failed: ${it.javaClass.simpleName} ${it.message}") }
            .getOrNull()
            ?.takeIf { it.formats.isNotEmpty() }

    private fun buildExtraction(
        streams: List<org.schabi.newpipe.extractor.stream.Stream>,
        tier: String,
    ): Extraction {
        val formats =
            streams.mapNotNull { stream ->
                val itag = stream.itagItem?.id ?: return@mapNotNull null
                val isAudio = stream is AudioStream
                ExtractedStream(
                    itag = itag,
                    url = stream.content,
                    mime = stream.format?.mimeType ?: "",
                    codecs = null,
                    bitrate = stream.bitrate,
                    sampleRate = null,
                    contentLength = null,
                    loudnessDb = null,
                    isAudio = isAudio,
                    isManifest = !stream.isUrl,
                )
            }
        return Extraction(
            formats = formats,
            // NewPipe does not surface streamingData.expiresInSeconds. Six hours is
            // conservative and forces a re-resolve well before YouTube's ~6h window
            // ends; a 403 refreshes earlier anyway.
            expiresInSeconds = 6L * 60L * 60L,
            cpn = null,
            tier = tier,
        )
    }
}
