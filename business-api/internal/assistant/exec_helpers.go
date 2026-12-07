package assistant

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strconv"
	"strings"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

func (st *turnExecState) captureUsage(ev ai.HarnessEvent) {
	if ev.InputTokens > 0 || ev.OutputTokens > 0 || ev.CacheHitTokens > 0 {
		st.inputTokens = uint64(ev.InputTokens)
		st.outputTokens = uint64(ev.OutputTokens)
		st.cacheHitTokens = uint64(ev.CacheHitTokens)
		st.hasTokens = true
	}
}

func (st *turnExecState) applyFinalJSON(raw string) {
	if strings.TrimSpace(raw) == "" {
		return
	}
	var payload struct {
		Reply string `json:"reply"`
		Model string `json:"model"`
	}
	if err := json.Unmarshal([]byte(raw), &payload); err != nil {
		return
	}
	if payload.Reply != "" {
		st.reply.Reset()
		st.reply.WriteString(payload.Reply)
	}
	if payload.Model != "" {
		st.model = payload.Model
	}
}

func (st *turnExecState) recordToolCall(name, rawArgs string, now time.Time) {
	args := safeJSON(rawArgs)
	st.openTools[name] = openToolRec{
		startedAt: now,
		argsJSON:  args,
		argsHash:  cognorautil.SHA256Hex(string(args)),
	}
}

func (st *turnExecState) recordToolResult(runID, name, rawRes string, now time.Time) {
	open := st.openTools[name]
	delete(st.openTools, name)
	args := open.argsJSON
	if len(args) == 0 {
		args = json.RawMessage("{}")
	}
	hash := open.argsHash
	if hash == "" {
		hash = cognorautil.SHA256Hex(string(args))
	}
	var durPtr *uint64
	if !open.startedAt.IsZero() {
		ms := uint64(max(now.Sub(open.startedAt).Milliseconds(), 0))
		durPtr = &ms
	}
	status := "OK"
	var resObj struct {
		IsError bool `json:"isError"`
	}
	if err := json.Unmarshal([]byte(rawRes), &resObj); err == nil && resObj.IsError {
		status = "ERROR"
	}
	st.tools = append(st.tools, ToolInvocation{
		ID:            cognorautil.NewPrefixedID("tool"),
		RunID:         runID,
		ToolName:      name,
		Status:        status,
		ArgumentsJSON: args,
		ArgsHash:      hash,
		ResultJSON:    safeJSON(rawRes),
		DurationMs:    durPtr,
		CreatedAt:     now,
	})
}

func (st *turnExecState) fillMetrics(run *Run, now time.Time) {
	if st.model != "" {
		run.Model = st.model
	}
	if st.hasTokens {
		inTok, outTok, hitTok := st.inputTokens, st.outputTokens, st.cacheHitTokens
		run.InputTokens = &inTok
		run.OutputTokens = &outTok
		run.CacheHitTokens = &hitTok
	}
	if !st.firstTokenAt.IsZero() {
		ft := uint64(max(st.firstTokenAt.Sub(st.startedAt).Milliseconds(), 0))
		run.FirstTokenMs = &ft
	}
	tot := uint64(max(now.Sub(st.startedAt).Milliseconds(), 0))
	run.TotalMs = &tot
}

func toAISpaceContext(sp SpaceInfo) ai.SpaceContext {
	return ai.SpaceContext{
		PublicID:      sp.SpacePublicID,
		TemplateType:  sp.TemplateType,
		DisplayName:   sp.Name,
		AssistantName: sp.AssistantName,
		AssistantBio:  sp.AssistantBio,
		TargetDate:    sp.TargetDate,
		Goal:          sp.Goal,
	}
}

func autoTitleIfNeeded(currentTitle, userInput string) *string {
	cur := strings.TrimSpace(currentTitle)
	if cur != "" && cur != DefaultConvTitle {
		return nil
	}
	clean := strings.TrimSpace(strings.ReplaceAll(userInput, "\n", " "))
	if clean == "" {
		return nil
	}
	runes := []rune(clean)
	if len(runes) > AutoTitleRunes {
		clean = string(runes[:AutoTitleRunes])
	}
	return &clean
}

func safeJSON(raw string) json.RawMessage {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" || !json.Valid([]byte(trimmed)) {
		return json.RawMessage("{}")
	}
	return json.RawMessage(trimmed)
}

func mapErrCode(err error) string {
	var ae *apperr.Error
	if errors.As(err, &ae) {
		return strconv.Itoa(ae.Code)
	}
	if errors.Is(err, context.DeadlineExceeded) {
		return strconv.Itoa(apperr.CodeUpstreamTimeout)
	}
	return strconv.Itoa(apperr.CodeUpstreamFailed)
}

func parseInputPause(raw string) (string, string) {
	var body struct {
		Prompt string `json:"prompt"`
		Reason string `json:"reason"`
	}
	_ = json.Unmarshal([]byte(raw), &body)
	if strings.TrimSpace(body.Prompt) == "" {
		body.Prompt = "请补充继续处理所需的信息"
	}
	return strings.TrimSpace(body.Prompt), strings.TrimSpace(body.Reason)
}

func extractInputPrompt(cp json.RawMessage) string {
	if len(cp) == 0 {
		return ""
	}
	p, _ := parseInputPause(string(cp))
	return p
}

func buildInputPauseJSON(runID, prompt, reason string, deadline *time.Time) json.RawMessage {
	payload := map[string]any{
		"kind":   string(WaitingInput),
		"runId":  runID,
		"prompt": prompt,
	}
	if reason != "" {
		payload["reason"] = reason
	}
	if deadline != nil {
		payload["expiresAt"] = deadline.UTC().Format(time.RFC3339)
	}
	out, _ := marshalCanonical(payload)
	return out
}

func buildApprovalPauseJSON(pa PendingAction) json.RawMessage {
	var preview any = map[string]any{}
	if len(pa.PreviewJSON) > 0 {
		_ = json.Unmarshal(pa.PreviewJSON, &preview)
	}
	out, _ := marshalCanonical(map[string]any{
		"kind":             string(WaitingApproval),
		"approvalRequired": true,
		"runId":            pa.RunID,
		"sequenceNo":       pa.SequenceNo,
		"toolName":         pa.ToolName,
		"prompt":           approvalPromptFor(pa.ToolName),
		"preview":          preview,
		"expiresAt":        pa.ExpiresAt.UTC().Format(time.RFC3339),
		"actions":          []string{string(ActionApprove), string(ActionReject)},
	})
	return out
}

func approvalPromptFor(toolName string) string {
	switch toolName {
	case "plan_generate":
		return "AI 已生成学习计划草案，请确认是否创建到你的计划表"
	case "plan_delete_preview":
		return "该操作将删除指定学习计划及下属任务，请确认是否继续"
	default:
		return fmt.Sprintf("高风险操作 %s 需要你的明确确认", toolName)
	}
}
