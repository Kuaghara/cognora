# Cognora Go 后端编码规范（`business-api`）

> 状态：**已定稿（从第 1 行重写代码起零白名单全量启用）**  
> 模块路径：`github.com/Kuaghara/cognora/business-api`

---

## 一、标准目录结构与依赖方向

### 1.1 标准目录与职责归属

```text
business-api/
├── cmd/
│   ├── business-api/main.go        # 进程入口：读配置、建 slog、调 composition、信号优雅停服
│   └── archcheck/                  # 轻量 AST 静态检查（文件行数、词数上限、导包与 SQL 禁令）
└── internal/
    ├── config/                     # 【配置底座】唯一允许读 app.yaml 与 os.Getenv 的包
    ├── apperr/                     # 【错误底座】全站统一契约码、通用哨兵与 *apperr.Error
    ├── cognorautil/                # 【纯工具底座】零业务/存储依赖：时间、前缀 ID、分页、拼音、IsDuplicateKey
    │   └── task_group.go           #   通用安全协程组 TaskGroup（WaitGroup + defer recover + slog）
    ├── database/                   # 【MySQL 底座】open.go 连接池、migrate.go 嵌入式迁移
    │   └── tx.go                   #   DB.Conn(ctx) 与 DB.InTx(ctx, fn) 单库事务透传器
    ├── redis/                      # 【Redis 底座】唯一持有 go-redis 客户端，封装 6 类 TTL 场景与 Lua 脚本
    ├── security/                   # 【安全底座】JWT 签发校验、BCrypt、mTLS 证书加载与内部委托令牌
    ├── ai/                         # 【gRPC 客户端底座】调 ai-service 的单一 gRPC 连接与错误映射
    ├── transport/
    │   ├── http/                   # 【HTTP 接入底座】chi/v5、Context、api.handle、writeErr、SSEWriter、WS
    │   └── grpc/                   # 【gRPC 接入底座】3 条全局拦截器 + BusinessToolService 三步入口
    ├── composition/                # 【启动装配层】只在启动期组装依赖，不参与请求期逻辑
    │
    └── <业务领域包>                # 基础域：user、space；功能域：auth、plan、photo、recite、wrongbook、
        │                           # recommendation、report、reading；聚合域：assistant、tool
        └── assistant/              # 仅助学团独占 run_stream.go（内存续传）与 run_manager.go（后台托管）
```

### 1.2 纵向与横向依赖边界

```text
HTTP / gRPC 接入层 (internal/transport)
        │
        ▼
业务服务层 (internal/<domain>/service*.go)  ──▶  AI 客户端层 (internal/ai)
        │                                  └──▶  Redis 缓存与限流层 (internal/redis)
        ▼
数据存储层 (internal/<domain>/mysql_*.go)  ──▶  单库 MySQL `cognora`
```

- **纵向单向依赖**：接入层禁止写 SQL 或导入 `database/sql`/`sqlx`；业务服务层与存储层禁止导入 `net/http`、`google.golang.org/grpc`、`internal/transport` 与 `api/proto/gen/go`；`internal/ai` 禁止导入数据库或 `internal/transport`；`internal/cognorautil` 与 `internal/apperr` 禁止反向依赖任何其他 `internal/*` 包。
- **横向包隔离**：基础域（`user`、`space`）可被单向依赖；**平级功能域（`plan`、`photo`、`recite`、`wrongbook`、`recommendation`、`report`、`reading`）之间严禁互相导入**；跨业务编排只允许放在 `internal/assistant` 与 `internal/tool` 两个聚合包中。

---

## 二、HTTP 接入层、超时分层与日志规范

1. **路由选型（`github.com/go-chi/chi/v5`）**：
   - `api_router.go` 挂载全局中间件（`requestID`、panic 恢复、`slog` 访问日志），按是否需登录分组，调用各模块 `mountXxxRoutes(r chi.Router)`；各模块路由放在各自 `api_<模块>.go` 顶部，普通写接口用 `r.With(a.dedup)` 挂载 Redis 防重。
   - 基础 Bearer JWT 鉴权放路由分组中间件；资源/空间归属鉴权留在 `Service` 内部。
