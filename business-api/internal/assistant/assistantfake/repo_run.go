package assistantfake

import (
	"context"
	"sort"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/assistant"
)

// InsertMessage 写入单条消息，支持错误注入模拟落库失败。
func (r *Repo) InsertMessage(_ context.Context, msg assistant.Message) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if msg.Role == "assistant" && r.FailAssistantMsgErr != nil {
		return r.FailAssistantMsgErr
	}
	r.msgs[msg.ID] = msg
	return nil
}

// ListMessages 按 (created_at DESC, id DESC) 游标分页读取历史消息。
func (r *Repo) ListMessages(
	_ context.Context,
	userID uint64,
	convID string,
	before *assistant.CursorKey,
	limit int,
) ([]assistant.Message, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	out := make([]assistant.Message, 0)
	for _, m := range r.msgs {
		if m.UserID != userID || m.ConversationID != convID {
			continue
		}
		if before != nil && !beforeCursor(m.CreatedAt.UTC(), m.ID, before) {
			continue
		}
		out = append(out, m)
	}
	sort.Slice(out, func(i, j int) bool {
		if !out[i].CreatedAt.Equal(out[j].CreatedAt) {
			return out[i].CreatedAt.After(out[j].CreatedAt)
		}
		return out[i].ID > out[j].ID
	})
	if len(out) > limit {
		out = out[:limit]
	}
	return out, nil
}

// ListRecentMsgs 按时间正序返回最近 N 条消息。
func (r *Repo) ListRecentMsgs(
	ctx context.Context,
	userID uint64,
	convID string,
	limit int,
) ([]assistant.Message, error) {
	msgs, err := r.ListMessages(ctx, userID, convID, nil, limit)
	if err != nil {
		return nil, err
	}
	for i, j := 0, len(msgs)-1; i < j; i, j = i+1, j-1 {
		msgs[i], msgs[j] = msgs[j], msgs[i]
	}
	return msgs, nil
}

// FindRunReply 查找指定 Run 的最新助手回复消息。
func (r *Repo) FindRunReply(_ context.Context, userID uint64, runID string) (assistant.Message, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	var (
		best  assistant.Message
		found bool
	)
	for _, m := range r.msgs {
		if m.UserID != userID || m.Role != "assistant" || m.RunID == nil || *m.RunID != runID {
			continue
		}
		if !found || m.CreatedAt.After(best.CreatedAt) || (m.CreatedAt.Equal(best.CreatedAt) && m.ID > best.ID) {
			best = m
			found = true
		}
	}
	if !found {
		return assistant.Message{}, apperr.ErrNotFound
	}
	return best, nil
}

// CreateRun 插入新 Run 并检查 origin_request_id 与 (conversation_id, client_message_id) 唯一约束。
func (r *Repo) CreateRun(_ context.Context, run assistant.Run) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	for _, existing := range r.runs {
		if existing.OriginRequestID == run.OriginRequestID {
			return apperr.ErrDuplicate
		}
		if run.ClientMessageID != nil && existing.ClientMessageID != nil &&
			existing.ConversationID == run.ConversationID && *existing.ClientMessageID == *run.ClientMessageID {
			return apperr.ErrDuplicate
		}
	}
	r.runs[run.ID] = run
	return nil
}

// GetRun 按用户与 runID 读取 Run。
func (r *Repo) GetRun(_ context.Context, userID uint64, runID string) (assistant.Run, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	run, ok := r.runs[runID]
	if !ok || run.UserID != userID {
		return assistant.Run{}, apperr.ErrNotFound
	}
	return run, nil
}

// LockRunForUpdate 模拟行锁读取 Run。
func (r *Repo) LockRunForUpdate(ctx context.Context, userID uint64, runID string) (assistant.Run, error) {
	return r.GetRun(ctx, userID, runID)
}

// FindByClientMsg 按 (conversation_id, client_message_id) 查找幂等 Run。
func (r *Repo) FindByClientMsg(_ context.Context, convID, clientMsgID string) (assistant.Run, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	for _, run := range r.runs {
		if run.ConversationID == convID && run.ClientMessageID != nil && *run.ClientMessageID == clientMsgID {
			return run, nil
		}
	}
	return assistant.Run{}, apperr.ErrNotFound
}

// FindByOriginReq 按 origin_request_id 查找幂等 Run。
func (r *Repo) FindByOriginReq(_ context.Context, originReqID string) (assistant.Run, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	for _, run := range r.runs {
		if run.OriginRequestID == originReqID {
			return run, nil
		}
	}
	return assistant.Run{}, apperr.ErrNotFound
}

// UpdateRun 更新 Run 状态与指标。
func (r *Repo) UpdateRun(_ context.Context, run assistant.Run) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.FailNextUpdateRunErr != nil {
		err := r.FailNextUpdateRunErr
		r.FailNextUpdateRunErr = nil
		return err
	}
	if r.FailUpdateRunErr != nil {
		return r.FailUpdateRunErr
	}
	cur, ok := r.runs[run.ID]
	if !ok || cur.UserID != run.UserID {
		return apperr.ErrNotFound
	}
	r.runs[run.ID] = run
	return nil
}

