package org.example.front.pages.profile

import org.example.front.model.UserProfile

internal interface ProfileUseCase {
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

internal class DefaultProfileUseCase(
    private val repository: ProfileRepository
) : ProfileUseCase {
    override suspend fun loadProfile(
        user: UserProfile?,
        cachedAvatarBase64: String?
    ): Result<ProfileLoadResult> {
        return repository.loadProfile(
            user = user,
            cachedAvatarBase64 = cachedAvatarBase64
        )
    }

    override suspend fun saveProfile(
        userId: Long,
        form: ProfileEditForm,
        customAvatarBase64: String?
    ): Result<ProfileSaveResult> {
        return repository.saveProfile(
            userId = userId,
            form = form,
            customAvatarBase64 = customAvatarBase64
        )
    }
}