2. **统一 `Context` 与 `handle` 三步固定模板**：
   - `Context` 包装 `http.ResponseWriter` 和 `*http.Request`，提供 `Ctx()`、`UserID()`、`Param()`、`Bind(&req)`、`OK(data)`、`WriteProblem(...)`。
   - 所有业务 Handler 统一签名 `func (a *API) handleXxx(c *Context) error`，内部严格只做三步：
     1. **鉴权与收参**：`c.UserID()` + `c.Bind(&req)`（`Bind` 自动套 `1 MB` `http.MaxBytesReader`、`DisallowUnknownFields()` 与 `Validator` 校验；图片上传路由显式套 `5 MB` 上限）；
     2. **调公开逻辑**：调用 `Service` 首字母大写方法，不写错误分支判断，直接 `if err != nil { return err }`；
     3. **返回响应**：`return c.OK(dto)`。
   - 外层 `api.handle(fn)` 统一捕获 `err` 并交给唯一的 `writeErr`（约 15 行）输出 JSON 信封。超大 DTO 与映射拆入同目录 `dto_<模块>.go`。
3. **HTTP 超时分层与 SSE 防断流**：
   - `http.Server` 必设 `ReadHeaderTimeout: 5s` 与 `IdleTimeout: 60s`，**严禁设置全局短 `WriteTimeout`**（否则会把超过 30s 的正常 SSE 对话流掐断）。
   - 普通 REST 路由走路由组超时中间件；SSE 帧输出统一使用 `internal/transport/http/sse.go` 的 `SSEWriter`，内部通过 `http.NewResponseController(w)` 设 **`10s` 单次写帧死线（`SetWriteDeadline`）** 与 `Flush()`，标准输出 `id: <seq>\nevent: <type>\ndata: <json>\n\n`（心跳间隔从配置读取）。
   - 开始推流或 WS 握手升级**之前**出错直接 `return err`；一旦开始推流或升级成功，后续错误只能在流内发 `event: error` 或 WS 错误帧并记 `slog`，禁止再写 HTTP 错误响应。
4. **配置唯一入口与结构化日志（`slog`）**：
   - 全仓只有 `internal/config`（及 `*_test.go`）允许调用 `os.Getenv` / `os.LookupEnv`，启动期一次性校验签名密钥长度（`>= 32` 字节）；其他包只消费强类型 `Config`。
   - 全仓统一使用 `main.go` 初始化的标准输出 JSON `*slog.Logger`，禁止 `log.Print*` 与 `fmt.Print*`。`Service` 与 `Repository` 用 `fmt.Errorf("...: %w", err)` 上抛上下文，避免同错多打；仅后台协程（`TaskGroup` / `RunManager`）、SSE 内部或非致命降级告警直接使用 `logger`。

---

## 三、gRPC 双端完整规范（服务端 + 客户端）

1. **双端消息大小上限显式对齐 `12 MB`**：
   - Go 与 Python 双端必须显式配置 `12 MB`（`12 << 20`）收发上限（`MaxRecvMsgSize` / `MaxSendMsgSize` 与 `MaxCallRecvMsgSize` / `MaxCallSendMsgSize`），防止 `5 MB` 题图与 `10 MB` 音频撞破 gRPC 默认 `4 MB` 硬上限。
2. **gRPC 服务端（`internal/transport/grpc/`，与 HTTP 对称）**：
   - `server.go` 通过 `grpc.ChainUnaryInterceptor` 串联 `recoverUnary(logger)`、`logUnary(logger)` 与内部认证拦截器（mTLS peer 校验 + 委托 JWT 校验）。
   - `ExecuteBusinessTool` 严格三步：校验必填入参转内部命令 → 调 `internal/tool` `*Service` → 转 protobuf 响应或映射 `status.Error`。底层与鉴权失败返 `status.Error`；业务规则拒绝在响应体填 `IsError=true` 与 `ErrorCode` 并返 `nil` error。
