package photo

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"

	mysqldriver "github.com/go-sql-driver/mysql"
)

var _ Repository = (*MySQLRepository)(nil)

const problemSelectColumns = `
SELECT
    p.public_id, p.mode, p.judge_session_id, p.raw_question_text,
    p.question_text, p.answer_text, p.correction_source,
    p.correction_confidence, p.is_correct, p.score,
    p.knowledge_tags_json, p.result_source, p.created_at, p.updated_at
FROM problem_records AS p`

// MySQLRepository persists photo facts, sessions, and idempotency reservations
// in business_db. Numeric database identifiers never cross the package boundary.
type MySQLRepository struct {
	db *sql.DB
}

// NewMySQLRepository constructs a MySQL-backed photo repository.
func NewMySQLRepository(db *sql.DB) (*MySQLRepository, error) {
	if db == nil {
		return nil, errors.New("photo database is required")
	}
	return &MySQLRepository{db: db}, nil
}

func (r *MySQLRepository) ResolveActiveSpaceID(ctx context.Context, actorUserID string) (string, error) {
	if err := validateRepoContext(ctx); err != nil {
		return "", err
	}
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return "", err
	}
	var spaceID string
	err = r.db.QueryRowContext(ctx, `
SELECT s.public_id
FROM users AS u
JOIN learning_spaces AS s ON s.user_id = u.id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.is_active = 1 AND s.is_deleted = 0`, actor).Scan(&spaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return "", ErrNoActiveSpace
	}
	if err != nil {
		return "", fmt.Errorf("resolve active photo space: %w", err)
	}
	return spaceID, nil
}

