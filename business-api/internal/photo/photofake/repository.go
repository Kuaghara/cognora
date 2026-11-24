// Package photofake provides a concurrency-safe in-memory photo.Repository.
package photofake

import (
	"context"
	"encoding/json"
	"sync"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/photo"
)

type problemKey struct {
	userID   string
	spaceID  string
	publicID string
}

type sessionKey struct {
	userID   string
	spaceID  string
	publicID string
}

type idempotencyKey struct {
	userID string
	key    string
}

// Repository is a concurrency-safe in-memory photo repository for service
// tests. It models reservation, TTL, and state-transition behavior closely
// enough to test cancellation and concurrent judging.
type Repository struct {
	mu            sync.RWMutex
	activeSpaces  map[string]string
	problems      map[problemKey]photo.ProblemRecord
	sessions      map[sessionKey]photo.JudgeSession
	idempotencies map[idempotencyKey]photo.IdempotencyRecord
}

// NewRepository creates an empty fake repository.
func NewRepository() *Repository {
	return &Repository{
		activeSpaces:  make(map[string]string),
		problems:      make(map[problemKey]photo.ProblemRecord),
		sessions:      make(map[sessionKey]photo.JudgeSession),
		idempotencies: make(map[idempotencyKey]photo.IdempotencyRecord),
	}
}

// SetActiveSpace controls ResolveActiveSpaceID for one user.
func (r *Repository) SetActiveSpace(actorUserID, spaceID string) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.activeSpaces[actorUserID] = spaceID
}

func (r *Repository) ResolveActiveSpaceID(_ context.Context, actorUserID string) (string, error) {
	if actorUserID == "" {
		return "", photo.ErrInvalidActorID
	}
	r.mu.RLock()
	defer r.mu.RUnlock()
	spaceID, ok := r.activeSpaces[actorUserID]
	if !ok || spaceID == "" {
		return "", photo.ErrNoActiveSpace
	}
	return spaceID, nil
}

