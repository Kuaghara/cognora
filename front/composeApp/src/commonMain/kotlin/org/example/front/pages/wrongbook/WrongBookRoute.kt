package org.example.front.pages.wrongbook

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import org.example.front.model.RecommendationGenerateRequest
import org.example.front.model.RecommendationItem
import org.example.front.model.WrongBookItem
import org.example.front.model.WrongBookUpdateRequest
import org.example.front.network.EduApiClient

/**
 * 错题本页面的 Composable 入口，管理错题记录和推荐题的加载、筛选、删除等操作。
 *
 * ## 职责
 * - 加载错题记录和推荐题列表
 * - 提供搜索、筛选、排序功能
 * - 支持单选/批量删除错题和推荐题
 * - 按知识点标签生成 AI 推荐练习题
 */
@Composable
fun WrongBookRoute(
    userId: Long,
    apiClient: EduApiClient,
    onBack: () -> Unit,
    initialTab: WrongBookTab = WrongBookTab.Records,
    externalRefreshToken: Long = 0L
) {
    val stateHolder = remember(apiClient) { WrongBookStateHolder(apiClient) }
    val scope = rememberCoroutineScope()

    var uiState by remember(userId) { mutableStateOf<WrongBookUiState>(WrongBookUiState.Loading) }
    var refreshToken by remember(userId) { mutableIntStateOf(0) }
    var isRefreshing by remember(userId) { mutableStateOf(false) }

    var currentTab by remember(userId, initialTab) { mutableStateOf(initialTab) }
    var searchQuery by remember(userId) { mutableStateOf("") }
    var sourceFilter by remember(userId) { mutableStateOf(WrongBookSourceFilter.All) }
    var recordSort by remember(userId) { mutableStateOf(WrongBookRecordSort.UpdatedAtDesc) }

    var pendingRecordId by remember(userId) { mutableStateOf<Long?>(null) }
    var pendingRecommendationId by remember(userId) { mutableStateOf<Long?>(null) }
    var actionNotice by remember(userId) { mutableStateOf<String?>(null) }

    var selectedKnowledgeTags by remember(userId) { mutableStateOf<Set<String>>(emptySet()) }
    var isGeneratingRecommendations by remember(userId) { mutableStateOf(false) }

    fun updateSuccessSnapshot(transform: (WrongBookSnapshot) -> WrongBookSnapshot) {
        val success = uiState as? WrongBookUiState.Success ?: return
        uiState = WrongBookUiState.Success(transform(success.snapshot))
    }

    LaunchedEffect(userId, refreshToken, externalRefreshToken) {
        val keepContentDuringRefresh = refreshToken > 0 && uiState is WrongBookUiState.Success
        if (!keepContentDuringRefresh) {
            uiState = WrongBookUiState.Loading
        }
        val loaded = stateHolder.load(userId)
        uiState = loaded
        isRefreshing = false

        if (externalRefreshToken > 0L) {
            // 空间切换：固定提示 + 清空标签筛选，优先于后端 syncNotice。
            actionNotice = "已切换学习空间，错题数据已刷新"
            selectedKnowledgeTags = emptySet()
        } else {
            val loadedNotice = (loaded as? WrongBookUiState.Success)?.snapshot?.syncNotice
            if (!loadedNotice.isNullOrBlank()) {
                actionNotice = loadedNotice
            }
        }
    }

    val snapshot = (uiState as? WrongBookUiState.Success)?.snapshot

    val availableKnowledgeTags by remember(snapshot) {
        derivedStateOf {
            snapshot?.availableKnowledgeTags.orEmpty()
        }
    }

    LaunchedEffect(availableKnowledgeTags) {
        selectedKnowledgeTags = selectedKnowledgeTags.filter { it in availableKnowledgeTags }.toSet()
    }

    val filteredRecords by remember(snapshot, searchQuery, sourceFilter, recordSort) {
        derivedStateOf {
            val base = snapshot?.records.orEmpty()
            filterAndSortRecords(
                input = base,
                searchQuery = searchQuery,
                sourceFilter = sourceFilter,
                sort = recordSort
            )
        }
    }

    val filteredRecommendations by remember(snapshot, searchQuery) {
        derivedStateOf {
            val base = snapshot?.recommendations.orEmpty()
            filterAndSortRecommendations(
                input = base,
                searchQuery = searchQuery
            )
        }
    }

    fun deleteRecord(item: WrongBookItem) {
        if (pendingRecordId != null) return
        pendingRecordId = item.id

        scope.launch {
            val deleteResult = apiClient.deleteWrongBookItem(userId = userId, itemId = item.id)

            if (deleteResult.isSuccess) {
                updateSuccessSnapshot { old -> old.copy(records = old.records.filterNot { it.id == item.id }) }
                actionNotice = "已删除错题"
            } else {
                // 删除失败必须保留本地条目并提示失败，否则会静默丢数据（用户以为删成功了）。
                actionNotice = deleteResult.exceptionOrNull()?.message ?: "删除失败，请稍后重试"
            }

            pendingRecordId = null
        }
    }

    fun updateRecord(item: WrongBookItem, newPriority: Int, newKnowledgeTag: String) {
        if (pendingRecordId != null) return
        pendingRecordId = item.id

        val safePriority = newPriority.coerceIn(1, 4)
        val safeTag = newKnowledgeTag.trim().ifBlank { item.knowledgeTag }

        scope.launch {
            val updateResult = apiClient.updateWrongBookItem(
                itemId = item.id,
                request = WrongBookUpdateRequest(
                    userId = userId,
                    knowledgeTag = safeTag,
                    priority = safePriority
                )
            )

            if (updateResult.isSuccess) {
                val saved = updateResult.getOrNull()
                if (saved != null) {
                    updateSuccessSnapshot { old ->
                        old.copy(records = old.records.map { if (it.id == item.id) saved else it })
                    }
                }
                actionNotice = "已更新错题"
            } else {
                // 更新失败不做乐观写入，保留旧值并提示失败，避免刷新后数据回退造成困惑。
                actionNotice = updateResult.exceptionOrNull()?.message ?: "更新失败，请稍后重试"
            }

            pendingRecordId = null
        }
    }

    fun deleteRecommendation(item: RecommendationItem) {
        if (pendingRecommendationId != null) return

        if (item.id <= 0L) {
            updateSuccessSnapshot { old ->
                old.copy(recommendations = old.recommendations.filterNot { it.id == item.id })
            }
            actionNotice = "已删除推荐题"
            return
        }

        pendingRecommendationId = item.id

        scope.launch {
            val deleteResult = apiClient.deleteRecommendationItem(userId = userId, itemId = item.id)

            if (deleteResult.isSuccess) {
                updateSuccessSnapshot { old ->
                    old.copy(recommendations = old.recommendations.filterNot { it.id == item.id })
                }
                actionNotice = "已删除推荐题"
            } else {
                actionNotice = deleteResult.exceptionOrNull()?.message ?: "删除失败，请稍后重试"
            }

            pendingRecommendationId = null
        }
    }

    fun deleteSelectedRecords(selectedIds: Set<Long>) {
        if (selectedIds.isEmpty() || pendingRecordId != null) return
        val targetItems = snapshot?.records.orEmpty().filter { it.id in selectedIds }
        if (targetItems.isEmpty()) return

        scope.launch {
            val removedIds = mutableSetOf<Long>()
            var failedCount = 0

            targetItems.forEach { item ->
                pendingRecordId = item.id
                val deleteResult = apiClient.deleteWrongBookItem(userId = userId, itemId = item.id)
                if (deleteResult.isSuccess) {
                    removedIds += item.id
                } else {
                    // 只移除删除成功的条目，失败的保留在本地，避免静默丢数据。
                    failedCount += 1
                }
            }

            if (removedIds.isNotEmpty()) {
                updateSuccessSnapshot { old ->
                    old.copy(records = old.records.filterNot { it.id in removedIds })
                }
            }

            actionNotice = when {
                failedCount == 0 -> "已删除 ${removedIds.size} 条错题"
                removedIds.isEmpty() -> "删除失败，请稍后重试"
                else -> "已删除 ${removedIds.size} 条，${failedCount} 条删除失败"
            }
            pendingRecordId = null
        }
    }

    fun deleteSelectedRecommendations(selectedIds: Set<Long>) {
        if (selectedIds.isEmpty() || pendingRecommendationId != null) return
        val targetItems = snapshot?.recommendations.orEmpty().filter { it.id in selectedIds }
        if (targetItems.isEmpty()) return

        scope.launch {
            val removedIds = mutableSetOf<Long>()
            var failedCount = 0

            targetItems.forEach { item ->
                if (item.id <= 0L) {
                    removedIds += item.id
                    return@forEach
                }

                pendingRecommendationId = item.id
                val deleteResult = apiClient.deleteRecommendationItem(userId = userId, itemId = item.id)
                if (deleteResult.isSuccess) {
                    removedIds += item.id
                } else {
                    failedCount += 1
                }
            }

            if (removedIds.isNotEmpty()) {
                updateSuccessSnapshot { old ->
                    old.copy(recommendations = old.recommendations.filterNot { it.id in removedIds })
                }
            }

            actionNotice = when {
                removedIds.isNotEmpty() && failedCount == 0 -> "已删除 ${removedIds.size} 条推荐题"
                removedIds.isNotEmpty() -> "已删除 ${removedIds.size} 条推荐题，失败 $failedCount 条"
                else -> "删除失败，请稍后重试"
            }
            pendingRecommendationId = null
        }
    }

    fun generateRecommendationsByTags() {
        if (isGeneratingRecommendations) return

        val selected = selectedKnowledgeTags.toList()
        if (selected.isEmpty()) {
            actionNotice = "请先选择至少一个知识点"
            return
        }

        val baseRecords = snapshot?.records.orEmpty()
        isGeneratingRecommendations = true

        scope.launch {
            val remoteResult = apiClient.generateRecommendations(
                RecommendationGenerateRequest(
                    userId = userId,
                    knowledgeTags = selected,
                    count = 3
                )
            )

            val generatedByServer = remoteResult.getOrNull().orEmpty()
            val finalGenerated = if (generatedByServer.isNotEmpty()) {
                generatedByServer
            } else {
                buildLocalGeneratedRecommendations(baseRecords, selected)
            }

            if (finalGenerated.isNotEmpty()) {
                updateSuccessSnapshot { old ->
                    old.copy(
                        recommendations = mergeRecommendations(
                            existing = old.recommendations,
                            generated = finalGenerated
                        )
                    )
                }
                actionNotice = if (generatedByServer.isNotEmpty()) {
                    "已生成 ${finalGenerated.size} 道 AI 推荐题"
                } else {
                    val errorMessage = remoteResult.exceptionOrNull()?.message.orEmpty()
                    if (
                        errorMessage.contains("404") ||
                        errorMessage.contains("No static resource", ignoreCase = true)
                    ) {
                        "已生成 ${finalGenerated.size} 道推荐练习题"
                    } else {
                        "已生成 ${finalGenerated.size} 道推荐练习题"
                    }
                }
                currentTab = WrongBookTab.Recommendations
            } else {
                actionNotice = if (remoteResult.isSuccess) {
                    "该知识点暂时没有可生成题目，请更换后再试"
                } else {
                    "AI 推荐暂时不可用，请稍后重试"
                }
            }

            isGeneratingRecommendations = false
        }
    }

    WrongBookPage(
        uiState = uiState,
        isRefreshing = isRefreshing,
        currentTab = currentTab,
        searchQuery = searchQuery,
        sourceFilter = sourceFilter,
        recordSort = recordSort,
        filteredRecords = filteredRecords,
        filteredRecommendations = filteredRecommendations,
        availableKnowledgeTags = availableKnowledgeTags,
        selectedKnowledgeTags = selectedKnowledgeTags,
        isGeneratingRecommendations = isGeneratingRecommendations,
        pendingRecordId = pendingRecordId,
        pendingRecommendationId = pendingRecommendationId,
        actionNotice = actionNotice,
        onBack = onBack,
        onRefresh = {
            if (!isRefreshing) {
                isRefreshing = true
                refreshToken += 1
            }
        },
        onRetry = {
            isRefreshing = false
            refreshToken += 1
        },
        onDismissNotice = { actionNotice = null },
        onTabChange = { currentTab = it },
        onSearchQueryChange = { searchQuery = it },
        onSourceFilterChange = { sourceFilter = it },
        onRecordSortChange = { recordSort = it },
        onToggleKnowledgeTag = { tag ->
            selectedKnowledgeTags = if (tag in selectedKnowledgeTags) {
                selectedKnowledgeTags - tag
            } else {
                selectedKnowledgeTags + tag
            }
        },
        onGenerateRecommendations = ::generateRecommendationsByTags,
        onClearKnowledgeTagSelection = { selectedKnowledgeTags = emptySet() },
        onDeleteSelectedRecords = ::deleteSelectedRecords,
        onDeleteSelectedRecommendations = ::deleteSelectedRecommendations,
        onDeleteRecord = ::deleteRecord,
        onUpdateRecord = ::updateRecord,
        onDeleteRecommendation = ::deleteRecommendation
    )
}

