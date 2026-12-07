# 知间功能设计说明书

> 文档版本：v0.3
> 状态：`DRAFT`
> 最后更新：2026-11-17
> 关联文档：`01-requirements.md`、`04-api-data-contracts.md`
> 说明：本文件描述用户可见行为、业务规则和异常路径；类名与目录设计见技术设计。

## 1. 通用业务约束

1. 登录成功后客户端获得 JWT，后续受保护请求通过 `Authorization: Bearer <JWT>` 认证。
2. 业务数据以 `userId` 为所有权边界，空间内数据同时受 `spaceId` 约束。
3. 计划、错题新增、背诵文章、推荐、周报依赖当前激活空间；无激活空间时返回明确的业务错误。
4. 日期字段使用 `yyyy-MM-dd`，时间戳使用 ISO-8601 字符串。
5. 删除业务优先使用软删除；查询默认过滤 `is_deleted = false`，用户导入阅读资料按 F13 硬删除。
6. AI 是增强能力，不是核心功能的单点依赖。
7. 所有 REST 成功响应使用 `ApiResponse` 信封；SSE 使用独立事件契约。

## 2. 功能关系

```mermaid
flowchart TB
    A["🔐 F01 认证与会话"] --> B["🗂️ F02 学习空间"]
    B --> C["🗓️ F04 学习计划"]
    B --> D["📷 F05 拍照解题/判题"]
    B --> E["🎙️ F06 背诵检查"]
    D --> F["📕 F07 错题本"]
    E --> F
    F --> G["🎯 F08 知识点与推荐"]
    G --> D
    F --> H["🤖 F09 AI 助学团"]
    C --> H
    D --> I["📊 F10 周报"]
    E --> I
    B --> J["🧩 F03 空间配置"]
    J --> C
    J --> D
    J --> E
    K["📡 F11 SSE"] --> D
    K --> E
    K --> H
    L["📱 F12 客户端骨架"] --> A
    L --> B
    L --> H
    B --> M["📚 F13 资料阅读"]
    M --> H
```

## 3. F01 认证与会话

| 项目 | 设计 |
|---|---|
| 入口 | 登录页、注册页、个人页、受限功能拦截 |
| 核心动作 | 注册、登录、刷新令牌、注销当前设备/全部设备、读取当前用户、更新资料与密码 |
| 关键数据 | `users`、access JWT、可轮换 refresh token |
| 绑定规则 | 用户名唯一；密码 BCrypt；access token 15 分钟，refresh token 30 天并轮换；每个用户有独立不可变 `publicId` |
| 目标变化 | 前端保存令牌而非明文账号密码；业务接口从令牌取身份 |

### 流程

1. 游客进入应用，可浏览非受限内容。
2. 触发计划、助学团、拍照、背诵、错题本等受限入口时，记录待执行动作并展示登录页。
3. 注册或登录成功后获取用户信息与令牌，执行待处理动作。
4. 后续请求携带 access token；access token 过期时客户端单飞（single-flight）刷新并轮换 refresh token。并发刷新只有一次成功，旧 refresh token 重放会撤销整个设备 family；refresh 失效时返回 401，客户端清理会话并重新登录。
5. 修改密码必须验证当前密码；成功后撤销全部 refresh token，其他设备需重新登录；修改用户名必须检查唯一性。
6. 用户对外展示和日志引用使用 `publicId`，内部主键继续使用数据库 ID。

### 异常

- 用户名或密码错误：401，提示不区分“用户不存在”和“密码错误”。
- access token 缺失、无效或过期：401；refresh token 失效、已轮换或重放：401/4011。
- 访问他人资料：401/403，禁止静默覆盖。
- 用户名冲突：400。

### 验收关注点

- 重启应用后可恢复登录，且本地不保存明文密码。
- access 过期时只刷新一次，refresh 轮换后旧 token 立即失效。
- 注销当前设备或全部设备后，对应 refresh token 无法继续使用。
- 修改密码后全部 refresh token 被撤销，旧 access token 在短 TTL 内失效。
- `publicId` 在改名、改密码和注销后保持稳定。

## 4. F02 学习空间与模板

