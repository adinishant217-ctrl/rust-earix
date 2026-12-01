package app.earix.extract

import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException

/**
 * HTTP for the extractors. The reference app has the same shape; nothing here
 * attaches cookies by default, and no header is ever logged.
 */
class EarixDownloader(
    private val userAgent: String =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/124.0.0.0 Mobile Safari/537.36",
) : Downloader() {
    private val client =
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

    @Throws(IOException::class, ReCaptchaException::class)
    override fun execute(request: org.schabi.newpipe.extractor.downloader.Request): Response {
        val builder =
            Request.Builder()
                .method(request.httpMethod(), request.data()?.toRequestBody())
                .url(request.url())
                .addHeader("User-Agent", userAgent)
        request.headers().forEach { (name, values) -> values.forEach { builder.addHeader(name, it) } }

        client.newCall(builder.build()).execute().use { response ->
            if (response.code == 429) throw ReCaptchaException("rate limited", request.url())
            val body = response.body?.bytes() ?: ByteArray(0)
            val headers = response.headers.toMultimap()
            return Response(
                response.request.url.toString(),
                ByteArrayInputStream(body),
                null,
                response.code,
                response.message,
                headers,
            )
        }
    }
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
 * registration point is the PipePipe YoutubeApiDecoder and the Faraday engine is
 * the next extraction milestone.
 */
object TierPlan {
    const val LOCAL = "pipepipe-local"
    const val REMOTE = "pipepipe.dev"
    const val BRAVE = "brave"

    fun tiers(): List<String> = listOf(LOCAL, REMOTE, BRAVE)
}
