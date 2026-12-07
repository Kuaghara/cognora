package reading

import (
	"context"
	"encoding/json"
	"errors"
	"strings"
	"unicode/utf8"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

// Deps 汇总阅读业务服务所需依赖。
type Deps struct {
	Repo   Repository
	Spaces SpaceResolver
	AI     QuickAIClient
}

// Service 编排只读资料列表、章节定位、阅读进度与彻底无状态快捷 AI 浮窗（已下线 save-to-assistant）。
type Service struct {
	repo   Repository
	spaces SpaceResolver
	ai     QuickAIClient
}

// NewService 构造阅读业务服务；AI 客户端可选，未配置时快捷 AI 返回 ErrAIUnavailable。
func NewService(d Deps) (*Service, error) {
	if d.Repo == nil {
		return nil, errors.New("reading repository is required")
	}
	if d.Spaces == nil {
		return nil, errors.New("reading space resolver is required")
	}
	return &Service{
		repo:   d.Repo,
		spaces: d.Spaces,
		ai:     d.AI,
	}, nil
}

// ListMaterials 同步并分页返回当前激活学习空间的只读阅读资料。
func (s *Service) ListMaterials(
	ctx context.Context,
	userID string,
	page, size int,
) (cognorautil.Page[Material], error) {
	actor, spaceID, err := s.resolveScope(ctx, userID)
	if err != nil {
		return cognorautil.Page[Material]{}, err
	}
	if err := s.repo.SyncCurated(ctx, actor, spaceID); err != nil {
		return cognorautil.Page[Material]{}, err
	}
	return s.repo.ListPage(ctx, actor, spaceID, page, size)
}

// GetMaterial 返回当前激活空间内单篇资料元数据（跨用户/跨空间返回 ErrMaterialNotFound）。
func (s *Service) GetMaterial(ctx context.Context, userID, materialID string) (Material, error) {
	actor, spaceID, err := s.resolveScope(ctx, userID)
	if err != nil {
		return Material{}, err
	}
	matID := strings.TrimSpace(materialID)
	if !validPublicID(matID) {
		return Material{}, ErrMaterialNotFound
	}
	return s.repo.GetMaterial(ctx, actor, spaceID, matID)
}

// GetContent 按锚点或章节下标定位单篇资料正文，并返回前后各一节邻接内容与当前进度。
func (s *Service) GetContent(
	ctx context.Context,
	userID, materialID, anchor string,
	sectionIndex *int,
) (Content, error) {
	actor, spaceID, err := s.resolveScope(ctx, userID)
	if err != nil {
		return Content{}, err
	}
	matID := strings.TrimSpace(materialID)
	if !validPublicID(matID) {
		return Content{}, ErrMaterialNotFound
	}
	mat, secs, prog, err := s.repo.GetSections(ctx, actor, spaceID, matID)
	if err != nil {
		return Content{}, err
	}
	idx := locateSection(secs, anchor, sectionIndex)
	if idx < 0 || idx >= len(secs) {
		return Content{}, ErrSectionNotFound
	}

	out := Content{
		Material: mat,
		Current:  secs[idx],
		Progress: prog,
	}
	if idx > 0 {
		prev := secs[idx-1]
		out.Previous = &prev
	}
	if idx+1 < len(secs) {
		next := secs[idx+1]
		out.Next = &next
	}
	return out, nil
}

// GetProgress 读取当前用户在指定资料上的阅读进度检查点。
func (s *Service) GetProgress(ctx context.Context, userID, materialID string) (Progress, error) {
	actor, spaceID, err := s.resolveScope(ctx, userID)
	if err != nil {
		return Progress{}, err
	}
	matID := strings.TrimSpace(materialID)
	if !validPublicID(matID) {
		return Progress{}, ErrMaterialNotFound
	}
	return s.repo.GetProgress(ctx, actor, spaceID, matID)
}

// SaveProgress 校验锚点与百分比范围后，upsert 用户的阅读进度并返回更新后的资料元数据。
func (s *Service) SaveProgress(
	ctx context.Context,
	userID, materialID string,
	in ProgressInput,
) (Material, error) {
	if in.Percent < 0 || in.Percent > 100 || strings.TrimSpace(in.Anchor) == "" {
		return Material{}, ErrInvalidInput
	}
	actor, spaceID, err := s.resolveScope(ctx, userID)
	if err != nil {
		return Material{}, err
	}
	matID := strings.TrimSpace(materialID)
	if !validPublicID(matID) {
		return Material{}, ErrMaterialNotFound
	}
	_, secs, _, err := s.repo.GetSections(ctx, actor, spaceID, matID)
	if err != nil {
		return Material{}, err
	}
	idx := locateSection(secs, in.Anchor, nil)
	if idx < 0 {
		return Material{}, ErrSectionNotFound
	}
	return s.repo.SaveProgress(ctx, actor, spaceID, matID, secs[idx], in.Percent)
}

// BuildReaderContext 校验选中文本确属目标锚点章节，并仅提取前后各 1 段邻接文本（不读全文）。
func (s *Service) BuildReaderContext(
	ctx context.Context,
	userID, materialID, anchor, selected string,
) (ReaderContext, error) {
	sel := strings.TrimSpace(selected)
	anc := strings.TrimSpace(anchor)
	if anc == "" || sel == "" || !utf8.ValidString(sel) || utf8.RuneCountInString(sel) > MaxSelectedRunes {
		return ReaderContext{}, ErrInvalidInput
	}
	content, err := s.GetContent(ctx, userID, materialID, anc, nil)
	if err != nil {
		return ReaderContext{}, err
	}
	if !strings.Contains(content.Current.Text, sel) {
		return ReaderContext{}, ErrSelectionMismatch
	}
	out := ReaderContext{
		Material:     content.Material,
		SelectedText: sel,
		Anchor:       content.Current.Anchor,
	}
	if content.Previous != nil {
		out.PreviousText = content.Previous.Text
	}
	if content.Next != nil {
		out.NextText = content.Next.Text
	}
	return out, nil
}

// StreamQuickAI 发起彻底无状态的阅读器快捷 AI 问答流：
// 校验资料归属、锚点与选段后，透传前端浮窗本地 messages 历史到 ai.QuickReaderChat。
func (s *Service) StreamQuickAI(
	ctx context.Context,
	userID, materialID string,
	in QuickAIInput,
	onEvent func(StreamEvent) error,
) (QuickAIResult, error) {
	actor, spaceID, err := s.resolveScope(ctx, userID)
	if err != nil {
		return QuickAIResult{}, err
	}
	action, question, history, err := validateQuickInput(in)
	if err != nil {
		return QuickAIResult{}, err
	}
	rCtx, err := s.BuildReaderContext(ctx, actor, materialID, in.Anchor, in.SelectedText)
	if err != nil {
		return QuickAIResult{}, err
	}
	if s.ai == nil {
		return QuickAIResult{}, ErrAIUnavailable
	}

	reqID := cognorautil.RequestIDFrom(ctx)
	if reqID == "" {
		reqID = cognorautil.NewPrefixedID("req")
	}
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
		RequestID:       reqID,
		MaterialID:      rCtx.Material.PublicID,
		MaterialTitle:   rCtx.Material.Title,
		SelectedText:    rCtx.SelectedText,
		ContextBefore:   rCtx.PreviousText,
		ContextAfter:    rCtx.NextText,
		Action:          string(action),
		Question:        question,
		HistoryMessages: history,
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
				buf.WriteString(extractReply(ev.ResultJSON))
			}
		}
		seq++
		if onEvent == nil {
			return nil
		}
		return onEvent(toStreamEvent(ev, reqID, seq))
	})
	if err != nil {
		return QuickAIResult{}, err
	}
	if harErr != nil {
		return QuickAIResult{}, harErr
	}
	return QuickAIResult{
		Reply:  strings.TrimSpace(buf.String()),
		Anchor: rCtx.Anchor,
		Action: action,
	}, nil
}