private fun filterAndSortRecords(
    input: List<WrongBookItem>,
    searchQuery: String,
    sourceFilter: WrongBookSourceFilter,
    sort: WrongBookRecordSort
): List<WrongBookItem> {
    val normalizedQuery = searchQuery.trim().lowercase()
    val filtered = input
        .asSequence()
        .filter { sourceFilter.matches(it.sourceType) }
        .filter { item ->
            if (normalizedQuery.isBlank()) {
                true
            } else {
                item.questionText.contains(normalizedQuery, ignoreCase = true) ||
                    item.knowledgeTag.contains(normalizedQuery, ignoreCase = true) ||
                    item.wrongAnswer.contains(normalizedQuery, ignoreCase = true) ||
                    item.correctAnswer.contains(normalizedQuery, ignoreCase = true) ||
                    item.note.orEmpty().contains(normalizedQuery, ignoreCase = true)
            }
        }
        .toList()

    return when (sort) {
        WrongBookRecordSort.UpdatedAtDesc -> filtered.sortedWith(
            compareByDescending<WrongBookItem> { it.updatedAt }.thenByDescending { it.errorCount }
        )

        WrongBookRecordSort.ErrorCountDesc -> filtered.sortedWith(
            compareByDescending<WrongBookItem> { it.errorCount }.thenByDescending { it.updatedAt }
        )

        WrongBookRecordSort.PriorityDesc -> filtered.sortedWith(
            compareByDescending<WrongBookItem> { it.priority }.thenByDescending { it.updatedAt }
        )
    }
}

