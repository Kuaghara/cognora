# 知间统一决策记录

> 文档版本：v0.3  
> 状态：`CONFIRMED`  
> 最后更新：2026-11-15  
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

- 确认结论：查询自动执行；可逆写入在用户明确要求时执行；删除等破坏性操作必须 preview + confirm。
- 执行前权限校验：校验内部令牌、用户/空间归属、Tool allowlist、资源归属、确认令牌、风险等级和幂等键；任一失败必须在产生副作用前拒绝。
- 状态：`CONFIRMED`（2026-11-15）

### OD-10 记忆与摘要保留

- 确认结论：保存结构化摘要和明确长期事实，不保存无限原始上下文；随会话/账号删除。
- 状态：`CONFIRMED`（2026-11-15）

### OD-11 会话是否跨空间

- 确认结论：一个会话只属于一个学习空间；跨空间汇总通过只读工具临时获取。
- 状态：`CONFIRMED`（2026-11-15）

### OD-12 单次 Run 最大工具循环

- 确认结论：最多 4 次工具循环，超过后返回可恢复失败。
- 状态：`CONFIRMED`（2026-11-15）

### OD-13 模型供应商范围

- 确认结论：实现两个 LLM 协议适配层：OpenAI-compatible 与 Anthropic Messages API。DeepSeek 作为默认 provider；OpenAI-compatible 可覆盖 DeepSeek、OpenAI、Ollama/vLLM，Anthropic 协议用于 Claude。
- 业务层只依赖 LangChain ChatModel 抽象，不感知 provider 协议；切换模型不改变 REST/SSE 契约。
- 状态：`CONFIRMED`（2026-11-15）

## 6. 延期与不做事项

| 编号 | 事项 | 当前结论 |
|---|---|---|
| DF-01 | 资料阅读详细设计 | `DEFERRED`，仅保留功能方向 |
| DF-02 | 资料朗读/TTS | `REJECTED`，本轮不做 |
| DF-03 | 教育模板全量清单 | 先支持服务端配置，具体模板后续补充 |
| DF-04 | 多智能体协作 | `REJECTED`，改为 LangGraph 单 Agent/工作流 |
| DF-05 | RAG / 向量检索 | `REJECTED`，当前系统价值不大，不实现 |
| DF-06 | 各功能 AI 工作流 | `CONFIRMED`：统一使用 LangGraph，逐功能子图见 `09-langgraph-workflows-context.md` |

## 7. 确认记录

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
| OD-11 | 会话不跨空间 | 2026-11-15 | 跨空间只读工具临时汇总 |
| OD-12 | 单次 Run 最多 4 次工具循环 | 2026-11-15 | 超限返回可恢复失败 |
| OD-13 | OpenAI-compatible + Anthropic 协议 | 2026-11-15 | DeepSeek 默认，Claude/OpenAI 可切换 |
| OD-14 | 音素感知加权比对 | 2026-11-15 | LCS 仅辅助；接近阈值 AI 复核 |
| OD-15 | 阅读进度使用 DataStore | 2026-11-14 | 服务端为权威源，不引入 Room |
| OD-16 | 生产 mTLS + 短期委托 JWT | 2026-11-15 | 双方证书校验；开发环境可用内部 JWT |
| OD-17 | 小功能按现有流程临时迁移 | 2026-11-15 | featureCode + JSON；P2；不重做平台 |
| OD-18 | 拍照解题 + 可选判题 | 2026-11-15 | SOLVE/JUDGE；临时参考解 30 分钟 |