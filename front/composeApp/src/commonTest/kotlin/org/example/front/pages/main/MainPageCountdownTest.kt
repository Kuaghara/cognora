package org.example.front.pages.main

import kotlin.test.Test
import kotlin.test.assertEquals

class MainPageCountdownTest {
    @Test
    fun parses_d_minus() {
        assertEquals("12", resolveCountdownDaysLabel("D-12"))
    }

    @Test
    fun parses_d_day() {
        assertEquals("Day", resolveCountdownDaysLabel("D-Day"))
    }

    @Test
    fun parses_d_plus() {
        assertEquals("3", resolveCountdownDaysLabel("D+3"))
    }

    @Test
    fun falls_back_for_unknown() {
        assertEquals("--", resolveCountdownDaysLabel("unknown"))
    }
}