func (r *Repository) ClaimIdempotency(
	_ context.Context,
	actorUserID string,
	item photo.IdempotencyRecord,
) (photo.IdempotencyClaim, error) {
	if actorUserID == "" {
		return photo.IdempotencyClaim{}, photo.ErrInvalidActorID
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	key := idempotencyKey{userID: actorUserID, key: item.Key}
	existing, ok := r.idempotencies[key]
	now := item.CreatedAt
	if ok && !existing.ExpiresAt.After(now) {
		delete(r.idempotencies, key)
		ok = false
	}
	if ok {
		if existing.Method != item.Method || existing.Path != item.Path || existing.RequestHash != item.RequestHash {
			return photo.IdempotencyClaim{}, photo.ErrIdempotencyConflict
		}
		if len(existing.ResponseSnapshot) > 0 {
			return photo.IdempotencyClaim{Record: cloneIdempotency(existing)}, nil
		}
		return photo.IdempotencyClaim{}, photo.ErrIdempotencyInProgress
	}
	r.idempotencies[key] = cloneIdempotency(item)
	return photo.IdempotencyClaim{Acquired: true, Record: cloneIdempotency(item)}, nil
}

func (r *Repository) ReleaseIdempotency(
	_ context.Context,
	actorUserID, key, requestHash string,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	idempotencyKey := idempotencyKey{userID: actorUserID, key: key}
	existing, ok := r.idempotencies[idempotencyKey]
	if !ok || existing.RequestHash != requestHash || len(existing.ResponseSnapshot) > 0 {
		return nil
	}
	delete(r.idempotencies, idempotencyKey)
	return nil
}

func (r *Repository) CompleteSolve(
	_ context.Context,
	actorUserID, spaceID string,
	problem photo.ProblemRecord,
	session photo.JudgeSession,
	idempotency photo.IdempotencyRecord,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if err := r.requireActiveSpaceLocked(actorUserID, spaceID); err != nil {
		return err
	}
	if err := r.requireReservationLocked(actorUserID, idempotency); err != nil {
		return err
	}
	if problem.UserID != actorUserID || problem.SpaceID != spaceID ||
		session.UserID != actorUserID || session.SpaceID != spaceID ||
		problem.JudgeSessionID != session.PublicID || session.ProblemRecordID != problem.PublicID {
		return photo.ErrJudgeSessionNotFound
	}
	for existingKey := range r.problems {
		if existingKey.publicID == problem.PublicID {
			return photo.ErrPhotoConflict
		}
	}
	for existingKey := range r.sessions {
		if existingKey.publicID == session.PublicID {
			return photo.ErrPhotoConflict
		}
	}
	r.problems[problemKey{userID: actorUserID, spaceID: spaceID, publicID: problem.PublicID}] = cloneProblem(problem)
	r.sessions[sessionKey{userID: actorUserID, spaceID: spaceID, publicID: session.PublicID}] = session
	r.storeSnapshotLocked(actorUserID, idempotency)
	return nil
}

func (r *Repository) BeginJudge(
	_ context.Context,
	actorUserID, spaceID, judgeSessionID string,
	idempotency photo.IdempotencyRecord,
	now time.Time,
) (photo.JudgeContext, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if err := r.requireActiveSpaceLocked(actorUserID, spaceID); err != nil {
		return photo.JudgeContext{}, err
	}
	if err := r.requireReservationLocked(actorUserID, idempotency); err != nil {
		return photo.JudgeContext{}, err
	}
	sessionKey := sessionKey{userID: actorUserID, spaceID: spaceID, publicID: judgeSessionID}
	session, ok := r.sessions[sessionKey]
	if !ok {
		return photo.JudgeContext{}, photo.ErrJudgeSessionNotFound
	}
	problemKey := problemKey{userID: actorUserID, spaceID: spaceID, publicID: session.ProblemRecordID}
	problem, ok := r.problems[problemKey]
	if !ok {
		return photo.JudgeContext{}, photo.ErrJudgeSessionNotFound
	}
	if !now.Before(session.ExpiresAt) {
		if session.Status == photo.SessionSolving || session.Status == photo.SessionSolved || session.Status == photo.SessionJudging {
			session.Status = photo.SessionExpired
			session.UpdatedAt = now
			r.sessions[sessionKey] = session
			return photo.JudgeContext{}, photo.ErrJudgeSessionExpired
		}
	}
	switch session.Status {
	case photo.SessionSolved:
	case photo.SessionSolving, photo.SessionJudging:
		return photo.JudgeContext{}, photo.ErrJudgeSessionBusy
	case photo.SessionCompleted, photo.SessionFailed, photo.SessionExpired:
		return photo.JudgeContext{}, photo.ErrJudgeSessionUnavailable
	default:
		return photo.JudgeContext{}, photo.ErrJudgeSessionUnavailable
	}
	if problem.Mode != photo.ModeSolve {
		return photo.JudgeContext{}, photo.ErrJudgeSessionUnavailable
	}
	session.Status = photo.SessionJudging
	session.UpdatedAt = now
	r.sessions[sessionKey] = session
	return photo.JudgeContext{Problem: cloneProblem(problem), Session: session}, nil
}

func (r *Repository) CompleteJudge(
	_ context.Context,
	actorUserID, spaceID string,
	problem photo.ProblemRecord,
	session photo.JudgeSession,
	idempotency photo.IdempotencyRecord,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if err := r.requireActiveSpaceLocked(actorUserID, spaceID); err != nil {
		return err
	}
	if err := r.requireReservationLocked(actorUserID, idempotency); err != nil {
		return err
	}
	sessionKey := sessionKey{userID: actorUserID, spaceID: spaceID, publicID: session.PublicID}
	currentSession, ok := r.sessions[sessionKey]
	if !ok {
		return photo.ErrJudgeSessionNotFound
	}
	problemKey := problemKey{userID: actorUserID, spaceID: spaceID, publicID: problem.PublicID}
	currentProblem, ok := r.problems[problemKey]
	if !ok || currentSession.ProblemRecordID != problem.PublicID || currentProblem.Mode != photo.ModeSolve || problem.UserID != actorUserID || problem.SpaceID != spaceID {
		return photo.ErrJudgeSessionUnavailable
	}
	if currentSession.Status != photo.SessionJudging || session.Status != photo.SessionCompleted {
		return photo.ErrJudgeSessionUnavailable
	}
	if !problem.UpdatedAt.Before(currentSession.ExpiresAt) {
		currentSession.Status = photo.SessionExpired
		currentSession.UpdatedAt = problem.UpdatedAt
		r.sessions[sessionKey] = currentSession
		return photo.ErrJudgeSessionExpired
	}
	r.problems[problemKey] = cloneProblem(problem)
	r.sessions[sessionKey] = session
	r.storeSnapshotLocked(actorUserID, idempotency)
	return nil
}

func (r *Repository) FailJudge(
	_ context.Context,
	actorUserID, spaceID, judgeSessionID string,
	now time.Time,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if err := r.requireActiveSpaceLocked(actorUserID, spaceID); err != nil {
		return err
	}
	key := sessionKey{userID: actorUserID, spaceID: spaceID, publicID: judgeSessionID}
	session, ok := r.sessions[key]
	if !ok {
		return photo.ErrJudgeSessionNotFound
	}
	if session.Status == photo.SessionJudging {
		session.Status = photo.SessionFailed
		session.UpdatedAt = now
		r.sessions[key] = session
	}
	return nil
}

func (r *Repository) ExpireJudgeSessions(_ context.Context, now time.Time, limit int) (int, error) {
	if limit <= 0 {
		return 0, photo.ErrInvalidInput
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	expired := 0
	for key, session := range r.sessions {
		if expired >= limit {
			break
		}
		if !now.Before(session.ExpiresAt) {
			switch session.Status {
			case photo.SessionSolving, photo.SessionSolved, photo.SessionJudging:
				session.Status = photo.SessionExpired
				session.UpdatedAt = now
				r.sessions[key] = session
				expired++
			}
		}
	}
	return expired, nil
}

// Problem returns a stored record by problem public id.
func (r *Repository) Problem(actorUserID, spaceID, problemID string) (photo.ProblemRecord, bool) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	item, ok := r.problems[problemKey{userID: actorUserID, spaceID: spaceID, publicID: problemID}]
	return cloneProblem(item), ok
}

// Session returns a stored judge session by public id.
func (r *Repository) Session(actorUserID, spaceID, sessionID string) (photo.JudgeSession, bool) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	item, ok := r.sessions[sessionKey{userID: actorUserID, spaceID: spaceID, publicID: sessionID}]
	return item, ok
}

