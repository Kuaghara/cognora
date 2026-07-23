# 知间 (ZhiJian) 全栈架构重写方案

> **目标**: 前端 MVI + Koin + JetBrains Navigation (NV3) Page-based KMP 架构 | 后端 Ktor Server + Koin + Exposed ORM
> **策略**: 全新重写后端，前端渐进式迁移到新的 KMP Page 架构

---

## 一、技术栈总览

### 后端 (Ktor Server)

| 组件 | Spring Boot (旧) | Ktor Server (新) |
|------|:---:|:---:|
| 框架 | Spring Boot 3.5 | Ktor 3.x |
| DI | Spring `@Component` | Koin (`koin-ktor`) |
| ORM | Exposed + `transaction {}` | Exposed (不变) + suspend 事务 |
| 路由 | `@RestController` | `routing {}` DSL |
| 配置 | `application.yml` + `@Value` | `application.conf` (HOCON) |
| SSE | `SseEmitter` | Ktor `ServerSentEvent` 原生支持 |
| 序列化 | Jackson | kotlinx.serialization |
| 验证 | BCrypt + 自定义 Session | BCrypt (不变) + Ktor pipeline |
| 测试 | JUnit 5 + MockK | JUnit 5 + MockK + `io.ktor:ktor-server-test-host` |

### 前端 (KMP + Compose Multiplatform)

| 组件 | 当前 | 新架构 |
|------|:---:|:---:|
| DI | 无 (prop-drilling) | Koin Multiplatform (`koin-compose`) |
| 导航 | 手写 enum + AnimatedContent | JetBrains Navigation (NV3) |
| 状态管理 | `mutableStateOf` in StateHolder | `StateFlow` in ViewModel |
| 架构 | Route + StateHolder + Page | Page + ViewModel + UseCase + Effect |
| 网络 | Ktor Client (不变) | Ktor Client (不变) + Api 按领域拆分 |
| 序列化 | kotlinx.serialization (不变) | kotlinx.serialization (不变) |
| 平台抽象 | `expect/actual` (不变) | `expect/actual` (不变) |

---

## 二、项目目录结构

### 2.1 整体结构

```
complection/
├── backen-ktor/                          # ← 新的 Ktor Server 后端
│   ├── build.gradle.kts
│   ├── src/main/
│   │   ├── kotlin/com/eduapp/backen/
│   │   │   ├── Application.kt           # Ktor 入口
│   │   │   ├── di/                      # Koin Modules
│   │   │   ├── routing/                 # 路由定义
│   │   │   ├── plugin/                  # Ktor 插件
│   │   │   ├── data/                    # 数据层
│   │   │   ├── domain/                  # 领域层
│   │   │   ├── integration/             # 外部集成
│   │   │   └── config/                  # 配置类型
│   │   └── resources/
│   │       ├── application.conf         # HOCON 配置
│   │       └── sql/                     # DDL/种子数据
│   └── src/test/
│
├── shared/                              # ← 新的 KMP 共享模块 (前端核心)
│   ├── build.gradle.kts
│   └── src/
│       ├── commonMain/kotlin/com/eduapp/
│       │   ├── di/                      # Koin shared modules
│       │   ├── data/
│       │   ├── domain/
│       │   └── presentation/            # 按 Page 组织
│       │       ├── navigation/
│       │       ├── auth/
│       │       ├── assistant/
│       │       ├── photo/
│       │       ├── recite/
│       │       ├── space/
│       │       ├── plan/
│       │       ├── main/
│       │       ├── wrongbook/
│       │       └── profile/
│       ├── androidMain/                 # Android actuals
│       └── iosMain/                     # iOS actuals
│
├── composeApp/                          # 现有前端 (保留，逐步废弃)
├── backen/                              # 现有后端 (保留至 new backend 就绪)
└── ...
```

### 2.2 单个 Page 的内部结构

每个 Page 目录包含 4 个文件:

