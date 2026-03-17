package org.example.front.pages.plan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.example.front.model.SpaceAssistantPersona

@Composable
fun LearningSpaceAiSettingsPage(
    spaceName: String,
    persona: SpaceAssistantPersona?,
    isSaving: Boolean,
    onBack: () -> Unit,
    onSave: (
        assistantName: String,
        assistantAvatarKey: String,
        tone: String,
        responseStyle: String,
        proactivePlan: Boolean
    ) -> Unit
) {
    var assistantName by remember(spaceName, persona?.assistantName) {
        mutableStateOf(persona?.assistantName ?: "学习教练")
    }
    var avatarKey by remember(spaceName, persona?.assistantAvatarKey) {
        mutableStateOf(persona?.assistantAvatarKey ?: "coach")
    }
    var tone by remember(spaceName, persona?.tone) {
        mutableStateOf(persona?.tone ?: "鼓励型")
    }
    var responseStyle by remember(spaceName, persona?.responseStyle) {
        mutableStateOf(persona?.responseStyle ?: "步骤清晰")
    }
    var proactivePlan by remember(spaceName, persona?.proactivePlan) {
        mutableStateOf(persona?.proactivePlan ?: true)
    }
    val toneOptions = remember { listOf("鼓励型", "严格型", "伙伴型") }
    val responseStyleOptions = remember { listOf("步骤清晰", "简洁结论", "启发提问") }
    val avatarOptions = remember { listOf("coach", "star", "book") }
    val safeAssistantName = assistantName.trim().ifBlank { "学习教练" }
    val previewReply = remember(safeAssistantName, tone, responseStyle, proactivePlan) {
        buildPreviewReply(
            assistantName = safeAssistantName,
            tone = tone,
            responseStyle = responseStyle,
            proactivePlan = proactivePlan
        )
    }

    val capabilityTags = remember(tone, responseStyle, proactivePlan) {
        buildList {
            add("计划编排")
            add("目标倒计时")
            add("错题联动")
            add("背诵巩固")
            if (proactivePlan) add("主动提醒")
            when (tone) {
                "严格型" -> add("高强度督学")
                "伙伴型" -> add("同伴陪练")
                else -> add("节奏引导")
            }
            when (responseStyle) {
                "简洁结论" -> add("结论优先")
                "启发提问" -> add("提问引导")
                else -> add("步骤拆解")
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.82f)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = onBack,
                            enabled = !isSaving
                        ) { Text("返回") }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "AI设定",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "空间：$spaceName",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        TextButton(
                            onClick = {
                                onSave(
                                    assistantName.trim(),
                                    avatarKey.trim(),
                                    tone.trim(),
                                    responseStyle.trim(),
                                    proactivePlan
                                )
                            },
                            enabled = !isSaving && assistantName.isNotBlank()
                        ) { Text(if (isSaving) "保存中..." else "保存") }
                    }
                }
            }

            item {
                AiPersonaPreviewCard(
                    assistantName = safeAssistantName,
                    tone = tone,
                    responseStyle = responseStyle,
                    previewReply = previewReply
                )
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "基础设定",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        OutlinedTextField(
                            value = assistantName,
                            onValueChange = { assistantName = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("助教名称") }
                        )
                        Text(
                            text = "头像预设",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(avatarOptions) { item ->
                                FilterChip(
                                    selected = avatarKey == item,
                                    onClick = { avatarKey = item },
                                    label = { Text(item) }
                                )
                            }
                        }
                        OutlinedTextField(
                            value = avatarKey,
                            onValueChange = { avatarKey = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("头像Key（book/star/coach）") }
                        )
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "风格设定",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "语气风格",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(toneOptions) { item ->
                                FilterChip(
                                    selected = tone == item,
                                    onClick = { tone = item },
                                    label = { Text(item) }
                                )
                            }
                        }
                        Text(
                            text = "回答风格",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(responseStyleOptions) { item ->
                                FilterChip(
                                    selected = responseStyle == item,
                                    onClick = { responseStyle = item },
                                    label = { Text(item) }
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "主动规划开关",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "开启后会主动给出可执行学习安排",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = proactivePlan,
                                onCheckedChange = { proactivePlan = it }
                            )
                        }
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "能力标签预览",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(capabilityTags) { tag ->
                                Card(
                                    shape = RoundedCornerShape(999.dp),
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.78f)
                                    )
                                ) {
                                    Text(
                                        text = tag,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "工作台联动提示",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "当前设定将影响“学习空间-我的AI工作台”的建议文案与执行语气，不改变底层功能范围。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AiPersonaPreviewCard(
    assistantName: String,
    tone: String,
    responseStyle: String,
    previewReply: String
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.68f)
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "助教预览",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "$assistantName · $tone · $responseStyle",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
            ) {
                Text(
                    text = previewReply,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

private fun buildPreviewReply(
    assistantName: String,
    tone: String,
    responseStyle: String,
    proactivePlan: Boolean
): String {
    val tonePart = when (tone) {
        "严格型" -> "今天按计划执行，不拖延。"
        "伙伴型" -> "我们一起把今天的任务拿下。"
        else -> "你做得不错，继续保持节奏。"
    }
    val stylePart = when (responseStyle) {
        "简洁结论" -> "结论：先做错题回环，再做背诵巩固。"
        "启发提问" -> "你觉得先解决哪类薄弱点收益最高？"
        else -> "步骤：1) 查错题标签 2) 设30分钟复盘 3) 完成后自测。"
    }
    val proactivePart = if (proactivePlan) {
        "我会主动给你下一步安排。"
    } else {
        "需要时你再叫我生成方案。"
    }
    return "$assistantName：$tonePart $stylePart $proactivePart"
}
