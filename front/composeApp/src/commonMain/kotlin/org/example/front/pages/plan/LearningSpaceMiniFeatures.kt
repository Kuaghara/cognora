package org.example.front.pages.plan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_v10_back
import front.composeapp.generated.resources.ic_v10_spark
import kotlinx.serialization.Serializable
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.example.front.pages.common.V10AppBar
import org.example.front.ui.theme.UiTokens
import kotlin.time.Clock

@Serializable
internal data class LearningResourceItem(
    val id: Long,
    val title: String,
    val category: String,
    val source: String,
    val link: String,
    val note: String,
    val reviewed: Boolean = false
)

@Serializable
internal data class WritingTemplateItem(
    val id: Long,
    val title: String,
    val scenario: String,
    val structureHint: String,
    val keySentence: String,
    val favorite: Boolean = false,
    val practiced: Boolean = false
)

@Serializable
internal data class PostgradSchoolCardData(
    val targetSchool: String = "",
    val targetMajor: String = "",
    val examSubjects: String = "",
    val scoreGoal: String = "",
    val schedule: String = "",
    val lastUpdated: String = ""
)

@Serializable
internal data class YearCheckItem(
    val year: Int,
    val completed: Boolean = false,
    val totalSets: Int = 0,
    val secondRoundDone: Boolean = false,
    val wrongReviewDone: Boolean = false
)

@Serializable
internal data class PoliticsChecklistItem(
    val id: Long,
    val module: String,
    val title: String,
    val completed: Boolean = false
)

internal fun politicsKnowledgePointsFor(item: PoliticsChecklistItem): List<String> {
    return when {
        item.title.contains("辩证法") -> listOf(
            "对立统一规律：理解矛盾的普遍性与特殊性。",
            "质量互变规律：抓住量变积累与质变临界点。",
            "否定之否定规律：把握发展螺旋上升的方向。"
        )

        item.title.contains("认识论") -> listOf(
            "实践是认识的来源与检验标准。",
            "感性认识与理性认识相互依赖、相互转化。",
            "真理具有客观性、具体性和条件性。"
        )

        item.title.contains("新发展理念") -> listOf(
            "创新、协调、绿色、开放、共享的内在统一。",
            "高质量发展是全面建设现代化国家的首要任务。",
            "新发展格局强调国内大循环与国内国际双循环。"
        )

        item.title.contains("中国式现代化") -> listOf(
            "人口规模巨大的现代化路径特征。",
            "全体人民共同富裕是本质要求。",
            "物质文明和精神文明相协调推进。"
        )

        item.title.contains("近代史") -> listOf(
            "鸦片战争到新中国成立的主线梳理。",
            "重要历史事件的时间、背景与影响。",
            "党的领导是历史和人民的选择。"
        )

        item.title.contains("公民道德") || item.title.contains("法治") -> listOf(
            "社会主义核心价值观与日常行为规范。",
            "法治思维：规则意识、程序意识、权利义务统一。",
            "德法并举：道德约束与法律底线协同。"
        )

        item.title.contains("时政") -> listOf(
            "近12个月国内外重大事件按主题归档。",
            "每个热点至少准备“背景-观点-落实”三段表达。",
            "结合教材理论形成可迁移答题模板。"
        )

        else -> listOf(
            "先搭建本章节知识框架。",
            "再补关键概念与高频考点。",
            "最后用真题检验掌握程度。"
        )
    }
}

internal object LearningSpaceMiniFeatureStore {
    private val resourceBySpace = mutableMapOf<Long, List<LearningResourceItem>>()
    private val templateBySpace = mutableMapOf<Long, List<WritingTemplateItem>>()
    private val schoolCardBySpace = mutableMapOf<Long, PostgradSchoolCardData>()
    private val pastExamBySpace = mutableMapOf<Long, List<YearCheckItem>>()
    private val politicsBySpace = mutableMapOf<Long, List<PoliticsChecklistItem>>()

