package org.example.front.pages.plan

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.datetime.LocalDate
import org.example.front.model.PlanCreateRequest
import org.example.front.model.PlanPatchRequest
import org.example.front.model.SpaceItem
import org.example.front.model.StudyPlanItem
import org.example.front.pages.space.dDayLabel
import org.example.front.pages.space.goalText
import org.example.front.pages.space.targetExamDateText

internal data class PlanLoadData(
    val tasks: List<PlanUiTask>,
    val countdown: PlanCountdown?,
    val warning: String? = null
)

internal interface PlanUseCase {
    suspend fun load(userId: Long, weekStart: LocalDate): Result<PlanLoadData>
    suspend fun createPlan(
        userId: Long,
        title: String,
        type: PlanType,
        startDate: LocalDate,
        endDate: LocalDate,
        isLongTerm: Boolean
    ): Result<PlanUiTask>

    suspend fun updatePlan(
        userId: Long,
        planId: Long,
        title: String,
        type: PlanType,
        startDate: LocalDate,
        endDate: LocalDate,
        isLongTerm: Boolean
    ): Result<PlanUiTask>

    suspend fun completePlan(userId: Long, planId: Long): Result<PlanUiTask>
    suspend fun deletePlan(userId: Long, planId: Long): Result<Unit>
    suspend fun updateCountdown(
        userId: Long,
        targetDate: LocalDate,
        goal: String
    ): Result<PlanCountdown>

    suspend fun deleteCountdown(userId: Long): Result<Unit>
}

internal class DefaultPlanUseCase(
    private val repository: PlanRepository,
    private val todayProvider: () -> LocalDate = ::currentPlanDate
) : PlanUseCase {
    override suspend fun load(
        userId: Long,
        weekStart: LocalDate
    ): Result<PlanLoadData> = coroutineScope {
        if (userId <= 0L) {
            return@coroutineScope Result.failure(
                IllegalStateException("请先登录后查看学习计划")
            )
        }

        val weekPlansDeferred = async {
            repository.getWeekPlans(
                userId = userId,
                weekStart = weekStart.toString()
            )
        }
        val spaceDeferred = async {
            repository.getCurrentSpace(userId)
        }

        val weekPlansResult = weekPlansDeferred.await()
        val spaceResult = spaceDeferred.await()
        val weekPlans = weekPlansResult.getOrElse { error ->
            val message = error.message
                ?.takeIf { it.isNotBlank() }
                ?: "周计划加载失败"
            return@coroutineScope Result.failure(IllegalStateException(message, error))
        }

        val mappedTasks = weekPlans.tasks.map { it.toUiTaskOrNull() }
        val invalidTaskCount = mappedTasks.count { it == null }
        val warnings = buildList {
            if (invalidTaskCount > 0) {
                add("有 $invalidTaskCount 条计划的类型或日期无效，已忽略")
            }
            spaceResult.exceptionOrNull()?.message
                ?.takeIf { it.isNotBlank() }
                ?.let { add("目标倒数日加载失败：$it") }
        }

        Result.success(
            PlanLoadData(
                tasks = toActivePlanTasks(mappedTasks.filterNotNull()),
                countdown = spaceResult.getOrNull()?.toPlanCountdown(),
                warning = warnings.takeIf { it.isNotEmpty() }?.joinToString("；")
            )
        )
    }

    override suspend fun createPlan(
        userId: Long,
        title: String,
        type: PlanType,
        startDate: LocalDate,
        endDate: LocalDate,
        isLongTerm: Boolean
    ): Result<PlanUiTask> {
        val normalizedTitle = title.trim()
        val normalizedEndDate = if (isLongTerm) endDate else startDate
        validatePlan(
            title = normalizedTitle,
            startDate = startDate,
            endDate = normalizedEndDate
        ).exceptionOrNull()?.let { return Result.failure(it) }

        return repository.createPlan(
            PlanCreateRequest(
                userId = userId,
                planType = type.toBackendPlanType(),
                title = normalizedTitle,
                startDate = startDate.toString(),
                endDate = normalizedEndDate.toString(),
                isLongTerm = isLongTerm
            )
        ).mapCatching { created ->
            created.toValidUiTask()
        }
    }

    override suspend fun updatePlan(
        userId: Long,
        planId: Long,
        title: String,
        type: PlanType,
        startDate: LocalDate,
        endDate: LocalDate,
        isLongTerm: Boolean
    ): Result<PlanUiTask> {
        val normalizedTitle = title.trim()
        val normalizedEndDate = if (isLongTerm) endDate else startDate
        validatePlan(
            title = normalizedTitle,
            startDate = startDate,
            endDate = normalizedEndDate
        ).exceptionOrNull()?.let { return Result.failure(it) }

        return repository.updatePlan(
            planId = planId,
            request = PlanPatchRequest(
                userId = userId,
                planType = type.toBackendPlanType(),
                title = normalizedTitle,
                startDate = startDate.toString(),
                endDate = normalizedEndDate.toString(),
                isLongTerm = isLongTerm
            )
        ).mapCatching { updated ->
            updated.toValidUiTask()
        }
    }

    override suspend fun completePlan(userId: Long, planId: Long): Result<PlanUiTask> {
        return repository.updatePlan(
            planId = planId,
            request = PlanPatchRequest(
                userId = userId,
                status = "COMPLETED"
            )
        ).mapCatching { completed ->
            completed.toValidUiTask()
        }
    }

    override suspend fun deletePlan(userId: Long, planId: Long): Result<Unit> {
        return repository.deletePlanTask(userId = userId, taskId = planId)
    }

    override suspend fun updateCountdown(
        userId: Long,
        targetDate: LocalDate,
        goal: String
    ): Result<PlanCountdown> {
        if (targetDate < todayProvider()) {
            return Result.failure(IllegalArgumentException("目标日期不能早于今天"))
        }
        val normalizedGoal = goal.trim()
        if (normalizedGoal.isBlank()) {
            return Result.failure(IllegalArgumentException("目标不能为空"))
        }

        val space = repository.getCurrentSpace(userId).getOrElse { error ->
            return Result.failure(error)
        }
        return repository.updateSpaceCountdown(
            spaceId = space.id,
            userId = userId,
            targetDate = targetDate.toString(),
            goal = normalizedGoal
        ).mapCatching { updated ->
            updated.toPlanCountdown()
                ?: error("目标倒数日更新后缺少目标日期")
        }
    }

    override suspend fun deleteCountdown(userId: Long): Result<Unit> {
        val space = repository.getCurrentSpace(userId).getOrElse { error ->
            return Result.failure(error)
        }
        return repository.clearSpaceCountdown(spaceId = space.id, userId = userId)
    }

    private fun validatePlan(
        title: String,
        startDate: LocalDate,
        endDate: LocalDate
    ): Result<Unit> {
        if (title.isBlank()) {
            return Result.failure(IllegalArgumentException("计划内容不能为空"))
        }
        if (endDate < startDate) {
            return Result.failure(IllegalArgumentException("结束日期不能早于开始日期"))
        }
        return Result.success(Unit)
    }
}

private fun StudyPlanItem.toValidUiTask(): PlanUiTask {
    return toUiTaskOrNull()
        ?: error("服务端返回的计划类型或日期无效")
}

private fun SpaceItem.toPlanCountdown(): PlanCountdown? {
    val targetDate = targetExamDateText() ?: return null
    return PlanCountdown(
        dDay = dDayLabel().orEmpty().ifBlank { "--" },
        targetDate = targetDate,
        goal = goalText().orEmpty()
    )
}
