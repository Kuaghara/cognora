package com.eduapp.backen.service

import com.eduapp.backen.dto.request.SpaceWorkspaceConfigUpdateRequest
import com.eduapp.backen.dto.response.SpaceAssistantPersonaResponse
import com.eduapp.backen.repository.LearningSpaceRepository
import com.eduapp.backen.repository.LearningSpaceRow
import com.eduapp.backen.repository.SpaceWorkspaceConfigRepository
import com.eduapp.backen.repository.SpaceWorkspaceConfigRow
import com.eduapp.backen.repository.UserRepository
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpaceWorkspaceConfigServiceTest {
    private val userRepository = mockk<UserRepository>()
    private val learningSpaceRepository = mockk<LearningSpaceRepository>()
    private val spaceAssistantPersonaService = mockk<SpaceAssistantPersonaService>()
    private val spaceWorkspaceConfigRepository = mockk<SpaceWorkspaceConfigRepository>()

    private val service = SpaceWorkspaceConfigService(
        userRepository = userRepository,
        learningSpaceRepository = learningSpaceRepository,
        spaceAssistantPersonaService = spaceAssistantPersonaService,
        spaceWorkspaceConfigRepository = spaceWorkspaceConfigRepository
    )

    @Test
    fun `get should fallback to default secondary features when no saved config`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceRepository.findByIdAndUser(11L, 2L, false) } returns mockSpaceRow()
        every { spaceWorkspaceConfigRepository.findByUserAndSpace(2L, 11L) } returns null
        every { spaceAssistantPersonaService.get(11L, 2L) } returns mockPersona(name = "AI助理小夏")

        val response = service.get(spaceId = 11L, userId = 2L)

        assertEquals(11L, response.spaceId)
        assertEquals(listOf("plan", "wrongbook"), response.primaryFeatures)
        assertEquals(
            listOf("photo_solve", "recite_image_check", "wrongbook_quick", "reserved_slot"),
            response.secondaryFeatures
        )
        assertEquals("学习教练", response.assistantCard.title)
        assertFalse(response.assistantCard.assistantName.contains("AI助理"))
    }

    @Test
    fun `update should accept custom order secondary features`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceRepository.findByIdAndUser(11L, 2L, false) } returns mockSpaceRow()
        every {
            spaceWorkspaceConfigRepository.upsert(
                userId = 2L,
                spaceId = 11L,
                secondaryFeatures = listOf("wrongbook_quick", "photo_solve")
            )
        } returns SpaceWorkspaceConfigRow(
            id = 1L,
            userId = 2L,
            spaceId = 11L,
            secondaryFeatures = listOf("wrongbook_quick", "photo_solve"),
            createdAt = LocalDateTime.of(2026, 3, 13, 9, 0),
            updatedAt = LocalDateTime.of(2026, 3, 13, 9, 5)
        )
        every { spaceAssistantPersonaService.get(11L, 2L) } returns mockPersona(name = "小林教练")

        val response = service.update(
            spaceId = 11L,
            request = SpaceWorkspaceConfigUpdateRequest(
                userId = 2L,
                secondaryFeatures = listOf("wrongbook_quick", "photo_solve")
            )
        )

        assertEquals(
            listOf("wrongbook_quick", "photo_solve"),
            response.secondaryFeatures
        )
        verify(exactly = 1) {
            spaceWorkspaceConfigRepository.upsert(
                userId = 2L,
                spaceId = 11L,
                secondaryFeatures = listOf("wrongbook_quick", "photo_solve")
            )
        }
    }

    @Test
    fun `update should persist validated secondary features`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceRepository.findByIdAndUser(11L, 2L, false) } returns mockSpaceRow()
        every {
            spaceWorkspaceConfigRepository.upsert(
                userId = 2L,
                spaceId = 11L,
                secondaryFeatures = listOf("photo_solve", "recite_image_check", "reserved_slot")
            )
        } returns SpaceWorkspaceConfigRow(
            id = 1L,
            userId = 2L,
            spaceId = 11L,
            secondaryFeatures = listOf("photo_solve", "recite_image_check", "reserved_slot"),
            createdAt = LocalDateTime.of(2026, 3, 13, 9, 0),
            updatedAt = LocalDateTime.of(2026, 3, 13, 9, 5)
        )
        every { spaceAssistantPersonaService.get(11L, 2L) } returns mockPersona(name = "小林教练")

        val response = service.update(
            spaceId = 11L,
            request = SpaceWorkspaceConfigUpdateRequest(
                userId = 2L,
                secondaryFeatures = listOf("photo_solve", "recite_image_check", "reserved_slot")
            )
        )

        assertEquals(
            listOf("photo_solve", "recite_image_check", "reserved_slot"),
            response.secondaryFeatures
        )
        assertTrue(response.assistantCard.quickAskEnabled)
        verify(exactly = 1) {
            spaceWorkspaceConfigRepository.upsert(
                userId = 2L,
                spaceId = 11L,
                secondaryFeatures = listOf("photo_solve", "recite_image_check", "reserved_slot")
            )
        }
    }

    @Test
    fun `get should normalize legacy secondary feature codes`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceRepository.findByIdAndUser(11L, 2L, false) } returns mockSpaceRow()
        every { spaceWorkspaceConfigRepository.findByUserAndSpace(2L, 11L) } returns SpaceWorkspaceConfigRow(
            id = 1L,
            userId = 2L,
            spaceId = 11L,
            secondaryFeatures = listOf("voice_recognition", "more_placeholder"),
            createdAt = LocalDateTime.of(2026, 3, 13, 9, 0),
            updatedAt = LocalDateTime.of(2026, 3, 13, 9, 5)
        )
        every { spaceAssistantPersonaService.get(11L, 2L) } returns mockPersona(name = "小林教练")

        val response = service.get(spaceId = 11L, userId = 2L)

        assertEquals(listOf("wrongbook_quick", "reserved_slot"), response.secondaryFeatures)
    }

    private fun mockSpaceRow(): LearningSpaceRow {
        return LearningSpaceRow(
            id = 11L,
            userId = 2L,
            name = "默认学习空间",
            goal = null,
            examDate = LocalDate.of(2026, 6, 20),
            isActive = true,
            isDeleted = false,
            createdAt = LocalDateTime.of(2026, 3, 1, 8, 0),
            updatedAt = LocalDateTime.of(2026, 3, 10, 8, 0)
        )
    }

    private fun mockPersona(name: String): SpaceAssistantPersonaResponse {
        return SpaceAssistantPersonaResponse(
            id = 1L,
            userId = 2L,
            spaceId = 11L,
            assistantName = name,
            assistantAvatarKey = "coach",
            tone = "鼓励型",
            responseStyle = "步骤清晰",
            proactivePlan = true,
            createdAt = "2026-03-13T01:00:00Z",
            updatedAt = "2026-03-13T01:00:00Z"
        )
    }
}
