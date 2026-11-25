package recite

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base32"
	"encoding/hex"
	"errors"
	"fmt"
	"strings"
	"time"
	"unicode/utf8"
)

const publicIDEncodingAlphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

var publicIDEncoding = base32.NewEncoding(publicIDEncodingAlphabet).WithPadding(base32.NoPadding)

// Transcriber is the final server-side ASR port. On-device transcripts should
// use SubmitTranscript and are persisted in business_db.
type Transcriber interface {
	Finalize(ctx context.Context, sessionID string) (ASRResult, error)
	Cancel(ctx context.Context, sessionID string) error
}

// Reviewer performs optional semantic review only for scores in
// [ReviewMinAccuracy, ReviewMaxAccuracy).
type Reviewer interface {
	Review(ctx context.Context, request ReviewRequest) (ReviewResult, error)
}

// StreamingReviewer preserves ai-service review deltas while returning the
// same validated suggestion used by the unary reviewer path.
type StreamingReviewer interface {
	ReviewStream(
		ctx context.Context,
		request ReviewRequest,
		emit StreamEmitter,
	) (ReviewResult, error)
}

// Service exposes recite article CRUD and the start/finish/confirm/cancel check
// lifecycle. Actor identity always comes from the authenticated JWT principal.
type Service interface {
	ListArticles(ctx context.Context, actorUserID string, options ArticleListOptions) (ArticlePage, error)
	CreateArticle(ctx context.Context, actorUserID string, input CreateArticleInput) (Article, error)
	UpdateArticle(ctx context.Context, actorUserID, articlePublicID string, input UpdateArticleInput) (Article, error)
	DeleteArticle(ctx context.Context, actorUserID, articlePublicID string) error

	StartCheck(ctx context.Context, actorUserID, articlePublicID string) (CheckSession, error)
	SubmitTranscript(ctx context.Context, actorUserID, sessionID string, result ASRResult) error
	FinishCheck(ctx context.Context, actorUserID, sessionID string) (CheckResult, error)
	ReviewText(
		ctx context.Context,
		actorUserID string,
		targetText string,
		asrText string,
		asrConfidence float64,
	) (CheckResult, error)
	ConfirmCheck(ctx context.Context, actorUserID, sessionID, idempotencyKey string) (Record, error)
	CancelCheck(ctx context.Context, actorUserID, sessionID string) error
}

// StreamingService preserves the durable finish transaction while forwarding
// progress and optional AI review deltas before final persistence.
type StreamingService interface {
	Service
	FinishCheckStream(
		ctx context.Context,
		actorUserID, sessionID string,
		emit StreamEmitter,
	) (CheckResult, error)
}

func (s *service) SubmitTranscript(
	ctx context.Context,
	actorUserID, sessionID string,
	result ASRResult,
) error {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return err
	}
	normalizedSessionID, err := normalizePublicID(sessionID, ErrInvalidSessionID)
	if err != nil {
		return err
	}
	if err := validateASRResult(result); err != nil {
		return err
	}
	spaceID, err := s.resolveActiveSpace(ctx, actor)
	if err != nil {
		return err
	}
	return s.repository.SaveCheckTranscript(
		ctx,
		actor,
		spaceID,
		normalizedSessionID,
		result,
		s.now().UTC(),
	)
}

// Option customizes deterministic service behavior.
type Option func(*service)

// WithClock overrides the service clock.
func WithClock(now func() time.Time) Option {
	return func(s *service) {
		if now != nil {
			s.now = now
		}
	}
}

// WithIDGenerator overrides opaque public-ID generation.
func WithIDGenerator(generate func() (string, error)) Option {
	return func(s *service) {
		if generate != nil {
			s.newID = generate
		}
	}
}

// WithSessionTTL changes the durable check-session lifetime.
func WithSessionTTL(ttl time.Duration) Option {
	return func(s *service) {
		if ttl > 0 {
			s.sessionTTL = ttl
		}
	}
}

// WithTranscriber injects the ASR finalization port.
func WithTranscriber(transcriber Transcriber) Option {
	return func(s *service) {
		if transcriber != nil {
			s.transcriber = transcriber
		}
	}
}

// WithReviewer injects the optional AI review port.
func WithReviewer(reviewer Reviewer) Option {
	return func(s *service) {
		if reviewer != nil {
			s.reviewer = reviewer
		}
	}
}

