package assistant

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"time"

	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
)

type msgRow struct {
	ID             string    `db:"id"`
	ConversationID string    `db:"conversation_id"`
	UserID         uint64    `db:"user_id"`
	Role           string    `db:"role"`
	Content        string    `db:"content"`
	ContentJSON    []byte    `db:"content_json"`
	RunID          *string   `db:"run_id"`
	CreatedAt      time.Time `db:"created_at"`
}

func (m msgRow) toModel() Message {
	var raw json.RawMessage
	if len(m.ContentJSON) > 0 {
		raw = append(json.RawMessage(nil), m.ContentJSON...)
	}
	return Message{
		ID:             m.ID,
		ConversationID: m.ConversationID,
		UserID:         m.UserID,
		Role:           m.Role,
		Content:        m.Content,
		ContentJSON:    raw,
		RunID:          m.RunID,
		CreatedAt:      m.CreatedAt,
	}
}

// InsertMessage 写入单条用户或助手消息。
func (r *MySQLRepo) InsertMessage(ctx context.Context, msg Message) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
INSERT INTO assistant_messages
    (id, conversation_id, user_id, role, content, content_json, run_id, created_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
		msg.ID, msg.ConversationID, msg.UserID, msg.Role, msg.Content,
		nullableJSON(msg.ContentJSON), msg.RunID, msg.CreatedAt,
	)
	if err != nil {
		return fmt.Errorf("insert message: %w", err)
	}
	return nil
}

// ListMessages 按 (created_at DESC, id DESC) 游标分页读取会话历史消息。
func (r *MySQLRepo) ListMessages(
	ctx context.Context,
	userID uint64,
	convID string,
	before *CursorKey,
	limit int,
) ([]Message, error) {
	args := []any{convID, userID}
	where := "WHERE conversation_id = ? AND user_id = ?"
	if before != nil {
		where += " AND (created_at < ? OR (created_at = ? AND id < ?))"
		args = append(args, before.At, before.At, before.ID)
	}
	args = append(args, limit)
	q := `
SELECT id, conversation_id, user_id, role, content, content_json, run_id, created_at
FROM assistant_messages
` + where + `
ORDER BY created_at DESC, id DESC
LIMIT ?`
	var rows []msgRow
	if err := sqlx.SelectContext(ctx, r.db.Conn(ctx), &rows, q, args...); err != nil {
		return nil, fmt.Errorf("list messages: %w", err)
	}
	out := make([]Message, 0, len(rows))
	for _, row := range rows {
		out = append(out, row.toModel())
	}
	return out, nil
}

// ListRecentMsgs 读取最近 N 条消息并按时间正序返回，供装配无状态 AI 上下文。
func (r *MySQLRepo) ListRecentMsgs(ctx context.Context, userID uint64, convID string, limit int) ([]Message, error) {
	msgs, err := r.ListMessages(ctx, userID, convID, nil, limit)
	if err != nil {
		return nil, err
	}
	for i, j := 0, len(msgs)-1; i < j; i, j = i+1, j-1 {
		msgs[i], msgs[j] = msgs[j], msgs[i]
	}
	return msgs, nil
}

// FindRunReply 查询指定 Run 产出的最新助手回复消息，供 60s 缓冲过期后 MySQL 回放。
func (r *MySQLRepo) FindRunReply(ctx context.Context, userID uint64, runID string) (Message, error) {
	var row msgRow
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &row, `
SELECT id, conversation_id, user_id, role, content, content_json, run_id, created_at
FROM assistant_messages
WHERE run_id = ? AND user_id = ? AND role = 'assistant'
ORDER BY created_at DESC, id DESC
LIMIT 1`, runID, userID)
	if errors.Is(err, sql.ErrNoRows) {
		return Message{}, apperr.ErrNotFound
	}
	if err != nil {
		return Message{}, fmt.Errorf("find run assistant message: %w", err)
	}
	return row.toModel(), nil
}

