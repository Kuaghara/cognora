// Package recitefake provides deterministic in-memory ports for recite tests.
package recitefake

import (
	"context"
	"errors"
	"sort"
	"sync"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/recite"
)

// Repository is an in-memory recite repository with the same ownership and
// idempotency semantics expected from MySQLRepository.
type Repository struct {
	mu sync.Mutex

	ActiveSpaceID string
	ResolveErr    error

	Articles map[string]recite.Article
	Records  map[string]recite.Record
	Sessions map[string]recite.StoredCheckSession

	CreateArticleCalls   int
	CreateRecordAttempts int
	RecordCreateErr      error

	idempotencyIndex map[string]string
	sessionIndex     map[string]string
	sessionOwners    map[string]sessionOwner
	finishStartedAt  map[string]time.Time
}

type sessionOwner struct {
	userID  string
	spaceID string
}

// NewRepository creates an empty fake repository.
func NewRepository(activeSpaceID string) *Repository {
	return &Repository{
		ActiveSpaceID:    activeSpaceID,
		Articles:         make(map[string]recite.Article),
		Records:          make(map[string]recite.Record),
		Sessions:         make(map[string]recite.StoredCheckSession),
		idempotencyIndex: make(map[string]string),
		sessionIndex:     make(map[string]string),
		sessionOwners:    make(map[string]sessionOwner),
		finishStartedAt:  make(map[string]time.Time),
	}
}

func (r *Repository) ResolveActiveSpaceID(_ context.Context, actorUserID string) (string, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.ResolveErr != nil {
		return "", r.ResolveErr
	}
	if actorUserID == "" || r.ActiveSpaceID == "" {
		return "", recite.ErrNoActiveSpace
	}
	return r.ActiveSpaceID, nil
}

func (r *Repository) ListArticles(
	_ context.Context,
	actorUserID, spaceID string,
	offset, limit int,
) ([]recite.Article, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	items := make([]recite.Article, 0)
	for _, article := range r.Articles {
		if article.UserID == actorUserID && article.SpaceID == spaceID && !article.IsDeleted {
			items = append(items, article)
		}
	}
	sort.Slice(items, func(i, j int) bool {
		if items[i].UpdatedAt.Equal(items[j].UpdatedAt) {
			return items[i].PublicID > items[j].PublicID
		}
		return items[i].UpdatedAt.After(items[j].UpdatedAt)
	})
	if offset >= len(items) {
		return []recite.Article{}, nil
	}
	end := offset + limit
	if end > len(items) {
		end = len(items)
	}
	return append([]recite.Article(nil), items[offset:end]...), nil
}

func (r *Repository) GetArticle(
	_ context.Context,
	actorUserID, spaceID, articlePublicID string,
) (recite.Article, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	article, exists := r.Articles[articlePublicID]
	if !exists || article.UserID != actorUserID || article.SpaceID != spaceID || article.IsDeleted {
		return recite.Article{}, recite.ErrArticleNotFound
	}
	return article, nil
}

func (r *Repository) CreateArticle(
	_ context.Context,
	actorUserID, spaceID string,
	article recite.Article,
) (recite.Article, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.CreateArticleCalls++
	if article.UserID != actorUserID || article.SpaceID != spaceID {
		return recite.Article{}, recite.ErrArticleNotFound
	}
	if _, exists := r.Articles[article.PublicID]; exists {
		return recite.Article{}, recite.ErrArticleConflict
	}
	r.Articles[article.PublicID] = article
	return article, nil
}

func (r *Repository) UpdateArticle(
	_ context.Context,
	actorUserID, spaceID string,
	article recite.Article,
) (recite.Article, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	current, exists := r.Articles[article.PublicID]
	if !exists || current.UserID != actorUserID || current.SpaceID != spaceID || current.IsDeleted {
		return recite.Article{}, recite.ErrArticleNotFound
	}
	if current.IsBuiltin {
		return recite.Article{}, recite.ErrArticleReadOnly
	}
	r.Articles[article.PublicID] = article
	return article, nil
}