type service struct {
	repository  Repository
	transcriber Transcriber
	reviewer    Reviewer
	now         func() time.Time
	newID       func() (string, error)
	sessionTTL  time.Duration
}

// NewService creates a recite domain service.
func NewService(repository Repository, options ...Option) (Service, error) {
	if repository == nil {
		return nil, errors.New("recite repository is required")
	}
	svc := &service{
		repository: repository,
		now:        func() time.Time { return time.Now().UTC() },
		newID:      randomPublicID,
		sessionTTL: DefaultSessionTTL,
	}
	for _, option := range options {
		if option != nil {
			option(svc)
		}
	}
	return svc, nil
}

var _ StreamingService = (*service)(nil)

func (s *service) ListArticles(
	ctx context.Context,
	actorUserID string,
	options ArticleListOptions,
) (ArticlePage, error) {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return ArticlePage{}, err
	}
	offset, limit, err := normalizeArticleListOptions(options)
	if err != nil {
		return ArticlePage{}, err
	}
	spaceID, err := s.resolveActiveSpace(ctx, actor)
	if err != nil {
		return ArticlePage{}, err
	}
	items, err := s.repository.ListArticles(ctx, actor, spaceID, offset, limit+1)
	if err != nil {
		return ArticlePage{}, err
	}
	hasMore := len(items) > limit
	if hasMore {
		items = items[:limit]
	}
	return ArticlePage{
		Items:   cloneArticles(items),
		Offset:  offset,
		Limit:   limit,
		HasMore: hasMore,
	}, nil
}

func (s *service) CreateArticle(
	ctx context.Context,
	actorUserID string,
	input CreateArticleInput,
) (Article, error) {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return Article{}, err
	}
	prepared, err := prepareCreateArticle(input)
	if err != nil {
		return Article{}, err
	}
	spaceID, err := s.resolveActiveSpace(ctx, actor)
	if err != nil {
		return Article{}, err
	}
	now := s.now().UTC()
	for attempt := 0; attempt < MaxSessionIDAttempts; attempt++ {
		publicID, idErr := s.nextPublicID()
		if idErr != nil {
			return Article{}, fmt.Errorf("generate recite article id: %w", idErr)
		}
		article := Article{
			PublicID:         publicID,
			UserID:           actor,
			SpaceID:          spaceID,
			Title:            prepared.Title,
			Content:          prepared.Content,
			SourceType:       prepared.SourceType,
			SourceMaterialID: prepared.SourceMaterialID,
			SourceSectionID:  prepared.SourceSectionID,
			CreatedAt:        now,
			UpdatedAt:        now,
		}
		created, createErr := s.repository.CreateArticle(ctx, actor, spaceID, article)
		if errors.Is(createErr, ErrArticleConflict) {
			continue
		}
		if createErr != nil {
			return Article{}, createErr
		}
		return cloneArticle(created), nil
	}
	return Article{}, ErrArticleConflict
}

func (s *service) UpdateArticle(
	ctx context.Context,
	actorUserID, articlePublicID string,
	input UpdateArticleInput,
) (Article, error) {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return Article{}, err
	}
	publicID, err := normalizePublicID(articlePublicID, ErrInvalidArticleID)
	if err != nil {
		return Article{}, err
	}
	spaceID, err := s.resolveActiveSpace(ctx, actor)
	if err != nil {
		return Article{}, err
	}
	current, err := s.repository.GetArticle(ctx, actor, spaceID, publicID)
	if err != nil {
		return Article{}, err
	}
	if current.IsBuiltin {
		return Article{}, ErrArticleReadOnly
	}
	updated, err := prepareUpdateArticle(current, input)
	if err != nil {
		return Article{}, err
	}
	updated.UpdatedAt = s.now().UTC()
	stored, err := s.repository.UpdateArticle(ctx, actor, spaceID, updated)
	if err != nil {
		return Article{}, err
	}
	return cloneArticle(stored), nil
}

func (s *service) DeleteArticle(ctx context.Context, actorUserID, articlePublicID string) error {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return err
	}
	publicID, err := normalizePublicID(articlePublicID, ErrInvalidArticleID)
	if err != nil {
		return err
	}
	spaceID, err := s.resolveActiveSpace(ctx, actor)
	if err != nil {
		return err
	}
	current, err := s.repository.GetArticle(ctx, actor, spaceID, publicID)
	if err != nil {
		return err
	}
	if current.IsBuiltin {
		return ErrArticleReadOnly
	}
	return s.repository.SoftDeleteArticle(ctx, actor, spaceID, publicID, s.now().UTC())
}

