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

const runSelectCols = `
SELECT id, conversation_id, user_id, origin_request_id, last_request_id, client_message_id,
       status, state_version, checkpoint_json, waiting_kind, waiting_since, waiting_deadline,
       resume_count, COALESCE(terminal_code, '') AS terminal_code,
       COALESCE(model, '') AS model,
       input_tokens, output_tokens, cache_hit_tokens, first_token_ms, total_ms,
       COALESCE(error_code, '') AS error_code,
       created_at, updated_at, finished_at
FROM assistant_runs`

type runRow struct {
	ID              string     `db:"id"`
	ConversationID  string     `db:"conversation_id"`
	UserID          uint64     `db:"user_id"`
	OriginRequestID string     `db:"origin_request_id"`
	LastRequestID   *string    `db:"last_request_id"`
	ClientMessageID *string    `db:"client_message_id"`
	Status          string     `db:"status"`
	StateVersion    uint64     `db:"state_version"`
	CheckpointJSON  []byte     `db:"checkpoint_json"`
	WaitingKind     *string    `db:"waiting_kind"`
	WaitingSince    *time.Time `db:"waiting_since"`
	WaitingDeadline *time.Time `db:"waiting_deadline"`
	ResumeCount     uint32     `db:"resume_count"`
	TerminalCode    string     `db:"terminal_code"`
	Model           string     `db:"model"`
	InputTokens     *uint64    `db:"input_tokens"`
	OutputTokens    *uint64    `db:"output_tokens"`
	CacheHitTokens  *uint64    `db:"cache_hit_tokens"`
	FirstTokenMs    *uint64    `db:"first_token_ms"`
	TotalMs         *uint64    `db:"total_ms"`
	ErrorCode       string     `db:"error_code"`
	CreatedAt       time.Time  `db:"created_at"`
	UpdatedAt       time.Time  `db:"updated_at"`
	FinishedAt      *time.Time `db:"finished_at"`
}

func (r runRow) toModel() Run {
	var cp json.RawMessage
	if len(r.CheckpointJSON) > 0 {
		cp = append(json.RawMessage(nil), r.CheckpointJSON...)
	}
	var wk *WaitingKind
	if r.WaitingKind != nil && *r.WaitingKind != "" {
		k := WaitingKind(*r.WaitingKind)
		wk = &k
	}
	return Run{
		ID:              r.ID,
		ConversationID:  r.ConversationID,
		UserID:          r.UserID,
		OriginRequestID: r.OriginRequestID,
		LastRequestID:   r.LastRequestID,
		ClientMessageID: r.ClientMessageID,
		Status:          RunStatus(r.Status),
		StateVersion:    r.StateVersion,
		CheckpointJSON:  cp,
		WaitingKind:     wk,
		WaitingSince:    r.WaitingSince,
		WaitingDeadline: r.WaitingDeadline,
		ResumeCount:     r.ResumeCount,
		TerminalCode:    r.TerminalCode,
		Model:           r.Model,
		InputTokens:     r.InputTokens,
		OutputTokens:    r.OutputTokens,
		CacheHitTokens:  r.CacheHitTokens,
		FirstTokenMs:    r.FirstTokenMs,
		TotalMs:         r.TotalMs,
		ErrorCode:       r.ErrorCode,
		CreatedAt:       r.CreatedAt,
		UpdatedAt:       r.UpdatedAt,
		FinishedAt:      r.FinishedAt,
	}
}

// CreateRun 插入新的助手 Run 记录，保留 origin_request_id 与 client_message_id 幂等唯一键。
func (r *MySQLRepo) CreateRun(ctx context.Context, run Run) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
INSERT INTO assistant_runs
    (id, conversation_id, user_id, origin_request_id, last_request_id, client_message_id,
     status, state_version, checkpoint_json, waiting_kind, waiting_since, waiting_deadline,
     resume_count, terminal_code, model, created_at, updated_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		run.ID, run.ConversationID, run.UserID, run.OriginRequestID, run.LastRequestID, run.ClientMessageID,
		string(run.Status), run.StateVersion, nullableJSON(run.CheckpointJSON),
		waitingKindPtr(run.WaitingKind), run.WaitingSince, run.WaitingDeadline,
		run.ResumeCount, nullableStr(run.TerminalCode), nullableStr(run.Model),
		run.CreatedAt, run.UpdatedAt,
	)
	if cognorautil.IsDuplicateKey(err) {
		return apperr.ErrDuplicate
	}
	if err != nil {
		return fmt.Errorf("insert assistant run: %w", err)
	}
	return nil
}

