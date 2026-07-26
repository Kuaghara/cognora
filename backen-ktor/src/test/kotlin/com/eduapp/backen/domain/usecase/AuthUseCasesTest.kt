package com.eduapp.backen.domain.usecase

import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.exception.ResourceNotFoundException
import com.eduapp.backen.domain.exception.UnauthorizedException
import com.eduapp.backen.domain.model.LearningSpaceRow
import com.eduapp.backen.domain.model.UserAccountRow
import com.eduapp.backen.domain.repository.SpaceRepository
import com.eduapp.backen.domain.repository.UserRepository
import org.mindrot.jbcrypt.BCrypt
import java.time.LocalDateTime
import kotlin.test.*

class AuthUseCasesTest {

    private val now = LocalDateTime.now()

    private fun fakeUser(id: Long = 1, username: String = "demo", password: String = "password", hash: String = BCrypt.hashpw(password, BCrypt.gensalt())) =
        UserAccountRow(id, username, hash, username, "book", null, now, now)

    // ── RegisterUseCase ──────────────────────────────────────────────────────

    @Test
    fun `register creates user and deletes orphan spaces`() {
        var createdUser: UserAccountRow? = null
        var deletedCount = 0
        val users = object : UserRepository {
            override fun findById(userId: Long) = createdUser
            override fun findByUsername(username: String) = null // no collision
            override fun createUser(username: String, passwordHash: String, displayName: String?, avatarKey: String, grade: String?) =
                UserAccountRow(1, username, passwordHash, displayName, avatarKey, grade, now, now).also { createdUser = it }
            override fun touchUpdatedAt(userId: Long) {}
            override fun updateProfile(userId: Long, username: String, displayName: String?, avatarKey: String, passwordHash: String?) = throw UnsupportedOperationException()
        }
        val spaces = object : SpaceRepository {
            override fun listByUser(userId: Long) = emptyList<com.eduapp.backen.domain.model.LearningSpaceRow>()
            override fun findActiveByUser(userId: Long) = null
            override fun findByIdAndUser(id: Long, userId: Long, includeDeleted: Boolean) = null
            override fun create(userId: Long, name: String, presetType: String, goal: String?, examDate: java.time.LocalDate?, activate: Boolean) = throw UnsupportedOperationException()
            override fun update(id: Long, userId: Long, name: String, goal: String?, examDate: java.time.LocalDate?) = throw UnsupportedOperationException()
            override fun activate(id: Long, userId: Long) = throw UnsupportedOperationException()
            override fun softDelete(id: Long, userId: Long) = throw UnsupportedOperationException()
            override fun hardDeleteByUser(userId: Long): Int { deletedCount++; return 1 }
        }
        val uc = RegisterUseCase(users, spaces)
        val user = uc("reguser", "pass123", "Reg", null)
        assertEquals("reguser", user.username)
        assertEquals("Reg", user.displayName)
        assertEquals("book", user.avatarKey)
        assertEquals(1, deletedCount)
    }

    @Test
    fun `register with empty username throws`() {
        val users = object : UserRepository {
            override fun findById(userId: Long) = null
            override fun findByUsername(username: String) = null
            override fun createUser(username: String, passwordHash: String, displayName: String?, avatarKey: String, grade: String?) = throw UnsupportedOperationException()
            override fun touchUpdatedAt(userId: Long) {}
            override fun updateProfile(userId: Long, username: String, displayName: String?, avatarKey: String, passwordHash: String?) = throw UnsupportedOperationException()
        }
        val spaces = object : SpaceRepository {
            override fun listByUser(userId: Long) = emptyList<com.eduapp.backen.domain.model.LearningSpaceRow>()
            override fun findActiveByUser(userId: Long) = null
            override fun findByIdAndUser(id: Long, userId: Long, includeDeleted: Boolean) = null
            override fun create(userId: Long, name: String, presetType: String, goal: String?, examDate: java.time.LocalDate?, activate: Boolean) = throw UnsupportedOperationException()
            override fun update(id: Long, userId: Long, name: String, goal: String?, examDate: java.time.LocalDate?) = throw UnsupportedOperationException()
            override fun activate(id: Long, userId: Long) = throw UnsupportedOperationException()
            override fun softDelete(id: Long, userId: Long) = throw UnsupportedOperationException()
            override fun hardDeleteByUser(userId: Long) = 0
        }
        assertFailsWith<BadRequestException> { RegisterUseCase(users, spaces)("  ", "pass", null, null) }
    }

