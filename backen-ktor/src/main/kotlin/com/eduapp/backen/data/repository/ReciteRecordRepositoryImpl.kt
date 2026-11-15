package com.eduapp.backen.data.repository

import com.eduapp.backen.data.database.LearningSpacesTable
import com.eduapp.backen.data.database.ReciteRecordsTable
import com.eduapp.backen.domain.model.ReciteRecordDetailRow
import com.eduapp.backen.domain.model.ReciteRecordRow
import com.eduapp.backen.util.JsonListCodec
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.lessEq
import java.time.Clock
import java.time.LocalDateTime

/**
 * ReciteRecordRepository 的 Exposed 数据层实现。
 *
 * ## 职责
 * - 背诵记录的插入
 * - 按时间范围查询背诵记录（概要+详情）
 * - 最近背诵记录的分页查询
 */
class ReciteRecordRepositoryImpl(private val clock: Clock) : com.eduapp.backen.domain.repository.ReciteRecordRepository {
    override fun insert(userId: Long, spaceId: Long, referenceText: String, recitedText: String, accuracy: Double, missingWords: List<String>, wrongWords: List<String>, suggestion: String): Long = transaction {
        ReciteRecordsTable.insert {
            it[ReciteRecordsTable.userId] = userId; it[ReciteRecordsTable.spaceId] = EntityID(spaceId, LearningSpacesTable); it[ReciteRecordsTable.referenceText] = referenceText; it[ReciteRecordsTable.recitedText] = recitedText; it[ReciteRecordsTable.accuracy] = accuracy; it[ReciteRecordsTable.missingWordsJson] = JsonListCodec.encode(missingWords); it[ReciteRecordsTable.wrongWordsJson] = JsonListCodec.encode(wrongWords); it[ReciteRecordsTable.suggestion] = suggestion; it[ReciteRecordsTable.createdAt] = LocalDateTime.now(clock)
        } get ReciteRecordsTable.id
    }.value

    override fun findByUserAndRange(userId: Long, spaceId: Long, start: LocalDateTime, end: LocalDateTime): List<ReciteRecordRow> = transaction {
        ReciteRecordsTable.selectAll().where { (ReciteRecordsTable.userId eq userId) and (ReciteRecordsTable.spaceId eq EntityID(spaceId, LearningSpacesTable)) and (ReciteRecordsTable.createdAt greaterEq start) and (ReciteRecordsTable.createdAt lessEq end) }.orderBy(ReciteRecordsTable.createdAt to SortOrder.ASC).map { ReciteRecordRow(it[ReciteRecordsTable.id].value, it[ReciteRecordsTable.userId], it[ReciteRecordsTable.spaceId]?.value ?: 0L, it[ReciteRecordsTable.accuracy], it[ReciteRecordsTable.createdAt]) }
    }

    override fun findRecentByUser(userId: Long, spaceId: Long, limit: Int): List<ReciteRecordDetailRow> = transaction {
        ReciteRecordsTable.selectAll().where { (ReciteRecordsTable.userId eq userId) and (ReciteRecordsTable.spaceId eq EntityID(spaceId, LearningSpacesTable)) }.orderBy(ReciteRecordsTable.createdAt to SortOrder.DESC, ReciteRecordsTable.id to SortOrder.DESC).limit(limit).map { ReciteRecordDetailRow(it[ReciteRecordsTable.id].value, it[ReciteRecordsTable.userId], it[ReciteRecordsTable.spaceId]?.value ?: 0L, it[ReciteRecordsTable.referenceText], it[ReciteRecordsTable.accuracy], JsonListCodec.decode(it[ReciteRecordsTable.missingWordsJson]), JsonListCodec.decode(it[ReciteRecordsTable.wrongWordsJson]), it[ReciteRecordsTable.createdAt]) }
    }
}
