//go:build live_llm

package composition_test

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"image"
	"image/color"
	"image/png"
	"io"
	"net/http"
	"os"
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

type liveClient struct {
	baseURL string
	token   string
	http    *http.Client
}

type liveSSEFrame struct {
	ID    int64
	Event string
	Data  string
}

func newLiveClient(t *testing.T) *liveClient {
	t.Helper()
	if strings.TrimSpace(os.Getenv("RUN_LIVE_LLM_TESTS")) != "1" {
		t.Skip("set RUN_LIVE_LLM_TESTS=1 to run Tier 3 live DeepSeek E2E tests")
	}
	baseURL := strings.TrimRight(strings.TrimSpace(os.Getenv("TIER3_BASE_URL")), "/")
	if baseURL == "" {
		baseURL = "http://127.0.0.1:18080"
	}
	return &liveClient{
		baseURL: baseURL,
		http:    &http.Client{Timeout: 180 * time.Second},
	}
}

func (c *liveClient) doJSON(t *testing.T, method, path string, body any) (int, []byte) {
	t.Helper()
	var rdr io.Reader
	if body != nil {
		raw, err := json.Marshal(body)
		if err != nil {
			t.Fatalf("marshal %s %s: %v", method, path, err)
		}
		rdr = bytes.NewReader(raw)
	}
	req, err := http.NewRequestWithContext(context.Background(), method, c.baseURL+path, rdr)
	if err != nil {
		t.Fatalf("new req %s %s: %v", method, path, err)
	}
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	if c.token != "" {
		req.Header.Set("Authorization", "Bearer "+c.token)
	}
	resp, err := c.http.Do(req)
	if err != nil {
		t.Fatalf("%s %s failed: %v", method, path, err)
	}
	defer func() { _ = resp.Body.Close() }()
	raw, err := io.ReadAll(resp.Body)
	if err != nil {
		t.Fatalf("read %s %s: %v", method, path, err)
	}
	return resp.StatusCode, raw
}

func (c *liveClient) doSSE(t *testing.T, method, path string, body any) (int, string, []liveSSEFrame) {
	t.Helper()
	status, raw := c.doJSON(t, method, path, body)
	text := string(raw)
	return status, text, parseLiveSSE(text)
}

func (c *liveClient) registerAndInitSpace(t *testing.T) (string, string) {
	t.Helper()
	uname := fmt.Sprintf("t3live_%d", time.Now().UnixNano()%1_000_000_000)
	st, raw := c.doJSON(t, http.MethodPost, "/api/auth/register", map[string]any{
		"username":    uname,
		"password":    "LiveTier3!2026",
		"displayName": "DeepSeek联调",
		"deviceId":    "dev-" + uname,
	})
	if st != http.StatusOK {
		t.Fatalf("register status=%d body=%s", st, string(raw))
	}
	var regEnv struct {
		Data struct {
			AccessToken string `json:"accessToken"`
			User        struct {
				PublicID string `json:"publicId"`
			} `json:"user"`
		} `json:"data"`
	}
	if err := json.Unmarshal(raw, &regEnv); err != nil || regEnv.Data.AccessToken == "" {
		t.Fatalf("decode register: %v body=%s", err, string(raw))
	}
	c.token = regEnv.Data.AccessToken

	spSt, spRaw := c.doJSON(t, http.MethodPost, "/api/spaces", map[string]any{
		"name":         "考研冲刺空间",
		"templateType": "考研",
		"goal":         "考研数学与英语高分上岸",
	})
	if spSt != http.StatusOK {
		t.Fatalf("create space status=%d body=%s", spSt, string(spRaw))
	}
	var spEnv struct {
		Data struct {
			ID string `json:"id"`
		} `json:"data"`
	}
	if err := json.Unmarshal(spRaw, &spEnv); err != nil || spEnv.Data.ID == "" {
		t.Fatalf("decode space: %v body=%s", err, string(spRaw))
	}
	return regEnv.Data.User.PublicID, spEnv.Data.ID
}