// MarkRunningInterrupted 将所有 RUNNING 状态 Run 置为 INTERRUPTED 并清空会话 active_run_id。
func (r *Repo) MarkRunningInterrupted(_ context.Context, at time.Time) (int64, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	var n int64
	for id, run := range r.runs {
		if run.Status != assistant.RunRunning {
			continue
		}
		run.Status = assistant.RunInterrupted
		run.TerminalCode = "SERVER_SHUTDOWN"
		run.UpdatedAt = at
		run.FinishedAt = &at
		r.runs[id] = run
		if conv, ok := r.convs[run.ConversationID]; ok && conv.ActiveRunID != nil && *conv.ActiveRunID == id {
			conv.ActiveRunID = nil
			conv.UpdatedAt = at
			r.convs[run.ConversationID] = conv
		}
		n++
	}
	return n, nil
}

// InsertRunTurn 记录 Run 回合。
func (r *Repo) InsertRunTurn(_ context.Context, turn assistant.RunTurn) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.turns[turn.ID] = turn
	return nil
}

// FinishRunTurn 更新回合终态。
func (r *Repo) FinishRunTurn(_ context.Context, turnID, status string, stateAfter *uint64, at time.Time) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if t, ok := r.turns[turnID]; ok {
		t.Status = status
		t.StateVersionAfter = stateAfter
		t.FinishedAt = &at
		r.turns[turnID] = t
	}
	return nil
}

// InsertTransition 追加状态迁移记录。
func (r *Repo) InsertTransition(_ context.Context, tr assistant.RunTransition) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.transitions = append(r.transitions, tr)
	return nil
}

// InsertToolBatch 批量写入工具调用审计。
func (r *Repo) InsertToolBatch(_ context.Context, items []assistant.ToolInvocation) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.tools = append(r.tools, items...)
	return nil
}

// InsertPending 写入待审批动作。
func (r *Repo) InsertPending(_ context.Context, item assistant.PendingAction) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	key := pendingKey{runID: item.RunID, seqNo: item.SequenceNo}
	if _, dup := r.pending[key]; dup {
		return apperr.ErrDuplicate
	}
	r.pending[key] = item
	return nil
}

// LockPendingAction 锁定单条待审批动作。
func (r *Repo) LockPendingAction(_ context.Context, runID string, seqNo uint32) (assistant.PendingAction, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	item, ok := r.pending[pendingKey{runID: runID, seqNo: seqNo}]
	if !ok {
		return assistant.PendingAction{}, apperr.ErrNotFound
	}
	return item, nil
}

// GetLatestPending 查询 Run 下最大序号的待审批动作。
func (r *Repo) GetLatestPending(_ context.Context, runID string) (assistant.PendingAction, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	var (
		best  assistant.PendingAction
		found bool
	)
	for k, v := range r.pending {
		if k.runID != runID {
			continue
		}
		if !found || v.SequenceNo > best.SequenceNo {
			best = v
			found = true
		}
	}
	if !found {
		return assistant.PendingAction{}, apperr.ErrNotFound
	}
	return best, nil
}

// NextPendingSeq 返回 Run 下一个单调审批序号。
func (r *Repo) NextPendingSeq(_ context.Context, runID string) (uint32, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	var maxSeq uint32
	for k := range r.pending {
		if k.runID == runID && k.seqNo > maxSeq {
			maxSeq = k.seqNo
		}
	}
	return maxSeq + 1, nil
}

// UpdatePendingStatus 更新单条待审批动作状态。
func (r *Repo) UpdatePendingStatus(
	_ context.Context,
	runID string,
	seqNo uint32,
	status assistant.PendingStatus,
	at time.Time,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.FailUpdatePendErr != nil {
		return r.FailUpdatePendErr
	}
	key := pendingKey{runID: runID, seqNo: seqNo}
	item, ok := r.pending[key]
	if !ok {
		return apperr.ErrNotFound
	}
	item.Status = status
	item.DecidedAt = &at
	r.pending[key] = item
	return nil
}

// ExpireRunPending 将 Run 下所有 PENDING 审批标记为 EXPIRED。
func (r *Repo) ExpireRunPending(_ context.Context, runID string, at time.Time) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	for k, v := range r.pending {
		if k.runID == runID && v.Status == assistant.PendingWait {
			v.Status = assistant.PendingExpired
			v.DecidedAt = &at
			r.pending[k] = v
		}
	}
	return nil
}

// ListMemories 列出空间助教记忆。
func (r *Repo) ListMemories(
	_ context.Context,
	userID, spaceID uint64,
	memType string,
	limit int,
) ([]assistant.MemoryEntry, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	out := make([]assistant.MemoryEntry, 0)
	for _, m := range r.memories {
		if m.UserID != userID || m.SpaceID != spaceID {
			continue
		}
		if memType != "" && m.MemoryType != memType {
			continue
		}
		out = append(out, m)
	}
	sort.Slice(out, func(i, j int) bool {
		if !out[i].UpdatedAt.Equal(out[j].UpdatedAt) {
			return out[i].UpdatedAt.After(out[j].UpdatedAt)
		}
		return out[i].ID > out[j].ID
	})
	if len(out) > limit {
		out = out[:limit]
	}
	return out, nil
}

// UpsertMemory 写入或更新结构化助教记忆，严禁跨用户/跨空间覆盖已有记录。
func (r *Repo) UpsertMemory(_ context.Context, item assistant.MemoryEntry) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if existing, ok := r.memories[item.ID]; ok {
		if existing.UserID != item.UserID || existing.SpaceID != item.SpaceID {
			return apperr.ErrNotFound
		}
	}
	r.memories[item.ID] = item
	return nil
}
