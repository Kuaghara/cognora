package org.example.front.pages.main

internal fun resolveCountdownDaysLabel(currentSpaceDday: String?): String {
    val raw = currentSpaceDday?.trim().orEmpty()
    return when {
        raw.startsWith("D-") -> raw.removePrefix("D-").ifBlank { "--" }
        raw.equals("D-Day", ignoreCase = true) -> "0"
        raw.startsWith("D+") -> raw.removePrefix("D+").ifBlank { "0" }
        else -> "--"
    }
}
