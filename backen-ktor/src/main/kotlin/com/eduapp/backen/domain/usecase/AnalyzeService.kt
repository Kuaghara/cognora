package com.eduapp.backen.domain.usecase

import com.eduapp.backen.api.dto.PhotoAnalyzeResponse
import com.eduapp.backen.api.dto.ReciteAnalyzeResponse
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.exception.NoActiveSpaceException
import com.eduapp.backen.domain.exception.ResourceNotFoundException
import com.eduapp.backen.domain.model.PhotoJudgeResult
import com.eduapp.backen.domain.repository.KnowledgeTagRepository
import com.eduapp.backen.domain.repository.ProblemRecordRepository
import com.eduapp.backen.domain.repository.ReciteRecordRepository
import com.eduapp.backen.domain.repository.SpaceRepository
import com.eduapp.backen.domain.repository.UserRepository
import com.eduapp.backen.domain.repository.WrongBookRepository
import com.eduapp.backen.domain.service.PhotoRuleEngine
import com.eduapp.backen.domain.service.ReciteComparisonEngine
import com.eduapp.backen.integration.ai.PhotoJudgeGateway
import com.eduapp.backen.integration.ai.ReciteAdviceGateway
import com.eduapp.backen.util.TextCleaner
import org.slf4j.LoggerFactory
import kotlin.math.roundToInt

/**
 * AI 应用服务：拍照判题与背诵检查的核心编排层。
 *
 * ## 拍照判题——四级级联降级 (analyzePhoto)
 * ```
 * 用户请求 ──→ A. AI 带标准答案判题 (judgeWithStandard)
 *  (无标准答案) → B. AI 自行推导+判题 (judgeDirect)
 *              → C. AI 解题→用解出的答案判 (solveStandardAnswer + judgeWithStandard)
 *              → D. 规则引擎本地兜底 (PhotoRuleEngine.evaluate)
 * ```
 * 每一级失败返回 null 自动降级。confidence < 45 触发 verifyDirect 二次复核。
 * 流式版 (analyzePhotoStream) 跳过级联，直接用 DeepSeek 原生 token 级流式输出。
 *
 * ## 背诵检查——LCS + AI 增强 (analyzeRecite)
 * ```
 * 语音输入 → ReciteComparisonEngine.compare() LCS 比对
 *          → DeepSeekReciteAdviceGateway.enhanceRecite() AI 建议
 *          → 失败→规则建议兜底
 * ```
 * 低分 (<90%) 自动写入错题本 + 刷新推荐 (GenerateRecommendationsUseCase.refreshForUser)。
 *
 * ## 公共职责
 * - 用户身份校验 (requireContext: 用户存在 + 有激活空间)
 * - 结果持久化 (problem_records / recite_records 表)
 * - 观察者模式: 所有 AI 异常被 catch，不中断流程，不污染调用方
 */