func (c *liveClient) createConv(t *testing.T, title string) string {
	t.Helper()
	st, raw := c.doJSON(t, http.MethodPost, "/api/assistant/conversations", map[string]any{
		"title": title,
	})
	if st != http.StatusOK {
		t.Fatalf("create conv status=%d body=%s", st, string(raw))
	}
	var env struct {
		Data struct {
			ID string `json:"id"`
		} `json:"data"`
	}
	if err := json.Unmarshal(raw, &env); err != nil || env.Data.ID == "" {
		t.Fatalf("decode conv: %v body=%s", err, string(raw))
	}
	return env.Data.ID
}

func TestTier3LiveDeepSeekSixCases(t *testing.T) {
	cli := newLiveClient(t)
	st, raw := cli.doJSON(t, http.MethodGet, "/readyz", nil)
	if st != http.StatusOK {
		t.Fatalf("/readyz status=%d body=%s", st, string(raw))
	}
	userID, spaceID := cli.registerAndInitSpace(t)
	t.Logf("Tier 3 actor=%s space=%s baseURL=%s", userID, spaceID, cli.baseURL)

	t.Run("Case1_TwoTurnContinuousConversation", func(t *testing.T) {
		runTier3Case1TwoTurn(t, cli)
	})
	t.Run("Case2_ReadOnlyReverseToolCallback", func(t *testing.T) {
		runTier3Case2ToolCallback(t, cli)
	})
	t.Run("Case3_PlanGenerateApprovalAndSummary", func(t *testing.T) {
		runTier3Case3ApprovalSingleTx(t, cli)
	})
	t.Run("Case4_ThreeStructuredJSONOutputs", func(t *testing.T) {
		runTier3Case4StructuredJSON(t, cli)
	})
	t.Run("Case5_PhotoSolveJudgeAndWrongbook", func(t *testing.T) {
		runTier3Case5PhotoWorkflow(t, cli)
	})
	t.Run("Case6_MidStreamCancel", func(t *testing.T) {
		runTier3Case6CancelRun(t, cli)
	})
}

func runTier3Case1TwoTurn(t *testing.T, cli *liveClient) {
	t.Helper()
	convID := cli.createConv(t, "两轮连续对话")

	st1, raw1, frames1 := cli.doSSE(t, http.MethodPost, "/api/assistant/conversations/"+convID+"/messages/stream",
		map[string]any{
			"content":         "你好，请用两句话简要说明考研数学一包含哪三个主要科目。",
			"clientMessageId": cognorautil.NewPublicID(),
		})
	if st1 != http.StatusOK {
		t.Fatalf("turn1 status=%d body=%s", st1, raw1)
	}
	reply1 := assertAssistantCompleted(t, frames1, raw1)
	assertMonotonicSSEIDs(t, frames1)
	t.Logf("Case1 turn1 frames=%d reply_len=%d", len(frames1), len([]rune(reply1)))

	st2, raw2, frames2 := cli.doSSE(t, http.MethodPost, "/api/assistant/conversations/"+convID+"/messages/stream",
		map[string]any{
			"content":         "承接上一轮，这三个科目里通常最先从哪一科开始复习？请一句话回答。",
			"clientMessageId": cognorautil.NewPublicID(),
		})
	if st2 != http.StatusOK {
		t.Fatalf("turn2 status=%d body=%s", st2, raw2)
	}
	reply2 := assertAssistantCompleted(t, frames2, raw2)
	assertMonotonicSSEIDs(t, frames2)
	t.Logf("Case1 turn2 frames=%d reply_len=%d", len(frames2), len([]rune(reply2)))

	msgSt, msgRaw := cli.doJSON(t, http.MethodGet, "/api/assistant/conversations/"+convID+"/messages", nil)
	if msgSt != http.StatusOK {
		t.Fatalf("list messages status=%d body=%s", msgSt, string(msgRaw))
	}
	var msgEnv struct {
		Data struct {
			Items []struct {
				Role string `json:"role"`
			} `json:"items"`
		} `json:"data"`
	}
	if err := json.Unmarshal(msgRaw, &msgEnv); err != nil || len(msgEnv.Data.Items) < 4 {
		t.Fatalf("expected >=4 persisted messages, got %d body=%s", len(msgEnv.Data.Items), string(msgRaw))
	}
}

