package com.eduapp.backen.domain.repository

import com.eduapp.backen.domain.model.RecommendationDraft
import com.eduapp.backen.domain.model.RecommendationRow
import com.eduapp.backen.domain.model.SpaceCuratedContentRow
import com.eduapp.backen.domain.model.SpaceFeatureDataRow
import com.eduapp.backen.domain.model.SpaceWorkspaceConfigRow

/** 工作区副功能配置仓储。 */
interface SpaceWorkspaceConfigRepository {
    fun findByUserAndSpace(userId: Long, spaceId: Long): SpaceWorkspaceConfigRow?
    fun upsert(userId: Long, spaceId: Long, secondaryFeatures: List<String>): SpaceWorkspaceConfigRow
}

/** 小功能数据仓储（payload 为透传 JSON 字符串）。 */
interface SpaceFeatureDataRepository {
    fun find(userId: Long, spaceId: Long, featureCode: String): SpaceFeatureDataRow?
    fun upsert(userId: Long, spaceId: Long, featureCode: String, payloadJson: String): SpaceFeatureDataRow
}

/** 精选资料仓储（只读，内容由后台写入）。 */
interface SpaceCuratedContentRepository {
    fun findEnabledBySpace(spaceId: Long): List<SpaceCuratedContentRow>
}

/** 推荐题仓储。 */
interface RecommendationRepository {
    fun findByUser(userId: Long): List<RecommendationRow>
    fun findByUser(userId: Long, spaceId: Long): List<RecommendationRow>
    fun insertBatchForUser(userId: Long, spaceId: Long, drafts: List<RecommendationDraft>): List<RecommendationRow>
    fun deleteByIdAndUser(id: Long, userId: Long, spaceId: Long): Boolean
    fun trimOverflow(userId: Long, spaceId: Long, maxRows: Int)
}
