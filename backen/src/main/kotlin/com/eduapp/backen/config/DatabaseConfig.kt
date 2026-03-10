package com.eduapp.backen.config

import com.eduapp.backen.repository.tables.AssistantMessagesTable
import com.eduapp.backen.repository.tables.KnowledgeTagsTable
import com.eduapp.backen.repository.tables.ProblemRecordsTable
import com.eduapp.backen.repository.tables.ReciteArticlesTable
import com.eduapp.backen.repository.tables.ReciteRecordsTable
import com.eduapp.backen.repository.tables.RecommendationsTable
import com.eduapp.backen.repository.tables.StudyReportsTable
import com.eduapp.backen.repository.tables.StudyPlansTable
import com.eduapp.backen.repository.tables.UsersTable
import com.eduapp.backen.repository.tables.WrongBookTable
import jakarta.annotation.PostConstruct
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

@Component
class DatabaseConfig(
    @Value("\${spring.datasource.url}") private val jdbcUrl: String,
    @Value("\${spring.datasource.username}") private val username: String,
    @Value("\${spring.datasource.password}") private val password: String,
    @Value("\${spring.datasource.driver-class-name}") private val driver: String
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @PostConstruct
    fun init() {
        try {
            Database.connect(
                url = jdbcUrl,
                driver = driver,
                user = username,
                password = password
            )

            transaction {
                SchemaUtils.createMissingTablesAndColumns(
                    UsersTable,
                    ProblemRecordsTable,
                    ReciteRecordsTable,
                    ReciteArticlesTable,
                    WrongBookTable,
                    KnowledgeTagsTable,
                    RecommendationsTable,
                    AssistantMessagesTable,
                    StudyReportsTable,
                    StudyPlansTable
                )
            }

            val (schemaName, recommendationsExists) = transaction {
                val schema = TransactionManager.current().exec("SELECT DATABASE()") { rs ->
                    if (rs.next()) rs.getString(1) else null
                } ?: "unknown"
                val tableExists = TransactionManager.current().exec("SHOW TABLES LIKE 'recommendations'") { rs ->
                    rs.next()
                } ?: false
                schema to tableExists
            }

            log.info(
                "db_runtime_check datasourceUrl={} schema={} recommendationsExists={}",
                jdbcUrl,
                schemaName,
                recommendationsExists
            )
            log.info("Database initialized with Exposed schema sync")
        } catch (ex: Exception) {
            val reason = ex.message?.takeIf { it.isNotBlank() } ?: ex.javaClass.simpleName
            val message = """
                数据库初始化失败（可能是连接配置或自动迁移 SQL 异常）：
                原因：$reason

                请检查以下配置：
                - MYSQL_URL
                - MYSQL_USER
                - MYSQL_PASSWORD
                当前配置：url=$jdbcUrl, username=$username

                PowerShell 示例：
                `${'$'}env:MYSQL_URL="jdbc:mysql://localhost:3306/edu_app?useUnicode=true&characterEncoding=utf8&serverTimezone=UTC"`
                `${'$'}env:MYSQL_USER="root"`
                `${'$'}env:MYSQL_PASSWORD="你的MySQL密码"`
            """.trimIndent()
            log.error(message, ex)
            throw IllegalStateException(message, ex)
        }
    }
}