```
presentation/{page}/
├── {Page}Page.kt          # Composable UI + NavHost composable 注册
├── {Page}ViewModel.kt     # MVI ViewModel (StateFlow + Intent 处理)
├── {Page}UseCase.kt       # 该页面的业务用例 (调用 domain usecase)
└── {Page}Effect.kt        # 一次性效果: 导航、Toast、Snackbar
```

示例 - Auth Page:

```kotlin
// AuthEffect.kt
sealed interface AuthEffect {
    data object NavigateToHome : AuthEffect
    data class ShowSnackbar(val message: String) : AuthEffect
}

// AuthUseCase.kt
class AuthUseCase(
    private val authRepository: AuthRepository,
) {
    suspend fun login(username: String, password: String): Result<UserProfile> =
        authRepository.login(username, password)

    suspend fun register(username: String, password: String, displayName: String, grade: String?): Result<UserProfile> =
        authRepository.register(username, password, displayName, grade)
}

// AuthViewModel.kt
class AuthViewModel(
    private val authUseCase: AuthUseCase,
) : BaseMviViewModel<AuthState, AuthIntent, AuthEffect>(AuthState()) {

    override fun onIntent(intent: AuthIntent) {
        when (intent) {
            is AuthIntent.Submit -> submit()
            // ...
        }
    }
}

// AuthPage.kt
@Composable
fun AuthPage(
    viewModel: AuthViewModel = koinViewModel(),
    onNavigateHome: () -> Unit,
) {
    val state by viewModel.state.collectAsState()

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                AuthEffect.NavigateToHome -> onNavigateHome()
                // ...
            }
        }
    }

    AuthScreen(state = state, onIntent = viewModel::onIntent)
}
```

### 2.3 后端 Ktor Server 结构

```
backen-ktor/src/main/kotlin/com/eduapp/backen/
├── Application.kt                       # fun Application.module() { ... }
├── di/
│   └── Modules.kt                       # Koin modules (ktor, repository, usecase, integration)
├── routing/
│   ├── AuthRoutes.kt                    # route("/api/auth") { ... }
│   ├── SpaceRoutes.kt                   # route("/api/spaces") { ... }
│   ├── AnalyzeRoutes.kt                 # route("/api/analyze") { ... }
│   ├── AssistantRoutes.kt               # route("/api/assistant") { ... }
│   ├── PlanRoutes.kt                    # route("/api/plans") { ... }
│   ├── WrongBookRoutes.kt               # route("/api/wrongbook") { ... }
│   ├── ReciteRoutes.kt                  # route("/api/recite") { ... }
│   └── ReportRoutes.kt                  # route("/api/reports") { ... }
├── plugin/
│   ├── SessionAuthPlugin.kt             # Session token 验证 pipeline
│   ├── RequestIdPlugin.kt               # RequestId 注入
│   ├── ApiResponsePlugin.kt             # 统一 ApiResponse<T> 包装
│   └── ExceptionHandlerPlugin.kt        # 全局异常映射
├── data/
│   ├── database/
│   │   ├── DatabaseFactory.kt           # Exposed Database.connect()
│   │   ├── Tables.kt                    # 表定义
│   │   └── migration/
│   │       ├── LearningSpaceMigration.kt
│   │       └── ReciteArticleMigration.kt
│   ├── repository/
│   │   ├── UserRepositoryImpl.kt
│   │   ├── SpaceRepositoryImpl.kt
│   │   ├── AnalyzeRepositoryImpl.kt
│   │   └── ...
│   └── model/                           # DTO + ApiResponse
│       ├── ApiResponse.kt
│       ├── AuthDtos.kt
│       ├── SpaceDtos.kt
│       └── ...
├── domain/
│   ├── model/                           # 领域模型
│   │   ├── User.kt
│   │   ├── LearningSpace.kt
│   │   └── ...
│   ├── repository/                      # Repository 接口
│   │   ├── UserRepository.kt
│   │   ├── SpaceRepository.kt
│   │   └── ...
│   └── usecase/
│       ├── auth/
│       │   ├── RegisterUseCase.kt
│       │   ├── LoginUseCase.kt
│       │   └── UpdateProfileUseCase.kt
│       ├── analyze/
│       │   ├── AnalyzePhotoUseCase.kt
│       │   └── AnalyzeReciteUseCase.kt
│       ├── assistant/
│       │   ├── ChatUseCase.kt
│       │   └── StreamChatUseCase.kt
│       │   └── LoadHistoryUseCase.kt
│       ├── space/
│       │   ├── CreateSpaceUseCase.kt
│       │   ├── ActivateSpaceUseCase.kt
│       │   └── ...
│       ├── plan/
│       └── wrongbook/
├── integration/
│   ├── ai/
│   │   ├── port/
│   │   │   ├── ChatCompletionPort.kt
│   │   │   ├── JsonCompletionPort.kt
│   │   │   ├── PhotoJudgePort.kt
│   │   │   └── ReciteAdvicePort.kt
│   │   ├── deepseek/
│   │   │   ├── DeepSeekHttpClient.kt    # 纯 HTTP 客户端
│   │   │   ├── DeepSeekChatAdapter.kt   # implements ChatCompletionPort + JsonCompletionPort
│   │   │   └── DeepSeekModels.kt        # API DTO
│   │   └── koog/
│   │       ├── KoogChatClient.kt
│   │       ├── KoogPhotoJudgeAdapter.kt
│   │       └── KoogModels.kt
│   └── sse/
│       └── SseHandler.kt               # SSE 流式输出工具
└── config/
    ├── AppConfig.kt                     # application.conf → typed config
    └── SecretsConfig.kt                 # API keys, etc.
```

