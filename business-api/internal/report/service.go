package report

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

const defaultTZName = "Asia/Shanghai"

// Deps 汇总周报业务服务所需依赖。
type Deps struct {
	Repo     Repository
	Spaces   SpaceResolver
	AI       AIStreamer
	Clock    cognorautil.Clock
	Location *time.Location
}

// Service 编排近 7 天 CST 周报聚合、流式 AI 解读与一次性学习文本生成。
type Service struct {
	repo   Repository
	spaces SpaceResolver
	ai     AIStreamer
	clk    cognorautil.Clock
	loc    *time.Location
}

// NewService 构造周报业务服务；默认按 Asia/Shanghai 自然日对齐 7 天窗口。
func NewService(d Deps) (*Service, error) {
	if d.Repo == nil {
		return nil, errors.New("report repository is required")
	}
	if d.Spaces == nil {
		return nil, errors.New("report space resolver is required")
	}
	clk := d.Clock
	if clk == nil {
		clk = cognorautil.RealClock{}
	}
	loc := d.Location
	if loc == nil {
		loc = loadCST()
	}
	return &Service{
		repo:   d.Repo,
		spaces: d.Spaces,
		ai:     d.AI,
		clk:    clk,
		loc:    loc,
	}, nil
}

// Weekly 聚合当前用户激活空间近 7 天（含今日 CST）学习周报；无记录返回 0 值对象。
func (s *Service) Weekly(ctx context.Context, userID string) (WeeklyReport, error) {
	return s.WeeklyAt(ctx, userID, nil)
}

// WeeklyAt 聚合当前用户激活空间自 weekStart 起算的 7 天 CST 周报；weekStart 为空时取近 7 天。
func (s *Service) WeeklyAt(
	ctx context.Context,
	userID string,
	weekStart *time.Time,
) (WeeklyReport, error) {
	actor := strings.TrimSpace(userID)
	if actor == "" {
		return WeeklyReport{}, ErrInvalidActor
	}
	spaceID, err := s.spaces.ResolveActiveSpace(ctx, actor)
	if err != nil {
		return WeeklyReport{}, err
	}
	return s.QueryWeeklyReport(ctx, actor, spaceID, QueryOpts{WeekStart: weekStart})
}

// QueryWeeklyReport 聚合指定用户与学习空间的 7 天 CST 周报（供 internal/tool report_query 复用）。
func (s *Service) QueryWeeklyReport(
	ctx context.Context,
	userID, spaceID string,
	opts QueryOpts,
) (WeeklyReport, error) {
	actor := strings.TrimSpace(userID)
	if actor == "" {
		return WeeklyReport{}, ErrInvalidActor
	}
	space := strings.TrimSpace(spaceID)
	if space == "" {
		return WeeklyReport{}, ErrNoActiveSpace
	}
	win := buildWindow(s.clk.Now(), opts.WeekStart, s.loc)
	return s.repo.AggregateWeekly(ctx, actor, space, win, strings.TrimSpace(opts.KnowledgeTag))
}

