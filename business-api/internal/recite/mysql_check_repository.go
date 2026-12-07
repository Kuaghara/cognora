package recite

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"time"

	mysqldriver "github.com/go-sql-driver/mysql"
)

type lockedCheckSession struct {
	ID              int64
	UserID          int64
	SpaceID         int64
	ArticleID       int64
	ArticlePublicID string
	Check           CheckSession
	Status          CheckStatus
	FinishStartedAt sql.NullTime
}

func (r *MySQLRepository) CreateCheckSession(
	ctx context.Context,
	actorUserID, spaceID, articlePublicID, sessionPublicID string,
	startedAt, expiresAt time.Time,
) (CheckSession, error) {
	if err := validateRepoContext(ctx); err != nil {
		return CheckSession{}, err
	}
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return CheckSession{}, err
	}
	space, err := normalizeSpaceID(spaceID)
	if err != nil {
		return CheckSession{}, err
	}
	articlePublicID, err = normalizePublicID(articlePublicID, ErrInvalidArticleID)
	if err != nil {
		return CheckSession{}, err
	}
	sessionPublicID, err = normalizePublicID(sessionPublicID, ErrInvalidSessionID)
	if err != nil {
		return CheckSession{}, err
	}
	if startedAt.IsZero() || !expiresAt.After(startedAt) {
		return CheckSession{}, ErrInvalidInput
	}

	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return CheckSession{}, fmt.Errorf("begin recite check session transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	var (
		userID    int64
		spaceDBID int64
		articleID int64
		title     string
		content   string
	)
	err = tx.QueryRowContext(ctx, `
SELECT u.id, s.id, a.id, a.title, a.content
FROM users AS u
JOIN learning_spaces AS s ON s.user_id = u.id
JOIN recite_articles AS a ON a.user_id = u.id AND a.space_id = s.id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0
  AND a.public_id = ? AND a.is_deleted = 0
FOR UPDATE`, actor, space, articlePublicID).Scan(
		&userID, &spaceDBID, &articleID, &title, &content,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return CheckSession{}, ErrArticleNotFound
	}
	if err != nil {
		return CheckSession{}, fmt.Errorf("lock recite session article: %w", err)
	}
	_, err = tx.ExecContext(ctx, `
INSERT INTO recite_check_sessions
    (public_id, user_id, space_id, article_id, status, article_title,
     target_text, started_at, expires_at, created_at, updated_at)
VALUES (?, ?, ?, ?, 'ACTIVE', ?, ?, ?, ?, ?, ?)`,
		sessionPublicID, userID, spaceDBID, articleID, title, content,
		startedAt, expiresAt, startedAt, startedAt,
	)
	if err != nil {
		var mysqlErr *mysqldriver.MySQLError
		if errors.As(err, &mysqlErr) && mysqlErr.Number == 1062 {
			return CheckSession{}, ErrSessionConflict
		}
		return CheckSession{}, fmt.Errorf("insert recite check session: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return CheckSession{}, fmt.Errorf("commit recite check session: %w", err)
	}
	return CheckSession{
		SessionID:       sessionPublicID,
		ArticlePublicID: articlePublicID,
		ArticleTitle:    title,
		TargetText:      content,
		StartedAt:       startedAt,
		ExpiresAt:       expiresAt,
	}, nil
}

func (r *MySQLRepository) GetCheckSession(
	ctx context.Context,
	actorUserID, spaceID, sessionPublicID string,
	now time.Time,
) (StoredCheckSession, error) {
	tx, locked, err := r.beginLockedCheckSession(
		ctx,
		actorUserID,
		spaceID,
		sessionPublicID,
	)
	if err != nil {
		return StoredCheckSession{}, err
	}
	defer func() { _ = tx.Rollback() }()

	if checkSessionExpired(locked.Status, locked.Check.ExpiresAt, now) {
		if _, err := tx.ExecContext(ctx, `
UPDATE recite_check_sessions
SET status = 'EXPIRED', updated_at = ?
WHERE id = ? AND status IN ('ACTIVE', 'FINISHED')`, now, locked.ID); err != nil {
			return StoredCheckSession{}, fmt.Errorf("expire recite check session: %w", err)
		}
		if err := tx.Commit(); err != nil {
			return StoredCheckSession{}, fmt.Errorf("commit expired recite check session: %w", err)
		}
		return StoredCheckSession{}, ErrSessionExpired
	}
	stored, err := r.loadStoredCheckSession(ctx, tx, locked)
	if err != nil {
		return StoredCheckSession{}, err
	}
	if err := tx.Commit(); err != nil {
		return StoredCheckSession{}, fmt.Errorf("commit get recite check session: %w", err)
	}
	return stored, nil
}