---

## 三、后端 Ktor Server 关键设计

### 3.1 Application.kt 入口

```kotlin
fun Application.module() {
    // 1. Koin DI
    install(Koin) {
        modules(appModule)
    }

    // 2. 配置加载
    val appConfig = AppConfig.from(environment.config)

    // 3. 数据库初始化
    DatabaseFactory.init(appConfig.database)

    // 4. 插件
    install(RequestIdPlugin)
    install(SessionAuthPlugin)
    install(ApiResponsePlugin)
    install(ExceptionHandlerPlugin)
    install(ContentNegotiation) { json() }
    install(CORS) { anyHost() }
    install(StatusPages) { ... }

    // 5. 路由
    routing {
        authRoutes()
        spaceRoutes()
        analyzeRoutes()
        assistantRoutes()
        planRoutes()
        wrongBookRoutes()
        reciteRoutes()
        reportRoutes()
    }
}
```

### 3.2 路由示例 (Ktor DSL vs Spring MVC)

```kotlin
// Spring (旧):
// @PostMapping("/api/auth/login")
// fun login(@RequestBody request: LoginRequest): ApiResponse<UserProfile>

// Ktor (新):
fun Route.authRoutes() {
    route("/api/auth") {
        post("/login") {
            val request = call.receive<LoginRequest>()
            val result = get<LoginUseCase>().execute(request.username, request.password)
            call.respond(ApiResponse.success(result))
        }
        post("/register") {
            val request = call.receive<RegisterRequest>()
            val result = get<RegisterUseCase>().execute(request)
            call.respond(ApiResponse.success(result))
        }
    }
}
```

### 3.3 SSE 流式 (Ktor 原生)

```kotlin
// Spring (旧): SseEmitter
// Ktor (新): call.respondTextWriter

fun Route.assistantRoutes() {
    post("/api/assistant/chat/stream") {
        val request = call.receive<AssistantChatRequest>()
        call.response.header(HttpHeaders.ContentType, "text/event-stream")
        call.respondTextWriter(contentType = ContentType.Text.EventStream) {
            get<StreamChatUseCase>().execute(request) { event ->
                writeString("event:${event.name}\n")
                writeString("data:${event.data}\n\n")
                flush()
            }
        }
    }
}
```

### 3.4 Koin Module