3. **gRPC 客户端（`internal/ai/`）五条铁律**：
   - **单一连接复用 & 严禁静默明文**：全进程只建一个 `grpc.NewClient` 连接并在停服时 `Close()`；未传 `credentials.TransportCredentials` 时必须返回错误，严禁静默降级为 `insecure.NewCredentials()`（仅单测显式传入）。
   - **流式防泄漏**：每次 Server-Streaming 调用（`ExecuteTurn`、`PhotoSolve`、`PhotoJudge`、`InterpretReport`、`QuickReaderChat`）必须在内部包裹 `streamCtx, cancel := context.WithCancel(ctx); defer cancel()`，确保提前返回或报错中断时立即关闭底层 HTTP/2 Stream；双向流（`TranscribeAsrStream`）发送完分片必须调用 `CloseSend()`。
   - **拦截器统一透传与错误映射**：用 `ChainUnaryInterceptor` 与 `ChainStreamInterceptor` 统一注入 `x-request-id` 与内部委托 JWT，禁止在各 RPC 方法内手拼 metadata；统一由唯一的 `mapRPCError` 将 gRPC status 转为 `*apperr.Error`。
   - **Protobuf 类型严格隔离**：`api/proto/gen/go` 生成的 `*.pb.go` 类型仅允许出现在 `internal/ai` 与 `internal/transport/grpc` 两个包内，由 `depguard` 强制阻断。

---

## 四、统一错误体系（`internal/apperr` + 模块 `errors.go`）

- **`internal/apperr` 职责**：定义全站契约错误码常量（`4000`–`5023`）、内部 HTTP 状态码映射表（业务包无需导入 `net/http`）、存储通用哨兵（`ErrNotFound`、`ErrDuplicate`）、`*apperr.Error` 结构体以及常用语义构造器（`Invalid`、`NotFound`、`NoActiveSpace`、`DedupConflict` 等）。
- **模块专属 `errors.go` 分两种用法**：
  - **包内状态信号**（只在 `mysql_*.go → service.go` 间分支判断，如 `auth` 检测令牌重放触发撤销家族）：定义小写私有哨兵 `var errTokenReplayed = errors.New(...)`。
  - **模块对外专属契约错误**（需支持 `errors.Is` 判断且携带特定契约码，如 `photo.ErrSessionExpired`）：使用 `var ErrSessionExpired = apperr.New(apperr.CodeJudgeExpired, "...")`，它既是哨兵本身又是 `*apperr.Error`。
- **HTTP 层单一出口**：`writeErr` 通过 `errors.As(err, &bizErr)` 15 行内完成全站错误响应，不再为每个模块手写几十行 `switch`。

---

## 五、`Service`、`sqlx` Repository 与单库跨包事务

1. **直接导出 `*Service` 与简洁构造函数**：
   - 业务包统一直接导出具体结构体 `*Service`，不预设覆盖全包的大接口（调用方/单测按需定义小接口）。
   - **构造函数规则**：依赖 `<= 3` 个直接按位置传参；`> 3` 个统一传 `Deps` 结构体（`NewService(d Deps) *Service`），不在各包重复手写 `WithXxx` Option 闭包。
   - 首字母大写公开方法负责流程编排并把存储哨兵/未知错收敛为 `*apperr.Error` 或 `%w` 包装错；首字母小写内部方法聚焦单步逻辑并原样返回 `err`。
2. **单库轻量事务透传器（`internal/database/tx.go`）**：
   - `database.DB` 基于 `sqlx.ExtContext` 提供 `Conn(ctx)` 与 `InTx(ctx, fn)`（将 `*sqlx.Tx` 放入 `ctx`）：平时走连接池，被 `InTx` 包裹时同线程/跨包（如 `assistant` 审批单事务调用 `plan` 写计划）自动共享同一个本地 MySQL 事务，既不在方法签名里暴露 `*sqlx.Tx`，又避免跨包复制 SQL。
3. **`sqlx` 存储层组织与四条 SQL 铁律**：
   - 持久化模块统一拆为 `model.go`（直接贴 `db:"..."` tag）、`errors.go`、`repository.go`、`mysql_*.go`、`service*.go`，禁止混写业务与 SQL 的 `mysql_service.go`，也不套多余 `DAO` 层。`sql.ErrNoRows` 与 `cognorautil.IsDuplicateKey(err)` 在出口转为 `apperr.ErrNotFound` / `apperr.ErrDuplicate`。
   - **SQL 四条铁律**：
     1. **严禁 `SELECT *`**，必须显式写出与结构体匹配的列名；
     2. 所有列表查询**必带稳定 `ORDER BY`（末尾带 `id`）与硬上限 `LIMIT`**；
     3. 动态筛选一律用 `?` 参数化切片与 `sqlx.In`，**严禁 `fmt.Sprintf` 拼接外部参数**；
     4. 批量插入同构子记录（如 `plan_tasks`、`recommendations`）优先用 `sqlx.NamedExecContext`，禁止循环单条 `ExecContext`。

