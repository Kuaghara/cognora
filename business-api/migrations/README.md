# Cognora MySQL Migrations（单库 `cognora`）

> 关联文档：[对外与内部接口及数据契约](../../docs/03-api-and-data-contracts.md) ｜ [Go 编码规范](../../docs/04-go-coding-standard.md)

## 核心约定

1. **全系统唯一数据库**：合并原双 MySQL 实例为单个 MySQL 8.4 实例，单库名为 **`cognora`**，由 `business-api` 统一拥有并执行迁移；`ai-service` 不连接 MySQL。
2. **文件与事务规则**：
   - SQL 文件按 `NNNN_lower_snake_case.sql` 命名，嵌入式 Runner 按文件名升序执行。
   - 每个文件只包含一条 DDL 语句，避免依赖 `multiStatements=true`。
   - `schema_migrations` 记录文件名、SHA-256 checksum 与执行时间；已执行迁移禁止修改。
   - MySQL 8 的 DDL 会隐式提交；失败处理策略为前向修复。
3. **Phase 1 重写整理说明**：当前目录下的历史补丁迁移将在干净重写阶段（Phase 1）重新整理为从 `0001_` 起步的干净单库脚本，合并 `assistant_*` 表与唯一的 `assistant_pending_actions` 表，并剔除 `approval_grants`、`run_leases`、`ws_tickets`、`idempotency_keys` 与 `photo_reference_migration_exports`。
