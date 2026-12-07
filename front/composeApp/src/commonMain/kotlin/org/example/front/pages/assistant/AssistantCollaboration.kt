package org.example.front.pages.assistant

internal data class CollaborationLine(
    val speaker: String,
    val text: String,
    val status: String,
    val durationMs: Long,
)

internal fun buildCollaborationLines(
    uiState: AssistantPageUiState,
    assistantDisplayName: String? = null,
): List<CollaborationLine> {
    if (uiState.agentDialogLines.isNotEmpty()) {
        return uiState.agentDialogLines.map { line ->
            CollaborationLine(
                speaker = agentNameLabel(
                    line.agentName.ifBlank { line.agentKey },
                    customAssistantName = assistantDisplayName,
                ),
                text = localizeAssistantMetaText(line.content),
                status = line.status.orEmpty(),
                durationMs = line.durationMs ?: 0L,
            )
        }
    }
    return uiState.stageTimeline.map { item ->
        CollaborationLine(
            speaker = assistantDisplayName
                ?.takeIf { it.isNotBlank() }
                ?: "AI 助学团",
            text = localizeAssistantMetaText(
                listOfNotNull(item.title, item.detail)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
            ),
            status = "RUNNING",
            durationMs = item.elapsedMs,
        )
    }
}
