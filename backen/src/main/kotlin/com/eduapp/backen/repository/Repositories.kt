package com.eduapp.backen.repository

import com.eduapp.backen.domain.model.RecommendationDraft
import com.eduapp.backen.domain.model.WrongBookSnapshot
import com.eduapp.backen.repository.tables.*
import com.eduapp.backen.util.JsonListCodec
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.LocalDateTime

@Repository
class UserRepository(private val clock: Clock) {
    fun findById(userId: Long): UserAccountRow? = transaction {
        UsersTable.selectAll()
            .where { UsersTable.id eq userId }
            .limit(1)
            .map(::toUserRow)
            .firstOrNull()
    }

    fun findByUsername(username: String): UserAccountRow? = transaction {
        UsersTable.selectAll()
            .where { UsersTable.username eq username }
            .limit(1)
            .map(::toUserRow)
            .firstOrNull()
    }

    fun createUser(
        username: String,
        passwordHash: String,
        displayName: String?,
        grade: String?
    ): UserAccountRow = transaction {
        val now = LocalDateTime.now(clock)
        val newId = nextUserId()
        UsersTable.insert {
            it[id] = newId
            it[UsersTable.username] = username
            it[UsersTable.passwordHash] = passwordHash
            it[UsersTable.displayName] = displayName
            it[UsersTable.grade] = grade
            it[UsersTable.createdAt] = now
            it[UsersTable.updatedAt] = now
        }
        UserAccountRow(
            id = newId,
            username = username,
            passwordHash = passwordHash,
            displayName = displayName,
            grade = grade,
            createdAt = now,
            updatedAt = now
        )
    }

    fun touchUpdatedAt(userId: Long) {
        transaction {
            UsersTable.update({ UsersTable.id eq userId }) {
                it[updatedAt] = LocalDateTime.now(clock)
            }
        }
    }

    fun ensureUser(userId: Long) {
        transaction {
            val exists = UsersTable.selectAll()
                .where { UsersTable.id eq userId }
                .limit(1)
                .count() > 0
            if (!exists) {
                val now = LocalDateTime.now(clock)
                UsersTable.insert {
                    it[id] = userId
                    it[username] = "user_$userId"
                    it[passwordHash] = null
                    it[displayName] = "同学$userId"
                    it[grade] = null
                    it[UsersTable.createdAt] = now
                    it[UsersTable.updatedAt] = now
                }
            }
        }
    }

    private fun nextUserId(): Long {
        val latest = UsersTable.selectAll()
            .orderBy(UsersTable.id to SortOrder.DESC)
            .limit(1)
            .firstOrNull()
            ?.get(UsersTable.id)
            ?: 0L
        return latest + 1L
    }

    private fun toUserRow(row: ResultRow): UserAccountRow {
        return UserAccountRow(
            id = row[UsersTable.id],
            username = row[UsersTable.username],
            passwordHash = row[UsersTable.passwordHash],
            displayName = row[UsersTable.displayName],
            grade = row[UsersTable.grade],
            createdAt = row[UsersTable.createdAt],
            updatedAt = row[UsersTable.updatedAt]
        )
    }
}

@Repository
class ProblemRecordRepository(private val clock: Clock) {
    fun insert(
        userId: Long,
        questionText: String,
        ocrText: String,
        standardAnswer: String,
        isCorrect: Boolean,
        score: Int,
        errorType: String,
        explanation: String,
        knowledgeTags: List<String>
    ): Long = transaction {
        val now = LocalDateTime.now(clock)
        ProblemRecordsTable.insert {
            it[ProblemRecordsTable.userId] = userId
            it[ProblemRecordsTable.questionText] = questionText
            it[ProblemRecordsTable.ocrText] = ocrText
            it[ProblemRecordsTable.standardAnswer] = standardAnswer
            it[ProblemRecordsTable.isCorrect] = isCorrect
            it[ProblemRecordsTable.score] = score
            it[ProblemRecordsTable.errorType] = errorType
            it[ProblemRecordsTable.explanation] = explanation
            it[ProblemRecordsTable.knowledgeTagsJson] = JsonListCodec.encode(knowledgeTags)
            it[ProblemRecordsTable.createdAt] = now
        } get ProblemRecordsTable.id
    }.value

