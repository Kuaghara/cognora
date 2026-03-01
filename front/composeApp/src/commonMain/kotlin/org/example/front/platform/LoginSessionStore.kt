package org.example.front.platform

import kotlinx.serialization.Serializable

@Serializable
data class LoginSessionData(
    val username: String,
    val password: String
)

expect object LoginSessionStore {
    fun load(): LoginSessionData?
    fun save(data: LoginSessionData)
    fun clear()
}
