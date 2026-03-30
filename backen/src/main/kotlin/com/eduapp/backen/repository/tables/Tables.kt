package com.eduapp.backen.repository.tables

import org.jetbrains.exposed.dao.id.LongIdTable
import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.date
import org.jetbrains.exposed.sql.javatime.datetime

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

    init {
        index(false, username)
        index(false, createdAt)
    }
}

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

    init {
        index(false, userId)
        index(false, userId, isActive, isDeleted)
        index(false, userId, createdAt)
        index(false, userId, updatedAt)
        index(false, userId, name)
        index(false, userId, presetType)
    }
}

object AssistantPersonasTable : LongIdTable("assistant_personas") {
    val userId = long("user_id")
    val spaceId = long("space_id")
    val assistantName = varchar("assistant_name", 64)
    val assistantAvatarKey = varchar("assistant_avatar_key", 64).default("coach")
    val assistantBio = varchar("assistant_bio", 200).default("我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。")
    val tone = varchar("tone", 32).default("鼓励型")
    val responseStyle = varchar("response_style", 32).default("步骤清晰")
    val proactivePlan = bool("proactive_plan").default(true)
    val createdAt = datetime("created_at")
    val updatedAt = datetime("updated_at")

    init {
        index(true, userId, spaceId)
        index(false, userId)
        index(false, spaceId)
        index(false, updatedAt)
    }
}

object SpaceWorkspaceConfigsTable : LongIdTable("space_workspace_configs") {
    val userId = long("user_id")
    val spaceId = long("space_id")
    val secondaryFeaturesJson = text("secondary_features_json")
    val createdAt = datetime("created_at")
    val updatedAt = datetime("updated_at")

    init {
        index(true, userId, spaceId)
        index(false, userId)
        index(false, spaceId)
        index(false, updatedAt)
    }
}

object SpaceFeatureDataTable : LongIdTable("space_feature_data") {
    val userId = long("user_id")
    val spaceId = long("space_id")
    val featureCode = varchar("feature_code", 64)
    val payloadJson = text("payload_json")
    val createdAt = datetime("created_at")
    val updatedAt = datetime("updated_at")

    init {
        index(true, userId, spaceId, featureCode)
        index(false, userId)
        index(false, spaceId)
        index(false, featureCode)
        index(false, updatedAt)
    }
}

object SpaceCuratedContentTable : LongIdTable("space_curated_content") {
    val spaceId = reference("space_id", LearningSpacesTable.id)
    val category = varchar("category", 64)
    val title = varchar("title", 200)
    val summary = varchar("summary", 500).nullable()
    val content = text("content")
    val tagsJson = text("tags_json")
    val sortOrder = integer("sort_order").default(0)
    val isEnabled = bool("is_enabled").default(true)
    val updatedAt = datetime("updated_at")

    init {
        index(false, spaceId)
        index(false, category)
        index(false, isEnabled)
        index(false, sortOrder)
        index(false, updatedAt)
    }
}

object ProblemRecordsTable : LongIdTable("problem_records") {
    val userId = long("user_id")
    val spaceId = reference("space_id", LearningSpacesTable.id).nullable()
    val questionText = text("question_text")
    val ocrText = text("ocr_text")
    val standardAnswer = text("standard_answer")
    val isCorrect = bool("is_correct")
    val score = integer("score")
    val errorType = varchar("error_type", 32)
    val explanation = text("explanation")
    val knowledgeTagsJson = text("knowledge_tags_json")
    val createdAt = datetime("created_at")

    init {
        index(false, userId)
        index(false, spaceId)
        index(false, createdAt)
        index(false, userId, spaceId, createdAt)
    }
}

object ReciteRecordsTable : LongIdTable("recite_records") {
    val userId = long("user_id")
    val spaceId = reference("space_id", LearningSpacesTable.id).nullable()
    val referenceText = text("reference_text")
    val recitedText = text("recited_text")
    val accuracy = double("accuracy")
    val missingWordsJson = text("missing_words_json")
    val wrongWordsJson = text("wrong_words_json")
    val suggestion = text("suggestion")
    val createdAt = datetime("created_at")

    init {
        index(false, userId)
        index(false, spaceId)
        index(false, createdAt)
        index(false, userId, spaceId, createdAt)
    }
}

