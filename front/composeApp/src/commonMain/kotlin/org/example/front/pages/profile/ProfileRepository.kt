package org.example.front.pages.profile

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.example.front.model.ProfileUpdateRequest
import org.example.front.model.UserProfile
import org.example.front.network.EduApiClient
import org.example.front.pages.plan.PlanStore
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
            val today = Clock.System.now()
                .toLocalDateTime(TimeZone.currentSystemDefault())
                .date
            PlanStore.ensureSeed(today)
            val summary = PlanStore.todaySummary(today)
            ProfileLoadResult(
                user = user,
                customAvatarBase64 = cachedAvatarBase64
                    ?: user?.userId?.let(UserAvatarStore::load),
                learningSummary = ProfileLearningSummary(
                    todayTaskCount = summary.todayTaskCount,
                    activeLongTermCount = summary.activeLongTermCount,
                    weekPlannedCount = summary.weekPlannedCount,
                    todayCreatedCount = summary.todayCreatedCount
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