// GetRun 按归属用户与 runId 读取 Run 记录。
func (r *MySQLRepo) GetRun(ctx context.Context, userID uint64, runID string) (Run, error) {
	return r.findRun(ctx, userID, runID, false)
}

// LockRunForUpdate 通过 FOR UPDATE 行锁读取 Run。
func (r *MySQLRepo) LockRunForUpdate(ctx context.Context, userID uint64, runID string) (Run, error) {
	return r.findRun(ctx, userID, runID, true)
}

func (r *MySQLRepo) findRun(ctx context.Context, userID uint64, runID string, forUpdate bool) (Run, error) {
	q := runSelectCols + ` WHERE id = ? AND user_id = ? LIMIT 1`
	if forUpdate {
		q += " FOR UPDATE"
	}
	var row runRow
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &row, q, runID, userID)
	if errors.Is(err, sql.ErrNoRows) {
		return Run{}, apperr.ErrNotFound
	}
	if err != nil {
		return Run{}, fmt.Errorf("query assistant run: %w", err)
	}
	return row.toModel(), nil
}

// FindByClientMsg 按 (conversation_id, client_message_id) 查找幂等 Run。
func (r *MySQLRepo) FindByClientMsg(ctx context.Context, convID, clientMsgID string) (Run, error) {
	var row runRow
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &row, runSelectCols+`
WHERE conversation_id = ? AND client_message_id = ?
LIMIT 1`, convID, clientMsgID)
	if errors.Is(err, sql.ErrNoRows) {
		return Run{}, apperr.ErrNotFound
	}
	if err != nil {
		return Run{}, fmt.Errorf("find run by client msg: %w", err)
	}
	return row.toModel(), nil
}

// FindByOriginReq 按 origin_request_id 查找幂等 Run。
func (r *MySQLRepo) FindByOriginReq(ctx context.Context, originReqID string) (Run, error) {
	var row runRow
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &row, runSelectCols+`
WHERE origin_request_id = ?
LIMIT 1`, originReqID)
	if errors.Is(err, sql.ErrNoRows) {
		return Run{}, apperr.ErrNotFound
	}
	if err != nil {
		return Run{}, fmt.Errorf("find run by origin req: %w", err)
	}
	return row.toModel(), nil
}

// UpdateRun 更新 Run 状态机字段、等待窗口与 token/耗时指标。
func (r *MySQLRepo) UpdateRun(ctx context.Context, run Run) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
UPDATE assistant_runs
SET last_request_id = ?, status = ?, state_version = ?, checkpoint_json = ?,
    waiting_kind = ?, waiting_since = ?, waiting_deadline = ?, resume_count = ?,
    terminal_code = ?, model = ?, input_tokens = ?, output_tokens = ?, cache_hit_tokens = ?,
    first_token_ms = ?, total_ms = ?, error_code = ?, updated_at = ?, finished_at = ?
WHERE id = ? AND user_id = ?`,
		run.LastRequestID, string(run.Status), run.StateVersion, nullableJSON(run.CheckpointJSON),
		waitingKindPtr(run.WaitingKind), run.WaitingSince, run.WaitingDeadline, run.ResumeCount,
		nullableStr(run.TerminalCode), nullableStr(run.Model),
		run.InputTokens, run.OutputTokens, run.CacheHitTokens,
		run.FirstTokenMs, run.TotalMs, nullableStr(run.ErrorCode),
		run.UpdatedAt, run.FinishedAt, run.ID, run.UserID,
	)
	if err != nil {
		return fmt.Errorf("update assistant run: %w", err)
	}
	return nil
}

// MarkRunningInterrupted 停服扫描时将所有 RUNNING 状态 Run 置为 INTERRUPTED 并清空会话 active_run_id。
func (r *MySQLRepo) MarkRunningInterrupted(ctx context.Context, at time.Time) (int64, error) {
	conn := r.db.Conn(ctx)
	if _, err := conn.ExecContext(ctx, `
UPDATE assistant_conversations AS c
JOIN assistant_runs AS r ON r.id = c.active_run_id
SET c.active_run_id = NULL, c.updated_at = ?
WHERE r.status = 'RUNNING'`, at); err != nil {
		return 0, fmt.Errorf("clear interrupted active runs: %w", err)
	}
	res, err := conn.ExecContext(ctx, `
