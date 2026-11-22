# 知间需求规格说明书

> 文档版本：v0.4
> 状态：`DRAFT`
> 基线日期：2026-11-17
> 说明：本文件定义“做什么”和“验收什么”，不规定具体类名与实现方式。

## 1. 产品定位

知间是面向个人学习者的 AI 教育辅助软件。用户以“学习空间”为数据作用域，完成目标管理、计划、内容整理、练习、背诵、错题沉淀、薄弱点推荐和 AI 助学，形成“目标 → 学习 → 反馈 → 沉淀 → 补强”的闭环。

产品不再局限于考研和四六级，而是通过可配置模板覆盖考试备考、课程学习、语言学习、职业认证、技能训练和兴趣学习。学校教务、班级经营和直播教学不在当前范围内。

## 2. 目标与非目标

### 2.1 本轮目标

- 保持核心学习闭环可用，完成可维护的分层重构与安全收敛。
- 将后端拆为 Go `business-api` 与 Python `ai-service`，统一对外 REST/SSE/WS 和内部 gRPC 契约。
- 消除身份与数据作用域歧义，建立两库数据所有权。
- 为每个 P0/P1 能力建立可重复的测试和验收路径。
- 改善本地开发、部署和配置体验。

### 2.2 非目标

- 不新增支付、课程交易、教师后台、组织/班级管理等业务。
- 不建设 Web 客户端、桌面客户端或完整离线模式。
- 本轮不建设 RAG、向量数据库或资料语义检索。
- 前端继续使用 Kotlin Multiplatform + Compose + MVI；MySQL 8 继续作为持久化数据库。
- 不再把 Kotlin/Ktor 后端和独立 inference 服务作为目标结构；它们仅作为迁移前基线与 POC。
- 不在本轮增加第三个业务微服务，不引入 RAG、向量数据库或多智能体协作。

### 2.3 教育辅助场景

首批场景按“学习目标”而非“考试名称”组织：

| 场景 | 示例 | 复用能力 |
|---|---|---|
| 考试备考 | 考研、四六级、公务员、教资、法考、医学、专升本 | 计划、资料阅读、刷题、背诵、错题、周报 |
| 课程学习 | K12、大学课程、公开课 | 课程空间、章节计划、资料阅读、练习 |
| 语言学习 | 英语、日语、韩语 | 资料阅读、词汇、听力、口语/朗读、写作模板 |
| 职业认证 | 会计、软考、职业资格考试 | 考纲、资料阅读、题库、错题、冲刺计划 |
| 技能训练 | 编程、设计、办公软件 | 项目目标、每日任务、资料阅读、作品/练习记录 |
| 兴趣学习 | 阅读、历史、通识 | 阅读计划、资料阅读、笔记、复盘 |

同一套空间、计划、内容、练习、错题和 AI harness 应覆盖这些场景；新增场景优先通过模板和服务端配置实现，不复制业务模块。

## 3. 用户与系统角色

| 角色 | 能力 |
|---|---|
| 游客 | 浏览主页；访问受保护功能时进入登录 |
| 已登录用户 | 管理空间、计划、学习记录、错题、推荐、助学团与周报 |
| AI 服务 | 提供 OCR/ASR/LLM 模型推理和生成建议；业务判定与降级由 `business-api` 编排 |
| 运维/开发人员 | 配置数据库、模型密钥、日志和部署环境 |

系统不包含管理员角色。若需要后台管理，应作为独立需求新增。

## 4. 功能需求