// InterpretWeekly 先实时聚合 7 天周报，再流式输出 AI 解读；AI 不可用时无缝降级规则摘要。
func (s *Service) InterpretWeekly(
	ctx context.Context,
	userID string,
	weekStart *time.Time,
	onEvent func(StreamEvent) error,
) (Interpretation, error) {
	weekly, err := s.WeeklyAt(ctx, userID, weekStart)
	if err != nil {
		return Interpretation{}, err
	}

	reqID := requestIDFrom(ctx)
	if s.ai == nil {
		return emitRuleFallback(reqID, weekly, onEvent)
	}

	rawJSON, err := json.Marshal(weekly)
	if err != nil {
		return Interpretation{}, fmt.Errorf("marshal weekly report: %w", err)
	}

	callCtx := ai.WithCallAuth(ctx, ai.CallAuth{
		UserID:  weekly.UserID,
		SpaceID: weekly.SpaceID,
	})
	var (
		buf     strings.Builder
		emitted bool
		seq     int64
		harErr  error
	)
	streamErr := s.ai.InterpretReport(callCtx, reqID, string(rawJSON), func(ev ai.HarnessEvent) error {
		switch ev.Event {
		case "error":
			harErr = mapHarnessErr(ev.ErrorCode, ev.ErrorMessage)
			return nil
		case "cancelled":
			harErr = context.Canceled
			return nil
		case "delta":
			if ev.Delta != "" {
				buf.WriteString(ev.Delta)
			}
		case "final":
			if buf.Len() == 0 {
				buf.WriteString(extractFinalText(ev.ResultJSON, "interpretation"))
			}
		}
		emitted = true
		seq++
		return forwardEvent(onEvent, toStreamEvent(ev, reqID, seq))
	})
	if harErr != nil {
		return Interpretation{}, harErr
	}
	if streamErr != nil {
		if ctx.Err() != nil || errors.Is(streamErr, context.Canceled) {
			return Interpretation{}, streamErr
		}
		if !emitted {
			return emitRuleFallback(reqID, weekly, onEvent)
		}
		return Interpretation{}, streamErr
	}

	text := strings.TrimSpace(buf.String())
	if text == "" {
		return emitRuleFallback(reqID, weekly, onEvent)
	}
	return Interpretation{Text: text, Source: SourceServerAI}, nil
}

// StreamFeatureText 面向学习总结/评语一次性文本流生成（POST /api/ai/feature-text/stream）。
func (s *Service) StreamFeatureText(
	ctx context.Context,
	userID string,
	in FeatureTextInput,
	onEvent func(StreamEvent) error,
) (FeatureTextResult, error) {
	actor := strings.TrimSpace(userID)
	if actor == "" {
		return FeatureTextResult{}, ErrInvalidActor
	}
	if err := validateFeatureInput(in); err != nil {
		return FeatureTextResult{}, err
	}
	spaceID, err := s.spaces.ResolveActiveSpace(ctx, actor)
	if err != nil {
		return FeatureTextResult{}, err
	}
	if s.ai == nil {
		return FeatureTextResult{}, ErrAIUnavailable
	}

	reqID := requestIDFrom(ctx)
	callCtx := ai.WithCallAuth(ctx, ai.CallAuth{
		UserID:  actor,
		SpaceID: spaceID,
	})
	var (
		buf    strings.Builder
		seq    int64
		harErr error
	)
	err = s.ai.QuickReaderChat(callCtx, ai.QuickReaderReq{
		RequestID:     reqID,
		MaterialID:    string(in.Scene),
		MaterialTitle: "学习空间一次性生成",
		SelectedText:  strings.TrimSpace(in.Context),
		Action:        "CUSTOM",
		Question:      strings.TrimSpace(in.Prompt),
	}, func(ev ai.HarnessEvent) error {
		switch ev.Event {
		case "error":
			harErr = mapHarnessErr(ev.ErrorCode, ev.ErrorMessage)
			return nil
		case "cancelled":
			harErr = context.Canceled
			return nil
		case "delta":
			if ev.Delta != "" {
				buf.WriteString(ev.Delta)
			}
		case "final":
			if buf.Len() == 0 {
				buf.WriteString(extractFinalText(ev.ResultJSON, "reply"))
			}
		}
		seq++
		return forwardEvent(onEvent, toStreamEvent(ev, reqID, seq))
	})
	if err != nil {
		return FeatureTextResult{}, err
	}
	if harErr != nil {
		return FeatureTextResult{}, harErr
	}
	return FeatureTextResult{
		Text:   strings.TrimSpace(buf.String()),
		Source: SourceServerAI,
	}, nil
}

func validateFeatureInput(in FeatureTextInput) error {
	if !in.Scene.Valid() {
		return ErrInvalidInput
	}
	prompt := strings.TrimSpace(in.Prompt)
	content := strings.TrimSpace(in.Context)
	if prompt == "" || content == "" {
		return ErrInvalidInput
	}
	if !utf8.ValidString(prompt) || utf8.RuneCountInString(prompt) > MaxPromptRunes {
		return ErrInvalidInput
	}
	if !utf8.ValidString(content) || utf8.RuneCountInString(content) > MaxContextRunes {
		return ErrInvalidInput
	}
	return nil
}

