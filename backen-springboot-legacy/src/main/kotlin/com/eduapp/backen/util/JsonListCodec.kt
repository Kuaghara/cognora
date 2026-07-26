package com.eduapp.backen.util

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue

object JsonListCodec {
    private val mapper = jacksonObjectMapper()

    fun encode(values: List<String>): String = mapper.writeValueAsString(values)

    fun decode(raw: String): List<String> =
        runCatching { mapper.readValue<List<String>>(raw) }.getOrDefault(emptyList())
}