| 项目 | 设计 |
|---|---|
| 入口 | “学习空间”Tab、空间创建/编辑/删除、模板选择 |
| 核心动作 | 列表、当前空间、创建、更新、软删除、激活、移除倒计时 |
| 模板 | 服务端教育模板目录：考试、课程、语言、职业认证、技能、兴趣；首批内置模板名称使用中文：`考研`、`四六级`、`自定义` |
| 状态 | 同一用户最多一个 `is_active = true` |
| 默认行为 | 创建后默认激活；模板决定默认主/副功能 |

### 业务规则

- `templateType` 无法识别时按空间名称推断；仍无法识别则回退 `自定义`。
- 删除空间不物理删除数据；默认列表不展示已删除空间。
- 激活空间会取消原激活空间，不影响原空间历史数据。
- 激活请求必须携带 `Idempotency-Key`；相同用户、相同 key、相同请求只执行一次，重复请求返回首次结果。
- 移除倒计时等同清空考试日期。
- 空间名称为空时，使用模板默认名称。

### 验收关注点

- 快速连续激活两个空间后，数据库只有一个激活空间。
- 使用相同幂等键重复激活只生效一次；相同 key 搭配不同请求返回冲突。
- 删除当前空间后，系统明确提示用户选择或创建新空间。
- 考试、课程、语言、职业认证、技能和兴趣模板可配置不同默认功能。
- 新增模板由服务端配置，客户端无需发布新版本。

## 5. F03 空间配置与功能插槽

### 5.1 工作区配置

- 主功能由 preset 决定，用户不可任意删除。
- 副功能使用白名单，最多保存 24 项。
- 保存前执行 `trim`、别名映射、白名单过滤和去重。
- 旧功能码通过兼容映射迁移，例如 `voice_recognition → wrongbook_quick`。
- 读取时若没有配置，返回 preset 默认副功能。

### 5.2 小功能临时迁移与持久化

- 本轮不重做小功能平台，先临时沿用现有设计流程、通用接口和 JSON 持久化方式。
- 保留 `(userId, spaceId, featureCode)` 作用域和现有 featureCode 兼容映射。
- 通用接口继续支持读取、保存和删除；已有专用路由原样迁移，不新增功能抽象。
- 只修正 JWT 身份、空间归属、幂等和契约一致性；不新增功能专属领域模型。
- 小功能主要用于保留现有体验，优先级降为 P2，不作为本轮核心重构范围。

### 5.3 精选资料

- 优先读取当前空间启用内容。
- 当前空间无内容时，可回退到同用户、同 preset 且有内容的另一空间。
- `自定义` 空间不允许跨空间回退。
- 结果按 `sortOrder` 和更新时间稳定排序。

## 6. F04 学习计划

| 项目 | 设计 |
|---|---|
| 入口 | 学习空间主页、计划列表、周视图 |
| 核心动作 | 按周查询、创建、增量更新、删除 |
| 数据 | `study_plans` |
| 状态 | `PENDING` 等状态字符串；本轮保持现有值 |
| 来源 | `MANUAL`、`AI` 等字符串；本轮保持现有值 |

### 规则

- 周查询参数为 `userId`、可选 `weekStart`；返回 `weekStart`、`weekEnd`、`tasks` 对象。
- 未传 `weekStart` 时以服务当天为起点，查询 7 天范围。
- 创建计划必须存在激活空间，并自动写入该 `spaceId`。
- PATCH 只更新传入字段；空字段不代表清空。
- 删除按 `userId + planPublicId` 校验归属。
- AI 助学团发起计划创建时，先生成安全 preview 并进入 `WAITING_APPROVAL`；手机 UI 结构化批准后，由 `business-api` 使用同一业务规则写入，不得绕过空间校验。

### 验收关注点

- 周视图不会因返回裸数组而解析失败。
- 跨用户删除计划失败。
- 开始日期晚于结束日期时返回 400；日期范围最长 30 天，空日期和非法格式同样返回 400。

## 7. F05 拍照解题与可选判题

### 7.1 单步解题与可选第二步

拍照流程支持两种完成方式，不强制两步：

