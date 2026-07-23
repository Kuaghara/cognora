package com.eduapp.domain.repository

import com.eduapp.data.model.WrongBookAddRequest
import com.eduapp.data.model.WrongBookItem
import com.eduapp.data.model.WrongBookUpdateRequest

interface WrongBookRepository {
    suspend fun getWrongBook(userId: Long): Result<List<WrongBookItem>>
    suspend fun addWrongBookFromPhoto(request: WrongBookAddRequest): Result<WrongBookItem>
    suspend fun updateWrongBookItem(itemId: Long, request: WrongBookUpdateRequest): Result<WrongBookItem>
    suspend fun deleteWrongBookItem(userId: Long, itemId: Long): Result<Unit>
}
