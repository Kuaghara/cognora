# 知间统一决策记录

> 文档版本：v0.3
> 状态：`CONFIRMED`
> 最后更新：2026-11-17
> 使用方式：按编号追溯确认结论；后续新增未决事项继续在本文件登记
> 说明：`DEFERRED` 项不作为本轮阻塞项，后续单独设计

## 1. 目标架构与服务边界

### ARCH-01 对外与内部通信协议

- 确认结论：客户端只通过 HTTP/JSON、SSE、WebSocket 访问 `business-api`；服务间使用 gRPC。
- 内部主链路：`business-api → ai-service` 使用 gRPC server-streaming；`ai-service → business-api` 使用 gRPC 业务工具接口。
- 客户端不直接连接 `ai-service`，也不直接持有模型端口或服务间凭证。
- 状态：`CONFIRMED`（2026-11-15）

### ARCH-02 不新增独立网关

- 确认结论：不单独建设 BFF 或 API Gateway；`business-api` 本身承担统一入口、鉴权、限流、requestId 和 AI 流代理。
- 状态：`CONFIRMED`（2026-11-15）

### ARCH-03 business-api 技术栈

- 确认结论：`business-api` 使用 Go，按 `Router → Handler → Service → Repository` 组织。
- 业务数据库使用 MySQL 8，表结构与迁移脚本由 `business-api` 管理。
- 状态：`CONFIRMED`（2026-11-15）

### ARCH-04 ai-service 技术栈

- 确认结论：`ai-service` 使用 Python + LangChain + LangGraph。
- LangGraph 负责 Agent 与工作流编排；LangChain 负责模型、Tool、Prompt、回调与流式适配。
- 状态：`CONFIRMED`（2026-11-15）

### ARCH-05 仅保留两个业务微服务

- 确认结论：后端只拆为 `business-api` 与 `ai-service`，不单独拆 `inference` 或第三个 OCR/ASR 服务。
- OCR/ASR 的业务编排在 `business-api`；RapidOCR、SenseVoice/Paraformer 的模型推理位于 `ai-service` 内部，可按进程或 GPU profile 部署，但不形成新的业务契约边界。
- 端侧多模态模型属于 Compose 客户端，不属于 `ai-service`。
- 状态：`CONFIRMED`（2026-11-15）

### ARCH-06 数据库所有权

- 确认结论：`business-api` 拥有 `business_db`；`ai-service` 拥有 `ai_db`，两者使用完全独立的 MySQL 实例。
- `ai-service` 不直接访问业务数据库，只能通过 `business-api` 的 Tool gRPC 获取或修改业务数据。
- 两个数据库不复用同一实例、账号或 schema；连接地址、凭证、迁移、备份、监控和故障恢复都必须独立。
- 禁止跨库查询、跨库外键、共享表和分布式事务；跨服务数据只能通过 gRPC 获取。
- 状态：`CONFIRMED`（2026-11-15）

### ARCH-07 当前代码状态

- 当前 `backen-ktor/` 与 `inference/` 是迁移前代码和 POC，不是最终目标结构。
- 编码阶段先建立 `business-api/`、`ai-service/` 与 protobuf 契约，再按工作包替换旧实现。
- 状态：`CONFIRMED`（2026-11-15）

### ARCH-08 AI 临时状态

- 确认结论：`ai-service` 使用独立 `ai-redis` 保存带 TTL 的 Run 快照、临时参考解、流缓冲、并发锁和工具缓存。
- Redis 不是权威数据源；会话、消息、Run 结果和审计仍以 `ai_db` 为准。
- 状态：`CONFIRMED`（2026-11-15）

### ARCH-09 连接心跳

- 确认结论：心跳由客户端与 `business-api` 处理；WebSocket 每 25 秒 Ping、45 秒无 Pong 关闭；SSE 每 15 秒 heartbeat、45 秒无事件重连。
- 心跳不进入 AI 上下文；单实例可存内存，横向扩容时再引入独立的业务 Redis。
- 状态：`CONFIRMED`（2026-11-15）

## 2. AI 与推理

### OD-01 AI 降级策略