func runTier3Case2ToolCallback(t *testing.T, cli *liveClient) {
	t.Helper()
	today := time.Now().In(time.FixedZone("Asia/Shanghai", 8*3600)).Format("2006-01-02")
	endDay := time.Now().In(time.FixedZone("Asia/Shanghai", 8*3600)).AddDate(0, 0, 2).Format("2006-01-02")
	pSt, pRaw := cli.doJSON(t, http.MethodPost, "/api/plans", map[string]any{
		"title":       "高数极限强化专项周计划",
		"description": "集中突破泰勒公式与等价无穷小",
		"planType":    "STUDY",
		"startDate":   today,
		"endDate":     endDay,
		"tasks": []map[string]any{{
			"title":           "刷完极限经典30题",
			"date":            today,
			"durationMinutes": 60,
			"type":            "STUDY",
		}},
	})
	if pSt != http.StatusOK {
		t.Fatalf("create sample plan status=%d body=%s", pSt, string(pRaw))
	}

	convID := cli.createConv(t, "反向只读工具查询")
	st, raw, frames := cli.doSSE(t, http.MethodPost, "/api/assistant/conversations/"+convID+"/messages/stream",
		map[string]any{
			"content":         "请调用工具查询我当前这周的学习计划，告诉我已有计划的完整标题和今天的任务名称。",
			"clientMessageId": cognorautil.NewPublicID(),
		})
	if st != http.StatusOK {
		t.Fatalf("tool turn status=%d body=%s", st, raw)
	}
	reply := assertAssistantCompleted(t, frames, raw)
	if !hasSSEEvent(frames, "tool_call", "plan_query") || !hasSSEEvent(frames, "tool_result", "plan_query") {
		t.Fatalf("expected plan_query tool_call & tool_result in SSE:\n%s", raw)
	}
	if !strings.Contains(reply, "极限") {
		t.Fatalf("expected reply to reference created plan, got: %s", reply)
	}
	t.Logf("Case2 plan_query callback verified; reply_len=%d", len([]rune(reply)))
}

func runTier3Case3ApprovalSingleTx(t *testing.T, cli *liveClient) {
	t.Helper()
	convID := cli.createConv(t, "计划生成与单事务审批")
	st, raw, frames := cli.doSSE(t, http.MethodPost, "/api/assistant/conversations/"+convID+"/messages/stream",
		map[string]any{
			"content":         "请帮我制定学习计划：3天英语阅读冲刺，每天练2篇真题阅读、每次60分钟，请直接发起审批草案。",
			"clientMessageId": cognorautil.NewPublicID(),
		})
	if st != http.StatusOK {
		t.Fatalf("approval turn status=%d body=%s", st, raw)
	}
	runID, seqNo := waitOrResumeToApproval(t, cli, convID, frames, raw)

	aSt, aRaw, aFrames := cli.doSSE(t, http.MethodPost,
		fmt.Sprintf("/api/assistant/conversations/%s/runs/%s/approval", convID, runID),
		map[string]any{"decision": "APPROVE", "sequenceNo": seqNo})
	if aSt != http.StatusOK {
		t.Fatalf("approval stream status=%d body=%s", aSt, aRaw)
	}
	summary := assertAssistantCompleted(t, aFrames, aRaw)
	t.Logf("Case3 approval summary reply_len=%d", len([]rune(summary)))

	wSt, wRaw := cli.doJSON(t, http.MethodGet, "/api/plans/week", nil)
	if wSt != http.StatusOK {
		t.Fatalf("week plans status=%d body=%s", wSt, string(wRaw))
	}
	var wEnv struct {
		Data struct {
			Tasks []struct {
				PublicID     string `json:"publicId"`
				PlanPublicID string `json:"planPublicId"`
				Title        string `json:"title"`
			} `json:"tasks"`
		} `json:"data"`
	}
	if err := json.Unmarshal(wRaw, &wEnv); err != nil {
		t.Fatalf("decode week plans: %v", err)
	}
	planIDs := make(map[string]int)
	for _, tk := range wEnv.Data.Tasks {
		planIDs[tk.PlanPublicID]++
	}
	if len(planIDs) < 2 || len(wEnv.Data.Tasks) < 2 {
		t.Fatalf("expected newly approved AI plan & tasks persisted, got plans=%v body=%s", planIDs, string(wRaw))
	}
	t.Logf("Case3 persisted plans=%d total_tasks=%d", len(planIDs), len(wEnv.Data.Tasks))
}