func (r *Repository) SoftDeleteArticle(
	_ context.Context,
	actorUserID, spaceID, articlePublicID string,
	deletedAt time.Time,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	article, exists := r.Articles[articlePublicID]
	if !exists || article.UserID != actorUserID || article.SpaceID != spaceID || article.IsDeleted {
		return recite.ErrArticleNotFound
	}
	if article.IsBuiltin {
		return recite.ErrArticleReadOnly
	}
	article.IsDeleted = true
	article.UpdatedAt = deletedAt
	r.Articles[articlePublicID] = article
	return nil
}

func (r *Repository) CreateCheckSession(
	_ context.Context,
	actorUserID, spaceID, articlePublicID, sessionPublicID string,
	startedAt, expiresAt time.Time,
) (recite.CheckSession, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	article, exists := r.Articles[articlePublicID]
	if !exists || article.UserID != actorUserID || article.SpaceID != spaceID || article.IsDeleted {
		return recite.CheckSession{}, recite.ErrArticleNotFound
	}
	if _, exists := r.Sessions[sessionPublicID]; exists {
		return recite.CheckSession{}, recite.ErrSessionConflict
	}
	check := recite.CheckSession{
		SessionID:       sessionPublicID,
		ArticlePublicID: article.PublicID,
		ArticleTitle:    article.Title,
		TargetText:      article.Content,
		StartedAt:       startedAt,
		ExpiresAt:       expiresAt,
	}
	r.Sessions[sessionPublicID] = recite.StoredCheckSession{
		Check:  check,
		Status: recite.CheckStatusActive,
	}
	r.sessionOwners[sessionPublicID] = sessionOwner{userID: actorUserID, spaceID: spaceID}
	return check, nil
}

func (r *Repository) GetCheckSession(
	_ context.Context,
	actorUserID, spaceID, sessionPublicID string,
	now time.Time,
) (recite.StoredCheckSession, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	stored, err := r.sessionForLocked(actorUserID, spaceID, sessionPublicID, now)
	if err != nil {
		return recite.StoredCheckSession{}, err
	}
	return cloneStoredSession(stored), nil
}

func (r *Repository) SaveCheckTranscript(
	_ context.Context,
	actorUserID, spaceID, sessionPublicID string,
	result recite.ASRResult,
	now time.Time,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	stored, err := r.sessionForLocked(actorUserID, spaceID, sessionPublicID, now)
	if err != nil {
		return err
	}
	switch stored.Status {
	case recite.CheckStatusActive, recite.CheckStatusFinishing:
	case recite.CheckStatusCancelled:
		return recite.ErrCheckCancelled
	case recite.CheckStatusExpired:
		return recite.ErrSessionExpired
	default:
		return recite.ErrSessionBusy
	}
	transcript := cloneASRResult(result)
	stored.Transcript = &transcript
	r.Sessions[sessionPublicID] = stored
	return nil
}

func (r *Repository) BeginCheckFinish(
	_ context.Context,
	actorUserID, spaceID, sessionPublicID string,
	now time.Time,
) (recite.StoredCheckSession, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	stored, err := r.sessionForLocked(actorUserID, spaceID, sessionPublicID, now)
	if err != nil {
		return recite.StoredCheckSession{}, err
	}
	switch stored.Status {
	case recite.CheckStatusFinished, recite.CheckStatusConfirmed:
		return cloneStoredSession(stored), nil
	case recite.CheckStatusCancelled:
		return recite.StoredCheckSession{}, recite.ErrCheckCancelled
	case recite.CheckStatusExpired:
		return recite.StoredCheckSession{}, recite.ErrSessionExpired
	case recite.CheckStatusFinishing:
		started := r.finishStartedAt[sessionPublicID]
		if !started.IsZero() && now.Sub(started) < recite.CheckFinishLease {
			return recite.StoredCheckSession{}, recite.ErrSessionBusy
		}
		r.finishStartedAt[sessionPublicID] = now
		return cloneStoredSession(stored), nil
	case recite.CheckStatusActive:
		stored.Status = recite.CheckStatusFinishing
		r.Sessions[sessionPublicID] = stored
		r.finishStartedAt[sessionPublicID] = now
		return cloneStoredSession(stored), nil
	default:
		return recite.StoredCheckSession{}, recite.ErrSessionConflict
	}
}