- 确认结论：接受“服务端 AI → 端侧多模态模型（即 OD-03）→ 规则引擎”的降级顺序。
- 状态：`CONFIRMED`（2026-11-14）

### OD-02 OCR / ASR 部署位置

- 确认结论：OCR/ASR 的业务 API、任务编排、结果校验和持久化属于 `business-api`；RapidOCR/SenseVoice/Paraformer 模型推理位于 `ai-service`。客户端只负责上传、麦克风采集和结果展示。
- `business-api` 通过内部 gRPC 调用 `ai-service` 的推理接口；模型推理不单独暴露为第三个微服务。
- 备注：RX 9070 XT 的 OCR DirectML 已验证；ASR GPU 建议在 Linux ROCm 环境验证。
- 状态：`CONFIRMED`（2026-11-15）

### OD-03 端侧多模态模型兜底

- 确认结论：主候选模型为 `MiniCPM-V-4.7-1B`（约 1.5B），使用 INT4/INT8 量化；仅在 T2/T3 设备通过基准测试后可选启用，T0/T1 使用服务端或规则结果。
- 对比模型：`SmolVLM2-500M` 仅用于体积与速度对照，不作为正式默认；更大端侧模型本轮不部署，未来评估服务端大模型需另立需求。
- 部署方式：按需下载、SHA-256 校验、应用内模型管理，不打包进 APK；超时、OOM、低置信度或版本不匹配时自动回退。
- 状态：`CONFIRMED`（2026-11-15）

设备等级采用“静态能力 + 运行时实测”判断：

| 等级 | 初步条件 | 策略 |
|---|---|---|
| T0 不支持 | 32 位、Android < 10、总内存 < 6 GB 或可用存储 < 2 GB | 只用服务端或规则结果 |
| T1 低端 | 6–8 GB 内存、核心数少、无 Vulkan，或实测首 token > 5 秒 | 不默认下载端侧模型 |
| T2 中端 | 8–12 GB 内存、6 核以上、支持 Vulkan、可用存储 ≥ 3 GB、实测 5–15 tok/s | 可选 `MiniCPM-V-4.7-1B` INT4，需通过基准测试 |
| T3 高端 | 12 GB 以上内存、8 核以上、支持 Vulkan、可用存储 ≥ 6 GB、实测 > 15 tok/s | 首选中端同一模型；更大模型仅后续评估 |

运行时必须测量模型加载、首 token、持续 tokens/s、峰值内存、发热/降频和失败次数；实测不达标时自动关闭端侧模型。静态检查包括低内存标记、ABI、总内存、可用存储、API 版本、CPU 核心数和 Vulkan 能力。

## 3. 认证与接口

### OD-04 JWT 生命周期

- 确认结论：access token 15 分钟，refresh token 30 天；refresh token 按设备 family 轮换；旧 token 重放撤销 family；支持注销当前设备和全部设备；修改密码后撤销全部 refresh token。
- 状态：`CONFIRMED`（2026-11-14）

### OD-05 列表分页默认值

- 确认结论：`page=1`、`size=20`、`maxSize=100`；消息历史使用游标分页。
- 批量提取规则：仅在功能明确需要“全部相关数据”时自动翻页；`items` 非空且 `hasNext=true` 时继续请求，直到空页或 `hasNext=false`，并设置最大页数、超时和取消能力。
- 状态：`CONFIRMED`（2026-11-14）

### OD-16 内部服务认证

- mTLS 是双向 TLS：`business-api` 与 `ai-service` 双方都出示 X.509 证书并互相校验，既加密链路，也证明“对端是哪个服务”。它不直接证明最终用户身份，因此仍需用户级委托令牌。
- 确认结论：生产环境使用 mTLS + 短期委托 JWT；开发环境可使用内部 JWT + 独立服务凭证。`ai-service → business-api` 的令牌必须限定用户、空间、工具范围和过期时间。
- 内部令牌不接受客户端自行构造；`ai-service` 不得把用户 A 的上下文用于用户 B。
- 状态：`CONFIRMED`（2026-11-15）

## 4. 背诵与学习记录

