# 知间重构路线图与工作包

> 文档版本：v0.4
> 状态：`DRAFT`
> 最后更新：2026-11-17
> 原则：契约先行、小步替换、双服务可联调、每阶段可回滚
> 使用方式：确认本轮范围后，把目标工作包状态改为 `CONFIRMED` 再交给编码

## 1. 当前主要问题

| 编号 | 问题 | 影响 | 优先级 |
|---|---|---|---|
| GAP-01 | 旧后端仍信任请求中的 `userId` | 存在水平越权风险 | P0 |
| GAP-02 | 前端认证链路和网络入口分散 | 会话与流式状态不稳定 | P0 |
| GAP-03 | 旧 Kotlin/Ktor 后端与目标架构不一致 | 直接在旧代码上重构会继续积累迁移成本 | P0 |
| GAP-04 | AI、推理和业务耦合在旧结构 | 无法独立部署、扩缩容和测试 | P0 |
| GAP-05 | 流式契约和临时参考解所有权未完全冻结 | Go/Python/前端可能各实现一套协议 | P0 |
| GAP-06 | 旧数据不迁移但缺少回滚语义 | 切回旧后端后无法读取新库数据 | P0 |
| GAP-07 | 列表缺少统一分页/上限 | 数据量增长后性能下降 | P1 |
| GAP-08 | 前后端 DTO 手工对齐 | 字段漂移、静默解析失败 | P1 |
| GAP-09 | 周报在内存聚合 | 查询和计算成本随数据增长 | P1 |
| GAP-10 | 前端 UI、导航和状态结构需要重做 | 可维护性和测试成本高 | P1 |
| GAP-11 | 缺少 Docker、CI、golden frames 和契约检查 | 交付不可重复 | P1 |
| GAP-12 | AI 临时上下文没有独立存储方案 | 断线、重启和并发控制困难 | P1 |

## 2. 阶段依赖

```mermaid
flowchart LR
    P0["📋 P0 规格与契约冻结"] --> P1["🏗️ P1 两服务骨架与安全"]
    P1 --> P2["🔁 P2 Go 业务闭环 + OCR/ASR + Provider"]
    P1 --> P3["🤖 P3 Assistant Harness + Redis + 流韧性"]
    P2 --> P4["📱 P4 前端 MVI + UI + 端侧模型"]
    P3 --> P4
    P4 --> P5["🚀 P5 全量回归与旧后端下线"]
```

## 3. P0：规格与契约冻结

| 工作包 | 内容 | 交付物 | 验收 |
|---|---|---|---|
| WP-P0-01 | 确认范围、优先级和目标架构 | `01`、`08` | 目标栈、双库、Redis 和 UI 范围无歧义 |
| WP-P0-02 | 冻结对外 REST/SSE/WS 与内部 gRPC | `04`、根目录 `api/proto/` | Photo/Recite/Assistant 事件、唯一终态、分页、认证、幂等字段完整 |
| WP-P0-03 | 冻结业务规则、降级、Harness 和临时参考解所有权 | `02`、`07`、`09` | OCR→LLM 内聚、工具注入、Redis TTL 和降级规则无冲突 |
| WP-P0-04 | 建立迁移前回归基线 | 手工冒烟清单、旧测试命令 | 旧系统可重复启动和验证 |
| WP-P0-05 | 制定 UI 设计标准（v0.10.0，`CONFIRMED`，2026-11-21 冻结） | `10-ui-design-standard.md`、`v10-tokens.css`、`v10-components.css`、v10 原型和状态清单 | 设计评审通过；前端 UI 编码前必须完成 |

**完成标准**：P1 可以先建骨架；涉及 Photo/Recite/Assistant 的编码必须在 `WP-P0-02`、`WP-P0-03` 冻结后开始，且 `03`、`04`、`07`、`09` 的通道、终态和工具边界一致。`WP-P0-05` 可与后端并行，但必须在 P4 UI 编码前完成。

## 4. P1：两服务骨架与安全

