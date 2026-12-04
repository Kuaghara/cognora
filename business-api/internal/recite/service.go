package recite

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"log/slog"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

// Deps 汇总背诵领域服务所需的全部外部依赖（超过 3 项统一通过 Deps 注入）。
type Deps struct {
	Repo       Repository
	Spaces     SpaceResolver
	Tickets    TicketStore
	AI         AIProvider
	Clock      cognorautil.Clock
	SessionTTL time.Duration
	Logger     *slog.Logger
}

// Service 编排背诵文章 CRUD、一次性 WS 票据消费、流式 ASR、拼音加权比对、85..95 复核与确认落库。
type Service struct {
	repo    Repository
	spaces  SpaceResolver
	tickets TicketStore
	ai      AIProvider
	clock   cognorautil.Clock
	ttl     time.Duration
	logger  *slog.Logger
}

// NewService 构造背诵领域服务并校验必选依赖。
func NewService(d Deps) (*Service, error) {
	if d.Repo == nil {
		return nil, errors.New("recite repository is required")
	}
	if d.Spaces == nil {
		return nil, errors.New("recite space resolver is required")
	}
	clk := d.Clock
	if clk == nil {
		clk = cognorautil.RealClock{}
	}
	ttl := d.SessionTTL
	if ttl <= 0 {
		ttl = DefaultSessionTTL
	}
	logger := d.Logger
	if logger == nil {
		logger = slog.Default()
	}
	return &Service{
		repo:    d.Repo,
		spaces:  d.Spaces,
		tickets: d.Tickets,
		ai:      d.AI,
		clock:   clk,
		ttl:     ttl,
		logger:  logger,
	}, nil
}

// ListArticles 分页查询当前激活空间下的背诵文章列表。
func (s *Service) ListArticles(
	ctx context.Context,
	actorID string,
	filter ArticleFilter,
) (cognorautil.Page[Article], error) {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return cognorautil.Page[Article]{}, err
	}
	page, size, offset := cognorautil.NormalizePage(filter.Page, filter.Size, MaxPageSize)
	items, total, err := s.repo.ListArticles(ctx, actor, spaceID, size, offset)
	if err != nil {
		return cognorautil.Page[Article]{}, err
	}
	if items == nil {
		items = []Article{}
	}
	return cognorautil.Page[Article]{
		Items:   items,
		Page:    page,
		Size:    size,
		Total:   total,
		HasNext: int64(offset+len(items)) < total,
	}, nil
}

// GetArticle 查询当前激活空间下的单篇背诵文章。
func (s *Service) GetArticle(ctx context.Context, actorID, articleID string) (Article, error) {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return Article{}, err
	}
	id, err := requirePublicID(articleID)
	if err != nil {
		return Article{}, err
	}
	return s.repo.GetArticle(ctx, actor, spaceID, id)
}

// CreateArticle 在当前激活空间内新建背诵文章（同时供 internal/tool recite_article_create 调用）。
func (s *Service) CreateArticle(
	ctx context.Context,
	actorID string,
	in CreateArticleIn,
) (Article, error) {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return Article{}, err
	}
	art, err := prepareArticle(actor, spaceID, in, s.clock.Now().UTC())
	if err != nil {
		return Article{}, err
	}
	return s.repo.CreateArticle(ctx, art)
}

// UpdateArticle 局部更新背诵文章的标题与正文（来源字段创建后不可变）。
func (s *Service) UpdateArticle(
	ctx context.Context,
	actorID, articleID string,
	in UpdateArticleIn,
) (Article, error) {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return Article{}, err
	}
	id, err := requirePublicID(articleID)
	if err != nil {
		return Article{}, err
	}
	cur, err := s.repo.GetArticle(ctx, actor, spaceID, id)
	if err != nil {
		return Article{}, err
	}
	if in.Title != nil {
		t := strings.TrimSpace(*in.Title)
		if t == "" || utf8.RuneCountInString(t) > MaxTitleRunes {
			return Article{}, ErrInvalidInput
		}
		cur.Title = t
	}
	if in.Content != nil {
		c := strings.TrimSpace(*in.Content)
		if c == "" || utf8.RuneCountInString(c) > MaxContentRunes {
			return Article{}, ErrInvalidInput
		}
		cur.Content = c
	}
	return s.repo.UpdateArticle(ctx, cur)
}

// DeleteArticle 软删除指定背诵文章。
func (s *Service) DeleteArticle(ctx context.Context, actorID, articleID string) error {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return err
	}
	id, err := requirePublicID(articleID)
	if err != nil {
		return err
	}
	return s.repo.SoftDeleteArticle(ctx, actor, spaceID, id, s.clock.Now().UTC())
}

// StartCheck 为指定背诵文章创建持久化的背诵检查会话并快照目标正文。
func (s *Service) StartCheck(ctx context.Context, actorID, articleID string) (CheckSession, error) {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return CheckSession{}, err
	}
	id, err := requirePublicID(articleID)
	if err != nil {
		return CheckSession{}, err
	}
	art, err := s.repo.GetArticle(ctx, actor, spaceID, id)
	if err != nil {
		return CheckSession{}, err
	}
	now := s.clock.Now().UTC()
	sess := CheckSession{
		SessionID:       cognorautil.NewPublicID(),
		ArticlePublicID: art.PublicID,
		ArticleTitle:    art.Title,
		TargetText:      art.Content,
		Status:          StatusActive,
		StartedAt:       now,
		ExpiresAt:       now.Add(s.ttl),
	}
	return s.repo.CreateSession(ctx, actor, spaceID, sess)
}

