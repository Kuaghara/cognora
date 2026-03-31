# 知间

知间是一款面向考研、英语四六级等学习与备考场景的学习辅助 App。项目以模板化学习空间为组织核心，将学习计划、拍照搜题、背诵检查、错题沉淀、资料整理、推荐训练与 AI 助学团协作整合到同一套学习闭环中，兼顾真实使用与竞赛演示。

## 项目定位

- 作品名称：知间
- 作品全称：AI 赋能的模板化学习空间与自定义助学团协作 App
- 项目特点：模板化学习空间、自定义 AI 助学团、多智能体协作、流式分析反馈、学习闭环演示

## 核心功能

- 学习空间管理：支持模板空间与自定义空间，按场景组织学习目标、内容和功能。
- 首页学习驾驶舱：展示本周学习概览、近期完成情况、今日任务和重点提醒。
- 拍照搜题：支持题目识别、判题分析、错因说明与知识标签沉淀。
- 背诵检查：支持参考文章、背诵对比、准确率分析、缺漏词提示与建议反馈。
- 错题本与推荐：支持错题沉淀、标签归类、推荐训练与复盘追踪。
- 学习计划：支持日计划、周计划、阶段计划的创建、完成、删除与汇总。
- 学习空间小功能：资料清单、写作模板、院校信息卡、真题打卡、政治背诵清单等均已持久化。
- AI 助学团：支持自定义设定、历史会话、多轮协作与流式响应。

## 技术架构

### 前端

- Kotlin Multiplatform
- Compose Multiplatform
- Ktor Client
- Kotlinx Serialization
- Android 端集成 ML Kit 中文 OCR、Vosk

### 后端

- Kotlin
- Spring Boot
- Spring Web
- Spring WebFlux（用于 WebClient 调用外部 AI 服务）
- Exposed
- MySQL 8
- Koog
- DeepSeek 接口集成
- SSE 流式返回

## 目录结构

```text
complection/
├─ backen/                       # Kotlin + Spring Boot 后端
│  ├─ src/main/kotlin/
│  └─ src/main/resources/sql/
│     ├─ edu_app_schema.sql      # 建表脚本
│     └─ edu_app_seed_data.sql   # 演示种子数据
├─ front/                        # Kotlin Multiplatform + Compose 前端
│  ├─ composeApp/
│  └─ iosApp/
├─ docs/                         # 项目过程文档、图表等资料
└─ README.md
```

## 环境要求

### 后端

- JDK 23
- MySQL 8

### 前端

- Android Studio
- Android SDK
- JDK 11 以上

## 数据库初始化

先创建数据库，例如：

```sql
CREATE DATABASE edu_app CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
```

然后依次执行：

```sql
source backen/src/main/resources/sql/edu_app_schema.sql;
source backen/src/main/resources/sql/edu_app_seed_data.sql;
```

说明：

- `edu_app_schema.sql` 负责建表。
- `edu_app_seed_data.sql` 负责导入演示数据。
- 当前种子数据已整理为适配演示的真实学习数据，近 7 天学习趋势、学习周报和任务完成情况已对齐。

## 启动方式

### 启动后端

进入后端目录：

```powershell
cd backen
```

按你的本机环境配置数据库连接，可使用环境变量：

```powershell
$env:MYSQL_HOST="127.0.0.1"
$env:MYSQL_PORT="3306"
$env:MYSQL_DB="edu_app"
$env:MYSQL_USER="root"
$env:MYSQL_PASSWORD="你的MySQL密码"
```

启动后端：

```powershell
.\gradlew.bat bootRun
```

默认地址：

```text
http://localhost:8080
```

### 启动前端

进入前端目录：

```powershell
cd front
```

如本机缺少 `local.properties`，可参考示例文件生成：

```powershell
copy local.properties.example local.properties
```

关键配置项：

- `sdk.dir`：本机 Android SDK 路径
- `backendBaseUrl`：后端地址
  - Android 模拟器建议：`http://10.0.2.2:8080`
  - 真机建议：`http://你的局域网IP:8080`
- `baiduApiKey`、`baiduSecretKey`：如需相关语音能力可配置

安装调试包：

```powershell
.\gradlew.bat :composeApp:installDebug
```

也可以直接在 Android Studio 中运行 `composeApp`。

## 演示账号

种子数据内置演示账号：

- `demo`
- `test`
- `root`

默认演示密码：

```text
password
```

说明：

- 后端对种子账号做了兼容处理，若历史哈希与当前密码不一致，首次使用 `password` 登录时会自动修复。

## 主要接口

- 认证：`/api/auth/*`
- 学习空间：`/api/spaces/*`
- 学习计划：`/api/plans/*`
- 拍题与背诵分析：`/api/analyze/*`
- AI 助学团：`/api/assistant/*`
- 背诵文章：`/api/recite-articles/*`
- 错题本：`/api/wrongbook`
- 推荐题单：`/api/recommendations`
- 学习周报：`/api/reports/weekly`

其中拍题、背诵分析和 AI 助学团支持流式返回。

## 测试

### 后端测试

```powershell
cd backen
.\gradlew.bat test
```

### 前端测试

```powershell
cd front
.\gradlew.bat test
```

## 演示建议流程

推荐按下面顺序演示：

1. 登录演示账号
2. 进入学习空间并展示首页学习驾驶舱
3. 演示拍照搜题
4. 演示背诵检查
5. 展示错题本与推荐题单
6. 展示学习计划与小功能持久化
7. 演示 AI 助学团协作

## 说明

- 本项目当前以 Android 演示为主。
- 仓库中的 SQL 种子数据已按竞赛展示场景整理，可直接用于演示初始化。
- 若桌面图标或应用名称未及时更新，通常是设备缓存导致，卸载重装即可刷新。
