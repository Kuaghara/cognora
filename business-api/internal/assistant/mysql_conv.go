package assistant

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"strings"
	"time"

	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/database"
)

var _ Repository = (*MySQLRepo)(nil)

const convSelectCols = `
SELECT id, user_id, space_id,
       COALESCE(title, '') AS title,
       lifecycle_status, active_run_id, last_run_id, last_message_at,
       COALESCE(summary_text, '') AS summary_text,
       last_summarized_message_id, summary_version, summary_updated_at,
       created_at, updated_at
FROM assistant_conversations`

// MySQLRepo 基于单库 cognora 的 8 张助手域表实现持久化存储。
type MySQLRepo struct {
	db *database.DB
}

// NewMySQLRepo 构造助手域 MySQL 存储库。
func NewMySQLRepo(db *database.DB) *MySQLRepo {
	return &MySQLRepo{db: db}
}

type convRow struct {
	ID                      string     `db:"id"`
	UserID                  uint64     `db:"user_id"`
	SpaceID                 uint64     `db:"space_id"`
	Title                   string     `db:"title"`
	LifecycleStatus         string     `db:"lifecycle_status"`
	ActiveRunID             *string    `db:"active_run_id"`
	LastRunID               *string    `db:"last_run_id"`
	LastMessageAt           *time.Time `db:"last_message_at"`
	SummaryText             string     `db:"summary_text"`
	LastSummarizedMessageID *string    `db:"last_summarized_message_id"`
	SummaryVersion          uint64     `db:"summary_version"`
	SummaryUpdatedAt        *time.Time `db:"summary_updated_at"`
	CreatedAt               time.Time  `db:"created_at"`
	UpdatedAt               time.Time  `db:"updated_at"`
}

func (c convRow) toModel() Conversation {
	return Conversation{
		ID:                      c.ID,
		UserID:                  c.UserID,
		SpaceID:                 c.SpaceID,
		Title:                   c.Title,
		LifecycleStatus:         LifecycleStatus(c.LifecycleStatus),
		ActiveRunID:             c.ActiveRunID,
		LastRunID:               c.LastRunID,
		LastMessageAt:           c.LastMessageAt,
		SummaryText:             c.SummaryText,
		LastSummarizedMessageID: c.LastSummarizedMessageID,
		SummaryVersion:          c.SummaryVersion,
		SummaryUpdatedAt:        c.SummaryUpdatedAt,
		CreatedAt:               c.CreatedAt,
		UpdatedAt:               c.UpdatedAt,
	}
}

// CreateConv 插入新助手对话会话。
func (r *MySQLRepo) CreateConv(ctx context.Context, conv Conversation) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
INSERT INTO assistant_conversations
    (id, user_id, space_id, title, lifecycle_status, summary_version, created_at, updated_at)
VALUES (?, ?, ?, ?, ?, 0, ?, ?)`,
		conv.ID, conv.UserID, conv.SpaceID, nullableStr(conv.Title),
		string(LifecycleActive), conv.CreatedAt, conv.UpdatedAt,
	)
	if cognorautil.IsDuplicateKey(err) {
		return apperr.ErrDuplicate
	}
	if err != nil {
		return fmt.Errorf("insert conversation: %w", err)
	}
	return nil
}

// GetConv 按归属用户、空间与会话 ID 查询活跃会话。
func (r *MySQLRepo) GetConv(ctx context.Context, userID, spaceID uint64, convID string) (Conversation, error) {
	return r.findConv(ctx, userID, spaceID, convID, false)
}

// LockConvForUpdate 通过 FOR UPDATE 行锁锁定会话以串行化单会话活跃 Run 抢占。
func (r *MySQLRepo) LockConvForUpdate(
	ctx context.Context,
	userID, spaceID uint64,
	convID string,
) (Conversation, error) {
	return r.findConv(ctx, userID, spaceID, convID, true)
}

func (r *MySQLRepo) findConv(
	ctx context.Context,
	userID, spaceID uint64,
	convID string,
	forUpdate bool,
) (Conversation, error) {
	q := convSelectCols + `
WHERE id = ? AND user_id = ? AND space_id = ? AND lifecycle_status = 'ACTIVE'
LIMIT 1`
	if forUpdate {
		q += " FOR UPDATE"
	}
	var row convRow
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &row, q, convID, userID, spaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return Conversation{}, apperr.ErrNotFound
	}
	if err != nil {
		return Conversation{}, fmt.Errorf("query conversation: %w", err)
	}
	return row.toModel(), nil
}

// ListConvs 按 (COALESCE(last_message_at, created_at) DESC, id DESC) 游标分页查询空间会话。
func (r *MySQLRepo) ListConvs(
	ctx context.Context,
	userID, spaceID uint64,
	cur *CursorKey,
	limit int,
) ([]Conversation, error) {
	args := []any{userID, spaceID}
	where := "WHERE user_id = ? AND space_id = ? AND lifecycle_status = 'ACTIVE'"
	if cur != nil {
		where += ` AND (COALESCE(last_message_at, created_at) < ? OR
            (COALESCE(last_message_at, created_at) = ? AND id < ?))`
		args = append(args, cur.At, cur.At, cur.ID)
	}
	args = append(args, limit)
	q := convSelectCols + "\n" + where + `