| 编号 | 优先级 | 需求 | 验收摘要 | 状态 |
|---|---|---|---|---|
| FR-AUTH-01 | P0 | 用户可注册、登录并获得 access/refresh token | 成功响应返回用户信息与 access/refresh token；后续请求使用 `Authorization: Bearer <access-token>`；refresh token 轮换；错误凭据返回 401 | TARGET |
| FR-AUTH-02 | P0 | 所有个人数据接口必须校验 JWT 与数据归属 | JWT 无效返回 401；跨用户读写被拒绝 | TARGET |
| FR-AUTH-03 | P0 | 用户可修改用户名、显示名、头像和密码 | 改密码必须校验当前密码；成功后撤销全部 refresh token；用户名冲突有明确错误 | BASELINE |
| FR-SPACE-01 | P0 | 用户可查看、创建、更新、删除和激活学习空间 | 删除为软删除；列表不展示已删除空间 | BASELINE |
| FR-SPACE-02 | P0 | 每个用户同一时刻最多一个激活空间 | 激活新空间后旧空间自动取消激活 | BASELINE |
| FR-SPACE-03 | P1 | 支持可扩展教育模板中心，模板名称和配置值使用中文，首批覆盖考研、四六级、自定义，并可配置公务员、教资、法考、医学、专升本等模板 | 模板由服务端配置，客户端动态加载；新增模板不需要发布 App；默认功能随模板变化 | TARGET |
| FR-SPACE-04 | P1 | 用户可配置空间副功能与人设 | 功能码受白名单约束，最多 24 项 | BASELINE |
| FR-SPACE-05 | P2 | 小功能先沿用现有设计流程和服务端持久化方式（临时保留） | 按 `(userId, spaceId, featureCode)` 隔离；复用现有 featureCode + JSON payload、读取/保存/删除流程；本轮只修正权限和契约，不重做功能平台 | BASELINE |
| FR-SPACE-06 | P2 | 空间可展示精选资料 | 优先当前空间；同 preset 可回退；自定义空间不回退 | BASELINE |
| FR-SPACE-07 | P1 | 学习空间覆盖考试、课程、语言、职业认证、技能和兴趣场景 | 空间目标、模板、计划、内容、练习和功能配置可复用；新增场景优先配置化 | TARGET |
| FR-READ-01 | P1 | 用户可从官方资料库选择或导入文字资料（方向保留，详细设计后续进行） | 来源分 `OFFICIAL` 与 `USER_IMPORT`；仅支持文字型 PDF、DOCX、TXT、Markdown、EPUB，不接受图片或纯扫描件；删除为硬删除并清理文件与关联数据 | DEFERRED |
| FR-READ-02 | P1 | 阅读器支持目录/分页、进度、书签和高亮 | 服务端为进度和批注的权威数据源；客户端用轻量本地缓存恢复最后位置，不引入 Room；删除资料时同步处理批注 | DEFERRED |
| FR-READ-03 | P1 | 用户可针对阅读资料使用 AI 解释、总结、翻译和问答 | 通过 LangGraph Harness 读取当前资料、选中文本和必要邻接段落；回答引用页码或章节；不得读取其他用户资料；不注册业务工具 | TARGET |
| FR-READ-04 | P2 | 资料全文搜索 | 搜索结果可定位到原文；朗读/TTS 本轮不做 | DEFERRED |
| FR-READ-05 | P1 | 阅读器提供不跳转的快捷 AI 问答入口 | 选中文字后显示轻量操作条；可“加入对话”或“侧窗提问”，打开不跳转的小浮窗；支持解释/总结/翻译/知识点/自定义提问；浮窗内 SSE 流式回复、引用页码或章节，可最小化、取消和继续追问；`quickSessionId` 临时上下文 15 分钟，可显式保存为正式会话 | TARGET |
| FR-PLAN-01 | P0 | 用户可按周查看、创建、修改和删除学习计划 | 周查询返回 `weekStart/weekEnd/tasks` 对象 | BASELINE |
| FR-PLAN-02 | P1 | 计划支持状态、来源与长期标记 | 更新只修改传入字段；创建时绑定激活空间 | BASELINE |
| FR-PHOTO-01 | P0 | 支持拍照解题，并可选追加手写解答进行判题 | 只拍题目时返回 AI 解题结果并保存 `SOLVE` 记录；用户继续拍解答时复用同一解题记录并更新为 `JUDGE`；AI 推导答案只保存在短生命周期会话中，不持久化为标准答案 | TARGET |
| FR-PHOTO-02 | P0 | 拍照解题或可选判题中服务端 AI 失败时，在支持的设备上使用端侧多模态模型，否则使用规则兜底 | T2/T3 且用户主动启用时可执行题目求解或答案比较；设备不支持、加载失败、超时或置信度不足时使用规则结果；响应标记结果来源 | TARGET |
| FR-PHOTO-03 | P1 | 拍照解题和可选判题支持由 Go `business-api` 提供的标准 SSE 反馈 | 题目阶段返回识别、求解和可选 `judgeSessionId`；单步模式在解题结果后结束；第二步返回评估进度和结果；超时、取消和失败有明确终态 | TARGET |
| FR-RECITE-01 | P0 | 用户可管理背诵文章 | 支持列表、新建、更新、软删除；文章归属当前用户 | BASELINE |
| FR-RECITE-02 | P0 | 用户可提交音频进行服务端语音识别和背诵比对 | 通过 WebSocket 分片上传音频；ASR 结果先去除标点、空白和填充词，再做拼音/音素感知的加权比对；LCS 只作为辅助信号；返回准确率、缺失词、错误词、低置信度词和建议 | TARGET |
| FR-RECITE-03 | P1 | 准确率低于 90% 时生成错题写入建议，由用户选择是否加入 | 不自动写错题本；返回候选错题与推荐操作；用户确认后才写入错题本并刷新推荐；响应保留原始准确率 | TARGET |
| FR-RECITE-04 | P2 | 背诵文章可从官方资料或用户导入资料中选择/新建 | 保存可空的 `sourceMaterialId` 和 `sourceSectionId`；资料权限校验；资料阅读延期时同步延期 | DEFERRED |
| FR-WRONG-01 | P0 | 用户可查看、手工新增、修改和删除错题 | 优先级限制 1–5；列表按用户隔离 | BASELINE |
| FR-WRONG-02 | P1 | 同源错题重复出现时合并计数 | 同用户、同来源类型的同题不重复展示 | TARGET |
| FR-REC-01 | P0 | 用户可查看知识点和个性化推荐 | 推荐包含题干、知识点、理由、答案和优先级 | BASELINE |
| FR-REC-02 | P1 | 推荐题目生成同时作为独立功能和可复用工具 | 单次最多生成 5 条；每个空间最多保留 50 条；每道题携带生成答案和 `knowledgeTags`；独立入口与 `recommendation_generate` 共用同一生成器；AI 不可用走规则模板 | TARGET |
| FR-ASSIST-01 | P0 | 用户可管理会话列表，并在每个会话内查看完整历史 | 通过 `business-api` 的 REST/SSE 操作；参考 DeepSeek App：会话相互隔离、自动标题、按更新时间排序、支持重命名/删除、历史分页加载；禁止跨用户读取会话 | TARGET |
| FR-ASSIST-02 | P1 | 助学团动作由 Python `ai-service` 的 LangGraph Harness 编排执行 | 工具通过 BusinessTool gRPC 查询或写入业务数据；`plan_generate`/删除 preview 触发 `WAITING_APPROVAL`，模型不能确认或消费内部审批记录；客户端只访问 `business-api`；详见 `07`、`09` | TARGET |
| FR-ASSIST-04 | P0 | Assistant Run 支持可恢复的等待状态 | 不使用 `QUEUED/CLAIMED`；同一会话最多一个 active Run，会话状态由 active Run 派生；`WAITING_INPUT` 由下一次普通消息恢复，`WAITING_APPROVAL` 只接受结构化 `APPROVE/REJECT`；`input_required` 终止当前 SSE 但不终止 Run；恢复时递增 lease generation | TARGET |
| FR-ASSIST-03 | — | 多智能体 Solver/Reviewer/Coach 编排 | 本轮不做；统一改为 LangGraph 单 Agent/工作流 | REJECTED |
| FR-REPORT-01 | P1 | 用户可查看近 7 天学习周报 | 返回汇总与每日分布；按激活空间统计 | BASELINE |
| FR-STREAM-01 | P0 | 拍照解题/可选判题、背诵最终建议和 Assistant 支持统一对外 SSE 契约 | 拍照/Assistant 使用标准 SSE；背诵音频结束后通过 SSE 返回最终比对和建议；事件字段、终态和取消行为可测试 | TARGET |
| FR-STREAM-02 | P0 | 实时背诵使用 WebSocket 流式音频和 ASR 部分结果 | 客户端分片发送 PCM/Opus；服务端执行 VAD/ASR 并返回部分文本；音频结束后返回 `reciteSessionId`，最终比对和建议通过 SSE 返回 | TARGET |
| FR-STREAM-03 | P0 | Assistant 对外使用 SSE，内部使用 gRPC server-streaming | 客户端向 `business-api` 发起 SSE；Business API 通过 gRPC 调用 `ai-service` 的 `HarnessEvent` 流；取消和 deadline 跨服务传播；客户端不直连 AI Service | TARGET |
| FR-STREAM-04 | P1 | 客户端与 `business-api` 保持连接活性 | WebSocket 每 25 秒 Ping/Pong、45 秒无 Pong 断开；SSE 每 15 秒 heartbeat、45 秒无事件重连；心跳不进入 AI 上下文 | TARGET |
| FR-APP-01 | P0 | 客户端提供登录拦截、四个主 Tab 和核心子页面 | 使用 Navigation 2；未登录跳转可恢复；返回栈和状态不丢失 | TARGET |
| FR-APP-02 | P1 | 客户端持久化 JWT 与用户设置 | 重启后恢复有效登录；JWT 安全存储；不在本地保存明文密码 | TARGET |
| FR-APP-03 | P0 | 客户端采用 KMP MVI 分层与 Navigation 2 | 每个功能包含 Screen/Intent/UiState/UiEffect/ViewModel；StateFlow 驱动 UI；Koin 注入；Navigation 2 管理路由与返回栈 | TARGET |
| FR-ERR-01 | P0 | 所有 REST 响应使用统一信封与错误码 | 成功 `code=0`；失败含 message、requestId、timestamp | BASELINE |

