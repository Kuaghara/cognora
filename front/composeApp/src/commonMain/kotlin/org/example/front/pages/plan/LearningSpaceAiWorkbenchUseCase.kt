package org.example.front.pages.plan

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.example.front.model.PlanCreateRequest
import org.example.front.model.StudyPlanItem
import org.example.front.model.WrongBookItem
import kotlin.time.Clock

internal class LearningSpaceAiWorkbenchUseCase(
    private val repository: LearningSpaceAiWorkbenchRepository,
    private val mutationUseCase: LearningSpaceMutationUseCase
) {
    suspend fun generatePackage(
        userId: Long,
        currentSpaceGoal: String?,
        currentSpaceTargetDate: String?
    ): Result<AiActionPackage> = runCatching {
        val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        val today = now.date
        val weekStart = planRouteStartOfWeek(today)
        val (weekPlans, wrongBook, weeklyReport) = coroutineScope {
            val plansDeferred = async {
                repository.loadWeekPlans(userId, weekStart.toString())
            }
            val wrongBookDeferred = async {
                repository.loadWrongBook(userId)
            }
            val reportDeferred = async {
                repository.loadWeeklyReport(userId)
            }
            Triple(plansDeferred.await(), wrongBookDeferred.await(), reportDeferred.await())
        }

        val actions = mutableListOf<AiPackageAction>()
        var idSeed = 1
        fun nextId(): String = "ai-action-${idSeed++}"

        val resolvedGoal = currentSpaceGoal?.trim()?.ifBlank { null }
            ?: inferGoalFromWrongBook(wrongBook)
            ?: "阶段冲刺目标"

        if (currentSpaceTargetDate.isNullOrBlank()) {
            val targetDate = today.plus(45, DateTimeUnit.DAY)
            actions += AiPackageAction(
                id = nextId(),
                group = AiPackageGroup.TargetDate,
                type = AiPackageActionType.UpdateTargetDate,
                summary = "更新目标日：$targetDate",
                reason = "当前空间未设置目标日，先建立冲刺基线",
                goal = resolvedGoal,
                targetDate = targetDate
            )
        }

        if (weekPlans.none { it.coversDate(today) }) {
            actions += AiPackageAction(
                id = nextId(),
                group = AiPackageGroup.Plan,
                type = AiPackageActionType.CreatePlan,
                summary = "新增计划：今日主线复习",
                reason = "今日缺少可执行计划，补齐最小任务闭环",
                planType = PlanType.Review,
                title = "AI工作台：今日主线复习",
                startDate = today,
                endDate = today
            )
        }

        val topWrongTags = wrongBook
            .sortedWith(compareBy<WrongBookItem> { it.priority }.thenByDescending { it.errorCount })
            .mapNotNull { item -> item.knowledgeTag.trim().ifBlank { null } }
            .distinct()
            .take(2)
        topWrongTags.forEachIndexed { index, tag ->
            val date = today.plus(index, DateTimeUnit.DAY)
            actions += AiPackageAction(
                id = nextId(),
                group = AiPackageGroup.WrongBook,
                type = AiPackageActionType.CreatePlan,
                summary = "错题联动：$tag",
                reason = "高频错因知识点优先回环",
                planType = PlanType.Review,
                title = "AI工作台：错题专项-$tag",
                startDate = date,
                endDate = date
            )
        }

        val needReciteBoost = weeklyReport?.let {
            it.avgReciteAccuracy < 85.0 || it.totalRecites < 3
        } ?: true
        if (needReciteBoost) {
            actions += AiPackageAction(
                id = nextId(),
                group = AiPackageGroup.Recite,
                type = AiPackageActionType.CreatePlan,
                summary = "背诵联动：巩固训练",
                reason = "背诵达标率不足，补充短时巩固任务",
                planType = PlanType.Recite,
                title = "AI工作台：背诵巩固 20 分钟",
                startDate = today,
                endDate = today
            )
        }

        if (weekPlans.size >= 10) {
            val deletable = weekPlans.firstOrNull { it.title.startsWith("AI工作台：") }
                ?: weekPlans.firstOrNull {
                    it.planType.trim().uppercase() == "REVIEW" && !it.isLongTerm
                }
            if (deletable != null) {
                actions += AiPackageAction(
                    id = nextId(),
                    group = AiPackageGroup.Plan,
                    type = AiPackageActionType.DeletePlan,
                    summary = "删除计划：${deletable.title}",
                    reason = "当前周计划较多，回收低优先任务",
                    planId = deletable.id
                )
            }
        }

        if (actions.isEmpty()) {
            actions += AiPackageAction(
                id = nextId(),
                group = AiPackageGroup.Plan,
                type = AiPackageActionType.CreatePlan,
                summary = "新增计划：基础巩固",
                reason = "当前学习状态平稳，补一条基础巩固任务",
                planType = PlanType.Review,
                title = "AI工作台：基础巩固 30 分钟",
                startDate = today,
                endDate = today
            )
        }

        AiActionPackage(
            createdAtLabel = "${today.year}-${today.monthNumberText()}-${today.dayNumberText()}",
            actions = actions
        )
    }

    suspend fun executePackage(
        actions: List<AiPackageAction>,
        userId: Long,
        spaceId: Long
    ): List<AiActionReceipt> {
        val receipts = mutableListOf<AiActionReceipt>()
        actions.filter { it.enabled }.forEach { action ->
            when (action.type) {
                AiPackageActionType.CreatePlan -> {
                    val startDate = action.startDate
                    val endDate = action.endDate
                    val title = action.title.trim()
                    if (startDate == null || endDate == null || title.isBlank()) {
                        receipts += AiActionReceipt(
                            summary = action.summary,
                            success = false,
                            message = "参数不完整"
                        )
                        return@forEach
                    }
                    val createResult = repository.createPlan(
                        PlanCreateRequest(
                            userId = userId,
                            planType = action.planType.toBackendPlanType(),
                            title = title,
                            startDate = startDate.toString(),
                            endDate = endDate.toString(),
                            isLongTerm = action.isLongTerm
                        )
                    )
                    receipts += if (createResult.isSuccess) {
                        val created = createResult.getOrNull()
                        AiActionReceipt(
                            summary = action.summary,
                            success = true,
                            message = "已创建计划 #${created?.id ?: "-"}"
                        )
                    } else {
                        AiActionReceipt(
                            summary = action.summary,
                            success = false,
                            message = createResult.exceptionOrNull()?.message ?: "创建失败"
                        )
                    }
                }

                AiPackageActionType.DeletePlan -> {
                    val planId = action.planId
                    if (planId == null || planId <= 0L) {
                        receipts += AiActionReceipt(
                            summary = action.summary,
                            success = false,
                            message = "计划ID缺失"
                        )
                        return@forEach
                    }
                    val deleteResult = repository.deletePlan(userId = userId, planId = planId)
                    receipts += if (deleteResult.isSuccess) {
                        AiActionReceipt(
                            summary = action.summary,
                            success = true,
                            message = "删除成功"
                        )
                    } else {
                        AiActionReceipt(
                            summary = action.summary,
                            success = false,
                            message = deleteResult.exceptionOrNull()?.message ?: "删除失败"
                        )
                    }
                }

                AiPackageActionType.UpdateTargetDate -> {
                    val targetDate = action.targetDate?.toString()
                    val goal = action.goal.trim()
                    if (targetDate.isNullOrBlank() || goal.isBlank()) {
                        receipts += AiActionReceipt(
                            summary = action.summary,
                            success = false,
                            message = "目标日或目标为空"
                        )
                        return@forEach
                    }
                    val updateResult = mutationUseCase.updateTargetPlan(
                        userId = userId,
                        spaceId = spaceId,
                        goal = goal,
                        targetDate = targetDate
                    )
                    receipts += if (updateResult.isSuccess) {
                        AiActionReceipt(
                            summary = action.summary,
                            success = true,
                            message = "目标日已更新"
                        )
                    } else {
                        AiActionReceipt(
                            summary = action.summary,
                            success = false,
                            message = updateResult.exceptionOrNull()?.message ?: "更新失败"
                        )
                    }
                }
            }
        }
        return receipts
    }
}

private fun inferGoalFromWrongBook(wrongBook: List<WrongBookItem>): String? {
    val topTag = wrongBook
        .sortedWith(compareBy<WrongBookItem> { it.priority }.thenByDescending { it.errorCount })
        .firstOrNull()
        ?.knowledgeTag
        ?.trim()
        ?.ifBlank { null }
    return topTag?.let { "$it 提升与回环" }
}

private fun StudyPlanItem.coversDate(date: LocalDate): Boolean {
    val start = parseIsoDate(startDate) ?: return false
    val end = parseIsoDate(endDate) ?: start
    return date >= start && date <= end
}

private fun LocalDate.monthNumberText(): String =
    (month.ordinal + 1).toString().padStart(2, '0')

private fun LocalDate.dayNumberText(): String = day.toString().padStart(2, '0')
