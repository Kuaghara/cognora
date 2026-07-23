package com.eduapp.backen.service

import com.eduapp.backen.repository.KnowledgeTagRepository
import com.eduapp.backen.repository.UserRepository
import org.springframework.stereotype.Service

/**
 * 知识点标签服务，查询用户薄弱标签列表，按错误次数降序排列。
 */
@Service
class KnowledgeTagService(
    private val userRepository: UserRepository,
    private val knowledgeTagRepository: KnowledgeTagRepository
) {
    // 查询用户薄弱知识点标签列表，按错误次数降序
    fun list(userId: Long): List<String> {
        userRepository.ensureUser(userId)
        return knowledgeTagRepository.listByUser(userId)
    }
}
