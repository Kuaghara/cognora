package recommendation

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"time"
)

var _ Repository = (*MySQLRepository)(nil)

type MySQLRepository struct{ db *sql.DB }

func NewMySQLRepository(db *sql.DB) (*MySQLRepository, error) {
	if db == nil {
		return nil, errors.New("recommendation database is required")
	}
	return &MySQLRepository{db: db}, nil
}

func (r *MySQLRepository) ResolveActiveSpaceID(ctx context.Context, actor string) (string, error) {
	var spaceID string
	err := r.db.QueryRowContext(ctx, `SELECT s.public_id FROM learning_spaces s JOIN users u ON u.id=s.user_id WHERE u.public_id=? AND s.is_active=1 AND s.is_deleted=0`, actor).Scan(&spaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return "", ErrNoActiveSpace
	}
	return spaceID, err
}

func (r *MySQLRepository) FindGroup(ctx context.Context, actor, keyHash, requestHash string) (GenerateResult, bool, error) {
	// Idempotency lookup intentionally reuses idempotency_keys through a typed snapshot.
	var snapshot string
	err := r.db.QueryRowContext(ctx, "SELECT response_snapshot FROM idempotency_keys AS k JOIN users AS u ON u.id = k.user_id WHERE u.public_id = ? AND k.`key` = ? AND k.request_hash = ?", actor, keyHash, requestHash).Scan(&snapshot)
	if errors.Is(err, sql.ErrNoRows) {
		return GenerateResult{}, false, nil
	}
	if err != nil {
		return GenerateResult{}, false, err
	}
	var result GenerateResult
	if err := json.Unmarshal([]byte(snapshot), &result); err != nil {
		return GenerateResult{}, false, fmt.Errorf("decode idempotent recommendation snapshot: %w", err)
	}
	return result, true, nil
}

func (r *MySQLRepository) ClaimGroup(
	ctx context.Context,
	actor, keyHash, requestHash string,
	expiresAt time.Time,
) (GenerateResult, bool, error) {
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return GenerateResult{}, false, err
	}
	defer func() { _ = tx.Rollback() }()
	var userID int64
	if err := tx.QueryRowContext(
		ctx,
		"SELECT id FROM users WHERE public_id=? AND is_deleted=0 FOR UPDATE",
		actor,
	).Scan(&userID); errors.Is(err, sql.ErrNoRows) {
		return GenerateResult{}, false, ErrInvalidActor
	} else if err != nil {
		return GenerateResult{}, false, err
	}
	var storedHash string
	var snapshot []byte
	var storedExpiry time.Time
	err = tx.QueryRowContext(
		ctx,
		"SELECT request_hash,response_snapshot,expires_at FROM idempotency_keys WHERE user_id=? AND `key`=? FOR UPDATE",
		userID,
		keyHash,
	).Scan(&storedHash, &snapshot, &storedExpiry)
	now := time.Now().UTC()
	if err != nil && !errors.Is(err, sql.ErrNoRows) {
		return GenerateResult{}, false, err
	}
	if errors.Is(err, sql.ErrNoRows) || !storedExpiry.After(now) {
		if err == nil {
			if _, deleteErr := tx.ExecContext(
				ctx,
				"DELETE FROM idempotency_keys WHERE user_id=? AND `key`=?",
				userID,
				keyHash,
			); deleteErr != nil {
				return GenerateResult{}, false, deleteErr
			}
		}
		if _, insertErr := tx.ExecContext(
			ctx,
			"INSERT INTO idempotency_keys (user_id,`key`,method,path,request_hash,expires_at,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?)",
			userID,
			keyHash,
			idempotencyMethod,
			idempotencyPath,
			requestHash,
			expiresAt,
			now,
			now,
		); insertErr != nil {
			return GenerateResult{}, false, insertErr
		}
		if commitErr := tx.Commit(); commitErr != nil {
			return GenerateResult{}, false, commitErr
		}
		return GenerateResult{}, false, nil
	}
	if storedHash != requestHash {
		return GenerateResult{}, false, ErrIdempotencyConflict
	}
	if len(snapshot) == 0 {
		return GenerateResult{}, false, ErrIdempotencyInProgress
	}
	var result GenerateResult
	if err := json.Unmarshal(snapshot, &result); err != nil {
		return GenerateResult{}, false, fmt.Errorf("decode recommendation idempotency snapshot: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return GenerateResult{}, false, err
	}
	return result, true, nil
}

