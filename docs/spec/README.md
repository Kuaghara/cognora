# 知间重构规格包

> 文档版本：v0.4
> 评审状态：目标架构、Harness 边界、模型选型与内部认证均已确认
> 当前代码基线：`business-api/` + `ai-service/` + KMP `front/`（P0 代码完成，外部环境验收中）
> 目标代码结构：`business-api/` + `ai-service/` + `front/` + `api/proto/` + `config/`
> 最后更新：2026-11-22
> 适用方式：文档定稿后再按 `WP` 工作包进入编码与验收

## 1. 文档目的

本规格包分离“当前代码现状”“重构目标”“业务规则”和“验收标准”，避免编码时混入未确认需求。本轮允许重新设计前端 UI、KMP MVI 结构、接口和后端架构，产品范围扩展为个人教育辅助软件；核心学习闭环不能丢失。

当前仓库的 Ktor 后端与 `inference/` POC 仅作为迁移基线，不代表最终技术栈。

## 2. 文档清单

| 文档 | 用途 | 主要读者 |
|---|---|---|
| `01-requirements.md` | 需求范围、优先级、验收基线 | 产品、开发、测试 |
| `02-functional-design.md` | 功能流程、业务规则、异常与降级 | 产品、开发、测试 |
| `03-technical-design.md` | 目标架构、分层、数据与安全设计 | 后端、前端、架构评审 |
| `04-api-data-contracts.md` | 对外 REST/SSE/WS、内部 gRPC、数据实体与错误码 | 前后端开发、测试 |
| `05-development-testing.md` | 环境、命令、规范、测试与完成定义 | 开发、测试、评审 |
| `06-refactor-roadmap.md` | 重构阶段、工作包、依赖与风险 | 项目负责人、开发 |
| `07-langchain-harness-workflow.md` | LangChain/LangGraph Harness、会话、工具、上下文与流式工作流 | AI 服务开发、架构评审 |
| `08-open-decisions.md` | 统一决策记录与延期事项 | 项目负责人、产品、架构评审 |
| `09-langgraph-workflows-context.md` | 各功能 LangGraph 流程、上下文装配、预算和隔离 | AI 工作流设计、编码 |
| `10-ui-design-standard.md` | UI 设计令牌、组件、状态、无障碍与验收标准（v0.10.0，已冻结） | 前端设计、开发、评审 |
| `11-implementation-plan.md` | 重构执行批次、任务拆分、交付物和验收顺序 | 项目负责人、开发、测试 |

`docs/architecture.md` 提供总体架构视图；本规格包负责把架构落到可执行需求、契约和验收。

## 3. 重构原则

1. **核心能力不丢**：保留登录、空间、计划、判题、背诵、错题、推荐、助学团和周报闭环。
2. **契约先行**：对外 HTTP/SSE/WS 与内部 gRPC 先冻结，再实现两端。
3. **权限内收**：用户身份只来自 JWT；内部服务不能信任客户端自报的 `userId`。
4. **AI 可降级**：模型不可用时仍能完成核心流程，并明确标记结果来源。
5. **服务边界清晰**：`business-api` 管业务数据，`ai-service` 管 AI 运行时与 AI 数据。
6. **小步替换**：新建 Go/Python 服务骨架，按模块切换，验证通过后删除旧实现。
7. **可验证**：每个 P0/P1 需求必须有自动化测试或明确手工验收步骤。

## 4. 状态与编号约定

- 需求：`FR-领域-序号`，例如 `FR-AUTH-01`。
- 非功能需求：`NFR-领域-序号`，例如 `NFR-SEC-01`。
- 工作包：`WP-阶段-序号`，例如 `WP-P1-02`。
- 架构决策：`ARCH-序号`；业务与实现决策：`OD-序号`。
- 状态：`DRAFT`、`PENDING`、`CONFIRMED`、`DEFERRED`、`REJECTED`。
- 优先级：`P0`（必须）、`P1`（本轮应做）、`P2`（可延期）。

## 5. 已确认结论

| 编号 | 决策项 | 确认结论 | 状态 |
|---|---|---|---|
| D-01 | 重构范围 | 前端重做 UI 并迁移到 KMP MVI；后端改为 Go `business-api` + Python `ai-service` | 已确认 |
| D-02 | 行为兼容 | 接口和当前流程可以重新设计，不承诺旧接口兼容 | 已确认 |
| D-03 | 会话方案 | 客户端使用 JWT `Authorization: Bearer <JWT>`；access 15 分钟，refresh 30 天并轮换 | 已确认 |
| D-04 | 平台范围 | Android 为 P0；iOS 仅要求可编译和平台接口完整 | 已确认 |
| D-05 | AI 降级 | 服务端 AI → 端侧多模态 → 规则引擎；端侧模型仅高性能设备可选 | 已确认 |
| D-06 | 数据迁移 | 不迁移旧数据，按新 schema 重建 | 已确认 |
| D-07 | 视觉改造 | 重新设计并制作前端 UI | 已确认 |
| D-08 | 部署目标 | 后端两个服务与两个 MySQL 实例提供 Docker Compose；前端继续使用 Gradle/Android 流程 | 已确认 |
| D-09 | 性能指标 | 不设硬门槛，记录关键指标并避免明显退化 | 已确认 |
| D-10 | 交付方式 | 按阶段验收，不做一次性大爆炸上线 | 已确认 |
| ARCH-01 | 通信边界 | 客户端只访问 `business-api`，使用 HTTP/SSE/WebSocket；服务间使用 gRPC | 已确认 |
| ARCH-02 | 入口边界 | `business-api` 承担 BFF，不新增独立 API Gateway | 已确认 |
| ARCH-03 | 业务服务栈 | `business-api` 使用 Go | 已确认 |
| ARCH-04 | AI 服务栈 | `ai-service` 使用 Python + LangChain/LangGraph | 已确认 |
| ARCH-05 | 服务数量 | 只保留 `business-api`、`ai-service` 两个业务微服务 | 已确认 |
| ARCH-06 | 数据所有权 | `business_db` 与 `ai_db` 使用独立 MySQL 实例；AI Service 不直连业务库 | 已确认 |
| ARCH-07 | 迁移基线 | 当前 Ktor 后端仅作迁移前基线 | 已确认 |
| ARCH-08 | AI 临时状态 | `ai-service` 使用独立 `ai-redis`，只存 TTL 临时状态 | 已确认 |
| ARCH-09 | 连接心跳 | WebSocket Ping/Pong；SSE heartbeat；不进入 AI 上下文 | 已确认 |