    fun findByUserAndRange(userId: Long, start: LocalDateTime, end: LocalDateTime): List<ProblemRecordRow> =
        transaction {
            ProblemRecordsTable.selectAll()
                .where {
                    (ProblemRecordsTable.userId eq userId) and
                            (ProblemRecordsTable.createdAt greaterEq start) and
                            (ProblemRecordsTable.createdAt lessEq end)
                }
                .orderBy(ProblemRecordsTable.createdAt to SortOrder.ASC)
                .map {
                    ProblemRecordRow(
                        id = it[ProblemRecordsTable.id].value,
                        userId = it[ProblemRecordsTable.userId],
                        isCorrect = it[ProblemRecordsTable.isCorrect],
                        score = it[ProblemRecordsTable.score],
                        createdAt = it[ProblemRecordsTable.createdAt]
                    )
                }
        }
}

@Repository
class ReciteRecordRepository(private val clock: Clock) {
    fun insert(
        userId: Long,
        referenceText: String,
        recitedText: String,
        accuracy: Double,
        missingWords: List<String>,
        wrongWords: List<String>,
        suggestion: String
    ): Long = transaction {
        val now = LocalDateTime.now(clock)
        ReciteRecordsTable.insert {
            it[ReciteRecordsTable.userId] = userId
            it[ReciteRecordsTable.referenceText] = referenceText
            it[ReciteRecordsTable.recitedText] = recitedText
            it[ReciteRecordsTable.accuracy] = accuracy
            it[ReciteRecordsTable.missingWordsJson] = JsonListCodec.encode(missingWords)
            it[ReciteRecordsTable.wrongWordsJson] = JsonListCodec.encode(wrongWords)
            it[ReciteRecordsTable.suggestion] = suggestion
            it[ReciteRecordsTable.createdAt] = now
        } get ReciteRecordsTable.id
    }.value

    fun findByUserAndRange(userId: Long, start: LocalDateTime, end: LocalDateTime): List<ReciteRecordRow> =
        transaction {
            ReciteRecordsTable.selectAll()
                .where {
                    (ReciteRecordsTable.userId eq userId) and
                            (ReciteRecordsTable.createdAt greaterEq start) and
                            (ReciteRecordsTable.createdAt lessEq end)
                }
                .orderBy(ReciteRecordsTable.createdAt to SortOrder.ASC)
                .map {
                    ReciteRecordRow(
                        id = it[ReciteRecordsTable.id].value,
                        userId = it[ReciteRecordsTable.userId],
                        accuracy = it[ReciteRecordsTable.accuracy],
                        createdAt = it[ReciteRecordsTable.createdAt]
                    )
                }
        }
}

@Repository
class WrongBookRepository(private val clock: Clock) {
    fun upsert(snapshot: WrongBookSnapshot) {
        transaction {
            val existing = WrongBookTable.selectAll().where {
                (WrongBookTable.userId eq snapshot.userId) and
                        (WrongBookTable.questionText eq snapshot.questionText) and
                        (WrongBookTable.knowledgeTag eq snapshot.knowledgeTag)
            }.singleOrNull()

            val now = LocalDateTime.now(clock)
            if (existing == null) {
                WrongBookTable.insert {
                    it[userId] = snapshot.userId
                    it[sourceType] = snapshot.sourceType
                    it[sourceRecordId] = snapshot.sourceRecordId
                    it[questionText] = snapshot.questionText
                    it[wrongAnswer] = snapshot.wrongAnswer
                    it[correctAnswer] = snapshot.correctAnswer
                    it[knowledgeTag] = snapshot.knowledgeTag
                    it[errorCount] = snapshot.errorCount
                    it[WrongBookTable.createdAt] = now
                    it[WrongBookTable.updatedAt] = now
                }
            } else {
                WrongBookTable.update({ WrongBookTable.id eq existing[WrongBookTable.id] }) {
                    it[sourceType] = snapshot.sourceType
                    it[sourceRecordId] = snapshot.sourceRecordId
                    it[wrongAnswer] = snapshot.wrongAnswer
                    it[correctAnswer] = snapshot.correctAnswer
                    it[errorCount] = existing[WrongBookTable.errorCount] + 1
                    it[WrongBookTable.updatedAt] = now
                }
            }
        }
    }

    fun findByUser(userId: Long): List<WrongBookRow> = transaction {
        WrongBookTable.selectAll()
            .where { WrongBookTable.userId eq userId }
            .orderBy(
                WrongBookTable.updatedAt to SortOrder.DESC,
                WrongBookTable.id to SortOrder.DESC
            )
            .map {
                WrongBookRow(
                    id = it[WrongBookTable.id].value,
                    sourceType = it[WrongBookTable.sourceType],
                    questionText = it[WrongBookTable.questionText],
                    wrongAnswer = it[WrongBookTable.wrongAnswer],
                    correctAnswer = it[WrongBookTable.correctAnswer],
                    knowledgeTag = it[WrongBookTable.knowledgeTag],
                    errorCount = it[WrongBookTable.errorCount],
                    updatedAt = it[WrongBookTable.updatedAt]
                )
            }
    }
}