1. 用户拍摄题目图片。
2. `business-api` 将题目图片直接交给 `ai-service` 的 `PhotoSolve`；`ai-service` 内部完成 OCR → AI 求解，不把中间 OCR 文本回传 `business-api`。
3. 只完成题目阶段时，返回解题结果、解析和知识点，并保存 `mode=SOLVE` 记录。
4. 若用户在同一短生命周期会话内追加手写解答图片，则进入可选判题流程。
5. 判题阶段识别用户解答并与临时参考解比较，返回对错、分数、错误类型和解析，复用同一 `problemRecordId` 并把它更新为 `mode=JUDGE`。
6. AI 推导的参考答案只保存在临时会话中，不持久化为标准答案。

```mermaid
sequenceDiagram
    participant U as 用户
    participant C as Client
    participant B as Go Business API
    participant A as ai-service PhotoSolve / PhotoJudge
    U->>C: 拍摄题目
    C->>B: POST /analyze/photo/question
    B->>A: gRPC PhotoSolve(题目图片或客户端OCR文本)
    A->>A: OCR → AI 求解（内部串联）
    A-->>B: 最终题目文本 + 解题结果 + judgeSessionId
    B-->>C: 解题结果 + 可选 judgeSessionId
    opt 用户追加解答
        U->>C: 拍摄解答
        C->>B: POST /analyze/photo/answer
        B->>A: gRPC PhotoJudge(judgeSessionId + 解答图片或客户端OCR文本)
        A->>A: OCR → 与临时参考解比较（内部串联）
        A-->>B: 对错/分数/错因/解析
        B-->>C: 判题结果
    end
```

### 7.2 解题/判题会话

- 拍照解题/可选判题的业务 API、任务状态、结果校验和持久化由 `business-api` 负责；`ai-service` 的 PhotoSolve/PhotoJudge 内部串联 OCR 和 AI 模型，不向 business 回传中间 OCR 文本。
- 客户端的端侧 OCR 结果可以作为 `questionText` 直接随图片请求传给 `ai-service`，不再由 business 二次解析。
- 题目阶段完成后立即保存 `mode=SOLVE` 的 `problem_records`，即使后续不提交解答也算一次完整操作。
- 题目阶段返回可选 `judgeSessionId`；临时参考解保存在 `ai-redis` 的 `judge:{judgeSessionId}`，TTL 30 分钟，只有用户追加解答时才读取。
- 判题会话状态固定为 `SOLVING → SOLVED → JUDGING → COMPLETED`；只解题时 `problem_records` 已完成，但判题会话保持 `SOLVED` 直到 TTL 到期或用户追加解答。`SOLVING/SOLVED/JUDGING → FAILED` 表示处理失败，`SOLVING/SOLVED/JUDGING → EXPIRED` 表示 TTL 到期。不得在题目流结束时直接把判题会话标记为 `COMPLETED`，否则无法支持可选第二步。
- AI 推导的参考解默认保留 30 分钟；判题完成或会话过期后立即清理，不写入长期标准答案字段。
- `problem_records` 使用 `mode=SOLVE/JUDGE`；`SOLVE` 的 `isCorrect` 可为空，追加判题时复用同一 `problemRecordId` 更新为 `JUDGE`，不新增重复记录。
- 原始图片按保留策略清理；不会因为会话过期而删除已完成的 `SOLVE` 记录。PhotoSolve 的幂等快照只保存恢复元数据，不保存临时参考答案；同一幂等键重放时从 `ai-redis` 恢复，RULE 结果按题目确定性重算。参考解过期时返回 `4094` 并提示重新拍题。

### 7.3 流式反馈

题目阶段由 `ai-service` 内部串联 OCR 和 AI 求解，`business-api` 把阶段事件转换为 SSE；中间 OCR 结果不回传 business。`final` 只能在 `business-api` 完成结果校验和 `problem_records` 持久化后发送，随后发送唯一的 `done`；持久化失败时发送 `error`，不得发送 `final`。用户选择追加解答时，`business-api` 复用 `judgeSessionId`，再由 `ai-service` 的 PhotoJudge 内部串联 OCR 和比较。会话超时后只保留已完成的 `SOLVE` 结果，后续解答需重新开始。

### 7.4 降级