状态说明：`BASELINE` 表示保留现有行为；`TARGET` 表示重构需要补齐的目标行为；`DEFERRED` 表示方向保留但等待后续设计；`REJECTED` 表示本轮明确不做。

### 4.1 关键术语

- **规则推荐**：不调用 DeepSeek，直接根据错题中的知识点标签、错误次数和空间优先级，套用预设练习模板生成推荐。
- **requestId**：服务端为每次 HTTP、SSE、WebSocket 或 gRPC 调用生成的唯一链路 ID，用于把响应、流事件、异常和日志关联起来。
- **会话隔离**：每个 AI 会话有独立 `conversationId` 和消息列表，用户只能访问自己的会话；“总历史”指跨会话的会话列表，而不是把所有消息混在一起。
- **会话状态**：由 `activeRunId` 对应 Run 的状态派生，取 `IDLE`、`RUNNING`、`WAITING_INPUT`、`WAITING_APPROVAL`、`RECOVERABLE` 或 `RECOVERING`。
- **input_required**：Assistant 当前 SSE 的等待终态；它表示 Run 暂停并等待用户输入或审批，不是失败或 Run 完成。

## 5. 核心用户旅程

```mermaid
flowchart LR
    A["👤 登录/注册"] --> B["🗂️ 选择学习空间"]
    B --> C["🗓️ 制定学习计划"]
    B --> D["📷 拍照解题/判题"]
    B --> E["🎙️ 背诵检查"]
    D --> F["📕 错题本"]
    E --> F
    F --> G["🎯 知识点与推荐"]
    C --> H["🤖 AI 助学团"]
    F --> H
    H --> I["📊 周报与复盘"]
    G --> I
```