func waitOrResumeToApproval(
	t *testing.T,
	cli *liveClient,
	convID string,
	frames []liveSSEFrame,
	raw string,
) (string, uint32) {
	t.Helper()
	if hasSSEEvent(frames, "input_required", "INPUT") {
		det := fetchConvDetail(t, cli, convID)
		if det.ActiveRunID == "" {
			t.Fatalf("expected activeRunId on WAITING_INPUT: %s", raw)
		}
		rSt, rRaw, rFrames := cli.doSSE(t, http.MethodPost, "/api/assistant/runs/"+det.ActiveRunID+"/resume/stream",
			map[string]any{
				"conversationId":  convID,
				"content":         "每天晚上20:00学习60分钟，不需要额外信息，请立即生成3天计划草案并发起审批。",
				"clientMessageId": cognorautil.NewPublicID(),
			})
		if rSt != http.StatusOK {
			t.Fatalf("resume stream status=%d body=%s", rSt, rRaw)
		}
		frames, raw = rFrames, rRaw
	}
	if !hasSSEEvent(frames, "input_required", "APPROVAL") {
		t.Fatalf("expected input_required(APPROVAL) in SSE:\n%s", raw)
	}
	det := fetchConvDetail(t, cli, convID)
	if det.PendingApproval == nil || det.PendingApproval.RunID == "" || det.PendingApproval.SequenceNo == 0 {
		t.Fatalf("expected pendingApproval on conv detail, got: %+v", det)
	}
	return det.PendingApproval.RunID, det.PendingApproval.SequenceNo
}

func runTier3Case4StructuredJSON(t *testing.T, cli *liveClient) {
	t.Helper()
	// 4a. Weekly report interpret stream.
	rSt, rRaw, rFrames := cli.doSSE(t, http.MethodPost, "/api/reports/weekly/interpret/stream", map[string]any{})
	if rSt != http.StatusOK || !hasSSEEvent(rFrames, "final", "") || !hasSSEEvent(rFrames, "done", "") {
		t.Fatalf("weekly report interpret failed: status=%d\n%s", rSt, rRaw)
	}
	t.Logf("Case4a weekly report interpret frames=%d", len(rFrames))

	// 4b. Recommendations generate.
	gSt, gRaw := cli.doJSON(t, http.MethodPost, "/api/recommendations/generate", map[string]any{
		"knowledgeTags": []string{"高等数学极限"},
		"count":         2,
		"source":        "AI",
	})
	if gSt != http.StatusOK {
		t.Fatalf("recommendations generate status=%d body=%s", gSt, string(gRaw))
	}
	var gEnv struct {
		Data struct {
			Items []struct {
				PublicID string `json:"publicId"`
				Question string `json:"question"`
			} `json:"items"`
		} `json:"data"`
	}
	if err := json.Unmarshal(gRaw, &gEnv); err != nil || len(gEnv.Data.Items) == 0 || gEnv.Data.Items[0].Question == "" {
		t.Fatalf("invalid recommendations payload: %s", string(gRaw))
	}
	t.Logf("Case4b recommendations generated=%d", len(gEnv.Data.Items))

	// 4c. Wrongbook OCR cleanup.
	cSt, cRaw := cli.doJSON(t, http.MethodPost, "/api/wrongbook/cleanup", map[string]any{
		"sourceRecordId": cognorautil.NewPublicID(),
		"rawText":        "求 lim(x->0) sln(x)/x 的极限值，结果等于 l。",
		"textKind":       "QUESTION",
	})
	if cSt != http.StatusOK {
		t.Fatalf("wrongbook cleanup status=%d body=%s", cSt, string(cRaw))
	}
	var cEnv struct {
		Data struct {
			CorrectedText string  `json:"correctedText"`
			Confidence    float64 `json:"confidence"`
		} `json:"data"`
	}
	if err := json.Unmarshal(cRaw, &cEnv); err != nil || strings.TrimSpace(cEnv.Data.CorrectedText) == "" {
		t.Fatalf("invalid cleanup payload: %s", string(cRaw))
	}
	t.Logf("Case4c cleanup corrected=%q conf=%.2f", cEnv.Data.CorrectedText, cEnv.Data.Confidence)
}