- 服务端 `ai-service` 失败：按设备能力尝试 OD-03 定义的端侧多模态模型。
- 端侧模型不可用、失败或置信度不足：使用规则引擎做有限判断。
- OCR 失败：提示重拍或裁剪，不进入 AI 求解。
- 单步求解成功但服务端/端侧结果置信度不足：返回明确标记的低置信度结果或建议重拍。
- 可选判题阶段超时：保留 `SOLVE` 记录，提示重新拍摄题目或解答。
- 任何降级结果都要标记来源，不能伪装成服务端 AI 结果。

### 7.5 验收关注点

- 只拍题目即可得到完整解题结果，并生成 `mode=SOLVE` 记录。
- 追加解答后可以使用同一会话和同一 `problemRecordId` 完成判题并更新为 `mode=JUDGE`。
- 不传标准答案也能完成解题和可选判题。
- 判题阶段只能使用当前用户、当前会话的题目数据。
- 完成或过期后 AI 参考解被清理，不能从判题记录读取标准答案。
- 用户取消第二步不会删除已完成的 `SOLVE` 记录。
- 图片格式错误、题目 OCR 失败、解答 OCR 失败和会话过期均有可操作提示。

## 8. F06 背诵检查

### 8.1 文本规范化与比对

不再只使用 LCS 逐字比较。ASR 可能漏字、加标点、同音误识别，处理流程改为：

1. 去掉标点、空白、语气词和填充词，统一全角/半角和数字格式。
2. 统一简繁体和常见同音字候选，保留 ASR 置信度。
3. 使用拼音/音素感知的加权编辑距离或序列对齐，对低置信度字符降低误判惩罚。
4. LCS 只作为一个辅助信号，不单独决定最终准确率。
5. 当 `85 <= accuracy < 95` 时调用 AI 做语义/朗读完整性复核；AI 不可用或超时回退确定性算法，AI 不得覆盖准确率分数。

- 规范化、对齐、基础评分和 90% 阈值判定由 `business-api` 执行；`ai-service` 的 `ReciteReview` 只处理 `85 <= accuracy < 95` 的语义复核，不覆盖 `business-api` 的确定性分数。建议来源固定为 `RULE`、`SERVER_AI` 或 `HYBRID`。

结果至少包含：准确率、缺失词、错误词、低置信度词、比对算法版本、建议和 `suggestionSource`。准确率低于 90% 标记为低准确率。

### 8.2 建议与用户确认

- 同步接口返回完整建议。
- 背诵音频结束后返回 `reciteSessionId`，客户端通过 SSE 获取最终比对和建议片段，字段名为 `suggestion`。
- 低准确率只生成“加入错题本/生成推荐”的候选建议，不自动写入错题本。
- 用户点击确认后，才调用错题写入和推荐生成接口；取消后不产生错题记录。
- 响应保留原始准确率和建议来源。

### 8.3 背诵文章与资料联动

- 用户可创建、更新、删除自定义文章。
- 新建文章要求激活空间；更新和删除按用户归属校验。
- 资料阅读上线后，可从官方资料或用户导入资料中选择章节/选中文本创建背诵文章；资料阅读当前为 `DEFERRED`，联动功能同步延期。
- 背诵文章保存可空的 `sourceMaterialId` 和 `sourceSectionId`，不复制资料正文作为第二份长期存储。

## 9. F07 错题本

| 来源 | 写入方式 | 关键字段 |
|---|---|---|
| 拍照解题/判题 | 用户确认后加入 | 题干、用户解答、知识点、来源记录 |
| 背诵低分 | 用户确认后加入 | 原文/缺失内容、来源记录、错误次数 |
| 手工新增 | 用户主动创建 | 题干、答案、知识点、优先级 |

### 规则