func (s *service) StartCheck(
	ctx context.Context,
	actorUserID, articlePublicID string,
) (CheckSession, error) {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return CheckSession{}, err
	}
	publicID, err := normalizePublicID(articlePublicID, ErrInvalidArticleID)
	if err != nil {
		return CheckSession{}, err
	}
	spaceID, err := s.resolveActiveSpace(ctx, actor)
	if err != nil {
		return CheckSession{}, err
	}
	now := s.now().UTC()
	for attempt := 0; attempt < MaxSessionIDAttempts; attempt++ {
		sessionID, idErr := s.nextPublicID()
		if idErr != nil {
			return CheckSession{}, fmt.Errorf("generate recite session id: %w", idErr)
		}
		check, createErr := s.repository.CreateCheckSession(
			ctx,
			actor,
			spaceID,
			publicID,
			sessionID,
			now,
			now.Add(s.sessionTTL),
		)
		if errors.Is(createErr, ErrSessionConflict) {
			continue
		}
		if createErr != nil {
			return CheckSession{}, createErr
		}
		return check, nil
	}
	return CheckSession{}, ErrRecordConflict
}

func (s *service) FinishCheck(
	ctx context.Context,
	actorUserID, sessionID string,
) (CheckResult, error) {
	return s.finishCheck(ctx, actorUserID, sessionID, nil)
}

func (s *service) FinishCheckStream(
	ctx context.Context,
	actorUserID, sessionID string,
	emit StreamEmitter,
) (CheckResult, error) {
	return s.finishCheck(ctx, actorUserID, sessionID, emit)
}

