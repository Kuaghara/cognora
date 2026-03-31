package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.SpaceWorkspaceConfigUpdateRequest
import com.eduapp.backen.dto.response.LearningSpaceResponse
import com.eduapp.backen.dto.response.SpaceDeleteResponse
import com.eduapp.backen.dto.response.SpaceTemplateOptionResponse
import com.eduapp.backen.dto.response.SpaceWorkspaceAssistantCardResponse
import com.eduapp.backen.dto.response.SpaceWorkspaceConfigResponse
import com.eduapp.backen.exception.NoActiveSpaceException
import com.eduapp.backen.exception.UnauthorizedException
import com.eduapp.backen.service.LearningSpaceService
import com.eduapp.backen.service.RequestAccessValidator
import com.eduapp.backen.service.SpaceAssistantPersonaService
import com.eduapp.backen.service.SpaceCuratedContentService
import com.eduapp.backen.service.SpaceFeatureDataService
import com.eduapp.backen.service.SpaceWorkspaceConfigService
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.BDDMockito.willThrow
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put

@WebMvcTest(SpaceController::class)
class SpaceControllerIntegrationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var learningSpaceService: LearningSpaceService

    @MockBean
    private lateinit var requestAccessValidator: RequestAccessValidator

    @MockBean
    private lateinit var spaceAssistantPersonaService: SpaceAssistantPersonaService

    @MockBean
    private lateinit var spaceCuratedContentService: SpaceCuratedContentService

    @MockBean
    private lateinit var spaceFeatureDataService: SpaceFeatureDataService

    @MockBean
    private lateinit var spaceWorkspaceConfigService: SpaceWorkspaceConfigService

    @Test
    fun `should list spaces`() {
        given(learningSpaceService.list(2L)).willReturn(
            listOf(
                LearningSpaceResponse(
                    id = 11L,
                    userId = 2L,
                    name = "默认学习空间",
                    templateType = "CUSTOM",
                    goal = null,
                    examDate = null,
                    daysToExam = null,
                    isActive = true,
                    createdAt = "2026-03-11T00:00:00Z",
                    updatedAt = "2026-03-11T00:00:00Z"
                )
            )
        )

        mockMvc.get("/api/spaces?userId=2").andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data[0].id") { value(11) }
            jsonPath("$.data[0].isActive") { value(true) }
        }
    }

    @Test
    fun `should list space templates`() {
        given(learningSpaceService.listTemplates(2L)).willReturn(
            listOf(
                SpaceTemplateOptionResponse(
                    code = "POSTGRAD",
                    label = "考研模板",
                    defaultSpaceName = "考研冲刺空间",
                    description = "考研冲刺模板",
                    isPreset = true
                ),
                SpaceTemplateOptionResponse(
                    code = "CET",
                    label = "四六级模板",
                    defaultSpaceName = "英语四六级冲刺空间",
                    description = "四六级冲刺模板",
                    isPreset = true
                )
            )
        )

        mockMvc.get("/api/spaces/templates?userId=2").andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data[0].code") { value("POSTGRAD") }
            jsonPath("$.data[1].code") { value("CET") }
        }
    }

    @Test
    fun `should return NO_ACTIVE_SPACE when current missing`() {
        given(learningSpaceService.current(2L))
            .willThrow(NoActiveSpaceException("NO_ACTIVE_SPACE: 当前用户没有激活的学习空间，请先选择或创建空间"))

        mockMvc.get("/api/spaces/current?userId=2").andExpect {
            status { isConflict() }
            jsonPath("$.code") { value(4091) }
        }
    }

    @Test
    fun `should activate target space`() {
        given(learningSpaceService.activate(12L, 2L)).willReturn(
            LearningSpaceResponse(
                id = 12L,
                userId = 2L,
                name = "冲刺空间",
                templateType = "CUSTOM",
                goal = "数学提分",
                examDate = "2026-06-20",
                daysToExam = 101,
                isActive = true,
                createdAt = "2026-03-11T00:00:00Z",
                updatedAt = "2026-03-11T00:00:00Z"
            )
        )

        mockMvc.post("/api/spaces/12/activate") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"userId":2}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data.id") { value(12) }
            jsonPath("$.data.isActive") { value(true) }
        }
    }

    @Test
    fun `should soft delete space`() {
        given(learningSpaceService.delete(12L, 2L))
            .willReturn(SpaceDeleteResponse(deleted = true, id = 12L))

        mockMvc.delete("/api/spaces/12?userId=2").andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data.deleted") { value(true) }
            jsonPath("$.data.id") { value(12) }
        }
    }

    @Test
    fun `should clear space countdown`() {
        given(learningSpaceService.clearCountdown(12L, 2L))
            .willReturn(
                LearningSpaceResponse(
                    id = 12L,
                    userId = 2L,
                    name = "冲刺空间",
                    templateType = "CUSTOM",
                    goal = null,
                    examDate = null,
                    daysToExam = null,
                    isActive = true,
                    createdAt = "2026-03-11T00:00:00Z",
                    updatedAt = "2026-03-11T00:00:00Z"
                )
            )

        mockMvc.delete("/api/spaces/12/countdown?userId=2").andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data.id") { value(12) }
        }
    }

    @Test
    fun `should get workspace config`() {
        given(spaceWorkspaceConfigService.get(11L, 2L)).willReturn(
            SpaceWorkspaceConfigResponse(
                spaceId = 11L,
                primaryFeatures = listOf("plan", "wrongbook"),
                secondaryFeatures = listOf("photo_solve", "recite_image_check"),
                assistantCard = SpaceWorkspaceAssistantCardResponse(
                    title = "学习教练",
                    assistantName = "小林教练",
                    personaDescription = "务实且清晰",
                    quickAskEnabled = true
                )
            )
        )

        mockMvc.get("/api/spaces/11/workspace-config?userId=2").andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data.spaceId") { value(11) }
            jsonPath("$.data.primaryFeatures[0]") { value("plan") }
            jsonPath("$.data.assistantCard.assistantName") { value("小林教练") }
        }
    }

    @Test
    fun `should update workspace config`() {
        given(
            spaceWorkspaceConfigService.update(
                11L,
                SpaceWorkspaceConfigUpdateRequest(
                    userId = 2L,
                    secondaryFeatures = listOf("photo_solve", "voice_recognition")
                )
            )
        ).willReturn(
            SpaceWorkspaceConfigResponse(
                spaceId = 11L,
                primaryFeatures = listOf("plan", "wrongbook"),
                secondaryFeatures = listOf("photo_solve", "voice_recognition"),
                assistantCard = SpaceWorkspaceAssistantCardResponse(
                    title = "学习教练",
                    assistantName = "小林教练",
                    personaDescription = "务实且清晰",
                    quickAskEnabled = true
                )
            )
        )

        mockMvc.put("/api/spaces/11/workspace-config") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"userId":2,"secondaryFeatures":["photo_solve","voice_recognition"]}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data.secondaryFeatures[1]") { value("voice_recognition") }
        }
    }

    @Test
    fun `should return unauthorized when workspace config access denied`() {
        willThrow(UnauthorizedException("session invalid"))
            .given(requestAccessValidator)
            .validateUserAccess(2L, null)

        mockMvc.get("/api/spaces/11/workspace-config?userId=2").andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value(4010) }
        }
    }
}
