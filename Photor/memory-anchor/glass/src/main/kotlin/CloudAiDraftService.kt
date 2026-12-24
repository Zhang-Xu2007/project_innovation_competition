package com.photor.anchor.cloud

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.photor.anchor.core.*
import com.photor.anchor.core.DraftFailureReason.*
import java.io.IOException
import java.net.SocketTimeoutException

sealed interface FixtureResponse {
    data class Json(val body: String) : FixtureResponse
    data class HttpError(val status: Int) : FixtureResponse
    data object Timeout : FixtureResponse
}

class CloudDraftException(override val reason: DraftFailureReason, val requestId: String) :
    Exception(reason.name), AiDraftFailure

/** Offline only. The fixture receives the original request ID and no album data. */
class CloudAiDraftService(
    private val fixture: (String) -> FixtureResponse = {
        FixtureResponse.Json("""{"title":"江边","description":"沿江散步","tags":["旅行"],"modelTag":"fixture"}""")
    }
) : AiDraftService {
    override suspend fun generate(fence: AiFence, draft: MemoryDraft): Result<AiDraftPayload> {
        fun failure(reason: DraftFailureReason) =
            Result.failure<AiDraftPayload>(CloudDraftException(reason, fence.requestId))

        if (draft.activeAiRequest != fence) return failure(INVALID_RESPONSE)
        val response = try {
            fixture(fence.requestId)
        } catch (_: SocketTimeoutException) {
            return failure(NETWORK_TIMEOUT)
        } catch (_: IOException) {
            return failure(SERVICE_UNAVAILABLE)
        }
        return when (response) {
            FixtureResponse.Timeout -> failure(NETWORK_TIMEOUT)
            is FixtureResponse.HttpError -> failure(if (response.status == 429) RATE_LIMITED else SERVICE_UNAVAILABLE)
            is FixtureResponse.Json -> try {
                Result.success(parse(response.body, fence.requestId))
            } catch (_: IOException) {
                failure(INVALID_RESPONSE)
            } catch (_: IllegalArgumentException) {
                failure(INVALID_RESPONSE)
            } catch (_: IllegalStateException) {
                failure(INVALID_RESPONSE)
            }
        }
    }

    private fun parse(body: String, requestId: String) = JsonReader(body.reader()).use { reader ->
        reader.strictness = Strictness.STRICT
        fun string(): String {
            require(reader.peek() == JsonToken.STRING)
            return reader.nextString().also { require(it.isNotBlank()) }
        }

        val seen = mutableSetOf<String>()
        var title: String? = null
        var description: String? = null
        var modelTag: String? = null
        val tags = mutableListOf<String>()
        reader.beginObject()
        while (reader.hasNext()) {
            val key = reader.nextName()
            require(seen.add(key))
            when (key) {
                "requestId" -> require(string() == requestId)
                "title" -> title = string()
                "description" -> description = string()
                "modelTag" -> modelTag = string()
                "tags" -> {
                    reader.beginArray()
                    while (reader.hasNext()) tags.add(string())
                    reader.endArray()
                }
                else -> throw IllegalArgumentException("Unexpected response field")
            }
        }
        reader.endObject()
        require(reader.peek() == JsonToken.END_DOCUMENT && tags.isNotEmpty())
        AiDraftPayload(requireNotNull(title), requireNotNull(description), tags, requireNotNull(modelTag))
    }
}