func (s *service) finishCheck(
	ctx context.Context,
	actorUserID, sessionID string,
	emit StreamEmitter,
) (CheckResult, error) {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return CheckResult{}, err
	}
	normalizedSessionID, err := normalizePublicID(sessionID, ErrInvalidSessionID)
	if err != nil {
		return CheckResult{}, err
	}
	spaceID, err := s.resolveActiveSpace(ctx, actor)
	if err != nil {
		return CheckResult{}, err
	}
	now := s.now().UTC()
	stored, err := s.repository.BeginCheckFinish(
		ctx,
		actor,
		spaceID,
		normalizedSessionID,
		now,
	)
	if err != nil {
		return CheckResult{}, err
	}
	switch stored.Status {
	case CheckStatusFinished, CheckStatusConfirmed:
		if stored.Result == nil {
			return CheckResult{}, ErrSessionConflict
		}
		return cloneCheckResult(*stored.Result), nil
	case CheckStatusCancelled:
		return CheckResult{}, ErrCheckCancelled
	case CheckStatusExpired:
		return CheckResult{}, ErrSessionExpired
	case CheckStatusActive, CheckStatusFinishing:
	default:
		return CheckResult{}, ErrSessionConflict
	}

	check := stored.Check
	release := func() {
		_ = s.repository.ReleaseCheckFinish(
			context.WithoutCancel(ctx),
			actor,
			spaceID,
			normalizedSessionID,
		)
	}
	if err := emitCheckEvent(emit, StreamEvent{Event: "progress", Stage: "transcript"}); err != nil {
		release()
		return CheckResult{}, err
	}

	var asr ASRResult
	if stored.Transcript != nil {
		asr = *stored.Transcript
	} else {
		if err := emitCheckEvent(emit, StreamEvent{Event: "progress", Stage: "asr"}); err != nil {
			release()
			return CheckResult{}, err
		}
		if s.transcriber == nil {
			release()
			return CheckResult{}, ErrASRUnavailable
		}
		var finalizeErr error
		asr, finalizeErr = s.transcriber.Finalize(ctx, normalizedSessionID)
		if finalizeErr != nil {
			release()
			if ctx.Err() != nil {
				return CheckResult{}, ctx.Err()
			}
			return CheckResult{}, fmt.Errorf("%w: %v", ErrASRUnavailable, finalizeErr)
		}
		if err := validateASRResult(asr); err != nil {
			release()
			return CheckResult{}, err
		}
		if err := s.repository.SaveCheckTranscript(
			ctx,
			actor,
			spaceID,
			normalizedSessionID,
			asr,
			s.now().UTC(),
		); err != nil {
			release()
			return CheckResult{}, err
		}
	}
	if err := validateASRResult(asr); err != nil {
		release()
		return CheckResult{}, err
	}
	if err := emitCheckEvent(emit, StreamEvent{Event: "progress", Stage: "comparison"}); err != nil {
		release()
		return CheckResult{}, err
	}

	comparison, err := compareTexts(
		check.TargetText,
		asr.Text,
		asr.Confidence,
		asr.LowConfidenceWords,
	)
	if err != nil {
		release()
		return CheckResult{}, err
	}

	suggestion := deterministicSuggestion(comparison)
	suggestionSource := SuggestionRule
	if shouldReview(comparison.Accuracy) && s.reviewer != nil {
		reviewRequest := ReviewRequest{
			UserID:             actor,
			SpaceID:            spaceID,
			SessionID:          normalizedSessionID,
			ArticlePublicID:    check.ArticlePublicID,
			TargetText:         check.TargetText,
			ASRText:            asr.Text,
			ASRConfidence:      asr.Confidence,
			DeterministicScore: comparison.Accuracy,
			Comparison:         cloneComparison(comparison),
		}
		if err := emitCheckEvent(emit, StreamEvent{Event: "progress", Stage: "review"}); err != nil {
			release()
			return CheckResult{}, err
		}
		var (
			review    ReviewResult
			reviewErr error
		)
		if streaming, ok := s.reviewer.(StreamingReviewer); ok && emit != nil {
			review, reviewErr = streaming.ReviewStream(ctx, reviewRequest, emit)
		} else {
			review, reviewErr = s.reviewer.Review(ctx, reviewRequest)
		}
		switch {
		case reviewErr != nil && ctx.Err() != nil:
			release()
			return CheckResult{}, ctx.Err()
		case reviewErr == nil:
			reviewSuggestion := truncateRunes(strings.TrimSpace(review.Suggestion), MaxSuggestionRunes)
			if reviewSuggestion != "" {
				if suggestion == "" {
					suggestion = reviewSuggestion
					suggestionSource = SuggestionServerAI
				} else {
					suggestion = truncateRunes(strings.TrimSpace(suggestion+" "+reviewSuggestion), MaxSuggestionRunes)
					suggestionSource = SuggestionHybrid
				}
			}
		}
	}

	result := CheckResult{
		SessionID:          normalizedSessionID,
		ArticlePublicID:    check.ArticlePublicID,
		ArticleTitle:       check.ArticleTitle,
		TargetText:         check.TargetText,
		ASRText:            asr.Text,
		NormalizedASRText:  comparison.NormalizedASRText,
		ASRConfidence:      asr.Confidence,
		Accuracy:           comparison.Accuracy,
		MissingWords:       cloneStrings(comparison.MissingWords),
		WrongWords:         cloneStrings(comparison.WrongWords),
		LowConfidenceWords: cloneStrings(comparison.LowConfidenceWords),
		Suggestion:         suggestion,
		LowAccuracy:        comparison.Accuracy < LowAccuracyThreshold,
		ComparisonVersion:  comparison.ComparisonVersion,
		SuggestionSource:   suggestionSource,
		FinishedAt:         s.now().UTC(),
	}
	if err := emitCheckEvent(emit, StreamEvent{Event: "progress", Stage: "persist"}); err != nil {
		release()
		return CheckResult{}, err
	}
	completed, err := s.repository.CompleteCheck(ctx, actor, spaceID, result)
	if err != nil {
		return CheckResult{}, err
	}
	return cloneCheckResult(completed), nil
}

func emitCheckEvent(emit StreamEmitter, event StreamEvent) error {
	if emit == nil {
		return nil
	}
	return emit(event)
}

