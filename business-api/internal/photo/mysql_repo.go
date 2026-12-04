package photo

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"time"

	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/database"
)

var _ Repository = (*MySQLRepo)(nil)

// MySQLRepo 基于单库 cognora 的 sqlx 连接实现拍照题记录与判题会话存储。
type MySQLRepo struct {
	db *database.DB
}

// NewMySQLRepo 构造拍照领域 MySQL 仓储。
func NewMySQLRepo(db *database.DB) (*MySQLRepo, error) {
	if db == nil {
		return nil, errors.New("photo database is required")
	}
	return &MySQLRepo{db: db}, nil
}

// CreateSolved 在单事务内落库 SOLVE 题记录与 SOLVED 判题会话，确保强一致。
func (r *MySQLRepo) CreateSolved(
	ctx context.Context,
	rec ProblemRecord,
	sess JudgeSession,
) (ProblemRecord, JudgeSession, error) {
	var outRec ProblemRecord
	var outSess JudgeSession
	err := r.db.InTx(ctx, func(txCtx context.Context) error {
		conn := r.db.Conn(txCtx)
		owner, err := resolveOwner(txCtx, conn, rec.UserID, rec.SpaceID)
		if err != nil {
			return err
		}
		tagsJSON, err := marshalTags(rec.KnowledgeTags)
		if err != nil {
			return err
		}
		var rawQ sql.NullString
		if rec.RawQuestionText != "" {
			rawQ = sql.NullString{String: rec.RawQuestionText, Valid: true}
		}
		var corrConf sql.NullFloat64
		if rec.CorrectionConfidence != nil {
			corrConf = sql.NullFloat64{Float64: *rec.CorrectionConfidence, Valid: true}
		}
		// SOLVE 模式严格不落库参考答案，answer_text 恒为空串，is_correct/score 为 NULL。
		res, err := conn.ExecContext(txCtx, `
INSERT INTO problem_records (
	public_id, user_id, space_id, mode, judge_session_id,
	raw_question_text, question_text, answer_text,
	correction_source, correction_confidence, is_correct, score,
	knowledge_tags_json, result_source
) VALUES (?, ?, ?, 'SOLVE', ?, ?, ?, '', ?, ?, NULL, NULL, ?, ?)`,
			rec.PublicID, owner.UserID, owner.SpaceID, sess.PublicID,
			rawQ, rec.QuestionText, string(rec.CorrectionSource), corrConf,
			tagsJSON, string(rec.ResultSource),
		)
		if err != nil {
			return mapDBErr(err, "insert problem record")
		}
		recID, err := res.LastInsertId()
		if err != nil || recID <= 0 {
			return fmt.Errorf("read problem record insert id: %w", err)
		}
		if _, err := conn.ExecContext(txCtx, `
INSERT INTO photo_judge_sessions (
	public_id, user_id, space_id, problem_record_id, question_text, status, expires_at
) VALUES (?, ?, ?, ?, ?, 'SOLVED', ?)`,
			sess.PublicID, owner.UserID, owner.SpaceID, uint64(recID),
			sess.QuestionText, sess.ExpiresAt.UTC(),
		); err != nil {
			return mapDBErr(err, "insert judge session")
		}
		outRec = rec
		outRec.Mode = ModeSolve
		outRec.AnswerText = ""
		outRec.JudgeSessionID = sess.PublicID
		outSess = sess
		outSess.ProblemRecordID = rec.PublicID
		outSess.Status = StatusSolved
		return nil
	})
	return outRec, outSess, err
}

