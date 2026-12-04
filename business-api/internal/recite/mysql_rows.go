package recite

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

type articleRow struct {
	ID               uint64         `db:"id"`
	PublicID         string         `db:"public_id"`
	UserPublicID     string         `db:"user_public_id"`
	SpacePublicID    string         `db:"space_public_id"`
	Title            string         `db:"title"`
	Content          string         `db:"content"`
	SourceType       string         `db:"source_type"`
	SourceMaterialID sql.NullString `db:"source_material_id"`
	SourceSectionID  sql.NullString `db:"source_section_id"`
	IsBuiltin        bool           `db:"is_builtin"`
	IsDeleted        bool           `db:"is_deleted"`
	CreatedAt        time.Time      `db:"created_at"`
	UpdatedAt        time.Time      `db:"updated_at"`
}

type sessionRow struct {
	ID              uint64       `db:"id"`
	PublicID        string       `db:"public_id"`
	UserID          uint64       `db:"user_id"`
	SpaceID         uint64       `db:"space_id"`
	ArticleID       uint64       `db:"article_id"`
	ArticlePublicID string       `db:"article_public_id"`
	Status          string       `db:"status"`
	ArticleTitle    string       `db:"article_title"`
	TargetText      string       `db:"target_text"`
	StartedAt       time.Time    `db:"started_at"`
	ExpiresAt       time.Time    `db:"expires_at"`
	FinishStartedAt sql.NullTime `db:"finish_started_at"`
}

type transcriptRow struct {
	ASRText            string  `db:"asr_text"`
	ASRConfidence      float64 `db:"asr_confidence"`
	LowConfidenceWords []byte  `db:"low_confidence_words_json"`
}

type resultRow struct {
	ArticleTitle      string    `db:"article_title"`
	TargetText        string    `db:"target_text"`
	ASRText           string    `db:"asr_text"`
	NormalizedASRText string    `db:"normalized_asr_text"`
	ASRConfidence     float64   `db:"asr_confidence"`
	Accuracy          float64   `db:"accuracy"`
	MissingWordsJSON  []byte    `db:"missing_words_json"`
	WrongWordsJSON    []byte    `db:"wrong_words_json"`
	LowConfWordsJSON  []byte    `db:"low_confidence_words_json"`
	Suggestion        string    `db:"suggestion"`
	LowAccuracy       bool      `db:"low_accuracy"`
	ComparisonVersion string    `db:"comparison_version"`
	SuggestionSource  string    `db:"suggestion_source"`
	FinishedAt        time.Time `db:"finished_at"`
}

type recordRow struct {
	PublicID           string          `db:"public_id"`
	UserPublicID       string          `db:"user_public_id"`
	SpacePublicID      string          `db:"space_public_id"`
	ArticlePublicID    string          `db:"article_public_id"`
	CheckSessionID     string          `db:"check_session_id"`
	IdempotencyKeyHash string          `db:"idempotency_key_hash"`
	RequestHash        string          `db:"request_hash"`
	ArticleTitle       string          `db:"article_title"`
	TargetText         string          `db:"target_text"`
	ASRText            string          `db:"asr_text"`
	NormalizedASRText  string          `db:"normalized_asr_text"`
	ASRConfidence      sql.NullFloat64 `db:"asr_confidence"`
	Accuracy           float64         `db:"accuracy"`
	MissingWordsJSON   []byte          `db:"missing_words_json"`
	WrongWordsJSON     []byte          `db:"wrong_words_json"`
	LowConfWordsJSON   []byte          `db:"low_confidence_words_json"`
	Suggestion         string          `db:"suggestion"`
	LowAccuracy        bool            `db:"low_accuracy"`
	ComparisonVersion  string          `db:"comparison_version"`
	SuggestionSource   string          `db:"suggestion_source"`
	CreatedAt          time.Time       `db:"created_at"`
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
		return ownerRow{}, fmt.Errorf("resolve recite owner: %w", err)
	}
	return owner, nil
}

func (r articleRow) toArticle() Article {
	return Article{
		PublicID:         r.PublicID,
		UserID:           r.UserPublicID,
		SpaceID:          r.SpacePublicID,
		Title:            r.Title,
		Content:          r.Content,
		SourceType:       ArticleSource(r.SourceType),
		SourceMaterialID: r.SourceMaterialID.String,
		SourceSectionID:  r.SourceSectionID.String,
		IsBuiltin:        r.IsBuiltin,
		IsDeleted:        r.IsDeleted,
		CreatedAt:        r.CreatedAt.UTC(),
		UpdatedAt:        r.UpdatedAt.UTC(),
	}
}

