// Package recitefake 提供线程安全的背诵领域内存仓储替身，仅用于单元测试。
package recitefake

import (
	"context"
	"sort"
	"sync"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/recite"
)

var (
	_ recite.Repository    = (*Repo)(nil)
	_ recite.SpaceResolver = (*Repo)(nil)
)

type sessState struct {
	userID          string
	spaceID         string
	stored          recite.StoredSession
	finishStartedAt time.Time
}

// Repo 模拟背诵文章、检查会话、转写、结果与确认记录的持久化存储。
type Repo struct {
	mu           sync.Mutex
	activeSpaces map[string]string
	articles     map[string]recite.Article
	sessions     map[string]*sessState
	records      map[string]recite.Record
	byIdem       map[string]recite.Record
}

// New 创建空的内存背诵仓储替身。
func New() *Repo {
	return &Repo{
		activeSpaces: make(map[string]string),
		articles:     make(map[string]recite.Article),
		sessions:     make(map[string]*sessState),
		records:      make(map[string]recite.Record),
		byIdem:       make(map[string]recite.Record),
	}
}

// SetActiveSpace 设置用户当前激活学习空间。
func (r *Repo) SetActiveSpace(userID, spaceID string) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.activeSpaces[userID] = spaceID
}

// ResolveActiveSpace 返回用户当前激活学习空间。
func (r *Repo) ResolveActiveSpace(_ context.Context, userID string) (string, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	sp, ok := r.activeSpaces[userID]
	if !ok || sp == "" {
		return "", recite.ErrNoActiveSpace
	}
	return sp, nil
}

// ListArticles 分页返回当前激活空间未删除的背诵文章。
func (r *Repo) ListArticles(
	_ context.Context,
	userID, spaceID string,
	limit, offset int,
) ([]recite.Article, int64, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	var all []recite.Article
	for _, a := range r.articles {
		if a.UserID == userID && a.SpaceID == spaceID && !a.IsDeleted {
			all = append(all, a)
		}
	}
	sort.Slice(all, func(i, j int) bool {
		if !all[i].UpdatedAt.Equal(all[j].UpdatedAt) {
			return all[i].UpdatedAt.After(all[j].UpdatedAt)
		}
		return all[i].PublicID > all[j].PublicID
	})
	total := int64(len(all))
	if offset >= len(all) {
		return []recite.Article{}, total, nil
	}
	end := min(offset+limit, len(all))
	return all[offset:end], total, nil
}

// GetArticle 按用户与空间查询未删除文章。
func (r *Repo) GetArticle(_ context.Context, userID, spaceID, publicID string) (recite.Article, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	a, ok := r.articles[publicID]
	if !ok || a.IsDeleted || a.UserID != userID || a.SpaceID != spaceID {
		return recite.Article{}, recite.ErrNotFound
	}
	return a, nil
}

// CreateArticle 创建背诵文章。
func (r *Repo) CreateArticle(_ context.Context, art recite.Article) (recite.Article, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.articles[art.PublicID] = art
	return art, nil
}

// UpdateArticle 更新背诵文章。
func (r *Repo) UpdateArticle(_ context.Context, art recite.Article) (recite.Article, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	cur, ok := r.articles[art.PublicID]
	if !ok || cur.IsDeleted || cur.UserID != art.UserID || cur.SpaceID != art.SpaceID {
		return recite.Article{}, recite.ErrNotFound
	}
	cur.Title = art.Title
	cur.Content = art.Content
	cur.UpdatedAt = time.Now().UTC()
	r.articles[cur.PublicID] = cur
	return cur, nil
}

// SoftDeleteArticle 软删除背诵文章。
func (r *Repo) SoftDeleteArticle(
	_ context.Context,
	userID, spaceID, publicID string,
	_ time.Time,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	cur, ok := r.articles[publicID]
	if !ok || cur.IsDeleted || cur.UserID != userID || cur.SpaceID != spaceID {
		return recite.ErrNotFound
	}
	cur.IsDeleted = true
	r.articles[publicID] = cur
	return nil
}

// CreateSession 创建背诵检查会话。
func (r *Repo) CreateSession(
	_ context.Context,
	userID, spaceID string,
	sess recite.CheckSession,
) (recite.CheckSession, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	sess.Status = recite.StatusActive
	r.sessions[sess.SessionID] = &sessState{
		userID:  userID,
		spaceID: spaceID,
		stored:  recite.StoredSession{Session: sess},
	}
	return sess, nil
}

// GetSession 查询检查会话与关联转写/结果。
func (r *Repo) GetSession(
	_ context.Context,
	userID, spaceID, sessionID string,
) (recite.StoredSession, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	st, ok := r.sessions[sessionID]
	if !ok || st.userID != userID || st.spaceID != spaceID {
		return recite.StoredSession{}, recite.ErrNotFound
	}
	return cloneStored(st.stored), nil
}

