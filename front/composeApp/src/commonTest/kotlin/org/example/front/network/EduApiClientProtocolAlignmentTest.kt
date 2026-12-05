package org.example.front.network

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.example.front.core.auth.AuthSession
import org.example.front.core.auth.AuthUser
import org.example.front.core.auth.AuthenticatedApiClient
import org.example.front.core.auth.DeviceIdProvider
import org.example.front.core.auth.SecureTokenStorage
import org.example.front.core.network.ApiErrorKind
import org.example.front.core.network.ApiException
import org.example.front.model.PhotoAnalyzeRequest
import org.example.front.model.PhotoJudgeRequest
import org.example.front.model.PlanPatchRequest
import org.example.front.model.QuickReaderMessage
import org.example.front.model.ReciteAnalyzeRequest
import org.example.front.model.SseStreamEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class EduApiClientProtocolAlignmentTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `cancelAssistantRun posts to runs cancel endpoint`() = runBlocking {
        var capturedMethod: HttpMethod? = null
        var capturedPath: String? = null
        val engine = MockEngine { request ->
            capturedMethod = request.method
            capturedPath = request.url.encodedPath
            respond(
                content = """
                    {
                      "code": 0,
                      "message": "OK",
                      "data": {
                        "runId": "run-cancel-1",
                        "conversationId": "conv-1",
                        "status": "CANCELLED",
                        "finishedAt": "2026-12-04T12:00:00Z"
                      },
                      "requestId": "req-cancel",
                      "timestamp": "2026-12-04T12:00:00Z"
                    }
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val authenticated = createAuthenticatedClient(engine)
        try {
            val api = EduApiClient(authenticated)
            val result = api.cancelAssistantRun("run-cancel-1")

            assertTrue(result.isSuccess)
            assertEquals(HttpMethod.Post, capturedMethod)
            assertEquals("/api/assistant/runs/run-cancel-1/cancel", capturedPath)
        } finally {
            authenticated.close()
        }
    }

    @Test
    fun `streamAssistantRun sends after_seq query and Last-Event-ID header and parses resyncing`() = runBlocking {
        var capturedMethod: HttpMethod? = null
        var capturedPathAndQuery: String? = null
        var capturedLastEventId: String? = null
        val engine = MockEngine { request ->
            capturedMethod = request.method
            capturedPathAndQuery = "${request.url.encodedPath}?${request.url.encodedQuery}"
            capturedLastEventId = request.headers["Last-Event-ID"]
            respond(
                content = """
                    id: 0
                    event: stage
                    data: {"event":"stage","requestId":"req-1","runId":"run-resume-1","seq":0,"stage":"resyncing"}

                    id: 25
                    event: final
                    data: {"event":"final","requestId":"req-1","runId":"run-resume-1","seq":25,"result":{"reply":"完整同步后的回答"}}

                    id: 26
                    event: done
                    data: {"event":"done","requestId":"req-1","runId":"run-resume-1","seq":26}

                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Text.EventStream.toString()),
            )
        }
        val authenticated = createAuthenticatedClient(engine)
        try {
            val api = EduApiClient(authenticated)
            val received = mutableListOf<SseStreamEvent>()
            val result = api.streamAssistantRun(runId = "run-resume-1", afterSeq = 7L) { event ->
                received += event
            }

            assertTrue(result.isSuccess)
            assertEquals(HttpMethod.Get, capturedMethod)
            assertEquals("/api/assistant/runs/run-resume-1/stream?after_seq=7", capturedPathAndQuery)
            assertEquals("7", capturedLastEventId)
            assertEquals(listOf("stage", "final", "done"), received.map { it.event })
            assertEquals("resyncing", received[0].stage)
            assertEquals(25L, received[1].seq)
            assertEquals("run-resume-1", received[1].runId)
        } finally {
            authenticated.close()
        }
    }

    @Test
    fun `streamQuickReaderChat sends stateless messages array without quickSessionId`() = runBlocking {
        var quickAiBody: JsonObject? = null
        var quickAiPath: String? = null
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/reading/materials" -> respond(
                    content = """
                        {
                          "code": 0,
                          "message": "OK",
                          "data": {
                            "items": [
                              {
                                "id": "MAT00000000000000000000001",
                                "title": "高等数学精讲",
                                "summary": "导数与微分",
                                "sourceType": "OFFICIAL",
                                "parseStatus": "READY",
                                "version": 1,
                                "progressPercent": 10.0,
                                "updatedAt": "2026-12-04T12:00:00Z"
                              }
                            ],
                            "page": 1,
                            "size": 20,
                            "total": 1,
                            "hasNext": false
                          },
                          "requestId": "req-mat",
                          "timestamp": "2026-12-04T12:00:00Z"
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )

                "/api/reading/materials/MAT00000000000000000000001/content" -> respond(
                    content = """
                        {
                          "code": 0,
                          "message": "OK",
                          "data": {
                            "material": {
                              "id": "MAT00000000000000000000001",
                              "title": "高等数学精讲",
                              "summary": "导数与微分",
                              "sourceType": "OFFICIAL",
                              "parseStatus": "READY",
                              "version": 1,
                              "progressPercent": 10.0,
                              "updatedAt": "2026-12-04T12:00:00Z"
                            },
                            "current": {
                              "id": "SEC00000000000000000000001",
                              "index": 0,
                              "pageNo": 1,
                              "title": "第一章",
                              "text": "导数是函数在某一点的变化率。",
                              "anchor": "sec_01:p1:0-14"
                            },
                            "progress": 10.0
                          },
                          "requestId": "req-content",
                          "timestamp": "2026-12-04T12:00:00Z"
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )

                "/api/reading/materials/MAT00000000000000000000001/quick-ai/stream" -> {
                    quickAiPath = request.url.encodedPath
                    val raw = request.body.toByteArray().decodeToString()
                    quickAiBody = json.parseToJsonElement(raw).jsonObject
                    respond(
                        content = """
                            id: 1
                            event: final
                            data: {"event":"final","seq":1,"reply":"结合上下文，导数刻画瞬时变化率。","anchor":"sec_01:p1:0-14","action":"EXPLAIN"}

                            id: 2
                            event: done
                            data: {"event":"done","seq":2}

                        """.trimIndent(),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Text.EventStream.toString()),
                    )
                }

                else -> error("unexpected request: ${request.url}")
            }
        }
        val authenticated = createAuthenticatedClient(engine)
        try {
            val api = EduApiClient(authenticated)
            val page = api.getSpaceCuratedContent(spaceId = 1L, userId = 1L).getOrThrow()
            val materialId = page.items.single().id

            val events = mutableListOf<SseStreamEvent>()
            val result = api.streamQuickReaderChat(
                materialId = materialId,
                selectedText = "导数是函数在某一点的变化率。",
                anchor = "sec_01:p1:0-14",
                question = "能举个物理例子吗？",
                action = "EXPLAIN",
                messages = listOf(
                    QuickReaderMessage(role = "user", content = "这段是什么意思？"),
                    QuickReaderMessage(role = "assistant", content = "导数表示瞬时变化率。"),
                ),
                onEvent = { events += it }
            )

            assertTrue(result.isSuccess)
            assertEquals("/api/reading/materials/MAT00000000000000000000001/quick-ai/stream", quickAiPath)
            val body = assertNotNull(quickAiBody)
            assertEquals("导数是函数在某一点的变化率。", body["selectedText"]?.jsonPrimitive?.content)
            assertEquals("sec_01:p1:0-14", body["anchor"]?.jsonPrimitive?.content)
            assertEquals("EXPLAIN", body["action"]?.jsonPrimitive?.content)
            assertEquals("能举个物理例子吗？", body["question"]?.jsonPrimitive?.content)
            assertFalse(body.containsKey("quickSessionId"))
            assertFalse(body.containsKey("clientRequestId"))
            val messages = body["messages"] as? JsonArray
            assertNotNull(messages)
            assertEquals(2, messages.size)
            assertEquals("user", (messages[0].jsonObject["role"] as JsonPrimitive).content)
            assertEquals("这段是什么意思？", (messages[0].jsonObject["content"] as JsonPrimitive).content)
            assertEquals("assistant", (messages[1].jsonObject["role"] as JsonPrimitive).content)
            assertEquals("导数表示瞬时变化率。", (messages[1].jsonObject["content"] as JsonPrimitive).content)
            assertEquals(listOf("final", "done"), events.map { it.event })
        } finally {
            authenticated.close()
        }
    }

    @Test
    fun `normal write returning 4092 fails once with friendly dedup message`() = runBlocking {
        var putCount = 0
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/reading/materials" -> respond(
                    content = """
                        {
                          "code": 0,
                          "message": "OK",
                          "data": {
                            "items": [
                              {
                                "id": "MAT00000000000000000000002",
                                "title": "线性代数",
                                "summary": "矩阵",
                                "sourceType": "OFFICIAL",
                                "parseStatus": "READY",
                                "version": 1,
                                "progressPercent": 0.0,
                                "updatedAt": "2026-12-04T12:00:00Z"
                              }
                            ],
                            "page": 1,
                            "size": 20,
                            "total": 1,
                            "hasNext": false
                          },
                          "requestId": "req-mat",
                          "timestamp": "2026-12-04T12:00:00Z"
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )

                "/api/reading/materials/MAT00000000000000000000002/content" -> respond(
                    content = """
                        {
                          "code": 0,
                          "message": "OK",
                          "data": {
                            "material": {
                              "id": "MAT00000000000000000000002",
                              "title": "线性代数",
                              "summary": "矩阵",
                              "sourceType": "OFFICIAL",
                              "parseStatus": "READY",
                              "version": 1,
                              "progressPercent": 0.0,
                              "updatedAt": "2026-12-04T12:00:00Z"
                            },
                            "current": {
                              "id": "SEC00000000000000000000002",
                              "index": 0,
                              "pageNo": 1,
                              "title": "第一章",
                              "text": "矩阵乘法不满足交换律。",
                              "anchor": "sec_01:p1:0-10"
                            },
                            "progress": 0.0
                          },
                          "requestId": "req-content",
                          "timestamp": "2026-12-04T12:00:00Z"
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )

                "/api/reading/materials/MAT00000000000000000000002/progress" -> {
                    putCount += 1
                    respond(
                        content = """
                            {
                              "code": 4092,
                              "message": "请勿重复提交",
                              "data": null,
                              "requestId": "req-dup",
                              "timestamp": "2026-12-04T12:00:00Z"
                            }
                        """.trimIndent(),
                        status = HttpStatusCode.Conflict,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }

                else -> error("unexpected request: ${request.url}")
            }
        }
        val authenticated = createAuthenticatedClient(engine)
        try {
            val api = EduApiClient(authenticated)
            val materialId = api.getSpaceCuratedContent(spaceId = 1L, userId = 1L).getOrThrow().items.single().id
            val result = api.saveReadingProgress(materialId, "sec_01:p1:0-10", 50.0)

            assertEquals(1, putCount)
            assertTrue(result.isFailure)
            val exception = result.exceptionOrNull() as? ApiException
            assertNotNull(exception)
            assertEquals(ApiErrorKind.IDEMPOTENCY_CONFLICT, exception.error.kind)
            assertEquals("请勿重复提交", exception.message)
        } finally {
            authenticated.close()
        }
    }

    @Test
    fun `getCurrentSpace 4091 envelope is recognized as no active space error`() = runBlocking {
        val engine = MockEngine { request ->
            assertEquals("/api/spaces/current", request.url.encodedPath)
            respond(
                content = """
                    {
                      "code": 4091,
                      "message": "请先创建或激活学习空间",
                      "data": null,
                      "requestId": "req-no-space",
                      "timestamp": "2026-12-05T05:00:00Z"
                    }
                """.trimIndent(),
                status = HttpStatusCode.Conflict,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val authenticated = createAuthenticatedClient(engine)
        try {
            val api = EduApiClient(authenticated)
            val result = api.getCurrentSpace(userId = 1L)

            assertTrue(result.isFailure)
            val error = result.exceptionOrNull()
            assertNotNull(error)
            assertTrue(api.isNoActiveSpaceError(error))
        } finally {
            authenticated.close()
        }
    }

    @Test
    fun `reading content endpoints forward sectionIndex and preserve previous and next sections`() = runBlocking {
        val capturedContentQueries = mutableListOf<String>()
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/reading/materials" -> respond(
                    content = """
                        {
                          "code": 0,
                          "message": "OK",
                          "data": {
                            "items": [
                              {
                                "id": "MAT00000000000000000000003",
                                "title": "概率论精讲",
                                "summary": "随机变量与分布",
                                "sourceType": "OFFICIAL",
                                "parseStatus": "READY",
                                "version": 1,
                                "progressPercent": 20.0,
                                "updatedAt": "2026-12-05T10:00:00Z"
                              }
                            ],
                            "page": 1,
                            "size": 20,
                            "total": 1,
                            "hasNext": false
                          },
                          "requestId": "req-mat-sec",
                          "timestamp": "2026-12-05T10:00:00Z"
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )

                "/api/reading/materials/MAT00000000000000000000003/content" -> {
                    val query = request.url.encodedQuery
                    capturedContentQueries += query
                    val idx = request.url.parameters["sectionIndex"]?.toIntOrNull() ?: 0
                    val bodyJson = if (idx == 1) {
                        """
                        {
                          "code": 0,
                          "message": "OK",
                          "data": {
                            "material": {
                              "id": "MAT00000000000000000000003",
                              "title": "概率论精讲",
                              "summary": "随机变量与分布",
                              "sourceType": "OFFICIAL",
                              "parseStatus": "READY",
                              "version": 1,
                              "progressPercent": 50.0,
                              "updatedAt": "2026-12-05T10:00:00Z"
                            },
                            "previous": {
                              "id": "SEC00000000000000000000010",
                              "index": 0,
                              "pageNo": 1,
                              "title": "第 1 节 随机事件",
                              "text": "第一节内容",
                              "anchor": "sec_01:p1:0-5"
                            },
                            "current": {
                              "id": "SEC00000000000000000000011",
                              "index": 1,
                              "pageNo": 2,
                              "title": "第 2 节 条件概率",
                              "text": "条件概率刻画在已知事件发生时的概率分布。",
                              "anchor": "sec_02:p2:0-20"
                            },
                            "next": {
                              "id": "SEC00000000000000000000012",
                              "index": 2,
                              "pageNo": 3,
                              "title": "第 3 节 独立性",
                              "text": "第三节内容",
                              "anchor": "sec_03:p3:0-5"
                            },
                            "progress": 50.0
                          },
                          "requestId": "req-sec-1",
                          "timestamp": "2026-12-05T10:00:00Z"
                        }
                        """.trimIndent()
                    } else {
                        """
                        {
                          "code": 0,
                          "message": "OK",
                          "data": {
                            "material": {
                              "id": "MAT00000000000000000000003",
                              "title": "概率论精讲",
                              "summary": "随机变量与分布",
                              "sourceType": "OFFICIAL",
                              "parseStatus": "READY",
                              "version": 1,
                              "progressPercent": 20.0,
                              "updatedAt": "2026-12-05T10:00:00Z"
                            },
                            "current": {
                              "id": "SEC00000000000000000000010",
                              "index": 0,
                              "pageNo": 1,
                              "title": "第 1 节 随机事件",
                              "text": "随机事件是样本空间的子集。",
                              "anchor": "sec_01:p1:0-13"
                            },
                            "next": {
                              "id": "SEC00000000000000000000011",
                              "index": 1,
                              "pageNo": 2,
                              "title": "第 2 节 条件概率",
                              "text": "第二节内容",
                              "anchor": "sec_02:p2:0-5"
                            },
                            "progress": 20.0
                          },
                          "requestId": "req-sec-0",
                          "timestamp": "2026-12-05T10:00:00Z"
                        }
                        """.trimIndent()
                    }
                    respond(
                        content = bodyJson,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }

                else -> error("unexpected request: ${request.url}")
            }
        }
        val authenticated = createAuthenticatedClient(engine)
        try {
            val api = EduApiClient(authenticated)
            val page = api.getSpaceCuratedContent(
                spaceId = 1L,
                userId = 1L,
                sectionIndex = 0
            ).getOrThrow()
            val item = page.items.single()
            assertEquals(0, item.sectionIndex)
            assertEquals("第 1 节 随机事件", item.sectionTitle)
            assertEquals(null, item.previousSection)
            assertEquals(1, item.nextSection?.index)
            assertEquals("第 2 节 条件概率", item.nextSection?.title)

            val section1 = api.getReadingMaterialContent(
                materialId = item.id,
                sectionIndex = 1
            ).getOrThrow()
            assertEquals(1, section1.sectionIndex)
            assertEquals("sec_02:p2:0-20", section1.anchor)
            assertEquals(0, section1.previousSection?.index)
            assertEquals("第 1 节 随机事件", section1.previousSection?.title)
            assertEquals(2, section1.nextSection?.index)
            assertEquals("第 3 节 独立性", section1.nextSection?.title)
            assertEquals(listOf("sectionIndex=0", "sectionIndex=1"), capturedContentQueries)
        } finally {
            authenticated.close()
        }
    }

    @Test
    fun `confirmReciteCheck sends json body with confirmed true and idempotencyKey`() = runBlocking {
        var capturedContentType: ContentType? = null
        var capturedIdempotencyHeader: String? = null
        var capturedBody: JsonObject? = null
        val engine = MockEngine { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/api/recite/checks/rec-sess-1/confirm", request.url.encodedPath)
            capturedContentType = request.body.contentType
            capturedIdempotencyHeader = request.headers["Idempotency-Key"]
            val raw = request.body.toByteArray().decodeToString()
            capturedBody = json.parseToJsonElement(raw).jsonObject
            respond(
                content = """
                    {
                      "code": 0,
                      "message": "OK",
                      "data": { "publicId": "rec-record-1" },
                      "requestId": "req-confirm",
                      "timestamp": "2026-12-05T10:00:00Z"
                    }
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val authenticated = createAuthenticatedClient(engine)
        try {
            val api = EduApiClient(authenticated)
            val result = api.confirmReciteCheck("rec-sess-1")
            assertTrue(result.isSuccess)
            assertEquals(ContentType.Application.Json, capturedContentType)
            val body = assertNotNull(capturedBody)
            assertTrue(body["confirmed"]?.jsonPrimitive?.boolean == true)
            val idemKey = body["idempotencyKey"]?.jsonPrimitive?.content.orEmpty()
            assertTrue(idemKey.isNotBlank())
            assertEquals(idemKey, capturedIdempotencyHeader)
        } finally {
            authenticated.close()
        }
    }

    @Test
    fun `streamReciteAnalyze rejects missing articleId without calling dead review route`() = runBlocking {
        var called = false
        val engine = MockEngine {
            called = true
            error("should not invoke HTTP when articleId is null")
        }
        val authenticated = createAuthenticatedClient(engine)
        try {
            val api = EduApiClient(authenticated)
            val result = api.streamReciteAnalyze(
                request = ReciteAnalyzeRequest(
                    userId = 1L,
                    articleId = null,
                    standardText = "标准文本",
                    asrText = "识别文本"
                ),
                onEvent = {}
            )
            assertTrue(result.isFailure)
            assertFalse(called)
        } finally {
            authenticated.close()
        }
    }

    @Test
    fun `analyzePhoto and analyzePhotoAnswer tolerate null knowledgeTags via coerceInputValues`() = runBlocking {
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/analyze/photo/question" -> respond(
                    content = """
                        {
                          "code": 0,
                          "message": "OK",
                          "data": {
                            "mode": "SOLVE",
                            "problemRecordId": "pr-1",
                            "judgeSessionId": "js-1",
                            "solution": {
                              "answer": "x = 2",
                              "analysis": "移项求解",
                              "knowledgeTags": null
                            }
                          },
                          "requestId": "req-solve",
                          "timestamp": "2026-12-05T10:00:00Z"
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )

                "/api/analyze/photo/answer" -> respond(
                    content = """
                        {
                          "code": 0,
                          "message": "OK",
                          "data": {
                            "mode": "JUDGE",
                            "problemRecordId": "pr-1",
                            "judgeSessionId": "js-1",
                            "isCorrect": true,
                            "score": 100,
                            "explanation": "解答正确",
                            "knowledgeTags": null
                          },
                          "requestId": "req-judge",
                          "timestamp": "2026-12-05T10:00:00Z"
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )

                else -> error("unexpected request: ${request.url}")
            }
        }
        val authenticated = createAuthenticatedClient(engine)
        try {
            val api = EduApiClient(authenticated)
            val solve = api.analyzePhoto(
                PhotoAnalyzeRequest(userId = 1L, questionText = "2x=4", ocrText = "")
            ).getOrThrow()
            assertEquals(emptyList(), solve.knowledgeTags)

            val judge = api.analyzePhotoAnswer(
                PhotoJudgeRequest(
                    userId = 1L,
                    questionText = "2x=4",
                    answerText = "x=2",
                    judgeSessionId = "js-1"
                )
            ).getOrThrow()
            assertEquals(emptyList(), judge.knowledgeTags)
        } finally {
            authenticated.close()
        }
    }

    @Test
    fun `patchPlan sends startDate and planType and matches edited second task after id rotation`() = runBlocking {
        var patchBody: JsonObject? = null
        val engine = MockEngine { request ->
            when {
                request.method == HttpMethod.Get && request.url.encodedPath == "/api/plans/week" -> respond(
                    content = """
                        {
                          "code": 0,
                          "message": "OK",
                          "data": {
                            "weekStart": "2026-12-01",
                            "weekEnd": "2026-12-07",
                            "tasks": [
                              {
                                "publicId": "tsk-old-1",
                                "planPublicId": "pln-multi-1",
                                "title": "任务一",
                                "date": "2026-12-04",
                                "startTime": "09:00",
                                "endTime": "10:00",
                                "type": "DAILY",
                                "note": "",
                                "isCompleted": false,
                                "status": "PENDING"
                              },
                              {
                                "publicId": "tsk-old-2",
                                "planPublicId": "pln-multi-1",
                                "title": "任务二",
                                "date": "2026-12-05",
                                "startTime": "14:00",
                                "endTime": "15:00",
                                "type": "DAILY",
                                "note": "",
                                "isCompleted": false,
                                "status": "PENDING"
                              }
                            ]
                          },
                          "requestId": "req-week",
                          "timestamp": "2026-12-05T10:00:00Z"
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )

                request.method == HttpMethod.Patch && request.url.encodedPath == "/api/plans/pln-multi-1" -> {
                    patchBody = json.parseToJsonElement(
                        request.body.toByteArray().decodeToString()
                    ).jsonObject
                    respond(
                        content = """
                            {
                              "code": 0,
                              "message": "OK",
                              "data": {
                                "publicId": "pln-multi-1",
                                "title": "任务二（改期）",
                                "planType": "WEEKLY",
                                "startDate": "2026-12-02",
                                "endDate": "2026-12-06",
                                "status": "PENDING",
                                "isLongTerm": false,
                                "tasks": [
                                  {
                                    "publicId": "tsk-new-1",
                                    "planPublicId": "pln-multi-1",
                                    "title": "任务一",
                                    "date": "2026-12-04",
                                    "startTime": "09:00",
                                    "endTime": "10:00",
                                    "type": "DAILY",
                                    "note": "",
                                    "isCompleted": false,
                                    "status": "PENDING"
                                  },
                                  {
                                    "publicId": "tsk-new-2",
                                    "planPublicId": "pln-multi-1",
                                    "title": "任务二（改期）",
                                    "date": "2026-12-02",
                                    "startTime": "14:00",
                                    "endTime": "15:00",
                                    "type": "WEEKLY",
                                    "note": "",
                                    "isCompleted": false,
                                    "status": "PENDING"
                                  }
                                ]
                              },
                              "requestId": "req-patch",
                              "timestamp": "2026-12-05T10:00:00Z"
                            }
                        """.trimIndent(),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }

                else -> error("unexpected request: ${request.method} ${request.url}")
            }
        }
        val authenticated = createAuthenticatedClient(engine)
        try {
            val api = EduApiClient(authenticated)
            val week = api.getWeekPlans(userId = 1L, weekStart = "2026-12-01").getOrThrow().tasks
            val secondTask = week.first { it.title == "任务二" }

            val updated = api.patchPlan(
                planId = secondTask.id,
                request = PlanPatchRequest(
                    userId = 1L,
                    title = "任务二（改期）",
                    planType = "WEEKLY",
                    startDate = "2026-12-02",
                    endDate = "2026-12-06"
                )
            ).getOrThrow()

            val body = assertNotNull(patchBody)
            assertEquals("2026-12-02", body["startDate"]?.jsonPrimitive?.content)
            assertEquals("WEEKLY", body["planType"]?.jsonPrimitive?.content)
            assertEquals("2026-12-06", body["endDate"]?.jsonPrimitive?.content)
            assertEquals("任务二（改期）", updated.title)
            assertEquals("WEEKLY", updated.planType)
            assertEquals("2026-12-02", updated.startDate)
        } finally {
            authenticated.close()
        }
    }

    private fun createAuthenticatedClient(engine: MockEngine): AuthenticatedApiClient {
        val storage = object : SecureTokenStorage {
            private var session: AuthSession? = AuthSession(
                accessToken = "test-access-token",
                refreshToken = "test-refresh-token",
                accessTokenExpiresIn = 3600L,
                user = AuthUser(
                    publicId = "user-1",
                    username = "tester",
                    displayName = "Tester",
                    avatarKey = "book",
                ),
            )

            override suspend fun readSession(): AuthSession? = session
            override suspend fun saveSession(session: AuthSession) {
                this.session = session
            }

            override suspend fun clearSession() {
                session = null
            }
        }
        val deviceIdProvider = object : DeviceIdProvider {
            override suspend fun getOrCreateDeviceId(): String = "device-test"
        }
        return AuthenticatedApiClient.create(
            storage = storage,
            deviceIdProvider = deviceIdProvider,
            engine = engine,
            baseUrl = "http://business.test",
        )
    }
}
