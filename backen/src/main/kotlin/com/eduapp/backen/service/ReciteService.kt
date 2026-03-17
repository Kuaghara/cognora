package com.eduapp.backen.service

import com.eduapp.backen.dto.response.ReciteHistoryItemResponse
import com.eduapp.backen.repository.ReciteRecordDetailRow
import com.eduapp.backen.repository.ReciteRecordRepository
import com.eduapp.backen.util.RequestIdContext
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import kotlin.math.roundToInt

@Service
class ReciteService(
    private val reciteRecordRepository: ReciteRecordRepository,
    private val learningSpaceService: LearningSpaceService
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun listHistory(userId: Long, limit: Int): List<ReciteHistoryItemResponse> {
        val startNanos = System.nanoTime()
        val normalizedLimit = limit.coerceIn(1, MAX_LIMIT)
        val activeSpaceId = learningSpaceService.requireActiveSpaceId(userId)

        // Keep sorting in service layer to avoid unstable ordering when repository implementation changes.
        val rows = reciteRecordRepository.findRecentByUser(userId, activeSpaceId, normalizedLimit)
            .sortedWith(compareByDescending<ReciteRecordDetailRow> { it.createdAt }.thenByDescending { it.id })

        val result = rows.map {
            ReciteHistoryItemResponse(
                id = it.id,
                createdAt = it.createdAt.toString(),
                accuracy = normalizeAccuracy(it.accuracy),
                missingCount = it.missingWords.size,
                wrongCount = it.wrongWords.size,
                referencePreview = buildReferencePreview(it.referenceText)
            )
        }

        log.info(
            "recite_history requestId={} userId={} limit={} resultCount={} durationMs={}",
            RequestIdContext.get(),
            userId,
            normalizedLimit,
            result.size,
            (System.nanoTime() - startNanos) / 1_000_000
        )
        return result
    }

    private fun buildReferencePreview(referenceText: String): String {
        val normalized = referenceText.trim()
        if (normalized.length <= PREVIEW_LIMIT) return normalized
        return normalized.take(PREVIEW_LIMIT) + "..."
    }

    private fun normalizeAccuracy(accuracy: Double): Double {
        val bounded = accuracy.coerceIn(0.0, 100.0)
        return (bounded * 10.0).roundToInt() / 10.0
    }

    companion object {
        private const val MAX_LIMIT = 50
        private const val PREVIEW_LIMIT = 24
    }
}
