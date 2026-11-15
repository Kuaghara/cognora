package com.eduapp.backen.data.database

import org.jetbrains.exposed.v1.core.dao.id.LongIdTable
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.javatime.date
import org.jetbrains.exposed.v1.javatime.datetime

/** 用户表（users）：存储账户登录与基本信息。 */
object UsersTable : Table("users") {
    val id = long("id")
    val username = varchar("username", 64)
    val passwordHash = varchar("password_hash", 255).nullable()
    val displayName = varchar("display_name", 64).nullable()
    val avatarKey = varchar("avatar_key", 64).default("book")
    val grade = varchar("grade", 32).nullable()
    val createdAt = datetime("created_at")
    val updatedAt = datetime("updated_at")
    override val primaryKey = PrimaryKey(id)
    init { index(false, username); index(false, createdAt) }
}

/** 学习空间表（learning_spaces）：存储用户创建的学习空间及其配置。 */
object LearningSpacesTable : LongIdTable("learning_spaces") {
    val userId = long("user_id")
    val name = varchar("name", 128)
    val presetType = varchar("preset_type", 16).default("CUSTOM")
    val goal = varchar("goal", 255).nullable()
    val examDate = date("exam_date").nullable()
    val isActive = bool("is_active").default(false)
    val isDeleted = bool("is_deleted").default(false)
    val createdAt = datetime("created_at")
    val updatedAt = datetime("updated_at")
    init { index(false, userId); index(false, userId, isActive, isDeleted); index(false, userId, createdAt); index(false, userId, updatedAt); index(false, userId, name); index(false, userId, presetType) }
}

/** 助教人设表（assistant_personas）：存储各空间下 AI 助教的人设配置。 */
object AssistantPersonasTable : LongIdTable("assistant_personas") {
    val userId = long("user_id"); val spaceId = long("space_id"); val assistantName = varchar("assistant_name", 64)
    val assistantAvatarKey = varchar("assistant_avatar_key", 64).default("coach")
    val assistantBio = varchar("assistant_bio", 200).default("我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。")
    val tone = varchar("tone", 32).default("鼓励型"); val responseStyle = varchar("response_style", 32).default("步骤清晰"); val proactivePlan = bool("proactive_plan").default(true)
    val createdAt = datetime("created_at"); val updatedAt = datetime("updated_at")
    init { index(true, userId, spaceId); index(false, userId); index(false, spaceId); index(false, updatedAt) }
}

/** 空间工作区配置表（space_workspace_configs）：存储各空间二级功能开启情况。 */
object SpaceWorkspaceConfigsTable : LongIdTable("space_workspace_configs") {
    val userId = long("user_id"); val spaceId = long("space_id"); val secondaryFeaturesJson = text("secondary_features_json"); val createdAt = datetime("created_at"); val updatedAt = datetime("updated_at")
    init { index(true, userId, spaceId); index(false, userId); index(false, spaceId); index(false, updatedAt) }
}

/** 空间小功能数据表（space_feature_data）：按 featureCode 存储各小功能的 JSON 负载。 */
object SpaceFeatureDataTable : LongIdTable("space_feature_data") {
    val userId = long("user_id"); val spaceId = long("space_id"); val featureCode = varchar("feature_code", 64); val payloadJson = text("payload_json"); val createdAt = datetime("created_at"); val updatedAt = datetime("updated_at")
    init { index(true, userId, spaceId, featureCode); index(false, userId); index(false, spaceId); index(false, featureCode); index(false, updatedAt) }
}

/** 空间精选资料表（space_curated_content）：存储精选的学习资料内容。 */
object SpaceCuratedContentTable : LongIdTable("space_curated_content") {
    val spaceId = reference("space_id", LearningSpacesTable.id); val category = varchar("category", 64); val title = varchar("title", 200); val summary = varchar("summary", 500).nullable(); val content = text("content"); val tagsJson = text("tags_json"); val sortOrder = integer("sort_order").default(0); val isEnabled = bool("is_enabled").default(true); val updatedAt = datetime("updated_at")
    init { index(false, spaceId); index(false, category); index(false, isEnabled); index(false, sortOrder); index(false, updatedAt) }
}

/** 题目记录表（problem_records）：存储拍照判题的完整记录。 */
object ProblemRecordsTable : LongIdTable("problem_records") {
    val userId = long("user_id"); val spaceId = reference("space_id", LearningSpacesTable.id).nullable(); val questionText = text("question_text"); val ocrText = text("ocr_text"); val standardAnswer = text("standard_answer"); val isCorrect = bool("is_correct"); val score = integer("score"); val errorType = varchar("error_type", 32); val explanation = text("explanation"); val knowledgeTagsJson = text("knowledge_tags_json"); val createdAt = datetime("created_at")
    init { index(false, userId); index(false, spaceId); index(false, createdAt); index(false, userId, spaceId, createdAt) }
}