// SaveTranscript 保存 ASR 转写结果。
func (r *Repo) SaveTranscript(
	_ context.Context,
	userID, spaceID, sessionID string,
	asr recite.ASRResult,
	now time.Time,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	st, ok := r.sessions[sessionID]
	if !ok || st.userID != userID || st.spaceID != spaceID {
		return recite.ErrNotFound
	}
	if st.stored.Session.Status != recite.StatusActive {
		return recite.ErrInvalidState
	}
	if !now.UTC().Before(st.stored.Session.ExpiresAt.UTC()) {
		st.stored.Session.Status = recite.StatusExpired
		return recite.ErrSessionExpired
	}
	copied := asr
	copied.LowConfidenceWords = append([]string(nil), asr.LowConfidenceWords...)
	st.stored.Transcript = &copied
	return nil
}

// ClaimFinish 原子切至 FINISHING 或返回已 FINISHED 缓存。
func (r *Repo) ClaimFinish(
	_ context.Context,
	userID, spaceID, sessionID string,
	now time.Time,
) (recite.StoredSession, bool, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	st, ok := r.sessions[sessionID]
	if !ok || st.userID != userID || st.spaceID != spaceID {
		return recite.StoredSession{}, false, recite.ErrNotFound
	}
	switch st.stored.Session.Status {
	case recite.StatusFinished:
		return cloneStored(st.stored), true, nil
	case recite.StatusFinishing:
		if now.UTC().Sub(st.finishStartedAt) < recite.FinishLeaseTTL {
			return recite.StoredSession{}, false, recite.ErrSessionConflict
		}
	case recite.StatusActive:
		if !now.UTC().Before(st.stored.Session.ExpiresAt.UTC()) {
			st.stored.Session.Status = recite.StatusExpired
			return recite.StoredSession{}, false, recite.ErrSessionExpired
		}
	default:
		return recite.StoredSession{}, false, recite.ErrInvalidState
	}
	if st.stored.Transcript == nil {
		return recite.StoredSession{}, false, recite.ErrInvalidASR
	}
	st.stored.Session.Status = recite.StatusFinishing
	st.finishStartedAt = now.UTC()
	return cloneStored(st.stored), false, nil
}

// SaveResult 保存待确认结果并将状态置为 FINISHED。
func (r *Repo) SaveResult(
	_ context.Context,
	userID, spaceID, sessionID string,
	res recite.CheckResult,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	st, ok := r.sessions[sessionID]
	if !ok || st.userID != userID || st.spaceID != spaceID {
		return recite.ErrNotFound
	}
	if st.stored.Session.Status != recite.StatusFinishing {
		return recite.ErrInvalidState
	}
	copied := res
	st.stored.Result = &copied
	st.stored.Session.Status = recite.StatusFinished
	return nil
}

// ReleaseFinish 回退 FINISHING 状态为 ACTIVE。
func (r *Repo) ReleaseFinish(_ context.Context, userID, spaceID, sessionID string) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	st, ok := r.sessions[sessionID]
	if ok && st.userID == userID && st.spaceID == spaceID && st.stored.Session.Status == recite.StatusFinishing {
		st.stored.Session.Status = recite.StatusActive
	}
	return nil
}

// ConfirmSession 校验幂等键、写入正式记录并将状态推进为 CONFIRMED。
func (r *Repo) ConfirmSession(
	_ context.Context,
	userID, spaceID string,
	rec recite.Record,
	now time.Time,
) (recite.Record, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	st, ok := r.sessions[rec.SessionID]
	if !ok || st.userID != userID || st.spaceID != spaceID {
		return recite.Record{}, recite.ErrNotFound
	}
	idemKey := userID + ":" + spaceID + ":" + rec.IdempotencyKeyHash
	if existing, found := r.byIdem[idemKey]; found {
		if existing.RequestHash != rec.RequestHash || existing.SessionID != rec.SessionID {
			return recite.Record{}, recite.ErrIdempotencyConflict
		}
		return existing, nil
	}
	if st.stored.Session.Status != recite.StatusFinished {
		return recite.Record{}, recite.ErrInvalidState
	}
	rec.CreatedAt = now.UTC()
	r.records[rec.PublicID] = rec
	r.byIdem[idemKey] = rec
	st.stored.Session.Status = recite.StatusConfirmed
	return rec, nil
}

// CancelSession 取消 ACTIVE 或 FINISHED 状态会话。
func (r *Repo) CancelSession(
	_ context.Context,
	userID, spaceID, sessionID string,
	_ time.Time,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	st, ok := r.sessions[sessionID]
	if !ok || st.userID != userID || st.spaceID != spaceID {
		return recite.ErrNotFound
	}
	if st.stored.Session.Status != recite.StatusActive && st.stored.Session.Status != recite.StatusFinished {
		return recite.ErrInvalidState
	}
	st.stored.Session.Status = recite.StatusCancelled
	return nil
}

func cloneStored(s recite.StoredSession) recite.StoredSession {
	if s.Transcript != nil {
		t := *s.Transcript
		t.LowConfidenceWords = append([]string(nil), t.LowConfidenceWords...)
		s.Transcript = &t
	}
	if s.Result != nil {
		r := *s.Result
		r.MissingWords = append([]string(nil), r.MissingWords...)
		r.WrongWords = append([]string(nil), r.WrongWords...)
		r.LowConfidenceWords = append([]string(nil), r.LowConfidenceWords...)
		s.Result = &r
	}
	return s
}
