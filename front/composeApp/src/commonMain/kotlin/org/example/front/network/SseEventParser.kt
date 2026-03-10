package org.example.front.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import org.example.front.model.SseStreamEvent

object SseEventParser {

    fun parse(
        json: Json,
        eventName: String?,
        rawData: String
    ): SseStreamEvent {
        val trimmedData = rawData.trim()
        if (trimmedData == "[DONE]") {
            return SseStreamEvent(
                event = eventName?.ifBlank { "done" } ?: "done",
                done = true,
                rawData = rawData
            )
        }

        val parsedElement = runCatching { json.parseToJsonElement(trimmedData) }.getOrNull()
        if (parsedElement is JsonObject) {
            val dataObject = parsedElement["data"] as? JsonObject

            val resolvedEvent = parsedElement.stringValue("event")
                ?: parsedElement.stringValue("type")
                ?: eventName
                ?: if (!stringValue(parsedElement, dataObject, "delta", "text").isNullOrBlank()) {
                    "delta"
                } else {
                    "message"
                }

            val stage = stringValue(parsedElement, dataObject, "stage", "phase", "step")
            val progress = stringValue(parsedElement, dataObject, "progress", "status", "statusMessage")
            val field = stringValue(parsedElement, dataObject, "field")
            val delta = stringValue(
                parsedElement,
                dataObject,
                "delta",
                "text",
                "contentDelta",
                "textDelta",
                "suggestionDelta",
                "explanationDelta"
            )
            val seq = longValue(parsedElement, dataObject, "seq")

            val errorText = stringValue(parsedElement, dataObject, "error", "errorMessage")
            val message = stringValue(parsedElement, dataObject, "message") ?: progress ?: errorText

            val done = (booleanValue(parsedElement, dataObject, "done") == true) ||
                resolvedEvent.equals("final", ignoreCase = true) ||
                resolvedEvent.equals("done", ignoreCase = true) ||
                resolvedEvent.equals("complete", ignoreCase = true)

            val isError = (booleanValue(parsedElement, dataObject, "error") == true) ||
                resolvedEvent.equals("error", ignoreCase = true) ||
                !errorText.isNullOrBlank()

            val payload = resolvePayload(resolvedEvent, parsedElement)

            return SseStreamEvent(
                event = resolvedEvent,
                seq = seq,
                field = field,
                stage = stage,
                progress = progress,
                delta = delta,
                error = errorText,
                message = message,
                done = done,
                isError = isError,
                payload = payload,
                rawData = rawData
            )
        }

        return SseStreamEvent(
            event = eventName ?: "delta",
            delta = trimmedData.takeIf { it.isNotBlank() },
            message = trimmedData.takeIf { it.isNotBlank() },
            rawData = rawData
        )
    }

    private fun resolvePayload(event: String, body: JsonObject): JsonElement? {
        val explicitPayload = body["result"] ?: body["final"] ?: body["payload"]
        if (explicitPayload != null) return explicitPayload

        if (event.equals("final", ignoreCase = true) || event.equals("done", ignoreCase = true)) {
            return body["data"]
        }
        return null
    }

    private fun stringValue(
        root: JsonObject,
        nested: JsonObject?,
        vararg keys: String
    ): String? {
        keys.forEach { key ->
            (root[key] as? JsonPrimitive)?.contentOrNull?.let { return it }
            (nested?.get(key) as? JsonPrimitive)?.contentOrNull?.let { return it }
        }
        return null
    }

    private fun booleanValue(
        root: JsonObject,
        nested: JsonObject?,
        key: String
    ): Boolean? {
        return (root[key] as? JsonPrimitive)?.booleanOrNull
            ?: (nested?.get(key) as? JsonPrimitive)?.booleanOrNull
    }

    private fun longValue(
        root: JsonObject,
        nested: JsonObject?,
        key: String
    ): Long? {
        return (root[key] as? JsonPrimitive)?.longOrNull
            ?: (root[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
            ?: (nested?.get(key) as? JsonPrimitive)?.longOrNull
            ?: (nested?.get(key) as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
    }

    private fun JsonObject.stringValue(key: String): String? {
        return (this[key] as? JsonPrimitive)?.contentOrNull
    }
}