ORDER BY COALESCE(last_message_at, created_at) DESC, id DESC
LIMIT ?`
	var rows []convRow
	if err := sqlx.SelectContext(ctx, r.db.Conn(ctx), &rows, q, args...); err != nil {
		return nil, fmt.Errorf("list conversations: %w", err)
	}
	out := make([]Conversation, 0, len(rows))
	for _, row := range rows {
		out = append(out, row.toModel())
	}
	return out, nil
}

// RenameConv 更新会话标题。
func (r *MySQLRepo) RenameConv(
	ctx context.Context,
	userID, spaceID uint64,
	convID, title string,
	at time.Time,
) error {
	res, err := r.db.Conn(ctx).ExecContext(ctx, `
UPDATE assistant_conversations
SET title = ?, updated_at = ?
WHERE id = ? AND user_id = ? AND space_id = ? AND lifecycle_status = 'ACTIVE'`,
		title, at, convID, userID, spaceID,
	)
	if err != nil {
		return fmt.Errorf("rename conversation: %w", err)
	}
	n, err := res.RowsAffected()
	if err != nil {
		return fmt.Errorf("rename conversation rows: %w", err)
	}
	if n == 0 {
		return apperr.ErrNotFound
	}
	return nil
}

// UpdateConvRun 更新会话活跃 Run、最近 Run、最后消息时间及可选自动标题。
func (r *MySQLRepo) UpdateConvRun(
	ctx context.Context,
	convID string,
	activeRunID *string,
	lastRunID *string,
	lastMsgAt *time.Time,
	title *string,
	at time.Time,
) error {
	sets := []string{"active_run_id = ?", "updated_at = ?"}
	args := []any{activeRunID, at}
	if lastRunID != nil {
		sets = append(sets, "last_run_id = ?")
		args = append(args, *lastRunID)
	}
	if lastMsgAt != nil {
		sets = append(sets, "last_message_at = ?")
		args = append(args, *lastMsgAt)
	}
	if title != nil {
		sets = append(sets, "title = ?")
		args = append(args, *title)
	}
	args = append(args, convID)
	q := "UPDATE assistant_conversations SET " + strings.Join(sets, ", ") + " WHERE id = ?"
	_, err := r.db.Conn(ctx).ExecContext(ctx, q, args...)
	if cognorautil.IsDuplicateKey(err) {
		return apperr.ErrDuplicate
	}
	if err != nil {
		return fmt.Errorf("update conversation run: %w", err)
	}
	return nil
}

// ClearActiveRun 仅当 active_run_id 匹配当前 runID 时将其清空，并更新最近消息时间与可选标题。
func (r *MySQLRepo) ClearActiveRun(
	ctx context.Context,
	convID, runID string,
	lastMsgAt *time.Time,
	title *string,
	at time.Time,
) error {
	sets := []string{
		"active_run_id = CASE WHEN active_run_id = ? THEN NULL ELSE active_run_id END",
		"updated_at = ?",
	}
	args := []any{runID, at}
	if lastMsgAt != nil {
		sets = append(sets, "last_message_at = ?")
		args = append(args, *lastMsgAt)
	}
	if title != nil {
		sets = append(sets, "title = ?")
		args = append(args, *title)
	}
	args = append(args, convID)
	q := "UPDATE assistant_conversations SET " + strings.Join(sets, ", ") + " WHERE id = ?"
	if _, err := r.db.Conn(ctx).ExecContext(ctx, q, args...); err != nil {
		return fmt.Errorf("clear active run: %w", err)
	}
	return nil
}

// HardDeleteConv 在调用方事务内按外键安全顺序硬删除会话及全部 7 张助手关联表记录。
func (r *MySQLRepo) HardDeleteConv(ctx context.Context, userID, spaceID uint64, convID string) error {
	if _, err := r.LockConvForUpdate(ctx, userID, spaceID, convID); err != nil {
		return err
	}
	stmts := []struct {
		query string
		args  []any
	}{
		{"DELETE FROM assistant_memory WHERE source_conversation_id = ? AND user_id = ?", []any{convID, userID}},
		{`DELETE pa FROM assistant_pending_actions AS pa
JOIN assistant_runs AS r ON r.id = pa.run_id WHERE r.conversation_id = ?`, []any{convID}},
		{`DELETE ti FROM assistant_tool_invocations AS ti
JOIN assistant_runs AS r ON r.id = ti.run_id WHERE r.conversation_id = ?`, []any{convID}},
		{`DELETE tr FROM assistant_run_transitions AS tr
JOIN assistant_runs AS r ON r.id = tr.run_id WHERE r.conversation_id = ?`, []any{convID}},
		{`DELETE rt FROM assistant_run_turns AS rt
JOIN assistant_runs AS r ON r.id = rt.run_id WHERE r.conversation_id = ?`, []any{convID}},
		{"DELETE FROM assistant_messages WHERE conversation_id = ?", []any{convID}},
		{"DELETE FROM assistant_runs WHERE conversation_id = ?", []any{convID}},
		{"DELETE FROM assistant_conversations WHERE id = ? AND user_id = ? AND space_id = ?",
			[]any{convID, userID, spaceID}},
	}
	conn := r.db.Conn(ctx)
	for _, st := range stmts {
		if _, err := conn.ExecContext(ctx, st.query, st.args...); err != nil {
			return fmt.Errorf("hard delete conversation: %w", err)
		}
	}
	return nil
}