func (r *Repository) ReleaseCheckFinish(
	_ context.Context,
	actorUserID, spaceID, sessionPublicID string,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	stored, exists := r.Sessions[sessionPublicID]
	if !exists || !r.ownerMatchesLocked(stored, actorUserID, spaceID) {
		return recite.ErrSessionNotFound
	}
	if stored.Status == recite.CheckStatusFinishing {
		stored.Status = recite.CheckStatusActive
		r.Sessions[sessionPublicID] = stored
		delete(r.finishStartedAt, sessionPublicID)
	}
	return nil
}

func (r *Repository) CompleteCheck(
	_ context.Context,
	actorUserID, spaceID string,
	result recite.CheckResult,
) (recite.CheckResult, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	stored, err := r.sessionForLocked(actorUserID, spaceID, result.SessionID, result.FinishedAt)
	if err != nil {
		return recite.CheckResult{}, err
	}
	switch stored.Status {
	case recite.CheckStatusFinished, recite.CheckStatusConfirmed:
		if stored.Result == nil {
			return recite.CheckResult{}, recite.ErrSessionConflict
		}
		return cloneCheckResult(*stored.Result), nil
	case recite.CheckStatusCancelled:
		return recite.CheckResult{}, recite.ErrCheckCancelled
	case recite.CheckStatusExpired:
		return recite.CheckResult{}, recite.ErrSessionExpired
	case recite.CheckStatusFinishing:
	default:
		return recite.CheckResult{}, recite.ErrSessionConflict
	}
	completed := cloneCheckResult(result)
	stored.Result = &completed
	stored.Status = recite.CheckStatusFinished
	r.Sessions[result.SessionID] = stored
	delete(r.finishStartedAt, result.SessionID)
	return cloneCheckResult(completed), nil
}

func (r *Repository) ConfirmCheck(
	_ context.Context,
	actorUserID, spaceID, sessionPublicID, idempotencyKeyHash, requestHash string,
	candidate recite.Record,
	now time.Time,
) (recite.Record, bool, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	stored, err := r.sessionForLocked(actorUserID, spaceID, sessionPublicID, now)
	if err != nil {
		return recite.Record{}, false, err
	}
	if stored.Status == recite.CheckStatusConfirmed {
		recordID, exists := r.sessionIndex[sessionPublicID]
		if !exists {
			return recite.Record{}, false, recite.ErrSessionConflict
		}
		existing := r.Records[recordID]
		if existing.IdempotencyKeyHash != idempotencyKeyHash || existing.RequestHash != requestHash {
			return recite.Record{}, false, recite.ErrIdempotencyConflict
		}
		return existing, true, nil
	}
	switch stored.Status {
	case recite.CheckStatusFinished:
	case recite.CheckStatusCancelled:
		return recite.Record{}, false, recite.ErrCheckCancelled
	case recite.CheckStatusExpired:
		return recite.Record{}, false, recite.ErrSessionExpired
	default:
		return recite.Record{}, false, recite.ErrSessionNotFinished
	}
	if stored.Result == nil || !recordMatchesResult(candidate, *stored.Result) ||
		candidate.RequestHash != requestHash {
		return recite.Record{}, false, recite.ErrSessionConflict
	}
	key := candidate.UserID + "\x00" + candidate.SpaceID + "\x00" + idempotencyKeyHash
	if existingID, exists := r.idempotencyIndex[key]; exists {
		existing := r.Records[existingID]
		if existing.SessionID != sessionPublicID || existing.RequestHash != requestHash {
			return recite.Record{}, false, recite.ErrIdempotencyConflict
		}
		return existing, true, nil
	}
	if _, exists := r.Records[candidate.PublicID]; exists {
		return recite.Record{}, false, recite.ErrRecordConflict
	}
	if _, exists := r.sessionIndex[sessionPublicID]; exists {
		return recite.Record{}, false, recite.ErrRecordConflict
	}
	r.CreateRecordAttempts++
	r.Records[candidate.PublicID] = candidate
	r.idempotencyIndex[key] = candidate.PublicID
	r.sessionIndex[sessionPublicID] = candidate.PublicID
	stored.Status = recite.CheckStatusConfirmed
	r.Sessions[sessionPublicID] = stored
	return candidate, false, nil
}

