package com.eduapp.backen.repository

import com.eduapp.backen.domain.model.RecommendationDraft
import com.eduapp.backen.domain.model.WrongBookSnapshot
import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.repository.tables.*
import com.eduapp.backen.util.JsonListCodec
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.neq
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
            .orderBy(
                UsersTable.updatedAt to SortOrder.DESC,
                UsersTable.id to SortOrder.DESC
            )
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

    fun updatePasswordHash(userId: Long, passwordHash: String) {
        transaction {
            UsersTable.update({ UsersTable.id eq userId }) {
                it[UsersTable.passwordHash] = passwordHash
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
class LearningSpaceRepository(private val clock: Clock) {
    fun listByUser(userId: Long): List<LearningSpaceRow> = transaction {
        LearningSpacesTable.selectAll()
            .where { (LearningSpacesTable.userId eq userId) and (LearningSpacesTable.isDeleted eq false) }
            .orderBy(
                LearningSpacesTable.isActive to SortOrder.DESC,
                LearningSpacesTable.updatedAt to SortOrder.DESC,
                LearningSpacesTable.id to SortOrder.DESC
            )
            .map(::toLearningSpaceRow)
    }

    fun findActiveByUser(userId: Long): LearningSpaceRow? = transaction {
        LearningSpacesTable.selectAll()
            .where {
                (LearningSpacesTable.userId eq userId) and
                    (LearningSpacesTable.isDeleted eq false) and
                    (LearningSpacesTable.isActive eq true)
            }
            .orderBy(LearningSpacesTable.updatedAt to SortOrder.DESC)
            .limit(1)
            .map(::toLearningSpaceRow)
            .firstOrNull()
    }

    fun findByIdAndUser(id: Long, userId: Long, includeDeleted: Boolean = false): LearningSpaceRow? = transaction {
        val base = LearningSpacesTable.selectAll()
            .where { (LearningSpacesTable.id eq id) and (LearningSpacesTable.userId eq userId) }
            .limit(1)
            .map(::toLearningSpaceRow)
            .firstOrNull()
            ?: return@transaction null
        if (!includeDeleted && base.isDeleted) return@transaction null
        base
    }

    fun create(
        userId: Long,
        name: String,
        presetType: String,
        goal: String?,
        examDate: java.time.LocalDate?,
        activate: Boolean
    ): LearningSpaceRow = transaction {
        val now = LocalDateTime.now(clock)
        if (activate) {
            LearningSpacesTable.update({
                (LearningSpacesTable.userId eq userId) and (LearningSpacesTable.isDeleted eq false)
            }) {
                it[isActive] = false
                it[updatedAt] = now
            }
        }

        val id = (LearningSpacesTable.insert {
            it[LearningSpacesTable.userId] = userId
            it[LearningSpacesTable.name] = name
            it[LearningSpacesTable.presetType] = presetType
            it[LearningSpacesTable.goal] = goal
            it[LearningSpacesTable.examDate] = examDate
            it[isActive] = activate
            it[isDeleted] = false
            it[createdAt] = now
            it[updatedAt] = now
        } get LearningSpacesTable.id).value

        findByIdInternal(id)
            ?: error("learning_spaces row missing after create, id=$id")
    }

    fun update(
        id: Long,
        userId: Long,
        name: String,
        goal: String?,
        examDate: java.time.LocalDate?
    ): LearningSpaceRow? = transaction {
        val now = LocalDateTime.now(clock)
        val affected = LearningSpacesTable.update({
            (LearningSpacesTable.id eq id) and
                (LearningSpacesTable.userId eq userId) and
                (LearningSpacesTable.isDeleted eq false)
        }) {
            it[LearningSpacesTable.name] = name
            it[LearningSpacesTable.goal] = goal
            it[LearningSpacesTable.examDate] = examDate
            it[updatedAt] = now
        }
        if (affected <= 0) return@transaction null
        findByIdInternal(id)
    }

    fun activate(id: Long, userId: Long): LearningSpaceRow? = transaction {
        val target = LearningSpacesTable.selectAll()
            .where {
                (LearningSpacesTable.id eq id) and
                    (LearningSpacesTable.userId eq userId) and
                    (LearningSpacesTable.isDeleted eq false)
            }
            .limit(1)
            .firstOrNull()
            ?: return@transaction null

        val now = LocalDateTime.now(clock)
        LearningSpacesTable.update({
            (LearningSpacesTable.userId eq userId) and (LearningSpacesTable.isDeleted eq false)
        }) {
            it[isActive] = false
            it[updatedAt] = now
        }
        LearningSpacesTable.update({ LearningSpacesTable.id eq target[LearningSpacesTable.id] }) {
            it[isActive] = true
            it[updatedAt] = now
        }
        findByIdInternal(id)
    }

    fun softDelete(id: Long, userId: Long): LearningSpaceRow? = transaction {
        val existing = LearningSpacesTable.selectAll()
            .where {
                (LearningSpacesTable.id eq id) and
                    (LearningSpacesTable.userId eq userId) and
                    (LearningSpacesTable.isDeleted eq false)
            }
            .limit(1)
            .firstOrNull()
            ?: return@transaction null

        val now = LocalDateTime.now(clock)
        LearningSpacesTable.update({ LearningSpacesTable.id eq existing[LearningSpacesTable.id] }) {
            it[isDeleted] = true
            it[isActive] = false
            it[updatedAt] = now
        }

        LearningSpaceRow(
            id = existing[LearningSpacesTable.id].value,
            userId = existing[LearningSpacesTable.userId],
            name = existing[LearningSpacesTable.name],
            presetType = existing[LearningSpacesTable.presetType],
            goal = existing[LearningSpacesTable.goal],
            examDate = existing[LearningSpacesTable.examDate],
            isActive = existing[LearningSpacesTable.isActive],
            isDeleted = false,
            createdAt = existing[LearningSpacesTable.createdAt],
            updatedAt = now
        )
    }

    fun activateMostRecentlyUpdated(userId: Long): LearningSpaceRow? = transaction {
        val target = LearningSpacesTable.selectAll()
            .where { (LearningSpacesTable.userId eq userId) and (LearningSpacesTable.isDeleted eq false) }
            .orderBy(
                LearningSpacesTable.updatedAt to SortOrder.DESC,
                LearningSpacesTable.id to SortOrder.DESC
            )
            .limit(1)
            .firstOrNull()
            ?: return@transaction null
        activate(target[LearningSpacesTable.id].value, userId)
    }

    fun hasAnyUndeleted(userId: Long): Boolean = transaction {
        LearningSpacesTable.selectAll()
            .where { (LearningSpacesTable.userId eq userId) and (LearningSpacesTable.isDeleted eq false) }
            .limit(1)
            .count() > 0
    }

    fun hardDeleteByUser(userId: Long): Int = transaction {
        LearningSpacesTable.deleteWhere { LearningSpacesTable.userId eq userId }
    }

    fun existsByName(userId: Long, name: String, excludeId: Long? = null): Boolean = transaction {
        LearningSpacesTable.selectAll()
            .where {
                (LearningSpacesTable.userId eq userId) and
                    (LearningSpacesTable.name eq name) and
                    (LearningSpacesTable.isDeleted eq false) and
                    (excludeId?.let { id -> LearningSpacesTable.id neq id } ?: Op.TRUE)
            }
            .limit(1)
            .count() > 0
    }

    private fun findByIdInternal(id: Long): LearningSpaceRow? {
        return LearningSpacesTable.selectAll()
            .where { LearningSpacesTable.id eq id }
            .limit(1)
            .map(::toLearningSpaceRow)
            .firstOrNull()
    }

    private fun toLearningSpaceRow(row: ResultRow): LearningSpaceRow {
        return LearningSpaceRow(
            id = row[LearningSpacesTable.id].value,
            userId = row[LearningSpacesTable.userId],
            name = row[LearningSpacesTable.name],
            presetType = row[LearningSpacesTable.presetType],
            goal = row[LearningSpacesTable.goal],
            examDate = row[LearningSpacesTable.examDate],
            isActive = row[LearningSpacesTable.isActive],
            isDeleted = row[LearningSpacesTable.isDeleted],
            createdAt = row[LearningSpacesTable.createdAt],
            updatedAt = row[LearningSpacesTable.updatedAt]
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
        spaceId: Long,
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
            it[ProblemRecordsTable.spaceId] = org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable)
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

    fun findByUserAndRange(userId: Long, spaceId: Long, start: LocalDateTime, end: LocalDateTime): List<ProblemRecordRow> =
        transaction {
            ProblemRecordsTable.selectAll()
                .where {
                    (ProblemRecordsTable.userId eq userId) and
                            (ProblemRecordsTable.spaceId eq org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable)) and
                            (ProblemRecordsTable.createdAt greaterEq start) and
                            (ProblemRecordsTable.createdAt lessEq end)
                }
                .orderBy(ProblemRecordsTable.createdAt to SortOrder.ASC)
                .map {
                    ProblemRecordRow(
                        id = it[ProblemRecordsTable.id].value,
                        userId = it[ProblemRecordsTable.userId],
                        spaceId = it[ProblemRecordsTable.spaceId]?.value ?: 0L,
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
        spaceId: Long,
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
            it[ReciteRecordsTable.spaceId] = org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable)
            it[ReciteRecordsTable.referenceText] = referenceText
            it[ReciteRecordsTable.recitedText] = recitedText
            it[ReciteRecordsTable.accuracy] = accuracy
            it[ReciteRecordsTable.missingWordsJson] = JsonListCodec.encode(missingWords)
            it[ReciteRecordsTable.wrongWordsJson] = JsonListCodec.encode(wrongWords)
            it[ReciteRecordsTable.suggestion] = suggestion
            it[ReciteRecordsTable.createdAt] = now
        } get ReciteRecordsTable.id
    }.value

    fun findByUserAndRange(userId: Long, spaceId: Long, start: LocalDateTime, end: LocalDateTime): List<ReciteRecordRow> =
        transaction {
            ReciteRecordsTable.selectAll()
                .where {
                    (ReciteRecordsTable.userId eq userId) and
                            (ReciteRecordsTable.spaceId eq org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable)) and
                            (ReciteRecordsTable.createdAt greaterEq start) and
                            (ReciteRecordsTable.createdAt lessEq end)
                }
                .orderBy(ReciteRecordsTable.createdAt to SortOrder.ASC)
                .map {
                    ReciteRecordRow(
                        id = it[ReciteRecordsTable.id].value,
                        userId = it[ReciteRecordsTable.userId],
                        spaceId = it[ReciteRecordsTable.spaceId]?.value ?: 0L,
                        accuracy = it[ReciteRecordsTable.accuracy],
                        createdAt = it[ReciteRecordsTable.createdAt]
                    )
                }
        }

    fun findRecentByUser(userId: Long, spaceId: Long, limit: Int): List<ReciteRecordDetailRow> =
        transaction {
            ReciteRecordsTable.selectAll()
                .where {
                    (ReciteRecordsTable.userId eq userId) and
                        (ReciteRecordsTable.spaceId eq org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable))
                }
                .orderBy(
                    ReciteRecordsTable.createdAt to SortOrder.DESC,
                    ReciteRecordsTable.id to SortOrder.DESC
                )
                .limit(limit)
                .map {
                    ReciteRecordDetailRow(
                        id = it[ReciteRecordsTable.id].value,
                        userId = it[ReciteRecordsTable.userId],
                        spaceId = it[ReciteRecordsTable.spaceId]?.value ?: 0L,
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
class RecommendationRepository(private val clock: Clock) {
    private companion object {
        const val ANSWER_FALLBACK = "参考答案：请先复盘题干，再按步骤完成求解并核对结论。"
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

    fun replaceForUser(userId: Long, spaceId: Long, drafts: List<RecommendationDraft>) {
        transaction {
            RecommendationsTable.deleteWhere {
                (RecommendationsTable.userId eq userId) and
                    (RecommendationsTable.spaceId eq org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable))
            }
            val now = LocalDateTime.now(clock)
            drafts.forEach { draft ->
                RecommendationsTable.insert {
                    it[RecommendationsTable.userId] = draft.userId
                    it[RecommendationsTable.spaceId] = org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable)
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

    fun insertBatchForUser(userId: Long, spaceId: Long, drafts: List<RecommendationDraft>): List<RecommendationRow> = transaction {
        if (drafts.isEmpty()) return@transaction emptyList()

        val now = LocalDateTime.now(clock)
        val ids = drafts.map { draft ->
            (RecommendationsTable.insert {
                it[RecommendationsTable.userId] = userId
                it[RecommendationsTable.spaceId] = org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable)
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

    fun deleteByIdAndUser(id: Long, userId: Long, spaceId: Long): Boolean = transaction {
        RecommendationsTable.deleteWhere {
            (RecommendationsTable.id eq id) and
                (RecommendationsTable.userId eq userId) and
                (RecommendationsTable.spaceId eq org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable))
        } > 0
    }

    fun trimOverflow(userId: Long, spaceId: Long, maxRows: Int) {
        val safeMaxRows = maxRows.coerceAtLeast(1)
        transaction {
            val total = RecommendationsTable.selectAll()
                .where {
                    (RecommendationsTable.userId eq userId) and
                        (RecommendationsTable.spaceId eq org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable))
                }
                .count()
            val overflow = (total - safeMaxRows).toInt()
            if (overflow <= 0) return@transaction

            val overflowIds = RecommendationsTable.selectAll()
                .where {
                    (RecommendationsTable.userId eq userId) and
                        (RecommendationsTable.spaceId eq org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable))
                }
                .orderBy(
                    RecommendationsTable.createdAt to SortOrder.ASC,
                    RecommendationsTable.id to SortOrder.ASC
                )
                .limit(overflow)
                .map { it[RecommendationsTable.id].value }

            overflowIds.forEach { id ->
                RecommendationsTable.deleteWhere {
                    (RecommendationsTable.id eq id) and
                        (RecommendationsTable.userId eq userId) and
                        (RecommendationsTable.spaceId eq org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable))
                }
            }
        }
    }

    fun findByUser(userId: Long, spaceId: Long): List<RecommendationRow> = transaction {
        RecommendationsTable.selectAll()
            .where {
                (RecommendationsTable.userId eq userId) and
                    (RecommendationsTable.spaceId eq org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable))
            }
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
            spaceId = row[RecommendationsTable.spaceId]?.value ?: 0L,
            questionText = row[RecommendationsTable.questionText],
            knowledgeTag = row[RecommendationsTable.knowledgeTag],
            reason = row[RecommendationsTable.reason],
            answerText = safeAnswer,
            priority = row[RecommendationsTable.priority],
            createdAt = row[RecommendationsTable.createdAt]
        )
    }
}