class AnalyzeService(
    private val photoJudge: PhotoJudgeGateway,
    private val ruleEngine: PhotoRuleEngine,
    private val comparison: ReciteComparisonEngine,
    private val reciteAdvice: ReciteAdviceGateway,
    private val users: UserRepository,
    private val spaces: SpaceRepository,
    private val problemRecords: ProblemRecordRepository,
    private val reciteRecords: ReciteRecordRepository,
    private val wrongBook: WrongBookRepository,
    private val knowledgeTags: KnowledgeTagRepository,
    private val recommendationRefresh: GenerateRecommendationsUseCase? = null,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private companion object {
        const val LOW_ACCURACY_THRESHOLD = 85.0
        const val DIRECT_VERIFY_CONFIDENCE_THRESHOLD = 45
        const val WRONG_BOOK_TRIGGER_ACCURACY = 90.0
        const val MIN_RECITE_CHAR_COUNT = 3
    }

    // ── 拍照判题 ──────────────────────────────────────────────────────────────

    /**
     * 执行拍照判题：根据用户输入的题目、OCR 文本和可选的标准答案进行判题。
     *
     * ## 职责
     * - 校验用户激活空间上下文
     * - 根据是否提供标准答案，选择级联判题路径（带标准答案 / 不带标准答案）
     * - 捕获异常并返回友好的错误响应（不抛出）
     * - 如果 persist=true，持久化判题结果
     */
    fun analyzePhoto(userId: Long, questionText: String, ocrText: String, standardAnswer: String?, persist: Boolean): PhotoAnalyzeResponse {
        val activeSpaceId = requireContext(userId)
        val explicit = standardAnswer?.trim().orEmpty()
        val response = try {
            if (explicit.isNotBlank()) cascadeWithStandard(questionText, explicit, ocrText)
            else cascadeWithoutStandard(questionText, ocrText)
        } catch (ex: NoActiveSpaceException) {
            throw ex
        } catch (ex: ResourceNotFoundException) {
            throw ex
        } catch (ex: Throwable) {
            log.warn("photo_analyze_failed: {}", ex.message)
            PhotoAnalyzeResponse(false, 0, "FORMAT_ERROR", "判题服务暂时不可用，请稍后重试。", null, "判题服务暂时不可用，请稍后重试。", emptyList())
        }
        if (persist) persistPhotoResult(userId, activeSpaceId, questionText, ocrText, response)
        return response
    }

    /** 级别 A：用户已提供标准答案。 */
    private fun cascadeWithStandard(question: String, standard: String, ocr: String): PhotoAnalyzeResponse {
        val judged = selectFinalDirectJudge(question, ocr, photoJudge.judgeWithStandard(question, standard, ocr))
        if (judged != null) return judged.toResponse()
        // A3 规则兜底
        val rule = ruleEngine.evaluate(question, standard, ocr)
        return PhotoAnalyzeResponse(rule.isCorrect, rule.score, rule.errorType.name, rule.explanation, standard, rule.explanation, rule.knowledgeTags)
    }

    /** 级别 B/C/D：未提供标准答案。 */
    private fun cascadeWithoutStandard(question: String, ocr: String): PhotoAnalyzeResponse {
        // B: AI 直判
        val direct = selectFinalDirectJudge(question, ocr, photoJudge.judgeDirect(question, ocr))
        if (direct != null && direct.standardAnswer.isNotBlank()) return direct.toResponse()

        // C: AI 先解题再判题
        var solvedStandard = ""
        var solvedProcess = ""
        if (!photoJudge.isTemporarilyUnavailable()) {
            photoJudge.solveStandardAnswer(question)?.let { (ans, process) ->
                solvedStandard = ans
                solvedProcess = process
            }
            if (solvedStandard.isNotBlank()) {
                val judge2 = selectFinalDirectJudge(question, ocr, photoJudge.judgeWithStandard(question, solvedStandard, ocr))
                if (judge2 != null) {
                    val explanation = listOfNotNull(
                        solvedProcess.takeIf { it.isNotBlank() }?.let { "AI解题思路：$it" },
                        judge2.explanation.takeIf { it.isNotBlank() },
                    ).joinToString("\n")
                    return judge2.copy(explanation = explanation).toResponse()
                }
            }
        }

        // D: 规则引擎兜底
        val ruleDerived = ruleEngine.tryDeriveStandardAnswer(question)
        val fallbackStandard = solvedStandard.ifBlank { ruleDerived?.first.orEmpty() }
        val fallbackProcess = solvedProcess.ifBlank { ruleDerived?.second.orEmpty() }
        if (fallbackStandard.isBlank()) {
            return PhotoAnalyzeResponse(false, 0, "FORMAT_ERROR", "暂时无法确定标准答案，请补充题目信息或提供标准答案后重试。", null, null, emptyList())
        }
        val fallbackRule = ruleEngine.evaluate(question, fallbackStandard, ocr)
        val enhancement = if (!photoJudge.isTemporarilyUnavailable())
            photoJudge.enhancePhoto(question, fallbackStandard, ocr, fallbackRule.explanation) else null
        val explanation = listOfNotNull(
            fallbackProcess.takeIf { it.isNotBlank() }?.let { "AI解题思路：$it" },
            enhancement?.first?.takeIf { it.isNotBlank() } ?: fallbackRule.explanation,
        ).joinToString("\n")
        val tags = (enhancement?.second ?: fallbackRule.knowledgeTags).distinct()
        return PhotoAnalyzeResponse(fallbackRule.isCorrect, fallbackRule.score, fallbackRule.errorType.name, explanation, fallbackStandard, explanation, tags)
    }

    /** 置信度不足时二次复核，取置信度更高者。 */
    private fun selectFinalDirectJudge(question: String, ocr: String, result: PhotoJudgeResult?): PhotoJudgeResult? {
        if (result == null || result.standardAnswer.isBlank()) return null
        if (!shouldVerify(result)) return result
        val verified = photoJudge.verifyDirect(question, ocr, result)
        return if (verified != null && verified.confidence >= result.confidence) verified else result
    }

    private fun shouldVerify(r: PhotoJudgeResult): Boolean =
        r.confidence < DIRECT_VERIFY_CONFIDENCE_THRESHOLD || (r.errorType == "FORMAT_ERROR" && r.score < 60)

/**
 * 将领域判题结果映射为 API 响应 DTO，供路由层在流式判题完成后构造响应。
 * 放在顶层而非类内部，便于跨文件调用。
 */
internal fun PhotoJudgeResult.toResponse() =
    PhotoAnalyzeResponse(isCorrect, score, errorType, explanation, standardAnswer, explanation, knowledgeTags)

    /**
     * 持久化拍照判题结果到问题记录表。
     *
     * ## 职责
     * - 将判题响应写入 problemRecords 存储
     * - 静默处理写入异常，仅记录日志，不抛出
     */
    /** 暴露给路由层：流式判题完成后持久化拍照记录。内部解析用户激活空间。 */
    fun persistStreamedPhotoResult(userId: Long, questionText: String, ocrText: String, response: PhotoAnalyzeResponse) {
        val spaceId = runCatching { requireContext(userId) }.getOrNull() ?: return
        persistPhotoResult(userId, spaceId, questionText, ocrText, response)
    }

    private fun persistPhotoResult(userId: Long, spaceId: Long, questionText: String, ocrText: String, response: PhotoAnalyzeResponse) {
        runCatching {
            problemRecords.insert(userId, spaceId, questionText, ocrText, response.standardAnswer.orEmpty(), response.isCorrect, response.score, response.errorType, response.explanation, response.knowledgeTags)
        }.onFailure { log.warn("persist_photo_failed: {}", it.message) }
    }

    // ── 背诵检查 ──────────────────────────────────────────────────────────────

    /**
     * 执行背诵检查：将语音识别文本与标准文本进行比对，计算准确率并生成建议。
     *
     * ## 职责
     * - 校验用户激活空间上下文
     * - 对 ASR 文本进行预处理（规范化、长度校验）
     * - 使用 LCS 算法比对标准文本与 ASR 文本
     * - 调用 AI 增强建议（降级容忍）
     * - 如果 persist=true，持久化背诵结果并触发错题本更新
     */
    fun analyzeRecite(userId: Long, standardText: String, asrText: String, persist: Boolean): ReciteAnalyzeResponse {
        val activeSpaceId = requireContext(userId)
        val normalizedAsr = TextCleaner.normalize(asrText)
        if (normalizedAsr.isBlank()) throw BadRequestException("识别文本不能为空")
        if (normalizedAsr.length < MIN_RECITE_CHAR_COUNT) throw BadRequestException("识别文本过短")

        val cmp = comparison.compare(standardText, asrText)
        val accuracy = (cmp.accuracy.coerceIn(0.0, 100.0) * 10.0).roundToInt() / 10.0
        val aiSuggestion = runCatching { reciteAdvice.enhanceRecite(standardText, asrText, cmp.missingWords) }.getOrNull()
        val suggestion = aiSuggestion?.takeIf { it.isNotBlank() } ?: cmp.suggestion
        val response = ReciteAnalyzeResponse(accuracy, cmp.missingWords, cmp.wrongWords, suggestion, accuracy < LOW_ACCURACY_THRESHOLD)
        if (persist) persistReciteResult(userId, activeSpaceId, standardText, asrText, response)
        return response
    }

    /**
     * 持久化背诵检查结果到背诵记录表，并根据准确率触发错题本更新。
     *
     * ## 职责
     * - 将背诵结果写入 reciteRecords 存储
     * - 如果准确率低于阈值，自动加入错题本并更新知识标签错误计数
     * - 触发推荐刷新（如果推荐用例可用）
     * - 静默处理写入异常，仅记录日志
     */
    fun persistReciteResult(userId: Long, spaceId: Long, standardText: String, asrText: String, response: ReciteAnalyzeResponse) {
        val recordId = runCatching {
            reciteRecords.insert(userId, spaceId, standardText, asrText, response.accuracy, response.missingWords, response.wrongWords, response.suggestion)
        }.getOrElse {
            log.warn("persist_recite_failed: {}", it.message)
            return
        }
        if (response.accuracy < WRONG_BOOK_TRIGGER_ACCURACY) {
            runCatching {
                wrongBook.upsert(userId, spaceId, "RECITE", "recite_paragraph", asrText, standardText, "recite_dictation", recordId)
                knowledgeTags.increaseWrongCount(userId, listOf("recite_dictation"))
                runCatching { recommendationRefresh?.refreshForUser(userId) }
            }.onFailure { log.warn("recite_side_effect_failed: {}", it.message) }
        }
    }

    // ── 公共 ──────────────────────────────────────────────────────────────────

    /** 确认用户存在并返回其激活空间 id。 */
    private fun requireContext(userId: Long): Long {
        users.findById(userId) ?: throw ResourceNotFoundException("用户不存在：用户编号=$userId")
        return spaces.findActiveByUser(userId)?.id ?: throw NoActiveSpaceException("请先激活一个学习空间")
    }
}
