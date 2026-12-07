// Package userfake 提供线程安全的内存用户存储替身，仅用于单元测试。
package userfake

import (
	"context"
	"sync"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/user"
)

var _ user.Repository = (*Repo)(nil)

// Repo 模拟单库 users 表主键与唯一索引约束。
type Repo struct {
	mu       sync.Mutex
	nextID   uint64
	byID     map[uint64]user.User
	byPublic map[string]uint64
	byName   map[string]uint64
}

// New 创建空内存用户存储替身。
func New() *Repo {
	return &Repo{
		nextID:   1,
		byID:     make(map[uint64]user.User),
		byPublic: make(map[string]uint64),
		byName:   make(map[string]uint64),
	}
}

// Create 插入用户并校验用户名与 publicId 唯一性。
func (r *Repo) Create(_ context.Context, account user.User) (user.User, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if _, dup := r.byName[account.Username]; dup {
		return user.User{}, apperr.ErrDuplicate
	}
	if _, dup := r.byPublic[account.PublicID]; dup {
		return user.User{}, apperr.ErrDuplicate
	}
	account.ID = r.nextID
	r.nextID++
	if account.AvatarKey == "" {
		account.AvatarKey = user.DefaultAvatarKey
	}
	r.byID[account.ID] = account
	r.byPublic[account.PublicID] = account.ID
	r.byName[account.Username] = account.ID
	return account, nil
}

// FindByID 按主键读取用户。
func (r *Repo) FindByID(_ context.Context, id uint64) (user.User, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	u, ok := r.byID[id]
	if !ok || u.IsDeleted {
		return user.User{}, apperr.ErrNotFound
	}
	return u, nil
}

// FindByPublicID 按对外 publicId 读取用户。
func (r *Repo) FindByPublicID(_ context.Context, publicID string) (user.User, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	id, ok := r.byPublic[publicID]
	if !ok {
		return user.User{}, apperr.ErrNotFound
	}
	u := r.byID[id]
	if u.IsDeleted {
		return user.User{}, apperr.ErrNotFound
	}
	return u, nil
}

// FindByUsername 按规范化用户名读取用户。
func (r *Repo) FindByUsername(_ context.Context, username string) (user.User, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	id, ok := r.byName[username]
	if !ok {
		return user.User{}, apperr.ErrNotFound
	}
	u := r.byID[id]
	if u.IsDeleted {
		return user.User{}, apperr.ErrNotFound
	}
	return u, nil
}

// UpdateProfile 增量更新资料并校验用户名唯一性。
func (r *Repo) UpdateProfile(
	_ context.Context,
	id uint64,
	patch user.Patch,
	at time.Time,
) (user.User, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	u, ok := r.byID[id]
	if !ok || u.IsDeleted {
		return user.User{}, apperr.ErrNotFound
	}
	if patch.Username != nil && *patch.Username != u.Username {
		if owner, dup := r.byName[*patch.Username]; dup && owner != id {
			return user.User{}, apperr.ErrDuplicate
		}
		delete(r.byName, u.Username)
		u.Username = *patch.Username
		r.byName[u.Username] = id
	}
	if patch.DisplayName != nil {
		u.DisplayName = *patch.DisplayName
	}
	if patch.AvatarKey != nil {
		u.AvatarKey = *patch.AvatarKey
	}
	if patch.Grade != nil {
		u.Grade = *patch.Grade
	}
	u.UpdatedAt = at
	r.byID[id] = u
	return u, nil
}

// UpdatePassword 更新密码哈希。
func (r *Repo) UpdatePassword(_ context.Context, id uint64, hash string, at time.Time) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	u, ok := r.byID[id]
	if !ok || u.IsDeleted {
		return apperr.ErrNotFound
	}
	u.PasswordHash = hash
	u.UpdatedAt = at
	r.byID[id] = u
	return nil
}
