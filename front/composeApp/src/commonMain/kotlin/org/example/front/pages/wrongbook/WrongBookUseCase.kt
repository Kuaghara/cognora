package org.example.front.pages.wrongbook

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.example.front.model.RecommendationGenerateRequest
import org.example.front.model.RecommendationItem
import org.example.front.model.WrongBookItem
import org.example.front.model.WrongBookManualAddRequest
import org.example.front.model.WrongBookUpdateRequest

data class WrongBookLoadedData(
    val records: List<WrongBookItem>,
    val recommendations: List<RecommendationItem>,
    val availableKnowledgeTags: List<String>,
    val syncNotice: String?
)

data class WrongBookBatchDeleteResult(
    val removedIds: Set<Long>,
    val failureMessages: List<String>
) {
    val failedCount: Int
        get() = failureMessages.size
}

sealed interface RecommendationGenerationOutcome {
    data class Success(
        val items: List<RecommendationItem>,
        val notice: String
    ) : RecommendationGenerationOutcome

    data class Empty(val message: String) : RecommendationGenerationOutcome
    data class Failure(val message: String) : RecommendationGenerationOutcome
}

interface WrongBookUseCase {
    suspend fun load(userId: Long): Result<WrongBookLoadedData>

    suspend fun addManual(
        userId: Long,
        request: WrongBookManualAddRequest,
        idempotencyKey: String
    ): Result<WrongBookItem>

    suspend fun deleteRecords(
        userId: Long,
        itemIds: Set<Long>
    ): WrongBookBatchDeleteResult

    suspend fun deleteRecommendations(
        userId: Long,
        items: List<RecommendationItem>
    ): WrongBookBatchDeleteResult

    suspend fun updateRecord(
        userId: Long,
        item: WrongBookItem,
        priority: Int,
        knowledgeTag: String
    ): Result<WrongBookItem>

    suspend fun generateRecommendations(
        userId: Long,
        records: List<WrongBookItem>,
        selectedKnowledgeTags: List<String>
    ): RecommendationGenerationOutcome
}