| 工作包 | 内容 | 依赖 | 验收 |
|---|---|---|---|
| WP-P1-01 | Go `business-api` 骨架、配置读取、`internal/util` 和健康检查 | P0 | 可编译启动；端口/URL 来自配置 |
| WP-P1-02 | Python `ai-service`、LangGraph、gRPC、配置读取和测试骨架 | P0 | 独立启动；健康检查和 fake Run 通过 |
| WP-P1-03 | 根目录唯一 protobuf、mTLS、委托 JWT 和错误映射 | WP-P1-01/02 | `buf lint/breaking`、双向 stub 编译、mTLS 和证书校验测试通过 |
| WP-P1-04 | 移动端 Bearer JWT、refresh 轮换、身份注入和归属 | D-03、ARCH-03 | 无令牌、过期、并发刷新、跨用户和 token 不进入 URL 测试通过 |
| WP-P1-05 | 两个独立 MySQL 实例、账号和迁移框架 | ARCH-06 | 两库无共享账号/schema；迁移框架可执行 |
| WP-P1-06 | requestId、日志、限流和审计基线 | WP-P1-01/02 | 一条请求可跨两个服务追踪，日志无敏感内容 |
| WP-P1-07 | WebSocket 一次性 ticket 接口与消费校验 | WP-P1-04 | ticket 60 秒 TTL、单次使用、用途/用户/空间绑定和 `4012` 测试通过 |

**完成标准**：两个服务可独立运行；客户端只访问 `business-api`；`ai-service` 不连接业务库；proto 只有根目录一份来源。

## 5. P2：Go 业务闭环与 AI 基础能力

| 工作包 | 内容 | 主要需求 | 验收 |
|---|---|---|---|
| WP-P2-01 | Auth、User、Space、模板与功能插槽（小功能按现有流程迁移） | FR-AUTH、FR-SPACE | 权限、激活空间、幂等、refresh 注销通过；小功能不重做 |
| WP-P2-02 | 计划与周查询 | FR-PLAN-01/02 | 周对象、增删改、归属校验通过 |
| WP-P2-03 | OCR/ASR、InferenceService、LLM Provider（OpenAI-compatible/Anthropic） | OD-02、OD-13、FR-PHOTO、FR-RECITE、NFR-REL-01 | 配置读取、模型调用、超时和缺密钥降级通过 |
| WP-P2-04 | PhotoSolve/PhotoJudge server-streaming、可选判题、ai-redis 临时参考解 | FR-PHOTO-01/02/03、WP-P2-03 | 内部 OCR→LLM；同一 `problemRecordId`；30 分钟 Redis TTL；SSE 终态通过 |
| WP-P2-05 | 背诵文章、记录、音素感知比对、WS 音频 + SSE 最终建议 | FR-RECITE、WP-P2-03 | 90% 边界、用户确认、WS 部分 ASR、SSE 最终结果通过 |
| WP-P2-06 | 错题、公开复合 ID 与推荐 | FR-WRONG、FR-REC | 重复错题合并；`knowledgeTags`；单次最多 5 条；50 条清理 |
| WP-P2-07 | 周报 SQL 聚合和 `InterpretReport` Harness 接口 | FR-REPORT-01、OD-22 | 统计口径、独立 SSE、无工具 Harness 和结构化结果通过 |
| WP-P2-08 | 内部审批检查点与结构化审批接口 | OD-20、FR-ASSIST-04、FR-PLAN | `pending_actions` 以 `(run_id, sequence_no)` 唯一关联，覆盖 `PENDING/EXECUTING/CONSUMED/REJECTED/EXPIRED/FAILED`；不暴露独立审批 ID |
| WP-P2-09 | OCR `CorrectText` 服务端兜底与端侧纠错契约 | OD-23、WP-P2-03 | 0.90 阈值、格式白名单、原文保留、撤销和端侧超时回退通过 |
| WP-P2-10 | 阅读器快捷 AI 后端 Harness 与 SSE | OD-24、WP-P2-03 | `QuickReaderChat`、选区上下文、前后各一段、`quickSessionId` 15 分钟 TTL、追问、保存为对话、取消和无工具通过 |

**完成标准**：学习主链路具备端侧/规则降级能力；Photo/Recite 契约与 proto 一致；数据、接口和前端契约同步。

