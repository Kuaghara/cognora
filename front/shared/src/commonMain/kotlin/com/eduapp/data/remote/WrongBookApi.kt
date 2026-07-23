package com.eduapp.data.remote

import com.eduapp.data.model.WrongBookAddRequest
import com.eduapp.data.model.WrongBookItem
import com.eduapp.data.model.WrongBookUpdateRequest

class WrongBookApi(private val httpClient: EduHttpClient) {
    suspend fun getWrongBook(userId: Long): Result<List<WrongBookItem>> = httpClient.get("/api/wrongbook?userId=$userId")

    suspend fun addWrongBookFromPhoto(request: WrongBookAddRequest): Result<WrongBookItem> =
        httpClient.post("/api/wrongbook/photo/add", request, WRONG_BOOK_ADD_TIMEOUT_MILLIS)

    suspend fun updateWrongBookItem(itemId: Long, request: WrongBookUpdateRequest): Result<WrongBookItem> =
        httpClient.patch("/api/wrongbook/$itemId", request)

    suspend fun deleteWrongBookItem(userId: Long, itemId: Long): Result<Unit> =
        httpClient.delete("/api/wrongbook/$itemId?userId=$userId")

    private companion object {
        const val WRONG_BOOK_ADD_TIMEOUT_MILLIS = 25_000L
    }
}