UPDATE assistant_runs
SET status = 'INTERRUPTED', terminal_code = 'SERVER_SHUTDOWN', finished_at = ?, updated_at = ?
WHERE status = 'RUNNING'`, at, at)
	if err != nil {
		return 0, fmt.Errorf("mark running runs interrupted: %w", err)
	}
	affected, err := res.RowsAffected()
	if err != nil {
		return 0, fmt.Errorf("read interrupted run rows: %w", err)
	}
	return affected, nil
}

// InsertRunTurn 记录 Run 内的单次执行回合。
func (r *MySQLRepo) InsertRunTurn(ctx context.Context, turn RunTurn) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
INSERT INTO assistant_run_turns
    (id, run_id, request_id, client_message_id, input_kind,
     state_version_before, state_version_after, status, started_at, finished_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		turn.ID, turn.RunID, turn.RequestID, turn.ClientMessageID, turn.InputKind,
		turn.StateVersionBefore, turn.StateVersionAfter, turn.Status, turn.StartedAt, turn.FinishedAt,
	)
	if cognorautil.IsDuplicateKey(err) {
		return apperr.ErrDuplicate
	}
	if err != nil {
		return fmt.Errorf("insert run turn: %w", err)
	}
	return nil
}

// FinishRunTurn 更新单次执行回合的终态与结束时间。
func (r *MySQLRepo) FinishRunTurn(
	ctx context.Context,
	turnID, status string,
	stateAfter *uint64,
	at time.Time,
) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
UPDATE assistant_run_turns
SET status = ?, state_version_after = ?, finished_at = ?
WHERE id = ?`, status, stateAfter, at, turnID)
	if err != nil {
		return fmt.Errorf("finish run turn: %w", err)
	}
	return nil
}

// InsertTransition 追加一条 Run 状态迁移审计记录。
func (r *MySQLRepo) InsertTransition(ctx context.Context, tr RunTransition) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
INSERT INTO assistant_run_transitions
    (id, run_id, from_status, to_status, event_type, actor_type, actor_id, reason_code, created_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		tr.ID, tr.RunID, nullableStr(tr.FromStatus), tr.ToStatus, tr.EventType,
		tr.ActorType, nullableStr(tr.ActorID), nullableStr(tr.ReasonCode), tr.CreatedAt,
	)
	if err != nil {
		return fmt.Errorf("insert run transition: %w", err)
	}
	return nil
}

type toolInsertRow struct {
	ID            string    `db:"id"`
	RunID         string    `db:"run_id"`
	ToolName      string    `db:"tool_name"`
	Status        string    `db:"status"`
	ArgumentsJSON []byte    `db:"arguments_json"`
	ArgsHash      string    `db:"args_hash"`
	ResultJSON    []byte    `db:"result_json"`
	DurationMs    *uint64   `db:"duration_ms"`
	CreatedAt     time.Time `db:"created_at"`
}

// InsertToolBatch 使用 sqlx.NamedExecContext 批量写入业务工具调用审计，禁止循环单插。
func (r *MySQLRepo) InsertToolBatch(ctx context.Context, items []ToolInvocation) error {
	if len(items) == 0 {
		return nil
	}
	rows := make([]toolInsertRow, 0, len(items))
	for _, it := range items {
		args := []byte(it.ArgumentsJSON)
		if len(args) == 0 {
			args = []byte("{}")
		}
		var res []byte
		if len(it.ResultJSON) > 0 {
			res = []byte(it.ResultJSON)
		}
		rows = append(rows, toolInsertRow{
			ID:            it.ID,
			RunID:         it.RunID,
			ToolName:      it.ToolName,
			Status:        it.Status,
			ArgumentsJSON: args,
			ArgsHash:      it.ArgsHash,
			ResultJSON:    res,
			DurationMs:    it.DurationMs,
			CreatedAt:     it.CreatedAt,
		})
	}
	_, err := sqlx.NamedExecContext(ctx, r.db.Conn(ctx), `
INSERT INTO assistant_tool_invocations
    (id, run_id, tool_name, status, arguments_json, args_hash, result_json, duration_ms, created_at)
VALUES
    (:id, :run_id, :tool_name, :status, :arguments_json, :args_hash, :result_json, :duration_ms, :created_at)`,
		rows,
	)
	if err != nil {
		return fmt.Errorf("batch insert tool invocations: %w", err)
	}
	return nil
}

func waitingKindPtr(wk *WaitingKind) any {
	if wk == nil {
		return nil
	}
	return string(*wk)
}