## 6. P3：Assistant Harness、Redis 与流韧性

| 工作包 | 内容 | 依赖 | 验收 |
|---|---|---|---|
| WP-P3-01 | LangGraph Harness、Run 生命周期和上下文分层 | WP-P2-03 | `ExecutionContext` 不进 Prompt；`TaskGoal`/`WorkflowStage` 可测试 |
| WP-P3-02 | Tool Registry、业务 Tool gRPC 和 preflight | WP-P2-01/02/05/06/07、WP-P3-01 | 工具按意图注入；模型不可见 `plan_create/plan_delete_confirm`；Run 等待状态、内部审批、权限和幂等逐项测试通过 |
| WP-P3-03 | Assistant 会话 API、SSE 代理和唯一终态 | WP-P3-01/02、WP-P0-02 | 会话隔离；`final` 非终态；done/error/cancelled/input_required 唯一终态；等待恢复可验证 |
| WP-P3-04 | `ai-redis` 临时状态、TTL、锁、流缓冲和恢复 | WP-P1-02、WP-P3-01 | TTL、重启、miss、并发锁和安全降级通过 |
| WP-P3-05 | SSE heartbeat、WebSocket Ping/Pong 和断线重连 | WP-P3-03、WP-P2-05 | 15s/25s/45s 参数配置化；心跳不进入 AI 上下文 |
| WP-P3-06 | 可观测性、token 和工具审计 | WP-P3-01 | requestId、runId、leaseId、generation、首 token、工具耗时和取消可追踪 |
| WP-P3-07 | Run Lease、lease generation 和工具 fencing | WP-P1-03、WP-P3-02 | 过期/撤销/generation 不匹配的 ToolCall 被拒绝，旧连接不能写入 |
| WP-P3-08 | Assistant Run 状态机、checkpoint 与恢复 | WP-P3-01/03、WP-P2-08 | 无 QUEUED/CLAIMED；IDLE 派生、WAITING_INPUT/WAITING_APPROVAL、INTERRUPTED 恢复、EXPIRED 和状态迁移审计通过 |

**完成标准**：Assistant 经 `business-api` 对外；Redis 仅保存临时状态；所有流有明确终态和心跳；`ai-service` 不直连业务库。

## 7. P4：前端收敛与端侧模型

| 工作包 | 内容 | 依赖 | 验收 |
|---|---|---|---|
| WP-P4-01 | 唯一 `business-api` 客户端、SSE/WS 共享层、ticket 和心跳 | WP-P4-03、WP-P2-04/05、WP-P3-03/05 | 不直连 AI；WS ticket、心跳、重连、终态和取消通过 |
| WP-P4-02 | Keystore/Keychain、Bearer 注入、refresh 单飞与登录恢复 | WP-P1-04、WP-P2-01 | 并发刷新只发一次；重启恢复；不存明文密码；JWT 不进入 URL |
| WP-P4-03 | KMP MVI、Koin、Navigation 2 落地 | D-01、FR-APP-03 | Screen/Intent/UiState/UiEffect/ViewModel 完整 |
| WP-P4-04 | 重新设计 UI 并迁移功能页面 | WP-P0-05、WP-P4-01 至 03 | 设计标准已确认；截图基线通过 |
| WP-P4-05 | 端侧 MiniCPM-V 模型管理器 | OD-03、WP-P2-04、WP-P4-03 | 下载/哈希/T0-T3 分级/加载/OOM 回退/删除通过 |
| WP-P4-06 | 前端测试补齐 | WP-P4-04/05 | Reducer、ViewModel、导航、心跳、流终态和模型回退有测试 |
| WP-P4-07 | 阅读器快捷 AI 选区操作条和小浮窗 | WP-P0-05、OD-24、WP-P2-10、WP-P4-01/03、`04` 3.8、`09` 7.6、`10` 2.8 | 不跳转、SSE、引用、追问、保存为对话、取消、最小化和关闭释放请求通过 |

**完成标准**：登录拦截、四个主 Tab、主业务流、流式页面、阅读器快捷 AI 浮窗和端侧模型回退均可重复验证。

## 8. P5：交付、全量回归与旧后端下线