func runTier3Case5PhotoWorkflow(t *testing.T, cli *liveClient) {
	t.Helper()
	qB64 := base64.StdEncoding.EncodeToString(renderMathPNG("12 + 23 = ?"))
	sSt, sRaw, sFrames := cli.doSSE(t, http.MethodPost, "/api/analyze/photo/question/stream", map[string]any{
		"imageBase64": qB64,
		"mimeType":    "image/png",
	})
	if sSt != http.StatusOK || !hasSSEEvent(sFrames, "final", "") || !hasSSEEvent(sFrames, "done", "") {
		t.Fatalf("photo solve stream failed: status=%d\n%s", sSt, sRaw)
	}
	var solveFinal struct {
		Result struct {
			ProblemRecordID string `json:"problemRecordId"`
			JudgeSessionID  string `json:"judgeSessionId"`
			QuestionText    string `json:"questionText"`
			Solution        struct {
				Answer string `json:"answer"`
			} `json:"solution"`
		} `json:"result"`
	}
	decodeFinalFrame(t, sFrames, &solveFinal)
	res := solveFinal.Result
	if res.ProblemRecordID == "" || res.JudgeSessionID == "" || strings.TrimSpace(res.Solution.Answer) == "" {
		t.Fatalf("incomplete photo solve result: %+v", res)
	}
	t.Logf("Case5 solve record=%s session=%s q=%q ans=%q",
		res.ProblemRecordID, res.JudgeSessionID, res.QuestionText, res.Solution.Answer)

	aB64 := base64.StdEncoding.EncodeToString(renderMathPNG("35"))
	jSt, jRaw, jFrames := cli.doSSE(t, http.MethodPost, "/api/analyze/photo/answer/stream", map[string]any{
		"judgeSessionId": res.JudgeSessionID,
		"imageBase64":    aB64,
		"mimeType":       "image/png",
	})
	if jSt != http.StatusOK || !hasSSEEvent(jFrames, "final", "") || !hasSSEEvent(jFrames, "done", "") {
		t.Fatalf("photo judge stream failed: status=%d\n%s", jSt, jRaw)
	}
	// Repeat judge must fail (Redis photo_ref deleted / session consumed).
	dupSt, dupRaw := cli.doJSON(t, http.MethodPost, "/api/analyze/photo/answer", map[string]any{
		"judgeSessionId": res.JudgeSessionID,
		"imageBase64":    aB64,
		"mimeType":       "image/png",
	})
	if dupSt < http.StatusBadRequest {
		t.Fatalf("expected repeat judge to fail after ref delete, got %d %s", dupSt, string(dupRaw))
	}

	wSt, wRaw := cli.doJSON(t, http.MethodPost, "/api/wrongbook/photo/add", map[string]any{
		"itemId":         "photo_" + res.ProblemRecordID,
		"sourceRecordId": res.ProblemRecordID,
		"knowledgeTag":   "整数加法",
		"questionText":   res.QuestionText,
		"wrongAnswer":    "34",
		"correctAnswer":  "35",
	})
	if wSt != http.StatusOK || !strings.Contains(string(wRaw), `"publicId"`) {
		t.Fatalf("wrongbook photo add status=%d body=%s", wSt, string(wRaw))
	}
	// Verify stored photo record contains zero base64 image bytes.
	recSt, recRaw := cli.doJSON(t, http.MethodGet, "/api/photo/records/"+res.ProblemRecordID, nil)
	if recSt != http.StatusOK || strings.Contains(string(recRaw), qB64[:24]) {
		t.Fatalf("photo record check failed or leaked image bytes: status=%d", recSt)
	}
}