### OD-06 背诵阈值

- 确认结论：统一使用 90%，响应保留准确率原始数值供界面展示。
- 状态：`CONFIRMED`（2026-11-14）

### OD-07 数据导出、备份与恢复

- 确认结论：本轮不做用户侧导入导出；开发者备份由 MySQL 运维脚本负责。
- 状态：`CONFIRMED`（2026-11-14）

### OD-14 背诵比对算法

- 确认结论：规范化标点/空白/填充词后，使用拼音/音素感知的加权序列对齐；LCS 只作为辅助信号；接近阈值时由 AI 复核。
- 需验证：同音字、漏字、标点、语速和 ASR 置信度对准确率的影响。
- 状态：`CONFIRMED`（2026-11-15）

### OD-15 阅读进度本地缓存

- 确认结论：服务端保存阅读进度、书签和高亮；客户端使用 DataStore 缓存最后位置和阅读设置，不引入 Room。
- 状态：`CONFIRMED`（2026-11-14）

### OD-17 空间小功能迁移

- 确认结论：本轮不重做小功能平台，临时沿用现有设计流程、`featureCode + JSON payload` 和通用读写接口；只修正权限、空间隔离和契约一致性，优先级为 P2。
- 状态：`CONFIRMED`（2026-11-15）

### OD-18 拍照解题与可选判题

- 确认结论：只拍题目时完成拍照解题并保存 `mode=SOLVE`；用户可选追加手写解答，在同一短生命周期会话内进入判题，复用同一 `problemRecordId` 更新为 `mode=JUDGE`。临时参考解不持久化为标准答案。
- 状态：`CONFIRMED`（2026-11-15）

## 5. 助学团 Harness 决策

> 本节确认 Harness 的行为边界；具体节点、上下文和工具示例见 `07-langchain-harness-workflow.md` 与 `09-langgraph-workflows-context.md`。

### OD-08 会话标题生成

- 确认结论：首轮对话结束后由模型生成标题；失败时使用首条用户消息前 20 个字符。
- 状态：`CONFIRMED`（2026-11-15）

### OD-09 写入工具确认策略

- 确认结论：查询自动执行；可逆写入在用户明确要求时执行；删除等破坏性操作必须 preview + structured approval。
- 执行前权限校验：校验内部令牌、用户/空间归属、Tool allowlist、资源归属、Run 等待状态、风险等级和幂等键；任一失败必须在产生副作用前拒绝。
- 状态：`CONFIRMED`（2026-11-15）

### OD-10 记忆与摘要保留

- 确认结论：保存结构化会话摘要，不保存稳定偏好、长期事实或无限原始上下文；随会话/账号删除。
- 状态：`CONFIRMED`（2026-11-15）

### OD-11 会话是否跨空间

- 确认结论：一个会话只属于一个学习空间；首版不提供跨空间汇总工具。
- 状态：`CONFIRMED`（2026-11-15）

### OD-12 单次 Run 最大工具循环

- 确认结论：最多 4 次工具循环，超过后返回可恢复失败。
- 状态：`CONFIRMED`（2026-11-15）

### OD-13 模型供应商范围

- 确认结论：实现两个 LLM 协议适配层：OpenAI-compatible 与 Anthropic Messages API。DeepSeek 作为默认 provider；OpenAI-compatible 可覆盖 DeepSeek、OpenAI、Ollama/vLLM，Anthropic 协议用于 Claude。
- 业务层只依赖 LangChain ChatModel 抽象，不感知 provider 协议；切换模型不改变 REST/SSE 契约。
- 状态：`CONFIRMED`（2026-11-15）

## 6. 本轮新增业务决策

### OD-19 推荐生成写入与幂等

- 确认结论：推荐生成是写操作；用户明确要求后，AI 生成题干、答案和 `knowledgeTags`，`business-api` 校验后在同一事务中写入推荐列表。
- 同一 `Idempotency-Key` 返回同一组，不重复调用 AI；前端请求返回前禁用生成按钮，用户主动“再生成一组”才创建新 key。
- 每个空间最多保留 50 条；`priority` 5 为最高，超出时按 `priority ASC, created_at ASC, id ASC` 清理。
- 状态：`CONFIRMED`（2026-11-15）