private fun filterAndSortRecommendations(
    input: List<RecommendationItem>,
    searchQuery: String
): List<RecommendationItem> {
    val normalizedQuery = searchQuery.trim().lowercase()
    val filtered = input.filter { item ->
        if (normalizedQuery.isBlank()) {
            true
        } else {
            item.questionText.contains(normalizedQuery, ignoreCase = true) ||
                item.knowledgeTag.contains(normalizedQuery, ignoreCase = true) ||
                item.reason.contains(normalizedQuery, ignoreCase = true) ||
                item.answerText.orEmpty().contains(normalizedQuery, ignoreCase = true)
        }
    }

    return filtered.sortedWith(
        compareByDescending<RecommendationItem> { it.createdAt }.thenByDescending { it.priority }
    )
}

private fun WrongBookSourceFilter.matches(sourceType: String): Boolean {
    return when (this) {
        WrongBookSourceFilter.All -> true
        WrongBookSourceFilter.Photo ->
            sourceType.contains("photo", ignoreCase = true) ||
                sourceType.contains("problem", ignoreCase = true) ||
                sourceType.contains("拍题", ignoreCase = true)

        WrongBookSourceFilter.Recite ->
            sourceType.contains("recite", ignoreCase = true) ||
                sourceType.contains("speech", ignoreCase = true) ||
                sourceType.contains("背诵", ignoreCase = true)
    }
}

