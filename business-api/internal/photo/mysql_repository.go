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

func (r *MySQLRepository) PreflightHistoricalPhotoSolve(
	ctx context.Context,
) (HistoricalPhotoMigrationReport, error) {
	if err := validateRepoContext(ctx); err != nil {
		return HistoricalPhotoMigrationReport{}, err
	}
	var total, invalid, missingAnswer int
	err := r.db.QueryRowContext(ctx, `
SELECT COUNT(*),
       COALESCE(SUM(CASE WHEN NOT JSON_VALID(k.response_snapshot) THEN 1 ELSE 0 END), 0),
       COALESCE(SUM(CASE
           WHEN JSON_VALID(k.response_snapshot)
            AND COALESCE(
                NULLIF(JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.Solution.Answer')), ''),
                NULLIF(JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.solution.answer')), ''),
                NULLIF(JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.Answer')), ''),
                NULLIF(JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.answer')), ''),
                NULLIF(p.answer_text, '')
            ) IS NULL
           THEN 1 ELSE 0 END), 0)
FROM idempotency_keys AS k
LEFT JOIN problem_records AS p
  ON p.public_id = COALESCE(
      JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.ProblemRecordID')),
      JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.problemRecordId'))
  )
 AND p.user_id = k.user_id
WHERE k.path = '/api/analyze/photo/question'
  AND k.response_snapshot IS NOT NULL
  AND NOT (
      JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.version')) = '3'
      AND JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.recovery')) IS NOT NULL
  )`).Scan(&total, &invalid, &missingAnswer)
	if err != nil {
		return HistoricalPhotoMigrationReport{}, fmt.Errorf("preflight photo snapshots: %w", err)
	}
	if invalid != 0 {
		return HistoricalPhotoMigrationReport{}, &HistoricalPhotoMigrationError{
			Stage: HistoricalPhotoStagePreflight, Message: "invalid PhotoSolve snapshot JSON", Count: invalid,
		}
	}
	// Legacy snapshots with no recoverable answer are still safe to process:
	// they become explicit TOMBSTONE records and require a fresh solve on replay.
	return HistoricalPhotoMigrationReport{
		SnapshotsScanned: total,
		Tombstones:       missingAnswer,
	}, nil
}
func (r *MySQLRepository) ReadHistoricalPhotoReferences(
	ctx context.Context,
) ([]HistoricalPhotoReference, error) {
	if err := validateRepoContext(ctx); err != nil {
		return nil, err
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, fmt.Errorf("begin photo preflight read: %w", err)
	}
	defer func() { _ = tx.Rollback() }()
	rows, err := tx.QueryContext(ctx, `
SELECT k.`+"`key`"+`, u.public_id, s.public_id,
       COALESCE(JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.ProblemRecordID')),
                JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.problemRecordId'))),
       COALESCE(JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.JudgeSessionID')),
                JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.judgeSessionId'))),
       COALESCE(NULLIF(JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.QuestionText')), ''),
                NULLIF(JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.questionText')), ''),
                p.question_text),
       COALESCE(NULLIF(JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.Solution.Answer')), ''),
                NULLIF(JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.solution.answer')), ''),
                NULLIF(JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.Answer')), ''),
                NULLIF(JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.answer')), ''),
                NULLIF(p.answer_text, '')),
       COALESCE(JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.Solution.Analysis')),
                JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.solution.analysis')),
                JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.Analysis')),
                JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.analysis')),
                ''),
       COALESCE(JSON_EXTRACT(k.response_snapshot, '$.Solution.KnowledgeTags'),
                JSON_EXTRACT(k.response_snapshot, '$.solution.knowledgeTags'),
                JSON_EXTRACT(k.response_snapshot, '$.KnowledgeTags'),
                JSON_EXTRACT(k.response_snapshot, '$.knowledgeTags'),
                p.knowledge_tags_json),
       COALESCE(JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.ResultSource')),
                JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.resultSource')),
                p.result_source),
       COALESCE(JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.ExpiresAt')),
                JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.expiresAt')),
                DATE_FORMAT(ps.expires_at, '%Y-%m-%dT%H:%i:%s.%fZ'))
FROM idempotency_keys AS k
JOIN users AS u ON u.id = k.user_id
JOIN learning_spaces AS s ON s.user_id = u.id
JOIN problem_records AS p
  ON p.public_id = COALESCE(
      JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.ProblemRecordID')),
      JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.problemRecordId'))
  )
 AND p.user_id = k.user_id
LEFT JOIN photo_judge_sessions AS ps
  ON ps.problem_record_id = p.id
 AND ps.user_id = k.user_id
WHERE k.path = '/api/analyze/photo/question'
  AND k.response_snapshot IS NOT NULL
  AND JSON_VALID(k.response_snapshot)
  AND NOT (
      JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.version')) = '3'
      AND JSON_UNQUOTE(JSON_EXTRACT(k.response_snapshot, '$.recovery')) IS NOT NULL
  )
ORDER BY k.id
FOR UPDATE`)
	if err != nil {
		return nil, fmt.Errorf("read photo references for redaction: %w", err)
	}
	defer rows.Close()
	var result []HistoricalPhotoReference
	for rows.Next() {
		var item HistoricalPhotoReference
		var problemRecordID, judgeSessionID, questionText, answer, analysis sql.NullString
		var tagsJSON sql.NullString
		var source, expiresRaw sql.NullString
		if err := rows.Scan(
			&item.Key, &item.ActorUserID, &item.SpaceID,
			&problemRecordID, &judgeSessionID, &questionText,
			&answer, &analysis, &tagsJSON,
			&source, &expiresRaw,
		); err != nil {
			return nil, &HistoricalPhotoMigrationError{
				Stage:   HistoricalPhotoStagePreflight,
				Message: fmt.Sprintf("PhotoSolve reference row is unreadable: %v", err),
				Count:   1,
			}
		}
		item.ProblemRecordID = problemRecordID.String
		item.JudgeSessionID = judgeSessionID.String
		item.QuestionText = questionText.String
		item.Answer = answer.String
		item.Analysis = analysis.String
		if !source.Valid || !expiresRaw.Valid ||
			item.QuestionText == "" ||
			item.ProblemRecordID == "" || item.JudgeSessionID == "" {
			return nil, &HistoricalPhotoMigrationError{
				Stage:   HistoricalPhotoStagePreflight,
				Message: "PhotoSolve reference is incomplete and cannot be audited",
				Count:   1,
			}
		}
		item.ResultSource = ResultSource(source.String)
		expiresAt, parseErr := time.Parse(time.RFC3339Nano, expiresRaw.String)
		if parseErr != nil {
			return nil, &HistoricalPhotoMigrationError{
				Stage:   HistoricalPhotoStagePreflight,
				Message: "PhotoSolve reference expiration is invalid",
				Count:   1,
			}
		}
		item.ExpiresAt = expiresAt
		if !tagsJSON.Valid || tagsJSON.String == "" || tagsJSON.String == "null" {
			item.KnowledgeTags = []string{}
		} else if err := json.Unmarshal([]byte(tagsJSON.String), &item.KnowledgeTags); err != nil {
			return nil, &HistoricalPhotoMigrationError{
				Stage:   HistoricalPhotoStagePreflight,
				Message: "PhotoSolve knowledge tags are invalid",
				Count:   1,
			}
		}
		switch {
		case item.Answer == "":
			item.RecoveryMode = HistoricalPhotoReplayTombstone
		case item.ResultSource == ResultSourceRule && !expiresAt.Before(time.Now().UTC()):
			item.RecoveryMode = HistoricalPhotoReplayRule
		case item.ResultSource == ResultSourceServerAI && expiresAt.After(time.Now().UTC()):
			item.RecoveryMode = HistoricalPhotoReplayReference
		default:
			item.RecoveryMode = HistoricalPhotoReplayTombstone
		}
		result = append(result, item)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate PhotoSolve references: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return nil, fmt.Errorf("commit photo preflight read: %w", err)
	}
	return result, nil
}
func (r *MySQLRepository) MarkHistoricalPhotoReferencesRestored(
	ctx context.Context,
	references []HistoricalPhotoReference,
) error {
	if err := validateRepoContext(ctx); err != nil {
		return err
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return fmt.Errorf("begin photo reference stage: %w", err)
	}
	defer func() { _ = tx.Rollback() }()
	for _, item := range references {
		if item.RecoveryMode != HistoricalPhotoReplayReference {
			continue
		}
		_, err := tx.ExecContext(ctx, `
INSERT INTO photo_reference_migration_exports
    (problem_record_id, judge_session_id, user_public_id, space_public_id,
     question_text, answer_text, analysis_text, knowledge_tags_json,
     result_source, reference_expires_at, reference_restored_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
ON DUPLICATE KEY UPDATE
    reference_restored_at = VALUES(reference_restored_at)`,
			item.ProblemRecordID,
			item.JudgeSessionID,
			item.ActorUserID,
			item.SpaceID,
			item.QuestionText,
			item.Answer,
			item.Analysis,
			jsonArray(item.KnowledgeTags),
			string(item.ResultSource),
			item.ExpiresAt,
			time.Now().UTC(),
		)
		if err != nil {
			return fmt.Errorf("record restored photo reference %s: %w", item.ProblemRecordID, err)
		}
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("commit photo reference stage: %w", err)
	}
	return nil
}

