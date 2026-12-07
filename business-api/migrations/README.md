# business_db migrations

- SQL 文件按 `NNNN_lower_snake_case.sql` 命名，Runner 按文件名升序执行。
- 每个文件只包含一条 DDL 语句，避免依赖 `multiStatements=true`。
- `schema_migrations` 由 `internal/database` 自动创建，记录文件名、SHA-256 checksum 和执行时间。
- 已执行迁移禁止修改；结构变化必须追加新的迁移文件。
- MySQL 8 的 DDL 会隐式提交。Runner 仍使用事务包住 DDL 与版本记录，但失败后的正式处理策略是前向修复，不伪造自动回滚能力。
- 原地使用 `go:embed` 是因为 Go 的 embed 不能跨父目录；`internal/database.RunMigrations` 读取这里的嵌入式文件。