### OD-20 计划草稿与内部审批检查点

- 确认结论：`plan_generate` 在 `ai-service` 生成草稿，并通过 `CreatePendingAction` 让 `business-api` 以 `runId` 保存内部审批检查点，只向模型返回 `approvalRequired=true`、preview 和过期时间。
- 模型可见工具仅包含 `plan_query`、`plan_generate`、`plan_update`、`plan_delete_preview`；`plan_create` 和 `plan_delete_confirm` 是 `business-api` 的内部执行能力。
- 审批不向客户端暴露独立审批 ID；手机 UI 对 `conversationId + runId` 提交结构化 `APPROVE/REJECT`。模型不能确认或消费。
- 状态：`CONFIRMED`（2026-11-17）

### OD-21 背诵评分归属

- 确认结论：`business-api` 负责规范化、音素对齐、基础评分、90% 阈值和最终记录；`ai-service` 的 `ReciteReview` 只做阈值附近的语义复核。
- 最终准确率由确定性分数和固定复核规则产生，AI 不得直接覆盖分数。
- 状态：`CONFIRMED`（2026-11-15）

### OD-22 周报 AI 解读接口

- 确认结论：提供独立 `POST /api/reports/weekly/interpret/stream` SSE 接口；`business-api` 先计算聚合统计，再调用 Harness 的 `InterpretReport` 快速工作流。
- 该工作流不注册工具、不查数据库，只消费聚合数据并生成解释与建议。
- 状态：`CONFIRMED`（2026-11-15）

### OD-23 OCR 题干纠错

- 确认结论：仅处理 OCR 来源题干，端侧模型优先，服务端 Harness `CorrectText` 作为超时兜底。
- 置信度 `>= 0.90` 且仅做错别字、标点或确定性格式规范化时可直接保存；数字、运算符和公式结构不得由模型自由修改。
- 保存 `rawText`、`correctedText`、来源和置信度；客户端在题目区域显示局部加载动画。
- 状态：`CONFIRMED`（2026-11-15）

### OD-24 阅读器快捷 AI 浮窗

- 确认结论：选中文字后显示轻量操作条，可“加入对话”或打开不跳转的侧窗小浮窗。
- 上下文只包含当前资料、选中文本、页码/章节和前后各一段邻接文本；不注册工具、不加载全文、不创建完整 Assistant 会话。
- 浮窗内 SSE 流式回复，可最小化、取消、关闭和继续追问；关闭时取消请求。首次请求返回 `quickSessionId`，临时上下文在 `ai-redis` 保存 15 分钟。
- Harness 通过 `QuickReaderChat` 接收由 business-api 按权限装配的资料上下文；“保存为对话”调用 `SaveQuickReaderConversation`，幂等创建正式会话。
- 状态：`CONFIRMED`（2026-11-15）

### OD-25 移动端认证方式

- 确认结论：移动端 JWT 只通过 `Authorization: Bearer` 发送，不使用 Cookie 作为主方案；refresh token 存入 Keystore/Keychain。
- SSE 使用 Bearer Header；WebSocket 使用一次性 ticket。
- 状态：`CONFIRMED`（2026-11-16）

### OD-26 WebSocket Ticket

- 确认结论：`POST /api/auth/ws-ticket` 用 access JWT 换取一次性 ticket；ticket TTL 60 秒，绑定用户、空间、用途和资源。
- ticket 单次使用，不写入 URL、query 或持久化存储；已使用、过期或用户不匹配返回 `4012`。
- 状态：`CONFIRMED`（2026-11-16）

### OD-27 内部服务认证与 Run Lease

- 确认结论：`business-api` 与 `ai-service` 使用 mTLS + 短期委托 JWT；每个 Run 创建 leaseId 和单调递增的 leaseGeneration。
- Run Lease 绑定用户、空间、会话、允许工具和 TTL；默认 `run_lease_ttl=10m`、`clock_skew=30s`。ToolCall 必须携带当前 leaseId/generation，旧连接不得继续写入。
- 状态：`CONFIRMED`（2026-11-16）