object ReciteArticlesTable : LongIdTable("recite_articles") {
    val userId = long("user_id")
    val spaceId = reference("space_id", LearningSpacesTable.id).nullable()
    val title = varchar("title", 128)
    val content = text("content")
    val sourceLabel = varchar("source_label", 32).default("\u81ea\u5b9a\u4e49")
    val isBuiltin = bool("is_builtin").default(false)
    val isDeleted = bool("is_deleted").default(false)
    val createdAt = datetime("created_at")
    val updatedAt = datetime("updated_at")

    init {
        index(false, userId)
        index(false, spaceId)
        index(false, userId, isBuiltin)
        index(false, userId, spaceId, isBuiltin)
        index(false, userId, createdAt)
    }
}

object WrongBookTable : LongIdTable("wrong_book") {
    val userId = long("user_id")
    val spaceId = reference("space_id", LearningSpacesTable.id).nullable()
    val sourceType = varchar("source_type", 16)
    val sourceRecordId = long("source_record_id")
    val questionText = text("question_text")
    val wrongAnswer = text("wrong_answer")
    val correctAnswer = text("correct_answer")
    val knowledgeTag = varchar("knowledge_tag", 64)
    val priority = integer("priority").default(3)
    val note = varchar("note", 500).nullable()
    val cleanedByAi = bool("cleaned_by_ai").default(false)
    val cleanConfidence = integer("clean_confidence").nullable()
    val errorCount = integer("error_count")
    val createdAt = datetime("created_at")
    val updatedAt = datetime("updated_at")

    init {
        index(false, userId)
        index(false, spaceId)
        index(false, knowledgeTag)
        index(false, createdAt)
        index(false, userId, spaceId, updatedAt)
    }
}

object KnowledgeTagsTable : LongIdTable("knowledge_tags") {
    val userId = long("user_id")
    val knowledgeTag = varchar("knowledge_tag", 64)
    val masteryLevel = double("mastery_level")
    val wrongCount = integer("wrong_count")
    val createdAt = datetime("created_at")
    val updatedAt = datetime("updated_at")

    init {
        index(true, userId, knowledgeTag)
        index(false, knowledgeTag)
        index(false, createdAt)
    }
}

object RecommendationsTable : LongIdTable("recommendations") {
    val userId = long("user_id")
    val spaceId = reference("space_id", LearningSpacesTable.id).nullable()
    val questionText = text("question_text")
    val knowledgeTag = varchar("knowledge_tag", 64)
    val reason = text("reason")
    // 为兼容数据库在线迁移，保持该字段可空。
    // 在部分数据库版本中，文本列变更时不接受默认空串。
    val answerText = text("answer_text").nullable()
    val priority = integer("priority")
    val createdAt = datetime("created_at")

    init {
        index(false, userId)
        index(false, spaceId)
        index(false, knowledgeTag)
        index(false, createdAt)
        index(false, userId, spaceId, priority)
    }
}

object AssistantMessagesTable : LongIdTable("assistant_messages") {
    val userId = long("user_id")
    val role = varchar("role", 16)
    val content = text("content")
    val createdAt = datetime("created_at")

    init {
        index(false, userId)
        index(false, createdAt)
        index(false, userId, createdAt)
    }
}

object StudyReportsTable : LongIdTable("study_reports") {
    val userId = long("user_id")
    val reportDate = date("report_date")
    val weekStart = date("week_start")
    val weekEnd = date("week_end")
    val totalProblems = integer("total_problems")
    val correctProblems = integer("correct_problems")
    val totalRecites = integer("total_recites")
    val avgReciteAccuracy = double("avg_recite_accuracy")
    val createdAt = datetime("created_at")
    val updatedAt = datetime("updated_at")

    init {
        index(true, userId, reportDate)
        index(false, createdAt)
    }
}

object StudyPlansTable : LongIdTable("study_plans") {
    val userId = long("user_id")
    val spaceId = reference("space_id", LearningSpacesTable.id).nullable()
    val planType = varchar("plan_type", 16)
    val title = varchar("title", 200)
    val startDate = date("start_date")
    val endDate = date("end_date")
    val isLongTerm = bool("is_long_term").default(false)
    val status = varchar("status", 16).default("PENDING")
    val planSource = varchar("source", 16).default("MANUAL")
    val createdAt = datetime("created_at")
    val updatedAt = datetime("updated_at")

    init {
        index(false, userId)
        index(false, spaceId)
        index(false, userId, spaceId, startDate)
        index(false, userId, spaceId, endDate)
        index(false, userId, spaceId, status)
        index(false, userId, spaceId, createdAt)
    }
}