func runTier3Case6CancelRun(t *testing.T, cli *liveClient) {
	t.Helper()
	convID := cli.createConv(t, "流式取消验证")
	streamDone := make(chan struct{})
	tg := cognorautil.NewTaskGroup(nil)
	tg.Go(context.Background(), "tier3-long-stream", func(_ context.Context) {
		defer close(streamDone)
		_, _, _ = cli.doSSE(t, http.MethodPost, "/api/assistant/conversations/"+convID+"/messages/stream",
			map[string]any{
				"content":         "请非常详细地分10个章节系统讲解微积分全部定理、证明推导过程与20道典型考研真题，每章不少于400字。",
				"clientMessageId": cognorautil.NewPublicID(),
			})
	})

	runID := pollActiveRunID(t, cli, convID, 15*time.Second)
	time.Sleep(400 * time.Millisecond)

	cSt, cRaw := cli.doJSON(t, http.MethodPost, "/api/assistant/runs/"+runID+"/cancel", nil)
	if cSt != http.StatusOK || !strings.Contains(string(cRaw), `"status":"CANCELLED"`) {
		t.Fatalf("cancel run status=%d body=%s", cSt, string(cRaw))
	}
	select {
	case <-streamDone:
	case <-time.After(10 * time.Second):
		t.Fatalf("cancelled stream did not exit within 10s")
	}
	tg.Wait()
	t.Logf("Case6 run=%s cancelled cleanly", runID)
}

type convDetailResp struct {
	ActiveRunID     string `json:"activeRunId"`
	PendingApproval *struct {
		RunID      string `json:"runId"`
		SequenceNo uint32 `json:"sequenceNo"`
	} `json:"pendingApproval"`
}

func fetchConvDetail(t *testing.T, cli *liveClient, convID string) convDetailResp {
	t.Helper()
	st, raw := cli.doJSON(t, http.MethodGet, "/api/assistant/conversations/"+convID, nil)
	if st != http.StatusOK {
		t.Fatalf("get conv detail status=%d body=%s", st, string(raw))
	}
	var env struct {
		Data convDetailResp `json:"data"`
	}
	if err := json.Unmarshal(raw, &env); err != nil {
		t.Fatalf("decode conv detail: %v body=%s", err, string(raw))
	}
	return env.Data
}

func pollActiveRunID(t *testing.T, cli *liveClient, convID string, timeout time.Duration) string {
	t.Helper()
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		det := fetchConvDetail(t, cli, convID)
		if det.ActiveRunID != "" {
			return det.ActiveRunID
		}
		time.Sleep(100 * time.Millisecond)
	}
	t.Fatalf("activeRunId never appeared for conv %s within %v", convID, timeout)
	return ""
}

func parseLiveSSE(raw string) []liveSSEFrame {
	var out []liveSSEFrame
	for _, block := range strings.Split(strings.ReplaceAll(raw, "\r\n", "\n"), "\n\n") {
		block = strings.TrimSpace(block)
		if block == "" {
			continue
		}
		var f liveSSEFrame
		for _, line := range strings.Split(block, "\n") {
			switch {
			case strings.HasPrefix(line, "id:"):
				v, _ := strconv.ParseInt(strings.TrimSpace(strings.TrimPrefix(line, "id:")), 10, 64)
				f.ID = v
			case strings.HasPrefix(line, "event:"):
				f.Event = strings.TrimSpace(strings.TrimPrefix(line, "event:"))
			case strings.HasPrefix(line, "data:"):
				f.Data = strings.TrimSpace(strings.TrimPrefix(line, "data:"))
			}
		}
		if f.Event != "" || f.Data != "" {
			out = append(out, f)
		}
	}
	return out
}

