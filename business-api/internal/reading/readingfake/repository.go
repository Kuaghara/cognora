// Package readingfake 提供严格隔离的阅读模块内存替身，供单元测试使用。
package readingfake

import (
	"context"
	"sort"
	"sync"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/reading"
)

var (
	_ reading.Repository    = (*Store)(nil)
	_ reading.SpaceResolver = (*Store)(nil)
)

type entry struct {
	userID   string
	spaceID  string
	material reading.Material
	sections []reading.Section
	progress reading.Progress
}

// Store 模拟阅读资料、有序章节、进度与激活空间，严格校验跨用户与跨空间隔离。
type Store struct {
	mu           sync.Mutex
	clk          cognorautil.Clock
	activeSpaces map[string]string
	entries      map[string]*entry
	SyncCount    int
	SyncErr      error
}

// New 创建阅读模块内存替身。
func New(clk cognorautil.Clock) *Store {
	if clk == nil {
		clk = cognorautil.RealClock{}
	}
	return &Store{
		clk:          clk,
		activeSpaces: make(map[string]string),
		entries:      make(map[string]*entry),
	}
}

// SetActiveSpace 设置用户当前激活空间。
func (s *Store) SetActiveSpace(userID, spaceID string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.activeSpaces[userID] = spaceID
}

// SeedMaterial 写入一篇归属于指定用户与空间的物化资料及其章节。
func (s *Store) SeedMaterial(
	userID, spaceID string,
	mat reading.Material,
	secs []reading.Section,
	prog reading.Progress,
) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if prog.MaterialID == "" {
		prog.MaterialID = mat.PublicID
	}
	mat.ProgressPercent = prog.Percent
	s.entries[entryKey(userID, spaceID, mat.PublicID)] = &entry{
		userID:   userID,
		spaceID:  spaceID,
		material: mat,
		sections: append([]reading.Section(nil), secs...),
		progress: prog,
	}
}

// ResolveActiveSpace 返回用户当前激活空间。
func (s *Store) ResolveActiveSpace(_ context.Context, userID string) (string, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	spaceID, ok := s.activeSpaces[userID]
	if !ok || spaceID == "" {
		return "", reading.ErrNoActiveSpace
	}
	return spaceID, nil
}

// SyncCurated 记录同步次数，可注入错误验证失败路径。
func (s *Store) SyncCurated(_ context.Context, _, _ string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.SyncCount++
	return s.SyncErr
}

// ListPage 分页返回归属于 (userID, spaceID) 的资料列表。
func (s *Store) ListPage(
	_ context.Context,
	userID, spaceID string,
	page, size int,
) (cognorautil.Page[reading.Material], error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	p, sz, offset := cognorautil.NormalizePage(page, size, reading.MaxPageSize)

	var matched []reading.Material
	for _, e := range s.entries {
		if e.userID == userID && e.spaceID == spaceID {
			matched = append(matched, e.material)
		}
	}
	sort.Slice(matched, func(i, j int) bool {
		if !matched[i].UpdatedAt.Equal(matched[j].UpdatedAt) {
			return matched[i].UpdatedAt.After(matched[j].UpdatedAt)
		}
		return matched[i].PublicID > matched[j].PublicID
	})

	total := int64(len(matched))
	end := min(offset+sz, len(matched))
	var items []reading.Material
	if offset < len(matched) {
		items = append([]reading.Material(nil), matched[offset:end]...)
	} else {
		items = []reading.Material{}
	}
	return cognorautil.Page[reading.Material]{
		Items:   items,
		Page:    p,
		Size:    sz,
		Total:   total,
		HasNext: int64(end) < total,
	}, nil
}

// GetMaterial 返回单篇资料元数据。
func (s *Store) GetMaterial(_ context.Context, userID, spaceID, materialID string) (reading.Material, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	e, ok := s.entries[entryKey(userID, spaceID, materialID)]
	if !ok {
		return reading.Material{}, reading.ErrMaterialNotFound
	}
	return e.material, nil
}

// GetSections 返回资料元数据、有序章节与当前进度百分比。
func (s *Store) GetSections(
	_ context.Context,
	userID, spaceID, materialID string,
) (reading.Material, []reading.Section, float64, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	e, ok := s.entries[entryKey(userID, spaceID, materialID)]
	if !ok {
		return reading.Material{}, nil, 0, reading.ErrMaterialNotFound
	}
	return e.material, append([]reading.Section(nil), e.sections...), e.progress.Percent, nil
}

// GetProgress 返回指定资料的阅读进度。
func (s *Store) GetProgress(_ context.Context, userID, spaceID, materialID string) (reading.Progress, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	e, ok := s.entries[entryKey(userID, spaceID, materialID)]
	if !ok {
		return reading.Progress{}, reading.ErrMaterialNotFound
	}
	return e.progress, nil
}

// SaveProgress 更新指定资料的阅读进度检查点。
func (s *Store) SaveProgress(
	_ context.Context,
	userID, spaceID, materialID string,
	sec reading.Section,
	percent float64,
) (reading.Material, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	e, ok := s.entries[entryKey(userID, spaceID, materialID)]
	if !ok {
		return reading.Material{}, reading.ErrMaterialNotFound
	}
	e.progress = reading.Progress{
		MaterialID: materialID,
		SectionID:  sec.PublicID,
		Anchor:     sec.Anchor,
		Percent:    percent,
		UpdatedAt:  s.clk.Now().UTC(),
	}
	e.material.ProgressPercent = percent
	return e.material, nil
}

func entryKey(userID, spaceID, materialID string) string {
	return userID + "|" + spaceID + "|" + materialID
}
