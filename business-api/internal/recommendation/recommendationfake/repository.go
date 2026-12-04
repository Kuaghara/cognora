// Package recommendationfake 提供严格隔离的推荐模块内存替身，供单元测试使用。
package recommendationfake

import (
	"context"
	"sort"
	"sync"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/recommendation"
)

var (
	_ recommendation.Repository    = (*Store)(nil)
	_ recommendation.SpaceResolver = (*Store)(nil)
)

type storedItem struct {
	seq  uint64
	item recommendation.Item
}

// Store 模拟推荐题仓储与激活空间解析，完整还原排序、空间隔离与 50 条上限淘汰语义。
type Store struct {
	mu           sync.Mutex
	seq          uint64
	clk          cognorautil.Clock
	activeSpaces map[string]string
	ownedSpaces  map[string]map[string]bool
	items        []storedItem
	ListErr      error
	DeleteErr    error
	SaveErr      error
}

// New 创建推荐模块内存替身。
func New(clk cognorautil.Clock) *Store {
	if clk == nil {
		clk = cognorautil.RealClock{}
	}
	return &Store{
		clk:          clk,
		activeSpaces: make(map[string]string),
		ownedSpaces:  make(map[string]map[string]bool),
	}
}

// SetActiveSpace 为指定用户设置当前激活学习空间。
func (s *Store) SetActiveSpace(userID, spaceID string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.activeSpaces[userID] = spaceID
	if s.ownedSpaces[userID] == nil {
		s.ownedSpaces[userID] = make(map[string]bool)
	}
	s.ownedSpaces[userID][spaceID] = true
}

// AddOwnedSpace 注册用户拥有的非激活空间，便于测试跨空间访问。
func (s *Store) AddOwnedSpace(userID, spaceID string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.ownedSpaces[userID] == nil {
		s.ownedSpaces[userID] = make(map[string]bool)
	}
	s.ownedSpaces[userID][spaceID] = true
}

// ResolveActiveSpace 返回用户当前激活空间，未配置时返回 ErrNoActiveSpace。
func (s *Store) ResolveActiveSpace(_ context.Context, userID string) (string, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	spaceID, ok := s.activeSpaces[userID]
	if !ok || spaceID == "" {
		return "", recommendation.ErrNoActiveSpace
	}
	return spaceID, nil
}

// List 按 priority DESC, created_at DESC, id DESC 排序返回指定空间内的推荐题。
func (s *Store) List(
	_ context.Context,
	userID, spaceID string,
	limit int,
) ([]recommendation.Item, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.ListErr != nil {
		return nil, s.ListErr
	}
	if limit <= 0 || limit > recommendation.KeepPerSpace {
		limit = recommendation.KeepPerSpace
	}
	matched := s.matchLocked(userID, spaceID)
	sort.Slice(matched, func(i, j int) bool {
		a, b := matched[i], matched[j]
		if a.item.Priority != b.item.Priority {
			return a.item.Priority > b.item.Priority
		}
		if !a.item.CreatedAt.Equal(b.item.CreatedAt) {
			return a.item.CreatedAt.After(b.item.CreatedAt)
		}
		return a.seq > b.seq
	})
	if len(matched) > limit {
		matched = matched[:limit]
	}
	out := make([]recommendation.Item, 0, len(matched))
	for _, entry := range matched {
		out = append(out, cloneItem(entry.item))
	}
	return out, nil
}

// Delete 删除归属于指定用户与空间的推荐题。
func (s *Store) Delete(_ context.Context, userID, spaceID, publicID string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.DeleteErr != nil {
		return s.DeleteErr
	}
	for i, entry := range s.items {
		if entry.item.UserID == userID &&
			entry.item.SpaceID == spaceID &&
			entry.item.PublicID == publicID {
			s.items = append(s.items[:i], s.items[i+1:]...)
			return nil
		}
	}
	return recommendation.ErrNotFound
}

// SaveBatch 批量写入并按 priority ASC, created_at ASC, id ASC 淘汰超出 capLimit 的旧记录。
func (s *Store) SaveBatch(
	_ context.Context,
	userID, spaceID string,
	items []recommendation.Item,
	capLimit int,
) ([]recommendation.Item, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.SaveErr != nil {
		return nil, s.SaveErr
	}
	if !s.ownedSpaces[userID][spaceID] {
		return nil, recommendation.ErrNotFound
	}
	if capLimit <= 0 {
		capLimit = recommendation.KeepPerSpace
	}
	now := s.clk.Now().UTC()
	out := make([]recommendation.Item, 0, len(items))
	for _, it := range items {
		s.seq++
		cp := cloneItem(it)
		cp.UserID = userID
		cp.SpaceID = spaceID
		cp.CreatedAt = now
		s.items = append(s.items, storedItem{seq: s.seq, item: cp})
		out = append(out, cloneItem(cp))
	}
	s.evictLocked(userID, spaceID, capLimit)
	return out, nil
}

func (s *Store) matchLocked(userID, spaceID string) []storedItem {
	var matched []storedItem
	for _, entry := range s.items {
		if entry.item.UserID == userID && entry.item.SpaceID == spaceID {
			matched = append(matched, entry)
		}
	}
	return matched
}

func (s *Store) evictLocked(userID, spaceID string, capLimit int) {
	matched := s.matchLocked(userID, spaceID)
	if len(matched) <= capLimit {
		return
	}
	sort.Slice(matched, func(i, j int) bool {
		a, b := matched[i], matched[j]
		if a.item.Priority != b.item.Priority {
			return a.item.Priority < b.item.Priority
		}
		if !a.item.CreatedAt.Equal(b.item.CreatedAt) {
			return a.item.CreatedAt.Before(b.item.CreatedAt)
		}
		return a.seq < b.seq
	})
	drop := make(map[uint64]bool, len(matched)-capLimit)
	for _, entry := range matched[:len(matched)-capLimit] {
		drop[entry.seq] = true
	}
	kept := s.items[:0]
	for _, entry := range s.items {
		if !drop[entry.seq] {
			kept = append(kept, entry)
		}
	}
	s.items = kept
}

func cloneItem(it recommendation.Item) recommendation.Item {
	cp := it
	cp.KnowledgeTags = append([]string(nil), it.KnowledgeTags...)
	if !it.CreatedAt.IsZero() {
		cp.CreatedAt = it.CreatedAt.UTC()
	} else {
		cp.CreatedAt = time.Time{}
	}
	return cp
}
