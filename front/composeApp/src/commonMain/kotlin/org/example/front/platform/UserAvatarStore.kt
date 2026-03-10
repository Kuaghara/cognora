package org.example.front.platform

expect object UserAvatarStore {
    fun load(userId: Long): String?
    fun save(userId: Long, base64Image: String)
    fun clear(userId: Long)
}