func (r *MySQLRepository) ClaimIdempotency(
	ctx context.Context,
	actorUserID string,
	item IdempotencyRecord,
) (IdempotencyClaim, error) {
	if err := validateRepoContext(ctx); err != nil {
		return IdempotencyClaim{}, err
	}
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return IdempotencyClaim{}, err
	}
	if err := validateIdempotencyRecord(item); err != nil {
		return IdempotencyClaim{}, err
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return IdempotencyClaim{}, fmt.Errorf("begin idempotency claim: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	userID, err := lockUserByPublicID(ctx, tx, actor)
	if errors.Is(err, sql.ErrNoRows) {
		return IdempotencyClaim{}, ErrInvalidActorID
	}
	if err != nil {
		return IdempotencyClaim{}, err
	}
	existing, found, err := selectIdempotencyForUpdate(ctx, tx, userID, item.Key)
	if err != nil {
		return IdempotencyClaim{}, err
	}
	if found && !existing.ExpiresAt.After(item.CreatedAt) {
		if _, err := tx.ExecContext(ctx, `DELETE FROM idempotency_keys WHERE user_id = ? AND `+"`key`"+` = ?`, userID, item.Key); err != nil {
			return IdempotencyClaim{}, fmt.Errorf("delete expired idempotency reservation: %w", err)
		}
		found = false
	}
	if found {
		if existing.Method != item.Method || existing.Path != item.Path || existing.RequestHash != item.RequestHash {
			return IdempotencyClaim{}, ErrIdempotencyConflict
		}
		if len(existing.ResponseSnapshot) > 0 {
			if err := tx.Commit(); err != nil {
				return IdempotencyClaim{}, fmt.Errorf("commit idempotency replay: %w", err)
			}
			return IdempotencyClaim{Record: existing}, nil
		}
		return IdempotencyClaim{}, ErrIdempotencyInProgress
	}
	_, err = tx.ExecContext(ctx, `
INSERT INTO idempotency_keys
    (user_id, `+"`key`"+`, method, path, request_hash, expires_at, created_at, updated_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
		userID,
		item.Key,
		item.Method,
		item.Path,
		item.RequestHash,
		item.ExpiresAt,
		item.CreatedAt,
		item.UpdatedAt,
	)
	if err != nil {
		return IdempotencyClaim{}, mapIdempotencyDuplicate(err)
	}
	if err := tx.Commit(); err != nil {
		return IdempotencyClaim{}, fmt.Errorf("commit idempotency reservation: %w", err)
	}
	return IdempotencyClaim{Acquired: true, Record: cloneIdempotency(item)}, nil
}

func (r *MySQLRepository) ReleaseIdempotency(
	ctx context.Context,
	actorUserID, key, requestHash string,
) error {
	if err := validateRepoContext(ctx); err != nil {
		return err
	}
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return err
	}
	key, err = normalizeIdempotencyKey(key)
	if err != nil {
		return err
	}
	if !validRequestHash(requestHash) {
		return ErrInvalidInput
	}
	_, err = r.db.ExecContext(ctx, `
DELETE FROM idempotency_keys
WHERE user_id = (
    SELECT id FROM users WHERE public_id = ? AND is_deleted = 0
)
  AND `+"`key`"+` = ?
  AND request_hash = ?
  AND response_snapshot IS NULL`, actor, key, requestHash)
	if err != nil {
		return fmt.Errorf("release idempotency reservation: %w", err)
	}
	return nil
}

func (r *MySQLRepository) CompleteSolve(
	ctx context.Context,
	actorUserID, spaceID string,
	problem ProblemRecord,
	session JudgeSession,
	idempotency IdempotencyRecord,
) error {
	if err := validateRepoContext(ctx); err != nil {
		return err
	}
	actor, space, err := validateSolvePersistence(actorUserID, spaceID, problem, session, idempotency)
	if err != nil {
		return err
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return fmt.Errorf("begin complete photo solve: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	userID, internalSpaceID, err := lockActiveSpace(ctx, tx, actor, space)
	if errors.Is(err, sql.ErrNoRows) {
		return ErrNoActiveSpace
	}
	if err != nil {
		return err
	}
	existing, found, err := lockIdempotencyReservation(ctx, tx, userID, idempotency)
	if err != nil {
		return err
	}
	if !found {
		return ErrIdempotencyInProgress
	}
	if len(existing.ResponseSnapshot) > 0 {
		if err := tx.Commit(); err != nil {
			return fmt.Errorf("commit photo solve replay: %w", err)
		}
		return nil
	}
	tags, err := json.Marshal(problem.KnowledgeTags)
	if err != nil {
		return fmt.Errorf("encode problem knowledge tags: %w", err)
	}
	result, err := tx.ExecContext(ctx, `
INSERT INTO problem_records
    (public_id, user_id, space_id, mode, judge_session_id,
     raw_question_text, question_text, answer_text, correction_source,
     correction_confidence, is_correct, score, knowledge_tags_json,
     result_source, created_at, updated_at)
VALUES (?, ?, ?, ?, ?, NULLIF(?, ''), ?, ?, ?, ?, NULL, NULL, ?, ?, ?, ?)`,
		problem.PublicID,
		userID,
		internalSpaceID,
		string(problem.Mode),
		problem.JudgeSessionID,
		problem.RawQuestionText,
		problem.QuestionText,
		"", // AI/RULE reference answers are temporary and never persisted here.
		string(problem.CorrectionSource),
		nullableFloat(problem.CorrectionConfidence),
		[]byte(tags),
		string(problem.ResultSource),
		problem.CreatedAt,
		problem.UpdatedAt,
	)
	if err != nil {
		return mapPhotoDuplicate(err)
	}
	internalProblemID, err := result.LastInsertId()
	if err != nil {
		return fmt.Errorf("read problem record id: %w", err)
	}
	_, err = tx.ExecContext(ctx, `
INSERT INTO photo_judge_sessions
    (public_id, user_id, space_id, problem_record_id, question_text,
     status, expires_at, created_at, updated_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		session.PublicID,
		userID,
		internalSpaceID,
		internalProblemID,
		session.QuestionText,
		string(session.Status),
		session.ExpiresAt,
		session.CreatedAt,
		session.UpdatedAt,
	)
	if err != nil {
		return mapPhotoDuplicate(err)
	}
	if err := updateIdempotencySnapshot(ctx, tx, userID, idempotency); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("commit complete photo solve: %w", err)
	}
	return nil
}

func (r *MySQLRepository) BeginJudge(
	ctx context.Context,
	actorUserID, spaceID, judgeSessionID string,
	idempotency IdempotencyRecord,
	now time.Time,
) (JudgeContext, error) {
	if err := validateRepoContext(ctx); err != nil {
		return JudgeContext{}, err
	}
	actor, space, err := normalizeActorAndSpace(actorUserID, spaceID)
	if err != nil {
		return JudgeContext{}, err
	}
	sessionID, err := normalizeJudgeSessionID(judgeSessionID)
	if err != nil {
		return JudgeContext{}, err
	}
	if err := validateIdempotencyRecord(idempotency); err != nil {
		return JudgeContext{}, err
	}
	if now.IsZero() {
		return JudgeContext{}, ErrInvalidInput
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return JudgeContext{}, fmt.Errorf("begin photo judge: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	userID, internalSpaceID, err := lockActiveSpace(ctx, tx, actor, space)
	if errors.Is(err, sql.ErrNoRows) {
		return JudgeContext{}, ErrNoActiveSpace
	}
	if err != nil {
		return JudgeContext{}, err
	}
	existing, found, err := lockIdempotencyReservation(ctx, tx, userID, idempotency)
	if err != nil {
		return JudgeContext{}, err
	}
	if !found {
		return JudgeContext{}, ErrIdempotencyInProgress
	}
	if len(existing.ResponseSnapshot) > 0 {
		return JudgeContext{}, ErrIdempotencyInProgress
	}
	session, _, problemID, err := lockJudgeSession(ctx, tx, userID, internalSpaceID, sessionID)
	if errors.Is(err, sql.ErrNoRows) {
		return JudgeContext{}, ErrJudgeSessionNotFound
	}
	if err != nil {
		return JudgeContext{}, err
	}
	if !now.Before(session.ExpiresAt) {
		if session.Status == SessionSolving || session.Status == SessionSolved || session.Status == SessionJudging {
			if err := expireJudgeSession(ctx, tx, userID, internalSpaceID, sessionID, now); err != nil {
				return JudgeContext{}, err
			}
			if err := tx.Commit(); err != nil {
				return JudgeContext{}, fmt.Errorf("commit expired judge session: %w", err)
			}
			return JudgeContext{}, ErrJudgeSessionExpired
		}
	}
	switch session.Status {
	case SessionSolved:
	case SessionSolving, SessionJudging:
		return JudgeContext{}, ErrJudgeSessionBusy
	case SessionCompleted, SessionFailed, SessionExpired:
		return JudgeContext{}, ErrJudgeSessionUnavailable
	default:
		return JudgeContext{}, ErrJudgeSessionUnavailable
	}
	problem, err := selectProblemForUpdate(ctx, tx, userID, internalSpaceID, problemID)
	if errors.Is(err, sql.ErrNoRows) {
		return JudgeContext{}, ErrJudgeSessionNotFound
	}
	if err != nil {
		return JudgeContext{}, err
	}
	if problem.Mode != ModeSolve {
		return JudgeContext{}, ErrJudgeSessionUnavailable
	}
	problem.UserID = actor
	problem.SpaceID = space
	session.UserID = actor
	session.SpaceID = space
	session.ProblemRecordID = problem.PublicID
	_, err = tx.ExecContext(ctx, `
UPDATE photo_judge_sessions
SET status = ?, updated_at = ?
WHERE user_id = ? AND space_id = ? AND public_id = ? AND status = ?`,
		string(SessionJudging), now, userID, internalSpaceID, sessionID, string(SessionSolved),
	)
	if err != nil {
		return JudgeContext{}, fmt.Errorf("start photo judge: %w", err)
	}
	session.Status = SessionJudging
	session.UpdatedAt = now
	if err := tx.Commit(); err != nil {
		return JudgeContext{}, fmt.Errorf("commit start photo judge: %w", err)
	}
	return JudgeContext{Problem: problem, Session: session}, nil
}

func (r *MySQLRepository) CompleteJudge(
	ctx context.Context,
	actorUserID, spaceID string,
	problem ProblemRecord,
	session JudgeSession,
	idempotency IdempotencyRecord,
) error {
	if err := validateRepoContext(ctx); err != nil {
		return err
	}
	actor, space, err := normalizeActorAndSpace(actorUserID, spaceID)
	if err != nil {
		return err
	}
	if problem.Mode != ModeJudge || problem.IsCorrect == nil || problem.Score == nil ||
		*problem.Score < 0 || *problem.Score > 100 ||
		session.Status != SessionCompleted || !validPublicID(problem.PublicID) ||
		!validPublicID(session.PublicID) || session.ProblemRecordID != problem.PublicID {
		return ErrInvalidInput
	}
	if err := validateIdempotencyRecord(idempotency); err != nil {
		return err
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return fmt.Errorf("begin complete photo judge: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	userID, internalSpaceID, err := lockActiveSpace(ctx, tx, actor, space)
	if errors.Is(err, sql.ErrNoRows) {
		return ErrNoActiveSpace
	}
	if err != nil {
		return err
	}
	existing, found, err := lockIdempotencyReservation(ctx, tx, userID, idempotency)
	if err != nil {
		return err
	}
	if !found {
		return ErrIdempotencyInProgress
	}
	if len(existing.ResponseSnapshot) > 0 {
		if err := tx.Commit(); err != nil {
			return fmt.Errorf("commit photo judge replay: %w", err)
		}
		return nil
	}
	currentSession, sessionInternalID, problemID, err := lockJudgeSession(
		ctx, tx, userID, internalSpaceID, session.PublicID,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return ErrJudgeSessionNotFound
	}
	if err != nil {
		return err
	}
	if currentSession.Status != SessionJudging {
		return ErrJudgeSessionUnavailable
	}
	if !problem.UpdatedAt.Before(currentSession.ExpiresAt) {
		if err := expireJudgeSession(ctx, tx, userID, internalSpaceID, session.PublicID, problem.UpdatedAt); err != nil {
			return err
		}
		if err := tx.Commit(); err != nil {
			return fmt.Errorf("commit judge expiry: %w", err)
		}
		return ErrJudgeSessionExpired
	}
	currentProblem, err := selectProblemForUpdate(ctx, tx, userID, internalSpaceID, problemID)
	if errors.Is(err, sql.ErrNoRows) {
		return ErrJudgeSessionNotFound
	}
	if err != nil {
		return err
	}
	if currentProblem.Mode != ModeSolve || currentProblem.PublicID != problem.PublicID {
		return ErrJudgeSessionUnavailable
	}
	tags, err := json.Marshal(problem.KnowledgeTags)
	if err != nil {
		return fmt.Errorf("encode judged knowledge tags: %w", err)
	}
	update, err := tx.ExecContext(ctx, `
UPDATE problem_records
SET mode = ?, is_correct = ?, score = ?, knowledge_tags_json = ?,
    result_source = ?, updated_at = ?
WHERE user_id = ? AND space_id = ? AND id = ? AND mode = ?`,
		string(ModeJudge),
		*problem.IsCorrect,
		*problem.Score,
		[]byte(tags),
		string(problem.ResultSource),
		problem.UpdatedAt,
		userID,
		internalSpaceID,
		problemID,
		string(ModeSolve),
	)
	if err != nil {
		return fmt.Errorf("update judged problem record: %w", err)
	}
	affected, err := update.RowsAffected()
	if err != nil {
		return fmt.Errorf("read judged problem rows: %w", err)
	}
	if affected != 1 {
		return ErrJudgeSessionUnavailable
	}
	update, err = tx.ExecContext(ctx, `
UPDATE photo_judge_sessions
SET status = ?, updated_at = ?
WHERE user_id = ? AND space_id = ? AND id = ? AND status = ?`,
		string(SessionCompleted), problem.UpdatedAt, userID, internalSpaceID, sessionInternalID, string(SessionJudging),
	)
	if err != nil {
		return fmt.Errorf("complete judge session: %w", err)
	}
	affected, err = update.RowsAffected()
	if err != nil {
		return fmt.Errorf("read completed judge session rows: %w", err)
	}
	if affected != 1 {
		return ErrJudgeSessionUnavailable
	}
	if err := updateIdempotencySnapshot(ctx, tx, userID, idempotency); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("commit complete photo judge: %w", err)
	}
	return nil
}

func (r *MySQLRepository) FailJudge(
	ctx context.Context,
	actorUserID, spaceID, judgeSessionID string,
	now time.Time,
) error {
	if err := validateRepoContext(ctx); err != nil {
		return err
	}
	actor, space, err := normalizeActorAndSpace(actorUserID, spaceID)
	if err != nil {
		return err
	}
	sessionID, err := normalizeJudgeSessionID(judgeSessionID)
	if err != nil {
		return err
	}
	if now.IsZero() {
		return ErrInvalidInput
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return fmt.Errorf("begin fail judge: %w", err)
	}
	defer func() { _ = tx.Rollback() }()
	userID, internalSpaceID, err := lockActiveSpace(ctx, tx, actor, space)
	if errors.Is(err, sql.ErrNoRows) {
		return ErrJudgeSessionNotFound
	}
	if err != nil {
		return err
	}
	session, _, _, err := lockJudgeSession(ctx, tx, userID, internalSpaceID, sessionID)
	if errors.Is(err, sql.ErrNoRows) {
		return ErrJudgeSessionNotFound
	}
	if err != nil {
		return err
	}
	if session.Status == SessionJudging {
		if err := expireJudgeSessionWithStatus(ctx, tx, userID, internalSpaceID, sessionID, SessionFailed, now); err != nil {
			return err
		}
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("commit fail judge: %w", err)
	}
	return nil
}

func (r *MySQLRepository) ExpireJudgeSessions(ctx context.Context, now time.Time, limit int) (int, error) {
	if err := validateRepoContext(ctx); err != nil {
		return 0, err
	}
	if now.IsZero() || limit <= 0 {
		return 0, ErrInvalidInput
	}
	result, err := r.db.ExecContext(ctx, `
UPDATE photo_judge_sessions
SET status = ?, updated_at = ?
WHERE status IN (?, ?, ?) AND expires_at <= ?
ORDER BY expires_at ASC, id ASC
LIMIT ?`,
		string(SessionExpired),
		now,
		string(SessionSolving),
		string(SessionSolved),
		string(SessionJudging),
		now,
		limit,
	)
	if err != nil {
		return 0, fmt.Errorf("expire judge sessions: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return 0, fmt.Errorf("read expired judge sessions: %w", err)
	}
	return int(affected), nil
}

func validateIdempotencyRecord(item IdempotencyRecord) error {
	key, err := normalizeIdempotencyKey(item.Key)
	if err != nil || key != item.Key {
		return ErrInvalidIdempotencyKey
	}
	if item.Method != solveMethod && item.Method != judgeMethod {
		return ErrInvalidInput
	}
	if item.Path != solvePath && item.Path != judgePath {
		return ErrInvalidInput
	}
	if !validRequestHash(item.RequestHash) || item.ExpiresAt.IsZero() || item.CreatedAt.IsZero() ||
		!item.ExpiresAt.After(item.CreatedAt) {
		return ErrInvalidInput
	}
	return nil
}

func validateSolvePersistence(
	actorUserID, spaceID string,
	problem ProblemRecord,
	session JudgeSession,
	idempotency IdempotencyRecord,
) (string, string, error) {
	actor, space, err := normalizeActorAndSpace(actorUserID, spaceID)
	if err != nil {
		return "", "", err
	}
	if err := validateIdempotencyRecord(idempotency); err != nil {
		return "", "", err
	}
	if problem.Mode != ModeSolve || problem.IsCorrect != nil || problem.Score != nil ||
		!validPublicID(problem.PublicID) || problem.UserID != actor || problem.SpaceID != space ||
		problem.JudgeSessionID != session.PublicID || session.ProblemRecordID != problem.PublicID ||
		session.Status != SessionSolved || !validPublicID(session.PublicID) ||
		session.UserID != actor || session.SpaceID != space ||
		problem.QuestionText == "" || session.QuestionText != problem.QuestionText ||
		!session.ExpiresAt.After(session.CreatedAt) {
		return "", "", ErrInvalidInput
	}
	return actor, space, nil
}

func normalizeActorAndSpace(actorUserID, spaceID string) (string, string, error) {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return "", "", err
	}
	space, err := normalizeSpaceID(spaceID)
	if err != nil {
		return "", "", err
	}
	return actor, space, nil
}

func validRequestHash(value string) bool {
	if len(value) != 64 {
		return false
	}
	for index := 0; index < len(value); index++ {
		character := value[index]
		if (character < '0' || character > '9') && (character < 'a' || character > 'f') {
			return false
		}
	}
	return true
}

func lockUserByPublicID(ctx context.Context, tx *sql.Tx, actorUserID string) (int64, error) {
	var userID int64
	err := tx.QueryRowContext(ctx, `
SELECT id FROM users
WHERE public_id = ? AND is_deleted = 0
FOR UPDATE`, actorUserID).Scan(&userID)
	return userID, err
}

func lockActiveSpace(
	ctx context.Context,
	tx *sql.Tx,
	actorUserID, spacePublicID string,
) (int64, int64, error) {
	var userID int64
	var spaceID int64
	err := tx.QueryRowContext(ctx, `
SELECT u.id, s.id
FROM users AS u
JOIN learning_spaces AS s ON s.user_id = u.id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0
FOR UPDATE`, actorUserID, spacePublicID).Scan(&userID, &spaceID)
	return userID, spaceID, err
}

func selectIdempotencyForUpdate(
	ctx context.Context,
	tx *sql.Tx,
	userID int64,
	key string,
) (IdempotencyRecord, bool, error) {
	var (
		item     IdempotencyRecord
		snapshot sql.NullString
	)
	err := tx.QueryRowContext(ctx, `
SELECT `+"`key`"+`, method, path, request_hash, response_snapshot,
       expires_at, created_at, updated_at
FROM idempotency_keys
WHERE user_id = ? AND `+"`key`"+` = ?
FOR UPDATE`, userID, key).Scan(
		&item.Key,
		&item.Method,
		&item.Path,
		&item.RequestHash,
		&snapshot,
		&item.ExpiresAt,
		&item.CreatedAt,
		&item.UpdatedAt,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return IdempotencyRecord{}, false, nil
	}
	if err != nil {
		return IdempotencyRecord{}, false, fmt.Errorf("select idempotency reservation: %w", err)
	}
	if snapshot.Valid {
		item.ResponseSnapshot = append(json.RawMessage(nil), snapshot.String...)
	}
	return item, true, nil
}

func lockIdempotencyReservation(
	ctx context.Context,
	tx *sql.Tx,
	userID int64,
	item IdempotencyRecord,
) (IdempotencyRecord, bool, error) {
	existing, found, err := selectIdempotencyForUpdate(ctx, tx, userID, item.Key)
	if err != nil || !found {
		return IdempotencyRecord{}, found, err
	}
	if existing.Method != item.Method || existing.Path != item.Path || existing.RequestHash != item.RequestHash {
		return IdempotencyRecord{}, false, ErrIdempotencyConflict
	}
	return existing, true, nil
}

func updateIdempotencySnapshot(
	ctx context.Context,
	tx *sql.Tx,
	userID int64,
	item IdempotencyRecord,
) error {
	if len(item.ResponseSnapshot) == 0 {
		return ErrInvalidIdempotencyKey
	}
	result, err := tx.ExecContext(ctx, `
UPDATE idempotency_keys
SET response_snapshot = ?, updated_at = ?
WHERE user_id = ? AND `+"`key`"+` = ? AND request_hash = ?
  AND response_snapshot IS NULL`,
		[]byte(item.ResponseSnapshot),
		item.UpdatedAt,
		userID,
		item.Key,
		item.RequestHash,
	)
	if err != nil {
		return fmt.Errorf("store idempotency response: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("read idempotency response rows: %w", err)
	}
	if affected != 1 {
		return ErrIdempotencyInProgress
	}
	return nil
}

func lockJudgeSession(
	ctx context.Context,
	tx *sql.Tx,
	userID, spaceID int64,
	sessionPublicID string,
) (JudgeSession, int64, int64, error) {
	var (
		item            JudgeSession
		sessionInternal int64
		problemID       int64
	)
	err := tx.QueryRowContext(ctx, `
SELECT id, public_id, problem_record_id, question_text, status,
       expires_at, created_at, updated_at
FROM photo_judge_sessions
WHERE user_id = ? AND space_id = ? AND public_id = ?
FOR UPDATE`, userID, spaceID, sessionPublicID).Scan(
		&sessionInternal,
		&item.PublicID,
		&problemID,
		&item.QuestionText,
		&item.Status,
		&item.ExpiresAt,
		&item.CreatedAt,
		&item.UpdatedAt,
	)
	if err != nil {
		return JudgeSession{}, 0, 0, err
	}
	return item, sessionInternal, problemID, nil
}

func selectProblemForUpdate(
	ctx context.Context,
	tx *sql.Tx,
	userID, spaceID, problemID int64,
) (ProblemRecord, error) {
	row := tx.QueryRowContext(ctx, problemSelectColumns+`
WHERE p.user_id = ? AND p.space_id = ? AND p.id = ?
FOR UPDATE`, userID, spaceID, problemID)
	return scanProblem(row)
}

func scanProblem(scanner interface{ Scan(...any) error }) (ProblemRecord, error) {
	var (
		item           ProblemRecord
		judgeSession   sql.NullString
		rawQuestion    sql.NullString
		correctionConf sql.NullFloat64
		isCorrect      sql.NullInt64
		score          sql.NullInt64
		tagsJSON       sql.NullString
	)
	err := scanner.Scan(
		&item.PublicID,
		&item.Mode,
		&judgeSession,
		&rawQuestion,
		&item.QuestionText,
		&item.AnswerText,
		&item.CorrectionSource,
		&correctionConf,
		&isCorrect,
		&score,
		&tagsJSON,
		&item.ResultSource,
		&item.CreatedAt,
		&item.UpdatedAt,
	)
	if err != nil {
		return ProblemRecord{}, err
	}
	item.JudgeSessionID = judgeSession.String
	item.RawQuestionText = rawQuestion.String
	if correctionConf.Valid {
		value := correctionConf.Float64
		item.CorrectionConfidence = &value
	}
	if isCorrect.Valid {
		value := isCorrect.Int64 != 0
		item.IsCorrect = &value
	}
	if score.Valid {
		value := int(score.Int64)
		item.Score = &value
	}
	if tagsJSON.Valid && strings.TrimSpace(tagsJSON.String) != "" {
		var tags []string
		if err := json.Unmarshal([]byte(tagsJSON.String), &tags); err != nil {
			return ProblemRecord{}, fmt.Errorf("decode problem knowledge tags: %w", err)
		}
		item.KnowledgeTags = tags
	}
	return item, nil
}

func expireJudgeSession(
	ctx context.Context,
	tx *sql.Tx,
	userID, spaceID int64,
	sessionPublicID string,
	now time.Time,
) error {
	return expireJudgeSessionWithStatus(ctx, tx, userID, spaceID, sessionPublicID, SessionExpired, now)
}

func expireJudgeSessionWithStatus(
	ctx context.Context,
	tx *sql.Tx,
	userID, spaceID int64,
	sessionPublicID string,
	status SessionStatus,
	now time.Time,
) error {
	result, err := tx.ExecContext(ctx, `
UPDATE photo_judge_sessions
SET status = ?, updated_at = ?
WHERE user_id = ? AND space_id = ? AND public_id = ?`,
		string(status), now, userID, spaceID, sessionPublicID,
	)
	if err != nil {
		return fmt.Errorf("update judge session terminal state: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("read judge session terminal rows: %w", err)
	}
	if affected != 1 {
		return ErrJudgeSessionNotFound
	}
	return nil
}

func mapPhotoDuplicate(err error) error {
	var mysqlErr *mysqldriver.MySQLError
	if errors.As(err, &mysqlErr) && mysqlErr.Number == 1062 {
		return ErrPhotoConflict
	}
	return err
}

func mapIdempotencyDuplicate(err error) error {
	var mysqlErr *mysqldriver.MySQLError
	if errors.As(err, &mysqlErr) && mysqlErr.Number == 1062 {
		return ErrIdempotencyInProgress
	}
	return err
}

func nullableFloat(value *float64) any {
	if value == nil {
		return nil
	}
	return *value
}

func cloneIdempotency(item IdempotencyRecord) IdempotencyRecord {
	item.ResponseSnapshot = append(json.RawMessage(nil), item.ResponseSnapshot...)
	return item
}

func validateRepoContext(ctx context.Context) error {
	if ctx == nil {
		return errors.New("nil context")
	}
	return ctx.Err()
}