func (r *MySQLRepository) SaveCheckTranscript(
	ctx context.Context,
	actorUserID, spaceID, sessionPublicID string,
	result ASRResult,
	submittedAt time.Time,
) error {
	if err := validateASRResult(result); err != nil {
		return err
	}
	tx, locked, err := r.beginLockedCheckSession(
		ctx,
		actorUserID,
		spaceID,
		sessionPublicID,
	)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()

	switch locked.Status {
	case CheckStatusActive:
		if !submittedAt.Before(locked.Check.ExpiresAt) {
			if _, err := tx.ExecContext(ctx, `
UPDATE recite_check_sessions
SET status = 'EXPIRED', updated_at = ?
WHERE id = ? AND status = 'ACTIVE'`, submittedAt, locked.ID); err != nil {
				return fmt.Errorf("expire recite check before transcript: %w", err)
			}
			if err := tx.Commit(); err != nil {
				return fmt.Errorf("commit transcript expiry: %w", err)
			}
			return ErrSessionExpired
		}
	case CheckStatusFinishing:
	case CheckStatusCancelled:
		return ErrCheckCancelled
	case CheckStatusExpired:
		return ErrSessionExpired
	default:
		return ErrSessionBusy
	}
	lowConfidenceJSON, err := marshalWords(result.LowConfidenceWords)
	if err != nil {
		return err
	}
	_, err = tx.ExecContext(ctx, `
INSERT INTO recite_check_transcripts
    (session_id, asr_text, asr_confidence, low_confidence_words_json,
     submitted_at, updated_at)
VALUES (?, ?, ?, ?, ?, ?)
ON DUPLICATE KEY UPDATE
    asr_text = VALUES(asr_text),
    asr_confidence = VALUES(asr_confidence),
    low_confidence_words_json = VALUES(low_confidence_words_json),
    submitted_at = VALUES(submitted_at),
    updated_at = VALUES(updated_at)`,
		locked.ID, result.Text, result.Confidence, lowConfidenceJSON,
		submittedAt, submittedAt,
	)
	if err != nil {
		return fmt.Errorf("save recite check transcript: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("commit recite check transcript: %w", err)
	}
	return nil
}

func (r *MySQLRepository) BeginCheckFinish(
	ctx context.Context,
	actorUserID, spaceID, sessionPublicID string,
	now time.Time,
) (StoredCheckSession, error) {
	tx, locked, err := r.beginLockedCheckSession(
		ctx,
		actorUserID,
		spaceID,
		sessionPublicID,
	)
	if err != nil {
		return StoredCheckSession{}, err
	}
	defer func() { _ = tx.Rollback() }()

	if checkSessionExpired(locked.Status, locked.Check.ExpiresAt, now) {
		if _, err := tx.ExecContext(ctx, `
UPDATE recite_check_sessions
SET status = 'EXPIRED', updated_at = ?
WHERE id = ? AND status IN ('ACTIVE', 'FINISHED')`, now, locked.ID); err != nil {
			return StoredCheckSession{}, fmt.Errorf("expire recite check at finish: %w", err)
		}
		if err := tx.Commit(); err != nil {
			return StoredCheckSession{}, fmt.Errorf("commit finish expiry: %w", err)
		}
		return StoredCheckSession{}, ErrSessionExpired
	}
	switch locked.Status {
	case CheckStatusActive:
		if _, err := tx.ExecContext(ctx, `
UPDATE recite_check_sessions
SET status = 'FINISHING', finish_started_at = ?, updated_at = ?
WHERE id = ? AND status = 'ACTIVE'`,
			now, now, locked.ID,
		); err != nil {
			return StoredCheckSession{}, fmt.Errorf("claim recite check finish: %w", err)
		}
		locked.Status = CheckStatusFinishing
		locked.FinishStartedAt = sql.NullTime{Time: now, Valid: true}
	case CheckStatusFinishing:
		if locked.FinishStartedAt.Valid &&
			now.Sub(locked.FinishStartedAt.Time) < CheckFinishLease {
			return StoredCheckSession{}, ErrSessionBusy
		}
		if _, err := tx.ExecContext(ctx, `
UPDATE recite_check_sessions
SET finish_started_at = ?, updated_at = ?
WHERE id = ? AND status = 'FINISHING'`,
			now, now, locked.ID,
		); err != nil {
			return StoredCheckSession{}, fmt.Errorf("reclaim recite check finish: %w", err)
		}
		locked.FinishStartedAt = sql.NullTime{Time: now, Valid: true}
	case CheckStatusFinished, CheckStatusConfirmed:
	case CheckStatusCancelled:
		return StoredCheckSession{}, ErrCheckCancelled
	case CheckStatusExpired:
		return StoredCheckSession{}, ErrSessionExpired
	default:
		return StoredCheckSession{}, ErrSessionConflict
	}

	stored, err := r.loadStoredCheckSession(ctx, tx, locked)
	if err != nil {
		return StoredCheckSession{}, err
	}
	if err := tx.Commit(); err != nil {
		return StoredCheckSession{}, fmt.Errorf("commit begin recite check finish: %w", err)
	}
	return stored, nil
}

func (r *MySQLRepository) ReleaseCheckFinish(
	ctx context.Context,
	actorUserID, spaceID, sessionPublicID string,
) error {
	tx, locked, err := r.beginLockedCheckSession(
		ctx,
		actorUserID,
		spaceID,
		sessionPublicID,
	)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()
	if locked.Status != CheckStatusFinishing {
		return nil
	}
	if _, err := tx.ExecContext(ctx, `
UPDATE recite_check_sessions
SET status = 'ACTIVE', finish_started_at = NULL, updated_at = ?
WHERE id = ? AND status = 'FINISHING'`, time.Now().UTC(), locked.ID); err != nil {
		return fmt.Errorf("release recite check finish claim: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("commit released recite check finish: %w", err)
	}
	return nil
}

func (r *MySQLRepository) CompleteCheck(
	ctx context.Context,
	actorUserID, spaceID string,
	result CheckResult,
) (CheckResult, error) {
	tx, locked, err := r.beginLockedCheckSession(
		ctx,
		actorUserID,
		spaceID,
		result.SessionID,
	)
	if err != nil {
		return CheckResult{}, err
	}
	defer func() { _ = tx.Rollback() }()
	if result.ArticlePublicID != locked.ArticlePublicID {
		return CheckResult{}, ErrSessionConflict
	}
	switch locked.Status {
	case CheckStatusFinished, CheckStatusConfirmed:
		existing, err := loadCheckResultTx(
			ctx,
			tx,
			locked.ID,
			locked.Check.SessionID,
			locked.ArticlePublicID,
		)
		if err != nil {
			return CheckResult{}, err
		}
		if existing == nil {
			return CheckResult{}, ErrSessionConflict
		}
		if err := tx.Commit(); err != nil {
			return CheckResult{}, fmt.Errorf("commit existing recite check result: %w", err)
		}
		return cloneCheckResult(*existing), nil
	case CheckStatusFinishing:
	case CheckStatusCancelled:
		return CheckResult{}, ErrCheckCancelled
	case CheckStatusExpired:
		return CheckResult{}, ErrSessionExpired
	default:
		return CheckResult{}, ErrSessionConflict
	}
	if err := insertCheckResultTx(ctx, tx, locked.ID, result); err != nil {
		return CheckResult{}, err
	}
	if _, err := tx.ExecContext(ctx, `
UPDATE recite_check_sessions
SET status = 'FINISHED', finished_at = ?, updated_at = ?
WHERE id = ? AND status = 'FINISHING'`,
		result.FinishedAt, result.FinishedAt, locked.ID,
	); err != nil {
		return CheckResult{}, fmt.Errorf("finish recite check session: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return CheckResult{}, fmt.Errorf("commit recite check result: %w", err)
	}
	return cloneCheckResult(result), nil
}

func (r *MySQLRepository) ConfirmCheck(
	ctx context.Context,
	actorUserID, spaceID string,
	sessionPublicID, idempotencyKeyHash, requestHash string,
	candidate Record,
	now time.Time,
) (Record, bool, error) {
	if !validSHA256Hex(idempotencyKeyHash) || !validSHA256Hex(requestHash) {
		return Record{}, false, ErrInvalidIdempotencyKey
	}
	tx, locked, err := r.beginLockedCheckSession(
		ctx,
		actorUserID,
		spaceID,
		sessionPublicID,
	)
	if err != nil {
		return Record{}, false, err
	}
	rollback := true
	defer func() {
		if rollback {
			_ = tx.Rollback()
		}
	}()

	if checkSessionExpired(locked.Status, locked.Check.ExpiresAt, now) {
		if _, err := tx.ExecContext(ctx, `
UPDATE recite_check_sessions
SET status = 'EXPIRED', updated_at = ?
WHERE id = ? AND status IN ('ACTIVE', 'FINISHED')`, now, locked.ID); err != nil {
			return Record{}, false, fmt.Errorf("expire recite check before confirm: %w", err)
		}
		if err := tx.Commit(); err != nil {
			return Record{}, false, fmt.Errorf("commit confirm expiry: %w", err)
		}
		rollback = false
		return Record{}, false, ErrSessionExpired
	}
	if locked.Status == CheckStatusConfirmed {
		existing, err := loadRecordBySessionTx(ctx, tx, locked.Check.SessionID)
		if errors.Is(err, sql.ErrNoRows) {
			return Record{}, false, ErrSessionConflict
		}
		if err != nil {
			return Record{}, false, fmt.Errorf("load confirmed recite record: %w", err)
		}
		if existing.IdempotencyKeyHash != idempotencyKeyHash ||
			existing.RequestHash != requestHash {
			return Record{}, false, ErrIdempotencyConflict
		}
		if err := tx.Commit(); err != nil {
			return Record{}, false, fmt.Errorf("commit confirmed recite record replay: %w", err)
		}
		rollback = false
		return cloneRecord(existing), true, nil
	}
	switch locked.Status {
	case CheckStatusFinished:
	case CheckStatusCancelled:
		return Record{}, false, ErrCheckCancelled
	case CheckStatusExpired:
		return Record{}, false, ErrSessionExpired
	case CheckStatusActive, CheckStatusFinishing:
		return Record{}, false, ErrSessionNotFinished
	default:
		return Record{}, false, ErrSessionConflict
	}
	storedResult, err := loadCheckResultTx(
		ctx,
		tx,
		locked.ID,
		locked.Check.SessionID,
		locked.ArticlePublicID,
	)
	if err != nil {
		return Record{}, false, err
	}
	if storedResult == nil || !recordMatchesCheckResult(candidate, *storedResult) ||
		candidate.RequestHash != requestHash {
		return Record{}, false, ErrSessionConflict
	}

	existing, findErr := scanRecord(tx.QueryRowContext(ctx, recordSelect+`
WHERE r.user_id = ? AND r.space_id = ? AND r.idempotency_key_hash = ?
FOR UPDATE`, locked.UserID, locked.SpaceID, idempotencyKeyHash))
	if findErr == nil {
		if existing.SessionID != sessionPublicID || existing.RequestHash != requestHash {
			return Record{}, false, ErrIdempotencyConflict
		}
		if _, err := tx.ExecContext(ctx, `
UPDATE recite_check_sessions
SET status = 'CONFIRMED', confirmed_at = ?, updated_at = ?
WHERE id = ? AND status = 'FINISHED'`,
			now, now, locked.ID,
		); err != nil {
			return Record{}, false, fmt.Errorf("confirm existing recite record: %w", err)
		}
		if err := tx.Commit(); err != nil {
			return Record{}, false, fmt.Errorf("commit existing recite confirmation: %w", err)
		}
		rollback = false
		return cloneRecord(existing), true, nil
	}
	if !errors.Is(findErr, sql.ErrNoRows) {
		return Record{}, false, fmt.Errorf("find recite confirmation idempotency key: %w", findErr)
	}
	if candidate.UserID == "" || candidate.SpaceID == "" ||
		candidate.UserID != actorUserID ||
		candidate.SpaceID != spaceID ||
		candidate.ArticlePublicID != locked.ArticlePublicID ||
		candidate.SessionID != sessionPublicID ||
		candidate.RequestHash != requestHash {
		return Record{}, false, ErrInvalidInput
	}
	if !validPublicID(candidate.PublicID) {
		return Record{}, false, ErrInvalidInput
	}
	if err := insertRecordTx(
		ctx,
		tx,
		locked.UserID,
		locked.SpaceID,
		locked.ArticleID,
		candidate,
	); err != nil {
		var mysqlErr *mysqldriver.MySQLError
		if errors.As(err, &mysqlErr) && mysqlErr.Number == 1062 {
			if rollbackErr := tx.Rollback(); rollbackErr != nil {
				return Record{}, false, fmt.Errorf("rollback duplicate recite confirmation: %w", rollbackErr)
			}
			rollback = false
			existing, lookupErr := r.recordByIdempotency(
				ctx,
				actorUserID,
				spaceID,
				idempotencyKeyHash,
			)
			if lookupErr == nil {
				if existing.SessionID != sessionPublicID ||
					existing.RequestHash != requestHash {
					return Record{}, false, ErrIdempotencyConflict
				}
				return existing, true, nil
			}
			return Record{}, false, ErrRecordConflict
		}
		return Record{}, false, err
	}
	if _, err := tx.ExecContext(ctx, `
UPDATE recite_check_sessions
SET status = 'CONFIRMED', confirmed_at = ?, updated_at = ?
WHERE id = ? AND status = 'FINISHED'`,
		now, now, locked.ID,
	); err != nil {
		return Record{}, false, fmt.Errorf("confirm recite check session: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return Record{}, false, fmt.Errorf("commit recite confirmation: %w", err)
	}
	rollback = false
	return cloneRecord(candidate), false, nil
}

func (r *MySQLRepository) CancelCheck(
	ctx context.Context,
	actorUserID, spaceID, sessionPublicID string,
	cancelledAt time.Time,
) error {
	tx, locked, err := r.beginLockedCheckSession(
		ctx,
		actorUserID,
		spaceID,
		sessionPublicID,
	)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()
	switch locked.Status {
	case CheckStatusCancelled:
		return nil
	case CheckStatusConfirmed:
		return ErrCheckAlreadyConfirmed
	case CheckStatusExpired:
		return ErrSessionExpired
	}
	if checkSessionExpired(locked.Status, locked.Check.ExpiresAt, cancelledAt) {
		if _, err := tx.ExecContext(ctx, `
UPDATE recite_check_sessions
SET status = 'EXPIRED', updated_at = ?
WHERE id = ? AND status IN ('ACTIVE', 'FINISHED')`, cancelledAt, locked.ID); err != nil {
			return fmt.Errorf("expire recite check before cancel: %w", err)
		}
		if err := tx.Commit(); err != nil {
			return fmt.Errorf("commit cancel expiry: %w", err)
		}
		return ErrSessionExpired
	}
	if _, err := tx.ExecContext(ctx, `
UPDATE recite_check_sessions
SET status = 'CANCELLED', cancelled_at = ?, updated_at = ?
WHERE id = ? AND status IN ('ACTIVE', 'FINISHING', 'FINISHED')`,
		cancelledAt, cancelledAt, locked.ID,
	); err != nil {
		return fmt.Errorf("cancel recite check session: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("commit cancelled recite check session: %w", err)
	}
	return nil
}

func (r *MySQLRepository) beginLockedCheckSession(
	ctx context.Context,
	actorUserID, spaceID, sessionPublicID string,
) (*sql.Tx, lockedCheckSession, error) {
	if err := validateRepoContext(ctx); err != nil {
		return nil, lockedCheckSession{}, err
	}
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return nil, lockedCheckSession{}, err
	}
	space, err := normalizeSpaceID(spaceID)
	if err != nil {
		return nil, lockedCheckSession{}, err
	}
	sessionID, err := normalizePublicID(sessionPublicID, ErrInvalidSessionID)
	if err != nil {
		return nil, lockedCheckSession{}, err
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, lockedCheckSession{}, fmt.Errorf("begin recite check transaction: %w", err)
	}
	locked, err := lockCheckSessionTx(ctx, tx, actor, space, sessionID)
	if err != nil {
		_ = tx.Rollback()
		return nil, lockedCheckSession{}, err
	}
	return tx, locked, nil
}

func lockCheckSessionTx(
	ctx context.Context,
	tx *sql.Tx,
	actorUserID, spaceID, sessionPublicID string,
) (lockedCheckSession, error) {
	var (
		locked lockedCheckSession
		status string
	)
	err := tx.QueryRowContext(ctx, `
SELECT cs.id, cs.user_id, cs.space_id, cs.article_id, cs.public_id,
       cs.status, cs.article_title, cs.target_text, cs.started_at,
       cs.expires_at, cs.finish_started_at, a.public_id
FROM recite_check_sessions AS cs
JOIN users AS u ON u.id = cs.user_id
JOIN learning_spaces AS s ON s.id = cs.space_id AND s.user_id = cs.user_id
JOIN recite_articles AS a ON a.id = cs.article_id
    AND a.user_id = cs.user_id AND a.space_id = cs.space_id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0
  AND cs.public_id = ?
FOR UPDATE`,
		actorUserID,
		spaceID,
		sessionPublicID,
	).Scan(
		&locked.ID,
		&locked.UserID,
		&locked.SpaceID,
		&locked.ArticleID,
		&locked.Check.SessionID,
		&status,
		&locked.Check.ArticleTitle,
		&locked.Check.TargetText,
		&locked.Check.StartedAt,
		&locked.Check.ExpiresAt,
		&locked.FinishStartedAt,
		&locked.ArticlePublicID,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return lockedCheckSession{}, ErrSessionNotFound
	}
	if err != nil {
		return lockedCheckSession{}, fmt.Errorf("lock recite check session: %w", err)
	}
	locked.Status = CheckStatus(status)
	locked.Check.ArticlePublicID = locked.ArticlePublicID
	return locked, nil
}

func (r *MySQLRepository) loadStoredCheckSession(
	ctx context.Context,
	tx *sql.Tx,
	locked lockedCheckSession,
) (StoredCheckSession, error) {
	stored := StoredCheckSession{
		Check:  locked.Check,
		Status: locked.Status,
	}
	transcript, err := loadTranscriptTx(ctx, tx, locked.ID)
	if err != nil {
		return StoredCheckSession{}, err
	}
	stored.Transcript = transcript
	if locked.Status == CheckStatusFinished || locked.Status == CheckStatusConfirmed {
		result, err := loadCheckResultTx(
			ctx,
			tx,
			locked.ID,
			locked.Check.SessionID,
			locked.ArticlePublicID,
		)
		if err != nil {
			return StoredCheckSession{}, err
		}
		stored.Result = result
	}
	return stored, nil
}

func loadTranscriptTx(
	ctx context.Context,
	tx *sql.Tx,
	sessionID int64,
) (*ASRResult, error) {
	var (
		result            ASRResult
		lowConfidenceJSON []byte
	)
	err := tx.QueryRowContext(ctx, `
SELECT asr_text, asr_confidence, low_confidence_words_json
FROM recite_check_transcripts
WHERE session_id = ?`, sessionID).Scan(
		&result.Text,
		&result.Confidence,
		&lowConfidenceJSON,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, fmt.Errorf("load recite check transcript: %w", err)
	}
	if err := unmarshalWords(lowConfidenceJSON, &result.LowConfidenceWords); err != nil {
		return nil, err
	}
	return &result, nil
}

func insertCheckResultTx(
	ctx context.Context,
	tx *sql.Tx,
	sessionID int64,
	result CheckResult,
) error {
	missingJSON, err := marshalWords(result.MissingWords)
	if err != nil {
		return err
	}
	wrongJSON, err := marshalWords(result.WrongWords)
	if err != nil {
		return err
	}
	lowConfidenceJSON, err := marshalWords(result.LowConfidenceWords)
	if err != nil {
		return err
	}
	_, err = tx.ExecContext(ctx, `
INSERT INTO recite_check_results
    (session_id, article_title, target_text, asr_text, normalized_asr_text,
     asr_confidence, accuracy, missing_words_json, wrong_words_json,
     low_confidence_words_json, suggestion, low_accuracy, comparison_version,
     suggestion_source, finished_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		sessionID,
		result.ArticleTitle,
		result.TargetText,
		result.ASRText,
		result.NormalizedASRText,
		result.ASRConfidence,
		result.Accuracy,
		missingJSON,
		wrongJSON,
		lowConfidenceJSON,
		result.Suggestion,
		result.LowAccuracy,
		result.ComparisonVersion,
		string(result.SuggestionSource),
		result.FinishedAt,
	)
	if err != nil {
		return fmt.Errorf("insert recite check result: %w", err)
	}
	return nil
}

func loadCheckResultTx(
	ctx context.Context,
	tx *sql.Tx,
	sessionID int64,
	sessionPublicID, articlePublicID string,
) (*CheckResult, error) {
	var (
		result            CheckResult
		missingJSON       []byte
		wrongJSON         []byte
		lowConfidenceJSON []byte
		suggestionSource  string
	)
	err := tx.QueryRowContext(ctx, `
SELECT article_title, target_text, asr_text, normalized_asr_text,
       asr_confidence, accuracy, missing_words_json, wrong_words_json,
       low_confidence_words_json, suggestion, low_accuracy, comparison_version,
       suggestion_source, finished_at
FROM recite_check_results
WHERE session_id = ?`, sessionID).Scan(
		&result.ArticleTitle,
		&result.TargetText,
		&result.ASRText,
		&result.NormalizedASRText,
		&result.ASRConfidence,
		&result.Accuracy,
		&missingJSON,
		&wrongJSON,
		&lowConfidenceJSON,
		&result.Suggestion,
		&result.LowAccuracy,
		&result.ComparisonVersion,
		&suggestionSource,
		&result.FinishedAt,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, fmt.Errorf("load recite check result: %w", err)
	}
	result.SessionID = sessionPublicID
	result.ArticlePublicID = articlePublicID
	result.SuggestionSource = SuggestionSource(suggestionSource)
	if err := unmarshalWords(missingJSON, &result.MissingWords); err != nil {
		return nil, err
	}
	if err := unmarshalWords(wrongJSON, &result.WrongWords); err != nil {
		return nil, err
	}
	if err := unmarshalWords(lowConfidenceJSON, &result.LowConfidenceWords); err != nil {
		return nil, err
	}
	return &result, nil
}

func loadRecordBySessionTx(
	ctx context.Context,
	tx *sql.Tx,
	sessionPublicID string,
) (Record, error) {
	return scanRecord(tx.QueryRowContext(ctx, recordSelect+`
WHERE r.check_session_id = ?
FOR UPDATE`, sessionPublicID))
}

func insertRecordTx(
	ctx context.Context,
	tx *sql.Tx,
	userID, spaceID, articleID int64,
	record Record,
) error {
	missingJSON, err := marshalWords(record.MissingWords)
	if err != nil {
		return err
	}
	wrongJSON, err := marshalWords(record.WrongWords)
	if err != nil {
		return err
	}
	lowConfidenceJSON, err := marshalWords(record.LowConfidenceWords)
	if err != nil {
		return err
	}
	var asrConfidence any
	if record.ASRConfidence != nil {
		asrConfidence = *record.ASRConfidence
	}
	_, err = tx.ExecContext(ctx, `
INSERT INTO recite_records
    (public_id, user_id, space_id, article_id, check_session_id,
     idempotency_key_hash, request_hash, article_title, target_text,
     asr_text, normalized_asr_text, asr_confidence, accuracy,
     missing_words_json, wrong_words_json, low_confidence_words_json,
     suggestion, low_accuracy, comparison_version, suggestion_source, created_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		record.PublicID,
		userID,
		spaceID,
		articleID,
		record.SessionID,
		record.IdempotencyKeyHash,
		record.RequestHash,
		record.ArticleTitle,
		record.TargetText,
		record.ASRText,
		record.NormalizedASRText,
		asrConfidence,
		record.Accuracy,
		missingJSON,
		wrongJSON,
		lowConfidenceJSON,
		record.Suggestion,
		record.LowAccuracy,
		record.ComparisonVersion,
		string(record.SuggestionSource),
		record.CreatedAt,
	)
	if err != nil {
		return fmt.Errorf("insert recite record: %w", err)
	}
	return nil
}

func unmarshalWords(encoded []byte, target *[]string) error {
	if err := json.Unmarshal(encoded, target); err != nil {
		return fmt.Errorf("decode recite words: %w", err)
	}
	return nil
}

func checkSessionExpired(status CheckStatus, expiresAt, now time.Time) bool {
	if status != CheckStatusActive && status != CheckStatusFinished {
		return false
	}
	return !now.Before(expiresAt)
}

func recordMatchesCheckResult(record Record, result CheckResult) bool {
	return record.SessionID == result.SessionID &&
		record.ArticlePublicID == result.ArticlePublicID &&
		record.ArticleTitle == result.ArticleTitle &&
		record.TargetText == result.TargetText &&
		record.ASRText == result.ASRText &&
		record.NormalizedASRText == result.NormalizedASRText &&
		record.Accuracy == result.Accuracy &&
		record.ComparisonVersion == result.ComparisonVersion &&
		record.Suggestion == result.Suggestion &&
		record.LowAccuracy == result.LowAccuracy &&
		record.SuggestionSource == result.SuggestionSource
}
