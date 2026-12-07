package tool

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"strings"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/plan"
	"github.com/Kuaghara/cognora/business-api/internal/recite"
	"github.com/Kuaghara/cognora/business-api/internal/recommendation"
	"github.com/Kuaghara/cognora/business-api/internal/report"
	"github.com/Kuaghara/cognora/business-api/internal/wrongbook"
)

type planQueryArgs struct {
	Range    string   `json:"range"`
	Statuses []string `json:"statuses"`
	Limit    int      `json:"limit"`
}

type wrongQueryArgs struct {
	Sort         string  `json:"sort"`
	KnowledgeTag *string `json:"knowledgeTag"`
	Limit        int     `json:"limit"`
}

type reportQueryArgs struct {
	Range        string  `json:"range"`
	KnowledgeTag *string `json:"knowledgeTag"`
}

type planUpdateArgs struct {
	PlanPublicID string  `json:"planPublicId"`
	Title        *string `json:"title"`
	EndDate      *string `json:"endDate"`
	Status       *string `json:"status"`
}

type targetDateArgs struct {
	ExamDate *string `json:"examDate"`
}

type reciteCreateArgs struct {
	Title   string `json:"title"`
	Content string `json:"content"`
}

type recGenArgs struct {
	KnowledgeTags []string `json:"knowledgeTags"`
	Count         int      `json:"count"`
	Source        string   `json:"source"`
}

func decodeArgs(raw string, dst any) error {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		trimmed = "{}"
	}
	dec := json.NewDecoder(strings.NewReader(trimmed))
	dec.DisallowUnknownFields()
	if err := dec.Decode(dst); err != nil {
		return apperr.Invalid("工具参数 JSON 格式不合法")
	}
	var extra any
	if err := dec.Decode(&extra); !errors.Is(err, io.EOF) {
		return apperr.Invalid("工具参数仅允许单个 JSON 对象")
	}
	return nil
}

func (s *Service) execPlanQuery(ctx context.Context, actor, raw string) (any, error) {
	if s.plans == nil {
		return nil, apperr.Internal(errors.New("plan port is not wired"))
	}
	var args planQueryArgs
	if err := decodeArgs(raw, &args); err != nil {
		return nil, err
	}
	statuses := make([]plan.Status, 0, len(args.Statuses))
	for _, st := range args.Statuses {
		v := plan.Status(strings.ToUpper(strings.TrimSpace(st)))
		if !v.Valid() {
			return nil, apperr.Invalid("计划状态筛选值不合法")
		}
		statuses = append(statuses, v)
	}
	rng := plan.QueryRange(strings.ToUpper(strings.TrimSpace(args.Range)))
	if rng == "" {
		rng = plan.RangeThisWeek
	}
	items, err := s.plans.QueryPlans(ctx, actor, plan.QueryFilter{
		Range:    rng,
		Statuses: statuses,
		Limit:    args.Limit,
	})
	if err != nil {
		return nil, err
	}
	return map[string]any{"plans": toToolPlans(items)}, nil
}

func (s *Service) execWrongQuery(ctx context.Context, actor, raw string) (any, error) {
	if s.wrongBooks == nil {
		return nil, apperr.Internal(errors.New("wrongbook port is not wired"))
	}
	var args wrongQueryArgs
	if err := decodeArgs(raw, &args); err != nil {
		return nil, err
	}
	var tag string
	if args.KnowledgeTag != nil {
		tag = strings.TrimSpace(*args.KnowledgeTag)
	}
	sortBy := wrongbook.SortBy(strings.ToUpper(strings.TrimSpace(args.Sort)))
	if sortBy == "" {
		sortBy = wrongbook.SortPriority
	}
	items, err := s.wrongBooks.QueryWrongBook(ctx, actor, wrongbook.ToolQuery{
		Sort:         sortBy,
		KnowledgeTag: tag,
		Limit:        args.Limit,
	})
	if err != nil {
		return nil, err
	}
	return map[string]any{"items": items}, nil
}

func (s *Service) execReportQuery(ctx context.Context, actor, spaceID, raw string) (any, error) {
	if s.reports == nil {
		return nil, apperr.Internal(errors.New("report port is not wired"))
	}
	var args reportQueryArgs
	if err := decodeArgs(raw, &args); err != nil {
		return nil, err
	}
	rng := strings.ToUpper(strings.TrimSpace(args.Range))
	if rng != "" && rng != "LAST_7_DAYS" {
		return nil, apperr.Invalid("report_query 仅支持 LAST_7_DAYS 范围")
	}
	var tag string
	if args.KnowledgeTag != nil {
		tag = strings.TrimSpace(*args.KnowledgeTag)
	}
	rep, err := s.reports.QueryWeeklyReport(ctx, actor, spaceID, report.QueryOpts{
		KnowledgeTag: tag,
	})
	if err != nil {
		return nil, err
	}
	return rep, nil
}

