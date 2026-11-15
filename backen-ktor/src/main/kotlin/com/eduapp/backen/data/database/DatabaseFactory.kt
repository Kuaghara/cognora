package com.eduapp.backen.data.database

import com.eduapp.backen.config.DatabaseConfig
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

/**
 * 数据库连接工厂，管理 HikariCP 连接池与 Exposed Database 实例。
 *
 * ## 职责
 * - 初始化 HikariCP 连接池并注册到 Exposed Database
 * - 自动创建缺失的表结构（SchemaUtils.createMissingTablesAndColumns）
 * - 执行历史数据迁移（空间列、预设类型、背诵文章空间关联）
 */
object DatabaseFactory {
    private var instance: Database? = null

    /**
     * 初始化数据库连接。使用双检锁保证只初始化一次。
     *
     * @param config 数据库配置（JDBC URL、用户名、密码、连接池大小等）
     * @return 初始化后的 Exposed Database 实例
     */
    @Synchronized
    fun init(config: DatabaseConfig): Database {
        instance?.let { return it }
        val dataSource = HikariDataSource(HikariConfig().apply {
            jdbcUrl = config.jdbcUrl
            username = config.username
            password = config.password
            driverClassName = config.driver
            maximumPoolSize = config.maximumPoolSize
            isAutoCommit = false
            transactionIsolation = "TRANSACTION_REPEATABLE_READ"
        })
        return Database.connect(dataSource).also { database ->
            instance = database
            dropKnownGeneratedSpaceForeignKeysIfPresent(database)
            transaction(database) {
                SchemaUtils.createMissingTablesAndColumns(UsersTable, LearningSpacesTable, AssistantPersonasTable, SpaceWorkspaceConfigsTable, SpaceFeatureDataTable, SpaceCuratedContentTable, ProblemRecordsTable, ReciteRecordsTable, ReciteArticlesTable, WrongBookTable, KnowledgeTagsTable, RecommendationsTable, AssistantMessagesTable, StudyReportsTable, StudyPlansTable)
            }
            migrateLearningSpaceColumns(database)
            migrateLearningSpacePresetType(database)
            migrateReciteArticleSpaceColumn(database)
        }
    }

    /**
     * 获取已初始化的数据库连接实例。
     *
     * @throws IllegalStateException 若尚未调用 init()
     */
    fun getInstance(): Database = requireNotNull(instance) { "DatabaseFactory.init must be called before resolving the database." }

    private fun dropKnownGeneratedSpaceForeignKeysIfPresent(database: Database) = transaction(database) {
        listOf("problem_records" to "fk_problem_records_space_id__id", "recite_records" to "fk_recite_records_space_id__id", "recite_articles" to "fk_recite_articles_space_id__id", "wrong_book" to "fk_wrong_book_space_id__id", "recommendations" to "fk_recommendations_space_id__id", "study_plans" to "fk_study_plans_space_id__id").forEach { (table, key) -> runCatching { TransactionManager.current().exec("ALTER TABLE $table DROP FOREIGN KEY $key") } }
    }