### 5.1 首次使用

注册/登录 → 创建或选择模板空间 → 空间自动激活 → 进入主页 → 创建第一条计划或开始拍照/背诵。

### 5.2 日常学习闭环

进入激活空间 → 完成计划或练习 → 产生解题/判题/背诵记录 → 错题沉淀 → 生成推荐 → 在助学团中获取复习建议。

### 5.3 登录后恢复

游客触发受限功能 → 记录待执行动作 → 完成登录 → 自动进入原目标页面。

## 6. 非功能需求

| 编号 | 优先级 | 要求 | 验收方式 |
|---|---|---|---|
| NFR-SEC-01 | P0 | 用户身份只来自有效 JWT；请求中的 `userId` 不得作为授权依据 | 越权集成测试覆盖主要资源 |
| NFR-SEC-02 | P0 | 密码使用 BCrypt；客户端不得持久化明文密码；日志不得输出密钥 | 代码审查 + 存储检查 |
| NFR-SEC-03 | P0 | JWT 过期、refresh 轮换、注销和服务重启行为明确 | 自动化 JWT 生命周期测试 |
| NFR-REL-01 | P0 | DeepSeek/OpenAI/Anthropic 密钥与模型 Provider 配置仅由 `ai-service` 管理；未配置、超时或异常时核心功能继续工作 | 客户端和 business-api 不包含模型密钥；移除密钥后执行主链路回归 |
| NFR-REL-02 | P0 | 写操作具备事务边界；失败不得留下半成品数据 | 服务层事务测试 |
| NFR-REL-03 | P0 | 所有非幂等写接口支持 `Idempotency-Key` | 同一用户、同一 key、同一请求只产生一次业务结果；重复请求返回首次结果；至少覆盖空间激活、计划和错题写入 |
| NFR-REL-04 | P1 | AI 临时上下文使用独立 `ai-redis` 保存，设置 TTL，不能作为权威数据源 | Redis 缺失、重启和过期时安全降级；会话/消息/SOLVE 记录仍以 `ai_db`/`business_db` 为准 |
| NFR-PERF-01 | P1 | 列表接口必须有分页或明确上限 | 默认 `page=1,size=20,maxSize=100`；批量提取在 `items` 非空且 `hasNext=true` 时继续拉取，并设置最大页数、超时和取消 |
| NFR-PERF-04 | P1 | 关键查询路径必须有索引和迁移脚本 | 索引矩阵覆盖用户、空间、计划、判题、错题、会话、幂等表；慢查询通过 `EXPLAIN` 验证 |
| NFR-PERF-02 | P1 | SSE/WebSocket 建连、心跳、首增量、结束和取消可观测 | 埋点或日志 + 手工测试 |
| NFR-PERF-03 | P2 | 不设硬性 p95 门槛；记录 API 延迟并避免明显退化 | 指标记录与回归对比 |
| NFR-MNT-01 | P0 | `business-api` 遵守 Router→Handler→Service→Repository；`ai-service` 按 gRPC→Harness/Inference→Graph/Tool/Repository 分层 | 编译 + 静态搜索 + 评审 |
| NFR-MNT-02 | P0 | 前端采用 KMP MVI、Koin、Navigation 2；平台能力通过 `expect/actual`；客户端只通过 `business-api` 访问网络能力 | 架构审查、Reducer/ViewModel 测试 |
| NFR-MNT-03 | P1 | REST/SSE/WS 与内部 gRPC 契约单点定义或自动校验，避免双写漂移 | 契约测试 |
| NFR-MNT-04 | P0 | 所有监听端口、服务 URL、Redis 地址、模型 provider 和心跳参数从 `config/app.yaml` 读取，代码不得硬编码 | 配置解析测试 + 静态搜索 |
| NFR-MNT-05 | P1 | 公共无状态工具逻辑集中在 `business-api/internal/util`，不得反向依赖业务层 | 代码审查 + 依赖方向检查 |
| NFR-MNT-06 | P0 | `business_db` 与 `ai_db` 使用独立 MySQL 实例、账号和迁移 | 部署检查 + 连接配置检查 |
| NFR-UI-01 | P1 | UI 遵循 `10-ui-design-standard.md`，具备设计令牌、组件状态和无障碍规则 | 设计评审 + 截图基线 |
| NFR-CMP-01 | P1 | API、URL 与响应结构允许按重构需要优化，不承诺兼容旧接口 | 契约清单与前后端实现同步更新；破坏性变更记录在接口文档 |
| NFR-OBS-01 | P1 | 每个 HTTP/SSE/WS/gRPC 请求生成唯一 `requestId`，并贯穿响应、流事件、日志和错误 | 服务端生成；`ApiResponse.requestId`、SSE `meta.requestId` 与日志一致；不包含敏感信息 |
| NFR-TST-01 | P0 | P0 逻辑必须有自动测试；外部依赖使用手写 fake | CI 执行结果 |
| NFR-DEP-01 | P1 | Docker Compose 可一键启动 `business-api`、`ai-service`、`business-mysql`、`ai-mysql`、`ai-redis`；CI 可重复构建 | Docker Compose + CI 验证 |