| 工作包 | 内容 | 验收 |
|---|---|---|
| WP-P5-01 | 两库全量 schema/seed 校验、业务迁移汇总和备份恢复演练 | 新环境可初始化；迁移幂等；失败可通过前向修复或备份恢复，两库互不依赖 |
| WP-P5-02 | Docker Compose、CI、golden frames 和契约检查 | 一键启动两服务、两 MySQL、Redis；CI 通过 |
| WP-P5-03 | 全量冒烟与性能基线 | 手工清单通过；记录关键指标 |
| WP-P5-04 | 文档与运维收尾 | README、架构、配置、已知限制更新 |
| WP-P5-05 | 旧 Ktor 后端和旧模块正式下线 | 新客户端全量回归通过；回滚目标不依赖旧库读取 |

## 9. 迁移与回滚规则

1. 新服务先并存，不直接删除旧后端。
2. 每个业务模块在 Go/Python 端通过回归后再切流。
3. 不迁移旧数据；新 schema 与 seed 独立初始化。
4. 两库运行在独立 MySQL 实例，迁移、账号、备份分别维护，禁止共享 schema 或跨库写。
5. 回滚只回退服务版本或流量，不承诺旧 Ktor 读取新库；回滚前必须记录新数据保留或丢弃策略。
6. 旧 Ktor 和旧模块只能在 P5 新客户端全量回归后下线。
7. 接口和 protobuf 破坏性变更必须版本化或提供短期兼容层。

## 10. 风险登记

| 风险 | 概率 | 影响 | 关联工作包 | 缓解与证据 |
|---|---|---|---|---|
| 两服务联调复杂 | 高 | 中 | WP-P1-03、WP-P5-02 | 先冻结根目录 protobuf；fake AI Service；golden frames |
| gRPC/流式协议漂移 | 中 | 高 | WP-P0-02、WP-P1-03、WP-P3-03 | `buf lint/breaking`；状态映射测试；唯一终态测试 |
| 双数据库最终一致性 | 中 | 高 | WP-P3-02、WP-P5-01 | 业务写入只走 business-api；AI 写入幂等；补偿矩阵 |
| Redis 丢失或不可用 | 中 | 中 | WP-P3-04 | 临时状态可重建；不伪造完成；TTL/重启测试 |
| 模型配置错误 | 中 | 高 | WP-P2-03、WP-P5-02 | 配置 schema；provider/协议/密钥缺失测试 |
| 跨服务半成品 | 中 | 高 | WP-P2-04/05、WP-P3-02 | 幂等键、补偿、取消和恢复矩阵 |
| 测试 fixture 不足 | 中 | 高 | WP-P5-02 | 图片/音频样本、事件 golden frames、fake provider |
| 需求边改边做导致返工 | 高 | 高 | WP-P0-02/03/05 | P0 冻结 + 变更记录 |
| 一次重写范围过大 | 高 | 高 | 全部 P1-P4 | 按工作包逐模块切换 |
| iOS 工具链不足 | 中 | 中 | WP-P4-04、WP-P4-06 | Android P0；iOS 编译优先 |

## 11. 编码交接模板

```text
本轮目标：
关联需求：FR-xxx / NFR-xxx
工作包：WP-Px-xx
涉及服务：business-api / ai-service / front
允许修改：
禁止修改：
接口/数据变更：
验收命令：
手工验收：
已知风险：
```

## 12. 本轮建议启动顺序

1. 完成 P0 契约、Photo/Recite/Assistant 流契约和 `WP-P0-05` UI 设计标准。
2. WP-P1-01/02/03：两个服务骨架、根目录 proto、内部认证和代码生成。
3. WP-P1-04/05：认证、refresh 轮换、身份作用域与两库迁移框架。
4. WP-P2-01/02：Auth、Space、Plan 作为 Go 业务样板。
5. WP-P2-03：完成 OCR/ASR、LLM Provider 和 InferenceService。
6. WP-P2-04/05：Photo/Recite 业务和流式通道。
7. P3：Harness、Redis、heartbeat 和 Assistant。
8. P4：网络层、MVI、UI、端侧模型。
9. P5：全量回归后下线旧后端。