func emitRuleFallback(
	reqID string,
	weekly WeeklyReport,
	onEvent func(StreamEvent) error,
) (Interpretation, error) {
	text := ruleSummary(weekly)
	resJSON, _ := json.Marshal(map[string]string{
		"text":   text,
		"source": string(SourceRule),
	})
	frames := []StreamEvent{
		{Event: "start", RequestID: reqID, Seq: 1},
		{Event: "delta", RequestID: reqID, Seq: 2, Field: "interpretation", Delta: text},
		{Event: "final", RequestID: reqID, Seq: 3, ResultJSON: string(resJSON)},
		{Event: "done", RequestID: reqID, Seq: 4},
	}
	for _, frame := range frames {
		if err := forwardEvent(onEvent, frame); err != nil {
			return Interpretation{}, err
		}
	}
	return Interpretation{Text: text, Source: SourceRule}, nil
}

func ruleSummary(r WeeklyReport) string {
	if r.ProblemCount == 0 && r.ReciteCount == 0 && r.TaskCount == 0 {
		return "最近 7 天暂无学习记录，完成计划任务、拍照解题或背诵检查后即可生成详细解读。"
	}
	return fmt.Sprintf(
		"最近 7 天共完成计划任务 %d/%d 项，做题 %d 道（答对 %d 道），背诵 %d 次（平均准确度 %.1f%%），新增错题 %d 条。AI 解读暂不可用，当前展示规则摘要。",
		r.CompletedTaskCount,
		r.TaskCount,
		r.ProblemCount,
		r.CorrectCount,
		r.ReciteCount,
		r.AverageAccuracy,
		r.WrongCount,
	)
}

func buildWindow(now time.Time, weekStart *time.Time, loc *time.Location) Window {
	var anchor time.Time
	if weekStart != nil && !weekStart.IsZero() {
		anchor = weekStart.In(loc)
	} else {
		anchor = now.In(loc).AddDate(0, 0, -(WindowDays - 1))
	}
	startCST := time.Date(anchor.Year(), anchor.Month(), anchor.Day(), 0, 0, 0, 0, loc)
	endExclusive := startCST.AddDate(0, 0, WindowDays)
	endCST := endExclusive.Add(-time.Nanosecond)
	return Window{
		StartCST:  startCST,
		EndCST:    endCST,
		StartUTC:  startCST.UTC(),
		EndUTC:    endExclusive.UTC(),
		StartDate: startCST.Format("2006-01-02"),
		EndDate:   startCST.AddDate(0, 0, WindowDays-1).Format("2006-01-02"),
	}
}

func loadCST() *time.Location {
	loc, err := time.LoadLocation(defaultTZName)
	if err != nil {
		return time.FixedZone("CST", 8*3600)
	}
	return loc
}

func requestIDFrom(ctx context.Context) string {
	if id := cognorautil.RequestIDFrom(ctx); id != "" {
		return id
	}
	return cognorautil.NewPrefixedID("req")
}

func toStreamEvent(ev ai.HarnessEvent, reqID string, seq int64) StreamEvent {
	id := ev.RequestID
	if id == "" {
		id = reqID
	}
	s := ev.Seq
	if s <= 0 {
		s = seq
	}
	return StreamEvent{
		Event:        ev.Event,
		RequestID:    id,
		Seq:          s,
		Stage:        ev.Stage,
		Field:        ev.Field,
		Delta:        ev.Delta,
		ResultJSON:   ev.ResultJSON,
		ErrorCode:    ev.ErrorCode,
		ErrorMessage: ev.ErrorMessage,
	}
}

func forwardEvent(onEvent func(StreamEvent) error, ev StreamEvent) error {
	if onEvent == nil {
		return nil
	}
	return onEvent(ev)
}

func extractFinalText(rawJSON, field string) string {
	if strings.TrimSpace(rawJSON) == "" {
		return ""
	}
	var obj map[string]any
	if err := json.Unmarshal([]byte(rawJSON), &obj); err != nil {
		return ""
	}
	if val, ok := obj[field].(string); ok {
		return val
	}
	if val, ok := obj["text"].(string); ok {
		return val
	}
	return ""
}