// ClaimSession 通过 FOR UPDATE 行锁校验会话归属与状态，并将 SOLVED 原子切换为 JUDGING。
func (r *MySQLRepo) ClaimSession(
	ctx context.Context,
	userID, spaceID, sessionID string,
	now time.Time,
) (JudgeSession, ProblemRecord, error) {
	var outSess JudgeSession
	var outRec ProblemRecord
	var expired bool
	err := r.db.InTx(ctx, func(txCtx context.Context) error {
		conn := r.db.Conn(txCtx)
		var row sessionRow
		err := sqlx.GetContext(txCtx, conn, &row, `
SELECT j.id, j.public_id, u.public_id AS user_public_id, s.public_id AS space_public_id,
       j.problem_record_id, p.public_id AS problem_public_id,
       j.question_text, j.status, j.expires_at, j.created_at, j.updated_at
FROM photo_judge_sessions j
JOIN users u ON u.id = j.user_id
JOIN learning_spaces s ON s.id = j.space_id
JOIN problem_records p ON p.id = j.problem_record_id
WHERE j.public_id = ? AND u.public_id = ? AND s.public_id = ?
FOR UPDATE`, sessionID, userID, spaceID)
		if errors.Is(err, sql.ErrNoRows) {
			return ErrNotFound
		}
		if err != nil {
			return fmt.Errorf("lock judge session: %w", err)
		}
		isExp, err := checkClaimStatus(txCtx, conn, row, now)
		if err != nil {
			return err
		}
		if isExp {
			expired = true
			return nil
		}
		if _, err := conn.ExecContext(txCtx, `
UPDATE photo_judge_sessions SET status = 'JUDGING', updated_at = CURRENT_TIMESTAMP(6)
WHERE id = ?`, row.ID); err != nil {
			return fmt.Errorf("claim judge session: %w", err)
		}
		rec, err := getRecordByID(txCtx, conn, row.ProblemRecordID)
		if err != nil {
			return err
		}
		outSess = row.toSession()
		outSess.Status = StatusJudging
		outRec = rec
		return nil
	})
	if err != nil {
		return JudgeSession{}, ProblemRecord{}, err
	}
	if expired {
		return JudgeSession{}, ProblemRecord{}, ErrPhotoRefExpired
	}
	return outSess, outRec, nil
}

func checkClaimStatus(
	ctx context.Context,
	conn sqlx.ExtContext,
	row sessionRow,
	now time.Time,
) (bool, error) {
	st := SessionStatus(row.Status)
	switch st {
	case StatusJudging:
		return false, ErrSessionConflict
	case StatusCompleted, StatusExpired, StatusFailed:
		return false, ErrPhotoRefExpired
	case StatusSolved:
		if !now.UTC().Before(row.ExpiresAt.UTC()) {
			if _, err := conn.ExecContext(ctx, `
UPDATE photo_judge_sessions SET status = 'EXPIRED', updated_at = CURRENT_TIMESTAMP(6)
WHERE id = ?`, row.ID); err != nil {
				return false, fmt.Errorf("mark judge session expired: %w", err)
			}
			return true, nil
		}
		return false, nil
	default:
		return false, ErrPhotoRefExpired
	}
}

// CompleteJudge 在单事务内更新 problem_records 为 JUDGE 并标记判题会话 COMPLETED。
func (r *MySQLRepo) CompleteJudge(
	ctx context.Context,
	userID, spaceID, sessionID string,
	rec ProblemRecord,
) (ProblemRecord, error) {
	var outRec ProblemRecord
	err := r.db.InTx(ctx, func(txCtx context.Context) error {
		conn := r.db.Conn(txCtx)
		var row sessionRow
		err := sqlx.GetContext(txCtx, conn, &row, `
SELECT j.id, j.public_id, u.public_id AS user_public_id, s.public_id AS space_public_id,
       j.problem_record_id, p.public_id AS problem_public_id,
       j.question_text, j.status, j.expires_at, j.created_at, j.updated_at
FROM photo_judge_sessions j
JOIN users u ON u.id = j.user_id
JOIN learning_spaces s ON s.id = j.space_id
JOIN problem_records p ON p.id = j.problem_record_id
WHERE j.public_id = ? AND u.public_id = ? AND s.public_id = ?
FOR UPDATE`, sessionID, userID, spaceID)
		if errors.Is(err, sql.ErrNoRows) {
			return ErrNotFound
		}
		if err != nil {
			return fmt.Errorf("lock judge session for complete: %w", err)
		}
		if SessionStatus(row.Status) != StatusJudging {
			return ErrPhotoRefExpired
		}
		tagsJSON, err := marshalTags(rec.KnowledgeTags)
		if err != nil {
			return err
		}
		if _, err := conn.ExecContext(txCtx, `
UPDATE problem_records
SET mode = 'JUDGE', answer_text = ?, is_correct = ?, score = ?,
    knowledge_tags_json = ?, result_source = ?, updated_at = CURRENT_TIMESTAMP(6)
WHERE id = ?`,
			rec.AnswerText, rec.IsCorrect, rec.Score, tagsJSON,
			string(rec.ResultSource), row.ProblemRecordID,
		); err != nil {
			return fmt.Errorf("update problem record judge: %w", err)
		}
		if _, err := conn.ExecContext(txCtx, `
UPDATE photo_judge_sessions SET status = 'COMPLETED', updated_at = CURRENT_TIMESTAMP(6)
WHERE id = ?`, row.ID); err != nil {
			return fmt.Errorf("complete judge session: %w", err)
		}
		loaded, err := getRecordByID(txCtx, conn, row.ProblemRecordID)
		if err != nil {
			return err
		}
		outRec = loaded
		return nil
	})
	return outRec, err
}