func (s *Service) execPlanUpdate(ctx context.Context, actor, raw string) (any, error) {
	if s.plans == nil {
		return nil, apperr.Internal(errors.New("plan port is not wired"))
	}
	var args planUpdateArgs
	if err := decodeArgs(raw, &args); err != nil {
		return nil, err
	}
	planID := strings.TrimSpace(args.PlanPublicID)
	if planID == "" {
		return nil, apperr.Invalid("planPublicId 不能为空")
	}
	var in plan.UpdateInput
	in.Title = args.Title
	if args.EndDate != nil {
		d, err := parseYMD(*args.EndDate)
		if err != nil {
			return nil, err
		}
		in.EndDate = &d
	}
	if args.Status != nil {
		st := plan.Status(strings.ToUpper(strings.TrimSpace(*args.Status)))
		if !st.Valid() {
			return nil, apperr.Invalid("计划状态不合法")
		}
		in.Status = &st
	}
	updated, err := s.plans.UpdatePlan(ctx, actor, planID, in)
	if err != nil {
		return nil, err
	}
	return toToolPlan(updated), nil
}

func (s *Service) execTargetDate(ctx context.Context, actor, spaceID, raw string) (any, error) {
	var args targetDateArgs
	if err := decodeArgs(raw, &args); err != nil {
		return nil, err
	}
	var target *time.Time
	if args.ExamDate != nil && strings.TrimSpace(*args.ExamDate) != "" {
		d, err := parseYMD(*args.ExamDate)
		if err != nil {
			return nil, err
		}
		target = &d
	}
	updated, err := s.spaces.UpdateTargetDate(ctx, actor, spaceID, target)
	if err != nil {
		return nil, err
	}
	var dateStr *string
	if updated.TargetDate != nil {
		s := updated.TargetDate.Format("2006-01-02")
		dateStr = &s
	}
	return map[string]any{
		"spaceId":    updated.PublicID,
		"targetDate": dateStr,
	}, nil
}

func (s *Service) execReciteCreate(ctx context.Context, actor, raw string) (any, error) {
	if s.recite == nil {
		return nil, apperr.Internal(errors.New("recite port is not wired"))
	}
	var args reciteCreateArgs
	if err := decodeArgs(raw, &args); err != nil {
		return nil, err
	}
	art, err := s.recite.CreateArticle(ctx, actor, recite.CreateArticleIn{
		Title:      args.Title,
		Content:    args.Content,
		SourceType: recite.SourceManual,
	})
	if err != nil {
		return nil, err
	}
	return art, nil
}

func (s *Service) execRecommendGen(ctx context.Context, actor, spaceID, raw string) (any, error) {
	if s.recommends == nil {
		return nil, apperr.Internal(errors.New("recommendation port is not wired"))
	}
	var args recGenArgs
	if err := decodeArgs(raw, &args); err != nil {
		return nil, err
	}
	src := recommendation.Source(strings.ToUpper(strings.TrimSpace(args.Source)))
	if src == "" {
		src = recommendation.SourceAI
	}
	res, err := s.recommends.GenerateForSpace(ctx, actor, spaceID, recommendation.GenerateInput{
		KnowledgeTags: args.KnowledgeTags,
		Count:         args.Count,
		Source:        src,
	})
	if err != nil {
		return nil, err
	}
	return map[string]any{
		"groupId":           res.GroupID,
		"source":            string(res.Source),
		"deduplicatedCount": res.DeduplicatedCount,
		"items":             toToolRecs(res.Items),
	}, nil
}

func parseYMD(raw string) (time.Time, error) {
	t, err := time.Parse("2006-01-02", strings.TrimSpace(raw))
	if err != nil {
		return time.Time{}, apperr.Invalid("日期格式必须为 yyyy-MM-dd")
	}
	return t.UTC(), nil
}

func toToolPlans(items []plan.Plan) []map[string]any {
	out := make([]map[string]any, 0, len(items))
	for _, p := range items {
		out = append(out, toToolPlan(p))
	}
	return out
}

func toToolPlan(p plan.Plan) map[string]any {
	tasks := make([]map[string]any, 0, len(p.Tasks))
	for _, t := range p.Tasks {
		tasks = append(tasks, map[string]any{
			"publicId":    t.PublicID,
			"title":       t.Title,
			"date":        t.Date.Format("2006-01-02"),
			"startTime":   t.StartTime,
			"endTime":     t.EndTime,
			"status":      string(t.Status),
			"isCompleted": t.IsCompleted,
		})
	}
	return map[string]any{
		"publicId":   p.PublicID,
		"title":      p.Title,
		"planType":   p.PlanType,
		"startDate":  p.StartDate.Format("2006-01-02"),
		"endDate":    p.EndDate.Format("2006-01-02"),
		"status":     string(p.Status),
		"source":     string(p.Source),
		"isLongTerm": p.IsLongTerm,
		"tasks":      tasks,
	}
}

func toToolRecs(items []recommendation.Item) []map[string]any {
	out := make([]map[string]any, 0, len(items))
	for _, it := range items {
		out = append(out, map[string]any{
			"publicId":      it.PublicID,
			"question":      it.Question,
			"answerText":    it.AnswerText,
			"knowledgeTags": it.KnowledgeTags,
			"reason":        it.Reason,
			"priority":      it.Priority,
			"source":        string(it.Source),
		})
	}
	return out
}
