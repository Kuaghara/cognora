// Package wrongbookfake 提供线程安全的错题本内存仓储替身，仅用于单元测试。
package wrongbookfake

import (
	"context"
	"fmt"
	"sort"
	"sync"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/wrongbook"
)

var (
	_ wrongbook.Repository    = (*Repo)(nil)
	_ wrongbook.SpaceResolver = (*Repo)(nil)
)

// Repo 模拟 wrong_book、knowledge_tags 与激活空间解析的内存存储。
type Repo struct {
	mu           sync.Mutex
	activeSpaces map[string]string
	userNums     map[string]uint64
	nextUser     uint64
	nextEntry    uint64
	entries      map[string]wrongbook.Entry
	byUserItem   map[string]string
	tags         map[string]wrongbook.KnowledgeTag
}

// New 创建空内存错题本仓储替身。
func New() *Repo {
	return &Repo{
		activeSpaces: make(map[string]string),
		userNums:     make(map[string]uint64),
		entries:      make(map[string]wrongbook.Entry),
		byUserItem:   make(map[string]string),
		tags:         make(map[string]wrongbook.KnowledgeTag),
	}
}

// SetActiveSpace 设置用户当前激活学习空间。
func (r *Repo) SetActiveSpace(userID, spaceID string) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.activeSpaces[userID] = spaceID
}

// SetUserNumber 显式设定用户内部序号（用于测试 0012_0013 格式及 4098 越界）。
func (r *Repo) SetUserNumber(userID string, num uint64) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.userNums[userID] = num
}

// ResolveActiveSpace 返回用户当前激活空间。
func (r *Repo) ResolveActiveSpace(_ context.Context, userID string) (string, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	sp, ok := r.activeSpaces[userID]
	if !ok || sp == "" {
		return "", wrongbook.ErrNoActiveSpace
	}
	return sp, nil
}

// AddOrMerge 按 (user_id, item_id) 去重合并并累加 error_count 与 knowledge_tags.wrong_count。
func (r *Repo) AddOrMerge(
	_ context.Context,
	userID, spaceID string,
	item wrongbook.Entry,
) (wrongbook.Entry, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	uNum, ok := r.userNums[userID]
	if !ok {
		r.nextUser++
		uNum = r.nextUser
		r.userNums[userID] = uNum
	}
	if uNum > 9999 {
		return wrongbook.Entry{}, wrongbook.ErrPublicIDRange
	}
	now := time.Now().UTC()
	itemKey := userID + ":" + item.ItemID
	if pubID, exists := r.byUserItem[itemKey]; exists {
		cur := r.entries[pubID]
		cur.SpaceID = spaceID
		cur.KnowledgeTag = item.KnowledgeTag
		cur.Source = item.Source
		cur.SourceRecordID = item.SourceRecordID
		cur.QuestionText = item.QuestionText
		cur.WrongAnswer = item.WrongAnswer
		cur.CorrectAnswer = item.CorrectAnswer
		cur.Note = item.Note
		cur.Priority = item.Priority
		cur.ErrorCount++
		cur.IsDeleted = false
		cur.UpdatedAt = now
		r.entries[pubID] = cur
		r.incTagLocked(userID, item.KnowledgeTag, now)
		return cur, nil
	}
	r.nextEntry++
	if r.nextEntry > 9999 {
		return wrongbook.Entry{}, wrongbook.ErrPublicIDRange
	}
	pubID := fmt.Sprintf("%04d_%04d", uNum, r.nextEntry)
	item.PublicID = pubID
	item.UserID = userID
	item.SpaceID = spaceID
	item.ErrorCount = 1
	item.IsDeleted = false
	item.CreatedAt = now
	item.UpdatedAt = now
	r.entries[pubID] = item
	r.byUserItem[itemKey] = pubID
	r.incTagLocked(userID, item.KnowledgeTag, now)
	return item, nil
}

func (r *Repo) incTagLocked(userID, tag string, now time.Time) {
	k := userID + ":" + tag
	cur, ok := r.tags[k]
	if !ok {
		cur = wrongbook.KnowledgeTag{
			UserID:       userID,
			KnowledgeTag: tag,
			MasteryLevel: 1,
		}
	}
	cur.WrongCount++
	cur.UpdatedAt = now
	r.tags[k] = cur
}

