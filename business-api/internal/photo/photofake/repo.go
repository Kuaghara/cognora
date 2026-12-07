// Package photofake 提供线程安全的拍照领域内存仓储替身，仅用于单元测试。
package photofake

import (
	"context"
	"sort"
	"sync"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/photo"
)

var (
	_ photo.Repository    = (*Repo)(nil)
	_ photo.SpaceResolver = (*Repo)(nil)
)

// Repo 模拟 problem_records、photo_judge_sessions 与激活学习空间解析。
type Repo struct {
	mu           sync.Mutex
	activeSpaces map[string]string
	records      map[string]photo.ProblemRecord
	sessions     map[string]photo.JudgeSession
	CreateErr    error
	CompleteErr  error
}

// New 创建空内存拍照仓储替身。
func New() *Repo {
	return &Repo{
		activeSpaces: make(map[string]string),
		records:      make(map[string]photo.ProblemRecord),
		sessions:     make(map[string]photo.JudgeSession),
	}
}

// SetActiveSpace 为指定用户设置当前激活空间 publicId。
func (r *Repo) SetActiveSpace(userID, spaceID string) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.activeSpaces[userID] = spaceID
}

// ResolveActiveSpace 返回用户当前激活空间；未设置时返回 4091。
func (r *Repo) ResolveActiveSpace(_ context.Context, userID string) (string, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	spaceID, ok := r.activeSpaces[userID]
	if !ok || spaceID == "" {
		return "", photo.ErrNoActiveSpace
	}
	return spaceID, nil
}

// CreateSolved 保存 SOLVE 题记录与 SOLVED 判题会话。
func (r *Repo) CreateSolved(
	_ context.Context,
	rec photo.ProblemRecord,
	sess photo.JudgeSession,
) (photo.ProblemRecord, photo.JudgeSession, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.CreateErr != nil {
		return photo.ProblemRecord{}, photo.JudgeSession{}, r.CreateErr
	}
	rec.Mode = photo.ModeSolve
	rec.AnswerText = ""
	rec.JudgeSessionID = sess.PublicID
	sess.Status = photo.StatusSolved
	sess.ProblemRecordID = rec.PublicID
	r.records[rec.PublicID] = cloneRec(rec)
	r.sessions[sess.PublicID] = sess
	return cloneRec(rec), sess, nil
}

// ClaimSession 模拟 FOR UPDATE 校验并将 SOLVED 转为 JUDGING。
func (r *Repo) ClaimSession(
	_ context.Context,
	userID, spaceID, sessionID string,
	now time.Time,
) (photo.JudgeSession, photo.ProblemRecord, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	sess, ok := r.sessions[sessionID]
	if !ok || sess.UserID != userID || sess.SpaceID != spaceID {
		return photo.JudgeSession{}, photo.ProblemRecord{}, photo.ErrNotFound
	}
	switch sess.Status {
	case photo.StatusJudging:
		return photo.JudgeSession{}, photo.ProblemRecord{}, photo.ErrSessionConflict
	case photo.StatusCompleted, photo.StatusExpired, photo.StatusFailed:
		return photo.JudgeSession{}, photo.ProblemRecord{}, photo.ErrPhotoRefExpired
	case photo.StatusSolved:
		if !now.UTC().Before(sess.ExpiresAt.UTC()) {
			sess.Status = photo.StatusExpired
			r.sessions[sessionID] = sess
			return photo.JudgeSession{}, photo.ProblemRecord{}, photo.ErrPhotoRefExpired
		}
	default:
		return photo.JudgeSession{}, photo.ProblemRecord{}, photo.ErrPhotoRefExpired
	}
	sess.Status = photo.StatusJudging
	r.sessions[sessionID] = sess
	rec := r.records[sess.ProblemRecordID]
	return sess, cloneRec(rec), nil
}