type memRow struct {
	ID                   string    `db:"id"`
	UserID               uint64    `db:"user_id"`
	SpaceID              uint64    `db:"space_id"`
	SourceConversationID *string   `db:"source_conversation_id"`
	MemoryType           string    `db:"memory_type"`
	ContentJSON          []byte    `db:"content_json"`
	UpdatedAt            time.Time `db:"updated_at"`
}

// ListMemories 按用户、空间与可选类型查询结构化助教记忆。
func (r *MySQLRepo) ListMemories(
	ctx context.Context,
	userID, spaceID uint64,
	memType string,
	limit int,
) ([]MemoryEntry, error) {
	args := []any{userID, spaceID}
	where := "WHERE user_id = ? AND space_id = ?"
	if memType != "" {
		where += " AND memory_type = ?"
		args = append(args, memType)
	}
	args = append(args, limit)
	var rows []memRow
	err := sqlx.SelectContext(ctx, r.db.Conn(ctx), &rows, `
SELECT id, user_id, space_id, source_conversation_id, memory_type, content_json, updated_at
FROM assistant_memory
`+where+`
ORDER BY updated_at DESC, id DESC
LIMIT ?`, args...)
	if err != nil {
		return nil, fmt.Errorf("list assistant memory: %w", err)
	}
	out := make([]MemoryEntry, 0, len(rows))
	for _, row := range rows {
		out = append(out, MemoryEntry{
			ID:                   row.ID,
			UserID:               row.UserID,
			SpaceID:              row.SpaceID,
			SourceConversationID: row.SourceConversationID,
			MemoryType:           row.MemoryType,
			ContentJSON:          append(json.RawMessage(nil), row.ContentJSON...),
			UpdatedAt:            row.UpdatedAt,
		})
	}
	return out, nil
}

// UpsertMemory 写入或更新空间结构化助教记忆条目，严禁跨用户或跨空间按 id 覆盖他人记忆。
func (r *MySQLRepo) UpsertMemory(ctx context.Context, item MemoryEntry) error {
	var owner struct {
		UserID  uint64 `db:"user_id"`
		SpaceID uint64 `db:"space_id"`
	}
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &owner, `
SELECT user_id, space_id
FROM assistant_memory
WHERE id = ?
LIMIT 1
FOR UPDATE`, item.ID)
	if err == nil {
		if owner.UserID != item.UserID || owner.SpaceID != item.SpaceID {
			return apperr.ErrNotFound
		}
		_, upErr := r.db.Conn(ctx).ExecContext(ctx, `
UPDATE assistant_memory
SET source_conversation_id = ?, memory_type = ?, content_json = ?, updated_at = ?
WHERE id = ? AND user_id = ? AND space_id = ?`,
			item.SourceConversationID, item.MemoryType, []byte(item.ContentJSON),
			item.UpdatedAt, item.ID, item.UserID, item.SpaceID,
		)
		if upErr != nil {
			return fmt.Errorf("update assistant memory: %w", upErr)
		}
		return nil
	}
	if !errors.Is(err, sql.ErrNoRows) {
		return fmt.Errorf("lock assistant memory: %w", err)
	}
	_, insErr := r.db.Conn(ctx).ExecContext(ctx, `
INSERT INTO assistant_memory
    (id, user_id, space_id, source_conversation_id, memory_type, content_json, updated_at)
VALUES (?, ?, ?, ?, ?, ?, ?)`,
		item.ID, item.UserID, item.SpaceID, item.SourceConversationID,
		item.MemoryType, []byte(item.ContentJSON), item.UpdatedAt,
	)
	if insErr != nil {
		return fmt.Errorf("insert assistant memory: %w", insErr)
	}
	return nil
}

func nullableStr(v string) any {
	if v == "" {
		return nil
	}
	return v
}

func nullableJSON(raw json.RawMessage) any {
	if len(raw) == 0 {
		return nil
	}
	return []byte(raw)
}
