// Package reportfake 提供严格隔离的周报模块内存替身，供单元测试使用。
package reportfake

import (
	"context"
	"sync"

	"github.com/Kuaghara/cognora/business-api/internal/report"
)

var (
	_ report.Repository    = (*Store)(nil)
	_ report.SpaceResolver = (*Store)(nil)
)

// Store 模拟周报只读聚合仓储与激活空间解析，支持记录最近一次查询窗口与标签过滤条件。
type Store struct {
	mu           sync.Mutex
	activeSpaces map[string]string
	reports      map[string]report.WeeklyReport
	AggregateErr error
	LastWindow   report.Window
	LastTag      string
}

// New 创建周报模块内存替身。
func New() *Store {
	return &Store{
		activeSpaces: make(map[string]string),
		reports:      make(map[string]report.WeeklyReport),
	}
}

// SetActiveSpace 设置用户当前激活空间。
func (s *Store) SetActiveSpace(userID, spaceID string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.activeSpaces[userID] = spaceID
}

// SetReport 为指定 (userID, spaceID) 预设周报聚合数据。
func (s *Store) SetReport(userID, spaceID string, rep report.WeeklyReport) {
	s.mu.Lock()
	defer s.mu.Unlock()
	rep.UserID = userID
	rep.SpaceID = spaceID
	s.reports[scopeKey(userID, spaceID)] = rep
}

// ResolveActiveSpace 返回用户当前激活空间，未配置时返回 ErrNoActiveSpace。
func (s *Store) ResolveActiveSpace(_ context.Context, userID string) (string, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	spaceID, ok := s.activeSpaces[userID]
	if !ok || spaceID == "" {
		return "", report.ErrNoActiveSpace
	}
	return spaceID, nil
}

// AggregateWeekly 返回预设周报或 0 值 7 天结构，若目标空间未注册则返回 ErrNotFound。
func (s *Store) AggregateWeekly(
	_ context.Context,
	userID, spaceID string,
	win report.Window,
	tagFilter string,
) (report.WeeklyReport, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.LastWindow = win
	s.LastTag = tagFilter
	if s.AggregateErr != nil {
		return report.WeeklyReport{}, s.AggregateErr
	}
	if rep, ok := s.reports[scopeKey(userID, spaceID)]; ok {
		rep.WeekStart = win.StartCST
		rep.WeekEnd = win.EndCST
		rep.WeekStartDate = win.StartDate
		rep.WeekEndDate = win.EndDate
		if tagFilter != "" {
			filtered := make([]report.KnowledgeTagStat, 0, len(rep.KnowledgeTags))
			for _, t := range rep.KnowledgeTags {
				if t.KnowledgeTag == tagFilter {
					filtered = append(filtered, t)
				}
			}
			rep.KnowledgeTags = filtered
		}
		return rep, nil
	}
	if s.activeSpaces[userID] != spaceID {
		return report.WeeklyReport{}, report.ErrNotFound
	}
	daily := make([]report.DailyStat, 0, report.WindowDays)
	for i := 0; i < report.WindowDays; i++ {
		daily = append(daily, report.DailyStat{
			Date: win.StartCST.AddDate(0, 0, i).Format("2006-01-02"),
		})
	}
	return report.WeeklyReport{
		UserID:        userID,
		SpaceID:       spaceID,
		WeekStart:     win.StartCST,
		WeekEnd:       win.EndCST,
		WeekStartDate: win.StartDate,
		WeekEndDate:   win.EndDate,
		Daily:         daily,
		KnowledgeTags: []report.KnowledgeTagStat{},
	}, nil
}

func scopeKey(userID, spaceID string) string {
	return userID + "|" + spaceID
}
