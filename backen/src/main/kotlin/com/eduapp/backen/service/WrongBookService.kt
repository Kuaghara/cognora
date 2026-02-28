package com.eduapp.backen.service

import com.eduapp.backen.dto.response.WrongBookItemResponse
import com.eduapp.backen.repository.WrongBookRepository
import com.eduapp.backen.util.UtcDateTimeFormatter
import org.springframework.stereotype.Service

@Service
class WrongBookService(
    private val wrongBookRepository: WrongBookRepository
) {
    fun list(userId: Long): List<WrongBookItemResponse> {
        return wrongBookRepository.findByUser(userId).map {
            WrongBookItemResponse(
                id = it.id,
                sourceType = it.sourceType,
                questionText = it.questionText,
                wrongAnswer = it.wrongAnswer,
                correctAnswer = it.correctAnswer,
                knowledgeTag = it.knowledgeTag,
                errorCount = it.errorCount,
                updatedAt = UtcDateTimeFormatter.format(it.updatedAt)
            )
        }
    }
}