// ReleaseSession 将 JUDGING 状态的会话回退为 SOLVED（可重试）或标记为 EXPIRED/FAILED。
func (r *MySQLRepo) ReleaseSession(
	ctx context.Context,
	userID, spaceID, sessionID string,
	status SessionStatus,
) error {
	if !status.Valid() {
		return ErrInvalidInput
	}
	conn := r.db.Conn(ctx)
	_, err := conn.ExecContext(ctx, `
UPDATE photo_judge_sessions j
JOIN users u ON u.id = j.user_id
JOIN learning_spaces s ON s.id = j.space_id
SET j.status = ?, j.updated_at = CURRENT_TIMESTAMP(6)
WHERE j.public_id = ? AND u.public_id = ? AND s.public_id = ? AND j.status = 'JUDGING'`,
		string(status), sessionID, userID, spaceID)
	if err != nil {
		return fmt.Errorf("release judge session: %w", err)
	}
	return nil
}

// GetRecord 按用户与空间查询单条拍照题记录。
func (r *MySQLRepo) GetRecord(
	ctx context.Context,
	userID, spaceID, publicID string,
) (ProblemRecord, error) {
	conn := r.db.Conn(ctx)
	var row problemRow
	err := sqlx.GetContext(ctx, conn, &row, `
SELECT p.id, p.public_id, u.public_id AS user_public_id, s.public_id AS space_public_id,
       p.mode, p.judge_session_id, p.raw_question_text, p.question_text, p.answer_text,
       p.correction_source, p.correction_confidence, p.is_correct, p.score,
       p.knowledge_tags_json, p.result_source, p.created_at, p.updated_at
FROM problem_records p
JOIN users u ON u.id = p.user_id
JOIN learning_spaces s ON s.id = p.space_id
WHERE p.public_id = ? AND u.public_id = ? AND s.public_id = ?`,
		publicID, userID, spaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return ProblemRecord{}, ErrNotFound
	}
	if err != nil {
		return ProblemRecord{}, fmt.Errorf("get problem record: %w", err)
	}
	return row.toRecord()
}

// ListRecords 按创建时间倒序（末尾带 id 稳定排序）分页查询当前空间题记录。
func (r *MySQLRepo) ListRecords(
	ctx context.Context,
	userID, spaceID string,
	limit, offset int,
) ([]ProblemRecord, int64, error) {
	conn := r.db.Conn(ctx)
	var total int64
	if err := sqlx.GetContext(ctx, conn, &total, `
SELECT COUNT(1)
FROM problem_records p
JOIN users u ON u.id = p.user_id
JOIN learning_spaces s ON s.id = p.space_id
WHERE u.public_id = ? AND s.public_id = ?`, userID, spaceID); err != nil {
		return nil, 0, fmt.Errorf("count problem records: %w", err)
	}
	if total == 0 {
		return []ProblemRecord{}, 0, nil
	}
	var rows []problemRow
	if err := sqlx.SelectContext(ctx, conn, &rows, `
SELECT p.id, p.public_id, u.public_id AS user_public_id, s.public_id AS space_public_id,
       p.mode, p.judge_session_id, p.raw_question_text, p.question_text, p.answer_text,
       p.correction_source, p.correction_confidence, p.is_correct, p.score,
       p.knowledge_tags_json, p.result_source, p.created_at, p.updated_at
FROM problem_records p
JOIN users u ON u.id = p.user_id
JOIN learning_spaces s ON s.id = p.space_id
WHERE u.public_id = ? AND s.public_id = ?
ORDER BY p.created_at DESC, p.id DESC
LIMIT ? OFFSET ?`, userID, spaceID, limit, offset); err != nil {
		return nil, 0, fmt.Errorf("list problem records: %w", err)
	}
	items := make([]ProblemRecord, 0, len(rows))
	for _, row := range rows {
		rec, err := row.toRecord()
		if err != nil {
			return nil, 0, err
		}
		items = append(items, rec)
	}
	return items, total, nil
}