func (r *MySQLRepository) CompleteGroup(
	ctx context.Context,
	actor, spaceID, groupID, keyHash, requestHash string,
	items []Item,
	result GenerateResult,
) (GenerateResult, error) {
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return GenerateResult{}, err
	}
	defer func() { _ = tx.Rollback() }()
	var userID int64
	var internalSpaceID int64
	if err := tx.QueryRowContext(
		ctx,
		`SELECT u.id,s.id FROM users u JOIN learning_spaces s ON s.user_id=u.id
		  WHERE u.public_id=? AND s.public_id=? AND s.is_active=1 AND s.is_deleted=0 FOR UPDATE`,
		actor,
		spaceID,
	).Scan(&userID, &internalSpaceID); err != nil {
		return GenerateResult{}, err
	}
	createdAt := time.Now().UTC()
	for _, item := range items {
		tags, _ := json.Marshal(item.KnowledgeTags)
		if _, err := tx.ExecContext(
			ctx,
			`INSERT INTO recommendations
			 (public_id,group_id,user_id,space_id,knowledge_tag,knowledge_tags_json,
			  question,answer_text,reason,priority,source,created_at)
			 VALUES (?,?,?,?,?,?,?,?,?,?,?,?)`,
			item.PublicID,
			groupID,
			userID,
			internalSpaceID,
			item.KnowledgeTag,
			tags,
			item.Question,
			item.AnswerText,
			item.Reason,
			item.Priority,
			item.Source,
			createdAt,
		); err != nil {
			return GenerateResult{}, err
		}
	}
	var total int
	if err := tx.QueryRowContext(
		ctx,
		"SELECT COUNT(*) FROM recommendations WHERE space_id=?",
		internalSpaceID,
	).Scan(&total); err != nil {
		return GenerateResult{}, err
	}
	if excess := total - KeepPerSpace; excess > 0 {
		if _, err := tx.ExecContext(
			ctx,
			`DELETE FROM recommendations WHERE space_id=?
			  ORDER BY priority ASC,created_at ASC,id ASC LIMIT ?`,
			internalSpaceID,
			excess,
		); err != nil {
			return GenerateResult{}, err
		}
	}
	for index := range result.Items {
		result.Items[index].CreatedAt = createdAt
	}
	snapshot, err := json.Marshal(result)
	if err != nil {
		return GenerateResult{}, err
	}
	updated, err := tx.ExecContext(
		ctx,
		`UPDATE idempotency_keys SET response_snapshot=?,updated_at=?
		  WHERE user_id=? AND `+"`key`"+`=? AND request_hash=? AND response_snapshot IS NULL`,
		snapshot,
		createdAt,
		userID,
		keyHash,
		requestHash,
	)
	if err != nil {
		return GenerateResult{}, err
	}
	affected, err := updated.RowsAffected()
	if err != nil {
		return GenerateResult{}, err
	}
	if affected != 1 {
		return GenerateResult{}, ErrIdempotencyInProgress
	}
	if err := tx.Commit(); err != nil {
		return GenerateResult{}, err
	}
	return result, nil
}

func (r *MySQLRepository) ReleaseGroup(ctx context.Context, actor, keyHash string) error {
	_, err := r.db.ExecContext(
		ctx,
		`DELETE k FROM idempotency_keys k JOIN users u ON u.id=k.user_id
		  WHERE u.public_id=? AND k.`+"`key`"+`=? AND k.response_snapshot IS NULL`,
		actor,
		keyHash,
	)
	return err
}