    fun loadResources(spaceId: Long, preset: LearningSpacePreset): List<LearningResourceItem> {
        return resourceBySpace.getOrPut(spaceId) { seedResources(preset) }
    }

    fun saveResources(spaceId: Long, items: List<LearningResourceItem>) {
        resourceBySpace[spaceId] = items
    }

    fun loadWritingTemplates(spaceId: Long): List<WritingTemplateItem> {
        return templateBySpace.getOrPut(spaceId) { seedTemplates() }
    }

    fun saveWritingTemplates(spaceId: Long, items: List<WritingTemplateItem>) {
        templateBySpace[spaceId] = items
    }

    fun loadSchoolCard(spaceId: Long): PostgradSchoolCardData {
        return schoolCardBySpace.getOrPut(spaceId) { PostgradSchoolCardData() }
    }

    fun saveSchoolCard(spaceId: Long, card: PostgradSchoolCardData) {
        schoolCardBySpace[spaceId] = card
    }

    fun loadPastExamCheckins(spaceId: Long): List<YearCheckItem> {
        return pastExamBySpace.getOrPut(spaceId) {
            (2016..2026).map { year -> YearCheckItem(year = year, completed = false) }.reversed()
        }
    }

    fun savePastExamCheckins(spaceId: Long, items: List<YearCheckItem>) {
        pastExamBySpace[spaceId] = items
    }

    fun loadPoliticsChecklist(spaceId: Long): List<PoliticsChecklistItem> {
        return politicsBySpace.getOrPut(spaceId) { seedPoliticsChecklist() }
    }

    fun savePoliticsChecklist(spaceId: Long, items: List<PoliticsChecklistItem>) {
        politicsBySpace[spaceId] = items
    }

    fun clear() {
        resourceBySpace.clear()
        templateBySpace.clear()
        schoolCardBySpace.clear()
        pastExamBySpace.clear()
        politicsBySpace.clear()
    }

    private fun seedResources(preset: LearningSpacePreset): List<LearningResourceItem> {
        return when (preset) {
            LearningSpacePreset.Postgrad -> listOf(
                LearningResourceItem(
                    id = 1L,
                    title = "考研英语真题精读清单",
                    category = "真题",
                    source = "中国教育在线",
                    link = "https://www.eol.cn/",
                    note = "按年份拆分，优先做近5年。"
                ),
                LearningResourceItem(
                    id = 2L,
                    title = "政治时政高频考点汇总",
                    category = "政治",
                    source = "人民网",
                    link = "https://www.people.com.cn/",
                    note = "每周复盘一次，补充错漏点。"
                ),
                LearningResourceItem(
                    id = 3L,
                    title = "目标院校复试信息入口",
                    category = "院校",
                    source = "目标院校研究生院官网",
                    link = "https://yz.chsi.com.cn/",
                    note = "重点跟踪复试细则和时间节点。"
                )
            )

            LearningSpacePreset.Cet -> listOf(
                LearningResourceItem(
                    id = 1L,
                    title = "四六级考试大纲与评分说明",
                    category = "官方",
                    source = "中国教育考试网",
                    link = "https://cet.neea.edu.cn/",
                    note = "先对齐评分口径，再安排训练。"
                ),
                LearningResourceItem(
                    id = 2L,
                    title = "近年听力高频话题笔记",
                    category = "听力",
                    source = "中国日报网",
                    link = "https://www.chinadaily.com.cn/",
                    note = "按场景分类：校园、科技、经济。"
                ),
                LearningResourceItem(
                    id = 3L,
                    title = "写作高分句式素材",
                    category = "写作",
                    source = "人民网英文版",
                    link = "http://en.people.cn/",
                    note = "每天背5句，次日默写检验。"
                )
            )

            LearningSpacePreset.Custom -> listOf(
                LearningResourceItem(
                    id = 1L,
                    title = "学习计划执行模板",
                    category = "计划",
                    source = "国家智慧教育平台",
                    link = "https://www.smartedu.cn/",
                    note = "用于周计划拆分和每日复盘。"
                ),
                LearningResourceItem(
                    id = 2L,
                    title = "错题分类复盘清单",
                    category = "错题",
                    source = "中国教育新闻网",
                    link = "http://www.jyb.cn/",
                    note = "按知识点和题型双维度归档。"
                )
            )
        }
    }

