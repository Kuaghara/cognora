package photo

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"strings"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/redis"
)

// Deps 汇总拍照领域服务所需的全部外部依赖（超过 3 项统一通过 Deps 注入）。
type Deps struct {
	Repo       Repository
	Spaces     SpaceResolver
	Refs       RefStore
	AI         AIProvider
	Clock      cognorautil.Clock
	SessionTTL time.Duration
	Logger     *slog.Logger
}

// Service 编排拍照解题、30m Redis 参考解管理、可选第二步判题与题记录查询。
type Service struct {
	repo   Repository
	spaces SpaceResolver
	refs   RefStore
	ai     AIProvider
	clock  cognorautil.Clock
	ttl    time.Duration
	logger *slog.Logger
}

// NewService 构造拍照领域服务，校验必选依赖并填充合理默认值。
func NewService(d Deps) (*Service, error) {
	if d.Repo == nil {
		return nil, errors.New("photo repository is required")
	}
	if d.Spaces == nil {
		return nil, errors.New("photo space resolver is required")
	}
	if d.Refs == nil {
		return nil, errors.New("photo redis ref store is required")
	}
	if d.AI == nil {
		return nil, errors.New("photo ai provider is required")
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
		repo:   d.Repo,
		spaces: d.Spaces,
		refs:   d.Refs,
		ai:     d.AI,
		clock:  clk,
		ttl:    ttl,
		logger: logger,
	}, nil
}

// Solve 执行同步单步拍照解题，不持久化原始图片，将临时参考解写入 Redis 30m。
func (s *Service) Solve(ctx context.Context, in SolveInput) (SolveResult, error) {
	return s.solve(ctx, in, nil)
}

// SolveStream 执行流式拍照解题，在最终落库与写 Redis 之前透传进度与增量事件。
func (s *Service) SolveStream(
	ctx context.Context,
	in SolveInput,
	emit StreamEmitter,
) (SolveResult, error) {
	return s.solve(ctx, in, emit)
}

func (s *Service) solve(
	ctx context.Context,
	in SolveInput,
	emit StreamEmitter,
) (SolveResult, error) {
	actor, err := requireActor(in.ActorID)
	if err != nil {
		return SolveResult{}, err
	}
	mime, ocrText, err := validateMedia(in.Image, in.MimeType, in.ClientOCRText)
	if err != nil {
		return SolveResult{}, err
	}
	spaceID, err := s.spaces.ResolveActiveSpace(ctx, actor)
	if err != nil {
		return SolveResult{}, err
	}
	if strings.TrimSpace(spaceID) == "" {
		return SolveResult{}, ErrNoActiveSpace
	}

	reqID := normalizeReqID(ctx, in.RequestID)
	problemID := cognorautil.NewPublicID()
	sessionID := cognorautil.NewPublicID()
	now := s.clock.Now().UTC()
	expAt := now.Add(s.ttl)

	callCtx := ai.WithCallAuth(ctx, ai.CallAuth{UserID: actor, SpaceID: spaceID})
	payload, aiErr := s.runSolveAI(callCtx, ai.PhotoSolveReq{
		RequestID:       reqID,
		ProblemRecordID: problemID,
		ImageBytes:      in.Image,
		MimeType:        mime,
		ClientOCRText:   ocrText,
		JudgeSessionID:  sessionID,
	}, emit)
	if aiErr != nil {
		fallback, ok := trySolveFallback(ctx, ocrText, aiErr, emit)
		if !ok {
			return SolveResult{}, aiErr
		}
		payload = fallback
	}

	rec := ProblemRecord{
		PublicID:             problemID,
		UserID:               actor,
		SpaceID:              spaceID,
		Mode:                 ModeSolve,
		JudgeSessionID:       sessionID,
		RawQuestionText:      payload.RawQuestionText,
		QuestionText:         payload.QuestionText,
		AnswerText:           "",
		CorrectionSource:     payload.CorrectionSource,
		CorrectionConfidence: payload.CorrectionConfidence,
		KnowledgeTags:        nonNilStrs(payload.KnowledgeTags),
		ResultSource:         payload.ResultSource,
		CreatedAt:            now,
		UpdatedAt:            now,
	}
	sess := JudgeSession{
		PublicID:        sessionID,
		UserID:          actor,
		SpaceID:         spaceID,
		ProblemRecordID: problemID,
		QuestionText:    payload.QuestionText,
		Status:          StatusSolved,
		ExpiresAt:       expAt,
		CreatedAt:       now,
		UpdatedAt:       now,
	}
	if _, _, err := s.repo.CreateSolved(ctx, rec, sess); err != nil {
		return SolveResult{}, err
	}
	// 临时参考解仅存入 Go Redis（30m TTL），绝不写入 MySQL。
	ref := redis.PhotoRef{
		ProblemRecordID:   problemID,
		JudgeSessionID:    sessionID,
		QuestionText:      payload.QuestionText,
		ReferenceAnswer:   payload.Answer,
		ReferenceAnalysis: payload.Analysis,
		KnowledgeTags:     nonNilStrs(payload.KnowledgeTags),
		ResultSource:      string(payload.ResultSource),
	}
	if err := s.refs.SetPhotoRef(ctx, sessionID, ref); err != nil {
		return SolveResult{}, fmt.Errorf("store photo ref in redis: %w", err)
	}
	return SolveResult{
		Mode:            ModeSolve,
		ProblemRecordID: problemID,
		JudgeSessionID:  sessionID,
		QuestionText:    payload.QuestionText,
		Solution: Solution{
			Answer:        payload.Answer,
			Analysis:      payload.Analysis,
			KnowledgeTags: nonNilStrs(payload.KnowledgeTags),
		},
		ExpiresAt:    expAt,
		ResultSource: payload.ResultSource,
	}, nil
}