---

## 六、并发安全、协程生命周期与可读性风格

1. **协程安全铁律**：
   - **禁止业务代码裸起 `go func()`**：后台异步任务统一通过 `cognorautil.TaskGroup` 启动（内置 `sync.WaitGroup` + 最外层 `defer recover()` 记录 `slog.Error`）。
   - 脱离客户端连接运行的后台协程（如 `RunManager`）严禁复用 HTTP `r.Context()`，统一从服务级根 `Context` 派生独立超时上下文；停服时 `Shutdown` 取消根 Context 并等待 `TaskGroup.Wait()` 完成后再关闭 MySQL/Redis。
   - `for + select` 循环内**严禁使用 `time.After`**（防 Timer 泄漏），统一使用 `time.NewTicker` / `time.NewTimer` 并 `defer Stop()`。
   - 单元测试门禁强制开启竞态检测：**`go test -race ./...`**。
2. **去“AI 味”编码风格与单测约定**：
   - **控制流平铺直叙**：卫语句提前 `return err`，主流程靠左对齐；禁止无意义的泛型体操与多层回调嵌套。
   - **克制指针**：除 `PATCH` 增量修改可选字段（如 `Title *string`）与数据库可空列外，普通入参/出参结构体一律传值。
   - **有效中文注释**：公开类型、公开方法、事务边界与并发状态机写简明中文注释（解释“为什么 / 边界坑”，不写翻译函数名的废话）。
   - **表驱动单测**：统一使用标准库 `[]struct{ name string ... }` + `t.Run`，测试 Fake 统一隔离在 `internal/<模块>/<模块>fake/repository.go`。

---

## 七、文件上限、命名词数（5 warn / 6 err）与枚举

1. **文件与函数长度**：非测试、非生成 `.go` 文件 `400–500` 行 warning、**`> 500` 行报错**；`funlen` 限制单函数 `<= 100` 行 / `<= 45` 条语句，`nestif` `<= 4` 层，`lll` 单行 `<= 120` 字符。
2. **标识符词数上限（5 warn / 6 err，局部变量允许简写）**：
   - 采用通用驼峰/下划线分词（**连续全大写字母块自动按 1 个词计**，如 `NewMTLSDialOption` = 4 词）：
     - **`<= 4` 词**：通过；**`5` 词**：warning；**`>= 6` 词**：报错并输出 `文件:行号`。
   - 检查范围：非 `*_test.go`、非 `*.pb.go` 的函数名、方法名、常量/包级变量、函数参数与局部变量；**明确允许局部变量使用惯用简写**（`ctx`、`req`、`resp`、`tx`、`db`、`cfg`、`err`、`id`、`seq`、`msg`、`ch`、`mu`、`wg`、`buf`、`ttl`、`key`、`val`、`ok` 等）。
   - 豁免项：结构体字段名（需对齐外部 JSON/YAML/SQL 列名）、`_` 空白符及标准库/gRPC 生成接口规定的方法名。
3. **枚举写法**：业务状态与来源使用带语义的字符串类型 + 常量组，并提供 `Valid() bool`，禁止散落裸字符串比较。

---

## 八、零白名单 `.golangci.yml`（v2）与 `cmd/archcheck`

重写仓库从第 1 行代码起**不保留任何 `exclusions.paths`**。

### 8.1 `business-api/.golangci.yml`