- 优先级限制在 1–5，5 为最高、默认 3。
- 知识点为空时使用“未分类”。
- 更新只修改知识点和优先级，不保留“笔记”字段。
- 对外使用 `wrongBookPublicId`：用户 ID 和错题 ID 各固定 4 位，按数字倒序后拼接，例如 `userId=12, itemId=13 → 0021_0031`。
- 当前 4 位分段只覆盖 `0..9999`；超出范围时拒绝生成并提示迁移到更宽的分段。
- 数据库内部仍使用 `(user_id, item_id)` 复合唯一约束；`wrongBookPublicId` 是稳定的对外业务标识，不作为物理主键。
- 删除必须按 JWT 用户和 `wrongBookPublicId` 双重校验。
- 同源重复错题应合并并累加 `errorCount`，不得无限产生重复卡片。
- OCR 纠错只处理 OCR 来源的题目：端侧模型优先提出纠错，置信度 `>= 0.90` 且只涉及错别字、标点或确定性格式规范化时直接保存；数字、运算符和公式结构不得由模型自由修改。原文本、纠错文本、来源和置信度必须保留，并支持撤销。端侧超时或失败时改走 `business-api` 调用的服务端 Harness 快速纠错路径；两条路径都失败时保留原文。题目区域显示局部处理中动画，不使用全屏 Loading，页面退出时取消请求。

## 10. F08 知识点与推荐

- 知识点来自用户错题标签的去重集合；生成答案时同时生成一组 `knowledgeTags`。
- 生成请求可指定标签与数量，单次最多 5 条。
- 优先调用 AI 生成结构化题目；失败或未配置时使用规则模板。
- 推荐包含题干、答案、`knowledgeTags`、理由和优先级；标签与答案由同一次 AI 调用生成，并做非空、去重和数量限制。
- 推荐生成是写操作：用户明确要求后，由 AI 生成并校验题目，再由 `business-api` 在同一事务中幂等写入推荐列表。前端在请求返回前禁用生成按钮；同一 `Idempotency-Key` 只产生一组，用户主动“再生成一组”才创建新 key。
- 每个空间最多保留 50 条。超出时先清理低优先级记录；同优先级先清理最早生成记录，再以 ID 稳定排序。
- 独立推荐功能与 `recommendation_generate` 工具共用同一个生成器，不嵌套调用另一次完整 Agent Run。`recommendation_generate` 是写工具，只能在用户明确要求时调用。
- 删除推荐按用户归属校验。

## 11. F09 AI 助学团

### 11.1 输入与上下文

- 输入：用户、当前空间、消息、可选请求历史、场景。
- 服务端读取最近历史并持久化新消息。
- 空间人设（名称、头像、描述）注入 Prompt。

### 11.2 工具与动作

- 查询型工具：`plan_query`、`wrongbook_query`、`report_query`，结果注入模型上下文。
- 模型可见计划工具：`plan_query`、`plan_generate`、`plan_update`、`plan_delete_preview`。`plan_create` 与 `plan_delete_confirm` 是 `business-api` 的内部执行能力，不注册给模型。
- 其他工具：`target_date_update`、`recite_article_create`、`recommendation_generate`。
- `plan_generate` 生成草稿并进入 `WAITING_APPROVAL`，内部保存冻结动作和 `payload_hash`，只向模型返回 `approvalRequired=true` 与安全 preview。手机 UI 对 `conversationId + runId` 提交结构化批准后，`business-api` 才执行内部 `plan_create`。`plan_delete_preview` 同理，删除确认不得由模型完成。`recommendation_generate` 是写工具，只在用户明确要求时生成并保存，与独立推荐功能共用生成器。
- 计划工具是助手的空间管理能力，不是独立 AI 页面；日期范围由用户明确指定或助手追问，最大 30 天。新增、修改、删除均复用学习计划业务服务，删除必须 preview + structured approval。
- 变更型工具应返回确定性回复，避免再次调用 LLM。
- 写入动作成功后才展示成功文案；失败必须返回可操作提示。

### 11.3 LangGraph 单 Agent Harness

本轮不再实现 Solver/Reviewer/Coach 多智能体。Python `ai-service` 使用 LangChain + LangGraph 作为 Agent runtime，由 Harness 统一管理。客户端只访问 Go `business-api`，由 Business API 通过内部 gRPC 调用 AI Service：

- 会话隔离、消息历史和自动标题。
- 上下文装配、历史摘要和 token 预算。
- 工具注册、schema 校验、权限、幂等和确认策略。
- 模型调用、重试、取消、流式事件和持久化。
- `requestId`、`runId`、`conversationId` 观测链路。
- `ai-service` 需要业务数据或写操作时，通过 BusinessTool gRPC 回调 `business-api`；不直接连接 `business_db`。

