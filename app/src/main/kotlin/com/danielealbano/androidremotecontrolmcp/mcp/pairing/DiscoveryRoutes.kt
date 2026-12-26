package com.danielealbano.androidremotecontrolmcp.mcp.pairing

import com.danielealbano.androidremotecontrolmcp.mcp.clientIp
import com.danielealbano.androidremotecontrolmcp.mcp.oauth.ApprovalState
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentLength
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** The paths a computer without a token may call. */
internal val PAIRING_PATHS = setOf("/pair/start", "/pair/confirm", "/pair/status")

/** The routes a computer gets approved through, and `/device`: who this is and every address it has right now. */
internal fun Route.installDiscoveryRoutes(access: DiscoveryAccess) {
    post("/pair/start") {
        val clientIp = call.clientIp()
        call.answerPairing { body ->
            val started =
                access.pairing.start(body.text("computerId"), body.text("name"), body.text("commitment"), clientIp)
            if (started == null) {
                HttpStatusCode.TooManyRequests to error("Too many requests for approval, try again in a few minutes")
            } else {
                HttpStatusCode.OK to
                    buildJsonObject {
                        put("pairingId", started.pairingId)
                        put("deviceNonce", started.deviceNonce)
                        put("deviceId", access.deviceId)
                        put("deviceName", access.deviceName)
                    }
            }
        }
    }
    post("/pair/confirm") {
        call.answerPairing { body ->
            if (access.pairing.confirm(body.text("pairingId"), body.text("computerNonce"))) {
                HttpStatusCode.OK to state(ApprovalState.PENDING)
            } else {
                HttpStatusCode.Conflict to error("This request for approval is not open")
            }
        }
    }
    post("/pair/status") {
        call.answerPairing { body ->
            val status = access.pairing.status(body.text("pairingId"))
            HttpStatusCode.OK to state(status.state, status.token)
        }
    }
    get("/device") {
        call.respondJson(
            HttpStatusCode.OK,
            buildJsonObject {
                put("id", access.deviceId)
                put("name", access.deviceName)
                putJsonArray("addresses") { access.addresses().forEach { add(it) } }
            },
        )
    }
}

/** Answers with what [handle] makes of the request's JSON object, or 400 when that is not as it should be. */
private suspend fun ApplicationCall.answerPairing(handle: suspend (JsonObject) -> Pair<HttpStatusCode, JsonObject>) {
    val length = request.contentLength()
    // Anyone on the network can send these, so nothing long or of unknown length is read
    if (length == null || length > MAX_BODY_BYTES) {
        respondJson(HttpStatusCode.PayloadTooLarge, error("The request is too long or has no length"))
        return
    }
    val (status, answer) =
        try {
            handle(Json.parseToJsonElement(receiveText()).jsonObject)
        } catch (invalidRequest: IllegalArgumentException) {
            HttpStatusCode.BadRequest to error("Invalid request: ${invalidRequest.message}")
        }
    respondJson(status, answer)
}

private suspend fun ApplicationCall.respondJson(
    status: HttpStatusCode,
    content: JsonObject,
) = respondText(content.toString(), ContentType.Application.Json, status)

private fun error(message: String): JsonObject = buildJsonObject { put("error", message) }

private fun state(
    state: ApprovalState,
    token: String? = null,
): JsonObject =
    buildJsonObject {
        put("state", state.name.lowercase())
        token?.let { put("token", it) }
    }

private fun JsonObject.text(name: String): String {
    val value = requireNotNull(this[name]) { "$name is missing" }
    return value.jsonPrimitive.content
}

private const val MAX_BODY_BYTES = 4096L
