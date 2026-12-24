package com.photor.anchor.cloud

import com.photor.anchor.contract.RecapStyle
import com.photor.anchor.core.*
import com.photor.anchor.core.DraftFailureReason.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CloudAiDraftServiceTest {
    private val pending = (DraftLifecycleReducer.reduce(
        MemoryDraft.create("draft", listOf("p"), 0),
        DraftAction.StartAiRequest(" Req-01 ", RecapStyle.CASUAL, 1)
    ) as ReduceResult.Updated).draft
    private val fence = pending.activeAiRequest!!
    private val valid = """{"requestId":" Req-01 ","title":"江边","description":"散步","tags":["旅行"],"modelTag":"m"}"""

    private suspend fun failure(response: FixtureResponse): DraftFailureReason {
        val result = CloudAiDraftService { response }.generate(fence, pending)
        val error = result.exceptionOrNull() as CloudDraftException
        assertEquals(fence.requestId, error.requestId)
        return error.reason
    }

    @Test fun requestIdAndPayload() = runBlocking {
        val service: AiDraftService = CloudAiDraftService {
            assertEquals(" Req-01 ", it)
            FixtureResponse.Json(valid)
        }
        assertEquals(AiDraftPayload("江边", "散步", listOf("旅行"), "m"),
            service.generate(fence, pending).getOrThrow())
    }

    @Test fun staleFenceAndMismatchedEcho() = runBlocking {
        val service = CloudAiDraftService { error("stale request reached fixture") }
        assertTrue(service.generate(fence.copy(requestId = "other"), pending).isFailure)
        assertTrue(service.generate(fence.copy(targetEpoch = 1), pending).isFailure)
        assertEquals(INVALID_RESPONSE, failure(FixtureResponse.Json(valid.replace(" Req-01 ", "Req-01"))))
    }

    @Test fun invalidFieldsAndSyntax() = runBlocking {
        for (body in listOf(
            "", "{}", "null", valid.dropLast(1), valid + "{}", valid.replace("江边", " "),
            valid.replace("散步", ""), valid.replace("旅行", " "), valid.replace("\"m\"", "null"),
            valid.replace("\"江边\"", "42"), valid.replace("[\"旅行\"]", "[]"),
            valid.replace("[\"旅行\"]", "\"旅行\""), valid.replaceFirst("{", "{\"title\":\"x\",")
        )) assertEquals(body, INVALID_RESPONSE, failure(FixtureResponse.Json(body)))
    }

    @Test fun mapsFailures() = runBlocking {
        assertEquals(NETWORK_TIMEOUT, failure(FixtureResponse.Timeout))
        assertEquals(RATE_LIMITED, failure(FixtureResponse.HttpError(429)))
        assertEquals(SERVICE_UNAVAILABLE, failure(FixtureResponse.HttpError(503)))
    }
}