```kotlin
val appModule = module {
    // Config
    single { AppConfig.from(environment.config) }

    // Database
    single { DatabaseFactory.getInstance() }

    // Repository
    single<UserRepository> { UserRepositoryImpl(get()) }
    single<SpaceRepository> { SpaceRepositoryImpl(get()) }

    // AI Ports
    single<ChatCompletionPort> { DeepSeekChatAdapter(get(), get()) }
    single<JsonCompletionPort> { DeepSeekChatAdapter(get(), get()) }
    single<PhotoJudgePort> { KoogPhotoJudgeAdapter(get()) }

    // UseCase
    factory { LoginUseCase(get(), get()) }
    factory { AnalyzePhotoUseCase(get(), get(), get()) }

    // SSE
    single { SseHandler() }
}
```

### 3.5 Exposed 数据库 (Ktor 适配)

```kotlin
object DatabaseFactory {
    private var instance: Database? = null

    fun init(config: DatabaseConfig) {
        instance = Database.connect(
            url = config.url,
            driver = "com.mysql.cj.jdbc.Driver",
            user = config.user,
            password = config.password,
        )
        transaction(instance!!) {
            SchemaUtils.createMissingTablesAndColumns(
                UsersTable, LearningSpacesTable, /* ... */
            )
            runMigrations()
        }
    }

    fun getInstance(): Database = instance
        ?: error("Database not initialized")
}

// Repository 中使用
class UserRepositoryImpl(private val db: Database) : UserRepository {
    override suspend fun findById(userId: Long): UserAccountRow? = dbQuery(db) {
        UsersTable.selectAll().where { UsersTable.id eq userId }.map(::toUserRow).firstOrNull()
    }
}

// 可选的 suspend 事务封装
suspend fun <T> dbQuery(db: Database, block: Transaction.() -> T): T =
    transaction(db) { block() }
    // 注意: Exposed transaction {} 本身阻塞，如需真正的 suspend 需调度到 Dispatchers.IO
```

### 3.6 配置 (HOCON)

```hocon
// application.conf
ktor {
    deployment {
        port = 8080
        port = ${?PORT}
    }
    application {
        modules = [ com.eduapp.backen.ApplicationKt.module ]
    }
}

app {
    database {
        url = "jdbc:mysql://localhost:3306/eduapp"
        url = ${?MYSQL_URL}
        user = "root"
        user = ${?MYSQL_USER}
        password = ""
        password = ${?MYSQL_PASSWORD}
    }
    deepseek {
        provider {
            baseUrl = "https://api.deepseek.com"
            apiKey = ${?DEEPSEEK_API_KEY}
        }
        model {
            judge = "deepseek-chat"
            stream = "deepseek-chat"
            assistant-primary = "deepseek-chat"
            assistant-fallback = "deepseek-reasoner"
        }
        retry {
            maxRetries = 2
            backoffMillis = 500
        }
    }
    session {
        tokenHeader = "X-Session-Token"
        tokenExpireHours = 72
    }
}
```

---

## 四、前端 KMP Page 架构

### 4.1 Koin Compose 集成

```kotlin
// shared/di/SharedModule.kt
val sharedModule = module {
    // HTTP Client
    single { EduHttpClient(baseUrl = get<AppConfig>().backendBaseUrl) }

    // APIs
    single { AuthApi(get()) }
    single { SpaceApi(get()) }
    single { AnalyzeApi(get()) }
    single { AssistantApi(get()) }
    // ...

    // Repositories
    single<AuthRepository> { AuthRepositoryImpl(get()) }
    single<SpaceRepository> { SpaceRepositoryImpl(get()) }
    // ...

    // UseCases (injectable into ViewModels)
    factory { AuthUseCase(get()) }
    factory { SpaceUseCase(get()) }
    factory { PhotoJudgeUseCase(get()) }
    factory { ReciteUseCase(get()) }
    // ...

    // ViewModels (scoped)
    viewModel { AuthViewModel(get()) }
    viewModel { SpaceViewModel(get()) }
    viewModel { params -> AssistantViewModel(get(), get(), params.get()) }
    viewModel { ReciteViewModel(get(), get()) }
    // ...
}

// App.kt (入口)
@Composable
fun App() {
    KoinApplication(application = {
        modules(sharedModule, platformModule)
    }) {
        AppNavigation()
    }
}
```

