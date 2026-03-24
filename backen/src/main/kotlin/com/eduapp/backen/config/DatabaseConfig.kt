package com.eduapp.backen.config

import com.eduapp.backen.repository.tables.AssistantMessagesTable
import com.eduapp.backen.repository.tables.AssistantPersonasTable
import com.eduapp.backen.repository.tables.KnowledgeTagsTable
import com.eduapp.backen.repository.tables.LearningSpacesTable
import com.eduapp.backen.repository.tables.ProblemRecordsTable
import com.eduapp.backen.repository.tables.ReciteArticlesTable
import com.eduapp.backen.repository.tables.ReciteRecordsTable
import com.eduapp.backen.repository.tables.RecommendationsTable
import com.eduapp.backen.repository.tables.SpaceFeatureDataTable
import com.eduapp.backen.repository.tables.SpaceCuratedContentTable
import com.eduapp.backen.repository.tables.StudyReportsTable
import com.eduapp.backen.repository.tables.StudyPlansTable
import com.eduapp.backen.repository.tables.UsersTable
import com.eduapp.backen.repository.tables.WrongBookTable
import com.eduapp.backen.repository.tables.SpaceWorkspaceConfigsTable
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

            dropKnownGeneratedSpaceForeignKeysIfPresent()

            transaction {
                SchemaUtils.createMissingTablesAndColumns(
                    UsersTable,
                    LearningSpacesTable,
                    AssistantPersonasTable,
                    SpaceWorkspaceConfigsTable,
                    SpaceFeatureDataTable,
                    SpaceCuratedContentTable,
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

            migrateLearningSpaceColumns()
            migrateLearningSpacePresetType()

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

    /**
     * 兼容历史迁移：
     * Exposed 在部分 MySQL 场景下会重复尝试创建同名 FK，导致启动失败。
     * 启动前先清理已知自动生成的 FK 名，后续由 SchemaUtils 重新对齐。
     */
    private fun dropKnownGeneratedSpaceForeignKeysIfPresent() {
        val generatedForeignKeys = listOf(
            "problem_records" to "fk_problem_records_space_id__id",
            "recite_records" to "fk_recite_records_space_id__id",
            "wrong_book" to "fk_wrong_book_space_id__id",
            "recommendations" to "fk_recommendations_space_id__id",
            "study_plans" to "fk_study_plans_space_id__id"
        )
        transaction {
            generatedForeignKeys.forEach { (table, fkName) ->
                runCatching {
                    TransactionManager.current().exec(
                        "ALTER TABLE $table DROP FOREIGN KEY $fkName"
                    )
                    log.info("db_fk_cleanup dropped stale fk={} table={}", fkName, table)
                }
            }
        }
    }

    /**
     * 学习空间一期迁移：
     * 1) 为老用户补默认空间；
     * 2) 回填业务表 space_id；
     * 3) 尝试收敛为非空列与外键。
     */
    private fun migrateLearningSpaceColumns() {
        val businessTables = listOf(
            "problem_records",
            "recite_records",
            "wrong_book",
            "recommendations",
            "study_plans"
        )
        transaction {
            // 1. 没有空间的历史用户补默认空间并激活。
            TransactionManager.current().exec(
                """
                INSERT INTO learning_spaces (user_id, name, goal, exam_date, is_active, is_deleted, created_at, updated_at)
                SELECT u.id, '默认学习空间', NULL, NULL, 1, 0, NOW(6), NOW(6)
                FROM users u
                LEFT JOIN learning_spaces s
                  ON s.user_id = u.id AND s.is_deleted = 0
                WHERE s.id IS NULL
                  AND (
                    EXISTS (SELECT 1 FROM problem_records p WHERE p.user_id = u.id) OR
                    EXISTS (SELECT 1 FROM recite_records r WHERE r.user_id = u.id) OR
                    EXISTS (SELECT 1 FROM wrong_book w WHERE w.user_id = u.id) OR
                    EXISTS (SELECT 1 FROM recommendations rc WHERE rc.user_id = u.id) OR
                    EXISTS (SELECT 1 FROM study_plans sp WHERE sp.user_id = u.id)
                  )
                """.trimIndent()
            )

            // 2. 清理同一用户多激活异常：保留最新一条激活。
            TransactionManager.current().exec(
                """
                UPDATE learning_spaces s
                JOIN (
                  SELECT user_id, MAX(id) AS keep_id
                  FROM learning_spaces
                  WHERE is_deleted = 0 AND is_active = 1
                  GROUP BY user_id
                  HAVING COUNT(*) > 1
                ) d ON s.user_id = d.user_id
                SET s.is_active = CASE WHEN s.id = d.keep_id THEN 1 ELSE 0 END
                WHERE s.is_deleted = 0
                """.trimIndent()
            )

            // 3. 没有激活空间的用户自动激活最近一条。
            TransactionManager.current().exec(
                """
                UPDATE learning_spaces s
                JOIN (
                  SELECT user_id, MAX(id) AS fallback_id
                  FROM learning_spaces
                  WHERE is_deleted = 0
                  GROUP BY user_id
                ) f ON s.id = f.fallback_id
                LEFT JOIN (
                  SELECT user_id
                  FROM learning_spaces
                  WHERE is_deleted = 0 AND is_active = 1
                  GROUP BY user_id
                ) a ON a.user_id = f.user_id
                SET s.is_active = 1
                WHERE a.user_id IS NULL
                """.trimIndent()
            )

            businessTables.forEach { table ->
                // 4. 回填历史业务数据的 space_id。
                TransactionManager.current().exec(
                    """
                    UPDATE $table t
                    JOIN (
                      SELECT ls.user_id,
                             COALESCE(
                               MAX(CASE WHEN ls.is_deleted = 0 AND ls.is_active = 1 THEN ls.id END),
                               MAX(CASE WHEN ls.is_deleted = 0 THEN ls.id END)
                             ) AS active_space_id
                      FROM learning_spaces ls
                      GROUP BY ls.user_id
                    ) m ON t.user_id = m.user_id
                    SET t.space_id = m.active_space_id
                    WHERE t.space_id IS NULL
                    """.trimIndent()
                )

                // 5. 补 space_id 索引（已存在则忽略）。
                runCatching {
                    TransactionManager.current().exec(
                        "CREATE INDEX idx_${table}_space_id ON $table(space_id)"
                    )
                }

                // 6. 收敛为非空。
                runCatching {
                    TransactionManager.current().exec(
                        "ALTER TABLE $table MODIFY COLUMN space_id BIGINT NOT NULL"
                    )
                }
            }

            // 7. 尝试补外键（若已存在则忽略）。
            runCatching {
                TransactionManager.current().exec(
                    "ALTER TABLE problem_records ADD CONSTRAINT fk_problem_records_space FOREIGN KEY (space_id) REFERENCES learning_spaces(id)"
                )
            }
            runCatching {
                TransactionManager.current().exec(
                    "ALTER TABLE recite_records ADD CONSTRAINT fk_recite_records_space FOREIGN KEY (space_id) REFERENCES learning_spaces(id)"
                )
            }
            runCatching {
                TransactionManager.current().exec(
                    "ALTER TABLE wrong_book ADD CONSTRAINT fk_wrong_book_space FOREIGN KEY (space_id) REFERENCES learning_spaces(id)"
                )
            }
            runCatching {
                TransactionManager.current().exec(
                    "ALTER TABLE recommendations ADD CONSTRAINT fk_recommendations_space FOREIGN KEY (space_id) REFERENCES learning_spaces(id)"
                )
            }
            runCatching {
                TransactionManager.current().exec(
                    "ALTER TABLE study_plans ADD CONSTRAINT fk_study_plans_space FOREIGN KEY (space_id) REFERENCES learning_spaces(id)"
                )
            }
        }
    }

    /**
     * 学习空间模板类型迁移：
     * 1) 补 learning_spaces.preset_type 列（默认 CUSTOM）；
     * 2) 按历史空间名回填 POSTGRAD/CET；
     * 3) 兜底未知值为 CUSTOM。
     */
    private fun migrateLearningSpacePresetType() {
        transaction {
            runCatching {
                TransactionManager.current().exec(
                    "ALTER TABLE learning_spaces ADD COLUMN preset_type VARCHAR(16) NOT NULL DEFAULT 'CUSTOM'"
                )
            }

            TransactionManager.current().exec(
                """
                UPDATE learning_spaces
                SET preset_type = CASE
                  WHEN name LIKE '%考研%' THEN 'POSTGRAD'
                  WHEN name LIKE '%四六级%' OR name LIKE '%四级%' OR name LIKE '%六级%' OR UPPER(name) LIKE '%CET%' THEN 'CET'
                  ELSE 'CUSTOM'
                END
                WHERE preset_type IS NULL
                   OR TRIM(preset_type) = ''
                   OR UPPER(TRIM(preset_type)) NOT IN ('POSTGRAD', 'CET', 'CUSTOM')
                """.trimIndent()
            )
        }
    }
}