/** 背诵记录表（recite_records）：存储背诵检查的完整记录。 */
object ReciteRecordsTable : LongIdTable("recite_records") {
    val userId = long("user_id"); val spaceId = reference("space_id", LearningSpacesTable.id).nullable(); val referenceText = text("reference_text"); val recitedText = text("recited_text"); val accuracy = double("accuracy"); val missingWordsJson = text("missing_words_json"); val wrongWordsJson = text("wrong_words_json"); val suggestion = text("suggestion"); val createdAt = datetime("created_at")
    init { index(false, userId); index(false, spaceId); index(false, createdAt); index(false, userId, spaceId, createdAt) }
}

/** 背诵文章表（recite_articles）：存储用户创建或内置的背诵文章。 */
object ReciteArticlesTable : LongIdTable("recite_articles") {
    val userId = long("user_id"); val spaceId = reference("space_id", LearningSpacesTable.id).nullable(); val title = varchar("title", 128); val content = text("content"); val sourceLabel = varchar("source_label", 32).default("自定义"); val isBuiltin = bool("is_builtin").default(false); val isDeleted = bool("is_deleted").default(false); val createdAt = datetime("created_at"); val updatedAt = datetime("updated_at")
    init { index(false, userId); index(false, spaceId); index(false, userId, isBuiltin); index(false, userId, spaceId, isBuiltin); index(false, userId, createdAt) }
}

/** 错题本表（wrong_book）：存储用户错题及其清洗状态。 */
object WrongBookTable : LongIdTable("wrong_book") {
    val userId = long("user_id"); val spaceId = reference("space_id", LearningSpacesTable.id).nullable(); val sourceType = varchar("source_type", 16); val sourceRecordId = long("source_record_id"); val questionText = text("question_text"); val wrongAnswer = text("wrong_answer"); val correctAnswer = text("correct_answer"); val knowledgeTag = varchar("knowledge_tag", 64); val priority = integer("priority").default(3); val note = varchar("note", 500).nullable(); val cleanedByAi = bool("cleaned_by_ai").default(false); val cleanConfidence = integer("clean_confidence").nullable(); val errorCount = integer("error_count"); val createdAt = datetime("created_at"); val updatedAt = datetime("updated_at")
    init { index(false, userId); index(false, spaceId); index(false, knowledgeTag); index(false, createdAt); index(false, userId, spaceId, updatedAt) }
}

/** 知识点标签表（knowledge_tags）：追踪各知识点的掌握度与错误次数。 */
object KnowledgeTagsTable : LongIdTable("knowledge_tags") {
    val userId = long("user_id"); val knowledgeTag = varchar("knowledge_tag", 64); val masteryLevel = double("mastery_level"); val wrongCount = integer("wrong_count"); val createdAt = datetime("created_at"); val updatedAt = datetime("updated_at")
    init { index(true, userId, knowledgeTag); index(false, knowledgeTag); index(false, createdAt) }
}

/** 推荐题目表（recommendations）：存储 AI 生成的个性化推荐题目。 */
object RecommendationsTable : LongIdTable("recommendations") {
    val userId = long("user_id"); val spaceId = reference("space_id", LearningSpacesTable.id).nullable(); val questionText = text("question_text"); val knowledgeTag = varchar("knowledge_tag", 64); val reason = text("reason"); val answerText = text("answer_text").nullable(); val priority = integer("priority"); val createdAt = datetime("created_at")
    init { index(false, userId); index(false, spaceId); index(false, knowledgeTag); index(false, createdAt); index(false, userId, spaceId, priority) }
}

/** 助教消息表（assistant_messages）：存储 AI 助学团对话历史。 */
object AssistantMessagesTable : LongIdTable("assistant_messages") {
    val userId = long("user_id"); val role = varchar("role", 16); val content = text("content"); val createdAt = datetime("created_at")
    init { index(false, userId); index(false, createdAt); index(false, userId, createdAt) }
}

/** 学习报告表（study_reports）：存储周级/日级学习统计数据。 */
object StudyReportsTable : LongIdTable("study_reports") {
    val userId = long("user_id"); val reportDate = date("report_date"); val weekStart = date("week_start"); val weekEnd = date("week_end"); val totalProblems = integer("total_problems"); val correctProblems = integer("correct_problems"); val totalRecites = integer("total_recites"); val avgReciteAccuracy = double("avg_recite_accuracy"); val createdAt = datetime("created_at"); val updatedAt = datetime("updated_at")
    init { index(true, userId, reportDate); index(false, createdAt) }
}

/** 学习计划表（study_plans）：存储用户创建的学习计划。 */
object StudyPlansTable : LongIdTable("study_plans") {
    val userId = long("user_id"); val spaceId = reference("space_id", LearningSpacesTable.id).nullable(); val planType = varchar("plan_type", 16); val title = varchar("title", 200); val startDate = date("start_date"); val endDate = date("end_date"); val isLongTerm = bool("is_long_term").default(false); val status = varchar("status", 16).default("PENDING"); val planSource = varchar("source", 16).default("MANUAL"); val createdAt = datetime("created_at"); val updatedAt = datetime("updated_at")
    init { index(false, userId); index(false, spaceId); index(false, userId, spaceId, startDate); index(false, userId, spaceId, endDate); index(false, userId, spaceId, status); index(false, userId, spaceId, createdAt) }
}
