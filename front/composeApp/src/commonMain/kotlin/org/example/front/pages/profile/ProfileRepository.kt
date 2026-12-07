package org.example.front.pages.profile

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.example.front.model.ProfileUpdateRequest
import org.example.front.model.UserProfile
import org.example.front.network.EduApiClient
import org.example.front.pages.plan.planRouteStartOfWeek
import org.example.front.platform.LoginSessionData
import org.example.front.platform.LoginSessionStore
import org.example.front.platform.UserAvatarStore
import kotlin.time.Clock

internal interface ProfileRepository {
    suspend fun loadProfile(
        user: UserProfile?,
        cachedAvatarBase64: String?
    ): Result<ProfileLoadResult>

    suspend fun saveProfile(
        userId: Long,
        form: ProfileEditForm,
        customAvatarBase64: String?
    ): Result<ProfileSaveResult>
}

internal class DefaultProfileRepository(
    private val apiClient: EduApiClient
) : ProfileRepository {
    override suspend fun loadProfile(
        user: UserProfile?,
        cachedAvatarBase64: String?
    ): Result<ProfileLoadResult> {
        return runCatching {
            val userId = user?.userId
            val today = Clock.System.now()
                .toLocalDateTime(TimeZone.currentSystemDefault())
                .date
            val todayKey = today.toString()
            val weekStart = planRouteStartOfWeek(today).toString()

            val weekPlans = if (userId != null) {
                apiClient.getWeekPlans(userId = userId, weekStart = weekStart)
                    .getOrThrow()
                    .tasks
            } else {
                emptyList()
            }
            val weekly = if (userId != null) {
                apiClient.getWeeklyReport(userId)
                    .getOrThrow()
            } else {
                null
            }
            val todayTasks = weekPlans.count { task ->
                task.startDate <= todayKey && task.endDate >= todayKey
            }
            ProfileLoadResult(
                user = user,
                customAvatarBase64 = cachedAvatarBase64
                    ?: userId?.let(UserAvatarStore::load),
                learningSummary = ProfileLearningSummary(
                    todayTaskCount = todayTasks,
                    activeLongTermCount = weekPlans.count { it.isLongTerm },
                    weekPlannedCount = weekPlans.size,
                    todayCreatedCount = todayTasks,
                    weeklyProblemCount = weekly?.totalProblems ?: 0,
                    weeklyCorrectCount = weekly?.correctProblems ?: 0,
                    weeklyReciteCount = weekly?.totalRecites ?: 0,
                    weeklyProblemAccuracy = if (weekly != null && weekly.totalProblems > 0) {
                        weekly.correctProblems.toDouble() / weekly.totalProblems * 100.0
                    } else {
                        0.0
                    },
                    weeklyReciteAccuracy = weekly?.avgReciteAccuracy ?: 0.0
                )
            )
        }
    }

    override suspend fun saveProfile(
        userId: Long,
        form: ProfileEditForm,
        customAvatarBase64: String?
    ): Result<ProfileSaveResult> {
        val username = form.username.trim()
        val displayName = form.displayName.trim()
        val currentPassword = form.currentPassword.trim().ifBlank { null }
        val newPassword = form.newPassword.trim().ifBlank { null }
        val effectiveAvatarKey = if (
            form.avatarKey == "custom" &&
            !customAvatarBase64.isNullOrBlank()
        ) {
            "custom"
        } else {
            form.avatarKey
        }

        return apiClient.updateProfile(
            ProfileUpdateRequest(
                userId = userId,
                username = username,
                displayName = displayName,
                avatarKey = effectiveAvatarKey,
                currentPassword = currentPassword,
                newPassword = newPassword
            )
        ).map { updated ->
            val latestCustomAvatar = customAvatarBase64
                ?.takeIf { effectiveAvatarKey == "custom" && it.isNotBlank() }
            if (latestCustomAvatar == null) {
                UserAvatarStore.clear(userId)
            } else {
                UserAvatarStore.save(userId, latestCustomAvatar)
            }
            if (LoginSessionStore.load() != null) {
                LoginSessionStore.save(LoginSessionData(username = username))
            }
            ProfileSaveResult(
                user = updated,
                customAvatarBase64 = latestCustomAvatar
            )
        }
    }
}