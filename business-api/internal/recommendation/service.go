package recommendation

import (
	"context"
	"errors"
	"fmt"
	"strings"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

// Deps 汇总推荐业务服务所需依赖。
type Deps struct {
	Repo   Repository
	Spaces SpaceResolver
	AI     AIGenerator
	Clock  cognorautil.Clock
}

// Service 编排推荐练习题的查询、删除与 AI/规则生成（供 HTTP 与 internal/tool 共用）。
type Service struct {
	repo   Repository
	spaces SpaceResolver
	ai     AIGenerator
	clk    cognorautil.Clock
}

// NewService 构造推荐业务服务；AI 客户端可选，缺省或异常时自动降级规则模板。
func NewService(d Deps) (*Service, error) {
	if d.Repo == nil {
		return nil, errors.New("recommendation repository is required")
	}
	if d.Spaces == nil {
		return nil, errors.New("recommendation space resolver is required")
	}
	clk := d.Clock
	if clk == nil {
		clk = cognorautil.RealClock{}
	}
	return &Service{
		repo:   d.Repo,
		spaces: d.Spaces,
		ai:     d.AI,
		clk:    clk,
	}, nil
}

// List 查询当前用户激活学习空间内的推荐练习题（最多 50 条，按优先级与时间倒序）。
func (s *Service) List(ctx context.Context, userID string) ([]Item, error) {
	actor := strings.TrimSpace(userID)
	if actor == "" {
		return nil, ErrInvalidActor
	}
	spaceID, err := s.spaces.ResolveActiveSpace(ctx, actor)
	if err != nil {
		return nil, err
	}
	return s.repo.List(ctx, actor, spaceID, KeepPerSpace)
}

// Delete 删除当前用户激活学习空间内的指定推荐题。
func (s *Service) Delete(ctx context.Context, userID, publicID string) error {
	actor := strings.TrimSpace(userID)
	if actor == "" {
		return ErrInvalidActor
	}
	id := strings.TrimSpace(publicID)
	if id == "" {
		return ErrInvalidInput
	}
	spaceID, err := s.spaces.ResolveActiveSpace(ctx, actor)
	if err != nil {
		return err
	}
	return s.repo.Delete(ctx, actor, spaceID, id)
}

// Generate 为当前用户激活学习空间生成并落库推荐题（供 HTTP 接口调用）。
func (s *Service) Generate(
	ctx context.Context,
	userID string,
	input GenerateInput,
) (GenerateResult, error) {
	actor := strings.TrimSpace(userID)
	if actor == "" {
		return GenerateResult{}, ErrInvalidActor
	}
	spaceID, err := s.spaces.ResolveActiveSpace(ctx, actor)
	if err != nil {
		return GenerateResult{}, err
	}
	return s.GenerateForSpace(ctx, actor, spaceID, input)
}

// GenerateForSpace 为指定用户与空间生成并原子落库推荐题（供 internal/tool recommendation_generate 复用）。
func (s *Service) GenerateForSpace(
	ctx context.Context,
	userID, spaceID string,
	input GenerateInput,
) (GenerateResult, error) {
	actor := strings.TrimSpace(userID)
	if actor == "" {
		return GenerateResult{}, ErrInvalidActor
	}
	space := strings.TrimSpace(spaceID)
	if space == "" {
		return GenerateResult{}, ErrNoActiveSpace
	}
	tags, src, err := validateInput(input)
	if err != nil {
		return GenerateResult{}, err
	}

	items, usedSrc, err := s.buildItems(ctx, actor, space, tags, input.Count, src)
	if err != nil {
		return GenerateResult{}, err
	}

	items, dedup := s.filterDupes(ctx, actor, space, items)
	groupID := s.newID()
	for i := range items {
		items[i].PublicID = s.newID()
		items[i].GroupID = groupID
		items[i].UserID = actor
		items[i].SpaceID = space
	}

	saved, err := s.repo.SaveBatch(ctx, actor, space, items, KeepPerSpace)
	if err != nil {
		return GenerateResult{}, err
	}
	return GenerateResult{
		GroupID:           groupID,
		Items:             saved,
		Source:            usedSrc,
		DeduplicatedCount: dedup,
	}, nil
}

func (s *Service) buildItems(
	ctx context.Context,
	userID, spaceID string,
	tags []string,
	count int,
	src Source,
) ([]Item, Source, error) {
	if src == SourceRule || s.ai == nil {
		return ruleItems(tags, count), SourceRule, nil
	}

	reqID := cognorautil.RequestIDFrom(ctx)
	if reqID == "" {
		reqID = cognorautil.NewPrefixedID("req")
	}
	callCtx := ai.WithCallAuth(ctx, ai.CallAuth{
		UserID:  userID,
		SpaceID: spaceID,
	})
	resp, err := s.ai.GenerateRecommendations(callCtx, ai.RecommendReq{
		RequestID:     reqID,
		KnowledgeTags: tags,
		Count:         int32(count),
		Source:        string(SourceAI),
	})
	if err != nil {
		if ctx.Err() != nil {
			return nil, "", ctx.Err()
		}
		// AI 不可用时无缝回退规则模板，不阻塞学习闭环。
		return ruleItems(tags, count), SourceRule, nil
	}

	items, err := convertAIItems(resp.Items, tags, count)
	if err != nil {
		return nil, "", err
	}
	return items, SourceAI, nil
}

func (s *Service) filterDupes(
	ctx context.Context,
	userID, spaceID string,
	items []Item,
) ([]Item, int) {
	existing, err := s.repo.List(ctx, userID, spaceID, KeepPerSpace)
	if err != nil || len(existing) == 0 {
		return items, 0
	}
	seen := make(map[string]struct{}, len(existing))
	for _, it := range existing {
		if k := normQuestion(it.Question); k != "" {
			seen[k] = struct{}{}
		}
	}

	filtered := make([]Item, 0, len(items))
	dedup := 0
	for _, it := range items {
		k := normQuestion(it.Question)
		if _, dup := seen[k]; dup {
			dedup++
			continue
		}
		seen[k] = struct{}{}
		filtered = append(filtered, it)
	}
	if len(filtered) == 0 {
		return items, dedup
	}
	return filtered, dedup
}

func (s *Service) newID() string {
	id, err := cognorautil.NewULID(s.clk.Now().UTC())
	if err != nil {
		return cognorautil.NewPublicID()
	}
	return id
}

func validateInput(in GenerateInput) ([]string, Source, error) {
	tags, err := cleanTags(in.KnowledgeTags, MaxInputTags)
	if err != nil {
		return nil, "", err
	}
	if in.Count < MinCount || in.Count > MaxCount {
		return nil, "", ErrInvalidInput
	}
	src := Source(strings.ToUpper(strings.TrimSpace(string(in.Source))))
	if src == "" {
		src = SourceAI
	}
	if !src.Valid() {
		return nil, "", ErrInvalidInput
	}
	return tags, src, nil
}

func convertAIItems(raw []ai.RecommendItem, fallbackTags []string, limit int) ([]Item, error) {
	if len(raw) == 0 {
		return nil, ErrSchemaInvalid
	}
	if len(raw) > limit {
		raw = raw[:limit]
	}

	out := make([]Item, 0, len(raw))
	for _, it := range raw {
		q := strings.TrimSpace(it.Question)
		ans := strings.TrimSpace(it.AnswerText)
		reason := strings.TrimSpace(it.Reason)
		if q == "" || ans == "" || reason == "" {
			return nil, ErrSchemaInvalid
		}
		prio := int(it.Priority)
		if prio == 0 {
			prio = DefaultPriority
		}
		if prio < MinPriority || prio > MaxPriority {
			return nil, ErrSchemaInvalid
		}
		tags := it.KnowledgeTags
		if len(tags) == 0 {
			tags = fallbackTags
		}
		cleaned, err := cleanTags(tags, MaxItemTags)
		if err != nil {
			return nil, ErrSchemaInvalid
		}
		out = append(out, Item{
			KnowledgeTag:  cleaned[0],
			KnowledgeTags: cleaned,
			Question:      q,
			AnswerText:    ans,
			Reason:        reason,
			Priority:      prio,
			Source:        SourceAI,
		})
	}
	return out, nil
}

func ruleItems(tags []string, count int) []Item {
	out := make([]Item, 0, count)
	for i := 0; i < count; i++ {
		tag := tags[i%len(tags)]
		out = append(out, Item{
			KnowledgeTag:  tag,
			KnowledgeTags: []string{tag},
			Question:      fmt.Sprintf("复习「%s」：写出核心定义，并完成一道针对性巩固练习。", tag),
			AnswerText:    fmt.Sprintf("先复述「%s」的定义与适用条件，再对照例题核对关键推导步骤。", tag),
			Reason:        "基于当前薄弱知识点生成的规则巩固任务。",
			Priority:      DefaultPriority,
			Source:        SourceRule,
		})
	}
	return out
}

func cleanTags(raw []string, maxLen int) ([]string, error) {
	if len(raw) == 0 {
		return nil, ErrInvalidInput
	}
	out := make([]string, 0, len(raw))
	seen := make(map[string]struct{}, len(raw))
	for _, v := range raw {
		tag := strings.TrimSpace(v)
		if tag == "" {
			return nil, ErrInvalidInput
		}
		if _, dup := seen[tag]; dup {
			continue
		}
		seen[tag] = struct{}{}
		out = append(out, tag)
		if len(out) == maxLen {
			break
		}
	}
	if len(out) == 0 {
		return nil, ErrInvalidInput
	}
	return out, nil
}

func normQuestion(raw string) string {
	return strings.ToLower(strings.Join(strings.Fields(strings.TrimSpace(raw)), " "))
}
