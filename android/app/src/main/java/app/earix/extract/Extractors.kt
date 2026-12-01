package app.earix.extract

import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response as OkResponse

private const val USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/124.0.0.0 Mobile Safari/537.36"

/** One HTTP client for both extractors. No cookie is attached and no header is ever logged. */
private val httpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
}

private fun okRequest(
    method: String,
    url: String,
    data: ByteArray?,
    headers: Map<String, List<String>>,
): okhttp3.Request {
    val builder =
        okhttp3.Request.Builder()
            .method(method, data?.toRequestBody())
            .url(url)
            .addHeader("User-Agent", USER_AGENT)
    headers.forEach { (name, values) -> values.forEach { builder.addHeader(name, it) } }
    return builder.build()
}

/**
 * HTTP for BravePipe (org.schabi.newpipe.extractor).
 *
 * A 429 becomes a ReCaptchaException so the extractor reports it as a real
 * failure instead of parsing the challenge page as a result.
 */
class EarixDownloader : org.schabi.newpipe.extractor.downloader.Downloader() {
    override fun execute(
        request: org.schabi.newpipe.extractor.downloader.Request,
    ): org.schabi.newpipe.extractor.downloader.Response {
        val call =
            httpClient.newCall(
                okRequest(request.httpMethod(), request.url(), request.dataToSend(), request.headers()),
            )
        call.execute().use { response ->
            if (response.code == 429) {
                throw org.schabi.newpipe.extractor.exceptions.ReCaptchaException(
                    "rate limited",
                    request.url(),
                )
            }
            return org.schabi.newpipe.extractor.downloader.Response(
                response.code,
                response.message,
                response.headers.toMultimap(),
                response.body?.string() ?: "",
                response.request.url.toString(),
            )
        }
    }
}

/**
 * The same HTTP engine for PipePipe, whose fork keeps its own downloader types
 * and requires the async entry point as well.
 */
class PipePipeDownloader : dev.maxrave.pipepipe.extractor.downloader.Downloader() {
    override fun execute(
        request: dev.maxrave.pipepipe.extractor.downloader.Request,
    ): dev.maxrave.pipepipe.extractor.downloader.Response {
        val call =
            httpClient.newCall(
                okRequest(request.httpMethod(), request.url(), request.dataToSend(), request.headers()),
            )
        call.execute().use { response ->
            if (response.code == 429) {
                throw dev.maxrave.pipepipe.extractor.exceptions.ReCaptchaException(
                    "rate limited",
                    request.url(),
                )
            }
            return pipeResponse(response, response.body?.bytes() ?: ByteArray(0))
        }
    }

    override fun executeAsync(
        request: dev.maxrave.pipepipe.extractor.downloader.Request,
        callback: dev.maxrave.pipepipe.extractor.downloader.Downloader.AsyncCallback,
    ): dev.maxrave.pipepipe.extractor.downloader.CancellableCall {
        val call =
            httpClient.newCall(
                okRequest(request.httpMethod(), request.url(), request.dataToSend(), request.headers()),
            )
        val cancellable = dev.maxrave.pipepipe.extractor.downloader.CancellableCall(call)
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: java.io.IOException) {
                    cancellable.setFinished()
                    callback.onError(e)
                }

                override fun onResponse(call: Call, response: OkResponse) {
                    response.use {
                        cancellable.setFinished()
                        callback.onSuccess(pipeResponse(it, it.body?.bytes() ?: ByteArray(0)))
                    }
                }
            },
        )
        return cancellable
    }

    private fun pipeResponse(
        response: OkResponse,
        bytes: ByteArray,
    ): dev.maxrave.pipepipe.extractor.downloader.Response =
        dev.maxrave.pipepipe.extractor.downloader.Response(
            response.code,
            response.message,
            response.headers.toMultimap(),
            bytes.toString(Charsets.UTF_8),
            bytes,
            response.request.url.toString(),
        )
}

/**
 * The extraction order, kept explicit so a tier cannot silently disappear.
 *
 * Tier 1 and 2 are the same extractor with a different decoder registration:
 * tier 1 lets PipePipe solve ciphers on device, tier 2 clears the local decoder
 * so challenges go to api.pipepipe.dev. Tier 3 is a different extractor.
 *
 * NOTE: the on-device Faraday/QuickJS cipher engine from the reference is not
 * ported yet; tier 1 therefore uses whatever decoder PipePipe ships with. The
 * registration point is [dev.maxrave.pipepipe.extractor.services.youtube.YoutubeApiDecoder]
 * and the Faraday engine is the next extraction milestone.
 */
object TierPlan {
    const val LOCAL = "pipepipe-local"
    const val REMOTE = "pipepipe.dev"
    const val BRAVE = "brave"

    fun tiers(): List<String> = listOf(LOCAL, REMOTE, BRAVE)
}