```yaml
version: "2"

formatters:
  enable:
    - gofmt
    - goimports
  settings:
    gofmt:
      simplify: true
    goimports:
      local-prefixes:
        - github.com/Kuaghara/cognora/business-api

linters:
  default: standard
  enable:
    - bodyclose
    - depguard
    - errorlint
    - forbidigo
    - funlen
    - lll
    - nestif
    - rowserrcheck
    - sqlclosecheck

  settings:
    errcheck:
      exclude-functions:
        - (*database/sql.Rows).Close
        - (*database/sql.Tx).Rollback
        - (*github.com/jmoiron/sqlx.Tx).Rollback
        - (io.Closer).Close

    funlen:
      lines: 100
      statements: 45

    nestif:
      min-complexity: 4

    lll:
      line-length: 120

    forbidigo:
      analyze-types: true
      forbid:
        - pattern: ^log\.Print(|f|ln)$
          msg: "统一使用 *slog.Logger，不要在业务代码里写 log.Print*"
        - pattern: ^fmt\.Print(|f|ln)$
          msg: "统一使用 *slog.Logger，不要直接用 fmt.Print*"

    depguard:
      rules:
        transport_no_sql:
          list-mode: lax
          files:
            - "**/internal/transport/**"
          deny:
            - pkg: database/sql
              desc: "接入层禁止直接访问数据库"
            - pkg: github.com/jmoiron/sqlx
              desc: "接入层禁止直接访问数据库"
            - pkg: github.com/go-sql-driver/mysql
              desc: "接入层禁止引入 MySQL 驱动"

        domain_no_transport_or_proto:
          list-mode: lax
          files:
            - "**/internal/auth/**"
            - "**/internal/user/**"
            - "**/internal/space/**"
            - "**/internal/plan/**"
            - "**/internal/photo/**"
            - "**/internal/recite/**"
            - "**/internal/reading/**"
            - "**/internal/recommendation/**"
            - "**/internal/report/**"
            - "**/internal/wrongbook/**"
            - "**/internal/assistant/**"
            - "**/internal/tool/**"
            - "**/internal/redis/**"
          deny:
            - pkg: net/http
              desc: "业务层和存储层禁止导入 net/http"
            - pkg: google.golang.org/grpc
              desc: "业务层和存储层禁止导入 grpc"
            - pkg: github.com/Kuaghara/cognora/business-api/internal/transport
              desc: "业务层不能反向依赖接入层"
            - pkg: github.com/Kuaghara/cognora/api/proto/gen/go
              desc: "protobuf 类型只允许出现在 internal/ai 与 internal/transport/grpc"

        redis_driver_isolated:
          list-mode: lax
          files:
            - "$all"
            - "!**/internal/redis/**"
          deny:
            - pkg: github.com/redis/go-redis
              desc: "只有 internal/redis 允许直接操作 Redis 驱动"

        pure_foundation:
          list-mode: lax
          files:
            - "**/internal/cognorautil/**"
            - "**/internal/apperr/**"
          deny:
            - pkg: github.com/Kuaghara/cognora/business-api/internal
              desc: "纯底座包禁止依赖其他 internal 包"
            - pkg: database/sql
              desc: "纯底座包禁止依赖数据库"
            - pkg: net/http
              desc: "纯底座包禁止依赖 net/http"
            - pkg: google.golang.org/grpc
              desc: "纯底座包禁止依赖 grpc"

        ai_no_db_or_transport:
          list-mode: lax
          files:
            - "**/internal/ai/**"
          deny:
            - pkg: database/sql
              desc: "AI 客户端层禁止直接访问数据库"
            - pkg: github.com/jmoiron/sqlx
              desc: "AI 客户端层禁止直接访问数据库"
            - pkg: github.com/go-sql-driver/mysql
              desc: "AI 客户端层禁止引入 MySQL 驱动"
            - pkg: github.com/Kuaghara/cognora/business-api/internal/transport
              desc: "AI 客户端层不能依赖接入层"
```

### 8.2 `go run ./cmd/archcheck`（纯标准库 `go/parser` + `go/ast`）

补齐 `depguard` 前缀匹配之外的 4 项静态门禁：
1. **文件行数**：`400–500` 行 warning，`> 500` 行报错。
2. **命名词数**：通用连续大写块分词（`<= 4` 通、`5` 警、`>= 6` 错）。
3. **包边界后缀与横向校验**：
   - 正式代码禁止导入任何以 `fake` 结尾的包（自动覆盖未来新增的 `*fake`）；
   - 平级功能域之间禁止互相导入（跨包编排仅限 `assistant` 与 `tool`）。
4. **安全与 SQL 静态拦截**：
   - 除 `internal/config` 与 `*_test.go` 外，禁止调用 `os.Getenv` / `os.LookupEnv`；
   - 禁止在 SQL 字符串字面量中出现 `SELECT *`。

**每次提交/阶段完成必跑全套门禁**：
`gofmt -l .`、`go test -race ./...`、`go vet ./...`、`golangci-lint run`、`go run ./cmd/archcheck`。
