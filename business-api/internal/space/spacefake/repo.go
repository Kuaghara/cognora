// Package spacefake 提供线程安全的学习空间内存存储替身，仅用于单元测试。
package spacefake

import (
	"context"
	"encoding/json"
	"fmt"
	"sync"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/space"
)

var _ space.Repository = (*Repo)(nil)

type spaceKey struct {
	userID  uint64
	spaceID uint64
}

type featureKey struct {
	userID  uint64
	spaceID uint64
	code    string
}

type workspaceRec struct {
	features  []string
	updatedAt time.Time
}

// Repo 模拟学习空间、人设、工作区配置、小功能数据与精选资料存储。
type Repo struct {
	mu           sync.Mutex
	nextID       uint64
	spaces       map[uint64]space.Space
	personas     map[spaceKey]space.AssistantPersona
	workspaces   map[spaceKey]workspaceRec
	features     map[featureKey]space.FeatureData
	curated      map[uint64][]space.CuratedItem
	CreateErr    error
	SetActiveErr error
}

// New 创建空学习空间内存存储替身。
func New() *Repo {
	return &Repo{
		nextID:     1,
		spaces:     make(map[uint64]space.Space),
		personas:   make(map[spaceKey]space.AssistantPersona),
		workspaces: make(map[spaceKey]workspaceRec),
		features:   make(map[featureKey]space.FeatureData),
		curated:    make(map[uint64][]space.CuratedItem),
	}
}

// SeedCurated 为测试注入指定空间的精选资料。
func (r *Repo) SeedCurated(spaceID uint64, items []space.CuratedItem) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.curated[spaceID] = append([]space.CuratedItem(nil), items...)
}

// ListByUser 返回用户全部未删除空间。
func (r *Repo) ListByUser(_ context.Context, userID uint64) ([]space.Space, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	out := make([]space.Space, 0)
	for _, sp := range r.spaces {
		if sp.UserID == userID && !sp.IsDeleted {
			out = append(out, sp)
		}
	}
	return out, nil
}

// FindActive 返回用户当前激活空间。
func (r *Repo) FindActive(_ context.Context, userID uint64) (space.Space, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	for _, sp := range r.spaces {
		if sp.UserID == userID && !sp.IsDeleted && sp.IsActive {
			return sp, nil
		}
	}
	return space.Space{}, apperr.ErrNotFound
}

// FindByPublicID 按归属用户与 publicId 读取空间。
func (r *Repo) FindByPublicID(
	_ context.Context,
	userID uint64,
	publicID string,
	_ bool,
) (space.Space, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	for _, sp := range r.spaces {
		if sp.UserID == userID && sp.PublicID == publicID && !sp.IsDeleted {
			return sp, nil
		}
	}
	return space.Space{}, apperr.ErrNotFound
}

// DeactivateAll 取消用户全部激活空间。
func (r *Repo) DeactivateAll(_ context.Context, userID uint64, at time.Time) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	for id, sp := range r.spaces {
		if sp.UserID == userID && !sp.IsDeleted && sp.IsActive {
			sp.IsActive = false
			sp.UpdatedAt = at
			r.spaces[id] = sp
		}
	}
	return nil
}

// Create 插入新空间并校验单激活约束。
func (r *Repo) Create(_ context.Context, item space.Space) (space.Space, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.CreateErr != nil {
		return space.Space{}, r.CreateErr
	}
	if item.IsActive {
		for _, sp := range r.spaces {
			if sp.UserID == item.UserID && !sp.IsDeleted && sp.IsActive {
				return space.Space{}, apperr.ErrDuplicate
			}
		}
	}
	item.ID = r.nextID
	r.nextID++
	r.spaces[item.ID] = item
	return item, nil
}

// Update 更新空间字段。
func (r *Repo) Update(_ context.Context, item space.Space) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	cur, ok := r.spaces[item.ID]
	if !ok || cur.UserID != item.UserID || cur.IsDeleted {
		return apperr.ErrNotFound
	}
	r.spaces[item.ID] = item
	return nil
}

// SoftDelete 软删除并取消激活态。
func (r *Repo) SoftDelete(_ context.Context, userID, spaceID uint64, at time.Time) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	cur, ok := r.spaces[spaceID]
	if !ok || cur.UserID != userID || cur.IsDeleted {
		return apperr.ErrNotFound
	}
	cur.IsActive = false
	cur.IsDeleted = true
	cur.UpdatedAt = at
	r.spaces[spaceID] = cur
	return nil
}