### OD-28 内部审批检查点

- 确认结论：`pending_actions` 持久化在 `business_db`，仅作为 `WAITING_APPROVAL` 的内部冻结动作，以 `(run_id, sequence_no)` 唯一关联。
- 状态简化为 `PENDING → EXECUTING → CONSUMED/FAILED`，或 `PENDING → REJECTED/EXPIRED`；不提供公开独立审批 ID 或确认 Token。
- 审批由手机 UI 对当前 Run 提交结构化决定；重复或非法状态统一返回 `4095`，Lease/fencing 失败返回 `4096`。
- 状态：`CONFIRMED`（2026-11-17）

### OD-29 Assistant Run 状态机与等待恢复

- 确认结论：不引入 Didi 风格的 `QUEUED/CLAIMED` 本地 worker 队列；请求进入后直接创建或恢复 Run。
- 权威 Run 状态为 `RUNNING`、`WAITING_INPUT`、`WAITING_APPROVAL`、`INTERRUPTED`、`RECOVERING`、`COMPLETED`、`CANCELLED`、`FAILED`、`EXPIRED`；会话展示状态由 active Run 派生。
- `WAITING_INPUT` 由下一次普通消息恢复同一 Run；`WAITING_APPROVAL` 只接受结构化批准/拒绝。`input_required` 终止当前 SSE，但不终止 Run。
- 恢复时重新签发 Run Lease 并递增 `leaseGeneration`；所有状态更新同时校验 `stateVersion + leaseGeneration`。
- 状态：`CONFIRMED`（2026-11-17）

## 7. 延期与不做事项

| 编号 | 事项 | 当前结论 |
|---|---|---|
| DF-01 | 资料阅读详细设计 | 除最小只读正文和快捷 AI 外，导入、解析、批注和全文搜索为 `DEFERRED` |
| DF-02 | 资料朗读/TTS | `REJECTED`，本轮不做 |
| DF-03 | 教育模板全量清单 | 先支持服务端配置，具体模板后续补充 |
| DF-04 | 多智能体协作 | `REJECTED`，改为 LangGraph 单 Agent/工作流 |
| DF-05 | RAG / 向量检索 | `REJECTED`，当前系统价值不大，不实现 |
| DF-07 | 客户端本地 Harness、PAT claim、WebSSH | `DEFERRED`；当前 ai-service 为服务端组件，不引入本地 worker 协议 |
| DF-06 | 各功能 AI 工作流 | `CONFIRMED`：统一使用 LangGraph，逐功能子图见 `09-langgraph-workflows-context.md` |

## 8. 确认记录

