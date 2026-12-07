// Package redisfake 提供线程安全的内存 Redis 替身，严格隔离在测试包中。
package redisfake

import (
	"context"
	"sync"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/redis"
)

var _ redis.Store = (*Fake)(nil)

type entry[T any] struct {
	val       T
	expiresAt time.Time
}

// Fake 模拟 6 类带 TTL 的 Redis 行为，支持注入时钟测试过期场景。
type Fake struct {
	mu           sync.Mutex
	clock        cognorautil.Clock
	wsTTL        time.Duration
	photoTTL     time.Duration
	dedupTTL     time.Duration
	convTTL      time.Duration
	userSpaceTTL time.Duration

	wsTickets  map[string]entry[redis.WSTicket]
	photoRefs  map[string]entry[redis.PhotoRef]
	dedups     map[string]entry[string]
	convCtxs   map[string]entry[redis.ConvCtx]
	userSpaces map[string]entry[redis.UserSpaceCache]
	rates      map[string]entry[int64]
}

// New 创建带默认 6 类 TTL 的内存 Redis 替身。
func New(clock cognorautil.Clock) *Fake {
	if clock == nil {
		clock = cognorautil.RealClock{}
	}
	return &Fake{
		clock:        clock,
		wsTTL:        60 * time.Second,
		photoTTL:     30 * time.Minute,
		dedupTTL:     60 * time.Second,
		convTTL:      45 * time.Minute,
		userSpaceTTL: 20 * time.Minute,
		wsTickets:    make(map[string]entry[redis.WSTicket]),
		photoRefs:    make(map[string]entry[redis.PhotoRef]),
		dedups:       make(map[string]entry[string]),
		convCtxs:     make(map[string]entry[redis.ConvCtx]),
		userSpaces:   make(map[string]entry[redis.UserSpaceCache]),
		rates:        make(map[string]entry[int64]),
	}
}

// Ping 恒成功。
func (f *Fake) Ping(context.Context) error { return nil }

// Close 恒成功。
func (f *Fake) Close() error { return nil }

func (f *Fake) expired(t time.Time) bool {
	return !f.clock.Now().Before(t)
}

// IssueWSTicket 写入一次性 WS 票据。
func (f *Fake) IssueWSTicket(_ context.Context, hash string, payload redis.WSTicket) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.wsTickets[hash] = entry[redis.WSTicket]{val: payload, expiresAt: f.clock.Now().Add(f.wsTTL)}
	return nil
}

// ConsumeWSTicket 原子读取并删除 WS 票据。
func (f *Fake) ConsumeWSTicket(_ context.Context, hash string) (redis.WSTicket, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	item, ok := f.wsTickets[hash]
	delete(f.wsTickets, hash)
	if !ok || f.expired(item.expiresAt) {
		return redis.WSTicket{}, apperr.ErrWSTicketInvalid
	}
	return item.val, nil
}

// SetPhotoRef 写入 30 分钟参考解。
func (f *Fake) SetPhotoRef(_ context.Context, sessionID string, ref redis.PhotoRef) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.photoRefs[sessionID] = entry[redis.PhotoRef]{val: ref, expiresAt: f.clock.Now().Add(f.photoTTL)}
	return nil
}

// GetPhotoRef 读取参考解，缺失或过期返回 4094。
func (f *Fake) GetPhotoRef(_ context.Context, sessionID string) (redis.PhotoRef, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	item, ok := f.photoRefs[sessionID]
	if !ok || f.expired(item.expiresAt) {
		delete(f.photoRefs, sessionID)
		return redis.PhotoRef{}, apperr.ErrPhotoRefExpired
	}
	return item.val, nil
}

// DelPhotoRef 删除参考解。
func (f *Fake) DelPhotoRef(_ context.Context, sessionID string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	delete(f.photoRefs, sessionID)
	return nil
}

// AcquireDedup 模拟 SET NX EX 防重抢占。
func (f *Fake) AcquireDedup(_ context.Context, userID, key, token string) (bool, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	k := userID + ":" + key
	if item, ok := f.dedups[k]; ok && !f.expired(item.expiresAt) {
		return false, nil
	}
	f.dedups[k] = entry[string]{val: token, expiresAt: f.clock.Now().Add(f.dedupTTL)}
	return true, nil
}

// ReleaseDedup 模拟 token 比对后原子释放防重键。
func (f *Fake) ReleaseDedup(_ context.Context, userID, key, token string) (bool, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	k := userID + ":" + key
	item, ok := f.dedups[k]
	if !ok || f.expired(item.expiresAt) || item.val != token {
		return false, nil
	}
	delete(f.dedups, k)
	return true, nil
}

// GetConvCtx 读取对话上下文缓存。
func (f *Fake) GetConvCtx(_ context.Context, convID string) (redis.ConvCtx, bool, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	item, ok := f.convCtxs[convID]
	if !ok || f.expired(item.expiresAt) {
		delete(f.convCtxs, convID)
		return redis.ConvCtx{}, false, nil
	}
	return item.val, true, nil
}

// SetConvCtx 写入对话上下文缓存。
func (f *Fake) SetConvCtx(_ context.Context, convID string, val redis.ConvCtx) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.convCtxs[convID] = entry[redis.ConvCtx]{val: val, expiresAt: f.clock.Now().Add(f.convTTL)}
	return nil
}

// DelConvCtx 失效对话上下文缓存。
func (f *Fake) DelConvCtx(_ context.Context, convID string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	delete(f.convCtxs, convID)
	return nil
}

// GetUserSpace 读取当前激活空间与人设缓存。
func (f *Fake) GetUserSpace(_ context.Context, userID string) (redis.UserSpaceCache, bool, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	item, ok := f.userSpaces[userID]
	if !ok || f.expired(item.expiresAt) {
		delete(f.userSpaces, userID)
		return redis.UserSpaceCache{}, false, nil
	}
	return item.val, true, nil
}

// SetUserSpace 写入当前激活空间与人设缓存。
func (f *Fake) SetUserSpace(_ context.Context, userID string, val redis.UserSpaceCache) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.userSpaces[userID] = entry[redis.UserSpaceCache]{
		val:       val,
		expiresAt: f.clock.Now().Add(f.userSpaceTTL),
	}
	return nil
}

// DelUserSpace 失效当前激活空间与人设缓存。
func (f *Fake) DelUserSpace(_ context.Context, userID string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	delete(f.userSpaces, userID)
	return nil
}

// AllowRate 模拟窗口限流计数。
func (f *Fake) AllowRate(
	_ context.Context,
	bucket redis.RateBucket,
	userID string,
	winName string,
	limit int,
	window time.Duration,
) (bool, int64, error) {
	if !bucket.Valid() {
		return false, 0, apperr.Invalid("invalid rate bucket")
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	k := string(bucket) + ":" + userID + ":" + winName
	item, ok := f.rates[k]
	if !ok || f.expired(item.expiresAt) {
		item = entry[int64]{val: 0, expiresAt: f.clock.Now().Add(window)}
	}
	item.val++
	f.rates[k] = item
	return item.val <= int64(limit), item.val, nil
}
