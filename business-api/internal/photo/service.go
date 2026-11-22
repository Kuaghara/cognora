package photo

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"time"
)

// Service exposes photo solve and optional judge operations. It never accepts
// client-owned user or space ids as authority.
type Service interface {
	Solve(ctx context.Context, input SolveInput) (SolveResult, error)
	Judge(ctx context.Context, input JudgeInput) (JudgeResult, error)
}

// StreamingService keeps the normal business transaction while forwarding
// ai-service progress and deltas before the persisted final result.
type StreamingService interface {
	Service
	SolveStream(ctx context.Context, input SolveInput, emit StreamEmitter) (SolveResult, error)
	JudgeStream(ctx context.Context, input JudgeInput, emit StreamEmitter) (JudgeResult, error)
}

// Option customizes deterministic service behavior for tests and adapters.
type Option func(*service)

// WithClock overrides the service clock.
func WithClock(now func() time.Time) Option {
	return func(s *service) {
		if now != nil {
			s.now = now
		}
	}
}

// WithIDGenerator overrides opaque problem/session public id generation.
func WithIDGenerator(generate func() (string, error)) Option {
	return func(s *service) {
		if generate != nil {
			s.newID = generate
		}
	}
}

// WithJudgeSessionTTL overrides the optional-answer window.
func WithJudgeSessionTTL(ttl time.Duration) Option {
	return func(s *service) {
		s.judgeSessionTTL = ttl
	}
}

// WithIdempotencyTTL overrides how long completed responses are replayable.
func WithIdempotencyTTL(ttl time.Duration) Option {
	return func(s *service) {
		s.idempotencyTTL = ttl
	}
}

type service struct {
	repository      Repository
	processor       Processor
	now             func() time.Time
	newID           func() (string, error)
	judgeSessionTTL time.Duration
	idempotencyTTL  time.Duration
}

// NewService constructs the photo domain service with injected persistence and
// ai-service dependencies.
func NewService(repository Repository, processor Processor, options ...Option) (Service, error) {
	if repository == nil {
		return nil, errors.New("photo repository is required")
	}
	if processor == nil {
		return nil, errors.New("photo processor is required")
	}
	svc := &service{
		repository:      repository,
		processor:       processor,
		now:             func() time.Time { return time.Now().UTC() },
		newID:           randomPublicID,
		judgeSessionTTL: DefaultJudgeSessionTTL,
		idempotencyTTL:  DefaultIdempotencyTTL,
	}
	for _, option := range options {
		if option != nil {
			option(svc)
		}
	}
	if svc.judgeSessionTTL <= 0 {
		return nil, errors.New("judge session ttl must be positive")
	}
	if svc.idempotencyTTL <= 0 {
		return nil, errors.New("idempotency ttl must be positive")
	}
	return svc, nil
}

func (s *service) Solve(ctx context.Context, input SolveInput) (SolveResult, error) {
	return s.solve(ctx, input, nil)
}

func (s *service) SolveStream(
	ctx context.Context,
	input SolveInput,
	emit StreamEmitter,
) (SolveResult, error) {
	return s.solve(ctx, input, emit)
}