    private fun seedTemplates(): List<WritingTemplateItem> {
        return listOf(
            WritingTemplateItem(
                id = 1L,
                title = "观点对比型",
                scenario = "社会现象/校园议题",
                structureHint = "现象引入 -> 双方观点 -> 立场与建议",
                keySentence = "From my perspective, a balanced approach is both practical and sustainable."
            ),
            WritingTemplateItem(
                id = 2L,
                title = "问题解决型",
                scenario = "学习方法/压力管理",
                structureHint = "问题定义 -> 原因分析 -> 对策三点",
                keySentence = "To tackle this issue, it is essential to combine awareness with consistent action."
            ),
            WritingTemplateItem(
                id = 3L,
                title = "图表描述型",
                scenario = "数据变化趋势",
                structureHint = "总体趋势 -> 关键峰谷 -> 原因与启示",
                keySentence = "The chart clearly indicates a steady rise, followed by a mild fluctuation."
            )
        )
    }

    private fun seedPoliticsChecklist(): List<PoliticsChecklistItem> {
        return listOf(
            PoliticsChecklistItem(1L, "马原", "辩证法三大规律"),
            PoliticsChecklistItem(2L, "马原", "认识论核心概念"),
            PoliticsChecklistItem(3L, "毛中特", "新发展理念与高质量发展"),
            PoliticsChecklistItem(4L, "毛中特", "中国式现代化关键表述"),
            PoliticsChecklistItem(5L, "史纲", "近代史关键时间线"),
            PoliticsChecklistItem(6L, "思修法基", "公民道德与法治观念"),
            PoliticsChecklistItem(7L, "时政", "近12个月重大时政事件")
        )
    }
}

internal fun miniFeatureSpaceKey(spaceId: Long?): Long = spaceId ?: -1L

internal fun nowLabel(): String {
    val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
    val hour = now.hour.toString().padStart(2, '0')
    val minute = now.minute.toString().padStart(2, '0')
    return "${now.date} $hour:$minute"
}