@Repository
class KnowledgeTagRepository(private val clock: Clock) {
    fun increaseWrongCount(userId: Long, tags: List<String>) {
        transaction {
            tags.distinct().forEach { tag ->
                val now = LocalDateTime.now(clock)
                val existing = KnowledgeTagsTable.selectAll().where {
                    (KnowledgeTagsTable.userId eq userId) and (KnowledgeTagsTable.knowledgeTag eq tag)
                }.singleOrNull()

                if (existing == null) {
                    KnowledgeTagsTable.insert {
                        it[KnowledgeTagsTable.userId] = userId
                        it[knowledgeTag] = tag
                        it[masteryLevel] = 0.6
                        it[wrongCount] = 1
                        it[KnowledgeTagsTable.createdAt] = now
                        it[KnowledgeTagsTable.updatedAt] = now
                    }
                } else {
                    val wrongCount = existing[KnowledgeTagsTable.wrongCount] + 1
                    val mastery = (1.0 - wrongCount * 0.08).coerceIn(0.0, 1.0)
                    KnowledgeTagsTable.update({ KnowledgeTagsTable.id eq existing[KnowledgeTagsTable.id] }) {
                        it[KnowledgeTagsTable.wrongCount] = wrongCount
                        it[masteryLevel] = mastery
                        it[KnowledgeTagsTable.updatedAt] = now
                    }
                }
            }
        }
    }
}

@Repository
class RecommendationRepository(private val clock: Clock) {
    fun replaceForUser(userId: Long, drafts: List<RecommendationDraft>) {
        transaction {
            RecommendationsTable.deleteWhere { RecommendationsTable.userId eq userId }
            val now = LocalDateTime.now(clock)
            drafts.forEach { draft ->
                RecommendationsTable.insert {
                    it[RecommendationsTable.userId] = draft.userId
                    it[questionText] = draft.questionText
                    it[knowledgeTag] = draft.knowledgeTag
                    it[reason] = draft.reason
                    it[priority] = draft.priority
                    it[RecommendationsTable.createdAt] = now
                }
            }
        }
    }

    fun findByUser(userId: Long): List<RecommendationRow> = transaction {
        RecommendationsTable.selectAll()
            .where { RecommendationsTable.userId eq userId }
            .orderBy(
                RecommendationsTable.priority to SortOrder.DESC,
                RecommendationsTable.createdAt to SortOrder.DESC
            )
            .map {
                RecommendationRow(
                    id = it[RecommendationsTable.id].value,
                    questionText = it[RecommendationsTable.questionText],
                    knowledgeTag = it[RecommendationsTable.knowledgeTag],
                    reason = it[RecommendationsTable.reason],
                    priority = it[RecommendationsTable.priority],
                    createdAt = it[RecommendationsTable.createdAt]
                )
            }
    }
}

@Repository
class StudyReportRepository(private val clock: Clock) {
    fun upsert(report: StudyReportRow) {
        transaction {
            val now = LocalDateTime.now(clock)
            val existing = StudyReportsTable.selectAll().where {
                (StudyReportsTable.userId eq report.userId) and (StudyReportsTable.reportDate eq report.reportDate)
            }.singleOrNull()

            if (existing == null) {
                StudyReportsTable.insert {
                    it[userId] = report.userId
                    it[StudyReportsTable.reportDate] = report.reportDate
                    it[StudyReportsTable.weekStart] = report.weekStart
                    it[StudyReportsTable.weekEnd] = report.weekEnd
                    it[StudyReportsTable.totalProblems] = report.totalProblems
                    it[StudyReportsTable.correctProblems] = report.correctProblems
                    it[StudyReportsTable.totalRecites] = report.totalRecites
                    it[StudyReportsTable.avgReciteAccuracy] = report.avgReciteAccuracy
                    it[StudyReportsTable.createdAt] = now
                    it[StudyReportsTable.updatedAt] = now
                }
            } else {
                StudyReportsTable.update({ StudyReportsTable.id eq existing[StudyReportsTable.id] }) {
                    it[StudyReportsTable.weekStart] = report.weekStart
                    it[StudyReportsTable.weekEnd] = report.weekEnd
                    it[StudyReportsTable.totalProblems] = report.totalProblems
                    it[StudyReportsTable.correctProblems] = report.correctProblems
                    it[StudyReportsTable.totalRecites] = report.totalRecites
                    it[StudyReportsTable.avgReciteAccuracy] = report.avgReciteAccuracy
                    it[StudyReportsTable.updatedAt] = now
                }
            }
        }
    }
}
