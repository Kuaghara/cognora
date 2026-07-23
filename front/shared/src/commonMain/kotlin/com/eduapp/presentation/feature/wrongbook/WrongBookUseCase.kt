package com.eduapp.presentation.feature.wrongbook

import com.eduapp.data.remote.WrongBookApi

class WrongBookUseCase(private val wrongBookApi: WrongBookApi) {
    suspend fun getItems(userId: Long) = wrongBookApi.getWrongBook(userId)
    suspend fun deleteItem(userId: Long, itemId: Long) = wrongBookApi.deleteWrongBookItem(userId, itemId)
}
