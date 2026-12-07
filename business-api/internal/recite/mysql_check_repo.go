package recite

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"time"

	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

// CreateSession 创建持久化背诵检查会话并快照文章标题与正文。
func (r *MySQLRepo) CreateSession(
	ctx context.Context,
	userID, spaceID string,
	sess CheckSession,
) (CheckSession, error) {
	conn := r.db.Conn(ctx)
	var ids struct {
		UserID    uint64 `db:"user_id"`
		SpaceID   uint64 `db:"space_id"`
		ArticleID uint64 `db:"article_id"`
	}
	err := sqlx.GetContext(ctx, conn, &ids, `
SELECT a.user_id, a.space_id, a.id AS article_id
FROM recite_articles a
JOIN users u ON u.id = a.user_id
JOIN learning_spaces s ON s.id = a.space_id
WHERE a.public_id = ? AND u.public_id = ? AND s.public_id = ? AND a.is_deleted = 0`,
		sess.ArticlePublicID, userID, spaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return CheckSession{}, ErrNotFound
	}
	if err != nil {
		return CheckSession{}, fmt.Errorf("resolve session article: %w", err)
	}
	if _, err := conn.ExecContext(ctx, `
INSERT INTO recite_check_sessions (
	public_id, user_id, space_id, article_id, status,
	article_title, target_text, started_at, expires_at
) VALUES (?, ?, ?, ?, 'ACTIVE', ?, ?, ?, ?)`,
		sess.SessionID, ids.UserID, ids.SpaceID, ids.ArticleID,
		sess.ArticleTitle, sess.TargetText, sess.StartedAt.UTC(), sess.ExpiresAt.UTC(),
	); err != nil {
		return CheckSession{}, mapDBErr(err, "insert recite check session")
	}
	sess.Status = StatusActive
	return sess, nil
}

// GetSession 读取检查会话以及关联的转写文本和比对结果。
func (r *MySQLRepo) GetSession(
	ctx context.Context,
	userID, spaceID, sessionID string,
) (StoredSession, error) {
	conn := r.db.Conn(ctx)
	row, err := loadSessionRow(ctx, conn, userID, spaceID, sessionID, false)
	if err != nil {
		return StoredSession{}, err
	}
	return hydrateSession(ctx, conn, row)
}

// SaveTranscript 在 ACTIVE 会话未过期时保存或覆盖最新 ASR 转写文本。
func (r *MySQLRepo) SaveTranscript(
	ctx context.Context,
	userID, spaceID, sessionID string,
	asr ASRResult,
	now time.Time,
) error {
	var expired bool
	err := r.db.InTx(ctx, func(txCtx context.Context) error {
		conn := r.db.Conn(txCtx)
		row, err := loadSessionRow(txCtx, conn, userID, spaceID, sessionID, true)
		if err != nil {
			return err
		}
		if CheckStatus(row.Status) != StatusActive {
			return ErrInvalidState
		}
		if !now.UTC().Before(row.ExpiresAt.UTC()) {
			if _, err := conn.ExecContext(txCtx, `
UPDATE recite_check_sessions SET status = 'EXPIRED', updated_at = CURRENT_TIMESTAMP(6)
WHERE id = ?`, row.ID); err != nil {
				return fmt.Errorf("expire recite session: %w", err)
			}
			expired = true
			return nil
		}
		lowJSON, err := marshalStrs(asr.LowConfidenceWords)
		if err != nil {
			return err
		}
		if _, err := conn.ExecContext(txCtx, `
INSERT INTO recite_check_transcripts (
	session_id, asr_text, asr_confidence, low_confidence_words_json, submitted_at
) VALUES (?, ?, ?, ?, ?)
ON DUPLICATE KEY UPDATE
	asr_text = VALUES(asr_text),
	asr_confidence = VALUES(asr_confidence),
	low_confidence_words_json = VALUES(low_confidence_words_json),
	submitted_at = VALUES(submitted_at),
	updated_at = CURRENT_TIMESTAMP(6)`,
			row.ID, asr.Text, asr.Confidence, lowJSON, now.UTC(),
		); err != nil {
			return fmt.Errorf("upsert recite transcript: %w", err)
		}
		return nil
	})
	if err != nil {
		return err
	}
	if expired {
		return ErrSessionExpired
	}
	return nil
}