func (s *service) solve(
	ctx context.Context,
	input SolveInput,
	emit StreamEmitter,
) (SolveResult, error) {
	if ctx == nil {
		return SolveResult{}, errors.New("nil context")
	}
	actor, err := normalizeActorID(input.ActorUserID)
	if err != nil {
		return SolveResult{}, err
	}
	key, err := normalizeIdempotencyKey(input.IdempotencyKey)
	if err != nil {
		return SolveResult{}, err
	}
	requestID, err := normalizeRequestID(input.RequestID)
	if err != nil {
		return SolveResult{}, err
	}
	mimeType, clientOCRText, err := validateImageInput(input.Image, input.MimeType, input.ClientOCRText)
	if err != nil {
		return SolveResult{}, err
	}
	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return SolveResult{}, err
	}
	spaceID, err = normalizeSpaceID(spaceID)
	if err != nil {
		return SolveResult{}, err
	}

	now := s.now().UTC()
	reservation := IdempotencyRecord{
		Key:         key,
		Method:      solveMethod,
		Path:        solvePath,
		RequestHash: hashSolveInput(input),
		ExpiresAt:   now.Add(s.idempotencyTTL),
		CreatedAt:   now,
		UpdatedAt:   now,
	}
	claim, err := s.repository.ClaimIdempotency(ctx, actor, reservation)
	if err != nil {
		return SolveResult{}, err
	}
	if !claim.Acquired {
		var replay SolveResult
		if err := decodeSnapshot(claim.Record.ResponseSnapshot, &replay); err != nil {
			return SolveResult{}, err
		}
		return replay, nil
	}

	committed := false
	defer func() {
		if committed {
			return
		}
		cleanupCtx, cancel := cleanupContext(ctx)
		defer cancel()
		_ = s.repository.ReleaseIdempotency(cleanupCtx, actor, key, reservation.RequestHash)
	}()

	problemID, err := s.nextID()
	if err != nil {
		return SolveResult{}, fmt.Errorf("generate problem record id: %w", err)
	}
	judgeSessionID, err := s.nextID()
	if err != nil {
		return SolveResult{}, fmt.Errorf("generate judge session id: %w", err)
	}

	aiRequest := SolveAIRequest{
		RequestID:       requestID,
		ProblemRecordID: problemID,
		JudgeSessionID:  judgeSessionID,
		ActorUserID:     actor,
		SpaceID:         spaceID,
		Image:           append([]byte(nil), input.Image...),
		MimeType:        mimeType,
		ClientOCRText:   clientOCRText,
	}
	var aiResult SolveAIResult
	if streaming, ok := s.processor.(StreamingProcessor); ok && emit != nil {
		aiResult, err = streaming.SolveStream(ctx, aiRequest, emit)
	} else {
		aiResult, err = s.processor.Solve(ctx, aiRequest)
	}
	if err != nil {
		return SolveResult{}, err
	}
	normalized, err := normalizeSolveResult(aiResult, judgeSessionID)
	if err != nil {
		return SolveResult{}, err
	}
	completedAt := s.now().UTC()
	expiresAt := completedAt.Add(s.judgeSessionTTL)
	result := SolveResult{
		Mode:            ModeSolve,
		ProblemRecordID: problemID,
		JudgeSessionID:  judgeSessionID,
		QuestionText:    normalized.QuestionText,
		Solution: Solution{
			Answer:        normalized.Answer,
			Analysis:      normalized.Analysis,
			KnowledgeTags: append([]string(nil), normalized.KnowledgeTags...),
		},
		ExpiresAt:    expiresAt,
		ResultSource: normalized.ResultSource,
	}
	problem := ProblemRecord{
		PublicID:             problemID,
		UserID:               actor,
		SpaceID:              spaceID,
		Mode:                 ModeSolve,
		JudgeSessionID:       judgeSessionID,
		RawQuestionText:      normalized.RawQuestionText,
		QuestionText:         normalized.QuestionText,
		AnswerText:           normalized.Answer,
		CorrectionSource:     normalized.CorrectionSource,
		CorrectionConfidence: normalized.CorrectionConfidence,
		KnowledgeTags:        append([]string(nil), normalized.KnowledgeTags...),
		ResultSource:         normalized.ResultSource,
		CreatedAt:            completedAt,
		UpdatedAt:            completedAt,
	}
	session := JudgeSession{
		PublicID:        judgeSessionID,
		UserID:          actor,
		SpaceID:         spaceID,
		ProblemRecordID: problemID,
		QuestionText:    normalized.QuestionText,
		Status:          SessionSolved,
		ExpiresAt:       expiresAt,
		CreatedAt:       completedAt,
		UpdatedAt:       completedAt,
	}
	snapshot, err := snapshotOf(result)
	if err != nil {
		return SolveResult{}, fmt.Errorf("encode solve response snapshot: %w", err)
	}
	idempotency := claim.Record
	idempotency.ResponseSnapshot = snapshot
	idempotency.UpdatedAt = completedAt
	if err := s.repository.CompleteSolve(ctx, actor, spaceID, problem, session, idempotency); err != nil {
		return SolveResult{}, err
	}
	committed = true
	return result, nil
}

func (s *service) Judge(ctx context.Context, input JudgeInput) (JudgeResult, error) {
	return s.judge(ctx, input, nil)
}