func (r *MySQLRepository) SaveGroup(ctx context.Context, actor, spaceID, groupID string, items []Item) (GenerateResult, error) {
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return GenerateResult{}, err
	}
	defer func() { _ = tx.Rollback() }()
	var userID int64
	var internalSpaceID int64
	if err := tx.QueryRowContext(ctx, `SELECT u.id,s.id FROM users u JOIN learning_spaces s ON s.user_id=u.id WHERE u.public_id=? AND s.public_id=? AND s.is_active=1 AND s.is_deleted=0 FOR UPDATE`, actor, spaceID).Scan(&userID, &internalSpaceID); err != nil {
		return GenerateResult{}, err
	}
	createdAt := time.Now().UTC()
	for _, item := range items {
		tags, _ := json.Marshal(item.KnowledgeTags)
		if _, err := tx.ExecContext(ctx, `INSERT INTO recommendations (public_id,group_id,user_id,space_id,knowledge_tag,knowledge_tags_json,question,answer_text,reason,priority,source,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)`,
			item.PublicID, groupID, userID, internalSpaceID, item.KnowledgeTag, tags, item.Question, item.AnswerText, item.Reason, item.Priority, item.Source, createdAt); err != nil {
			return GenerateResult{}, err
		}
	}
	var total int
	if err := tx.QueryRowContext(
		ctx,
		"SELECT COUNT(*) FROM recommendations WHERE space_id=?",
		internalSpaceID,
	).Scan(&total); err != nil {
		return GenerateResult{}, err
	}
	if excess := total - 50; excess > 0 {
		if _, err := tx.ExecContext(
			ctx,
			`DELETE FROM recommendations
			  WHERE space_id=?
			  ORDER BY priority ASC,created_at ASC,id ASC
			  LIMIT ?`,
			internalSpaceID,
			excess,
		); err != nil {
			return GenerateResult{}, err
		}
	}
	if err := tx.Commit(); err != nil {
		return GenerateResult{}, err
	}
	for index := range items {
		items[index].CreatedAt = createdAt
	}
	return GenerateResult{GroupID: groupID, Items: items}, nil
}

func (r *MySQLRepository) List(ctx context.Context, actor, spaceID string) ([]Item, error) {
	rows, err := r.db.QueryContext(ctx, `SELECT r.public_id,r.group_id,u.public_id,s.public_id,r.knowledge_tag,r.knowledge_tags_json,r.question,r.answer_text,r.reason,r.priority,r.source,r.created_at
FROM recommendations r JOIN users u ON u.id=r.user_id JOIN learning_spaces s ON s.id=r.space_id WHERE u.public_id=? AND s.public_id=? ORDER BY r.priority DESC,r.created_at DESC,r.id DESC LIMIT 50`, actor, spaceID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var result []Item
	for rows.Next() {
		var item Item
		var tags []byte
		if err := rows.Scan(&item.PublicID, &item.GroupID, &item.UserID, &item.SpaceID, &item.KnowledgeTag, &tags, &item.Question, &item.AnswerText, &item.Reason, &item.Priority, &item.Source, &item.CreatedAt); err != nil {
			return nil, err
		}
		if err := json.Unmarshal(tags, &item.KnowledgeTags); err != nil {
			return nil, err
		}
		result = append(result, item)
	}
	return result, rows.Err()
}

func (r *MySQLRepository) Delete(ctx context.Context, actor, spaceID, publicID string) error {
	result, err := r.db.ExecContext(ctx, `DELETE r FROM recommendations r JOIN users u ON u.id=r.user_id JOIN learning_spaces s ON s.id=r.space_id WHERE u.public_id=? AND s.public_id=? AND r.public_id=?`, actor, spaceID, publicID)
	if err != nil {
		return err
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return err
	}
	if affected == 0 {
		return ErrNotFound
	}
	return nil
}