## 7. 发布验收门槛

- `business-api` 的 `go test ./...`、`ai-service` 的测试和前端 `testDebugUnitTest` 通过。
- 所有 P0 需求的验收项有结果记录。
- 移除 `ai-service` 当前 LLM Provider 密钥后，注册、空间、计划、T2/T3 设备端侧多模态解题/可选判题、不支持设备规则兜底、背诵算法、规则推荐和周报可完成。
- 越权、无令牌、过期令牌、无激活空间四类错误路径均被验证。
- 变更涉及的 REST/SSE/WS 与内部 gRPC 文档和实际响应一致。
- 阅读器快捷 AI 及其最小只读正文上下文属于本轮 `TARGET`，必须验证浮窗交互、流式终态、取消和权限；资料导入、解析、批注与全文搜索继续为 `DEFERRED`，不作为本轮发布门槛。
- 客户端不直连 `ai-service`；`ai-service` 不直连 `business_db`；两库使用独立 MySQL 实例且无共享 schema。
- 服务代码不存在硬编码端口或上游 URL。
- UI 编码前，`10-ui-design-standard.md` 和 `WP-P0-05` 已完成评审。
- 不存在已确认范围外的接口或数据破坏性变更。

## 8. 决策状态

全部架构与业务决策已统一到 [`08-open-decisions.md`](08-open-decisions.md)：`ARCH-01`～`ARCH-09`、`OD-01`～`OD-28` 均已确认，当前没有阻塞编码的决策项。剩余内容仅为个别实现参数和 UI 细化；资料阅读中的快捷 AI 已进入本轮范围，资料朗读和多智能体分别标记为 `REJECTED`。