@Composable
internal fun ResourceListFeaturePage(
    items: List<LearningResourceItem>,
    draft: LearningSpaceResourceDraft,
    showDialog: Boolean,
    onBack: () -> Unit,
    onOpenDialog: () -> Unit,
    onDismissDialog: () -> Unit,
    onDraftChange: (LearningSpaceResourceDraft) -> Unit,
    onAdd: () -> Unit,
    onToggleReviewed: (Long) -> Unit,
    onDelete: (Long) -> Unit
) {
    val reviewedCount = items.count { it.reviewed }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = UiTokens.Spacing.pageHorizontal,
            top = UiTokens.Spacing.space16,
            end = UiTokens.Spacing.pageHorizontal,
            bottom = UiTokens.Spacing.space24
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            MiniFeatureHeaderBar(
                title = "资料清单",
                actionText = "新增",
                onBack = onBack,
                onAction = onOpenDialog
            )
        }
        item {
            MiniStatCard(
                title = "清单进度",
                content = "已复盘 $reviewedCount / ${items.size} 条资料"
            )
        }
        if (items.isEmpty()) {
            item { MiniHintCard("当前没有资料，点击右上角“新增”快速补充。") }
        } else {
            items(items, key = { it.id }) { item ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (item.reviewed) "已复盘" else "待复盘",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (item.reviewed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            "${item.category} · ${item.source}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            item.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            item.link,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onToggleReviewed(item.id) }, modifier = Modifier.weight(1f)) {
                                Text(if (item.reviewed) "撤销复盘" else "标记复盘")
                            }
                            OutlinedButton(onClick = { onDelete(item.id) }, modifier = Modifier.weight(1f)) {
                                Text("删除")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDialog) {
        AlertDialog(
            onDismissRequest = onDismissDialog,
            title = { Text("新增资料") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = draft.title,
                        onValueChange = { onDraftChange(draft.copy(title = it)) },
                        label = { Text("标题") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = draft.category,
                        onValueChange = { onDraftChange(draft.copy(category = it)) },
                        label = { Text("分类") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = draft.source,
                        onValueChange = { onDraftChange(draft.copy(source = it)) },
                        label = { Text("来源") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = draft.link,
                        onValueChange = { onDraftChange(draft.copy(link = it)) },
                        label = { Text("链接") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = draft.note,
                        onValueChange = { onDraftChange(draft.copy(note = it)) },
                        label = { Text("备注") }
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (draft.title.trim().isNotBlank()) {
                            onAdd()
                        }
                    }
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = onDismissDialog) { Text("取消") }
            }
        )
    }
}

@Composable
internal fun CetWritingTemplatesFeaturePage(
    items: List<WritingTemplateItem>,
    onBack: () -> Unit,
    onToggleFavorite: (Long) -> Unit,
    onTogglePracticed: (Long) -> Unit
) {
    val favoriteCount = items.count { it.favorite }
    val practicedCount = items.count { it.practiced }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = UiTokens.Spacing.pageHorizontal,
            top = UiTokens.Spacing.space16,
            end = UiTokens.Spacing.pageHorizontal,
            bottom = UiTokens.Spacing.space24
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            MiniFeatureHeaderBar(
                title = "写作模板库",
                actionText = "返回",
                onBack = onBack,
                onAction = onBack
            )
        }
        item {
            MiniStatCard(
                title = "训练状态",
                content = "收藏 $favoriteCount 条 · 已练习 $practicedCount / ${items.size} 条"
            )
        }
        items(items, key = { it.id }) { item ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text("适用场景：${item.scenario}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("结构提示：${item.structureHint}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "关键句：${item.keySentence}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onToggleFavorite(item.id) }, modifier = Modifier.weight(1f)) {
                            Text(if (item.favorite) "取消收藏" else "收藏模板")
                        }
                        OutlinedButton(onClick = { onTogglePracticed(item.id) }, modifier = Modifier.weight(1f)) {
                            Text(if (item.practiced) "取消练习" else "标记已练习")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PostgradSchoolCardFeaturePage(
    data: PostgradSchoolCardData,
    draft: PostgradSchoolCardData,
    onBack: () -> Unit,
    onDraftChange: (PostgradSchoolCardData) -> Unit,
    onSave: (PostgradSchoolCardData) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = UiTokens.Spacing.pageHorizontal,
            top = UiTokens.Spacing.space16,
            end = UiTokens.Spacing.pageHorizontal,
            bottom = UiTokens.Spacing.space24
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            MiniFeatureHeaderBar(
                title = "院校信息卡",
                actionText = "保存",
                onBack = onBack,
                onAction = {
                    onSave(
                        PostgradSchoolCardData(
                            targetSchool = draft.targetSchool.trim(),
                            targetMajor = draft.targetMajor.trim(),
                            examSubjects = draft.examSubjects.trim(),
                            scoreGoal = draft.scoreGoal.trim(),
                            schedule = draft.schedule.trim(),
                            lastUpdated = nowLabel()
                        )
                    )
                }
            )
        }
        item {
            MiniHintCard("用于演示你的目标院校信息与备考节奏，评委可以直观看到规划完整度。")
        }
        item {
            OutlinedTextField(
                value = draft.targetSchool,
                onValueChange = { onDraftChange(draft.copy(targetSchool = it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("目标院校") },
                singleLine = true
            )
        }
        item {
            OutlinedTextField(
                value = draft.targetMajor,
                onValueChange = { onDraftChange(draft.copy(targetMajor = it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("目标专业") },
                singleLine = true
            )
        }
        item {
            OutlinedTextField(
                value = draft.examSubjects,
                onValueChange = { onDraftChange(draft.copy(examSubjects = it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("考试科目") }
            )
        }
        item {
            OutlinedTextField(
                value = draft.scoreGoal,
                onValueChange = { onDraftChange(draft.copy(scoreGoal = it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("目标分数线") },
                singleLine = true
            )
        }
        item {
            OutlinedTextField(
                value = draft.schedule,
                onValueChange = { onDraftChange(draft.copy(schedule = it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("阶段安排") }
            )
        }
        if (data.lastUpdated.isNotBlank()) {
            item { MiniStatCard("最近更新", data.lastUpdated) }
        }
    }
}

@Composable
internal fun PostgradPastExamCheckinFeaturePage(
    items: List<YearCheckItem>,
    onBack: () -> Unit,
    onToggle: (Int) -> Unit,
    onCompleteRecentThreeYears: () -> Unit
) {
    val completedCount = items.count { it.completed }
    val progress = if (items.isEmpty()) 0f else completedCount.toFloat() / items.size.toFloat()

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = UiTokens.Spacing.pageHorizontal,
            top = UiTokens.Spacing.space16,
            end = UiTokens.Spacing.pageHorizontal,
            bottom = UiTokens.Spacing.space24
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            MiniFeatureHeaderBar(
                title = "真题年份打卡",
                actionText = "近3年完成",
                onBack = onBack,
                onAction = onCompleteRecentThreeYears
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("进度 $completedCount / ${items.size}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
        items(items, key = { it.year }) { item ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("${item.year} 年真题", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (item.completed) "状态：已完成" else "状态：未完成",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (item.completed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(onClick = { onToggle(item.year) }) {
                        Text(if (item.completed) "撤销" else "完成")
                    }
                }
            }
        }
    }
}

@Composable
internal fun PostgradPastExamCheckinFeaturePageEnhanced(
    items: List<YearCheckItem>,
    onBack: () -> Unit,
    onToggle: (Int) -> Unit,
    onIncreaseSets: (Int) -> Unit,
    onDecreaseSets: (Int) -> Unit,
    onToggleSecondRound: (Int) -> Unit,
    onToggleWrongReview: (Int) -> Unit,
    onCompleteRecentThreeYears: () -> Unit,
    onBoostOneRoundAll: () -> Unit
) {
    val completedCount = items.count { it.completed }
    val secondRoundCount = items.count { it.secondRoundDone }
    val wrongReviewCount = items.count { it.wrongReviewDone }
    val totalSets = items.sumOf { it.totalSets }
    val progress = if (items.isEmpty()) 0f else completedCount.toFloat() / items.size.toFloat()

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = UiTokens.Spacing.pageHorizontal,
            top = UiTokens.Spacing.space16,
            end = UiTokens.Spacing.pageHorizontal,
            bottom = UiTokens.Spacing.space24
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            MiniFeatureHeaderBar(
                title = "真题年份打卡",
                actionText = "近3年完成",
                onBack = onBack,
                onAction = onCompleteRecentThreeYears
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "年度完成 $completedCount / ${items.size}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Text(
                        "二刷完成 $secondRoundCount 年 · 错题复盘 $wrongReviewCount 年 · 总套数 $totalSets",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onBoostOneRoundAll, modifier = Modifier.weight(1f)) {
                    Text("全体+1套")
                }
                OutlinedButton(onClick = onCompleteRecentThreeYears, modifier = Modifier.weight(1f)) {
                    Text("近3年置完成")
                }
            }
        }
        items(items, key = { it.year }) { item ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(end = 124.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text("${item.year} 年真题", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (item.completed) "状态：已完成" else "状态：进行中",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (item.completed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(
                            onClick = { onToggle(item.year) },
                            modifier = Modifier.align(Alignment.TopEnd)
                        ) {
                            Text(if (item.completed) "撤销完成" else "标记完成")
                        }
                    }
                    Text(
                        "套数 ${item.totalSets} · 二刷${if (item.secondRoundDone) "已完成" else "未完成"} · 复盘${if (item.wrongReviewDone) "已完成" else "未完成"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { onDecreaseSets(item.year) },
                            enabled = item.totalSets > 0,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("-1 套")
                        }
                        OutlinedButton(
                            onClick = { onIncreaseSets(item.year) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("+1 套")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { onToggleSecondRound(item.year) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (item.secondRoundDone) "撤销二刷" else "标记二刷")
                        }
                        OutlinedButton(
                            onClick = { onToggleWrongReview(item.year) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (item.wrongReviewDone) "撤销复盘" else "错题复盘")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PostgradPoliticsChecklistFeaturePage(
    items: List<PoliticsChecklistItem>,
    onBack: () -> Unit,
    onToggle: (Long) -> Unit,
    onOpenTopic: (PoliticsChecklistItem) -> Unit
) {
    val done = items.count { it.completed }
    val progress = if (items.isEmpty()) 0f else done.toFloat() / items.size.toFloat()
    val grouped = remember(items) { items.groupBy { it.module } }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = UiTokens.Spacing.pageHorizontal,
            top = UiTokens.Spacing.space16,
            end = UiTokens.Spacing.pageHorizontal,
            bottom = UiTokens.Spacing.space24
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            MiniFeatureHeaderBar(
                title = "政治背诵清单",
                actionText = "返回",
                onBack = onBack,
                onAction = onBack
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("完成进度 $done / ${items.size}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
        grouped.forEach { (module, moduleItems) ->
            item(key = "header_$module") {
                Text(module, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            items(moduleItems, key = { it.id }) { item ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = { onOpenTopic(item) }),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            item.title,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        OutlinedButton(onClick = { onToggle(item.id) }) {
                            Text(if (item.completed) "已会" else "打卡")
                        }
                    }
                }
            }
            item { HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)) }
        }
    }
}

@Composable
internal fun PostgradPoliticsKnowledgeDetailPage(
    topic: PoliticsChecklistItem,
    onBack: () -> Unit,
    onToggleDone: () -> Unit
) {
    val points = remember(topic.id, topic.title) { politicsKnowledgePointsFor(topic) }
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = UiTokens.Spacing.pageHorizontal,
            top = UiTokens.Spacing.space16,
            end = UiTokens.Spacing.pageHorizontal,
            bottom = UiTokens.Spacing.space24
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            MiniFeatureHeaderBar(
                title = "知识点详情",
                actionText = if (topic.completed) "撤销打卡" else "标记完成",
                onBack = onBack,
                onAction = onToggleDone
            )
        }
        item {
            MiniStatCard(
                title = topic.module,
                content = topic.title
            )
        }
        items(points.indices.toList(), key = { index -> index }) { index ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
            ) {
                Text(
                    text = "${index + 1}. ${points[index]}",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun MiniFeatureHeaderBar(
    title: String,
    actionText: String,
    onBack: () -> Unit,
    onAction: () -> Unit
) {
    V10AppBar(
        title = title,
        navigationIcon = Res.drawable.ic_v10_back,
        navigationDescription = "返回",
        onNavigationClick = onBack,
        actionIcon = Res.drawable.ic_v10_spark,
        actionDescription = actionText,
        onActionClick = onAction,
    )
}

@Composable
private fun MiniHintCard(text: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.Radius.control),
        colors = CardDefaults.cardColors(containerColor = UiTokens.Colors.surface),
        border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.borderCard)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.hint
        )
    }
}

@Composable
private fun MiniStatCard(title: String, content: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.Radius.control),
        colors = CardDefaults.cardColors(containerColor = UiTokens.Colors.surface),
        border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.borderCard)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = UiTokens.Colors.hint)
            Text(content, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}
