// Package authfake 提供线程安全的刷新令牌内存存储替身，仅用于单元测试。
package authfake

import (
	"context"
	"sync"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/auth"
)

var _ auth.Repository = (*Repo)(nil)

// Repo 模拟 refresh_tokens 表行锁轮换与家族撤销行为。
type Repo struct {
	mu     sync.Mutex
	nextID uint64
	byID   map[uint64]auth.RefreshToken
	byHash map[string]uint64
}

// New 创建空内存刷新令牌存储替身。
func New() *Repo {
	return &Repo{
		nextID: 1,
		byID:   make(map[uint64]auth.RefreshToken),
		byHash: make(map[string]uint64),
	}
}

// CreateToken 插入刷新令牌并校验 token_hash 唯一性。
func (r *Repo) CreateToken(_ context.Context, tok auth.RefreshToken) (auth.RefreshToken, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if _, dup := r.byHash[tok.TokenHash]; dup {
		return auth.RefreshToken{}, apperr.ErrDuplicate
	}
	tok.ID = r.nextID
	r.nextID++
	r.byID[tok.ID] = tok
	r.byHash[tok.TokenHash] = tok.ID
	return tok, nil
}

// LockTokenByHash 按 token_hash 读取刷新令牌。
func (r *Repo) LockTokenByHash(_ context.Context, hash string) (auth.RefreshToken, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	id, ok := r.byHash[hash]
	if !ok {
		return auth.RefreshToken{}, apperr.ErrNotFound
	}
	return r.byID[id], nil
}

// MarkRotated 标记旧令牌已轮换到新令牌。
func (r *Repo) MarkRotated(_ context.Context, oldID, newID uint64, at time.Time) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	cur, ok := r.byID[oldID]
	if !ok {
		return apperr.ErrNotFound
	}
	cur.RotatedTo = &newID
	cur.LastUsedAt = &at
	cur.RevokedAt = &at
	r.byID[oldID] = cur
	return nil
}

// RevokeFamily 撤销同一家族的全部未撤销令牌。
func (r *Repo) RevokeFamily(_ context.Context, familyID string, at time.Time) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	for id, tok := range r.byID {
		if tok.FamilyID == familyID && tok.RevokedAt == nil {
			t := at
			tok.RevokedAt = &t
			r.byID[id] = tok
		}
	}
	return nil
}

// RevokeAllTokens 撤销用户全部未撤销令牌。
func (r *Repo) RevokeAllTokens(_ context.Context, userID uint64, at time.Time) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	for id, tok := range r.byID {
		if tok.UserID == userID && tok.RevokedAt == nil {
			t := at
			tok.RevokedAt = &t
			r.byID[id] = tok
		}
	}
	return nil
}

// ActiveCount 返回指定用户当前仍未撤销的令牌数，供测试断言。
func (r *Repo) ActiveCount(userID uint64) int {
	r.mu.Lock()
	defer r.mu.Unlock()
	n := 0
	for _, tok := range r.byID {
		if tok.UserID == userID && tok.RevokedAt == nil {
			n++
		}
	}
	return n
}