func (s *service) ReviewText(
	ctx context.Context,
	actorUserID string,
	targetText string,
	asrText string,
	asrConfidence float64,
) (CheckResult, error) {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return CheckResult{}, err
	}
	spaceID, _ := s.repository.ResolveActiveSpaceID(ctx, actor)
	targetText = strings.TrimSpace(targetText)
	asrText = strings.TrimSpace(asrText)
	if targetText == "" || asrText == "" ||
		utf8.RuneCountInString(targetText) > MaxASRTextRunes ||
		utf8.RuneCountInString(asrText) > MaxASRTextRunes ||
		asrConfidence < 0 || asrConfidence > 1 {
		return CheckResult{}, ErrInvalidInput
	}
	comparison, err := compareTexts(targetText, asrText, asrConfidence, nil)
	if err != nil {
		return CheckResult{}, err
	}
	suggestion := deterministicSuggestion(comparison)
	suggestionSource := SuggestionRule
	if shouldReview(comparison.Accuracy) && s.reviewer != nil {
		review, reviewErr := s.reviewer.Review(ctx, ReviewRequest{
			UserID:             actor,
			SpaceID:            spaceID,
			SessionID:          "adhoc",
			TargetText:         targetText,
			ASRText:            asrText,
			ASRConfidence:      asrConfidence,
			DeterministicScore: comparison.Accuracy,
			Comparison:         cloneComparison(comparison),
		})
		if reviewErr == nil {
			reviewSuggestion := truncateRunes(
				strings.TrimSpace(review.Suggestion),
				MaxSuggestionRunes,
			)
			if reviewSuggestion != "" {
				if suggestion == "" {
					suggestion = reviewSuggestion
					suggestionSource = SuggestionServerAI
				} else {
					suggestion = truncateRunes(
						strings.TrimSpace(suggestion+" "+reviewSuggestion),
						MaxSuggestionRunes,
					)
					suggestionSource = SuggestionHybrid
				}
			}
		}
	}
	return CheckResult{
		ArticleTitle:       "快速背诵检查",
		TargetText:         targetText,
		ASRText:            asrText,
		NormalizedASRText:  comparison.NormalizedASRText,
		ASRConfidence:      asrConfidence,
		Accuracy:           comparison.Accuracy,
		MissingWords:       cloneStrings(comparison.MissingWords),
		WrongWords:         cloneStrings(comparison.WrongWords),
		LowConfidenceWords: cloneStrings(comparison.LowConfidenceWords),
		Suggestion:         suggestion,
		LowAccuracy:        comparison.Accuracy < LowAccuracyThreshold,
		ComparisonVersion:  comparison.ComparisonVersion,
		SuggestionSource:   suggestionSource,
		FinishedAt:         s.now().UTC(),
	}, nil
}

func (s *service) ConfirmCheck(
	ctx context.Context,
	actorUserID, sessionID, idempotencyKey string,
) (Record, error) {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return Record{}, err
	}
	normalizedSessionID, err := normalizePublicID(sessionID, ErrInvalidSessionID)
	if err != nil {
		return Record{}, err
	}
	keyHash, err := hashIdempotencyKey(idempotencyKey)
	if err != nil {
		return Record{}, err
	}
	spaceID, err := s.resolveActiveSpace(ctx, actor)
	if err != nil {
		return Record{}, err
	}
	now := s.now().UTC()
	stored, err := s.repository.GetCheckSession(ctx, actor, spaceID, normalizedSessionID, now)
	if err != nil {
		return Record{}, err
	}
	switch stored.Status {
	case CheckStatusCancelled:
		return Record{}, ErrCheckCancelled
	case CheckStatusExpired:
		return Record{}, ErrSessionExpired
	case CheckStatusActive, CheckStatusFinishing:
		return Record{}, ErrSessionNotFinished
	case CheckStatusFinished, CheckStatusConfirmed:
		if stored.Result == nil {
			return Record{}, ErrSessionConflict
		}
	default:
		return Record{}, ErrSessionConflict
	}
	result := cloneCheckResult(*stored.Result)
	requestHash := buildRequestHash(normalizedSessionID, result)
	asrConfidence := result.ASRConfidence
	candidate := Record{
		PublicID:           "",
		UserID:             actor,
		SpaceID:            spaceID,
		ArticlePublicID:    result.ArticlePublicID,
		SessionID:          normalizedSessionID,
		IdempotencyKeyHash: keyHash,
		RequestHash:        requestHash,
		ArticleTitle:       result.ArticleTitle,
		TargetText:         result.TargetText,
		ASRText:            result.ASRText,
		NormalizedASRText:  result.NormalizedASRText,
		ASRConfidence:      &asrConfidence,
		Accuracy:           result.Accuracy,
		MissingWords:       cloneStrings(result.MissingWords),
		WrongWords:         cloneStrings(result.WrongWords),
		LowConfidenceWords: cloneStrings(result.LowConfidenceWords),
		Suggestion:         result.Suggestion,
		LowAccuracy:        result.LowAccuracy,
		ComparisonVersion:  result.ComparisonVersion,
		SuggestionSource:   result.SuggestionSource,
		CreatedAt:          now,
	}
	var record Record
	for attempt := 0; attempt < MaxRecordIDAttempts; attempt++ {
		publicID, idErr := s.nextPublicID()
		if idErr != nil {
			return Record{}, fmt.Errorf("generate recite record id: %w", idErr)
		}
		candidate.PublicID = publicID
		storedRecord, _, confirmErr := s.repository.ConfirmCheck(
			ctx,
			actor,
			spaceID,
			normalizedSessionID,
			keyHash,
			requestHash,
			candidate,
			now,
		)
		if errors.Is(confirmErr, ErrRecordConflict) {
			continue
		}
		if confirmErr != nil {
			return Record{}, confirmErr
		}
		record = storedRecord
		break
	}
	if record.PublicID == "" {
		return Record{}, ErrRecordConflict
	}
	return cloneRecord(record), nil
}

