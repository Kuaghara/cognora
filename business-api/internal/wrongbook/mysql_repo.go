package wrongbook

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"time"

	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/database"
)

var _ Repository = (*MySQLRepo)(nil)

var errPlaceholderDup = errors.New("placeholder duplicate")

// MySQLRepo 基于单库 cognora 的 sqlx 连接实现 wrong_book 与 knowledge_tags 持久化。
type MySQLRepo struct {
	db *database.DB
}

// NewMySQLRepo 构造错题本领域 MySQL 仓储。
func NewMySQLRepo(db *database.DB) (*MySQLRepo, error) {
	if db == nil {
		return nil, errors.New("wrongbook database is required")
	}
	return &MySQLRepo{db: db}, nil
}

// AddOrMerge 在单事务内完成同源 (user_id, item_id) 合并递增、0012_0013 分段回填与知识点计数累加。
func (r *MySQLRepo) AddOrMerge(
	ctx context.Context,
	userID, spaceID string,
	item Entry,
) (Entry, error) {
	const maxAttempts = 3
	for range maxAttempts {
		saved, err := r.addOrMergeOnce(ctx, userID, spaceID, item)
		if err == nil {
			return saved, nil
		}
		if !errors.Is(err, errPlaceholderDup) {
			return Entry{}, err
		}
	}
	return Entry{}, ErrConflict
}

func (r *MySQLRepo) addOrMergeOnce(
	ctx context.Context,
	userID, spaceID string,
	item Entry,
) (Entry, error) {
	var saved Entry
	err := r.db.InTx(ctx, func(txCtx context.Context) error {
		conn := r.db.Conn(txCtx)
		var owner struct {
			UserID  uint64 `db:"user_id"`
			SpaceID uint64 `db:"space_id"`
		}
		err := sqlx.GetContext(txCtx, conn, &owner, `
SELECT u.id AS user_id, s.id AS space_id
FROM users u
JOIN learning_spaces s ON s.user_id = u.id
WHERE u.public_id = ? AND s.public_id = ? AND s.is_deleted = 0
FOR UPDATE`, userID, spaceID)
		if errors.Is(err, sql.ErrNoRows) {
			return ErrNoActiveSpace
		}
		if err != nil {
			return fmt.Errorf("lock wrongbook owner: %w", err)
		}
		if owner.UserID > maxIDSegment {
			return ErrPublicIDRange
		}

		wrongID, curPubID, err := upsertWrongRow(txCtx, conn, owner.UserID, owner.SpaceID, item)
		if err != nil {
			return err
		}
		pubID, err := formatPublicID(owner.UserID, wrongID)
		if err != nil {
			return err
		}
		if curPubID != pubID {
			if _, err := conn.ExecContext(txCtx, `
UPDATE wrong_book SET public_id = ? WHERE id = ?`, pubID, wrongID); err != nil {
				if cognorautil.IsDuplicateKey(err) {
					return ErrConflict
				}
				return fmt.Errorf("set wrongbook public id: %w", err)
			}
		}
		if _, err := conn.ExecContext(txCtx, `
INSERT INTO knowledge_tags (user_id, knowledge_tag, wrong_count)
VALUES (?, ?, 1)
ON DUPLICATE KEY UPDATE
	wrong_count = wrong_count + 1,
	updated_at = CURRENT_TIMESTAMP(6)`, owner.UserID, item.KnowledgeTag); err != nil {
			return fmt.Errorf("upsert knowledge tag: %w", err)
		}
		loaded, err := loadEntryByID(txCtx, conn, wrongID)
		if err != nil {
			return err
		}
		saved = loaded
		return nil
	})
	return saved, err
}