// SubmitTranscript 提交端侧或服务端 ASR 识别文本至指定检查会话。
func (s *Service) SubmitTranscript(
	ctx context.Context,
	actorID, sessionID string,
	asr ASRResult,
) error {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return err
	}
	sid, err := requirePublicID(sessionID)
	if err != nil {
		return err
	}
	if err := validateASR(asr); err != nil {
		return err
	}
	return s.repo.SaveTranscript(ctx, actor, spaceID, sid, asr, s.clock.Now().UTC())
}

// ConfirmCheck 经用户确认后将已完成比对的检查结果写入 recite_records（accuracy < 90% 强制显式确认）。
func (s *Service) ConfirmCheck(
	ctx context.Context,
	actorID, sessionID string,
	in ConfirmIn,
) (Record, error) {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return Record{}, err
	}
	sid, err := requirePublicID(sessionID)
	if err != nil {
		return Record{}, err
	}
	keyHash, err := hashIdemKey(in.IdempotencyKey)
	if err != nil {
		return Record{}, err
	}
	stored, err := s.repo.GetSession(ctx, actor, spaceID, sid)
	if err != nil {
		return Record{}, err
	}
	if stored.Result == nil {
		return Record{}, ErrInvalidState
	}
	res := *stored.Result
	// 准确率低于 90% 时必须由用户显式确认，禁止静默入库。
	if res.Accuracy < LowAccuracyThreshold && !in.Confirmed {
		return Record{}, ErrConfirmRequired
	}
	conf := res.ASRConfidence
	rec := Record{
		PublicID:           cognorautil.NewPublicID(),
		UserID:             actor,
		SpaceID:            spaceID,
		ArticlePublicID:    res.ArticlePublicID,
		SessionID:          sid,
		IdempotencyKeyHash: keyHash,
		RequestHash:        buildReqHash(sid, res),
		ArticleTitle:       res.ArticleTitle,
		TargetText:         res.TargetText,
		ASRText:            res.ASRText,
		NormalizedASRText:  res.NormalizedASRText,
		ASRConfidence:      &conf,
		Accuracy:           res.Accuracy,
		MissingWords:       append([]string(nil), res.MissingWords...),
		WrongWords:         append([]string(nil), res.WrongWords...),
		LowConfidenceWords: append([]string(nil), res.LowConfidenceWords...),
		Suggestion:         res.Suggestion,
		LowAccuracy:        res.LowAccuracy,
		ComparisonVersion:  res.ComparisonVersion,
		SuggestionSource:   res.SuggestionSource,
	}
	return s.repo.ConfirmSession(ctx, actor, spaceID, rec, s.clock.Now().UTC())
}

// CancelCheck 取消当前活跃或待确认的背诵检查会话。
func (s *Service) CancelCheck(ctx context.Context, actorID, sessionID string) error {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return err
	}
	sid, err := requirePublicID(sessionID)
	if err != nil {
		return err
	}
	return s.repo.CancelSession(ctx, actor, spaceID, sid, s.clock.Now().UTC())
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

func prepareArticle(actor, spaceID string, in CreateArticleIn, now time.Time) (Article, error) {
	title := strings.TrimSpace(in.Title)
	content := strings.TrimSpace(in.Content)
	if title == "" || content == "" ||
		utf8.RuneCountInString(title) > MaxTitleRunes ||
		utf8.RuneCountInString(content) > MaxContentRunes {
		return Article{}, ErrInvalidInput
	}
	src := in.SourceType
	if src == "" {
		src = SourceManual
	}
	if !src.Valid() {
		return Article{}, ErrInvalidInput
	}
	matID := strings.TrimSpace(in.SourceMaterialID)
	secID := strings.TrimSpace(in.SourceSectionID)
	if src == SourceManual && (matID != "" || secID != "") {
		return Article{}, ErrInvalidInput
	}
	if src == SourceMaterial && len(matID) != 26 {
		return Article{}, ErrInvalidInput
	}
	if secID != "" && len(secID) != 26 {
		return Article{}, ErrInvalidInput
	}
	return Article{
		PublicID:         cognorautil.NewPublicID(),
		UserID:           actor,
		SpaceID:          spaceID,
		Title:            title,
		Content:          content,
		SourceType:       src,
		SourceMaterialID: matID,
		SourceSectionID:  secID,
		CreatedAt:        now,
		UpdatedAt:        now,
	}, nil
}

func requirePublicID(raw string) (string, error) {
	v := strings.TrimSpace(raw)
	if len(v) != 26 {
		return "", ErrInvalidInput
	}
	return v, nil
}

func validateASR(asr ASRResult) error {
	if strings.TrimSpace(asr.Text) == "" || utf8.RuneCountInString(asr.Text) > MaxASRRunes {
		return ErrInvalidASR
	}
	if asr.Confidence < 0 || asr.Confidence > 1 {
		return ErrInvalidASR
	}
	return nil
}

func hashIdemKey(raw string) (string, error) {
	v := strings.TrimSpace(raw)
	if v == "" || utf8.RuneCountInString(v) > MaxIdempotencyLen {
		return "", ErrInvalidInput.WithMessage("确认入库必须提供合法的幂等键")
	}
	return cognorautil.SHA256Hex(v), nil
}

func buildReqHash(sessionID string, res CheckResult) string {
	h := sha256.New()
	parts := []string{
		sessionID,
		res.ArticlePublicID,
		res.NormalizedASRText,
		fmt.Sprintf("%.2f", res.Accuracy),
		res.ComparisonVersion,
		strings.Join(res.MissingWords, "\x00"),
		strings.Join(res.WrongWords, "\x00"),
	}
	for _, p := range parts {
		_, _ = h.Write([]byte(p))
		_, _ = h.Write([]byte{0})
	}
	return hex.EncodeToString(h.Sum(nil))
}