// SetActive 激活指定空间并检查单激活唯一约束。
func (r *Repo) SetActive(_ context.Context, userID, spaceID uint64, at time.Time) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.SetActiveErr != nil {
		return r.SetActiveErr
	}
	for _, sp := range r.spaces {
		if sp.UserID == userID && !sp.IsDeleted && sp.IsActive && sp.ID != spaceID {
			return apperr.ErrDuplicate
		}
	}
	cur, ok := r.spaces[spaceID]
	if !ok || cur.UserID != userID || cur.IsDeleted {
		return apperr.ErrNotFound
	}
	cur.IsActive = true
	cur.UpdatedAt = at
	r.spaces[spaceID] = cur
	return nil
}

// GetPersona 读取助教人设。
func (r *Repo) GetPersona(_ context.Context, userID, spaceID uint64) (space.AssistantPersona, bool, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	p, ok := r.personas[spaceKey{userID: userID, spaceID: spaceID}]
	return p, ok, nil
}

// UpsertPersona 写入助教人设。
func (r *Repo) UpsertPersona(_ context.Context, item space.AssistantPersona) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.personas[spaceKey{userID: item.UserID, spaceID: item.SpaceID}] = item
	return nil
}

// GetWorkspace 读取工作区副功能配置。
func (r *Repo) GetWorkspace(_ context.Context, userID, spaceID uint64) ([]string, time.Time, bool, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	rec, ok := r.workspaces[spaceKey{userID: userID, spaceID: spaceID}]
	if !ok {
		return nil, time.Time{}, false, nil
	}
	return append([]string(nil), rec.features...), rec.updatedAt, true, nil
}

// UpsertWorkspace 写入工作区副功能配置。
func (r *Repo) UpsertWorkspace(_ context.Context, userID, spaceID uint64, features []string, at time.Time) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.workspaces[spaceKey{userID: userID, spaceID: spaceID}] = workspaceRec{
		features:  append([]string(nil), features...),
		updatedAt: at,
	}
	return nil
}

// GetFeatureData 读取小功能 JSON 槽数据。
func (r *Repo) GetFeatureData(_ context.Context, userID, spaceID uint64, code string) (space.FeatureData, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	item, ok := r.features[featureKey{userID: userID, spaceID: spaceID, code: code}]
	if !ok {
		return space.FeatureData{}, apperr.ErrNotFound
	}
	return item, nil
}

// CountFeatureData 统计空间下小功能数据数量。
func (r *Repo) CountFeatureData(_ context.Context, userID, spaceID uint64) (int, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	n := 0
	for k := range r.features {
		if k.userID == userID && k.spaceID == spaceID {
			n++
		}
	}
	return n, nil
}

// UpsertFeatureData 写入或更新小功能数据。
func (r *Repo) UpsertFeatureData(
	_ context.Context,
	userID, spaceID uint64,
	code string,
	payload json.RawMessage,
	at time.Time,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.features[featureKey{userID: userID, spaceID: spaceID, code: code}] = space.FeatureData{
		FeatureCode: code,
		Payload:     append(json.RawMessage(nil), payload...),
		UpdatedAt:   at,
	}
	return nil
}

// DeleteFeatureData 删除小功能数据。
func (r *Repo) DeleteFeatureData(_ context.Context, userID, spaceID uint64, code string) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	delete(r.features, featureKey{userID: userID, spaceID: spaceID, code: code})
	return nil
}

// ListCurated 查询空间精选资料。
func (r *Repo) ListCurated(_ context.Context, spaceID uint64, spacePublicID string) ([]space.CuratedItem, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	items := r.curated[spaceID]
	out := make([]space.CuratedItem, 0, len(items))
	for _, it := range items {
		it.SpacePublic = spacePublicID
		out = append(out, it)
	}
	return out, nil
}

// ListCuratedFallback 回退同用户同模板其他空间的精选资料。
func (r *Repo) ListCuratedFallback(
	_ context.Context,
	userID uint64,
	tpl, targetSpacePublicID string,
) ([]space.CuratedItem, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	out := make([]space.CuratedItem, 0)
	for _, sp := range r.spaces {
		if sp.UserID != userID || sp.IsDeleted || sp.TemplateType != tpl {
			continue
		}
		for _, it := range r.curated[sp.ID] {
			it.SpacePublic = targetSpacePublicID
			if it.ID == "" {
				it.ID = fmt.Sprintf("%d", sp.ID)
			}
			out = append(out, it)
		}
	}
	return out, nil
}
