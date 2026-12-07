package wrongbook

import (
	"context"
	"errors"
	"log/slog"
	"strings"
	"unicode/utf8"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

// Deps 汇总错题本领域服务依赖（超过 3 项统一通过 Deps 注入）。
type Deps struct {
	Repo   Repository
	Spaces SpaceResolver
	AI     AIProvider
	Clock  cognorautil.Clock
	Logger *slog.Logger
}

// Service 编排错题本 CRUD、同源计数合并、拍照/背诵收藏、知识点查询与 F07 OCR 纠错。
type Service struct {
	repo   Repository
	spaces SpaceResolver
	ai     AIProvider
	clock  cognorautil.Clock
	logger *slog.Logger
}

// NewService 构造错题本领域服务。
func NewService(d Deps) (*Service, error) {
	if d.Repo == nil {
		return nil, errors.New("wrongbook repository is required")
	}
	if d.Spaces == nil {
		return nil, errors.New("wrongbook space resolver is required")
	}
	clk := d.Clock
	if clk == nil {
		clk = cognorautil.RealClock{}
	}
	logger := d.Logger
	if logger == nil {
		logger = slog.Default()
	}
	return &Service{
		repo:   d.Repo,
		spaces: d.Spaces,
		ai:     d.AI,
		clock:  clk,
		logger: logger,
	}, nil
}

// List 分页查询当前激活空间下的错题列表，支持按知识点筛选与排序。
func (s *Service) List(
	ctx context.Context,
	actorID string,
	filter ListFilter,
) (cognorautil.Page[Entry], error) {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return cognorautil.Page[Entry]{}, err
	}
	sort := filter.Sort
	if sort == "" {
		sort = SortPriority
	}
	if !sort.Valid() {
		return cognorautil.Page[Entry]{}, ErrInvalidInput
	}
	tag := strings.TrimSpace(filter.KnowledgeTag)
	if utf8.RuneCountInString(tag) > MaxTagRunes {
		return cognorautil.Page[Entry]{}, ErrInvalidInput
	}
	page, size, offset := cognorautil.NormalizePage(filter.Page, filter.Size, MaxPageSize)
	items, total, err := s.repo.List(ctx, actor, spaceID, tag, sort, size, offset)
	if err != nil {
		return cognorautil.Page[Entry]{}, err
	}
	if items == nil {
		items = []Entry{}
	}
	return cognorautil.Page[Entry]{
		Items:   items,
		Page:    page,
		Size:    size,
		Total:   total,
		HasNext: int64(offset+len(items)) < total,
	}, nil
}

// QueryWrongBook 为 internal/tool wrongbook_query 提供只读错题查询入口。
func (s *Service) QueryWrongBook(
	ctx context.Context,
	actorID string,
	q ToolQuery,
) ([]Entry, error) {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return nil, err
	}
	sort := q.Sort
	if sort == "" {
		sort = SortPriority
	}
	if !sort.Valid() {
		return nil, ErrInvalidInput
	}
	limit := q.Limit
	if limit <= 0 {
		limit = DefaultPageSize
	}
	if limit > MaxToolLimit {
		limit = MaxToolLimit
	}
	tag := strings.TrimSpace(q.KnowledgeTag)
	items, _, err := s.repo.List(ctx, actor, spaceID, tag, sort, limit, 0)
	if err != nil {
		return nil, err
	}
	if items == nil {
		return []Entry{}, nil
	}
	return items, nil
}

// Get 查询当前激活空间下的单条错题。
func (s *Service) Get(ctx context.Context, actorID, publicID string) (Entry, error) {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return Entry{}, err
	}
	id := strings.TrimSpace(publicID)
	if !validPublicID(id) {
		return Entry{}, ErrInvalidInput
	}
	return s.repo.Get(ctx, actor, spaceID, id)
}

// AddManual 手工新增错题（自动生成唯一 manual_ item_id）。
func (s *Service) AddManual(ctx context.Context, actorID string, in ManualAddIn) (Entry, error) {
	q := strings.TrimSpace(in.QuestionText)
	if q == "" {
		return Entry{}, ErrInvalidInput
	}
	itemID := "manual_" + cognorautil.NewPublicID()
	return s.Add(ctx, actorID, AddIn{
		ItemID:         itemID,
		KnowledgeTag:   in.KnowledgeTag,
		Source:         SourceManual,
		SourceRecordID: itemID,
		QuestionText:   q,
		WrongAnswer:    in.WrongAnswer,
		CorrectAnswer:  in.CorrectAnswer,
		Note:           in.Note,
		Priority:       in.Priority,
	})
}

// AddFromPhoto 将拍照解题/判题结果直接写入 MySQL wrong_book，完全不依赖 30m Redis photo_ref TTL。
func (s *Service) AddFromPhoto(ctx context.Context, actorID string, in PhotoAddIn) (Entry, error) {
	return s.Add(ctx, actorID, AddIn{
		ItemID:         in.ItemID,
		KnowledgeTag:   in.KnowledgeTag,
		Source:         SourcePhoto,
		SourceRecordID: in.SourceRecordID,
		QuestionText:   in.QuestionText,
		WrongAnswer:    in.WrongAnswer,
		CorrectAnswer:  in.CorrectAnswer,
		Note:           in.Note,
		Priority:       in.Priority,
	})
}

