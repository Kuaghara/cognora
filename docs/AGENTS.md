# 知间 · 文档索引与协作约定

> 本文件是 `docs/` 的导航和维护规则。
> 阅读顺序：`spec/README.md` → `spec/01-requirements.md` → `spec/02-functional-design.md` → `spec/03-technical-design.md` → `spec/04-api-data-contracts.md` → 对应专题文档。
> 最后核对：2026-11-25

## 1. 当前实现与目标架构

- 活跃服务与客户端：`business-api/`（Go）、`ai-service/`（Python + LangChain/LangGraph）、`front/`（Kotlin Multiplatform + Compose + MVI + Koin + Navigation 2）、`api/proto/`。
- 历史迁移基线：`backen-ktor/`、`inference/` 已冻结，仅作历史参考，不再扩展。
- 客户端只访问 `business-api`；`business-api` 与 `ai-service` 之间使用 mTLS + 委派 JWT + Run Lease 的内部 gRPC。
- `business-api` 拥有 `business_db`；`ai-service` 拥有 `ai_db` 与 TTL-only `ai-redis`，两者使用独立 MySQL 实例，不直接访问对方数据库。

不得根据 `backen-ktor/` 的旧实现反推新接口契约。前端 UI 任务必须先阅读 `spec/10-ui-design-standard.md`。

## 2. 文档清单

| 文件 | 内容 | 使用场景 |
|---|---|---|
| `architecture.md` | 总体架构、服务边界、部署与演进方向 | 写论文、评审架构 |
| `spec/README.md` | 重构规格包总览与已确认决策 | 开始任何设计前 |
| `spec/01-requirements.md` | 需求范围、编号、优先级与验收门槛 | 确认做什么 |
| `spec/02-functional-design.md` | 用户流程、业务规则、异常与降级 | 确认怎么用 |
| `spec/03-technical-design.md` | Go/Python 服务分层、数据、安全与前端 MVI | 拆技术任务 |
| `spec/04-api-data-contracts.md` | 对外 REST/SSE/WS、内部 gRPC、数据实体 | 改接口或表 |
| `spec/05-development-testing.md` | 环境、命令、编码、测试与 DoD | 编码与评审 |
| `spec/06-refactor-roadmap.md` | 工作包、依赖、风险与启动顺序 | 排期与交接 |
| `spec/07-langchain-harness-workflow.md` | LangChain/LangGraph Harness、会话、工具、上下文与流 | 设计 AI 助学团 |
| `spec/08-open-decisions.md` | 统一决策记录与延期事项 | 追溯设计边界 |
| `spec/09-langgraph-workflows-context.md` | 逐功能 LangGraph、上下文与工具示例 | 设计 AI 工作流 |
| `spec/10-ui-design-standard.md` | UI 设计标准、组件状态和验收基线（v0.10.0，已冻结） | 前端设计与评审 |
| `spec/11-implementation-plan.md` | 重构执行批次、任务拆分和验收顺序 | 项目负责人、开发 |
| `../inference/README.md` | RapidOCR/ASR/DirectML 实测记录 | 模型选型和迁移参考 |

## 3. 功能分档

| 档位 | 范围 | 目标 |
|---|---|---|
| A 平台底座 | 用户、JWT、学习空间、模板 | 固定身份和数据作用域 |
| B 学习闭环 | 计划、拍照判题、背诵、错题、推荐 | 可独立于 AI 完成主流程 |
| C 智能与洞察 | 助学团、周报解读 | 失败可降级，不阻塞主链路 |
| D 空间扩展 | 模板、功能区、资料阅读 | 配置化，减少复制模块 |
| E 横切能力 | 网络、流式、可观测性、部署 | 契约单点、全链路同步 |

## 4. 维护规则

1. 决策先写入 `spec/08-open-decisions.md`，再同步需求、设计和契约。
2. 改接口先改 `spec/04-api-data-contracts.md` 与 `api/proto/`，再改实现。
3. 改业务规则先改 `spec/02-functional-design.md`。
4. 改服务边界先改 `spec/03-technical-design.md` 和 `architecture.md`。
5. Harness、Tool、上下文或 Graph 变化同时更新 `07`、`09`。
6. 文档只引用文件名和符号名，不写易漂移的代码行号。
7. 明确区分“当前代码”“目标设计”“延期项”，不把规划写成已实现。

## 5. Agent 编码前检查

- 目标工作包是否已在 `06-refactor-roadmap.md` 标记 `CONFIRMED`。
- 目标需求和非目标是否已确认。
- 是否明确修改哪个服务：`business-api`、`ai-service`、`front` 或契约。
- 是否涉及数据库迁移、protobuf 变更或流式终态变化。
- 测试命令、手工验收和回滚方式是否已写进交接模板。