### 4.2 JetBrains Navigation (NV3) 集成

```kotlin
// shared/presentation/navigation/AppNavigation.kt
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController

sealed class NavDestination(val route: String) {
    data object Auth : NavDestination("auth")
    data object Home : NavDestination("home")
    data object PhotoJudge : NavDestination("photo_judge")
    data object Recite : NavDestination("recite")
    data object Assistant : NavDestination("assistant")
    data object Plan : NavDestination("plan")
    data object WrongBook : NavDestination("wrong_book")
    data object Profile : NavDestination("profile")
    data object SpaceSettings : NavDestination("space_settings")
}

@Composable
fun AppNavigation() {
    val navController = rememberNavController()

    NavHost(
        navController = navController,
        startDestination = NavDestination.Home.route,
    ) {
        composable(NavDestination.Auth.route) {
            AuthPage(
                viewModel = koinViewModel(),
                onNavigateHome = {
                    navController.navigate(NavDestination.Home.route) {
                        popUpTo(NavDestination.Auth.route) { inclusive = true }
                    }
                },
            )
        }

        composable(NavDestination.Home.route) {
            MainPage(
                viewModel = koinViewModel(),
                onNavigatePhotoJudge = { navController.navigate(NavDestination.PhotoJudge.route) },
                onNavigateRecite = { navController.navigate(NavDestination.Recite.route) },
                onNavigateAssistant = { navController.navigate(NavDestination.Assistant.route) },
                onNavigateProfile = { navController.navigate(NavDestination.Profile.route) },
            )
        }

        composable(NavDestination.Assistant.route) {
            AssistantPage(
                viewModel = koinViewModel(),
                onNavigateBack = { navController.popBackStack() },
            )
        }

        composable(NavDestination.PhotoJudge.route) {
            PhotoJudgePage(
                viewModel = koinViewModel(),
                onNavigateBack = { navController.popBackStack() },
            )
        }

        composable(NavDestination.Recite.route) {
            RecitePage(
                viewModel = koinViewModel(),
                onNavigateBack = { navController.popBackStack() },
            )
        }

        // ... 其他页面
    }
}
```

### 4.3 MVI Base ViewModel

```kotlin
// shared/presentation/core/BaseMviViewModel.kt
package com.eduapp.presentation.core

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

abstract class BaseMviViewModel<State : Any, Intent : Any, Effect : Any>(
    initialState: State,
) : ViewModel() {

    private val _state = MutableStateFlow(initialState)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<Effect>(extraBufferCapacity = 32)
    val effects: SharedFlow<Effect> = _effects.asSharedFlow()

    protected fun currentState(): State = _state.value

    protected fun updateState(transform: State.() -> State) {
        _state.value = _state.value.transform()
    }

    protected fun emitEffect(effect: Effect) {
        viewModelScope.launch { _effects.emit(effect) }
    }

    abstract fun onIntent(intent: Intent)
}
```

### 4.4 完整 Page 示例: Assistant