    // ── LoginUseCase ─────────────────────────────────────────────────────────

    @Test
    fun `login with correct credentials returns user`() {
        val pw = "secret"
        val stored = fakeUser(password = pw)
        val users = object : UserRepository {
            override fun findById(userId: Long) = stored
            override fun findByUsername(username: String) = if (username == stored.username) stored else null
            override fun createUser(username: String, passwordHash: String, displayName: String?, avatarKey: String, grade: String?) = throw UnsupportedOperationException()
            override fun touchUpdatedAt(userId: Long) {}
            override fun updateProfile(userId: Long, username: String, displayName: String?, avatarKey: String, passwordHash: String?) = throw UnsupportedOperationException()
        }
        val result = LoginUseCase(users)(stored.username, pw)
        assertEquals(stored.id, result.id)
        assertEquals(stored.username, result.username)
    }

    @Test
    fun `login with wrong password throws`() {
        val stored = fakeUser(password = "correct")
        val users = object : UserRepository {
            override fun findById(userId: Long) = stored
            override fun findByUsername(username: String) = if (username == stored.username) stored else null
            override fun createUser(username: String, passwordHash: String, displayName: String?, avatarKey: String, grade: String?) = throw UnsupportedOperationException()
            override fun touchUpdatedAt(userId: Long) {}
            override fun updateProfile(userId: Long, username: String, displayName: String?, avatarKey: String, passwordHash: String?) = throw UnsupportedOperationException()
        }
        assertFailsWith<UnauthorizedException> { LoginUseCase(users)(stored.username, "wrong") }
    }

    @Test
    fun `login with non-existent user throws`() {
        val users = object : UserRepository {
            override fun findById(userId: Long) = null
            override fun findByUsername(username: String) = null
            override fun createUser(username: String, passwordHash: String, displayName: String?, avatarKey: String, grade: String?) = throw UnsupportedOperationException()
            override fun touchUpdatedAt(userId: Long) {}
            override fun updateProfile(userId: Long, username: String, displayName: String?, avatarKey: String, passwordHash: String?) = throw UnsupportedOperationException()
        }
        assertFailsWith<UnauthorizedException> { LoginUseCase(users)("nobody", "x") }
    }

    // ── UpdateProfileUseCase ─────────────────────────────────────────────────

    @Test
    fun `update profile display name`() {
        val stored = fakeUser()
        var updated: UserAccountRow? = null
        val users = object : UserRepository {
            override fun findById(userId: Long) = if (userId == stored.id) stored else null
            override fun findByUsername(username: String) = if (username == stored.username) stored else null
            override fun createUser(username: String, passwordHash: String, displayName: String?, avatarKey: String, grade: String?) = throw UnsupportedOperationException()
            override fun touchUpdatedAt(userId: Long) {}
            override fun updateProfile(userId: Long, username: String, displayName: String?, avatarKey: String, passwordHash: String?) =
                stored.copy(displayName = displayName).also { updated = it }
        }
        val result = UpdateProfileUseCase(users)(stored.id, null, "NewName", null, null, null)
        assertEquals("NewName", result.displayName)
    }

    @Test
    fun `update profile to non-existent user throws`() {
        val users = object : UserRepository {
            override fun findById(userId: Long) = null
            override fun findByUsername(username: String) = null
            override fun createUser(username: String, passwordHash: String, displayName: String?, avatarKey: String, grade: String?) = throw UnsupportedOperationException()
            override fun touchUpdatedAt(userId: Long) {}
            override fun updateProfile(userId: Long, username: String, displayName: String?, avatarKey: String, passwordHash: String?) = throw UnsupportedOperationException()
        }
        assertFailsWith<ResourceNotFoundException> { UpdateProfileUseCase(users)(999, null, "X", null, null, null) }
    }

    @Test
    fun `update password requires current password`() {
        val stored = fakeUser()
        val users = object : UserRepository {
            override fun findById(userId: Long) = stored
            override fun findByUsername(username: String) = if (username == stored.username) stored else null
            override fun createUser(username: String, passwordHash: String, displayName: String?, avatarKey: String, grade: String?) = throw UnsupportedOperationException()
            override fun touchUpdatedAt(userId: Long) {}
            override fun updateProfile(userId: Long, username: String, displayName: String?, avatarKey: String, passwordHash: String?) = throw UnsupportedOperationException()
        }
        assertFailsWith<BadRequestException> { UpdateProfileUseCase(users)(stored.id, null, null, null, null, "newpass") }
    }
}