完整设计见 [`07-langchain-harness-workflow.md`](07-langchain-harness-workflow.md)。

### 11.4 Run 等待与审批状态机

- 会话状态是派生值：`IDLE`、`RUNNING`、`WAITING_INPUT`、`WAITING_APPROVAL`、`RECOVERABLE`、`RECOVERING`；权威状态在 `assistant_runs.status`。
- Run 状态：`RUNNING`、`WAITING_INPUT`、`WAITING_APPROVAL`、`INTERRUPTED`、`RECOVERING`、`COMPLETED`、`CANCELLED`、`FAILED`、`EXPIRED`。
- `WAITING_INPUT`：保存检查点并返回 `input_required(kind=INPUT)`；下一次普通消息复用同一 Run。
- `WAITING_APPROVAL`：冻结工具参数、资源归属和参数哈希；普通聊天文本不能批准，只能调用 `POST /api/assistant/conversations/{conversationId}/runs/{runId}/approval`，提交 `decision + sequenceNo`，其中 decision 为 `APPROVE` 或 `REJECT`。
- 同一会话只允许一个 active Run；`RUNNING/RECOVERING` 时并发消息返回 `4093`；`INTERRUPTED` 由下一条消息触发恢复。
- 恢复或审批时重新签发 Run Lease 并递增 `leaseGeneration`；旧 generation 必须拒绝。

### 11.5 流式契约

- 对外传输：客户端通过 `business-api` 的 SSE 接收事件；内部传输：`business-api` 通过 gRPC server-streaming 接收 `HarnessEvent`。
- 事件顺序：`start → stage* → (tool_call → tool_result)* → delta* → (final → done | input_required | error | cancelled)`；最终结构放在 `final.result`，`final` 不是终态。
- `input_required` 是当前 SSE 的终态，但不是 Run 终态；下一次消息或结构化审批从同一 `runId` 的检查点继续。
- 工具失败可返回模型一次以修正参数；破坏性写入不得自动重试。
- 用户取消后停止模型和工具，不伪造完成；已完成的用户消息和状态迁移必须保留审计。

## 12. F10 周报

- 统计范围为近 7 天，限定当前激活空间。
- 汇总项：做题数、正确数、背诵数、平均准确率。
- 每日项：日期、做题数、正确数、背诵数、平均准确率。
- 当前为实时聚合；只有确认需要历史快照时才写入 `study_reports`。
- 周报解读使用单独的 `POST /api/reports/weekly/interpret/stream` SSE 接口：`business-api` 先计算统计值，再调用 `ai-service` 的 Harness 解读工作流；该工作流不注册工具、不重新查询数据库，只接收聚合数据并生成解释与建议。
- 无记录时返回 0 值，不返回空对象或 404。

## 13. F11 SSE、WebSocket 与内部 gRPC

| 事件 | 用途 | 必需字段 |
|---|---|---|
| `meta` | 建立上下文 | `event`、`requestId`、`seq`、`timestamp`、`module` |
| `progress` | 阶段进度 | `event`、`requestId`、`seq`、`timestamp`、`stage`、`message`、`percent` |
| `delta` | 增量文本 | `event`、`requestId`、`seq`、`timestamp`、`field`、`delta` |
| `error` | 可恢复/终止错误 | `event`、`requestId`、`seq`、`timestamp`、`message`、`error.code` |
| `final` | 结构化最终结果 | `event`、`requestId`、`seq`、`timestamp`、`result` |
| `done` | 正常结束 | `event`、`requestId`、`seq`、`timestamp` |
| `heartbeat` | SSE 连接保活 | `event`、`requestId`、`seq`、`timestamp` |
| `cancelled` | 用户取消或连接关闭 | `event`、`requestId`、`seq`、`timestamp` |
| `input_required` | Assistant 等待用户输入或审批；终止当前 SSE，但 Run 未终止 | `event`、`requestId`、`runId`、`stateVersion`、`seq`、`timestamp`、`result.kind`、`result.prompt`、`result.expiresAt`；APPROVAL 追加 preview、sequenceNo、actions |


规则：