func (s *Service) resolveScope(ctx context.Context, userID string) (string, string, error) {
	actor := strings.TrimSpace(userID)
	if actor == "" {
		return "", "", ErrInvalidActor
	}
	spaceID, err := s.spaces.ResolveActiveSpace(ctx, actor)
	if err != nil {
		return "", "", err
	}
	return actor, spaceID, nil
}

func locateSection(secs []Section, anchor string, sectionIndex *int) int {
	if len(secs) == 0 {
		return -1
	}
	if anc := strings.TrimSpace(anchor); anc != "" {
		for i := range secs {
			if secs[i].Anchor == anc {
				return i
			}
		}
		return -1
	}
	if sectionIndex != nil {
		return *sectionIndex
	}
	return 0
}

func validateQuickInput(in QuickAIInput) (QuickAction, string, []ai.ChatMessage, error) {
	action := QuickAction(strings.ToUpper(strings.TrimSpace(string(in.Action))))
	if action == "" {
		action = ActionExplain
	}
	if !action.Valid() {
		return "", "", nil, ErrInvalidInput
	}
	question := strings.TrimSpace(in.Question)
	if !utf8.ValidString(question) || utf8.RuneCountInString(question) > MaxQuestionRunes {
		return "", "", nil, ErrInvalidInput
	}
	if action == ActionCustom && question == "" {
		return "", "", nil, ErrInvalidInput
	}
	if len(in.Messages) > MaxHistoryTurns {
		return "", "", nil, ErrInvalidInput
	}

	history := make([]ai.ChatMessage, 0, len(in.Messages))
	for _, msg := range in.Messages {
		role := strings.ToLower(strings.TrimSpace(msg.Role))
		if role != "user" && role != "assistant" {
			return "", "", nil, ErrInvalidInput
		}
		content := strings.TrimSpace(msg.Content)
		if content == "" || !utf8.ValidString(content) || utf8.RuneCountInString(content) > MaxHistoryRunes {
			return "", "", nil, ErrInvalidInput
		}
		history = append(history, ai.ChatMessage{Role: role, Content: content})
	}
	return action, question, history, nil
}

func validPublicID(val string) bool {
	if len(val) != 26 {
		return false
	}
	for _, r := range val {
		if (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9') {
			continue
		}
		return false
	}
	return true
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

func extractReply(rawJSON string) string {
	if strings.TrimSpace(rawJSON) == "" {
		return ""
	}
	var obj map[string]any
	if err := json.Unmarshal([]byte(rawJSON), &obj); err != nil {
		return ""
	}
	if val, ok := obj["reply"].(string); ok {
		return val
	}
	return ""
}