private fun parseTags(raw: String): List<String> {
    return raw
        .split(Regex("[、,，;；\\s]+"))
        .map { it.trim() }
        .filter { it.isNotBlank() }
}

private fun buildLocalGeneratedRecommendations(
    records: List<WrongBookItem>,
    selectedTags: List<String>
): List<RecommendationItem> {
    if (records.isEmpty()) return emptyList()

    val selectedSet = selectedTags.toSet()
    val matched = records.filter { record ->
        val recordTags = parseTags(record.knowledgeTag)
        recordTags.any { it in selectedSet }
    }

    return matched
        .sortedWith(compareByDescending<WrongBookItem> { it.priority }.thenByDescending { it.updatedAt })
        .take(5)
        .mapIndexed { index, record ->
            val pickedTag = parseTags(record.knowledgeTag).firstOrNull { it in selectedSet }
                ?: selectedTags.firstOrNull()
                ?: "综合"

            RecommendationItem(
                id = -((record.id + 1) * 10 + index),
                questionText = "请围绕【$pickedTag】完成一道同类练习：\n${record.questionText.take(80)}",
                knowledgeTag = pickedTag,
                reason = "根据你选择的知识点与历史错题自动生成",
                answerText = record.correctAnswer,
                priority = record.priority.coerceIn(1, 4),
                createdAt = record.updatedAt
            )
        }
}

private fun mergeRecommendations(
    existing: List<RecommendationItem>,
    generated: List<RecommendationItem>
): List<RecommendationItem> {
    val merged = (generated + existing).distinctBy { it.id }

    return merged.sortedWith(
        compareByDescending<RecommendationItem> { it.createdAt }.thenByDescending { it.priority }
    )
}
