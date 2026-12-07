# 知间（Cognora）文档导航

> 项目代号：`cognora`（中文名：**知间**）  
> 目标模块前缀：`github.com/Kuaghara/cognora/...` ｜ Proto 包：`cognora.v1` ｜ 单库名：`cognora` ｜ Redis 前缀：`cognora:`  
> 状态：**Phase 0–5 已完成并验收（Phase 6 客户端重写待后续独立立项）**

本目录为知间（Cognora）重构后的**唯一权威文档真源**。所有旧版 `docs/spec/`、`docs/architecture.md` 与 `docs/design/v3~v9` 历史草稿已清理；仅保留冻结的 UI v10 设计资源与本套精简文档。

---

## 1. 文档清单与阅读顺序

| 序号 | 文档 | 核心内容 | 主要读者 |
|---|---|---|---|
| 01 | [产品与功能规格](01-product-and-functional-spec.md) | 产品定位、用户角色、F01–F11 功能规则、异常与三级 AI 降级边界 | 全员 |
| 02 | [架构与 AI 工作流设计](02-architecture-and-ai-workflows.md) | 单库合表、Go 统一管 MySQL/Redis、无状态 Python `ai-service`、`RunStream` 内存续传、推理隔离、有界 `EventBus`、LangGraph 上下文与工具、DeepSeek V4.1-Flash 规范 | 后端、AI、架构 |
| 03 | [对外与内部接口及数据契约](03-api-and-data-contracts.md) | REST 信封、分页、错误码、SSE `id: <seq>`/WS 线协议、单库 `cognora` 全表与索引矩阵、`cognora.v1` gRPC 契约 | 前后端、测试 |
| 04 | [Go 后端编码规范（`business-api`）](04-go-coding-standard.md) | `transport → service → repository` 分层、`chi/v5`、`sqlx`、`slog`、零豁免 `.golangci.yml` v2、`cmd/archcheck` | Go 开发 |
| 05 | [Python AI 服务编码规范（`ai-service`）](05-python-coding-standard.md) | 无状态分层、`grpc.aio`、推理线程池/信号量隔离、Pydantic/`StrEnum`、零豁免 `ruff` + `pyright`、`scripts/archcheck.py` | Python 开发 |
| 06 | [UI 设计标准（v10 已冻结）](06-ui-design-standard.md) | v10 设计令牌、Scaffold 规范、49 页清单、页面状态、KMP MVI 与无障碍要求 | 前端、设计 |
| 07 | [干净重写与三层联调执行计划](07-refactor-execution-plan.md) | Phase 0–6 重写顺序、旧分支参考边界、`front/` 最小配套、三层真实环境验收清单 | 项目负责人、全员 |
| — | `design/` | 唯一保留的 v10 设计真源：[v10-tokens.css](design/v10-tokens.css)、[v10-components.css](design/v10-components.css)、[知间-ui-v10.html](design/知间-ui-v10.html) | 前端、设计 |

---

## 2. 架构硬边界（速查）

1. **只保留两个业务服务**：Go `business-api` 与 Python `ai-service`。客户端只访问 `business-api`；端侧可选多模态模型仅在 `front/` 客户端运行。
2. **单库单主，Python 彻底无状态**：仅保留一个 MySQL 8.4 实例和单个数据库 `cognora`，**只有 Go `business-api` 连接 MySQL 与 Redis**。Python `ai-service` 不连 MySQL、不连 Redis、无数据库与缓存依赖。
3. **连接与执行解耦**：Assistant 后台协程与客户端 SSE 订阅解耦，支持 `after_seq` 断点续传与显式 `/cancel`；审批动作在 Go 端单个本地 MySQL 事务内原子完成。
4. **零白名单硬检查**：Go 与 Python 重写代码从第一行起全量启用 Linter、类型检查与 AST `archcheck`（单文件 `400` 行告警、`>500` 行报错；正式代码标识符 `≤4` 词通过、`5` 词告警、`≥6` 词报错，局部变量允许惯用简写）。

---

## 3. 文档维护规则

1. **契约先行**：修改接口、事件名、错误码或表结构前，先更新 [03-api-and-data-contracts.md](03-api-and-data-contracts.md) 与 `api/proto/cognora/v1/`，再改代码。
2. **单点维护**：不跨文档复制长段落，专题细节只写在对应文档中，其余位置用相对链接引用。
3. **拒绝行号依赖**：文档只引用文件路径和符号名，不引用易漂移的代码行号。
4. **分支参考原则**：历史迁移分支 `codex/rebuild-p1-scaffold` 仅在 Git 历史中作为纯算法（如拼音加权比对、MathOCR 预处理）只读参考，不得反推新契约或复制其分层结构。
