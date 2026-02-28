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
    val grade = varchar("grade", 32).nullable()
    val createdAt = datetime("created_at")
    val updatedAt = datetime("updated_at")

    override val primaryKey = PrimaryKey(id)

    init {
        index(false, username)
        index(false, createdAt)
    }
}

object ProblemRecordsTable : LongIdTable("problem_records") {
    val userId = long("user_id")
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
        index(false, createdAt)
        index(false, userId, createdAt)
    }
}

object ReciteRecordsTable : LongIdTable("recite_records") {
    val userId = long("user_id")
    val referenceText = text("reference_text")
    val recitedText = text("recited_text")
    val accuracy = double("accuracy")
    val missingWordsJson = text("missing_words_json")
    val wrongWordsJson = text("wrong_words_json")
    val suggestion = text("suggestion")
    val createdAt = datetime("created_at")

    init {
        index(false, userId)
        index(false, createdAt)
        index(false, userId, createdAt)
    }
}

object WrongBookTable : LongIdTable("wrong_book") {
    val userId = long("user_id")
    val sourceType = varchar("source_type", 16)
    val sourceRecordId = long("source_record_id")
    val questionText = text("question_text")
    val wrongAnswer = text("wrong_answer")
    val correctAnswer = text("correct_answer")
    val knowledgeTag = varchar("knowledge_tag", 64)
    val errorCount = integer("error_count")
    val createdAt = datetime("created_at")
    val updatedAt = datetime("updated_at")

    init {
        index(false, userId)
        index(false, knowledgeTag)
        index(false, createdAt)
        index(false, userId, updatedAt)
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
    val questionText = text("question_text")
    val knowledgeTag = varchar("knowledge_tag", 64)
    val reason = text("reason")
    val priority = integer("priority")
    val createdAt = datetime("created_at")

    init {
        index(false, userId)
        index(false, knowledgeTag)
        index(false, createdAt)
        index(false, userId, priority)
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

