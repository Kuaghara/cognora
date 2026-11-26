package recommendation

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"sort"
	"strings"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/util"
)

type Service struct {
	repository Repository
	generator  Generator
}

func NewService(repository Repository, generator Generator) (*Service, error) {
	if repository == nil {
		return nil, errors.New("recommendation repository is required")
	}
	if generator == nil {
		return nil, errors.New("recommendation generator is required")
	}
	return &Service{repository: repository, generator: generator}, nil
}

func (s *Service) Generate(ctx context.Context, actorUserID string, input GenerateInput) (GenerateResult, error) {
	actor := strings.TrimSpace(actorUserID)
	if actor == "" {
		return GenerateResult{}, ErrInvalidActor
	}
	tags, err := normalizeTags(input.KnowledgeTags)
	if err != nil {
		return GenerateResult{}, err
	}
	if input.Count < MinItemsPerRequest || input.Count > MaxItemsPerRequest {
		return GenerateResult{}, ErrInvalidInput
	}
	key := strings.TrimSpace(input.IdempotencyKey)
	if key == "" {
		return GenerateResult{}, ErrInvalidInput
	}
	source := strings.ToUpper(strings.TrimSpace(input.Source))
	if source == "" {
		source = "AI"
	}
	if source != "AI" && source != "RULE" {
		return GenerateResult{}, ErrInvalidInput
	}
	requestHash := hashRequest(tags, input.Count, source)
	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return GenerateResult{}, err
	}
	keyHash := HashKey(key)
	if existing, ok, err := s.repository.ClaimGroup(
		ctx,
		actor,
		keyHash,
		requestHash,
		time.Now().UTC().Add(idempotencyTTL),
	); err != nil {
		return GenerateResult{}, err
	} else if ok {
		return existing, nil
	}
	completed := false
	defer func() {
		if !completed {
			cleanupCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
			defer cancel()
			_ = s.repository.ReleaseGroup(cleanupCtx, actor, keyHash)
		}
	}()
	generated := ruleRecommendations(tags, input.Count)
	if source == "AI" {
		generated, err = s.generator.Generate(ctx, GenerateRequest{
			KnowledgeTags: tags,
			Count:         input.Count,
			Source:        source,
			ActorUserID:   actor,
			SpaceID:       spaceID,
		})
		if err != nil {
			if ctxErr := ctx.Err(); ctxErr != nil {
				return GenerateResult{}, ctxErr
			}
			generated = ruleRecommendations(tags, input.Count)
		}
	}
	if len(generated) != input.Count {
		return GenerateResult{}, ErrInvalidInput
	}
	for i := range generated {
		if generated[i].Question == "" || generated[i].AnswerText == "" {
			return GenerateResult{}, ErrInvalidInput
		}
		if generated[i].Priority == 0 {
			generated[i].Priority = 3
		}
		if generated[i].Priority < MinPriority || generated[i].Priority > MaxPriority {
			return GenerateResult{}, ErrInvalidInput
		}
		if generated[i].Source == "" {
			generated[i].Source = source
		}
		if generated[i].Source != "AI" && generated[i].Source != "RULE" {
			return GenerateResult{}, ErrInvalidInput
		}
		if len(generated[i].KnowledgeTags) == 0 {
			generated[i].KnowledgeTags = tags
		}
		normalized, tagErr := normalizeTags(generated[i].KnowledgeTags)
		if tagErr != nil {
			return GenerateResult{}, tagErr
		}
		generated[i].KnowledgeTags = normalized
		generated[i].KnowledgeTag = normalized[0]
	}
	existingItems, _ := s.repository.List(ctx, actor, spaceID)
	existingQuestions := make(map[string]struct{}, len(existingItems))
	for _, existingItem := range existingItems {
		if norm := normalizeQuestionKey(existingItem.Question); norm != "" {
			existingQuestions[norm] = struct{}{}
		}
	}
	deduplicatedCount := 0
	filtered := make([]Item, 0, len(generated))
	for _, candidate := range generated {
		norm := normalizeQuestionKey(candidate.Question)
		if _, dup := existingQuestions[norm]; dup {
			deduplicatedCount++
			continue
		}
		filtered = append(filtered, candidate)
	}
	if len(filtered) > 0 {
		generated = filtered
	}
	groupID, err := NewGroupID()
	if err != nil {
		return GenerateResult{}, err
	}
	for i := range generated {
		publicID, idErr := util.NewPublicID()
		if idErr != nil {
			return GenerateResult{}, fmt.Errorf("generate recommendation public ID: %w", idErr)
		}
		generated[i].PublicID = publicID
		generated[i].GroupID = groupID
		generated[i].UserID = actor
		generated[i].SpaceID = spaceID
	}
	result, err := s.repository.CompleteGroup(
		ctx,
		actor,
		spaceID,
		groupID,
		keyHash,
		requestHash,
		generated,
		GenerateResult{GroupID: groupID, Items: generated, DeduplicatedCount: deduplicatedCount},
	)
	if err != nil {
		return GenerateResult{}, err
	}
	completed = true
	return result, nil
}

func ruleRecommendations(tags []string, count int) []Item {
	items := make([]Item, 0, count)
	for index := 0; index < count; index++ {
		tag := tags[index%len(tags)]
		items = append(items, Item{
			Question:      fmt.Sprintf("复习「%s」：写出核心定义，并完成一道相关练习。", tag),
			AnswerText:    fmt.Sprintf("先复述「%s」的定义和适用条件，再对照教材例题检查步骤。", tag),
			KnowledgeTags: []string{tag},
			KnowledgeTag:  tag,
			Reason:        "AI 暂时不可用，按当前知识点生成规则复习任务。",
			Priority:      3,
			Source:        "RULE",
		})
	}
	return items
}

func (s *Service) List(ctx context.Context, actorUserID string) ([]Item, error) {
	actor := strings.TrimSpace(actorUserID)
	if actor == "" {
		return nil, ErrInvalidActor
	}
	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return nil, err
	}
	return s.repository.List(ctx, actor, spaceID)
}

func (s *Service) Delete(ctx context.Context, actorUserID, publicID string) error {
	actor := strings.TrimSpace(actorUserID)
	if actor == "" || strings.TrimSpace(publicID) == "" {
		return ErrInvalidActor
	}
	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return err
	}
	return s.repository.Delete(ctx, actor, spaceID, publicID)
}

func normalizeTags(raw []string) ([]string, error) {
	if len(raw) == 0 {
		return nil, ErrInvalidInput
	}
	result := make([]string, 0, len(raw))
	seen := map[string]struct{}{}
	for _, value := range raw {
		tag := strings.TrimSpace(value)
		if tag == "" {
			return nil, ErrInvalidInput
		}
		if _, exists := seen[tag]; exists {
			continue
		}
		seen[tag] = struct{}{}
		result = append(result, tag)
		if len(result) == 10 {
			break
		}
	}
	if len(result) == 0 {
		return nil, ErrInvalidInput
	}
	return result, nil
}

func HashKey(raw string) string {
	sum := sha256.Sum256([]byte(raw))
	return hex.EncodeToString(sum[:])
}

func hashRequest(tags []string, count int, source string) string {
	normalized := append([]string(nil), tags...)
	sort.Strings(normalized)
	sum := sha256.Sum256([]byte(fmt.Sprintf("%v|%d|%s", normalized, count, source)))
	return hex.EncodeToString(sum[:])
}

func NewGroupID() (string, error) {
	return randomPublicID()
}

func normalizeQuestionKey(raw string) string {
	return strings.ToLower(strings.Join(strings.Fields(strings.TrimSpace(raw)), " "))
}