### 5.1 目标架构

```text
Compose Client (KMP + MVI)
  ├─ HTTP / SSE / WebSocket
  └─ 端侧模型管理器（MiniCPM-V，可选）
          │
          ▼
business-api (Go)
  ├─ JWT、限流、requestId、审计
  ├─ 用户、空间、计划、错题、背诵、推荐、周报
  ├─ OCR/ASR 业务编排、结果校验与持久化
  ├─ AI 会话 HTTP API 与流式代理
  └─ gRPC 双向通道
          ▲▼
ai-service (Python + LangChain + LangGraph)
  ├─ Harness、Conversation、Run、Context
  ├─ Tool Registry 与 Prompt
  ├─ OCR/ASR 模型推理（RapidOCR / SenseVoice / Paraformer）
  ├─ LLM Provider Adapters / DeepSeek
  ├─ ai-redis（TTL 临时上下文/锁/流缓冲）
  └─ gRPC BusinessToolService → business-api
```

边界规则：

- 不新增独立 BFF/API Gateway，`business-api` 就是唯一 BFF。
- `business-api` 拥有 `business_db`，`ai-service` 拥有 `ai_db`；两者使用独立 MySQL 实例、账号和迁移。
- `ai-service` 需要业务数据或写操作时，调用 `business-api` 的 Tool gRPC。
- OCR/ASR 的业务编排、结果校验和持久化归 `business-api`；RapidOCR、SenseVoice/Paraformer 的模型推理放在 `ai-service` 内部，不拆成第三个业务服务。
- 端侧模型属于 Compose 客户端能力，由 `front` 的模型管理器按需加载；它不是 `ai-service` 的服务端模型。
- `ai-service` 使用独立 `ai-redis` 保存带 TTL 的临时上下文、锁、流缓冲和临时参考解，不保存权威业务数据。
- 客户端与 `business-api` 使用 WebSocket Ping/Pong 或 SSE heartbeat 保活；心跳不进入 AI 上下文。
- Assistant Run 不使用 `QUEUED/CLAIMED` 队列协议；请求进入后直接创建或恢复 Run，`WAITING_INPUT`/`WAITING_APPROVAL` 通过 checkpoint 恢复。
- 客户端不直连 AI Service，也不持有模型服务凭证。

### 5.2 AI 降级

| 场景 | 降级行为 |
|---|---|
| 未配置当前 LLM Provider 密钥 | 拍照解题/判题走端侧多模态或规则；背诵走确定性比对；推荐走模板；助学团返回固定引导 |
| 超时、网络失败、限流 | 有限重试后停止 AI 调用，切换对应功能本地规则 |
| 返回无法解析或置信度不足 | 不展示半成品，使用规则结果并标记来源 |
| 流式接口不可用 | 改用同步接口或明确失败状态，不无限重连 |

端侧多模态模型不是默认下载项：主候选为 `MiniCPM-V-4.7-1B` INT4，只有 T2/T3 设备通过基准测试且用户主动启用时才使用；其余设备直接使用服务端或规则结果。

LLM provider：DeepSeek 为默认值，协议层支持 OpenAI-compatible 与 Anthropic Messages API。

### 5.3 OCR 与 ASR

- `business-api` 负责 OCR/ASR 请求校验、任务状态、结果校验、持久化和业务流编排。
- `ai-service` 内使用 RapidOCR / SenseVoice / Paraformer 执行模型推理；OCR 已有 DirectML POC，ASR GPU 路线优先 Linux + ROCm。
- 端侧多模态模型运行在 Compose 客户端，不属于 `ai-service`。
- 前端只上传图片或音频分片，并消费业务流；不直接访问推理端口。
- 图片先做压缩、尺寸限制和格式校验；音频统一采样率、声道和分片协议。
- 当前 POC 结果见 [`../../inference/README.md`](../../inference/README.md)，后续迁入 `ai-service/app/inference/`。

## 6. 修改与编码流程

1. 先确认 `08-open-decisions.md` 中当前工作包涉及的决策。
2. 更新需求、功能设计、技术设计与契约文档。
3. 在 `06-refactor-roadmap.md` 将目标工作包改为 `CONFIRMED`。
4. 编码只实现已确认的 `FR/NFR/WP`；发现冲突先改文档。
5. 完成后记录测试命令、结果、遗留项和迁移/回滚方式。

## 7. 编码启动门槛

- 目标功能的 `FR` 与验收标准已确认。
- 对外 REST/SSE/WS 与内部 gRPC 契约已评审。
- 两个独立 MySQL 实例、迁移和回滚方案已明确，不存在共享 schema。
- 已明确本轮不做范围、iOS 目标和 AI 降级边界。
- 前端 UI 编码前，`10-ui-design-standard.md` 与 `WP-P0-05` 已确认。
- 当前代码与目标结构差异已记录，避免把迁移前实现当成最终设计。