// AddFromRecite 在用户显式确认后将背诵薄弱项写入错题本。
func (s *Service) AddFromRecite(ctx context.Context, actorID string, in ReciteAddIn) (Entry, error) {
	return s.Add(ctx, actorID, AddIn{
		ItemID:         in.ItemID,
		KnowledgeTag:   in.KnowledgeTag,
		Source:         SourceRecite,
		SourceRecordID: in.SourceRecordID,
		QuestionText:   in.QuestionText,
		WrongAnswer:    in.WrongAnswer,
		CorrectAnswer:  in.CorrectAnswer,
		Note:           in.Note,
		Priority:       in.Priority,
	})
}

// Add 统一校验并按 (user_id, item_id) 去重合并写入错题本与知识点表。
func (s *Service) Add(ctx context.Context, actorID string, in AddIn) (Entry, error) {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return Entry{}, err
	}
	entry, err := normalizeAdd(actor, spaceID, in)
	if err != nil {
		return Entry{}, err
	}
	return s.repo.AddOrMerge(ctx, actor, spaceID, entry)
}

// Update 局部更新错题的知识点标签、优先级（1..5）与备注。
func (s *Service) Update(ctx context.Context, actorID, publicID string, in UpdateIn) (Entry, error) {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return Entry{}, err
	}
	id := strings.TrimSpace(publicID)
	if !validPublicID(id) {
		return Entry{}, ErrInvalidInput
	}
	cur, err := s.repo.Get(ctx, actor, spaceID, id)
	if err != nil {
		return Entry{}, err
	}
	if in.KnowledgeTag != nil {
		t := strings.TrimSpace(*in.KnowledgeTag)
		if t == "" || utf8.RuneCountInString(t) > MaxTagRunes {
			return Entry{}, ErrInvalidInput
		}
		cur.KnowledgeTag = t
	}
	if in.Priority != nil {
		if *in.Priority < MinPriority || *in.Priority > MaxPriority {
			return Entry{}, ErrInvalidInput
		}
		cur.Priority = *in.Priority
	}
	if in.Note != nil {
		n := strings.TrimSpace(*in.Note)
		if utf8.RuneCountInString(n) > MaxNoteRunes {
			return Entry{}, ErrInvalidInput
		}
		cur.Note = n
	}
	return s.repo.Update(ctx, actor, spaceID, cur)
}

// Delete 软删除指定错题。
func (s *Service) Delete(ctx context.Context, actorID, publicID string) error {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return err
	}
	id := strings.TrimSpace(publicID)
	if !validPublicID(id) {
		return ErrInvalidInput
	}
	return s.repo.SoftDelete(ctx, actor, spaceID, id, s.clock.Now().UTC())
}

// ListKnowledgeTags 查询当前用户的知识点及掌握度列表。
func (s *Service) ListKnowledgeTags(ctx context.Context, actorID string) ([]KnowledgeTag, error) {
	actor := strings.TrimSpace(actorID)
	if actor == "" {
		return nil, apperr.ErrUnauthenticated
	}
	tags, err := s.repo.ListTags(ctx, actor, MaxTagsList)
	if err != nil {
		return nil, err
	}
	if tags == nil {
		return []KnowledgeTag{}, nil
	}
	return tags, nil
}

func (s *Service) resolveScope(ctx context.Context, actorID string) (string, string, error) {
	actor := strings.TrimSpace(actorID)
	if actor == "" {
		return "", "", apperr.ErrUnauthenticated
	}
	spaceID, err := s.spaces.ResolveActiveSpace(ctx, actor)
	if err != nil {
		return "", "", err
	}
	if strings.TrimSpace(spaceID) == "" {
		return "", "", ErrNoActiveSpace
	}
	return actor, spaceID, nil
}

func normalizeAdd(actor, spaceID string, in AddIn) (Entry, error) {
	itemID := strings.TrimSpace(in.ItemID)
	srcID := strings.TrimSpace(in.SourceRecordID)
	tag := strings.TrimSpace(in.KnowledgeTag)
	if tag == "" {
		tag = DefaultTag
	}
	prio := in.Priority
	if prio == 0 {
		prio = DefaultPriority
	}
	q := strings.TrimSpace(in.QuestionText)
	wrong := strings.TrimSpace(in.WrongAnswer)
	correct := strings.TrimSpace(in.CorrectAnswer)
	note := strings.TrimSpace(in.Note)
	if itemID == "" || srcID == "" || !in.Source.Valid() ||
		prio < MinPriority || prio > MaxPriority ||
		utf8.RuneCountInString(itemID) > MaxTagRunes ||
		utf8.RuneCountInString(srcID) > MaxTagRunes ||
		utf8.RuneCountInString(tag) > MaxTagRunes ||
		utf8.RuneCountInString(q) > MaxTextRunes ||
		utf8.RuneCountInString(wrong) > MaxTextRunes ||
		utf8.RuneCountInString(correct) > MaxTextRunes ||
		utf8.RuneCountInString(note) > MaxNoteRunes {
		return Entry{}, ErrInvalidInput
	}
	return Entry{
		UserID:         actor,
		SpaceID:        spaceID,
		ItemID:         itemID,
		KnowledgeTag:   tag,
		Source:         in.Source,
		SourceRecordID: srcID,
		QuestionText:   q,
		WrongAnswer:    wrong,
		CorrectAnswer:  correct,
		Note:           note,
		Priority:       prio,
	}, nil
}