func upsertWrongRow(
	ctx context.Context,
	conn sqlx.ExtContext,
	userID, spaceID uint64,
	item Entry,
) (uint64, string, error) {
	var existing struct {
		ID       uint64 `db:"id"`
		PublicID string `db:"public_id"`
	}
	err := sqlx.GetContext(ctx, conn, &existing, `
SELECT id, public_id FROM wrong_book
WHERE user_id = ? AND item_id = ?
FOR UPDATE`, userID, item.ItemID)
	if err == nil {
		if _, err := conn.ExecContext(ctx, `
UPDATE wrong_book
SET space_id = ?, knowledge_tag = ?, source_type = ?, source_record_id = ?,
    question_text = ?, wrong_answer = ?, correct_answer = ?, note = ?,
    priority = ?, error_count = error_count + 1, is_deleted = 0, deleted_at = NULL,
    updated_at = CURRENT_TIMESTAMP(6)
WHERE id = ?`,
			spaceID, item.KnowledgeTag, string(item.Source), item.SourceRecordID,
			item.QuestionText, item.WrongAnswer, item.CorrectAnswer, item.Note,
			item.Priority, existing.ID,
		); err != nil {
			return 0, "", fmt.Errorf("merge wrongbook item: %w", err)
		}
		return existing.ID, existing.PublicID, nil
	}
	if !errors.Is(err, sql.ErrNoRows) {
		return 0, "", fmt.Errorf("lock wrongbook item: %w", err)
	}

	ph, err := placeholderID()
	if err != nil {
		return 0, "", err
	}
	res, err := conn.ExecContext(ctx, `
INSERT INTO wrong_book (
	public_id, user_id, space_id, item_id, knowledge_tag, source_type,
	source_record_id, question_text, wrong_answer, correct_answer, note,
	priority, error_count
) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)`,
		ph, userID, spaceID, item.ItemID, item.KnowledgeTag, string(item.Source),
		item.SourceRecordID, item.QuestionText, item.WrongAnswer, item.CorrectAnswer,
		item.Note, item.Priority,
	)
	if cognorautil.IsDuplicateKey(err) {
		return 0, "", errPlaceholderDup
	}
	if err != nil {
		return 0, "", fmt.Errorf("insert wrongbook item: %w", err)
	}
	lastID, err := res.LastInsertId()
	if err != nil || lastID <= 0 {
		return 0, "", fmt.Errorf("read wrongbook insert id: %w", err)
	}
	return uint64(lastID), ph, nil
}

// List 按当前空间与可选知识点分页查询未删除错题（稳定排序末尾带 id）。
func (r *MySQLRepo) List(
	ctx context.Context,
	userID, spaceID string,
	tag string,
	sort SortBy,
	limit, offset int,
) ([]Entry, int64, error) {
	conn := r.db.Conn(ctx)
	where := `WHERE u.public_id = ? AND s.public_id = ? AND w.is_deleted = 0`
	args := []any{userID, spaceID}
	if tag != "" {
		where += ` AND w.knowledge_tag = ?`
		args = append(args, tag)
	}
	var total int64
	if err := sqlx.GetContext(ctx, conn, &total, `
SELECT COUNT(1)
FROM wrong_book w
JOIN users u ON u.id = w.user_id
JOIN learning_spaces s ON s.id = w.space_id `+where, args...); err != nil {
		return nil, 0, fmt.Errorf("count wrongbook: %w", err)
	}
	if total == 0 {
		return []Entry{}, 0, nil
	}
	orderBy := `ORDER BY w.priority DESC, w.updated_at DESC, w.id DESC`
	if sort == SortRecent {
		orderBy = `ORDER BY w.updated_at DESC, w.id DESC`
	}
	listArgs := append(append([]any{}, args...), limit, offset)
	var rows []entryRow
	if err := sqlx.SelectContext(ctx, conn, &rows, `
SELECT w.public_id, u.public_id AS user_public_id, s.public_id AS space_public_id,
       w.item_id, w.knowledge_tag, w.source_type, w.source_record_id,
       w.question_text, w.wrong_answer, w.correct_answer, w.note,
       w.priority, w.error_count, w.is_deleted, w.created_at, w.updated_at
FROM wrong_book w
JOIN users u ON u.id = w.user_id
JOIN learning_spaces s ON s.id = w.space_id `+where+` `+orderBy+`
LIMIT ? OFFSET ?`, listArgs...); err != nil {
		return nil, 0, fmt.Errorf("list wrongbook: %w", err)
	}
	items := make([]Entry, 0, len(rows))
	for _, row := range rows {
		items = append(items, row.toEntry())
	}
	return items, total, nil
}

// Get 按用户与激活空间查询单条未删除错题。
func (r *MySQLRepo) Get(ctx context.Context, userID, spaceID, publicID string) (Entry, error) {
	conn := r.db.Conn(ctx)
	var row entryRow
	err := sqlx.GetContext(ctx, conn, &row, `
SELECT w.public_id, u.public_id AS user_public_id, s.public_id AS space_public_id,
       w.item_id, w.knowledge_tag, w.source_type, w.source_record_id,
       w.question_text, w.wrong_answer, w.correct_answer, w.note,
       w.priority, w.error_count, w.is_deleted, w.created_at, w.updated_at
FROM wrong_book w
JOIN users u ON u.id = w.user_id
JOIN learning_spaces s ON s.id = w.space_id
WHERE u.public_id = ? AND s.public_id = ? AND w.public_id = ? AND w.is_deleted = 0`,
		userID, spaceID, publicID)
	if errors.Is(err, sql.ErrNoRows) {
		return Entry{}, ErrNotFound
	}
	if err != nil {
		return Entry{}, fmt.Errorf("get wrongbook item: %w", err)
	}
	return row.toEntry(), nil
}