// ProblemCount returns the number of long-lived problem records.
func (r *Repository) ProblemCount() int {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return len(r.problems)
}

// Idempotency returns a reservation by user and key.
func (r *Repository) Idempotency(actorUserID, key string) (photo.IdempotencyRecord, bool) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	item, ok := r.idempotencies[idempotencyKey{userID: actorUserID, key: key}]
	return cloneIdempotency(item), ok
}

func (r *Repository) requireActiveSpaceLocked(actorUserID, spaceID string) error {
	if actorUserID == "" {
		return photo.ErrInvalidActorID
	}
	if r.activeSpaces[actorUserID] != spaceID {
		return photo.ErrJudgeSessionNotFound
	}
	return nil
}

func (r *Repository) requireReservationLocked(actorUserID string, item photo.IdempotencyRecord) error {
	existing, ok := r.idempotencies[idempotencyKey{userID: actorUserID, key: item.Key}]
	if !ok {
		return photo.ErrIdempotencyInProgress
	}
	if existing.RequestHash != item.RequestHash || existing.Method != item.Method || existing.Path != item.Path {
		return photo.ErrIdempotencyConflict
	}
	if len(existing.ResponseSnapshot) > 0 {
		return nil
	}
	return nil
}

func (r *Repository) storeSnapshotLocked(actorUserID string, item photo.IdempotencyRecord) {
	key := idempotencyKey{userID: actorUserID, key: item.Key}
	existing := r.idempotencies[key]
	existing.ResponseSnapshot = append(json.RawMessage(nil), item.ResponseSnapshot...)
	existing.UpdatedAt = item.UpdatedAt
	r.idempotencies[key] = existing
}

func cloneProblem(item photo.ProblemRecord) photo.ProblemRecord {
	item.KnowledgeTags = append([]string(nil), item.KnowledgeTags...)
	if item.CorrectionConfidence != nil {
		value := *item.CorrectionConfidence
		item.CorrectionConfidence = &value
	}
	if item.IsCorrect != nil {
		value := *item.IsCorrect
		item.IsCorrect = &value
	}
	if item.Score != nil {
		value := *item.Score
		item.Score = &value
	}
	return item
}

func cloneIdempotency(item photo.IdempotencyRecord) photo.IdempotencyRecord {
	item.ResponseSnapshot = append(json.RawMessage(nil), item.ResponseSnapshot...)
	return item
}
func (r *Repository) SetIdempotencySnapshot(actorUserID, key string, snapshot json.RawMessage) {
	r.mu.Lock()
	defer r.mu.Unlock()
	idempotencyKey := idempotencyKey{userID: actorUserID, key: key}
	existing, ok := r.idempotencies[idempotencyKey]
	if !ok {
		return
	}
	existing.ResponseSnapshot = append(json.RawMessage(nil), snapshot...)
	r.idempotencies[idempotencyKey] = existing
}
