package com.eduapp.data.remote

import com.eduapp.data.model.*

class EduApiClient(baseUrl: String) {
    private val httpClient = EduHttpClient(baseUrl)
    private val authApi = AuthApi(httpClient)
    private val spaceApi = SpaceApi(httpClient)
    private val analyzeApi = AnalyzeApi(httpClient)
    private val assistantApi = AssistantApi(httpClient)
    private val reciteArticleApi = ReciteArticleApi(httpClient)
    private val wrongBookApi = WrongBookApi(httpClient)
    private val planApi = PlanApi(httpClient)
    private val reportApi = ReportApi(httpClient)
    private val knowledgeTagApi = KnowledgeTagApi(httpClient)
    private val recommendationApi = RecommendationApi(httpClient)

    suspend fun analyzePhoto(request: PhotoAnalyzeRequest) = analyzeApi.analyzePhoto(request)
    suspend fun analyzeRecite(request: ReciteAnalyzeRequest) = analyzeApi.analyzeRecite(request)
    suspend fun streamAssistantChat(request: AssistantChatRequest, onEvent: suspend (SseStreamEvent) -> Unit) =
        assistantApi.streamAssistantChat(request, onEvent)
    suspend fun streamPhotoAnalyze(request: PhotoAnalyzeRequest, onEvent: suspend (SseStreamEvent) -> Unit) =
        analyzeApi.streamPhotoAnalyze(request, onEvent)
    suspend fun streamReciteAnalyze(request: ReciteAnalyzeRequest, onEvent: suspend (SseStreamEvent) -> Unit) =
        analyzeApi.streamReciteAnalyze(request, onEvent)

    suspend fun getReciteArticles(userId: Long) = reciteArticleApi.getReciteArticles(userId)
    suspend fun createReciteArticle(userId: Long, title: String, content: String) =
        createReciteArticle(ReciteArticleCreateRequest(userId, title, content))
    suspend fun createReciteArticle(request: ReciteArticleCreateRequest) = reciteArticleApi.createReciteArticle(request)
    suspend fun updateReciteArticle(articleId: Long, userId: Long, title: String, content: String) =
        updateReciteArticle(articleId, ReciteArticleUpdateRequest(userId, title, content))
    suspend fun updateReciteArticle(articleId: Long, request: ReciteArticleUpdateRequest) =
        reciteArticleApi.updateReciteArticle(articleId, request)
    suspend fun deleteReciteArticle(articleId: Long, userId: Long) = reciteArticleApi.deleteReciteArticle(articleId, userId)

    suspend fun register(request: RegisterRequest) = authApi.register(request)
    suspend fun login(request: LoginRequest) = authApi.login(request)
    suspend fun updateProfile(request: ProfileUpdateRequest) = authApi.updateProfile(request)

    suspend fun getSpaces(userId: Long) = spaceApi.getSpaces(userId)
    suspend fun getCurrentSpace(userId: Long) = spaceApi.getCurrentSpace(userId)
    suspend fun getSpaceTemplates(userId: Long) = spaceApi.getSpaceTemplates(userId)
    suspend fun getSpaceAssistantPersona(spaceId: Long, userId: Long) = spaceApi.getSpaceAssistantPersona(spaceId, userId)
    suspend fun updateSpaceAssistantPersona(spaceId: Long, request: SpaceAssistantPersonaUpdateRequest) =
        spaceApi.updateSpaceAssistantPersona(spaceId, request)
    suspend fun getSpaceCuratedContent(spaceId: Long, userId: Long) = spaceApi.getSpaceCuratedContent(spaceId, userId)
    suspend fun getSpaceWorkspaceConfig(spaceId: Long, userId: Long) = spaceApi.getSpaceWorkspaceConfig(spaceId, userId)
    suspend fun updateSpaceWorkspaceConfig(spaceId: Long, request: SpaceWorkspaceConfigUpdateRequest) =
        spaceApi.updateSpaceWorkspaceConfig(spaceId, request)
    suspend fun getSpaceFeatureData(spaceId: Long, userId: Long, featureCode: String) =
        spaceApi.getSpaceFeatureData(spaceId, userId, featureCode)
    suspend fun updateSpaceFeatureData(spaceId: Long, featureCode: String, request: SpaceFeatureDataUpdateRequest) =
        spaceApi.updateSpaceFeatureData(spaceId, featureCode, request)
    suspend fun createSpace(userId: Long, name: String? = null, templateType: String? = null, goal: String? = null, targetDate: String? = null) =
        createSpace(SpaceCreateRequest(userId, name, templateType, goal, targetDate))
    suspend fun createSpace(request: SpaceCreateRequest) = spaceApi.createSpace(request)
    suspend fun updateSpace(id: Long, userId: Long, name: String? = null, goal: String? = null, targetDate: String? = null) =
        updateSpace(id, SpaceUpdateRequest(userId, name, goal, targetDate))
    suspend fun updateSpace(id: Long, request: SpaceUpdateRequest) = spaceApi.updateSpace(id, request)
    suspend fun deleteSpace(id: Long, userId: Long) = spaceApi.deleteSpace(id, userId)
    suspend fun clearSpaceCountdown(id: Long, userId: Long) = spaceApi.clearSpaceCountdown(id, userId)
    suspend fun activateSpace(id: Long, userId: Long) = spaceApi.activateSpace(id, userId)

    suspend fun assistantChat(request: AssistantChatRequest) = assistantApi.assistantChat(request)
    suspend fun getAssistantHistory(userId: Long) = assistantApi.getAssistantHistory(userId)
    suspend fun getWrongBook(userId: Long) = wrongBookApi.getWrongBook(userId)
    suspend fun getKnowledgeTags(userId: Long) = knowledgeTagApi.getKnowledgeTags(userId)
    suspend fun addWrongBookFromPhoto(request: WrongBookAddRequest) = wrongBookApi.addWrongBookFromPhoto(request)
    suspend fun updateWrongBookItem(itemId: Long, request: WrongBookUpdateRequest) = wrongBookApi.updateWrongBookItem(itemId, request)
    suspend fun deleteWrongBookItem(userId: Long, itemId: Long) = wrongBookApi.deleteWrongBookItem(userId, itemId)
    suspend fun getRecommendations(userId: Long) = recommendationApi.getRecommendations(userId)
    suspend fun generateRecommendations(request: RecommendationGenerateRequest) = recommendationApi.generateRecommendations(request)
    suspend fun deleteRecommendationItem(userId: Long, itemId: Long) = recommendationApi.deleteRecommendationItem(userId, itemId)
    suspend fun getWeekPlans(userId: Long, weekStart: String) = planApi.getWeekPlans(userId, weekStart)
    suspend fun createPlan(request: PlanCreateRequest) = planApi.createPlan(request)
    suspend fun patchPlan(planId: Long, request: PlanPatchRequest) = planApi.patchPlan(planId, request)
    suspend fun deletePlan(userId: Long, planId: Long) = planApi.deletePlan(userId, planId)
    suspend fun getWeeklyReport(userId: Long) = reportApi.getWeeklyReport(userId)
    fun isNoActiveSpaceError(error: Throwable?) = httpClient.isNoActiveSpaceError(error)
}