| 编号 | 结论 | 确认日期 | 备注 |
|---|---|---|---|
| ARCH-01 | 客户端 HTTP/SSE/WS；服务间 gRPC | 2026-11-15 | 客户端不直连 AI Service |
| ARCH-02 | business-api 承担 BFF | 2026-11-15 | 不增加独立网关 |
| ARCH-03 | business-api 使用 Go | 2026-11-15 | MySQL 8 |
| ARCH-04 | ai-service 使用 Python + LangChain/LangGraph | 2026-11-15 | 独立部署 |
| ARCH-05 | 仅两个业务微服务 | 2026-11-15 | 推理模块内聚到 ai-service |
| ARCH-06 | business_db 与 ai_db 物理隔离 | 2026-11-15 | 独立 MySQL 实例、账号与迁移 |
| ARCH-07 | 当前 Ktor 代码为迁移前基线 | 2026-11-15 | 先建目标脚手架再替换 |
| ARCH-08 | ai-service 使用 ai-redis 临时状态 | 2026-11-15 | TTL；不存权威数据 |
| ARCH-09 | 客户端与 business-api 心跳 | 2026-11-15 | WS Ping/Pong；SSE heartbeat |
| OD-01 | 三级 AI 降级 | 2026-11-14 | 服务端 AI → 端侧多模态 → 规则 |
| D-01 | KMP MVI + Koin + Navigation 2 | 2026-11-14 | ViewModel/StateFlow/Intent/Effect |
| D-03 | 使用 JWT | 2026-11-14 | access 无状态；refresh 哈希登记用于轮换/撤销，不建立 access session 表 |
| OD-02 | OCR/ASR 业务在 business-api，模型在 ai-service | 2026-11-15 | 业务编排与模型推理解耦 |
| OD-04 | JWT 生命周期 | 2026-11-14 | Access 15 分钟，Refresh 30 天 |
| OD-05 | 分页默认值与自动拉取 | 2026-11-14 | 空页停止，带最大页数保护 |
| OD-06 | 背诵阈值 90% | 2026-11-14 | 保留原始准确率 |
| OD-07 | 不做用户侧导出 | 2026-11-14 | 运维备份 |
| OD-03 | 端侧模型选定 MiniCPM-V-4.7-1B | 2026-11-15 | T2/T3 可选；超时/OOM 回退 |
| OD-08 | 会话标题生成 | 2026-11-15 | 模型生成，失败取首条消息前 20 字 |
| OD-09 | 工具确认与执行前权限校验 | 2026-11-15 | 写操作需确认；副作用前统一鉴权 |
| OD-10 | 结构化记忆与摘要 | 2026-11-15 | 不保存无限原始上下文 |
| OD-11 | 会话不跨空间 | 2026-11-15 | 首版不提供跨空间汇总工具 |
| OD-12 | 单次 Run 最多 4 次工具循环 | 2026-11-15 | 超限返回可恢复失败 |
| OD-13 | OpenAI-compatible + Anthropic 协议 | 2026-11-15 | DeepSeek 默认，Claude/OpenAI 可切换 |
| OD-14 | 音素感知加权比对 | 2026-11-15 | business-api 评分；AI 仅接近阈值复核 |
| OD-15 | 阅读进度使用 DataStore | 2026-11-14 | 服务端为权威源，不引入 Room |
| OD-16 | 生产 mTLS + 短期委托 JWT | 2026-11-15 | 双方证书校验；开发环境可用内部 JWT |
| OD-17 | 小功能按现有流程临时迁移 | 2026-11-15 | featureCode + JSON；P2；不重做平台 |
| OD-18 | 拍照解题 + 可选判题 | 2026-11-15 | SOLVE/JUDGE；临时参考解 30 分钟 |
| OD-19 | 推荐生成写入与幂等 | 2026-11-15 | 明确请求后生成并保存；同 key 同一组 |
| OD-20 | 计划草稿与内部审批检查点 | 2026-11-17 | approvalRequired + preview；runId 关联；模型不能消费 |
| OD-21 | 背诵评分归属 | 2026-11-15 | business-api 确定性评分；AI 仅复核 |
| OD-22 | 周报 AI 解读 | 2026-11-15 | 独立 SSE 接口；InterpretReport |
| OD-23 | OCR 题干纠错 | 2026-11-15 | 端侧优先；0.90；服务端 CorrectText 兜底 |
| OD-24 | 阅读器快捷 AI 浮窗 | 2026-11-16 | QuickReaderChat；Redis 15 分钟；无工具 SSE；可保存会话 |
| OD-25 | 移动端 Bearer JWT | 2026-11-16 | 不使用 Cookie；refresh token 存 Keystore/Keychain |
| OD-26 | WebSocket ticket | 2026-11-16 | 60 秒单次使用；不进入 URL；绑定用户/空间/用途 |
| OD-27 | mTLS + 委托 JWT + Run Lease | 2026-11-16 | leaseId + generation；旧连接拒绝写入 |
| OD-28 | 内部审批检查点 | 2026-11-17 | runId + sequence；无独立审批 ID；结构化 APPROVE/REJECT |
| OD-29 | Assistant Run 状态机 | 2026-11-17 | 无 QUEUED/CLAIMED；WAITING_INPUT/APPROVAL；checkpoint 恢复 |
| OD-30 | UI 设计标准 v0.10.0 冻结 | 2026-11-21 | v10 原型/令牌/组件；WP-P0-05 CONFIRMED；真机与 P0 实现验收后续执行 |