// ClaimFinish 行锁校验会话并原子切至 FINISHING；若已 FINISHED 则直接返回缓存结果。
func (r *MySQLRepo) ClaimFinish(
	ctx context.Context,
	userID, spaceID, sessionID string,
	now time.Time,
) (StoredSession, bool, error) {
	var out StoredSession
	var alreadyDone bool
	var expired bool
	err := r.db.InTx(ctx, func(txCtx context.Context) error {
		conn := r.db.Conn(txCtx)
		row, err := loadSessionRow(txCtx, conn, userID, spaceID, sessionID, true)
		if err != nil {
			return err
		}
		st := CheckStatus(row.Status)
		switch st {
		case StatusFinished:
			loaded, err := hydrateSession(txCtx, conn, row)
			if err != nil {
				return err
			}
			out = loaded
			alreadyDone = true
			return nil
		case StatusFinishing:
			if row.FinishStartedAt.Valid && now.UTC().Sub(row.FinishStartedAt.Time.UTC()) < FinishLeaseTTL {
				return ErrSessionConflict
			}
		case StatusActive:
			if !now.UTC().Before(row.ExpiresAt.UTC()) {
				if _, err := conn.ExecContext(txCtx, `
UPDATE recite_check_sessions SET status = 'EXPIRED', updated_at = CURRENT_TIMESTAMP(6)
WHERE id = ?`, row.ID); err != nil {
					return fmt.Errorf("mark session expired: %w", err)
				}
				expired = true
				return nil
			}
		default:
			return ErrInvalidState
		}
		loaded, err := hydrateSession(txCtx, conn, row)
		if err != nil {
			return err
		}
		if loaded.Transcript == nil {
			return ErrInvalidASR
		}
		if _, err := conn.ExecContext(txCtx, `
UPDATE recite_check_sessions
SET status = 'FINISHING', finish_started_at = ?, updated_at = CURRENT_TIMESTAMP(6)
WHERE id = ?`, now.UTC(), row.ID); err != nil {
			return fmt.Errorf("claim recite finish: %w", err)
		}
		loaded.Session.Status = StatusFinishing
		out = loaded
		return nil
	})
	if err != nil {
		return StoredSession{}, false, err
	}
	if expired {
		return StoredSession{}, false, ErrSessionExpired
	}
	return out, alreadyDone, nil
}

// SaveResult 在单事务内落库 recite_check_results 并将检查会话推进为 FINISHED。
func (r *MySQLRepo) SaveResult(
	ctx context.Context,
	userID, spaceID, sessionID string,
	res CheckResult,
) error {
	return r.db.InTx(ctx, func(txCtx context.Context) error {
		conn := r.db.Conn(txCtx)
		row, err := loadSessionRow(txCtx, conn, userID, spaceID, sessionID, true)
		if err != nil {
			return err
		}
		if CheckStatus(row.Status) != StatusFinishing {
			return ErrInvalidState
		}
		missJSON, err := marshalStrs(res.MissingWords)
		if err != nil {
			return err
		}
		wrongJSON, err := marshalStrs(res.WrongWords)
		if err != nil {
			return err
		}
		lowJSON, err := marshalStrs(res.LowConfidenceWords)
		if err != nil {
			return err
		}
		if _, err := conn.ExecContext(txCtx, `
INSERT INTO recite_check_results (
	session_id, article_title, target_text, asr_text, normalized_asr_text,
	asr_confidence, accuracy, missing_words_json, wrong_words_json,
	low_confidence_words_json, suggestion, low_accuracy,
	comparison_version, suggestion_source, finished_at
) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
ON DUPLICATE KEY UPDATE
	asr_text = VALUES(asr_text),
	normalized_asr_text = VALUES(normalized_asr_text),
	accuracy = VALUES(accuracy),
	missing_words_json = VALUES(missing_words_json),
	wrong_words_json = VALUES(wrong_words_json),
	low_confidence_words_json = VALUES(low_confidence_words_json),
	suggestion = VALUES(suggestion),
	low_accuracy = VALUES(low_accuracy),
	suggestion_source = VALUES(suggestion_source),
	finished_at = VALUES(finished_at)`,
			row.ID, res.ArticleTitle, res.TargetText, res.ASRText, res.NormalizedASRText,
			res.ASRConfidence, res.Accuracy, missJSON, wrongJSON, lowJSON,
			res.Suggestion, res.LowAccuracy, res.ComparisonVersion,
			string(res.SuggestionSource), res.FinishedAt.UTC(),
		); err != nil {
			return fmt.Errorf("upsert recite check result: %w", err)
		}
		if _, err := conn.ExecContext(txCtx, `
UPDATE recite_check_sessions
SET status = 'FINISHED', finished_at = ?, updated_at = CURRENT_TIMESTAMP(6)
WHERE id = ?`, res.FinishedAt.UTC(), row.ID); err != nil {
			return fmt.Errorf("mark recite session finished: %w", err)
		}
		return nil
	})
}

// ReleaseFinish 在结算异常中断时将 FINISHING 状态回退为 ACTIVE。
func (r *MySQLRepo) ReleaseFinish(ctx context.Context, userID, spaceID, sessionID string) error {
	conn := r.db.Conn(ctx)
	_, err := conn.ExecContext(ctx, `
UPDATE recite_check_sessions s
JOIN users u ON u.id = s.user_id
JOIN learning_spaces sp ON sp.id = s.space_id
SET s.status = 'ACTIVE', s.finish_started_at = NULL, s.updated_at = CURRENT_TIMESTAMP(6)
WHERE s.public_id = ? AND u.public_id = ? AND sp.public_id = ? AND s.status = 'FINISHING'`,
		sessionID, userID, spaceID)
	if err != nil {
		return fmt.Errorf("release recite finish: %w", err)
	}
	return nil
}

