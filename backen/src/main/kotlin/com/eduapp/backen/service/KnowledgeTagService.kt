package com.eduapp.backen.service

import com.eduapp.backen.repository.KnowledgeTagRepository
import com.eduapp.backen.repository.UserRepository
import org.springframework.stereotype.Service

@Service
class KnowledgeTagService(
    private val userRepository: UserRepository,
    private val knowledgeTagRepository: KnowledgeTagRepository
) {
    fun list(userId: Long): List<String> {
        userRepository.ensureUser(userId)
        return knowledgeTagRepository.listByUser(userId)
    }
}