    private fun migrateLearningSpaceColumns(database: Database) = transaction(database) {
        TransactionManager.current().exec("INSERT INTO learning_spaces (user_id, name, goal, exam_date, is_active, is_deleted, created_at, updated_at) SELECT u.id, '默认学习空间', NULL, NULL, 1, 0, NOW(6), NOW(6) FROM users u LEFT JOIN learning_spaces s ON s.user_id = u.id AND s.is_deleted = 0 WHERE s.id IS NULL AND (EXISTS (SELECT 1 FROM problem_records p WHERE p.user_id = u.id) OR EXISTS (SELECT 1 FROM recite_records r WHERE r.user_id = u.id) OR EXISTS (SELECT 1 FROM wrong_book w WHERE w.user_id = u.id) OR EXISTS (SELECT 1 FROM recommendations rc WHERE rc.user_id = u.id) OR EXISTS (SELECT 1 FROM study_plans sp WHERE sp.user_id = u.id))")
        TransactionManager.current().exec("UPDATE learning_spaces s JOIN (SELECT user_id, MAX(id) AS keep_id FROM learning_spaces WHERE is_deleted = 0 AND is_active = 1 GROUP BY user_id HAVING COUNT(*) > 1) d ON s.user_id = d.user_id SET s.is_active = CASE WHEN s.id = d.keep_id THEN 1 ELSE 0 END WHERE s.is_deleted = 0")
        TransactionManager.current().exec("UPDATE learning_spaces s JOIN (SELECT user_id, MAX(id) AS fallback_id FROM learning_spaces WHERE is_deleted = 0 GROUP BY user_id) f ON s.id = f.fallback_id LEFT JOIN (SELECT user_id FROM learning_spaces WHERE is_deleted = 0 AND is_active = 1 GROUP BY user_id) a ON a.user_id = f.user_id SET s.is_active = 1 WHERE a.user_id IS NULL")
        listOf("problem_records", "recite_records", "wrong_book", "recommendations", "study_plans").forEach { table ->
            TransactionManager.current().exec("UPDATE $table t JOIN (SELECT ls.user_id, COALESCE(MAX(CASE WHEN ls.is_deleted = 0 AND ls.is_active = 1 THEN ls.id END), MAX(CASE WHEN ls.is_deleted = 0 THEN ls.id END)) AS active_space_id FROM learning_spaces ls GROUP BY ls.user_id) m ON t.user_id = m.user_id SET t.space_id = m.active_space_id WHERE t.space_id IS NULL")
            runCatching { TransactionManager.current().exec("CREATE INDEX idx_${table}_space_id ON $table(space_id)") }
            runCatching { TransactionManager.current().exec("ALTER TABLE $table MODIFY COLUMN space_id BIGINT NOT NULL") }
        }
        listOf("problem_records", "recite_records", "wrong_book", "recommendations", "study_plans").forEach { table -> runCatching { TransactionManager.current().exec("ALTER TABLE $table ADD CONSTRAINT fk_${table}_space FOREIGN KEY (space_id) REFERENCES learning_spaces(id)") } }
    }

    private fun migrateLearningSpacePresetType(database: Database) = transaction(database) {
        runCatching { TransactionManager.current().exec("ALTER TABLE learning_spaces ADD COLUMN preset_type VARCHAR(16) NOT NULL DEFAULT 'CUSTOM'") }
        TransactionManager.current().exec("UPDATE learning_spaces SET preset_type = CASE WHEN name LIKE '%考研%' THEN 'POSTGRAD' WHEN name LIKE '%四六级%' OR name LIKE '%四级%' OR name LIKE '%六级%' OR UPPER(name) LIKE '%CET%' THEN 'CET' ELSE 'CUSTOM' END WHERE preset_type IS NULL OR TRIM(preset_type) = '' OR UPPER(TRIM(preset_type)) NOT IN ('POSTGRAD', 'CET', 'CUSTOM')")
    }

    private fun migrateReciteArticleSpaceColumn(database: Database) = transaction(database) {
        runCatching { TransactionManager.current().exec("ALTER TABLE recite_articles ADD COLUMN space_id BIGINT NULL AFTER user_id") }
        TransactionManager.current().exec("UPDATE recite_articles ra JOIN (SELECT ls.user_id, COALESCE(MAX(CASE WHEN ls.is_deleted = 0 AND ls.is_active = 1 THEN ls.id END), MAX(CASE WHEN ls.is_deleted = 0 THEN ls.id END)) AS active_space_id FROM learning_spaces ls GROUP BY ls.user_id) m ON ra.user_id = m.user_id SET ra.space_id = m.active_space_id WHERE ra.space_id IS NULL")
        runCatching { TransactionManager.current().exec("CREATE INDEX idx_recite_articles_space_id ON recite_articles(space_id)") }
        runCatching { TransactionManager.current().exec("CREATE INDEX idx_recite_articles_user_space_builtin ON recite_articles(user_id, space_id, is_builtin)") }
        runCatching { TransactionManager.current().exec("ALTER TABLE recite_articles MODIFY COLUMN space_id BIGINT NOT NULL") }
        runCatching { TransactionManager.current().exec("ALTER TABLE recite_articles ADD CONSTRAINT fk_recite_articles_space FOREIGN KEY (space_id) REFERENCES learning_spaces(id)") }
    }
}
