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
    fun `get should fallback to custom default secondary features when no saved config`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceRepository.findByIdAndUser(11L, 2L, false) } returns mockSpaceRow(
            name = "我的自定义空间",
            presetType = "CUSTOM"
        )
        every { spaceWorkspaceConfigRepository.findByUserAndSpace(2L, 11L) } returns null
        every { spaceAssistantPersonaService.get(11L, 2L) } returns mockPersona(name = "AI助理小夏")

        val response = service.get(spaceId = 11L, userId = 2L)

        assertEquals(11L, response.spaceId)
        assertEquals(listOf("plan", "wrongbook"), response.primaryFeatures)
        assertEquals(
            listOf("photo_solve", "recite_image_check", "wrongbook_quick", "common_resource_list"),
            response.secondaryFeatures
        )
        assertEquals("专属AI", response.assistantCard.title)
        assertEquals("AI助理小夏", response.assistantCard.assistantName)
    }

    @Test
    fun `update should accept custom order secondary features`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceRepository.findByIdAndUser(11L, 2L, false) } returns mockSpaceRow(
            name = "我的自定义空间",
            presetType = "CUSTOM"
        )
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

        assertEquals(listOf("wrongbook_quick", "photo_solve"), response.secondaryFeatures)
        verify(exactly = 1) {
            spaceWorkspaceConfigRepository.upsert(
                userId = 2L,
                spaceId = 11L,
                secondaryFeatures = listOf("wrongbook_quick", "photo_solve")
            )
        }
    }

    @Test
    fun `get should normalize legacy secondary feature codes`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceRepository.findByIdAndUser(11L, 2L, false) } returns mockSpaceRow(
            name = "我的自定义空间",
            presetType = "CUSTOM"
        )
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

        assertEquals(listOf("wrongbook_quick", "common_resource_list"), response.secondaryFeatures)
    }

    @Test
    fun `get should return curated library primary feature for preset space`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceRepository.findByIdAndUser(21L, 2L, false) } returns mockSpaceRow(
            id = 21L,
            name = "我的空间",
            presetType = "POSTGRAD"
        )
        every { spaceWorkspaceConfigRepository.findByUserAndSpace(2L, 21L) } returns null
        every { spaceAssistantPersonaService.get(21L, 2L) } returns mockPersona(name = "研途教练")

        val response = service.get(spaceId = 21L, userId = 2L)

        assertEquals(listOf("plan", "wrongbook", "curated_library"), response.primaryFeatures)
        assertTrue(response.secondaryFeatures.contains("postgrad_past_exam_checkin"))
    }

    private fun mockSpaceRow(
        id: Long = 11L,
        name: String,
        presetType: String
    ): LearningSpaceRow {
        return LearningSpaceRow(
            id = id,
            userId = 2L,
            name = name,
            presetType = presetType,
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
            assistantBio = "我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。",
            createdAt = "2026-03-13T01:00:00Z",
            updatedAt = "2026-03-13T01:00:00Z"
        )
    }
}
