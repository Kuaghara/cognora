package com.eduapp.backen.util

import java.time.LocalDateTime
import java.time.ZoneOffset

object UtcDateTimeFormatter {
    fun format(localDateTime: LocalDateTime): String = localDateTime.toInstant(ZoneOffset.UTC).toString()
}