```kotlin
// presentation/assistant/AssistantEffect.kt
sealed interface AssistantEffect {
    data object ScrollToBottom : AssistantEffect
    data class ShowSnackbar(val message: String) : AssistantEffect
    data class NavigateToPhotoSolver(val question: String) : AssistantEffect
    data class NavigateToRecite(val text: String) : AssistantEffect
}

// presentation/assistant/AssistantUseCase.kt
class AssistantUseCase(
    private val assistantApi: AssistantApi,
    private val sessionRepository: SessionRepository,
) {
    suspend fun sendMessage(userId: Long, message: String): Result<AssistantChatResult> =
        assistantApi.assistantChat(AssistantChatRequest(userId = userId, message = message))

    suspend fun streamMessage(
        userId: Long,
        message: String,
        onEvent: suspend (SseStreamEvent) -> Unit,
    ): Result<Unit> = assistantApi.streamAssistantChat(
        AssistantChatRequest(userId = userId, message = message),
        onEvent,
    )

    suspend fun loadHistory(userId: Long): Result<List<AssistantHistoryItem>> =
        assistantApi.getAssistantHistory(userId)
}

// presentation/assistant/AssistantViewModel.kt
@Immutable
data class AssistantState(
    val messages: List<AssistantMessageUi> = listOf(AssistantMessageUi.welcome()),
    val inputText: String = "",
    val isStreaming: Boolean = false,
    val flowState: AssistantFlowState = AssistantFlowState.Idle,
    val agentDialogLines: List<AgentDialogLineUi> = emptyList(),
    val stageTimeline: List<StageTraceUi> = emptyList(),
    val statusMessage: String? = null,
    val fallbackNotice: String? = null,
    val error: String? = null,
)

sealed interface AssistantIntent {
    data class InputChanged(val text: String) : AssistantIntent
    data class SelectPrompt(val text: String) : AssistantIntent
    data object Send : AssistantIntent
    data object CancelStreaming : AssistantIntent
    data object DismissError : AssistantIntent
    data class ToggleTrace(val messageId: Long) : AssistantIntent
}

class AssistantViewModel(
    private val assistantUseCase: AssistantUseCase,
    private val sessionRepository: SessionRepository,
) : BaseMviViewModel<AssistantState, AssistantIntent, AssistantEffect>(AssistantState()) {

    private var streamJob: kotlinx.coroutines.Job? = null

    override fun onIntent(intent: AssistantIntent) {
        when (intent) {
            is AssistantIntent.InputChanged ->
                updateState { copy(inputText = intent.text) }

            is AssistantIntent.SelectPrompt ->
                updateState { copy(inputText = intent.text, statusMessage = null) }

            is AssistantIntent.ToggleTrace ->
                updateState {
                    copy(messages = messages.map { msg ->
                        if (msg.id == intent.messageId) msg.copy(traceExpanded = !msg.traceExpanded)
                        else msg
                    })
                }

            AssistantIntent.CancelStreaming -> cancel()

            AssistantIntent.Send -> send()

            AssistantIntent.DismissError ->
                updateState { copy(error = null) }
        }
    }

    private fun send() {
        val text = currentState().inputText.trim()
        if (text.isBlank()) return
        if (currentState().isStreaming) { cancel(); return }

        val userId = sessionRepository.currentUserId() ?: return
        val assistantId = generateId()

        updateState {
            copy(
                messages = messages +
                    AssistantMessageUi.user(text = text) +
                    AssistantMessageUi.assistantPlaceholder(id = assistantId),
                inputText = "",
                isStreaming = true,
                flowState = AssistantFlowState.Streaming,
                statusMessage = "正在协作...",
            )
        }

        val session = StreamSession(throttleWindowMs = 380L)
        streamJob = viewModelScope.launch {
            assistantUseCase.streamMessage(userId, text) { event ->
                if (event.isError) {
                    updateState { copy(error = event.error, isStreaming = false) }
                    return@streamMessage
                }
                val update = session.consume(event)
                val content = session.fieldText("content")
                if (content.isNotBlank()) {
                    updateState {
                        copy(messages = messages.map { msg ->
                            if (msg.id == assistantId) msg.copy(content = content)
                            else msg
                        })
                    }
                }
                update?.state?.let { state ->
                    updateState { copy(streamState = state) }
                }
            }.onFailure { e ->
                // 流式失败，尝试兜底
                fallbackReply(userId, text, assistantId, e.message)
            }.onSuccess {
                updateState {
                    copy(isStreaming = false, flowState = AssistantFlowState.Completed, statusMessage = "协作完成")
                }
                emitEffect(AssistantEffect.ScrollToBottom)
            }
        }
    }

    private suspend fun fallbackReply(userId: Long, text: String, assistantId: Long, errorMsg: String?) {
        updateState { copy(fallbackNotice = "流式异常，已切换兜底模式", statusMessage = "切换兜底模式...") }
        assistantUseCase.sendMessage(userId, text)
            .onSuccess { result ->
                updateState {
                    copy(
                        messages = messages.map { msg ->
                            if (msg.id == assistantId) msg.copy(content = result.reply)
                            else msg
                        },
                        isStreaming = false,
                        flowState = AssistantFlowState.Fallback,
                        statusMessage = "已完成（兜底模式）",
                    )
                }
            }.onFailure { e ->
                updateState {
                    copy(error = e.message, isStreaming = false, flowState = AssistantFlowState.Failed)
                }
            }
    }

    private fun cancel() {
        streamJob?.cancel()
        updateState { copy(isStreaming = false, flowState = AssistantFlowState.Idle, statusMessage = "已取消") }
    }
}

// presentation/assistant/AssistantPage.kt
@Composable
fun AssistantPage(
    viewModel: AssistantViewModel = koinViewModel(),
    onNavigatePhotoSolver: (String) -> Unit = {},
    onNavigateRecite: (String) -> Unit = {},
) {
    val state by viewModel.state.collectAsState()

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is AssistantEffect.ScrollToBottom -> { /* listState.animateScrollToItem */ }
                is AssistantEffect.ShowSnackbar -> { /* snackbarHostState */ }
                is AssistantEffect.NavigateToPhotoSolver -> onNavigatePhotoSolver(effect.question)
                is AssistantEffect.NavigateToRecite -> onNavigateRecite(effect.text)
            }
        }
    }

    AssistantScreen(
        state = state,
        onIntent = viewModel::onIntent,
    )
}

@Composable
private fun AssistantScreen(
    state: AssistantState,
    onIntent: (AssistantIntent) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        // Message list
        LazyColumn {
            items(state.messages) { message ->
                AssistantMessageItem(message, onToggleTrace = {
                    onIntent(AssistantIntent.ToggleTrace(message.id))
                })
            }
        }
        // Input area
        AssistantInputBar(
            text = state.inputText,
            isStreaming = state.isStreaming,
            onTextChange = { onIntent(AssistantIntent.InputChanged(it)) },
            onSend = { onIntent(AssistantIntent.Send) },
            onCancel = { onIntent(AssistantIntent.CancelStreaming) },
        )
    }
}
```