// CompleteJudge 更新题记录为 JUDGE 并标记会话 COMPLETED。
func (r *Repo) CompleteJudge(
	_ context.Context,
	userID, spaceID, sessionID string,
	rec photo.ProblemRecord,
) (photo.ProblemRecord, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.CompleteErr != nil {
		return photo.ProblemRecord{}, r.CompleteErr
	}
	sess, ok := r.sessions[sessionID]
	if !ok || sess.UserID != userID || sess.SpaceID != spaceID {
		return photo.ProblemRecord{}, photo.ErrNotFound
	}
	if sess.Status != photo.StatusJudging {
		return photo.ProblemRecord{}, photo.ErrPhotoRefExpired
	}
	cur := r.records[sess.ProblemRecordID]
	cur.Mode = photo.ModeJudge
	cur.AnswerText = rec.AnswerText
	cur.IsCorrect = rec.IsCorrect
	cur.Score = rec.Score
	cur.KnowledgeTags = append([]string(nil), rec.KnowledgeTags...)
	cur.ResultSource = rec.ResultSource
	r.records[cur.PublicID] = cloneRec(cur)
	sess.Status = photo.StatusCompleted
	r.sessions[sessionID] = sess
	return cloneRec(cur), nil
}

// ReleaseSession 将 JUDGING 状态转为目标状态。
func (r *Repo) ReleaseSession(
	_ context.Context,
	userID, spaceID, sessionID string,
	status photo.SessionStatus,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	sess, ok := r.sessions[sessionID]
	if !ok || sess.UserID != userID || sess.SpaceID != spaceID {
		return nil
	}
	if sess.Status == photo.StatusJudging {
		sess.Status = status
		r.sessions[sessionID] = sess
	}
	return nil
}

// GetRecord 按用户和空间查询单条题记录。
func (r *Repo) GetRecord(
	_ context.Context,
	userID, spaceID, publicID string,
) (photo.ProblemRecord, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	rec, ok := r.records[publicID]
	if !ok || rec.UserID != userID || rec.SpaceID != spaceID {
		return photo.ProblemRecord{}, photo.ErrNotFound
	}
	return cloneRec(rec), nil
}

// ListRecords 按创建时间倒序分页返回当前空间题记录。
func (r *Repo) ListRecords(
	_ context.Context,
	userID, spaceID string,
	limit, offset int,
) ([]photo.ProblemRecord, int64, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	var all []photo.ProblemRecord
	for _, rec := range r.records {
		if rec.UserID == userID && rec.SpaceID == spaceID {
			all = append(all, cloneRec(rec))
		}
	}
	sort.Slice(all, func(i, j int) bool {
		if !all[i].CreatedAt.Equal(all[j].CreatedAt) {
			return all[i].CreatedAt.After(all[j].CreatedAt)
		}
		return all[i].PublicID > all[j].PublicID
	})
	total := int64(len(all))
	if offset >= len(all) {
		return []photo.ProblemRecord{}, total, nil
	}
	end := min(offset+limit, len(all))
	return all[offset:end], total, nil
}

// SessionStatus 返回测试断言用的会话当前状态。
func (r *Repo) SessionStatus(sessionID string) photo.SessionStatus {
	r.mu.Lock()
	defer r.mu.Unlock()
	return r.sessions[sessionID].Status
}

// ForceSessionStatus 供测试构造并发 JUDGING 或过期状态。
func (r *Repo) ForceSessionStatus(sessionID string, st photo.SessionStatus) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if s, ok := r.sessions[sessionID]; ok {
		s.Status = st
		r.sessions[sessionID] = s
	}
}

func cloneRec(r photo.ProblemRecord) photo.ProblemRecord {
	r.KnowledgeTags = append([]string(nil), r.KnowledgeTags...)
	if r.IsCorrect != nil {
		v := *r.IsCorrect
		r.IsCorrect = &v
	}
	if r.Score != nil {
		v := *r.Score
		r.Score = &v
	}
	if r.CorrectionConfidence != nil {
		v := *r.CorrectionConfidence
		r.CorrectionConfidence = &v
	}
	return r
}
