package com.eduapp.backen.service

import com.eduapp.backen.domain.model.ErrorType
import com.eduapp.backen.domain.model.WrongBookSnapshot
import com.eduapp.backen.dto.request.PhotoAnalyzeRequest
import com.eduapp.backen.dto.request.ReciteAnalyzeRequest
import com.eduapp.backen.dto.response.PhotoAnalyzeResponse
import com.eduapp.backen.dto.response.ReciteAnalyzeResponse
import com.eduapp.backen.integration.koog.KoogOrchestrator
import com.eduapp.backen.integration.koog.PhotoDirectJudgeResult
import com.eduapp.backen.repository.KnowledgeTagRepository
import com.eduapp.backen.repository.ProblemRecordRepository
import com.eduapp.backen.repository.ReciteRecordRepository
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.repository.WrongBookRepository
import com.eduapp.backen.util.RequestIdContext
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.concurrent.CancellationException

@Service
class AnalyzeService(
    private val userRepository: UserRepository,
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

    /**
     * 拍题流式接口（最小可用版）：
     * 先输出阶段性增量文本，再返回与同步接口一致的最终结构。
     */
    fun analyzePhotoStream(
        request: PhotoAnalyzeRequest,
        onDelta: (String) -> Unit,
        isCancelled: () -> Boolean
    ): PhotoAnalyzeResponse {
        if (isCancelled()) throw CancellationException("client disconnected")
        onDelta("正在解析题目与作答...")
        if (isCancelled()) throw CancellationException("client disconnected")

        val result = analyzePhoto(request)
        if (isCancelled()) throw CancellationException("client disconnected")
        onDelta("判题完成，正在整理讲解...")

        // 将讲解做有限分片，前端可实时渲染正文。
        result.explanation
            .take(240)
            .chunked(24)
            .forEach { chunk ->
                if (isCancelled()) throw CancellationException("client disconnected")
                onDelta(chunk)
            }

        return result
    }

    fun analyzePhoto(request: PhotoAnalyzeRequest): PhotoAnalyzeResponse {
        val startNanos = System.nanoTime()
        return runCatching {
            analyzePhotoInternal(request)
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
            PhotoAnalyzeResponse(
                isCorrect = false,
                score = 0,
                errorType = ErrorType.FORMAT_ERROR.name,
                explanation = "判题服务暂时不可用，请稍后重试。",
                knowledgeTags = listOf("系统异常")
            )
        }
    }

    private fun analyzePhotoInternal(request: PhotoAnalyzeRequest): PhotoAnalyzeResponse {
        userRepository.ensureUser(request.userId)

        val explicitStandardAnswer = request.standardAnswer?.trim().orEmpty()

        // 1) 用户给了标准答案：优先 Koog 判题（按标准答案），规则层只兜底。
        if (explicitStandardAnswer.isNotBlank()) {
            val koogWithStd = koogOrchestrator.judgePhotoWithStandard(
                question = request.questionText,
                standardAnswer = explicitStandardAnswer,
                studentAnswer = request.ocrText
            )
            val finalKoogWithStd = selectFinalDirectJudge(request, koogWithStd)
            if (finalKoogWithStd != null) {
                return persistAndBuildPhotoResponse(
                    request = request,
                    isCorrect = finalKoogWithStd.isCorrect,
                    score = finalKoogWithStd.score,
                    errorType = finalKoogWithStd.errorType,
                    explanation = finalKoogWithStd.explanation.ifBlank { "AI 已完成判题。" },
                    knowledgeTags = finalKoogWithStd.knowledgeTags.ifEmpty { listOf("AI判题") },
                    standardAnswer = explicitStandardAnswer
                )
            }

            val fallbackRule = photoRuleEngine.evaluate(
                questionText = request.questionText,
                standardAnswer = explicitStandardAnswer,
                studentAnswer = request.ocrText
            )
            return persistAndBuildPhotoResponse(
                request = request,
                isCorrect = fallbackRule.isCorrect,
                score = fallbackRule.score,
                errorType = fallbackRule.errorType.name,
                explanation = fallbackRule.explanation,
                knowledgeTags = fallbackRule.knowledgeTags,
                standardAnswer = explicitStandardAnswer
            )
        }

        // 2) 用户未提供标准答案：先 Koog 直接判题（模型自主解题+判题）。
        val direct = koogOrchestrator.judgePhotoDirect(
            question = request.questionText,
            studentAnswer = request.ocrText
        )
        val finalDirect = selectFinalDirectJudge(request, direct)
        if (finalDirect != null) {
            return persistAndBuildPhotoResponse(
                request = request,
                isCorrect = finalDirect.isCorrect,
                score = finalDirect.score,
                errorType = finalDirect.errorType,
                explanation = finalDirect.explanation.ifBlank { "AI 已完成判题。" },
                knowledgeTags = finalDirect.knowledgeTags.ifEmpty { listOf("AI判题") },
                standardAnswer = finalDirect.standardAnswer
            )
        }

        // 3) Koog 直接判题失败：Koog 先解标准答案，再 Koog 按标准答案判题。
        val solved = koogOrchestrator.solvePhotoStandardAnswer(request.questionText)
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
                return persistAndBuildPhotoResponse(
                    request = request,
                    isCorrect = finalKoogBySolved.isCorrect,
                    score = finalKoogBySolved.score,
                    errorType = finalKoogBySolved.errorType,
                    explanation = explanation,
                    knowledgeTags = finalKoogBySolved.knowledgeTags.ifEmpty { listOf("AI判题") },
                    standardAnswer = solvedStandard
                )
            }
        }

        // 4) 最后兜底：规则层尝试推导标准答案并判题。
        val ruleDerived = photoRuleEngine.tryDeriveStandardAnswer(request.questionText)
        val fallbackStandard = solvedStandard.ifBlank { ruleDerived?.first.orEmpty() }
        val fallbackProcess = solvedProcess.ifBlank { ruleDerived?.second.orEmpty() }

        if (fallbackStandard.isBlank()) {
            return PhotoAnalyzeResponse(
                isCorrect = false,
                score = 0,
                errorType = ErrorType.FORMAT_ERROR.name,
                explanation = "当前无法生成可用的标准答案，请重试或手动补充标准答案后再判题。",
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

        return persistAndBuildPhotoResponse(
            request = request,
            isCorrect = fallbackRule.isCorrect,
            score = fallbackRule.score,
            errorType = fallbackRule.errorType.name,
            explanation = explanation,
            knowledgeTags = knowledgeTags,
            standardAnswer = fallbackStandard
        )
    }

    fun analyzeRecite(request: ReciteAnalyzeRequest): ReciteAnalyzeResponse {
        userRepository.ensureUser(request.userId)

        val ruleResult = reciteComparisonEngine.compare(
            standardText = request.standardText,
            asrText = request.asrText
        )

        val llmResult = koogOrchestrator.enhanceRecite(
            standardText = request.standardText,
            asrText = request.asrText,
            missingWords = ruleResult.missingWords
        )

        val suggestion = llmResult?.suggestion?.takeIf { it.isNotBlank() }
            ?: "${ruleResult.suggestion}（模型不可用，已回退到规则建议）"

        val recordId = reciteRecordRepository.insert(
            userId = request.userId,
            referenceText = request.standardText,
            recitedText = request.asrText,
            accuracy = ruleResult.accuracy,
            missingWords = ruleResult.missingWords,
            wrongWords = ruleResult.wrongWords,
            suggestion = suggestion
        )

        if (ruleResult.accuracy < 90) {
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
                )
            )
            knowledgeTagRepository.increaseWrongCount(request.userId, listOf("recite_dictation"))
            recommendationService.refreshRecommendations(request.userId)
        }

        return ReciteAnalyzeResponse(
            accuracy = ruleResult.accuracy,
            missingWords = ruleResult.missingWords,
            wrongWords = ruleResult.wrongWords,
            suggestion = suggestion
        )
    }

    private fun selectFinalDirectJudge(
        request: PhotoAnalyzeRequest,
        direct: PhotoDirectJudgeResult?
    ): PhotoDirectJudgeResult? {
        if (direct == null || direct.standardAnswer.isBlank()) return null

        val needVerify = direct.confidence < 70 || direct.errorType == ErrorType.FORMAT_ERROR.name
        if (!needVerify) return direct

        val verified = koogOrchestrator.verifyPhotoDirect(
            question = request.questionText,
            studentAnswer = request.ocrText,
            draft = direct
        ) ?: return direct

        if (verified.standardAnswer.isBlank()) return direct
        return if (verified.confidence >= direct.confidence) verified else direct
    }

    private fun buildDirectExplanation(solvedProcess: String, judgeExplanation: String): String {
        val parts = buildList {
            if (solvedProcess.isNotBlank()) add("AI解题思路：$solvedProcess")
            if (judgeExplanation.isNotBlank()) add(judgeExplanation)
        }
        return if (parts.isEmpty()) "AI 已完成判题。" else parts.joinToString("\n")
    }

    private fun persistAndBuildPhotoResponse(
        request: PhotoAnalyzeRequest,
        isCorrect: Boolean,
        score: Int,
        errorType: String,
        explanation: String,
        knowledgeTags: List<String>,
        standardAnswer: String
    ): PhotoAnalyzeResponse {
        val recordId = problemRecordRepository.insert(
            userId = request.userId,
            questionText = request.questionText,
            ocrText = request.ocrText,
            standardAnswer = standardAnswer,
            isCorrect = isCorrect,
            score = score,
            errorType = errorType,
            explanation = explanation,
            knowledgeTags = knowledgeTags
        )

        if (!isCorrect) {
            val mainTag = knowledgeTags.firstOrNull() ?: "basic_math"
            wrongBookRepository.upsert(
                WrongBookSnapshot(
                    userId = request.userId,
                    sourceType = "PHOTO",
                    sourceRecordId = recordId,
                    questionText = request.questionText,
                    wrongAnswer = request.ocrText,
                    correctAnswer = standardAnswer,
                    knowledgeTag = mainTag,
                    errorCount = 1
                )
            )
            knowledgeTagRepository.increaseWrongCount(request.userId, knowledgeTags)
            recommendationService.refreshRecommendations(request.userId)
        }

        return PhotoAnalyzeResponse(
            isCorrect = isCorrect,
            score = score,
            errorType = errorType,
            explanation = explanation,
            knowledgeTags = knowledgeTags
        )
    }
}