func assertAssistantCompleted(t *testing.T, frames []liveSSEFrame, raw string) string {
	t.Helper()
	if !hasSSEEvent(frames, "final", "") || !hasSSEEvent(frames, "done", "") {
		t.Fatalf("expected final + done SSE events, got:\n%s", raw)
	}
	var fin struct {
		Result struct {
			Reply   string `json:"reply"`
			Content string `json:"content"`
		} `json:"result"`
	}
	decodeFinalFrame(t, frames, &fin)
	reply := strings.TrimSpace(fin.Result.Reply)
	if reply == "" {
		reply = strings.TrimSpace(fin.Result.Content)
	}
	if reply == "" {
		t.Fatalf("empty final reply in SSE:\n%s", raw)
	}
	return reply
}

func assertMonotonicSSEIDs(t *testing.T, frames []liveSSEFrame) {
	t.Helper()
	var prev int64
	for _, f := range frames {
		if f.Event == "heartbeat" {
			continue
		}
		if f.ID <= prev {
			t.Fatalf("non-monotonic SSE id %d after %d on event %s", f.ID, prev, f.Event)
		}
		prev = f.ID
	}
}

func hasSSEEvent(frames []liveSSEFrame, event, substr string) bool {
	for _, f := range frames {
		if f.Event == event && (substr == "" || strings.Contains(f.Data, substr)) {
			return true
		}
	}
	return false
}

func decodeFinalFrame(t *testing.T, frames []liveSSEFrame, dst any) {
	t.Helper()
	for _, f := range frames {
		if f.Event == "final" {
			if err := json.Unmarshal([]byte(f.Data), dst); err != nil {
				t.Fatalf("decode final SSE data %s: %v", f.Data, err)
			}
			return
		}
	}
	t.Fatalf("final SSE frame not found")
}

// renderMathPNG renders crisp high-contrast black-on-white math digits/operators for local RapidOCR.
func renderMathPNG(text string) []byte {
	glyphs := map[rune][7]string{
		'0': {"01110", "10001", "10011", "10101", "11001", "10001", "01110"},
		'1': {"00100", "01100", "00100", "00100", "00100", "00100", "01110"},
		'2': {"01110", "10001", "00001", "00110", "01000", "10000", "11111"},
		'3': {"11110", "00001", "00001", "01110", "00001", "00001", "11110"},
		'4': {"00010", "00110", "01010", "10010", "11111", "00010", "00010"},
		'5': {"11111", "10000", "11110", "00001", "00001", "10001", "01110"},
		'+': {"00000", "00100", "00100", "11111", "00100", "00100", "00000"},
		'=': {"00000", "00000", "11111", "00000", "11111", "00000", "00000"},
		'?': {"01110", "10001", "00001", "00110", "00100", "00000", "00100"},
		' ': {"00000", "00000", "00000", "00000", "00000", "00000", "00000"},
	}
	scale := 10
	pad := 40
	stepX := 6 * scale
	runes := []rune(text)
	w := pad*2 + len(runes)*stepX
	h := pad*2 + 7*scale
	img := image.NewRGBA(image.Rect(0, 0, w, h))
	white := color.RGBA{R: 255, G: 255, B: 255, A: 255}
	black := color.RGBA{R: 0, G: 0, B: 0, A: 255}
	for y := 0; y < h; y++ {
		for x := 0; x < w; x++ {
			img.SetRGBA(x, y, white)
		}
	}
	for idx, ch := range runes {
		g := glyphs[ch]
		baseX := pad + idx*stepX
		for row, bits := range g {
			for col, bit := range bits {
				if bit == '1' {
					fillRect(img, baseX+col*scale, pad+row*scale, scale, black)
				}
			}
		}
	}
	var buf bytes.Buffer
	_ = png.Encode(&buf, img)
	return buf.Bytes()
}

func fillRect(img *image.RGBA, x0, y0, size int, c color.RGBA) {
	for dy := 0; dy < size; dy++ {
		for dx := 0; dx < size; dx++ {
			img.SetRGBA(x0+dx, y0+dy, c)
		}
	}
}
