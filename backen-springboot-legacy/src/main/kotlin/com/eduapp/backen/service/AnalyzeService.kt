package com.eduapp.backen.service

import com.eduapp.backen.domain.model.ErrorType
import com.eduapp.backen.domain.model.WrongBookSnapshot
import com.eduapp.backen.dto.request.PhotoAnalyzeRequest
import com.eduapp.backen.dto.request.ReciteAnalyzeRequest
import com.eduapp.backen.dto.response.PhotoAnalyzeResponse
import com.eduapp.backen.dto.response.ReciteAnalyzeResponse
import com.eduapp.backen.exception.BadRequestException
import com.eduapp.backen.integration.koog.KoogOrchestrator
import com.eduapp.backen.integration.koog.PhotoDirectJudgeResult
import com.eduapp.backen.repository.KnowledgeTagRepository
import com.eduapp.backen.repository.ProblemRecordRepository
import com.eduapp.backen.repository.ReciteRecordRepository
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.repository.WrongBookRepository
import com.eduapp.backen.util.RequestIdContext
import com.eduapp.backen.util.TextCleaner
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import kotlin.math.roundToInt

/** 拍题判题与背诵检查服务，提供4级策略级联分析、规则引擎兜底和结果自动沉淀。 */
@Service
class AnalyzeService(
    private val userRepository: UserRepository,
    private val learningSpaceService: LearningSpaceService,
    private val problemRecordRepository: ProblemRecordRepository,
    private val reciteRecordRepository: ReciteRecordRepository,
    private val wrongBookRepository: WrongBookRepository,
    private val knowledgeTagRepository: KnowledgeTagRepository,
    private val recommendationService: RecommendationService,
    private val photoRuleEngine: PhotoRuleEngine,
    private val reciteComparisonEngine: ReciteComparisonEngine,
    private val koogOrchestrator: KoogOrchestrator
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // 同步拍题判题，执行完整4级级联策略并持久化结果。
    fun analyzePhoto(request: PhotoAnalyzeRequest): PhotoAnalyzeResponse {
        val startNanos = System.nanoTime()
        return runCatching {
            analyzePhotoInternal(request, persistResult = true)
        }.onSuccess { result ->
            log.info(
                "analyze_photo_sync requestId={} userId={} durationMs={} status=ok errorType={} score={}",
                RequestIdContext.get(),
                request.userId,
                (System.nanoTime() - startNanos) / 1_000_000,
                result.errorType,
                result.score
            )
        }.onFailure { ex ->
            log.error(
                "analyze_photo_sync requestId={} userId={} durationMs={} status=error exceptionType={} message={}",
                RequestIdContext.get(),
                request.userId,
                (System.nanoTime() - startNanos) / 1_000_000,
                ex.javaClass.simpleName,
                ex.message
            )
        }.getOrElse {
            val fallbackExplanation = "判题服务暂时不可用，请稍后重试。"
            PhotoAnalyzeResponse(
                isCorrect = false,
                score = 0,
                errorType = ErrorType.FORMAT_ERROR.name,
                explanation = fallbackExplanation,
                standardAnswer = null,
                analysis = fallbackExplanation,
                knowledgeTags = listOf("系统异常")
            )
        }
    }

    // 为流式判题准备草稿，不持久化结果。
    fun analyzePhotoForStream(request: PhotoAnalyzeRequest): PhotoAnalyzeResponse {
        return runCatching {
            analyzePhotoInternal(request, persistResult = false)
        }.getOrElse {
            val fallbackExplanation = "判题服务暂时不可用，请稍后重试。"
            PhotoAnalyzeResponse(
                isCorrect = false,
                score = 0,
                errorType = ErrorType.FORMAT_ERROR.name,
                explanation = fallbackExplanation,
                standardAnswer = null,
                analysis = fallbackExplanation,
                knowledgeTags = listOf("系统异常")
            )
        }
    }

    // 持久化拍题判题结果到作答记录表。
    fun persistPhotoResult(request: PhotoAnalyzeRequest, response: PhotoAnalyzeResponse) {
        val activeSpaceId = learningSpaceService.requireActiveSpaceId(request.userId)
        problemRecordRepository.insert(
            userId = request.userId,
            spaceId = activeSpaceId,
            questionText = request.questionText,
            ocrText = request.ocrText,
            standardAnswer = response.standardAnswer.orEmpty(),
            isCorrect = response.isCorrect,
            score = response.score,
            errorType = response.errorType,
            explanation = response.explanation,
            knowledgeTags = response.knowledgeTags
        )
    }

    private fun analyzePhotoInternal(
        request: PhotoAnalyzeRequest,
        persistResult: Boolean
    ): PhotoAnalyzeResponse {
        userRepository.ensureUser(request.userId)
        val activeSpaceId = learningSpaceService.requireActiveSpaceId(request.userId)

        val explicitStandardAnswer = request.standardAnswer?.trim().orEmpty()

        // 1) 用户给了标准答案：优先走模型判题（按标准答案），规则层只兜底。
        if (explicitStandardAnswer.isNotBlank()) {
            val koogWithStd = koogOrchestrator.judgePhotoWithStandard(
                question = request.questionText,
                standardAnswer = explicitStandardAnswer,
                studentAnswer = request.ocrText
            )
            val finalKoogWithStd = selectFinalDirectJudge(request, koogWithStd)
            if (finalKoogWithStd != null) {
                return buildPhotoResponse(
                    request = request,
                    spaceId = activeSpaceId,
                    isCorrect = finalKoogWithStd.isCorrect,
                    score = finalKoogWithStd.score,
                    errorType = finalKoogWithStd.errorType,
                    explanation = finalKoogWithStd.explanation.ifBlank { "AI 已完成判题。" },
                    knowledgeTags = finalKoogWithStd.knowledgeTags.ifEmpty { listOf("AI判题") },
                    standardAnswer = explicitStandardAnswer,
                    persistResult = persistResult
                )
            }

            val fallbackRule = photoRuleEngine.evaluate(
                questionText = request.questionText,
                standardAnswer = explicitStandardAnswer,
                studentAnswer = request.ocrText
            )
            return buildPhotoResponse(
                request = request,
                spaceId = activeSpaceId,
                isCorrect = fallbackRule.isCorrect,
                score = fallbackRule.score,
                errorType = fallbackRule.errorType.name,
                explanation = fallbackRule.explanation,
                knowledgeTags = fallbackRule.knowledgeTags,
                standardAnswer = explicitStandardAnswer,
                persistResult = persistResult
            )
        }

        // 2) 用户未提供标准答案：先走模型直判（模型自主解题并判题）。
        val direct = koogOrchestrator.judgePhotoDirect(
            question = request.questionText,
            studentAnswer = request.ocrText
        )
        val finalDirect = selectFinalDirectJudge(request, direct)
        if (finalDirect != null) {
            return buildPhotoResponse(
                request = request,
                spaceId = activeSpaceId,
                isCorrect = finalDirect.isCorrect,
                score = finalDirect.score,
                errorType = finalDirect.errorType,
                explanation = finalDirect.explanation.ifBlank { "AI 已完成判题。" },
                knowledgeTags = finalDirect.knowledgeTags.ifEmpty { listOf("AI判题") },
                standardAnswer = finalDirect.standardAnswer,
                persistResult = persistResult
            )
        }

        val koogTemporarilyUnavailable = koogOrchestrator.isTemporarilyUnavailable()

        // 3) 模型直判失败：先生成标准答案，再按标准答案判题。
        val solved = if (koogTemporarilyUnavailable) null else koogOrchestrator.solvePhotoStandardAnswer(request.questionText)
        val solvedStandard = solved?.first.orEmpty()
        val solvedProcess = solved?.second.orEmpty()

        if (solvedStandard.isNotBlank()) {
            val koogBySolved = koogOrchestrator.judgePhotoWithStandard(
                question = request.questionText,
                standardAnswer = solvedStandard,
                studentAnswer = request.ocrText
            )
            val finalKoogBySolved = selectFinalDirectJudge(request, koogBySolved)
            if (finalKoogBySolved != null) {
                val explanation = buildDirectExplanation(solvedProcess, finalKoogBySolved.explanation)
                return buildPhotoResponse(
                    request = request,
                    spaceId = activeSpaceId,
                    isCorrect = finalKoogBySolved.isCorrect,
                    score = finalKoogBySolved.score,
                    errorType = finalKoogBySolved.errorType,
                    explanation = explanation,
                    knowledgeTags = finalKoogBySolved.knowledgeTags.ifEmpty { listOf("AI判题") },
                    standardAnswer = solvedStandard,
                    persistResult = persistResult
                )
            }
        }

        // 4) 最后兜底：规则层尝试推导标准答案并判题。
        val ruleDerived = photoRuleEngine.tryDeriveStandardAnswer(request.questionText)
        val fallbackStandard = solvedStandard.ifBlank { ruleDerived?.first.orEmpty() }
        val fallbackProcess = solvedProcess.ifBlank { ruleDerived?.second.orEmpty() }

        if (fallbackStandard.isBlank()) {
            val fallbackExplanation = if (koogTemporarilyUnavailable) {
                "AI判题服务当前响应超时，请稍后重试。你也可以手动补充标准答案后再判题。"
            } else {
                "当前无法生成可用的标准答案，请重试或手动补充标准答案后再判题。"
            }
            return PhotoAnalyzeResponse(
                isCorrect = false,
                score = 0,
                errorType = ErrorType.FORMAT_ERROR.name,
                explanation = fallbackExplanation,
                standardAnswer = null,
                analysis = fallbackExplanation,
                knowledgeTags = listOf("人工复核")
            )
        }

        val fallbackRule = photoRuleEngine.evaluate(
            questionText = request.questionText,
            standardAnswer = fallbackStandard,
            studentAnswer = request.ocrText
        )

        val llmEnhancement = koogOrchestrator.enhancePhoto(
            question = request.questionText,
            standardAnswer = fallbackStandard,
            studentAnswer = request.ocrText,
            ruleExplanation = fallbackRule.explanation
        )

        val explanation = buildList {
            if (fallbackProcess.isNotBlank()) add("AI解题思路：$fallbackProcess")
            add(llmEnhancement?.explanation?.takeIf { it.isNotBlank() } ?: fallbackRule.explanation)
        }.joinToString("\n")

        val knowledgeTags = (llmEnhancement?.knowledgeTags?.takeIf { it.isNotEmpty() } ?: fallbackRule.knowledgeTags).distinct()

        return buildPhotoResponse(
            request = request,
            spaceId = activeSpaceId,
            isCorrect = fallbackRule.isCorrect,
            score = fallbackRule.score,
            errorType = fallbackRule.errorType.name,
            explanation = explanation,
            knowledgeTags = knowledgeTags,
            standardAnswer = fallbackStandard,
            persistResult = persistResult
        )
    }

    // 同步背诵分析，先规则比对再AI增强建议。
    fun analyzeRecite(request: ReciteAnalyzeRequest): ReciteAnalyzeResponse {
        val startNanos = System.nanoTime()
        return try {
            userRepository.ensureUser(request.userId)
            val activeSpaceId = learningSpaceService.requireActiveSpaceId(request.userId)
            validateReciteInput(request)

            val draft = buildReciteDraft(request)
            val llmResult = koogOrchestrator.enhanceRecite(
                standardText = request.standardText,
                asrText = request.asrText,
                missingWords = draft.missingWords
            )

            val suggestion = llmResult?.suggestion?.trim()?.takeIf { it.isNotBlank() }
                ?: draft.suggestion

            val response = draft.copy(suggestion = suggestion)
            persistReciteResult(request, response, activeSpaceId)

            log.info(
                "analyze_recite requestId={} userId={} durationMs={} accuracy={} missingCount={} wrongCount={} lowAccuracy={}",
                RequestIdContext.get(),
                request.userId,
                (System.nanoTime() - startNanos) / 1_000_000,
                response.accuracy,
                response.missingWords.size,
                response.wrongWords.size,
                response.lowAccuracy
            )
            response
        } catch (ex: Exception) {
            log.warn(
                "analyze_recite requestId={} userId={} durationMs={} status=error exceptionType={} message={}",
                RequestIdContext.get(),
                request.userId,
                (System.nanoTime() - startNanos) / 1_000_000,
                ex.javaClass.simpleName,
                ex.message
            )
            throw ex
        }
    }

    // 基于规则引擎生成背诵草稿结果。
    fun buildReciteDraft(request: ReciteAnalyzeRequest): ReciteAnalyzeResponse {
        userRepository.ensureUser(request.userId)
        validateReciteInput(request)

        val ruleResult = reciteComparisonEngine.compare(
            standardText = request.standardText,
            asrText = request.asrText
        )
        val accuracy = normalizeAccuracy(ruleResult.accuracy)
        val suggestion = ruleResult.suggestion.takeIf { it.isNotBlank() } ?: DEFAULT_RECITE_SUGGESTION

        return ReciteAnalyzeResponse(
            accuracy = accuracy,
            missingWords = ruleResult.missingWords,
            wrongWords = ruleResult.wrongWords,
            suggestion = suggestion,
            lowAccuracy = accuracy < LOW_ACCURACY_THRESHOLD
        )
    }

    // 持久化背诵结果并联动错题本与推荐刷新。
    fun persistReciteResult(request: ReciteAnalyzeRequest, response: ReciteAnalyzeResponse, spaceId: Long? = null): Long {
        val activeSpaceId = spaceId ?: learningSpaceService.requireActiveSpaceId(request.userId)
        val recordId = reciteRecordRepository.insert(
            userId = request.userId,
            spaceId = activeSpaceId,
            referenceText = request.standardText,
            recitedText = request.asrText,
            accuracy = response.accuracy,
            missingWords = response.missingWords,
            wrongWords = response.wrongWords,
            suggestion = response.suggestion
        )

        if (response.accuracy < 90) {
            wrongBookRepository.upsert(
                WrongBookSnapshot(
                    userId = request.userId,
                    sourceType = "RECITE",
                    sourceRecordId = recordId,
                    questionText = "recite_paragraph",
                    wrongAnswer = request.asrText,
                    correctAnswer = request.standardText,
                    knowledgeTag = "recite_dictation",
                    errorCount = 1
                ),
                spaceId = activeSpaceId
            )
            knowledgeTagRepository.increaseWrongCount(request.userId, listOf("recite_dictation"))
            recommendationService.refreshRecommendations(request.userId)
        }
        return recordId
    }

    private fun validateReciteInput(request: ReciteAnalyzeRequest) {
        val normalizedAsr = TextCleaner.normalize(request.asrText)
        if (normalizedAsr.isBlank()) {
            throw BadRequestException("\u8bc6\u522b\u6587\u672c\u4e0d\u80fd\u4e3a\u7a7a\uff0c\u8bf7\u786e\u8ba4\u540e\u518d\u63d0\u4ea4")
        }
        if (normalizedAsr.length < MIN_RECITE_CHAR_COUNT) {
            throw BadRequestException("\u8bc6\u522b\u6587\u672c\u8fc7\u77ed\uff0c\u8bf7\u81f3\u5c11\u8f93\u5165 3 \u4e2a\u5b57\u540e\u518d\u8bd5")
        }
    }

    private fun normalizeAccuracy(rawAccuracy: Double): Double {
        val bounded = rawAccuracy.coerceIn(0.0, 100.0)
        return (bounded * 10.0).roundToInt() / 10.0
    }

    private fun selectFinalDirectJudge(
        request: PhotoAnalyzeRequest,
        direct: PhotoDirectJudgeResult?
    ): PhotoDirectJudgeResult? {
        if (direct == null || direct.standardAnswer.isBlank()) return null

        val needVerify = shouldVerifyDirectJudge(direct)
        if (!needVerify) return direct

        val verified = koogOrchestrator.verifyPhotoDirect(
            question = request.questionText,
            studentAnswer = request.ocrText,
            draft = direct
        ) ?: return direct

        if (verified.standardAnswer.isBlank()) return direct
        return if (verified.confidence >= direct.confidence) verified else direct
    }

    private fun shouldVerifyDirectJudge(direct: PhotoDirectJudgeResult): Boolean {
        val lowConfidence = direct.confidence < DIRECT_VERIFY_CONFIDENCE_THRESHOLD
        val formatWithWeakScore = direct.errorType == ErrorType.FORMAT_ERROR.name && direct.score < 60
        return lowConfidence || formatWithWeakScore
    }

    private fun buildDirectExplanation(solvedProcess: String, judgeExplanation: String): String {
        val parts = buildList {
            if (solvedProcess.isNotBlank()) add("AI解题思路：$solvedProcess")
            if (judgeExplanation.isNotBlank()) add(judgeExplanation)
        }
        return if (parts.isEmpty()) "AI 已完成判题。" else parts.joinToString("\n")
    }

    private fun buildPhotoResponse(
        request: PhotoAnalyzeRequest,
        spaceId: Long,
        isCorrect: Boolean,
        score: Int,
        errorType: String,
        explanation: String,
        knowledgeTags: List<String>,
        standardAnswer: String,
        persistResult: Boolean
    ): PhotoAnalyzeResponse {
        val response = PhotoAnalyzeResponse(
            isCorrect = isCorrect,
            score = score,
            errorType = errorType,
            explanation = explanation,
            standardAnswer = standardAnswer,
            analysis = explanation,
            knowledgeTags = knowledgeTags
        )
        if (persistResult) {
            problemRecordRepository.insert(
                userId = request.userId,
                spaceId = spaceId,
                questionText = request.questionText,
                ocrText = request.ocrText,
                standardAnswer = response.standardAnswer.orEmpty(),
                isCorrect = response.isCorrect,
                score = response.score,
                errorType = response.errorType,
                explanation = response.explanation,
                knowledgeTags = response.knowledgeTags
            )
        }
        return response
    }

    companion object {
        private const val MIN_RECITE_CHAR_COUNT = 3
        private const val LOW_ACCURACY_THRESHOLD = 85.0
        private const val DIRECT_VERIFY_CONFIDENCE_THRESHOLD = 45
        private const val DEFAULT_RECITE_SUGGESTION =
            "\u80cc\u8bf5\u57fa\u672c\u5b8c\u6210\uff0c\u5efa\u8bae\u91cd\u70b9\u590d\u4e60\u6f0f\u8bfb\u8bcd\u5e76\u653e\u6162\u8bed\u901f\u3002"
    }
}
