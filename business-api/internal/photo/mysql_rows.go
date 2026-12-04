package photo

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"time"

	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

type ownerRow struct {
	UserID  uint64 `db:"user_id"`
	SpaceID uint64 `db:"space_id"`
}

type problemRow struct {
	ID                   uint64          `db:"id"`
	PublicID             string          `db:"public_id"`
	UserPublicID         string          `db:"user_public_id"`
	SpacePublicID        string          `db:"space_public_id"`
	Mode                 string          `db:"mode"`
	JudgeSessionID       sql.NullString  `db:"judge_session_id"`
	RawQuestionText      sql.NullString  `db:"raw_question_text"`
	QuestionText         string          `db:"question_text"`
	AnswerText           string          `db:"answer_text"`
	CorrectionSource     string          `db:"correction_source"`
	CorrectionConfidence sql.NullFloat64 `db:"correction_confidence"`
	IsCorrect            sql.NullBool    `db:"is_correct"`
	Score                sql.NullInt64   `db:"score"`
	KnowledgeTagsJSON    []byte          `db:"knowledge_tags_json"`
	ResultSource         string          `db:"result_source"`
	CreatedAt            time.Time       `db:"created_at"`
	UpdatedAt            time.Time       `db:"updated_at"`
}

type sessionRow struct {
	ID              uint64    `db:"id"`
	PublicID        string    `db:"public_id"`
	UserPublicID    string    `db:"user_public_id"`
	SpacePublicID   string    `db:"space_public_id"`
	ProblemRecordID uint64    `db:"problem_record_id"`
	ProblemPublicID string    `db:"problem_public_id"`
	QuestionText    string    `db:"question_text"`
	Status          string    `db:"status"`
	ExpiresAt       time.Time `db:"expires_at"`
	CreatedAt       time.Time `db:"created_at"`
	UpdatedAt       time.Time `db:"updated_at"`
}

func resolveOwner(ctx context.Context, conn sqlx.ExtContext, userID, spaceID string) (ownerRow, error) {
	var owner ownerRow
	err := sqlx.GetContext(ctx, conn, &owner, `
SELECT u.id AS user_id, s.id AS space_id
FROM users u
JOIN learning_spaces s ON s.user_id = u.id
WHERE u.public_id = ? AND s.public_id = ? AND s.is_deleted = 0`, userID, spaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return ownerRow{}, ErrNoActiveSpace
	}
	if err != nil {
		return ownerRow{}, fmt.Errorf("resolve photo owner: %w", err)
	}
	return owner, nil
}

func getRecordByID(ctx context.Context, conn sqlx.ExtContext, id uint64) (ProblemRecord, error) {
	var row problemRow
	err := sqlx.GetContext(ctx, conn, &row, `
SELECT p.id, p.public_id, u.public_id AS user_public_id, s.public_id AS space_public_id,
       p.mode, p.judge_session_id, p.raw_question_text, p.question_text, p.answer_text,
       p.correction_source, p.correction_confidence, p.is_correct, p.score,
       p.knowledge_tags_json, p.result_source, p.created_at, p.updated_at
FROM problem_records p
JOIN users u ON u.id = p.user_id
JOIN learning_spaces s ON s.id = p.space_id
WHERE p.id = ?`, id)
	if errors.Is(err, sql.ErrNoRows) {
		return ProblemRecord{}, ErrNotFound
	}
	if err != nil {
		return ProblemRecord{}, fmt.Errorf("load problem record: %w", err)
	}
	return row.toRecord()
}

func (r problemRow) toRecord() (ProblemRecord, error) {
	var tags []string
	if len(r.KnowledgeTagsJSON) > 0 {
		if err := json.Unmarshal(r.KnowledgeTagsJSON, &tags); err != nil {
			return ProblemRecord{}, fmt.Errorf("unmarshal knowledge tags: %w", err)
		}
	}
	if tags == nil {
		tags = []string{}
	}
	out := ProblemRecord{
		PublicID:         r.PublicID,
		UserID:           r.UserPublicID,
		SpaceID:          r.SpacePublicID,
		Mode:             Mode(r.Mode),
		JudgeSessionID:   r.JudgeSessionID.String,
		RawQuestionText:  r.RawQuestionText.String,
		QuestionText:     r.QuestionText,
		AnswerText:       r.AnswerText,
		CorrectionSource: CorrectionSource(r.CorrectionSource),
		KnowledgeTags:    tags,
		ResultSource:     ResultSource(r.ResultSource),
		CreatedAt:        r.CreatedAt.UTC(),
		UpdatedAt:        r.UpdatedAt.UTC(),
	}
	if r.CorrectionConfidence.Valid {
		v := r.CorrectionConfidence.Float64
		out.CorrectionConfidence = &v
	}
	if r.IsCorrect.Valid {
		v := r.IsCorrect.Bool
		out.IsCorrect = &v
	}
	if r.Score.Valid {
		v := int(r.Score.Int64)
		out.Score = &v
	}
	return out, nil
}

func (r sessionRow) toSession() JudgeSession {
	return JudgeSession{
		PublicID:        r.PublicID,
		UserID:          r.UserPublicID,
		SpaceID:         r.SpacePublicID,
		ProblemRecordID: r.ProblemPublicID,
		QuestionText:    r.QuestionText,
		Status:          SessionStatus(r.Status),
		ExpiresAt:       r.ExpiresAt.UTC(),
		CreatedAt:       r.CreatedAt.UTC(),
		UpdatedAt:       r.UpdatedAt.UTC(),
	}
}

func marshalTags(tags []string) ([]byte, error) {
	if tags == nil {
		tags = []string{}
	}
	raw, err := json.Marshal(tags)
	if err != nil {
		return nil, fmt.Errorf("marshal knowledge tags: %w", err)
	}
	return raw, nil
}

func mapDBErr(err error, op string) error {
	if cognorautil.IsDuplicateKey(err) {
		return apperr.ErrDuplicate
	}
	return fmt.Errorf("%s: %w", op, err)
}
