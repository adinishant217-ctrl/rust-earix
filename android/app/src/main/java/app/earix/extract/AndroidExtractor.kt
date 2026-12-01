package app.earix.extract

import android.util.Log
import dev.maxrave.pipepipe.extractor.NewPipe as PipePipe
import dev.maxrave.pipepipe.extractor.ServiceList as PipePipeServices
import dev.maxrave.pipepipe.extractor.services.youtube.YoutubeApiDecoder
import dev.maxrave.pipepipe.extractor.stream.AudioStream as PipeAudioStream
import dev.maxrave.pipepipe.extractor.stream.Stream as PipeStream
import dev.maxrave.pipepipe.extractor.stream.StreamInfo as PipeStreamInfo
import org.schabi.newpipe.extractor.NewPipe as BravePipe
import org.schabi.newpipe.extractor.ServiceList as BraveServices
import org.schabi.newpipe.extractor.stream.AudioStream as BraveAudioStream
import org.schabi.newpipe.extractor.stream.Stream as BraveStream
import org.schabi.newpipe.extractor.stream.StreamInfo as BraveStreamInfo
import uniffi.earix_ffi.ExtractedStream
import uniffi.earix_ffi.Extraction
import uniffi.earix_ffi.HostExtractor
import uniffi.earix_ffi.StreamFailure

private const val TAG = "EarixExtract"

/**
 * Kotlin side of the Rust `HostExtractor`. One call per track, never per frame.
 *
 * A tier counts as failed when it throws, returns no formats, or returns formats
 * with no inline URL (HLS-only). The next tier then runs, in the recorded order.
 */
class AndroidExtractor(
    private val pipeDownloader: PipePipeDownloader,
    private val braveDownloader: EarixDownloader,
) : HostExtractor {

    fun init() {
        PipePipe.init(pipeDownloader)
        BravePipe.init(braveDownloader)
    }

    override fun extract(videoId: String): Extraction {
        val tried = mutableListOf<String>()

        tried += TierPlan.LOCAL
        pipePipe(videoId)?.let { return it }

        tried += TierPlan.REMOTE
        // Clearing the decoder sends signature and n-challenge work to api.pipepipe.dev.
        runCatching { YoutubeApiDecoder.setLocalDecoder(null) }
        pipePipe(videoId)?.let { return it }

        tried += TierPlan.BRAVE
        brave(videoId)?.let { return it }

        throw StreamFailure.TierExhausted(tried)
    }

    private fun pipePipe(videoId: String): Extraction? =
        runCatching {
            val info =
                PipeStreamInfo.getInfo(
                    PipePipeServices.YouTube,
                    "https://music.youtube.com/watch?v=$videoId",
                )
            val streams =
                listOfNotNull(info.audioStreams, info.videoStreams, info.videoOnlyStreams).flatten()
            buildExtraction(streams.mapNotNull { it.toExtracted() }, TierPlan.LOCAL)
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
            val streams =
                listOfNotNull(info.audioStreams, info.videoStreams, info.videoOnlyStreams).flatten()
            buildExtraction(streams.mapNotNull { it.toExtracted() }, TierPlan.BRAVE)
        }.onFailure { Log.w(TAG, "brave tier failed: ${it.javaClass.simpleName} ${it.message}") }
            .getOrNull()
            ?.takeIf { it.formats.isNotEmpty() }

    private fun buildExtraction(formats: List<ExtractedStream>, tier: String): Extraction =
        Extraction(
            formats = formats,
            // Neither fork surfaces streamingData.expiresInSeconds. Six hours is
            // conservative and forces a re-resolve well before YouTube's ~6h window
            // ends; a 403 refreshes earlier anyway.
            expiresInSeconds = 6L * 60L * 60L,
            cpn = null,
            tier = tier,
        )

    private fun PipeStream.toExtracted(): ExtractedStream? {
        val itag = itagItem ?: return null
        return ExtractedStream(
            itag = itag.id.toLong(),
            url = content,
            mime = format?.mimeType ?: "",
            codecs = null,
            bitrate = itag.bitrate.toLong(),
            sampleRate = null,
            contentLength = null,
            loudnessDb = null,
            isAudio = this is PipeAudioStream,
            isManifest = !isUrl,
        )
    }

    private fun BraveStream.toExtracted(): ExtractedStream? {
        val itag = itagItem ?: return null
        return ExtractedStream(
            itag = itag.id.toLong(),
            url = content,
            mime = format?.mimeType ?: "",
            codecs = null,
            bitrate = itag.bitrate.toLong(),
            sampleRate = null,
            contentLength = null,
            loudnessDb = null,
            isAudio = this is BraveAudioStream,
            isManifest = !isUrl,
        )
    }
}
