package photography.advisor.llm

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import photography.advisor.model.AnalysisErrorType

/**
 * OkHttp client targeting OpenAI-compatible `/chat/completions` vision endpoints.
 * Preserves injected OkHttpClient connection pools/dispatchers, supports coroutine cancellation,
 * bounds response body size, and never logs or leaks credentials or raw error payloads.
 */
class OpenAiCompatibleClient(
    private val config: VisionLlmConfig,
    baseOkHttpClient: OkHttpClient = defaultOkHttpClient(),
    private val encodeDispatcher: CoroutineDispatcher = Dispatchers.Default
) : VisionLlmClient {

    internal val httpClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(config.connectTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(config.readTimeoutMs, TimeUnit.MILLISECONDS)
        .writeTimeout(config.writeTimeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(config.callTimeoutMs, TimeUnit.MILLISECONDS)
        .build()

    override suspend fun analyzeImage(request: VisionLlmRequest): VisionLlmResponse {
        validateConfig(config)
        val endpointUrl = normalizeCompletionsUrl(config.baseUrl)
        val requestJson = withContext(encodeDispatcher) {
            val imageBase64 = Base64.getEncoder().encodeToString(request.imagePayload.jpegBytes)
            AnalysisJsonCodec.encodeChatCompletionRequest(config, request, imageBase64)
        }

        val httpRequestBuilder = Request.Builder()
            .url(endpointUrl)
            .header("Authorization", "Bearer ${config.apiKey.trim()}")
            .header("Content-Type", "application/json")
            .post(requestJson.toRequestBody(JSON_MEDIA_TYPE))

        for ((headerName, headerValue) in config.extraHeaders) {
            val trimmedName = headerName.trim()
            if (trimmedName.isNotEmpty() && !isReservedHeader(trimmedName)) {
                httpRequestBuilder.header(trimmedName, headerValue)
            }
        }

        val call = httpClient.newCall(httpRequestBuilder.build())
        val responseText = executeAsync(call)

        return try {
            withContext(encodeDispatcher) {
                val extracted = AnalysisJsonCodec.extractChatCompletionContent(responseText, config.model)
                VisionLlmResponse(
                    rawContent = extracted.content,
                    modelId = extracted.modelId
                )
            }
        } catch (e: AnalysisCodecException) {
            throw VisionLlmException(
                errorType = AnalysisErrorType.INVALID_MODEL_RESPONSE,
                message = e.message ?: "Invalid chat completion response envelope",
                cause = e
            )
        }
    }

    private suspend fun executeAsync(call: Call): String = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation {
            call.cancel()
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isCancelled) return
                val errorType = classifyIoException(e)
                cont.resumeWithException(
                    VisionLlmException(
                        errorType = errorType,
                        message = "Vision endpoint request failed (${e::class.java.simpleName})",
                        cause = e
                    )
                )
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (!resp.isSuccessful) {
                        val errorType = classifyHttpStatus(resp.code)
                        cont.resumeWithException(
                            VisionLlmException(
                                errorType = errorType,
                                message = "Vision endpoint returned HTTP ${resp.code} (${errorType.name})"
                            )
                        )
                        return
                    }

                    val bodyStr = try {
                        readBoundedUtf8Body(resp.body, MAX_RESPONSE_BODY_BYTES)
                    } catch (e: ResponseTooLargeException) {
                        if (cont.isCancelled) return
                        cont.resumeWithException(
                            VisionLlmException(
                                errorType = AnalysisErrorType.INVALID_MODEL_RESPONSE,
                                message = e.message ?: "Vision endpoint response exceeded size limit",
                                cause = e
                            )
                        )
                        return
                    } catch (e: IOException) {
                        if (cont.isCancelled) return
                        cont.resumeWithException(
                            VisionLlmException(
                                errorType = classifyIoException(e),
                                message = "Failed reading vision endpoint response (${e::class.java.simpleName})",
                                cause = e
                            )
                        )
                        return
                    }

                    cont.resume(bodyStr)
                }
            }
        })
    }

    private class ResponseTooLargeException(message: String) : IOException(message)

    companion object {
        const val MAX_RESPONSE_BODY_BYTES = 1_048_576 // 1 MiB
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val RESERVED_HEADERS = setOf("authorization", "content-type")

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder().build()

        internal fun isReservedHeader(headerName: String): Boolean =
            headerName.trim().lowercase() in RESERVED_HEADERS

        internal fun readBoundedUtf8Body(body: ResponseBody?, maxBytes: Int): String {
            if (body == null) return ""
            val contentLength = body.contentLength()
            if (contentLength > maxBytes.toLong()) {
                throw ResponseTooLargeException("Vision endpoint response exceeded $maxBytes bytes")
            }
            val buffer = ByteArray(8_192)
            val output = ByteArrayOutputStream()
            var totalRead = 0
            body.byteStream().use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    totalRead += read
                    if (totalRead > maxBytes) {
                        throw ResponseTooLargeException("Vision endpoint response exceeded $maxBytes bytes")
                    }
                    output.write(buffer, 0, read)
                }
            }
            return output.toString(Charsets.UTF_8.name())
        }

        internal fun validateConfig(config: VisionLlmConfig) {
            val trimmedUrl = config.baseUrl.trim()
            val parsedUrl = trimmedUrl.toHttpUrlOrNull()
            if (parsedUrl == null || (parsedUrl.scheme != "http" && parsedUrl.scheme != "https")) {
                throw VisionLlmException(
                    errorType = AnalysisErrorType.CONFIGURATION_ERROR,
                    message = "VisionLlmConfig.baseUrl must be a valid http(s) URL"
                )
            }
            if (config.apiKey.isBlank()) {
                throw VisionLlmException(
                    errorType = AnalysisErrorType.CONFIGURATION_ERROR,
                    message = "VisionLlmConfig.apiKey must not be blank"
                )
            }
            if (config.model.isBlank()) {
                throw VisionLlmException(
                    errorType = AnalysisErrorType.CONFIGURATION_ERROR,
                    message = "VisionLlmConfig.model must not be blank"
                )
            }
        }

        internal fun normalizeCompletionsUrl(baseUrl: String): String {
            val clean = baseUrl.trim().trimEnd('/')
            return if (clean.endsWith("/chat/completions")) {
                clean
            } else {
                "$clean/chat/completions"
            }
        }

        internal fun classifyHttpStatus(statusCode: Int): AnalysisErrorType = when (statusCode) {
            401, 403 -> AnalysisErrorType.AUTH_ERROR
            429 -> AnalysisErrorType.RATE_LIMITED
            in 500..599 -> AnalysisErrorType.NETWORK_ERROR
            in 400..499 -> AnalysisErrorType.CONFIGURATION_ERROR
            else -> AnalysisErrorType.NETWORK_ERROR
        }

        internal fun classifyIoException(e: IOException): AnalysisErrorType {
            if (e is SocketTimeoutException || e is InterruptedIOException) {
                return AnalysisErrorType.TIMEOUT
            }
            val msg = e.message?.lowercase().orEmpty()
            if ("timeout" in msg || "timed out" in msg) {
                return AnalysisErrorType.TIMEOUT
            }
            return AnalysisErrorType.NETWORK_ERROR
        }
    }
}
