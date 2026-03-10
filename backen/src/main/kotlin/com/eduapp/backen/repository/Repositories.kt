package com.eduapp.backen.repository

import com.eduapp.backen.domain.model.RecommendationDraft
import com.eduapp.backen.domain.model.WrongBookSnapshot
import com.eduapp.backen.exception.ResourceNotFoundException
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
        avatarKey: String,
        grade: String?
    ): UserAccountRow = transaction {
        val now = LocalDateTime.now(clock)
        val newId = nextUserId()
        UsersTable.insert {
            it[id] = newId
            it[UsersTable.username] = username
            it[UsersTable.passwordHash] = passwordHash
            it[UsersTable.displayName] = displayName
            it[UsersTable.avatarKey] = avatarKey
            it[UsersTable.grade] = grade
            it[UsersTable.createdAt] = now
            it[UsersTable.updatedAt] = now
        }
        UserAccountRow(
            id = newId,
            username = username,
            passwordHash = passwordHash,
            displayName = displayName,
            avatarKey = avatarKey,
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

    fun updateProfile(
        userId: Long,
        username: String,
        displayName: String?,
        avatarKey: String,
        passwordHash: String?
    ): UserAccountRow = transaction {
        val now = LocalDateTime.now(clock)
        UsersTable.update({ UsersTable.id eq userId }) {
            it[UsersTable.username] = username
            it[UsersTable.displayName] = displayName
            it[UsersTable.avatarKey] = avatarKey
            if (passwordHash != null) {
                it[UsersTable.passwordHash] = passwordHash
            }
            it[UsersTable.updatedAt] = now
        }
        UsersTable.selectAll()
            .where { UsersTable.id eq userId }
            .limit(1)
            .map(::toUserRow)
            .first()
    }

    fun ensureUser(userId: Long) {
        transaction {
            val exists = UsersTable.selectAll()
                .where { UsersTable.id eq userId }
                .limit(1)
                .count() > 0
            if (!exists) {
                throw ResourceNotFoundException("\u7528\u6237\u4e0d\u5b58\u5728\uff1auserId=$userId")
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
            avatarKey = row[UsersTable.avatarKey],
            grade = row[UsersTable.grade],
            createdAt = row[UsersTable.createdAt],
            updatedAt = row[UsersTable.updatedAt]
        )
    }
}

@Repository
class AssistantHistoryRepository(private val clock: Clock) {
    fun findRecentByUser(userId: Long, limit: Int = 10): List<AssistantMessageRow> = transaction {
        AssistantMessagesTable.selectAll()
            .where { AssistantMessagesTable.userId eq userId }
            .orderBy(
                AssistantMessagesTable.createdAt to SortOrder.DESC,
                AssistantMessagesTable.id to SortOrder.DESC
            )
            .limit(limit)
            .map {
                AssistantMessageRow(
                    id = it[AssistantMessagesTable.id].value,
                    userId = it[AssistantMessagesTable.userId],
                    role = it[AssistantMessagesTable.role],
                    content = it[AssistantMessagesTable.content],
                    createdAt = it[AssistantMessagesTable.createdAt]
                )
            }
            .reversed()
    }

    fun saveTurn(userId: Long, userMessage: String, assistantMessage: String, maxMessages: Int = 10) {
        transaction {
            val now = LocalDateTime.now(clock)
            AssistantMessagesTable.insert {
                it[AssistantMessagesTable.userId] = userId
                it[AssistantMessagesTable.role] = "user"
                it[AssistantMessagesTable.content] = userMessage.take(800)
                it[AssistantMessagesTable.createdAt] = now
            }
            AssistantMessagesTable.insert {
                it[AssistantMessagesTable.userId] = userId
                it[AssistantMessagesTable.role] = "assistant"
                it[AssistantMessagesTable.content] = assistantMessage.take(1500)
                it[AssistantMessagesTable.createdAt] = now
            }
            trimOverflow(userId = userId, maxMessages = maxMessages)
        }
    }

    private fun trimOverflow(userId: Long, maxMessages: Int) {
        val total = AssistantMessagesTable.selectAll()
            .where { AssistantMessagesTable.userId eq userId }
            .count()
        val overflow = (total - maxMessages).toInt()
        if (overflow <= 0) return

        val removeIds = AssistantMessagesTable.selectAll()
            .where { AssistantMessagesTable.userId eq userId }
            .orderBy(
                AssistantMessagesTable.createdAt to SortOrder.ASC,
                AssistantMessagesTable.id to SortOrder.ASC
            )
            .limit(overflow)
            .map { it[AssistantMessagesTable.id].value }

        removeIds.forEach { id ->
            AssistantMessagesTable.deleteWhere { AssistantMessagesTable.id eq id }
        }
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

    fun findRecentByUser(userId: Long, limit: Int): List<ReciteRecordDetailRow> =
        transaction {
            ReciteRecordsTable.selectAll()
                .where { ReciteRecordsTable.userId eq userId }
                .orderBy(
                    ReciteRecordsTable.createdAt to SortOrder.DESC,
                    ReciteRecordsTable.id to SortOrder.DESC
                )
                .limit(limit)
                .map {
                    ReciteRecordDetailRow(
                        id = it[ReciteRecordsTable.id].value,
                        userId = it[ReciteRecordsTable.userId],
                        referenceText = it[ReciteRecordsTable.referenceText],
                        accuracy = it[ReciteRecordsTable.accuracy],
                        missingWords = JsonListCodec.decode(it[ReciteRecordsTable.missingWordsJson]),
                        wrongWords = JsonListCodec.decode(it[ReciteRecordsTable.wrongWordsJson]),
                        createdAt = it[ReciteRecordsTable.createdAt]
                    )
                }
        }
}

@Repository
class ReciteArticleRepository(private val clock: Clock) {
    fun findVisibleByUser(userId: Long): List<ReciteArticleRow> = transaction {
        ReciteArticlesTable.selectAll()
            .where {
                (ReciteArticlesTable.userId eq userId) and
                        (ReciteArticlesTable.isDeleted eq false) and
                        (ReciteArticlesTable.isBuiltin eq false)
            }
            .orderBy(
                ReciteArticlesTable.createdAt to SortOrder.DESC,
                ReciteArticlesTable.id to SortOrder.DESC
            )
            .map(::toReciteArticleRow)
    }

    fun findById(articleId: Long): ReciteArticleRow? = transaction {
        ReciteArticlesTable.selectAll()
            .where { (ReciteArticlesTable.id eq articleId) and (ReciteArticlesTable.isDeleted eq false) }
            .limit(1)
            .map(::toReciteArticleRow)
            .firstOrNull()
    }

    fun insert(
        userId: Long,
        title: String,
        content: String,
        sourceLabel: String,
        isBuiltin: Boolean
    ): ReciteArticleRow = transaction {
        val now = LocalDateTime.now(clock)
        val id = (ReciteArticlesTable.insert {
            it[ReciteArticlesTable.userId] = userId
            it[ReciteArticlesTable.title] = title
            it[ReciteArticlesTable.content] = content
            it[ReciteArticlesTable.sourceLabel] = sourceLabel
            it[ReciteArticlesTable.isBuiltin] = isBuiltin
            it[ReciteArticlesTable.isDeleted] = false
            it[ReciteArticlesTable.createdAt] = now
            it[ReciteArticlesTable.updatedAt] = now
        } get ReciteArticlesTable.id).value

        ReciteArticlesTable.selectAll()
            .where { ReciteArticlesTable.id eq id }
            .limit(1)
            .map(::toReciteArticleRow)
            .first()
    }

    fun insertBuiltins(
        userId: Long,
        articles: List<Pair<String, String>>,
        sourceLabel: String
    ) {
        transaction {
            val now = LocalDateTime.now(clock)
            ReciteArticlesTable.batchInsert(articles, shouldReturnGeneratedValues = false) { article ->
                this[ReciteArticlesTable.userId] = userId
                this[ReciteArticlesTable.title] = article.first
                this[ReciteArticlesTable.content] = article.second
                this[ReciteArticlesTable.sourceLabel] = sourceLabel
                this[ReciteArticlesTable.isBuiltin] = true
                this[ReciteArticlesTable.isDeleted] = false
                this[ReciteArticlesTable.createdAt] = now
                this[ReciteArticlesTable.updatedAt] = now
            }
        }
    }

    fun countBuiltinsByUser(userId: Long): Long = transaction {
        ReciteArticlesTable.selectAll()
            .where {
                (ReciteArticlesTable.userId eq userId) and
                        (ReciteArticlesTable.isBuiltin eq true) and
                        (ReciteArticlesTable.isDeleted eq false)
            }
            .count()
    }

    fun update(articleId: Long, title: String, content: String): ReciteArticleRow? = transaction {
        val now = LocalDateTime.now(clock)
        val updated = ReciteArticlesTable.update({
            (ReciteArticlesTable.id eq articleId) and (ReciteArticlesTable.isDeleted eq false)
        }) {
            it[ReciteArticlesTable.title] = title
            it[ReciteArticlesTable.content] = content
            it[ReciteArticlesTable.updatedAt] = now
        }
        if (updated <= 0) return@transaction null

        ReciteArticlesTable.selectAll()
            .where { ReciteArticlesTable.id eq articleId }
            .limit(1)
            .map(::toReciteArticleRow)
            .firstOrNull()
    }

    fun softDelete(articleId: Long): Boolean = transaction {
        val now = LocalDateTime.now(clock)
        ReciteArticlesTable.update({
            (ReciteArticlesTable.id eq articleId) and (ReciteArticlesTable.isDeleted eq false)
        }) {
            it[ReciteArticlesTable.isDeleted] = true
            it[ReciteArticlesTable.updatedAt] = now
        } > 0
    }

    private fun toReciteArticleRow(row: ResultRow): ReciteArticleRow = ReciteArticleRow(
        id = row[ReciteArticlesTable.id].value,
        userId = row[ReciteArticlesTable.userId],
        title = row[ReciteArticlesTable.title],
        content = row[ReciteArticlesTable.content],
        sourceLabel = row[ReciteArticlesTable.sourceLabel],
        isBuiltin = row[ReciteArticlesTable.isBuiltin],
        isDeleted = row[ReciteArticlesTable.isDeleted],
        createdAt = row[ReciteArticlesTable.createdAt],
        updatedAt = row[ReciteArticlesTable.updatedAt]
    )
}

@Repository
class WrongBookRepository(private val clock: Clock) {
    fun upsert(snapshot: WrongBookSnapshot): WrongBookRow = transaction {
        val now = LocalDateTime.now(clock)
        val existing = WrongBookTable.selectAll().where {
            (WrongBookTable.userId eq snapshot.userId) and
                    (WrongBookTable.questionText eq snapshot.questionText) and
                    (WrongBookTable.knowledgeTag eq snapshot.knowledgeTag)
        }.singleOrNull()

        val targetId = if (existing == null) {
            (WrongBookTable.insert {
                it[userId] = snapshot.userId
                it[sourceType] = snapshot.sourceType
                it[sourceRecordId] = snapshot.sourceRecordId
                it[questionText] = snapshot.questionText
                it[wrongAnswer] = snapshot.wrongAnswer
                it[correctAnswer] = snapshot.correctAnswer
                it[knowledgeTag] = snapshot.knowledgeTag
                it[priority] = snapshot.priority
                it[note] = snapshot.note
                it[cleanedByAi] = snapshot.cleanedByAi
                it[cleanConfidence] = snapshot.cleanConfidence
                it[errorCount] = snapshot.errorCount
                it[WrongBookTable.createdAt] = now
                it[WrongBookTable.updatedAt] = now
            } get WrongBookTable.id).value
        } else {
            WrongBookTable.update({ WrongBookTable.id eq existing[WrongBookTable.id] }) {
                it[sourceType] = snapshot.sourceType
                it[sourceRecordId] = snapshot.sourceRecordId
                it[wrongAnswer] = snapshot.wrongAnswer
                it[correctAnswer] = snapshot.correctAnswer
                it[cleanedByAi] = snapshot.cleanedByAi
                it[cleanConfidence] = snapshot.cleanConfidence
                it[errorCount] = existing[WrongBookTable.errorCount] + 1
                it[WrongBookTable.updatedAt] = now
            }
            existing[WrongBookTable.id].value
        }

        findById(targetId)
            ?: error("wrong_book row missing after upsert: id=$targetId")
    }

    fun findByUser(userId: Long): List<WrongBookRow> = transaction {
        WrongBookTable.selectAll()
            .where { WrongBookTable.userId eq userId }
            .orderBy(
                WrongBookTable.updatedAt to SortOrder.DESC,
                WrongBookTable.id to SortOrder.DESC
            )
            .map(::toWrongBookRow)
    }

    fun findByIdAndUser(id: Long, userId: Long): WrongBookRow? = transaction {
        WrongBookTable.selectAll()
            .where { (WrongBookTable.id eq id) and (WrongBookTable.userId eq userId) }
            .limit(1)
            .map(::toWrongBookRow)
            .firstOrNull()
    }

    fun updatePartial(
        id: Long,
        userId: Long,
        updateKnowledgeTag: Boolean,
        knowledgeTag: String?,
        updatePriority: Boolean,
        priority: Int?,
        updateNote: Boolean,
        note: String?
    ): WrongBookRow? = transaction {
        val existing = WrongBookTable.selectAll()
            .where { (WrongBookTable.id eq id) and (WrongBookTable.userId eq userId) }
            .limit(1)
            .singleOrNull()
            ?: return@transaction null

        if (!updateKnowledgeTag && !updatePriority && !updateNote) {
            return@transaction toWrongBookRow(existing)
        }

        val now = LocalDateTime.now(clock)
        WrongBookTable.update({ WrongBookTable.id eq id }) {
            if (updateKnowledgeTag && knowledgeTag != null) {
                it[WrongBookTable.knowledgeTag] = knowledgeTag
            }
            if (updatePriority && priority != null) {
                it[WrongBookTable.priority] = priority
            }
            if (updateNote) {
                it[WrongBookTable.note] = note
            }
            it[WrongBookTable.updatedAt] = now
        }
        findById(id)
    }

    fun deleteByIdAndUser(id: Long, userId: Long): Boolean = transaction {
        WrongBookTable.deleteWhere { (WrongBookTable.id eq id) and (WrongBookTable.userId eq userId) } > 0
    }

    private fun findById(id: Long): WrongBookRow? {
        return WrongBookTable.selectAll()
            .where { WrongBookTable.id eq id }
            .limit(1)
            .map(::toWrongBookRow)
            .firstOrNull()
    }

    private fun toWrongBookRow(row: ResultRow): WrongBookRow {
        return WrongBookRow(
            id = row[WrongBookTable.id].value,
            sourceType = row[WrongBookTable.sourceType],
            questionText = row[WrongBookTable.questionText],
            wrongAnswer = row[WrongBookTable.wrongAnswer],
            correctAnswer = row[WrongBookTable.correctAnswer],
            knowledgeTag = row[WrongBookTable.knowledgeTag],
            priority = row[WrongBookTable.priority],
            note = row[WrongBookTable.note],
            cleanedByAi = row[WrongBookTable.cleanedByAi],
            cleanConfidence = row[WrongBookTable.cleanConfidence],
            errorCount = row[WrongBookTable.errorCount],
            updatedAt = row[WrongBookTable.updatedAt]
        )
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
    private companion object {
        const val ANSWER_FALLBACK = "参考答案：请先复盘题干，再按步骤完成求解并核对结论。"
    }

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
                    it[answerText] = draft.answerText
                    it[priority] = draft.priority
                    it[RecommendationsTable.createdAt] = now
                }
            }
        }
    }

    fun insertBatchForUser(userId: Long, drafts: List<RecommendationDraft>): List<RecommendationRow> = transaction {
        if (drafts.isEmpty()) return@transaction emptyList()

        val now = LocalDateTime.now(clock)
        val ids = drafts.map { draft ->
            (RecommendationsTable.insert {
                it[RecommendationsTable.userId] = userId
                it[questionText] = draft.questionText
                it[knowledgeTag] = draft.knowledgeTag
                it[reason] = draft.reason
                it[answerText] = draft.answerText
                it[priority] = draft.priority.coerceIn(1, 4)
                it[RecommendationsTable.createdAt] = now
            } get RecommendationsTable.id).value
        }

        ids.mapNotNull { id ->
            RecommendationsTable.selectAll()
                .where { RecommendationsTable.id eq id }
                .limit(1)
                .map(::toRecommendationRow)
                .firstOrNull()
        }.sortedWith(compareByDescending<RecommendationRow> { it.createdAt }.thenByDescending { it.id })
    }

    fun deleteByIdAndUser(id: Long, userId: Long): Boolean = transaction {
        RecommendationsTable.deleteWhere {
            (RecommendationsTable.id eq id) and (RecommendationsTable.userId eq userId)
        } > 0
    }

    fun trimOverflow(userId: Long, maxRows: Int) {
        val safeMaxRows = maxRows.coerceAtLeast(1)
        transaction {
            val total = RecommendationsTable.selectAll()
                .where { RecommendationsTable.userId eq userId }
                .count()
            val overflow = (total - safeMaxRows).toInt()
            if (overflow <= 0) return@transaction

            val overflowIds = RecommendationsTable.selectAll()
                .where { RecommendationsTable.userId eq userId }
                .orderBy(
                    RecommendationsTable.createdAt to SortOrder.ASC,
                    RecommendationsTable.id to SortOrder.ASC
                )
                .limit(overflow)
                .map { it[RecommendationsTable.id].value }

            overflowIds.forEach { id ->
                RecommendationsTable.deleteWhere {
                    (RecommendationsTable.id eq id) and (RecommendationsTable.userId eq userId)
                }
            }
        }
    }

    fun findByUser(userId: Long): List<RecommendationRow> = transaction {
        RecommendationsTable.selectAll()
            .where { RecommendationsTable.userId eq userId }
            .orderBy(
                RecommendationsTable.createdAt to SortOrder.DESC,
                RecommendationsTable.id to SortOrder.DESC
            )
            .map(::toRecommendationRow)
    }

    private fun toRecommendationRow(row: ResultRow): RecommendationRow {
        val safeAnswer = row[RecommendationsTable.answerText]
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: ANSWER_FALLBACK

        return RecommendationRow(
            id = row[RecommendationsTable.id].value,
            questionText = row[RecommendationsTable.questionText],
            knowledgeTag = row[RecommendationsTable.knowledgeTag],
            reason = row[RecommendationsTable.reason],
            answerText = safeAnswer,
            priority = row[RecommendationsTable.priority],
            createdAt = row[RecommendationsTable.createdAt]
        )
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
