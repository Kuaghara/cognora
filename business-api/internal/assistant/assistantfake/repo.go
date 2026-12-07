// Package assistantfake 提供线程安全的助学团内存存储替身，仅用于单元测试。
package assistantfake

import (
	"context"
	"sort"
	"sync"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/assistant"
)

var _ assistant.Repository = (*Repo)(nil)

type pendingKey struct {
	runID string
	seqNo uint32
}

// Repo 模拟助学团 8 张 MySQL 表并保留唯一键与错误注入开关。
type Repo struct {
	mu          sync.Mutex
	convs       map[string]assistant.Conversation
	runs        map[string]assistant.Run
	msgs        map[string]assistant.Message
	turns       map[string]assistant.RunTurn
	transitions []assistant.RunTransition
	tools       []assistant.ToolInvocation
	pending     map[pendingKey]assistant.PendingAction
	memories    map[string]assistant.MemoryEntry

	FailAssistantMsgErr  error
	FailUpdateRunErr     error
	FailNextUpdateRunErr error
	FailUpdatePendErr    error
}

// New 创建空助学团内存存储替身。
func New() *Repo {
	return &Repo{
		convs:    make(map[string]assistant.Conversation),
		runs:     make(map[string]assistant.Run),
		msgs:     make(map[string]assistant.Message),
		turns:    make(map[string]assistant.RunTurn),
		pending:  make(map[pendingKey]assistant.PendingAction),
		memories: make(map[string]assistant.MemoryEntry),
	}
}

// TableCounts 返回全部 8 张关联表的当前行数，用于断言 7 表级联硬删除。
func (r *Repo) TableCounts() map[string]int {
	r.mu.Lock()
	defer r.mu.Unlock()
	return map[string]int{
		"conversations": len(r.convs),
		"runs":          len(r.runs),
		"messages":      len(r.msgs),
		"turns":         len(r.turns),
		"transitions":   len(r.transitions),
		"tools":         len(r.tools),
		"pending":       len(r.pending),
		"memory":        len(r.memories),
	}
}

// Transitions 返回指定 Run 的状态迁移审计副本。
func (r *Repo) Transitions(runID string) []assistant.RunTransition {
	r.mu.Lock()
	defer r.mu.Unlock()
	out := make([]assistant.RunTransition, 0)
	for _, tr := range r.transitions {
		if tr.RunID == runID {
			out = append(out, tr)
		}
	}
	return out
}

// Tools 返回指定 Run 的工具调用审计副本。
func (r *Repo) Tools(runID string) []assistant.ToolInvocation {
	r.mu.Lock()
	defer r.mu.Unlock()
	out := make([]assistant.ToolInvocation, 0)
	for _, tl := range r.tools {
		if tl.RunID == runID {
			out = append(out, tl)
		}
	}
	return out
}

// SetPendingHash 用于单测篡改待审批载荷哈希以验证防篡改守卫。
func (r *Repo) SetPendingHash(runID string, seqNo uint32, hash string) {
	r.mu.Lock()
	defer r.mu.Unlock()
	key := pendingKey{runID: runID, seqNo: seqNo}
	if item, ok := r.pending[key]; ok {
		item.PayloadHash = hash
		r.pending[key] = item
	}
}

// CreateConv 插入新会话。
func (r *Repo) CreateConv(_ context.Context, conv assistant.Conversation) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if _, exists := r.convs[conv.ID]; exists {
		return apperr.ErrDuplicate
	}
	r.convs[conv.ID] = conv
	return nil
}

// GetConv 查询归属用户与空间的活跃会话。
func (r *Repo) GetConv(_ context.Context, userID, spaceID uint64, convID string) (assistant.Conversation, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	c, ok := r.convs[convID]
	if !ok || c.UserID != userID || c.SpaceID != spaceID || c.LifecycleStatus != assistant.LifecycleActive {
		return assistant.Conversation{}, apperr.ErrNotFound
	}
	return c, nil
}

// LockConvForUpdate 模拟 FOR UPDATE 锁定会话。
func (r *Repo) LockConvForUpdate(
	ctx context.Context,
	userID, spaceID uint64,
	convID string,
) (assistant.Conversation, error) {
	return r.GetConv(ctx, userID, spaceID, convID)
}