### 4.5 平台抽象 (expect/actual)

```kotlin
// shared/androidMain — Android 实现
actual class PlatformSpeechEngine : SpeechEngine {
    override suspend fun startRecording(): Result<Unit> = /* Vosk Android */
    override suspend fun stopRecording(): Result<String> = /* Vosk Android */
}

// shared/iosMain — iOS 实现
actual class PlatformSpeechEngine : SpeechEngine {
    override suspend fun startRecording(): Result<Unit> = /* iOS Speech framework */
    override suspend fun stopRecording(): Result<String> = /* iOS Speech framework */
}

// shared/commonMain — expect 声明 + 接口
expect class PlatformSpeechEngine() : SpeechEngine

interface SpeechEngine {
    suspend fun startRecording(): Result<Unit>
    suspend fun stopRecording(): Result<String>
}

// Koin module
val platformModule = module {
    single<SpeechEngine> { PlatformSpeechEngine() }
    single<PhotoInputBridge> { PlatformPhotoInputBridge() }
    single<OcrEngine> { PlatformOcrEngine() }
}
```

---

## 五、实施路线图

### Phase 1: 基础设施搭建 (2-3 天)

```
回端 Ktor:
├── Task 1.1: 创建 backen-ktor 项目骨架 (build.gradle.kts, Application.kt)
├── Task 1.2: 配置 Koin + Exposed + kotlinx.serialization
├── Task 1.3: 迁移 Tables.kt 和数据库连接
├── Task 1.4: 实现 Ktor 插件 (SessionAuth, RequestId, ApiResponse, ExceptionHandler)
└── Task 1.5: 实现 application.conf 配置加载

前端 shared:
├── Task 1.6: 创建 shared KMP 模块 (build.gradle.kts, 目录结构)
├── Task 1.7: 配置 Koin Multiplatform + Ktor Client
├── Task 1.8: 实现 BaseMviViewModel + AppNavigation (NV3)
├── Task 1.9: 拆分 ApiModels → data/model/*.kt
└── Task 1.10: 拆分 EduApiClient → data/remote/*.kt + 创建 Repository 接口
```