func (r sessionRow) toSession() CheckSession {
	return CheckSession{
		SessionID:       r.PublicID,
		ArticlePublicID: r.ArticlePublicID,
		ArticleTitle:    r.ArticleTitle,
		TargetText:      r.TargetText,
		Status:          CheckStatus(r.Status),
		StartedAt:       r.StartedAt.UTC(),
		ExpiresAt:       r.ExpiresAt.UTC(),
	}
}

func (r transcriptRow) toASR() (ASRResult, error) {
	words, err := unmarshalStrs(r.LowConfidenceWords)
	if err != nil {
		return ASRResult{}, err
	}
	return ASRResult{
		Text:               r.ASRText,
		Confidence:         r.ASRConfidence,
		LowConfidenceWords: words,
	}, nil
}

func (r resultRow) toResult(sessionID, articleID string) (CheckResult, error) {
	missing, err := unmarshalStrs(r.MissingWordsJSON)
	if err != nil {
		return CheckResult{}, err
	}
	wrong, err := unmarshalStrs(r.WrongWordsJSON)
	if err != nil {
		return CheckResult{}, err
	}
	low, err := unmarshalStrs(r.LowConfWordsJSON)
	if err != nil {
		return CheckResult{}, err
	}
	return CheckResult{
		SessionID:          sessionID,
		ArticlePublicID:    articleID,
		ArticleTitle:       r.ArticleTitle,
		TargetText:         r.TargetText,
		ASRText:            r.ASRText,
		NormalizedASRText:  r.NormalizedASRText,
		ASRConfidence:      r.ASRConfidence,
		Accuracy:           r.Accuracy,
		MissingWords:       missing,
		WrongWords:         wrong,
		LowConfidenceWords: low,
		Suggestion:         r.Suggestion,
		LowAccuracy:        r.LowAccuracy,
		ComparisonVersion:  r.ComparisonVersion,
		SuggestionSource:   SuggestionSource(r.SuggestionSource),
		SuggestedActions:   suggestedActions(r.LowAccuracy),
		FinishedAt:         r.FinishedAt.UTC(),
	}, nil
}

func (r recordRow) toRecord() (Record, error) {
	missing, err := unmarshalStrs(r.MissingWordsJSON)
	if err != nil {
		return Record{}, err
	}
	wrong, err := unmarshalStrs(r.WrongWordsJSON)
	if err != nil {
		return Record{}, err
	}
	low, err := unmarshalStrs(r.LowConfWordsJSON)
	if err != nil {
		return Record{}, err
	}
	out := Record{
		PublicID:           r.PublicID,
		UserID:             r.UserPublicID,
		SpaceID:            r.SpacePublicID,
		ArticlePublicID:    r.ArticlePublicID,
		SessionID:          r.CheckSessionID,
		IdempotencyKeyHash: r.IdempotencyKeyHash,
		RequestHash:        r.RequestHash,
		ArticleTitle:       r.ArticleTitle,
		TargetText:         r.TargetText,
		ASRText:            r.ASRText,
		NormalizedASRText:  r.NormalizedASRText,
		Accuracy:           r.Accuracy,
		MissingWords:       missing,
		WrongWords:         wrong,
		LowConfidenceWords: low,
		Suggestion:         r.Suggestion,
		LowAccuracy:        r.LowAccuracy,
		ComparisonVersion:  r.ComparisonVersion,
		SuggestionSource:   SuggestionSource(r.SuggestionSource),
		CreatedAt:          r.CreatedAt.UTC(),
	}
	if r.ASRConfidence.Valid {
		v := r.ASRConfidence.Float64
		out.ASRConfidence = &v
	}
	return out, nil
}

func marshalStrs(vals []string) ([]byte, error) {
	if vals == nil {
		vals = []string{}
	}
	raw, err := json.Marshal(vals)
	if err != nil {
		return nil, fmt.Errorf("marshal string list: %w", err)
	}
	return raw, nil
}

func unmarshalStrs(raw []byte) ([]string, error) {
	if len(raw) == 0 {
		return []string{}, nil
	}
	var out []string
	if err := json.Unmarshal(raw, &out); err != nil {
		return nil, fmt.Errorf("unmarshal string list: %w", err)
	}
	if out == nil {
		return []string{}, nil
	}
	return out, nil
}