func (s *service) JudgeStream(
	ctx context.Context,
	input JudgeInput,
	emit StreamEmitter,
) (JudgeResult, error) {
	return s.judge(ctx, input, emit)
}

func (s *service) judge(
	ctx context.Context,
	input JudgeInput,
	emit StreamEmitter,
) (JudgeResult, error) {
	if ctx == nil {
		return JudgeResult{}, errors.New("nil context")
	}
	actor, err := normalizeActorID(input.ActorUserID)
	if err != nil {
		return JudgeResult{}, err
	}
	key, err := normalizeIdempotencyKey(input.IdempotencyKey)
	if err != nil {
		return JudgeResult{}, err
	}
	requestID, err := normalizeRequestID(input.RequestID)
	if err != nil {
		return JudgeResult{}, err
	}
	sessionID, err := normalizeJudgeSessionID(input.JudgeSessionID)
	if err != nil {
		return JudgeResult{}, err
	}
	mimeType, clientOCRText, err := validateImageInput(input.Image, input.MimeType, input.ClientOCRText)
	if err != nil {
		return JudgeResult{}, err
	}
	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return JudgeResult{}, err
	}
	spaceID, err = normalizeSpaceID(spaceID)
	if err != nil {
		return JudgeResult{}, err
	}

	now := s.now().UTC()
	reservation := IdempotencyRecord{
		Key:         key,
		Method:      judgeMethod,
		Path:        judgePath,
		RequestHash: hashJudgeInput(input),
		ExpiresAt:   now.Add(s.idempotencyTTL),
		CreatedAt:   now,
		UpdatedAt:   now,
	}
	claim, err := s.repository.ClaimIdempotency(ctx, actor, reservation)
	if err != nil {
		return JudgeResult{}, err
	}
	if !claim.Acquired {
		var replay JudgeResult
		if err := decodeSnapshot(claim.Record.ResponseSnapshot, &replay); err != nil {
			return JudgeResult{}, err
		}
		return replay, nil
	}

	began := false
	committed := false
	defer func() {
		if committed {
			return
		}
		cleanupCtx, cancel := cleanupContext(ctx)
		defer cancel()
		if began {
			_ = s.repository.FailJudge(cleanupCtx, actor, spaceID, sessionID, s.now().UTC())
		}
		_ = s.repository.ReleaseIdempotency(cleanupCtx, actor, key, reservation.RequestHash)
	}()

	current, err := s.repository.BeginJudge(ctx, actor, spaceID, sessionID, reservation, now)
	if err != nil {
		return JudgeResult{}, err
	}
	began = true

	aiRequest := JudgeAIRequest{
		RequestID:       requestID,
		ProblemRecordID: current.Problem.PublicID,
		JudgeSessionID:  sessionID,
		ActorUserID:     actor,
		SpaceID:         spaceID,
		QuestionText:    current.Problem.QuestionText,
		Image:           append([]byte(nil), input.Image...),
		MimeType:        mimeType,
		ClientOCRText:   clientOCRText,
	}
	var aiResult JudgeAIResult
	if streaming, ok := s.processor.(StreamingProcessor); ok && emit != nil {
		aiResult, err = streaming.JudgeStream(ctx, aiRequest, emit)
	} else {
		aiResult, err = s.processor.Judge(ctx, aiRequest)
	}
	if err != nil {
		return JudgeResult{}, err
	}
	normalized, err := normalizeJudgeResult(aiResult)
	if err != nil {
		return JudgeResult{}, err
	}
	completedAt := s.now().UTC()
	result := JudgeResult{
		Mode:            ModeJudge,
		ProblemRecordID: current.Problem.PublicID,
		JudgeSessionID:  sessionID,
		IsCorrect:       normalized.IsCorrect,
		Score:           normalized.Score,
		ErrorType:       normalized.ErrorType,
		Explanation:     normalized.Explanation,
		Analysis:        normalized.Analysis,
		KnowledgeTags:   append([]string(nil), normalized.KnowledgeTags...),
		ResultSource:    normalized.ResultSource,
	}
	isCorrect := normalized.IsCorrect
	score := normalized.Score
	problem := cloneProblem(current.Problem)
	problem.Mode = ModeJudge
	problem.IsCorrect = &isCorrect
	problem.Score = &score
	problem.KnowledgeTags = append([]string(nil), normalized.KnowledgeTags...)
	problem.ResultSource = normalized.ResultSource
	problem.UpdatedAt = completedAt
	session := cloneSession(current.Session)
	session.Status = SessionCompleted
	session.UpdatedAt = completedAt

	snapshot, err := snapshotOf(result)
	if err != nil {
		return JudgeResult{}, fmt.Errorf("encode judge response snapshot: %w", err)
	}
	idempotency := claim.Record
	idempotency.ResponseSnapshot = snapshot
	idempotency.UpdatedAt = completedAt
	if err := s.repository.CompleteJudge(ctx, actor, spaceID, problem, session, idempotency); err != nil {
		return JudgeResult{}, err
	}
	committed = true
	return result, nil
}