### Phase 2: 后端逐模块迁移 (5-7 天)

每个模块一个 Task:
```
├── Task 2.1: Auth 模块 (register/login/profile)
├── Task 2.2: Space 模块 (CRUD + persona + workspace config)
├── Task 2.3: Analyze 模块 (photo + recite + SSE streaming)
├── Task 2.4: Assistant 模块 (chat + stream + orchestration)
├── Task 2.5: Plan 模块
├── Task 2.6: WrongBook 模块
└── Task 2.7: Report + Recommendation 模块
```

### Phase 3: 前端逐 Page 迁移 (5-7 天)

```
├── Task 3.1: Auth Page (最简单，练手)
├── Task 3.2: Main Page (首页聚合)
├── Task 3.3: Profile Page
├── Task 3.4: Space + Plan Pages
├── Task 3.5: WrongBook Page
├── Task 3.6: Photo Judge Page
├── Task 3.7: Recite Page (含录音)
└── Task 3.8: Assistant Page (最复杂，含 SSE 流式)
```

### Phase 4: 集成测试 + 旧代码清理

```
├── Task 4.1: 端到端测试 (前端 shared → 后端 ktor)
├── Task 4.2: 删除旧的 backen/ 和 composeApp/src 中的废弃代码
├── Task 4.3: CI/CD 配置更新
└── Task 4.4: 文档更新
```

---

## 六、验证标准 (每个 Phase 完成时)

- [ ] `backen-ktor/` : `.\gradlew.bat test` 全部通过
- [ ] `shared/` : `.\gradlew.bat :shared:test` 全部通过
- [ ] `composeApp/` : `.\gradlew.bat :composeApp:installDebug` 可以安装运行
- [ ] 新 Page 的 ViewModel 有对应单元测试
- [ ] Ktor 后端可以通过 curl/Postman 测试所有 API

---

## 七、关键依赖 (Gradle)

### shared/build.gradle.kts

```kotlin
kotlin {
    sourceSets {
        commonMain.dependencies {
            // DI
            implementation("io.insert-koin:koin-core:4.0.0")
            implementation("io.insert-koin:koin-compose:4.0.0")

            // Navigation
            implementation("org.jetbrains.androidx.navigation:navigation-compose:2.8.0")

            // ViewModel
            implementation("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose:2.8.0")
            implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.8.0")

            // Network
            implementation("io.ktor:ktor-client-core:3.0.0")
            implementation("io.ktor:ktor-client-content-negotiation:3.0.0")
            implementation("io.ktor:ktor-serialization-kotlinx-json:3.0.0")

            // Coroutines
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")

            // Serialization
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.0")
        }
    }
}
```

### backen-ktor/build.gradle.kts

```kotlin
dependencies {
    // Ktor Server
    implementation("io.ktor:ktor-server-core:3.0.0")
    implementation("io.ktor:ktor-server-netty:3.0.0")
    implementation("io.ktor:ktor-server-content-negotiation:3.0.0")
    implementation("io.ktor:ktor-server-cors:3.0.0")
    implementation("io.ktor:ktor-server-status-pages:3.0.0")
    implementation("io.ktor:ktor-serialization-kotlinx-json:3.0.0")

    // Koin
    implementation("io.insert-koin:koin-ktor:4.0.0")
    implementation("io.insert-koin:koin-logger-slf4j:4.0.0")

    // Database
    implementation("org.jetbrains.exposed:exposed-core:0.55.0")
    implementation("org.jetbrains.exposed:exposed-dao:0.55.0")
    implementation("org.jetbrains.exposed:exposed-jdbc:0.55.0")
    implementation("com.mysql:mysql-connector-j:8.3.0")

    // Security
    implementation("at.favre.lib:bcrypt:0.10.2")

    // Testing
    testImplementation("io.ktor:ktor-server-test-host:3.0.0")
    testImplementation("io.insert-koin:koin-test:4.0.0")
}
```