func (r *Repository) CancelCheck(
	_ context.Context,
	actorUserID, spaceID, sessionPublicID string,
	now time.Time,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	stored, err := r.sessionForLocked(actorUserID, spaceID, sessionPublicID, now)
	if err != nil {
		return err
	}
	switch stored.Status {
	case recite.CheckStatusCancelled:
		return nil
	case recite.CheckStatusConfirmed:
		return recite.ErrCheckAlreadyConfirmed
	case recite.CheckStatusExpired:
		return recite.ErrSessionExpired
	default:
		stored.Status = recite.CheckStatusCancelled
		r.Sessions[sessionPublicID] = stored
		delete(r.finishStartedAt, sessionPublicID)
		return nil
	}
}

func (r *Repository) CreateRecordIdempotent(
	_ context.Context,
	actorUserID, spaceID string,
	record recite.Record,
) (recite.Record, bool, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.CreateRecordAttempts++
	if r.RecordCreateErr != nil {
		return recite.Record{}, false, r.RecordCreateErr
	}
	key := record.UserID + "\x00" + record.SpaceID + "\x00" + record.IdempotencyKeyHash
	if existingID, exists := r.idempotencyIndex[key]; exists {
		existing := r.Records[existingID]
		if existing.SessionID != record.SessionID || existing.RequestHash != record.RequestHash {
			return recite.Record{}, false, recite.ErrIdempotencyConflict
		}
		return existing, true, nil
	}
	if _, exists := r.Records[record.PublicID]; exists {
		return recite.Record{}, false, recite.ErrRecordConflict
	}
	if _, exists := r.sessionIndex[record.SessionID]; exists {
		return recite.Record{}, false, recite.ErrRecordConflict
	}
	r.Records[record.PublicID] = record
	r.idempotencyIndex[key] = record.PublicID
	r.sessionIndex[record.SessionID] = record.PublicID
	return record, false, nil
}

// PutArticle inserts an article without exercising create-generation logic.
func (r *Repository) PutArticle(article recite.Article) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.Articles[article.PublicID] = article
}

// RecordCount returns how many records are stored.
func (r *Repository) RecordCount() int {
	r.mu.Lock()
	defer r.mu.Unlock()
	return len(r.Records)
}

// SetActiveSpace changes the active space for subsequent calls.
func (r *Repository) SetActiveSpace(spaceID string) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.ActiveSpaceID = spaceID
}

func (r *Repository) sessionForLocked(
	actorUserID, spaceID, sessionPublicID string,
	now time.Time,
) (recite.StoredCheckSession, error) {
	stored, exists := r.Sessions[sessionPublicID]
	if !exists || !r.ownerMatchesLocked(stored, actorUserID, spaceID) {
		return recite.StoredCheckSession{}, recite.ErrSessionNotFound
	}
	if (stored.Status == recite.CheckStatusActive ||
		stored.Status == recite.CheckStatusFinished) &&
		!now.Before(stored.Check.ExpiresAt) {
		stored.Status = recite.CheckStatusExpired
		r.Sessions[sessionPublicID] = stored
		delete(r.finishStartedAt, sessionPublicID)
		return recite.StoredCheckSession{}, recite.ErrSessionExpired
	}
	return stored, nil
}