func (s *service) CancelCheck(ctx context.Context, actorUserID, sessionID string) error {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return err
	}
	normalizedSessionID, err := normalizePublicID(sessionID, ErrInvalidSessionID)
	if err != nil {
		return err
	}
	spaceID, err := s.resolveActiveSpace(ctx, actor)
	if err != nil {
		return err
	}
	if err := s.repository.CancelCheck(
		ctx,
		actor,
		spaceID,
		normalizedSessionID,
		s.now().UTC(),
	); err != nil {
		switch {
		case errors.Is(err, ErrCheckCancelled):
			return nil
		case errors.Is(err, ErrCheckAlreadyConfirmed):
			return ErrCheckAlreadyConfirmed
		default:
			return err
		}
	}
	if s.transcriber != nil {
		_ = s.transcriber.Cancel(ctx, normalizedSessionID)
	}
	return nil
}

func (s *service) resolveActiveSpace(ctx context.Context, actor string) (string, error) {
	if ctx == nil {
		return "", errors.New("nil context")
	}
	if err := ctx.Err(); err != nil {
		return "", err
	}
	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return "", err
	}
	spaceID = strings.TrimSpace(spaceID)
	if spaceID == "" {
		return "", ErrInvalidSpaceID
	}
	return spaceID, nil
}

func (s *service) nextPublicID() (string, error) {
	publicID, err := s.newID()
	if err != nil {
		return "", err
	}
	publicID = strings.ToUpper(strings.TrimSpace(publicID))
	if !validPublicID(publicID) {
		return "", ErrInvalidInput
	}
	return publicID, nil
}

func prepareCreateArticle(input CreateArticleInput) (Article, error) {
	title := strings.TrimSpace(input.Title)
	content := strings.TrimSpace(input.Content)
	if title == "" || utf8.RuneCountInString(title) > MaxArticleTitleRunes {
		return Article{}, ErrInvalidInput
	}
	if content == "" || utf8.RuneCountInString(content) > MaxArticleContentRunes {
		return Article{}, ErrInvalidInput
	}
	sourceType := input.SourceType
	if sourceType == "" {
		sourceType = SourceManual
	}
	materialID := strings.TrimSpace(input.SourceMaterialID)
	sectionID := strings.TrimSpace(input.SourceSectionID)
	if sourceType != SourceManual && sourceType != SourceMaterial {
		return Article{}, ErrInvalidSource
	}
	if sourceType == SourceManual && (materialID != "" || sectionID != "") {
		return Article{}, ErrInvalidSource
	}
	if sourceType == SourceMaterial && materialID == "" {
		return Article{}, ErrInvalidSource
	}
	if materialID != "" && !validPublicID(strings.ToUpper(materialID)) {
		return Article{}, ErrInvalidSource
	}
	if sectionID != "" && !validPublicID(strings.ToUpper(sectionID)) {
		return Article{}, ErrInvalidSource
	}
	return Article{
		Title:            title,
		Content:          content,
		SourceType:       sourceType,
		SourceMaterialID: strings.ToUpper(materialID),
		SourceSectionID:  strings.ToUpper(sectionID),
	}, nil
}

func prepareUpdateArticle(current Article, input UpdateArticleInput) (Article, error) {
	updated := cloneArticle(current)
	if input.Title != nil {
		title := strings.TrimSpace(*input.Title)
		if title == "" || utf8.RuneCountInString(title) > MaxArticleTitleRunes {
			return Article{}, ErrInvalidInput
		}
		updated.Title = title
	}
	if input.Content != nil {
		content := strings.TrimSpace(*input.Content)
		if content == "" || utf8.RuneCountInString(content) > MaxArticleContentRunes {
			return Article{}, ErrInvalidInput
		}
		updated.Content = content
	}
	return updated, nil
}