func (r *MySQLRepository) RedactHistoricalPhotoSolveWithReferences(
	ctx context.Context,
	references []HistoricalPhotoReference,
) (HistoricalPhotoMigrationReport, error) {
	return r.RedactHistoricalPhotoSolve(ctx, references)
}
func (r *MySQLRepository) RedactHistoricalPhotoSolve(
	ctx context.Context,
	references []HistoricalPhotoReference,
) (HistoricalPhotoMigrationReport, error) {
	if err := validateRepoContext(ctx); err != nil {
		return HistoricalPhotoMigrationReport{}, err
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return HistoricalPhotoMigrationReport{}, fmt.Errorf("begin photo snapshot redaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()
	report := HistoricalPhotoMigrationReport{SnapshotsScanned: len(references)}
	for _, item := range references {
		recovery := solveReplayTombstone
		switch item.RecoveryMode {
		case HistoricalPhotoReplayReference:
			recovery = solveReplayReference
			report.ReferencesSaved++
		case HistoricalPhotoReplayRule:
			recovery = solveReplayRule
		default:
			report.Tombstones++
		}
		snapshot, err := snapshotOf(solveReplaySnapshot{
			Version:         3,
			Mode:            ModeSolve,
			ProblemRecordID: item.ProblemRecordID,
			JudgeSessionID:  item.JudgeSessionID,
			QuestionText:    item.QuestionText,
			ExpiresAt:       &item.ExpiresAt,
			ResultSource:    item.ResultSource,
			Recovery:        recovery,
			RecoveryReason: func() string {
				if recovery == solveReplayTombstone {
					return "reference_expired_or_incomplete"
				}
				return ""
			}(),
		})
		if err != nil {
			return HistoricalPhotoMigrationReport{}, err
		}
		result, err := tx.ExecContext(ctx, `
UPDATE idempotency_keys
SET response_snapshot = ?, updated_at = ?
WHERE user_id = (SELECT id FROM users WHERE public_id = ?)
  AND `+"`key`"+` = ?
  AND path = '/api/analyze/photo/question'
  AND response_snapshot IS NOT NULL
  AND JSON_VALID(response_snapshot)
  AND NOT (
      JSON_UNQUOTE(JSON_EXTRACT(response_snapshot, '$.version')) = '3'
      AND JSON_UNQUOTE(JSON_EXTRACT(response_snapshot, '$.recovery')) IS NOT NULL
  )`,
			[]byte(snapshot), time.Now().UTC(), item.ActorUserID, item.Key,
		)
		if err != nil {
			return HistoricalPhotoMigrationReport{}, fmt.Errorf("redact PhotoSolve snapshot: %w", err)
		}
		affected, err := result.RowsAffected()
		if err != nil {
			return HistoricalPhotoMigrationReport{}, err
		}
		if affected > 1 {
			return HistoricalPhotoMigrationReport{}, &HistoricalPhotoMigrationError{
				Stage: HistoricalPhotoStageRedacted, Message: "ambiguous PhotoSolve snapshot update", Count: int(affected),
			}
		}
	}
	if err := tx.Commit(); err != nil {
		return HistoricalPhotoMigrationReport{}, fmt.Errorf("commit photo snapshot redaction: %w", err)
	}
	return report, nil
}

func (r *MySQLRepository) AssertHistoricalPhotoSolveClean(
	ctx context.Context,
) (HistoricalPhotoMigrationReport, error) {
	if err := validateRepoContext(ctx); err != nil {
		return HistoricalPhotoMigrationReport{}, err
	}
	var unsanitized, answerRows int
	if err := r.db.QueryRowContext(ctx, `
SELECT
  COALESCE(SUM(CASE WHEN JSON_VALID(response_snapshot)
      AND (JSON_CONTAINS_PATH(response_snapshot, 'one', '$.Solution')
        OR JSON_CONTAINS_PATH(response_snapshot, 'one', '$.solution')
        OR JSON_CONTAINS_PATH(response_snapshot, 'one', '$.answer')
        OR JSON_CONTAINS_PATH(response_snapshot, 'one', '$.Answer')
        OR JSON_CONTAINS_PATH(response_snapshot, 'one', '$.analysis')
        OR JSON_CONTAINS_PATH(response_snapshot, 'one', '$.Analysis'))
      THEN 1 ELSE 0 END), 0)
FROM idempotency_keys
WHERE path = '/api/analyze/photo/question' AND response_snapshot IS NOT NULL`).Scan(&unsanitized); err != nil {
		return HistoricalPhotoMigrationReport{}, fmt.Errorf("assert PhotoSolve snapshots: %w", err)
	}
	if err := r.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM problem_records WHERE answer_text <> ''`).Scan(&answerRows); err != nil {
		return HistoricalPhotoMigrationReport{}, fmt.Errorf("assert problem answers: %w", err)
	}
	if unsanitized != 0 || answerRows != 0 {
		return HistoricalPhotoMigrationReport{}, &HistoricalPhotoMigrationError{
			Stage:   HistoricalPhotoStageAssert,
			Message: fmt.Sprintf("business_db still contains temporary solution content (snapshots=%d, problem_answers=%d)", unsanitized, answerRows),
			Count:   unsanitized + answerRows,
		}
	}
	return HistoricalPhotoMigrationReport{}, nil
}

func (r *MySQLRepository) ClearHistoricalProblemAnswers(ctx context.Context) (int, error) {
	if err := validateRepoContext(ctx); err != nil {
		return 0, err
	}
	result, err := r.db.ExecContext(ctx, `UPDATE problem_records SET answer_text = '' WHERE answer_text <> ''`)
	if err != nil {
		return 0, fmt.Errorf("clear historical problem answers: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return 0, fmt.Errorf("read cleared problem answers: %w", err)
	}
	return int(affected), nil
}

func (r *MySQLRepository) PurgeHistoricalPhotoReferences(ctx context.Context) (int, error) {
	if err := validateRepoContext(ctx); err != nil {
		return 0, err
	}
	result, err := r.db.ExecContext(ctx, `
DELETE FROM photo_reference_migration_exports
WHERE reference_restored_at IS NOT NULL
   OR reference_expires_at <= ?
   OR answer_text = ''`, time.Now().UTC())
	if err != nil {
		return 0, fmt.Errorf("purge restored photo references: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return 0, fmt.Errorf("read purged photo references: %w", err)
	}
	return int(affected), nil
}
func jsonArray(values []string) []byte {
	if values == nil {
		values = []string{}
	}
	encoded, _ := json.Marshal(values)
	return encoded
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
