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
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

const pendingSelectCols = `
SELECT run_id, sequence_no, user_id, space_id, tool_name,
       arguments_json, payload_hash, preview_json, status,
       created_at, expires_at, decided_at
FROM assistant_pending_actions`

type pendingRow struct {
	RunID         string     `db:"run_id"`
	SequenceNo    uint32     `db:"sequence_no"`
	UserID        uint64     `db:"user_id"`
	SpaceID       uint64     `db:"space_id"`
	ToolName      string     `db:"tool_name"`
	ArgumentsJSON []byte     `db:"arguments_json"`
	PayloadHash   string     `db:"payload_hash"`
	PreviewJSON   []byte     `db:"preview_json"`
	Status        string     `db:"status"`
	CreatedAt     time.Time  `db:"created_at"`
	ExpiresAt     time.Time  `db:"expires_at"`
	DecidedAt     *time.Time `db:"decided_at"`
}

func (p pendingRow) toModel() PendingAction {
	return PendingAction{
		RunID:         p.RunID,
		SequenceNo:    p.SequenceNo,
		UserID:        p.UserID,
		SpaceID:       p.SpaceID,
		ToolName:      p.ToolName,
		ArgumentsJSON: append(json.RawMessage(nil), p.ArgumentsJSON...),
		PayloadHash:   p.PayloadHash,
		PreviewJSON:   append(json.RawMessage(nil), p.PreviewJSON...),
		Status:        PendingStatus(p.Status),
		CreatedAt:     p.CreatedAt,
		ExpiresAt:     p.ExpiresAt,
		DecidedAt:     p.DecidedAt,
	}
}

// InsertPending 持久化一条待用户审批的高风险操作记录。
func (r *MySQLRepo) InsertPending(ctx context.Context, item PendingAction) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
INSERT INTO assistant_pending_actions
    (run_id, sequence_no, user_id, space_id, tool_name,
     arguments_json, payload_hash, preview_json, status, created_at, expires_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		item.RunID, item.SequenceNo, item.UserID, item.SpaceID, item.ToolName,
		[]byte(item.ArgumentsJSON), item.PayloadHash, []byte(item.PreviewJSON),
		string(item.Status), item.CreatedAt, item.ExpiresAt,
	)
	if cognorautil.IsDuplicateKey(err) {
		return apperr.ErrDuplicate
	}
	if err != nil {
		return fmt.Errorf("insert pending action: %w", err)
	}
	return nil
}

// LockPendingAction 通过主键 (run_id, sequence_no) 加 FOR UPDATE 行锁，保障单事务审批互斥。
func (r *MySQLRepo) LockPendingAction(ctx context.Context, runID string, seqNo uint32) (PendingAction, error) {
	var row pendingRow
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &row, pendingSelectCols+`
WHERE run_id = ? AND sequence_no = ?
LIMIT 1
FOR UPDATE`, runID, seqNo)
	if errors.Is(err, sql.ErrNoRows) {
		return PendingAction{}, apperr.ErrNotFound
	}
	if err != nil {
		return PendingAction{}, fmt.Errorf("lock pending action: %w", err)
	}
	return row.toModel(), nil
}

// GetLatestPending 查询指定 Run 下最新一条待审批记录。
func (r *MySQLRepo) GetLatestPending(ctx context.Context, runID string) (PendingAction, error) {
	var row pendingRow
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &row, pendingSelectCols+`
WHERE run_id = ?
ORDER BY sequence_no DESC
LIMIT 1`, runID)
	if errors.Is(err, sql.ErrNoRows) {
		return PendingAction{}, apperr.ErrNotFound
	}
	if err != nil {
		return PendingAction{}, fmt.Errorf("get latest pending action: %w", err)
	}
	return row.toModel(), nil
}

// NextPendingSeq 计算指定 Run 下一个单调递增的审批序号 sequence_no。
func (r *MySQLRepo) NextPendingSeq(ctx context.Context, runID string) (uint32, error) {
	var maxSeq uint32
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &maxSeq, `
SELECT COALESCE(MAX(sequence_no), 0)
FROM assistant_pending_actions
WHERE run_id = ?`, runID)
	if err != nil {
		return 0, fmt.Errorf("next pending sequence: %w", err)
	}
	return maxSeq + 1, nil
}

// UpdatePendingStatus 更新单条待审批动作的终态与审批时间。
func (r *MySQLRepo) UpdatePendingStatus(
	ctx context.Context,
	runID string,
	seqNo uint32,
	status PendingStatus,
	at time.Time,
) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
UPDATE assistant_pending_actions
SET status = ?, decided_at = ?
WHERE run_id = ? AND sequence_no = ?`, string(status), at, runID, seqNo)
	if err != nil {
		return fmt.Errorf("update pending action status: %w", err)
	}
	return nil
}

// ExpireRunPending 将指定 Run 下仍为 PENDING 的审批记录批量标记为 EXPIRED。
func (r *MySQLRepo) ExpireRunPending(ctx context.Context, runID string, at time.Time) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
UPDATE assistant_pending_actions
SET status = 'EXPIRED', decided_at = ?
WHERE run_id = ? AND status = 'PENDING'`, at, runID)
	if err != nil {
		return fmt.Errorf("expire run pending actions: %w", err)
	}
	return nil
}