// Judge 执行同步第二步手写解答判题，从 Redis 读取参考解传给无状态 ai-service 并在完成后删键。
func (s *Service) Judge(ctx context.Context, in JudgeInput) (JudgeResult, error) {
	return s.judge(ctx, in, nil)
}

// JudgeStream 执行流式第二步手写解答判题，透传中间进度与增量事件并在落库后立即删 Redis 键。
func (s *Service) JudgeStream(
	ctx context.Context,
	in JudgeInput,
	emit StreamEmitter,
) (JudgeResult, error) {
	return s.judge(ctx, in, emit)
}

func (s *Service) judge(
	ctx context.Context,
	in JudgeInput,
	emit StreamEmitter,
) (JudgeResult, error) {
	actor, err := requireActor(in.ActorID)
	if err != nil {
		return JudgeResult{}, err
	}
	sessionID := strings.TrimSpace(in.JudgeSessionID)
	if len(sessionID) != 26 {
		return JudgeResult{}, ErrInvalidInput
	}
	mime, ocrText, err := validateMedia(in.Image, in.MimeType, in.ClientOCRText)
	if err != nil {
		return JudgeResult{}, err
	}
	spaceID, err := s.spaces.ResolveActiveSpace(ctx, actor)
	if err != nil {
		return JudgeResult{}, err
	}
	if strings.TrimSpace(spaceID) == "" {
		return JudgeResult{}, ErrNoActiveSpace
	}

	now := s.clock.Now().UTC()
	sess, rec, err := s.repo.ClaimSession(ctx, actor, spaceID, sessionID, now)
	if err != nil {
		return JudgeResult{}, err
	}

	ref, err := s.refs.GetPhotoRef(ctx, sessionID)
	if err != nil {
		s.releaseOnErr(ctx, actor, spaceID, sessionID, err)
		return JudgeResult{}, err
	}

	reqID := normalizeReqID(ctx, in.RequestID)
	callCtx := ai.WithCallAuth(ctx, ai.CallAuth{UserID: actor, SpaceID: spaceID})
	judged, aiErr := s.runJudgeAI(callCtx, ai.PhotoJudgeReq{
		RequestID:              reqID,
		ProblemRecordID:        rec.PublicID,
		JudgeSessionID:         sessionID,
		ImageBytes:             in.Image,
		MimeType:               mime,
		ClientOCRText:          ocrText,
		QuestionText:           ref.QuestionText,
		ReferenceAnswer:        ref.ReferenceAnswer,
		ReferenceAnalysis:      ref.ReferenceAnalysis,
		ReferenceKnowledgeTags: ref.KnowledgeTags,
	}, emit)
	if aiErr != nil {
		fallback, ok := tryJudgeFallback(ctx, ref.QuestionText, ocrText, aiErr, emit)
		if !ok {
			s.releaseOnErr(ctx, actor, spaceID, sessionID, aiErr)
			return JudgeResult{}, aiErr
		}
		judged = fallback
	}

	isCorrect := judged.IsCorrect
	score := judged.Score
	updated := ProblemRecord{
		PublicID:      rec.PublicID,
		Mode:          ModeJudge,
		AnswerText:    judged.Explanation,
		IsCorrect:     &isCorrect,
		Score:         &score,
		KnowledgeTags: nonNilStrs(judged.KnowledgeTags),
		ResultSource:  judged.ResultSource,
	}
	if _, err := s.repo.CompleteJudge(ctx, actor, spaceID, sess.PublicID, updated); err != nil {
		s.releaseOnErr(ctx, actor, spaceID, sessionID, err)
		return JudgeResult{}, err
	}
	// 判题事务已提交，立即清理 Redis 临时参考解（删键失败仅告警，不回滚已提交业务事实）。
	if delErr := s.refs.DelPhotoRef(ctx, sessionID); delErr != nil {
		s.logger.Warn("delete photo ref after judge failed",
			slog.String("sessionId", sessionID),
			slog.Any("err", delErr),
		)
	}
	return JudgeResult{
		Mode:            ModeJudge,
		ProblemRecordID: rec.PublicID,
		JudgeSessionID:  sessionID,
		IsCorrect:       judged.IsCorrect,
		Score:           judged.Score,
		ErrorType:       judged.ErrorType,
		Explanation:     judged.Explanation,
		Analysis:        judged.Analysis,
		KnowledgeTags:   nonNilStrs(judged.KnowledgeTags),
		ResultSource:    judged.ResultSource,
	}, nil
}