- `data` 必须单行 JSON；换行压平。
- photo SSE 使用 `meta → progress → delta* → final → done`。
- recite WebSocket 发送音频和 ASR 部分结果；音频结束后客户端通过 SSE 接收 `meta → progress → delta* → final → done/error/cancelled`。
- assistant SSE 使用 `start → stage* → (tool_call → tool_result)* → delta* → (final → done | input_required | error | cancelled)`；`input_required` 后下一次请求恢复同一 Run。

- SSE 每 15 秒发送 `heartbeat`，45 秒无事件客户端重连；WebSocket 使用 25 秒 Ping/Pong，45 秒无 Pong 关闭。
- 任何事件名或最终载荷变化必须同步后端、前端事件映射器、状态机和文档；客户端 SSE 解析使用 Ktor 标准插件，不手写线协议。
- 客户端取消、服务端断开、异常结束都必须进入明确终态。

## 14. F12 客户端骨架

- 底部一级导航保持：主页、学习空间、AI 助学团、我，但由 Navigation 2 的 `NavHost` 和 `RootScaffold` 管理。
- 学习页子路由由 Navigation 2 管理；不再维护手写 `AppRootStateHolder`。
- 每个功能采用 KMP MVI；Assistant、普通业务和流式接口全部通过 `business-api`，客户端不引入 gRPC：
  - `Screen` 只渲染 `UiState` 并发送 `UiIntent`。
  - `ViewModel` 接收 Intent，调用 UseCase，更新 `StateFlow<UiState>`。
  - `UiEffect` 处理导航、提示、权限请求等一次性事件。
  - Reducer 保持纯函数，便于 `commonTest` 测试。
- Koin 注入 HttpClient、Repository、UseCase 和 ViewModel；页面不手工 new 依赖。
- `commonMain` 放共享业务、MVI 状态和 UI；`androidMain`/`iosMain` 只放平台实现。
- SSE/WebSocket 生命周期由网络层和 ViewModel 管理；页面退出时取消请求并关闭连接。
- 未登录访问受限路由时由导航层拦截，登录成功后恢复原目标路由。
- 平台能力继续通过 `expect/actual`：会话、设置、相机、麦克风、相册、文件导入、头像。
- 前端分层和迁移顺序见 `03-technical-design.md` 第 7 节。

## 15. F13 资料阅读

> 设计状态：最小只读正文上下文和快捷 AI 浮窗为 `TARGET`；资料导入、解析、批注和全文搜索继续为 `DEFERRED`。

| 项目 | 设计 |
|---|---|
| 资料入口 | 服务端官方资料库、用户导入资料、阅读器、资料内 AI 问答 |
| 来源 | `OFFICIAL`（官方/运营提供，只读）与 `USER_IMPORT`（用户导入，可删除） |
| 支持格式 | 文字型 PDF、DOCX、TXT、Markdown、EPUB；不接受图片、纯扫描 PDF 或 OCR 结果 |
| 核心动作 | 选择/导入、解析、列表、打开、阅读、进度、书签、高亮、快捷 AI 问答、删除 |
| 数据 | `reading_materials`、`reading_sections`、`reading_progress`、`reading_annotations` |
| 权限 | 按 `userId + spaceId` 隔离；官方资料可共享，用户导入资料不可跨用户读取 |
| 与精选资料区别 | 精选资料是空间内容推荐；资料阅读同时支持官方资料和用户个人导入材料 |

### 15.1 导入与解析

```mermaid
sequenceDiagram
    participant U as 用户
    participant C as Client
    participant B as Go Business API
    participant P as ai-service Text Parser
    participant DB as MySQL
    U->>C: 选择官方资料或上传文字文件
    C->>B: 创建导入任务
    B->>DB: 创建 UPLOADED 记录
    B->>P: gRPC 解析章节和正文
    P-->>B: 章节、页码、文本、状态
    C->>B: 轮询或订阅解析状态
    B-->>C: READY / FAILED + 可读内容
```

状态：`UPLOADED → PARSING → READY`，失败为 `FAILED`。扫描件和图片资料直接返回“不支持”，不进入 OCR。

### 15.2 阅读与批注