var _ StreamingService = (*service)(nil)

func (s *service) nextID() (string, error) {
	id, err := s.newID()
	if err != nil {
		return "", err
	}
	id = strings.TrimSpace(id)
	if !validPublicID(id) {
		return "", errors.New("public id generator must return exactly 26 base32 characters")
	}
	return id, nil
}

func normalizeSolveResult(result SolveAIResult, expectedSessionID string) (SolveAIResult, error) {
	questionText, err := normalizeQuestionText(result.QuestionText)
	if err != nil {
		return SolveAIResult{}, err
	}
	rawQuestionText, err := normalizeOptionalText(result.RawQuestionText, MaxQuestionTextLength)
	if err != nil {
		return SolveAIResult{}, err
	}
	if rawQuestionText == "" {
		rawQuestionText = questionText
	}
	answer, err := normalizeAnswerText(result.Answer)
	if err != nil {
		return SolveAIResult{}, err
	}
	analysis, err := normalizeOptionalText(result.Analysis, MaxAnswerTextLength)
	if err != nil {
		return SolveAIResult{}, err
	}
	tags, err := normalizeKnowledgeTags(result.KnowledgeTags)
	if err != nil {
		return SolveAIResult{}, err
	}
	source, err := normalizeResultSource(result.ResultSource)
	if err != nil {
		return SolveAIResult{}, err
	}
	correctionSource, correctionConfidence, err := normalizeCorrection(
		result.CorrectionSource,
		result.CorrectionConfidence,
	)
	if err != nil {
		return SolveAIResult{}, err
	}
	sessionID := strings.TrimSpace(result.JudgeSessionID)
	if sessionID == "" {
		sessionID = expectedSessionID
	}
	if sessionID != expectedSessionID || !validPublicID(sessionID) {
		return SolveAIResult{}, ErrInvalidAIResult
	}
	result.RawQuestionText = rawQuestionText
	result.QuestionText = questionText
	result.Answer = answer
	result.Analysis = analysis
	result.KnowledgeTags = tags
	result.JudgeSessionID = sessionID
	result.ResultSource = source
	result.CorrectionSource = correctionSource
	result.CorrectionConfidence = correctionConfidence
	return result, nil
}

func normalizeJudgeResult(result JudgeAIResult) (JudgeAIResult, error) {
	if result.Score < 0 || result.Score > 100 {
		return JudgeAIResult{}, ErrInvalidAIResult
	}
	tags, err := normalizeKnowledgeTags(result.KnowledgeTags)
	if err != nil {
		return JudgeAIResult{}, err
	}
	source, err := normalizeResultSource(result.ResultSource)
	if err != nil {
		return JudgeAIResult{}, err
	}
	errorType, err := normalizeOptionalText(result.ErrorType, 64)
	if err != nil {
		return JudgeAIResult{}, err
	}
	explanation, err := normalizeOptionalText(result.Explanation, MaxAnswerTextLength)
	if err != nil {
		return JudgeAIResult{}, err
	}
	analysis, err := normalizeOptionalText(result.Analysis, MaxAnswerTextLength)
	if err != nil {
		return JudgeAIResult{}, err
	}
	result.KnowledgeTags = tags
	result.ResultSource = source
	result.ErrorType = errorType
	result.Explanation = explanation
	result.Analysis = analysis
	return result, nil
}