class DefaultWrongBookUseCase(
    private val repository: WrongBookRepository
) : WrongBookUseCase {
    override suspend fun load(userId: Long): Result<WrongBookLoadedData> = coroutineScope {
        if (userId <= 0L) {
            return@coroutineScope Result.failure(
                IllegalStateException("请先登录后查看错题本")
            )
        }

        val recordsDeferred = async { repository.loadRecords(userId) }
        val knowledgeTagsDeferred = async { repository.loadKnowledgeTags(userId) }
        val recommendationsDeferred = async { repository.loadRecommendations(userId) }

        val recordsResult = recordsDeferred.await()
        val knowledgeTagsResult = knowledgeTagsDeferred.await()
        val recommendationsResult = recommendationsDeferred.await()

        val errors = buildList {
            recordsResult.exceptionOrNull()?.message
                ?.takeIf { it.isNotBlank() }
                ?.let { add("错题记录：$it") }
            knowledgeTagsResult.exceptionOrNull()?.message
                ?.takeIf { it.isNotBlank() }
                ?.let { add("知识点标签：$it") }
            recommendationsResult.exceptionOrNull()?.message
                ?.takeIf { it.isNotBlank() }
                ?.let { add("推荐题：$it") }
        }

        if (errors.size == 3) {
            return@coroutineScope Result.failure(
                IllegalStateException("错题本数据加载失败，请检查网络或后端服务")
            )
        }

        Result.success(
            WrongBookLoadedData(
                records = recordsResult.getOrElse { emptyList() },
                recommendations = recommendationsResult.getOrElse { emptyList() },
                availableKnowledgeTags = knowledgeTagsResult.getOrElse { emptyList() },
                syncNotice = if (errors.isNotEmpty()) {
                    "部分数据加载失败：${errors.joinToString("；")}"
                } else {
                    null
                }
            )
        )
    }

    override suspend fun addManual(
        userId: Long,
        request: WrongBookManualAddRequest,
        idempotencyKey: String
    ): Result<WrongBookItem> {
        if (userId <= 0L) {
            return Result.failure(IllegalStateException("请先登录后新增错题"))
        }
        val questionText = request.questionText.trim()
        if (questionText.isEmpty()) {
            return Result.failure(IllegalArgumentException("请输入题目内容"))
        }
        if (questionText.length > WRONG_BOOK_TEXT_MAX_LENGTH) {
            return Result.failure(
                IllegalArgumentException("题目不能超过 $WRONG_BOOK_TEXT_MAX_LENGTH 个字符")
            )
        }
        if (request.wrongAnswer.length > WRONG_BOOK_TEXT_MAX_LENGTH ||
            request.correctAnswer.length > WRONG_BOOK_TEXT_MAX_LENGTH
        ) {
            return Result.failure(
                IllegalArgumentException("答案不能超过 $WRONG_BOOK_TEXT_MAX_LENGTH 个字符")
            )
        }
        val normalizedTag = request.knowledgeTag.trim()
        if (normalizedTag.length > WRONG_BOOK_KNOWLEDGE_TAG_MAX_LENGTH) {
            return Result.failure(
                IllegalArgumentException(
                    "知识点不能超过 $WRONG_BOOK_KNOWLEDGE_TAG_MAX_LENGTH 个字符"
                )
            )
        }
        if (idempotencyKey.isBlank()) {
            return Result.failure(IllegalStateException("缺少 Idempotency-Key"))
        }
        return repository.addManual(
            request = request.copy(
                questionText = questionText,
                wrongAnswer = request.wrongAnswer.trim(),
                correctAnswer = request.correctAnswer.trim(),
                knowledgeTag = normalizedTag.ifBlank { "未分类" },
                priority = request.priority.coerceIn(WrongBookPriorityRange),
            ),
            idempotencyKey = idempotencyKey.trim(),
        )
    }

    override suspend fun deleteRecords(
        userId: Long,
        itemIds: Set<Long>
    ): WrongBookBatchDeleteResult {
        val removedIds = mutableSetOf<Long>()
        val failures = mutableListOf<String>()

        itemIds.forEach { itemId ->
            val result = repository.deleteRecord(userId = userId, itemId = itemId)
            if (result.isSuccess) {
                removedIds += itemId
            } else {
                failures += result.exceptionOrNull()?.message
                    ?.takeIf { it.isNotBlank() }
                    ?: "删除失败，请稍后重试"
            }
        }

        return WrongBookBatchDeleteResult(
            removedIds = removedIds.toSet(),
            failureMessages = failures.toList()
        )
    }

    override suspend fun deleteRecommendations(
        userId: Long,
        items: List<RecommendationItem>
    ): WrongBookBatchDeleteResult {
        val removedIds = mutableSetOf<Long>()
        val failures = mutableListOf<String>()

        items.forEach { item ->
            if (item.id <= 0L) {
                removedIds += item.id
                return@forEach
            }

            val result = repository.deleteRecommendation(userId = userId, itemId = item.id)
            if (result.isSuccess) {
                removedIds += item.id
            } else {
                failures += result.exceptionOrNull()?.message
                    ?.takeIf { it.isNotBlank() }
                    ?: "删除失败，请稍后重试"
            }
        }

        return WrongBookBatchDeleteResult(
            removedIds = removedIds.toSet(),
            failureMessages = failures.toList()
        )
    }

    override suspend fun updateRecord(
        userId: Long,
        item: WrongBookItem,
        priority: Int,
        knowledgeTag: String
    ): Result<WrongBookItem> {
        return repository.updateRecord(
            itemId = item.id,
            request = WrongBookUpdateRequest(
                userId = userId,
                knowledgeTag = normalizeKnowledgeTagsForSave(knowledgeTag, item.knowledgeTag),
                priority = priority.coerceIn(WrongBookPriorityRange)
            )
        )
    }

    override suspend fun generateRecommendations(
        userId: Long,
        records: List<WrongBookItem>,
        selectedKnowledgeTags: List<String>
    ): RecommendationGenerationOutcome {
        val remoteResult = repository.generateRecommendations(
            RecommendationGenerateRequest(
                userId = userId,
                knowledgeTags = selectedKnowledgeTags,
                count = 3
            )
        )
        val serverItems = remoteResult.getOrNull().orEmpty()
        if (serverItems.isNotEmpty()) {
            return RecommendationGenerationOutcome.Success(
                items = serverItems,
                notice = "已生成 ${serverItems.size} 道 AI 推荐题"
            )
        }

        val localItems = buildLocalGeneratedRecommendations(
            records = records,
            selectedTags = selectedKnowledgeTags
        )
        if (localItems.isNotEmpty()) {
            return RecommendationGenerationOutcome.Success(
                items = localItems,
                notice = "已生成 ${localItems.size} 道推荐练习题"
            )
        }

        return if (remoteResult.isSuccess) {
            RecommendationGenerationOutcome.Empty("该知识点暂时没有可生成题目，请更换后再试")
        } else {
            RecommendationGenerationOutcome.Failure("AI 推荐暂时不可用，请稍后重试")
        }
    }
}

private fun buildLocalGeneratedRecommendations(
    records: List<WrongBookItem>,
    selectedTags: List<String>
): List<RecommendationItem> {
    if (records.isEmpty()) return emptyList()

    val selectedSet = selectedTags.toSet()
    val matched = records.filter { record ->
        parseKnowledgeTags(record.knowledgeTag).any { it in selectedSet }
    }

    return matched
        .sortedWith(compareByDescending<WrongBookItem> { it.priority }.thenByDescending { it.updatedAt })
        .take(5)
        .mapIndexed { index, record ->
            val pickedTag = parseKnowledgeTags(record.knowledgeTag).firstOrNull { it in selectedSet }
                ?: selectedTags.firstOrNull()
                ?: "综合"

            RecommendationItem(
                id = -((record.id + 1) * 10 + index),
                questionText = "请围绕【$pickedTag】完成一道同类练习：\n${record.questionText.take(80)}",
                knowledgeTag = pickedTag,
                reason = "根据你选择的知识点与历史错题自动生成",
                answerText = record.correctAnswer,
                priority = record.priority.coerceIn(WrongBookPriorityRange),
                createdAt = record.updatedAt
            )
        }
}