- 阅读器支持目录、页码/章节跳转、滚动或分页模式。
- 服务端保存阅读进度、书签和高亮，作为跨设备权威数据源。
- 客户端只缓存最后阅读位置和少量阅读设置；单值进度不需要 Room，使用 DataStore/轻量本地存储即可。
- 书签和高亮使用稳定的页码/章节与文本锚点。
- 用户可对选中文本执行解释、总结、翻译和提问。
- AI 回答必须引用当前资料的页码或章节；资料外知识需明确标注。
- 全文搜索属于 P2；朗读/TTS 本轮不做。

### 15.3 快捷 AI 入口

目标：用户不离开阅读器即可完成轻量问答，不强制跳转到 AI 助学团页面。

入口设计：

- 无选中文字时：阅读器右下角悬浮 AI 按钮。
- 选中文字时：在当前选区附近显示轻量操作条，提供“加入对话”和“侧窗提问”，交互参考 Codex 的选区浮层。
- 点击“侧窗提问”后打开右侧或底部的小型浮窗，不切换路由；浮窗可最小化、关闭和重新展开。
- 浮窗提供快捷动作：解释、总结、翻译、提取知识点、生成背诵片段。
- 用户可在同一浮窗继续追问；首次请求返回 `quickSessionId`，临时上下文在 `ai-redis` 保存 15 分钟。默认不创建完整 Assistant 会话，用户可主动“保存为对话”后再进入会话列表。

上下文与交互：

- 默认只发送选中的文字、当前资料标题、页码/章节、前后各一段邻接文本和用户问题。
- 本轮不加载全文；需要长文总结时只展开当前章节，并受 token 预算限制。
- 回复在浮窗内 SSE 流式展示，并引用资料页码或章节。
- 支持取消、关闭、重试和复制；关闭浮窗时取消当前请求，但不打断已保存的阅读进度；TTL 内重新打开可继续追问。
- 浮窗状态必须覆盖 `Hidden`、`SelectionToolbar`、`PanelOpening`、`Connecting`、`Streaming`、`Completed`、`Cancelled`、`Error`、`Minimized`。
- 浮窗展示局部加载动画，不允许全屏遮罩阻塞阅读。
- AI 不可用时显示错误和重试入口，不阻塞阅读。
- 快捷问答不能读取其他用户资料或当前资料之外的私有内容。

### 15.4 业务规则

- 只接受文字型资料；加密 PDF、损坏文件、超大文件和不支持格式返回明确错误。
- 官方资料由服务端维护，用户不能修改；用户导入资料由所属用户管理。
- 删除用户导入资料采用硬删除：同一事务内删除章节、进度、书签、高亮和资料关联，并异步清理原文件。
- 官方资料由运营下线，不触发用户侧硬删除。
- 同一用户重复上传同一文件时，可按文件哈希提示复用已有资料。
- 重新解析或替换资料时保留版本号，避免旧批注错位。
- AI 只能读取当前资料的允许内容，不把其他资料或其他用户内容注入上下文。
- 资料导入、解析、批注和全文搜索在详细设计冻结前不进入编码；快捷 AI 浮窗和最小只读正文上下文按本轮 TARGET 实现。

### 15.5 验收关注点

- 能从官方资料库选择资料，或导入文字型 PDF、DOCX、TXT、Markdown、EPUB。
- 图片和纯扫描 PDF 被明确拒绝。
- 阅读进度、书签和高亮重启后存在，并能跨设备同步。
- 选中文本的 AI 问答只引用当前资料，并给出来源位置。
- 阅读器快捷 AI 入口不跳转页面；选中文字可打开侧窗浮层，浮层内可完成一次问答、追问、取消和关闭。
- 用户 A 无法访问用户 B 的导入资料、进度或批注。
- 用户删除导入资料后，章节、进度、批注和原文件均被清理。

## 16. 功能验收清单

- 主链路可在无 AI 密钥时完成核心学习流程。
- 同步与流式接口返回的业务结果一致。
- 权限、软删除、激活空间、分页上限在服务端强制执行。
- 用户可见错误为业务文案，不包含 SQL、堆栈或密钥。
- 每个 P0 功能至少覆盖一条正常路径和一条失败路径。
