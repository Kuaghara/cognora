package com.eduapp.backen.util

import kotlinx.serialization.json.Json

object JsonListCodec {
    private val json = Json

    fun encode(values: List<String>): String = json.encodeToString(values)

    fun decode(raw: String): List<String> = runCatching {
        json.decodeFromString<List<String>>(raw)
    }.getOrDefault(emptyList())
}