func (r *Repository) ownerMatchesLocked(
	stored recite.StoredCheckSession,
	actorUserID, spaceID string,
) bool {
	owner, exists := r.sessionOwners[stored.Check.SessionID]
	return exists && owner.userID == actorUserID && owner.spaceID == spaceID
}

func cloneStoredSession(stored recite.StoredCheckSession) recite.StoredCheckSession {
	if stored.Transcript != nil {
		transcript := cloneASRResult(*stored.Transcript)
		stored.Transcript = &transcript
	}
	if stored.Result != nil {
		result := cloneCheckResult(*stored.Result)
		stored.Result = &result
	}
	return stored
}

func cloneASRResult(value recite.ASRResult) recite.ASRResult {
	value.LowConfidenceWords = append([]string(nil), value.LowConfidenceWords...)
	return value
}

func cloneCheckResult(value recite.CheckResult) recite.CheckResult {
	value.MissingWords = append([]string(nil), value.MissingWords...)
	value.WrongWords = append([]string(nil), value.WrongWords...)
	value.LowConfidenceWords = append([]string(nil), value.LowConfidenceWords...)
	return value
}

func recordMatchesResult(record recite.Record, result recite.CheckResult) bool {
	return record.SessionID == result.SessionID &&
		record.ArticlePublicID == result.ArticlePublicID &&
		record.NormalizedASRText == result.NormalizedASRText &&
		record.Accuracy == result.Accuracy &&
		record.ComparisonVersion == result.ComparisonVersion
}

// Transcriber is a configurable fake ASR finalizer.
type Transcriber struct {
	Result      recite.ASRResult
	FinalizeErr error
	CancelErr   error
	Finalized   int
	Cancelled   int
}

func (f *Transcriber) Finalize(_ context.Context, _ string) (recite.ASRResult, error) {
	f.Finalized++
	if f.FinalizeErr != nil {
		return recite.ASRResult{}, f.FinalizeErr
	}
	return f.Result, nil
}

func (f *Transcriber) Cancel(_ context.Context, _ string) error {
	f.Cancelled++
	return f.CancelErr
}

// Reviewer is a configurable fake AI reviewer.
type Reviewer struct {
	Result   recite.ReviewResult
	Err      error
	Requests []recite.ReviewRequest
}

func (f *Reviewer) Review(_ context.Context, request recite.ReviewRequest) (recite.ReviewResult, error) {
	f.Requests = append(f.Requests, request)
	if f.Err != nil {
		return recite.ReviewResult{}, f.Err
	}
	return f.Result, nil
}

func (f *Reviewer) ReviewStream(
	ctx context.Context,
	request recite.ReviewRequest,
	emit recite.StreamEmitter,
) (recite.ReviewResult, error) {
	if err := emit(recite.StreamEvent{Event: "progress", Stage: "review"}); err != nil {
		return recite.ReviewResult{}, err
	}
	if err := emit(recite.StreamEvent{
		Event: "delta",
		Stage: "review",
		Field: "suggestion",
		Delta: "注意语气停顿。",
	}); err != nil {
		return recite.ReviewResult{}, err
	}
	return f.Review(ctx, request)
}

var _ recite.StreamingReviewer = (*Reviewer)(nil)

// UnavailableReviewer models an explicit AI outage without requiring live
// provider configuration.
type UnavailableReviewer struct{}

func (UnavailableReviewer) Review(context.Context, recite.ReviewRequest) (recite.ReviewResult, error) {
	return recite.ReviewResult{}, errors.New("reviewer unavailable")
}
