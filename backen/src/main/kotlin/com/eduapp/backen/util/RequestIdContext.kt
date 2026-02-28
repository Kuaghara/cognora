package com.eduapp.backen.util

object RequestIdContext {
    private val requestIdHolder: ThreadLocal<String> = ThreadLocal()

    fun set(requestId: String) {
        requestIdHolder.set(requestId)
    }

    fun get(): String = requestIdHolder.get() ?: "N/A"

    fun clear() {
        requestIdHolder.remove()
    }
}