func normalizeArticleListOptions(options ArticleListOptions) (int, int, error) {
	if options.Offset < 0 {
		return 0, 0, ErrInvalidInput
	}
	limit := options.Limit
	if limit == 0 {
		limit = DefaultArticlePageSize
	}
	if limit < 1 || limit > MaxArticlePageSize {
		return 0, 0, ErrInvalidInput
	}
	return options.Offset, limit, nil
}

func validateASRResult(asr ASRResult) error {
	if strings.TrimSpace(asr.Text) == "" || utf8.RuneCountInString(asr.Text) > MaxASRTextRunes {
		return ErrInvalidASRResult
	}
	if asr.Confidence < 0 || asr.Confidence > 1 {
		return ErrInvalidASRResult
	}
	return nil
}

func normalizeActorID(value string) (string, error) {
	value = strings.TrimSpace(value)
	if value == "" {
		return "", ErrInvalidActorID
	}
	return value, nil
}

func normalizePublicID(value string, invalid error) (string, error) {
	value = strings.ToUpper(strings.TrimSpace(value))
	if !validPublicID(value) {
		return "", invalid
	}
	return value, nil
}

func validPublicID(value string) bool {
	if len(value) != 26 {
		return false
	}
	for _, r := range value {
		if !strings.ContainsRune(publicIDEncodingAlphabet, r) {
			return false
		}
	}
	return true
}

func randomPublicID() (string, error) {
	var raw [16]byte
	if _, err := rand.Read(raw[:]); err != nil {
		return "", err
	}
	return publicIDEncoding.EncodeToString(raw[:]), nil
}

func hashIdempotencyKey(value string) (string, error) {
	value = strings.TrimSpace(value)
	if value == "" || utf8.RuneCountInString(value) > MaxIdempotencyKeyRunes {
		return "", ErrInvalidIdempotencyKey
	}
	hash := sha256.New()
	_, _ = hash.Write([]byte(value))
	return hex.EncodeToString(hash.Sum(nil)), nil
}

func buildRequestHash(sessionID string, result CheckResult) string {
	hash := sha256.New()
	for _, value := range []string{
		sessionID,
		result.ArticlePublicID,
		result.NormalizedASRText,
		fmt.Sprintf("%.2f", result.Accuracy),
		result.ComparisonVersion,
		strings.Join(result.MissingWords, "\x00"),
		strings.Join(result.WrongWords, "\x00"),
	} {
		_, _ = hash.Write([]byte(value))
		_, _ = hash.Write([]byte{0})
	}
	return hex.EncodeToString(hash.Sum(nil))
}

func truncateRunes(value string, limit int) string {
	if limit <= 0 {
		return ""
	}
	runes := []rune(value)
	if len(runes) <= limit {
		return value
	}
	return string(runes[:limit])
}

func cloneArticle(article Article) Article {
	return article
}

func cloneArticles(items []Article) []Article {
	result := make([]Article, len(items))
	copy(result, items)
	return result
}

func cloneStrings(values []string) []string {
	if values == nil {
		return []string{}
	}
	result := make([]string, len(values))
	copy(result, values)
	return result
}

func cloneComparison(value ComparisonResult) ComparisonResult {
	value.MissingWords = cloneStrings(value.MissingWords)
	value.WrongWords = cloneStrings(value.WrongWords)
	value.LowConfidenceWords = cloneStrings(value.LowConfidenceWords)
	return value
}

func cloneCheckResult(value CheckResult) CheckResult {
	value.MissingWords = cloneStrings(value.MissingWords)
	value.WrongWords = cloneStrings(value.WrongWords)
	value.LowConfidenceWords = cloneStrings(value.LowConfidenceWords)
	return value
}

func cloneRecord(value Record) Record {
	value.MissingWords = cloneStrings(value.MissingWords)
	value.WrongWords = cloneStrings(value.WrongWords)
	value.LowConfidenceWords = cloneStrings(value.LowConfidenceWords)
	if value.ASRConfidence != nil {
		confidence := *value.ASRConfidence
		value.ASRConfidence = &confidence
	}
	return value
}