// GetRecord 查询当前用户激活空间下的单条拍照题记录。
func (s *Service) GetRecord(ctx context.Context, actorID, publicID string) (ProblemRecord, error) {
	actor, err := requireActor(actorID)
	if err != nil {
		return ProblemRecord{}, err
	}
	id := strings.TrimSpace(publicID)
	if len(id) != 26 {
		return ProblemRecord{}, ErrInvalidInput
	}
	spaceID, err := s.spaces.ResolveActiveSpace(ctx, actor)
	if err != nil {
		return ProblemRecord{}, err
	}
	rec, err := s.repo.GetRecord(ctx, actor, spaceID, id)
	if err != nil {
		return ProblemRecord{}, err
	}
	rec.KnowledgeTags = nonNilStrs(rec.KnowledgeTags)
	return rec, nil
}

// ListRecords 分页查询当前用户激活空间下的拍照题记录列表。
func (s *Service) ListRecords(
	ctx context.Context,
	actorID string,
	filter ListFilter,
) (cognorautil.Page[ProblemRecord], error) {
	actor, err := requireActor(actorID)
	if err != nil {
		return cognorautil.Page[ProblemRecord]{}, err
	}
	spaceID, err := s.spaces.ResolveActiveSpace(ctx, actor)
	if err != nil {
		return cognorautil.Page[ProblemRecord]{}, err
	}
	page, size, offset := cognorautil.NormalizePage(filter.Page, filter.Size, MaxPageSize)
	items, total, err := s.repo.ListRecords(ctx, actor, spaceID, size, offset)
	if err != nil {
		return cognorautil.Page[ProblemRecord]{}, err
	}
	if items == nil {
		items = []ProblemRecord{}
	}
	for i := range items {
		items[i].KnowledgeTags = nonNilStrs(items[i].KnowledgeTags)
	}
	hasNext := int64(offset+len(items)) < total
	return cognorautil.Page[ProblemRecord]{
		Items:   items,
		Page:    page,
		Size:    size,
		Total:   total,
		HasNext: hasNext,
	}, nil
}

func (s *Service) releaseOnErr(ctx context.Context, actor, spaceID, sessionID string, cause error) {
	target := StatusSolved
	if errors.Is(cause, ErrPhotoRefExpired) {
		target = StatusExpired
	}
	cleanCtx, cancel := cognorautil.DetachContext(ctx, 3*time.Second)
	defer cancel()
	if err := s.repo.ReleaseSession(cleanCtx, actor, spaceID, sessionID, target); err != nil {
		s.logger.Warn("release photo judge session failed",
			slog.String("sessionId", sessionID),
			slog.Any("err", err),
		)
	}
}