// ListConvs 按最近活跃时间倒序游标分页列出空间会话。
func (r *Repo) ListConvs(
	_ context.Context,
	userID, spaceID uint64,
	cur *assistant.CursorKey,
	limit int,
) ([]assistant.Conversation, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	out := make([]assistant.Conversation, 0)
	for _, c := range r.convs {
		if c.UserID != userID || c.SpaceID != spaceID || c.LifecycleStatus != assistant.LifecycleActive {
			continue
		}
		at := convSortTime(c)
		if cur != nil && !beforeCursor(at, c.ID, cur) {
			continue
		}
		out = append(out, c)
	}
	sort.Slice(out, func(i, j int) bool {
		ti, tj := convSortTime(out[i]), convSortTime(out[j])
		if !ti.Equal(tj) {
			return ti.After(tj)
		}
		return out[i].ID > out[j].ID
	})
	if len(out) > limit {
		out = out[:limit]
	}
	return out, nil
}

// RenameConv 更新会话标题。
func (r *Repo) RenameConv(_ context.Context, userID, spaceID uint64, convID, title string, at time.Time) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	c, ok := r.convs[convID]
	if !ok || c.UserID != userID || c.SpaceID != spaceID || c.LifecycleStatus != assistant.LifecycleActive {
		return apperr.ErrNotFound
	}
	c.Title = title
	c.UpdatedAt = at
	r.convs[convID] = c
	return nil
}

// UpdateConvRun 更新活跃 Run 指针与最后消息时间。
func (r *Repo) UpdateConvRun(
	_ context.Context,
	convID string,
	activeRunID, lastRunID *string,
	lastMsgAt *time.Time,
	title *string,
	at time.Time,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	c, ok := r.convs[convID]
	if !ok {
		return apperr.ErrNotFound
	}
	if activeRunID != nil {
		for id, other := range r.convs {
			if id != convID && other.ActiveRunID != nil && *other.ActiveRunID == *activeRunID {
				return apperr.ErrDuplicate
			}
		}
		v := *activeRunID
		c.ActiveRunID = &v
	} else {
		c.ActiveRunID = nil
	}
	if lastRunID != nil {
		v := *lastRunID
		c.LastRunID = &v
	}
	if lastMsgAt != nil {
		v := *lastMsgAt
		c.LastMessageAt = &v
	}
	if title != nil {
		c.Title = *title
	}
	c.UpdatedAt = at
	r.convs[convID] = c
	return nil
}

// ClearActiveRun 清空匹配的 active_run_id 并可选更新标题。
func (r *Repo) ClearActiveRun(
	_ context.Context,
	convID, runID string,
	lastMsgAt *time.Time,
	title *string,
	at time.Time,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	c, ok := r.convs[convID]
	if !ok {
		return nil
	}
	if c.ActiveRunID != nil && *c.ActiveRunID == runID {
		c.ActiveRunID = nil
	}
	if lastMsgAt != nil {
		v := *lastMsgAt
		c.LastMessageAt = &v
	}
	if title != nil {
		c.Title = *title
	}
	c.UpdatedAt = at
	r.convs[convID] = c
	return nil
}

// HardDeleteConv 级联清理会话及全部 7 张助手关联表记录。
func (r *Repo) HardDeleteConv(_ context.Context, userID, spaceID uint64, convID string) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	c, ok := r.convs[convID]
	if !ok || c.UserID != userID || c.SpaceID != spaceID {
		return apperr.ErrNotFound
	}
	runIDs := make(map[string]struct{})
	for id, run := range r.runs {
		if run.ConversationID == convID {
			runIDs[id] = struct{}{}
			delete(r.runs, id)
		}
	}
	for id, m := range r.msgs {
		if m.ConversationID == convID {
			delete(r.msgs, id)
		}
	}
	for id, tn := range r.turns {
		if _, match := runIDs[tn.RunID]; match {
			delete(r.turns, id)
		}
	}
	keptTr := r.transitions[:0]
	for _, tr := range r.transitions {
		if _, match := runIDs[tr.RunID]; !match {
			keptTr = append(keptTr, tr)
		}
	}
	r.transitions = keptTr

	keptTools := r.tools[:0]
	for _, tl := range r.tools {
		if _, match := runIDs[tl.RunID]; !match {
			keptTools = append(keptTools, tl)
		}
	}
	r.tools = keptTools

	for k := range r.pending {
		if _, match := runIDs[k.runID]; match {
			delete(r.pending, k)
		}
	}
	for id, mem := range r.memories {
		if mem.SourceConversationID != nil && *mem.SourceConversationID == convID {
			delete(r.memories, id)
		}
	}
	delete(r.convs, convID)
	return nil
}

func convSortTime(c assistant.Conversation) time.Time {
	if c.LastMessageAt != nil {
		return c.LastMessageAt.UTC()
	}
	return c.CreatedAt.UTC()
}

func beforeCursor(at time.Time, id string, cur *assistant.CursorKey) bool {
	if at.Before(cur.At) {
		return true
	}
	return at.Equal(cur.At) && id < cur.ID
}