// ConfirmSession 在单事务内校验幂等键、写入 recite_records 并标记会话为 CONFIRMED。
func (r *MySQLRepo) ConfirmSession(
	ctx context.Context,
	userID, spaceID string,
	rec Record,
	now time.Time,
) (Record, error) {
	var saved Record
	err := r.db.InTx(ctx, func(txCtx context.Context) error {
		conn := r.db.Conn(txCtx)
		row, err := loadSessionRow(txCtx, conn, userID, spaceID, rec.SessionID, true)
		if err != nil {
			return err
		}
		existing, found, err := findByIdem(txCtx, conn, row.UserID, row.SpaceID, rec.IdempotencyKeyHash)
		if err != nil {
			return err
		}
		if found {
			if existing.RequestHash != rec.RequestHash || existing.SessionID != rec.SessionID {
				return ErrIdempotencyConflict
			}
			saved = existing
			return nil
		}
		if CheckStatus(row.Status) != StatusFinished {
			return ErrInvalidState
		}
		missJSON, err := marshalStrs(rec.MissingWords)
		if err != nil {
			return err
		}
		wrongJSON, err := marshalStrs(rec.WrongWords)
		if err != nil {
			return err
		}
		lowJSON, err := marshalStrs(rec.LowConfidenceWords)
		if err != nil {
			return err
		}
		var conf sql.NullFloat64
		if rec.ASRConfidence != nil {
			conf = sql.NullFloat64{Float64: *rec.ASRConfidence, Valid: true}
		}
		if _, err := conn.ExecContext(txCtx, `
INSERT INTO recite_records (
	public_id, user_id, space_id, article_id, check_session_id,
	idempotency_key_hash, request_hash, article_title, target_text,
	asr_text, normalized_asr_text, asr_confidence, accuracy,
	missing_words_json, wrong_words_json, low_confidence_words_json,
	suggestion, low_accuracy, comparison_version, suggestion_source
) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
			rec.PublicID, row.UserID, row.SpaceID, row.ArticleID, rec.SessionID,
			rec.IdempotencyKeyHash, rec.RequestHash, rec.ArticleTitle, rec.TargetText,
			rec.ASRText, rec.NormalizedASRText, conf, rec.Accuracy,
			missJSON, wrongJSON, lowJSON, rec.Suggestion, rec.LowAccuracy,
			rec.ComparisonVersion, string(rec.SuggestionSource),
		); err != nil {
			if cognorautil.IsDuplicateKey(err) {
				if dup, ok, fErr := findByIdem(
					txCtx, conn, row.UserID, row.SpaceID, rec.IdempotencyKeyHash,
				); fErr == nil && ok && dup.RequestHash == rec.RequestHash &&
					dup.SessionID == rec.SessionID {
					saved = dup
					return nil
				}
				return ErrIdempotencyConflict
			}
			return fmt.Errorf("insert recite record: %w", err)
		}
		if _, err := conn.ExecContext(txCtx, `
UPDATE recite_check_sessions
SET status = 'CONFIRMED', confirmed_at = ?, updated_at = CURRENT_TIMESTAMP(6)
WHERE id = ?`, now.UTC(), row.ID); err != nil {
			return fmt.Errorf("confirm recite session: %w", err)
		}
		saved = rec
		saved.CreatedAt = now.UTC()
		return nil
	})
	return saved, err
}

// CancelSession 取消处于 ACTIVE 或 FINISHED 状态的背诵检查会话。
func (r *MySQLRepo) CancelSession(
	ctx context.Context,
	userID, spaceID, sessionID string,
	now time.Time,
) error {
	conn := r.db.Conn(ctx)
	res, err := conn.ExecContext(ctx, `
UPDATE recite_check_sessions s
JOIN users u ON u.id = s.user_id
JOIN learning_spaces sp ON sp.id = s.space_id
SET s.status = 'CANCELLED', s.cancelled_at = ?, s.updated_at = CURRENT_TIMESTAMP(6)
WHERE s.public_id = ? AND u.public_id = ? AND sp.public_id = ?
  AND s.status IN ('ACTIVE', 'FINISHED')`,
		now.UTC(), sessionID, userID, spaceID)
	if err != nil {
		return fmt.Errorf("cancel recite session: %w", err)
	}
	affected, err := res.RowsAffected()
	if err != nil {
		return fmt.Errorf("read cancelled session rows: %w", err)
	}
	if affected == 0 {
		return ErrInvalidState
	}
	return nil
}