// Update 更新错题知识点标签、优先级与备注。
func (r *MySQLRepo) Update(ctx context.Context, userID, spaceID string, item Entry) (Entry, error) {
	conn := r.db.Conn(ctx)
	res, err := conn.ExecContext(ctx, `
UPDATE wrong_book w
JOIN users u ON u.id = w.user_id
JOIN learning_spaces s ON s.id = w.space_id
SET w.knowledge_tag = ?, w.priority = ?, w.note = ?, w.updated_at = CURRENT_TIMESTAMP(6)
WHERE u.public_id = ? AND s.public_id = ? AND w.public_id = ? AND w.is_deleted = 0`,
		item.KnowledgeTag, item.Priority, item.Note, userID, spaceID, item.PublicID)
	if err != nil {
		return Entry{}, fmt.Errorf("update wrongbook item: %w", err)
	}
	affected, err := res.RowsAffected()
	if err != nil {
		return Entry{}, fmt.Errorf("read updated wrongbook rows: %w", err)
	}
	if affected == 0 {
		return Entry{}, ErrNotFound
	}
	return r.Get(ctx, userID, spaceID, item.PublicID)
}

// SoftDelete 软删除指定错题。
func (r *MySQLRepo) SoftDelete(
	ctx context.Context,
	userID, spaceID, publicID string,
	now time.Time,
) error {
	conn := r.db.Conn(ctx)
	res, err := conn.ExecContext(ctx, `
UPDATE wrong_book w
JOIN users u ON u.id = w.user_id
JOIN learning_spaces s ON s.id = w.space_id
SET w.is_deleted = 1, w.deleted_at = ?, w.updated_at = CURRENT_TIMESTAMP(6)
WHERE u.public_id = ? AND s.public_id = ? AND w.public_id = ? AND w.is_deleted = 0`,
		now.UTC(), userID, spaceID, publicID)
	if err != nil {
		return fmt.Errorf("delete wrongbook item: %w", err)
	}
	affected, err := res.RowsAffected()
	if err != nil {
		return fmt.Errorf("read deleted wrongbook rows: %w", err)
	}
	if affected == 0 {
		return ErrNotFound
	}
	return nil
}

// CorrectBySource 将自动或确认后的纠错题干写回关联 source_record_id 的错题。
func (r *MySQLRepo) CorrectBySource(
	ctx context.Context,
	userID, spaceID, sourceID, corrected string,
) (bool, error) {
	conn := r.db.Conn(ctx)
	res, err := conn.ExecContext(ctx, `
UPDATE wrong_book w
JOIN users u ON u.id = w.user_id
JOIN learning_spaces s ON s.id = w.space_id
SET w.question_text = ?, w.updated_at = CURRENT_TIMESTAMP(6)
WHERE u.public_id = ? AND s.public_id = ? AND w.source_record_id = ? AND w.is_deleted = 0`,
		corrected, userID, spaceID, sourceID)
	if err != nil {
		return false, fmt.Errorf("correct wrongbook question: %w", err)
	}
	affected, err := res.RowsAffected()
	if err != nil {
		return false, fmt.Errorf("read corrected wrongbook rows: %w", err)
	}
	return affected > 0, nil
}

// ListTags 按更新时间倒序查询用户的知识点与掌握度列表。
func (r *MySQLRepo) ListTags(ctx context.Context, userID string, limit int) ([]KnowledgeTag, error) {
	conn := r.db.Conn(ctx)
	var rows []tagRow
	if err := sqlx.SelectContext(ctx, conn, &rows, `
SELECT u.public_id AS user_public_id, k.knowledge_tag, k.mastery_level, k.wrong_count, k.updated_at
FROM knowledge_tags k
JOIN users u ON u.id = k.user_id
WHERE u.public_id = ?
ORDER BY k.updated_at DESC, k.id DESC
LIMIT ?`, userID, limit); err != nil {
		return nil, fmt.Errorf("list knowledge tags: %w", err)
	}
	out := make([]KnowledgeTag, 0, len(rows))
	for _, row := range rows {
		out = append(out, KnowledgeTag{
			UserID:       row.UserPublicID,
			KnowledgeTag: row.KnowledgeTag,
			MasteryLevel: row.MasteryLevel,
			WrongCount:   row.WrongCount,
			UpdatedAt:    row.UpdatedAt.UTC(),
		})
	}
	return out, nil
}