func mapDBErr(err error, op string) error {
	if cognorautil.IsDuplicateKey(err) {
		return apperr.ErrDuplicate
	}
	return fmt.Errorf("%s: %w", op, err)
}

func nullableStr(v string) sql.NullString {
	if v == "" {
		return sql.NullString{}
	}
	return sql.NullString{String: v, Valid: true}
}

func loadSessionRow(
	ctx context.Context,
	conn sqlx.ExtContext,
	userID, spaceID, sessionID string,
	forUpdate bool,
) (sessionRow, error) {
	q := `
SELECT s.id, s.public_id, s.user_id, s.space_id, s.article_id,
       a.public_id AS article_public_id, s.status, s.article_title,
       s.target_text, s.started_at, s.expires_at, s.finish_started_at
FROM recite_check_sessions s
JOIN users u ON u.id = s.user_id
JOIN learning_spaces sp ON sp.id = s.space_id
JOIN recite_articles a ON a.id = s.article_id
WHERE s.public_id = ? AND u.public_id = ? AND sp.public_id = ?`
	if forUpdate {
		q += ` FOR UPDATE`
	}
	var row sessionRow
	err := sqlx.GetContext(ctx, conn, &row, q, sessionID, userID, spaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return sessionRow{}, ErrNotFound
	}
	if err != nil {
		return sessionRow{}, fmt.Errorf("load recite check session: %w", err)
	}
	return row, nil
}

func hydrateSession(ctx context.Context, conn sqlx.ExtContext, row sessionRow) (StoredSession, error) {
	out := StoredSession{Session: row.toSession()}
	var tr transcriptRow
	err := sqlx.GetContext(ctx, conn, &tr, `
SELECT asr_text, asr_confidence, low_confidence_words_json
FROM recite_check_transcripts WHERE session_id = ?`, row.ID)
	if err == nil {
		asr, convErr := tr.toASR()
		if convErr != nil {
			return StoredSession{}, convErr
		}
		out.Transcript = &asr
	} else if !errors.Is(err, sql.ErrNoRows) {
		return StoredSession{}, fmt.Errorf("load recite transcript: %w", err)
	}

	var rr resultRow
	err = sqlx.GetContext(ctx, conn, &rr, `
SELECT article_title, target_text, asr_text, normalized_asr_text, asr_confidence,
       accuracy, missing_words_json, wrong_words_json, low_confidence_words_json,
       suggestion, low_accuracy, comparison_version, suggestion_source, finished_at
FROM recite_check_results WHERE session_id = ?`, row.ID)
	if err == nil {
		res, convErr := rr.toResult(row.PublicID, row.ArticlePublicID)
		if convErr != nil {
			return StoredSession{}, convErr
		}
		out.Result = &res
	} else if !errors.Is(err, sql.ErrNoRows) {
		return StoredSession{}, fmt.Errorf("load recite result: %w", err)
	}
	return out, nil
}

func findByIdem(
	ctx context.Context,
	conn sqlx.ExtContext,
	userID, spaceID uint64,
	keyHash string,
) (Record, bool, error) {
	var row recordRow
	err := sqlx.GetContext(ctx, conn, &row, `
SELECT r.public_id, u.public_id AS user_public_id, s.public_id AS space_public_id,
       a.public_id AS article_public_id, r.check_session_id,
       r.idempotency_key_hash, r.request_hash, r.article_title, r.target_text,
       r.asr_text, r.normalized_asr_text, r.asr_confidence, r.accuracy,
       r.missing_words_json, r.wrong_words_json, r.low_confidence_words_json,
       r.suggestion, r.low_accuracy, r.comparison_version, r.suggestion_source, r.created_at
FROM recite_records r
JOIN users u ON u.id = r.user_id
JOIN learning_spaces s ON s.id = r.space_id
JOIN recite_articles a ON a.id = r.article_id
WHERE r.user_id = ? AND r.space_id = ? AND r.idempotency_key_hash = ?`,
		userID, spaceID, keyHash)
	if errors.Is(err, sql.ErrNoRows) {
		return Record{}, false, nil
	}
	if err != nil {
		return Record{}, false, fmt.Errorf("find recite record by idempotency: %w", err)
	}
	rec, err := row.toRecord()
	if err != nil {
		return Record{}, false, err
	}
	return rec, true, nil
}