// List 按空间与知识点分页查询未删除错题。
func (r *Repo) List(
	_ context.Context,
	userID, spaceID string,
	tag string,
	sortBy wrongbook.SortBy,
	limit, offset int,
) ([]wrongbook.Entry, int64, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	var all []wrongbook.Entry
	for _, e := range r.entries {
		if e.IsDeleted || e.UserID != userID || e.SpaceID != spaceID {
			continue
		}
		if tag != "" && e.KnowledgeTag != tag {
			continue
		}
		all = append(all, e)
	}
	sort.Slice(all, func(i, j int) bool {
		if sortBy != wrongbook.SortRecent && all[i].Priority != all[j].Priority {
			return all[i].Priority > all[j].Priority
		}
		if !all[i].UpdatedAt.Equal(all[j].UpdatedAt) {
			return all[i].UpdatedAt.After(all[j].UpdatedAt)
		}
		return all[i].PublicID > all[j].PublicID
	})
	total := int64(len(all))
	if offset >= len(all) {
		return []wrongbook.Entry{}, total, nil
	}
	end := min(offset+limit, len(all))
	return all[offset:end], total, nil
}

// Get 查询当前用户与空间下的单条错题。
func (r *Repo) Get(_ context.Context, userID, spaceID, publicID string) (wrongbook.Entry, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	e, ok := r.entries[publicID]
	if !ok || e.IsDeleted || e.UserID != userID || e.SpaceID != spaceID {
		return wrongbook.Entry{}, wrongbook.ErrNotFound
	}
	return e, nil
}

// Update 更新错题标签、优先级与备注。
func (r *Repo) Update(
	_ context.Context,
	userID, spaceID string,
	item wrongbook.Entry,
) (wrongbook.Entry, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	cur, ok := r.entries[item.PublicID]
	if !ok || cur.IsDeleted || cur.UserID != userID || cur.SpaceID != spaceID {
		return wrongbook.Entry{}, wrongbook.ErrNotFound
	}
	cur.KnowledgeTag = item.KnowledgeTag
	cur.Priority = item.Priority
	cur.Note = item.Note
	cur.UpdatedAt = time.Now().UTC()
	r.entries[cur.PublicID] = cur
	return cur, nil
}

// SoftDelete 软删除指定错题。
func (r *Repo) SoftDelete(
	_ context.Context,
	userID, spaceID, publicID string,
	_ time.Time,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	cur, ok := r.entries[publicID]
	if !ok || cur.IsDeleted || cur.UserID != userID || cur.SpaceID != spaceID {
		return wrongbook.ErrNotFound
	}
	cur.IsDeleted = true
	r.entries[publicID] = cur
	return nil
}

// CorrectBySource 按 source_record_id 更新错题题干。
func (r *Repo) CorrectBySource(
	_ context.Context,
	userID, spaceID, sourceID, corrected string,
) (bool, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	updated := false
	for k, e := range r.entries {
		if !e.IsDeleted && e.UserID == userID && e.SpaceID == spaceID && e.SourceRecordID == sourceID {
			e.QuestionText = corrected
			e.UpdatedAt = time.Now().UTC()
			r.entries[k] = e
			updated = true
		}
	}
	return updated, nil
}

// ListTags 返回用户全部知识点统计。
func (r *Repo) ListTags(_ context.Context, userID string, limit int) ([]wrongbook.KnowledgeTag, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	var out []wrongbook.KnowledgeTag
	for _, t := range r.tags {
		if t.UserID == userID {
			out = append(out, t)
		}
	}
	sort.Slice(out, func(i, j int) bool {
		if !out[i].UpdatedAt.Equal(out[j].UpdatedAt) {
			return out[i].UpdatedAt.After(out[j].UpdatedAt)
		}
		return out[i].KnowledgeTag < out[j].KnowledgeTag
	})
	if len(out) > limit {
		out = out[:limit]
	}
	return out, nil
}
