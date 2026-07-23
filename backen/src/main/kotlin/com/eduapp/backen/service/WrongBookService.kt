package com.eduapp.backen.service

import com.eduapp.backen.domain.model.WrongBookSnapshot
import com.eduapp.backen.dto.request.WrongBookPhotoAddRequest
import com.eduapp.backen.dto.request.WrongBookPatchRequest
import com.eduapp.backen.dto.response.WrongBookPhotoAddResponse
import com.eduapp.backen.dto.response.WrongBookItemResponse
import com.eduapp.backen.exception.BadRequestException
import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.repository.KnowledgeTagRepository
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.repository.WrongBookRow
import com.eduapp.backen.repository.WrongBookRepository
import com.eduapp.backen.util.UtcDateTimeFormatter
import org.springframework.stereotype.Service

/**
 * 错题本服务，管理错题的增删改查、AI文本清洗、知识点标签联动和推荐自动刷新。
 */
@Service
class WrongBookService(
    private val userRepository: UserRepository,
    private val learningSpaceService: LearningSpaceService,
    private val wrongBookRepository: WrongBookRepository,
    private val wrongBookTextCleanerService: WrongBookTextCleanerService,
    private val knowledgeTagRepository: KnowledgeTagRepository,
    private val recommendationService: RecommendationService
) {
    // 查询用户在当前空间的所有错题
    fun list(userId: Long): List<WrongBookItemResponse> {
        userRepository.ensureUser(userId)
        val activeSpaceId = learningSpaceService.requireActiveSpaceId(userId)
        return wrongBookRepository.findByUser(userId, activeSpaceId).map(::toWrongBookItemResponse)
    }

    // 拍照添加错题，包含AI清洗、标签统计和推荐刷新
    fun addPhoto(request: WrongBookPhotoAddRequest): WrongBookPhotoAddResponse {
        userRepository.ensureUser(request.userId)
        val activeSpaceId = learningSpaceService.requireActiveSpaceId(request.userId)

        val cleaned = wrongBookTextCleanerService.clean(
            questionTextRaw = request.questionTextRaw,
            wrongAnswerRaw = request.wrongAnswerRaw,
            correctAnswerRaw = request.correctAnswerRaw
        )

        val knowledgeTag = request.knowledgeTag?.trim()?.takeIf { it.isNotBlank() } ?: DEFAULT_PHOTO_KNOWLEDGE_TAG
        val saved = wrongBookRepository.upsert(
            WrongBookSnapshot(
                userId = request.userId,
                sourceType = PHOTO_SOURCE_TYPE,
                sourceRecordId = request.sourceRecordId ?: 0L,
                questionText = cleaned.questionText,
                wrongAnswer = cleaned.wrongAnswer,
                correctAnswer = cleaned.correctAnswer,
                knowledgeTag = knowledgeTag,
                errorCount = 1,
                priority = DEFAULT_PRIORITY,
                note = null,
                cleanedByAi = cleaned.cleanedByAi,
                cleanConfidence = cleaned.cleanConfidence
            ),
            spaceId = activeSpaceId
        )

        knowledgeTagRepository.increaseWrongCount(request.userId, listOf(knowledgeTag))
        recommendationService.refreshRecommendations(request.userId)

        return WrongBookPhotoAddResponse(
            id = saved.id,
            sourceType = saved.sourceType,
            questionText = saved.questionText,
            wrongAnswer = saved.wrongAnswer,
            correctAnswer = saved.correctAnswer,
            knowledgeTag = saved.knowledgeTag,
            priority = saved.priority,
            note = saved.note,
            cleanedByAi = saved.cleanedByAi,
            cleanConfidence = saved.cleanConfidence,
            errorCount = saved.errorCount,
            updatedAt = UtcDateTimeFormatter.format(saved.updatedAt)
        )
    }

    // 部分更新错题的知识标签、优先级或备注
    fun update(id: Long, request: WrongBookPatchRequest?): WrongBookItemResponse {
        val patch = request ?: throw BadRequestException("请求体不能为空")
        val userId = patch.userId ?: throw BadRequestException("用户编号不能为空")
        userRepository.ensureUser(userId)
        val activeSpaceId = learningSpaceService.requireActiveSpaceId(userId)

        val knowledgeTag = patch.knowledgeTag?.trim()
        if (patch.hasKnowledgeTag && knowledgeTag.isNullOrBlank()) {
            throw BadRequestException("知识点标签一旦传入就不能为空")
        }
        if (patch.hasPriority && patch.priority == null) {
            throw BadRequestException("优先级一旦传入就不能为空")
        }

        val saved = wrongBookRepository.updatePartial(
            id = id,
            userId = userId,
            spaceId = activeSpaceId,
            updateKnowledgeTag = patch.hasKnowledgeTag,
            knowledgeTag = knowledgeTag,
            updatePriority = patch.hasPriority,
            priority = patch.priority,
            updateNote = patch.hasNote,
            note = patch.note
        ) ?: throw ResourceNotFoundException("错题不存在或无权限访问")

        recommendationService.refreshRecommendations(userId)
        return toWrongBookItemResponse(saved)
    }

    // 删除指定错题并刷新推荐
    fun delete(id: Long, userId: Long): Boolean {
        userRepository.ensureUser(userId)
        val activeSpaceId = learningSpaceService.requireActiveSpaceId(userId)
        val deleted = wrongBookRepository.deleteByIdAndUser(id = id, userId = userId, spaceId = activeSpaceId)
        if (!deleted) {
            throw ResourceNotFoundException("错题不存在或无权限访问")
        }
        recommendationService.refreshRecommendations(userId)
        return true
    }

    private fun toWrongBookItemResponse(row: WrongBookRow): WrongBookItemResponse {
        return WrongBookItemResponse(
            id = row.id,
            sourceType = row.sourceType,
            questionText = row.questionText,
            wrongAnswer = row.wrongAnswer,
            correctAnswer = row.correctAnswer,
            knowledgeTag = row.knowledgeTag,
            priority = row.priority,
            note = row.note,
            cleanedByAi = row.cleanedByAi,
            cleanConfidence = row.cleanConfidence,
            errorCount = row.errorCount,
            updatedAt = UtcDateTimeFormatter.format(row.updatedAt)
        )
    }

    companion object {
        private const val PHOTO_SOURCE_TYPE = "PHOTO"
        private const val DEFAULT_PHOTO_KNOWLEDGE_TAG = "manual_photo"
        private const val DEFAULT_PRIORITY = 3
    }
}

